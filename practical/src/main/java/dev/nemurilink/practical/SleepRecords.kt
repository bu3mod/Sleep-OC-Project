package dev.nemurilink.practical

import java.time.LocalDateTime
import java.time.format.DateTimeFormatter
import java.time.temporal.ChronoUnit

/**
 * Calibrated HSL-002C sleep-record parser.
 *
 * Calibrated from real device reads against device-displayed values
 *
 * Memory map (read base 0):
 *  - 0x00D0 setting block: [2B unknown][00][alarm HH MM binary]
 *    [datetime binary][00][01][0x3C=60][05][0x1E=30][FF]
 *  - 0x00E0 status block: [2B unknown][datetime]...
 *  - 0x011E.. record slots, 64-byte stride, 14 records + 1 empty
 *    slot. Ring order: oldest is not slot 0; sort by bed-in.
 *
 * Record slot layout (offset from slot base):
 *   +0..1   unknown 2 bytes
 *   +2..6   bed-in datetime (binary YY MM DD hh mm, year-2000)
 *   +7..11  sleep datetime
 *   +12..16 bed-out datetime (measurement end)
 *   +17..21 wakeup datetime (first awakening; all-FF if the
 *           measurement ended before the alarm)
 *   +22     00 (unknown)
 *   +23..24 alarm HH MM (binary)
 *   +25     alarm kind (01 = sukkiri candidate)
 *   +26     60 (alarm sound seconds candidate)
 *   +27     5 (snooze interval minutes candidate)
 *   +28     snooze count
 *   +29     30 (sukkiri window minutes candidate)
 *   +30     00 (unknown)
 *   +31..63 not used by this app
 *
 * Sleeping time as displayed on the device = bed-out - sleep.
 */
object SleepRecords {

    const val SETTING_OFFSET = 0xD0
    const val STATUS_OFFSET = 0xE0
    const val RECORD_BASE = 0x11E
    const val RECORD_STRIDE = 64
    const val RECORD_SLOTS = 15 // 14 records + 1 empty slot observed

    private val FMT: DateTimeFormatter = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm")

    data class SettingSummary(
        val alarmHour: Int?, val alarmMinute: Int?,
        val settingDatetime: LocalDateTime?,
        val statusDatetime: LocalDateTime?,
        val alarmKind: Int?, val alarmSoundSec: Int?,
        val snoozeIntervalMin: Int?, val sukkiriWindowMin: Int?
    ) {
        fun alarmLabel(): String =
            if (alarmHour != null && alarmMinute != null) "%02d:%02d".format(alarmHour, alarmMinute) else "-"

        fun toJsonValue(): Map<String, Any?> = linkedMapOf(
            "alarm" to alarmLabel(),
            "alarmHour" to alarmHour,
            "alarmMinute" to alarmMinute,
            "settingDatetime" to settingDatetime?.format(FMT),
            "statusDatetime" to statusDatetime?.format(FMT),
            "alarmKind" to alarmKind,
            "alarmSoundSec" to alarmSoundSec,
            "snoozeIntervalMin" to snoozeIntervalMin,
            "sukkiriWindowMin" to sukkiriWindowMin
        )

        companion object {
            fun fromJsonValue(m: Map<String, Any?>): SettingSummary? {
                if (m.isEmpty()) return null
                fun dt(key: String): LocalDateTime? =
                    (m[key] as? String)?.let {
                        runCatching { LocalDateTime.parse(it, FMT) }.getOrNull()
                    }
                return SettingSummary(
                    alarmHour = m["alarmHour"].asIntOrNull(),
                    alarmMinute = m["alarmMinute"].asIntOrNull(),
                    settingDatetime = dt("settingDatetime"),
                    statusDatetime = dt("statusDatetime"),
                    alarmKind = m["alarmKind"].asIntOrNull(),
                    alarmSoundSec = m["alarmSoundSec"].asIntOrNull(),
                    snoozeIntervalMin = m["snoozeIntervalMin"].asIntOrNull(),
                    sukkiriWindowMin = m["sukkiriWindowMin"].asIntOrNull()
                )
            }
        }
    }

    data class SleepRecord(
        val bedIn: LocalDateTime,
        val sleep: LocalDateTime?,
        val bedOut: LocalDateTime?,
        val wakeup: LocalDateTime?,
        val alarmHour: Int?, val alarmMinute: Int?,
        val alarmKind: Int?, val alarmSoundSec: Int?,
        val snoozeIntervalMin: Int?, val snoozeCount: Int?,
        val sukkiriWindowMin: Int?
    ) {
        /** Device-displayed sleeping time: bed-out - sleep (calibrated). */
        val sleepingMinutes: Long? get() = minutesBetween(sleep, bedOut)
        val bedInToSleepMinutes: Long? get() = minutesBetween(bedIn, sleep)
        val sleepToWakeMinutes: Long? get() = minutesBetween(sleep, wakeup)
        val wakeToBedOutMinutes: Long? get() = minutesBetween(wakeup, bedOut)

        fun alarmLabel(): String =
            if (alarmHour != null && alarmMinute != null) "%02d:%02d".format(alarmHour, alarmMinute) else "-"

        fun toJsonValue(): Map<String, Any?> = linkedMapOf(
            "bedIn" to bedIn.format(FMT),
            "sleep" to sleep?.format(FMT),
            "bedOut" to bedOut?.format(FMT),
            "wakeup" to wakeup?.format(FMT),
            "sleepingMinutes" to sleepingMinutes,
            "bedInToSleepMinutes" to bedInToSleepMinutes,
            "sleepToWakeMinutes" to sleepToWakeMinutes,
            "wakeToBedOutMinutes" to wakeToBedOutMinutes,
            "alarm" to alarmLabel(),
            "alarmHour" to alarmHour,
            "alarmMinute" to alarmMinute,
            "alarmKind" to alarmKind,
            "alarmSoundSec" to alarmSoundSec,
            "snoozeIntervalMin" to snoozeIntervalMin,
            "snoozeCount" to snoozeCount,
            "sukkiriWindowMin" to sukkiriWindowMin
        )

        companion object {
            fun fromJsonValue(m: Map<String, Any?>): SleepRecord? {
                fun dt(key: String): LocalDateTime? =
                    (m[key] as? String)?.let {
                        runCatching { LocalDateTime.parse(it, FMT) }.getOrNull()
                    }
                val bedIn = dt("bedIn") ?: return null
                return SleepRecord(
                    bedIn = bedIn,
                    sleep = dt("sleep"),
                    bedOut = dt("bedOut"),
                    wakeup = dt("wakeup"),
                    alarmHour = m["alarmHour"].asIntOrNull(),
                    alarmMinute = m["alarmMinute"].asIntOrNull(),
                    alarmKind = m["alarmKind"].asIntOrNull(),
                    alarmSoundSec = m["alarmSoundSec"].asIntOrNull(),
                    snoozeIntervalMin = m["snoozeIntervalMin"].asIntOrNull(),
                    snoozeCount = m["snoozeCount"].asIntOrNull(),
                    sukkiriWindowMin = m["sukkiriWindowMin"].asIntOrNull()
                )
            }
        }
    }

    data class Parsed(
        val setting: SettingSummary?,
        val recordsNewestFirst: List<SleepRecord>,
        val warnings: List<String>
    )

    private fun minutesBetween(a: LocalDateTime?, b: LocalDateTime?): Long? =
        if (a == null || b == null) null else ChronoUnit.MINUTES.between(a, b)

    private fun u8(data: ByteArray, valid: BooleanArray, offset: Int): Int? =
        if (offset in data.indices && valid.getOrElse(offset) { false }) data[offset].toInt() and 0xFF else null

    private fun binDatetime(data: ByteArray, valid: BooleanArray, offset: Int): LocalDateTime? {
        val p = (0 until 5).map { u8(data, valid, offset + it) ?: return null }
        if (p.all { it == 0xFF }) return null
        return try {
            LocalDateTime.of(2000 + p[0], p[1], p[2], p[3], p[4])
        } catch (e: Exception) {
            null
        }
    }

    /** Parse device memory whose byte 0 is device address [baseAddress]. */
    fun parse(data: ByteArray, valid: BooleanArray, baseAddress: Int): Parsed {
        val warnings = mutableListOf<String>()
        fun off(deviceOffset: Int) = deviceOffset - baseAddress

        val setting = run {
            val b = off(SETTING_OFFSET)
            val alarmH = u8(data, valid, b + 3)
            val alarmM = u8(data, valid, b + 4)
            if (alarmH == null || alarmM == null || alarmH > 23 || alarmM > 59) {
                warnings += "本体のアラーム設定を読めませんでした"
                null
            } else SettingSummary(
                alarmHour = alarmH, alarmMinute = alarmM,
                settingDatetime = binDatetime(data, valid, b + 5),
                statusDatetime = binDatetime(data, valid, off(STATUS_OFFSET) + 2),
                alarmKind = u8(data, valid, b + 11),
                alarmSoundSec = u8(data, valid, b + 12),
                snoozeIntervalMin = u8(data, valid, b + 13),
                sukkiriWindowMin = u8(data, valid, b + 14)
            )
        }

        val records = mutableListOf<SleepRecord>()
        for (slot in 0 until RECORD_SLOTS) {
            val base = off(RECORD_BASE + slot * RECORD_STRIDE)
            if (base < 0 || base + RECORD_STRIDE > data.size) continue
            if (!(base until base + 31).all { valid.getOrElse(it) { false } }) continue
            val bedIn = binDatetime(data, valid, base + 2) ?: continue // empty slot
            records += SleepRecord(
                bedIn = bedIn,
                sleep = binDatetime(data, valid, base + 7),
                bedOut = binDatetime(data, valid, base + 12),
                wakeup = binDatetime(data, valid, base + 17),
                alarmHour = u8(data, valid, base + 23),
                alarmMinute = u8(data, valid, base + 24),
                alarmKind = u8(data, valid, base + 25),
                alarmSoundSec = u8(data, valid, base + 26),
                snoozeIntervalMin = u8(data, valid, base + 27),
                snoozeCount = u8(data, valid, base + 28),
                sukkiriWindowMin = u8(data, valid, base + 29)
            )
        }
        if (records.isEmpty()) warnings += "睡眠記録が見つかりませんでした"
        return Parsed(setting, records.sortedByDescending { it.bedIn }, warnings)
    }

    fun formatMinutes(min: Long?): String =
        if (min == null) "-" else "${min / 60}時間${min % 60}分"

    fun formatDateTime(dt: LocalDateTime?): String = dt?.format(FMT) ?: "-"

    fun recordsCsv(recordsNewestFirst: List<SleepRecord>): String {
        val sb = StringBuilder()
        sb.append(
            "bed_in,sleep,bed_out,wakeup,sleeping_minutes,bed_in_to_sleep_minutes," +
                "sleep_to_wake_minutes,wake_to_bed_out_minutes,alarm,alarm_kind," +
                "snooze_count,snooze_interval_min,sukkiri_window_min\n"
        )
        for (r in recordsNewestFirst) {
            sb.append(
                listOf(
                    formatDateTime(r.bedIn), formatDateTime(r.sleep),
                    formatDateTime(r.bedOut), formatDateTime(r.wakeup),
                    r.sleepingMinutes?.toString() ?: "",
                    r.bedInToSleepMinutes?.toString() ?: "",
                    r.sleepToWakeMinutes?.toString() ?: "",
                    r.wakeToBedOutMinutes?.toString() ?: "",
                    r.alarmLabel(), r.alarmKind?.toString() ?: "",
                    r.snoozeCount?.toString() ?: "",
                    r.snoozeIntervalMin?.toString() ?: "",
                    r.sukkiriWindowMin?.toString() ?: ""
                ).joinToString(",")
            ).append("\n")
        }
        return sb.toString()
    }

    fun recordsJson(
        recordsNewestFirst: List<SleepRecord>,
        setting: SettingSummary?
    ): String = MiniJson.stringify(
        linkedMapOf<String, Any?>(
            "app" to "Sleep-OC 27.2",
            "setting" to setting?.toJsonValue(),
            "recordsNewestFirst" to recordsNewestFirst.map { it.toJsonValue() }
        ), indent = 2
    )
}
