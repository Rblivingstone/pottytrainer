package app.pottytrainer

import android.app.Activity
import android.content.SharedPreferences
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.AdapterView
import android.widget.ArrayAdapter
import android.widget.BaseAdapter
import android.widget.Button
import android.widget.ListView
import android.widget.Spinner
import android.widget.TextView
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle

/** Everyone's full history, by day, with tap-to-edit. */
class LogActivity : Activity() {
    private val main = Handler(Looper.getMainLooper())
    private lateinit var eventLog: EventLog
    private lateinit var listView: ListView
    private lateinit var footer: Button
    private lateinit var emptyText: TextView
    private val adapter by lazy { Adapter() }

    /** Entries older than this phone's 7-day copy, fetched from the server on request. */
    private val older = mutableListOf<LoggedEvent>()
    private var olderExhausted = false
    private var loading = false
    private var filter = LogFilter.ALL

    private val prefsListener = SharedPreferences.OnSharedPreferenceChangeListener { _, _ -> refresh() }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_log)
        actionBar?.setDisplayHomeAsUpEnabled(true)
        eventLog = EventLog(this)
        listView = findViewById(R.id.log_list)
        emptyText = findViewById(R.id.log_empty)

        footer = layoutInflater.inflate(R.layout.log_footer, listView, false) as Button
        footer.setOnClickListener { loadOlder() }
        listView.addFooterView(footer, null, false)
        listView.adapter = adapter
        listView.onItemClickListener = AdapterView.OnItemClickListener { _, _, position, _ ->
            (adapter.getItem(position) as? Row.Entry)?.let { edit(it.event) }
        }

        val filterSpinner = findViewById<Spinner>(R.id.log_filter)
        filterSpinner.adapter = ArrayAdapter(
            this, android.R.layout.simple_spinner_dropdown_item, LogFilter.values().map { getString(it.labelRes) },
        )
        filterSpinner.onItemSelectedListener = object : AdapterView.OnItemSelectedListener {
            override fun onItemSelected(parent: AdapterView<*>?, view: View?, position: Int, id: Long) {
                filter = LogFilter.values()[position]
                refresh()
            }
            override fun onNothingSelected(parent: AdapterView<*>?) = Unit
        }
        findViewById<Button>(R.id.log_add).setOnClickListener { edit(null) }
    }

    override fun onResume() {
        super.onResume()
        getSharedPreferences("event_log", MODE_PRIVATE).registerOnSharedPreferenceChangeListener(prefsListener)
        SyncJobService.requestSync(this)
        refresh()
    }

    override fun onPause() {
        getSharedPreferences("event_log", MODE_PRIVATE).unregisterOnSharedPreferenceChangeListener(prefsListener)
        super.onPause()
    }

    override fun onNavigateUp(): Boolean {
        finish()
        return true
    }

    private fun edit(event: LoggedEvent?) {
        EventEditor.show(this, event) { saved, deletedId ->
            // Keep the fetched older entries in step: this phone only stores the last 7 days.
            val id = saved?.id ?: deletedId
            val i = older.indexOfFirst { it.id == id }
            if (i >= 0) {
                if (saved != null) older[i] = saved.copy(synced = true) else older.removeAt(i)
            }
            refresh()
        }
    }

    private fun loadOlder() {
        val config = ServerConfig(this)
        if (loading || !config.isConfigured) return
        loading = true
        footer.setText(R.string.log_loading)
        val before = (eventLog.withOlder(older).minOfOrNull { it.occurredAt } ?: System.currentTimeMillis())
            .coerceAtMost(System.currentTimeMillis() - EventLog.WINDOW_MS + 1)
        val (url, token) = config.baseUrl to config.token
        Thread {
            val page = runCatching { ApiClient(url, token).listEvents(since = null, until = before, limit = PAGE) }
            main.post {
                if (isDestroyed) return@post
                loading = false
                page.onSuccess {
                    val known = older.mapTo(HashSet()) { e -> e.id }
                    older += it.filterNot { e -> e.id in known }
                    if (it.size < PAGE) olderExhausted = true
                }
                refresh(failed = page.isFailure)
            }
        }.start()
    }

    private fun refresh(failed: Boolean = false) {
        val all = eventLog.withOlder(older)
        val rows = mutableListOf<Row>()
        for ((day, events) in LogStats.byDay(all)) {
            val shown = events.filter { filter.matches(it.type) }
            if (shown.isEmpty()) continue
            rows += Row.Day(day, LogStats.counts(events))
            shown.forEach { rows += Row.Entry(it) }
        }
        adapter.rows = rows
        adapter.notifyDataSetChanged()
        emptyText.visibility = if (rows.isEmpty()) View.VISIBLE else View.GONE

        val configured = ServerConfig(this).isConfigured
        footer.visibility = if (configured && !olderExhausted) View.VISIBLE else View.GONE
        footer.isEnabled = !loading
        footer.setText(
            when {
                loading -> R.string.log_loading
                failed -> R.string.log_load_failed
                else -> R.string.log_load_older
            },
        )
    }

    private sealed interface Row {
        data class Day(val date: LocalDate, val counts: DayCounts) : Row
        data class Entry(val event: LoggedEvent) : Row
    }

    private inner class Adapter : BaseAdapter() {
        var rows: List<Row> = emptyList()
        private val inflater by lazy { LayoutInflater.from(this@LogActivity) }
        private val dateFormat = DateTimeFormatter.ofLocalizedDate(FormatStyle.FULL)
        private val timeFormat by lazy { android.text.format.DateFormat.getTimeFormat(this@LogActivity) }

        override fun getCount() = rows.size
        override fun getItem(position: Int) = rows[position]
        override fun getItemId(position: Int) = position.toLong()
        override fun getViewTypeCount() = 2
        override fun getItemViewType(position: Int) = if (rows[position] is Row.Day) 0 else 1
        override fun isEnabled(position: Int) = rows[position] is Row.Entry
        override fun areAllItemsEnabled() = false

        override fun getView(position: Int, convertView: View?, parent: ViewGroup): View =
            when (val row = rows[position]) {
                is Row.Day -> {
                    val v = convertView ?: inflater.inflate(R.layout.item_log_day, parent, false)
                    val today = LocalDate.now()
                    v.findViewById<TextView>(R.id.day_title).text = when (row.date) {
                        today -> getString(R.string.log_today)
                        today.minusDays(1) -> getString(R.string.log_yesterday)
                        else -> row.date.format(dateFormat)
                    }
                    v.findViewById<TextView>(R.id.day_counts).text = countsText(this@LogActivity, row.counts)
                    v
                }
                is Row.Entry -> {
                    val v = convertView ?: inflater.inflate(R.layout.item_log_entry, parent, false)
                    val e = row.event
                    v.findViewById<TextView>(R.id.entry_label).setText(e.type.labelRes)
                    v.findViewById<TextView>(R.id.entry_time).text = timeFormat.format(java.util.Date(e.occurredAt))
                    v.findViewById<View>(R.id.entry_accident).visibility = if (e.type.isAccident) View.VISIBLE else View.INVISIBLE
                    v.findViewById<View>(R.id.entry_unsent).visibility = if (e.synced) View.GONE else View.VISIBLE
                    v
                }
            }
    }

    companion object {
        private const val PAGE = 500

        /** "3 pee · 1 BM · 1 accident" (shared with the main screen). */
        fun countsText(activity: Activity, c: DayCounts): String = activity.getString(
            R.string.counts_format,
            activity.resources.getQuantityString(R.plurals.counts_pee, c.pee, c.pee),
            activity.resources.getQuantityString(R.plurals.counts_bm, c.bm, c.bm),
            activity.resources.getQuantityString(R.plurals.counts_accidents, c.accidents, c.accidents),
        )
    }
}
