package id.ohmymonev.android.schedule

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import id.ohmymonev.core.schedule.ScheduleCalculator
import java.time.LocalDate
import kotlinx.coroutines.ensureActive

class ReminderReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        ReceiverWork.launch(this) { handle(context, intent) }
    }

    private suspend fun handle(context: Context, intent: Intent) {
        id.ohmymonev.android.data.ActionLog.record(context, "alarm.received", "ReminderReceiver")
        if (intent.action != ACTION_REMINDER) return
        val settings = TimeSettingsStore(context).settingsOnce()
        kotlin.coroutines.coroutineContext.ensureActive()
        val repo = id.ohmymonev.android.data.SessionRepository.get(context)
        repo.awaitLoaded()
        kotlin.coroutines.coroutineContext.ensureActive()
        val date = intent.getStringExtra("date")?.let { runCatching { LocalDate.parse(it) }.getOrNull() }
            ?: LocalDate.now(ScheduleCalculator.asiaJakarta)
        val calendar = WorkDaysStore(context)
        val shouldCheckReminder = settings.masterEnabled && settings.reminderEnabled &&
            date.dayOfWeek in settings.reminderDays && calendar.isWorkday(date)
        if (shouldCheckReminder) {
            val session = repo.state.value
            if (!session.hasToken && !session.signedOut && session.record?.active == true) {
                kotlinx.coroutines.withTimeoutOrNull(25_000) { id.ohmymonev.android.engine.SessionProbe(context).check() }
            }
            val updated = repo.state.value
            if (!updated.usable && !updated.signedOut && updated.record?.active == false) {
                NotificationFactory.notifySessionExpired(context)
            }
        }
        if (FeatureReadiness.read(context).ready && shouldCheckReminder) {
            ReminderController.enqueue(context, calendar.lastAccount(), date)
            kotlin.coroutines.coroutineContext.ensureActive()
            GuardService.tryEnsure(context)
        }
        if (settings.masterEnabled) AlarmScheduler.armAll(context, settings)
    }

    companion object {
        const val ACTION_REMINDER = "id.ohmymonev.android.schedule.ACTION_REMINDER"
    }
}
