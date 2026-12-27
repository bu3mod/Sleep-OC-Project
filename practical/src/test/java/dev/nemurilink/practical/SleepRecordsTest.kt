package dev.nemurilink.practical

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDateTime

/**
 * Synthetic fixture in the real-device format (1280 bytes).
 * Expected: newest 2020-01-01 bed-in 23:10, sleep 23:20,
 * wakeup 05:10, bed-out 05:20, 6h, alarm 06:00, snooze 2;
 * previous night 2014-06-11 sleeping time 4h32m.
 * Repo test data only — never packaged into the APK.
 */
class SleepRecordsTest {

    private fun realData(): ByteArray = Hex.decode(
            "0004000000010D0B1C2F4001D14E5DDAFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFF6869FFFF726FFFFF616BFFFF6961FFFF" +
            "0D0A6F024602101E010A3C000807FA00DA01E801FC029201160426FE06FF04FD18FEEAFB6EFE0A10601AC0038025A005" +
            "1006141E020CC6020408FFFFFFFF15EAFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFF" +
            "FFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFF" +
            "FFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFF0000000600140101160000013C051EFF00001401020520000000000000000000" +
            "C34400010186C4000004320E001504322D013C051EFF1F000E00150430399500FFFFFFFFFFFFFFFFFFFFFFFF01FF0087" +
            "0E050F01160E050F011B0E050F04330E050F0414000432013C05061E00FFFFFFFF00003002FFFFFFFFFFFFFFFFFFFFFF" +
            "FFFFFFFFFFFFFFFFFFFFFFFFFFFFBB3C0E051001240E051001290E051005010E0510041A000432013C05071E00FFFFFF" +
            "FF00000001FFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFF80070E0514011B0E051401200E0514042F0E" +
            "05140420000432013C05031E00FFFFFFFF00000000FFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFAC2B" +
            "0E0514170C0E051417110E051504290E05150415000432013C05041E00FFFFFF0018050000FFFFFFFFFFFFFFFFFFFFFF" +
            "FFFFFFFFFFFFFF00FFFFFFFFFFFFCB4C0E060301010E060301060E060305110E06030432000432013C05051E00FFFFFF" +
            "FF02002E01FFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFF60E70E060400370E060401000E0604050D0E" +
            "06040417000432013C050A1E00FFFFFFFF30011900FFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFF9215" +
            "0E0605010C0E060501110E060505110E0605041B000432013C050A1E00FFFFFFFF00070000FFFFFFFFFFFFFFFFFFFFFF" +
            "FFFFFFFFFFFFFFFFFFFFFFFFFFFF42C50E060817070E0608170C0E0609042E0E0609042E000432013C05001E00FFFFFF" +
            "38050D0001FFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFF04FFFFFFFFFFFFE1660E060B00120E060B00170E060B04370E" +
            "060B0416000432013C05061E00FFFFFF0000300000FFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFAA2D" +
            "140101170A14010117141401020514140102050A000600013C05021E00FFFFFF000000000000FFFFFFFFFFFFFFFFFFFF" +
            "FFFFFFFFFFFFFFFFFFFFFFFFFFFFAF280E050616270E0506162C0E050704330E05070432000432013C05001E00FFFFFF" +
            "0000220000FFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFF0001FFFFFFFFFFFFF1760E050801340E050801390E050804270E" +
            "05080417000432013C05031E00FFFFFFFF00000000FFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFF9D1A" +
            "0E050D01120E050D01170E050D04330E050D0432000432013C05001E00FFFFFFFF00000000FFFFFFFFFFFFFFFFFFFFFF" +
            "FFFFFFFFFFFFFFFFFFFFFFFFFFFF91160E050E012E0E050E01330E050E04310E050E0431000432013C05001E00FFFFFF" +
            "FF00000000FFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFCA4DFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFF" +
            "FFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFF" +
            "FFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFF"
    )

    @Test
    fun parsesRealReadNewestFirst() {
        val data = realData()
        assertEquals(1280, data.size)
        val parsed = SleepRecords.parse(data, BooleanArray(data.size) { true }, 0)
        assertEquals(14, parsed.recordsNewestFirst.size)
        val newest = parsed.recordsNewestFirst.first()
        assertEquals(LocalDateTime.of(2020, 1, 1, 23, 10), newest.bedIn)
        assertEquals(LocalDateTime.of(2020, 1, 1, 23, 20), newest.sleep)
        assertEquals(LocalDateTime.of(2020, 1, 2, 5, 10), newest.wakeup)
        assertEquals(LocalDateTime.of(2020, 1, 2, 5, 20), newest.bedOut)
        assertEquals(360L, newest.sleepingMinutes)
        assertEquals(10L, newest.bedInToSleepMinutes)
        assertEquals("06:00", newest.alarmLabel())
        assertEquals(2, newest.snoozeCount)
        val prev = parsed.recordsNewestFirst[1]
        assertEquals(LocalDateTime.of(2014, 6, 11, 0, 18), prev.bedIn)
        assertEquals(272L, prev.sleepingMinutes)
        val oldest = parsed.recordsNewestFirst.last()
        assertEquals(LocalDateTime.of(2014, 5, 6, 22, 39), oldest.bedIn)
        // Strictly newest-first by bed-in.
        val bedIns = parsed.recordsNewestFirst.map { it.bedIn }
        assertEquals(bedIns.sortedDescending(), bedIns)
    }

    @Test
    fun parsesRealSetting() {
        val data = realData()
        val st = SleepRecords.parse(data, BooleanArray(data.size) { true }, 0).setting!!
        assertEquals("06:00", st.alarmLabel())
        assertEquals(5, st.snoozeIntervalMin)
        assertEquals(30, st.sukkiriWindowMin)
        assertEquals(60, st.alarmSoundSec)
    }

    @Test
    fun invalidBytesYieldNoRecords() {
        val data = realData()
        val parsed = SleepRecords.parse(data, BooleanArray(data.size) { false }, 0)
        assertTrue(parsed.recordsNewestFirst.isEmpty())
        assertNull(parsed.setting)
    }

    @Test
    fun csvAndJsonExportContainNewestRecordOnlySleepFields() {
        val data = realData()
        val parsed = SleepRecords.parse(data, BooleanArray(data.size) { true }, 0)
        val csv = SleepRecords.recordsCsv(parsed.recordsNewestFirst)
        assertEquals(15, csv.lines().count { it.isNotEmpty() })
        assertTrue(csv.contains("2020-01-01 23:10"))
        assertTrue(csv.contains(",360,"))
        assertFalse(csv.lowercase().contains("hex"))
        val json = SleepRecords.recordsJson(parsed.recordsNewestFirst, parsed.setting)
        assertTrue(json.contains("\"sleepingMinutes\": 360"))
        assertTrue(json.contains("06:00"))
        assertFalse(json.lowercase().contains("hex"))
    }

    @Test
    fun readPlanIsFastPlan() {
        assertEquals(1280, ReadPlan.TOTAL_BYTES)
        assertEquals(600, ReadPlan.NFC_TIMEOUT_MS)
        assertEquals(Protocol.SYSTEM_CODE_FEE1, ReadPlan.POLL_ORDER.first())
        assertEquals(listOf(128, 128, 128, 128, 128, 128, 128, 128, 128, 128),
            ReadPlan.chunkSequence(1280))
        assertEquals(64, ReadPlan.downshift(128))
        assertEquals(16, ReadPlan.downshift(16))
    }
}
