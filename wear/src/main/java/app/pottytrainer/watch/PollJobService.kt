package app.pottytrainer.watch

import android.app.job.JobInfo
import android.app.job.JobParameters
import android.app.job.JobScheduler
import android.app.job.JobService
import android.content.ComponentName
import android.content.Context
import android.util.Log

/** Fetches the forecast from the server and re-arms the alerts. */
object Poller {
    private const val TAG = "Poller"

    /** Returns the fresh forecast, or null if the server couldn't be reached. */
    fun poll(context: Context, timeoutMs: Int = 20_000): WatchForecast? {
        val config = WatchConfig(context)
        if (!config.isConfigured) return null
        return try {
            WatchApi(config.baseUrl, config.token, timeoutMs).forecast().also { WatchAlerts.apply(context, it) }
        } catch (e: Exception) {
            Log.w(TAG, "Forecast fetch failed", e)
            val message = if (e is HttpException && e.code == 401) context.getString(R.string.error_token)
            else context.getString(R.string.error_unreachable)
            WatchAlerts.recordFailure(context, message)
            null
        }
    }
}

/** Checks the forecast every 15 minutes (and on demand) while connected. */
class PollJobService : JobService() {
    override fun onStartJob(params: JobParameters): Boolean {
        val app = applicationContext
        Thread {
            val ok = Poller.poll(app) != null
            // Retry a failed one-off check; the periodic job simply runs again later.
            jobFinished(params, !ok && params.jobId == JOB_NOW)
        }.start()
        return true
    }

    override fun onStopJob(params: JobParameters): Boolean = true

    companion object {
        private const val JOB_NOW = 200
        private const val JOB_PERIODIC = 201
        const val PERIOD_MS = 15L * 60 * 1000

        fun requestNow(context: Context) {
            if (!WatchConfig(context).isConfigured) return
            val job = JobInfo.Builder(JOB_NOW, ComponentName(context, PollJobService::class.java))
                .setRequiredNetworkType(JobInfo.NETWORK_TYPE_ANY)
                .setBackoffCriteria(30_000, JobInfo.BACKOFF_POLICY_EXPONENTIAL)
                .build()
            context.getSystemService(JobScheduler::class.java).schedule(job)
        }

        fun ensurePeriodic(context: Context) {
            val js = context.getSystemService(JobScheduler::class.java)
            if (!WatchConfig(context).isConfigured) {
                js.cancel(JOB_PERIODIC)
                return
            }
            if (js.getPendingJob(JOB_PERIODIC)?.intervalMillis == PERIOD_MS) return
            val job = JobInfo.Builder(JOB_PERIODIC, ComponentName(context, PollJobService::class.java))
                .setRequiredNetworkType(JobInfo.NETWORK_TYPE_ANY)
                .setPeriodic(PERIOD_MS)
                .setPersisted(true)
                .build()
            js.schedule(job)
        }
    }
}
