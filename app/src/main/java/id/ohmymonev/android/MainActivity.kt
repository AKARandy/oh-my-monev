package id.ohmymonev.android

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.launch
import androidx.activity.compose.setContent
import id.ohmymonev.android.schedule.NotificationFactory
import id.ohmymonev.android.ui.AppRoot
import id.ohmymonev.android.ui.TAB_SESSION

/** Host layar utama; seluruh UI ada di package ui (tab Beranda/Jadwal/Log). */
class MainActivity : ComponentActivity() {
    private var requestedTab by mutableStateOf<Int?>(null)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        (application as? OhMyMonevApp)?.ensureAutomationStarted(fromMainActivity = true)
        openReminderSite(intent)
        handleTabIntent(intent)
        setContent {
            AppRoot(
                requestedTab = requestedTab,
                onConsumeRequestedTab = { requestedTab = null },
            )
        }
    }
    override fun dispatchTouchEvent(event: android.view.MotionEvent): Boolean {
        if (BuildConfig.DEBUG && event.actionMasked == android.view.MotionEvent.ACTION_UP) {
            id.ohmymonev.android.data.ActionLog.record(this, "ui.touch")
        }
        return super.dispatchTouchEvent(event)
    }

    override fun dispatchKeyEvent(event: android.view.KeyEvent): Boolean {
        if (BuildConfig.DEBUG && event.action == android.view.KeyEvent.ACTION_UP) {
            id.ohmymonev.android.data.ActionLog.record(this, "ui.key")
        }
        return super.dispatchKeyEvent(event)
    }

    override fun onResume() {
        super.onResume()
        visible = true
        val readiness = id.ohmymonev.android.schedule.FeatureReadiness.read(this)
        id.ohmymonev.android.data.ActionLog.record(this, "activity.resume",
            "session=${readiness.session} location=${readiness.location} notifications=${readiness.notifications}")
        lifecycleScope.launch { id.ohmymonev.android.schedule.FeatureReadiness.rearm(applicationContext) }
    }

    override fun onPause() {
        visible = false
        super.onPause()
    }

    override fun onDestroy() {
        visible = false
        super.onDestroy()
    }

    override fun onNewIntent(intent: android.content.Intent) {
        super.onNewIntent(intent)
        openReminderSite(intent)
        handleTabIntent(intent)
    }

    private fun handleTabIntent(intent: android.content.Intent) {
        if (intent.getStringExtra(NotificationFactory.EXTRA_OPEN_TAB) == NotificationFactory.TAB_SESSION_EXTRA) {
            intent.removeExtra(NotificationFactory.EXTRA_OPEN_TAB)
            requestedTab = TAB_SESSION
        }
    }

    private fun openReminderSite(intent: android.content.Intent) {
        val key = intent.getStringExtra("reminder_site") ?: return
        intent.removeExtra("reminder_site")
        id.ohmymonev.android.schedule.ReminderController.stopFromActivity(this, key)
        val site = android.content.Intent(android.content.Intent.ACTION_VIEW,
            android.net.Uri.parse("https://monev.maganghub.kemnaker.go.id/"))
        try {
            startActivity(site)
        } catch (_: android.content.ActivityNotFoundException) {
            // Keep the app open when no browser is installed.
        }
    }

    companion object {
        @Volatile var visible: Boolean = false
            private set
    }
}
