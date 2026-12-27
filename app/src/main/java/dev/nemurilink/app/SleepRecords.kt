package dev.nemurilink.app

import java.time.LocalDateTime
import java.time.format.DateTimeFormatter
import java.time.temporal.ChronoUnit

/**
 * Calibrated HSL-002C sleep-record parser (v1.5.0).
 *
 * Calibrated from the first full real dump
 * (sessions/session-20261227-185852, 2048 bytes, 2026-12-27 18:58 JST)
 * against known answers: latest displayed sleep 4h32m, device clock
 * 2026-12-27 18:40, alarm AM 05:57 set after battery insertion.
 * See CALIBRATION.md for the memory map and confidence levels.
 *
 * Memory map (dump base 0):
 *  - 0x00D0 setting block: [2B unknown][00][alarm HH MM binary]
 *    [datetime binary = clock-set/last-setting candidate][00][01]
 *    [0x3C=60][05][0x1E=30][FF]. Alarm 05:57 appears as 05 39
 *    (binary), which also settles record alarm bytes 04 32 = 04:50.
 *  - 0x00E0 status block: [2B unknown][datetime = dump-time
 *    candidate][11B random-looking, possibly pairing material]...
 *  - 0x011E.. record slots, 64-byte stride, 14 records + 1 empty
 *    slot at 0x049E. Ring order: oldest is not slot 0; sort by
 *    bed-in datetime.
 *
 * Record slot layout (offset from slot base):
 *   +0..1   unknown 2 bytes (checksum candidate; no standard
 *           CRC16/sum variant matched, and one value repeats)
 *   +2..6   bed-in datetime (binary YY MM DD hh mm, year-2000)
 *   +7..11  sleep datetime (always bed-in + 5 min in the dump)
 *   +12..16 bed-out datetime (measurement end)
 *   +17..21 wakeup datetime (first awakening; all-FF if the
 *           measurement ended before the alarm, e.g. 2014-04-25)
 *   +22     00 (unknown)
 *   +23..24 alarm HH MM (binary; 04 32 = 04:50 in all old records)
 *   +25     alarm kind (01 = sukkiri candidate)
 *   +26     60 (alarm sound seconds candidate)
 *   +27     5 (snooze interval minutes candidate)
 *   +28     snooze count (wake->bed-out ~= count * interval + 0..3)
 *   +29     30 (sukkiri window minutes candidate)
 *   +30     00 (unknown)
 *   +31..63 movement area candidate (mostly FF; non-FF cluster at
 *           +34..38, occasionally +56/57). Bit semantics are
 *           PROVISIONAL: exposed as raw bits, never as fact.
 *
 * Sleeping time as displayed on the device = bed-out - sleep:
 * the newest record (2014-06-11, sleep 00:23, bed-out 04:55) gives
 * exactly 272 min = 4h32m, matching the known answer. No other
 * duration variant of any record equals 272.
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
    }

    data class SleepRecord(
        val slot: Int,
        val dumpOffset: Int,
        val prefixHex: String,
        val bedIn: LocalDateTime,
        val sleep: LocalDateTime?,
        val bedOut: LocalDateTime?,
        val wakeup: LocalDateTime?,
        val alarmHour: Int?, val alarmMinute: Int?,
        val alarmKind: Int?, val alarmSoundSec: Int?,
        val snoozeIntervalMin: Int?, val snoozeCount: Int?,
        val sukkiriWindowMin: Int?,
        val movementHex: String
    ) {
        /** Device-displayed sleeping time: bed-out - sleep (calibrated). */
        val sleepingMinutes: Long? get() = minutesBetween(sleep, bedOut)
        val bedInToSleepMinutes: Long? get() = minutesBetween(bedIn, sleep)
        val sleepToWakeMinutes: Long? get() = minutesBetween(sleep, wakeup)
        val wakeToBedOutMinutes: Long? get() = minutesBetween(wakeup, bedOut)

        fun alarmLabel(): String =
            if (alarmHour != null && alarmMinute != null) "%02d:%02d".format(alarmHour, alarmMinute) else "-"

        /**
         * Provisional movement bits from slot +34..38 (the non-FF
         * cluster). 1 = bit set in a non-FF byte. Time-axis mapping
         * (10-min bins candidate) is NOT confirmed.
         */
        fun movementBitsProvisional(): List<Boolean> {
            val bytes = runCatching { Hex.decode(movementHex) }.getOrDefault(ByteArray(0))
            // movementHex starts at slot+31; cluster is +34..38 => index 3..7
            val cluster = bytes.copyOfRange(3.coerceAtMost(bytes.size), 8.coerceAtMost(bytes.size))
            return cluster.flatMap { b ->
                val v = b.toInt() and 0xFF
                if (v == 0xFF) List(8) { false }
                else (7 downTo 0).map { bit -> ((v shr bit) and 1) == 1 }
            }
        }

        fun toJsonValue(): Map<String, Any?> = linkedMapOf(
            "slot" to slot,
            "dumpOffset" to dumpOffset,
            "bedIn" to bedIn.format(FMT),
            "sleep" to sleep?.format(FMT),
            "bedOut" to bedOut?.format(FMT),
            "wakeup" to wakeup?.format(FMT),
            "sleepingMinutes" to sleepingMinutes,
            "bedInToSleepMinutes" to bedInToSleepMinutes,
            "sleepToWakeMinutes" to sleepToWakeMinutes,
            "wakeToBedOutMinutes" to wakeToBedOutMinutes,
            "alarm" to alarmLabel(),
            "alarmKind" to alarmKind,
            "alarmSoundSec" to alarmSoundSec,
            "snoozeIntervalMin" to snoozeIntervalMin,
            "snoozeCount" to snoozeCount,
            "sukkiriWindowMin" to sukkiriWindowMin,
            "prefixHex" to prefixHex,
            "movementHexProvisional" to movementHex
        )
    }

    data class Parsed(
        val setting: SettingSummary?,
        val recordsNewestFirst: List<SleepRecord>,
        val warnings: List<String>
    )

    private fun minutesBetween(a: LocalDateTime?, b: LocalDateTime?): Long? =
        if (a == null || b == null) null else ChronoUnit.MINUTES.between(a, b)

    private fun u8(dump: ByteArray, valid: BooleanArray, offset: Int): Int? =
        if (offset in dump.indices && valid.getOrElse(offset) { false }) dump[offset].toInt() and 0xFF else null

    private fun binDatetime(dump: ByteArray, valid: BooleanArray, offset: Int): LocalDateTime? {
        val p = (0 until 5).map { u8(dump, valid, offset + it) ?: return null }
        if (p.all { it == 0xFF }) return null
        return try {
            LocalDateTime.of(2000 + p[0], p[1], p[2], p[3], p[4])
        } catch (e: Exception) {
            null
        }
    }

    /** Parse a dump whose byte 0 is device address [dumpBaseAddress]. */
    fun parse(dump: ByteArray, valid: BooleanArray, dumpBaseAddress: Int): Parsed {
        val warnings = mutableListOf<String>()
        fun off(deviceOffset: Int) = deviceOffset - dumpBaseAddress

        val setting = run {
            val b = off(SETTING_OFFSET)
            val alarmH = u8(dump, valid, b + 3)
            val alarmM = u8(dump, valid, b + 4)
            if (alarmH == null || alarmM == null || alarmH > 23 || alarmM > 59) {
                warnings += "設定領域（0xD0）からアラーム時刻を読めませんでした"
                null
            } else SettingSummary(
                alarmHour = alarmH, alarmMinute = alarmM,
                settingDatetime = binDatetime(dump, valid, b + 5),
                statusDatetime = binDatetime(dump, valid, off(STATUS_OFFSET) + 2),
                alarmKind = u8(dump, valid, b + 11),
                alarmSoundSec = u8(dump, valid, b + 12),
                snoozeIntervalMin = u8(dump, valid, b + 13),
                sukkiriWindowMin = u8(dump, valid, b + 14)
            )
        }

        val records = mutableListOf<SleepRecord>()
        for (slot in 0 until RECORD_SLOTS) {
            val base = off(RECORD_BASE + slot * RECORD_STRIDE)
            if (base < 0 || base + RECORD_STRIDE > dump.size) continue
            if (!(base until base + 31).all { valid.getOrElse(it) { false } }) continue
            val bedIn = binDatetime(dump, valid, base + 2) ?: continue // empty slot
            records += SleepRecord(
                slot = slot,
                dumpOffset = base,
                prefixHex = Hex.encode(dump.copyOfRange(base, base + 2)),
                bedIn = bedIn,
                sleep = binDatetime(dump, valid, base + 7),
                bedOut = binDatetime(dump, valid, base + 12),
                wakeup = binDatetime(dump, valid, base + 17),
                alarmHour = u8(dump, valid, base + 23),
                alarmMinute = u8(dump, valid, base + 24),
                alarmKind = u8(dump, valid, base + 25),
                alarmSoundSec = u8(dump, valid, base + 26),
                snoozeIntervalMin = u8(dump, valid, base + 27),
                snoozeCount = u8(dump, valid, base + 28),
                sukkiriWindowMin = u8(dump, valid, base + 29),
                movementHex = Hex.encode(dump.copyOfRange(base + 31, base + RECORD_STRIDE))
            )
        }
        if (records.isEmpty()) warnings += "校正済みレイアウトで睡眠記録が見つかりませんでした"
        return Parsed(setting, records.sortedByDescending { it.bedIn }, warnings)
    }

    fun formatMinutes(min: Long?): String =
        if (min == null) "-" else "${min / 60}時間${min % 60}分"

    fun formatDateTime(dt: LocalDateTime?): String = dt?.format(FMT) ?: "-"

    fun recordsCsv(parsed: Parsed): String {
        val sb = StringBuilder()
        sb.append(
            "slot,bed_in,sleep,bed_out,wakeup,sleeping_minutes,bed_in_to_sleep_minutes," +
                "sleep_to_wake_minutes,wake_to_bed_out_minutes,alarm,alarm_kind," +
                "snooze_count,snooze_interval_min,sukkiri_window_min,movement_hex_provisional\n"
        )
        for (r in parsed.recordsNewestFirst) {
            sb.append(
                listOf(
                    r.slot.toString(), formatDateTime(r.bedIn), formatDateTime(r.sleep),
                    formatDateTime(r.bedOut), formatDateTime(r.wakeup),
                    r.sleepingMinutes?.toString() ?: "",
                    r.bedInToSleepMinutes?.toString() ?: "",
                    r.sleepToWakeMinutes?.toString() ?: "",
                    r.wakeToBedOutMinutes?.toString() ?: "",
                    r.alarmLabel(), r.alarmKind?.toString() ?: "",
                    r.snoozeCount?.toString() ?: "",
                    r.snoozeIntervalMin?.toString() ?: "",
                    r.sukkiriWindowMin?.toString() ?: "",
                    r.movementHex
                ).joinToString(",")
            ).append("\n")
        }
        return sb.toString()
    }

    fun recordsJson(parsed: Parsed): String = MiniJson.stringify(
        linkedMapOf<String, Any?>(
            "parser" to "NemuriLink calibrated HSL-002C (v1.5.0)",
            "setting" to parsed.setting?.let { s ->
                linkedMapOf<String, Any?>(
                    "alarm" to s.alarmLabel(),
                    "settingDatetimeCandidate" to s.settingDatetime?.format(FMT),
                    "statusDatetimeCandidate" to s.statusDatetime?.format(FMT),
                    "alarmKind" to s.alarmKind,
                    "alarmSoundSec" to s.alarmSoundSec,
                    "snoozeIntervalMin" to s.snoozeIntervalMin,
                    "sukkiriWindowMin" to s.sukkiriWindowMin
                )
            },
            "recordsNewestFirst" to parsed.recordsNewestFirst.map { it.toJsonValue() },
            "warnings" to parsed.warnings
        )
    )
}
