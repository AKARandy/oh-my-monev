package id.ohmymonev.android.ui

import android.Manifest
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.Settings
import android.content.pm.PackageManager
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton

import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import androidx.core.location.LocationManagerCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import id.ohmymonev.android.BuildConfig
import id.ohmymonev.android.data.SessionRepository
import id.ohmymonev.android.data.AppStore
import id.ohmymonev.android.engine.BenchStatusSite
import id.ohmymonev.android.engine.PreparedReport
import id.ohmymonev.android.engine.PreparedReportService
import id.ohmymonev.android.engine.SiteStatus
import id.ohmymonev.android.engine.SiteStatusProbe
import id.ohmymonev.core.enginecore.TodayState
import id.ohmymonev.core.schedule.ScheduleSettings
import id.ohmymonev.android.schedule.AlarmScheduler
import id.ohmymonev.android.schedule.AutoFillService
import id.ohmymonev.android.schedule.TimeSettingsStore
import id.ohmymonev.core.schedule.ScheduleCalculator
import id.ohmymonev.core.siteprofile.DEFAULT_SITE_PROFILE
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlinx.coroutines.Job
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private val ID_LOCALE = Locale.forLanguageTag("id-ID")
private val DATE_FORMAT = DateTimeFormatter.ofPattern("EEEE, d MMMM yyyy", ID_LOCALE)

@Composable
internal fun HomeTab(
    onOpenSession: () -> Unit = {},
    modifier: Modifier = Modifier,
    sessionRepository: SessionRepository = SessionRepository.get(LocalContext.current),
    checkStatus: suspend (Context, LocalDate) -> SiteStatus = { context, date ->
        SiteStatusProbe(context).checkReminder(date, null)
    },
) {
    val context = LocalContext.current
    val store = remember { TimeSettingsStore(context) }
    val appStore = remember { AppStore(context) }
    val scope = rememberCoroutineScope()
    var exportingLog by remember { mutableStateOf(false) }
    val exportLog = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("text/plain")) { uri ->
        if (uri != null) scope.launch {
            exportingLog = true
            try {
                id.ohmymonev.android.data.ActionLog.record(context, "logs.export")
                val snapshot = kotlinx.coroutines.withTimeoutOrNull(10_000) {
                    id.ohmymonev.android.data.ActionLog.snapshot(context)
                } ?: throw java.io.IOException("Log export timed out")
                withContext(Dispatchers.IO) {
                    (context.contentResolver.openOutputStream(uri) ?: throw java.io.IOException("Cannot open log export")).bufferedWriter().use { it.write(snapshot) }
                }
                android.widget.Toast.makeText(context, "Log tersimpan", android.widget.Toast.LENGTH_SHORT).show()
            } catch (_: kotlinx.coroutines.CancellationException) {
                throw kotlinx.coroutines.CancellationException()
            } catch (_: Exception) {
                android.widget.Toast.makeText(context, "Log tidak dapat disimpan", android.widget.Toast.LENGTH_LONG).show()
            } finally { exportingLog = false }
        }
    }
    val session by sessionRepository.state.collectAsState()
    val confirmingSession = session.initializing || (session.hasToken && session.record == null && session.issue == null)
    var previewJob by remember { mutableStateOf<Job?>(null) }
    var statusJob by remember { mutableStateOf<Job?>(null) }
    var previewRequest by remember { mutableStateOf(0) }
    var statusRequest by remember { mutableStateOf(0) }
    var checkingDate by remember { mutableStateOf<String?>(null) }
    var checkedDate by remember { mutableStateOf<String?>(null) }
    var checkedVersion by remember { mutableStateOf<Long?>(null) }
    var resumeCount by remember { mutableStateOf(0) }
    var checkedOnResume by remember { mutableStateOf(0) }
    val settings by store.settings.collectAsState(initial = null)
    val updatePhase by id.ohmymonev.android.data.AppUpdateController.state.collectAsState()

    var todayIso by remember { mutableStateOf(LocalDate.now(ScheduleCalculator.asiaJakarta).toString()) }
    var updateChangelog by remember { mutableStateOf<id.ohmymonev.android.data.PendingChangelog?>(null) }
    LaunchedEffect(Unit) {
        updateChangelog = withContext(Dispatchers.IO) {
            id.ohmymonev.android.data.AppUpdateController.consumePendingChangelog(context)
        }
        id.ohmymonev.android.data.AppUpdateController.checkIfDue(context)
        while (true) {
            delay(60_000)
            todayIso = LocalDate.now(ScheduleCalculator.asiaJakarta).toString()
        }
    }
    var locationGranted by remember {
        mutableStateOf(hasPermission(context, Manifest.permission.ACCESS_FINE_LOCATION))
    }
    var locationEnabled by remember {
        mutableStateOf(
            context.getSystemService(android.location.LocationManager::class.java)
                ?.let { LocationManagerCompat.isLocationEnabled(it) } == true,
        )
    }
    var backgroundLocationGranted by remember {
        mutableStateOf(Build.VERSION.SDK_INT < Build.VERSION_CODES.Q ||
            hasPermission(context, Manifest.permission.ACCESS_BACKGROUND_LOCATION))
    }
    var notificationsOn by remember {
        mutableStateOf(NotificationManagerCompat.from(context).areNotificationsEnabled())
    }
    var running by remember { mutableStateOf(false) }
    var siteStatus by remember { mutableStateOf<SiteStatus?>(null) }
    var checkingStatus by remember { mutableStateOf(false) }
    var armedState by remember { mutableStateOf<AlarmScheduler.ArmedState?>(null) }
    var checkingArmed by remember { mutableStateOf(false) }
    var pratinjau by remember { mutableStateOf<PreparedReport?>(null) }
    var pratinjauLoading by remember { mutableStateOf(false) }
    var infoExpanded by remember { mutableStateOf(false) }
    var diagnosticsExpanded by remember { mutableStateOf(false) }

    fun refreshPermissions() {
        locationGranted = hasPermission(context, Manifest.permission.ACCESS_FINE_LOCATION)
        locationEnabled = context.getSystemService(android.location.LocationManager::class.java)
            ?.let { LocationManagerCompat.isLocationEnabled(it) } == true
        backgroundLocationGranted = Build.VERSION.SDK_INT < Build.VERSION_CODES.Q ||
            hasPermission(context, Manifest.permission.ACCESS_BACKGROUND_LOCATION)
        notificationsOn = NotificationManagerCompat.from(context).areNotificationsEnabled()
        id.ohmymonev.android.data.ActionLog.record(context, "permission.result",
            "location=$locationGranted backgroundLocation=$backgroundLocationGranted notifications=$notificationsOn")
    }

    val permissionPrefs = remember(context) { context.getSharedPreferences("oh_my_monev_prefs", Context.MODE_PRIVATE) }
    var locationRequested by remember { mutableStateOf(permissionPrefs.getBoolean("location_requested", false)) }
    val locationLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions(),
    ) {
        locationRequested = true
        permissionPrefs.edit().putBoolean("location_requested", true).apply()
        refreshPermissions()
    }
    val backgroundLocationLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission(),
    ) { refreshPermissions() }
    var notificationRequested by remember { mutableStateOf(permissionPrefs.getBoolean("notification_requested", false)) }
    val notificationLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission(),
    ) {
        notificationRequested = true
        permissionPrefs.edit().putBoolean("notification_requested", true).apply()
        refreshPermissions()
    }

    fun requestLocation() {
        id.ohmymonev.android.data.ActionLog.record(context, "permission.location.request")
        locationLauncher.launch(arrayOf(
            Manifest.permission.ACCESS_FINE_LOCATION,
            Manifest.permission.ACCESS_COARSE_LOCATION,
        ))
    }

    fun requestBackgroundLocation() {
        id.ohmymonev.android.data.ActionLog.record(context, "permission.background_location.request")
        if (!locationGranted) {
            requestLocation()
        } else if (Build.VERSION.SDK_INT == Build.VERSION_CODES.Q) {
            backgroundLocationLauncher.launch(Manifest.permission.ACCESS_BACKGROUND_LOCATION)
        } else {
            context.startActivity(
                Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS).apply {
                    data = Uri.fromParts("package", context.packageName, null)
                },
            )
        }
    }

    fun requestNotifications() {
        id.ohmymonev.android.data.ActionLog.record(context, "permission.notifications.request")
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU && !notificationRequested &&
            !hasPermission(context, Manifest.permission.POST_NOTIFICATIONS)
        ) {
            notificationLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
        } else {
            context.startActivity(Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS)
                .putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName))
        }
    }

    fun refreshPratinjau(force: Boolean = false, allowModelRun: Boolean = true) {
        val request = ++previewRequest
        previewJob?.cancel()
        pratinjauLoading = true
        previewJob = scope.launch {
            try {
                val prepared = PreparedReportService(context).prepare(force, allowModelRun)
                if (request == previewRequest) {
                    pratinjau = prepared
                }
            } finally { if (request == previewRequest) pratinjauLoading = false }
        }
    }

    /** Baca keadaan sesungguhnya dari situs: status hari ini (isi/kosong/libur) + riwayat. */
    fun refreshSiteStatus() {
        val date = LocalDate.now(ScheduleCalculator.asiaJakarta)
        val dateIso = date.toString()
        if (checkingStatus && checkingDate == dateIso) return
        checkingDate = dateIso
        id.ohmymonev.android.data.ActionLog.record(context, "status.check.start")
        val request = ++statusRequest
        statusJob?.cancel()
        checkingStatus = true
        statusJob = scope.launch {
            try {
                val result = kotlinx.coroutines.withTimeoutOrNull(45_000) {
                    val before = sessionRepository.state.value.version
                    val first = checkStatus(context, date)
                    val current = sessionRepository.state.value
                    if (current.hasToken && current.version != before && first.credentialVersion != current.version) {
                        checkStatus(context, date)
                    } else first
                }
                    ?: SiteStatus(null, TodayState.UNKNOWN, null, emptyList(), "Pemeriksaan terlalu lama. Coba lagi")
                if (request != statusRequest || date != LocalDate.now(ScheduleCalculator.asiaJakarta)) return@launch
                siteStatus = result
                checkedDate = dateIso
                checkedVersion = result.credentialVersion ?: sessionRepository.state.value.version
                checkedOnResume = resumeCount
                id.ohmymonev.android.data.ActionLog.record(context, "status.check.result",
                    "session=${result.sessionActive} state=${result.today}")
            }
            finally { if (request == statusRequest) checkingStatus = false }
        }
    }

    val lifecycle = LocalLifecycleOwner.current.lifecycle
    DisposableEffect(lifecycle, context) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                refreshPermissions()
                todayIso = LocalDate.now(ScheduleCalculator.asiaJakarta).toString()
                resumeCount++
            }
        }
        lifecycle.addObserver(observer)
        onDispose { lifecycle.removeObserver(observer) }
    }

    DisposableEffect(Unit) {
        onDispose { previewJob?.cancel(); statusJob?.cancel() }
    }
    LaunchedEffect(session.version, session.initializing, todayIso, resumeCount) {
        if (!session.initializing) {
            if (checkedDate != todayIso || checkedVersion != session.version ||
                checkedOnResume != resumeCount
            ) refreshSiteStatus()
        }
    }
    LaunchedEffect(settings) {
        settings?.let { s -> armedState = withContext(Dispatchers.IO) { AlarmScheduler.ensureArmed(context, s) } }
    }
    LaunchedEffect(session.version, session.usable, notificationsOn, todayIso) {
        previewJob?.cancel()
        pratinjau = null
        pratinjauLoading = false
        if (session.usable && notificationsOn) refreshPratinjau(allowModelRun = false)
    }
    LaunchedEffect(running) {
        if (running) {
            delay(15_000)
            if (session.usable && notificationsOn) refreshPratinjau(allowModelRun = false)
            val s = withContext(Dispatchers.IO) { store.settingsOnce() }
            armedState = withContext(Dispatchers.IO) { AlarmScheduler.ensureArmed(context, s) }
            running = false
        }
    }

    fun refreshArmed() {
        if (checkingArmed) return
        checkingArmed = true
        armedState = null
        scope.launch {
            try {
                // Perbaiki dulu, baru buktikan: "Periksa" tidak pernah membaca keadaan lama.
                val s = withContext(Dispatchers.IO) { store.settingsOnce() }
                armedState = withContext(Dispatchers.IO) { AlarmScheduler.ensureArmed(context, s) }
            } finally {
                checkingArmed = false
            }
        }
    }

    val readiness = id.ohmymonev.android.schedule.FeatureReadiness(session.usable, locationGranted, notificationsOn)
    val ready = readiness.ready
    val status = siteStatus?.takeIf {
        checkedDate == todayIso && checkedVersion == session.version
    }

    val scrollState = rememberScrollState()
    Box(modifier = modifier.fillMaxSize()) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .imePadding()
                .scrollIndicator(scrollState)
                .verticalScroll(scrollState)
                .padding(start = 20.dp, end = 20.dp, top = 28.dp, bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
            val formattedHeaderDate = remember(todayIso) {
                LocalDate.parse(todayIso).format(DATE_FORMAT).uppercase(ID_LOCALE)
            }
            Text(
                text = formattedHeaderDate,
                style = MaterialTheme.typography.labelLarge,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            ReportStatus(
                status = when {
                    checkingStatus || confirmingSession -> ReportStatusLabel.CHECKING
                    status?.today == TodayState.FILLED -> ReportStatusLabel.SUBMITTED
                    status?.today == TodayState.UNFILLED && status.sessionActive == true -> ReportStatusLabel.MISSING
                    status?.today == TodayState.LIBUR || status?.today == TodayState.LEAVE -> ReportStatusLabel.NOT_REQUIRED
                    status?.sessionActive == false || session.signedOut -> ReportStatusLabel.LOGIN_REQUIRED
                    else -> ReportStatusLabel.UNAVAILABLE
                },
                canRecheck = !checkingStatus && !session.initializing,
                onRecheck = { refreshSiteStatus() },
            )
            if (!checkingStatus && !confirmingSession && status?.today == TodayState.UNKNOWN && !status.error.isNullOrBlank()) {
                Text(status.error, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
            }
            if (!ready && (session.usable || status?.sessionActive == false || session.signedOut)) {
                Text(readiness.missing(), style = MaterialTheme.typography.bodyMedium)
            } else if (!notificationsOn) {
                Text("Aktifkan notifikasi", style = MaterialTheme.typography.bodyMedium)
            }
            if (status?.sessionActive == false || session.signedOut) {
                TextButton(onClick = loggedClick("HomeTab:346", onOpenSession)) { Text("Login ke Monev") }
            }
        }

        // Satu kartu persiapan: tutorial dan status digabung; langkah mencentang dari keadaan nyata.
        if (!notificationsOn && !confirmingSession) {
            ReadinessCard(
                notificationsOn = notificationsOn,
                onGrantNotifications = { requestNotifications() },
            )
        }

        UpdateBannerCard(
            phase = updatePhase,
            onDownload = { release -> id.ohmymonev.android.data.AppUpdateController.startDownload(context, release) },
            onCancel = { id.ohmymonev.android.data.AppUpdateController.cancelDownload() },
            onInstall = { file -> id.ohmymonev.android.data.AppUpdateController.installApk(context, file) },
            onDismiss = { tag -> id.ohmymonev.android.data.AppUpdateController.dismiss(context, tag) },
            onClearError = { id.ohmymonev.android.data.AppUpdateController.clearFailure() },
        )

        updateChangelog?.let { changelog ->
            UpdateChangelogDialog(changelog = changelog, onDismiss = { updateChangelog = null })
        }

        val emergencyArmedTonight = settings?.masterEnabled == true &&
            settings?.escalationEnabled == true &&
            status?.today != TodayState.FILLED &&
            status?.today != TodayState.LIBUR &&
            status?.today != TodayState.LEAVE
        if (emergencyArmedTonight) {
            PratinjauCard(
                prepared = pratinjau,
                loading = pratinjauLoading,
                onRefresh = { refreshPratinjau(true) },
                refreshEnabled = ready,
                holiday = status?.today == TodayState.LIBUR,
                isAutomatic = settings?.escalationSource == ScheduleSettings.ContentSource.AUTOMATIC,
                loadingText = when (settings?.escalationSource) {
                    ScheduleSettings.ContentSource.TEMPLATE -> "Menyiapkan template…"
                    ScheduleSettings.ContentSource.AUTOMATIC -> "Menyusun teks AI…"
                    else -> "Mencari laporan Hadir…"
                },
                emptyMessage = when {
                    !session.usable -> "Login untuk melihat laporan"
                    !notificationsOn -> "Aktifkan notifikasi untuk melihat preview"
                    else -> "Memuat preview…"
                },
            )
        }

        // Ringkasan malam ini: bukti alarm + apa yang akan terjadi.
        Surface(
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(20.dp),
            color = MaterialTheme.colorScheme.surface,
            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
        ) {
            Column(modifier = Modifier.padding(20.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
                ScheduleStatus(armedState, onCheck = { refreshArmed() }, checking = checkingArmed)
            }
        }

        TextButton(onClick = loggedClick("HomeTab:499") { infoExpanded = !infoExpanded }) { Text("Tentang aplikasi", style = MaterialTheme.typography.bodyMedium) }
        if (infoExpanded) {
            DisclaimerCard(
                updatePhase = updatePhase,
                onCheckUpdate = { id.ohmymonev.android.data.AppUpdateController.checkNow(context) },
            )
        }
        if (BuildConfig.DEBUG) {
            TextButton(onClick = loggedClick("HomeTab:502") { diagnosticsExpanded = !diagnosticsExpanded }) {
                Text(if (diagnosticsExpanded) "Tutup alat pengujian" else "Alat pengujian")
            }
            if (diagnosticsExpanded) {
                Text("Uji mesin memakai halaman tiruan. Tes alarm memerlukan Pengisian darurat aktif", style = MaterialTheme.typography.bodySmall)
                Surface(
                    modifier = Modifier.fillMaxWidth().testTag("location-diagnostic"),
                    shape = RoundedCornerShape(16.dp),
                    color = MaterialTheme.colorScheme.surfaceVariant,
                ) {
                    Column(
                        modifier = Modifier.padding(14.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        Text("Lokasi saat aplikasi tertutup", style = MaterialTheme.typography.titleSmall)
                        Text(
                            "Pilih Selalu izinkan untuk pengisian terjadwal",
                            style = MaterialTheme.typography.bodySmall,
                        )
                        OutlinedButton(
                            onClick = loggedClick("HomeTab:513") { requestBackgroundLocation() },
                        ) {
                            Text(
                                when {
                                    !locationGranted -> "Izinkan lokasi akurat"
                                    Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q && !backgroundLocationGranted -> "Izinkan lokasi selalu"
                                    else -> "Buka pengaturan lokasi"
                                },
                            )
                        }
                        Text(
                            "Tidak mengirim laporan. Kunci layar setelah menjadwalkan",
                            style = MaterialTheme.typography.bodySmall,
                        )
                        TextButton(
                            onClick = loggedClick("HomeTab:520") {
                                AlarmScheduler.scheduleLocationProbe(context)
                            },
                        ) { Text("Uji lokasi 90 detik") }
                    }
                }
                OutlinedButton(
                    onClick = loggedClick("HomeTab:508") { AutoFillService.startBench(context); running = true },
                    enabled = ready && !running,
                ) { Text("Uji mesin") }
                TextButton(enabled = ready && settings?.escalationEnabled == true, onClick = loggedClick("HomeTab:511") { scope.launch { AlarmScheduler.quickFireForTest(context, 90) } }) {
                    Text("Tes alarm 90 detik")
                }
            }
        }

        if (BuildConfig.DEBUG) {
            TextButton(
                enabled = !exportingLog,
                onClick = loggedClick("HomeTab:549") {
                    exportLog.launch("oh-my-monev-debug-${LocalDate.now()}.jsonl")
                },
                modifier = Modifier.testTag("download-logs"),
            ) { Text(if (exportingLog) "Menyimpan log…" else "Download logs") }
        }
        }


    }
}

@Composable
internal fun UpdateBannerCard(
    phase: id.ohmymonev.android.data.AppUpdatePhase,
    onDownload: (id.ohmymonev.core.update.UpdateRelease) -> Unit,
    onCancel: () -> Unit,
    onInstall: (java.io.File) -> Unit,
    onDismiss: (String) -> Unit,
    onClearError: () -> Unit,
) {
    when (phase) {
        id.ohmymonev.android.data.AppUpdatePhase.Idle,
        id.ohmymonev.android.data.AppUpdatePhase.Checking,
        id.ohmymonev.android.data.AppUpdatePhase.UpToDate -> return
        is id.ohmymonev.android.data.AppUpdatePhase.Failed -> if (phase.release == null) return
        else -> Unit
    }

    Surface(
        modifier = Modifier.fillMaxWidth().testTag("update-banner"),
        shape = RoundedCornerShape(20.dp),
        color = MaterialTheme.colorScheme.surface,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.4f)),
    ) {
        Column(modifier = Modifier.padding(20.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            when (phase) {
                is id.ohmymonev.android.data.AppUpdatePhase.Available -> {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Text(
                            "Pembaruan tersedia",
                            modifier = Modifier.weight(1f),
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.SemiBold,
                            color = MaterialTheme.colorScheme.primary,
                        )
                        Surface(
                            shape = RoundedCornerShape(8.dp),
                            color = MaterialTheme.colorScheme.primaryContainer,
                        ) {
                            Text(
                                "v${phase.release.versionName}",
                                modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp),
                                style = MaterialTheme.typography.labelMedium,
                                color = MaterialTheme.colorScheme.onPrimaryContainer,
                            )
                        }
                    }
                    val notes = phase.release.formattedNotes()
                    if (notes.isNotBlank()) {
                        ChangelogLines(notes = notes, maxLines = 10)
                    }
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Button(
                            onClick = loggedClick("HomeTab:updateDownload") { onDownload(phase.release) },
                            modifier = Modifier.testTag("update-download"),
                        ) { Text("Perbarui") }
                        TextButton(
                            onClick = loggedClick("HomeTab:updateDismiss") { onDismiss(phase.release.tag) },
                        ) { Text("Nanti") }
                    }
                }
                is id.ohmymonev.android.data.AppUpdatePhase.Downloading -> {
                    Text(
                        if (phase.percent >= 100) "Memeriksa berkas pembaruan…"
                        else "Mengunduh pembaruan v${phase.release.versionName}… ${phase.percent}%",
                        style = MaterialTheme.typography.titleSmall,
                    )
                    androidx.compose.material3.LinearProgressIndicator(
                        progress = { phase.percent.coerceIn(0, 100) / 100f },
                        modifier = Modifier.fillMaxWidth(),
                    )
                    TextButton(onClick = loggedClick("HomeTab:updateCancel", onCancel)) {
                        Text("Batalkan")
                    }
                }
                is id.ohmymonev.android.data.AppUpdatePhase.ReadyToInstall -> {
                    Text(
                        "Pembaruan v${phase.release.versionName} siap dipasang",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.primary,
                    )
                    if (phase.needsPermissionHint) {
                        Text(
                            "Izinkan pemasangan dari sumber ini di Pengaturan, lalu ketuk Pasang sekarang",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    Button(
                        onClick = loggedClick("HomeTab:updateInstall") { onInstall(phase.apkFile) },
                        modifier = Modifier.testTag("update-install"),
                    ) { Text("Pasang sekarang") }
                }
                is id.ohmymonev.android.data.AppUpdatePhase.Failed -> {
                    Text(
                        "Pembaruan gagal",
                        style = MaterialTheme.typography.titleSmall,
                        color = MaterialTheme.colorScheme.error,
                    )
                    Text(
                        phase.message,
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        phase.release?.let { rel ->
                            Button(onClick = loggedClick("HomeTab:updateRetry") { onDownload(rel) }) {
                                Text("Coba lagi")
                            }
                        }
                        TextButton(onClick = loggedClick("HomeTab:updateCloseError", onClearError)) {
                            Text("Tutup")
                        }
                    }
                }
                else -> Unit
            }
        }
    }
}

@Composable
internal fun UpdateChangelogDialog(
    changelog: id.ohmymonev.android.data.PendingChangelog,
    onDismiss: () -> Unit,
) {
    AlertDialog(
        modifier = Modifier.testTag("update-changelog-dialog"),
        onDismissRequest = onDismiss,
        title = { Text("Update v${changelog.versionName}") },
        text = {
            Column(modifier = Modifier.verticalScroll(rememberScrollState())) {
                ChangelogLines(notes = changelog.notes)
            }
        },
        confirmButton = {
            TextButton(onClick = loggedClick("HomeTab:changelogOk", onDismiss)) {
                Text("Oke")
            }
        },
    )
}

@Composable
private fun ChangelogLines(notes: String, maxLines: Int = Int.MAX_VALUE) {
    val lines = notes.lineSequence().take(maxLines).toList()
    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
        lines.forEach { raw ->
            val line = raw.trimEnd()
            when {
                line.isBlank() -> androidx.compose.foundation.layout.Spacer(Modifier.size(8.dp))
                line.endsWith(":") -> Text(
                    line,
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.onSurface,
                )
                else -> Text(
                    line,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}

@Composable
private fun DisclaimerCard(
    updatePhase: id.ohmymonev.android.data.AppUpdatePhase,
    onCheckUpdate: () -> Unit,
) {
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(16.dp),
        color = MaterialTheme.colorScheme.surfaceVariant,
    ) {
        Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text("Oh My Monev", style = MaterialTheme.typography.titleSmall)
                    Text(
                        "Versi ${BuildConfig.VERSION_NAME}",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                TextButton(
                    enabled = updatePhase !is id.ohmymonev.android.data.AppUpdatePhase.Checking &&
                        updatePhase !is id.ohmymonev.android.data.AppUpdatePhase.Downloading,
                    onClick = loggedClick("HomeTab:checkUpdate", onCheckUpdate),
                    modifier = Modifier.testTag("check-update"),
                ) {
                    Text(
                        if (updatePhase is id.ohmymonev.android.data.AppUpdatePhase.Checking) "Memeriksa…"
                        else "Cek pembaruan",
                    )
                }
            }
            when (updatePhase) {
                id.ohmymonev.android.data.AppUpdatePhase.UpToDate -> Text(
                    "Sudah versi terbaru",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.primary,
                )
                is id.ohmymonev.android.data.AppUpdatePhase.Failed -> if (updatePhase.release == null) {
                    Text(
                        updatePhase.message,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.error,
                    )
                }
                else -> Unit
            }
            Text(
                "Bukan layanan resmi Kemnaker atau MagangHub. Aplikasi ini hanya mengotomatiskan " +
                    "tindakan di akunmu sendiri. Kamu tetap bertanggung jawab atas isi laporan yang " +
                    "terkirim. Uji pengisian sebelum mengizinkan pengiriman otomatis",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

internal enum class ReportStatusLabel(val text: String, val color: Color) {
    CHECKING("Memeriksa status…", Color(0xFF0A3D91)),
    SUBMITTED("Sudah terkirim", Color(0xFF17613A)),
    MISSING("Belum terkirim", Color(0xFFAA182E)),
    NOT_REQUIRED("Tidak perlu laporan", Color(0xFF5F6570)),
    LOGIN_REQUIRED("Login untuk melanjutkan", Color(0xFF634197)),
    UNAVAILABLE("Status belum dapat diperiksa", Color(0xFF815300)),
}

@Composable
internal fun ReportStatus(status: ReportStatusLabel, canRecheck: Boolean, onRecheck: () -> Unit) {
    Text("Status laporan hari ini", style = MaterialTheme.typography.headlineMedium)
    Text(status.text, color = status.color, style = MaterialTheme.typography.bodyLarge)
    TextButton(onClick = loggedClick("HomeTab:573", onRecheck), enabled = canRecheck) { Text("Cek ulang") }
}

@Composable
private fun ReadinessCard(
    notificationsOn: Boolean,
    onGrantNotifications: () -> Unit,
) {
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(20.dp),
        color = MaterialTheme.colorScheme.surface,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
    ) {
        Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text("Persiapan", style = MaterialTheme.typography.titleMedium)
            if (!notificationsOn) {
                ReadyRow("Notifikasi", false, "Aktifkan pengingat", "Izinkan", onGrantNotifications)
            }
        }
    }
}

@Composable
private fun ReadyRow(
    label: String,
    ok: Boolean?,
    detail: String,
    action: String?,
    onAction: () -> Unit,
) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Box(
            modifier = Modifier
                .size(8.dp)
                .background(
                    color = when (ok) {
                        true -> MaterialTheme.colorScheme.primary
                        false -> MaterialTheme.colorScheme.error
                        null -> MaterialTheme.colorScheme.outline
                    },
                    shape = CircleShape,
                ),
        )
        Column(modifier = Modifier.padding(start = 10.dp).weight(1f)) {
            Text(label, style = MaterialTheme.typography.bodyMedium)
            Text(detail, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        if (action != null) {
            TextButton(onClick = loggedClick("HomeTab:736", onAction)) { Text(action) }
        }
    }
}

/** Tampilkan jam kebakaran alarm berikutnya dalam zona WIB, teks pendek. */
private fun formatFire(nextFireISO: String?): String {
    if (nextFireISO == null) return "?"
    return try {
        java.time.OffsetDateTime.parse(nextFireISO)
            .atZoneSameInstant(java.time.ZoneOffset.ofHours(7))
            .format(java.time.format.DateTimeFormatter.ofPattern("EEE d MMM, HH:mm", ID_LOCALE))
    } catch (_: Exception) {
        nextFireISO
    }
}

private fun hasPermission(context: Context, permission: String): Boolean =
    ContextCompat.checkSelfPermission(context, permission) == PackageManager.PERMISSION_GRANTED


@Composable
internal fun ScheduleStatus(state: AlarmScheduler.ArmedState?, onCheck: () -> Unit, checking: Boolean = false) {
    Column(
        modifier = Modifier.fillMaxWidth().testTag("schedule-status"),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                "Jadwal berikutnya",
                modifier = Modifier.weight(1f),
                style = MaterialTheme.typography.titleLarge,
                color = MaterialTheme.colorScheme.primary,
            )
            TextButton(enabled = !checking, onClick = loggedClick("HomeTab:816", onCheck)) {
                Text(if (checking) "Memeriksa…" else "Periksa")
            }
        }
        when {
            state == null -> Text(
                "Memuat jadwal…",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            state.nextFireISO == null -> Text(
                state.source,
                style = MaterialTheme.typography.bodyLarge,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            else -> {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Text(
                        state.source,
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.onSurface,
                    )
                    Surface(
                        shape = RoundedCornerShape(8.dp),
                        color = if (state.armed) MaterialTheme.colorScheme.primaryContainer
                        else MaterialTheme.colorScheme.surfaceVariant,
                    ) {
                        Text(
                            if (state.armed) "Aktif" else "Belum aktif",
                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp),
                            style = MaterialTheme.typography.labelMedium,
                            color = if (state.armed) MaterialTheme.colorScheme.onPrimaryContainer
                            else MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
                Text(
                    "${formatFire(state.nextFireISO)} WIB",
                    style = MaterialTheme.typography.bodyLarge,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
        state?.lastError?.let {
            Text(it, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.error)
        }
    }
}
