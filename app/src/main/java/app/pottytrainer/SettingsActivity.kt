package app.pottytrainer

import android.app.Activity
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.widget.Button
import android.widget.EditText
import android.widget.TextView

/** Where the user enters their own server's address and access token. */
class SettingsActivity : Activity() {
    private lateinit var urlInput: EditText
    private lateinit var tokenInput: EditText
    private lateinit var result: TextView
    private val main = Handler(Looper.getMainLooper())

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_settings)
        actionBar?.setDisplayHomeAsUpEnabled(true)
        val config = ServerConfig(this)
        urlInput = findViewById(R.id.server_url)
        tokenInput = findViewById(R.id.server_token)
        result = findViewById(R.id.test_result)
        urlInput.setText(config.baseUrl)
        tokenInput.setText(config.token)

        findViewById<Button>(R.id.save_server).setOnClickListener { save(test = false) }
        findViewById<Button>(R.id.test_server).setOnClickListener { save(test = true) }
        findViewById<Button>(R.id.pair_watch).setOnClickListener { pairWatch() }
    }

    private fun pairWatch() {
        val out = findViewById<TextView>(R.id.pair_result)
        val config = ServerConfig(this)
        if (!config.isConfigured) {
            out.setText(R.string.watch_pair_needs_server)
            return
        }
        out.setText(R.string.watch_pair_working)
        val (url, token) = config.baseUrl to config.token
        Thread {
            val message = try {
                val (code, expiresAt) = ApiClient(url, token).createPairingCode()
                val until = android.text.format.DateFormat.getTimeFormat(this).format(java.util.Date(expiresAt))
                getString(R.string.watch_pair_code, "${code.take(4)} ${code.drop(4)}", until)
            } catch (e: HttpException) {
                if (e.code == 401) getString(R.string.server_bad_token) else getString(R.string.server_error, e.message)
            } catch (e: Exception) {
                getString(R.string.server_error, e.message ?: e.javaClass.simpleName)
            }
            main.post { if (!isDestroyed) out.text = message }
        }.start()
    }

    override fun onNavigateUp(): Boolean {
        finish()
        return true
    }

    private fun save(test: Boolean) {
        val url = ServerConfig.normalizeUrl(urlInput.text.toString())
        val token = tokenInput.text.toString().trim()
        if (url.isNotEmpty() && !ServerConfig.isValidUrl(url)) {
            result.setText(R.string.server_invalid_url)
            return
        }
        val config = ServerConfig(this)
        config.baseUrl = url
        config.token = token
        urlInput.setText(config.baseUrl)
        SyncJobService.ensurePeriodic(this)
        ForecastScheduler.reschedule(this)
        if (!config.isConfigured) {
            result.setText(R.string.server_cleared)
            return
        }
        SyncJobService.requestSync(this)
        if (!test) {
            result.setText(R.string.server_saved)
            return
        }
        result.setText(R.string.server_testing)
        val app = applicationContext
        Thread {
            val message = try {
                ApiClient(url, token).forecast()
                SyncManager.sync(app)
                getString(R.string.server_ok)
            } catch (e: HttpException) {
                if (e.code == 401) getString(R.string.server_bad_token) else getString(R.string.server_error, e.message)
            } catch (e: Exception) {
                getString(R.string.server_error, e.message ?: e.javaClass.simpleName)
            }
            main.post { if (!isDestroyed) result.text = message }
        }.start()
    }
}
