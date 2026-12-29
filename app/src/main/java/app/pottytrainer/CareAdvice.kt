package app.pottytrainer

import android.content.Context
import org.json.JSONArray

/**
 * Caregiver advice from the server: signs of constipation, when a clean-out
 * may be needed. It arrives with each forecast (every phone checks every 15
 * minutes in the background), so no third-party push service is involved.
 * Each phone notifies when the advice first appears, then at most once a day
 * while it lasts; "Not now" snoozes it for a day.
 */
object CareAdvice {
    const val REPEAT_MS = 24L * 3600 * 1000

    fun onForecast(context: Context, advice: ConstipationAdvice?) {
        val p = prefs(context)
        if (advice == null) {
            p.edit().remove(KEY_KEY).remove(KEY_REASONS).apply()
            Notifications.cancelConstipation(context)
            return
        }
        val reasons = JSONArray().also { a -> advice.reasons.forEach { a.put(it) } }
        p.edit().putString(KEY_KEY, advice.key).putString(KEY_REASONS, reasons.toString()).apply()
        val now = System.currentTimeMillis()
        val quiet = !ScheduleStore(context).masterEnabled || Cleanout.alertsPaused(EventLog(context).recent(), now)
        if (!quiet && shouldNotify(advice.key, p.getString(KEY_LAST, null), p.getLong(KEY_LAST_AT, 0L), now)) {
            Notifications.postConstipation(context, advice.reasons)
            p.edit().putString(KEY_LAST, advice.key).putLong(KEY_LAST_AT, now).apply()
        }
    }

    /** New advice (a different key) notifies at once; the same advice at most once a day (pure; unit-tested). */
    fun shouldNotify(key: String, lastKey: String?, lastAt: Long, now: Long): Boolean =
        key != lastKey || now - lastAt >= REPEAT_MS

    /** The advice to show on the main screen, or null (none, snoozed, or a clean-out has started). */
    fun current(context: Context, now: Long = System.currentTimeMillis()): ConstipationAdvice? {
        val p = prefs(context)
        val key = p.getString(KEY_KEY, null) ?: return null
        if (p.getString(KEY_LAST, null) == key && now < p.getLong(KEY_SNOOZED_UNTIL, 0L)) return null
        if (Cleanout.alertsPaused(EventLog(context).recent(), now)) return null
        val arr = JSONArray(p.getString(KEY_REASONS, "[]"))
        return ConstipationAdvice(key, (0 until arr.length()).map { arr.getString(it) })
    }

    /** "Not now": hide the card and hold notifications for a day. */
    fun snooze(context: Context, now: Long = System.currentTimeMillis()) {
        val p = prefs(context)
        val key = p.getString(KEY_KEY, null) ?: return
        p.edit().putString(KEY_LAST, key).putLong(KEY_LAST_AT, now).putLong(KEY_SNOOZED_UNTIL, now + REPEAT_MS).apply()
        Notifications.cancelConstipation(context)
    }

    /** A clean-out was started: the advice has been acted on. */
    fun onCleanoutStarted(context: Context) {
        prefs(context).edit().remove(KEY_KEY).remove(KEY_REASONS).apply()
        Notifications.cancelConstipation(context)
    }

    fun prefsFor(context: Context) = prefs(context)

    private fun prefs(context: Context) =
        context.applicationContext.getSharedPreferences("care_advice", Context.MODE_PRIVATE)

    private const val KEY_KEY = "key"
    private const val KEY_REASONS = "reasons"
    private const val KEY_LAST = "last_notified_key"
    private const val KEY_LAST_AT = "last_notified_at"
    private const val KEY_SNOOZED_UNTIL = "snoozed_until"
}
