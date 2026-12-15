package id.ohmymonev.android.schedule

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import id.ohmymonev.core.schedule.ScheduleSettings
import java.time.DayOfWeek
import java.time.LocalTime
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.sync.Mutex

/* Versi store terpisah agar kunci tak bentrok kalau lead menambah DataStore lain. */
private val Context.scheduleDataStore: DataStore<Preferences> by preferencesDataStore(
    name = "schedule_settings",
)

/**
 * Bungkus DataStore<Preferences> untuk [ScheduleSettings].
 * Waktu disimpan sebagai menit-sejak-tengah-malam (stabil & tahan format salah).
 * Dependensi: androidx.datastore:datastore-preferences:1.1.1 (diminta ke lead).
 */
class TimeSettingsStore internal constructor(private val dataStore: DataStore<Preferences>) {
    constructor(context: Context) : this(context.scheduleDataStore)

    private object Keys {
        val REMINDER_MINUTES = intPreferencesKey("reminder_minutes_of_day")
        val ESCALATION_MINUTES = intPreferencesKey("escalation_minutes_of_day")
        val ACTIVE_DAYS = stringPreferencesKey("active_days") // Kunci lama untuk migrasi hari bersama.
        val REMINDER_DAYS = stringPreferencesKey("reminder_days")
        val ESCALATION_DAYS = stringPreferencesKey("escalation_days")
        val ESCALATION_SOURCE = stringPreferencesKey("escalation_source")
        val MASTER_ENABLED = booleanPreferencesKey("master_enabled")
        val REMINDER_ENABLED = booleanPreferencesKey("reminder_enabled")
        val ESCALATION_ENABLED = booleanPreferencesKey("escalation_enabled")
        val REMINDER_SNOOZE_MINUTES = intPreferencesKey("reminder_snooze_minutes")
        val REMINDER_RING_MINUTES = intPreferencesKey("reminder_ring_minutes")
        val REMINDER_REPEAT_LIMIT = intPreferencesKey("reminder_repeat_limit")
        val ESCALATION_RETRY_LIMIT = intPreferencesKey("escalation_retry_limit")
        val ESCALATION_RETRY_INTERVAL_MINUTES = intPreferencesKey("escalation_retry_interval_minutes")
        val ESCALATION_AI_FALLBACK = stringPreferencesKey("escalation_ai_fallback")
        val ESCALATION_ALARM_ON_FAIL = booleanPreferencesKey("escalation_alarm_on_fail")
    }

    val settings: Flow<ScheduleSettings> = dataStore.data.map { build(it) }

    /** Read a snapshot without writing to the store. */
    suspend fun settingsOnce(): ScheduleSettings = dataStore.data.first().let(::build)

    suspend fun save(settings: ScheduleSettings) {
        dataStore.edit { prefs ->
            prefs[Keys.REMINDER_MINUTES] = settings.reminderTime.toSecondOfDay() / 60
            prefs[Keys.ESCALATION_MINUTES] = settings.escalationTime.toSecondOfDay() / 60
            prefs[Keys.REMINDER_DAYS] = settings.reminderDays.sortedBy { it.value }.joinToString(",") { it.value.toString() }
            prefs[Keys.ESCALATION_DAYS] = settings.escalationDays.sortedBy { it.value }.joinToString(",") { it.value.toString() }
            prefs[Keys.ESCALATION_SOURCE] = settings.escalationSource.name
            prefs[Keys.MASTER_ENABLED] = settings.masterEnabled
            prefs[Keys.REMINDER_ENABLED] = settings.reminderEnabled
            prefs[Keys.ESCALATION_ENABLED] = settings.escalationEnabled
            prefs[Keys.REMINDER_SNOOZE_MINUTES] = settings.reminderSnoozeMinutes
            prefs[Keys.REMINDER_RING_MINUTES] = settings.reminderRingMinutes
            prefs[Keys.REMINDER_REPEAT_LIMIT] = settings.reminderRepeatLimit
            prefs[Keys.ESCALATION_RETRY_LIMIT] = settings.escalationRetryLimit
            prefs[Keys.ESCALATION_RETRY_INTERVAL_MINUTES] = settings.escalationRetryIntervalMinutes
            prefs[Keys.ESCALATION_AI_FALLBACK] = settings.escalationAiFallback.name
            prefs[Keys.ESCALATION_ALARM_ON_FAIL] = settings.escalationAlarmOnFail
        }
    }

    companion object {
        internal val saveMutex = Mutex()
        private val DEFAULT = ScheduleSettings()
        private val ALLOWED_SNOOZE = setOf(5, 10, 15, 30)
        private val ALLOWED_RING = setOf(1, 3, 5)
        private val ALLOWED_REMINDER_REPEAT = setOf(0, 1, 2, -1)
        private val ALLOWED_RETRY_LIMIT = setOf(0, 2, 4, -1)
        private val ALLOWED_RETRY_INTERVAL = setOf(5, 10, 15, 30)

        private fun build(prefs: Preferences): ScheduleSettings {
            val legacyDays = activeDays(prefs[Keys.ACTIVE_DAYS])
            val storedMaster = prefs[Keys.MASTER_ENABLED]
            val reminderEnabled = if (storedMaster == false) false else (prefs[Keys.REMINDER_ENABLED] ?: DEFAULT.reminderEnabled)
            val escalationEnabled = if (storedMaster == false) false else (prefs[Keys.ESCALATION_ENABLED] ?: DEFAULT.escalationEnabled)
            return ScheduleSettings(
                reminderTime = minutesOfDay(prefs, Keys.REMINDER_MINUTES, DEFAULT.reminderTime),
                escalationTime = minutesOfDay(prefs, Keys.ESCALATION_MINUTES, DEFAULT.escalationTime),
                reminderDays = readDays(prefs[Keys.REMINDER_DAYS], legacyDays),
                escalationDays = readDays(prefs[Keys.ESCALATION_DAYS], legacyDays),
                escalationSource = prefs[Keys.ESCALATION_SOURCE]?.toSourceOrNull() ?: DEFAULT.escalationSource,
                masterEnabled = if (storedMaster == false) false else (reminderEnabled || escalationEnabled),
                reminderEnabled = reminderEnabled,
                escalationEnabled = escalationEnabled,
                reminderSnoozeMinutes = prefs[Keys.REMINDER_SNOOZE_MINUTES]?.takeIf { it in ALLOWED_SNOOZE } ?: DEFAULT.reminderSnoozeMinutes,
                reminderRingMinutes = prefs[Keys.REMINDER_RING_MINUTES]?.takeIf { it in ALLOWED_RING } ?: DEFAULT.reminderRingMinutes,
                reminderRepeatLimit = prefs[Keys.REMINDER_REPEAT_LIMIT]?.takeIf { it in ALLOWED_REMINDER_REPEAT } ?: DEFAULT.reminderRepeatLimit,
                escalationRetryLimit = prefs[Keys.ESCALATION_RETRY_LIMIT]?.takeIf { it in ALLOWED_RETRY_LIMIT } ?: DEFAULT.escalationRetryLimit,
                escalationRetryIntervalMinutes = prefs[Keys.ESCALATION_RETRY_INTERVAL_MINUTES]?.takeIf { it in ALLOWED_RETRY_INTERVAL } ?: DEFAULT.escalationRetryIntervalMinutes,
                escalationAiFallback = prefs[Keys.ESCALATION_AI_FALLBACK]?.toAiFallbackOrNull() ?: DEFAULT.escalationAiFallback,
                escalationAlarmOnFail = prefs[Keys.ESCALATION_ALARM_ON_FAIL] ?: DEFAULT.escalationAlarmOnFail,
            )
        }

        private fun minutesOfDay(prefs: Preferences, key: Preferences.Key<Int>, fallback: LocalTime): LocalTime {
            val minutes = prefs[key] ?: return fallback
            return try {
                LocalTime.ofSecondOfDay(minutes * 60L)
            } catch (_: Exception) {
                fallback
            }
        }

        private fun activeDays(raw: String?): Set<DayOfWeek> {
            val text = raw ?: return DayOfWeek.entries.toSet()
            val parsed = text.split(',').mapNotNull { it.trim().toIntOrNull() }
                .filter { it in DayOfWeek.entries.map { d -> d.value } }
                .map { DayOfWeek.of(it) }.toSet()
            return parsed.ifEmpty { DayOfWeek.entries.toSet() }
        }

        private fun String.toSourceOrNull(): ScheduleSettings.ContentSource? = try {
            ScheduleSettings.ContentSource.valueOf(this)
        } catch (_: IllegalArgumentException) {
            null
        }

        private fun String.toAiFallbackOrNull(): ScheduleSettings.AiFallback? = try {
            ScheduleSettings.AiFallback.valueOf(this)
        } catch (_: IllegalArgumentException) {
            null
        }

        private fun readDays(raw: String?, fallback: Set<DayOfWeek>): Set<DayOfWeek> =
            raw?.split(',')?.mapNotNull { it.trim().toIntOrNull() }
                ?.filter { it in 1..7 }?.map { DayOfWeek.of(it) }?.toSet() ?: fallback

    }
}
