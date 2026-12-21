package app.pottytrainer

import android.app.Activity
import android.app.AlertDialog
import android.app.DatePickerDialog
import android.app.TimePickerDialog
import android.text.format.DateFormat
import android.view.LayoutInflater
import android.widget.ArrayAdapter
import android.widget.Button
import android.widget.Spinner
import android.widget.Toast
import java.time.Instant
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle

/**
 * Dialog for adding a past entry or changing an existing one (type, date and
 * time). Changes go to everyone through the usual offline outbox.
 */
object EventEditor {

    /** [existing] null = add a new entry. [onChanged] runs after a save or delete. */
    fun show(activity: Activity, existing: LoggedEvent?, onChanged: (saved: LoggedEvent?, deletedId: String?) -> Unit) {
        val zone = ZoneId.systemDefault()
        var chosen: LocalDateTime = LocalDateTime.ofInstant(
            Instant.ofEpochMilli(existing?.occurredAt ?: System.currentTimeMillis()), zone,
        ).withSecond(0).withNano(0)

        val view = LayoutInflater.from(activity).inflate(R.layout.dialog_event, null)
        val typeSpinner = view.findViewById<Spinner>(R.id.event_type)
        val dateButton = view.findViewById<Button>(R.id.event_date)
        val timeButton = view.findViewById<Button>(R.id.event_time_button)
        val types = EventType.values().toList()
        typeSpinner.adapter = ArrayAdapter(
            activity, android.R.layout.simple_spinner_dropdown_item, types.map { activity.getString(it.labelRes) },
        )
        typeSpinner.setSelection(types.indexOf(existing?.type ?: EventType.URINATION))

        fun refresh() {
            dateButton.text = chosen.toLocalDate().format(DateTimeFormatter.ofLocalizedDate(FormatStyle.MEDIUM))
            timeButton.text = DateFormat.getTimeFormat(activity)
                .format(java.util.Date(chosen.atZone(zone).toInstant().toEpochMilli()))
        }
        refresh()
        dateButton.setOnClickListener {
            DatePickerDialog(activity, { _, y, m, d ->
                chosen = chosen.withYear(y).withMonth(m + 1).withDayOfMonth(d)
                refresh()
            }, chosen.year, chosen.monthValue - 1, chosen.dayOfMonth).apply {
                datePicker.maxDate = System.currentTimeMillis()
            }.show()
        }
        timeButton.setOnClickListener {
            TimePickerDialog(activity, { _, h, min ->
                chosen = chosen.withHour(h).withMinute(min)
                refresh()
            }, chosen.hour, chosen.minute, DateFormat.is24HourFormat(activity)).show()
        }

        val log = EventLog(activity)
        val builder = AlertDialog.Builder(activity)
            .setTitle(if (existing == null) R.string.edit_add_title else R.string.edit_title)
            .setView(view)
            .setPositiveButton(R.string.save, null)
            .setNegativeButton(android.R.string.cancel, null)
        if (existing != null) {
            builder.setNeutralButton(R.string.delete) { _, _ ->
                AlertDialog.Builder(activity)
                    .setMessage(activity.getString(R.string.delete_confirm_short))
                    .setPositiveButton(R.string.delete) { _, _ ->
                        log.delete(existing.id)
                        afterChange(activity)
                        onChanged(null, existing.id)
                    }
                    .setNegativeButton(android.R.string.cancel, null)
                    .show()
            }
        }
        val dialog = builder.create()
        dialog.setOnShowListener {
            // Validate before closing.
            dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
                val at = chosen.atZone(zone).toInstant().toEpochMilli()
                if (!LogStats.isAllowedTime(at, System.currentTimeMillis())) {
                    Toast.makeText(activity, R.string.edit_future, Toast.LENGTH_SHORT).show()
                    return@setOnClickListener
                }
                val type = types[typeSpinner.selectedItemPosition]
                val newestBmBefore = log.lastBowelMovementAt()
                val saved = if (existing == null) log.log(type, at) else log.edit(existing.id, type, at)
                // A newly latest bowel movement makes the old forecast stale until the next sync.
                if (type.isBowelMovement && at > newestBmBefore) ForecastScheduler.onBowelMovementLogged(activity)
                afterChange(activity)
                onChanged(saved, null)
                dialog.dismiss()
            }
        }
        dialog.show()
    }

    private fun afterChange(activity: Activity) {
        SyncJobService.requestSync(activity)
    }
}
