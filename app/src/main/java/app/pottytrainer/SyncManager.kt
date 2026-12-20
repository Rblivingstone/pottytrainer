package app.pottytrainer

import android.app.job.JobInfo
import android.app.job.JobParameters
import android.app.job.JobScheduler
import android.app.job.JobService
import android.content.ComponentName
import android.content.Context
import android.util.Log
import java.io.IOException
import java.util.concurrent.Executors

/** Sends queued events to the server and refreshes the forecast alerts. */
object SyncManager {
    private const val TAG = "SyncManager"
    private val lock = Any()

    /** Blocking; call off the main thread. Returns false if it should be retried later. */
    fun sync(context: Context): Boolean = synchronized(lock) {
        val config = ServerConfig(context)
        if (!config.isConfigured) return true
        val api = ApiClient(config.baseUrl, config.token)
        val log = EventLog(context)
        try {
            for (op in log.pending()) {
                try {
                    when (op.kind) {
                        PendingOp.Kind.PUT -> op.type?.let { api.putEvent(op.eventId, it, op.occurredAt) }
                        PendingOp.Kind.DELETE -> api.deleteEvent(op.eventId)
                    }
                } catch (e: HttpException) {
                    // A request the server rejects as invalid will never succeed: drop it.
                    if (e.code !in setOf(400, 404, 409, 422)) throw e
                    Log.w(TAG, "Dropping rejected change ${op.kind} ${op.eventId}: ${e.message}")
                }
                log.markSent(op)
            }
            ForecastScheduler.apply(context, api.forecast())
            ServerStatus.record(context, ok = true)
            return true
        } catch (e: IOException) {
            Log.w(TAG, "Sync failed", e)
            ServerStatus.record(context, ok = false, unauthorized = (e as? HttpException)?.code == 401)
            return false
        } catch (e: Exception) {
            Log.w(TAG, "Unexpected sync failure", e)
            ServerStatus.record(context, ok = false)
            return false
        }
    }
}

/** Remembers whether the last sync worked, for a small status line in the UI. */
object ServerStatus {
    fun record(context: Context, ok: Boolean, unauthorized: Boolean = false) {
        context.getSharedPreferences("server", Context.MODE_PRIVATE).edit()
            .putBoolean("last_ok", ok)
            .putBoolean("unauthorized", unauthorized)
            .putLong("last_attempt", System.currentTimeMillis())
            .apply()
    }

    fun lastOk(context: Context): Boolean =
        context.getSharedPreferences("server", Context.MODE_PRIVATE).getBoolean("last_ok", true)

    fun unauthorized(context: Context): Boolean =
        context.getSharedPreferences("server", Context.MODE_PRIVATE).getBoolean("unauthorized", false)
}

/** Runs [SyncManager.sync] whenever the network is available (one-off and hourly). */
class SyncJobService : JobService() {
    private val executor = Executors.newSingleThreadExecutor()

    override fun onStartJob(params: JobParameters): Boolean {
        executor.execute {
            val ok = SyncManager.sync(applicationContext)
            jobFinished(params, !ok)
        }
        return true
    }

    override fun onStopJob(params: JobParameters): Boolean = true

    override fun onDestroy() {
        executor.shutdown()
        super.onDestroy()
    }

    companion object {
        private const val JOB_NOW = 100
        private const val JOB_PERIODIC = 101

        /** Sync as soon as there is a network connection. */
        fun requestSync(context: Context) {
            if (!ServerConfig(context).isConfigured) return
            val js = context.getSystemService(JobScheduler::class.java)
            js.schedule(
                JobInfo.Builder(JOB_NOW, ComponentName(context, SyncJobService::class.java))
                    .setRequiredNetworkType(JobInfo.NETWORK_TYPE_ANY)
                    .setBackoffCriteria(30_000, JobInfo.BACKOFF_POLICY_EXPONENTIAL)
                    .build()
            )
            ensurePeriodic(context)
        }

        /** Hourly refresh so events logged elsewhere or model updates are picked up. */
        fun ensurePeriodic(context: Context) {
            val js = context.getSystemService(JobScheduler::class.java)
            if (!ServerConfig(context).isConfigured) {
                js.cancel(JOB_PERIODIC)
                return
            }
            if (js.getPendingJob(JOB_PERIODIC) != null) return
            js.schedule(
                JobInfo.Builder(JOB_PERIODIC, ComponentName(context, SyncJobService::class.java))
                    .setRequiredNetworkType(JobInfo.NETWORK_TYPE_ANY)
                    .setPeriodic(60 * 60 * 1000L)
                    .setPersisted(true)
                    .build()
            )
        }
    }
}
