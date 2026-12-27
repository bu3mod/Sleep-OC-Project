package dev.nemurilink.app

import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** One NFC reading session, persisted as a single JSON file. */
data class Session(
    val id: String,
    val timestampMillis: Long,
    val synthetic: Boolean,
    val systemCode: Int?,
    val idmHex: String?,
    val productIndexHex: String?,
    val dumpBaseAddress: Int,
    val dumpHex: String,
    val validHex: String, // one hex digit pair per byte: 01 = read OK, 00 = gap
    val log: String,
    val knownAnswers: KnownAnswers = KnownAnswers(),
    val timezoneId: String = java.util.TimeZone.getDefault().id,
    // Full raw mailbox payloads (label to hex), incl. leftover bytes
    // beyond each response frame. Added v1.4.0 after the first real
    // session showed record bytes only in mailbox leftovers.
    val rawMailboxPayloads: List<Pair<String, String>> = emptyList(),
    /** Wall time of the NFC session (v1.6.0 speed reporting). */
    val durationMs: Long = 0
) {
    fun dumpBytes(): ByteArray = if (dumpHex.isEmpty()) ByteArray(0) else Hex.decode(dumpHex)
    fun validArray(): BooleanArray {
        if (validHex.isEmpty()) return BooleanArray(0)
        val raw = Hex.decode(validHex)
        return BooleanArray(raw.size) { raw[it].toInt() != 0 }
    }
    fun candidates(): List<HeuristicParser.Candidate> {
        val out = mutableListOf<HeuristicParser.Candidate>()
        val bytes = dumpBytes()
        if (bytes.isNotEmpty()) out += HeuristicParser.candidates(bytes, validArray())
        // Also scan raw mailbox leftovers (record bytes may appear
        // there even when the dump itself failed).
        for ((label, hex) in rawMailboxPayloads) {
            val raw = runCatching { Hex.decode(hex) }.getOrNull() ?: continue
            if (raw.isEmpty()) continue
            for (c in HeuristicParser.candidates(raw, BooleanArray(raw.size) { true })) {
                out += c.copy(note = "mailbox残存[$label]: " + c.note)
            }
        }
        return out
    }
    fun dateLabel(): String =
        SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.JAPAN).format(Date(timestampMillis))

    fun toJson(localConfigJson: String? = null): String {
        fun esc(s: String): String = s
            .replace("\\", "\\\\").replace("\"", "\\\"")
            .replace("\n", "\\n").replace("\r", "\\r").replace("\t", "\\t")
        val cands = candidates().joinToString(",") { c ->
            """{"offset":${c.offset},"encoding":"${c.encoding}","start":"${c.start?.format() ?: ""}","end":"${c.end?.format() ?: ""}","durationMinutes":${c.durationMinutes?.toString() ?: "null"},"note":"${esc(c.note)}","contextHex":"${c.contextHex}"}"""
        }
        return """{
  "app": "NemuriLink (unofficial)",
  "version": "1.6.0",
  "id": "${esc(id)}",
  "timestampMillis": $timestampMillis,
  "durationMs": $durationMs,
  "date": "${dateLabel()}",
  "synthetic": $synthetic,
  "systemCode": ${systemCode?.let { "\"0x%04X\"".format(it) } ?: "null"},
  "idmHex": ${idmHex?.let { "\"$it\"" } ?: "null"},
  "productIndexHex": ${productIndexHex?.let { "\"$it\"" } ?: "null"},
  "dumpBaseAddress": $dumpBaseAddress,
  "dumpHex": "$dumpHex",
  "validHex": "$validHex",
  "timezoneId": "${esc(timezoneId)}",
  "knownAnswers": ${knownAnswers.toJson()},
  "localParse": ${localConfigJson?.let { runCatching { MiniJson.stringify(localParse(it).toJsonValue()) }.getOrDefault("null") } ?: "null"},
  "estimatedCandidatesUnverified": [$cands],
  "rawMailboxPayloads": [${rawMailboxPayloads.joinToString(",") { (label, hex) -> "{\"label\":\"${esc(label)}\",\"hex\":\"$hex\"}" }}],
  "log": "${esc(log)}"
}"""
    }

    /** Config-driven local parse (see LocalParser). Uncalibrated => no records. */
    fun localParse(configJson: String): LocalParser.Result =
        LocalParser.parse(
            LocalParser.parseConfig(configJson), dumpBytes(), validArray(), dumpBaseAddress
        )

    fun candidatesCsv(): String {
        val sb = StringBuilder()
        sb.append("session_id,date,synthetic,offset,encoding,start,end,duration_minutes,note\n")
        for (c in candidates()) {
            sb.append(
                listOf(
                    id, dateLabel(), synthetic.toString(), c.offset.toString(), c.encoding,
                    c.start?.format() ?: "", c.end?.format() ?: "",
                    c.durationMinutes?.toString() ?: "", c.note
                ).joinToString(",") { "\"" + it.replace("\"", "\"\"") + "\"" }
            ).append("\n")
        }
        return sb.toString()
    }

    companion object {
        fun fromJson(text: String): Session? {
            fun strField(name: String): String? {
                // Index-based extraction (regex over multi-KB hex fields
                // can stack-overflow the pattern engine).
                val key = "\"$name\""
                val keyPos = text.indexOf(key)
                if (keyPos < 0) return null
                val colon = text.indexOf(':', keyPos + key.length)
                if (colon < 0) return null
                var i = colon + 1
                while (i < text.length && text[i].isWhitespace()) i++
                if (i >= text.length || text[i] != '"') return null
                i++
                val sb = StringBuilder()
                while (i < text.length) {
                    val c = text[i]
                    if (c == '\\' && i + 1 < text.length) {
                        when (text[i + 1]) {
                            'n' -> sb.append('\n')
                            'r' -> sb.append('\r')
                            't' -> sb.append('\t')
                            '"' -> sb.append('"')
                            '\\' -> sb.append('\\')
                            else -> sb.append(text[i + 1])
                        }
                        i += 2
                    } else if (c == '"') {
                        return sb.toString()
                    } else {
                        sb.append(c)
                        i++
                    }
                }
                return null
            }
            fun longField(name: String): Long? =
                Regex("\"$name\"\\s*:\\s*(-?\\d+)").find(text)?.groupValues?.get(1)?.toLongOrNull()
            fun boolField(name: String): Boolean =
                Regex("\"$name\"\\s*:\\s*(true|false)").find(text)?.groupValues?.get(1) == "true"
            val id = strField("id") ?: return null
            val systemCodeText = strField("systemCode")
            val rootMap = runCatching { MiniJson.parse(text).asMap() }.getOrDefault(emptyMap())
            return Session(
                id = id,
                timestampMillis = longField("timestampMillis") ?: 0L,
                synthetic = boolField("synthetic"),
                systemCode = systemCodeText?.removePrefix("0x")?.toIntOrNull(16),
                idmHex = strField("idmHex"),
                productIndexHex = strField("productIndexHex"),
                dumpBaseAddress = (longField("dumpBaseAddress") ?: 0L).toInt(),
                dumpHex = strField("dumpHex") ?: "",
                validHex = strField("validHex") ?: "",
                log = strField("log") ?: "",
                knownAnswers = KnownAnswers.fromJsonValue(rootMap["knownAnswers"]),
                timezoneId = strField("timezoneId") ?: "",
                rawMailboxPayloads = (rootMap["rawMailboxPayloads"] as? List<*>)?.mapNotNull { item ->
                    val m = item as? Map<*, *> ?: return@mapNotNull null
                    val label = m["label"] as? String ?: return@mapNotNull null
                    val hex = m["hex"] as? String ?: return@mapNotNull null
                    label to hex
                } ?: emptyList(),
                durationMs = longField("durationMs") ?: 0L
            )
        }
    }
}

class SessionStore(private val dir: File) {
    init { dir.mkdirs() }

    fun save(session: Session) {
        File(dir, "${session.id}.json").writeText(session.toJson())
    }

    fun list(): List<Session> =
        (dir.listFiles { f -> f.name.endsWith(".json") } ?: emptyArray())
            .mapNotNull { runCatching { Session.fromJson(it.readText()) }.getOrNull() }
            .sortedByDescending { it.timestampMillis }

    fun delete(id: String) {
        File(dir, "$id.json").delete()
    }
}
