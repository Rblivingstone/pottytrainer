package app.pottytrainer.watch

import android.app.Activity
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.View
import android.widget.Button
import android.widget.EditText
import android.widget.TextView

/** Connects the watch to the server with a one-time code from the phone app. */
class PairActivity : Activity() {
    private val main = Handler(Looper.getMainLooper())
    private lateinit var result: TextView
    private lateinit var connect: Button

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_pair)
        val urlInput = findViewById<EditText>(R.id.url)
        val codeInput = findViewById<EditText>(R.id.code)
        result = findViewById(R.id.result)
        connect = findViewById(R.id.connect)
        urlInput.setText(WatchConfig(this).baseUrl.removePrefix("https://"))
        findViewById<View>(R.id.scroll).requestFocus()

        connect.setOnClickListener {
            val url = WatchConfig.normalizeUrl(urlInput.text.toString())
            val code = WatchConfig.parsePairingCode(codeInput.text.toString())
            when {
                !WatchConfig.isValidUrl(url) -> result.setText(R.string.pair_bad_url)
                code == null -> result.setText(R.string.pair_bad_code)
                else -> pair(url, code)
            }
        }
    }

    private fun pair(url: String, code: String) {
        connect.isEnabled = false
        result.setText(R.string.pair_working)
        val app = applicationContext
        Thread {
            val message = try {
                val token = WatchApi(url, null).pair(code)
                WatchApi(url, token).forecast() // make sure the token works before saving it
                WatchConfig(app).save(url, token)
                Poller.poll(app)
                PollJobService.ensurePeriodic(app)
                null
            } catch (e: HttpException) {
                when (e.code) {
                    403 -> getString(R.string.pair_code_rejected)
                    404, 405 -> getString(R.string.pair_server_old)
                    else -> getString(R.string.pair_failed, e.message)
                }
            } catch (e: Exception) {
                getString(R.string.pair_failed, e.message ?: e.javaClass.simpleName)
            }
            main.post {
                if (isDestroyed) return@post
                connect.isEnabled = true
                if (message == null) {
                    result.setText(R.string.pair_done)
                    main.postDelayed({ if (!isDestroyed) finish() }, 1_000)
                } else {
                    result.text = message
                }
            }
        }.start()
    }
}
