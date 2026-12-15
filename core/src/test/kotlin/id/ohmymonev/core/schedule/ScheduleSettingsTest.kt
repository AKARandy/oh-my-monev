package id.ohmymonev.core.schedule

import org.junit.Assert.assertEquals
import org.junit.Test
import java.time.DayOfWeek
import java.time.LocalTime

class ScheduleSettingsTest {

    @Test
    fun `defaults match the locked night ladder D7`() {
        val s = ScheduleSettings()
        assertEquals(LocalTime.of(20, 0), s.reminderTime)
        assertEquals(LocalTime.of(22, 30), s.escalationTime)
    }

    @Test
    fun `default active days are all seven days`() {
        val s = ScheduleSettings()
        assertEquals(DayOfWeek.entries.toSet(), s.reminderDays)
        assertEquals(DayOfWeek.entries.toSet(), s.escalationDays)
    }

    @Test
    fun `default source is previous report and defaults match`() {
        val s = ScheduleSettings()
        assertEquals(ScheduleSettings.ContentSource.PREVIOUS_REPORT, s.escalationSource)
        assertEquals(5, s.reminderSnoozeMinutes)
        assertEquals(2, s.reminderRepeatLimit)
        assertEquals(10, s.escalationRetryIntervalMinutes)
    }
}
