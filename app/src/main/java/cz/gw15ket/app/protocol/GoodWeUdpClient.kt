package cz.gw15ket.app.protocol

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetAddress
import java.net.SocketTimeoutException

/**
 * Local UDP Modbus client for GoodWe ET hybrid inverters (including GW15K-ET on platform 745).
 *
 * Uses a single mutex and a small pacing delay between consecutive datagrams so the
 * GoodWe WiFi/LAN dongle never gets overwhelmed or drops responses.
 */
class GoodWeUdpClient(
    private val host: String,
    private val port: Int = ModbusRtu.DEFAULT_UDP_PORT,
    private val commAddr: Int = ModbusRtu.DEFAULT_COMM_ADDR,
    private val timeoutMs: Int = 1500,
    private val maxRetries: Int = 3,
) : InverterClient {

    private val ioMutex = Mutex()
    @Volatile
    private var cachedDeviceInfo: DeviceInfo? = null

    // Saved Eco slots when fallback Eco-Charge manual mode temporarily overrides Slot 1
    private var savedSlotsBeforeManualCharge: List<EcoModeSlot>? = null
    private var savedModeBeforeManualCharge: OperationMode? = null

    companion object {
        private const val REG_DEVICE_INFO = 0x88B8 // 35000, 33 regs
        private const val REG_RUNNING_DATA = 0x891C // 35100, 125 regs
        private const val REG_BATTERY_INFO = 0x9088 // 37000, 24 regs

        private const val REG_INVERTER_TIME = 45200 // 3 regs (6 bytes: YY MM DD HH mm ss)
        private const val REG_BATTERY_CAPACITY = 45350 // Ah
        private const val REG_BAT_DISCHARGE_DEPTH_ONGRID = 45356
        private const val REG_BAT_DISCHARGE_DEPTH_OFFGRID = 45358
        private const val REG_WORK_MODE = 47000
        private const val REG_BACKUP_SUPPLY = 45252
        private const val REG_COLD_START = 45248

        private const val REG_FAST_CHARGING = 47545
        private const val REG_FAST_CHARGING_SOC = 47546
        private const val REG_FAST_CHARGING_POWER = 47603

        // Platform 745 (GW15K-ET / ET 15-30kW / G2) global mode enable switches
        private const val REG_BACKUP_MODE_ENABLE = 47605
        private const val REG_SMART_CHARGING_ENABLE = 47609
        private const val REG_ECO_MODE_ENABLE = 47612

        private const val REG_SET_OFFLINE = 0xB997 // 47511 (2 regs: 00010000 online, 00070000 offline)
        private const val REG_CLEAR_BAT_MODE_PARAM = 0xB9AD // 47533

        private const val INTER_REQUEST_DELAY_MS = 70L
    }

    override suspend fun readSnapshot(): InverterSnapshot = ioMutex.withLock {
        val deviceInfo = ensureDeviceInfoLocked()

        val runningPayload = readRegistersLocked(REG_RUNNING_DATA, 0x007D)
        val running = GoodWeDataParser.parseRunningData(runningPayload)

        val batteryInfo = if (running.batteryMode != BatteryMode.NO_BATTERY) {
            runCatching {
                val batPayload = readRegistersLocked(REG_BATTERY_INFO, 0x0018)
                GoodWeDataParser.parseBatteryInfo(batPayload)
            }.getOrNull()
        } else {
            null
        }

        val workModeRaw = runCatching {
            GoodWeDataParser.readU16(readRegistersLocked(REG_WORK_MODE, 1), 0)
        }.getOrDefault(OperationMode.GENERAL.code)

        val batteryCapacityAh = runCatching {
            GoodWeDataParser.readU16(readRegistersLocked(REG_BATTERY_CAPACITY, 1), 0)
        }.getOrDefault(0)

        val minSocOnGridRaw = runCatching {
            GoodWeDataParser.readU16(readRegistersLocked(REG_BAT_DISCHARGE_DEPTH_ONGRID, 1), 0)
        }.getOrDefault(20)
        val minSocOffGridRaw = runCatching {
            GoodWeDataParser.readU16(readRegistersLocked(REG_BAT_DISCHARGE_DEPTH_OFFGRID, 1), 0)
        }.getOrDefault(10)

        val (ecoSlots, slot1RawHex) = readEcoSlotsWithRawLocked(deviceInfo)

        val ecoModeEnableRawValue: Int? = if (deviceInfo.hasEcoModeEnableSwitch) {
            runCatching {
                GoodWeDataParser.readU16(readRegistersLocked(REG_ECO_MODE_ENABLE, 1), 0)
            }.getOrNull()
        } else {
            null
        }

        var fastChargingRawValue = 0
        var fastChargingEnabled = false
        var fastChargingSoc = 90
        var fastChargingPower = 50
        if (deviceInfo.hasFastCharging) {
            runCatching {
                val fcRegs = readRegistersLocked(REG_FAST_CHARGING, 2)
                fastChargingRawValue = GoodWeDataParser.readU16(fcRegs, 0)
                // GoodWe ET fast_charging register is strictly 1 when enabled (0 or other values = disabled)
                fastChargingEnabled = (fastChargingRawValue == 1)
                val rawSoc = GoodWeDataParser.readU16(fcRegs, 2)
                if (rawSoc in 10..100) {
                    fastChargingSoc = rawSoc
                }
            }
            runCatching {
                val fcPowerReg = readRegistersLocked(REG_FAST_CHARGING_POWER, 1)
                val rawPower = GoodWeDataParser.readU16(fcPowerReg, 0)
                if (rawPower in 1..100) {
                    fastChargingPower = rawPower
                }
            }
        }

        val baseOpMode = OperationMode.fromCode(workModeRaw)
        val resolvedOpMode = if (baseOpMode == OperationMode.ECO) {
            val slot1 = ecoSlots.firstOrNull()
            when {
                slot1 != null && slot1.is24x7Charge() -> OperationMode.ECO_CHARGE
                slot1 != null && slot1.is24x7Discharge() -> OperationMode.ECO_DISCHARGE
                else -> OperationMode.ECO
            }
        } else {
            baseOpMode
        }

        InverterSnapshot(
            timestamp = running.timestamp,
            deviceInfo = deviceInfo,
            pvTotalW = running.pvTotalW,
            pv1W = running.pv1W,
            pv2W = running.pv2W,
            pv3W = running.pv3W,
            pv4W = running.pv4W,
            pv1V = running.pv1V,
            pv2V = running.pv2V,
            pv3V = running.pv3V,
            batterySocPercent = batteryInfo?.socPercent ?: 0,
            batterySohPercent = batteryInfo?.sohPercent ?: 100,
            batteryPowerW = running.batteryPowerW,
            batteryVoltageV = running.batteryVoltageV,
            batteryCurrentA = running.batteryCurrentA,
            batteryTempC = batteryInfo?.temperatureC,
            batteryMode = running.batteryMode,
            gridPowerW = running.activePowerW,
            gridL1W = running.gridL1W,
            gridL2W = running.gridL2W,
            gridL3W = running.gridL3W,
            gridL1V = running.gridL1V,
            gridL2V = running.gridL2V,
            gridL3V = running.gridL3V,
            houseConsumptionW = running.houseConsumptionW,
            backupLoadW = running.backupTotalW,
            workMode = running.workMode,
            operationMode = resolvedOpMode,
            inverterTempC = running.inverterTempC,
            todayPvKwh = running.todayPvKwh,
            todayBatteryChargeKwh = running.todayBatteryChargeKwh,
            todayBatteryDischargeKwh = running.todayBatteryDischargeKwh,
            todayGridImportKwh = running.todayGridImportKwh,
            todayGridExportKwh = running.todayGridExportKwh,
            todayLoadKwh = running.todayLoadKwh,
            ecoSlots = ecoSlots,
            minSocOnGridPercent = minSocOnGridRaw.coerceIn(5, 95),
            minSocOffGridPercent = minSocOffGridRaw.coerceIn(5, 95),
            fastChargingEnabled = fastChargingEnabled,
            fastChargingSoc = fastChargingSoc,
            fastChargingPowerPercent = fastChargingPower,
            fastChargingRawValue = fastChargingRawValue,
            workModeRawValue = workModeRaw,
            minSocOnGridRaw = minSocOnGridRaw,
            ecoModeEnableRawValue = ecoModeEnableRawValue,
            slot1RawHex = slot1RawHex,
            batteryCapacityAh = batteryCapacityAh,
            batteryMaxCellVoltageV = batteryInfo?.maxCellVoltageV,
            batteryMinCellVoltageV = batteryInfo?.minCellVoltageV,
            batteryMaxCellTempC = batteryInfo?.maxCellTempC,
            batteryMinCellTempC = batteryInfo?.minCellTempC,
        )
    }

    override suspend fun saveEcoSlot(slot: EcoModeSlot, activateEcoMode: Boolean) = ioMutex.withLock {
        val deviceInfo = ensureDeviceInfoLocked()
        writeEcoSlotLocked(slot, deviceInfo)
        if (activateEcoMode && slot.enabled && !slot.isEmpty) {
            setOperationModeLocked(OperationMode.ECO, deviceInfo)
        }
        delay(400L)
    }

    override suspend fun saveEcoSlots(slots: List<EcoModeSlot>, activateEcoMode: Boolean) = ioMutex.withLock {
        val deviceInfo = ensureDeviceInfoLocked()
        for (slot in slots) {
            writeEcoSlotLocked(slot, deviceInfo)
        }
        if (activateEcoMode && slots.any { it.enabled && !it.isEmpty }) {
            setOperationModeLocked(OperationMode.ECO, deviceInfo)
        }
        delay(400L)
    }

    override suspend fun setOperationMode(mode: OperationMode) = ioMutex.withLock {
        val deviceInfo = ensureDeviceInfoLocked()
        setOperationModeLocked(mode, deviceInfo)
        delay(400L)
    }

    override suspend fun startManualCharging(powerPercent: Int, targetSoc: Int) = ioMutex.withLock {
        val deviceInfo = ensureDeviceInfoLocked()
        val safePower = powerPercent.coerceIn(5, 100)
        val safeSoc = targetSoc.coerceIn(20, 100)

        // Preferred path on ARM FW 19+ / GW15K-ET: Fast Charging registers preserve Eco Mode slots!
        if (deviceInfo.hasFastCharging) {
            val fastSucceeded = runCatching {
                writeRegisterLocked(REG_FAST_CHARGING_SOC, safeSoc)
                runCatching { writeRegisterLocked(REG_FAST_CHARGING_POWER, safePower) }
                writeRegisterLocked(REG_FAST_CHARGING, 1)
                delay(800L)
                true
            }.getOrDefault(false)
            if (fastSucceeded) return@withLock
        }

        // Fallback path: Emulate manual charging via 24/7 Eco Charge in Slot 1, backing up current slots
        if (savedSlotsBeforeManualCharge == null) {
            savedSlotsBeforeManualCharge = readEcoSlotsWithRawLocked(deviceInfo).first
            val currentModeCode = runCatching {
                GoodWeDataParser.readU16(readRegistersLocked(REG_WORK_MODE, 1), 0)
            }.getOrDefault(OperationMode.GENERAL.code)
            savedModeBeforeManualCharge = OperationMode.fromCode(currentModeCode)
        }

        val chargeSlot = EcoModeCodec.create24x7ChargeSlot(
            powerPercent = safePower,
            targetSoc = safeSoc,
            is745Platform = deviceInfo.is745Platform,
        )
        writeEcoSlotLocked(chargeSlot, deviceInfo)
        // Temporarily disable slots 2-4 so they don't conflict with manual charge
        for (idx in 1..3) {
            val disabledSlot = EcoModeSlot.empty(idx, deviceInfo.is745Platform)
            writeEcoSlotLocked(disabledSlot, deviceInfo)
        }
        setOperationModeLocked(OperationMode.ECO, deviceInfo)
    }

    override suspend fun stopManualCharging() = ioMutex.withLock {
        val deviceInfo = ensureDeviceInfoLocked()

        // Always try turning off Fast Charging first if supported
        if (deviceInfo.hasFastCharging) {
            runCatching { writeRegisterLocked(REG_FAST_CHARGING, 0) }
        }

        // Restore slots if we used fallback Eco Charge mode
        val backupSlots = savedSlotsBeforeManualCharge
        val backupMode = savedModeBeforeManualCharge
        if (backupSlots != null) {
            for (slot in backupSlots) {
                writeEcoSlotLocked(slot, deviceInfo)
            }
            val targetMode = if (backupSlots.any { it.enabled && !it.isEmpty }) {
                OperationMode.ECO
            } else {
                backupMode ?: if (deviceInfo.is745Platform) OperationMode.SELF_USE else OperationMode.GENERAL
            }
            setOperationModeLocked(targetMode, deviceInfo)
            savedSlotsBeforeManualCharge = null
            savedModeBeforeManualCharge = null
        } else {
            // Check if Slot 1 is currently a 24/7 Eco Charge slot (e.g. started from another session)
            val slots = readEcoSlotsWithRawLocked(deviceInfo).first
            if (slots.firstOrNull()?.is24x7Charge() == true) {
                writeEcoSlotLocked(EcoModeSlot.empty(0, deviceInfo.is745Platform), deviceInfo)
                val nextMode = if (slots.drop(1).any { it.enabled && !it.isEmpty }) {
                    OperationMode.ECO
                } else {
                    if (deviceInfo.is745Platform) OperationMode.SELF_USE else OperationMode.GENERAL
                }
                setOperationModeLocked(nextMode, deviceInfo)
            }
        }
    }

    override suspend fun setMinSocProtection(minSocOnGrid: Int, minSocOffGrid: Int?) = ioMutex.withLock {
        ensureDeviceInfoLocked()
        // Registers 45356 (BattSOCUnderMin) & 45358 (BattOfflineSOCUnderMin) store Min SoC directly (0..100%)
        val safeOnGrid = minSocOnGrid.coerceIn(5, 95)
        writeRegisterLocked(REG_BAT_DISCHARGE_DEPTH_ONGRID, safeOnGrid)
        if (minSocOffGrid != null) {
            val safeOffGrid = minSocOffGrid.coerceIn(5, 95)
            runCatching { writeRegisterLocked(REG_BAT_DISCHARGE_DEPTH_OFFGRID, safeOffGrid) }
        }
    }

    override suspend fun syncInverterTime() = ioMutex.withLock {
        ensureDeviceInfoLocked()
        val payload = GoodWeDataParser.encodeInverterTime(java.time.LocalDateTime.now())
        writeMultiRegistersLocked(REG_INVERTER_TIME, payload)
        delay(400L)
    }

    private suspend fun ensureDeviceInfoLocked(): DeviceInfo {
        cachedDeviceInfo?.let { return it }
        val payload = readRegistersLocked(REG_DEVICE_INFO, 0x0021)

        // Probe EcoMode V2 (ARM FW 19+)
        val hasEcoV2 = try {
            readRegistersLocked(EcoModeCodec.V2_SLOT_OFFSETS[0], 6)
            true
        } catch (ex: RequestRejectedException) {
            if (ex.isIllegalDataAddress) false else throw ex
        } catch (_: ProtocolException) {
            false
        }

        // Probe Fast Charging register 47545
        val hasFastCharging = try {
            readRegistersLocked(REG_FAST_CHARGING, 2)
            true
        } catch (_: Exception) {
            false
        }

        // Probe platform 745 global Eco Mode switch register 47612 (required on GW15K-ET!)
        val hasEcoModeEnableSwitch = try {
            readRegistersLocked(REG_ECO_MODE_ENABLE, 1)
            true
        } catch (_: Exception) {
            false
        }

        val info = GoodWeDataParser.parseDeviceInfo(
            payload = payload,
            hasEcoModeV2 = hasEcoV2,
            hasFastCharging = hasFastCharging,
            hasEcoModeEnableSwitch = hasEcoModeEnableSwitch,
        )
        cachedDeviceInfo = info
        return info
    }

    private suspend fun readEcoSlotsWithRawLocked(deviceInfo: DeviceInfo): Pair<List<EcoModeSlot>, String> {
        val offsets = if (deviceInfo.hasEcoModeV2) EcoModeCodec.V2_SLOT_OFFSETS else EcoModeCodec.V1_SLOT_OFFSETS
        val regCount = if (deviceInfo.hasEcoModeV2) 6 else 4
        var slot1Hex = ""

        val slots = (0..3).map { index ->
            runCatching {
                val raw = readRegistersLocked(offsets[index], regCount)
                if (index == 0) {
                    slot1Hex = GoodWeDataParser.formatHexWords(raw)
                }
                EcoModeCodec.decodeSlot(index, raw, deviceInfo.hasEcoModeV2, deviceInfo.is745Platform)
            }.getOrElse {
                EcoModeSlot.empty(index, deviceInfo.is745Platform)
            }
        }
        return slots to slot1Hex
    }

    private suspend fun writeEcoSlotLocked(slot: EcoModeSlot, deviceInfo: DeviceInfo) {
        val offsets = if (deviceInfo.hasEcoModeV2) EcoModeCodec.V2_SLOT_OFFSETS else EcoModeCodec.V1_SLOT_OFFSETS
        val payload = EcoModeCodec.encodeSlot(slot, deviceInfo.hasEcoModeV2, deviceInfo.is745Platform)
        writeMultiRegistersLocked(offsets[slot.index.coerceIn(0, 3)], payload)
    }

    private suspend fun setOperationModeLocked(mode: OperationMode, deviceInfo: DeviceInfo) {
        when (mode) {
            OperationMode.GENERAL -> {
                writeRegisterLocked(REG_WORK_MODE, 0)
                setOfflineLocked(false)
                clearBatteryModeParamLocked()
                disableModeSwitchesLocked(deviceInfo)
            }
            OperationMode.OFF_GRID -> {
                writeRegisterLocked(REG_WORK_MODE, 1)
                disableModeSwitchesLocked(deviceInfo)
                setOfflineLocked(true)
                runCatching { writeRegisterLocked(REG_BACKUP_SUPPLY, 1) }
                runCatching { writeRegisterLocked(REG_COLD_START, 4) }
                clearBatteryModeParamLocked()
            }
            OperationMode.BACKUP -> {
                writeRegisterLocked(REG_WORK_MODE, 2)
                setOfflineLocked(false)
                clearBatteryModeParamLocked()
                disableModeSwitchesLocked(deviceInfo)
                if (deviceInfo.hasEcoModeEnableSwitch || deviceInfo.is745Platform) {
                    runCatching { writeRegisterLocked(REG_BACKUP_MODE_ENABLE, 1) }
                }
            }
            OperationMode.ECO, OperationMode.ECO_CHARGE, OperationMode.ECO_DISCHARGE -> {
                writeRegisterLocked(REG_WORK_MODE, 3)
                setOfflineLocked(false)
                if (deviceInfo.hasEcoModeEnableSwitch || deviceInfo.is745Platform) {
                    runCatching { writeRegisterLocked(REG_BACKUP_MODE_ENABLE, 0) }
                    runCatching { writeRegisterLocked(REG_SMART_CHARGING_ENABLE, 0) }
                    if (deviceInfo.hasEcoModeEnableSwitch) {
                        writeRegisterLocked(REG_ECO_MODE_ENABLE, 1)
                    } else {
                        runCatching { writeRegisterLocked(REG_ECO_MODE_ENABLE, 1) }
                    }
                }
            }
            OperationMode.PEAK_SHAVING -> {
                writeRegisterLocked(REG_WORK_MODE, 4)
                setOfflineLocked(false)
                clearBatteryModeParamLocked()
                disableModeSwitchesLocked(deviceInfo)
            }
            OperationMode.SELF_USE -> {
                writeRegisterLocked(REG_WORK_MODE, 5)
                setOfflineLocked(false)
                clearBatteryModeParamLocked()
                disableModeSwitchesLocked(deviceInfo)
            }
        }
    }

    private suspend fun disableModeSwitchesLocked(deviceInfo: DeviceInfo) {
        if (deviceInfo.hasEcoModeEnableSwitch || deviceInfo.is745Platform) {
            runCatching { writeRegisterLocked(REG_BACKUP_MODE_ENABLE, 0) }
            runCatching { writeRegisterLocked(REG_SMART_CHARGING_ENABLE, 0) }
            runCatching { writeRegisterLocked(REG_ECO_MODE_ENABLE, 0) }
        }
    }

    private suspend fun setOfflineLocked(offline: Boolean) {
        val bytes = if (offline) {
            byteArrayOf(0x00, 0x07, 0x00, 0x00)
        } else {
            byteArrayOf(0x00, 0x01, 0x00, 0x00)
        }
        runCatching { writeMultiRegistersLocked(REG_SET_OFFLINE, bytes) }
    }

    private suspend fun clearBatteryModeParamLocked() {
        runCatching { writeRegisterLocked(REG_CLEAR_BAT_MODE_PARAM, 1) }
    }

    private suspend fun readRegistersLocked(offset: Int, count: Int): ByteArray {
        val request = ModbusRtu.createReadRequest(commAddr, offset, count)
        return sendUdpWithRetry(request, ModbusRtu.CMD_READ, offset, count)
    }

    private suspend fun writeRegisterLocked(register: Int, value: Int) {
        val request = ModbusRtu.createWriteSingleRequest(commAddr, register, value)
        sendUdpWithRetry(request, ModbusRtu.CMD_WRITE_SINGLE, register, value)
    }

    private suspend fun writeMultiRegistersLocked(offset: Int, values: ByteArray) {
        val request = ModbusRtu.createWriteMultiRequest(commAddr, offset, values)
        sendUdpWithRetry(request, ModbusRtu.CMD_WRITE_MULTI, offset, values.size / 2)
    }

    private suspend fun sendUdpWithRetry(
        request: ByteArray,
        cmd: Int,
        offset: Int,
        value: Int,
    ): ByteArray = withContext(Dispatchers.IO) {
        val address = InetAddress.getByName(host)
        var lastError: Exception? = null

        for (attempt in 0..maxRetries) {
            try {
                if (attempt > 0) delay(120L)
                DatagramSocket().use { socket ->
                    socket.soTimeout = timeoutMs
                    val sendPacket = DatagramPacket(request, request.size, address, port)
                    socket.send(sendPacket)

                    val recvBuf = ByteArray(1024)
                    val recvPacket = DatagramPacket(recvBuf, recvBuf.size)
                    socket.receive(recvPacket)
                    val raw = recvPacket.data.copyOf(recvPacket.length)
                    val trimmed = ModbusRtu.validateAndTrimResponse(raw, cmd, offset, value)
                    delay(INTER_REQUEST_DELAY_MS)
                    return@withContext trimmed
                }
            } catch (ex: RequestRejectedException) {
                // Do not retry explicit Modbus rejection (e.g. ILLEGAL_DATA_ADDRESS)
                throw ex
            } catch (ex: SocketTimeoutException) {
                lastError = ProtocolException("Střídač na $host:$port neodpověděl včas (timeout).", ex)
            } catch (ex: Exception) {
                lastError = ProtocolException("Chyba komunikace s $host:$port: ${ex.message}", ex)
            }
        }
        throw lastError ?: ProtocolException("Komunikace se střídačem selhala.")
    }
}
