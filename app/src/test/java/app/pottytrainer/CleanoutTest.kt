package app.pottytrainer

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** The same cases as the server's tests/test_cleanout.py, so phone and server agree. */
class CleanoutTest {
    private val h = 3_600_000L
    private val t0 = 1_800_000_000_000L
    private var n = 0
    private fun ev(type: EventType, at: Long) = LoggedEvent("e${n++}", type, at, true)

    @Test
    fun pairingRules() {
        val events = listOf(
            ev(EventType.CLEANOUT_END, t0 - h),           // end with nothing open: ignored
            ev(EventType.CLEANOUT_START, t0),
            ev(EventType.CLEANOUT_START, t0 + h),         // already open: ignored
            ev(EventType.BOWEL_MOVEMENT, t0 + 2 * h),
            ev(EventType.CLEANOUT_END, t0 + 40 * h),
            ev(EventType.ACCIDENT_BM, t0 + 70 * h),       // first BM after the end (an accident counts)
            ev(EventType.CLEANOUT_START, t0 + 200 * h),   // never ended
        )
        val (a, b) = Cleanout.windows(events)
        assertEquals(Cleanout.Window(t0, t0 + 40 * h, true, t0 + 70 * h), a)
        assertEquals(t0 + 200 * h + Cleanout.MAX_MS, b.end)
        assertFalse(b.ended)
        assertEquals(b.end + Cleanout.SETTLE_MAX_MS, b.resume)
    }

    @Test
    fun forgottenEndClosesAfterSevenDays() {
        val (w) = Cleanout.windows(listOf(ev(EventType.CLEANOUT_START, t0), ev(EventType.CLEANOUT_END, t0 + 9 * 24 * h)))
        assertEquals(t0 + Cleanout.MAX_MS, w.end)
        assertFalse(w.ended)
    }

    @Test
    fun pauseState() {
        val events = listOf(
            ev(EventType.BOWEL_MOVEMENT, t0 - 5 * h), ev(EventType.CLEANOUT_START, t0), ev(EventType.BOWEL_MOVEMENT, t0 + h),
            ev(EventType.CLEANOUT_END, t0 + 30 * h), ev(EventType.BOWEL_MOVEMENT, t0 + 50 * h),
        )
        assertEquals(Cleanout.State.None, Cleanout.state(events, t0 - h))
        assertTrue(Cleanout.state(events, t0 + 10 * h) is Cleanout.State.Active)
        assertTrue(Cleanout.state(events, t0 + 40 * h) is Cleanout.State.Settling)
        assertFalse(Cleanout.alertsPaused(events, t0 + 50 * h)) // the first BM afterwards resumes alerts
        assertTrue(Cleanout.alertsPaused(events.take(3), t0 + 100 * h))
        assertFalse(Cleanout.alertsPaused(emptyList(), t0))
    }

    @Test
    fun cleanoutEntriesAreNotPottyTrips() {
        val counts = LogStats.counts(listOf(ev(EventType.LAXATIVE, t0), ev(EventType.CLEANOUT_START, t0)))
        assertTrue(counts.isEmpty)
        assertTrue(LogFilter.CLEANOUT.matches(EventType.LAXATIVE))
        assertFalse(LogFilter.CLEANOUT.matches(EventType.BOWEL_MOVEMENT))
    }
}
