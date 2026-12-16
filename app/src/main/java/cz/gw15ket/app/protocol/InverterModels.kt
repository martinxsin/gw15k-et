package cz.gw15ket.app.protocol

import kotlin.math.abs

data class DeviceInfo(
    val modelName: String,
    val serialNumber: String,
    val ratedPowerW: Int,
    val acOutputType: Int,
    val dsp1Version: Int,
    val dsp2Version: Int,
    val armVersion: Int,
    val firmware: String,
    val armFirmware: String,
    val is745Platform: Boolean,
    val hasEcoModeV2: Boolean,
    val hasFastCharging: Boolean,
    val hasEcoModeEnableSwitch: Boolean = false,
) {
    val displayModel: String
        get() = when {
            modelName.isNotBlank() -> modelName
            ratedPowerW > 0 -> "GW${ratedPowerW / 1000}K-ET"
            else -> "GoodWe ET"
        }

    val ratedPowerKw: Double
        get() = if (ratedPowerW > 0) ratedPowerW / 1000.0 else 15.0
}

enum class OperationMode(val code: Int, val labelCz: String, val descriptionCz: String) {
    GENERAL(0, "Obecný (vlastní spotřeba)", "Standardní režim – FVE napájí dům a přebytky ukládá do baterie"),
    OFF_GRID(1, "Ostrovní (Off-Grid)", "Provoz bez připojení k distribuční síti"),
    BACKUP(2, "Záložní (Backup)", "Udržuje baterii nabitou pro případ výpadku sítě"),
    ECO(3, "Eco (časové plány)", "Řídí nabíjení a vybíjení podle uložených časových slotů"),
    PEAK_SHAVING(4, "Peak Shaving", "Omezuje špičkový odběr ze sítě"),
    SELF_USE(5, "Vlastní spotřeba", "Optimalizace vlastní spotřeby (platforma 745)"),
    ECO_CHARGE(98, "Ruční nabíjení (Eco)", "Aktivní vynucené nabíjení ze sítě přes Eco slot"),
    ECO_DISCHARGE(99, "Ruční vybíjení (Eco)", "Aktivní vynucené vybíjení přes Eco slot");

    companion object {
        fun fromCode(code: Int): OperationMode = entries.firstOrNull { it.code == code } ?: GENERAL
    }
}

enum class BatteryMode(val code: Int, val labelCz: String) {
    NO_BATTERY(0, "Bez baterie"),
    STANDBY(1, "Pohotovost"),
    DISCHARGE(2, "Vybíjení"),
    CHARGE(3, "Nabíjení"),
    TO_BE_CHARGED(4, "Čeká na nabíjení"),
    TO_BE_DISCHARGED(5, "Čeká na vybíjení");

    companion object {
        fun fromCode(code: Int): BatteryMode = entries.firstOrNull { it.code == code } ?: STANDBY
    }
}

enum class WorkMode(val code: Int, val labelCz: String) {
    WAIT(0, "Čekání"),
    NORMAL_ON_GRID(1, "Normální (On-Grid)"),
    NORMAL_OFF_GRID(2, "Ostrovní (Off-Grid)"),
    FAULT(3, "Porucha"),
    FLASH(4, "Aktualizace"),
    CHECK(5, "Kontrola");

    companion object {
        fun fromCode(code: Int): WorkMode = entries.firstOrNull { it.code == code } ?: WAIT
    }
}

enum class SlotMode(val labelCz: String) {
    CHARGE("Nabíjení ze sítě"),
    DISCHARGE("Vybíjení baterie")
}

/**
 * GoodWe EcoMode V2 schedule type encoding (matches marcelblijleven/goodwe ScheduleType).
 *
 * Platform 745 (including GW15K-ET / ETT / EUB models) uses ECO_MODE_745 (code 6):
 *  - enabled on_off byte = 255 - 6 = 249 (signed -7, 0xF9)
 *  - disabled on_off byte = 6 (0x06)
 *  - power register scaled by 10x (e.g., 50% -> 500, -500 for charging)
 *  - months bitmask = 0x0FFF (all 12 months)
 */
enum class ScheduleType(val code: Int) {
    ECO_MODE(0),
    DRY_CONTACT_LOAD(1),
    DRY_CONTACT_SMART_LOAD(2),
    PEAK_SHAVING(3),
    BACKUP_MODE(4),
    SMART_CHARGE_MODE(5),
    ECO_MODE_745(6),
    NOT_SET(85);

    fun enabledByte(): Int = (255 - code) and 0xFF

    fun disabledByte(): Int = code and 0xFF

    fun encodePower(percent: Int): Int = when (this) {
        ECO_MODE_745 -> percent * 10
        PEAK_SHAVING -> percent / 10
        else -> percent
    }

    fun decodePower(raw: Int): Int = when (this) {
        ECO_MODE_745 -> raw / 10
        PEAK_SHAVING -> raw * 10
        NOT_SET -> if (raw in -100..100) raw else raw / 10
        else -> raw
    }

    fun isInRange(raw: Int): Boolean = when (this) {
        ECO_MODE -> raw in -100..100
        ECO_MODE_745 -> raw in -1000..1000
        PEAK_SHAVING -> raw in -10000..10000
        else -> raw in -1000..1000
    }

    companion object {
        fun detect(signedOnOff: Int): ScheduleType = when (signedOnOff) {
            0, -1 -> ECO_MODE
            1, -2 -> DRY_CONTACT_LOAD
            2, -3 -> DRY_CONTACT_SMART_LOAD
            3, -4 -> PEAK_SHAVING
            4, -5 -> BACKUP_MODE
            5, -6 -> SMART_CHARGE_MODE
            6, -7 -> ECO_MODE_745
            85 -> NOT_SET
            else -> ECO_MODE
        }

        fun isEnabledByte(signedOnOff: Int): Boolean = signedOnOff in -9..-1
    }
}

/**
 * Day-of-week bitmask used by GoodWe inverters:
 * bit 0 = Sun (Ne), bit 1 = Mon (Po), bit 2 = Tue (Út), bit 3 = Wed (St),
 * bit 4 = Thu (Čt), bit 5 = Fri (Pá), bit 6 = Sat (So).
 */
object GoodWeDays {
    const val SUN = 1 shl 0 // 0x01
    const val MON = 1 shl 1 // 0x02
    const val TUE = 1 shl 2 // 0x04
    const val WED = 1 shl 3 // 0x08
    const val THU = 1 shl 4 // 0x10
    const val FRI = 1 shl 5 // 0x20
    const val SAT = 1 shl 6 // 0x40

    const val ALL_DAYS = 0x7F
    const val WEEKDAYS = MON or TUE or WED or THU or FRI // 0x3E
    const val WEEKEND = SAT or SUN // 0x41

    val ORDERED_CZECH: List<Pair<Int, String>> = listOf(
        MON to "Po",
        TUE to "Út",
        WED to "St",
        THU to "Čt",
        FRI to "Pá",
        SAT to "So",
        SUN to "Ne",
    )

    fun formatCzech(mask: Int): String {
        val clean = mask and 0x7F
        return when (clean) {
            0 -> "Žádné dny"
            ALL_DAYS -> "Každý den"
            WEEKDAYS -> "Po–Pá (všední dny)"
            WEEKEND -> "So–Ne (víkend)"
            else -> ORDERED_CZECH.filter { (bit, _) -> (clean and bit) != 0 }
                .joinToString(", ") { it.second }
        }
    }
}

data class EcoModeSlot(
    val index: Int, // 0..3 (Slot 1..4)
    val enabled: Boolean,
    val startHour: Int,
    val startMinute: Int,
    val endHour: Int,
    val endMinute: Int,
    val daysMask: Int,
    val mode: SlotMode,
    val powerPercent: Int, // 1..100
    val targetSoc: Int, // 10..100 (used in EcoMode V2)
    val scheduleType: ScheduleType = ScheduleType.ECO_MODE_745,
    val isEmpty: Boolean = false,
    val monthBits: Int = if (scheduleType == ScheduleType.ECO_MODE_745) 0x0FFF else 0x0000,
) {
    val slotNumber: Int get() = index + 1

    fun needsPlatform745FormatFix(is745Platform: Boolean): Boolean =
        is745Platform && !isEmpty && (scheduleType != ScheduleType.ECO_MODE_745 || (monthBits and 0x0FFF) == 0)

    fun formatTimeRange(): String =
        "%02d:%02d – %02d:%02d".format(startHour, startMinute, endHour, endMinute)

    fun isOvernight(): Boolean {
        val startTotal = startHour * 60 + startMinute
        val endTotal = endHour * 60 + endMinute
        return startTotal >= endTotal
    }

    fun estimatedPowerKw(ratedPowerW: Int): Double {
        val ratedKw = if (ratedPowerW > 0) ratedPowerW / 1000.0 else 15.0
        return ratedKw * (powerPercent / 100.0)
    }

    fun is24x7Charge(): Boolean =
        enabled &&
            mode == SlotMode.CHARGE &&
            startHour == 0 && startMinute == 0 &&
            endHour == 23 && endMinute == 59 &&
            (daysMask and 0x7F) == GoodWeDays.ALL_DAYS

    fun is24x7Discharge(): Boolean =
        enabled &&
            mode == SlotMode.DISCHARGE &&
            startHour == 0 && startMinute == 0 &&
            endHour == 23 && endMinute == 59 &&
            (daysMask and 0x7F) == GoodWeDays.ALL_DAYS

    companion object {
        fun defaultNightCharge(
            index: Int,
            is745Platform: Boolean,
            enabled: Boolean = true,
        ): EcoModeSlot = EcoModeSlot(
            index = index,
            enabled = enabled,
            startHour = 1,
            startMinute = 0,
            endHour = 5,
            endMinute = 0,
            daysMask = GoodWeDays.ALL_DAYS,
            mode = SlotMode.CHARGE,
            powerPercent = 50,
            targetSoc = 90,
            scheduleType = if (is745Platform) ScheduleType.ECO_MODE_745 else ScheduleType.ECO_MODE,
            isEmpty = false,
        )

        fun empty(index: Int, is745Platform: Boolean): EcoModeSlot = EcoModeSlot(
            index = index,
            enabled = false,
            startHour = 1,
            startMinute = 0,
            endHour = 5,
            endMinute = 0,
            daysMask = GoodWeDays.ALL_DAYS,
            mode = SlotMode.CHARGE,
            powerPercent = 50,
            targetSoc = 90,
            scheduleType = if (is745Platform) ScheduleType.ECO_MODE_745 else ScheduleType.ECO_MODE,
            isEmpty = true,
        )
    }
}

data class InverterSnapshot(
    val timestamp: String,
    val deviceInfo: DeviceInfo,
    // PV
    val pvTotalW: Int,
    val pv1W: Int,
    val pv2W: Int,
    val pv3W: Int,
    val pv4W: Int,
    val pv1V: Double,
    val pv2V: Double,
    val pv3V: Double,
    // Battery (GoodWe ET convention: negative = charging, positive = discharging)
    val batterySocPercent: Int,
    val batterySohPercent: Int,
    val batteryPowerW: Int,
    val batteryVoltageV: Double,
    val batteryCurrentA: Double,
    val batteryTempC: Double?,
    val batteryMode: BatteryMode,
    // Grid (GoodWe ET active_power: positive = exporting, negative = importing)
    val gridPowerW: Int,
    val gridL1W: Int,
    val gridL2W: Int,
    val gridL3W: Int,
    val gridL1V: Double,
    val gridL2V: Double,
    val gridL3V: Double,
    // Load
    val houseConsumptionW: Int,
    val backupLoadW: Int,
    // Inverter status
    val workMode: WorkMode,
    val operationMode: OperationMode,
    val inverterTempC: Double?,
    // Daily energy totals (kWh)
    val todayPvKwh: Double,
    val todayBatteryChargeKwh: Double,
    val todayBatteryDischargeKwh: Double,
    val todayGridImportKwh: Double,
    val todayGridExportKwh: Double,
    val todayLoadKwh: Double,
    // Control & settings
    val ecoSlots: List<EcoModeSlot>,
    val minSocOnGridPercent: Int,
    val minSocOffGridPercent: Int,
    val fastChargingEnabled: Boolean,
    val fastChargingSoc: Int,
    val fastChargingPowerPercent: Int,
    val fastChargingRawValue: Int = if (fastChargingEnabled) 1 else 0,
    val workModeRawValue: Int = operationMode.code,
    val minSocOnGridRaw: Int = minSocOnGridPercent,
    val ecoModeEnableRawValue: Int? = null,
    val slot1RawHex: String = "",
    val batteryCapacityAh: Int = 0,
    val batteryMaxCellVoltageV: Double? = null,
    val batteryMinCellVoltageV: Double? = null,
    val batteryMaxCellTempC: Double? = null,
    val batteryMinCellTempC: Double? = null,
) {
    val isBatteryCharging: Boolean get() = batteryPowerW < -20 || batteryMode == BatteryMode.CHARGE
    val isBatteryDischarging: Boolean get() = batteryPowerW > 20 || batteryMode == BatteryMode.DISCHARGE
    val batteryPowerAbsW: Int get() = abs(batteryPowerW)

    val isGridImporting: Boolean get() = gridPowerW < -50
    val isGridExporting: Boolean get() = gridPowerW > 50
    val gridPowerAbsW: Int get() = abs(gridPowerW)

    val batteryCellDeltaMv: Int?
        get() = if (batteryMaxCellVoltageV != null && batteryMinCellVoltageV != null) {
            kotlin.math.round((batteryMaxCellVoltageV - batteryMinCellVoltageV) * 1000.0).toInt().coerceAtLeast(0)
        } else {
            null
        }

    val isManualChargingActive: Boolean
        get() = operationMode == OperationMode.ECO_CHARGE ||
            (fastChargingEnabled && !isBatteryDischarging &&
                (isBatteryCharging ||
                    batteryMode == BatteryMode.TO_BE_CHARGED ||
                    (batteryMode == BatteryMode.STANDBY && batterySocPercent >= fastChargingSoc)))

    /**
     * On GoodWe platform 745 (GW15K-ET), Eco schedules execute ONLY when both
     * work_mode (47000) == ECO (3) AND eco_mode_enable (47612) == 1.
     */
    val isEcoScheduleEngineActive: Boolean
        get() {
            val inEcoOpMode = operationMode == OperationMode.ECO ||
                operationMode == OperationMode.ECO_CHARGE ||
                operationMode == OperationMode.ECO_DISCHARGE
            return if (ecoModeEnableRawValue != null) {
                inEcoOpMode && ecoModeEnableRawValue == 1
            } else {
                inEcoOpMode
            }
        }

    /** True when work_mode is ECO (3), but platform-745 global Eco switch (47612) is still 0. */
    val isEcoSwitchMissing: Boolean
        get() = (operationMode == OperationMode.ECO ||
            operationMode == OperationMode.ECO_CHARGE ||
            operationMode == OperationMode.ECO_DISCHARGE) &&
            ecoModeEnableRawValue == 0

    /** True when any non-empty slot on a platform-745 inverter still uses legacy 205 encoding (0xFF / months 0x0000). */
    val hasLegacyFormatSlotOn745: Boolean
        get() = ecoSlots.any { it.needsPlatform745FormatFix(deviceInfo.is745Platform) }

    val activeEcoSlotCount: Int
        get() = ecoSlots.count { it.enabled && !it.isEmpty }

    /** Auto-estimated nominal battery capacity (kWh) from reg 45350 (Ah) * live voltage. */
    val autoBatteryCapacityKwh: Double?
        get() = if (batteryCapacityAh in 10..600 && batteryVoltageV >= 40.0) {
            (batteryCapacityAh * batteryVoltageV) / 1000.0
        } else {
            null
        }

    /** Finds any currently active enabled Eco slot (charge or discharge) for the given date/time. */
    fun findActiveEcoSlot(
        now: java.time.LocalDateTime =
            GoodWeDataParser.parseInverterTimestamp(timestamp) ?: java.time.LocalDateTime.now(),
    ): EcoModeSlot? {
        if (!isEcoScheduleEngineActive) return null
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

    /** Finds an active enabled CHARGE Eco slot matching the given local date/time. */
    fun findActiveChargeEcoSlot(now: java.time.LocalDateTime): EcoModeSlot? =
        findActiveEcoSlot(now)?.takeIf { it.mode == SlotMode.CHARGE }

    /**
     * Estimates remaining charging time to reach the active target SoC:
     * - Manual Fast Charging -> fastChargingSoc
     * - Active Eco Charge schedule -> active slot's targetSoc
     * - General PV charging -> 100 %
     */
    fun estimateChargingEta(
        configuredCapacityKwh: Double,
        referenceNow: java.time.LocalDateTime =
            GoodWeDataParser.parseInverterTimestamp(timestamp) ?: java.time.LocalDateTime.now(),
    ): ChargingEta? {
        if (!isBatteryCharging) return null

        val activeEcoSlot = findActiveChargeEcoSlot(referenceNow)
        val (targetSoc, sourceLabel, slotEndTime) = when {
            operationMode == OperationMode.ECO_CHARGE -> {
                val s1 = ecoSlots.firstOrNull()
                Triple(s1?.targetSoc ?: fastChargingSoc, "ruční nabíjení", null)
            }
            isManualChargingActive -> Triple(fastChargingSoc, "ruční nabíjení", null)
            activeEcoSlot != null -> Triple(
                activeEcoSlot.targetSoc,
                "noční plán",
                "%02d:%02d".format(activeEcoSlot.endHour, activeEcoSlot.endMinute),
            )
            else -> Triple(100, "plné nabití", null)
        }

        val capacityKwh = when {
            configuredCapacityKwh > 0.5 -> configuredCapacityKwh
            else -> autoBatteryCapacityKwh
        }
        val isAutoCapacity = configuredCapacityKwh <= 0.5 && capacityKwh != null

        if (batterySocPercent >= targetSoc) {
            return ChargingEta(
                targetSoc = targetSoc,
                remainingMinutes = 0L,
                remainingKwh = 0.0,
                capacityKwh = capacityKwh,
                isAutoCapacity = isAutoCapacity,
                estimatedFinishTime = null,
                sourceLabel = sourceLabel,
                slotEndTime = slotEndTime,
                isReached = true,
            )
        }

        if (capacityKwh == null || batteryPowerAbsW < 100) {
            return ChargingEta(
                targetSoc = targetSoc,
                remainingMinutes = null,
                remainingKwh = capacityKwh?.let { it * (targetSoc - batterySocPercent) / 100.0 },
                capacityKwh = capacityKwh,
                isAutoCapacity = isAutoCapacity,
                estimatedFinishTime = null,
                sourceLabel = sourceLabel,
                slotEndTime = slotEndTime,
                isReached = false,
            )
        }

        val remainingKwh = capacityKwh * (targetSoc - batterySocPercent) / 100.0
        val powerKw = batteryPowerAbsW / 1000.0
        val remainingMinutes = kotlin.math.round((remainingKwh / powerKw) * 60.0).toLong().coerceAtLeast(1L)
        val finishTime = referenceNow.plusMinutes(remainingMinutes)
        val finishFormatted = "%02d:%02d".format(finishTime.hour, finishTime.minute)

        return ChargingEta(
            targetSoc = targetSoc,
            remainingMinutes = remainingMinutes,
            remainingKwh = remainingKwh,
            capacityKwh = capacityKwh,
            isAutoCapacity = isAutoCapacity,
            estimatedFinishTime = finishFormatted,
            sourceLabel = sourceLabel,
            slotEndTime = slotEndTime,
            isReached = false,
        )
    }

    /**
     * Estimates how long the battery will last at the current discharge power down to minSocOnGridPercent.
     */
    fun estimateDischargingEta(
        configuredCapacityKwh: Double,
        referenceNow: java.time.LocalDateTime =
            GoodWeDataParser.parseInverterTimestamp(timestamp) ?: java.time.LocalDateTime.now(),
    ): DischargingEta? {
        if (!isBatteryDischarging) return null

        val minSoc = minSocOnGridPercent.coerceIn(5, 95)
        val capacityKwh = when {
            configuredCapacityKwh > 0.5 -> configuredCapacityKwh
            else -> autoBatteryCapacityKwh
        }
        val isAutoCapacity = configuredCapacityKwh <= 0.5 && capacityKwh != null

        if (batterySocPercent <= minSoc) {
            return DischargingEta(
                minSoc = minSoc,
                remainingMinutes = 0L,
                usableKwh = 0.0,
                capacityKwh = capacityKwh,
                isAutoCapacity = isAutoCapacity,
                estimatedEmptyTime = null,
                isAtMinimum = true,
            )
        }

        if (capacityKwh == null || batteryPowerAbsW < 50) {
            return DischargingEta(
                minSoc = minSoc,
                remainingMinutes = null,
                usableKwh = capacityKwh?.let { it * (batterySocPercent - minSoc) / 100.0 },
                capacityKwh = capacityKwh,
                isAutoCapacity = isAutoCapacity,
                estimatedEmptyTime = null,
                isAtMinimum = false,
            )
        }

        val usableKwh = capacityKwh * (batterySocPercent - minSoc) / 100.0
        val powerKw = batteryPowerAbsW / 1000.0
        val remainingMinutes = kotlin.math.round((usableKwh / powerKw) * 60.0).toLong().coerceAtLeast(1L)
        val emptyTime = referenceNow.plusMinutes(remainingMinutes)
        val emptyFormatted = "%02d:%02d".format(emptyTime.hour, emptyTime.minute)

        return DischargingEta(
            minSoc = minSoc,
            remainingMinutes = remainingMinutes,
            usableKwh = usableKwh,
            capacityKwh = capacityKwh,
            isAutoCapacity = isAutoCapacity,
            estimatedEmptyTime = emptyFormatted,
            isAtMinimum = false,
        )
    }
}

data class ChargingEta(
    val targetSoc: Int,
    val remainingMinutes: Long?,
    val remainingKwh: Double?,
    val capacityKwh: Double?,
    val isAutoCapacity: Boolean,
    val estimatedFinishTime: String?,
    val sourceLabel: String,
    val slotEndTime: String?,
    val isReached: Boolean,
)

data class DischargingEta(
    val minSoc: Int,
    val remainingMinutes: Long?,
    val usableKwh: Double?,
    val capacityKwh: Double?,
    val isAutoCapacity: Boolean,
    val estimatedEmptyTime: String?,
    val isAtMinimum: Boolean,
)

data class DiscoveredInverter(
    val ip: String,
    val mac: String,
    val name: String,
)
