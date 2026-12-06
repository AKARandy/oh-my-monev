package id.ohmymonev.android.schedule

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import id.ohmymonev.android.data.SessionRepository

internal data class FeatureReadiness(val session: Boolean, val location: Boolean, val notifications: Boolean) {
    val ready get() = session && notifications

    fun missing(): String = listOfNotNull(
        "Login ke Monev".takeUnless { session },
        "Aktifkan notifikasi".takeUnless { notifications },
    ).joinToString(" dan ")

    companion object {
        fun backgroundLocation(context: Context): Boolean = android.os.Build.VERSION.SDK_INT < 29 ||
            ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_BACKGROUND_LOCATION) == PackageManager.PERMISSION_GRANTED

        fun read(context: Context, session: Boolean = SessionRepository.get(context).state.value.usable) =
            FeatureReadiness(
                session,
                ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED,
                NotificationManagerCompat.from(context).areNotificationsEnabled(),
            )

        suspend fun readReady(context: Context): FeatureReadiness {
            SessionRepository.get(context).awaitLoaded()
            return read(context)
        }

        suspend fun rearm(context: Context) = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
            val settings = TimeSettingsStore(context).settingsOnce()
            val readiness = readReady(context)
            SessionKeepAliveWork.sync(context, SessionRepository.get(context).state.value)
            AlarmScheduler.armAll(context, settings)
            if (readiness.ready) {
                if (settings.masterEnabled) GuardService.tryEnsure(context)
            } else if (!SessionRepository.get(context).state.value.initializing) {
                ReminderController.clear(context)
                context.stopService(android.content.Intent(context, GuardService::class.java))
            }
        }
    }
}
