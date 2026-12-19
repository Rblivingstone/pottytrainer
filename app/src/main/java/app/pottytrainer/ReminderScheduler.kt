package app.pottytrainer

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.os.Build
import java.time.Instant
import java.time.ZoneId
import java.time.ZonedDateTime

/**
 * Keeps exactly one alarm armed: the next upcoming reminder. Each time it fires
 * the receiver announces and arms the following one.
 */
object ReminderScheduler {
    const val ACTION_FIRE = "app.pottytrainer.action.FIRE"
    const val EXTRA_TRIGGER_AT = "trigger_at"
    private const val REQUEST_CODE = 1

    fun canScheduleExact(context: Context): Boolean {
        val am = context.getSystemService(AlarmManager::class.java)
        return Build.VERSION.SDK_INT < Build.VERSION_CODES.S || am.canScheduleExactAlarms()
    }

    /**
     * Arms the next reminder strictly after [afterMillis] (defaults to now),
     * or cancels the alarm when nothing is enabled.
     */
    fun reschedule(context: Context, afterMillis: Long = System.currentTimeMillis()) {
        val store = ScheduleStore(context)
        val am = context.getSystemService(AlarmManager::class.java)
        val pending = firePendingIntent(context, 0L)
        am.cancel(pending)

        val next = if (store.masterEnabled) {
            val after = ZonedDateTime.ofInstant(Instant.ofEpochMilli(afterMillis), ZoneId.systemDefault())
            Schedule.nextTrigger(store.reminders(), after)
        } else {
            null
        }

        if (next == null) {
            store.nextTriggerMillis = 0L
            return
        }

        val at = next.toInstant().toEpochMilli()
        val operation = firePendingIntent(context, at)
        if (canScheduleExact(context)) {
            // setAlarmClock is the most reliable way to fire on time in Doze.
            val show = PendingIntent.getActivity(
                context, 0,
                Intent(context, MainActivity::class.java),
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
            )
            am.setAlarmClock(AlarmManager.AlarmClockInfo(at, show), operation)
        } else {
            am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, operation)
        }
        store.nextTriggerMillis = at
    }

    private fun firePendingIntent(context: Context, triggerAt: Long): PendingIntent {
        val intent = Intent(context, AlarmReceiver::class.java)
            .setAction(ACTION_FIRE)
            .putExtra(EXTRA_TRIGGER_AT, triggerAt)
        return PendingIntent.getBroadcast(
            context, REQUEST_CODE, intent,
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
    }
}
