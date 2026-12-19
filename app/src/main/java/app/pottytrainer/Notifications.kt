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

    const val ID_ANNOUNCEMENT = 1001
    const val ID_FALLBACK = 1002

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
    }

    fun build(context: Context, channel: String): Notification {
        ensureChannels(context)
        val open = PendingIntent.getActivity(
            context, 0,
            Intent(context, MainActivity::class.java),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        return Notification.Builder(context, channel)
            .setSmallIcon(R.drawable.ic_notification)
            .setContentTitle(context.getString(R.string.app_name))
            .setContentText(context.getString(R.string.announcement))
            .setCategory(Notification.CATEGORY_REMINDER)
            .setContentIntent(open)
            .setAutoCancel(true)
            .setShowWhen(true)
            .build()
    }

    /** Posts a regular (sounding) notification when we can't speak. */
    fun postFallback(context: Context) {
        val nm = context.getSystemService(NotificationManager::class.java)
        runCatching { nm.notify(ID_FALLBACK, build(context, CHANNEL_FALLBACK)) }
    }
}
