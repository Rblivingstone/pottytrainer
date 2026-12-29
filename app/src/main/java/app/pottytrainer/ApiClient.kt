package app.pottytrainer

import org.json.JSONObject
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.time.Instant
import java.time.OffsetDateTime

class HttpException(val code: Int, message: String) : IOException("HTTP $code: $message")

data class CurvePoint(val at: Long, val p: Float)

/** The server sees signs of constipation; caregivers may want to consider a clean-out. */
data class ConstipationAdvice(val key: String, val reasons: List<String>)

data class Forecast(
    val generatedAt: Long,
    val modelReady: Boolean,
    /** When to give the audible "potty break" alert (likely BM within ~15 min), or null. */
    val highAlertAt: Long?,
    /** When to show the silent heads-up (likely BM within ~60 min), or null. */
    val likelyAlertAt: Long?,
    /** P(BM within [curveWindowMinutes] of each time) over the next 24 h; empty until ready. */
    val curve: List<CurvePoint> = emptyList(),
    val curveWindowMinutes: Int = 60,
    /** "cleanout" or "settling" while smart alerts are paused for a clean-out, else null. */
    val paused: String? = null,
    /** Present only while the server recommends considering a clean-out. */
    val constipation: ConstipationAdvice? = null,
)

/** Minimal HTTPS client for the self-hosted API, using only framework classes. */
class ApiClient(
    private val baseUrl: String,
    private val token: String,
    private val timeoutMs: Int = 15_000,
) {

    fun putEvent(id: String, type: EventType, occurredAt: Long) {
        val body = JSONObject()
            .put("type", type.apiName)
            .put("occurred_at", Instant.ofEpochMilli(occurredAt).toString())
        request("PUT", "/v1/events/$id", body)
    }

    fun deleteEvent(id: String) {
        request("DELETE", "/v1/events/$id", null)
    }

    /** Everyone's events from [since] up to (not including) [until] (epoch ms), newest first. */
    fun listEvents(since: Long?, until: Long? = null, limit: Int = 2000): List<LoggedEvent> {
        fun iso(ms: Long) = java.net.URLEncoder.encode(Instant.ofEpochMilli(ms).toString(), "UTF-8")
        val query = buildList {
            if (since != null) add("since=${iso(since)}")
            if (until != null) add("until=${iso(until)}")
            add("limit=$limit")
        }.joinToString("&")
        val arr = org.json.JSONArray(request("GET", "/v1/events?$query", null))
        return (0 until arr.length()).mapNotNull { i ->
            val o = arr.getJSONObject(i)
            val type = EventType.fromApi(o.getString("type")) ?: return@mapNotNull null
            LoggedEvent(o.getString("id"), type, parseTime(o.getString("occurred_at")), synced = true)
        }
    }

    fun forecast(): Forecast {
        val o = JSONObject(request("GET", "/v1/forecast", null))
        fun at(key: String): Long? {
            val alert = o.optJSONObject(key) ?: return null
            if (alert.isNull("alert_at")) return null
            return parseTime(alert.getString("alert_at"))
        }
        val curveObj = o.optJSONObject("curve")
        val pts = curveObj?.optJSONArray("points")
        val curve = (0 until (pts?.length() ?: 0)).map { i ->
            val pt = pts!!.getJSONObject(i)
            CurvePoint(parseTime(pt.getString("at")), pt.getDouble("p").toFloat())
        }
        return Forecast(
            generatedAt = parseTime(o.getString("generated_at")),
            modelReady = o.optBoolean("model_ready"),
            highAlertAt = at("high"),
            likelyAlertAt = at("likely"),
            curve = curve,
            curveWindowMinutes = curveObj?.optInt("window_minutes", 60) ?: 60,
            paused = if (o.isNull("paused")) null else o.optString("paused").takeIf { it.isNotEmpty() },
            constipation = parseConstipation(o.optJSONObject("constipation")),
        )
    }

    /** A one-time 8-digit code a watch can exchange for the token. Returns (code, expiresAt). */
    fun createPairingCode(): Pair<String, Long> {
        val o = JSONObject(request("POST", "/v1/pairing-code", JSONObject()))
        return o.getString("code") to parseTime(o.getString("expires_at"))
    }

    private fun request(method: String, path: String, body: JSONObject?): String {
        val conn = URL(baseUrl + path).openConnection() as HttpURLConnection
        try {
            conn.requestMethod = method
            conn.connectTimeout = timeoutMs
            conn.readTimeout = timeoutMs
            conn.instanceFollowRedirects = false
            conn.setRequestProperty("Authorization", "Bearer $token")
            conn.setRequestProperty("Accept", "application/json")
            if (body != null) {
                conn.doOutput = true
                conn.setRequestProperty("Content-Type", "application/json")
                conn.outputStream.use { it.write(body.toString().toByteArray()) }
            }
            val code = conn.responseCode
            val stream = if (code in 200..299) conn.inputStream else conn.errorStream
            val text = stream?.bufferedReader()?.use { it.readText() } ?: ""
            if (code !in 200..299) throw HttpException(code, text.take(200))
            return text
        } finally {
            conn.disconnect()
        }
    }

    companion object {
        /** Parses the forecast's "constipation" object (pure; unit-tested). */
        fun parseConstipation(c: JSONObject?): ConstipationAdvice? {
            if (c == null || !c.optBoolean("recommend") || c.isNull("key")) return null
            val arr = c.optJSONArray("reasons")
            return ConstipationAdvice(c.getString("key"), (0 until (arr?.length() ?: 0)).map { arr!!.getString(it) })
        }

        fun parseTime(s: String): Long = OffsetDateTime.parse(s).toInstant().toEpochMilli()
    }
}
