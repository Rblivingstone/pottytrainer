package app.pottytrainer

import java.time.Instant
import java.time.ZoneId
import java.time.temporal.ChronoUnit

/** Pure helpers for the forecast chart's time axis (unit-tested). */
object ChartTicks {
    /** Candidate tick spacings, in hours. All divide 24, so ticks land on "round" clock times. */
    val STEPS = listOf(1, 2, 3, 4, 6, 12)

    /**
     * Smallest step whose labels fit: each label gets [labelWidth] plus half
     * as much again as breathing room, across [plotWidth] covering [spanHours].
     */
    fun chooseStep(plotWidth: Float, labelWidth: Float, spanHours: Int = 24): Int =
        STEPS.firstOrNull { step -> (spanHours / step) * labelWidth * 1.5f <= plotWidth } ?: STEPS.last()

    /**
     * On-the-hour local times in (start, end] whose hour is a multiple of
     * [stepHours] (e.g. 9:00, 12:00, 15:00 for 3), handling DST changes.
     */
    fun hourTicks(start: Long, end: Long, zone: ZoneId, stepHours: Int): List<Long> {
        val out = mutableListOf<Long>()
        var t = Instant.ofEpochMilli(start).atZone(zone).truncatedTo(ChronoUnit.HOURS).plusHours(1)
        while (t.toInstant().toEpochMilli() <= end) {
            if (t.hour % stepHours == 0) out += t.toInstant().toEpochMilli()
            t = t.plusHours(1)
        }
        return out
    }
}
