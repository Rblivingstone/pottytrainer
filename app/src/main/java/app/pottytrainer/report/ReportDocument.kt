package app.pottytrainer.report

import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.pdf.PdfDocument
import android.text.Layout
import android.text.StaticLayout
import android.text.TextPaint
import android.graphics.Typeface
import java.io.OutputStream
import java.time.DayOfWeek
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle
import java.time.format.TextStyle
import java.util.Locale
import kotlin.math.abs
import kotlin.math.max

/**
 * The monthly report as a list of pages, each a list of drawing operations in
 * PDF points (US Letter). The same pages are drawn on screen and into the PDF.
 */
class ReportDocument private constructor(val pages: List<List<(Canvas) -> Unit>>) {

    fun draw(page: Int, canvas: Canvas) {
        canvas.drawColor(Color.WHITE)
        pages[page].forEach { it(canvas) }
    }

    fun writePdf(out: OutputStream) {
        val pdf = PdfDocument()
        try {
            for (i in pages.indices) {
                val page = pdf.startPage(PdfDocument.PageInfo.Builder(WIDTH.toInt(), HEIGHT.toInt(), i + 1).create())
                draw(i, page.canvas)
                pdf.finishPage(page)
            }
            pdf.writeTo(out)
        } finally {
            pdf.close()
        }
    }

    companion object {
        const val WIDTH = 612f
        const val HEIGHT = 792f
        private const val MARGIN = 42f
        private const val CONTENT = WIDTH - 2 * MARGIN

        fun build(a: MonthlyAnalysis, generatedAt: String, dataNote: String?): ReportDocument =
            Builder(a, generatedAt, dataNote).build()
    }

    private class Builder(val a: MonthlyAnalysis, val generatedAt: String, val dataNote: String?) {
        private val pages = mutableListOf<MutableList<(Canvas) -> Unit>>()
        private var y = 0f
        private val monthName = a.month.month.getDisplayName(TextStyle.FULL, Locale.getDefault()) + " " + a.month.year
        private val locale = Locale.getDefault()

        private fun page(): MutableList<(Canvas) -> Unit> = pages.last()

        private fun newPage() {
            pages.add(mutableListOf())
            y = MARGIN
        }

        private fun ensure(h: Float) {
            if (pages.isEmpty() || y + h > HEIGHT - MARGIN - 14f) newPage()
        }

        private fun textLayout(text: CharSequence, size: Float, bold: Boolean = false, color: Int = Palette.INK,
                               width: Float = CONTENT, align: Layout.Alignment = Layout.Alignment.ALIGN_NORMAL): StaticLayout {
            val paint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
                textSize = size
                this.color = color
                typeface = if (bold) Typeface.DEFAULT_BOLD else Typeface.DEFAULT
            }
            return StaticLayout.Builder.obtain(text, 0, text.length, paint, width.toInt()).setAlignment(align)
                .setLineSpacing(0f, 1.12f).build()
        }

        private fun place(layout: StaticLayout, x: Float = MARGIN, gapAfter: Float = 4f) {
            ensure(layout.height.toFloat())
            val top = y
            page() += { c -> c.save(); c.translate(x, top); layout.draw(c); c.restore() }
            y += layout.height + gapAfter
        }

        fun h1(text: String) = place(textLayout(text, 20f, bold = true, color = Palette.PRIMARY), gapAfter = 2f)

        /** [keepWith]: room needed below the heading, so it isn't left alone at the bottom of a page. */
        fun h2(text: String, keepWith: Float = 60f) {
            ensure(keepWith + 30f)
            y += 8f
            place(textLayout(text, 13f, bold = true, color = Palette.PRIMARY), gapAfter = 3f)
            val lineY = y
            page() += { c -> c.drawLine(MARGIN, lineY, WIDTH - MARGIN, lineY, Charts.paint(Palette.GRID, stroke = 0.8f)) }
            y += 5f
        }

        fun h3(text: String) {
            ensure(40f)
            y += 3f
            place(textLayout(text, 10f, bold = true), gapAfter = 2f)
        }

        fun p(text: String, size: Float = 8.8f, color: Int = Palette.INK) = place(textLayout(text, size, color = color))

        fun note(text: String) = p(text, 7.5f, Palette.MUTED)

        fun bullets(items: List<String>) = items.forEach { place(textLayout("•  $it", 8.8f), gapAfter = 2f) }

        /** Simple table; the first column is left-aligned, the rest right-aligned. */
        fun table(header: List<String>, rows: List<List<String>>, weights: List<Float>, highlight: (Int) -> Boolean = { false }) {
            val total = weights.sum()
            val widths = weights.map { it / total * CONTENT }
            val rowH = 12f
            fun drawRow(cells: List<String>, bold: Boolean, shade: Boolean, red: Boolean) {
                ensure(rowH)
                val top = y
                page() += { c ->
                    if (shade) c.drawRect(MARGIN, top, WIDTH - MARGIN, top + rowH, Charts.paint(Color.rgb(0xF3, 0xF6, 0xF5)))
                    val paint = Charts.paint(if (red) Palette.ACCIDENT else Palette.INK, size = 7.6f, bold = bold)
                    var x = MARGIN
                    cells.forEachIndexed { i, s ->
                        val w = widths[i]
                        val text = ellipsize(s, paint, w - 6f)
                        val tx = if (i == 0) x + 3f else x + w - 3f - paint.measureText(text)
                        c.drawText(text, tx, top + 8.6f, paint)
                        x += w
                    }
                }
                y += rowH
            }
            drawRow(header, bold = true, shade = true, red = false)
            rows.forEachIndexed { i, r -> drawRow(r, bold = false, shade = false, red = highlight(i)) }
            val bottom = y
            page() += { c -> c.drawLine(MARGIN, bottom, WIDTH - MARGIN, bottom, Charts.paint(Palette.GRID, stroke = 0.8f)) }
            y += 6f
        }

        private fun ellipsize(s: String, p: Paint, w: Float): String {
            if (p.measureText(s) <= w) return s
            var t = s
            while (t.isNotEmpty() && p.measureText("$t…") > w) t = t.dropLast(1)
            return "$t…"
        }

        fun chart(height: Float, title: String? = null, legend: List<Pair<Int, String>>? = null, draw: (Canvas, RectF) -> Unit) {
            ensure(height + (if (title != null) 14f else 0f))
            if (title != null) place(textLayout(title, 8.5f, bold = true), gapAfter = 1f)
            val top = y
            val rect = RectF(MARGIN, top + (if (legend != null) 10f else 0f), WIDTH - MARGIN - 14f, top + height)
            page() += { c ->
                if (legend != null) Charts.legend(c, MARGIN + 30f, top + 6f, legend)
                draw(c, rect)
            }
            y += height + 6f
        }

        /** Two charts side by side. */
        fun chartPair(height: Float, left: Pair<String, (Canvas, RectF) -> Unit>, right: Pair<String, (Canvas, RectF) -> Unit>,
                      legend: List<Pair<Int, String>>? = null) {
            ensure(height + 14f + (if (legend != null) 10f else 0f))
            val top = y
            val half = (CONTENT - 16f) / 2
            val titles = listOf(left.first to MARGIN, right.first to MARGIN + half + 16f)
            val offset = if (legend != null) 10f else 0f
            page() += { c ->
                val tp = Charts.paint(Palette.INK, size = 8.5f, bold = true)
                titles.forEach { (t, x) -> c.drawText(t, x, top + 9f, tp) }
                if (legend != null) Charts.legend(c, MARGIN + 30f, top + 20f, legend)
                left.second(c, RectF(MARGIN, top + 14f + offset, MARGIN + half, top + 14f + offset + height))
                right.second(c, RectF(MARGIN + half + 16f, top + 14f + offset, WIDTH - MARGIN, top + 14f + offset + height))
            }
            y += height + 20f + offset
        }

        // ------------------------------------------------------------ formatting

        fun pct(v: Double) = if (v.isNaN()) "–" else String.format(locale, "%.0f%%", v * 100)
        fun pctOf(k: Int, n: Int) = if (n == 0) "–" else pct(k.toDouble() / n)
        fun num(v: Double, digits: Int = 2) = if (v.isNaN() || v.isInfinite()) "–" else String.format(locale, "%.${digits}f", v)
        fun pval(p: Double) = when {
            p.isNaN() -> "–"
            p < 0.001 -> "<0.001"
            else -> String.format(locale, "%.3f", p)
        }
        /** "p = 0.123" or "p < 0.001". */
        fun pEq(p: Double) = if (!p.isNaN() && p < 0.001) "p < 0.001" else "p = ${pval(p)}"
        /** Odds/rate ratios: extreme values (sparse data) are capped so tables stay readable. */
        fun ratio(v: Double) = when {
            v.isNaN() -> "–"
            v > 999 -> ">999"
            v < 0.001 -> "<0.001"
            else -> num(v)
        }
        fun days(n: Int) = if (n == 1) "1 day" else "$n days"
        fun signif(p: Double) = !p.isNaN() && p < 0.05
        fun hours(h: Double) = if (h.isNaN()) "–" else if (h < 1) "${(h * 60).toInt()} min"
        else String.format(locale, "%.1f h", h)
        fun ci(k: Int, n: Int): String {
            if (n == 0) return "–"
            val (lo, hi) = Stats.wilson(k, n)
            return "${pct(k.toDouble() / n)} (${pct(lo)}–${pct(hi)})"
        }

        // ------------------------------------------------------------ content

        fun build(): ReportDocument {
            newPage()
            cover()
            trends()
            controlCharts()
            distributions()
            models()
            methods()
            addFooters()
            return ReportDocument(pages)
        }

        private fun cover() {
            note("POTTY TRAINER · MONTHLY REPORT")
            h1(monthName)
            note("Generated $generatedAt on this phone from the shared log. Days covered: ${a.days.size} " +
                "(${a.summary.daysWithData} with entries).")
            if (dataNote != null) p(dataNote, 8f, Palette.ACCIDENT)

            val s = a.summary
            val prev = a.previous
            h2("At a glance")
            val change = a.successChange
            table(
                listOf("", "This month", "Last month"),
                listOf(
                    listOf("Trips to the potty (pee + BM)", "${s.potty}", "${prev.potty}"),
                    listOf("Accidents (pee + BM)", "${s.accidents}", "${prev.accidents}"),
                    listOf("Overall success rate (95% CI)", ci(s.potty, s.trips), ci(prev.potty, prev.trips)),
                    listOf("Pee success rate (95% CI)", ci(s.pottyPee, s.pee), ci(prev.pottyPee, prev.pee)),
                    listOf("BM success rate (95% CI)", ci(s.pottyBm, s.bm), ci(prev.pottyBm, prev.bm)),
                    listOf("Pees per day with entries", num(s.peePerDay, 1), num(prev.peePerDay, 1)),
                    listOf("BMs per day with entries", num(s.bmPerDay, 1), num(prev.bmPerDay, 1)),
                    listOf("Accident-free days", "${s.accidentFreeDays} of ${s.daysWithData}", "${prev.accidentFreeDays} of ${prev.daysWithData}"),
                    listOf("Longest accident-free streak", days(s.longestAccidentFreeStreak), days(prev.longestAccidentFreeStreak)),
                    listOf("Meals & snacks / drinks logged", "${s.meals} / ${s.drinks}", "${prev.meals} / ${prev.drinks}"),
                    listOf("Median time between BMs (Kaplan-Meier)", hours(a.bmSurvival.median), ""),
                ) + (if (s.laxatives + prev.laxatives > 0)
                    listOf(listOf("Laxative doses logged", "${s.laxatives}", "${prev.laxatives}")) else emptyList()) +
                    (if (s.cleanoutDays + prev.cleanoutDays > 0)
                        listOf(listOf("Clean-out days (left out of daily figures)", "${s.cleanoutDays}", "${prev.cleanoutDays}"))
                    else emptyList()),
                listOf(3.2f, 2f, 2f),
            )
            if (!change.diff.isNaN()) {
                note("Change in overall success rate vs last month: ${signedPct(change.diff)} " +
                    "(95% CI ${signedPct(change.low)} to ${signedPct(change.high)}; two-proportion z-test ${pEq(change.p)}).")
            }

            if (a.cleanouts.isNotEmpty()) cleanoutSection()

            h2("Highlights")
            bullets(highlights())
        }

        private fun dateTime(ms: Long): String {
            val pattern = android.text.format.DateFormat.getBestDateTimePattern(locale, "MMMdjmm")
            return java.time.Instant.ofEpochMilli(ms).atZone(a.zone).format(DateTimeFormatter.ofPattern(pattern, locale))
        }

        private fun cleanoutSection() {
            h2("Constipation clean-outs")
            table(
                listOf("Started", "Ended", "Laxative doses", "BMs (accidents)", "Pees (accidents)", "First BM after"),
                a.cleanouts.map { c ->
                    val w = c.window
                    listOf(
                        dateTime(w.start),
                        when {
                            c.ongoing -> "Still going"
                            w.ended -> dateTime(w.end)
                            else -> dateTime(w.end) + " (auto)"
                        },
                        "${c.laxatives}",
                        "${c.bms} (${c.bmAccidents})",
                        "${c.pees} (${c.peeAccidents})",
                        when {
                            c.ongoing -> ""
                            c.firstBmAfterHours != null -> hours(c.firstBmAfterHours) + " later"
                            else -> "none within 72 h"
                        },
                    )
                },
                listOf(1.5f, 1.5f, 1f, 1.1f, 1.1f, 1.2f),
            )
            note("A clean-out, and the settling time after it until the first bowel movement, says nothing about the " +
                "child's usual pattern. So these stretches are left out of the success rates, control charts, histograms " +
                "and models in this report, and smart alerts were paused. Days that overlap a clean-out are shaded in the " +
                "daily chart and left out of per-day figures. \"(auto)\": nobody ended the clean-out, so it ended itself after 7 days.")
        }

        private fun signedPct(v: Double) = (if (v >= 0) "+" else "−") + String.format(locale, "%.1f", abs(v) * 100) + " pts"

        private fun highlights(): List<String> {
            val out = mutableListOf<String>()
            val s = a.summary
            if (a.cleanouts.isNotEmpty()) {
                val n = a.cleanouts.size
                out += "This month includes ${if (n == 1) "a constipation clean-out" else "$n constipation clean-outs"} " +
                    "(${a.cleanouts.sumOf { it.bms }} bowel movements, ${a.cleanouts.sumOf { it.laxatives }} laxative doses), " +
                    "left out of the figures below."
            }
            if (s.trips == 0) return out + "No pee or BM entries this month yet."
            out += "${pctOf(s.potty, s.trips)} of ${s.trips} trips ended on the potty " +
                "(${s.accidents} accident${if (s.accidents == 1) "" else "s"})."
            val ch = a.successChange
            if (!ch.p.isNaN()) out += if (signif(ch.p)) {
                "Success rate ${if (ch.diff > 0) "improved" else "fell"} by ${String.format(locale, "%.0f", abs(ch.diff) * 100)} " +
                    "percentage points since last month, a statistically significant change (${pEq(ch.p)})."
            } else "The change in success rate since last month (${signedPct(ch.diff)}) is within normal variation (${pEq(ch.p)})."
            a.accidentModel.fit?.let { fit ->
                fit.terms.firstOrNull { it.name == "Weeks into month" }?.let { t ->
                    out += if (signif(t.p)) "Within the month, the odds that a trip was an accident changed by ×${num(t.ratio)} " +
                        "per week (95% CI ${num(t.ratioLow)}–${num(t.ratioHigh)}): ${if (t.ratio < 1) "steady improvement" else "getting harder"}."
                    else "No clear week-to-week trend in accident risk within the month (odds ratio per week ${num(t.ratio)}, ${pEq(t.p)})."
                }
            }
            val accidentHours = a.trips.filter { it.accident }.groupingBy { a.hourOf(it.at) }.eachCount()
            accidentHours.maxByOrNull { it.value }?.takeIf { it.value >= 2 }?.let {
                out += "Accidents were most common around ${hourLabel(it.key)}–${hourLabel((it.key + 1) % 24)} (${it.value} this month)."
            }
            val signals = a.pChart.signals + a.cChart.signals + a.bmChart.signals
            out += if (signals == 0) "Control charts show no unusual days: day-to-day variation looks like ordinary noise."
            else "Control charts flag $signals point${if (signals == 1) "" else "s"} as unusual (see Control charts)."
            if (!a.bmSurvival.median.isNaN()) out += "Typical gap between bowel movements: ${hours(a.bmSurvival.median)} (median)."
            if (a.mealToBmMin.size >= 3) out += "Bowel movements typically came ${Stats.median(a.mealToBmMin).toInt()} minutes after the last meal or snack (median)."
            return out
        }

        private fun hourLabel(h: Int): String =
            java.time.LocalTime.of(h, 0).format(DateTimeFormatter.ofLocalizedTime(FormatStyle.SHORT))

        private fun trends() {
            h2("Day by day", keepWith = 190f)
            val days = a.days.map { it.day }
            val successLine = a.days.map { if (it.trips == 0 || it.cleanout) Double.NaN else (it.pottyPee + it.pottyBm).toDouble() / it.trips }.toDoubleArray()
            chart(170f, "Trips per day, and the share that were on the potty (line, right axis)",
                listOf(Palette.PEE to "Pee on potty", Palette.BM to "BM on potty", Palette.ACCIDENT_LIGHT to "Pee accident",
                    Palette.ACCIDENT to "BM accident", Palette.PRIMARY to "Success rate") +
                    (if (a.days.any { it.cleanout }) listOf(Palette.CLEANOUT to "Clean-out day") else emptyList())) { c, r ->
                Charts.stackedDaily(c, r, days, listOf(
                    Palette.PEE to a.days.map { it.pottyPee }.toIntArray(),
                    Palette.BM to a.days.map { it.pottyBm }.toIntArray(),
                    Palette.ACCIDENT_LIGHT to a.days.map { it.accidentPee }.toIntArray(),
                    Palette.ACCIDENT to a.days.map { it.accidentBm }.toIntArray(),
                ), successLine, Palette.PRIMARY, "Trips", a.days.map { it.cleanout }.toBooleanArray())
            }
            val labels = DayOfWeek.values().map { it.getDisplayName(TextStyle.SHORT, locale) }
            chart(120f, "Success rate by weekday (bars: share on the potty; whiskers: 95% Wilson interval)") { c, r ->
                Charts.proportionBars(c, r, labels, a.byWeekday.map { it.first }, a.byWeekday.map { it.second }, Palette.PRIMARY)
            }
        }

        private fun controlCharts() {
            h2("Control charts")
            p("Control charts separate ordinary day-to-day noise from real changes. Points outside the dashed limits " +
                "(3-sigma), or 8 in a row on one side of the centre line, are flagged in red; they deserve a closer look " +
                "(illness, a new routine, a trip away from home).")
            val dayLabels = a.pChartDays.map { it.toString() }
            chart(130f, "p-chart: share of each day's trips that were accidents (limits vary with the number of trips)") { c, r ->
                Charts.control(c, r, a.pChart, dayLabels, "Accident share", { "${(it * 100).toInt()}%" }, yMaxHint = 0.2)
            }
            note(signalText(a.pChart, a.pChartDays) + " Average accident share p̄ = ${pct(a.pChart.center.firstOrNull() ?: Double.NaN)}.")
            chart(120f, "c-chart: accidents per day") { c, r ->
                Charts.control(c, r, a.cChart, a.cChartDays.map { it.toString() }, "Accidents")
            }
            note(signalText(a.cChart, a.cChartDays) + " Centre line c̄ = ${num(a.cChart.center.firstOrNull() ?: Double.NaN)} per day.")
            if (a.bmIntervals.size >= 3) {
                val labels = a.bmIntervals.map { java.time.Instant.ofEpochMilli(it.first).atZone(a.zone).dayOfMonth.toString() }
                chart(120f, "XmR chart: hours between consecutive bowel movements (labelled by day of the second BM)") { c, r ->
                    Charts.control(c, r, a.bmChart, labels, "Hours")
                }
                note(signalText(a.bmChart, a.bmIntervals.map { java.time.Instant.ofEpochMilli(it.first).atZone(a.zone).dayOfMonth }) +
                    " Mean ${num(a.bmChart.center.first(), 1)} h; average moving range ${num(a.bmChart.movingRanges.average(), 1)} h " +
                    "(moving-range limit ${num(a.bmChart.mrUcl, 1)} h).")
            } else note("XmR chart of time between bowel movements: needs at least 3 intervals this month.")
        }

        private fun signalText(chart: Stats.ControlChart, days: List<Int>): String {
            val beyond = days.filterIndexed { i, _ -> chart.beyond[i] }
            val runs = days.filterIndexed { i, _ -> chart.run8[i] }
            return when {
                beyond.isEmpty() && runs.isEmpty() -> "No signals: the process looks stable."
                else -> listOfNotNull(
                    beyond.takeIf { it.isNotEmpty() }?.let { "Outside the limits on day ${it.joinToString(", ")}." },
                    runs.takeIf { it.isNotEmpty() }?.let { "A run of 8 on one side ends on day ${it.joinToString(", ")}." },
                ).joinToString(" ")
            }
        }

        private fun distributions() {
            h2("Patterns and distributions")
            val hoursEdges = DoubleArray(25) { it.toDouble() }
            fun hours(isBm: Boolean, accident: Boolean) =
                a.trips.filter { it.isBm == isBm && it.accident == accident }.map { a.hourOf(it.at) + 0.5 }.toDoubleArray()
            val hourLabel = { v: Double -> if (v.toInt() % 6 == 0) v.toInt().toString() else "" }
            chartPair(110f,
                "Pee by hour of day" to { c, r ->
                    Charts.histogram(c, r, hoursEdges, listOf(Palette.PEE to hours(false, false), Palette.ACCIDENT to hours(false, true)),
                        "Hour", hourLabel, 6)
                },
                "Bowel movements by hour of day" to { c, r ->
                    Charts.histogram(c, r, hoursEdges, listOf(Palette.BM to hours(true, false), Palette.ACCIDENT to hours(true, true)),
                        "Hour", hourLabel, 6)
                },
                legend = listOf(Palette.PEE to "Pee on potty", Palette.BM to "BM on potty", Palette.ACCIDENT to "Accident"),
            )
            chartPair(110f,
                "Minutes between pees (same stretch, < 8 h)" to { c, r ->
                    Charts.histogram(c, r, DoubleArray(17) { it * 30.0 }, listOf(Palette.PEE to a.peeIntervalsMin), "Minutes", labelEvery = 4)
                },
                "Minutes from last meal or snack to BM" to { c, r ->
                    Charts.histogram(c, r, DoubleArray(13) { it * 30.0 }, listOf(Palette.BM to a.mealToBmMin), "Minutes", labelEvery = 2)
                },
            )
            note("Pee intervals: median ${num(Stats.median(a.peeIntervalsMin), 0)} min (n = ${a.peeIntervalsMin.size}). " +
                "Meal-to-BM: median ${num(Stats.median(a.mealToBmMin), 0)} min (n = ${a.mealToBmMin.size}); a cluster " +
                "15–60 minutes after eating is the gastrocolic reflex, a good time to sit on the potty.")
            val maxH = (a.bmSurvival.t.maxOrNull() ?: 24.0).coerceIn(24.0, 96.0)
            chart(130f, "Time to next bowel movement (Kaplan-Meier, shaded 95% band; dashed: median)") { c, r ->
                Charts.survival(c, r, a.bmSurvival, maxH, "Hours since the previous BM")
            }
        }

        private fun coefTable(fit: Stats.Fit, ratioName: String?) {
            val header = if (ratioName != null) listOf("Term", "Estimate", "SE", "z", "p", ratioName, "95% CI")
            else listOf("Term", "Estimate", "SE", "t", "p", "95% CI", "")
            val rows = fit.terms.map { t ->
                if (ratioName != null) listOf(t.name, num(t.coef, 3), num(t.se, 3), num(t.stat), pval(t.p),
                    if (t.name == "Intercept") "" else ratio(t.ratio), if (t.name == "Intercept") "" else "${ratio(t.ratioLow)} to ${ratio(t.ratioHigh)}")
                else listOf(t.name, num(t.coef, 3), num(t.se, 3), num(t.stat), pval(t.p), "${num(t.low)} to ${num(t.high)}", "")
            }
            table(header, rows, listOf(3.4f, 1.1f, 0.9f, 0.8f, 0.9f, 1.1f, 1.4f)) { i -> fit.terms[i].name != "Intercept" && signif(fit.terms[i].p) }
        }

        private fun models() {
            h2("Statistical models")
            note("Rows in red are statistically significant at the 5% level. With a month of data, treat models as " +
                "descriptive: estimates can move a lot as more data arrives.")

            h3("1. What makes a trip an accident? (logistic regression)")
            p("Each pee or BM this month is one row; the outcome is accident (1) or potty (0). An odds ratio below 1 " +
                "means lower accident risk as that predictor increases.")
            a.accidentModel.fit?.let { fit ->
                coefTable(fit, "Odds ratio")
                note("n = ${fit.n} trips. Log-likelihood ${num(fit.logLik)} (null ${num(fit.logLikNull)}); " +
                    "likelihood-ratio χ² = ${num(fit.lrChi2)} on ${fit.terms.size - 1} df, ${pEq(fit.lrP)}. " +
                    "McFadden R² = ${num(fit.pseudoR2)}. AIC = ${num(fit.aic, 1)}. In-sample AUC = ${num(fit.auc)}." +
                    if (!fit.converged) " (Did not fully converge.)" else "")
            } ?: note(a.accidentModel.reason ?: "")

            h3("2. Accidents per day (Poisson regression, rate per trip)")
            p("Daily accident counts with log(trips that day) as an offset, so coefficients are rate ratios per trip.")
            a.dailyAccidentModel.fit?.let { fit ->
                coefTable(fit, "Rate ratio")
                note("n = ${fit.n} days. Log-likelihood ${num(fit.logLik)} (null ${num(fit.logLikNull)}); LR χ² = ${num(fit.lrChi2)}, " +
                    "${pEq(fit.lrP)}. Pearson dispersion = ${num(fit.dispersion)}" +
                    (if (fit.dispersion > 1.5) " (over-dispersed: standard errors are likely too small)." else " (no sign of over-dispersion)."))
            } ?: note(a.dailyAccidentModel.reason ?: "")

            h3("3. How often does the child pee? (linear regression)")
            p("Pees per day (potty + accidents) against drinks logged, weekends and time.")
            a.peeCountModel.fit?.let { fit ->
                coefTable(fit, null)
                note("n = ${fit.n} days. R² = ${num(fit.r2)} (adjusted ${num(fit.adjR2)}); F = ${num(fit.fStat)}, " +
                    "${pEq(fit.fP)}; residual SD ${num(fit.sigma)} pees.")
            } ?: note(a.peeCountModel.reason ?: "")

            h3("4. Bowel-movement timing (discrete-time hazard model)")
            p("The same kind of model the server uses for alerts, refitted here on this month: a logistic regression on " +
                "every 5-minute interval, predicting whether a BM happens in it. Features are standardised, so each odds " +
                "ratio is per standard deviation. This is an in-sample fit for understanding, not the live alert model.")
            val hz = a.hazardModel
            hz.fit?.let { fit ->
                coefTable(fit, "OR per SD")
                note("${hz.bins} five-minute intervals, ${fit.terms.size - 1} features. LR χ² = ${num(fit.lrChi2)}, ${pEq(fit.lrP)}. " +
                    "P(BM within 60 min): AUC = ${num(hz.auc60)}, Brier score = ${num(hz.brier60, 3)}.")
                hz.calibration?.let { cal ->
                    chart(150f, "Calibration: predicted vs observed chance of a BM within 60 minutes (deciles)") { c, r ->
                        Charts.calibration(c, RectF(r.left, r.top, r.left + r.height() * 1.4f, r.bottom), cal)
                    }
                }
            } ?: note(hz.reason ?: "")
        }

        private fun methods() {
            h2("Methods and definitions")
            bullets(listOf(
                "Trip: a pee or bowel movement (BM), either on the potty or an accident. Success rate = potty trips ÷ all trips.",
                "Intervals: Wilson score 95% intervals for rates; two-proportion z-test for the month-on-month change.",
                "Control charts: p-chart with per-day limits p̄ ± 3√(p̄(1−p̄)/n); c-chart c̄ ± 3√c̄; XmR chart x̄ ± 2.66·MR̄. " +
                    "Signals: a point beyond the limits, or 8 consecutive points on one side of the centre line.",
                "Kaplan-Meier: each gap between BMs is an observed event; the open gap at the end of the period is censored. Greenwood 95% band.",
                "Regressions: maximum likelihood (Newton-Raphson) with a very small ridge penalty for stability; Wald z-tests and 95% " +
                    "intervals; likelihood-ratio test against the intercept-only model. Predictors that didn't vary are dropped.",
                "Clean-outs: from a \"clean-out started\" entry to \"clean-out ended\" (or 7 days later if never ended). Pees, BMs and " +
                    "accidents during one are left out of success rates, accident figures and histograms; days that overlap one are " +
                    "left out of per-day figures and control charts. Gaps between BMs and the hazard model also leave out the settling " +
                    "time after a clean-out, until the first BM (at most 72 h), as the server's alert model does.",
                "Everything was calculated on this phone from the shared log; nothing about this report was sent anywhere.",
            ))
        }

        private fun addFooters() {
            val n = pages.size
            pages.forEachIndexed { i, ops ->
                ops += { c ->
                    val p = Charts.paint(Palette.MUTED, size = 6.5f)
                    c.drawText("Potty Trainer · $monthName", MARGIN, HEIGHT - 24f, p)
                    val s = "Page ${i + 1} of $n"
                    c.drawText(s, WIDTH - MARGIN - p.measureText(s), HEIGHT - 24f, p)
                }
            }
        }
    }
}
