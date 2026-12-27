package dev.nemurilink.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * v1.6.0 speed plan. User report 2026-12-27: read took ~15 min
 * (4096 bytes requested from a 2048-byte device, 32-byte chunks,
 * 5000 ms NfcF timeout hanging on every TagLost retry).
 */
class ReadPlanTest {

    @Test
    fun fastRangeIsTenChunksOf128() {
        assertEquals(1280, ReadPlan.FAST_TOTAL_BYTES)
        assertEquals(List(10) { 128 }, ReadPlan.chunkSequence(ReadPlan.FAST_TOTAL_BYTES))
    }

    @Test
    fun fullRangeIsSixteenChunksOf128() {
        assertEquals(2048, ReadPlan.FULL_TOTAL_BYTES)
        assertEquals(List(16) { 128 }, ReadPlan.chunkSequence(ReadPlan.FULL_TOTAL_BYTES))
    }

    @Test
    fun chunkStartsAt128AndDownshiftsOnFailure() {
        assertEquals(128, ReadPlan.DEFAULT_CHUNK)
        assertEquals(64, ReadPlan.downshift(128))
        assertEquals(32, ReadPlan.downshift(64))
        assertEquals(16, ReadPlan.downshift(32))
        assertEquals(16, ReadPlan.downshift(16))
    }

    @Test
    fun fee1PolledFirstWith88b4Fallback() {
        assertEquals(
            listOf(Protocol.SYSTEM_CODE_FEE1, Protocol.SYSTEM_CODE_FELICA_LITE),
            ReadPlan.POLL_ORDER
        )
    }

    @Test
    fun timeoutFailsFastButAboveOriginalDefault() {
        // Original app never raised the ~255 ms default; v1.4.0's
        // 5000 ms made each retry hang. 600 ms keeps >2x margin.
        assertTrue(ReadPlan.NFC_TIMEOUT_MS in 400..1000)
    }

    @Test
    fun defaultsAreFastPlan() {
        val s = DumpSettings()
        assertEquals(ReadPlan.FAST_TOTAL_BYTES, s.totalBytes)
        assertEquals(128, s.chunkSize)
    }

    @Test
    fun parserHandlesFast1280Dump() {
        // Records end at 0x11E + 15*64 = 0x4DE < 1280, so a fast
        // dump must parse identically. FF dump => no records, no crash.
        val dump = ByteArray(ReadPlan.FAST_TOTAL_BYTES) { 0xFF.toByte() }
        val parsed = SleepRecords.parse(
            dump, BooleanArray(dump.size) { true }, 0
        )
        assertEquals(0, parsed.recordsNewestFirst.size)
    }
}
