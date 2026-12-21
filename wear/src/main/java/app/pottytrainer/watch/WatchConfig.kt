package app.pottytrainer.watch

import android.content.Context

/** Address and token of the user's own Potty Trainer server. */
class WatchConfig(context: Context) {
    private val prefs = context.applicationContext.getSharedPreferences("server", Context.MODE_PRIVATE)

    val baseUrl: String get() = prefs.getString("url", "") ?: ""
    val token: String get() = prefs.getString("token", "") ?: ""
    val isConfigured: Boolean get() = baseUrl.isNotEmpty() && token.isNotEmpty()

    fun save(url: String, token: String) {
        prefs.edit().putString("url", normalizeUrl(url)).putString("token", token.trim()).apply()
    }

    companion object {
        /** Adds https:// when missing and strips trailing slashes. Returns "" for blank input. */
        fun normalizeUrl(raw: String): String {
            val s = raw.trim().trimEnd('/')
            if (s.isEmpty()) return ""
            return if (s.contains("://")) s else "https://$s"
        }

        fun isValidUrl(url: String): Boolean =
            Regex("^https://[A-Za-z0-9.-]+(:[0-9]{1,5})?(/[^\\s]*)?$").matches(url)

        /** The 8-digit pairing code typed on the watch (spaces or dashes allowed), or null. */
        fun parsePairingCode(raw: String): String? {
            val s = raw.trim()
            if (!s.all { it.isDigit() || it == ' ' || it == '-' }) return null
            return s.filter { it.isDigit() }.takeIf { it.length == 8 }
        }
    }
}
