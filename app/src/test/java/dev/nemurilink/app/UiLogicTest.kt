package dev.nemurilink.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDateTime

class UiLogicTest {

    @Test
    fun barFractionsScaleAndClamp() {
        val f = UiLogic.barFractions(listOf(360L, 720L, 1080L, null, 0L))
        assertEquals(0.5f, f[0], 0.001f)
        assertEquals(1f, f[1], 0.001f)
        assertEquals(1f, f[2], 0.001f)
        assertEquals(0f, f[3], 0.001f)
        assertEquals(0f, f[4], 0.001f)
        // tiny durations stay visible
        assertTrue(UiLogic.barFractions(listOf(5L)).first() >= 0.04f)
    }

    @Test
    fun averageIgnoresMissing() {
        assertEquals(300L, UiLogic.averageMinutes(listOf(200L, 400L, null)))
        assertNull(UiLogic.averageMinutes(listOf(null, 0L)))
        assertNull(UiLogic.averageMinutes(emptyList()))
    }

    @Test
    fun diffLabels() {
        assertEquals("前回より +32分", UiLogic.diffLabel(304, 272))
        assertEquals("前回より −18分", UiLogic.diffLabel(254, 272))
        assertEquals("前回と同じ", UiLogic.diffLabel(272, 272))
        assertNull(UiLogic.diffLabel(null, 272))
        assertNull(UiLogic.diffLabel(272, null))
    }

    @Test
    fun trendMinutesWrapAroundMidnight() {
        assertEquals(300, UiLogic.trendMinutes(LocalDateTime.of(2026, 12, 27, 23, 0)))
        assertEquals(390, UiLogic.trendMinutes(LocalDateTime.of(2026, 12, 28, 0, 30)))
        assertEquals(660, UiLogic.trendMinutes(LocalDateTime.of(2026, 12, 28, 5, 0)))
        assertEquals(0, UiLogic.trendMinutes(LocalDateTime.of(2026, 12, 27, 18, 0)))
        assertNull(UiLogic.trendMinutes(null))
        // bedtime before midnight sorts before wakeup after midnight
        assertTrue(
            UiLogic.trendMinutes(LocalDateTime.of(2026, 12, 27, 23, 40))!! <
                UiLogic.trendMinutes(LocalDateTime.of(2026, 12, 28, 5, 57))!!
        )
    }

    @Test
    fun heroDurationSplit() {
        assertEquals("4時間" to "32分", UiLogic.heroDuration(272))
        assertEquals("45分" to "", UiLogic.heroDuration(45))
        assertEquals("-" to "", UiLogic.heroDuration(null))
    }

    @Test
    fun progressFractionParsesChunkText() {
        assertEquals(0.3f, UiLogic.progressFraction(
            "メモリ読み取り中… チャンク 3/10（256 / 1280 bytes, 経過6秒）"
        )!!, 0.001f)
        assertEquals(1f, UiLogic.progressFraction("チャンク 10/10")!!, 0.001f)
        assertNull(UiLogic.progressFraction("機器を探しています…"))
    }

    @Test
    fun tabRouting() {
        assertEquals(UiLogic.Tab.HOME, UiLogic.tabForScreen("home"))
        assertEquals(UiLogic.Tab.RECORDS, UiLogic.tabForScreen("detail"))
        assertEquals(UiLogic.Tab.PAPER, UiLogic.tabForScreen("omr"))
        assertEquals(UiLogic.Tab.SETTINGS, UiLogic.tabForScreen("config"))
        assertEquals(4, UiLogic.Tab.values().size)
    }
}
