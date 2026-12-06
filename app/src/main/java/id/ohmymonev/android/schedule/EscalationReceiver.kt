package id.ohmymonev.android.schedule

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import id.ohmymonev.android.data.SessionRepository
import kotlinx.coroutines.ensureActive

/**
 * Alarm pengisian darurat 22:30 (default) — satu-satunya pengisi otomatis, selalu
 * isi lalu kirim.
 */
class EscalationReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        ReceiverWork.launch(this) { handle(context, intent) }
    }

    private suspend fun handle(context: Context, intent: Intent) {
        id.ohmymonev.android.data.ActionLog.record(context, "alarm.received", "EscalationReceiver")
        val settings = TimeSettingsStore(context).settingsOnce()
        kotlin.coroutines.coroutineContext.ensureActive()
        val repo = SessionRepository.get(context)
        repo.awaitLoaded()
        kotlin.coroutines.coroutineContext.ensureActive()
        try {
            val today = java.time.LocalDate.now(id.ohmymonev.core.schedule.ScheduleCalculator.asiaJakarta)
            val shouldEscalate = settings.masterEnabled && settings.escalationEnabled &&
                today.dayOfWeek in settings.escalationDays && WorkDaysStore(context).isWorkday(today)
            if (!shouldEscalate) return
            val session = repo.state.value
            if (!session.hasToken && !session.signedOut && session.record?.active == true) {
                kotlinx.coroutines.withTimeoutOrNull(25_000) { id.ohmymonev.android.engine.SessionProbe(context).check() }
            }
            val updated = repo.state.value
            if (!updated.usable && !updated.signedOut && updated.record?.active == false) {
                NotificationFactory.notifySessionExpired(context)
            }
            if (!FeatureReadiness.read(context).ready) return
            kotlin.coroutines.coroutineContext.ensureActive()
            AutoFillService.start(context)
        } finally {
            if (settings.masterEnabled) AlarmScheduler.armAll(context, settings)
        }
    }

    companion object {
        const val ACTION_ESCALATION = "id.ohmymonev.android.schedule.ACTION_ESCALATION"
    }
}
