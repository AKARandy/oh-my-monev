package id.ohmymonev.android.schedule

import android.app.Application
import android.content.Context
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.test.core.app.ApplicationProvider
import id.ohmymonev.core.schedule.ScheduleSettings
import java.time.DayOfWeek
import java.io.File
import java.util.UUID
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.async
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.After
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class TimeSettingsStoreTest {
    private val context = ApplicationProvider.getApplicationContext<Context>()
    private val job = SupervisorJob()
    private val file = File(context.cacheDir, "schedule-${UUID.randomUUID()}.preferences_pb")
    private val preferences = PreferenceDataStoreFactory.create(
        scope = CoroutineScope(Dispatchers.IO + job),
        produceFile = { file },
    )
    private val store = TimeSettingsStore(preferences)

    @After fun closeStore() = runBlocking { job.cancelAndJoin() }

    @Test fun slowReadSuspendsWithoutStartingAWriteTransaction() = runBlocking {
        val gate = kotlinx.coroutines.CompletableDeferred<Unit>()
        val entered = kotlinx.coroutines.CompletableDeferred<Unit>()
        val slow = object : androidx.datastore.core.DataStore<androidx.datastore.preferences.core.Preferences> {
            override val data = kotlinx.coroutines.flow.flow {
                entered.complete(Unit)
                gate.await()
                emit(androidx.datastore.preferences.core.emptyPreferences())
            }
            override suspend fun updateData(transform: suspend (androidx.datastore.preferences.core.Preferences) -> androidx.datastore.preferences.core.Preferences): androidx.datastore.preferences.core.Preferences =
                error("Reading settings must not write")
        }
        val result = kotlinx.coroutines.CoroutineScope(Dispatchers.Default).async { TimeSettingsStore(slow).settingsOnce() }
        entered.await()
        org.junit.Assert.assertFalse(result.isCompleted)
        gate.complete(Unit)
        assertEquals(ScheduleSettings(), result.await())
    }

    @Test fun freshStoreStartsWithPreviousReportAndSafeDefaults() = runBlocking {
        val s = store.settingsOnce()
        assertEquals(ScheduleSettings.ContentSource.PREVIOUS_REPORT, s.escalationSource)
        assertEquals(java.time.LocalTime.of(22, 30), s.escalationTime)
        assertEquals(5, s.reminderSnoozeMinutes)
        assertEquals(2, s.reminderRepeatLimit)
        org.junit.Assert.assertFalse(s.escalationEnabled)
    }

    @Test fun legacySharedDaysCarryOverToBothFeatures() = runBlocking {
        preferences.edit {
            it[stringPreferencesKey("active_days")] = "1,3,5"
        }
        val s = store.settingsOnce()
        val expected = setOf(DayOfWeek.MONDAY, DayOfWeek.WEDNESDAY, DayOfWeek.FRIDAY)
        assertEquals(expected, s.reminderDays)
        assertEquals(expected, s.escalationDays)
    }

    @Test fun oldAutofillKeysAreIgnoredAndEscalationSettingsSurvive() = runBlocking {
        preferences.edit {
            it[stringPreferencesKey("autofill_policy")] = "FILL_ONLY"
            it[intPreferencesKey("autofill_minutes_of_day")] = 21 * 60
            it[intPreferencesKey("escalation_minutes_of_day")] = 22 * 60 + 45
            it[stringPreferencesKey("escalation_source")] = "AUTOMATIC"
        }
        val s = store.settingsOnce()
        assertEquals(java.time.LocalTime.of(22, 45), s.escalationTime)
        assertEquals(ScheduleSettings.ContentSource.AUTOMATIC, s.escalationSource)
    }

    @Test fun invalidStoredSourceFallsBackToDefaultPreviousReport() = runBlocking {
        preferences.edit {
            it[stringPreferencesKey("escalation_source")] = "FILL_AND_SUBMIT"
        }
        assertEquals(ScheduleSettings.ContentSource.PREVIOUS_REPORT, store.settingsOnce().escalationSource)
    }

    @Test fun featureDaysAndSourceRoundTripIndependently() = runBlocking {
        val original = ScheduleSettings(
            reminderDays = setOf(DayOfWeek.MONDAY),
            escalationDays = setOf(DayOfWeek.FRIDAY),
            escalationSource = ScheduleSettings.ContentSource.AUTOMATIC,
        )
        store.save(original)
        assertEquals(original, store.settingsOnce())
        val changed = store.settingsOnce().copy(reminderDays = setOf(DayOfWeek.SUNDAY))
        store.save(changed)
        assertEquals(changed, store.settingsOnce())
        assertEquals(original.escalationDays, store.settingsOnce().escalationDays)
    }

    @Test fun emptyFeatureDaysDoNotTurnIntoEveryDay() = runBlocking {
        store.save(ScheduleSettings(escalationDays = emptySet()))
        assertEquals(emptySet<DayOfWeek>(), store.settingsOnce().escalationDays)
        assertEquals(DayOfWeek.entries.toSet(), store.settingsOnce().reminderDays)
    }

    @Test fun legacyMasterOffMigratesBothFeaturesOff() = runBlocking {
        preferences.edit {
            it[androidx.datastore.preferences.core.booleanPreferencesKey("master_enabled")] = false
            it[androidx.datastore.preferences.core.booleanPreferencesKey("reminder_enabled")] = true
            it[androidx.datastore.preferences.core.booleanPreferencesKey("escalation_enabled")] = true
        }
        val migrated = store.settingsOnce()
        org.junit.Assert.assertFalse(migrated.masterEnabled)
        org.junit.Assert.assertFalse(migrated.reminderEnabled)
        org.junit.Assert.assertFalse(migrated.escalationEnabled)
    }

    @Test fun savedEmergencyIsPreservedAcrossBuilds() = runBlocking {
        preferences.edit {
            it[androidx.datastore.preferences.core.booleanPreferencesKey("escalation_enabled")] = true
        }
        val settings = store.settingsOnce()
        assertTrue(settings.escalationEnabled)
        assertTrue(settings.reminderEnabled)
    }

    @Test fun previousReportSourceRoundTripsCleanly() = runBlocking {
        store.save(ScheduleSettings(escalationSource = ScheduleSettings.ContentSource.PREVIOUS_REPORT))
        assertEquals(ScheduleSettings.ContentSource.PREVIOUS_REPORT, store.settingsOnce().escalationSource)
    }

    @Test fun alarmAndRetryOptionsRoundTripAndValidate() = runBlocking {
        val custom = ScheduleSettings(
            reminderSnoozeMinutes = 15,
            reminderRingMinutes = 3,
            reminderRepeatLimit = -1,
            escalationRetryLimit = -1,
            escalationRetryIntervalMinutes = 5,
            escalationAiFallback = ScheduleSettings.AiFallback.TEMPLATE,
            escalationAlarmOnFail = false,
        )
        store.save(custom)
        assertEquals(custom, store.settingsOnce())

        preferences.edit {
            it[intPreferencesKey("reminder_snooze_minutes")] = 99
            it[intPreferencesKey("reminder_ring_minutes")] = 99
            it[intPreferencesKey("reminder_repeat_limit")] = 99
            it[intPreferencesKey("escalation_retry_limit")] = 99
            it[intPreferencesKey("escalation_retry_interval_minutes")] = 99
            it[stringPreferencesKey("escalation_ai_fallback")] = "UNKNOWN"
        }
        val defaulted = store.settingsOnce()
        val expectedDefaults = ScheduleSettings()
        assertEquals(expectedDefaults.reminderSnoozeMinutes, defaulted.reminderSnoozeMinutes)
        assertEquals(expectedDefaults.reminderRingMinutes, defaulted.reminderRingMinutes)
        assertEquals(expectedDefaults.reminderRepeatLimit, defaulted.reminderRepeatLimit)
        assertEquals(expectedDefaults.escalationRetryLimit, defaulted.escalationRetryLimit)
        assertEquals(expectedDefaults.escalationRetryIntervalMinutes, defaulted.escalationRetryIntervalMinutes)
        assertEquals(expectedDefaults.escalationAiFallback, defaulted.escalationAiFallback)
    }

}
