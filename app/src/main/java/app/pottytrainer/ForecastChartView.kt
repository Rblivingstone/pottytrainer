package app.pottytrainer

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.DashPathEffect
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.text.format.DateFormat
import android.util.AttributeSet
import android.util.TypedValue
import android.view.View
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlin.math.roundToInt

/**
 * Rolling 24-hour line chart of the forecast probability. The left edge is
 * always "now"; the view redraws every minute so the chart scrolls with time.
 */
class ForecastChartView @JvmOverloads constructor(
    context: Context, attrs: AttributeSet? = null,
) : View(context, attrs) {

    private var points: List<CurvePoint> = emptyList()
    private var emptyMessage: String = ""

    private val textColor: Int
    private val lineColor = context.getColor(R.color.primary)

    private val density = resources.displayMetrics.density
    private fun dp(v: Float) = v * density

    private val textPaint: Paint
    private val gridPaint: Paint
    private val nowPaint: Paint
    private val linePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = lineColor
        style = Paint.Style.STROKE
        strokeWidth = dp(2.5f)
        strokeJoin = Paint.Join.ROUND
        strokeCap = Paint.Cap.ROUND
    }
    private val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.argb(48, Color.red(lineColor), Color.green(lineColor), Color.blue(lineColor))
        style = Paint.Style.FILL
    }

    private val textTickPaint: Paint by lazy {
        Paint(Paint.ANTI_ALIAS_FLAG).apply { color = textColor; strokeWidth = dp(1f); alpha = 140 }
    }

    private val plot = RectF()
    private val path = Path()
    private val fill = Path()

    private val tick = object : Runnable {
        override fun run() {
            invalidate()
            postDelayed(this, 60_000)
        }
    }

    init {
        val tv = TypedValue()
        context.theme.resolveAttribute(android.R.attr.textColorSecondary, tv, true)
        textColor = if (tv.resourceId != 0) context.getColor(tv.resourceId) else tv.data
        textPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = textColor
            textSize = TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_SP, 12f, resources.displayMetrics)
        }
        gridPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.argb(50, Color.red(textColor), Color.green(textColor), Color.blue(textColor))
            strokeWidth = dp(1f)
        }
        nowPaint = Paint(gridPaint).apply {
            color = textColor
            pathEffect = DashPathEffect(floatArrayOf(dp(3f), dp(3f)), 0f)
        }
    }

    fun setData(points: List<CurvePoint>, emptyMessage: String) {
        this.points = points
        this.emptyMessage = emptyMessage
        contentDescription = describe()
        invalidate()
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        post(tick)
    }

    override fun onDetachedFromWindow() {
        removeCallbacks(tick)
        super.onDetachedFromWindow()
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val w = MeasureSpec.getSize(widthMeasureSpec)
        val h = resolveSize(dp(200f).roundToInt(), heightMeasureSpec)
        setMeasuredDimension(w, h)
    }

    private fun timeFormatter(): DateTimeFormatter {
        val locale = Locale.getDefault()
        val skeleton = if (DateFormat.is24HourFormat(context)) "Hm" else "ha"
        return DateTimeFormatter.ofPattern(DateFormat.getBestDateTimePattern(locale, skeleton), locale)
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val now = System.currentTimeMillis()
        val end = now + SPAN_MS
        val zone = ZoneId.systemDefault()
        val fmt = timeFormatter()
        val fm = textPaint.fontMetrics
        val textH = fm.descent - fm.ascent

        val yLabelW = textPaint.measureText("100%")
        plot.set(
            paddingLeft + yLabelW + dp(8f),
            paddingTop + textH / 2,
            width - paddingRight - dp(8f),
            height - paddingBottom - textH - dp(8f),
        )

        // Y axis: 0-100% in 25% steps.
        textPaint.textAlign = Paint.Align.RIGHT
        for (pct in 0..100 step 25) {
            val y = plot.bottom - plot.height() * pct / 100f
            canvas.drawLine(plot.left, y, plot.right, y, gridPaint)
            canvas.drawText("$pct%", plot.left - dp(6f), y - (fm.ascent + fm.descent) / 2, textPaint)
        }

        // X axis: "Now" at the origin, then round clock times at a spacing that fits.
        val labelBaseline = plot.bottom + dp(6f) - fm.ascent
        val nowLabel = context.getString(R.string.chart_now)
        textPaint.textAlign = Paint.Align.LEFT
        canvas.drawText(nowLabel, plot.left, labelBaseline, textPaint)
        canvas.drawLine(plot.left, plot.top, plot.left, plot.bottom, nowPaint)
        val nowLabelRight = plot.left + textPaint.measureText(nowLabel)

        // Small hourly tick marks under the axis for finer reading.
        for (t in ChartTicks.hourTicks(now, end, zone, 1)) {
            val x = xFor(t, now)
            canvas.drawLine(x, plot.bottom, x, plot.bottom + dp(4f), textTickPaint)
        }

        val sample = fmt.format(Instant.ofEpochMilli(now).atZone(zone).withHour(12).withMinute(0))
        val step = ChartTicks.chooseStep(plot.width(), textPaint.measureText(sample))
        textPaint.textAlign = Paint.Align.CENTER
        for (t in ChartTicks.hourTicks(now, end, zone, step)) {
            val x = xFor(t, now)
            canvas.drawLine(x, plot.top, x, plot.bottom, gridPaint)
            val label = fmt.format(Instant.ofEpochMilli(t).atZone(zone))
            val half = textPaint.measureText(label) / 2
            if (x - half > nowLabelRight + dp(6f) && x + half <= width - paddingRight) {
                canvas.drawText(label, x, labelBaseline, textPaint)
            }
        }

        // The forecast line, clipped to the visible window [now, now + 24h].
        val visible = points.filter { it.at in (now - STEP_SLACK_MS)..(end + STEP_SLACK_MS) }
        if (visible.size < 2) {
            textPaint.textAlign = Paint.Align.CENTER
            canvas.drawText(emptyMessage, plot.centerX(), plot.centerY() - (fm.ascent + fm.descent) / 2, textPaint)
            return
        }
        path.reset()
        fill.reset()
        visible.forEachIndexed { i, pt ->
            val x = xFor(pt.at, now)
            val y = plot.bottom - plot.height() * pt.p.coerceIn(0f, 1f)
            if (i == 0) {
                path.moveTo(x, y)
                fill.moveTo(x, plot.bottom)
            } else {
                path.lineTo(x, y)
            }
            fill.lineTo(x, y)
        }
        fill.lineTo(xFor(visible.last().at, now), plot.bottom)
        fill.close()
        canvas.save()
        canvas.clipRect(plot.left, plot.top - dp(2f), plot.right, plot.bottom)
        canvas.drawPath(fill, fillPaint)
        canvas.drawPath(path, linePaint)
        canvas.restore()
    }

    private fun xFor(t: Long, now: Long): Float = plot.left + plot.width() * ((t - now).toFloat() / SPAN_MS)

    private fun describe(): String {
        val upcoming = points.filter { it.at >= System.currentTimeMillis() }
        val peak = upcoming.maxByOrNull { it.p } ?: return emptyMessage
        val time = timeFormatter().format(Instant.ofEpochMilli(peak.at).atZone(ZoneId.systemDefault()))
        return context.getString(R.string.chart_description, time, (peak.p * 100).roundToInt())
    }

    private companion object {
        const val SPAN_MS = 24L * 3600 * 1000
        const val STEP_SLACK_MS = 15L * 60 * 1000
    }
}
