package app.pottytrainer

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent

/** Receives the scheduled alarm, speaks the reminder and arms the next one. */
class AlarmReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != ReminderScheduler.ACTION_FIRE) return
        val scheduledAt = intent.getLongExtra(ReminderScheduler.EXTRA_TRIGGER_AT, 0L)
        // Arm the following reminder first, so a failure below can't break the chain.
        ReminderScheduler.reschedule(context, maxOf(System.currentTimeMillis(), scheduledAt))
        if (ScheduleStore(context).masterEnabled) {
            AnnouncementService.start(context)
        }
    }
}

/** Re-arms the schedule after reboot, app update, clock/timezone or permission changes. */
class SystemEventReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action !in HANDLED_ACTIONS) return
        ReminderScheduler.reschedule(context)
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
