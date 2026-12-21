package app.pottytrainer.watch

import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.media.AudioAttributes
import android.media.AudioDeviceInfo
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.media.MediaPlayer
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.PowerManager
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager
import android.util.Log

/**
 * Short-lived foreground service that plays "I need to go potty" out loud
 * (a recording bundled in the app, so it works with no speech engine and no
 * network), vibrates, and leaves the words on screen.
 *
 * Audio uses the ALARM stream so it is heard even when media volume is muted.
 */
class SpeakService : Service() {

    private val handler = Handler(Looper.getMainLooper())
    private var player: MediaPlayer? = null
    private var focusRequest: AudioFocusRequest? = null
    private var wakeLock: PowerManager.WakeLock? = null
    private var running = false
    private var playsLeft = 0
    private val timeout = Runnable { finish() }

    private val alarmAudio: AudioAttributes = AudioAttributes.Builder()
        .setUsage(AudioAttributes.USAGE_ALARM)
        .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
        .build()

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        startForeground(
            Notifications.ID_ALERT,
            Notifications.build(this, Notifications.CHANNEL_ALERT, getString(R.string.announcement)),
            ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK,
        )
        if (running) return START_NOT_STICKY
        running = true
        wakeLock = getSystemService(PowerManager::class.java)
            .newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "PottyTrainer:speak")
            .apply { acquire(TIMEOUT_MS + 5_000) }
        handler.postDelayed(timeout, TIMEOUT_MS)

        vibrate()
        requestAudioFocus()
        playsLeft = PLAYS
        playOnce()
        return START_NOT_STICKY
    }

    private fun playOnce() {
        if (!running) return
        if (playsLeft-- <= 0) {
            finish()
            return
        }
        player?.release()
        player = try {
            MediaPlayer().apply {
                setAudioAttributes(alarmAudio)
                resources.openRawResourceFd(R.raw.i_need_to_go_potty).use {
                    setDataSource(it.fileDescriptor, it.startOffset, it.length)
                }
                setOnCompletionListener { handler.postDelayed({ playOnce() }, GAP_MS) }
                setOnErrorListener { _, what, extra ->
                    Log.w(TAG, "Playback error $what/$extra")
                    finish()
                    true
                }
                prepare()
                start()
            }
        } catch (e: Exception) {
            Log.w(TAG, "Could not play the announcement", e)
            finish()
            null
        }
    }

    @Suppress("DEPRECATION") // vibrate(effect, AudioAttributes): the API 30-32 way to vibrate as an alarm
    private fun vibrate() {
        val vibrator = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            getSystemService(VibratorManager::class.java)?.defaultVibrator
        } else {
            getSystemService(Vibrator::class.java)
        } ?: return
        if (!vibrator.hasVibrator()) return
        vibrator.vibrate(
            VibrationEffect.createWaveform(longArrayOf(0, 400, 200, 400, 200, 400), -1),
            alarmAudio,
        )
    }

    private fun requestAudioFocus() {
        val request = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_MAY_DUCK)
            .setAudioAttributes(alarmAudio)
            .build()
        focusRequest = request
        getSystemService(AudioManager::class.java).requestAudioFocus(request)
    }

    private fun finish() {
        if (!running) return
        running = false
        handler.removeCallbacksAndMessages(null)
        player?.release()
        player = null
        focusRequest?.let { getSystemService(AudioManager::class.java).abandonAudioFocusRequest(it) }
        focusRequest = null
        // Leave "I need to go potty" on screen for whoever is nearby.
        stopForeground(STOP_FOREGROUND_DETACH)
        stopSelf()
        wakeLock?.takeIf { it.isHeld }?.release()
        wakeLock = null
    }

    override fun onDestroy() {
        finish()
        super.onDestroy()
    }

    companion object {
        private const val TAG = "SpeakService"
        private const val TIMEOUT_MS = 20_000L
        private const val GAP_MS = 800L
        /** Say it twice, in case the first one is missed. */
        private const val PLAYS = 2

        fun start(context: Context) {
            try {
                context.startForegroundService(Intent(context, SpeakService::class.java))
            } catch (e: Exception) {
                // e.g. ForegroundServiceStartNotAllowedException: at least show the words.
                Log.w(TAG, "Could not start the speak service", e)
                Notifications.postAlert(context)
            }
        }

        /** Whether the watch has its own loudspeaker (some models don't). */
        fun hasSpeaker(context: Context): Boolean =
            context.getSystemService(AudioManager::class.java)
                .getDevices(AudioManager.GET_DEVICES_OUTPUTS)
                .any { it.type == AudioDeviceInfo.TYPE_BUILTIN_SPEAKER }
    }
}
