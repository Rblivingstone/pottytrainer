package app.pottytrainer.watch

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent

object Notifications {
    /** Shown on screen while (and after) "I need to go potty" plays. The service vibrates itself. */
    const val CHANNEL_ALERT = "spoken_alert"
    /** Silent heads-up: a bowel movement is likely within the hour. */
    const val CHANNEL_HEADS_UP = "heads_up"

    const val ID_ALERT = 1
    private const val ID_HEADS_UP = 2

    fun ensureChannels(context: Context) {
        val nm = context.getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(
            NotificationChannel(CHANNEL_ALERT, context.getString(R.string.channel_alert), NotificationManager.IMPORTANCE_HIGH)
                .apply {
                    setSound(null, null)
                    enableVibration(false)
                },
        )
        nm.createNotificationChannel(
            NotificationChannel(CHANNEL_HEADS_UP, context.getString(R.string.channel_heads_up), NotificationManager.IMPORTANCE_LOW)
                .apply {
                    setSound(null, null)
                    enableVibration(false)
                },
        )
    }

    fun build(context: Context, channel: String, text: String): Notification {
        ensureChannels(context)
        val open = PendingIntent.getActivity(
            context, 0, Intent(context, WatchActivity::class.java),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        return Notification.Builder(context, channel)
            .setSmallIcon(R.drawable.ic_notification)
            .setContentTitle(text)
            .setContentIntent(open)
            .setAutoCancel(true)
            .setCategory(if (channel == CHANNEL_ALERT) Notification.CATEGORY_ALARM else Notification.CATEGORY_STATUS)
            .build()
    }

    fun postHeadsUp(context: Context) = post(context, ID_HEADS_UP, CHANNEL_HEADS_UP, context.getString(R.string.alert_likely))

    fun postAlert(context: Context) = post(context, ID_ALERT, CHANNEL_ALERT, context.getString(R.string.announcement))

    private fun post(context: Context, id: Int, channel: String, text: String) {
        val nm = context.getSystemService(NotificationManager::class.java)
        if (!nm.areNotificationsEnabled()) return
        nm.notify(id, build(context, channel, text))
    }
}
