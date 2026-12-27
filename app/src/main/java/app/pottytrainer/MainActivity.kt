package app.pottytrainer

import android.Manifest
import android.app.Activity
import android.app.AlertDialog
import android.app.TimePickerDialog
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.text.format.DateFormat
import android.view.LayoutInflater
import android.view.Menu
import android.view.MenuItem
import android.view.View
import android.widget.Button
import android.widget.CheckBox
import android.widget.EditText
import android.widget.ImageButton
import android.widget.LinearLayout
import android.widget.RadioButton
import android.widget.Switch
import android.widget.TextView
import android.widget.Toast
import java.time.DayOfWeek
import java.time.Instant
import java.time.LocalTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.TextStyle
import java.time.temporal.WeekFields
import java.util.Locale

class MainActivity : Activity() {

    private lateinit var store: ScheduleStore
    private lateinit var masterSwitch: Switch
    private lateinit var statusText: TextView
    private lateinit var list: LinearLayout
    private lateinit var emptyText: TextView
    private lateinit var exactWarning: View
    private lateinit var notifWarning: View
    private lateinit var recentList: LinearLayout
    private lateinit var smartStatus: TextView
    private lateinit var eventLog: EventLog
    private lateinit var forecastSection: View
    private lateinit var forecastCaption: TextView
    private lateinit var forecastChart: ForecastChartView

    // While the screen is open, sync about once a minute so everyone's entries show up.
    private val uiHandler = android.os.Handler(android.os.Looper.getMainLooper())
    private val syncExecutor = java.util.concurrent.Executors.newSingleThreadExecutor()
    private val syncRunning = java.util.concurrent.atomic.AtomicBoolean(false)
    private val liveSync = object : Runnable {
        override fun run() {
            syncNow()
            uiHandler.postDelayed(this, LIVE_SYNC_MS)
        }
    }

    // Redraw when a sync delivers a new forecast (callbacks arrive on the main thread).
    private val forecastListener = android.content.SharedPreferences.OnSharedPreferenceChangeListener { _, _ ->
        render()
    }

    private val logButtons = mapOf(
        R.id.log_meal_small to EventType.MEAL_SMALL,
        R.id.log_meal_medium to EventType.MEAL_MEDIUM,
        R.id.log_meal_large to EventType.MEAL_LARGE,
        R.id.log_snack to EventType.SNACK,
        R.id.log_drink to EventType.DRINK,
        R.id.log_bm to EventType.BOWEL_MOVEMENT,
        R.id.log_pee to EventType.URINATION,
        R.id.log_accident_pee to EventType.ACCIDENT_URINE,
        R.id.log_accident_bm to EventType.ACCIDENT_BM,
    )

    private val locale: Locale get() = Locale.getDefault()

    /** Weekdays in the order the user's locale expects (e.g. Sunday-first in the US). */
    private val orderedDays: List<DayOfWeek>
        get() {
            val first = WeekFields.of(locale).firstDayOfWeek
            return (0L until 7L).map { first.plus(it) }
        }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)
        store = ScheduleStore(this)
        eventLog = EventLog(this)
        Notifications.ensureChannels(this)

        masterSwitch = findViewById(R.id.master_switch)
        statusText = findViewById(R.id.status_text)
        list = findViewById(R.id.reminder_list)
        emptyText = findViewById(R.id.empty_text)
        exactWarning = findViewById(R.id.exact_warning)
        notifWarning = findViewById(R.id.notif_warning)
        recentList = findViewById(R.id.recent_list)
        smartStatus = findViewById(R.id.smart_status)
        forecastSection = findViewById(R.id.forecast_section)
        forecastCaption = findViewById(R.id.forecast_caption)
        forecastChart = findViewById(R.id.forecast_chart)

        for ((id, type) in logButtons) {
            findViewById<Button>(id).setOnClickListener { logEvent(type) }
        }
        smartStatus.setOnClickListener {
            if (!ServerConfig(this).isConfigured) startActivity(Intent(this, SettingsActivity::class.java))
        }

        masterSwitch.setOnCheckedChangeListener { _, checked ->
            if (store.masterEnabled != checked) {
                store.masterEnabled = checked
                applyChanges()
            }
        }
        findViewById<Button>(R.id.open_log).setOnClickListener {
            startActivity(Intent(this, LogActivity::class.java))
        }
        findViewById<Button>(R.id.open_report).setOnClickListener {
            startActivity(Intent(this, ReportActivity::class.java))
        }
        findViewById<Button>(R.id.cleanout_laxative).setOnClickListener { logEvent(EventType.LAXATIVE) }
        findViewById<Button>(R.id.cleanout_end).setOnClickListener { confirmEndCleanout() }
        findViewById<Button>(R.id.constipation_start).setOnClickListener { confirmStartCleanout() }
        findViewById<Button>(R.id.constipation_dismiss).setOnClickListener {
            CareAdvice.snooze(this)
            render()
        }
        findViewById<Button>(R.id.add_button).setOnClickListener { showReminderDialog(null) }
        findViewById<Button>(R.id.test_button).setOnClickListener { AnnouncementService.start(this) }
        findViewById<Button>(R.id.exact_fix).setOnClickListener {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                startActivity(
                    Intent(Settings.ACTION_REQUEST_SCHEDULE_EXACT_ALARM, Uri.parse("package:$packageName"))
                )
            }
        }
        findViewById<Button>(R.id.notif_fix).setOnClickListener { requestNotificationPermission(force = true) }
    }

    override fun onResume() {
        super.onResume()
        requestNotificationPermission(force = false)
        applyChanges()
        ForecastScheduler.prefsFor(this).registerOnSharedPreferenceChangeListener(forecastListener)
        eventLogPrefs().registerOnSharedPreferenceChangeListener(forecastListener)
        CareAdvice.prefsFor(this).registerOnSharedPreferenceChangeListener(forecastListener)
        SyncJobService.ensurePeriodic(this)
        uiHandler.post(liveSync)
    }

    override fun onPause() {
        uiHandler.removeCallbacks(liveSync)
        ForecastScheduler.prefsFor(this).unregisterOnSharedPreferenceChangeListener(forecastListener)
        eventLogPrefs().unregisterOnSharedPreferenceChangeListener(forecastListener)
        CareAdvice.prefsFor(this).unregisterOnSharedPreferenceChangeListener(forecastListener)
        super.onPause()
    }

    override fun onDestroy() {
        syncExecutor.shutdown()
        super.onDestroy()
    }

    private fun eventLogPrefs() = getSharedPreferences("event_log", MODE_PRIVATE)

    /** Sync now in the background (no-op if a sync is already running). */
    private fun syncNow() {
        if (!ServerConfig(this).isConfigured || !syncRunning.compareAndSet(false, true)) return
        val app = applicationContext
        syncExecutor.execute {
            try {
                if (!SyncManager.sync(app)) SyncJobService.requestSync(app) // retry when online
            } finally {
                syncRunning.set(false)
                uiHandler.post { if (!isDestroyed) render() }
            }
        }
    }

    override fun onCreateOptionsMenu(menu: Menu): Boolean {
        menuInflater.inflate(R.menu.main, menu)
        return true
    }

    override fun onPrepareOptionsMenu(menu: Menu): Boolean {
        val active = Cleanout.state(eventLog.recent(), System.currentTimeMillis()) is Cleanout.State.Active
        menu.findItem(R.id.menu_cleanout)?.setTitle(if (active) R.string.menu_cleanout_end else R.string.menu_cleanout_start)
        return super.onPrepareOptionsMenu(menu)
    }

    override fun onOptionsItemSelected(item: MenuItem): Boolean {
        if (item.itemId == R.id.menu_cleanout) {
            if (Cleanout.state(eventLog.recent(), System.currentTimeMillis()) is Cleanout.State.Active) confirmEndCleanout()
            else confirmStartCleanout()
            return true
        }
        if (item.itemId == R.id.menu_laxative) {
            logEvent(EventType.LAXATIVE)
            return true
        }
        if (item.itemId == R.id.menu_report) {
            startActivity(Intent(this, ReportActivity::class.java))
            return true
        }
        if (item.itemId == R.id.menu_log) {
            startActivity(Intent(this, LogActivity::class.java))
            return true
        }
        if (item.itemId == R.id.menu_settings) {
            startActivity(Intent(this, SettingsActivity::class.java))
            return true
        }
        return super.onOptionsItemSelected(item)
    }

    private fun confirmDelete(e: LoggedEvent) {
        AlertDialog.Builder(this)
            .setMessage(getString(R.string.delete_confirm, getString(e.type.labelRes), formatMillis(e.occurredAt)))
            .setPositiveButton(R.string.delete) { _, _ ->
                eventLog.delete(e.id)
                SyncJobService.requestSync(this)
                syncNow()
                render()
            }
            .setNegativeButton(android.R.string.cancel, null)
            .show()
    }

    private fun confirmStartCleanout() {
        AlertDialog.Builder(this)
            .setTitle(R.string.cleanout_start_title)
            .setMessage(R.string.cleanout_start_message)
            .setPositiveButton(R.string.cleanout_start_confirm) { _, _ -> logEvent(EventType.CLEANOUT_START) }
            .setNegativeButton(android.R.string.cancel, null)
            .show()
    }

    private fun confirmEndCleanout() {
        AlertDialog.Builder(this)
            .setTitle(R.string.cleanout_end_title)
            .setMessage(R.string.cleanout_end_message)
            .setPositiveButton(R.string.cleanout_end_confirm) { _, _ -> logEvent(EventType.CLEANOUT_END) }
            .setNegativeButton(android.R.string.cancel, null)
            .show()
    }

    private fun logEvent(type: EventType) {
        val e = eventLog.log(type)
        if (type.isBowelMovement || type == EventType.CLEANOUT_START) ForecastScheduler.onBowelMovementLogged(this)
        if (type.isCleanout || type.isBowelMovement) ForecastScheduler.reschedule(this)
        if (type == EventType.CLEANOUT_START) CareAdvice.onCleanoutStarted(this)
        if (type.isCleanout) invalidateOptionsMenu()
        SyncJobService.requestSync(this)
        syncNow()
        Toast.makeText(
            this, getString(R.string.logged, getString(type.labelRes), formatMillis(e.occurredAt)), Toast.LENGTH_SHORT,
        ).show()
        render()
    }

    private fun formatMillis(ms: Long): String {
        val t = Instant.ofEpochMilli(ms).atZone(ZoneId.systemDefault())
        return formatTime(t.hour, t.minute)
    }

    private fun renderLog() {
        val config = ServerConfig(this)
        val pending = eventLog.pending().size
        val cleanout = Cleanout.state(eventLog.recent(), System.currentTimeMillis())
        smartStatus.text = when {
            !config.isConfigured -> getString(R.string.smart_not_configured)
            cleanout is Cleanout.State.Active -> getString(R.string.smart_paused_cleanout)
            cleanout is Cleanout.State.Settling -> getString(
                R.string.smart_paused_settling, dayAndTime(cleanout.window.end + Cleanout.SETTLE_MAX_MS),
            )
            ServerStatus.unauthorized(this) -> getString(R.string.smart_bad_token)
            pending > 0 -> resources.getQuantityString(R.plurals.smart_pending, pending, pending)
            !ServerStatus.lastOk(this) -> getString(R.string.smart_offline)
            !ForecastScheduler.modelReady(this) -> getString(R.string.smart_learning)
            else -> getString(R.string.smart_on)
        }
        renderCleanout(cleanout)
        val advice = if (config.isConfigured) CareAdvice.current(this) else null
        findViewById<View>(R.id.constipation_card).visibility = if (advice != null) View.VISIBLE else View.GONE
        if (advice != null) {
            findViewById<TextView>(R.id.constipation_text).text =
                getString(R.string.constipation_card, advice.reasons.joinToString(" "))
        }

        forecastSection.visibility = if (config.isConfigured) View.VISIBLE else View.GONE
        val window = ForecastScheduler.curveWindowMinutes(this)
        forecastCaption.text = if (window == 60) getString(R.string.forecast_caption_hour)
        else getString(R.string.forecast_caption_minutes, window)
        val paused = cleanout != Cleanout.State.None || ForecastScheduler.paused(this)
        forecastChart.setData(
            if (paused) emptyList() else ForecastScheduler.curve(this),
            getString(when {
                paused -> R.string.chart_paused
                ForecastScheduler.modelReady(this) -> R.string.chart_waiting
                else -> R.string.chart_learning
            }),
        )

        recentList.removeAllViews()
        val today = java.time.LocalDate.now()
        val inflater = LayoutInflater.from(this)
        val recent = eventLog.recent()
        val todayEvents = recent.filter { LogStats.day(it.occurredAt) == today }
        findViewById<TextView>(R.id.today_counts).text =
            getString(R.string.today_label, LogActivity.countsText(this, LogStats.counts(todayEvents)))
        for (e in recent.sortedByDescending { it.occurredAt }.take(RECENT_COUNT)) {
            val row = inflater.inflate(R.layout.item_event, recentList, false)
            val date = Instant.ofEpochMilli(e.occurredAt).atZone(ZoneId.systemDefault())
            val dayPrefix = if (date.toLocalDate() == today) "" else
                date.dayOfWeek.getDisplayName(TextStyle.SHORT, locale) + " "
            row.findViewById<TextView>(R.id.event_label).setText(e.type.labelRes)
            row.findViewById<TextView>(R.id.event_time).text = dayPrefix + formatMillis(e.occurredAt)
            row.findViewById<ImageButton>(R.id.event_delete).setOnClickListener { confirmDelete(e) }
            row.setOnClickListener {
                EventEditor.show(this, e) { _, _ ->
                    syncNow()
                    render()
                }
            }
            recentList.addView(row)
        }
        findViewById<View>(R.id.recent_header).visibility =
            if (recentList.childCount > 0) View.VISIBLE else View.GONE
    }

    private fun renderCleanout(state: Cleanout.State) {
        val card = findViewById<View>(R.id.cleanout_card)
        if (state !is Cleanout.State.Active) {
            card.visibility = View.GONE
            return
        }
        val w = state.window
        val during = eventLog.recent().filter { w.covers(it.occurredAt) }
        val doses = during.count { it.type == EventType.LAXATIVE }
        val bms = during.count { it.type.isBowelMovement }
        findViewById<TextView>(R.id.cleanout_text).text = getString(
            R.string.cleanout_active, dayAndTime(w.start),
            resources.getQuantityString(R.plurals.cleanout_doses, doses, doses),
            resources.getQuantityString(R.plurals.cleanout_bms, bms, bms),
        )
        card.visibility = View.VISIBLE
    }

    private fun dayAndTime(ms: Long): String {
        val t = Instant.ofEpochMilli(ms).atZone(ZoneId.systemDefault())
        val day = if (t.toLocalDate() == java.time.LocalDate.now()) "" else t.dayOfWeek.getDisplayName(TextStyle.SHORT, locale) + " "
        return day + formatTime(t.hour, t.minute)
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        render()
    }

    private fun hasNotificationPermission(): Boolean =
        Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU ||
            checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED

    private fun requestNotificationPermission(force: Boolean) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU || hasNotificationPermission()) return
        val askedBefore = store.notificationPermissionAsked
        if (!force && askedBefore) return
        store.notificationPermissionAsked = true
        if (force && askedBefore && !shouldShowRequestPermissionRationale(Manifest.permission.POST_NOTIFICATIONS)) {
            // The system won't show the prompt again; send the user to settings.
            startActivity(
                Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS)
                    .putExtra(Settings.EXTRA_APP_PACKAGE, packageName)
            )
            return
        }
        requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), 1)
    }

    /** Persist-side effects: re-arm the alarm and redraw. */
    private fun applyChanges() {
        ReminderScheduler.reschedule(this)
        ForecastScheduler.reschedule(this)
        render()
    }

    private fun render() {
        renderLog()
        masterSwitch.isChecked = store.masterEnabled
        exactWarning.visibility = if (ReminderScheduler.canScheduleExact(this)) View.GONE else View.VISIBLE
        notifWarning.visibility = if (hasNotificationPermission()) View.GONE else View.VISIBLE

        val next = store.nextTriggerMillis
        statusText.text = when {
            !store.masterEnabled -> getString(R.string.status_off)
            next == 0L -> getString(R.string.status_none)
            else -> {
                val t = Instant.ofEpochMilli(next).atZone(ZoneId.systemDefault())
                val day = t.dayOfWeek.getDisplayName(TextStyle.FULL, locale)
                getString(R.string.status_next, day, formatTime(t.hour, t.minute))
            }
        }

        val reminders = store.reminders()
        emptyText.visibility = if (reminders.isEmpty()) View.VISIBLE else View.GONE
        list.removeAllViews()
        val inflater = LayoutInflater.from(this)
        for (r in reminders) {
            val row = inflater.inflate(R.layout.item_reminder, list, false)
            row.findViewById<TextView>(R.id.time).text = formatTime(r.hour, r.minute)
            row.findViewById<TextView>(R.id.days).text = describeDays(r.days)
            row.findViewById<Switch>(R.id.enabled).apply {
                isChecked = r.enabled
                setOnCheckedChangeListener { _, checked -> update(r.copy(enabled = checked)) }
            }
            row.findViewById<ImageButton>(R.id.delete).setOnClickListener {
                store.save(store.reminders().filterNot { it.id == r.id })
                applyChanges()
            }
            row.setOnClickListener { showReminderDialog(r) }
            list.addView(row)
        }
    }

    private fun update(r: Reminder) {
        store.save(store.reminders().map { if (it.id == r.id) r else it })
        applyChanges()
    }

    private fun formatTime(hour: Int, minute: Int): String {
        val skeleton = if (DateFormat.is24HourFormat(this)) "Hm" else "hm"
        val pattern = DateFormat.getBestDateTimePattern(locale, skeleton)
        return LocalTime.of(hour, minute).format(DateTimeFormatter.ofPattern(pattern, locale))
    }

    private fun describeDays(days: Set<DayOfWeek>): String = when {
        days.size == 7 -> getString(R.string.every_day)
        days == setOf(DayOfWeek.SATURDAY, DayOfWeek.SUNDAY) -> getString(R.string.weekends)
        days == Reminder.ALL_DAYS - setOf(DayOfWeek.SATURDAY, DayOfWeek.SUNDAY) -> getString(R.string.weekdays)
        days.isEmpty() -> getString(R.string.no_days)
        else -> orderedDays.filter { it in days }.joinToString(", ") { it.getDisplayName(TextStyle.SHORT, locale) }
    }

    /**
     * Add (existing == null) or edit a reminder. When adding, the user can choose
     * a single time or a repeating interval between a start and end time.
     */
    private fun showReminderDialog(existing: Reminder?) {
        val view = LayoutInflater.from(this).inflate(R.layout.dialog_reminder, null)
        val modeGroup = view.findViewById<View>(R.id.mode_group)
        val modeInterval = view.findViewById<RadioButton>(R.id.mode_interval)
        val modeSingle = view.findViewById<RadioButton>(R.id.mode_single)
        val startButton = view.findViewById<Button>(R.id.start_time)
        val intervalSection = view.findViewById<View>(R.id.interval_section)
        val endButton = view.findViewById<Button>(R.id.end_time)
        val everyInput = view.findViewById<EditText>(R.id.every_minutes).apply { setText(DEFAULT_EVERY.toString()) }
        val daysRow = view.findViewById<LinearLayout>(R.id.days_row)

        var start = existing?.minuteOfDay ?: (8 * 60)
        var end = 19 * 60

        fun refreshButtons() {
            startButton.text = getString(
                if (modeInterval.isChecked) R.string.start_time_label else R.string.time_label,
                formatTime(start / 60, start % 60),
            )
            endButton.text = getString(R.string.end_time_label, formatTime(end / 60, end % 60))
            intervalSection.visibility = if (modeInterval.isChecked) View.VISIBLE else View.GONE
        }

        fun pick(initial: Int, onPicked: (Int) -> Unit) {
            TimePickerDialog(
                this, { _, h, m -> onPicked(h * 60 + m); refreshButtons() },
                initial / 60, initial % 60, DateFormat.is24HourFormat(this),
            ).show()
        }

        if (existing != null) {
            modeGroup.visibility = View.GONE
            modeSingle.isChecked = true
        } else {
            modeInterval.isChecked = true
        }
        modeSingle.setOnCheckedChangeListener { _, _ -> refreshButtons() }
        modeInterval.setOnCheckedChangeListener { _, _ -> refreshButtons() }
        startButton.setOnClickListener { pick(start) { start = it } }
        endButton.setOnClickListener { pick(end) { end = it } }

        val selected = existing?.days ?: Reminder.ALL_DAYS
        val boxes = orderedDays.map { day ->
            val box = LayoutInflater.from(this).inflate(R.layout.day_toggle, daysRow, false) as CheckBox
            box.text = day.getDisplayName(TextStyle.NARROW, locale)
            box.contentDescription = day.getDisplayName(TextStyle.FULL, locale)
            box.isChecked = day in selected
            daysRow.addView(box)
            day to box
        }
        refreshButtons()

        val dialog = AlertDialog.Builder(this)
            .setTitle(if (existing == null) R.string.add_reminders else R.string.edit_reminder)
            .setView(view)
            .setPositiveButton(R.string.save, null)
            .setNegativeButton(android.R.string.cancel, null)
            .create()
        dialog.setOnShowListener {
            dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
                val days = boxes.filter { it.second.isChecked }.map { it.first }.toSet()
                if (days.isEmpty()) {
                    toast(R.string.error_no_days); return@setOnClickListener
                }
                val current = store.reminders()
                if (existing != null) {
                    update(existing.copy(hour = start / 60, minute = start % 60, days = days))
                    dialog.dismiss(); return@setOnClickListener
                }
                val times = if (modeInterval.isChecked) {
                    val every = everyInput.text.toString().toIntOrNull() ?: 0
                    if (every < 5) {
                        toast(R.string.error_every); return@setOnClickListener
                    }
                    Schedule.intervalTimes(start, end, every).also {
                        if (it.isEmpty()) {
                            toast(R.string.error_range); return@setOnClickListener
                        }
                    }
                } else {
                    listOf(start)
                }
                // Skip times that already exist with the same days.
                val existingKeys = current.map { it.minuteOfDay to it.days }.toSet()
                val added = times.filter { (it to days) !in existingKeys }.map {
                    Reminder(store.newId(), it / 60, it % 60, days)
                }
                if (current.size + added.size > Schedule.MAX_REMINDERS) {
                    toast(R.string.error_too_many); return@setOnClickListener
                }
                store.save(current + added)
                applyChanges()
                dialog.dismiss()
            }
        }
        dialog.show()
    }

    private companion object {
        const val DEFAULT_EVERY = 60
        const val RECENT_COUNT = 10
        const val LIVE_SYNC_MS = 60_000L
    }

    private fun toast(res: Int) = Toast.makeText(this, res, Toast.LENGTH_SHORT).show()
}
