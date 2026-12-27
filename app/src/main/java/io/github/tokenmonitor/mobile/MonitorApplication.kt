package io.github.tokenmonitor.mobile

import android.app.Application
import android.content.Context
import androidx.work.*
import io.github.tokenmonitor.mobile.data.Repository
import io.github.tokenmonitor.mobile.data.Vault
import io.github.tokenmonitor.mobile.network.Gateway
import io.github.tokenmonitor.mobile.updates.AppUpdates
import io.github.tokenmonitor.mobile.widget.Widgets
import kotlinx.coroutines.CancellationException
import java.util.concurrent.TimeUnit

class MonitorApplication : Application() {
    // Lazy by design. Xiaomi's :widgetProvider process reads only the display projection.
    internal val updates by lazy { AppUpdates(this) }
    internal val repository by lazy {
        Repository(Vault(this), Gateway(), send = { Alerts.post(this, it) }) { saved ->
            schedule(if (saved.connections.isEmpty()) 0 else saved.intervalMinutes)
            Alerts.reconcile(this, saved)
            Widgets.publish(this, saved)
        }
    }

    private var scheduled: Int? = null

    private fun schedule(minutes: Int) {
        if (scheduled == minutes) return
        val wm = WorkManager.getInstance(this)
        if (minutes == 0) {
            wm.cancelUniqueWork(PERIODIC)
        } else {
            val request = PeriodicWorkRequestBuilder<RefreshWorker>(minutes.toLong(), TimeUnit.MINUTES)
                .setInitialDelay(minutes.toLong(), TimeUnit.MINUTES)
                .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
                .build()
            wm.enqueueUniquePeriodicWork(PERIODIC, ExistingPeriodicWorkPolicy.UPDATE, request)
        }
        scheduled = minutes
    }

    companion object {
        private const val PERIODIC = "monitor.periodic"
        fun refreshOnce(context: Context) {
            val request = OneTimeWorkRequestBuilder<RefreshWorker>()
                .apply { if (android.os.Build.VERSION.SDK_INT >= 31) setExpedited(OutOfQuotaPolicy.RUN_AS_NON_EXPEDITED_WORK_REQUEST) }
                .build()
            WorkManager.getInstance(context).enqueueUniqueWork("monitor.tap", ExistingWorkPolicy.KEEP, request)
        }
    }
}

class RefreshWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result = try {
        (applicationContext as MonitorApplication).repository.refresh()
        Result.success()
    } catch (e: CancellationException) {
        throw e
    } catch (_: Exception) {
        Result.failure()
    }
}
