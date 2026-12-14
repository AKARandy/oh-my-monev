package id.ohmymonev.android.schedule

import android.app.Notification
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import androidx.core.app.NotificationManagerCompat
import androidx.core.app.ServiceCompat
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

/**
 * Layanan layar depan tipe dataSync yang satu-satunya tugasnya menjalankan
 * [AutoFillDelegate] (mesin WebView milik lead) sampai autofill selesai.
 * TODO(lead): panggil AutoFillService.finished(context) saat mesin selesai/gagal.
 */
class AutoFillService : Service() {

    private var running = false
    private var probeEngine: id.ohmymonev.android.engine.WebViewEngine? = null
    private val deadlineHandler = android.os.Handler(android.os.Looper.getMainLooper())
    private val deadline = Runnable {
        val dateIso = java.time.LocalDate.now(id.ohmymonev.core.schedule.ScheduleCalculator.asiaJakarta).toString()
        val appContext = applicationContext
        CoroutineScope(Dispatchers.IO).launch {
            try {
                val store = id.ohmymonev.android.data.AppStore(appContext)
                val attempt = runCatching {
                    store.records().count { it.date == dateIso && it.trigger != "MANUAL" } + 1
                }.getOrDefault(1)
                val record = id.ohmymonev.core.enginecore.RunRecord(
                    date = dateIso,
                    attemptedAtISO = java.time.format.DateTimeFormatter.ISO_OFFSET_DATE_TIME.format(java.time.OffsetDateTime.now()),
                    outcome = id.ohmymonev.core.enginecore.EngineOutcome.LOADING_TIMEOUT,
                    attempt = attempt,
                    detail = "Batas waktu layanan pengisian tercapai.",
                    trigger = "EMERGENCY",
                    lastStage = "service_timeout",
                    verification = "UNCONFIRMED",
                )
                runCatching { store.appendRecord(record) }
                val settings = runCatching { TimeSettingsStore(appContext).settingsOnce() }.getOrNull()
                var retried = false
                if (settings?.masterEnabled == true) {
                    val next = id.ohmymonev.android.engine.nextEmergencyRetryTime(
                        records = runCatching { store.records() }.getOrDefault(emptyList()),
                        dateIso = dateIso,
                        now = java.time.ZonedDateTime.now(id.ohmymonev.core.schedule.ScheduleCalculator.asiaJakarta),
                        retryLimit = settings.escalationRetryLimit,
                        intervalMinutes = settings.escalationRetryIntervalMinutes,
                    )
                    if (next != null) {
                        AlarmScheduler.scheduleRetry(appContext, next)
                        retried = true
                    } else if (settings.escalationAlarmOnFail) {
                        ReminderController.triggerEmergencyFailAlarm(appContext, dateIso)
                    }
                }
                val factory = NotificationFactory(appContext)
                factory.ensureChannels()
                if (factory.canPostNotifications()) {
                    NotificationManagerCompat.from(appContext).notify(
                        NotificationFactory.NOTIF_ID_ESCALATION,
                        factory.escalation(
                            if (retried) "Pengisian otomatis terhenti karena batas waktu. Akan dicoba lagi otomatis."
                            else "Pengisian otomatis terhenti karena batas waktu.",
                        ),
                    )
                }
            } finally {
                stopSelf()
            }
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (running) return START_NOT_STICKY
        val factory = NotificationFactory(this)
        factory.ensureChannels()
        val notification: Notification = factory.autofillProgress()
        running = true
        deadlineHandler.postDelayed(deadline, 185_000)
        val bench = intent?.action == ACTION_BENCH
        val locationManager = getSystemService(android.location.LocationManager::class.java)
        val wantNativeLocation = !bench && FeatureReadiness.read(this).location &&
            (id.ohmymonev.android.MainActivity.visible || FeatureReadiness.backgroundLocation(this)) &&
            locationManager?.let { androidx.core.location.LocationManagerCompat.isLocationEnabled(it) } == true
        try {
            nativeLocationAllowed = startAsForeground(factory, notification, wantNativeLocation)
        } catch (_: RuntimeException) {
            id.ohmymonev.android.data.ActionLog.record(this, "service.start.failed", "foreground service start denied")
            stopSelf()
            return START_NOT_STICKY
        }

        if (intent?.action == ACTION_LOCATION_PROBE && id.ohmymonev.android.BuildConfig.DEBUG) {
            val engine = id.ohmymonev.android.engine.WebViewEngine(this,
                id.ohmymonev.core.siteprofile.DEFAULT_SITE_PROFILE,
                object : id.ohmymonev.android.engine.WebViewEngine.Callbacks {
                    override fun onEvent(message: String) = Unit
                    override fun onRunFinished(record: id.ohmymonev.core.enginecore.RunRecord) {
                        val result = if (record.outcome == id.ohmymonev.core.enginecore.EngineOutcome.FILL_OK)
                            "Lokasi tersedia\n" + when (record.locationSource) {
                                "IP" -> "Perkiraan lokasi IP"
                                "DEVICE" -> "Lokasi perangkat"
                                else -> "Sumber tidak diketahui"
                            }
                        else record.detail ?: "Lokasi tidak tersedia"
                        id.ohmymonev.android.data.ActionLog.record(this@AutoFillService, "location.probe.complete", result)
                        if (factory.canPostNotifications()) NotificationManagerCompat.from(this@AutoFillService)
                            .notify(NotificationFactory.NOTIF_ID_REMINDER, factory.info("Uji lokasi", result))
                        stopSelf()
                    }
                })
            probeEngine = engine
            engine.runAutomation(java.time.LocalDate.now().toString(), id.ohmymonev.core.model.ReportDraft("", "", ""), 1, locationOnly = true)
            return START_NOT_STICKY
        }

        val delegate = AutoFillDelegateProvider.delegate
        if (delegate == null) {
            // Mesin belum terpasang: jangan diam saja saat malam money-critical.
            val factory = NotificationFactory(this)
            if (factory.canPostNotifications()) {
                NotificationManagerCompat.from(this).notify(
                    NotificationFactory.NOTIF_ID_REMINDER,
                    factory.info(
                        "Pengisi otomatis belum siap",
                        "Isi manual di situs supaya stipend hari ini aman.",
                    ),
                )
            }
            stopSelf()
        } else {
            id.ohmymonev.android.engine.DebugBench.pending = intent?.action == ACTION_BENCH
            delegate.startAutoFill(applicationContext)
        }
        return START_NOT_STICKY
    }

    override fun onDestroy() {
        nativeLocationAllowed = false
        deadlineHandler.removeCallbacks(deadline)
        probeEngine?.cancel()
        AutoFillDelegateProvider.delegate?.cancel()
        id.ohmymonev.android.data.ActionLog.record(this, "service.stop")
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    private fun startAsForeground(factory: NotificationFactory, notification: Notification, includeLocation: Boolean): Boolean {
        var nativeLocation = includeLocation
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            ServiceCompat.startForeground(
                this,
                NotificationFactory.NOTIF_ID_AUTOFILL,
                notification,
                ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC,
            )
            if (nativeLocation) {
                try {
                    ServiceCompat.startForeground(
                        this,
                        NotificationFactory.NOTIF_ID_AUTOFILL,
                        notification,
                        ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC or ServiceInfo.FOREGROUND_SERVICE_TYPE_LOCATION,
                    )
                } catch (_: SecurityException) {
                    nativeLocation = false
                }
            }
        } else {
            startForeground(NotificationFactory.NOTIF_ID_AUTOFILL, notification)
        }
        return nativeLocation
    }

    companion object {
        @Volatile var nativeLocationAllowed: Boolean = false
            private set
        const val ACTION_LOCATION_PROBE = "id.ohmymonev.android.LOCATION_PROBE"
        private const val ACTION_BENCH = "id.ohmymonev.android.BENCH"

        fun start(context: Context) {
            val intent = Intent(context, AutoFillService::class.java)
            try { context.startForegroundService(intent) }
            catch (_: RuntimeException) {
                id.ohmymonev.android.data.ActionLog.record(context, "service.start.failed", "background start denied")
                val factory = NotificationFactory(context)
                factory.ensureChannels()
                if (factory.canPostNotifications()) NotificationManagerCompat.from(context).notify(
                    NotificationFactory.NOTIF_ID_REMINDER, factory.info("Pengiriman belum dimulai", "Periksa izin lokasi dan alarm aplikasi."))
            }
        }

        /** Satu putaran uji mesin terhadap halaman tiruan di dalam aplikasi (debug). */
        fun startBench(context: Context) {
            context.startForegroundService(Intent(context, AutoFillService::class.java).setAction(ACTION_BENCH))
        }

        /** Dipanggil mesin saat satu siklus autofill selesai (sukses maupun gagal). */
        fun finished(context: Context) {
            context.stopService(Intent(context, AutoFillService::class.java))
        }
    }
}
