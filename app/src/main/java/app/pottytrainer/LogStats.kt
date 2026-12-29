package app.pottytrainer

import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

/** Potty counts for one day. */
data class DayCounts(val pee: Int = 0, val bm: Int = 0, val accidents: Int = 0) {
    val isEmpty: Boolean get() = pee == 0 && bm == 0 && accidents == 0
}

/** What the full log can be narrowed to. */
enum class LogFilter(val labelRes: Int, val matches: (EventType) -> Boolean) {
    ALL(R.string.filter_all, { true }),
    PEE(R.string.filter_pee, { it == EventType.URINATION || it == EventType.ACCIDENT_URINE }),
    BM(R.string.filter_bm, { it.isBowelMovement }),
    ACCIDENTS(R.string.filter_accidents, { it.isAccident }),
    FOOD(R.string.filter_food, { it in setOf(EventType.MEAL_SMALL, EventType.MEAL_MEDIUM, EventType.MEAL_LARGE, EventType.SNACK, EventType.DRINK) }),
    CLEANOUT(R.string.filter_cleanout, { it.isCleanout }),
}

/** Pure helpers for the log screens (unit-tested). */
object LogStats {
    fun day(at: Long, zone: ZoneId = ZoneId.systemDefault()): LocalDate =
        Instant.ofEpochMilli(at).atZone(zone).toLocalDate()

    /** Counts potty trips (pee and BM on the potty) and accidents. */
    fun counts(events: Iterable<LoggedEvent>): DayCounts {
        var pee = 0
        var bm = 0
        var accidents = 0
        for (e in events) when {
            e.type.isAccident -> accidents++
            e.type == EventType.URINATION -> pee++
            e.type == EventType.BOWEL_MOVEMENT -> bm++
            else -> Unit
        }
        return DayCounts(pee, bm, accidents)
    }

    /** Events grouped by local day, newest day first, newest event first within a day. */
    fun byDay(events: List<LoggedEvent>, zone: ZoneId = ZoneId.systemDefault()): List<Pair<LocalDate, List<LoggedEvent>>> =
        events.sortedByDescending { it.occurredAt }
            .groupBy { day(it.occurredAt, zone) }
            .toList()

    /** Entries can't be logged in the future (the server allows a few minutes of clock skew). */
    fun isAllowedTime(at: Long, now: Long): Boolean = at <= now + 5 * 60_000L
}
