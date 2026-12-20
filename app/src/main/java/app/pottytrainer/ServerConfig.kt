package app.pottytrainer

import android.content.Context

/** Address and token of the user's own Potty Trainer server. */
class ServerConfig(context: Context) {
    private val prefs = context.applicationContext.getSharedPreferences("server", Context.MODE_PRIVATE)

    var baseUrl: String
        get() = prefs.getString("url", "") ?: ""
        set(v) = prefs.edit().putString("url", normalizeUrl(v)).apply()

    var token: String
        get() = prefs.getString("token", "") ?: ""
        set(v) = prefs.edit().putString("token", v.trim()).apply()

    val isConfigured: Boolean get() = baseUrl.isNotEmpty() && token.isNotEmpty()

    companion object {
        /** Adds https:// when missing and strips trailing slashes. Returns "" for blank input. */
        fun normalizeUrl(raw: String): String {
            val s = raw.trim().trimEnd('/')
            if (s.isEmpty()) return ""
            return if (s.contains("://")) s else "https://$s"
        }

        fun isValidUrl(url: String): Boolean =
            Regex("^https://[A-Za-z0-9.-]+(:[0-9]{1,5})?(/[^\\s]*)?$").matches(url)
    }
}
