package app.pottytrainer.report

import app.pottytrainer.EventType
import app.pottytrainer.LoggedEvent
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.YearMonth
import java.time.ZoneId
import kotlin.random.Random

class MonthlyAnalysisTest {
    private val zone = ZoneId.of("America/New_York")
    private val month = YearMonth.of(2026, 11)

    /**
     * A synthetic child who is learning: the chance that a pee is an accident
     * falls from ~50% to ~5% over two months; BMs follow big meals by ~30 min.
     */

    private fun simulate(seed: Int = 1): List<LoggedEvent> {
        val rng = Random(seed)
        val out = mutableListOf<LoggedEvent>()
        var id = 0
        fun add(type: EventType, at: Long) { out += LoggedEvent("e${id++}", type, at, true) }
        val first = month.minusMonths(1).atDay(1)
        for (d in 0 until 61) {
            val day = first.plusDays(d.toLong()).atStartOfDay(zone).toInstant().toEpochMilli()
            fun at(h: Double) = day + (h * 3_600_000).toLong() + rng.nextLong(-600_000, 600_000)
            val progress = d / 60.0
            for ((h, t) in listOf(7.5 to EventType.MEAL_MEDIUM, 12.0 to EventType.MEAL_LARGE, 17.5 to EventType.MEAL_LARGE,
                10.0 to EventType.SNACK, 15.0 to EventType.SNACK)) add(t, at(h))
            for (h in listOf(8.0, 12.2, 17.7)) add(EventType.DRINK, at(h))
            var h = 7.0
            while (h < 20) {
                val accident = rng.nextDouble() < 0.5 - 0.45 * progress
                add(if (accident) EventType.ACCIDENT_URINE else EventType.URINATION, at(h))
                h += 1.5 + rng.nextDouble()
            }
            val bmHour = if (rng.nextBoolean()) 12.5 else 18.0
            add(if (rng.nextDouble() < 0.4 - 0.35 * progress) EventType.ACCIDENT_BM else EventType.BOWEL_MOVEMENT, at(bmHour))
        }
        return out
    }

    @Test
    fun summarisesTheMonthAndComparesWithTheLast() {
        val a = MonthlyAnalysis(simulate(), month, zone, now = month.plusMonths(2).atDay(1).atStartOfDay(zone).toInstant().toEpochMilli())
        assertEquals(30, a.days.size)
        assertEquals(30, a.summary.daysWithData)
        assertEquals(30, a.summary.bm)
        assertTrue(a.summary.pee in 150..300)
        // The child improved: success is higher than last month, and significantly so.
        assertTrue(a.successChange.diff > 0.1)
        assertTrue(a.successChange.p < 0.01)
        assertEquals(a.pChartDays.size, a.pChart.values.size)
        assertTrue(a.bmIntervals.all { it.second > 0 })
        assertTrue(!a.bmSurvival.median.isNaN())
    }

    @Test
    fun modelsFindTheLearningTrendAndTheMealEffect() {
        val a = MonthlyAnalysis(simulate(), month, zone, now = month.plusMonths(2).atDay(1).atStartOfDay(zone).toInstant().toEpochMilli())
        val logit = assertNotNull(a.accidentModel.fit).let { a.accidentModel.fit!! }
        val weeks = logit.term("Weeks into month")
        assertTrue("odds of an accident should fall each week", weeks.ratio < 1)
        assertNotNull(a.dailyAccidentModel.fit)
        assertNotNull(a.peeCountModel.fit)
        val hz = a.hazardModel
        assertNotNull(hz.fit)
        assertTrue("BM timing should be predictable from meals", hz.auc60 > 0.75)
        assertNotNull(hz.calibration)
    }

    @Test
    fun explainsWhenThereIsTooLittleData() {
        val few = simulate().filter { it.occurredAt >= month.atDay(28).atStartOfDay(zone).toInstant().toEpochMilli() }
        val a = MonthlyAnalysis(few, month, zone, now = month.plusMonths(1).atDay(1).atStartOfDay(zone).toInstant().toEpochMilli())
        assertNull(a.dailyAccidentModel.fit)
        assertNotNull(a.dailyAccidentModel.reason)
        assertNull(a.hazardModel.fit)
    }

    /**
     * Adds a clean-out on Nov 10-12: laxatives, a BM (many of them accidents)
     * every ~75 min while awake, then no BM until Nov 14.
     */
    private fun withCleanout(events: List<LoggedEvent>): List<LoggedEvent> {
        val start = month.atDay(10).atTime(8, 0).atZone(zone).toInstant().toEpochMilli()
        val end = month.atDay(12).atTime(18, 0).atZone(zone).toInstant().toEpochMilli()
        val quietUntil = month.atDay(14).atStartOfDay(zone).toInstant().toEpochMilli()
        val out = events.filterNot { it.type.isBowelMovement && it.occurredAt in start until quietUntil }.toMutableList()
        var id = 0
        fun add(type: EventType, at: Long) { out += LoggedEvent("c${id++}", type, at, true) }
        add(EventType.CLEANOUT_START, start)
        add(EventType.CLEANOUT_END, end)
        for (d in 10..12) {
            for (hr in listOf(8, 18)) add(EventType.LAXATIVE, month.atDay(d).atTime(hr, 0).atZone(zone).toInstant().toEpochMilli())
            var t = month.atDay(d).atTime(9, 0).atZone(zone).toInstant().toEpochMilli()
            val stop = minOf(month.atDay(d).atTime(20, 0).atZone(zone).toInstant().toEpochMilli(), end)
            while (t < stop) {
                add(if (id % 2 == 0) EventType.ACCIDENT_BM else EventType.BOWEL_MOVEMENT, t)
                t += 75 * 60_000L
            }
        }
        return out.sortedBy { it.occurredAt }
    }

    @Test
    fun cleanoutIsReportedButLeftOutOfTheFigures() {
        val later = month.plusMonths(2).atDay(1).atStartOfDay(zone).toInstant().toEpochMilli()
        val base = simulate()
        val plain = MonthlyAnalysis(base, month, zone, later)
        val a = MonthlyAnalysis(withCleanout(base), month, zone, later)

        val c = a.cleanouts.single()
        assertTrue(c.window.ended)
        assertEquals(6, c.laxatives)
        assertTrue(c.bms > 20 && c.bmAccidents > 10)
        assertTrue(c.firstBmAfterHours!! in 24.0..72.0)
        assertEquals(listOf(10, 11, 12), a.days.filter { it.cleanout }.map { it.day })
        assertEquals(3, a.summary.cleanoutDays)
        assertEquals(6, a.summary.laxatives)

        // The many laxative-driven accidents don't drag the success rate down.
        val rate = a.summary.potty.toDouble() / a.summary.trips
        val plainRate = plain.summary.potty.toDouble() / plain.summary.trips
        assertEquals(plainRate, rate, 0.03)
        assertTrue(a.trips.none { c.window.covers(it.at) })
        assertEquals(27, a.pChartDays.size)

        // No BM gap touches the clean-out or the empty-bowel stretch after it.
        assertTrue(a.bmIntervals.all { it.second < 40 })
        assertTrue(a.bmIntervals.size < plain.bmIntervals.size)
        assertNotNull(a.hazardModel.fit)
        assertTrue(a.hazardModel.auc60 > 0.75)
        assertTrue(a.hazardModel.bins < plain.hazardModel.bins)
    }

    @Test
    fun currentMonthStopsAtToday() {
        val now = month.atDay(10).atTime(12, 0).atZone(zone).toInstant().toEpochMilli()
        val a = MonthlyAnalysis(simulate().filter { it.occurredAt < now }, month, zone, now)
        assertEquals(10, a.days.size)
    }
}
