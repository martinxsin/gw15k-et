package cz.gw15ket.app.protocol

import java.time.Duration
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter
import kotlin.math.max

/**
 * Parses binary register blocks returned by GoodWe ET inverters (including GW15K-ET).
 */
object GoodWeDataParser {
    private val TIMESTAMP_FORMATTER = DateTimeFormatter.ofPattern("dd.MM.yyyy HH:mm:ss")

    private val PLATFORM_745_MODELS = setOf(
        // HV models (includes GW15K-ET / GW20K-ET / GW25K-ET / GW15K-ET-20 G2)
        "ETT", "HTA", "HUB", "AEB", "SPB", "CUB", "EUB", "HEB", "ERB", "BTT", "ETF", "ARB", "URB", "EBR", "NAH",
        // LV models
        "ESN", "EBN", "EMN", "SPN", "ERN", "ESC", "HLB", "HMB", "HBB", "EOA",
    )

    fun is745Platform(serialNumber: String, ratedPowerW: Int): Boolean {
        if (PLATFORM_745_MODELS.any { serialNumber.contains(it, ignoreCase = true) }) {
            return true
        }
        return ratedPowerW >= 15000
    }

    /**
     * Parses device info registers 35000..35032 (33 registers = 66 bytes).
     */
    fun parseDeviceInfo(
        payload: ByteArray,
        hasEcoModeV2: Boolean = true,
        hasFastCharging: Boolean = true,
        hasEcoModeEnableSwitch: Boolean = false,
    ): DeviceInfo {
        require(payload.size >= 66) { "Device info payload too short: ${payload.size}" }
        val ratedPower = readU16(payload, 2)
        val acOutputType = readU16(payload, 4)
        val serial = decodeAscii(payload, 6, 16)
        val model = decodeAscii(payload, 22, 10)
        val dsp1 = readU16(payload, 32)
        val dsp2 = readU16(payload, 34)
        val arm = readU16(payload, 38)
        val firmware = decodeAscii(payload, 42, 12)
        val armFirmware = decodeAscii(payload, 54, 12)

        return DeviceInfo(
            modelName = model,
            serialNumber = serial,
            ratedPowerW = ratedPower,
            acOutputType = acOutputType,
            dsp1Version = dsp1,
            dsp2Version = dsp2,
            armVersion = arm,
            firmware = firmware,
            armFirmware = armFirmware,
            is745Platform = is745Platform(serial, ratedPower),
            hasEcoModeV2 = hasEcoModeV2,
            hasFastCharging = hasFastCharging,
            hasEcoModeEnableSwitch = hasEcoModeEnableSwitch,
        )
    }

    data class RunningData(
        val timestamp: String,
        val pvTotalW: Int,
        val pv1W: Int,
        val pv2W: Int,
        val pv3W: Int,
        val pv4W: Int,
        val pv1V: Double,
        val pv2V: Double,
        val pv3V: Double,
        val gridL1V: Double,
        val gridL2V: Double,
        val gridL3V: Double,
        val gridL1W: Int,
        val gridL2W: Int,
        val gridL3W: Int,
        val activePowerW: Int,
        val backupTotalW: Int,
        val loadTotalW: Int,
        val houseConsumptionW: Int,
        val inverterTempC: Double?,
        val batteryVoltageV: Double,
        val batteryCurrentA: Double,
        val batteryPowerW: Int,
        val batteryMode: BatteryMode,
        val workMode: WorkMode,
        val todayPvKwh: Double,
        val todayGridExportKwh: Double,
        val todayGridImportKwh: Double,
        val todayLoadKwh: Double,
        val todayBatteryChargeKwh: Double,
        val todayBatteryDischargeKwh: Double,
    )

    /**
     * Parses running data block starting at register 35100 (0x891C), count 125 (0x7D) = 250 bytes.
     */
    fun parseRunningData(payload: ByteArray): RunningData {
        require(payload.size >= 224) { "Running data payload too short: ${payload.size}" }
        fun regOffset(reg: Int): Int = (reg - 35100) * 2

        val year = 2000 + (payload[0].toInt() and 0xFF)
        val month = payload[1].toInt() and 0xFF
        val day = payload[2].toInt() and 0xFF
        val hour = payload[3].toInt() and 0xFF
        val minute = payload[4].toInt() and 0xFF
        val second = payload[5].toInt() and 0xFF
        val timestamp = "%02d.%02d.%04d %02d:%02d:%02d".format(day, month, year, hour, minute, second)

        val pv1V = readVoltage(payload, regOffset(35103))
        val pv1W = readU32(payload, regOffset(35105))
        val pv2V = readVoltage(payload, regOffset(35107))
        val pv2W = readU32(payload, regOffset(35109))
        val pv3V = readVoltage(payload, regOffset(35111))
        val pv3W = readU32(payload, regOffset(35113))
        val pv4W = readU32(payload, regOffset(35117))
        val pvTotal = pv1W + pv2W + pv3W + pv4W

        val gridL1V = readVoltage(payload, regOffset(35121))
        val gridL1W = readS16(payload, regOffset(35125))
        val gridL2V = readVoltage(payload, regOffset(35126))
        val gridL2W = readS16(payload, regOffset(35130))
        val gridL3V = readVoltage(payload, regOffset(35131))
        val gridL3W = readS16(payload, regOffset(35135))

        val activePowerW = readS16(payload, regOffset(35140))
        val backupTotalW = readS16(payload, regOffset(35170))
        val loadTotalW = readS16(payload, regOffset(35172))
        val inverterTempC = readTemp(payload, regOffset(35176)) ?: readTemp(payload, regOffset(35174))

        val batV = readVoltage(payload, regOffset(35180))
        val batI = readS16(payload, regOffset(35181)) / 10.0
        val batP = readS32(payload, regOffset(35182))
        val batMode = BatteryMode.fromCode(readU16(payload, regOffset(35184)))
        val workMode = WorkMode.fromCode(readU16(payload, regOffset(35187)))

        val todayPv = readU32(payload, regOffset(35193)) / 10.0
        val todayExp = readU16(payload, regOffset(35199)) / 10.0
        val todayImp = readU16(payload, regOffset(35202)) / 10.0
        val todayLoad = readU16(payload, regOffset(35205)) / 10.0
        val todayBatCharge = readU16(payload, regOffset(35208)) / 10.0
        val todayBatDischarge = readU16(payload, regOffset(35211)) / 10.0

        val calculatedHouse = pvTotal + batP - activePowerW
        val houseConsumptionW = max(0, calculatedHouse)

        return RunningData(
            timestamp = timestamp,
            pvTotalW = pvTotal,
            pv1W = pv1W,
            pv2W = pv2W,
            pv3W = pv3W,
            pv4W = pv4W,
            pv1V = pv1V,
            pv2V = pv2V,
            pv3V = pv3V,
            gridL1V = gridL1V,
            gridL2V = gridL2V,
            gridL3V = gridL3V,
            gridL1W = gridL1W,
            gridL2W = gridL2W,
            gridL3W = gridL3W,
            activePowerW = activePowerW,
            backupTotalW = max(0, backupTotalW),
            loadTotalW = max(0, loadTotalW),
            houseConsumptionW = houseConsumptionW,
            inverterTempC = inverterTempC,
            batteryVoltageV = batV,
            batteryCurrentA = batI,
            batteryPowerW = batP,
            batteryMode = batMode,
            workMode = workMode,
            todayPvKwh = todayPv,
            todayGridExportKwh = todayExp,
            todayGridImportKwh = todayImp,
            todayLoadKwh = todayLoad,
            todayBatteryChargeKwh = todayBatCharge,
            todayBatteryDischargeKwh = todayBatDischarge,
        )
    }

    data class BatteryInfo(
        val socPercent: Int,
        val sohPercent: Int,
        val temperatureC: Double?,
        val chargeLimitA: Int,
        val dischargeLimitA: Int,
        val maxCellTempC: Double? = null,
        val minCellTempC: Double? = null,
        val maxCellVoltageV: Double? = null,
        val minCellVoltageV: Double? = null,
    )

    /**
     * Parses battery block starting at register 37000 (0x9088), count 24 (0x18) = 48 bytes.
     */
    fun parseBatteryInfo(payload: ByteArray): BatteryInfo {
        require(payload.size >= 18) { "Battery info payload too short: ${payload.size}" }
        fun regOffset(reg: Int): Int = (reg - 37000) * 2

        val temp = readTemp(payload, regOffset(37003))
        val chargeLimit = readU16(payload, regOffset(37004))
        val dischargeLimit = readU16(payload, regOffset(37005))
        val soc = readU16(payload, regOffset(37007)).coerceIn(0, 100)
        val soh = readU16(payload, regOffset(37008)).coerceIn(0, 100)

        val hasCellRegs = payload.size >= 48
        val maxCellTemp = if (hasCellRegs) readTemp(payload, regOffset(37020)) else null
        val minCellTemp = if (hasCellRegs) readTemp(payload, regOffset(37021)) else null
        val maxCellV = if (hasCellRegs) readCellVoltage(payload, regOffset(37022)) else null
        val minCellV = if (hasCellRegs) readCellVoltage(payload, regOffset(37023)) else null

        return BatteryInfo(
            socPercent = soc,
            sohPercent = soh,
            temperatureC = temp,
            chargeLimitA = chargeLimit,
            dischargeLimitA = dischargeLimit,
            maxCellTempC = maxCellTemp,
            minCellTempC = minCellTemp,
            maxCellVoltageV = maxCellV,
            minCellVoltageV = minCellV,
        )
    }

    fun readU16(data: ByteArray, offset: Int): Int {
        val value = ((data[offset].toInt() and 0xFF) shl 8) or (data[offset + 1].toInt() and 0xFF)
        return if (value == 0xFFFF) 0 else value
    }

    fun readS16(data: ByteArray, offset: Int): Int =
        (((data[offset].toInt() and 0xFF) shl 8) or (data[offset + 1].toInt() and 0xFF)).toShort().toInt()

    fun readU32(data: ByteArray, offset: Int): Int {
        val b0 = data[offset].toLong() and 0xFF
        val b1 = data[offset + 1].toLong() and 0xFF
        val b2 = data[offset + 2].toLong() and 0xFF
        val b3 = data[offset + 3].toLong() and 0xFF
        val value = (b0 shl 24) or (b1 shl 16) or (b2 shl 8) or b3
        return if (value == 0xFFFFFFFFL) 0 else value.toInt()
    }

    fun readS32(data: ByteArray, offset: Int): Int =
        ((data[offset].toInt() and 0xFF) shl 24) or
            ((data[offset + 1].toInt() and 0xFF) shl 16) or
            ((data[offset + 2].toInt() and 0xFF) shl 8) or
            (data[offset + 3].toInt() and 0xFF)

    fun readVoltage(data: ByteArray, offset: Int): Double {
        val raw = ((data[offset].toInt() and 0xFF) shl 8) or (data[offset + 1].toInt() and 0xFF)
        return if (raw == 0xFFFF) 0.0 else raw / 10.0
    }

    /** GoodWe BMS cell voltage (registers 37022-37023) is encoded in millivolts (raw / 1000.0 V). */
    fun readCellVoltage(data: ByteArray, offset: Int): Double? {
        val raw = ((data[offset].toInt() and 0xFF) shl 8) or (data[offset + 1].toInt() and 0xFF)
        if (raw == 0 || raw == 0xFFFF) return null
        val volts = raw / 1000.0
        return if (volts in 1.5..5.0) volts else null
    }

    fun readTemp(data: ByteArray, offset: Int): Double? {
        val raw = readS16(data, offset)
        return if (raw == -1 || raw == 32767) null else raw / 10.0
    }

    fun decodeAscii(data: ByteArray, offset: Int, length: Int): String {
        val slice = data.copyOfRange(offset, (offset + length).coerceAtMost(data.size))
        if (slice.all { (it.toInt() and 0xFF) == 0xFF || it.toInt() == 0 }) return ""
        return slice
            .filter { it in 32..126 }
            .map { it.toInt().toChar() }
            .joinToString("")
            .trim()
    }

    /**
     * Encodes a local date/time into the 6-byte payload for GoodWe register 45200 (3 registers).
     */
    fun encodeInverterTime(time: LocalDateTime): ByteArray = byteArrayOf(
        (time.year - 2000).coerceIn(0, 99).toByte(),
        time.monthValue.toByte(),
        time.dayOfMonth.toByte(),
        time.hour.toByte(),
        time.minute.toByte(),
        time.second.toByte(),
    )

    fun parseInverterTimestamp(timestamp: String): LocalDateTime? =
        runCatching { LocalDateTime.parse(timestamp, TIMESTAMP_FORMATTER) }.getOrNull()

    fun clockDriftMinutes(
        timestamp: String,
        referenceNow: LocalDateTime = LocalDateTime.now(),
    ): Long? {
        val parsed = parseInverterTimestamp(timestamp) ?: return null
        return Duration.between(parsed, referenceNow).abs().toMinutes()
    }

    fun formatHexWords(bytes: ByteArray): String {
        if (bytes.isEmpty()) return ""
        val sb = StringBuilder()
        for (i in bytes.indices) {
            if (i > 0 && i % 2 == 0) sb.append(' ')
            sb.append("%02X".format(bytes[i].toInt() and 0xFF))
        }
        return sb.toString()
    }
}
