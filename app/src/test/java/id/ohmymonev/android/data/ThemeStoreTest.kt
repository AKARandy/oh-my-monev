package id.ohmymonev.android.data

import android.app.Application
import android.content.Context
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class ThemeStoreTest {
    private lateinit var context: Context

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        context.getSharedPreferences("app_theme", Context.MODE_PRIVATE).edit().clear().commit()
    }

    @Test
    fun defaultsToSystemWhenUnset() {
        assertEquals(ThemeMode.SYSTEM, ThemeStore.read(context))
    }

    @Test
    fun roundTripsLightDarkAndSystem() {
        ThemeStore.save(context, ThemeMode.LIGHT)
        assertEquals(ThemeMode.LIGHT, ThemeStore.read(context))

        ThemeStore.save(context, ThemeMode.DARK)
        assertEquals(ThemeMode.DARK, ThemeStore.read(context))

        ThemeStore.save(context, ThemeMode.SYSTEM)
        assertEquals(ThemeMode.SYSTEM, ThemeStore.read(context))
    }

    @Test
    fun fallsBackToSystemOnCorruptValue() {
        context.getSharedPreferences("app_theme", Context.MODE_PRIVATE)
            .edit()
            .putString("mode", "INVALID_MODE")
            .commit()

        assertEquals(ThemeMode.SYSTEM, ThemeStore.read(context))
    }
}
