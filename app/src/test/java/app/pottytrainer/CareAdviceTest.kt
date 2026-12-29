package app.pottytrainer

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class CareAdviceTest {
    private val h = 3_600_000L

    @Test
    fun notifiesOnNewAdviceThenAtMostDaily() {
        val now = 1_800_000_000_000L
        assertTrue(CareAdvice.shouldNotify("bm-1", null, 0L, now))
        assertFalse(CareAdvice.shouldNotify("bm-1", "bm-1", now - 2 * h, now))
        assertTrue(CareAdvice.shouldNotify("bm-1", "bm-1", now - 24 * h, now))
        assertTrue(CareAdvice.shouldNotify("bm-2", "bm-1", now - h, now)) // the situation changed
    }

    @Test
    fun parsesTheServerAdvice() {
        val on = JSONObject("""{"recommend":true,"key":"bm-123","reasons":["No bowel movement for 3 days."]}""")
        assertEquals(ConstipationAdvice("bm-123", listOf("No bowel movement for 3 days.")), ApiClient.parseConstipation(on))
        assertNull(ApiClient.parseConstipation(JSONObject("""{"recommend":false,"key":null,"reasons":[]}""")))
        assertNull(ApiClient.parseConstipation(null)) // older server, or the check is turned off
    }
}
