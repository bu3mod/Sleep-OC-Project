package dev.nemurilink.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDateTime

/**
 * Fixture in the real-device format: setting/status synthesized,
 * record slots from a used unit. Repo test data only — never
 * packaged into the APK. The rest of the 2048-byte dump is FF here.
 */
class SleepRecordsTest {

    private fun realDump(): ByteArray {
        val dump = ByteArray(2048) { 0xFF.toByte() }
        val setting = Hex.decode(
            "0000000600140101160000013C051EFF00001401020520"
        )
        System.arraycopy(setting, 0, dump, 0xD0, setting.size)
        val records = Hex.decode(
            "00870E050F01160E050F011B0E050F04330E050F0414000432013C05061E00FFFFFFFF00003002FFFFFFFFFFFFFFFFFF" +
            "FFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFBB3C0E051001240E051001290E051005010E0510041A000432013C05071E00FF" +
            "FFFFFF00000001FFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFF80070E0514011B0E051401200E051404" +
            "2F0E05140420000432013C05031E00FFFFFFFF00000000FFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFF" +
            "AC2B0E0514170C0E051417110E051504290E05150415000432013C05041E00FFFFFF0018050000FFFFFFFFFFFFFFFFFF" +
            "FFFFFFFFFFFFFFFFFF00FFFFFFFFFFFFCB4C0E060301010E060301060E060305110E06030432000432013C05051E00FF" +
            "FFFFFF02002E01FFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFF60E70E060400370E060401000E060405" +
            "0D0E06040417000432013C050A1E00FFFFFFFF30011900FFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFF" +
            "92150E0605010C0E060501110E060505110E0605041B000432013C050A1E00FFFFFFFF00070000FFFFFFFFFFFFFFFFFF" +
            "FFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFF42C50E060817070E0608170C0E0609042E0E0609042E000432013C05001E00FF" +
            "FFFF38050D0001FFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFF04FFFFFFFFFFFFE1660E060B00120E060B00170E060B04" +
            "370E060B0416000432013C05061E00FFFFFF0000300000FFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFF" +
            "AA2D0E041901090E0419010E0E04190430FFFFFFFFFF000432013C05001E00FFFFFFFF00000000FFFFFFFFFFFFFFFFFF" +
            "FFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFF42C50E050616270E0506162C0E050704330E05070432000432013C05001E00FF" +
            "FFFF0000220000FFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFF0001FFFFFFFFFFFFF1760E050801340E050801390E050804" +
            "270E05080417000432013C05031E00FFFFFFFF00000000FFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFF" +
            "9D1A0E050D01120E050D01170E050D04330E050D0432000432013C05001E00FFFFFFFF00000000FFFFFFFFFFFFFFFFFF" +
            "FFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFF91160E050E012E0E050E01330E050E04310E050E0431000432013C05001E00FF" +
            "FFFFFF00000000FFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFCA4DFFFFFFFFFFFFFFFFFFFFFFFFFFFF" +
            "FFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFF"
        )
        System.arraycopy(records, 0, dump, 0x11E, records.size)
        return dump
    }

    @Test
    fun parsesRealDumpRecordsNewestFirst() {
        val parsed = SleepRecords.parse(realDump(), BooleanArray(2048) { true }, 0)
        assertEquals(14, parsed.recordsNewestFirst.size)
        val newest = parsed.recordsNewestFirst.first()
        assertEquals(8, newest.slot)
        assertEquals(LocalDateTime.of(2014, 6, 11, 0, 18), newest.bedIn)
        assertEquals(LocalDateTime.of(2014, 6, 11, 0, 23), newest.sleep)
        assertEquals(LocalDateTime.of(2014, 6, 11, 4, 22), newest.wakeup)
        assertEquals(LocalDateTime.of(2014, 6, 11, 4, 55), newest.bedOut)
        // Known answer: device-displayed latest sleep 4h32m.
        assertEquals(272L, newest.sleepingMinutes)
        assertEquals("04:50", newest.alarmLabel())
        assertEquals(6, newest.snoozeCount)
        val oldest = parsed.recordsNewestFirst.last()
        assertEquals(LocalDateTime.of(2014, 4, 25, 1, 9), oldest.bedIn)
        // Ended before the alarm: wakeup field is all-FF.
        assertNull(oldest.wakeup)
        // Ring order is by datetime, not slot: slots are not sorted.
        val slots = parsed.recordsNewestFirst.map { it.slot }
        assertTrue(slots != slots.sorted())
    }

    @Test
    fun parsesRealDumpSettingAlarmAndClockCandidates() {
        val parsed = SleepRecords.parse(realDump(), BooleanArray(2048) { true }, 0)
        val st = parsed.setting!!
        // Alarm 06:00 stored binary.
        assertEquals("06:00", st.alarmLabel())
        assertEquals(LocalDateTime.of(2020, 1, 1, 22, 0), st.settingDatetime)
        assertEquals(LocalDateTime.of(2020, 1, 2, 5, 32), st.statusDatetime)
    }

    @Test
    fun everyRecordSleepIsBedInPlusFiveAndSnoozeFits() {
        val parsed = SleepRecords.parse(realDump(), BooleanArray(2048) { true }, 0)
        for (r in parsed.recordsNewestFirst) {
            assertEquals(5L, r.bedInToSleepMinutes)
            assertEquals("04:50", r.alarmLabel())
            val wakeToOut = r.wakeToBedOutMinutes
            if (wakeToOut != null && r.snoozeCount != null) {
                val expected = r.snoozeCount!! * (r.snoozeIntervalMin ?: 5)
                assertTrue(
                    "slot ${r.slot} wake->out $wakeToOut vs snooze $expected",
                    wakeToOut in expected..expected + 3
                )
            }
        }
        // Exactly one duration variant in the whole dump equals 272.
        val variants = parsed.recordsNewestFirst.flatMap {
            listOf(it.sleepingMinutes, it.sleepToWakeMinutes, it.wakeToBedOutMinutes)
        }
        assertEquals(1, variants.count { it == 272L })
    }

    @Test
    fun localParserDefaultExtractsRealRecords() {
        val result = LocalParser.parse(
            LocalParser.parseConfig(LocalParser.DEFAULT_CONFIG_JSON),
            realDump(), BooleanArray(2048) { true }, 0
        )
        assertEquals("CALIBRATED", result.status)
        assertEquals(14, result.records.size)
        val slot8 = result.records[8]
        assertEquals("2014-06-11 00:23:00", slot8.values["sleep_datetime"])
        assertEquals(4L, slot8.values["alarm_hour"])
        assertEquals(50L, slot8.values["alarm_min"])
        assertEquals(6L, slot8.values["snooze_count"])
    }

    @Test
    fun csvAndJsonExportContainNewestRecord() {
        val parsed = SleepRecords.parse(realDump(), BooleanArray(2048) { true }, 0)
        val csv = SleepRecords.recordsCsv(parsed)
        assertTrue(csv.lines().size >= 15)
        assertTrue(csv.contains("2014-06-11 00:18"))
        assertTrue(csv.contains(",272,"))
        val json = SleepRecords.recordsJson(parsed)
        assertTrue(json.contains("\"sleepingMinutes\": 272") || json.contains("\"sleepingMinutes\":272"))
        assertTrue(json.contains("06:00"))
    }

    // ---- v1.8.0: hourly movement counts + alarm kind (2025-01-15
    // nap experiment). Synthetic records built from the calibrated
    // values in CALIBRATION.md; no new personal dump data. ----

    private fun writeDatetime(dump: ByteArray, offset: Int, dt: LocalDateTime) {
        dump[offset] = (dt.year - 2000).toByte()
        dump[offset + 1] = dt.monthValue.toByte()
        dump[offset + 2] = dt.dayOfMonth.toByte()
        dump[offset + 3] = dt.hour.toByte()
        dump[offset + 4] = dt.minute.toByte()
    }

    private fun writeRecord(
        dump: ByteArray, slot: Int,
        bedIn: LocalDateTime, sleep: LocalDateTime,
        bedOut: LocalDateTime, wakeup: LocalDateTime,
        alarmKind: Int, alarmHour: Int, alarmMinute: Int,
        snoozeCount: Int, hourly: Map<Int, Int>
    ) {
        val base = SleepRecords.RECORD_BASE + slot * SleepRecords.RECORD_STRIDE
        writeDatetime(dump, base + 2, bedIn)
        writeDatetime(dump, base + 7, sleep)
        writeDatetime(dump, base + 12, bedOut)
        writeDatetime(dump, base + 17, wakeup)
        dump[base + 22] = alarmKind.toByte()
        dump[base + 23] = alarmHour.toByte()
        dump[base + 24] = alarmMinute.toByte()
        dump[base + 25] = 1 // alarm flag candidate: 1 in every record
        dump[base + 26] = 60
        dump[base + 27] = 5
        dump[base + 28] = snoozeCount.toByte()
        dump[base + 29] = 30
        dump[base + 30] = 0
        for ((hour, count) in hourly) {
            dump[base + 31 + 3 + hour] = count.toByte()
        }
    }

    private fun napAndNightDump(): ByteArray {
        val dump = ByteArray(1280) { 0xFF.toByte() }
        // Setting block: normal alarm 12:05 (kind byte at 0xD2 = 1),
        // flag candidate at +11 = 1.
        val b = SleepRecords.SETTING_OFFSET
        dump[b + 2] = 1
        dump[b + 3] = 12
        dump[b + 4] = 5
        writeDatetime(dump, b + 5, LocalDateTime.of(2025, 1, 15, 11, 18))
        dump[b + 10] = 0
        dump[b + 11] = 1
        dump[b + 12] = 60
        dump[b + 13] = 5
        dump[b + 14] = 30
        // Synthetic night record, sukkiri alarm.
        writeRecord(
            dump, slot = 9,
            bedIn = LocalDateTime.of(2025, 1, 15, 0, 37),
            sleep = LocalDateTime.of(2025, 1, 15, 0, 47),
            bedOut = LocalDateTime.of(2025, 1, 15, 5, 40),
            wakeup = LocalDateTime.of(2025, 1, 15, 5, 30),
            alarmKind = 0, alarmHour = 5, alarmMinute = 57,
            snoozeCount = 2,
            hourly = mapOf(0 to 0, 1 to 34, 2 to 20, 3 to 38, 4 to 30, 5 to 4)
        )
        // Synthetic nap record, normal alarm.
        writeRecord(
            dump, slot = 10,
            bedIn = LocalDateTime.of(2025, 1, 15, 11, 18),
            sleep = LocalDateTime.of(2025, 1, 15, 11, 23),
            bedOut = LocalDateTime.of(2025, 1, 15, 12, 9),
            wakeup = LocalDateTime.of(2025, 1, 15, 12, 5),
            alarmKind = 1, alarmHour = 12, alarmMinute = 5,
            snoozeCount = 0,
            hourly = mapOf(11 to 32, 12 to 0)
        )
        return dump
    }

    @Test
    fun napHourlyMovementAndNormalAlarmKind() {
        val parsed = SleepRecords.parse(
            napAndNightDump(), BooleanArray(1280) { true }, 0
        )
        val nap = parsed.recordsNewestFirst.first()
        assertEquals(LocalDateTime.of(2025, 1, 15, 11, 18), nap.bedIn)
        assertEquals(mapOf(11 to 32, 12 to 0), nap.hourlyMovement())
        assertEquals(listOf(11, 12), nap.hourlyMovement().keys.toList())
        assertEquals(1, nap.alarmKind)
        assertEquals("通常", nap.alarmKindLabel())
        assertEquals(1, nap.alarmFlagCandidate)
        assertEquals(46L, nap.sleepingMinutes)
        // Setting block kind comes from byte 2 (0xD2), not +11.
        val st = parsed.setting!!
        assertEquals("12:05", st.alarmLabel())
        assertEquals(1, st.alarmKind)
        assertEquals("通常", st.alarmKindLabel())
        assertEquals(1, st.alarmFlagCandidate)
    }

    @Test
    fun nightHourlyMovementAndSukkiriAlarmKind() {
        val parsed = SleepRecords.parse(
            napAndNightDump(), BooleanArray(1280) { true }, 0
        )
        val night = parsed.recordsNewestFirst[1]
        assertEquals(
            mapOf(0 to 0, 1 to 34, 2 to 20, 3 to 38, 4 to 30, 5 to 4),
            night.hourlyMovement()
        )
        assertEquals(0, night.alarmKind)
        assertEquals("スッキリ", night.alarmKindLabel())
        assertEquals(1, night.alarmFlagCandidate)
        assertEquals(293L, night.sleepingMinutes)
    }

    @Test
    fun hourlyMovementWrapsPastMidnightInChronologicalOrder() {
        val dump = ByteArray(1280) { 0xFF.toByte() }
        writeRecord(
            dump, slot = 0,
            bedIn = LocalDateTime.of(2025, 1, 15, 23, 7),
            sleep = LocalDateTime.of(2025, 1, 15, 23, 12),
            bedOut = LocalDateTime.of(2025, 1, 16, 4, 30),
            wakeup = LocalDateTime.of(2025, 1, 16, 4, 20),
            alarmKind = 0, alarmHour = 4, alarmMinute = 50,
            snoozeCount = 0,
            hourly = mapOf(23 to 4, 0 to 56, 1 to 5)
        )
        val r = SleepRecords.parse(dump, BooleanArray(1280) { true }, 0)
            .recordsNewestFirst.single()
        assertEquals(listOf(23, 0, 1), r.hourlyMovement().keys.toList())
        assertEquals(mapOf(23 to 4, 0 to 56, 1 to 5), r.hourlyMovement())
    }

    @Test
    fun realDumpHourlyMovementAndAlarmKind() {
        val parsed = SleepRecords.parse(realDump(), BooleanArray(2048) { true }, 0)
        val newest = parsed.recordsNewestFirst.first()
        assertEquals(
            mapOf(0 to 0, 1 to 0, 2 to 48, 3 to 0, 4 to 0),
            newest.hourlyMovement()
        )
        // All 2014 records: kind byte +22 = 0 (sukkiri), flag +25 = 1.
        for (r in parsed.recordsNewestFirst) {
            assertEquals(0, r.alarmKind)
            assertEquals("スッキリ", r.alarmKindLabel())
            assertEquals(1, r.alarmFlagCandidate)
        }
        val st = parsed.setting!!
        assertEquals(0, st.alarmKind)
        assertEquals("スッキリ", st.alarmKindLabel())
        assertEquals(1, st.alarmFlagCandidate)
    }

    @Test
    fun exportsContainHourlyCountsAndAlarmKindLabel() {
        val parsed = SleepRecords.parse(
            napAndNightDump(), BooleanArray(1280) { true }, 0
        )
        val csv = SleepRecords.recordsCsv(parsed)
        assertTrue(csv.contains("hourly_movement_counts"))
        assertTrue(csv.contains("11:32;12:0"))
        assertTrue(csv.contains("0:0;1:34;2:20;3:38;4:30;5:4"))
        assertTrue(csv.contains("通常"))
        assertTrue(csv.contains("スッキリ"))
        val json = SleepRecords.recordsJson(parsed)
        assertTrue(json.contains("\"hourlyMovementCounts\""))
        assertTrue(json.contains("\"11\": 32") || json.contains("\"11\":32"))
        assertTrue(json.contains("\"alarmKindLabel\": \"通常\"") ||
            json.contains("\"alarmKindLabel\":\"通常\""))
        assertTrue(json.contains("\"movementHex\""))
    }

    @Test
    fun alarmKindLabelUnknownForOtherValues() {
        assertEquals("不明", SleepRecords.alarmKindLabel(null))
        assertEquals("不明", SleepRecords.alarmKindLabel(2))
        assertEquals("不明", SleepRecords.alarmKindLabel(0xFF))
    }
}
