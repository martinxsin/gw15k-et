package cz.gw15ket.app.data

import android.app.job.JobInfo
import android.app.job.JobParameters
import android.app.job.JobScheduler
import android.app.job.JobService
import android.content.ComponentName
import android.content.Context
import cz.gw15ket.app.protocol.GoodWeUdpClient
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

/**
 * Lightweight Wi-Fi-only periodic sampler (every ~15 min) that appends one GW15K-ET
 * telemetry point to [TelemetryHistoryStore] so overnight charging and daytime PV curves
 * are captured even when the app UI is closed.
 */
class BackgroundSamplerJobService : JobService() {
    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var activeJob: Job? = null

    override fun onStartJob(params: JobParameters?): Boolean {
        activeJob?.cancel()
        activeJob = serviceScope.launch {
            try {
                val prefs = AppPreferencesRepository(applicationContext)
                val settings = prefs.settingsFlow.first()
                if (!settings.demoMode && settings.inverterIp.isNotBlank()) {
                    val client = GoodWeUdpClient(
                        host = settings.inverterIp,
                        port = settings.inverterPort,
                        commAddr = settings.commAddr,
                        timeoutMs = 1500,
                        maxRetries = 1,
                    )
                    try {
                        val snap = client.readSnapshot()
                        val store = TelemetryHistoryStore(applicationContext)
                        store.appendSample(
                            sample = TelemetryHistoryStore.fromSnapshot(snap),
                            isDemo = false,
                            minIntervalSec = 60L,
                        )
                    } finally {
                        client.close()
                    }
                }
            } catch (_: Exception) {
                // Silent ignore when phone is away from home Wi-Fi or inverter unreachable
            } finally {
                jobFinished(params, false)
            }
        }
        return true
    }

    override fun onStopJob(params: JobParameters?): Boolean {
        activeJob?.cancel()
        return true
    }

    override fun onDestroy() {
        super.onDestroy()
        serviceScope.cancel()
    }

    companion object {
        private const val JOB_ID = 15001
        private const val PERIODIC_INTERVAL_MS = 15L * 60L * 1000L

        fun schedule(context: Context) {
            val scheduler = context.getSystemService(Context.JOB_SCHEDULER_SERVICE) as? JobScheduler ?: return
            val existing = scheduler.getPendingJob(JOB_ID)
            if (existing != null) return

            val component = ComponentName(context, BackgroundSamplerJobService::class.java)
            val info = JobInfo.Builder(JOB_ID, component)
                .setRequiredNetworkType(JobInfo.NETWORK_TYPE_UNMETERED) // Wi-Fi only
                .setPeriodic(PERIODIC_INTERVAL_MS)
                .build()
            runCatching { scheduler.schedule(info) }
        }

        fun cancel(context: Context) {
            val scheduler = context.getSystemService(Context.JOB_SCHEDULER_SERVICE) as? JobScheduler ?: return
            scheduler.cancel(JOB_ID)
        }
    }
}
