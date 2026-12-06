package id.ohmymonev.android.diagnostics

import android.content.ComponentName
import android.content.pm.PackageManager
import com.github.takahirom.roborazzi.captureRoboImage
import id.ohmymonev.android.MainActivity
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.xmlpull.v1.XmlPullParser

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], application = android.app.Application::class, qualifiers = "w411dp-h891dp-xhdpi")
class DiagnosticsScreenTest {
    @Test fun recoveryScreenNeedsNoSessionOrAutomation() {
        val controller = Robolectric.buildActivity(DiagnosticsActivity::class.java).setup()
        val activity = controller.get()
        val pm = activity.packageManager
        val info = pm.getActivityInfo(ComponentName(activity, DiagnosticsActivity::class.java), 0)
        assertTrue(info.exported)
        assertTrue(info.processName.endsWith(":diagnostics"))

        val mainInfo = pm.getActivityInfo(ComponentName(activity, MainActivity::class.java), PackageManager.GET_META_DATA)
        val shortcutsResId = mainInfo.metaData?.getInt("android.app.shortcuts", 0) ?: 0
        assertTrue(shortcutsResId != 0)

        var targetPackage: String? = null
        var targetClass: String? = null
        activity.resources.getXml(shortcutsResId).use { parser ->
            while (parser.eventType != XmlPullParser.END_DOCUMENT) {
                if (parser.eventType == XmlPullParser.START_TAG && parser.name == "intent") {
                    targetPackage = parser.getAttributeValue("http://schemas.android.com/apk/res/android", "targetPackage")
                    targetClass = parser.getAttributeValue("http://schemas.android.com/apk/res/android", "targetClass")
                    break
                }
                parser.next()
            }
        }
        assertEquals(activity.packageName, targetPackage)
        assertEquals(DiagnosticsActivity::class.java.name, targetClass)

        val root = File(System.getProperty("user.dir")).parentFile
        activity.window.decorView.captureRoboImage(
            File(root, "app/build/screenshots/anr-diagnostics.png").apply { parentFile?.mkdirs() }.absolutePath,
        )
        controller.pause().stop().destroy()
    }
}
