package app.pottytrainer

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.util.UUID

enum class EventType(val apiName: String, val labelRes: Int) {
    MEAL_SMALL("meal_small", R.string.log_meal_small),
    MEAL_MEDIUM("meal_medium", R.string.log_meal_medium),
    MEAL_LARGE("meal_large", R.string.log_meal_large),
    SNACK("snack", R.string.log_snack),
    DRINK("drink", R.string.log_drink),
    BOWEL_MOVEMENT("bowel_movement", R.string.log_bm);

    companion object {
        fun fromApi(name: String): EventType? = values().firstOrNull { it.apiName == name }
    }
}

data class LoggedEvent(val id: String, val type: EventType, val occurredAt: Long, val synced: Boolean)

/** A change waiting to be sent to the server. Sent in order; PUT/DELETE are idempotent. */
data class PendingOp(val kind: Kind, val eventId: String, val type: EventType?, val occurredAt: Long) {
    enum class Kind { PUT, DELETE }
}

/**
 * Local record of events logged on this phone plus an outbox of changes for the
 * server. Everything is kept in app-private storage, so logging works offline
 * and syncs once the server is reachable.
 */
class EventLog(context: Context) {
    private val prefs = context.applicationContext.getSharedPreferences("event_log", Context.MODE_PRIVATE)

    fun recent(): List<LoggedEvent> = synchronized(LOCK) { readRecent() }

    fun pending(): List<PendingOp> = synchronized(LOCK) { readOps() }

    /** Time of the most recent bowel movement logged on this phone, or 0. */
    fun lastBowelMovementAt(): Long =
        recent().filter { it.type == EventType.BOWEL_MOVEMENT }.maxOfOrNull { it.occurredAt } ?: 0L

    fun log(type: EventType, at: Long = System.currentTimeMillis()): LoggedEvent = synchronized(LOCK) {
        val e = LoggedEvent(UUID.randomUUID().toString(), type, at, synced = false)
        writeRecent(readRecent() + e)
        writeOps(readOps() + PendingOp(PendingOp.Kind.PUT, e.id, type, at))
        e
    }

    fun delete(id: String) = synchronized(LOCK) {
        writeRecent(readRecent().filterNot { it.id == id })
        val ops = readOps()
        val unsentPut = ops.any { it.eventId == id && it.kind == PendingOp.Kind.PUT }
        // If the server never saw it, just drop it from the outbox.
        writeOps(
            if (unsentPut) ops.filterNot { it.eventId == id }
            else ops + PendingOp(PendingOp.Kind.DELETE, id, null, 0L)
        )
    }

    /** Called after the server acknowledged [op]. */
    fun markSent(op: PendingOp) = synchronized(LOCK) {
        writeOps(readOps().filterNot { it == op })
        if (op.kind == PendingOp.Kind.PUT) {
            writeRecent(readRecent().map { if (it.id == op.eventId) it.copy(synced = true) else it })
        }
    }

    private fun readRecent(): List<LoggedEvent> {
        val arr = JSONArray(prefs.getString(KEY_RECENT, "[]"))
        return (0 until arr.length()).mapNotNull { i ->
            val o = arr.getJSONObject(i)
            val type = EventType.fromApi(o.getString("type")) ?: return@mapNotNull null
            LoggedEvent(o.getString("id"), type, o.getLong("at"), o.optBoolean("synced"))
        }
    }

    private fun writeRecent(events: List<LoggedEvent>) {
        val cutoff = System.currentTimeMillis() - KEEP_MS
        val arr = JSONArray()
        events.filter { it.occurredAt >= cutoff }.sortedBy { it.occurredAt }.forEach {
            arr.put(JSONObject().put("id", it.id).put("type", it.type.apiName).put("at", it.occurredAt).put("synced", it.synced))
        }
        prefs.edit().putString(KEY_RECENT, arr.toString()).apply()
    }

    private fun readOps(): List<PendingOp> {
        val arr = JSONArray(prefs.getString(KEY_OPS, "[]"))
        return (0 until arr.length()).map { i ->
            val o = arr.getJSONObject(i)
            PendingOp(
                PendingOp.Kind.valueOf(o.getString("kind")),
                o.getString("id"),
                o.optString("type").takeIf { it.isNotEmpty() }?.let(EventType::fromApi),
                o.optLong("at"),
            )
        }
    }

    private fun writeOps(ops: List<PendingOp>) {
        val arr = JSONArray()
        ops.forEach {
            arr.put(
                JSONObject().put("kind", it.kind.name).put("id", it.eventId)
                    .put("type", it.type?.apiName ?: "").put("at", it.occurredAt)
            )
        }
        prefs.edit().putString(KEY_OPS, arr.toString()).commit()
    }

    private companion object {
        val LOCK = Any()
        const val KEY_RECENT = "recent"
        const val KEY_OPS = "ops"
        const val KEEP_MS = 7L * 24 * 3600 * 1000
    }
}
