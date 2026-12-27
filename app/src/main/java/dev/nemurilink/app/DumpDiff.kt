package dev.nemurilink.app

/**
 * Byte-wise diff of two dumps, for calibration: tap -> change exactly one
 * thing on the device (or sleep one night) -> tap again -> see which byte
 * ranges moved. Mirrored by tools/dump_diff.py for desktop analysis.
 */
object DumpDiff {

    data class Range(
        val offset: Int,           // dump byte offset (in the newer dump's frame)
        val length: Int,
        val oldHex: String,
        val newHex: String
    )

    data class Result(
        val comparedBytes: Int,
        val changedBytes: Int,
        val ranges: List<Range>,
        val baseMismatch: Boolean
    ) {
        fun summary(maxRanges: Int = 60): String {
            val sb = StringBuilder()
            if (baseMismatch) sb.append("注意: ダンプ開始アドレスが異なるため、オフセット基準で比較しています。\n")
            sb.append("比較 $comparedBytes bytes / 変化 $changedBytes bytes / ${ranges.size} 領域\n")
            for (r in ranges.take(maxRanges)) {
                sb.append("offset ${r.offset} (0x${r.offset.toString(16)}) len ${r.length}\n")
                sb.append("  旧: ${preview(r.oldHex)}\n")
                sb.append("  新: ${preview(r.newHex)}\n")
            }
            if (ranges.size > maxRanges) sb.append("…他 ${ranges.size - maxRanges} 領域\n")
            if (ranges.isEmpty()) sb.append("変化なし（両ダンプは有効範囲で一致）\n")
            return sb.toString()
        }

        private fun preview(hex: String): String =
            if (hex.length <= 96) hex else hex.take(96) + "…"
    }

    /**
     * Compare [older] vs [newer]. Only positions valid in BOTH dumps count;
     * positions valid in only one are reported as changed ranges too
     * (hex shown as "--" pairs for the invalid side).
     */
    fun diff(older: Session, newer: Session): Result {
        val a = older.dumpBytes(); val av = older.validArray()
        val b = newer.dumpBytes(); val bv = newer.validArray()
        val n = maxOf(a.size, b.size)
        fun validAt(valid: BooleanArray, i: Int) = i < valid.size && valid[i]
        fun byteAt(bytes: ByteArray, i: Int) = if (i < bytes.size) bytes[i].toInt() and 0xFF else -1

        val ranges = mutableListOf<Range>()
        var changed = 0
        val compared = (0 until n).count { validAt(av, it) && validAt(bv, it) }
        var i = 0
        while (i < n) {
            val aOk = validAt(av, i); val bOk = validAt(bv, i)
            val differs = when {
                aOk && bOk -> byteAt(a, i) != byteAt(b, i)
                aOk != bOk -> true
                else -> false
            }
            if (!differs) { i++; continue }
            val start = i
            while (i < n) {
                val xOk = validAt(av, i); val yOk = validAt(bv, i)
                val d = when {
                    xOk && yOk -> byteAt(a, i) != byteAt(b, i)
                    xOk != yOk -> true
                    else -> false
                }
                if (!d) break
                i++
            }
            val len = i - start
            changed += len
            fun hexSide(bytes: ByteArray, valid: BooleanArray): String =
                (start until start + len).joinToString(" ") { j ->
                    if (validAt(valid, j)) "%02X".format(byteAt(bytes, j)) else "--"
                }
            ranges += Range(start, len, hexSide(a, av), hexSide(b, bv))
        }
        return Result(
            comparedBytes = compared,
            changedBytes = changed,
            ranges = ranges,
            baseMismatch = older.dumpBaseAddress != newer.dumpBaseAddress
        )
    }
}
