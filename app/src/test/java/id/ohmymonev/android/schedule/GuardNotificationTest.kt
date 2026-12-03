package id.ohmymonev.android.schedule

import android.app.Application
import android.app.Notification
import android.graphics.Bitmap
import android.graphics.Canvas
import android.view.View
import android.widget.FrameLayout
import androidx.test.core.app.ApplicationProvider
import java.io.File
import java.time.LocalDate
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class, qualifiers = "w411dp-h891dp-xhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class GuardNotificationTest {

    @Test
    fun formatsTodayFutureAndEmergencyGuardNotificationsWithoutPrefix() {
        val app = ApplicationProvider.getApplicationContext<Application>()
        val factory = NotificationFactory(app)
        val output = File(System.getProperty("user.dir"), "build/guard-proof").apply { mkdirs() }

        fun assertAndRender(fileName: String, notification: Notification, expectedTitle: String, expectedText: String) {
            val title = notification.extras.getCharSequence(Notification.EXTRA_TITLE)?.toString()
            val text = notification.extras.getCharSequence(Notification.EXTRA_TEXT)?.toString()
            assertEquals(expectedTitle, title)
            assertEquals(expectedText, text)

            val builder = Notification.Builder.recoverBuilder(app, notification)
            val view = (builder.createBigContentView() ?: builder.createContentView())
                .apply(app, FrameLayout(app))
            val width = (385 * app.resources.displayMetrics.density).toInt()
            view.measure(
                View.MeasureSpec.makeMeasureSpec(width, View.MeasureSpec.EXACTLY),
                View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED),
            )
            view.layout(0, 0, width, view.measuredHeight)
            val bitmap = Bitmap.createBitmap(width, view.measuredHeight, Bitmap.Config.ARGB_8888)
            val canvas = Canvas(bitmap)
            canvas.drawColor(android.graphics.Color.WHITE)
            view.draw(canvas)
            File(output, "$fileName.png").outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
        }

        val todayNotif = factory.guard(
            nextFireISO = "2026-11-23T19:00:00+07:00",
            feature = "Alarm absen",
            today = LocalDate.of(2026, 11, 23),
        )
        assertAndRender(
            "guard-today",
            todayNotif,
            "Alarm absen berikutnya",
            "Hari ini, 19.00 WIB",
        )

        val futureNotif = factory.guard(
            nextFireISO = "2026-11-23T19:00:00+07:00",
            feature = "Alarm absen",
            today = LocalDate.of(2026, 11, 22),
        )
        assertAndRender(
            "guard-future",
            futureNotif,
            "Alarm absen berikutnya",
            "Senin, 23 November · 19.00 WIB",
        )

        val emergencyNotif = factory.guard(
            nextFireISO = "2026-11-23T22:30:00+07:00",
            feature = "Pengisian darurat",
            today = LocalDate.of(2026, 11, 22),
        )
        assertEquals(
            "Pengisian darurat berikutnya",
            emergencyNotif.extras.getCharSequence(Notification.EXTRA_TITLE)?.toString(),
        )
        assertEquals(
            "Senin, 23 November · 22.30 WIB",
            emergencyNotif.extras.getCharSequence(Notification.EXTRA_TEXT)?.toString(),
        )

        val otherStates = listOf(
            factory.guard(nextFireISO = null, error = "Izin alarm dicabut"),
            factory.guard(nextFireISO = null),
            factory.autofillProgress(),
        )
        for (notif in otherStates) {
            val title = notif.extras.getCharSequence(Notification.EXTRA_TITLE)?.toString().orEmpty()
            assertFalse("Unexpected prefix in title: $title", title.contains("oh-my-monev:", ignoreCase = true))
        }
    }
}
