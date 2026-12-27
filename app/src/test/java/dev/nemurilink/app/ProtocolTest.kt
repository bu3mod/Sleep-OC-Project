package dev.nemurilink.app

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Synthetic vectors derived from constants/framing in the original APK.
 * These verify our framing implementation, NOT real-device behaviour.
 */
class ProtocolTest {

    @Test
    fun getProductIndexFrameMatchesOriginalConstant() {
        // module.ac: byte[8] {8,0,0,0,0,16,0,24}
        assertArrayEquals(
            byteArrayOf(8, 0, 0, 0, 0, 0x10, 0, 0x18),
            Protocol.getProductIndexFrame()
        )
    }

    @Test
    fun endFramesMatchOriginalConstants() {
        // module.ac: OK {8,15,0,0,0,0,0,7}, ERR {8,15,-1,-1,-1,0,0,-8}
        assertArrayEquals(byteArrayOf(8, 15, 0, 0, 0, 0, 0, 7), Protocol.endFrame(true))
        assertArrayEquals(
            byteArrayOf(8, 15, -1, -1, -1, 0, 0, -8),
            Protocol.endFrame(false)
        )
    }

    @Test
    fun readMemoryFrameFramingAndBcc() {
        val frame = Protocol.readMemoryFrame(address = 0x001234, size = 0x40)
        // [len=8][01][00 12 34][40][00][BCC]
        assertEquals(8, frame.size)
        assertEquals(8, frame[0].toInt())
        assertEquals(0x01, frame[1].toInt())
        assertEquals(0x00, frame[2].toInt())
        assertEquals(0x12, frame[3].toInt())
        assertEquals(0x34, frame[4].toInt())
        assertEquals(0x40, frame[5].toInt())
        assertEquals(0x00, frame[6].toInt())
        assertEquals(Protocol.bcc(frame, 6), frame[7].toInt() and 0xFF)
    }

    @Test
    fun readMemoryAddressTopBitsCleared() {
        val frame = Protocol.readMemoryFrame(address = 0x3FFFF, size = 1)
        assertEquals(0x03, frame[2].toInt() and 0xFF)
        assertEquals(0xFF, frame[3].toInt() and 0xFF)
        assertEquals(0xFF, frame[4].toInt() and 0xFF)
    }

    @Test
    fun writeMemoryFrameSetsWriteBitsAndTerminatorAfterPayload() {
        val frame = Protocol.writeMemoryFrame(address = 0x10, data = byteArrayOf(0xAA.toByte(), 0xBB.toByte()))
        // [len][01][C0 00 10][02][AA BB][00][BCC]
        assertEquals(10, frame.size)
        assertEquals(0xC0, frame[2].toInt() and 0xFF)
        assertEquals(2, frame[5].toInt())
        assertEquals(0xAA, frame[6].toInt() and 0xFF)
        assertEquals(0xBB, frame[7].toInt() and 0xFF)
        assertEquals(0, frame[8].toInt())
        assertEquals(Protocol.bcc(frame, 8), frame[9].toInt() and 0xFF)
    }

    private fun productIndexResponse(index: ByteArray): ByteArray {
        val frame = ByteArray(24)
        frame[0] = 24
        frame[1] = 0x80.toByte()
        frame[5] = 0x10
        System.arraycopy(index, 0, frame, 6, 16)
        frame[22] = 0
        frame[23] = Protocol.bcc(frame, 22).toByte()
        return frame
    }

    @Test
    fun parseProductIndexValid() {
        val index = ByteArray(16) { it.toByte() }
        val parsed = Protocol.parseProductIndex(productIndexResponse(index))
        assertNotNull(parsed)
        assertArrayEquals(index, parsed)
    }

    @Test
    fun parseProductIndexRejectsBadBcc() {
        val frame = productIndexResponse(ByteArray(16))
        frame[23] = (frame[23] + 1).toByte()
        var error: String? = null
        assertNull(Protocol.parseProductIndex(frame) { error = it })
        assertTrue(error!!.contains("BCC"))
    }

    @Test
    fun parseMemoryResponsePayloadAndResult() {
        // Synthetic response: header 6, payload 4, result 0, BCC.
        val frame = byteArrayOf(
            12, 0x81.toByte(), 0x00, 0x12, 0x34, 0x04,
            0xDE.toByte(), 0xAD.toByte(), 0xBE.toByte(), 0xEF.toByte(),
            0x00, 0x00
        )
        frame[11] = Protocol.bcc(frame, 10).toByte()
        val result = Protocol.parseResponse(frame, Protocol.OP_MEMORY_ACCESS, headerSize = 6)
        assertTrue(result is Protocol.ParseResult.Ok)
        val response = (result as Protocol.ParseResult.Ok).response
        assertTrue(response.isOk)
        assertArrayEquals(
            byteArrayOf(0xDE.toByte(), 0xAD.toByte(), 0xBE.toByte(), 0xEF.toByte()),
            response.payload
        )
    }

    @Test
    fun parseResponseRejectsWrongCodeAndBadBcc() {
        val wrongCode = byteArrayOf(8, 0x82.toByte(), 0, 0, 0, 0, 0, 0)
        wrongCode[7] = Protocol.bcc(wrongCode, 6).toByte()
        assertTrue(
            Protocol.parseResponse(wrongCode, Protocol.OP_MEMORY_ACCESS)
                is Protocol.ParseResult.Error
        )
        val badBcc = byteArrayOf(8, 0x81.toByte(), 0, 0, 0, 0, 0, 0x55)
        assertTrue(
            Protocol.parseResponse(badBcc, Protocol.OP_MEMORY_ACCESS)
                is Protocol.ParseResult.Error
        )
    }

    @Test
    fun heuristicParserFindsSyntheticBcdRecord() {
        val session = DeviceReader.syntheticSession()
        val candidates = session.candidates()
        assertTrue("expected candidates, got $candidates", candidates.isNotEmpty())
        val first = candidates.first()
        assertEquals("2026-12-25 23:10", first.start?.format())
        assertEquals("2026-12-26 06:40", first.end?.format())
        assertEquals(450L, first.durationMinutes)
    }

    @Test
    fun sessionJsonRoundTrip() {
        val session = DeviceReader.syntheticSession()
        val restored = Session.fromJson(session.toJson())
        assertNotNull(restored)
        assertEquals(session.id, restored!!.id)
        assertEquals(session.dumpHex, restored.dumpHex)
        assertEquals(session.productIndexHex, restored.productIndexHex)
        assertTrue(restored.synthetic)
    }

    @Test
    fun hexRoundTrip() {
        val bytes = byteArrayOf(0x00, 0x7F, 0x80.toByte(), 0xFF.toByte())
        assertArrayEquals(bytes, Hex.decode(Hex.encode(bytes)))
        assertEquals("00 7F 80 FF", Hex.encode(bytes, " "))
    }
}
