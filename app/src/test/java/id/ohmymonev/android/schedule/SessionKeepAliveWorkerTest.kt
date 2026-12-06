package id.ohmymonev.android.schedule

import android.app.Application
import android.app.Notification
import android.content.Context
import androidx.test.core.app.ApplicationProvider
import androidx.work.ListenableWorker
import androidx.work.NetworkType
import id.ohmymonev.android.MainActivity
import id.ohmymonev.android.data.SessionRecord
import id.ohmymonev.android.data.SessionSnapshot
import id.ohmymonev.core.enginecore.SessionState
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class SessionKeepAliveWorkerTest {
    private val context = ApplicationProvider.getApplicationContext<Context>()

    @Test fun workRequestUsesEightHourIntervalConnectedNetworkAndBatteryGuard() {
        val request = SessionKeepAliveWork.request()
        assertEquals(8 * 3_600_000L, request.workSpec.intervalDuration)
        assertEquals(NetworkType.CONNECTED, request.workSpec.constraints.requiredNetworkType)
        assertTrue(request.workSpec.constraints.requiresBatteryNotLow())
    }

    @Test fun shouldScheduleCoversAllSessionStates() {
        assertFalse(SessionKeepAliveWork.shouldSchedule(SessionSnapshot()))
        assertTrue(SessionKeepAliveWork.shouldSchedule(SessionSnapshot(SessionRecord(true, "2026-12-06T00:00:00Z"), hasToken = true)))
        assertTrue(SessionKeepAliveWork.shouldSchedule(SessionSnapshot(hasToken = true)))
        assertTrue(SessionKeepAliveWork.shouldSchedule(SessionSnapshot(SessionRecord(true, "2026-12-06T00:00:00Z"), hasToken = false)))
        assertFalse(SessionKeepAliveWork.shouldSchedule(SessionSnapshot(SessionRecord(false, "2026-12-06T00:00:00Z"), hasToken = false)))
        assertFalse(SessionKeepAliveWork.shouldSchedule(SessionSnapshot(SessionRecord(false, "2026-12-06T00:00:00Z"), hasToken = false, signedOut = true)))
    }

    @Test fun runSessionKeepAliveHandlesActiveExpiredTimeoutOfflineAndSignedOutWithoutRetry() = runBlocking {
        val activeSnapshot = SessionSnapshot(SessionRecord(true, "2026-12-06T00:00:00Z"), hasToken = true)

        var activeCalls = 0
        var expiredCalls = 0
        val activeResult = runSessionKeepAlive(
            snapshot = activeSnapshot,
            isOnline = { true },
            probe = { SessionState.ACTIVE },
            onExpired = { expiredCalls++ },
            onActive = { activeCalls++ },
        )
        assertEquals(ListenableWorker.Result.success(), activeResult)
        assertEquals(1, activeCalls)
        assertEquals(0, expiredCalls)

        val expiredResult = runSessionKeepAlive(
            snapshot = activeSnapshot,
            isOnline = { true },
            probe = { SessionState.EXPIRED },
            onExpired = { expiredCalls++ },
            onActive = { activeCalls++ },
        )
        assertEquals(ListenableWorker.Result.success(), expiredResult)
        assertEquals(1, activeCalls)
        assertEquals(1, expiredCalls)

        for (state in listOf(SessionState.UNKNOWN, null)) {
            val transientResult = runSessionKeepAlive(
                snapshot = activeSnapshot,
                isOnline = { true },
                probe = { state },
                onExpired = { expiredCalls++ },
                onActive = { activeCalls++ },
            )
            assertEquals(ListenableWorker.Result.success(), transientResult)
        }
        assertEquals(1, activeCalls)
        assertEquals(1, expiredCalls)

        var probeCalls = 0
        assertEquals(
            ListenableWorker.Result.success(),
            runSessionKeepAlive(
                snapshot = activeSnapshot,
                isOnline = { false },
                probe = { probeCalls++; SessionState.ACTIVE },
                onExpired = {},
                onActive = {},
            ),
        )
        assertEquals(
            ListenableWorker.Result.success(),
            runSessionKeepAlive(
                snapshot = SessionSnapshot(hasToken = false, signedOut = true),
                isOnline = { true },
                probe = { probeCalls++; SessionState.ACTIVE },
                onExpired = {},
                onActive = {},
            ),
        )
        assertEquals(0, probeCalls)
    }

    @Test fun sessionExpiredNotificationDeepLinksToSessionTab() {
        val notification = NotificationFactory(context).sessionExpired()
        assertEquals("Sesi Monev berakhir", notification.extras.getString(Notification.EXTRA_TITLE))
        assertEquals(
            "Ketuk untuk login kembali di tab Sesi agar jadwal tetap berjalan",
            notification.extras.getString(Notification.EXTRA_TEXT),
        )
        val savedIntent = Shadows.shadowOf(notification.contentIntent).savedIntent
        assertEquals(MainActivity::class.java.name, savedIntent.component?.className)
        assertEquals(NotificationFactory.TAB_SESSION_EXTRA, savedIntent.getStringExtra(NotificationFactory.EXTRA_OPEN_TAB))
    }
}
