package dev.nemurilink.practical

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
        assertEquals("前回より21分長く", UiLogic.diffLabel(293, 272))
        assertEquals("前回より18分短く", UiLogic.diffLabel(254, 272))
        assertEquals("前回と同じ", UiLogic.diffLabel(272, 272))
        assertNull(UiLogic.diffLabel(null, 272))
        assertNull(UiLogic.diffLabel(272, null))
    }

    @Test
    fun trendMinutesWrapAroundMidnight() {
        assertEquals(397, UiLogic.trendMinutes(LocalDateTime.of(2026, 12, 28, 0, 37)))
        assertEquals(690, UiLogic.trendMinutes(LocalDateTime.of(2026, 12, 28, 5, 30)))
        assertEquals(300, UiLogic.trendMinutes(LocalDateTime.of(2026, 12, 27, 23, 0)))
        assertNull(UiLogic.trendMinutes(null))
    }

    @Test
    fun heroDurationSplit() {
        assertEquals("4時間" to "53分", UiLogic.heroDuration(293))
        assertEquals("45分" to "", UiLogic.heroDuration(45))
        assertEquals("-" to "", UiLogic.heroDuration(null))
    }

    @Test
    fun progressFractionParsesChunkText() {
        assertEquals(0.3f, UiLogic.progressFraction(
            "読み取り中… チャンク 3/10（256 / 1280 bytes, 経過6秒）"
        )!!, 0.001f)
        assertEquals(1f, UiLogic.progressFraction("チャンク 10/10")!!, 0.001f)
        assertNull(UiLogic.progressFraction("機器を探しています…"))
    }

    @Test
    fun threeTabsOnly() {
        assertEquals(3, UiLogic.Tab.values().size)
        assertEquals(
            listOf("睡眠", "記録", "設定"),
            UiLogic.Tab.values().map { it.label }
        )
        assertEquals(UiLogic.Tab.SLEEP, UiLogic.tabForScreen("home"))
        assertEquals(UiLogic.Tab.SLEEP, UiLogic.tabForScreen("sleep"))
        assertEquals(UiLogic.Tab.RECORDS, UiLogic.tabForScreen("detail"))
        assertEquals(UiLogic.Tab.SLEEP, UiLogic.tabForScreen("morning"))
        assertEquals(UiLogic.Tab.SETTINGS, UiLogic.tabForScreen("settings"))
    }
}
