package app.pottytrainer.report

import app.pottytrainer.Cleanout
import app.pottytrainer.EventType
import app.pottytrainer.LoggedEvent
import java.time.DayOfWeek
import java.time.Instant
import java.time.YearMonth
import java.time.ZoneId
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.ln
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin

/** One trip: pee or bowel movement, on the potty or an accident. */
data class Elimination(val at: Long, val isBm: Boolean, val accident: Boolean)

data class PeriodSummary(
    val daysWithData: Int,
    val pottyPee: Int,
    val accidentPee: Int,
    val pottyBm: Int,
    val accidentBm: Int,
    val meals: Int,
    val drinks: Int,
    val accidentFreeDays: Int,
    val longestAccidentFreeStreak: Int,
    /** Pees and BMs per day with entries, over days not touched by a clean-out. */
    val peePerDay: Double = Double.NaN,
    val bmPerDay: Double = Double.NaN,
    val laxatives: Int = 0,
    /** Days that overlap a clean-out (left out of per-day figures). */
    val cleanoutDays: Int = 0,
) {
    val pee get() = pottyPee + accidentPee
    val bm get() = pottyBm + accidentBm
    val potty get() = pottyPee + pottyBm
    val accidents get() = accidentPee + accidentBm
    val trips get() = pee + bm
}

data class DayRow(
    val day: Int,
    val hasData: Boolean,
    val pottyPee: Int,
    val pottyBm: Int,
    val accidentPee: Int,
    val accidentBm: Int,
    val meals: Int,
    val drinks: Int,
    val weekend: Boolean,
    /** The day overlaps a constipation clean-out; it's left out of per-day figures. */
    val cleanout: Boolean = false,
    val laxatives: Int = 0,
) {
    val trips get() = pottyPee + pottyBm + accidentPee + accidentBm
    val accidents get() = accidentPee + accidentBm
}

/** One constipation clean-out that touches the month, with what happened during it. */
data class CleanoutSummary(
    val window: Cleanout.Window,
    val ongoing: Boolean,
    val laxatives: Int,
    val bms: Int,
    val bmAccidents: Int,
    val pees: Int,
    val peeAccidents: Int,
    /** Hours from the end to the first bowel movement afterwards, or null if none (yet) within 72 h. */
    val firstBmAfterHours: Double?,
)

/** A model section: the fit, or why there isn't one. */
data class ModelResult(val fit: Stats.Fit?, val reason: String? = null)

data class Calibration(val predicted: DoubleArray, val observed: DoubleArray, val counts: IntArray)

data class HazardResult(
    val fit: Stats.Fit?,
    val reason: String?,
    val auc60: Double = Double.NaN,
    val brier60: Double = Double.NaN,
    val calibration: Calibration? = null,
    val bins: Int = 0,
)

/**
 * Everything in the monthly report, computed on the phone from the shared
 * log. Pure (no Android), so it's unit-tested.
 */
class MonthlyAnalysis(
    allEvents: List<LoggedEvent>,
    val month: YearMonth,
    val zone: ZoneId,
    now: Long = System.currentTimeMillis(),
) {
    val start: Long = month.atDay(1).atStartOfDay(zone).toInstant().toEpochMilli()
    val end: Long = month.plusMonths(1).atDay(1).atStartOfDay(zone).toInstant().toEpochMilli()
    private val prevStart: Long = month.minusMonths(1).atDay(1).atStartOfDay(zone).toInstant().toEpochMilli()

    /** Last day covered: the whole month, or up to today for the current month. */
    val lastDay: Int = if (now in start until end) localDay(now) else month.lengthOfMonth()

    private val events = allEvents.sortedBy { it.occurredAt }
    val inMonth = events.filter { it.occurredAt in start until end }

    // ------------------------------------------------------------ clean-outs

    /** Every clean-out in the fetched log (it starts up to a week before last month). */
    private val windows: List<Cleanout.Window> = Cleanout.windows(events)

    /** During a clean-out itself: left out of success rates and accident figures. */
    private fun inCleanout(t: Long) = windows.any { it.covers(t) }

    /** Whether a stretch overlaps a clean-out itself. */
    private fun spansCleanout(a: Long, b: Long) = windows.any { b >= it.start && a <= it.end }

    /** Whether a stretch overlaps a clean-out or its settling period: left out of BM-timing figures. */
    private fun spansSettling(a: Long, b: Long) = windows.any { it.overlaps(a, b) }

    /** Clean-outs (or their settling periods) that touch this month, oldest first. */
    val cleanouts: List<CleanoutSummary> = windows.filter { it.start < end && it.resume > start }.map { w ->
        val during = events.filter { w.covers(it.occurredAt) }
        val firstBm = events.firstOrNull { it.type.isBowelMovement && it.occurredAt > w.end }?.occurredAt
        CleanoutSummary(
            window = w,
            ongoing = !w.ended && now < w.end,
            laxatives = during.count { it.type == EventType.LAXATIVE },
            bms = during.count { it.type.isBowelMovement },
            bmAccidents = during.count { it.type == EventType.ACCIDENT_BM },
            pees = during.count { it.type == EventType.URINATION || it.type == EventType.ACCIDENT_URINE },
            peeAccidents = during.count { it.type == EventType.ACCIDENT_URINE },
            firstBmAfterHours = firstBm?.takeIf { it - w.end <= Cleanout.SETTLE_MAX_MS }?.let { (it - w.end) / 3.6e6 },
        )
    }

    val trips: List<Elimination> = eliminations(inMonth).filter { !inCleanout(it.at) }

    val days: List<DayRow> = dayRows(month, inMonth, lastDay)

    val summary: PeriodSummary = summarize(days)
    val previous: PeriodSummary = month.minusMonths(1).let { ym ->
        summarize(dayRows(ym, events.filter { it.occurredAt in prevStart until start }, ym.lengthOfMonth()))
    }

    /** Overall success (on the potty / all trips): this month vs last month. */
    val successChange: Stats.Diff =
        Stats.twoProportions(summary.potty, summary.trips, previous.potty, previous.trips)

    // ------------------------------------------------------------ control charts

    private val tripDays = days.filter { it.trips > 0 && !it.cleanout }
    val pChartDays: List<Int> = tripDays.map { it.day }
    val pChart: Stats.ControlChart =
        Stats.pChart(tripDays.map { it.accidents }.toIntArray(), tripDays.map { it.trips }.toIntArray())

    private val dataDays = days.filter { it.hasData && !it.cleanout }
    val cChartDays: List<Int> = dataDays.map { it.day }
    val cChart: Stats.ControlChart = Stats.cChart(dataDays.map { it.accidents }.toIntArray())

    /**
     * Hours between consecutive bowel movements (any BM, accident or not) ending in this month,
     * leaving out gaps that touch a clean-out or the settling period after it.
     */
    val bmIntervals: List<Pair<Long, Double>> = run {
        val bms = events.filter { it.type.isBowelMovement && it.occurredAt < end }.map { it.occurredAt }
        bms.zipWithNext().filter { (a, b) -> b >= start && !spansSettling(a, b) }.map { (a, b) -> b to (b - a) / 3.6e6 }
    }
    val bmChart: Stats.ControlChart = Stats.xmrChart(bmIntervals.map { it.second }.toDoubleArray())

    // ------------------------------------------------------------ distributions

    fun hourOf(at: Long): Int = Instant.ofEpochMilli(at).atZone(zone).hour

    /** Minutes between consecutive pees (potty or accident) on the same waking stretch (< 8 h). */
    val peeIntervalsMin: DoubleArray = trips.filter { !it.isBm }.zipWithNext()
        .filter { (a, b) -> !spansCleanout(a.at, b.at) }
        .map { (a, b) -> (b.at - a.at) / 60_000.0 }.filter { it < 8 * 60 }.toDoubleArray()

    /** For each BM, minutes since the most recent meal or snack (within 6 h). */
    val mealToBmMin: DoubleArray = run {
        val meals = events.filter { it.type in FOOD }.map { it.occurredAt }
        trips.filter { it.isBm }.mapNotNull { bm ->
            val last = meals.lastOrNull { it < bm.at } ?: return@mapNotNull null
            ((bm.at - last) / 60_000.0).takeIf { it <= 360 }
        }.toDoubleArray()
    }

    /** Time-to-next-BM survival: every gap is an observed event; the open gap at month end is censored. */
    val bmSurvival: Stats.Survival = run {
        val gaps = bmIntervals.map { it.second }.toMutableList()
        val observed = MutableList(gaps.size) { true }
        val lastBm = events.lastOrNull { it.type.isBowelMovement && it.occurredAt < end }?.occurredAt
        val censorAt = min(end, now)
        if (lastBm != null && lastBm >= start && censorAt > lastBm && !spansSettling(lastBm, censorAt)) {
            gaps += (censorAt - lastBm) / 3.6e6
            observed += false
        }
        Stats.kaplanMeier(gaps.toDoubleArray(), observed.toBooleanArray())
    }

    /** Success rate by weekday (Monday first): (potty, total). */
    val byWeekday: List<Pair<Int, Int>> = DayOfWeek.values().map { dow ->
        val ts = trips.filter { Instant.ofEpochMilli(it.at).atZone(zone).dayOfWeek == dow }
        ts.count { !it.accident } to ts.size
    }

    // ------------------------------------------------------------ models

    /** Logistic regression: what makes a trip an accident rather than a potty success? */
    val accidentModel: ModelResult = run {
        val prior = events.filter { it.occurredAt < end }
        val all = eliminations(prior).filter { !inCleanout(it.at) }
        val drinks = prior.filter { it.type == EventType.DRINK }.map { it.occurredAt }
        val rows = mutableListOf<DoubleArray>()
        val y = mutableListOf<Double>()
        for ((i, t) in all.withIndex()) {
            if (t.at < start) continue
            val prev = all.getOrNull(i - 1) ?: continue
            if (spansCleanout(prev.at, t.at)) continue
            val hoursSince = min((t.at - prev.at) / 3.6e6, 12.0)
            val weeks = (t.at - start) / (7 * 864e5)
            val recentDrinks = drinks.count { it in (t.at - 2 * 3_600_000)..<t.at }.toDouble()
            val angle = 2 * Math.PI * localHours(t.at) / 24
            rows += doubleArrayOf(if (t.isBm) 1.0 else 0.0, weeks, hoursSince, recentDrinks, sin(angle), cos(angle))
            y += if (t.accident) 1.0 else 0.0
        }
        val names = listOf("Bowel movement (vs pee)", "Weeks into month", "Hours since last trip",
            "Drinks in previous 2 h", "Time of day (sin)", "Time of day (cos)")
        val accidents = y.count { it > 0 }
        when {
            y.size < 20 -> ModelResult(null, "Needs at least 20 logged trips this month (has ${y.size}).")
            accidents < 3 || y.size - accidents < 3 ->
                ModelResult(null, "Needs at least 3 accidents and 3 potty successes this month.")
            else -> fitDroppingConstant(names, rows, y.toDoubleArray()) { n, x, yy ->
                Stats.glm(n, x, yy, Stats.Family.LOGISTIC)
            }
        }
    }

    /** Poisson regression: accidents per day, as a rate per trip (offset), over time and weekends. */
    val dailyAccidentModel: ModelResult = run {
        val d = tripDays
        when {
            d.size < 10 -> ModelResult(null, "Needs at least 10 days with logged trips (has ${d.size}).")
            d.sumOf { it.accidents } < 3 -> ModelResult(null, "Needs at least 3 accidents this month.")
            else -> fitDroppingConstant(
                listOf("Weeks into month", "Weekend"),
                d.map { doubleArrayOf((it.day - 1) / 7.0, if (it.weekend) 1.0 else 0.0) },
                d.map { it.accidents.toDouble() }.toDoubleArray(),
            ) { n, x, yy -> Stats.glm(n, x, yy, Stats.Family.POISSON, offset = d.map { ln(it.trips.toDouble()) }.toDoubleArray()) }
        }
    }

    /** Linear regression: how many times a day does the child pee, given drinks, weekends and time? */
    val peeCountModel: ModelResult = run {
        val d = dataDays
        if (d.size < 10) ModelResult(null, "Needs at least 10 days with entries (has ${d.size}).")
        else fitDroppingConstant(
            listOf("Drinks logged that day", "Weekend", "Weeks into month"),
            d.map { doubleArrayOf(it.drinks.toDouble(), if (it.weekend) 1.0 else 0.0, (it.day - 1) / 7.0) },
            d.map { (it.pottyPee + it.accidentPee).toDouble() }.toDoubleArray(),
        ) { n, x, yy -> Stats.ols(n, x, yy) }
    }

    /**
     * Discrete-time hazard model of bowel-movement timing on this month's data:
     * logistic regression on 5-minute bins (as on the server), reported per SD
     * of each feature, with in-sample discrimination and calibration of
     * P(BM within 60 minutes).
     */
    val hazardModel: HazardResult = run { fitHazard(now) }

    private fun fitHazard(now: Long): HazardResult {
        val bms = events.filter { it.type.isBowelMovement }.map { it.occurredAt }
        val monthBms = bms.count { it in start until end && windows.none { w -> w.excludes(it) } }
        if (monthBms < 8) return HazardResult(null, "Needs at least 8 bowel movements this month (has $monthBms).")
        val food = events.filter { it.type in FOOD }.map { it.occurredAt to FOOD_WEIGHT.getValue(it.type) }
        val drinks = events.filter { it.type == EventType.DRINK }.map { it.occurredAt to 1.0 }
        val stop = min(end, min(now, (events.lastOrNull()?.occurredAt ?: end) + BIN))
        val times = generateSequence(start) { it + BIN }.takeWhile { it < stop }.toList()
        val names = listOf("Hours since last BM (log)", "Days since last BM", "Food, ~30 min ago (peak)",
            "Food load, 3 h", "Drink load, 1 h", "Time of day (sin)", "Time of day (cos)")
        val raw = mutableListOf<DoubleArray>()
        val y = mutableListOf<Double>()
        val kept = mutableListOf<Int>()
        var bi = 0
        for ((idx, t) in times.withIndex()) {
            while (bi < bms.size && bms[bi] < t) bi++
            // As on the server: no rows from a clean-out or before the first BM after it.
            if (windows.any { t + BIN > it.start && t < it.resume }) continue
            val last = bms.getOrNull(bi - 1) ?: continue
            val hours = (t - last) / 3.6e6
            if (hours > 48) continue
            val angle = 2 * Math.PI * localHours(t) / 24
            raw += doubleArrayOf(
                ln(1 + hours), hours / 24,
                load(food, t, 0.5, peaked = true), load(food, t, 3.0), load(drinks, t, 1.0),
                sin(angle), cos(angle),
            )
            y += if (bi < bms.size && bms[bi] < t + BIN) 1.0 else 0.0
            kept += idx
        }
        if (y.sum() < 5) return HazardResult(null, "Not enough bowel movements with known history.")
        // Standardise so coefficients are per SD (odds ratios comparable across features).
        val d = names.size
        val mean = DoubleArray(d) { j -> raw.sumOf { it[j] } / raw.size }
        val sd = DoubleArray(d) { j -> kotlin.math.sqrt(raw.sumOf { (it[j] - mean[j]) * (it[j] - mean[j]) } / raw.size).let { if (it < 1e-9) 1.0 else it } }
        val z = raw.map { r -> DoubleArray(d) { j -> (r[j] - mean[j]) / sd[j] } }
        val fit = Stats.glm(names, z, y.toDoubleArray(), Stats.Family.LOGISTIC, ridge = 0.01)

        // P(BM within the next 60 min) from consecutive bins; compare with what happened.
        val h = z.map { r ->
            var e = fit.terms[0].coef
            for (j in 0 until d) e += fit.terms[j + 1].coef * r[j]
            1 / (1 + exp(-e))
        }
        val pred = mutableListOf<Double>()
        val obs = mutableListOf<Boolean>()
        for (i in h.indices) {
            if (i + 12 > h.size || kept[i + 11] - kept[i] != 11) continue // need 12 consecutive bins
            var surv = 1.0
            var hit = false
            for (k in 0 until 12) {
                surv *= 1 - h[i + k]
                if (y[i + k] > 0) hit = true
                if (y[i + k] > 0) break
            }
            pred += 1 - surv
            obs += hit
        }
        val p = pred.toDoubleArray()
        val brier = pred.indices.sumOf { (p[it] - if (obs[it]) 1.0 else 0.0).let { e -> e * e } } / max(pred.size, 1)
        val order = p.indices.sortedBy { p[it] }
        val groups = 10
        val cal = if (order.size >= groups * 5) {
            val chunks = order.chunked((order.size + groups - 1) / groups)
            Calibration(
                DoubleArray(chunks.size) { c -> chunks[c].sumOf { p[it] } / chunks[c].size },
                DoubleArray(chunks.size) { c -> chunks[c].count { obs[it] }.toDouble() / chunks[c].size },
                IntArray(chunks.size) { chunks[it].size },
            )
        } else null
        return HazardResult(fit, null, Stats.auc(p, obs), brier, cal, y.size)
    }

    // ------------------------------------------------------------ helpers

    private fun localDay(at: Long) = Instant.ofEpochMilli(at).atZone(zone).dayOfMonth

    private fun localHours(at: Long): Double = Instant.ofEpochMilli(at).atZone(zone).let { it.hour + it.minute / 60.0 }

    /** Day rows for [ym]; events during a clean-out aren't counted, and days touching one are flagged. */
    private fun dayRows(ym: YearMonth, monthEvents: List<LoggedEvent>, lastDay: Int): List<DayRow> = (1..lastDay).map { d ->
        val date = ym.atDay(d)
        val dayStart = date.atStartOfDay(zone).toInstant().toEpochMilli()
        val dayEnd = date.plusDays(1).atStartOfDay(zone).toInstant().toEpochMilli()
        val all = monthEvents.filter { it.occurredAt in dayStart until dayEnd }
        val de = all.filter { !inCleanout(it.occurredAt) }
        DayRow(
            day = d,
            hasData = all.isNotEmpty(),
            pottyPee = de.count { it.type == EventType.URINATION },
            pottyBm = de.count { it.type == EventType.BOWEL_MOVEMENT },
            accidentPee = de.count { it.type == EventType.ACCIDENT_URINE },
            accidentBm = de.count { it.type == EventType.ACCIDENT_BM },
            meals = all.count { it.type in FOOD },
            drinks = all.count { it.type == EventType.DRINK },
            weekend = date.dayOfWeek == DayOfWeek.SATURDAY || date.dayOfWeek == DayOfWeek.SUNDAY,
            cleanout = windows.any { it.start < dayEnd && it.end >= dayStart },
            laxatives = all.count { it.type == EventType.LAXATIVE },
        )
    }

    private fun summarize(rows: List<DayRow>): PeriodSummary {
        val withData = rows.filter { it.hasData && !it.cleanout }
        return PeriodSummary(
            daysWithData = withData.size,
            pottyPee = rows.sumOf { it.pottyPee },
            accidentPee = rows.sumOf { it.accidentPee },
            pottyBm = rows.sumOf { it.pottyBm },
            accidentBm = rows.sumOf { it.accidentBm },
            meals = rows.sumOf { it.meals },
            drinks = rows.sumOf { it.drinks },
            accidentFreeDays = withData.count { it.accidents == 0 },
            // Clean-out days neither break nor extend a streak.
            longestAccidentFreeStreak = Stats.longestRun(rows.filter { !it.cleanout }.map { it.hasData && it.accidents == 0 }),
            peePerDay = if (withData.isEmpty()) Double.NaN else withData.sumOf { it.pottyPee + it.accidentPee }.toDouble() / withData.size,
            bmPerDay = if (withData.isEmpty()) Double.NaN else withData.sumOf { it.pottyBm + it.accidentBm }.toDouble() / withData.size,
            laxatives = rows.sumOf { it.laxatives },
            cleanoutDays = rows.count { it.cleanout },
        )
    }

    /** Drops predictors that don't vary (e.g. no BMs logged), which would make the model unidentifiable. */
    private fun fitDroppingConstant(
        names: List<String>, rows: List<DoubleArray>, y: DoubleArray,
        fit: (List<String>, List<DoubleArray>, DoubleArray) -> Stats.Fit,
    ): ModelResult {
        val keep = names.indices.filter { j -> rows.map { it[j] }.distinct().size > 1 }
        if (keep.isEmpty()) return ModelResult(null, "Nothing varied enough to model this month.")
        return ModelResult(fit(keep.map { names[it] }, rows.map { r -> DoubleArray(keep.size) { r[keep[it]] } }, y))
    }

    companion object {
        const val BIN = 5 * 60_000L
        val FOOD = setOf(EventType.MEAL_SMALL, EventType.MEAL_MEDIUM, EventType.MEAL_LARGE, EventType.SNACK)
        private val FOOD_WEIGHT = mapOf(
            EventType.SNACK to 0.5, EventType.MEAL_SMALL to 1.0, EventType.MEAL_MEDIUM to 2.0, EventType.MEAL_LARGE to 3.0,
        )

        fun eliminations(events: List<LoggedEvent>): List<Elimination> = events.mapNotNull {
            when (it.type) {
                EventType.URINATION -> Elimination(it.occurredAt, isBm = false, accident = false)
                EventType.ACCIDENT_URINE -> Elimination(it.occurredAt, isBm = false, accident = true)
                EventType.BOWEL_MOVEMENT -> Elimination(it.occurredAt, isBm = true, accident = false)
                EventType.ACCIDENT_BM -> Elimination(it.occurredAt, isBm = true, accident = true)
                else -> null
            }
        }.sortedBy { it.at }

        /** Sum of weight × kernel over events in the previous 48 h (kernel as in the server model). */
        fun load(events: List<Pair<Long, Double>>, t: Long, tauHours: Double, peaked: Boolean = false): Double {
            var s = 0.0
            val tau = tauHours * 3.6e6
            for ((te, w) in events) {
                if (te >= t || t - te > 48 * 3_600_000L) continue
                val x = (t - te) / tau
                s += w * if (peaked) x * exp(1 - x) else exp(-x)
            }
            return s
        }
    }
}
