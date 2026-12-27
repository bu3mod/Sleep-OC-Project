package dev.nemurilink.practical

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.StateListDrawable
import android.os.Build
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.widget.LinearLayout
import android.widget.TextView
import kotlin.math.cos
import kotlin.math.sin

/**
 * iOS 18-style design system, always dark, framework Views only.
 *
 * Restrained interpretation (see HIG_REPORT.md): no glass, no blur,
 * no shape morph, no ripple, no entrance animation. Structure comes
 * from the grouped black background, #1C1C1E cards (radius 12),
 * hairline separators, type hierarchy and one indigo accent.
 * Press feedback is a subtle background highlight only.
 */
object IosColors {
    val background = 0xFF000000.toInt()       // grouped background (dark)
    val card = 0xFF1C1C1E.toInt()             // secondarySystemGroupedBackground
    val cardPressed = 0xFF2C2C2E.toInt()      // subtle press highlight
    val tabBar = 0xFF1C1C1E.toInt()
    val label = 0xFFFFFFFF.toInt()
    val secondaryLabel = 0xFF98989F.toInt()
    val separator = 0xFF38383A.toInt()
    val accent = 0xFF5E5CE6.toInt()           // systemIndigo (dark)
    val accentDim = 0x595E5CE6.toInt()        // accent at 35% for older bars
    val destructive = 0xFFFF453A.toInt()
}

class Ios18(private val context: Context) {

    fun dp(v: Int): Int = (v * context.resources.displayMetrics.density).toInt()
    fun dpf(v: Float): Float = v * context.resources.displayMetrics.density
    fun spPx(v: Float): Float = TypedValue.applyDimension(
        TypedValue.COMPLEX_UNIT_SP, v, context.resources.displayMetrics
    )

    private fun typeface(weight: Int): Typeface =
        if (Build.VERSION.SDK_INT >= 28) {
            Typeface.create(null as Typeface?, weight, false)
        } else when {
            weight >= 700 -> Typeface.DEFAULT_BOLD
            weight >= 500 -> Typeface.create("sans-serif-medium", Typeface.NORMAL)
            else -> Typeface.DEFAULT
        }

    // ---- typography (iOS text styles mapped to sp) ---------------------

    fun text(
        s: String,
        sizeSp: Float = 17f,
        weight: Int = 400,
        color: Int = IosColors.label
    ): TextView = TextView(context).apply {
        text = s
        textSize = sizeSp
        setTextColor(color)
        typeface = typeface(weight)
        fontFeatureSettings = "tnum" // tabular numbers
        includeFontPadding = true
    }

    fun largeTitle(s: String): TextView = text(s, 34f, 700).apply {
        letterSpacing = -0.01f
        setPadding(0, dp(8), 0, dp(4))
    }

    fun headline(s: String): TextView = text(s, 17f, 600)
    fun body(s: String, color: Int = IosColors.label): TextView = text(s, 17f, 400, color)
    fun subhead(s: String, color: Int = IosColors.secondaryLabel): TextView =
        text(s, 15f, 400, color)
    fun footnote(s: String, color: Int = IosColors.secondaryLabel): TextView =
        text(s, 13f, 400, color)
    fun caption(s: String, color: Int = IosColors.secondaryLabel): TextView =
        text(s, 12f, 400, color)

    // ---- surfaces --------------------------------------------------------

    private fun rounded(fill: Int, radiusDp: Float = 12f): GradientDrawable =
        GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = dpf(radiusDp)
            setColor(fill)
        }

    /** Press highlight only: no ripple, no shape change. */
    fun pressableBackground(radiusDp: Float = 12f): StateListDrawable =
        StateListDrawable().apply {
            addState(
                intArrayOf(android.R.attr.state_pressed),
                rounded(IosColors.cardPressed, radiusDp)
            )
            addState(intArrayOf(), rounded(IosColors.card, radiusDp))
        }

    /** Grouped card, radius 12, padding 16. */
    fun card(paddingDp: Int = 16): LinearLayout = LinearLayout(context).apply {
        orientation = LinearLayout.VERTICAL
        background = rounded(IosColors.card)
        clipToOutline = true
        setPadding(dp(paddingDp), dp(paddingDp), dp(paddingDp), dp(paddingDp))
        layoutParams = LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT,
            LinearLayout.LayoutParams.WRAP_CONTENT
        ).apply { setMargins(0, 0, 0, dp(16)) }
    }

    /** Card that is itself a button (whole-card tap target). */
    fun pressableCard(onClick: () -> Unit): LinearLayout = card().apply {
        background = pressableBackground()
        isClickable = true
        isFocusable = true
        setOnClickListener { onClick() }
    }

    /** Inset-grouped list container: rows + hairlines, no padding. */
    fun groupedList(): LinearLayout = card(paddingDp = 0)

    fun hairline(insetDp: Int = 16): View = View(context).apply {
        setBackgroundColor(IosColors.separator)
        val h = maxOf(1, (0.5f * context.resources.displayMetrics.density).toInt())
        layoutParams = LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT, h
        ).apply { setMargins(dp(insetDp), 0, 0, 0) }
    }

    fun sectionHeader(s: String): TextView = footnote(s).apply {
        setPadding(dp(16), dp(8), dp(16), dp(8))
    }

    fun sectionFooter(s: String): TextView = footnote(s).apply {
        setPadding(dp(16), 0, dp(16), dp(16))
    }

    fun spacer(heightDp: Int): View = View(context).apply {
        layoutParams = LinearLayout.LayoutParams(1, dp(heightDp))
    }

    fun row(): LinearLayout = LinearLayout(context).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
    }

    fun column(): LinearLayout = LinearLayout(context).apply {
        orientation = LinearLayout.VERTICAL
    }

    fun flexible(): View = View(context).apply {
        layoutParams = LinearLayout.LayoutParams(0, 1, 1f)
    }

    /**
     * Grouped-list row: label left, value right (secondary), optional
     * disclosure chevron. Clickable rows get the subtle press highlight.
     */
    fun listRow(
        label: String,
        value: String? = null,
        chevron: Boolean = false,
        labelColor: Int = IosColors.label,
        onClick: (() -> Unit)? = null
    ): LinearLayout {
        val r = row().apply {
            minimumHeight = dp(52)
            setPadding(dp(16), dp(10), dp(16), dp(10))
        }
        r.addView(body(label, labelColor))
        r.addView(flexible())
        if (value != null) r.addView(body(value, IosColors.secondaryLabel))
        if (chevron) {
            r.addView(text("›", 20f, 400, IosColors.secondaryLabel).apply {
                setPadding(dp(8), 0, 0, dp(2))
            })
        }
        if (onClick != null) {
            r.background = StateListDrawable().apply {
                addState(
                    intArrayOf(android.R.attr.state_pressed),
                    GradientDrawable().apply { setColor(IosColors.cardPressed) }
                )
                addState(intArrayOf(), GradientDrawable().apply {
                    setColor(android.graphics.Color.TRANSPARENT)
                })
            }
            r.isClickable = true
            r.isFocusable = true
            r.setOnClickListener { onClick() }
        }
        return r
    }

    /** Filled accent button (the one primary action), radius 12. */
    fun filledButton(label: String, onClick: () -> Unit): TextView =
        text(label, 17f, 600, IosColors.label).apply {
            gravity = Gravity.CENTER
            minimumHeight = dp(50)
            setPadding(dp(16), dp(13), dp(16), dp(13))
            background = StateListDrawable().apply {
                addState(
                    intArrayOf(android.R.attr.state_pressed),
                    rounded(0xFF4A48C4.toInt())
                )
                addState(intArrayOf(), rounded(IosColors.accent))
            }
            isClickable = true
            isFocusable = true
            setOnClickListener { onClick() }
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { setMargins(0, dp(4), 0, dp(12)) }
        }

    /** Text button in accent (e.g. "‹ 記録" back). */
    fun textButton(label: String, onClick: () -> Unit): TextView =
        text(label, 17f, 400, IosColors.accent).apply {
            minimumHeight = dp(44)
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, dp(8), dp(16), dp(8))
            isClickable = true
            isFocusable = true
            setOnClickListener { onClick() }
        }

    // ---- tab bar -----------------------------------------------------------

    /**
     * Opaque tab bar: #1C1C1E with a top hairline. Selected tab is
     * indigo with a filled icon; unselected is gray outline. No pill.
     */
    fun tabBar(current: UiLogic.Tab, onSelect: (UiLogic.Tab) -> Unit): LinearLayout {
        val wrap = column().apply { setBackgroundColor(IosColors.tabBar) }
        wrap.addView(hairline(insetDp = 0))
        val bar = row().apply {
            setPadding(dp(8), dp(6), dp(8), dp(8))
        }
        for (tab in UiLogic.Tab.values()) {
            val selected = tab == current
            val color = if (selected) IosColors.accent else IosColors.secondaryLabel
            val item = column().apply {
                gravity = Gravity.CENTER
                isClickable = true
                isFocusable = true
                minimumHeight = dp(52)
                contentDescription = tab.label
                layoutParams = LinearLayout.LayoutParams(
                    0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f
                )
                setOnClickListener { onSelect(tab) }
            }
            item.addView(TabIconView(context, this, tab, color, selected))
            item.addView(text(tab.label, 11f, if (selected) 600 else 400, color).apply {
                gravity = Gravity.CENTER
                setPadding(0, dp(2), 0, 0)
            })
            bar.addView(item)
        }
        wrap.addView(bar)
        return wrap
    }
}

/** Straight linear progress (4dp, accent). No wave, no animation. */
class LinearProgressView(
    context: Context,
    private val ios: Ios18
) : View(context) {

    var fraction: Float = 0f
        set(value) {
            field = value.coerceIn(0f, 1f)
            invalidate()
        }

    private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        setMeasuredDimension(MeasureSpec.getSize(widthMeasureSpec), ios.dp(4))
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val r = height / 2f
        paint.color = IosColors.separator
        canvas.drawRoundRect(RectF(0f, 0f, width.toFloat(), height.toFloat()), r, r, paint)
        if (fraction > 0f) {
            paint.color = IosColors.accent
            val w = maxOf(height.toFloat(), width * fraction)
            canvas.drawRoundRect(RectF(0f, 0f, w, height.toFloat()), r, r, paint)
        }
    }
}

/**
 * Single bar chart of sleeping time. Y axis 0 / 4 / 8 hours with
 * gridlines, indigo bars (latest full, older 35%), one dashed
 * average line with its label. Nothing else is plotted.
 */
class SleepChartView(
    context: Context,
    private val ios: Ios18,
    private val recordsChronological: List<SleepRecords.SleepRecord>
) : View(context) {

    private val fill = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val line = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
    private val textPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        typeface = Typeface.DEFAULT
        fontFeatureSettings = "tnum"
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        setMeasuredDimension(MeasureSpec.getSize(widthMeasureSpec), ios.dp(196))
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val records = recordsChronological.takeLast(14)
        if (records.isEmpty()) return
        val ceiling = 480f // 8 hours
        val plotLeft = ios.dpf(44f)
        val plotRight = width - ios.dpf(4f)
        val plotTop = ios.dpf(14f)
        val plotBottom = height - ios.dpf(26f)
        fun yFor(minutes: Float): Float =
            plotBottom - (plotBottom - plotTop) * (minutes / ceiling).coerceIn(0f, 1f)

        // Gridlines + Y labels: 0 / 4 / 8 hours.
        textPaint.textSize = ios.spPx(12f)
        for (hours in listOf(0, 4, 8)) {
            val y = yFor(hours * 60f)
            line.color = IosColors.separator
            line.strokeWidth = maxOf(1f, ios.dpf(0.5f))
            line.pathEffect = null
            canvas.drawLine(plotLeft, y, plotRight, y, line)
            textPaint.color = IosColors.secondaryLabel
            textPaint.textAlign = Paint.Align.RIGHT
            val label = if (hours == 0) "0" else "${hours}時間"
            canvas.drawText(label, plotLeft - ios.dpf(8f), y + textPaint.textSize * 0.35f, textPaint)
        }

        // Bars.
        val slotW = (plotRight - plotLeft) / records.size
        val barW = minOf(slotW * 0.55f, ios.dpf(20f))
        val topRadius = ios.dpf(4f)
        records.forEachIndexed { i, r ->
            val mins = (r.sleepingMinutes ?: 0L).toFloat()
            if (mins <= 0f) return@forEachIndexed
            val cx = plotLeft + slotW * i + slotW / 2f
            val top = yFor(mins)
            val rect = RectF(cx - barW / 2f, top, cx + barW / 2f, plotBottom)
            val path = Path().apply {
                addRoundRect(
                    rect,
                    floatArrayOf(topRadius, topRadius, topRadius, topRadius, 0f, 0f, 0f, 0f),
                    Path.Direction.CW
                )
            }
            fill.color = if (i == records.size - 1) IosColors.accent else IosColors.accentDim
            canvas.drawPath(path, fill)
        }

        // Average: dashed line + label, shown once.
        val avg = UiLogic.averageMinutes(records.map { it.sleepingMinutes })
        if (avg != null) {
            val y = yFor(avg.toFloat())
            line.color = IosColors.secondaryLabel
            line.strokeWidth = ios.dpf(1f)
            line.pathEffect = android.graphics.DashPathEffect(
                floatArrayOf(ios.dpf(5f), ios.dpf(4f)), 0f
            )
            canvas.drawLine(plotLeft, y, plotRight, y, line)
            line.pathEffect = null
            val label = "平均 ${SleepRecords.formatMinutes(avg)}"
            textPaint.textAlign = Paint.Align.RIGHT
            // Label color (not secondary): the text sits over bars.
            textPaint.color = IosColors.label
            canvas.drawText(label, plotRight, y - ios.dpf(5f), textPaint)
        }

        // X labels: first / middle / last only.
        textPaint.textAlign = Paint.Align.CENTER
        textPaint.color = IosColors.secondaryLabel
        val indices = listOf(0, records.size / 2, records.size - 1).distinct()
        for (i in indices) {
            val cx = (plotLeft + slotW * i + slotW / 2f)
                .coerceIn(plotLeft + ios.dpf(16f), plotRight - ios.dpf(16f))
            canvas.drawText(
                UiLogic.dateLabelShort(records[i].bedIn),
                cx, height - ios.dpf(6f), textPaint
            )
        }
    }
}

/** Tab icons drawn on canvas: moon / list / gear, filled when selected. */
class TabIconView(
    context: Context,
    private val ios: Ios18,
    private val tab: UiLogic.Tab,
    private val color: Int,
    private val selected: Boolean
) : View(context) {

    private val stroke = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
    }
    private val fill = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        setMeasuredDimension(ios.dp(28), ios.dp(28))
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val cx = width / 2f
        val cy = height / 2f
        val r = ios.dpf(10f)
        stroke.color = color
        fill.color = color
        when (tab) {
            UiLogic.Tab.SLEEP -> {
                // Crescent moon, opening to the right.
                val topX = cx + r * 0.38f
                val topY = cy - r * 0.92f
                val botY = cy + r * 0.92f
                val path = Path().apply {
                    moveTo(topX, topY)
                    cubicTo(cx - r * 1.05f, cy - r * 0.55f, cx - r * 1.05f, cy + r * 0.55f, topX, botY)
                    cubicTo(cx - r * 0.05f, cy + r * 0.45f, cx - r * 0.05f, cy - r * 0.45f, topX, topY)
                    close()
                }
                if (selected) {
                    canvas.drawPath(path, fill)
                } else {
                    stroke.strokeWidth = ios.dpf(1.8f)
                    canvas.drawPath(path, stroke)
                }
            }
            UiLogic.Tab.RECORDS -> {
                // List: dot + line, three rows.
                for (i in 0..2) {
                    val y = cy - r * 0.62f + i * r * 0.62f
                    val dotX = cx - r * 0.78f
                    if (selected) {
                        canvas.drawCircle(dotX, y, ios.dpf(2.4f), fill)
                        stroke.strokeWidth = ios.dpf(2.6f)
                    } else {
                        stroke.strokeWidth = ios.dpf(1.8f)
                        canvas.drawCircle(dotX, y, ios.dpf(2.2f), stroke)
                    }
                    canvas.drawLine(cx - r * 0.32f, y, cx + r * 0.85f, y, stroke)
                }
            }
            UiLogic.Tab.SETTINGS -> {
                // Gear: eight teeth + center circle.
                stroke.strokeWidth = ios.dpf(if (selected) 3.6f else 2.8f)
                for (i in 0 until 8) {
                    val a = i * Math.PI / 4.0
                    canvas.drawLine(
                        cx + (r * 0.45f * cos(a)).toFloat(),
                        cy + (r * 0.45f * sin(a)).toFloat(),
                        cx + (r * 0.85f * cos(a)).toFloat(),
                        cy + (r * 0.85f * sin(a)).toFloat(),
                        stroke
                    )
                }
                if (selected) {
                    canvas.drawCircle(cx, cy, r * 0.58f, fill)
                    fill.color = IosColors.tabBar
                    canvas.drawCircle(cx, cy, r * 0.22f, fill)
                } else {
                    stroke.strokeWidth = ios.dpf(2.2f)
                    canvas.drawCircle(cx, cy, r * 0.5f, stroke)
                }
            }
        }
    }
}
