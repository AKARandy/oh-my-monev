package id.ohmymonev.android.schedule

import android.content.Context
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.ListenableWorker
import androidx.work.NetworkType
import androidx.work.PeriodicWorkRequest
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import id.ohmymonev.android.data.ActionLog
import id.ohmymonev.android.data.SessionRepository
import id.ohmymonev.android.data.SessionSnapshot
import id.ohmymonev.android.engine.NetworkStatus
import id.ohmymonev.android.engine.SessionProbe
import id.ohmymonev.core.enginecore.SessionState
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.withTimeoutOrNull

/**
 * Battery-safe background check every 8 hours: renews Monev's session cookie
 * before it goes stale and alerts the user early if the login expired.
 */
class SessionKeepAliveWorker(
    context: Context,
    params: WorkerParameters,
) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result {
        val repo = SessionRepository.get(applicationContext)
        repo.awaitLoaded()
        return runSessionKeepAlive(
            snapshot = repo.state.value,
            isOnline = { NetworkStatus.isOnline(applicationContext) },
            probe = { withTimeoutOrNull(30_000) { SessionProbe(applicationContext).check() } },
            onExpired = { NotificationFactory.notifySessionExpired(applicationContext) },
            onActive = { NotificationFactory.cancelSessionExpired(applicationContext) },
            log = { detail -> ActionLog.record(applicationContext, "session.keepalive", detail) },
        )
    }
}

internal suspend fun runSessionKeepAlive(
    snapshot: SessionSnapshot,
    isOnline: () -> Boolean,
    probe: suspend () -> SessionState?,
    onExpired: () -> Unit,
    onActive: () -> Unit,
    log: (String) -> Unit = {},
): ListenableWorker.Result {
    if (!SessionKeepAliveWork.shouldSchedule(snapshot) || !isOnline()) {
        return ListenableWorker.Result.success()
    }
    val state = probe()
    val stateName = when (state) {
        SessionState.ACTIVE -> "ACTIVE"
        SessionState.EXPIRED -> "EXPIRED"
        SessionState.UNKNOWN -> "UNKNOWN"
        null -> "TIMEOUT"
    }
    log("state=$stateName")
    when (state) {
        SessionState.EXPIRED -> onExpired()
        SessionState.ACTIVE -> onActive()
        else -> Unit
    }
    return ListenableWorker.Result.success()
}

internal object SessionKeepAliveWork {
    const val UNIQUE_NAME = "session-keepalive"
    const val INTERVAL_HOURS = 8L

    fun shouldSchedule(snapshot: SessionSnapshot): Boolean =
        !snapshot.signedOut && (snapshot.hasToken || snapshot.record?.active == true)

    fun request(): PeriodicWorkRequest = PeriodicWorkRequestBuilder<SessionKeepAliveWorker>(
        INTERVAL_HOURS,
        TimeUnit.HOURS,
    ).setConstraints(
        Constraints.Builder()
            .setRequiredNetworkType(NetworkType.CONNECTED)
            .setRequiresBatteryNotLow(true)
            .build(),
    ).build()

    fun sync(context: Context, snapshot: SessionSnapshot) {
        runCatching {
            val manager = WorkManager.getInstance(context)
            if (shouldSchedule(snapshot)) {
                manager.enqueueUniquePeriodicWork(
                    UNIQUE_NAME,
                    ExistingPeriodicWorkPolicy.KEEP,
                    request(),
                )
            } else {
                manager.cancelUniqueWork(UNIQUE_NAME)
            }
        }
    }
}
