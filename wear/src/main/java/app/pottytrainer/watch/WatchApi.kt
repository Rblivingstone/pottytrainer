package app.pottytrainer.watch

import org.json.JSONObject
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.time.OffsetDateTime

class HttpException(val code: Int, message: String) : IOException("HTTP $code: $message")

data class WatchForecast(
    val generatedAt: Long,
    val modelReady: Boolean,
    /** When to say "I need to go potty" (likely BM within ~15 min), or null. */
    val highAlertAt: Long?,
    /** When to show the silent heads-up (likely BM within ~60 min), or null. */
    val likelyAlertAt: Long?,
    val lastBowelMovementAt: Long?,
    /** True while smart alerts are paused for a constipation clean-out. */
    val paused: Boolean = false,
)

/** Read-only HTTPS client for the self-hosted API, using only framework classes. */
class WatchApi(
    private val baseUrl: String,
    private val token: String?,
    private val timeoutMs: Int = 20_000,
) {
    fun forecast(): WatchForecast = parseForecast(request("GET", "/v1/forecast", null))

    /** Exchanges a pairing code from the phone app for the API token. */
    fun pair(code: String): String =
        JSONObject(request("POST", "/v1/pair", JSONObject().put("code", code))).getString("token")

    private fun request(method: String, path: String, body: JSONObject?): String {
        val conn = URL(baseUrl + path).openConnection() as HttpURLConnection
        try {
            conn.requestMethod = method
            conn.connectTimeout = timeoutMs
            conn.readTimeout = timeoutMs
            conn.instanceFollowRedirects = false
            if (token != null) conn.setRequestProperty("Authorization", "Bearer $token")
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
        fun parseTime(s: String): Long = OffsetDateTime.parse(s).toInstant().toEpochMilli()

        fun parseForecast(json: String): WatchForecast {
            val o = JSONObject(json)
            fun alertAt(key: String): Long? {
                val alert = o.optJSONObject(key) ?: return null
                if (alert.isNull("alert_at")) return null
                return parseTime(alert.getString("alert_at"))
            }
            val lastBm = if (o.isNull("last_bowel_movement_at")) null
            else o.optString("last_bowel_movement_at").takeIf { it.isNotEmpty() }?.let(::parseTime)
            return WatchForecast(
                generatedAt = parseTime(o.getString("generated_at")),
                modelReady = o.optBoolean("model_ready"),
                highAlertAt = alertAt("high"),
                likelyAlertAt = alertAt("likely"),
                lastBowelMovementAt = lastBm,
                paused = !o.isNull("paused") && o.optString("paused").isNotEmpty(),
            )
        }
    }
}
