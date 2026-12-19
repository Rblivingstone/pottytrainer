package app.pottytrainer

import java.time.DayOfWeek
import java.time.ZonedDateTime

/** One scheduled potty reminder: a time of day repeated on a set of weekdays. */
data class Reminder(
    val id: Long,
    val hour: Int,
    val minute: Int,
    val days: Set<DayOfWeek>,
    val enabled: Boolean = true,
) {
    init {
        require(hour in 0..23) { "hour out of range: $hour" }
        require(minute in 0..59) { "minute out of range: $minute" }
    }

    val minuteOfDay: Int get() = hour * 60 + minute

    companion object {
        val ALL_DAYS: Set<DayOfWeek> = DayOfWeek.values().toSet()

        fun daysToMask(days: Set<DayOfWeek>): Int =
            days.fold(0) { mask, d -> mask or (1 shl (d.value - 1)) }

        fun maskToDays(mask: Int): Set<DayOfWeek> =
            DayOfWeek.values().filter { mask and (1 shl (it.value - 1)) != 0 }.toSet()
    }
}

object Schedule {
    /** Hard cap so an interval mistake can't create thousands of alarms. */
    const val MAX_REMINDERS = 300

    /**
     * Returns the earliest time strictly after [after] at which any enabled
     * reminder should fire, or null if nothing is scheduled.
     */
    fun nextTrigger(reminders: List<Reminder>, after: ZonedDateTime): ZonedDateTime? {
        var best: ZonedDateTime? = null
        val today = after.toLocalDate()
        for (r in reminders) {
            if (!r.enabled || r.days.isEmpty()) continue
            // 0..7 inclusive covers "same weekday next week, earlier time today".
            for (offset in 0L..7L) {
                val date = today.plusDays(offset)
                if (date.dayOfWeek !in r.days) continue
                // ZonedDateTime.of resolves DST gaps by shifting forward.
                val candidate = ZonedDateTime.of(date.atTime(r.hour, r.minute), after.zone)
                if (candidate.isAfter(after)) {
                    if (best == null || candidate.isBefore(best)) best = candidate
                    break
                }
            }
        }
        return best
    }

    /**
     * Times (minute of day) from [startMinute] to [endMinute] inclusive, every
     * [everyMinutes] minutes. Empty when the range is invalid.
     */
    fun intervalTimes(startMinute: Int, endMinute: Int, everyMinutes: Int): List<Int> {
        if (everyMinutes <= 0 || endMinute < startMinute) return emptyList()
        if (startMinute !in 0 until 1440 || endMinute !in 0 until 1440) return emptyList()
        return (startMinute..endMinute step everyMinutes).toList()
    }
}
