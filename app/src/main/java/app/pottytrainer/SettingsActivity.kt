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
