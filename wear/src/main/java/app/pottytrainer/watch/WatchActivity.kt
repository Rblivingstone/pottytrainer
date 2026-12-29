package app.pottytrainer.watch

import android.Manifest
import android.app.Activity
import android.app.NotificationManager
import android.content.Intent
import android.content.SharedPreferences
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.text.format.DateFormat
import android.view.View
import android.widget.Button
import android.widget.TextView
import java.util.Date

/** Status screen: is the watch connected, and when is the next alert expected. */
class WatchActivity : Activity() {
    private lateinit var status: TextView
    private lateinit var detail: TextView
    private lateinit var warning: TextView
    private val prefsListener = SharedPreferences.OnSharedPreferenceChangeListener { _, _ -> runOnUiThread { render() } }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_watch)
        status = findViewById(R.id.status)
        detail = findViewById(R.id.detail)
        warning = findViewById(R.id.warning)
        findViewById<Button>(R.id.test_voice).setOnClickListener { SpeakService.start(this) }
        findViewById<Button>(R.id.check_now).setOnClickListener { checkNow() }
        findViewById<Button>(R.id.setup).setOnClickListener {
            startActivity(Intent(this, PairActivity::class.java))
        }
        // Lets the rotating crown/bezel scroll the screen.
        findViewById<View>(R.id.scroll).requestFocus()
        Notifications.ensureChannels(this)

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) {
            requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), 1)
        }
    }

    override fun onResume() {
        super.onResume()
        WatchAlerts.prefs(this).registerOnSharedPreferenceChangeListener(prefsListener)
        WatchAlerts.reschedule(this)
        PollJobService.ensurePeriodic(this)
        render()
        checkNow()
    }

    override fun onPause() {
        WatchAlerts.prefs(this).unregisterOnSharedPreferenceChangeListener(prefsListener)
        super.onPause()
    }

    private fun checkNow() {
        if (!WatchConfig(this).isConfigured) return
        detail.setText(R.string.status_checking)
        val app = applicationContext
        Thread { Poller.poll(app) }.start()
    }

    private fun time(ms: Long): String = DateFormat.getTimeFormat(this).format(Date(ms))

    private fun render() {
        val warnings = mutableListOf<String>()
        if (!SpeakService.hasSpeaker(this)) warnings += getString(R.string.warn_no_speaker)
        if (!getSystemService(NotificationManager::class.java).areNotificationsEnabled()) {
            warnings += getString(R.string.warn_notifications)
        }
        warning.text = warnings.joinToString("\n")
        warning.visibility = if (warnings.isEmpty()) View.GONE else View.VISIBLE

        if (!WatchConfig(this).isConfigured) {
            status.setText(R.string.status_not_set_up)
            detail.text = ""
            return
        }
        val s = WatchAlerts.status(this)
        val lastOk = if (s.lastOk > 0) time(s.lastOk) else getString(R.string.status_never)
        status.text = when {
            s.lastOk == 0L || !s.modelReady -> getString(R.string.status_listening)
            s.paused -> getString(R.string.status_paused)
            s.nextSpokenAt != null -> getString(R.string.status_next, time(s.nextSpokenAt))
            else -> getString(R.string.status_none)
        }
        detail.text = when {
            s.lastError != null -> getString(R.string.status_problem, s.lastError, lastOk)
            s.lastOk == 0L -> getString(R.string.status_checking)
            !s.modelReady -> getString(R.string.status_learning)
            s.paused -> getString(R.string.status_paused_detail, lastOk)
            else -> getString(R.string.status_last_checked, lastOk)
        }
    }
}
