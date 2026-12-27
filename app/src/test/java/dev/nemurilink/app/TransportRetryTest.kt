package dev.nemurilink.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * v1.4.0 retry logic, modelled on the first real session
 * (2026-12-27 18:37): mailbox write OK, then read-mailbox TagLost
 * while the device prepares the memory-read response. The original
 * app retries reads up to 20 times (module.ap.b / module.aj);
 * v1.1.0 gave up immediately and lost the dump.
 */
class TransportRetryTest {

    private val idm = Hex.decode("03FE001A00000001")

    private fun pollResponse(): ByteArray {
        val r = ByteArray(18)
        r[0] = 18; r[1] = 1
        System.arraycopy(idm, 0, r, 2, 8)
        System.arraycopy(Hex.decode("01E0000000FFFF00"), 0, r, 10, 8)
        return r
    }

    private fun writeAck(): ByteArray {
        val r = ByteArray(12)
        r[0] = 12; r[1] = 9
        System.arraycopy(idm, 0, r, 2, 8)
        return r
    }

    /** Memory-read response frame in a 192-byte mailbox payload. */
    private fun mailboxWithMemoryResponse(payload: ByteArray): ByteArray {
        val frameLen = 6 + payload.size + 2
        val frame = ByteArray(frameLen)
        frame[0] = frameLen.toByte()
        frame[1] = 0x81.toByte()
        // header bytes 2..5: address echo etc. (zero here)
        System.arraycopy(payload, 0, frame, 6, payload.size)
        frame[frameLen - 2] = 0 // result OK
        frame[frameLen - 1] = Protocol.bcc(frame, frameLen - 2).toByte()
        val mailbox = ByteArray(192) { 0xFF.toByte() }
        System.arraycopy(frame, 0, mailbox, 0, frame.size)
        // FeliCa read response wrapper: [len][07][IDm][SF1][SF2][blocks][data]
        val resp = ByteArray(13 + 192)
        resp[0] = resp.size.toByte()
        resp[1] = 7
        System.arraycopy(idm, 0, resp, 2, 8)
        resp[12] = 12
        System.arraycopy(mailbox, 0, resp, 13, 192)
        return resp
    }

    private class FakeChannel(
        private val handler: (ByteArray) -> ByteArray
    ) : NfcChannel {
        var connected = false
        var readAttempts = 0
        var writeAttempts = 0
        override val isConnected: Boolean get() = connected
        override fun connect() { connected = true }
        override fun close() { connected = false }
        override fun transceive(frame: ByteArray): ByteArray {
            if (!connected) throw RuntimeException("Tag was lost.")
            return handler(frame)
        }
    }

    @Test
    fun exchangeRetriesReadAfterTagLostThenSucceeds() {
        val payload = ByteArray(32) { it.toByte() }
        var readsToFail = 4 // device busy preparing response
        val channel = FakeChannel { frame ->
            when (frame[1].toInt() and 0xFF) {
                0x00 -> pollResponse()
                0x08 -> writeAck()
                0x06 -> {
                    if (readsToFail > 0) {
                        readsToFail--
                        throw RuntimeException("Tag was lost.")
                    }
                    mailboxWithMemoryResponse(payload)
                }
                else -> throw RuntimeException("unexpected cmd")
            }
        }
        val raw = mutableListOf<Pair<String, ByteArray>>()
        val transport = FelicaTransport(channel, {}) { label, data -> raw += label to data }
        assertTrue(transport.poll(Protocol.SYSTEM_CODE_FEE1))
        val resp = transport.exchange(
            Protocol.readMemoryFrame(0, 32), Protocol.OP_MEMORY_ACCESS, "read@0x0+32"
        )
        val parsed = Protocol.parseResponse(resp, Protocol.OP_MEMORY_ACCESS, 6)
        assertTrue(parsed is Protocol.ParseResult.Ok)
        val ok = (parsed as Protocol.ParseResult.Ok).response
        assertTrue(ok.isOk)
        assertEquals(32, ok.payload.size)
        // Raw mailbox payload (full 192 bytes) was captured.
        assertTrue(raw.isNotEmpty())
        assertEquals(192, raw.last().second.size)
    }

    @Test
    fun exchangeRewritesCommandAfterRepeatedReadFailures() {
        val payload = ByteArray(16) { 0x5A }
        var writes = 0
        var readsToFail = 3 // triggers rewrite, then succeeds
        val channel = FakeChannel { frame ->
            when (frame[1].toInt() and 0xFF) {
                0x00 -> pollResponse()
                0x08 -> { writes++; writeAck() }
                0x06 -> {
                    if (readsToFail > 0) {
                        readsToFail--
                        throw RuntimeException("Tag was lost.")
                    }
                    mailboxWithMemoryResponse(payload)
                }
                else -> throw RuntimeException("unexpected cmd")
            }
        }
        val transport = FelicaTransport(channel, {})
        assertTrue(transport.poll(Protocol.SYSTEM_CODE_FEE1))
        val resp = transport.exchange(
            Protocol.readMemoryFrame(0x100, 16), Protocol.OP_MEMORY_ACCESS, "read@0x100+16"
        )
        assertEquals(0x81, resp[1].toInt() and 0xFF)
        assertTrue("command should have been rewritten", writes >= 2)
    }

    @Test
    fun candidateExtractionOnRealMailboxLeftover() {
        // Bytes from the real 2026-12-27 session END mailbox leftover
        // (record-like patterns, binary datetimes 2014-05-15/16).
        val leftover = Hex.decode(
            "000000399500FFFFFFFFFFFFFFFFFFFF01FF0087" +
                "0E050F01160E050F011B0E050F04330E050F0414000432013C05061E00" +
                "FFFFFFFF00003002FFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFBB3C" +
                "0E051001240E051001290E051005010E0510041A000432013C05071E00" +
                "FFFFFF001000000000000000"
        )
        val hits = HeuristicParser.findDateTimeHits(
            leftover, BooleanArray(leftover.size) { true }
        ).filter { it.encoding == "BIN" }
        val formatted = hits.map { it.format() }
        assertTrue(formatted.contains("2014-05-15 01:22"))
        assertTrue(formatted.contains("2014-05-15 01:27"))
        assertTrue(formatted.contains("2014-05-15 04:51"))
        assertTrue(formatted.contains("2014-05-15 04:20"))
        assertTrue(formatted.contains("2014-05-16 01:36"))
        assertTrue(formatted.contains("2014-05-16 05:01"))
        val cands = HeuristicParser.candidates(
            leftover, BooleanArray(leftover.size) { true }
        )
        assertTrue(cands.isNotEmpty())
    }

    @Test
    fun sessionJsonRoundTripKeepsRawMailboxPayloads() {
        val session = Session(
            id = "session-test",
            timestampMillis = 1798364275138,
            synthetic = false,
            systemCode = 0xFEE1,
            idmHex = "03FE001A00000001",
            productIndexHex = "0004000000010D0B1C2F4001D14E5DDA",
            dumpBaseAddress = 0,
            dumpHex = "",
            validHex = "",
            log = "log",
            rawMailboxPayloads = listOf("read-mailbox[end-ok]" to "088F000000000087")
        )
        val json = session.toJson()
        assertTrue(json.contains("\"version\": \"1.6.0\""))
        val back = Session.fromJson(json)
        assertTrue(back != null)
        assertEquals(1, back!!.rawMailboxPayloads.size)
        assertEquals("088F000000000087", back.rawMailboxPayloads[0].second)
    }
}
