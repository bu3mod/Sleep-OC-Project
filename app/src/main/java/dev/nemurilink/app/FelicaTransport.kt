package dev.nemurilink.app

import android.nfc.tech.NfcF

/** Minimal channel abstraction so retry logic is unit-testable off-device. */
interface NfcChannel {
    val isConnected: Boolean
    fun connect()
    fun transceive(frame: ByteArray): ByteArray
    fun close()
}

class AndroidNfcChannel(private val nfcF: NfcF) : NfcChannel {
    override val isConnected: Boolean get() = nfcF.isConnected
    override fun connect() = nfcF.connect()
    override fun transceive(frame: ByteArray): ByteArray = nfcF.transceive(frame)
    override fun close() = nfcF.close()
}

/**
 * NFC-F transport mirroring the original app's direct-NfcF path
 * (module.ap): polling, mailbox block write/read via service 0x0009,
 * blocks 0xB0.., plus the 0x000B/block 0x82 identity check used after
 * FeliCa Lite (0x88B4) polling.
 *
 * Retry/timing behaviour copied from the original (evidence: module.ap
 * smali + module.aj):
 *  - 50 ms sleep before EVERY transceive.
 *  - Mailbox write retries up to 5 attempts on any exception
 *    ("send retry over").
 *  - Mailbox read retries up to N attempts (20 for memory/GPI reads,
 *    50 for END) on any exception including TagLostException
 *    ("receive retry over"), reconnecting if needed. This matters:
 *    the device appears to drop the RF link (TagLost) while it is
 *    still preparing a memory-read response in the mailbox, and the
 *    original simply keeps re-reading until the response is ready.
 *    NemuriLink v1.1.0 gave up after the first TagLost and lost the
 *    whole dump (real session 2026-12-27 18:37, see CALIBRATION.md).
 *  - Whole-exchange retry (rewrite command + re-read) on response
 *    type errors, up to 20 times / 4500 ms (module.aj.a(ac,int)).
 *
 * Every raw frame is logged (hex, with per-step timing) and every raw
 * mailbox payload (full 192 bytes, including leftover bytes beyond the
 * response frame) is captured via [rawSink] so record bytes that show
 * up in mailbox leftovers are never lost again.
 */
class FelicaTransport(
    private val channel: NfcChannel,
    private val log: (String) -> Unit,
    private val rawSink: (label: String, payload: ByteArray) -> Unit = { _, _ -> }
) {
    constructor(
        nfcF: NfcF,
        log: (String) -> Unit,
        rawSink: (label: String, payload: ByteArray) -> Unit = { _, _ -> }
    ) : this(AndroidNfcChannel(nfcF), log, rawSink)

    var idm: ByteArray? = null
        private set
    var pmm: ByteArray? = null
        private set
    var systemCode: Int? = null
        private set
    /** Stats of the most recent exchange, for per-chunk timing logs. */
    var lastExchangeReads: Int = 0
        private set
    var lastExchangeMs: Long = 0
        private set

    /**
     * One logical transceive with original-style retries.
     * [maxAttempts] = 1 for polling (original does not retry polling
     * inside ap.a; aj alternates system codes instead).
     */
    private fun transceive(frame: ByteArray, label: String, maxAttempts: Int = 1): ByteArray {
        var lastError: Exception? = null
        for (attempt in 1..maxAttempts) {
            val t0 = System.currentTimeMillis()
            try {
                if (!channel.isConnected) {
                    runCatching { channel.connect() }
                        .onFailure { log("connect before $label failed: ${it.javaClass.simpleName}: ${it.message}") }
                }
                Thread.sleep(50) // original: 50 ms before each transceive
                log("TX[$label] attempt=$attempt ${Hex.encode(frame, " ")}")
                val resp = channel.transceive(frame)
                val dt = System.currentTimeMillis() - t0
                log("RX[$label] attempt=$attempt ${dt}ms ${Hex.encode(resp, " ")}")
                return resp
            } catch (e: Exception) {
                val dt = System.currentTimeMillis() - t0
                lastError = e
                log(
                    "TX/RX[$label] attempt=$attempt/${maxAttempts} failed after ${dt}ms: " +
                        "${e.javaClass.simpleName}: ${e.message}"
                )
                if (attempt >= maxAttempts) break
                // Tag may have dropped while the device prepares a
                // response; original reconnects (isConnected check at
                // loop top) and retries after the 50 ms sleep.
                runCatching { channel.close() }
            }
        }
        throw lastError ?: IllegalStateException("$label failed")
    }

    /**
     * Polling command: 06 00 <systemCode BE> 00 00
     * Response: [18][01][IDm 8][PMm 8]
     */
    fun poll(systemCode: Int): Boolean {
        val cmd = byteArrayOf(
            0x06, 0x00,
            (systemCode shr 8).toByte(), (systemCode and 0xFF).toByte(),
            0x00, 0x00
        )
        val resp = try {
            transceive(cmd, "poll %04X".format(systemCode), maxAttempts = 1)
        } catch (e: Exception) {
            log("poll %04X failed: ${e.javaClass.simpleName}: ${e.message}".format(systemCode))
            return false
        }
        if (resp.size != 18 || (resp[0].toInt() and 0xFF) != 18 || (resp[1].toInt() and 0xFF) != 0x01) {
            log("poll %04X: unexpected response".format(systemCode))
            return false
        }
        idm = resp.copyOfRange(2, 10)
        pmm = resp.copyOfRange(10, 18)
        this.systemCode = systemCode
        log("poll %04X OK IDm=%s PMm=%s".format(systemCode, Hex.encode(idm!!), Hex.encode(pmm!!)))
        return true
    }

    /**
     * Identity check the original performs after 0x88B4 polling only
     * (not on the 0xFEE1 path): service 0x000B, block 0x82,
     * expecting block bytes [8]=0x00 [9]=0x53. Warning only here.
     */
    fun checkIdentityBlock(): Boolean {
        val idm = idm ?: return false
        val cmd = ByteArray(16)
        cmd[0] = 16
        cmd[1] = 0x06
        System.arraycopy(idm, 0, cmd, 2, 8)
        cmd[10] = 1
        cmd[11] = (Protocol.SERVICE_CHECK and 0xFF).toByte()
        cmd[12] = (Protocol.SERVICE_CHECK shr 8).toByte()
        cmd[13] = 1
        cmd[14] = 0x80.toByte()
        cmd[15] = Protocol.BLOCK_CHECK.toByte()
        val resp = try {
            transceive(cmd, "check-block", maxAttempts = 3)
        } catch (e: Exception) {
            log("check-block failed: ${e.javaClass.simpleName}: ${e.message}")
            return false
        }
        val block = parseReadResponse(resp, "check-block") ?: return false
        rawSink("check-block", block)
        if (block.size >= 10 && block[8].toInt() == 0 && (block[9].toInt() and 0xFF) == 0x53) {
            log("check-block OK (bytes[8..9]=00 53)")
            return true
        }
        log("check-block WARNING: bytes[8..9] != 00 53 (block=${Hex.encode(block, " ")})")
        return false
    }

    /** Write an application frame into mailbox blocks 0xB0... (retry x5, original). */
    fun writeMailbox(frame: ByteArray) {
        val idm = idm ?: throw IllegalStateException("not polled")
        val blockCount = (frame.size + 15) / 16
        require(blockCount <= Protocol.READ_BLOCK_COUNT) { "frame too large: ${frame.size}" }
        val cmd = ByteArray(14 + blockCount * 2 + blockCount * 16)
        cmd[1] = 0x08 // Write Without Encryption
        System.arraycopy(idm, 0, cmd, 2, 8)
        cmd[10] = 1
        cmd[11] = (Protocol.SERVICE_MAILBOX and 0xFF).toByte()
        cmd[12] = (Protocol.SERVICE_MAILBOX shr 8).toByte()
        cmd[13] = blockCount.toByte()
        var pos = 14
        for (i in 0 until blockCount) {
            cmd[pos++] = 0x80.toByte()
            cmd[pos++] = (Protocol.BLOCK_BASE + i).toByte()
        }
        for (i in 0 until blockCount) {
            val srcPos = i * 16
            val len = minOf(16, frame.size - srcPos)
            if (len > 0) System.arraycopy(frame, srcPos, cmd, pos, len)
            pos += 16
        }
        cmd[0] = cmd.size.toByte()
        val resp = transceive(cmd, "write-mailbox", maxAttempts = 5)
        checkStatusResponse(resp, 0x09, "write-mailbox")
    }

    /**
     * Read mailbox blocks 0xB0..0xBB and return the FULL raw payload
     * (up to 192 bytes), capturing it via [rawSink]. Retries on
     * TagLost etc. up to [maxAttempts] (original: 20, END: 50).
     */
    fun readMailboxRaw(label: String = "read-mailbox", maxAttempts: Int = 20): ByteArray {
        val idm = idm ?: throw IllegalStateException("not polled")
        val blocks = Protocol.READ_BLOCK_COUNT
        val cmd = ByteArray(14 + blocks * 2)
        cmd[0] = cmd.size.toByte()
        cmd[1] = 0x06 // Read Without Encryption
        System.arraycopy(idm, 0, cmd, 2, 8)
        cmd[10] = 1
        cmd[11] = (Protocol.SERVICE_MAILBOX and 0xFF).toByte()
        cmd[12] = (Protocol.SERVICE_MAILBOX shr 8).toByte()
        cmd[13] = blocks.toByte()
        var pos = 14
        for (i in 0 until blocks) {
            cmd[pos++] = 0x80.toByte()
            cmd[pos++] = (Protocol.BLOCK_BASE + i).toByte()
        }
        val resp = transceive(cmd, label, maxAttempts = maxAttempts)
        val data = parseReadResponse(resp, label)
            ?: throw IllegalStateException("$label: bad response")
        rawSink(label, data)
        return data
    }

    /** Read mailbox and return the application frame (first byte = length). */
    fun readMailbox(label: String = "read-mailbox", maxAttempts: Int = 20): ByteArray {
        val data = readMailboxRaw(label, maxAttempts)
        return frameFromMailbox(data, label)
    }

    private fun frameFromMailbox(data: ByteArray, label: String): ByteArray {
        if (data.isEmpty()) throw IllegalStateException("$label: empty data")
        val frameLen = data[0].toInt() and 0xFF
        if (frameLen <= 0 || frameLen > data.size) {
            log("$label WARNING: frame length byte $frameLen, data ${data.size} bytes; returning all data")
            return data
        }
        return data.copyOf(frameLen)
    }

    private fun checkStatusResponse(resp: ByteArray, expectedCode: Int, label: String) {
        if (resp.size < 12 || (resp[0].toInt() and 0xFF) != resp.size ||
            (resp[1].toInt() and 0xFF) != expectedCode
        ) {
            throw IllegalStateException("$label: unexpected response ${Hex.encode(resp, " ")}")
        }
        val sf1 = resp[10].toInt() and 0xFF
        val sf2 = resp[11].toInt() and 0xFF
        if (sf1 == 0xFF) {
            throw IllegalStateException(
                "$label: status flag error SF1=FF SF2=%02X (%s)".format(
                    sf2,
                    when (sf2) {
                        0xA1 -> "invalid service number"
                        0xA2 -> "invalid block number"
                        else -> "unexpected"
                    }
                )
            )
        }
    }

    private fun parseReadResponse(resp: ByteArray, label: String): ByteArray? {
        if (resp.size < 13 || (resp[0].toInt() and 0xFF) != resp.size ||
            (resp[1].toInt() and 0xFF) != 0x07
        ) {
            log("$label: unexpected response")
            return null
        }
        val sf1 = resp[10].toInt() and 0xFF
        val sf2 = resp[11].toInt() and 0xFF
        if (sf1 == 0xFF) {
            log("$label: status flag error SF1=FF SF2=%02X".format(sf2))
            return null
        }
        val blockCount = resp[12].toInt() and 0xFF
        if (blockCount <= 0 || blockCount > 12) {
            log("$label: invalid block count $blockCount")
            return null
        }
        val dataLen = minOf(blockCount * 16, resp.size - 13)
        return resp.copyOfRange(13, 13 + dataLen)
    }

    /**
     * Send an application frame and wait for its response frame.
     *
     * Original behaviour (aj.a(ac,20) + ap.b(20)): rewrite+re-read on
     * response-type errors up to 20 times / 4500 ms, and each mailbox
     * read itself retries TagLost up to 20 times with 50 ms sleeps.
     * Here: read attempts are single transceives inside one loop so we
     * can interleave "retry READ only" (response may already be
     * prepared in the mailbox) with periodic command rewrites.
     */
    fun exchange(
        frame: ByteArray,
        expectedOpcode: Int,
        label: String,
        timeoutMs: Long = 4500,
        maxReads: Int = 20
    ): ByteArray {
        val started = System.currentTimeMillis()
        writeMailbox(frame)
        var reads = 0
        var consecutiveReadFailures = 0
        var lastFrame: ByteArray? = null
        while (reads < maxReads && System.currentTimeMillis() - started < timeoutMs) {
            reads++
            val resp = try {
                readMailbox(label = "read-mailbox[$label]", maxAttempts = 1)
            } catch (e: Exception) {
                consecutiveReadFailures++
                log(
                    "exchange[$label] read $reads/$maxReads failed " +
                        "(${System.currentTimeMillis() - started}ms elapsed): " +
                        "${e.javaClass.simpleName}: ${e.message} — スマホを密着させたまま待機して再試行します"
                )
                if (consecutiveReadFailures >= 3 && reads < maxReads) {
                    // Response may never have been prepared; rewrite the
                    // command (original whole-exchange retry), then keep
                    // reading. Re-poll first if the link is down.
                    log("exchange[$label] rewriting command after $consecutiveReadFailures read failures")
                    if (!channel.isConnected) {
                        systemCode?.let { sc ->
                            if (poll(sc)) log("exchange[$label] re-poll OK")
                        }
                    }
                    runCatching { writeMailbox(frame) }
                        .onFailure { log("exchange[$label] rewrite failed: ${it.javaClass.simpleName}: ${it.message}") }
                    consecutiveReadFailures = 0
                }
                Thread.sleep(20)
                continue
            }
            consecutiveReadFailures = 0
            lastFrame = resp
            val code = if (resp.size >= 2) resp[1].toInt() and 0xFF else -1
            if (code == (expectedOpcode or 0x80) || code == 0xFF) {
                lastExchangeReads = reads
                lastExchangeMs = System.currentTimeMillis() - started
                log(
                    "exchange[$label] response after $reads read(s), " +
                        "${System.currentTimeMillis() - started}ms: ${Hex.encode(resp, " ")}"
                )
                return resp
            }
            log(
                "exchange[$label] read $reads: stale/unexpected code 0x${code.toString(16)}, waiting"
            )
            Thread.sleep(20)
        }
        val lf = lastFrame
        if (lf != null) {
            log("exchange[$label] giving up after $reads reads; last frame: ${Hex.encode(lf, " ")}")
            return lf
        }
        throw IllegalStateException(
            "exchange[$label]: no mailbox response after $reads reads / " +
                "${System.currentTimeMillis() - started}ms (TagLostが続いています。" +
                "スマホを本体に密着させたまま動かさず、もう一度かざしてください)"
        )
    }

    fun close() {
        runCatching { channel.close() }
    }
}
