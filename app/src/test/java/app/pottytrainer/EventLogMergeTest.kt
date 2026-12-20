package app.pottytrainer

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class EventLogMergeTest {
    private val a = LoggedEvent("a", EventType.MEAL_LARGE, 1_000, synced = true)   // logged by someone else
    private val b = LoggedEvent("b", EventType.BOWEL_MOVEMENT, 2_000, synced = true)

    @Test fun showsEveryonesEventsPlusUnsentLocalOnes() {
        val ops = listOf(PendingOp(PendingOp.Kind.PUT, "c", EventType.SNACK, 1_500))
        val merged = EventLog.merge(listOf(b, a), ops)
        assertEquals(listOf("a", "c", "b"), merged.map { it.id })
        assertFalse(merged.first { it.id == "c" }.synced)
        assertTrue(merged.first { it.id == "a" }.synced)
    }

    @Test fun pendingDeleteHidesServerEvent() {
        val ops = listOf(PendingOp(PendingOp.Kind.DELETE, "a", null, 0))
        assertEquals(listOf("b"), EventLog.merge(listOf(a, b), ops).map { it.id })
    }

    @Test fun localEditOverridesServerCopy() {
        val ops = listOf(PendingOp(PendingOp.Kind.PUT, "a", EventType.MEAL_SMALL, 1_000))
        assertEquals(EventType.MEAL_SMALL, EventLog.merge(listOf(a), ops).single().type)
    }
}
