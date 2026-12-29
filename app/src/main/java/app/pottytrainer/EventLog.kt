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
    BOWEL_MOVEMENT("bowel_movement", R.string.log_bm),
    URINATION("urination", R.string.log_pee),
    ACCIDENT_URINE("accident_urine", R.string.log_accident_pee),
    ACCIDENT_BM("accident_bm", R.string.log_accident_bm),
    LAXATIVE("laxative", R.string.log_laxative),
    CLEANOUT_START("cleanout_start", R.string.log_cleanout_start),
    CLEANOUT_END("cleanout_end", R.string.log_cleanout_end);

    /** A poop accident is still a bowel movement, so it counts for the forecast. */
    val isBowelMovement: Boolean get() = this == BOWEL_MOVEMENT || this == ACCIDENT_BM
    val isAccident: Boolean get() = this == ACCIDENT_URINE || this == ACCIDENT_BM

    /** Laxative doses and clean-out start/end entries. */
    val isCleanout: Boolean get() = this == LAXATIVE || this == CLEANOUT_START || this == CLEANOUT_END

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
 * The shared log, as this phone sees it: the last copy downloaded from the
 * server (which everyone connected to it writes to), overlaid with this
 * phone's changes that haven't reached the server yet. Logging and deleting
 * work offline; the outbox is sent on the next sync.
 */
class EventLog(context: Context) {
    private val prefs = context.applicationContext.getSharedPreferences("event_log", Context.MODE_PRIVATE)

    /** Everyone's events from the last [WINDOW_MS], newest last. */
    fun recent(): List<LoggedEvent> = synchronized(LOCK) { merge(readServer(), readOps()) }

    fun pending(): List<PendingOp> = synchronized(LOCK) { readOps() }

    /** Time of the most recent bowel movement logged by anyone, or 0. */
    fun lastBowelMovementAt(): Long =
        recent().filter { it.type.isBowelMovement }.maxOfOrNull { it.occurredAt } ?: 0L

    /**
     * Everyone's events: this phone's copy of the last [WINDOW_MS], plus
     * [older] events fetched from the server, with unsent changes applied.
     */
    fun withOlder(older: List<LoggedEvent>): List<LoggedEvent> = synchronized(LOCK) {
        val local = readServer()
        val localIds = local.mapTo(HashSet()) { it.id }
        merge(local + older.filterNot { it.id in localIds }, readOps())
    }

    fun log(type: EventType, at: Long = System.currentTimeMillis()): LoggedEvent = synchronized(LOCK) {
        val id = UUID.randomUUID().toString()
        writeOps(readOps() + PendingOp(PendingOp.Kind.PUT, id, type, at))
        LoggedEvent(id, type, at, synced = false)
    }

    /** Changes an existing event's type and/or time, for everyone. */
    fun edit(id: String, type: EventType, at: Long): LoggedEvent = synchronized(LOCK) {
        // An earlier unsent change to the same event is superseded by this one.
        val ops = readOps().filterNot { it.eventId == id && it.kind == PendingOp.Kind.PUT }
        writeOps(ops + PendingOp(PendingOp.Kind.PUT, id, type, at))
        LoggedEvent(id, type, at, synced = false)
    }

    /** Deletes an event for everyone (whoever logged it). */
    fun delete(id: String) = synchronized(LOCK) {
        val ops = readOps()
        val unsentPut = ops.any { it.eventId == id && it.kind == PendingOp.Kind.PUT }
        val onServer = readServer().any { it.id == id }
        // Drop any unsent create; only tell the server if it may have the event.
        val remaining = ops.filterNot { it.eventId == id }
        writeOps(if (onServer || !unsentPut) remaining + PendingOp(PendingOp.Kind.DELETE, id, null, 0L) else remaining)
    }

    /** Called after the server acknowledged [op]: move it from the outbox into the server copy. */
    fun markSent(op: PendingOp) = synchronized(LOCK) {
        writeOps(readOps().filterNot { it == op })
        val server = readServer().filterNot { it.id == op.eventId }
        writeServer(
            if (op.kind == PendingOp.Kind.PUT && op.type != null)
                server + LoggedEvent(op.eventId, op.type, op.occurredAt, synced = true)
            else server
        )
    }

    /** Replaces the server copy with a fresh download covering the last [WINDOW_MS]. */
    fun replaceServerEvents(events: List<LoggedEvent>) = synchronized(LOCK) {
        writeServer(events.map { it.copy(synced = true) })
    }

    private fun readServer(): List<LoggedEvent> = decode(prefs.getString(KEY_SERVER, "[]")!!)

    private fun writeServer(events: List<LoggedEvent>) {
        val cutoff = System.currentTimeMillis() - WINDOW_MS
        prefs.edit().putString(KEY_SERVER, encode(events.filter { it.occurredAt >= cutoff })).commit()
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

    companion object {
        /** How much history each phone keeps a copy of. */
        const val WINDOW_MS = 7L * 24 * 3600 * 1000
        private val LOCK = Any()
        private const val KEY_SERVER = "server_events"
        private const val KEY_OPS = "ops"

        /** Server copy + unsent local changes (pure; unit-tested). */
        fun merge(server: List<LoggedEvent>, ops: List<PendingOp>): List<LoggedEvent> {
            val byId = LinkedHashMap<String, LoggedEvent>()
            server.forEach { byId[it.id] = it.copy(synced = true) }
            for (op in ops) {
                when (op.kind) {
                    PendingOp.Kind.PUT -> if (op.type != null) {
                        byId[op.eventId] = LoggedEvent(op.eventId, op.type, op.occurredAt, synced = false)
                    }
                    PendingOp.Kind.DELETE -> byId.remove(op.eventId)
                }
            }
            return byId.values.sortedBy { it.occurredAt }
        }

        private fun encode(events: List<LoggedEvent>): String {
            val arr = JSONArray()
            events.sortedBy { it.occurredAt }.forEach {
                arr.put(JSONObject().put("id", it.id).put("type", it.type.apiName).put("at", it.occurredAt))
            }
            return arr.toString()
        }

        private fun decode(json: String): List<LoggedEvent> {
            val arr = JSONArray(json)
            return (0 until arr.length()).mapNotNull { i ->
                val o = arr.getJSONObject(i)
                val type = EventType.fromApi(o.getString("type")) ?: return@mapNotNull null
                LoggedEvent(o.getString("id"), type, o.getLong("at"), synced = true)
            }
        }
    }
}
