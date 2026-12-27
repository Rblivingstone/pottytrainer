package app.pottytrainer

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent

object Notifications {
    /** Quiet channel used while (and after) the reminder is spoken aloud. */
    const val CHANNEL_SPOKEN = "spoken_reminder"
    /** Loud fallback channel, used only when speech is unavailable. */
    const val CHANNEL_FALLBACK = "fallback_reminder"
    /** Silent heads-up that a bowel movement is likely within the hour. */
    const val CHANNEL_HEADS_UP = "heads_up"
    /** Advice for caregivers, e.g. signs of constipation. */
    const val CHANNEL_CARE = "caregiver_advice"

    const val ID_ANNOUNCEMENT = 1001
    const val ID_FALLBACK = 1002
    const val ID_HEADS_UP = 1003
    const val ID_CONSTIPATION = 1004

    fun ensureChannels(context: Context) {
        val nm = context.getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(
            NotificationChannel(
                CHANNEL_SPOKEN,
                context.getString(R.string.channel_spoken),
                NotificationManager.IMPORTANCE_LOW,
            ).apply { description = context.getString(R.string.channel_spoken_desc) }
        )
        nm.createNotificationChannel(
            NotificationChannel(
                CHANNEL_FALLBACK,
                context.getString(R.string.channel_fallback),
                NotificationManager.IMPORTANCE_HIGH,
            ).apply { description = context.getString(R.string.channel_fallback_desc) }
        )
        nm.createNotificationChannel(
            NotificationChannel(
                CHANNEL_HEADS_UP,
                context.getString(R.string.channel_heads_up),
                NotificationManager.IMPORTANCE_LOW, // shown, but never makes a sound
            ).apply { description = context.getString(R.string.channel_heads_up_desc) }
        )
        nm.createNotificationChannel(
            NotificationChannel(
                CHANNEL_CARE,
                context.getString(R.string.channel_care),
                NotificationManager.IMPORTANCE_DEFAULT,
            ).apply { description = context.getString(R.string.channel_care_desc) }
        )
    }

    fun build(context: Context, channel: String, text: String = context.getString(R.string.announcement)): Notification {
        ensureChannels(context)
        val open = PendingIntent.getActivity(
            context, 0,
            Intent(context, MainActivity::class.java),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        return Notification.Builder(context, channel)
            .setSmallIcon(R.drawable.ic_notification)
            .setContentTitle(context.getString(R.string.app_name))
            .setContentText(text)
            .setStyle(Notification.BigTextStyle().bigText(text))
            .setCategory(Notification.CATEGORY_REMINDER)
            .setContentIntent(open)
            .setAutoCancel(true)
            .setShowWhen(true)
            .build()
    }

    /** Posts a regular (sounding) notification when we can't speak. */
    fun postFallback(context: Context, text: String = context.getString(R.string.announcement)) {
        val nm = context.getSystemService(NotificationManager::class.java)
        runCatching { nm.notify(ID_FALLBACK, build(context, CHANNEL_FALLBACK, text)) }
    }

    /** Caregiver advice: signs of constipation, a clean-out may be needed. */
    fun postConstipation(context: Context, reasons: List<String>) {
        val nm = context.getSystemService(NotificationManager::class.java)
        val text = context.getString(R.string.constipation_body, reasons.joinToString(" "))
        val n = Notification.Builder(context, CHANNEL_CARE).also { ensureChannels(context) }
            .setSmallIcon(R.drawable.ic_notification)
            .setContentTitle(context.getString(R.string.constipation_title))
            .setContentText(text)
            .setStyle(Notification.BigTextStyle().bigText(text))
            .setCategory(Notification.CATEGORY_RECOMMENDATION)
            .setContentIntent(
                PendingIntent.getActivity(
                    context, 1, Intent(context, MainActivity::class.java),
                    PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
                )
            )
            .setAutoCancel(true)
            .setShowWhen(true)
            .build()
        runCatching { nm.notify(ID_CONSTIPATION, n) }
    }

    fun cancelConstipation(context: Context) {
        context.getSystemService(NotificationManager::class.java).cancel(ID_CONSTIPATION)
    }

    /** Silent notification: a bowel movement is likely within the next hour. */
    fun postHeadsUp(context: Context) {
        val nm = context.getSystemService(NotificationManager::class.java)
        runCatching {
            nm.notify(ID_HEADS_UP, build(context, CHANNEL_HEADS_UP, context.getString(R.string.alert_likely)))
        }
    }
}
