package app.pottytrainer

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject

/**
 * Persists the schedule in app-private SharedPreferences. Nothing ever leaves
 * the device: backups and device-transfer are disabled in the manifest.
 */
class ScheduleStore(context: Context) {
    private val prefs = context.applicationContext
        .getSharedPreferences("schedule", Context.MODE_PRIVATE)

    var masterEnabled: Boolean
        get() = prefs.getBoolean(KEY_ENABLED, true)
        set(value) = prefs.edit().putBoolean(KEY_ENABLED, value).apply()

    /** Epoch millis of the currently armed alarm, or 0 when none. */
    var nextTriggerMillis: Long
        get() = prefs.getLong(KEY_NEXT, 0L)
        set(value) = prefs.edit().putLong(KEY_NEXT, value).apply()

    var notificationPermissionAsked: Boolean
        get() = prefs.getBoolean(KEY_ASKED_NOTIF, false)
        set(value) = prefs.edit().putBoolean(KEY_ASKED_NOTIF, value).apply()

    fun reminders(): List<Reminder> {
        val raw = prefs.getString(KEY_REMINDERS, null) ?: return emptyList()
        return try {
            val arr = JSONArray(raw)
            (0 until arr.length()).mapNotNull { i ->
                val o = arr.getJSONObject(i)
                runCatching {
                    Reminder(
                        id = o.getLong("id"),
                        hour = o.getInt("h"),
                        minute = o.getInt("m"),
                        days = Reminder.maskToDays(o.getInt("d")),
                        enabled = o.optBoolean("e", true),
                    )
                }.getOrNull()
            }.sortedBy { it.minuteOfDay }
        } catch (e: Exception) {
            emptyList()
        }
    }

    fun save(reminders: List<Reminder>) {
        val arr = JSONArray()
        reminders.sortedBy { it.minuteOfDay }.forEach { r ->
            arr.put(
                JSONObject()
                    .put("id", r.id)
                    .put("h", r.hour)
                    .put("m", r.minute)
                    .put("d", Reminder.daysToMask(r.days))
                    .put("e", r.enabled)
            )
        }
        prefs.edit().putString(KEY_REMINDERS, arr.toString()).apply()
    }

    fun newId(): Long {
        val id = prefs.getLong(KEY_NEXT_ID, 1L)
        prefs.edit().putLong(KEY_NEXT_ID, id + 1).apply()
        return id
    }

    private companion object {
        const val KEY_ENABLED = "enabled"
        const val KEY_REMINDERS = "reminders"
        const val KEY_NEXT = "next_trigger"
        const val KEY_NEXT_ID = "next_id"
        const val KEY_ASKED_NOTIF = "asked_notif"
    }
}
