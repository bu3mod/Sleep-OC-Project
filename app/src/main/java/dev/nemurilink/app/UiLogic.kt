package dev.nemurilink.app

import java.time.LocalDateTime
import kotlin.math.abs

/**
 * Pure UI logic for the Material 3 Expressive redesign (v1.7.0):
 * chart scaling, morning diff, trend time mapping, tab routing.
 * Kept Android-free so it is unit-testable on the host.
 */
object UiLogic {

    enum class Tab(val label: String, val icon: String) {
        HOME("ホーム", "⌂"),
        RECORDS("記録", "☾"),
        PAPER("紙シート", "▦"),
        SETTINGS("設定", "⚙")
    }

    /** Bar heights as 0..1 fractions against a fixed 12h ceiling. */
    fun barFractions(minutes: List<Long?>, ceilingMinutes: Long = 720): List<Float> =
        minutes.map { m ->
            if (m == null || m <= 0) 0f
            else (m.toFloat() / ceilingMinutes.toFloat()).coerceIn(0.04f, 1f)
        }

    fun averageMinutes(minutes: List<Long?>): Long? {
        val valid = minutes.filterNotNull().filter { it > 0 }
        return if (valid.isEmpty()) null else valid.sum() / valid.size
    }

    /** "+32分" / "−18分" / "±0分" morning diff label. */
    fun diffLabel(current: Long?, previous: Long?): String? {
        if (current == null || previous == null) return null
        val d = current - previous
        return when {
            d > 0 -> "前回より +${d}分"
            d < 0 -> "前回より −${abs(d)}分"
            else -> "前回と同じ"
        }
    }

    /**
     * Time-of-day for the bed/wake trend chart, in minutes from
     * 18:00 so evening bedtimes and morning wakeups share one axis:
     * 23:00 -> 300, 00:30 -> 390, 05:00 -> 660, 12:00 -> 1080.
     */
    fun trendMinutes(dt: LocalDateTime?): Int? {
        if (dt == null) return null
        val tod = dt.hour * 60 + dt.minute
        return if (tod >= 18 * 60) tod - 18 * 60 else tod + 6 * 60
    }

    /** Hero duration: "4時間32分" split for big/small typography. */
    fun heroDuration(minutes: Long?): Pair<String, String> {
        if (minutes == null) return "-" to ""
        val h = minutes / 60
        val m = minutes % 60
        return if (h > 0) "${h}時間" to "${m}分" else "${m}分" to ""
    }

    fun dateLabelShort(dt: LocalDateTime): String =
        "${dt.monthValue}/${dt.dayOfMonth}"

    fun timeLabel(dt: LocalDateTime?): String =
        if (dt == null) "-" else "%02d:%02d".format(dt.hour, dt.minute)

    /** Which tab a legacy screen belongs to (for nav highlight). */
    fun tabForScreen(screen: String): Tab = when (screen) {
        "history", "detail", "diff", "morning" -> Tab.RECORDS
        "paper", "scanner", "omr", "qr" -> Tab.PAPER
        "settings", "config", "knownAnswers" -> Tab.SETTINGS
        else -> Tab.HOME
    }

    /** Parse "チャンク 3/10" progress text into a 0..1 fraction. */
    fun progressFraction(message: String): Float? {
        val m = Regex("""チャンク\s*(\d+)\s*/\s*(\d+)""").find(message) ?: return null
        val cur = m.groupValues[1].toFloatOrNull() ?: return null
        val total = m.groupValues[2].toFloatOrNull() ?: return null
        if (total <= 0f) return null
        return (cur / total).coerceIn(0f, 1f)
    }
}
