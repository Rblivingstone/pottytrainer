package app.pottytrainer

import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.PowerManager
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import android.speech.tts.Voice
import android.util.Log
import java.util.Locale

/**
 * Short-lived foreground service that says "It is time for a potty break" out
 * loud using the on-device text-to-speech engine, then stops itself.
 *
 * Audio is played on the ALARM stream so it is heard even when media volume is
 * muted, and only offline (non-network) voices are selected.
 */
class AnnouncementService : Service(), TextToSpeech.OnInitListener {

    private val handler = Handler(Looper.getMainLooper())
    private var tts: TextToSpeech? = null
    private var focusRequest: AudioFocusRequest? = null
    private var wakeLock: PowerManager.WakeLock? = null
    private var running = false
    private var notificationText: String? = null
    private val timeout = Runnable { finish(spoken = false) }

    private val alarmAudio: AudioAttributes = AudioAttributes.Builder()
        .setUsage(AudioAttributes.USAGE_ALARM)
        .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
        .build()

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (!running) notificationText = intent?.getStringExtra(EXTRA_TEXT)
        goForeground()
        if (running) return START_NOT_STICKY
        running = true

        wakeLock = getSystemService(PowerManager::class.java)
            .newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "PottyTrainer:announce")
            .apply { acquire(TIMEOUT_MS + 5_000) }
        handler.postDelayed(timeout, TIMEOUT_MS)
        tts = TextToSpeech(applicationContext, this)
        return START_NOT_STICKY
    }

    private fun goForeground() {
        val notification = Notifications.build(
            this, Notifications.CHANNEL_SPOKEN, notificationText ?: getString(R.string.announcement),
        )
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            startForeground(
                Notifications.ID_ANNOUNCEMENT, notification,
                ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK,
            )
        } else {
            startForeground(Notifications.ID_ANNOUNCEMENT, notification)
        }
    }

    override fun onInit(status: Int) {
        val engine = tts
        if (status != TextToSpeech.SUCCESS || engine == null) {
            Log.w(TAG, "Text-to-speech unavailable (status=$status)")
            finish(spoken = false)
            return
        }
        configureOfflineVoice(engine)
        engine.setAudioAttributes(alarmAudio)
        engine.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
            override fun onStart(utteranceId: String?) = Unit
            override fun onDone(utteranceId: String?) {
                handler.post { finish(spoken = true) }
            }
            @Deprecated("Deprecated in Java")
            override fun onError(utteranceId: String?) {
                handler.post { finish(spoken = false) }
            }
            override fun onError(utteranceId: String?, errorCode: Int) {
                handler.post { finish(spoken = false) }
            }
        })

        requestAudioFocus()
        val params = Bundle().apply { putFloat(TextToSpeech.Engine.KEY_PARAM_VOLUME, 1.0f) }
        val result = engine.speak(getString(R.string.announcement), TextToSpeech.QUEUE_FLUSH, params, UTTERANCE_ID)
        if (result != TextToSpeech.SUCCESS) finish(spoken = false)
    }

    /** Picks an installed, offline English voice so no audio/text is sent anywhere. */
    private fun configureOfflineVoice(engine: TextToSpeech) {
        val wanted = Locale.getDefault().takeIf { it.language == "en" } ?: Locale.US
        engine.language = wanted
        val voices: Set<Voice> = runCatching { engine.voices }.getOrNull() ?: return
        val offline = voices.filter { v ->
            v.locale.language == "en" &&
                !v.isNetworkConnectionRequired &&
                TextToSpeech.Engine.KEY_FEATURE_NOT_INSTALLED !in v.features
        }
        val best = offline
            .sortedWith(
                compareByDescending<Voice> { it.locale.country == wanted.country }
                    .thenByDescending { it.quality }
            )
            .firstOrNull()
        if (best != null) engine.voice = best
    }

    private fun requestAudioFocus() {
        val am = getSystemService(AudioManager::class.java)
        val request = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_MAY_DUCK)
            .setAudioAttributes(alarmAudio)
            .build()
        focusRequest = request
        am.requestAudioFocus(request)
    }

    private fun finish(spoken: Boolean) {
        if (!running) return
        running = false
        handler.removeCallbacks(timeout)
        focusRequest?.let { getSystemService(AudioManager::class.java).abandonAudioFocusRequest(it) }
        focusRequest = null
        tts?.run { stop(); shutdown() }
        tts = null
        if (!spoken) Notifications.postFallback(this, notificationText ?: getString(R.string.announcement))
        // Leave the (quiet) notification in the shade as a visual record.
        stopForeground(STOP_FOREGROUND_DETACH)
        stopSelf()
        wakeLock?.takeIf { it.isHeld }?.release()
        wakeLock = null
    }

    override fun onDestroy() {
        finish(spoken = true)
        super.onDestroy()
    }

    companion object {
        private const val TAG = "AnnouncementService"
        private const val UTTERANCE_ID = "potty_break"
        private const val TIMEOUT_MS = 30_000L
        private const val EXTRA_TEXT = "notification_text"

        /**
         * Says "It is time for a potty break" out loud. [notificationText]
         * optionally replaces the text of the accompanying notification.
         */
        fun start(context: Context, notificationText: String? = null) {
            try {
                context.startForegroundService(
                    Intent(context, AnnouncementService::class.java).putExtra(EXTRA_TEXT, notificationText)
                )
            } catch (e: Exception) {
                // e.g. ForegroundServiceStartNotAllowedException when exact alarms are denied.
                Log.w(TAG, "Could not start announcement service", e)
                Notifications.postFallback(context, notificationText ?: context.getString(R.string.announcement))
            }
        }
    }
}
