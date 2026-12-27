package dev.nemurilink.app

import java.util.Calendar

/**
 * Heuristic (UNVERIFIED) extraction of sleep-record candidates from a raw
 * memory dump.
 *
 * Why heuristic: the original APK does not contain the HSL-002C memory
 * map or record layout. Those live in server-downloaded product config
 * (product_info / protocol_conf) and server-side parsing. See
 * PROTOCOL.md. Until a real dump is examined, this parser only looks for
 * plausible date/time encodings and groups nearby hits. Every result is
 * labelled 推定 (estimated) in the UI and must not be trusted as-is.
 */
object HeuristicParser {

    data class DateTimeHit(
        val offset: Int,
        val encoding: String,
        val year: Int, val month: Int, val day: Int,
        val hour: Int, val minute: Int, val second: Int
    ) {
        fun toEpochMinute(): Long {
            val c = Calendar.getInstance()
            c.set(year, month - 1, day, hour, minute, second)
            c.set(Calendar.MILLISECOND, 0)
            return c.timeInMillis / 60000L
        }
        fun format(): String = "%04d-%02d-%02d %02d:%02d".format(year, month, day, hour, minute)
    }

    data class Candidate(
        val offset: Int,
        val encoding: String,
        val start: DateTimeHit?,
        val end: DateTimeHit?,
        val durationMinutes: Long?,
        val contextHex: String,
        val note: String
    )

    private fun bcd(byte: Byte): Int? {
        val v = byte.toInt() and 0xFF
        val hi = v shr 4; val lo = v and 0x0F
        if (hi > 9 || lo > 9) return null
        return hi * 10 + lo
    }

    private fun validDateTime(y: Int, mo: Int, d: Int, h: Int, mi: Int, s: Int): Boolean {
        if (y !in 2010..2035 || mo !in 1..12 || d !in 1..31 || h !in 0..23 || mi !in 0..59 || s !in 0..59) return false
        // Reject impossible dates such as Feb 30.
        val c = Calendar.getInstance()
        c.isLenient = false
        return try {
            c.set(y, mo - 1, d, h, mi, s)
            c.timeInMillis
            true
        } catch (e: Exception) {
            false
        }
    }

    fun findDateTimeHits(bytes: ByteArray, valid: BooleanArray): List<DateTimeHit> {
        val hits = mutableListOf<DateTimeHit>()
        fun ok(i: Int, n: Int) = i + n <= bytes.size && (i until i + n).all { valid[it] }

        for (i in bytes.indices) {
            // BCD: YY MM DD hh mm [ss]
            if (ok(i, 5)) {
                val yy = bcd(bytes[i]); val mo = bcd(bytes[i + 1]); val d = bcd(bytes[i + 2])
                val h = bcd(bytes[i + 3]); val mi = bcd(bytes[i + 4])
                if (yy != null && mo != null && d != null && h != null && mi != null) {
                    val s = if (ok(i, 6)) bcd(bytes[i + 5]) ?: 0 else 0
                    if (validDateTime(2000 + yy, mo, d, h, mi, s)) {
                        hits += DateTimeHit(i, "BCD", 2000 + yy, mo, d, h, mi, s)
                    }
                }
            }
            // Binary: (year-2000) MM DD hh mm [ss]
            if (ok(i, 5)) {
                val yy = bytes[i].toInt() and 0xFF
                val mo = bytes[i + 1].toInt() and 0xFF
                val d = bytes[i + 2].toInt() and 0xFF
                val h = bytes[i + 3].toInt() and 0xFF
                val mi = bytes[i + 4].toInt() and 0xFF
                val s = if (ok(i, 6)) bytes[i + 5].toInt() and 0xFF else 0
                // Plausible year range. Lower bound 10 (not 15): the
                // first real HSL-002C session (2026-12-27) contained
                // 2014-05-15/16 records (binary 0E 05 0F/10 ...), which
                // a 15..35 window would have missed entirely.
                if (yy in 10..35 && validDateTime(2000 + yy, mo, d, h, mi, s)) {
                    // Avoid duplicating a BCD hit at same offset.
                    if (hits.none { it.offset == i }) {
                        hits += DateTimeHit(i, "BIN", 2000 + yy, mo, d, h, mi, s)
                    }
                }
            }
            // ASCII: YYYYMMDDHHMM
            if (ok(i, 12)) {
                val text = String(bytes, i, 12, Charsets.US_ASCII)
                if (text.all { it.isDigit() }) {
                    val y = text.substring(0, 4).toInt()
                    val mo = text.substring(4, 6).toInt()
                    val d = text.substring(6, 8).toInt()
                    val h = text.substring(8, 10).toInt()
                    val mi = text.substring(10, 12).toInt()
                    if (validDateTime(y, mo, d, h, mi, 0)) {
                        hits += DateTimeHit(i, "ASCII", y, mo, d, h, mi, 0)
                    }
                }
            }
        }
        return hits
    }

    /**
     * Group hits that are close together (<= 96 bytes apart) into
     * candidate records. First hit = start candidate, a later hit with a
     * plausible sleep duration (30 min .. 16 h) = end candidate.
     */
    fun candidates(bytes: ByteArray, valid: BooleanArray): List<Candidate> {
        val hits = findDateTimeHits(bytes, valid)
        if (hits.isEmpty()) return emptyList()
        val result = mutableListOf<Candidate>()
        var group = mutableListOf(hits[0])
        fun flush() {
            val start = group.first()
            val end = group.drop(1).firstOrNull {
                val dur = it.toEpochMinute() - start.toEpochMinute()
                dur in 30..960
            }
            val ctxStart = maxOf(0, start.offset - 8)
            val ctxEnd = minOf(bytes.size, (end?.offset ?: start.offset) + 24)
            result += Candidate(
                offset = start.offset,
                encoding = start.encoding,
                start = start,
                end = end,
                durationMinutes = end?.let { it.toEpochMinute() - start.toEpochMinute() },
                contextHex = Hex.encode(bytes.copyOfRange(ctxStart, ctxEnd), " "),
                note = if (end != null) "開始・終了らしい日時が近接" else "単独の日時らしい並び"
            )
        }
        for (hit in hits.drop(1)) {
            if (hit.offset - group.last().offset <= 96) {
                group += hit
            } else {
                flush()
                group = mutableListOf(hit)
            }
        }
        flush()
        return result
    }

    /**
     * Regions that look like per-interval movement counts: long runs of
     * small values. Server JSON had changing_sides[144] (10-min slots),
     * so a 72..200 byte run of values <= 30 is worth flagging.
     */
    fun smallValueRuns(bytes: ByteArray, valid: BooleanArray): List<IntRange> {
        val runs = mutableListOf<IntRange>()
        var start = -1
        for (i in bytes.indices) {
            val small = valid[i] && (bytes[i].toInt() and 0xFF) <= 30
            if (small && start < 0) start = i
            if (!small && start >= 0) {
                if (i - start >= 72) runs += start until i
                start = -1
            }
        }
        if (start >= 0 && bytes.size - start >= 72) runs += start until bytes.size
        return runs
    }
}
