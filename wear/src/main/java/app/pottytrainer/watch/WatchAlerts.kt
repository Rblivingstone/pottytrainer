package app.pottytrainer.watch

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.os.Build

/**
 * Turns the server's forecast into local alarms on the watch. Alerts are
 * generated on the watch itself; no push service is involved.
 */
object WatchAlerts {
    const val ACTION_HIGH = "app.pottytrainer.watch.action.FORECAST_HIGH"
    const val ACTION_LIKELY = "app.pottytrainer.watch.action.FORECAST_LIKELY"

    private const val MAX_AHEAD_MS = 24L * 3600 * 1000
    private const val FORECAST_MAX_AGE_MS = 26L * 3600 * 1000
    private val kinds = listOf(ACTION_HIGH to 10, ACTION_LIKELY to 11)

    fun apply(context: Context, f: WatchForecast) {
        prefs(context).edit()
            .putLong("generated_at", f.generatedAt)
            .putBoolean("model_ready", f.modelReady)
            .putLong(ACTION_HIGH, f.highAlertAt ?: 0L)
            .putLong(ACTION_LIKELY, f.likelyAlertAt ?: 0L)
            .putLong("last_bm", f.lastBowelMovementAt ?: 0L)
            .putBoolean("paused", f.paused)
            .putLong("last_ok", System.currentTimeMillis())
            .remove("last_error")
            .apply()
        reschedule(context)
    }

    fun recordFailure(context: Context, message: String) {
        prefs(context).edit().putString("last_error", message).apply()
    }

    /** Re-arms both alerts from the stored forecast. Returns when the spoken alert is due, if armed. */
    fun reschedule(context: Context): Long? {
        val prefs = prefs(context)
        val now = System.currentTimeMillis()
        val enabled = WatchConfig(context).isConfigured
        var spokenAt: Long? = null
        for ((action, _) in kinds) {
            val next = nextFor(context, action, now)
            if (enabled && next != null) {
                arm(context, action, next)
                if (action == ACTION_HIGH) spokenAt = next
            } else {
                cancel(context, action)
            }
        }
        prefs.edit().putLong("next_spoken", spokenAt ?: 0L).apply()
        return spokenAt
    }

    private fun nextFor(context: Context, action: String, now: Long): Long? {
        val prefs = prefs(context)
        if (now - prefs.getLong("generated_at", 0L) >= FORECAST_MAX_AGE_MS) return null
        val next = AlertRules.nextAlertTime(
            alertAt = prefs.getLong(action, 0L).takeIf { it > 0 },
            now = now,
            lastFiredAt = prefs.getLong("fired_$action", 0L),
            lastBowelMovementAt = prefs.getLong("last_bm", 0L),
        ) ?: return null
        return next.takeIf { it - now <= MAX_AHEAD_MS }
    }

    /** Called by the receiver; returns false if the alert should be skipped. */
    fun onAlertFired(context: Context, action: String): Boolean {
        val prefs = prefs(context)
        val ok = WatchConfig(context).isConfigured && prefs.getLong(action, 0L) > 0L
        val editor = prefs.edit().putLong(action, 0L)
        if (ok) editor.putLong("fired_$action", System.currentTimeMillis())
        editor.apply()
        return ok
    }

    /** What the status screen shows. */
    data class Status(
        val lastOk: Long,
        val lastError: String?,
        val modelReady: Boolean,
        val nextSpokenAt: Long?,
        val paused: Boolean = false,
    )

    fun status(context: Context): Status {
        val p = prefs(context)
        return Status(
            lastOk = p.getLong("last_ok", 0L),
            lastError = p.getString("last_error", null),
            modelReady = p.getBoolean("model_ready", false),
            nextSpokenAt = p.getLong("next_spoken", 0L).takeIf { it > System.currentTimeMillis() - 60_000 },
            paused = p.getBoolean("paused", false),
        )
    }

    private fun arm(context: Context, action: String, at: Long) {
        val am = context.getSystemService(AlarmManager::class.java)
        val pi = pending(context, action)
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S || am.canScheduleExactAlarms()) {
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
            Intent(context, AlertReceiver::class.java).setAction(action),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
    }

    fun prefs(context: Context) =
        context.applicationContext.getSharedPreferences("forecast", Context.MODE_PRIVATE)
}
