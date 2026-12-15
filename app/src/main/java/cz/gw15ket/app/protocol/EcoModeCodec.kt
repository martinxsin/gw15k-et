package cz.gw15ket.app.protocol

import kotlin.math.abs

/**
 * Binary encoder/decoder for GoodWe Eco Mode V1 (8 bytes / 4 regs) and Eco Mode V2 (12 bytes / 6 regs),
 * including platform 745 (GW15K-ET) 10x power scaling and 0xF9/0x06 schedule type flags.
 */
object EcoModeCodec {
    // Eco Mode V1 register offsets (4 groups x 4 registers)
    val V1_SLOT_OFFSETS = intArrayOf(47515, 47519, 47523, 47527)
    val V1_SWITCH_OFFSETS = intArrayOf(47518, 47522, 47526, 47530)

    // Eco Mode V2 register offsets (ARM FW 19+, 4 groups x 6 registers)
    val V2_SLOT_OFFSETS = intArrayOf(47547, 47553, 47559, 47565)
    val V2_SWITCH_OFFSETS = intArrayOf(47549, 47555, 47561, 47567)

    fun decodeV2(index: Int, bytes: ByteArray, is745Platform: Boolean): EcoModeSlot {
        require(bytes.size >= 12) { "EcoModeV2 vyžaduje 12 bajtů, má ${bytes.size}" }
        val startH = bytes[0].toInt() // signed
        val startM = bytes[1].toInt()
        val endH = bytes[2].toInt()
        val endM = bytes[3].toInt()
        val onOffSigned = bytes[4].toInt()
        val dayBits = bytes[5].toInt() and 0x7F
        val rawPower = ((bytes[6].toInt() shl 8) or (bytes[7].toInt() and 0xFF)).toShort().toInt()
        val rawSoc = ((bytes[8].toInt() shl 8) or (bytes[9].toInt() and 0xFF)).toShort().toInt()
        val monthBits = ((bytes[10].toInt() and 0xFF) shl 8) or (bytes[11].toInt() and 0xFF)

        val detectedType = ScheduleType.detect(onOffSigned)
        val effectiveType = when {
            detectedType == ScheduleType.ECO_MODE || detectedType == ScheduleType.ECO_MODE_745 -> detectedType
            is745Platform -> ScheduleType.ECO_MODE_745
            else -> ScheduleType.ECO_MODE
        }

        val isUnset = startH == 48 || startH == -1 || endH == 48 || endH == -1 ||
            detectedType == ScheduleType.NOT_SET ||
            startH !in 0..23 || endH !in 0..23 || startM !in 0..59 || endM !in 0..59

        if (isUnset) {
            return EcoModeSlot.empty(index, is745Platform)
        }

        val enabled = ScheduleType.isEnabledByte(onOffSigned)
        val decodedPower = effectiveType.decodePower(rawPower)
        val mode = if (decodedPower <= 0) SlotMode.CHARGE else SlotMode.DISCHARGE
        val powerPct = abs(decodedPower).coerceIn(1, 100)
        val soc = rawSoc.coerceIn(10, 100)

        return EcoModeSlot(
            index = index,
            enabled = enabled,
            startHour = startH,
            startMinute = startM,
            endHour = endH,
            endMinute = endM,
            daysMask = if (dayBits == 0) GoodWeDays.ALL_DAYS else dayBits,
            mode = mode,
            powerPercent = powerPct,
            targetSoc = soc,
            scheduleType = effectiveType,
            isEmpty = false,
            monthBits = monthBits,
        )
    }

    fun encodeV2(slot: EcoModeSlot, is745Platform: Boolean): ByteArray {
        // Platform 745 (GW15K-ET) MUST always write ECO_MODE_745 (0xF9/0x06, 10x power, 0x0FFF months).
        // Never keep a stale ScheduleType.ECO_MODE read from an uninitialized or legacy slot.
        val type = if (is745Platform) ScheduleType.ECO_MODE_745 else ScheduleType.ECO_MODE

        if (slot.isEmpty) {
            return encodeV2Off(type)
        }

        val signedPowerPercent = if (slot.mode == SlotMode.CHARGE) {
            -abs(slot.powerPercent.coerceIn(1, 100))
        } else {
            abs(slot.powerPercent.coerceIn(1, 100))
        }
        val encodedPower = type.encodePower(signedPowerPercent)
        val soc = slot.targetSoc.coerceIn(10, 100)
        val onOffByte = if (slot.enabled) type.enabledByte() else type.disabledByte()
        val daysByte = if (slot.enabled && (slot.daysMask and 0x7F) == 0) {
            GoodWeDays.ALL_DAYS
        } else {
            slot.daysMask and 0x7F
        }
        val monthBits = if (type == ScheduleType.ECO_MODE_745) 0x0FFF else 0x0000

        return byteArrayOf(
            slot.startHour.coerceIn(0, 23).toByte(),
            slot.startMinute.coerceIn(0, 59).toByte(),
            slot.endHour.coerceIn(0, 23).toByte(),
            slot.endMinute.coerceIn(0, 59).toByte(),
            onOffByte.toByte(),
            daysByte.toByte(),
            ((encodedPower ushr 8) and 0xFF).toByte(),
            (encodedPower and 0xFF).toByte(),
            ((soc ushr 8) and 0xFF).toByte(),
            (soc and 0xFF).toByte(),
            ((monthBits ushr 8) and 0xFF).toByte(),
            (monthBits and 0xFF).toByte(),
        )
    }

    fun encodeV2Off(type: ScheduleType): ByteArray {
        val power = type.encodePower(100)
        return byteArrayOf(
            0x30, 0x00, // 48:00 (unset marker)
            0x30, 0x00, // 48:00
            type.disabledByte().toByte(),
            0x00,
            ((power ushr 8) and 0xFF).toByte(),
            (power and 0xFF).toByte(),
            0x00, 0x64, // 100% SoC
            0x00, 0x00, // months = 0
        )
    }

    fun decodeV1(index: Int, bytes: ByteArray): EcoModeSlot {
        require(bytes.size >= 8) { "EcoModeV1 vyžaduje 8 bajtů, má ${bytes.size}" }
        val startH = bytes[0].toInt()
        val startM = bytes[1].toInt()
        val endH = bytes[2].toInt()
        val endM = bytes[3].toInt()
        val rawPower = ((bytes[4].toInt() shl 8) or (bytes[5].toInt() and 0xFF)).toShort().toInt()
        val onOffSigned = bytes[6].toInt()
        val dayBits = bytes[7].toInt() and 0x7F

        val isUnset = startH == 48 || endH == 48 ||
            startH !in 0..23 || endH !in 0..23 || startM !in 0..59 || endM !in 0..59

        if (isUnset) {
            return EcoModeSlot.empty(index, is745Platform = false)
        }

        val enabled = onOffSigned != 0
        val mode = if (rawPower <= 0) SlotMode.CHARGE else SlotMode.DISCHARGE
        val powerPct = abs(rawPower).coerceIn(1, 100)

        return EcoModeSlot(
            index = index,
            enabled = enabled,
            startHour = startH,
            startMinute = startM,
            endHour = endH,
            endMinute = endM,
            daysMask = if (dayBits == 0) GoodWeDays.ALL_DAYS else dayBits,
            mode = mode,
            powerPercent = powerPct,
            targetSoc = 100,
            scheduleType = ScheduleType.ECO_MODE,
            isEmpty = false,
        )
    }

    fun encodeV1(slot: EcoModeSlot): ByteArray {
        if (slot.isEmpty) {
            return byteArrayOf(0x30, 0x00, 0x30, 0x00, 0x00, 0x64, 0x00, 0x00)
        }
        val signedPower = if (slot.mode == SlotMode.CHARGE) {
            -abs(slot.powerPercent.coerceIn(1, 100))
        } else {
            abs(slot.powerPercent.coerceIn(1, 100))
        }
        val onOffByte = if (slot.enabled) 0xFF else 0x00
        val daysByte = if (slot.enabled && (slot.daysMask and 0x7F) == 0) {
            GoodWeDays.ALL_DAYS
        } else {
            slot.daysMask and 0x7F
        }

        return byteArrayOf(
            slot.startHour.coerceIn(0, 23).toByte(),
            slot.startMinute.coerceIn(0, 59).toByte(),
            slot.endHour.coerceIn(0, 23).toByte(),
            slot.endMinute.coerceIn(0, 59).toByte(),
            ((signedPower ushr 8) and 0xFF).toByte(),
            (signedPower and 0xFF).toByte(),
            onOffByte.toByte(),
            daysByte.toByte(),
        )
    }

    fun encodeSlot(slot: EcoModeSlot, hasEcoModeV2: Boolean, is745Platform: Boolean): ByteArray =
        if (hasEcoModeV2) encodeV2(slot, is745Platform) else encodeV1(slot)

    fun decodeSlot(index: Int, bytes: ByteArray, hasEcoModeV2: Boolean, is745Platform: Boolean): EcoModeSlot =
        if (hasEcoModeV2) decodeV2(index, bytes, is745Platform) else decodeV1(index, bytes)

    fun create24x7ChargeSlot(
        powerPercent: Int,
        targetSoc: Int,
        is745Platform: Boolean,
    ): EcoModeSlot = EcoModeSlot(
        index = 0,
        enabled = true,
        startHour = 0,
        startMinute = 0,
        endHour = 23,
        endMinute = 59,
        daysMask = GoodWeDays.ALL_DAYS,
        mode = SlotMode.CHARGE,
        powerPercent = powerPercent.coerceIn(1, 100),
        targetSoc = targetSoc.coerceIn(10, 100),
        scheduleType = if (is745Platform) ScheduleType.ECO_MODE_745 else ScheduleType.ECO_MODE,
        isEmpty = false,
    )
}
