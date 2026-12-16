package cz.gw15ket.app.protocol

import kotlinx.coroutines.delay
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter
import kotlin.math.roundToInt
import kotlin.math.sin

/**
 * Interactive local simulator of a GoodWe GW15K-ET (15 kW, platform 745, EcoMode V2)
 * so the user can test every dashboard gauge, manual charge button, night schedule,
 * and DoD setting even before connecting to their inverter on Wi-Fi.
 */
class DemoGoodWeClient : InverterClient {
    private val mutex = Mutex()
    private val timeFormatter = DateTimeFormatter.ofPattern("dd.MM.yyyy HH:mm:ss")

    private val deviceInfo = DeviceInfo(
        modelName = "GW15K-ET",
        serialNumber = "9015KETT241W0042",
        ratedPowerW = 15000,
        acOutputType = 1,
        dsp1Version = 10,
        dsp2Version = 10,
        armVersion = 24,
        firmware = "04062-10-S00",
        armFirmware = "02020-24-S01",
        is745Platform = true,
        hasEcoModeV2 = true,
        hasFastCharging = true,
        hasEcoModeEnableSwitch = true,
    )

    private var tick = 0
    private var batterySoc = 42.0
    private var operationMode = OperationMode.ECO
    private var ecoModeEnableSwitch = true
    private var fastChargingEnabled = false
    private var fastChargingSoc = 90
    private var fastChargingPower = 50
    private var minSocOnGrid = 20
    private var minSocOffGrid = 10

    private val ecoSlots = mutableListOf(
        EcoModeSlot(
            index = 0,
            enabled = true,
            startHour = 1,
            startMinute = 0,
            endHour = 5,
            endMinute = 0,
            daysMask = GoodWeDays.WEEKDAYS,
            mode = SlotMode.CHARGE,
            powerPercent = 50,
            targetSoc = 85,
            scheduleType = ScheduleType.ECO_MODE_745,
            isEmpty = false,
        ),
        EcoModeSlot(
            index = 1,
            enabled = true,
            startHour = 2,
            startMinute = 0,
            endHour = 6,
            endMinute = 0,
            daysMask = GoodWeDays.WEEKEND,
            mode = SlotMode.CHARGE,
            powerPercent = 40,
            targetSoc = 95,
            scheduleType = ScheduleType.ECO_MODE_745,
            isEmpty = false,
        ),
        EcoModeSlot.empty(2, is745Platform = true),
        EcoModeSlot.empty(3, is745Platform = true),
    )

    override suspend fun readSnapshot(): InverterSnapshot = mutex.withLock {
        delay(120)
        tick++
        val now = LocalDateTime.now()
        val hour = now.hour

        // Realistic PV generation depending on time of day (with slight live ripple)
        val wave = sin(tick * 0.6)
        val basePv = when (hour) {
            in 7..17 -> ((1.0 - kotlin.math.abs(hour - 12.5) / 6.0) * 6400.0).coerceAtLeast(350.0)
            else -> 0.0
        }
        val pvTotal = (basePv + if (basePv > 0) wave * 180.0 else 0.0).roundToInt().coerceAtLeast(0)
        val pv1 = (pvTotal * 0.42).roundToInt()
        val pv2 = (pvTotal * 0.36).roundToInt()
        val pv3 = (pvTotal - pv1 - pv2).coerceAtLeast(0)

        val houseLoad = (1650 + (wave * 190).roundToInt()).coerceAtLeast(450)
        val backupLoad = (420 + (wave * 40).roundToInt()).coerceAtLeast(150)

        // Determine if an Eco Mode slot is currently active
        val activeSlot = if (operationMode == OperationMode.ECO) {
            findActiveSlot(now)
        } else {
            null
        }

        val batteryPowerW: Int
        val batteryMode: BatteryMode
        when {
            fastChargingEnabled && batterySoc < fastChargingSoc -> {
                val targetW = (deviceInfo.ratedPowerW * (fastChargingPower / 100.0)).roundToInt()
                batteryPowerW = -targetW
                batteryMode = BatteryMode.CHARGE
                batterySoc = (batterySoc + 0.6).coerceAtMost(fastChargingSoc.toDouble())
            }
            fastChargingEnabled && batterySoc >= fastChargingSoc -> {
                batteryPowerW = 0
                batteryMode = BatteryMode.STANDBY
            }
            activeSlot != null && activeSlot.mode == SlotMode.CHARGE && batterySoc < activeSlot.targetSoc -> {
                val targetW = (deviceInfo.ratedPowerW * (activeSlot.powerPercent / 100.0)).roundToInt()
                batteryPowerW = -targetW
                batteryMode = BatteryMode.CHARGE
                batterySoc = (batterySoc + 0.5).coerceAtMost(activeSlot.targetSoc.toDouble())
            }
            activeSlot != null && activeSlot.mode == SlotMode.DISCHARGE && batterySoc > minSocOnGrid -> {
                val targetW = (deviceInfo.ratedPowerW * (activeSlot.powerPercent / 100.0)).roundToInt()
                batteryPowerW = targetW
                batteryMode = BatteryMode.DISCHARGE
                batterySoc = (batterySoc - 0.4).coerceAtLeast(minSocOnGrid.toDouble())
            }
            pvTotal > houseLoad && batterySoc < 100.0 -> {
                batteryPowerW = -(pvTotal - houseLoad).coerceAtMost(7500)
                batteryMode = BatteryMode.CHARGE
                batterySoc = (batterySoc + 0.2).coerceAtMost(100.0)
            }
            pvTotal < houseLoad && batterySoc > minSocOnGrid -> {
                batteryPowerW = (houseLoad - pvTotal)
                batteryMode = BatteryMode.DISCHARGE
                batterySoc = (batterySoc - 0.15).coerceAtLeast(minSocOnGrid.toDouble())
            }
            else -> {
                batteryPowerW = 0
                batteryMode = BatteryMode.STANDBY
            }
        }

        // Balance equation: active_power = pv + battery_power - house_consumption
        // Positive active_power = export, negative = import
        val gridPowerW = pvTotal + batteryPowerW - houseLoad
        val gridL1 = (gridPowerW * 0.35).roundToInt()
        val gridL2 = (gridPowerW * 0.33).roundToInt()
        val gridL3 = gridPowerW - gridL1 - gridL2

        val batVoltage = 385.0 + (batterySoc * 0.38)
        val batCurrent = (batteryPowerW / batVoltage)

        InverterSnapshot(
            timestamp = now.format(timeFormatter),
            deviceInfo = deviceInfo,
            pvTotalW = pvTotal,
            pv1W = pv1,
            pv2W = pv2,
            pv3W = pv3,
            pv4W = 0,
            pv1V = if (pv1 > 0) 584.2 else 0.0,
            pv2V = if (pv2 > 0) 571.8 else 0.0,
            pv3V = if (pv3 > 0) 492.5 else 0.0,
            batterySocPercent = batterySoc.roundToInt(),
            batterySohPercent = 99,
            batteryPowerW = batteryPowerW,
            batteryVoltageV = batVoltage,
            batteryCurrentA = batCurrent,
            batteryTempC = 23.4 + (if (batteryMode == BatteryMode.CHARGE) 1.2 else 0.0),
            batteryMode = batteryMode,
            gridPowerW = gridPowerW,
            gridL1W = gridL1,
            gridL2W = gridL2,
            gridL3W = gridL3,
            gridL1V = 232.4,
            gridL2V = 231.8,
            gridL3V = 233.1,
            houseConsumptionW = houseLoad,
            backupLoadW = backupLoad,
            workMode = WorkMode.NORMAL_ON_GRID,
            operationMode = operationMode,
            inverterTempC = 34.8 + (if (batteryMode == BatteryMode.CHARGE) 3.5 else 0.0),
            todayPvKwh = 18.4,
            todayBatteryChargeKwh = 9.2 + (tick * 0.02),
            todayBatteryDischargeKwh = 6.7,
            todayGridImportKwh = 5.4 + (if (gridPowerW < 0) tick * 0.03 else 0.0),
            todayGridExportKwh = 7.9,
            todayLoadKwh = 14.3,
            ecoSlots = ecoSlots.toList(),
            minSocOnGridPercent = minSocOnGrid,
            minSocOffGridPercent = minSocOffGrid,
            fastChargingEnabled = fastChargingEnabled,
            fastChargingSoc = fastChargingSoc,
            fastChargingPowerPercent = fastChargingPower,
            ecoModeEnableRawValue = if (ecoModeEnableSwitch) 1 else 0,
            slot1RawHex = GoodWeDataParser.formatHexWords(
                EcoModeCodec.encodeV2(ecoSlots[0], is745Platform = true),
            ),
            batteryCapacityAh = 37,
            batteryMaxCellVoltageV = 3.285 + (batterySoc / 100.0) * 0.08,
            batteryMinCellVoltageV = 3.271 + (batterySoc / 100.0) * 0.08,
            batteryMaxCellTempC = 24.1 + (if (batteryMode == BatteryMode.CHARGE) 1.4 else 0.0),
            batteryMinCellTempC = 22.8 + (if (batteryMode == BatteryMode.CHARGE) 1.0 else 0.0),
        )
    }

    override suspend fun saveEcoSlot(slot: EcoModeSlot, activateEcoMode: Boolean) = mutex.withLock {
        delay(100)
        ecoSlots[slot.index.coerceIn(0, 3)] = slot
        if (activateEcoMode && slot.enabled && !slot.isEmpty) {
            operationMode = OperationMode.ECO
            ecoModeEnableSwitch = true
        }
    }

    override suspend fun saveEcoSlots(slots: List<EcoModeSlot>, activateEcoMode: Boolean) = mutex.withLock {
        delay(120)
        for (slot in slots) {
            ecoSlots[slot.index.coerceIn(0, 3)] = slot
        }
        if (activateEcoMode && slots.any { it.enabled && !it.isEmpty }) {
            operationMode = OperationMode.ECO
            ecoModeEnableSwitch = true
        }
    }

    override suspend fun setOperationMode(mode: OperationMode) = mutex.withLock {
        delay(100)
        operationMode = mode
        ecoModeEnableSwitch = (mode == OperationMode.ECO || mode == OperationMode.ECO_CHARGE || mode == OperationMode.ECO_DISCHARGE)
    }

    override suspend fun startManualCharging(powerPercent: Int, targetSoc: Int) = mutex.withLock {
        delay(120)
        fastChargingPower = powerPercent.coerceIn(5, 100)
        fastChargingSoc = targetSoc.coerceIn(20, 100)
        fastChargingEnabled = true
    }

    override suspend fun stopManualCharging() = mutex.withLock {
        delay(120)
        fastChargingEnabled = false
    }

    override suspend fun setMinSocProtection(minSocOnGrid: Int, minSocOffGrid: Int?) = mutex.withLock {
        delay(100)
        this.minSocOnGrid = minSocOnGrid.coerceIn(5, 95)
        if (minSocOffGrid != null) {
            this.minSocOffGrid = minSocOffGrid.coerceIn(5, 95)
        }
    }

    override suspend fun syncInverterTime() = mutex.withLock {
        delay(100)
    }

    private fun findActiveSlot(now: LocalDateTime): EcoModeSlot? {
        val dayBit = when (now.dayOfWeek.value) {
            7 -> GoodWeDays.SUN
            1 -> GoodWeDays.MON
            2 -> GoodWeDays.TUE
            3 -> GoodWeDays.WED
            4 -> GoodWeDays.THU
            5 -> GoodWeDays.FRI
            6 -> GoodWeDays.SAT
            else -> GoodWeDays.ALL_DAYS
        }
        val currentMinutes = now.hour * 60 + now.minute
        return ecoSlots.firstOrNull { slot ->
            slot.enabled && !slot.isEmpty &&
                (slot.daysMask and dayBit) != 0 &&
                currentMinutes in (slot.startHour * 60 + slot.startMinute)..(slot.endHour * 60 + slot.endMinute)
        }
    }
}
