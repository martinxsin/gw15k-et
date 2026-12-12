package cz.gw15ket.app.protocol

/**
 * Low-level Modbus RTU-over-UDP framing and CRC-16 validation used by GoodWe ET inverters
 * on UDP port 8899 (default comm address 0xF7).
 */
object ModbusRtu {
    const val DEFAULT_COMM_ADDR: Int = 0xF7
    const val DEFAULT_UDP_PORT: Int = 8899

    const val CMD_READ: Int = 0x03
    const val CMD_WRITE_SINGLE: Int = 0x06
    const val CMD_WRITE_MULTI: Int = 0x10

    const val ILLEGAL_DATA_ADDRESS: String = "ILLEGAL DATA ADDRESS"

    val FAILURE_CODES: Map<Int, String> = mapOf(
        1 to "ILLEGAL FUNCTION",
        2 to ILLEGAL_DATA_ADDRESS,
        3 to "ILLEGAL DATA VALUE",
        4 to "SLAVE DEVICE FAILURE",
        5 to "ACKNOWLEDGE",
        6 to "SLAVE DEVICE BUSY",
        7 to "NEGATIVE ACKNOWLEDGEMENT",
        8 to "MEMORY PARITY ERROR",
        10 to "GATEWAY PATH UNAVAILABLE",
        11 to "GATEWAY TARGET DEVICE FAILED TO RESPOND",
    )

    private val crcTable: IntArray = IntArray(256) { i ->
        var buffer = i shl 1
        var crc = 0
        repeat(8) {
            buffer = buffer ushr 1
            crc = if (((buffer xor crc) and 0x0001) != 0) {
                (crc ushr 1) xor 0xA001
            } else {
                crc ushr 1
            }
        }
        crc and 0xFFFF
    }

    fun crc16(data: ByteArray, start: Int = 0, endExclusive: Int = data.size): Int {
        var crc = 0xFFFF
        for (i in start until endExclusive) {
            val ch = data[i].toInt() and 0xFF
            crc = (crc ushr 8) xor crcTable[(crc xor ch) and 0xFF]
        }
        return crc and 0xFFFF
    }

    fun createReadRequest(commAddr: Int, offset: Int, count: Int): ByteArray =
        createSingleParamRequest(commAddr, CMD_READ, offset, count)

    fun createWriteSingleRequest(commAddr: Int, register: Int, value: Int): ByteArray =
        createSingleParamRequest(commAddr, CMD_WRITE_SINGLE, register, value)

    private fun createSingleParamRequest(commAddr: Int, cmd: Int, offset: Int, value: Int): ByteArray {
        val data = ByteArray(8)
        data[0] = (commAddr and 0xFF).toByte()
        data[1] = (cmd and 0xFF).toByte()
        data[2] = ((offset ushr 8) and 0xFF).toByte()
        data[3] = (offset and 0xFF).toByte()
        data[4] = ((value ushr 8) and 0xFF).toByte()
        data[5] = (value and 0xFF).toByte()
        val checksum = crc16(data, 0, 6)
        data[6] = (checksum and 0xFF).toByte()
        data[7] = ((checksum ushr 8) and 0xFF).toByte()
        return data
    }

    fun createWriteMultiRequest(commAddr: Int, offset: Int, values: ByteArray): ByteArray {
        require(values.size % 2 == 0) { "Register payload must have even length" }
        val regCount = values.size / 2
        val data = ByteArray(7 + values.size + 2)
        data[0] = (commAddr and 0xFF).toByte()
        data[1] = CMD_WRITE_MULTI.toByte()
        data[2] = ((offset ushr 8) and 0xFF).toByte()
        data[3] = (offset and 0xFF).toByte()
        data[4] = ((regCount ushr 8) and 0xFF).toByte()
        data[5] = (regCount and 0xFF).toByte()
        data[6] = (values.size and 0xFF).toByte()
        System.arraycopy(values, 0, data, 7, values.size)
        val checksum = crc16(data, 0, 7 + values.size)
        data[7 + values.size] = (checksum and 0xFF).toByte()
        data[7 + values.size + 1] = ((checksum ushr 8) and 0xFF).toByte()
        return data
    }

    /**
     * Validates a GoodWe UDP response (starts with 0xAA 0x55, then commAddr, cmd, payload..., CRC16)
     * and returns the trimmed register payload (for READ) or empty array (for WRITE).
     */
    fun validateAndTrimResponse(
        data: ByteArray,
        cmd: Int,
        offset: Int,
        value: Int,
    ): ByteArray {
        if (data.size <= 4) {
            throw ProtocolException("Odpověď střídače je příliš krátká (${data.size} B).")
        }
        val respCmd = data[3].toInt() and 0xFF
        val expectedLength: Int

        when (respCmd) {
            CMD_READ -> {
                val byteCount = data[4].toInt() and 0xFF
                if (byteCount != value * 2) {
                    throw ProtocolException("Neočekávaná délka dat: $byteCount B (očekáváno ${value * 2} B).")
                }
                expectedLength = byteCount + 7
                if (data.size < expectedLength) {
                    throw ProtocolException("Neúplná odpověď (${data.size} / $expectedLength B).")
                }
            }
            CMD_WRITE_SINGLE, CMD_WRITE_MULTI -> {
                if (data.size < 10) {
                    throw ProtocolException("Odpověď na zápis je příliš krátká (${data.size} B).")
                }
                expectedLength = 10
                val respOffset = ((data[4].toInt() and 0xFF) shl 8) or (data[5].toInt() and 0xFF)
                if (respOffset != offset) {
                    throw ProtocolException("Nesouhlasí adresa registru: $respOffset != $offset.")
                }
                val respValue = ((data[6].toInt() and 0xFF) shl 8) or (data[7].toInt() and 0xFF)
                val expectedUnsigned = value and 0xFFFF
                if (respValue != expectedUnsigned) {
                    throw ProtocolException("Nesouhlasí zapsaná hodnota: $respValue != $expectedUnsigned.")
                }
            }
            else -> {
                expectedLength = data.size
            }
        }

        val checksumOffset = expectedLength - 2
        if (checksumOffset < 2 || data.size < expectedLength) {
            throw ProtocolException("Neplatná struktura rámce (${data.size} B).")
        }
        val calculatedCrc = crc16(data, 2, checksumOffset)
        val receivedCrc = ((data[checksumOffset + 1].toInt() and 0xFF) shl 8) or
            (data[checksumOffset].toInt() and 0xFF)
        if (calculatedCrc != receivedCrc) {
            throw ProtocolException(
                "Chyba kontrolního součtu CRC-16 (vypočteno 0x%04X, přijato 0x%04X)."
                    .format(calculatedCrc, receivedCrc)
            )
        }

        if (respCmd != cmd) {
            val errorCode = data[4].toInt() and 0xFF
            val errorName = FAILURE_CODES[errorCode] ?: "UNKNOWN ($errorCode)"
            throw RequestRejectedException(errorCode, errorName)
        }

        return if (cmd == CMD_READ) {
            data.copyOfRange(5, checksumOffset)
        } else {
            ByteArray(0)
        }
    }
}

open class ProtocolException(message: String, cause: Throwable? = null) : Exception(message, cause)

class RequestRejectedException(
    val errorCode: Int,
    val errorName: String,
) : ProtocolException("Střídač odmítl požadavek: $errorName") {
    val isIllegalDataAddress: Boolean get() = errorCode == 2 || errorName == ModbusRtu.ILLEGAL_DATA_ADDRESS
}
