package cz.gw15ket.app.protocol

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

class ModbusRtuTest {

    private fun ByteArray.toHex(): String = joinToString("") { "%02x".format(it) }

    private fun String.hexToBytes(): ByteArray =
        chunked(2).map { it.toInt(16).toByte() }.toByteArray()

    @Test
    fun readWorkModeRequestMatchesGoodWeReferenceVector() {
        // Verified against marcelblijleven/goodwe tests/test_et.py:
        // read_setting("work_mode") -> offset 47000 (0xB798), count 1
        val req = ModbusRtu.createReadRequest(0xF7, 47000, 1)
        assertEquals("f703b798000136c7", req.toHex())
    }

    @Test
    fun writeEcoModeV1ChargeMatchesGoodWeReferenceVector() {
        val slot = EcoModeCodec.create24x7ChargeSlot(
            powerPercent = 40,
            targetSoc = 80,
            is745Platform = false,
        )
        val payload = EcoModeCodec.encodeV1(slot)
        val req = ModbusRtu.createWriteMultiRequest(0xF7, EcoModeCodec.V1_SLOT_OFFSETS[0], payload)
        assertEquals("f710b99b0004080000173bffd8ff7f1343", req.toHex())
    }

    @Test
    fun writeEcoModeV2ChargePlatform205MatchesGoodWeReferenceVector() {
        val slot = EcoModeCodec.create24x7ChargeSlot(
            powerPercent = 40,
            targetSoc = 80,
            is745Platform = false,
        )
        val payload = EcoModeCodec.encodeV2(slot, is745Platform = false)
        val req = ModbusRtu.createWriteMultiRequest(0xF7, EcoModeCodec.V2_SLOT_OFFSETS[0], payload)
        assertEquals("f710b9bb00060c0000173bff7fffd80050000002cc", req.toHex())
    }

    @Test
    fun validateReadResponseChecksCrcAndTrimsPayload() {
        // Construct valid GoodWe UDP response: AA 55 F7 03 02 00 03 [CRC16_LO CRC16_HI]
        val body = "f703020003".hexToBytes()
        val crc = ModbusRtu.crc16(body)
        val frame = byteArrayOf(
            0xAA.toByte(),
            0x55,
            *body,
            (crc and 0xFF).toByte(),
            ((crc ushr 8) and 0xFF).toByte(),
        )
        val payload = ModbusRtu.validateAndTrimResponse(frame, ModbusRtu.CMD_READ, 47000, 1)
        assertArrayEquals(byteArrayOf(0x00, 0x03), payload)
    }

    @Test
    fun validateIllegalDataAddressThrowsRequestRejectedException() {
        // Error response for read command: 0x83, error code 0x02 (ILLEGAL DATA ADDRESS)
        val body = "f78302".hexToBytes()
        val crc = ModbusRtu.crc16(body)
        val frame = byteArrayOf(
            0xAA.toByte(),
            0x55,
            *body,
            (crc and 0xFF).toByte(),
            ((crc ushr 8) and 0xFF).toByte(),
        )
        try {
            ModbusRtu.validateAndTrimResponse(frame, ModbusRtu.CMD_READ, 47547, 6)
            fail("Expected RequestRejectedException")
        } catch (ex: RequestRejectedException) {
            assertTrue(ex.isIllegalDataAddress)
            assertEquals(2, ex.errorCode)
        }
    }
}
