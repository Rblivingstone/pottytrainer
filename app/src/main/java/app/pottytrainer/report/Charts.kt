package app.pottytrainer.report

import android.graphics.Canvas
import android.graphics.Color
import android.graphics.DashPathEffect
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Typeface
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.log10
import kotlin.math.max
import kotlin.math.pow

/** Colours shared by the charts and tables. */
object Palette {
    val PRIMARY = Color.rgb(0x2E, 0x7D, 0x6B)
    val PEE = Color.rgb(0xE0, 0xB8, 0x1F)
    val BM = Color.rgb(0x9C, 0x6B, 0x30)
    val ACCIDENT = Color.rgb(0xD9, 0x53, 0x4F)
    val ACCIDENT_LIGHT = Color.rgb(0xF0, 0xA8, 0xA5)
    val INK = Color.rgb(0x21, 0x21, 0x21)
    val MUTED = Color.rgb(0x75, 0x75, 0x75)
    val GRID = Color.rgb(0xE6, 0xE6, 0xE6)
    val BAND = Color.argb(0x40, 0x2E, 0x7D, 0x6B)
    /** Background of days that overlap a constipation clean-out. */
    val CLEANOUT = Color.rgb(0xDD, 0xE0, 0xF3)
}

/** Minimal chart toolkit drawing in PDF points onto any Canvas. */
object Charts {
    private const val LABEL = 6.5f

    fun paint(color: Int = Palette.INK, size: Float = LABEL, bold: Boolean = false, stroke: Float = 0f) =
        Paint(Paint.ANTI_ALIAS_FLAG).apply {
            this.color = color
            textSize = size
            typeface = if (bold) Typeface.DEFAULT_BOLD else Typeface.DEFAULT
            if (stroke > 0) {
                style = Paint.Style.STROKE
                strokeWidth = stroke
            }
        }

    /** "Nice" tick values covering [lo, hi]. */
    fun ticks(lo: Double, hi: Double, target: Int = 5): List<Double> {
        if (hi <= lo) return listOf(lo)
        val raw = (hi - lo) / target
        val mag = 10.0.pow(floor(log10(raw)))
        val step = listOf(1.0, 2.0, 2.5, 5.0, 10.0).map { it * mag }.first { it >= raw }
        val out = mutableListOf<Double>()
        var v = floor(lo / step) * step
        // Always end on the first tick at or above hi, so an axis built from these covers the data.
        while (true) {
            out += v
            if (v >= hi - step * 1e-9) break
            v += step
        }
        return out
    }

    fun fmt(v: Double): String = if (abs(v - Math.rint(v)) < 1e-9) Math.rint(v).toLong().toString()
    else if (abs(v) >= 10) String.format(java.util.Locale.getDefault(), "%.0f", v) else String.format(java.util.Locale.getDefault(), "%.2g", v)

    /** Plot frame: axes, grid and labels. Returns the inner plotting rectangle and scales. */
    class Frame(
        val c: Canvas, outer: RectF, val xMin: Double, val xMax: Double, val yMin: Double, val yMax: Double,
        yLabel: (Double) -> String = ::fmt, xTicks: List<Pair<Double, String>> = emptyList(),
        yTitle: String? = null, xTitle: String? = null,
    ) {
        val plot = RectF(outer.left + 30f, outer.top + 6f, outer.right - 6f, outer.bottom - (if (xTitle != null) 22f else 14f))
        fun x(v: Double) = (plot.left + (v - xMin) / (xMax - xMin).let { if (it == 0.0) 1.0 else it } * plot.width()).toFloat()
        fun y(v: Double) = (plot.bottom - (v - yMin) / (yMax - yMin).let { if (it == 0.0) 1.0 else it } * plot.height()).toFloat()

        init {
            val grid = paint(Palette.GRID, stroke = 0.5f)
            val text = paint(Palette.MUTED)
            for (t in ticks(yMin, yMax)) {
                if (t < yMin - 1e-9 || t > yMax + 1e-9) continue
                c.drawLine(plot.left, y(t), plot.right, y(t), grid)
                val s = yLabel(t)
                c.drawText(s, plot.left - 3f - text.measureText(s), y(t) + 2.2f, text)
            }
            for ((v, s) in xTicks) {
                c.drawText(s, x(v) - text.measureText(s) / 2, plot.bottom + 8f, text)
            }
            c.drawLine(plot.left, plot.bottom, plot.right, plot.bottom, paint(Palette.MUTED, stroke = 0.6f))
            if (yTitle != null) {
                c.save()
                c.rotate(-90f, outer.left + 5f, plot.centerY())
                val p = paint(Palette.MUTED)
                c.drawText(yTitle, outer.left + 5f - p.measureText(yTitle) / 2, plot.centerY(), p)
                c.restore()
            }
            if (xTitle != null) {
                val p = paint(Palette.MUTED)
                c.drawText(xTitle, plot.centerX() - p.measureText(xTitle) / 2, plot.bottom + 18f, p)
            }
        }
    }

    fun legend(c: Canvas, x: Float, y: Float, items: List<Pair<Int, String>>) {
        var cx = x
        val text = paint(Palette.INK)
        for ((color, label) in items) {
            c.drawRect(cx, y - 5f, cx + 7f, y + 1f, paint(color))
            c.drawText(label, cx + 10f, y, text)
            cx += 18f + text.measureText(label)
        }
    }

    /** Day-by-day stacked bars with an optional 0-100% line on a right-hand axis. */
    fun stackedDaily(
        c: Canvas, r: RectF, days: List<Int>, stacks: List<Pair<Int, IntArray>>, line: DoubleArray?, lineColor: Int,
        yTitle: String, shade: BooleanArray? = null,
    ) {
        val totals = days.indices.map { i -> stacks.sumOf { it.second[i] } }
        val yMax = max(1.0, ticks(0.0, (totals.maxOrNull() ?: 1).toDouble()).last())
        val xt = days.filter { it == 1 || it % 5 == 0 }.map { it.toDouble() to it.toString() }
        val f = Frame(c, r, 0.5, days.size + 0.5, 0.0, yMax, xTicks = xt, yTitle = yTitle, xTitle = "Day of month")
        val bw = f.plot.width() / days.size * 0.7f
        if (shade != null) for (i in days.indices) {
            if (shade[i]) c.drawRect(f.x(days[i] - 0.5), f.plot.top, f.x(days[i] + 0.5), f.plot.bottom, paint(Palette.CLEANOUT))
        }
        for (i in days.indices) {
            var base = 0.0
            for ((color, values) in stacks) {
                val v = values[i]
                if (v == 0) continue
                c.drawRect(f.x(days[i].toDouble()) - bw / 2, f.y(base + v), f.x(days[i].toDouble()) + bw / 2, f.y(base), paint(color))
                base += v
            }
        }
        if (line != null) {
            val p = paint(lineColor, stroke = 1.2f)
            val path = Path()
            var started = false
            for (i in days.indices) {
                val v = line[i]
                if (v.isNaN()) { started = false; continue }
                val px = f.x(days[i].toDouble())
                val py = (f.plot.bottom - v * f.plot.height()).toFloat()
                if (!started) path.moveTo(px, py) else path.lineTo(px, py)
                started = true
                c.drawCircle(px, py, 1.3f, paint(lineColor))
            }
            c.drawPath(path, p)
            val t = paint(lineColor)
            for (pct in listOf(0, 50, 100)) {
                val py = f.plot.bottom - pct / 100f * f.plot.height()
                c.drawText("$pct%", f.plot.right + 2f, py + 2.2f, t)
            }
        }
    }

    /** Shewhart chart: values joined by a line, centre line, (possibly varying) limits, signals in red. */
    fun control(
        c: Canvas, r: RectF, chart: Stats.ControlChart, xLabels: List<String>, yTitle: String,
        yFormat: (Double) -> String = ::fmt, yMaxHint: Double? = null,
    ) {
        val n = chart.values.size
        if (n == 0) return
        val hi = listOfNotNull(chart.values.maxOrNull(), chart.ucl.maxOrNull(), yMaxHint).max()
        val yMax = ticks(0.0, if (hi <= 0) 1.0 else hi).last()
        val step = max(1, n / 12)
        val xt = (0 until n step step).map { it.toDouble() to xLabels[it] }
        val f = Frame(c, r, -0.5, n - 0.5, 0.0, yMax, yLabel = yFormat, xTicks = xt, yTitle = yTitle)
        val limit = paint(Palette.ACCIDENT, stroke = 0.7f).apply { pathEffect = DashPathEffect(floatArrayOf(3f, 2f), 0f) }
        fun stepLine(values: DoubleArray, p: Paint) {
            val path = Path()
            for (i in 0 until n) {
                val x0 = f.x(i - 0.5)
                val x1 = f.x(i + 0.5)
                if (i == 0) path.moveTo(x0, f.y(values[i])) else path.lineTo(x0, f.y(values[i]))
                path.lineTo(x1, f.y(values[i]))
            }
            c.drawPath(path, p)
        }
        stepLine(chart.ucl, limit)
        if (chart.lcl.any { it > 0 }) stepLine(chart.lcl, limit)
        stepLine(chart.center, paint(Palette.PRIMARY, stroke = 0.8f))
        val line = Path()
        for (i in 0 until n) {
            if (i == 0) line.moveTo(f.x(i.toDouble()), f.y(chart.values[i])) else line.lineTo(f.x(i.toDouble()), f.y(chart.values[i]))
        }
        c.drawPath(line, paint(Palette.INK, stroke = 0.9f))
        for (i in 0 until n) {
            val bad = chart.beyond[i] || chart.run8[i]
            c.drawCircle(f.x(i.toDouble()), f.y(chart.values[i]), if (bad) 2.4f else 1.5f,
                paint(if (bad) Palette.ACCIDENT else Palette.INK))
        }
        val t = paint(Palette.ACCIDENT)
        c.drawText("UCL", f.plot.right - t.measureText("UCL"), f.y(chart.ucl.last()) - 1.5f, t)
    }

    /** Histogram with up to two stacked series over equal-width bins. */
    fun histogram(
        c: Canvas, r: RectF, edges: DoubleArray, series: List<Pair<Int, DoubleArray>>, xTitle: String,
        xLabel: (Double) -> String = ::fmt, labelEvery: Int = 1,
    ) {
        val bins = edges.size - 1
        val counts = series.map { (_, values) ->
            IntArray(bins).also { cnt ->
                for (v in values) {
                    val b = ((v - edges[0]) / (edges[1] - edges[0])).toInt()
                    if (b in 0 until bins) cnt[b]++ else if (v >= edges.last()) cnt[bins - 1]++
                }
            }
        }
        val totals = (0 until bins).map { b -> counts.sumOf { it[b] } }
        val yMax = ticks(0.0, max(1, totals.maxOrNull() ?: 1).toDouble()).last()
        val xt = (0..bins step labelEvery).map { edges[it] to xLabel(edges[it]) }
        val f = Frame(c, r, edges.first(), edges.last(), 0.0, yMax, xTicks = xt, yTitle = "Count", xTitle = xTitle)
        for (b in 0 until bins) {
            var base = 0.0
            for ((k, cnt) in counts.withIndex()) {
                if (cnt[b] == 0) continue
                c.drawRect(f.x(edges[b]) + 0.4f, f.y(base + cnt[b]), f.x(edges[b + 1]) - 0.4f, f.y(base), paint(series[k].first))
                base += cnt[b]
            }
        }
    }

    /** Kaplan-Meier step curve with its 95% band. */
    fun survival(c: Canvas, r: RectF, s: Stats.Survival, xMax: Double, xTitle: String) {
        val f = Frame(c, r, 0.0, xMax, 0.0, 1.0, yLabel = { "${(it * 100).toInt()}%" },
            xTicks = ticks(0.0, xMax, 6).filter { it <= xMax }.map { it to fmt(it) }, yTitle = "Still waiting", xTitle = xTitle)
        val line = Path()
        val n = s.t.size
        fun xs(i: Int) = f.x(minOf(s.t[i], xMax))
        line.moveTo(xs(0), f.y(s.s[0]))
        for (i in 1 until n) {
            line.lineTo(xs(i), f.y(s.s[i - 1]))
            line.lineTo(xs(i), f.y(s.s[i]))
            c.drawRect(xs(i - 1), f.y(s.high[i - 1]), xs(i), f.y(s.low[i - 1]), paint(Palette.BAND))
        }
        line.lineTo(f.x(xMax), f.y(s.s.last()))
        c.drawPath(line, paint(Palette.PRIMARY, stroke = 1.2f))
        if (!s.median.isNaN() && s.median <= xMax) {
            val dash = paint(Palette.MUTED, stroke = 0.6f).apply { pathEffect = DashPathEffect(floatArrayOf(2f, 2f), 0f) }
            c.drawLine(f.plot.left, f.y(0.5), f.x(s.median), f.y(0.5), dash)
            c.drawLine(f.x(s.median), f.y(0.5), f.x(s.median), f.plot.bottom, dash)
        }
    }

    /** Predicted vs observed probability by decile, with the ideal diagonal. */
    fun calibration(c: Canvas, r: RectF, cal: Calibration) {
        val hi = ceil(max(cal.predicted.max(), cal.observed.max()) * 10).coerceIn(1.0, 10.0) / 10
        val pct = { v: Double -> "${(v * 100).toInt()}%" }
        val f = Frame(c, r, 0.0, hi, 0.0, hi, yLabel = pct, xTicks = ticks(0.0, hi, 4).map { it to pct(it) },
            yTitle = "Observed", xTitle = "Predicted chance of a BM within 60 min")
        val dash = paint(Palette.MUTED, stroke = 0.6f).apply { pathEffect = DashPathEffect(floatArrayOf(2f, 2f), 0f) }
        c.drawLine(f.x(0.0), f.y(0.0), f.x(hi), f.y(hi), dash)
        val path = Path()
        for (i in cal.predicted.indices) {
            val x = f.x(cal.predicted[i])
            val y = f.y(cal.observed[i])
            if (i == 0) path.moveTo(x, y) else path.lineTo(x, y)
            c.drawCircle(x, y, 2f, paint(Palette.PRIMARY))
        }
        c.drawPath(path, paint(Palette.PRIMARY, stroke = 0.9f))
    }

    /** Bars of proportions with 95% interval whiskers. */
    fun proportionBars(c: Canvas, r: RectF, labels: List<String>, k: List<Int>, n: List<Int>, color: Int) {
        val f = Frame(c, r, -0.5, labels.size - 0.5, 0.0, 1.0, yLabel = { "${(it * 100).toInt()}%" },
            xTicks = labels.mapIndexed { i, s -> i.toDouble() to s }, yTitle = "On the potty")
        val bw = f.plot.width() / labels.size * 0.55f
        val whisker = paint(Palette.INK, stroke = 0.7f)
        for (i in labels.indices) {
            if (n[i] == 0) continue
            val p = k[i].toDouble() / n[i]
            c.drawRect(f.x(i.toDouble()) - bw / 2, f.y(p), f.x(i.toDouble()) + bw / 2, f.y(0.0), paint(color))
            val (lo, hi) = Stats.wilson(k[i], n[i])
            c.drawLine(f.x(i.toDouble()), f.y(lo), f.x(i.toDouble()), f.y(hi), whisker)
            c.drawLine(f.x(i.toDouble()) - 2f, f.y(lo), f.x(i.toDouble()) + 2f, f.y(lo), whisker)
            c.drawLine(f.x(i.toDouble()) - 2f, f.y(hi), f.x(i.toDouble()) + 2f, f.y(hi), whisker)
            val t = paint(android.graphics.Color.WHITE, size = 6f)
            val s = "n=${n[i]}"
            c.drawText(s, f.x(i.toDouble()) - t.measureText(s) / 2, f.y(0.0) - 3f, t)
        }
    }
}
