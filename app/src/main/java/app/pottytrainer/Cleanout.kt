package app.pottytrainer

/**
 * Constipation clean-outs: laxatives and many bowel movements over a day or
 * two, marked with "clean-out started" / "clean-out ended" entries.
 *
 * During a clean-out, and while settling afterwards (until the first bowel
 * movement, at most [SETTLE_MAX_MS]), bowel-movement timing says nothing
 * about the child's usual pattern. So smart alerts are paused, and the report
 * leaves these stretches out of its rates, charts and models.
 *
 * Mirrors `cleanouts()` in the server's model.py; keep the two in step.
 */
object Cleanout {
    /** A clean-out with no end entry ends by itself after this long. */
    const val MAX_MS = 7L * 24 * 3600 * 1000

    /** After the end, wait for the first bowel movement, but at most this long. */
    const val SETTLE_MAX_MS = 72L * 3600 * 1000

    data class Window(
        val start: Long,
        /** The end entry, or [start] + [MAX_MS] if there is none (yet). */
        val end: Long,
        /** True if closed by an end entry. */
        val ended: Boolean,
        /** First bowel movement after [end], or [end] + [SETTLE_MAX_MS], whichever comes first. */
        val resume: Long,
    ) {
        /** The clean-out itself. */
        fun covers(t: Long) = t in start..end

        /** The clean-out or its settling period, when bowel-movement timing is not typical. */
        fun excludes(t: Long) = t in start until resume

        /** Whether the stretch from [a] to [b] overlaps this clean-out or its settling period. */
        fun overlaps(a: Long, b: Long) = b >= start && a < resume
    }

    sealed class State {
        object None : State()
        data class Active(val window: Window) : State()
        data class Settling(val window: Window) : State()
    }

    /**
     * Pairs start/end entries into clean-outs. A start while one is open is
     * ignored, as is an end with none open.
     */
    fun windows(events: List<LoggedEvent>): List<Window> {
        val marks = events.filter { it.type == EventType.CLEANOUT_START || it.type == EventType.CLEANOUT_END }
            .sortedWith(compareBy({ it.occurredAt }, { if (it.type == EventType.CLEANOUT_START) 0 else 1 }))
        val periods = mutableListOf<Triple<Long, Long, Boolean>>()
        var openAt: Long? = null
        for (m in marks) {
            val o = openAt
            if (o != null && m.occurredAt >= o + MAX_MS) {
                periods += Triple(o, o + MAX_MS, false)
                openAt = null
            }
            if (m.type == EventType.CLEANOUT_START && openAt == null) {
                openAt = m.occurredAt
            } else if (m.type == EventType.CLEANOUT_END && openAt != null) {
                periods += Triple(openAt!!, m.occurredAt, true)
                openAt = null
            }
        }
        openAt?.let { periods += Triple(it, it + MAX_MS, false) }
        val bms = events.filter { it.type.isBowelMovement }.map { it.occurredAt }.sorted()
        return periods.map { (start, end, ended) ->
            val cap = end + SETTLE_MAX_MS
            val firstBm = bms.firstOrNull { it > end }
            Window(start, end, ended, if (firstBm != null) minOf(firstBm, cap) else cap)
        }
    }

    fun state(events: List<LoggedEvent>, now: Long): State {
        for (w in windows(events)) {
            if (now >= w.start && now < w.end) return State.Active(w)
            if (now >= w.end && now < w.resume) return State.Settling(w)
        }
        return State.None
    }

    /** Smart alerts are paused during a clean-out and while settling afterwards. */
    fun alertsPaused(events: List<LoggedEvent>, now: Long): Boolean = state(events, now) != State.None
}
