package dev.nemurilink.app

import android.nfc.Tag
import android.nfc.tech.NfcF
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * v1.6.0 speed plan (user report: ~15 min read). The 2026-12-27
 * 18:58 dump succeeded but requested 4096 bytes from a 2048-byte
 * device in 32-byte chunks with a 5000 ms NfcF timeout: 64 chunks
 * plus gap retries past end-of-memory, each failure hanging up to
 * the timeout. Fixes: start at the proven 128-byte chunk (mailbox
 * leftover frame length 136; original cap 190-header-check ~182,
 * not exceeded), downshift only on failure, default range is the
 * needed area only, FEE1 polled first (proven on this unit), and a
 * short transceive timeout so TagLost retries fail fast like the
 * original (default timeout observed 255 ms, never raised there).
 */
object ReadPlan {
    const val FAST_TOTAL_BYTES = 1280 // 0x000-0x4FF: head/setting/state/records (end 0x4DE)
    const val FULL_TOTAL_BYTES = 2048 // whole device memory (diff/calibration)
    const val DEFAULT_CHUNK = 128
    const val MIN_CHUNK = 16
    const val NFC_TIMEOUT_MS = 600 // >2x original 255ms default; retry covers device prep
    val POLL_ORDER = listOf(Protocol.SYSTEM_CODE_FEE1, Protocol.SYSTEM_CODE_FELICA_LITE)
    fun downshift(size: Int): Int = maxOf(MIN_CHUNK, size / 2)
    /** Chunk sizes for a clean run (no failures). */
    fun chunkSequence(totalBytes: Int, startChunk: Int = DEFAULT_CHUNK): List<Int> {
        val out = mutableListOf<Int>(); var left = totalBytes
        while (left > 0) { val s = minOf(startChunk, left); out += s; left -= s }
        return out
    }
}

data class DumpSettings(
    val startAddress: Int = 0,
    val totalBytes: Int = ReadPlan.FAST_TOTAL_BYTES,
    val chunkSize: Int = ReadPlan.DEFAULT_CHUNK,
    val maxChunkSize: Int = 128,
    val wordSize: Int = 1,
    val headerSize: Int = 6,
    val sendEndOk: Boolean = true
)

/**
 * Full read-only session:
 *  1. Poll 0xFEE1 first (proven on this unit), fall back to 0x88B4.
 *  2. Identity check block (warning only).
 *  3. GETPRODUCTINDEX.
 *  4. Memory dump via opcode 0x01 read entries. Address map is unknown
 *     (server config), so this scans a configurable range, records gaps
 *     where the device returns an error, and stops after consecutive
 *     failures. Nothing is written to device memory; unsent-data flags
 *     are NOT cleared.
 *  5. END OK frame (configurable).
 */
class DeviceReader(
    private val settings: DumpSettings,
    private val log: (String) -> Unit,
    private val progress: (String) -> Unit
) {
    fun read(tag: Tag): Session {
        val started = System.currentTimeMillis()
        val logLines = mutableListOf<String>()
        fun emit(line: String) {
            logLines += line
            log(line)
        }
        emit("=== NemuriLink session ${SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.JAPAN).format(Date(started))} ===")
        emit("settings: start=0x${settings.startAddress.toString(16)} total=${settings.totalBytes} chunk=${settings.chunkSize} wordSize=${settings.wordSize} headerSize=${settings.headerSize} sendEndOk=${settings.sendEndOk}")
        emit("tag techs: ${tag.techList.joinToString(",")}")
        emit("tag id: ${Hex.encode(tag.id)}")

        val nfcF = NfcF.get(tag) ?: throw IllegalStateException("このタグはNFC-Fではありません")
        emit("NfcF systemCode(extras)=${Hex.encode(nfcF.systemCode)} maxTransceiveLength=${nfcF.maxTransceiveLength} timeout(default)=${nfcF.timeout}")
        // Original never sets a timeout (255 ms default observed).
        // v1.4.0 raised it to 5000 ms, so every TagLost retry hung
        // for seconds -> ~15 min total (user report 2026-12-27).
        // 600 ms fails fast; the original-style read retries (up to
        // 20) still cover device response-preparation time, and the
        // prepared response persists in the mailbox between retries.
        nfcF.timeout = ReadPlan.NFC_TIMEOUT_MS
        emit("NfcF timeout set to ${nfcF.timeout}ms")

        val rawMailbox = mutableListOf<Pair<String, String>>()
        val transport = FelicaTransport(nfcF, { emit(it) }) { label, payload ->
            rawMailbox += label to Hex.encode(payload)
        }
        var productIndexHex: String? = null
        val dump = ByteArray(settings.totalBytes)
        val valid = BooleanArray(settings.totalBytes)
        var dumpFilled = 0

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
            } else {
                // Original validates IDm prefix 03 FE 00 1A and PMm pattern
                // on the 0xFEE1 path; log-only here.
                val idm = transport.idm
                val prefixOk = idm != null && idm.size >= 4 &&
                    (idm[0].toInt() and 0xFF) == 0x03 && (idm[1].toInt() and 0xFF) == 0xFE &&
                    idm[2].toInt() == 0 && (idm[3].toInt() and 0xFF) == 0x1A
                emit("FEE1 IDm prefix 03FE001A match: $prefixOk")
            }

            progress("機器ID（product index）を取得しています…")
            val piFrame = transport.exchange(
                Protocol.getProductIndexFrame(), Protocol.OP_GET_PRODUCT_INDEX, "get-product-index"
            )
            val pi = Protocol.parseProductIndex(piFrame) { emit("product index parse: $it") }
            if (pi != null) {
                productIndexHex = Hex.encode(pi)
                val ascii = pi.map { val c = it.toInt() and 0xFF; if (c in 0x20..0x7E) c.toChar() else '.' }
                    .joinToString("")
                emit("product index: $productIndexHex  ascii=$ascii")
                progress("機器ID: $productIndexHex")
            } else {
                emit("product index: parse failed, continuing with dump")
            }

            // Memory dump scan: start at 128, retry the SAME address
            // with a shrinking chunk (128->64->32->16) before
            // recording a gap. Partial dump is always preserved.
            var offset = 0
            var consecutiveGapChunks = 0
            var chunk = settings.chunkSize.coerceIn(16, settings.maxChunkSize)
            val dumpStarted = System.currentTimeMillis()
            var chunkIndex = 0
            val totalChunks = ReadPlan.chunkSequence(settings.totalBytes, chunk).size
            while (offset < settings.totalBytes) {
                val address = settings.startAddress + offset / settings.wordSize.coerceAtLeast(1)
                var size = minOf(chunk, settings.totalBytes - offset)
                var got: Protocol.Response? = null
                var attemptChunk = size
                val chunkStarted = System.currentTimeMillis()
                chunkIndex++
                while (true) {
                    val elapsedSec = (System.currentTimeMillis() - dumpStarted) / 1000
                    val etaSec = if (offset > 0)
                        elapsedSec * (settings.totalBytes - offset) / offset else -1
                    progress(
                        "メモリ読み取り中… チャンク $chunkIndex/$totalChunks" +
                            "（$offset / ${settings.totalBytes} bytes, 経過${elapsedSec}秒" +
                            (if (etaSec >= 0) "、残り約${etaSec}秒・推定" else "") + "）" +
                            "スマホを本体に密着させたまま動かさないでください"
                    )
                    val frame = Protocol.readMemoryFrame(address, attemptChunk)
                    val respFrame = try {
                        transport.exchange(
                            frame, Protocol.OP_MEMORY_ACCESS,
                            "read@0x${address.toString(16)}+$attemptChunk"
                        )
                    } catch (e: Exception) {
                        emit("read@0x${address.toString(16)}+$attemptChunk transport error: ${e.javaClass.simpleName}: ${e.message}")
                        null
                    }
                    if (respFrame != null) {
                        when (val parsed = Protocol.parseResponse(respFrame, Protocol.OP_MEMORY_ACCESS, settings.headerSize)) {
                            is Protocol.ParseResult.Error ->
                                emit("read@0x${address.toString(16)}+$attemptChunk parse error: ${parsed.reason}")
                            is Protocol.ParseResult.Ok -> {
                                val r = parsed.response
                                val addrEcho = if (r.header.size >= 5) {
                                    ((r.header[2].toInt() and 0x3F) shl 16) or
                                        ((r.header[3].toInt() and 0xFF) shl 8) or
                                        (r.header[4].toInt() and 0xFF)
                                } else -1
                                emit(
                                    "read@0x${address.toString(16)}+$attemptChunk result=${Protocol.resultCodeDescription(r.resultCode)} " +
                                        "payload=${r.payload.size} header=${Hex.encode(r.header, " ")} addrEcho=0x${addrEcho.toString(16)}"
                                )
                                if (r.isOk) got = r
                            }
                        }
                    }
                    if (got != null) break
                    if (attemptChunk <= 16) break
                    attemptChunk = ReadPlan.downshift(attemptChunk)
                    emit("retrying same address 0x${address.toString(16)} with chunk=$attemptChunk")
                }
                if (got == null) {
                    // Record a gap of the current chunk size and move on;
                    // stop only after several consecutive gap chunks.
                    emit("gap at offset $offset (addr 0x${address.toString(16)}), $size bytes unread")
                    consecutiveGapChunks++
                    offset += size
                    chunk = settings.chunkSize.coerceIn(16, settings.maxChunkSize)
                    if (consecutiveGapChunks >= 3) {
                        emit("stopping dump after $consecutiveGapChunks consecutive gap chunks (partial dump preserved)")
                        break
                    }
                    continue
                }
                consecutiveGapChunks = 0
                val copyLen = minOf(attemptChunk, got.payload.size)
                System.arraycopy(got.payload, 0, dump, offset, copyLen)
                for (i in 0 until copyLen) valid[offset + i] = true
                dumpFilled = maxOf(dumpFilled, offset + copyLen)
                if (got.payload.size != attemptChunk) {
                    emit("WARNING payload size ${got.payload.size} != requested $attemptChunk")
                }
                offset += attemptChunk
                emit(
                    "chunk $chunkIndex/$totalChunks addr=0x${address.toString(16)} size=$attemptChunk " +
                        "reads=${transport.lastExchangeReads} ms=${System.currentTimeMillis() - chunkStarted}"
                )
                // Stay at the proven chunk size; only downshifted
                // sizes recover gradually (x2) after a success.
                chunk = minOf(settings.maxChunkSize, maxOf(attemptChunk, chunk))
                if (attemptChunk < settings.chunkSize) {
                    chunk = minOf(settings.chunkSize, attemptChunk * 2)
                }
            }
            emit("dump done: filled=$dumpFilled / ${settings.totalBytes} bytes, valid=${valid.count { it }}")

            if (settings.sendEndOk) {
                progress("終了フレーム（END OK）を送信しています…")
                runCatching {
                    val endResp = transport.exchange(Protocol.endFrame(ok = true), Protocol.OP_END, "end-ok")
                    emit("END OK response: ${Hex.encode(endResp, " ")}")
                }.onFailure { emit("END OK failed: ${it.javaClass.simpleName}: ${it.message}") }
            }
        } finally {
            transport.close()
        }

        val trimmedDump = dump.copyOf(maxOf(dumpFilled, 0))
        val trimmedValid = valid.copyOf(maxOf(dumpFilled, 0))
        val id = "session-" + SimpleDateFormat("yyyyMMdd-HHmmss", Locale.JAPAN).format(Date(started))
        val durationMs = System.currentTimeMillis() - started
        emit("=== session end ($durationMs ms) ===")
        return Session(
            id = id,
            timestampMillis = started,
            synthetic = false,
            systemCode = transport.systemCode,
            idmHex = transport.idm?.let { Hex.encode(it) },
            productIndexHex = productIndexHex,
            dumpBaseAddress = settings.startAddress,
            dumpHex = Hex.encode(trimmedDump),
            validHex = Hex.encode(ByteArray(trimmedValid.size) { if (trimmedValid[it]) 1 else 0 }),
            log = logLines.joinToString("\n"),
            rawMailboxPayloads = rawMailbox.toList(),
            durationMs = durationMs
        )
    }

    companion object {
        /** Synthetic session for UI/parser verification without hardware. */
        fun syntheticSession(): Session {
            val now = System.currentTimeMillis()
            val dump = ByteArray(1024) { 0xFF.toByte() }
            fun bcd(v: Int) = (((v / 10) shl 4) or (v % 10)).toByte()
            fun putRecord(offset: Int, y: Int, mo: Int, d: Int, h1: Int, m1: Int, h2: Int, m2: Int) {
                // BCD start datetime, padding, BCD end datetime.
                val start = byteArrayOf(bcd(y % 100), bcd(mo), bcd(d), bcd(h1), bcd(m1), 0)
                val end = byteArrayOf(bcd(y % 100), bcd(mo), bcd(d + 1), bcd(h2), bcd(m2), 0)
                System.arraycopy(start, 0, dump, offset, start.size)
                System.arraycopy(end, 0, dump, offset + 16, end.size)
                for (i in 0 until 144) dump[offset + 64 + i] = (i % 7).toByte()
            }
            putRecord(0, 2026, 12, 25, 23, 10, 6, 40)
            putRecord(256, 2026, 12, 26, 23, 35, 7, 5)
            val valid = BooleanArray(dump.size) { true }
            return Session(
                id = "synthetic-" + SimpleDateFormat("yyyyMMdd-HHmmss", Locale.JAPAN).format(Date(now)),
                timestampMillis = now,
                synthetic = true,
                systemCode = Protocol.SYSTEM_CODE_FELICA_LITE,
                idmHex = "0000000000000000",
                productIndexHex = "53594E54484554494300000000000000",
                dumpBaseAddress = 0,
                dumpHex = Hex.encode(dump),
                validHex = Hex.encode(ByteArray(valid.size) { 1 }),
                log = "SYNTHETIC sample data (not from a real HSL-002C). " +
                    "BCD datetimes at offsets 0/16 and 256/272, small-value runs after each."
            )
        }
    }
}
