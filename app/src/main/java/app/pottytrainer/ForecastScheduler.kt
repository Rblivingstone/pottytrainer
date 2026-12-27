package app.pottytrainer

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import org.json.JSONArray

/**
 * Turns the server's forecast into local alarms. Notifications are generated
 * on the phone itself, so no third-party push service (e.g. Firebase) is used.
 */
object ForecastScheduler {
    const val ACTION_HIGH = "app.pottytrainer.action.FORECAST_HIGH"
    const val ACTION_LIKELY = "app.pottytrainer.action.FORECAST_LIKELY"

    /** Don't repeat the same kind of alert within this window unless a BM was logged. */
    const val COOLDOWN_MS = 90L * 60 * 1000
    private const val MAX_AHEAD_MS = 24L * 3600 * 1000
    private const val FORECAST_MAX_AGE_MS = 26L * 3600 * 1000

    private val kinds = listOf(ACTION_HIGH to 10, ACTION_LIKELY to 11)
    private const val KEY_CURVE = "curve"
    private const val KEY_CURVE_WINDOW = "curve_window"
    private const val KEY_PAUSED = "paused"

    fun apply(context: Context, f: Forecast) {
        val prefs = prefs(context)
        prefs.edit()
            .putLong("generated_at", f.generatedAt)
            .putBoolean("model_ready", f.modelReady)
            .putLong(ACTION_HIGH, f.highAlertAt ?: 0L)
            .putLong(ACTION_LIKELY, f.likelyAlertAt ?: 0L)
            .putString(KEY_CURVE, encodeCurve(f.curve))
            .putInt(KEY_CURVE_WINDOW, f.curveWindowMinutes)
            .putBoolean(KEY_PAUSED, f.paused != null)
            .apply()
        reschedule(context)
        CareAdvice.onForecast(context, f.constipation)
    }

    /** The last forecast curve (for the chart), or empty if none / stale. */
    fun curve(context: Context): List<CurvePoint> {
        val prefs = prefs(context)
        if (System.currentTimeMillis() - prefs.getLong("generated_at", 0L) > FORECAST_MAX_AGE_MS) return emptyList()
        val arr = JSONArray(prefs.getString(KEY_CURVE, "[]"))
        return (0 until arr.length()).map {
            val pt = arr.getJSONArray(it)
            CurvePoint(pt.getLong(0), pt.getDouble(1).toFloat())
        }
    }

    fun curveWindowMinutes(context: Context): Int = prefs(context).getInt(KEY_CURVE_WINDOW, 60)

    /** Lets the UI redraw when a new forecast arrives. */
    fun prefsFor(context: Context) = prefs(context)

    private fun encodeCurve(points: List<CurvePoint>): String {
        val arr = JSONArray()
        points.forEach { arr.put(JSONArray().put(it.at).put(it.p.toDouble())) }
        return arr.toString()
    }

    fun modelReady(context: Context): Boolean = prefs(context).getBoolean("model_ready", false)

    /**
     * Smart alerts are paused for a clean-out: by this phone's own log (so it
     * takes effect at once, even offline) or by the server's last forecast.
     */
    fun paused(context: Context, now: Long = System.currentTimeMillis()): Boolean =
        Cleanout.alertsPaused(EventLog(context).recent(), now) ||
            (prefs(context).getBoolean(KEY_PAUSED, false) &&
                now - prefs(context).getLong("generated_at", 0L) < FORECAST_MAX_AGE_MS)

    /** Re-arms both alerts from the stored forecast (e.g. after reboot or a settings change). */
    fun reschedule(context: Context) {
        val prefs = prefs(context)
        val now = System.currentTimeMillis()
        val enabled = ScheduleStore(context).masterEnabled && ServerConfig(context).isConfigured &&
            !Cleanout.alertsPaused(EventLog(context).recent(), now)
        val fresh = now - prefs.getLong("generated_at", 0L) < FORECAST_MAX_AGE_MS
        val lastBm = EventLog(context).lastBowelMovementAt()
        for ((action, _) in kinds) {
            val at = prefs.getLong(action, 0L)
            val next = nextAlertTime(
                alertAt = at.takeIf { it > 0 },
                now = now,
                lastFiredAt = prefs.getLong("fired_$action", 0L),
                lastBowelMovementAt = lastBm,
            )
            if (enabled && fresh && next != null && next - now <= MAX_AHEAD_MS) arm(context, action, next)
            else cancel(context, action)
        }
    }

    /**
     * A BM was just logged, or a clean-out started: the old forecast no longer
     * applies until the next sync.
     */
    fun onBowelMovementLogged(context: Context) {
        prefs(context).edit().putLong(ACTION_HIGH, 0L).putLong(ACTION_LIKELY, 0L)
            .putString(KEY_CURVE, "[]").apply()
        kinds.forEach { cancel(context, it.first) }
    }

    /** Called by the receiver; returns false if the alert should be skipped. */
    fun onAlertFired(context: Context, action: String): Boolean {
        val now = System.currentTimeMillis()
        val prefs = prefs(context)
        val ok = ScheduleStore(context).masterEnabled && prefs.getLong(action, 0L) > 0L &&
            !Cleanout.alertsPaused(EventLog(context).recent(), now)
        // Consume this forecast; the next sync decides whether another alert is due.
        val editor = prefs.edit().putLong(action, 0L)
        if (ok) editor.putLong("fired_$action", now)
        editor.apply()
        return ok
    }

    /**
     * Whether an alert should still go off after re-checking with the server
     * (pure; unit-tested). If the server couldn't be reached, trust the forecast
     * we already have. Otherwise alert only if the fresh forecast still says
     * it's due now (within a small tolerance).
     */
    fun stillDue(refreshed: Boolean, refreshedAlertAt: Long?, now: Long): Boolean =
        !refreshed || (refreshedAlertAt != null && refreshedAlertAt <= now + DUE_TOLERANCE_MS)

    private const val DUE_TOLERANCE_MS = 2L * 60 * 1000

    /** Pure scheduling rule (unit-tested). */
    fun nextAlertTime(alertAt: Long?, now: Long, lastFiredAt: Long, lastBowelMovementAt: Long): Long? {
        if (alertAt == null) return null
        var t = maxOf(alertAt, now)
        val inCooldown = lastFiredAt > 0 && lastBowelMovementAt < lastFiredAt
        if (inCooldown) t = maxOf(t, lastFiredAt + COOLDOWN_MS)
        return t
    }

    private fun arm(context: Context, action: String, at: Long) {
        val am = context.getSystemService(AlarmManager::class.java)
        val pi = pending(context, action)
        if (ReminderScheduler.canScheduleExact(context)) {
            am.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, pi)
        } else {
            am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, pi)
        }
    }

    private fun cancel(context: Context, action: String) {
        context.getSystemService(AlarmManager::class.java).cancel(pending(context, action))
    }

    private fun pending(context: Context, action: String): PendingIntent {
        val code = kinds.first { it.first == action }.second
        return PendingIntent.getBroadcast(
            context, code,
            Intent(context, AlarmReceiver::class.java).setAction(action),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
    }

    private fun prefs(context: Context) =
        context.applicationContext.getSharedPreferences("forecast", Context.MODE_PRIVATE)
}
