package app.pottytrainer

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate
import java.time.ZoneId
import java.time.ZonedDateTime

class LogStatsTest {
    private val zone = ZoneId.of("America/New_York")
    private fun at(day: Int, hour: Int) = ZonedDateTime.of(2026, 12, day, hour, 0, 0, 0, zone).toInstant().toEpochMilli()
    private fun e(id: String, type: EventType, t: Long) = LoggedEvent(id, type, t, synced = true)

    @Test
    fun countsPottyTripsAndAccidents() {
        val c = LogStats.counts(
            listOf(
                e("1", EventType.URINATION, 0), e("2", EventType.URINATION, 0),
                e("3", EventType.BOWEL_MOVEMENT, 0), e("4", EventType.ACCIDENT_URINE, 0),
                e("5", EventType.ACCIDENT_BM, 0), e("6", EventType.MEAL_LARGE, 0),
            ),
        )
        assertEquals(DayCounts(pee = 2, bm = 1, accidents = 2), c)
    }

    @Test
    fun poopAccidentsCountAsBowelMovementsForTheForecast() {
        assertTrue(EventType.ACCIDENT_BM.isBowelMovement)
        assertFalse(EventType.ACCIDENT_URINE.isBowelMovement)
        assertTrue(LogFilter.BM.matches(EventType.ACCIDENT_BM))
        assertTrue(LogFilter.PEE.matches(EventType.ACCIDENT_URINE))
        assertFalse(LogFilter.ACCIDENTS.matches(EventType.URINATION))
    }

    @Test
    fun groupsByLocalDayNewestFirst() {
        // 23:00 and 01:00 local fall on different days even though they're 2 h apart.
        val events = listOf(
            e("a", EventType.URINATION, at(20, 23)),
            e("b", EventType.URINATION, at(21, 1)),
            e("c", EventType.SNACK, at(21, 9)),
        )
        val groups = LogStats.byDay(events, zone)
        assertEquals(listOf(LocalDate.of(2026, 12, 21), LocalDate.of(2026, 12, 20)), groups.map { it.first })
        assertEquals(listOf("c", "b"), groups[0].second.map { it.id })
    }

    @Test
    fun futureTimesAreRejected() {
        val now = 1_000_000_000L
        assertTrue(LogStats.isAllowedTime(now - 86_400_000L * 400, now))
        assertTrue(LogStats.isAllowedTime(now + 60_000L, now))
        assertFalse(LogStats.isAllowedTime(now + 3_600_000L, now))
    }

    @Test
    fun editOverridesTheServerCopyUntilSent() {
        val server = listOf(e("x", EventType.BOWEL_MOVEMENT, 100), e("y", EventType.SNACK, 200))
        val ops = listOf(PendingOp(PendingOp.Kind.PUT, "x", EventType.ACCIDENT_BM, 50))
        val merged = EventLog.merge(server, ops)
        assertEquals(listOf("x", "y"), merged.map { it.id })
        assertEquals(EventType.ACCIDENT_BM, merged[0].type)
        assertEquals(50L, merged[0].occurredAt)
        assertFalse(merged[0].synced)
    }
}
