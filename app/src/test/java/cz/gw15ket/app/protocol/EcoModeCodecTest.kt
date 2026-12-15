package cz.gw15ket.app.protocol

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class EcoModeCodecTest {

    private fun ByteArray.toHex(): String = joinToString("") { "%02x".format(it) }

    @Test
    fun roundTripPlatform745NightChargeSlot() {
        // GW15K-ET (platform 745): 01:00 - 05:00, Mon-Fri, 50% charge (-500 raw), target SoC 90%
        val slot = EcoModeSlot(
            index = 0,
            enabled = true,
            startHour = 1,
            startMinute = 0,
            endHour = 5,
            endMinute = 0,
            daysMask = GoodWeDays.WEEKDAYS,
            mode = SlotMode.CHARGE,
            powerPercent = 50,
            targetSoc = 90,
            scheduleType = ScheduleType.ECO_MODE_745,
            isEmpty = false,
        )

        val encoded = EcoModeCodec.encodeV2(slot, is745Platform = true)
        assertEquals(12, encoded.size)
        // 01:00 -> 01 00; 05:00 -> 05 00; on_off = 255-6 = 0xF9; days = 0x3E; power = -500 = 0xFE0C; soc = 90 = 0x005A; months = 0x0FFF
        assertEquals("01000500f93efe0c005a0fff", encoded.toHex())

        val decoded = EcoModeCodec.decodeV2(0, encoded, is745Platform = true)
        assertEquals(slot, decoded)
    }

    @Test
    fun roundTripDisabledPlatform745SlotPreservesSchedule() {
        val slot = EcoModeSlot(
            index = 1,
            enabled = false,
            startHour = 2,
            startMinute = 30,
            endHour = 5,
            endMinute = 45,
            daysMask = GoodWeDays.WEEKEND,
            mode = SlotMode.CHARGE,
            powerPercent = 40,
            targetSoc = 85,
            scheduleType = ScheduleType.ECO_MODE_745,
            isEmpty = false,
        )
        val encoded = EcoModeCodec.encodeV2(slot, is745Platform = true)
        assertEquals(0x06.toByte(), encoded[4]) // disabled byte for ECO_MODE_745

        val decoded = EcoModeCodec.decodeV2(1, encoded, is745Platform = true)
        assertFalse(decoded.enabled)
        assertEquals(2, decoded.startHour)
        assertEquals(30, decoded.startMinute)
        assertEquals(5, decoded.endHour)
        assertEquals(45, decoded.endMinute)
        assertEquals(GoodWeDays.WEEKEND, decoded.daysMask)
        assertEquals(40, decoded.powerPercent)
        assertEquals(85, decoded.targetSoc)
    }

    @Test
    fun roundTripEmptyV2SlotDecodesAsEmpty() {
        val empty = EcoModeSlot.empty(2, is745Platform = true)
        val encoded = EcoModeCodec.encodeV2(empty, is745Platform = true)
        val decoded = EcoModeCodec.decodeV2(2, encoded, is745Platform = true)
        assertTrue(decoded.isEmpty)
        assertFalse(decoded.enabled)
    }

    @Test
    fun roundTripEcoModeV1Slot() {
        val slot = EcoModeSlot(
            index = 0,
            enabled = true,
            startHour = 1,
            startMinute = 15,
            endHour = 4,
            endMinute = 45,
            daysMask = GoodWeDays.ALL_DAYS,
            mode = SlotMode.CHARGE,
            powerPercent = 60,
            targetSoc = 100,
            scheduleType = ScheduleType.ECO_MODE,
            isEmpty = false,
        )
        val encoded = EcoModeCodec.encodeV1(slot)
        assertEquals(8, encoded.size)
        val decoded = EcoModeCodec.decodeV1(0, encoded)
        assertEquals(slot, decoded)
    }

    @Test
    fun overnightDetectionAndCzechDayFormatting() {
        val normal = EcoModeSlot.defaultNightCharge(0, is745Platform = true)
        assertFalse(normal.isOvernight())
        assertEquals("01:00 – 05:00", normal.formatTimeRange())

        val overnight = normal.copy(startHour = 22, startMinute = 0, endHour = 6, endMinute = 0)
        assertTrue(overnight.isOvernight())

        assertEquals("Každý den", GoodWeDays.formatCzech(GoodWeDays.ALL_DAYS))
        assertEquals("Po–Pá (všední dny)", GoodWeDays.formatCzech(GoodWeDays.WEEKDAYS))
        assertEquals("So–Ne (víkend)", GoodWeDays.formatCzech(GoodWeDays.WEEKEND))
        assertEquals("Po, St, Pá", GoodWeDays.formatCzech(GoodWeDays.MON or GoodWeDays.WED or GoodWeDays.FRI))
    }

    @Test
    fun legacy205SlotOnPlatform745IsDetectedAndReencodedTo745Format() {
        // Exact raw Slot 1 bytes captured from real GW15K-ET (9015KETT231W0256):
        // 02:55 - 04:55, on_off=0xFF (-1, legacy 205), days=0x7F, power=-50 (0xFFCE), soc=100 (0x0064), months=0x0000
        val legacyBytes = byteArrayOf(
            0x02, 0x37, 0x04, 0x37,
            0xFF.toByte(), 0x7F,
            0xFF.toByte(), 0xCE.toByte(),
            0x00, 0x64,
            0x00, 0x00,
        )

        val decoded = EcoModeCodec.decodeV2(0, legacyBytes, is745Platform = true)
        assertTrue(decoded.enabled)
        assertEquals(2, decoded.startHour)
        assertEquals(55, decoded.startMinute)
        assertEquals(4, decoded.endHour)
        assertEquals(55, decoded.endMinute)
        assertEquals(50, decoded.powerPercent)
        assertEquals(100, decoded.targetSoc)
        assertEquals(0x0000, decoded.monthBits)
        assertTrue(decoded.needsPlatform745FormatFix(is745Platform = true))

        // Re-encoding on platform 745 MUST produce ECO_MODE_745: 0xF9, -500 (0xFE0C), months 0x0FFF!
        val fixedBytes = EcoModeCodec.encodeV2(decoded, is745Platform = true)
        assertEquals("02370437f97ffe0c00640fff", fixedBytes.toHex())

        val fixedDecoded = EcoModeCodec.decodeV2(0, fixedBytes, is745Platform = true)
        assertFalse(fixedDecoded.needsPlatform745FormatFix(is745Platform = true))
        assertEquals(ScheduleType.ECO_MODE_745, fixedDecoded.scheduleType)
        assertEquals(0x0FFF, fixedDecoded.monthBits)
        assertEquals(50, fixedDecoded.powerPercent)
        assertEquals(100, fixedDecoded.targetSoc)

        // Unset/zeroed slot on platform 745 must NOT inherit ScheduleType.ECO_MODE
        val unsetZeroed = byteArrayOf(0x30, 0x00, 0x30, 0x00, 0x00, 0x00, 0x00, 0x64, 0x00, 0x64, 0x00, 0x00)
        val unsetDecoded = EcoModeCodec.decodeV2(1, unsetZeroed, is745Platform = true)
        assertTrue(unsetDecoded.isEmpty)
        assertEquals(ScheduleType.ECO_MODE_745, unsetDecoded.scheduleType)
    }
}
