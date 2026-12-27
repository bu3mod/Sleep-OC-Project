package dev.nemurilink.practical

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.time.LocalDateTime

class HistoryTest {

    private fun record(bedIn: LocalDateTime, snooze: Int) =
        SleepRecords.SleepRecord(
            bedIn = bedIn,
            sleep = bedIn.plusMinutes(10),
            bedOut = bedIn.plusMinutes(303),
            wakeup = bedIn.plusMinutes(293),
            alarmHour = 5, alarmMinute = 57,
            alarmKind = 1, alarmSoundSec = 60,
            snoozeIntervalMin = 5, snoozeCount = snooze,
            sukkiriWindowMin = 30
        )

    @Test
    fun mergeByBedInIncomingWinsAndSortsNewestFirst() {
        val a = record(LocalDateTime.of(2026, 12, 27, 23, 0), snooze = 1)
        val bOld = record(LocalDateTime.of(2026, 12, 28, 0, 37), snooze = 1)
        val bNew = record(LocalDateTime.of(2026, 12, 28, 0, 37), snooze = 2)
        val c = record(LocalDateTime.of(2026, 12, 29, 0, 10), snooze = 0)
        val merged = History.merge(listOf(bOld, a), listOf(c, bNew))
        assertEquals(3, merged.size)
        assertEquals(c.bedIn, merged[0].bedIn)
        assertEquals(2, merged[1].snoozeCount)
        assertEquals(a.bedIn, merged[2].bedIn)
        assertEquals(293L, merged[0].sleepingMinutes)
    }

    @Test
    fun historyGrowsPastDeviceRetention() {
        var records = emptyList<SleepRecords.SleepRecord>()
        for (night in 0 until 20) {
            records = History.merge(
                records,
                listOf(record(LocalDateTime.of(2026, 12, 1, 23, 0).plusDays(night.toLong()), 0))
            )
        }
        assertEquals(20, records.size)
    }

    @Test
    fun jsonRoundTrip() {
        val state = History.State(
            recordsNewestFirst = listOf(
                record(LocalDateTime.of(2026, 12, 28, 0, 37), snooze = 2)
            ),
            setting = SleepRecords.SettingSummary(
                alarmHour = 5, alarmMinute = 57,
                settingDatetime = LocalDateTime.of(2026, 12, 27, 23, 55),
                statusDatetime = LocalDateTime.of(2026, 12, 28, 5, 43),
                alarmKind = 1, alarmSoundSec = 60,
                snoozeIntervalMin = 5, sukkiriWindowMin = 30
            ),
            lastReadMillis = 123456789L
        )
        val restored = History.fromJson(History.toJson(state))
        assertEquals(state, restored)
    }

    @Test
    fun brokenJsonYieldsEmptyState() {
        val state = History.fromJson("not json")
        assertEquals(0, state.recordsNewestFirst.size)
        assertNull(state.setting)
        assertNull(state.lastReadMillis)
    }
}
