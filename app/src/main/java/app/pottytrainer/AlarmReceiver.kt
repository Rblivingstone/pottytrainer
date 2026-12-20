package app.pottytrainer

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent

/** Receives scheduled and forecast alarms. */
class AlarmReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        when (intent.action) {
            ReminderScheduler.ACTION_FIRE -> {
                val scheduledAt = intent.getLongExtra(ReminderScheduler.EXTRA_TRIGGER_AT, 0L)
                // Arm the following reminder first, so a failure below can't break the chain.
                ReminderScheduler.reschedule(context, maxOf(System.currentTimeMillis(), scheduledAt))
                if (ScheduleStore(context).masterEnabled) {
                    AnnouncementService.start(context)
                }
            }
            ForecastScheduler.ACTION_HIGH, ForecastScheduler.ACTION_LIKELY -> {
                // Someone else may have logged a bowel movement (or a meal) since
                // our last sync: ask the server before alerting.
                val action = intent.action!!
                val result = goAsync()
                Thread {
                    try {
                        onForecastAlarm(context.applicationContext, action)
                    } finally {
                        result.finish()
                    }
                }.start()
            }
        }
    }

    private fun onForecastAlarm(context: Context, action: String) {
        val now = System.currentTimeMillis()
        val fresh = SyncManager.quickForecast(context)
        val refreshedAt = fresh?.let {
            if (action == ForecastScheduler.ACTION_HIGH) it.highAlertAt else it.likelyAlertAt
        }
        val due = ForecastScheduler.stillDue(refreshed = fresh != null, refreshedAlertAt = refreshedAt, now = now)
        if (due && ForecastScheduler.onAlertFired(context, action)) {
            if (action == ForecastScheduler.ACTION_HIGH) {
                AnnouncementService.start(context, context.getString(R.string.alert_high))
            } else {
                Notifications.postHeadsUp(context)
            }
        }
        // Store the refreshed forecast (re-arming at the new times), or re-arm from the old one.
        if (fresh != null) ForecastScheduler.apply(context, fresh) else ForecastScheduler.reschedule(context)
    }
}

/** Re-arms everything after reboot, app update, clock/timezone or permission changes. */
class SystemEventReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action !in HANDLED_ACTIONS) return
        ReminderScheduler.reschedule(context)
        ForecastScheduler.reschedule(context)
        SyncJobService.requestSync(context)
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
