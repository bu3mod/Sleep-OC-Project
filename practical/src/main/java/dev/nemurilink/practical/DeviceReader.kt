package dev.nemurilink.practical

import android.nfc.Tag
import android.nfc.tech.NfcF

/**
 * Read plan proven on the real HSL-002C (2026-12-27): only the
 * needed 1280 bytes (0x000-0x4FF covers setting/status/records),
 * 128-byte chunks downshifting on failure, system code 0xFEE1
 * polled first, and a short 600 ms transceive timeout so retries
 * fail fast instead of hanging (the original app never raises its
 * ~255 ms default).
 */
object ReadPlan {
    const val TOTAL_BYTES = 1280
    const val DEFAULT_CHUNK = 128
    const val MIN_CHUNK = 16
    const val NFC_TIMEOUT_MS = 600
    val POLL_ORDER = listOf(Protocol.SYSTEM_CODE_FEE1, Protocol.SYSTEM_CODE_FELICA_LITE)
    fun downshift(size: Int): Int = maxOf(MIN_CHUNK, size / 2)
    /** Chunk sizes for a clean run (no failures). */
    fun chunkSequence(totalBytes: Int, startChunk: Int = DEFAULT_CHUNK): List<Int> {
        val out = mutableListOf<Int>(); var left = totalBytes
        while (left > 0) { val s = minOf(startChunk, left); out += s; left -= s }
        return out
    }
}

/** Raw device memory plus which bytes were actually read. */
data class DeviceRead(
    val data: ByteArray,
    val valid: BooleanArray,
    val durationMs: Long
)

/**
 * Full read-only session:
 *  1. Poll 0xFEE1 first (proven on this unit), fall back to 0x88B4.
 *  2. Identity check block (warning only, 0x88B4 path).
 *  3. GETPRODUCTINDEX.
 *  4. Memory read via opcode 0x01 entries over the needed range;
 *     gaps are recorded where the device returns an error and the
 *     read stops after consecutive failures. Nothing is written to
 *     device memory; unsent-data flags are NOT cleared.
 *  5. END OK frame.
 */
class DeviceReader(
    private val progress: (String) -> Unit
) {
    fun read(tag: Tag): DeviceRead {
        val started = System.currentTimeMillis()
        val nfcF = NfcF.get(tag) ?: throw IllegalStateException("このタグはNFC-Fではありません")
        nfcF.timeout = ReadPlan.NFC_TIMEOUT_MS
        val transport = FelicaTransport(nfcF)

        val data = ByteArray(ReadPlan.TOTAL_BYTES)
        val valid = BooleanArray(ReadPlan.TOTAL_BYTES)
        var filled = 0

        try {
            progress("機器を探しています（ポーリング）…")
            var polled = false
            for (sc in ReadPlan.POLL_ORDER) {
                if (transport.poll(sc)) { polled = true; break }
            }
            if (!polled) {
                throw IllegalStateException(
                    "ポーリングに応答がありません。HSL-002Cをスマホ背面のNFC位置に密着させ、" +
                        "画面にErrが表示されていないか確認してください。"
                )
            }
            if (transport.systemCode == Protocol.SYSTEM_CODE_FELICA_LITE) {
                transport.checkIdentityBlock()
            }

            progress("機器を確認しています…")
            val piFrame = transport.exchange(
                Protocol.getProductIndexFrame(), Protocol.OP_GET_PRODUCT_INDEX, "get-product-index"
            )
            Protocol.parseProductIndex(piFrame)

            // Memory read: start at 128, retry the SAME address with a
            // shrinking chunk (128->64->32->16) before recording a gap.
            // A partial read is always preserved.
            var offset = 0
            var consecutiveGapChunks = 0
            var chunk = ReadPlan.DEFAULT_CHUNK
            val readStarted = System.currentTimeMillis()
            var chunkIndex = 0
            val totalChunks = ReadPlan.chunkSequence(ReadPlan.TOTAL_BYTES, chunk).size
            while (offset < ReadPlan.TOTAL_BYTES) {
                val size = minOf(chunk, ReadPlan.TOTAL_BYTES - offset)
                var got: Protocol.Response? = null
                var attemptChunk = size
                chunkIndex++
                while (true) {
                    val elapsedSec = (System.currentTimeMillis() - readStarted) / 1000
                    val etaSec = if (offset > 0)
                        elapsedSec * (ReadPlan.TOTAL_BYTES - offset) / offset else -1
                    progress(
                        "読み取り中… チャンク $chunkIndex/$totalChunks" +
                            "（$offset / ${ReadPlan.TOTAL_BYTES} bytes, 経過${elapsedSec}秒" +
                            (if (etaSec >= 0) "、残り約${etaSec}秒・推定" else "") + "）" +
                            "スマホを本体に密着させたまま動かさないでください"
                    )
                    val frame = Protocol.readMemoryFrame(offset, attemptChunk)
                    val respFrame = try {
                        transport.exchange(
                            frame, Protocol.OP_MEMORY_ACCESS,
                            "read@0x${offset.toString(16)}+$attemptChunk"
                        )
                    } catch (e: Exception) {
                        null
                    }
                    if (respFrame != null) {
                        val parsed = Protocol.parseResponse(
                            respFrame, Protocol.OP_MEMORY_ACCESS, headerSize = 6
                        )
                        if (parsed is Protocol.ParseResult.Ok && parsed.response.isOk) {
                            got = parsed.response
                        }
                    }
                    if (got != null) break
                    if (attemptChunk <= ReadPlan.MIN_CHUNK) break
                    attemptChunk = ReadPlan.downshift(attemptChunk)
                }
                if (got == null) {
                    consecutiveGapChunks++
                    offset += size
                    chunk = ReadPlan.DEFAULT_CHUNK
                    if (consecutiveGapChunks >= 3) break
                    continue
                }
                consecutiveGapChunks = 0
                val copyLen = minOf(attemptChunk, got.payload.size)
                System.arraycopy(got.payload, 0, data, offset, copyLen)
                for (i in 0 until copyLen) valid[offset + i] = true
                filled = maxOf(filled, offset + copyLen)
                offset += attemptChunk
                chunk = if (attemptChunk < ReadPlan.DEFAULT_CHUNK)
                    minOf(ReadPlan.DEFAULT_CHUNK, attemptChunk * 2)
                else ReadPlan.DEFAULT_CHUNK
            }

            progress("終了しています…")
            runCatching {
                transport.exchange(Protocol.endFrame(ok = true), Protocol.OP_END, "end-ok")
            }
        } finally {
            transport.close()
        }

        return DeviceRead(
            data = data.copyOf(maxOf(filled, 0)),
            valid = valid.copyOf(maxOf(filled, 0)),
            durationMs = System.currentTimeMillis() - started
        )
    }
}
