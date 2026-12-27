package dev.nemurilink.app

/**
 * Clean-room implementation of the Omron WellnessLink NFC-F (FeliCa)
 * mailbox protocol, derived from protocol facts observed in the original
 * APK (jp.co.omron.healthcare.wl.android.nemuri1 v4.1). See PROTOCOL.md.
 *
 * No original code or assets are reproduced; only wire constants/framing.
 */
object Protocol {
    // FeliCa system codes tried by the original app, in its initial order.
    const val SYSTEM_CODE_FELICA_LITE = 0x88B4
    const val SYSTEM_CODE_FEE1 = 0xFEE1

    // Mailbox service / blocks (original module.ap / module.ak).
    const val SERVICE_MAILBOX = 0x0009
    const val SERVICE_CHECK = 0x000B
    const val BLOCK_BASE = 0xB0
    const val BLOCK_CHECK = 0x82
    const val READ_BLOCK_COUNT = 12 // 12 * 16 = 192 byte mailbox

    // Application frame opcodes (original module.ac).
    const val OP_GET_PRODUCT_INDEX = 0x00
    const val OP_MEMORY_ACCESS = 0x01
    const val OP_END = 0x0F

    /** XOR block-check character over frame[0..lastIndex]. */
    fun bcc(frame: ByteArray, lastIndex: Int = frame.size - 2): Int {
        var x = 0
        for (i in 0..lastIndex) x = x xor (frame[i].toInt() and 0xFF)
        return x
    }

    private fun finishFrame(body: ByteArray): ByteArray {
        // body[0] is placeholder for total length; append BCC.
        val out = ByteArray(body.size + 1)
        System.arraycopy(body, 0, out, 0, body.size)
        out[0] = out.size.toByte()
        out[out.size - 1] = bcc(out, out.size - 2).toByte()
        return out
    }

    /** GETPRODUCTINDEX: 08 00 00 00 00 10 00 18 */
    fun getProductIndexFrame(): ByteArray =
        finishFrame(byteArrayOf(0, OP_GET_PRODUCT_INDEX.toByte(), 0, 0, 0, 0x10, 0))

    /** END OK: 08 0F 00 00 00 00 00 07 / END ERR: 08 0F FF FF FF 00 00 F8 */
    fun endFrame(ok: Boolean): ByteArray =
        if (ok) finishFrame(byteArrayOf(0, OP_END.toByte(), 0, 0, 0, 0, 0))
        else finishFrame(byteArrayOf(0, OP_END.toByte(), -1, -1, -1, 0, 0))

    /**
     * Memory-read frame (opcode 0x01), one entry:
     * [len][01][addr 3B BE, top 2 bits 00 = read][size][00 terminator][BCC]
     * Address is 18-bit (original module.ad masks to 0x3FFFF).
     */
    fun readMemoryFrame(address: Int, size: Int): ByteArray {
        require(address in 0..0x3FFFF) { "address out of 18-bit range: $address" }
        require(size in 1..255) { "size out of range: $size" }
        val a = address and 0x3FFFF
        return finishFrame(
            byteArrayOf(
                0, OP_MEMORY_ACCESS.toByte(),
                ((a shr 16) and 0x3F).toByte(),
                ((a shr 8) and 0xFF).toByte(),
                (a and 0xFF).toByte(),
                size.toByte(),
                0
            )
        )
    }

    /**
     * Memory-write frame builder, for protocol completeness/tests only.
     * The app UI never invokes this: v1.0.0 is read-only toward device
     * memory because the setting-info layout is server-side config that
     * is not present in the original APK (see PROTOCOL.md).
     * Entry: [addr 3B BE, top 2 bits 11 = write][dataLen][data...][00][BCC]
     * Note original ordering: all entries first, then write payloads,
     * then the 0x00 terminator.
     */
    fun writeMemoryFrame(address: Int, data: ByteArray): ByteArray {
        require(address in 0..0x3FFFF) { "address out of 18-bit range: $address" }
        require(data.isNotEmpty() && data.size <= 255) { "data size out of range" }
        val a = address and 0x3FFFF
        val body = ByteArray(2 + 4 + 1 + data.size)
        body[1] = OP_MEMORY_ACCESS.toByte()
        body[2] = (((a shr 16) and 0x3F) or 0xC0).toByte()
        body[3] = ((a shr 8) and 0xFF).toByte()
        body[4] = (a and 0xFF).toByte()
        body[5] = data.size.toByte()
        System.arraycopy(data, 0, body, 6, data.size)
        body[6 + data.size] = 0
        return finishFrame(body)
    }

    data class Response(
        val frame: ByteArray,
        val opcode: Int,
        val resultCode: Int,
        val payload: ByteArray,
        val header: ByteArray
    ) {
        val isOk: Boolean get() = resultCode == 0
    }

    sealed class ParseResult {
        data class Ok(val response: Response) : ParseResult()
        data class Error(val reason: String) : ParseResult()
    }

    /**
     * Parse an application response frame:
     * [len][opcode|0x80][header...][payload][result][BCC]
     * headerSize comes from server product config in the original app;
     * 6 is proven for GETPRODUCTINDEX and is the default here.
     */
    fun parseResponse(frame: ByteArray, expectedOpcode: Int, headerSize: Int = 6): ParseResult {
        if (frame.size < 8) return ParseResult.Error("response too short: ${frame.size} bytes")
        val len = frame[0].toInt() and 0xFF
        if (len != frame.size) return ParseResult.Error("length byte $len != frame size ${frame.size}")
        val code = frame[1].toInt() and 0xFF
        if (code == 0xFF) return ParseResult.Error("error response code 0xFF")
        if (code != (expectedOpcode or 0x80)) {
            return ParseResult.Error(
                "unexpected response code 0x${code.toString(16)} (expected 0x${(expectedOpcode or 0x80).toString(16)})"
            )
        }
        val expectedBcc = bcc(frame, frame.size - 2)
        val actualBcc = frame[frame.size - 1].toInt() and 0xFF
        if (expectedBcc != actualBcc) {
            return ParseResult.Error("BCC mismatch: calc 0x${expectedBcc.toString(16)} != 0x${actualBcc.toString(16)}")
        }
        if (headerSize < 2 || headerSize + 2 > frame.size) {
            return ParseResult.Error("invalid headerSize $headerSize for frame ${frame.size}")
        }
        val result = frame[frame.size - 2].toInt() and 0xFF
        val payload = frame.copyOfRange(headerSize, frame.size - 2)
        val header = frame.copyOfRange(0, headerSize)
        return ParseResult.Ok(Response(frame, expectedOpcode, result, payload, header))
    }

    /**
     * Strict GETPRODUCTINDEX response validation mirroring original
     * module.as.a(byte[]): 24 bytes, code 0x80, bytes2-4 zero,
     * byte5 = 0x10, 16-byte product index at 6..21, result byte22 = 0.
     * Returns the 16-byte product index, or null with reason via [onError].
     */
    fun parseProductIndex(frame: ByteArray, onError: (String) -> Unit = {}): ByteArray? {
        fun fail(msg: String): ByteArray? { onError(msg); return null }
        if (frame.size != 24) return fail("product index frame size ${frame.size} != 24")
        if ((frame[0].toInt() and 0xFF) != 24) return fail("length byte != 24")
        if ((frame[1].toInt() and 0xFF) != 0x80) return fail("response code != 0x80")
        if (frame[2].toInt() != 0 || frame[3].toInt() != 0 || frame[4].toInt() != 0) {
            return fail("status bytes 2-4 not zero")
        }
        if ((frame[5].toInt() and 0xFF) != 0x10) return fail("data size byte != 0x10")
        if (frame[22].toInt() != 0) return fail("result byte != 0: ${frame[22]}")
        if (bcc(frame, 22) != (frame[23].toInt() and 0xFF)) return fail("BCC mismatch")
        return frame.copyOfRange(6, 22)
    }

    /** Result-code category names from original module.as error mapping. */
    fun resultCodeDescription(code: Int): String = when (code) {
        0 -> "OK"
        in 0xE0..0xE5 -> "device error 0x${code.toString(16).uppercase()} (original: retryable class)"
        0x50, 0x51, 0x52, 0x70, 0x71, 0x72, 0x79, 0x7A, 0x7C, 0x7D, 0x7E, 0x7F ->
            "device error 0x${code.toString(16).uppercase()} (original: fatal class)"
        else -> "device error 0x${code.toString(16).uppercase()}"
    }
}

object Hex {
    fun encode(bytes: ByteArray, separator: String = ""): String =
        bytes.joinToString(separator) { "%02X".format(it.toInt() and 0xFF) }

    fun decode(text: String): ByteArray {
        val clean = text.replace(Regex("[^0-9A-Fa-f]"), "")
        require(clean.length % 2 == 0) { "odd hex length" }
        return ByteArray(clean.length / 2) {
            clean.substring(it * 2, it * 2 + 2).toInt(16).toByte()
        }
    }

    /** Classic hex dump with address column; invalid bytes shown as ??. */
    fun dump(bytes: ByteArray, valid: BooleanArray? = null, baseAddress: Int = 0): String {
        val sb = StringBuilder()
        var i = 0
        while (i < bytes.size) {
            sb.append("%06X: ".format(baseAddress + i))
            val lineEnd = minOf(i + 16, bytes.size)
            for (j in i until lineEnd) {
                if (valid != null && !valid[j]) sb.append("?? ")
                else sb.append("%02X ".format(bytes[j].toInt() and 0xFF))
            }
            repeat(16 - (lineEnd - i)) { sb.append("   ") }
            sb.append(" |")
            for (j in i until lineEnd) {
                val c = bytes[j].toInt() and 0xFF
                sb.append(if (valid != null && !valid[j]) '?' else if (c in 0x20..0x7E) c.toChar() else '.')
            }
            sb.append("|\n")
            i += 16
        }
        return sb.toString()
    }
}
