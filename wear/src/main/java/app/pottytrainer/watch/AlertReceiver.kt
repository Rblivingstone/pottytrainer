package app.pottytrainer.watch

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent

/** Receives the forecast alarms armed by [WatchAlerts]. */
class AlertReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val action = intent.action ?: return
        if (action != WatchAlerts.ACTION_HIGH && action != WatchAlerts.ACTION_LIKELY) return
        val result = goAsync()
        Thread {
            try {
                onAlarm(context.applicationContext, action)
            } finally {
                result.finish()
            }
        }.start()
    }

    private fun onAlarm(context: Context, action: String) {
        val now = System.currentTimeMillis()
        // Someone may have logged a bowel movement on a phone since the last
        // check: ask the server (briefly) before alerting.
        val fresh = runCatching {
            val c = WatchConfig(context)
            WatchApi(c.baseUrl, c.token, timeoutMs = 5_000).forecast()
        }.getOrNull()
        val refreshedAt = fresh?.let { if (action == WatchAlerts.ACTION_HIGH) it.highAlertAt else it.likelyAlertAt }
        val due = AlertRules.stillDue(refreshed = fresh != null, refreshedAlertAt = refreshedAt, now = now)
        if (due && WatchAlerts.onAlertFired(context, action)) {
            if (action == WatchAlerts.ACTION_HIGH) SpeakService.start(context) else Notifications.postHeadsUp(context)
        }
        if (fresh != null) WatchAlerts.apply(context, fresh) else WatchAlerts.reschedule(context)
    }
}

/** Re-arms alerts and polling after reboot, app update, clock or permission changes. */
class SystemEventReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action !in HANDLED_ACTIONS) return
        WatchAlerts.reschedule(context)
        PollJobService.ensurePeriodic(context)
        PollJobService.requestNow(context)
    }

    private companion object {
        val HANDLED_ACTIONS = setOf(
            Intent.ACTION_BOOT_COMPLETED,
            Intent.ACTION_MY_PACKAGE_REPLACED,
            Intent.ACTION_TIME_CHANGED,
            Intent.ACTION_TIMEZONE_CHANGED,
            "android.app.action.SCHEDULE_EXACT_ALARM_PERMISSION_STATE_CHANGED",
        )
    }
}
