package app.pottytrainer

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ForecastSchedulerTest {
    private val now = 1_000_000_000L
    private val cooldown = ForecastScheduler.COOLDOWN_MS

    @Test fun noAlertWhenForecastHasNone() {
        assertNull(ForecastScheduler.nextAlertTime(null, now, 0, 0))
    }

    @Test fun futureAlertKeepsItsTime() {
        assertEquals(now + 600_000, ForecastScheduler.nextAlertTime(now + 600_000, now, 0, 0))
    }

    @Test fun pastAlertFiresNow() {
        assertEquals(now, ForecastScheduler.nextAlertTime(now - 60_000, now, 0, 0))
    }

    @Test fun cooldownDelaysRepeat() {
        val fired = now - 10 * 60_000
        assertEquals(fired + cooldown, ForecastScheduler.nextAlertTime(now, now, fired, 0))
    }

    @Test fun bowelMovementEndsCooldown() {
        val fired = now - 10 * 60_000
        assertEquals(now, ForecastScheduler.nextAlertTime(now, now, fired, lastBowelMovementAt = now - 60_000))
    }
}
