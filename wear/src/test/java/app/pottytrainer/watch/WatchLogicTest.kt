package app.pottytrainer.watch

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class WatchLogicTest {
    private val min = 60_000L

    @Test
    fun alertsWaitOutTheCooldownUnlessABowelMovementWasLogged() {
        val now = 1_000_000_000L
        assertNull(AlertRules.nextAlertTime(null, now, 0, 0))
        assertEquals(now + 5 * min, AlertRules.nextAlertTime(now + 5 * min, now, 0, 0))
        // A past alert time fires now.
        assertEquals(now, AlertRules.nextAlertTime(now - min, now, 0, 0))
        // Fired 30 min ago, no BM since: wait until 90 min after firing.
        val fired = now - 30 * min
        assertEquals(fired + AlertRules.COOLDOWN_MS, AlertRules.nextAlertTime(now, now, fired, fired - min))
        // A BM logged (on any phone) after firing ends the cooldown.
        assertEquals(now, AlertRules.nextAlertTime(now, now, fired, fired + min))
    }

    @Test
    fun recheckBeforeAlerting() {
        val now = 5_000_000L
        assertTrue(AlertRules.stillDue(refreshed = false, refreshedAlertAt = null, now = now))
        assertTrue(AlertRules.stillDue(true, now + min, now))
        assertFalse(AlertRules.stillDue(true, now + 30 * min, now))
        assertFalse(AlertRules.stillDue(true, null, now))
    }

    @Test
    fun pairingCodeInput() {
        assertEquals("12345678", WatchConfig.parsePairingCode(" 1234 5678 "))
        assertEquals("12345678", WatchConfig.parsePairingCode("1234-5678"))
        assertNull(WatchConfig.parsePairingCode("1234567"))
        assertNull(WatchConfig.parsePairingCode("1234567a"))
        assertNull(WatchConfig.parsePairingCode(""))
    }

    @Test
    fun serverAddress() {
        assertEquals("https://potty.example.com", WatchConfig.normalizeUrl(" potty.example.com/ "))
        assertTrue(WatchConfig.isValidUrl("https://potty.example.com"))
        assertFalse(WatchConfig.isValidUrl("http://potty.example.com"))
        assertFalse(WatchConfig.isValidUrl(WatchConfig.normalizeUrl("")))
    }

    @Test
    fun parsesTheServerForecast() {
        val json = """
            {"generated_at":"2026-12-21T15:00:00.123456Z","model_ready":true,
             "last_bowel_movement_at":"2026-12-21T09:30:00Z",
             "high":{"alert_at":"2026-12-21T15:40:00Z","window_minutes":15,"threshold":0.95,"probability_now":0.1},
             "likely":{"alert_at":null,"window_minutes":60,"threshold":0.8,"probability_now":0.3},
             "curve":{"window_minutes":60,"points":[]}}
        """.trimIndent()
        val f = WatchApi.parseForecast(json)
        assertTrue(f.modelReady)
        assertEquals(WatchApi.parseTime("2026-12-21T15:40:00Z"), f.highAlertAt)
        assertNull(f.likelyAlertAt)
        assertEquals(WatchApi.parseTime("2026-12-21T09:30:00Z"), f.lastBowelMovementAt)
        assertEquals(java.time.Instant.parse("2026-12-21T15:00:00.123Z").toEpochMilli(), f.generatedAt)

        // An older server without last_bowel_movement_at still works.
        val old = WatchApi.parseForecast("""{"generated_at":"2026-12-21T15:00:00Z","model_ready":false,"high":{"alert_at":null},"likely":{"alert_at":null}}""")
        assertNull(old.lastBowelMovementAt)
        assertNull(old.highAlertAt)
        assertTrue(!old.paused && !f.paused)

        val paused = WatchApi.parseForecast(
            """{"generated_at":"2026-12-21T15:00:00Z","model_ready":true,"paused":"cleanout","paused_until":null,""" +
                """"high":{"alert_at":null},"likely":{"alert_at":null}}""",
        )
        assertTrue(paused.paused)
        assertNull(paused.highAlertAt)
    }
}
