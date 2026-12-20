package app.pottytrainer

import org.junit.Assert.assertEquals
import org.junit.Test
import java.time.ZoneId
import java.time.ZonedDateTime

class ChartTicksTest {
    private val zone = ZoneId.of("America/New_York")
    private fun at(y: Int, mo: Int, d: Int, h: Int, mi: Int = 0) =
        ZonedDateTime.of(y, mo, d, h, mi, 0, 0, zone).toInstant().toEpochMilli()
    private fun hours(ticks: List<Long>) = ticks.map { java.time.Instant.ofEpochMilli(it).atZone(zone).hour }

    @Test fun threeHourTicksLandOnRoundTimes() {
        val now = at(2026, 12, 20, 7, 40)
        val ticks = ChartTicks.hourTicks(now, now + 24 * 3_600_000L, zone, 3)
        assertEquals(listOf(9, 12, 15, 18, 21, 0, 3, 6), hours(ticks))
    }

    @Test fun hourlyTicksSkipTheCurrentHour() {
        val now = at(2026, 12, 20, 8, 0)
        val ticks = ChartTicks.hourTicks(now, now + 3 * 3_600_000L, zone, 1)
        assertEquals(listOf(9, 10, 11), hours(ticks))
    }

    @Test fun dstSpringForwardKeepsWallClockTicks() {
        // 2027-03-14: 02:00 doesn't exist in New York.
        val now = at(2027, 3, 13, 22, 30)
        val ticks = ChartTicks.hourTicks(now, now + 24 * 3_600_000L, zone, 6)
        assertEquals(listOf(0, 6, 12, 18), hours(ticks))
    }

    @Test fun stepAdaptsToWidth() {
        assertEquals(1, ChartTicks.chooseStep(plotWidth = 2000f, labelWidth = 40f))
        assertEquals(3, ChartTicks.chooseStep(plotWidth = 700f, labelWidth = 40f))
        assertEquals(6, ChartTicks.chooseStep(plotWidth = 320f, labelWidth = 40f))
        assertEquals(12, ChartTicks.chooseStep(plotWidth = 50f, labelWidth = 40f))
    }
}
