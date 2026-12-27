package dev.nemurilink.app

/**
 * QR payloads for the paper workflow (v1.2.0). Pure Kotlin, unit-tested.
 *
 * Types:
 *  - Sheet template QR (printed on the paper sheet):
 *      {"t":"nemurilink-sheet","v":2,"sheet":"A4-1night-v2"}
 *    Also the four corner QRs use a short form for OMR orientation:
 *      nemurilink-sheet:v2:TL / TR / BR / BL
 *    (v1 sheets already delivered still decode: v1 corner/template
 *    payloads are accepted and select the v1 layout.)
 *  - Known-answer QR (generated on PC / another phone, scanned next day):
 *      {"t":"nemurilink-ka","v":1,"ka":{...compact fields...}}
 *    Compact keys keep the QR small enough to scan reliably.
 * Foreign QR codes are rejected (parse returns null / Foreign).
 */
sealed class QrPayload {
    data class SheetTemplate(val version: Int, val sheet: String) : QrPayload()
    data class Corner(val corner: String, val sheetVersion: Int = 2) : QrPayload()
    data class KnownAnswersPayload(val answers: KnownAnswers) : QrPayload()
    data class Foreign(val raw: String) : QrPayload()
}

object QrPayloads {
    const val MAX_QR_CHARS = 1200
    const val CORNER_PREFIX = "nemurilink-sheet:v2:"
    const val CORNER_PREFIX_V1 = "nemurilink-sheet:v1:"
    val CORNERS = listOf("TL", "TR", "BR", "BL")

    fun templatePayload(): String =
        """{"t":"nemurilink-sheet","v":2,"sheet":"A4-1night-v2"}"""

    fun cornerPayload(corner: String, sheetVersion: Int = 2): String =
        "nemurilink-sheet:v$sheetVersion:$corner"

    /** Compact known-answer QR text. Returns null if too long for QR. */
    fun encodeKnownAnswers(ka: KnownAnswers): String? {
        val compact = linkedMapOf<String, Any?>()
        fun put(k: String, v: String) { if (v.isNotBlank()) compact[k] = v }
        put("d", ka.sheetDate)
        put("dc", ka.deviceClock)
        put("at", ka.alarmTime)
        put("aty", ka.alarmType)
        put("lsd", ka.latestSleepDuration)
        put("bt", ka.bedtime)
        put("pl", ka.placement)
        put("wt", ka.wakeTime)
        put("msd", ka.morningSleepDuration)
        put("sn", ka.snoozeCount)
        put("ns", ka.nightsStored)
        put("bd", ka.batteryChangeDate)
        put("n", ka.notes)
        if (ka.unknownFields.isNotEmpty()) compact["u"] = ka.unknownFields
        val text = MiniJson.stringify(
            linkedMapOf("t" to "nemurilink-ka", "v" to 1, "ka" to compact)
        )
        return if (text.length <= MAX_QR_CHARS) text else null
    }

    fun parse(raw: String): QrPayload {
        val text = raw.trim()
        for ((prefix, version) in listOf(CORNER_PREFIX to 2, CORNER_PREFIX_V1 to 1)) {
            if (text.startsWith(prefix)) {
                val corner = text.removePrefix(prefix).trim().uppercase()
                return if (corner in CORNERS) QrPayload.Corner(corner, version)
                else QrPayload.Foreign(raw)
            }
        }
        val root = runCatching { MiniJson.parse(text) }.getOrNull().asMap()
        if (root.isEmpty()) return QrPayload.Foreign(raw)
        val version = root["v"].asIntOrNull() ?: return QrPayload.Foreign(raw)
        if (version !in 1..2) return QrPayload.Foreign(raw)
        return when (root["t"].asStringOrNull()) {
            "nemurilink-sheet" -> QrPayload.SheetTemplate(
                version, root["sheet"].asStringOrNull() ?: ""
            )
            "nemurilink-ka" -> {
                val m = root["ka"].asMap()
                if (m.isEmpty() && root["ka"] == null) return QrPayload.Foreign(raw)
                fun s(k: String): String {
                    val v = m[k] ?: return ""
                    // Only accept plain strings; anything else is foreign.
                    return v as? String ?: throw IllegalArgumentException(k)
                }
                try {
                    QrPayload.KnownAnswersPayload(
                        KnownAnswers(
                            deviceClock = s("dc"),
                            latestSleepDuration = s("lsd"),
                            alarmTime = s("at"),
                            bedtime = s("bt"),
                            wakeTime = s("wt"),
                            nightsStored = s("ns"),
                            batteryChangeDate = s("bd"),
                            notes = s("n"),
                            sheetDate = s("d"),
                            alarmType = s("aty"),
                            morningSleepDuration = s("msd"),
                            snoozeCount = s("sn"),
                            placement = s("pl"),
                            source = "qr",
                            unknownFields = m["u"].asList()
                                .mapNotNull { it.asStringOrNull() }
                                .filter { it in KnownAnswers.UNKNOWN_FIELD_LABELS }
                                .distinct()
                        )
                    )
                } catch (e: IllegalArgumentException) {
                    QrPayload.Foreign(raw)
                }
            }
            else -> QrPayload.Foreign(raw)
        }
    }
}
