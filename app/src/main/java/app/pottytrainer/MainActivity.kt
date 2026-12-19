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
        Notifications.ensureChannels(this)

        masterSwitch = findViewById(R.id.master_switch)
        statusText = findViewById(R.id.status_text)
        list = findViewById(R.id.reminder_list)
        emptyText = findViewById(R.id.empty_text)
        exactWarning = findViewById(R.id.exact_warning)
        notifWarning = findViewById(R.id.notif_warning)

        masterSwitch.setOnCheckedChangeListener { _, checked ->
            if (store.masterEnabled != checked) {
                store.masterEnabled = checked
                applyChanges()
            }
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
        render()
    }

    private fun render() {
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
    }

    private fun toast(res: Int) = Toast.makeText(this, res, Toast.LENGTH_SHORT).show()
}
