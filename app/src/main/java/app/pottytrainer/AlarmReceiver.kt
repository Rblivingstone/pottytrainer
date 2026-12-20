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
            ForecastScheduler.ACTION_HIGH -> {
                if (ForecastScheduler.onAlertFired(context, ForecastScheduler.ACTION_HIGH)) {
                    AnnouncementService.start(context, context.getString(R.string.alert_high))
                }
                ForecastScheduler.reschedule(context)
            }
            ForecastScheduler.ACTION_LIKELY -> {
                if (ForecastScheduler.onAlertFired(context, ForecastScheduler.ACTION_LIKELY)) {
                    Notifications.postHeadsUp(context)
                }
                ForecastScheduler.reschedule(context)
            }
        }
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
