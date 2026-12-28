package dev.nemurilink.app

import android.content.Context
import android.content.res.ColorStateList
import android.content.res.Configuration
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.RippleDrawable
import android.graphics.drawable.StateListDrawable
import android.view.Gravity
import android.view.View
import android.view.animation.DecelerateInterpolator
import android.widget.Button
import android.widget.LinearLayout
import android.widget.TextView
import kotlin.math.PI
import kotlin.math.sin

/**
 * Material 3 Expressive design system, implemented with framework
 * Views only (no AndroidX / Material Components dependency — the app
 * stays dependency-light and INTERNET-free).
 *
 * Expressive traits implemented:
 *  - tonal color roles (primary/secondary/tertiary containers) from a
 *    deep-indigo "night" seed with a warm amber tertiary, light+dark
 *    following the system theme
 *  - emphasized typography (display-size hero duration, bold titles)
 *  - varied shape radii per component, shape-morph pressed states
 *    (corner radius grows while pressed), pill buttons
 *  - springy entrance motion (scale/translate with overshoot-ish
 *    decelerate), wavy progress indicator
 *  - bottom navigation bar with active indicator pill
 *  - generous spacing, 48dp+ touch targets
 */
class M3Theme(val dark: Boolean) {

    // Tonal palette: indigo night seed, amber tertiary accent.
    val primary = if (dark) 0xFFB9C4FF.toInt() else 0xFF3D4FB8.toInt()
    val onPrimary = if (dark) 0xFF1B2A6B.toInt() else 0xFFFFFFFF.toInt()
    val primaryContainer = if (dark) 0xFF2A3A8F.toInt() else 0xFFDDE3FF.toInt()
    val onPrimaryContainer = if (dark) 0xFFDDE3FF.toInt() else 0xFF101C5C.toInt()
    val secondaryContainer = if (dark) 0xFF3C4460.toInt() else 0xFFE1E4F5.toInt()
    val onSecondaryContainer = if (dark) 0xFFDFE3F8.toInt() else 0xFF2A3048.toInt()
    val tertiary = if (dark) 0xFFFFC98A.toInt() else 0xFF8A5A12.toInt()
    val tertiaryContainer = if (dark) 0xFF5C3F10.toInt() else 0xFFFFE3BC.toInt()
    val onTertiaryContainer = if (dark) 0xFFFFE3BC.toInt() else 0xFF3A2503.toInt()
    val surface = if (dark) 0xFF10131F.toInt() else 0xFFF6F7FC.toInt()
    val surfaceContainer = if (dark) 0xFF1B1F2E.toInt() else 0xFFECEEF6.toInt()
    val surfaceContainerHigh = if (dark) 0xFF252A3D.toInt() else 0xFFE2E5F1.toInt()
    val onSurface = if (dark) 0xFFE4E6F2.toInt() else 0xFF191C2B.toInt()
    val onSurfaceVariant = if (dark) 0xFFB9BDD2.toInt() else 0xFF565B70.toInt()
    val outline = if (dark) 0xFF8B90A8.toInt() else 0xFF767C94.toInt()
    val outlineVariant = if (dark) 0xFF3A3F55.toInt() else 0xFFC9CDDD.toInt()
    val error = if (dark) 0xFFFFB4AB.toInt() else 0xFFBA1A1A.toInt()

    companion object {
        fun from(context: Context): M3Theme {
            val night = context.resources.configuration.uiMode and
                Configuration.UI_MODE_NIGHT_MASK
            return M3Theme(night == Configuration.UI_MODE_NIGHT_YES)
        }
    }
}

/** Shape + component factory bound to a theme. */
class M3(private val context: Context, val theme: M3Theme) {

    fun dp(v: Int): Int = (v * context.resources.displayMetrics.density).toInt()
    fun dpf(v: Float): Float = v * context.resources.displayMetrics.density

    /** Rounded shape; radii in dp, [tl,tr,br,bl] for expressive variety. */
    fun shape(
        fill: Int,
        radii: FloatArray = floatArrayOf(28f, 28f, 28f, 28f),
        strokeColor: Int? = null,
        strokeDp: Int = 1
    ): GradientDrawable = GradientDrawable().apply {
        shape = GradientDrawable.RECTANGLE
        cornerRadii = floatArrayOf(
            dpf(radii[0]), dpf(radii[0]), dpf(radii[1]), dpf(radii[1]),
            dpf(radii[2]), dpf(radii[2]), dpf(radii[3]), dpf(radii[3])
        )
        setColor(fill)
        if (strokeColor != null) setStroke(dp(strokeDp), strokeColor)
    }

    /**
     * Pressed-state shape morph: corners grow while pressed
     * (M3 Expressive shape morphing), plus ripple.
     */
    fun morphShape(fill: Int, radiusDp: Float = 28f): RippleDrawable {
        val normal = shape(fill, floatArrayOf(radiusDp, radiusDp, radiusDp, radiusDp))
        val pressed = shape(
            fill,
            floatArrayOf(radiusDp * 1.8f, radiusDp * 0.5f, radiusDp * 1.8f, radiusDp * 0.5f)
        )
        val states = StateListDrawable().apply {
            addState(intArrayOf(android.R.attr.state_pressed), pressed)
            addState(intArrayOf(), normal)
        }
        return RippleDrawable(ColorStateList.valueOf(withAlpha(theme.onSurface, 0x33)), states, null)
    }

    fun withAlpha(color: Int, alpha: Int): Int =
        Color.argb(alpha, Color.red(color), Color.green(color), Color.blue(color))

    // ---- typography -----------------------------------------------------

    fun text(
        s: String,
        sizeSp: Float = 15f,
        bold: Boolean = false,
        color: Int = theme.onSurface,
        mono: Boolean = false
    ): TextView = TextView(context).apply {
        text = s
        textSize = sizeSp
        setTextColor(color)
        if (bold) setTypeface(typeface, Typeface.BOLD)
        if (mono) typeface = Typeface.MONOSPACE
        includeFontPadding = true
        setLineSpacing(dpf(2f), 1.05f)
    }

    fun display(s: String, sizeSp: Float = 57f, color: Int = theme.onSurface): TextView =
        text(s, sizeSp, bold = true, color = color).apply {
            letterSpacing = -0.02f
        }

    fun title(s: String, sizeSp: Float = 22f): TextView =
        text(s, sizeSp, bold = true).apply { letterSpacing = -0.01f }

    fun sectionTitle(s: String): TextView = text(s, 17f, bold = true).apply {
        setPadding(dp(4), dp(20), dp(4), dp(8))
    }

    fun body(s: String, sizeSp: Float = 14f, color: Int = theme.onSurfaceVariant): TextView =
        text(s, sizeSp, color = color)

    // ---- buttons ----------------------------------------------------------

    private fun baseButton(label: String, fill: Int, fg: Int, radiusDp: Float = 999f): Button =
        Button(context).apply {
            text = label
            textSize = 15f
            isAllCaps = false
            setTypeface(typeface, Typeface.BOLD)
            setTextColor(fg)
            background = morphShape(fill, radiusDp)
            minHeight = dp(52)
            setPadding(dp(20), dp(12), dp(20), dp(12))
            stateListAnimator = null
            elevation = 0f
        }

    /** Emphasized filled button (primary action). */
    fun filledButton(label: String, onClick: () -> Unit): Button =
        baseButton(label, theme.primary, theme.onPrimary).apply {
            setOnClickListener { onClick() }
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { setMargins(0, dp(6), 0, dp(6)) }
        }

    /** Tonal button (secondary action). */
    fun tonalButton(label: String, onClick: () -> Unit): Button =
        baseButton(label, theme.secondaryContainer, theme.onSecondaryContainer).apply {
            setOnClickListener { onClick() }
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { setMargins(0, dp(4), 0, dp(4)) }
        }

    /** Tertiary tonal button (warm accent, e.g. paper sheet). */
    fun tertiaryButton(label: String, onClick: () -> Unit): Button =
        baseButton(label, theme.tertiaryContainer, theme.onTertiaryContainer).apply {
            setOnClickListener { onClick() }
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { setMargins(0, dp(4), 0, dp(4)) }
        }

    /** Outlined button. */
    fun outlinedButton(label: String, onClick: () -> Unit): Button =
        Button(context).apply {
            text = label
            textSize = 15f
            isAllCaps = false
            setTypeface(typeface, Typeface.BOLD)
            setTextColor(theme.primary)
            val normal = shape(
                Color.TRANSPARENT,
                floatArrayOf(999f, 999f, 999f, 999f), theme.outline
            )
            val pressed = shape(
                withAlpha(theme.primary, 0x22),
                floatArrayOf(18f, 18f, 18f, 18f), theme.primary
            )
            val states = StateListDrawable().apply {
                addState(intArrayOf(android.R.attr.state_pressed), pressed)
                addState(intArrayOf(), normal)
            }
            background = RippleDrawable(
                ColorStateList.valueOf(withAlpha(theme.primary, 0x33)), states, null
            )
            minHeight = dp(52)
            setPadding(dp(20), dp(12), dp(20), dp(12))
            stateListAnimator = null
            elevation = 0f
            setOnClickListener { onClick() }
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { setMargins(0, dp(4), 0, dp(4)) }
        }

    // ---- containers ---------------------------------------------------------

    /** Expressive card; pass varied [radii] for shape variety. */
    fun card(
        fill: Int = theme.surfaceContainer,
        radii: FloatArray = floatArrayOf(28f, 28f, 28f, 28f),
        paddingDp: Int = 20
    ): LinearLayout = LinearLayout(context).apply {
        orientation = LinearLayout.VERTICAL
        background = shape(fill, radii)
        setPadding(dp(paddingDp), dp(paddingDp), dp(paddingDp), dp(paddingDp))
        layoutParams = LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT,
            LinearLayout.LayoutParams.WRAP_CONTENT
        ).apply { setMargins(0, dp(6), 0, dp(6)) }
    }

    fun chip(label: String, fill: Int, fg: Int): TextView =
        text(label, 13f, bold = true, color = fg).apply {
            background = shape(fill, floatArrayOf(999f, 999f, 999f, 999f))
            setPadding(dp(12), dp(6), dp(12), dp(6))
            gravity = Gravity.CENTER
        }

    fun row(): LinearLayout = LinearLayout(context).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
    }

    fun spacer(heightDp: Int): View = View(context).apply {
        layoutParams = LinearLayout.LayoutParams(1, dp(heightDp))
    }

    /** Springy entrance: fade + rise + slight scale. */
    fun enter(view: View, delayMs: Long = 0) {
        view.alpha = 0f
        view.translationY = dpf(24f)
        view.scaleX = 0.97f
        view.scaleY = 0.97f
        view.animate()
            .alpha(1f).translationY(0f).scaleX(1f).scaleY(1f)
            .setStartDelay(delayMs)
            .setDuration(420)
            .setInterpolator(DecelerateInterpolator(1.6f))
            .start()
    }

    // ---- bottom navigation ----------------------------------------------------

    fun bottomNav(
        current: UiLogic.Tab,
        onSelect: (UiLogic.Tab) -> Unit
    ): LinearLayout {
        val bar = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            background = shape(
                theme.surfaceContainer,
                floatArrayOf(28f, 28f, 0f, 0f)
            )
            setPadding(dp(8), dp(10), dp(8), dp(14))
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            )
        }
        for (tab in UiLogic.Tab.values()) {
            val selected = tab == current
            val item = LinearLayout(context).apply {
                orientation = LinearLayout.VERTICAL
                gravity = Gravity.CENTER
                isClickable = true
                isFocusable = true
                minimumHeight = dp(56)
                setPadding(dp(4), dp(4), dp(4), dp(2))
                layoutParams = LinearLayout.LayoutParams(
                    0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f
                )
                setOnClickListener { onSelect(tab) }
            }
            val icon = NavIconView(
                context, this, tab,
                if (selected) theme.onPrimaryContainer else theme.onSurfaceVariant,
                selected
            )
            val label = text(
                tab.label, 12f, bold = selected,
                color = if (selected) theme.onSurface else theme.onSurfaceVariant
            ).apply {
                gravity = Gravity.CENTER
                setPadding(0, dp(3), 0, 0)
            }
            item.addView(icon)
            item.addView(label)
            bar.addView(item)
        }
        return bar
    }
}

/**
 * Sleep chart: rounded bars of sleeping minutes (chronological) with
 * average line, plus bed/wake trend lines on an 18:00-based axis.
 */
class SleepChartView(
    context: Context,
    private val m3: M3,
    private val recordsChronological: List<SleepRecords.SleepRecord>
) : View(context) {

    private val barPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val linePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
    }
    private val textPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        textAlign = Paint.Align.CENTER
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val w = MeasureSpec.getSize(widthMeasureSpec)
        setMeasuredDimension(w, m3.dp(230))
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val t = m3.theme
        val records = recordsChronological.takeLast(14)
        if (records.isEmpty()) return
        val left = m3.dpf(8f)
        val right = width - m3.dpf(8f)
        val barTop = m3.dpf(18f)
        val barBottom = m3.dpf(140f)
        val trendTop = m3.dpf(162f)
        val trendBottom = m3.dpf(208f)
        val slotW = (right - left) / records.size
        val barW = (slotW * 0.58f).coerceAtMost(m3.dpf(26f))
        val fractions = UiLogic.barFractions(records.map { it.sleepingMinutes })
        val latestIndex = records.size - 1

        // average line
        val avg = UiLogic.averageMinutes(records.map { it.sleepingMinutes })
        if (avg != null) {
            val y = barBottom - (barBottom - barTop) *
                UiLogic.barFractions(listOf(avg)).first()
            linePaint.color = t.tertiary
            linePaint.strokeWidth = m3.dpf(2f)
            linePaint.pathEffect = android.graphics.DashPathEffect(
                floatArrayOf(m3.dpf(6f), m3.dpf(5f)), 0f
            )
            canvas.drawLine(left, y, right, y, linePaint)
            linePaint.pathEffect = null
            textPaint.color = t.tertiary
            textPaint.textSize = m3.dpf(11f)
            textPaint.textAlign = Paint.Align.LEFT
            canvas.drawText(
                "平均 ${SleepRecords.formatMinutes(avg)}", left, barTop - m3.dpf(4f), textPaint
            )
            textPaint.textAlign = Paint.Align.CENTER
        }

        records.forEachIndexed { i, r ->
            val cx = left + slotW * i + slotW / 2f
            val h = (barBottom - barTop) * fractions[i]
            barPaint.color = if (i == latestIndex) t.primary
                else m3.withAlpha(t.primary, 0x8C)
            val rect = RectF(cx - barW / 2f, barBottom - h, cx + barW / 2f, barBottom)
            val radius = barW / 2f
            canvas.drawRoundRect(rect, radius, radius, barPaint)
            // date label (every bar if <=7, else every other)
            if (records.size <= 7 || i % 2 == 0 || i == latestIndex) {
                textPaint.color = t.onSurfaceVariant
                textPaint.textSize = m3.dpf(10f)
                canvas.drawText(
                    UiLogic.dateLabelShort(r.bedIn), cx, barBottom + m3.dpf(14f), textPaint
                )
            }
        }

        // bed / wake trend lines (18:00-based axis, 18:00..12:00)
        fun trendY(minutes: Int): Float {
            // window 20:00..08:00 (trendMinutes 120..840)
            val f = ((minutes - 120).toFloat() / 720f).coerceIn(0f, 1f)
            return trendTop + (trendBottom - trendTop) * f
        }
        fun drawTrend(values: List<Int?>, color: Int) {
            val path = Path()
            var started = false
            values.forEachIndexed { i, v ->
                if (v == null) {
                    started = false
                    return@forEachIndexed
                }
                val cx = left + slotW * i + slotW / 2f
                val y = trendY(v)
                if (!started) {
                    path.moveTo(cx, y); started = true
                } else path.lineTo(cx, y)
            }
            linePaint.color = color
            linePaint.strokeWidth = m3.dpf(2.5f)
            canvas.drawPath(path, linePaint)
            barPaint.color = color
            values.forEachIndexed { i, v ->
                if (v == null) return@forEachIndexed
                val cx = left + slotW * i + slotW / 2f
                canvas.drawCircle(cx, trendY(v), m3.dpf(3.5f), barPaint)
            }
        }
        drawTrend(records.map { UiLogic.trendMinutes(it.bedIn) }, t.tertiary)
        drawTrend(records.map { UiLogic.trendMinutes(it.bedOut) }, t.primary)
        textPaint.textSize = m3.dpf(10f)
        textPaint.textAlign = Paint.Align.LEFT
        textPaint.color = t.tertiary
        canvas.drawText("就床", left, trendTop - m3.dpf(4f), textPaint)
        textPaint.color = t.primary
        canvas.drawText("離床", left + m3.dpf(34f), trendTop - m3.dpf(4f), textPaint)
        textPaint.textAlign = Paint.Align.CENTER
    }
}

/** M3 Expressive wavy progress indicator (animated sine wave). */
class WavyProgressView(
    context: Context,
    private val m3: M3
) : View(context) {

    var fraction: Float = 0f
        set(value) {
            field = value.coerceIn(0f, 1f)
            invalidate()
        }
    var active: Boolean = false
        set(value) {
            field = value
            if (value) postInvalidateOnAnimation() else invalidate()
        }

    private var phase = 0f
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        setMeasuredDimension(MeasureSpec.getSize(widthMeasureSpec), m3.dp(28))
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val t = m3.theme
        val cy = height / 2f
        val startX = m3.dpf(4f)
        val endX = width - m3.dpf(4f)
        // track
        paint.color = t.surfaceContainerHigh
        paint.strokeWidth = m3.dpf(6f)
        canvas.drawLine(startX, cy, endX, cy, paint)
        // wavy active portion
        val activeEnd = startX + (endX - startX) * fraction
        if (activeEnd > startX + 2f) {
            val path = Path()
            val wavelength = m3.dpf(28f)
            val amplitude = m3.dpf(5f)
            var x = startX
            path.moveTo(x, cy + amplitude * sin(phase).toFloat())
            while (x < activeEnd) {
                x += m3.dpf(3f)
                val y = cy + amplitude *
                    sin(phase + (x - startX) / wavelength * 2.0 * PI).toFloat()
                path.lineTo(minOf(x, activeEnd), y)
            }
            paint.color = t.primary
            paint.strokeWidth = m3.dpf(6f)
            canvas.drawPath(path, paint)
            // stop dot
            paint.style = Paint.Style.FILL
            canvas.drawCircle(endX, cy, m3.dpf(3f), paint)
            paint.style = Paint.Style.STROKE
        }
        if (active) {
            phase += 0.22f
            postInvalidateOnAnimation()
        }
    }
}

/**
 * Per-clock-hour movement counts as a bar chart (v1.8.0).
 * [counts] is hour (0-23) -> count in chronological order
 * (SleepRecord.hourlyMovement); the count unit is unconfirmed,
 * so callers must label it as such. Hour labels sit under the
 * bars; count values sit above them unless [compact].
 */
class HourlyMovementChartView(
    context: Context,
    private val m3: M3,
    private val counts: Map<Int, Int>,
    private val compact: Boolean = false
) : View(context) {

    private val barPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val labelPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        textAlign = Paint.Align.CENTER
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        setMeasuredDimension(
            MeasureSpec.getSize(widthMeasureSpec),
            m3.dp(if (compact) 64 else 112)
        )
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val t = m3.theme
        labelPaint.textSize = m3.dpf(if (compact) 10f else 11f)
        if (counts.isEmpty()) {
            labelPaint.color = t.onSurfaceVariant
            canvas.drawText(
                "時間別カウントなし", width / 2f, height / 2f, labelPaint
            )
            return
        }
        val entries = counts.entries.toList()
        val max = maxOf(1, entries.maxOf { it.value })
        val labelH = m3.dpf(16f)
        val valueH = if (compact) 0f else m3.dpf(16f)
        val chartH = height - labelH - valueH - m3.dpf(4f)
        val baseline = valueH + chartH
        val gap = m3.dpf(4f)
        val barW = ((width - gap * (entries.size - 1)) / entries.size)
            .coerceAtMost(m3.dpf(36f))
        val totalW = barW * entries.size + gap * (entries.size - 1)
        var x = (width - totalW) / 2f
        // baseline
        barPaint.color = t.outlineVariant
        canvas.drawRect(x, baseline, x + totalW, baseline + m3.dpf(1f), barPaint)
        for ((hour, count) in entries) {
            val h = if (count == 0) m3.dpf(2f)
                    else (chartH * count / max).coerceAtLeast(m3.dpf(3f))
            barPaint.color = t.tertiary
            canvas.drawRoundRect(
                RectF(x, baseline - h, x + barW, baseline),
                m3.dpf(4f), m3.dpf(4f), barPaint
            )
            if (!compact) {
                labelPaint.color = t.onSurface
                canvas.drawText(
                    count.toString(), x + barW / 2f,
                    baseline - h - m3.dpf(4f), labelPaint
                )
            }
            labelPaint.color = t.onSurfaceVariant
            canvas.drawText(
                "${hour}時", x + barW / 2f, height - m3.dpf(3f), labelPaint
            )
            x += barW + gap
        }
    }
}

/** Bottom-nav icons drawn on canvas (no icon-font dependency). */
class NavIconView(
    context: Context,
    private val m3: M3,
    private val tab: UiLogic.Tab,
    private val color: Int,
    private val selected: Boolean
) : View(context) {

    private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
    }
    private val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        setMeasuredDimension(m3.dp(64), m3.dp(32))
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val t = m3.theme
        if (selected) {
            fillPaint.color = t.primaryContainer
            canvas.drawRoundRect(
                RectF(0f, 0f, width.toFloat(), height.toFloat()),
                height / 2f, height / 2f, fillPaint
            )
        }
        paint.color = color
        paint.strokeWidth = m3.dpf(2.2f)
        val cx = width / 2f
        val cy = height / 2f
        val r = m3.dpf(9f)
        when (tab) {
            UiLogic.Tab.HOME -> {
                val path = Path()
                path.moveTo(cx - r, cy + r * 0.1f)
                path.lineTo(cx, cy - r)
                path.lineTo(cx + r, cy + r * 0.1f)
                path.moveTo(cx - r * 0.65f, cy - r * 0.25f)
                path.lineTo(cx - r * 0.65f, cy + r)
                path.lineTo(cx + r * 0.65f, cy + r)
                path.lineTo(cx + r * 0.65f, cy - r * 0.25f)
                canvas.drawPath(path, paint)
            }
            UiLogic.Tab.RECORDS -> {
                // crescent moon
                fillPaint.color = color
                canvas.drawCircle(cx, cy, r, fillPaint)
                fillPaint.color = if (selected) t.primaryContainer else t.surfaceContainer
                canvas.drawCircle(cx + r * 0.45f, cy - r * 0.3f, r * 0.8f, fillPaint)
            }
            UiLogic.Tab.PAPER -> {
                canvas.drawRoundRect(
                    RectF(cx - r * 0.75f, cy - r, cx + r * 0.75f, cy + r),
                    m3.dpf(3f), m3.dpf(3f), paint
                )
                fillPaint.color = color
                for (row in 0..2) for (col in 0..1) {
                    canvas.drawCircle(
                        cx - r * 0.32f + col * r * 0.64f,
                        cy - r * 0.45f + row * r * 0.45f,
                        m3.dpf(1.8f), fillPaint
                    )
                }
            }
            UiLogic.Tab.SETTINGS -> {
                // sliders
                for (i in 0..2) {
                    val y = cy - r * 0.6f + i * r * 0.6f
                    canvas.drawLine(cx - r, y, cx + r, y, paint)
                    fillPaint.color = if (selected) t.primaryContainer else t.surfaceContainer
                    val kx = cx + (if (i == 1) -r * 0.35f else r * 0.35f)
                    canvas.drawCircle(kx, y, m3.dpf(4f), fillPaint)
                    canvas.drawCircle(kx, y, m3.dpf(4f), paint)
                }
            }
        }
    }
}
