package app.pottytrainer

import org.json.JSONObject
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.time.Instant
import java.time.OffsetDateTime

class HttpException(val code: Int, message: String) : IOException("HTTP $code: $message")

data class Forecast(
    val generatedAt: Long,
    val modelReady: Boolean,
    /** When to give the audible "potty break" alert (likely BM within ~15 min), or null. */
    val highAlertAt: Long?,
    /** When to show the silent heads-up (likely BM within ~60 min), or null. */
    val likelyAlertAt: Long?,
)

/** Minimal HTTPS client for the self-hosted API, using only framework classes. */
class ApiClient(private val baseUrl: String, private val token: String) {

    fun putEvent(id: String, type: EventType, occurredAt: Long) {
        val body = JSONObject()
            .put("type", type.apiName)
            .put("occurred_at", Instant.ofEpochMilli(occurredAt).toString())
        request("PUT", "/v1/events/$id", body)
    }

    fun deleteEvent(id: String) {
        request("DELETE", "/v1/events/$id", null)
    }

    fun forecast(): Forecast {
        val o = JSONObject(request("GET", "/v1/forecast", null))
        fun at(key: String): Long? {
            val alert = o.optJSONObject(key) ?: return null
            if (alert.isNull("alert_at")) return null
            return parseTime(alert.getString("alert_at"))
        }
        return Forecast(
            generatedAt = parseTime(o.getString("generated_at")),
            modelReady = o.optBoolean("model_ready"),
            highAlertAt = at("high"),
            likelyAlertAt = at("likely"),
        )
    }

    private fun request(method: String, path: String, body: JSONObject?): String {
        val conn = URL(baseUrl + path).openConnection() as HttpURLConnection
        try {
            conn.requestMethod = method
            conn.connectTimeout = TIMEOUT_MS
            conn.readTimeout = TIMEOUT_MS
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
        private const val TIMEOUT_MS = 15_000
        fun parseTime(s: String): Long = OffsetDateTime.parse(s).toInstant().toEpochMilli()
    }
}
