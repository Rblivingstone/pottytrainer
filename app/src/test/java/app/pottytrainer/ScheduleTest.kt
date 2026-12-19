package app.pottytrainer

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.time.DayOfWeek.MONDAY
import java.time.DayOfWeek.SATURDAY
import java.time.DayOfWeek.WEDNESDAY
import java.time.ZoneId
import java.time.ZonedDateTime

class ScheduleTest {
    private val zone = ZoneId.of("America/New_York")
    // 2026-12-16 is a Wednesday.
    private fun at(day: Int, h: Int, m: Int, month: Int = 12) = ZonedDateTime.of(2026, month, day, h, m, 0, 0, zone)

    @Test fun laterTodayWins() {
        val r = listOf(Reminder(1, 10, 0, Reminder.ALL_DAYS), Reminder(2, 14, 0, Reminder.ALL_DAYS))
        assertEquals(at(16, 14, 0), Schedule.nextTrigger(r, at(16, 10, 0)))
    }

    @Test fun exactlyNowIsNotRepeated() {
        val r = listOf(Reminder(1, 10, 0, Reminder.ALL_DAYS))
        assertEquals(at(17, 10, 0), Schedule.nextTrigger(r, at(16, 10, 0)))
    }

    @Test fun respectsWeekdays() {
        val r = listOf(Reminder(1, 9, 0, setOf(SATURDAY)))
        assertEquals(at(19, 9, 0), Schedule.nextTrigger(r, at(16, 12, 0)))
    }

    @Test fun sameWeekdayNextWeek() {
        val r = listOf(Reminder(1, 9, 0, setOf(WEDNESDAY)))
        assertEquals(at(23, 9, 0), Schedule.nextTrigger(r, at(16, 12, 0)))
    }

    @Test fun disabledAndEmptyAreIgnored() {
        val r = listOf(Reminder(1, 11, 0, Reminder.ALL_DAYS, enabled = false), Reminder(2, 11, 0, emptySet()))
        assertNull(Schedule.nextTrigger(r, at(16, 10, 0)))
        assertNull(Schedule.nextTrigger(emptyList(), at(16, 10, 0)))
    }

    @Test fun dstGapShiftsForward() {
        // 2027-03-14 02:30 doesn't exist in New York; it becomes 03:30.
        val r = listOf(Reminder(1, 2, 30, Reminder.ALL_DAYS))
        val next = Schedule.nextTrigger(r, ZonedDateTime.of(2027, 3, 14, 1, 0, 0, 0, zone))!!
        assertEquals(3, next.hour)
        assertEquals(30, next.minute)
    }

    @Test fun intervalTimes() {
        assertEquals(listOf(480, 540, 600), Schedule.intervalTimes(480, 600, 60))
        assertEquals(listOf(480, 570), Schedule.intervalTimes(480, 600, 90))
        assertEquals(emptyList<Int>(), Schedule.intervalTimes(600, 480, 60))
        assertEquals(emptyList<Int>(), Schedule.intervalTimes(480, 600, 0))
    }

    @Test fun dayMaskRoundTrip() {
        val days = setOf(MONDAY, WEDNESDAY, SATURDAY)
        assertEquals(days, Reminder.maskToDays(Reminder.daysToMask(days)))
        assertEquals(127, Reminder.daysToMask(Reminder.ALL_DAYS))
    }
}
