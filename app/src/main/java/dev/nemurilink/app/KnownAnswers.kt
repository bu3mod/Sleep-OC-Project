package dev.nemurilink.app

import java.util.TimeZone

/**
 * "Known answers" the user reads off the HSL-002C display / knows from
 * life, entered before or after tapping. Attached to the dump JSON so the
 * first real dump can be calibrated against ground truth (which bytes hold
 * clock / sleep duration / alarm / dates) without guesswork.
 * All fields are free text as displayed. Empty = blank/unfilled.
 * v1.3.0: [unknownFields] lists field keys the user explicitly marked
 * 「不明」 (deliberately unknown) — distinct from blank (forgotten /
 * not entered), which calibration must not confuse.
 */
data class KnownAnswers(
    val deviceClock: String = "",          // 本体表示の現在時刻 (例 17:05)
    val latestSleepDuration: String = "",  // 本体表示の直近の睡眠時間 (例 6:42)
    val alarmTime: String = "",            // アラーム時刻 (例 7:00)
    val bedtime: String = "",              // 就床時刻（分かれば。例 12/26 23:40）
    val wakeTime: String = "",             // 起床時刻（分かれば。例 12/27 6:50）
    val nightsStored: String = "",         // 記録されている夜の数（分かれば）
    val batteryChangeDate: String = "",    // 電池交換日（分かれば。例 2026-12-20）
    val notes: String = "",                // その他メモ
    // v1.2.0 paper-sheet fields (added keys; v1.1.0 JSON stays readable)
    val sheetDate: String = "",            // 紙シートの日付 (例 12/27)
    val alarmType: String = "",            // 通常 / スッキリ
    val morningSleepDuration: String = "", // 朝の本体表示の睡眠時間 (例 6:42)
    val snoozeCount: String = "",          // スヌーズ回数
    val placement: String = "",            // 置き場所チェック (例 50cm以内,扇風機OFF)
    val source: String = "",               // phone / paper-manual / paper-omr / qr
    // v1.3.0: keys explicitly marked 不明 (see UNKNOWN_FIELD_LABELS)
    val unknownFields: List<String> = emptyList(),
    val enteredAtMillis: Long = 0L,
    val timezoneId: String = ""
) {
    val isEmpty: Boolean
        get() = listOf(
            deviceClock, latestSleepDuration, alarmTime, bedtime, wakeTime,
            nightsStored, batteryChangeDate, notes, sheetDate, alarmType,
            morningSleepDuration, snoozeCount, placement
        ).all { it.isBlank() } && unknownFields.isEmpty()

    fun isUnknown(key: String): Boolean = key in unknownFields

    fun summaryLines(): List<String> = (listOf(
        "本体の現在時刻" to deviceClock,
        "直近の睡眠時間（本体表示）" to latestSleepDuration,
        "アラーム時刻" to alarmTime,
        "就床時刻" to bedtime,
        "起床時刻" to wakeTime,
        "記録されている夜の数" to nightsStored,
        "電池交換日" to batteryChangeDate,
        "メモ" to notes,
        "日付（紙シート）" to sheetDate,
        "アラーム種類" to alarmType,
        "今回の睡眠時間（朝・本体表示）" to morningSleepDuration,
        "スヌーズ回数" to snoozeCount,
        "置き場所" to placement,
        "入力方法" to source
    ).filter { it.second.isNotBlank() }.map { "${it.first}: ${it.second}" } +
        if (unknownFields.isEmpty()) emptyList()
        else listOf(
            "不明（明示）" to unknownFields.joinToString("、") {
                UNKNOWN_FIELD_LABELS[it] ?: it
            }
        ).map { "${it.first}: ${it.second}" })

    fun toJsonValue(): Map<String, Any?> = linkedMapOf(
        "deviceClock" to deviceClock,
        "latestSleepDuration" to latestSleepDuration,
        "alarmTime" to alarmTime,
        "bedtime" to bedtime,
        "wakeTime" to wakeTime,
        "nightsStored" to nightsStored,
        "batteryChangeDate" to batteryChangeDate,
        "notes" to notes,
        "sheetDate" to sheetDate,
        "alarmType" to alarmType,
        "morningSleepDuration" to morningSleepDuration,
        "snoozeCount" to snoozeCount,
        "placement" to placement,
        "source" to source,
        "unknownFields" to unknownFields,
        "enteredAtMillis" to enteredAtMillis,
        "timezoneId" to timezoneId
    )

    fun toJson(): String = MiniJson.stringify(toJsonValue())

    companion object {
        /** Canonical keys that can be marked 不明, with Japanese labels.
         *  Sheet keys match SheetLayout field keys (date = sheetDate). */
        val UNKNOWN_FIELD_LABELS: Map<String, String> = linkedMapOf(
            "date" to "日付",
            "deviceClock" to "本体表示の現在時刻",
            "alarmTime" to "アラーム時刻",
            "alarmType" to "アラーム種類",
            "latestSleepDuration" to "前回の睡眠時間",
            "bedtime" to "就床時刻",
            "placement" to "置き場所",
            "wakeTime" to "起床・測定終了時刻",
            "morningSleepDuration" to "今回の睡眠時間",
            "snoozeCount" to "スヌーズ回数",
            "nightsStored" to "記録されている夜の数",
            "batteryChangeDate" to "電池交換日"
        )

        fun stamped(
            deviceClock: String, latestSleepDuration: String, alarmTime: String,
            bedtime: String, wakeTime: String, nightsStored: String,
            batteryChangeDate: String, notes: String,
            sheetDate: String = "", alarmType: String = "",
            morningSleepDuration: String = "", snoozeCount: String = "",
            placement: String = "", source: String = "",
            unknownFields: List<String> = emptyList()
        ): KnownAnswers = KnownAnswers(
            deviceClock.trim(), latestSleepDuration.trim(), alarmTime.trim(),
            bedtime.trim(), wakeTime.trim(), nightsStored.trim(),
            batteryChangeDate.trim(), notes.trim(),
            sheetDate.trim(), alarmType.trim(), morningSleepDuration.trim(),
            snoozeCount.trim(), placement.trim(), source.trim(),
            enteredAtMillis = System.currentTimeMillis(),
            timezoneId = TimeZone.getDefault().id
        )

        fun fromJsonValue(v: Any?): KnownAnswers {
            val m = v.asMap()
            if (m.isEmpty()) return KnownAnswers()
            fun s(k: String) = m[k].asStringOrNull() ?: ""
            return KnownAnswers(
                deviceClock = s("deviceClock"),
                latestSleepDuration = s("latestSleepDuration"),
                alarmTime = s("alarmTime"),
                bedtime = s("bedtime"),
                wakeTime = s("wakeTime"),
                nightsStored = s("nightsStored"),
                batteryChangeDate = s("batteryChangeDate"),
                notes = s("notes"),
                sheetDate = s("sheetDate"),
                alarmType = s("alarmType"),
                morningSleepDuration = s("morningSleepDuration"),
                snoozeCount = s("snoozeCount"),
                placement = s("placement"),
                source = s("source"),
                unknownFields = m["unknownFields"].asList()
                    .mapNotNull { it.asStringOrNull() }
                    .filter { it in UNKNOWN_FIELD_LABELS }.distinct(),
                enteredAtMillis = m["enteredAtMillis"].asLongOrNull() ?: 0L,
                timezoneId = s("timezoneId")
            )
        }

        fun fromJson(text: String): KnownAnswers =
            runCatching { fromJsonValue(MiniJson.parse(text)) }.getOrDefault(KnownAnswers())
    }
}
