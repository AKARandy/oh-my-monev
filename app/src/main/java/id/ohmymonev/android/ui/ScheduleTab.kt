@file:OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class,
    androidx.compose.foundation.layout.ExperimentalLayoutApi::class)

package id.ohmymonev.android.ui

import android.widget.Toast
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import id.ohmymonev.android.data.AppStore
import id.ohmymonev.android.data.ModelStore
import id.ohmymonev.android.data.ModelTransferController
import id.ohmymonev.android.data.SessionRepository
import id.ohmymonev.android.schedule.FeatureReadiness
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.DisposableEffect
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import id.ohmymonev.android.data.ReportTemplate
import id.ohmymonev.android.engine.PreparedReportService
import id.ohmymonev.android.schedule.AlarmScheduler
import id.ohmymonev.android.schedule.GuardService
import id.ohmymonev.android.schedule.TimeSettingsStore
import id.ohmymonev.core.model.ReportDraft
import id.ohmymonev.core.schedule.ScheduleSettings
import java.time.DayOfWeek
import java.time.LocalTime
import java.time.format.DateTimeFormatter
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

private val HHMM = DateTimeFormatter.ofPattern("HH:mm")
private val DAY_SHORT = mapOf(
    DayOfWeek.MONDAY to "Sen",
    DayOfWeek.TUESDAY to "Sel",
    DayOfWeek.WEDNESDAY to "Rab",
    DayOfWeek.THURSDAY to "Kam",
    DayOfWeek.FRIDAY to "Jum",
    DayOfWeek.SATURDAY to "Sab",
    DayOfWeek.SUNDAY to "Min",
)

/**
 * Dua fitur: Pengingat, dan Pengisian darurat (satu-satunya pengisi otomatis, selalu
 * isi lalu kirim) — plus kartu Templat laporan sebagai sumber isian mode templat.
 * Editor menyimpan perubahan saat Simpan; Batal membuang perubahan.
 */
@Composable
fun ScheduleTab(modifier: Modifier = Modifier, onOpenSession: () -> Unit = {}) {
    val context = LocalContext.current
    val store = remember { TimeSettingsStore(context) }
    val appStore = remember { AppStore(context) }
    val scope = rememberCoroutineScope()
    val saveMutex = remember { Mutex() }

    val currentState by store.settings.collectAsState(initial = null)
    var workingDays by remember { mutableStateOf<Set<java.time.DayOfWeek>?>(null) }
    var editing by remember { mutableStateOf<AlarmId?>(null) }
    var editingTemplate by remember { mutableStateOf(false) }
    var template by remember { mutableStateOf<ReportTemplate?>(null) }
    val session by remember { SessionRepository.get(context) }.state.collectAsState()
    var permissions by remember { mutableStateOf(FeatureReadiness.read(context, false)) }
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    DisposableEffect(lifecycle, context) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) permissions = FeatureReadiness.read(context, false)
        }
        lifecycle.addObserver(observer)
        onDispose { lifecycle.removeObserver(observer) }
    }
    val readiness = permissions.copy(session = session.usable)
    val ready = readiness.ready
    LaunchedEffect(ready) {
        if (!ready) {
            editing = null
            editingTemplate = false
        }
    }
    var confirmDownload by remember { mutableStateOf(false) }
    var confirmModelDelete by remember { mutableStateOf(false) }
    var modelReady by remember { mutableStateOf(false) }
    val transfer by ModelTransferController.state.collectAsState()
    val modelProgress = transfer.progress
    val modelBusy = transfer.busy
    val modelDeleteError = transfer.deleteError
    val modelError = transfer.error
    // Draf editor: hanya ditulis ke penyimpanan saat Simpan ditekan.
    var pendingSubmit by remember { mutableStateOf<(() -> Unit)?>(null) }
    var pendingAuto by remember { mutableStateOf<(() -> Unit)?>(null) }
    var pendingAutoAndSubmit by remember { mutableStateOf<(() -> Unit)?>(null) }
    var confirmMasterOff by remember { mutableStateOf(false) }

    LaunchedEffect(Unit) {
        template = withContext(Dispatchers.IO) { appStore.template() }
        modelReady = withContext(Dispatchers.IO) { ModelStore(context).present() }
    }

    LaunchedEffect(transfer.busy) {
        modelReady = withContext(Dispatchers.IO) { ModelStore(context).present() }
    }

    LaunchedEffect(session.version, session.record) {
        workingDays = withContext(Dispatchers.IO) { id.ohmymonev.android.schedule.WorkDaysStore(context).days() }
    }
    val current = currentState
    if (current == null) {
        Column(
            modifier = modifier.fillMaxSize().padding(20.dp),
            verticalArrangement = Arrangement.Center,
        ) {
            Text("Memuat…", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        return
    }

    fun save(update: (ScheduleSettings) -> ScheduleSettings) {
        id.ohmymonev.android.data.ActionLog.record(context, "schedule.save")
        if (!ready || modelBusy) return
        scope.launch {
            saveMutex.withLock {
                if (!FeatureReadiness.read(context).ready) return@withLock
                val latest = store.settingsOnce()
                val settings = update(latest)
                if (settings == latest) return@withLock
                store.save(settings)
                withContext(Dispatchers.IO) {
                    AlarmScheduler.armAll(context, settings)
                    if (settings.masterEnabled) GuardService.tryEnsure(context) else GuardService.stop(context)
                }
                Toast.makeText(context, "Tersimpan", Toast.LENGTH_SHORT).show()
            }
        }
    }

    val scrollState = rememberScrollState()
    var guideExpanded by rememberSaveable { mutableStateOf(false) }
    LaunchedEffect(guideExpanded) {
        if (guideExpanded) {
            androidx.compose.runtime.withFrameNanos { }
            scrollState.animateScrollTo(
                value = scrollState.maxValue,
                animationSpec = androidx.compose.animation.core.tween(
                    durationMillis = 350,
                    easing = androidx.compose.animation.core.FastOutSlowInEasing,
                ),
            )
        }
    }
    Column(
        modifier = modifier
            .fillMaxSize()
            .scrollIndicator(scrollState)
            .verticalScroll(scrollState)
            .padding(start = 20.dp, end = 20.dp, top = 28.dp, bottom = 24.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text("Automasi", style = MaterialTheme.typography.headlineMedium)
            Text(
                "Mengikuti hari kerja profil Monev (WIB)",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurface,
            )
            Text(
                buildAnnotatedString {
                    append("Semua fitur di sini hanya berjalan jika hari ini ")
                    withStyle(SpanStyle(fontWeight = FontWeight.Bold)) {
                        append("belum absen")
                    }
                },
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }

        if (!ready) {
            val bannerTitle = when {
                !readiness.session && !readiness.notifications -> "Login dulu & aktifkan notifikasi"
                !readiness.session -> "Login ke Monev dulu"
                else -> "Aktifkan notifikasi dulu"
            }
            val bannerBody = when {
                !readiness.session && !readiness.notifications ->
                    "Semua fitur otomatis dikunci sampai Anda login ke Monev dan mengaktifkan notifikasi"
                !readiness.session ->
                    "Semua fitur otomatis dikunci sampai Anda login ke akun Monev"
                else ->
                    "Semua fitur otomatis dikunci sampai notifikasi aplikasi diaktifkan"
            }
            Surface(
                modifier = Modifier.fillMaxWidth().testTag("schedule-readiness-banner"),
                shape = RoundedCornerShape(16.dp),
                color = MaterialTheme.colorScheme.tertiaryContainer,
                border = BorderStroke(1.5.dp, MaterialTheme.colorScheme.tertiary),
            ) {
                Column(
                    modifier = Modifier.padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Text(
                        bannerTitle,
                        style = MaterialTheme.typography.titleMedium,
                        color = MaterialTheme.colorScheme.onTertiaryContainer,
                    )
                    Text(
                        bannerBody,
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onTertiaryContainer,
                    )
                    Button(
                        onClick = loggedClick("ScheduleTab:readinessAction") {
                            if (!readiness.session) {
                                onOpenSession()
                            } else {
                                id.ohmymonev.android.schedule.ReminderNotifications(context).openSettings()
                            }
                        },
                        modifier = Modifier.testTag("schedule-readiness-action"),
                    ) {
                        Text(if (!readiness.session) "Login sekarang" else "Buka pengaturan notifikasi")
                    }
                }
            }
        }

        if (modelProgress != null) {
            Surface(
                modifier = Modifier.fillMaxWidth().testTag("model-download-progress"),
                shape = RoundedCornerShape(16.dp),
                color = MaterialTheme.colorScheme.surface,
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
            ) {
                Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        if (modelProgress == 100) "Memeriksa AI…" else "Mengunduh AI… $modelProgress%",
                        style = MaterialTheme.typography.titleSmall,
                    )
                    LinearProgressIndicator(
                        progress = { modelProgress.coerceIn(0, 100) / 100f },
                        modifier = Modifier.fillMaxWidth(),
                    )
                    TextButton(onClick = loggedClick("ScheduleTab:cancelDownload") {
                        ModelTransferController.cancelDownload()
                    }) { Text("Batalkan") }
                }
            }
        }

        Surface(
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(20.dp),
            color = MaterialTheme.colorScheme.surface,
            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
        ) {
            Row(modifier = Modifier.padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(
                    "Aktifkan semua fitur",
                    modifier = Modifier.weight(1f),
                    style = MaterialTheme.typography.titleLarge,
                )
                Switch(
                    modifier = Modifier.testTag("master-toggle"),
                    checked = current.masterEnabled,
                    enabled = ready && !modelBusy,
                    onCheckedChange = { on ->
                        if (on) save { it.copy(masterEnabled = true) } else confirmMasterOff = true
                    },
                )
            }
        }

        AlarmCard(
            title = "Alarm absen",
            time = current.reminderTime,
            days = workingDays?.let { current.reminderDays intersect it } ?: current.reminderDays,
            enabled = current.reminderEnabled,
            controlsEnabled = ready && current.masterEnabled && !modelBusy,
            effective = ready && current.reminderEnabled && current.masterEnabled,
            paused = !ready && current.masterEnabled && current.reminderEnabled,
            actionLabel = "Suara dan getar",
            onAction = {
                id.ohmymonev.android.schedule.ReminderNotifications(context).openSettings()
            },
            onToggle = { on -> save { it.copy(reminderEnabled = on) } },
        ) {
            editing = AlarmId.REMINDER
        }

        AlarmCard(
            title = "Pengisian darurat",
            modeBadge = when (current.escalationSource) {
                ScheduleSettings.ContentSource.TEMPLATE -> "Mode: Template"
                ScheduleSettings.ContentSource.PREVIOUS_REPORT -> "Mode: Laporan sebelumnya"
                ScheduleSettings.ContentSource.AUTOMATIC -> "Mode: AI"
            },
            time = current.escalationTime,
            days = workingDays?.let { current.escalationDays intersect it } ?: current.escalationDays,
            enabled = current.escalationEnabled,
            controlsEnabled = ready && current.masterEnabled && !modelBusy,
            effective = ready && current.escalationEnabled && current.masterEnabled,
            paused = !ready && current.masterEnabled && current.escalationEnabled,
            onToggle = { on ->
                if (!on) save { it.copy(escalationEnabled = false) }
                else if (current.escalationSource == ScheduleSettings.ContentSource.AUTOMATIC && !modelReady ||
                    current.escalationSource == ScheduleSettings.ContentSource.TEMPLATE && template == null
                ) editing = AlarmId.ESCALATION
                else pendingSubmit = { save { it.copy(escalationEnabled = true) } }
            },
        ) {
            editing = AlarmId.ESCALATION
        }

        TextButton(
            onClick = loggedClick("ScheduleTab:guide") { guideExpanded = !guideExpanded },
            modifier = Modifier.testTag("schedule-guide-toggle"),
        ) {
            Text(if (guideExpanded) "Tutup cara kerja" else "Cara kerja", style = MaterialTheme.typography.bodyMedium)
        }
        if (guideExpanded) {
            Surface(
                modifier = Modifier.fillMaxWidth().testTag("schedule-guide-card"),
                shape = RoundedCornerShape(20.dp),
                color = MaterialTheme.colorScheme.surface,
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
            ) {
                Column(
                    modifier = Modifier.padding(20.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text("Alarm absen", style = MaterialTheme.typography.titleSmall)
                        Text(
                            "Berbunyi pada jam terjadwal jika hari ini belum absen sampai Anda mematikan atau menundanya",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text("Pengisian darurat", style = MaterialTheme.typography.titleSmall)
                        Text(
                            "Mengisi dan mengirim laporan secara otomatis apabila lupa mengisi absen, dengan cara mengisinya bisa berbagai macam, yaitu Template, Laporan sebelumnya, atau AI",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            }
        }
    }

    if (ready) editing?.let { which ->
        AlarmEditor(
            title = when (which) {
                AlarmId.REMINDER -> "Alarm absen"
                AlarmId.ESCALATION -> "Pengisian darurat"
            },
            initialTime = when (which) {
                AlarmId.REMINDER -> current.reminderTime
                AlarmId.ESCALATION -> current.escalationTime
            },
            initialEnabled = when (which) {
                AlarmId.REMINDER -> current.reminderEnabled
                AlarmId.ESCALATION -> current.escalationEnabled
            },
            initialDays = when (which) {
                AlarmId.REMINDER -> current.reminderDays
                AlarmId.ESCALATION -> current.escalationDays
            },
            initialSource = when (which) {
                AlarmId.REMINDER -> null
                AlarmId.ESCALATION -> current.escalationSource
            },
            templateReady = template != null,
            autoReady = modelReady && modelProgress == null,
            modelProgress = modelProgress,
            modelError = modelError,
            profileDays = workingDays,
            onOpenTemplate = if (which == AlarmId.ESCALATION) { { editingTemplate = true } } else null,
            onDownloadModel = { confirmDownload = true },
            onCancelDownload = { ModelTransferController.cancelDownload() },
            onDeleteModel = if (which == AlarmId.ESCALATION && modelReady && !modelBusy) { { confirmModelDelete = true } } else null,
            modelDeleteError = if (which == AlarmId.ESCALATION) modelDeleteError else null,
            onDismiss = { editing = null },
            onSave = { time, enabled, days, source ->
                val persist: () -> Unit = {
                    save { latest ->
                        when (which) {
                            AlarmId.REMINDER -> latest.copy(reminderTime = time, reminderEnabled = enabled, reminderDays = days)
                            AlarmId.ESCALATION -> latest.copy(escalationTime = time, escalationEnabled = enabled, escalationDays = days, escalationSource = source)
                        }
                    }
                    editing = null
                }
                when {
                    which == AlarmId.ESCALATION && source == ScheduleSettings.ContentSource.AUTOMATIC &&
                        current.escalationSource != ScheduleSettings.ContentSource.AUTOMATIC &&
                        enabled && !current.escalationEnabled -> pendingAutoAndSubmit = persist
                    // Ganti ke otomatis: dialog peringatannya sudah mencakup persetujuan kirim.
                    which == AlarmId.ESCALATION && source == ScheduleSettings.ContentSource.AUTOMATIC &&
                        current.escalationSource != ScheduleSettings.ContentSource.AUTOMATIC -> pendingAuto = persist
                    which == AlarmId.ESCALATION && enabled && !current.escalationEnabled -> pendingSubmit = persist
                    else -> persist()
                }
            },
        )
    }

    if (ready && confirmDownload) {
        ModelActionDialog(delete = false, onDismiss = { confirmDownload = false }, onConfirm = {
            confirmDownload = false
            ModelTransferController.startDownload(context)
        })
    }

    if (ready && confirmModelDelete) {
        ModelActionDialog(delete = true, onDismiss = { confirmModelDelete = false }, onConfirm = {
            confirmModelDelete = false
            ModelTransferController.startDelete(context, saveMutex)
        })
    }

    if (ready && pendingAutoAndSubmit != null) {
        AlertDialog(
            onDismissRequest = { pendingAutoAndSubmit = null },
            title = { Text("Pakai otomatis dan nyalakan kirim otomatis?") },
            text = {
                Text(
                    "Sistem melanjutkan laporan hari kerja sebelumnya. Aplikasi mengisi formulir, mencentang kotak pernyataan, lalu mengirim laporan ke situs. Cek preview di Beranda sebelum mengaktifkan",
                )
            },
            confirmButton = {
                TextButton(onClick = loggedClick("ScheduleTab:autoAndSubmit") {
                    pendingAutoAndSubmit?.invoke()
                    pendingAutoAndSubmit = null
                }) { Text("Paham, nyalakan") }
            },
            dismissButton = {
                TextButton(onClick = loggedClick("ScheduleTab:autoAndSubmitDismiss") { pendingAutoAndSubmit = null }) { Text("Batal") }
            },
        )
    }

    if (ready && pendingAuto != null) {
        AlertDialog(
            onDismissRequest = { pendingAuto = null },
            title = { Text("Pakai otomatis?") },
            text = {
                Text(
                    "Sistem melanjutkan laporan hari kerja sebelumnya. Cek preview di Beranda sebelum mengaktifkan",
                )
            },
            confirmButton = {
                TextButton(onClick = loggedClick("ScheduleTab:408") {
                    pendingAuto?.invoke()
                    pendingAuto = null
                }) { Text("Paham, pakai otomatis") }
            },
            dismissButton = {
                TextButton(onClick = loggedClick("ScheduleTab:414") { pendingAuto = null }) { Text("Batal") }
            },
        )
    }

    if (ready && pendingSubmit != null) {
        AlertDialog(
            onDismissRequest = { pendingSubmit = null },
            title = { Text("Nyalakan kirim otomatis?") },
            text = {
                Text(
                    "Aplikasi mengisi formulir. Aplikasi mencentang kotak pernyataan. " +
                        "Aplikasi lalu mengirim laporan ke situs. Periksa laporan sebelum mengizinkan pengiriman otomatis",
                )
            },
            confirmButton = {
                TextButton(onClick = loggedClick("ScheduleTab:430") {
                    pendingSubmit?.invoke()
                    pendingSubmit = null
                }) { Text("Nyalakan") }
            },
            dismissButton = {
                TextButton(onClick = loggedClick("ScheduleTab:436") { pendingSubmit = null }) { Text("Batal") }
            },
        )
    }

    if (ready && confirmMasterOff) {
        AlertDialog(
            onDismissRequest = { confirmMasterOff = false },
            title = { Text("Matikan kedua fitur?") },
            text = {
                Text(
                    "Alarm absen dan Pengisian darurat dimatikan. Anda tetap dapat mengisi melalui Beranda",
                )
            },
            confirmButton = {
                TextButton(onClick = loggedClick("ScheduleTab:451") {
                    save { it.copy(masterEnabled = false) }
                    confirmMasterOff = false
                }) { Text("Ya, matikan") }
            },
            dismissButton = {
                TextButton(onClick = loggedClick("ScheduleTab:457") { confirmMasterOff = false }) { Text("Batal") }
            },
        )
    }

    if (ready && editingTemplate) {
        TemplateEditor(
            current = template,
            clearBlocked = current.escalationEnabled &&
                current.escalationSource == ScheduleSettings.ContentSource.TEMPLATE,
            onDismiss = { editingTemplate = false },
            onSave = { saved ->
                scope.launch {
                    withContext(Dispatchers.IO) { appStore.saveTemplate(saved) }
                    template = saved
                    editingTemplate = false
                    Toast.makeText(context, "Tersimpan", Toast.LENGTH_SHORT).show()
                }
            },
            onClear = {
                scope.launch {
                    withContext(Dispatchers.IO) { appStore.clearTemplate() }
                    template = null
                    editingTemplate = false
                }
            },
        )
    }
}

@Composable
internal fun AlarmEditor(
    title: String,
    initialTime: LocalTime,
    initialEnabled: Boolean,
    initialDays: Set<DayOfWeek>,
    initialSource: ScheduleSettings.ContentSource? = null,
    templateReady: Boolean = true,
    autoReady: Boolean = true,
    modelProgress: Int? = null,
    modelError: String? = null,
    profileDays: Set<DayOfWeek>? = null,
    onOpenTemplate: (() -> Unit)? = null,
    onDownloadModel: (() -> Unit)? = null,
    onCancelDownload: (() -> Unit)? = null,
    onDeleteModel: (() -> Unit)? = null,
    modelDeleteError: String? = null,
    onDismiss: () -> Unit,
    onSave: (LocalTime, Boolean, Set<DayOfWeek>, ScheduleSettings.ContentSource) -> Unit,
) {
    var enabled by remember(title, initialTime, initialEnabled, initialDays, initialSource) { mutableStateOf(initialEnabled) }
    var days by remember(title, initialTime, initialEnabled, initialDays, initialSource) { mutableStateOf(initialDays) }
    var source by remember(title, initialTime, initialEnabled, initialDays, initialSource) {
        mutableStateOf(initialSource ?: ScheduleSettings.ContentSource.TEMPLATE)
    }
    val context = LocalContext.current
    val resolvedProfileDays = profileDays ?: remember(context) {
        id.ohmymonev.android.schedule.WorkDaysStore(context).days()
    }
    val editorScrollState = rememberScrollState()
    var templateScrollTrigger by remember { mutableStateOf(0) }
    LaunchedEffect(templateScrollTrigger) {
        if (templateScrollTrigger > 0) {
            androidx.compose.runtime.withFrameNanos { }
            editorScrollState.animateScrollTo(
                value = editorScrollState.maxValue,
                animationSpec = androidx.compose.animation.core.tween(
                    durationMillis = 350,
                    easing = androidx.compose.animation.core.FastOutSlowInEasing,
                ),
            )
        }
    }
    var hour by remember(title, initialTime, initialEnabled, initialDays, initialSource) {
        mutableStateOf(initialTime.hour.toString().padStart(2, '0'))
    }
    var minute by remember(title, initialTime, initialEnabled, initialDays, initialSource) {
        mutableStateOf(initialTime.minute.toString().padStart(2, '0'))
    }
    val editorView = androidx.compose.ui.platform.LocalView.current
    val selectedTime = parseTimeParts(hour, minute)
    val effectiveDays = resolvedProfileDays?.let { days intersect it } ?: days
    val templateBlocked = initialSource != null &&
        source == ScheduleSettings.ContentSource.TEMPLATE && !templateReady
    val autoBlocked = initialSource != null &&
        source == ScheduleSettings.ContentSource.AUTOMATIC && !autoReady
    val sourceNotReady = templateBlocked || autoBlocked
    val effectiveEnabled = enabled && !sourceNotReady
    AlertDialog(
        properties = androidx.compose.ui.window.DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false),
        modifier = Modifier.fillMaxWidth().windowInsetsPadding(WindowInsets.safeDrawing).padding(horizontal = 20.dp, vertical = 24.dp),
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = {
            Column(
                modifier = Modifier.scrollIndicator(editorScrollState).verticalScroll(editorScrollState).padding(end = 12.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Text("Jam (WIB, 24 jam)", fontSize = 18.sp, color = MaterialTheme.colorScheme.onSurface)
                TimeWheels(hour, minute, { hour = it }, { minute = it })
                if (selectedTime == null) {
                    Text(
                        "Masukkan jam 00–23 dan menit 00–59",
                        fontSize = 18.sp,
                        color = MaterialTheme.colorScheme.error,
                    )
                }
                Text("Hari untuk fitur ini", fontSize = 20.sp, fontWeight = FontWeight.SemiBold, color = MaterialTheme.colorScheme.onSurface)
                DayChipsRow(days, resolvedProfileDays) { day -> days = if (day in days) days - day else days + day }
                if (effectiveDays.isEmpty()) {
                    Text(
                        if (days.isEmpty()) "Pilih minimal satu hari" else "Semua hari yang dipilih sedang libur. Pilih hari kerja",
                        fontSize = 18.sp,
                        color = if (days.isEmpty()) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.error,
                    )
                }
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            "Aktifkan fitur ini",
                            modifier = Modifier.weight(1f),
                            fontSize = 20.sp,
                            color = if (sourceNotReady) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.onSurface,
                        )
                        Switch(
                            checked = effectiveEnabled,
                            onCheckedChange = { enabled = it },
                            enabled = !sourceNotReady,
                            modifier = Modifier.testTag("editor-enable-toggle"),
                        )
                    }
                    if (autoBlocked) {
                        Text(
                            "Unduh AI dulu untuk mengaktifkan",
                            fontSize = 15.sp,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
                if (initialSource != null) {
                    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                    Text("Sumber isian (Pilih satu)", fontSize = 20.sp, fontWeight = FontWeight.SemiBold, color = MaterialTheme.colorScheme.onSurface)
                    SourceOption(
                        "Template saya",
                        selected = source == ScheduleSettings.ContentSource.TEMPLATE,
                    ) {
                        source = ScheduleSettings.ContentSource.TEMPLATE
                        templateScrollTrigger++
                    }
                    SourceOption(
                        "Laporan hari kerja sebelumnya",
                        selected = source == ScheduleSettings.ContentSource.PREVIOUS_REPORT,
                    ) { source = ScheduleSettings.ContentSource.PREVIOUS_REPORT }
                    SourceOption(
                        "AI (eksperimental)",
                        selected = source == ScheduleSettings.ContentSource.AUTOMATIC,
                    ) { source = ScheduleSettings.ContentSource.AUTOMATIC }
                    Text(
                        when (source) {
                            ScheduleSettings.ContentSource.TEMPLATE ->
                                "Mengirim teks dari template laporan yang anda buat"
                            ScheduleSettings.ContentSource.PREVIOUS_REPORT ->
                                "Memakai laporan hari kerja sebelumnya sama persis"
                            ScheduleSettings.ContentSource.AUTOMATIC ->
                                "Menulis ulang laporan hari kerja sebelumnya dengan kalimat berbeda. Berisiko"
                        },
                        fontSize = 18.sp,
                        lineHeight = 26.sp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    if (templateBlocked) {
                        Text(
                            "Template belum lengkap",
                            fontSize = 18.sp,
                            lineHeight = 26.sp,
                            color = MaterialTheme.colorScheme.error,
                        )
                    }
                    if (source == ScheduleSettings.ContentSource.TEMPLATE && onOpenTemplate != null) {
                        androidx.compose.material3.OutlinedButton(
                            onClick = loggedClick("ScheduleTab:editorOpenTemplate", onOpenTemplate),
                            modifier = Modifier.fillMaxWidth().testTag("editor-open-template"),
                        ) { Text(if (templateReady) "Ubah template" else "Atur template", fontSize = 18.sp) }
                    }
                    if (source == ScheduleSettings.ContentSource.AUTOMATIC && !autoReady) {
                        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                        Text(
                            "Cara kerja: aplikasi membaca laporan terakhir Anda, lalu menyusun ulang kalimatnya di ponsel (offline) agar tidak persis sama",
                            fontSize = 18.sp,
                            lineHeight = 26.sp,
                            color = MaterialTheme.colorScheme.onSurface,
                        )
                        Text(
                            "Perlu unduh AI offline (${ModelStore.DOWNLOAD_SIZE_MB} MB) satu kali. Dapat dihapus kapan saja",
                            fontSize = 18.sp,
                            lineHeight = 26.sp,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        when {
                            modelProgress != null -> {
                                Text(
                                    if (modelProgress == 100) "Memeriksa AI…" else "Mengunduh AI… $modelProgress%",
                                    fontSize = 18.sp,
                                    lineHeight = 26.sp,
                                    color = MaterialTheme.colorScheme.primary,
                                )
                                if (onCancelDownload != null) {
                                    TextButton(onClick = loggedClick("ScheduleTab:cancelEditorDownload", onCancelDownload)) {
                                        Text("Batalkan", fontSize = 18.sp)
                                    }
                                }
                            }
                            onDownloadModel != null -> Button(
                                onClick = loggedClick("ScheduleTab:578", onDownloadModel),
                                modifier = Modifier.fillMaxWidth().testTag("download-model"),
                            ) { Text(if (modelError == null) "Unduh AI isi otomatis" else "Coba lagi", fontSize = 18.sp) }
                        }
                        modelError?.let {
                            Text(it, fontSize = 18.sp, lineHeight = 26.sp, color = MaterialTheme.colorScheme.error)
                        }
                    }
                    if (source == ScheduleSettings.ContentSource.AUTOMATIC && autoReady) {
                        onDeleteModel?.let {
                            TextButton(
                                onClick = loggedClick("ScheduleTab:editorDeleteModel", it),
                                modifier = Modifier.testTag("editor-delete-model"),
                            ) {
                                Text("Hapus AI isi otomatis", fontSize = 18.sp)
                            }
                        }
                        modelDeleteError?.let {
                            Text(it, fontSize = 18.sp, lineHeight = 26.sp, color = MaterialTheme.colorScheme.error)
                        }
                    }
                }
            }
        },
        confirmButton = {
            Button(
                enabled = effectiveDays.isNotEmpty() && selectedTime != null,
                onClick = loggedClick("ScheduleTab:592") { editorView.clearFocus(); parseTimeParts(hour, minute)?.let { onSave(it, effectiveEnabled, days, source) } },
            ) { Text("Simpan", fontSize = 18.sp) }
        },
        dismissButton = { TextButton(onClick = loggedClick("ScheduleTab:595", onDismiss)) { Text("Batal", fontSize = 18.sp) } },
    )
}

private enum class AlarmId { REMINDER, ESCALATION }

/** Check the report after replacing the date marker, as the delivery path does. */
internal fun templateIssues(aktivitas: String, pelajaran: String, kendala: String): List<String> {
    val date = java.time.LocalDate.now(id.ohmymonev.core.schedule.ScheduleCalculator.asiaJakarta)
    val draft = id.ohmymonev.core.generator.GeneratorPipeline.substitute(
        ReportDraft(aktivitas, pelajaran, kendala), date,
    )
    return PreparedReportService.validationIssues(draft)
}

@Composable
internal fun TemplateEditor(
    current: ReportTemplate?,
    clearBlocked: Boolean,
    onDismiss: () -> Unit,
    onSave: (ReportTemplate) -> Unit,
    onClear: () -> Unit,
) {
    var aktivitas by rememberSaveable(current) { mutableStateOf(current?.aktivitas ?: "") }
    var pelajaran by rememberSaveable(current) { mutableStateOf(current?.pelajaran ?: "") }
    var kendala by rememberSaveable(current) { mutableStateOf(current?.kendala ?: "") }
    var confirmClear by remember { mutableStateOf(false) }
    var confirmDiscard by remember { mutableStateOf(false) }
    val dirty = aktivitas != (current?.aktivitas ?: "") ||
        pelajaran != (current?.pelajaran ?: "") ||
        kendala != (current?.kendala ?: "")
    val allBlank = aktivitas.isBlank() && pelajaran.isBlank() && kendala.isBlank()
    val issues = remember(aktivitas, pelajaran, kendala) {
        templateIssues(aktivitas, pelajaran, kendala)
    }
    val editorScrollState = rememberScrollState()
    var templateScrollTrigger by remember { mutableStateOf(0) }
    LaunchedEffect(templateScrollTrigger) {
        if (templateScrollTrigger > 0) {
            androidx.compose.runtime.withFrameNanos { }
            editorScrollState.animateScrollTo(
                value = editorScrollState.maxValue,
                animationSpec = androidx.compose.animation.core.tween(
                    durationMillis = 350,
                    easing = androidx.compose.animation.core.FastOutSlowInEasing,
                ),
            )
        }
    }
    AlertDialog(
        properties = androidx.compose.ui.window.DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false),
        modifier = Modifier.fillMaxWidth().windowInsetsPadding(WindowInsets.safeDrawing).padding(horizontal = 20.dp, vertical = 24.dp),
        onDismissRequest = { if (dirty) confirmDiscard = true else onDismiss() },
        title = { Text("Templat laporan") },
        text = {
            Column(
                modifier = Modifier.scrollIndicator(editorScrollState).verticalScroll(editorScrollState).padding(end = 12.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Text(
                    "Teks ini menjadi isi laporan saat memakai mode Templat",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurface,
                )
                EditorField("Aktivitas", "Uraian aktivitas minimal 100 karakter", aktivitas) { aktivitas = it }
                EditorField("Pelajaran", "Ilmu yang diperoleh minimal 100 karakter", pelajaran) { pelajaran = it }
                EditorField("Kendala", "Kendala yang dialami minimal 100 karakter", kendala) { kendala = it }
                if (!allBlank && issues.isNotEmpty()) {
                    Surface(
                        color = MaterialTheme.colorScheme.errorContainer,
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Column(modifier = Modifier.padding(12.dp)) {
                            for (issue in issues.take(4)) {
                                Text(issue, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onErrorContainer)
                            }
                        }
                    }
                }
                if (clearBlocked && current != null) {
                    Text(
                        "Mode Templat aktif. Ganti sumber di Pengisian darurat dahulu",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        },
        confirmButton = {
            Button(
                enabled = issues.isEmpty(),
                onClick = loggedClick("ScheduleTab:692") { onSave(ReportTemplate(aktivitas, pelajaran, kendala)) },
            ) { Text("Simpan", fontSize = 16.sp) }
        },
        dismissButton = {
            Row {
                if (current != null && !clearBlocked) {
                    TextButton(onClick = loggedClick("ScheduleTab:698") { confirmClear = true }) { Text("Hapus", fontSize = 16.sp) }
                }
                TextButton(onClick = loggedClick("ScheduleTab:700") {
                    if (dirty) confirmDiscard = true else onDismiss()
                }) { Text("Batal", fontSize = 16.sp) }
            }
        },
    )
    if (confirmClear) {
        AlertDialog(
            onDismissRequest = { confirmClear = false },
            title = { Text("Hapus templat laporan?") },
            text = { Text("Templat yang tersimpan akan dihapus dari perangkat") },
            confirmButton = {
                TextButton(onClick = loggedClick("ScheduleTab:confirmClear") {
                    confirmClear = false
                    onClear()
                }) { Text("Hapus") }
            },
            dismissButton = {
                TextButton(onClick = loggedClick("ScheduleTab:cancelClear") { confirmClear = false }) { Text("Batal") }
            },
        )
    }
    if (confirmDiscard) {
        AlertDialog(
            onDismissRequest = { confirmDiscard = false },
            title = { Text("Buang perubahan?") },
            text = { Text("Perubahan templat yang belum disimpan akan hilang") },
            confirmButton = {
                TextButton(onClick = loggedClick("ScheduleTab:confirmDiscard") {
                    confirmDiscard = false
                    onDismiss()
                }) { Text("Buang") }
            },
            dismissButton = {
                TextButton(onClick = loggedClick("ScheduleTab:cancelDiscard") { confirmDiscard = false }) { Text("Lanjut menulis") }
            },
        )
    }
}

/** Keep the purpose and instructions as prominent as the scheduled time. */
@Composable
private fun AlarmCard(
    title: String,
    time: LocalTime,
    days: Set<DayOfWeek>,
    enabled: Boolean,
    effective: Boolean,
    controlsEnabled: Boolean,
    paused: Boolean = false,
    modeBadge: String? = null,
    detail: String? = null,
    extraContent: (@Composable () -> Unit)? = null,
    actionLabel: String? = null,
    actionEnabled: Boolean = true,
    showActionWhenInactive: Boolean = false,
    onAction: (() -> Unit)? = null,
    errorText: String? = null,
    onToggle: (Boolean) -> Unit,
    onOpen: () -> Unit,
) {
    val textColor = if (controlsEnabled) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurfaceVariant
    Surface(
        onClick = loggedClick("ScheduleTab:alarmCard", onOpen),
        enabled = controlsEnabled,
        modifier = Modifier.fillMaxWidth().testTag("alarm-card-$title"),
        shape = RoundedCornerShape(20.dp),
        color = if (controlsEnabled) MaterialTheme.colorScheme.surface else MaterialTheme.colorScheme.surfaceVariant,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
    ) {
        Column(
            modifier = Modifier.padding(20.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text(
                    title,
                    modifier = Modifier.weight(1f),
                    style = MaterialTheme.typography.titleLarge,
                    fontWeight = FontWeight.SemiBold,
                    color = textColor,
                )
                Switch(checked = enabled, onCheckedChange = onToggle, enabled = controlsEnabled, modifier = Modifier.testTag("alarm-toggle-$title"))
            }
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("alarm-schedule-area-$title"),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                modeBadge?.let { badge ->
                    Surface(
                        shape = RoundedCornerShape(8.dp),
                        color = MaterialTheme.colorScheme.primaryContainer,
                        modifier = Modifier.testTag("alarm-mode-badge-$title"),
                    ) {
                        Text(
                            badge,
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
                            style = MaterialTheme.typography.labelLarge,
                            color = MaterialTheme.colorScheme.onPrimaryContainer,
                        )
                    }
                }
                androidx.compose.foundation.layout.FlowRow(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    Text(
                        time.format(HHMM),
                        fontSize = 48.sp,
                        lineHeight = 56.sp,
                        maxLines = 1,
                        fontWeight = FontWeight.Medium,
                        color = textColor,
                    )
                    TextButton(onClick = loggedClick("ScheduleTab:755", onOpen), enabled = controlsEnabled,
                        colors = ButtonDefaults.textButtonColors(disabledContentColor = textColor),
                        modifier = Modifier.align(Alignment.CenterVertically).testTag("alarm-edit-$title")) {
                        Text("Atur fitur", fontSize = 16.sp)
                    }
                }
                Text(
                    if (days.isEmpty()) "Tidak ada hari kerja terpilih" else if (days.size == DayOfWeek.entries.size) "Setiap hari" else days.sortedBy { it.value }.joinToString(", ") { DAY_SHORT.getValue(it) },
                    style = MaterialTheme.typography.bodyMedium,
                    color = textColor,
                    fontWeight = FontWeight.Medium,
                )
                val inactiveNote = when {
                    effective -> null
                    paused -> "Jadwal dijeda"
                    enabled -> "Semua fitur nonaktif"
                    else -> null
                }
                if (inactiveNote != null) {
                    Text(
                        inactiveNote,
                        style = MaterialTheme.typography.bodyMedium,
                        color = textColor,
                    )
                }
            }
            if (!detail.isNullOrBlank()) {
                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                detail.split('\n').forEach { instruction ->
                    val styled = buildAnnotatedString {
                        val needle = "belum absen"
                        var cursor = 0
                        while (true) {
                            val match = instruction.indexOf(needle, startIndex = cursor, ignoreCase = true)
                            if (match < 0) {
                                append(instruction.substring(cursor))
                                break
                            }
                            append(instruction.substring(cursor, match))
                            withStyle(SpanStyle(fontWeight = FontWeight.Bold)) {
                                append(instruction.substring(match, match + needle.length))
                            }
                            cursor = match + needle.length
                        }
                    }
                    Text(
                        styled,
                        style = MaterialTheme.typography.bodyMedium,
                        color = textColor,
                    )
                }
            }
            extraContent?.invoke()
            if (actionLabel != null && onAction != null && (effective || showActionWhenInactive)) {
                TextButton(
                    onClick = loggedClick("ScheduleTab:784", onAction),
                    enabled = actionEnabled,
                    modifier = Modifier.testTag("alarm-action-$title"),
                ) {
                    Text(actionLabel, style = MaterialTheme.typography.labelLarge)
                }
            }
            errorText?.let {
                Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
            }
        }
    }
}

/**
 * Chip hari dengan status terpilih yang jelas: centang + kotak terisi saat aktif,
 * kotak kosong saat tidak. Tidak bergantung pada warna saja.
 */
@Composable
private fun DayChipsRow(
    selected: Set<DayOfWeek>,
    allowed: Set<DayOfWeek>?,
    onToggle: (DayOfWeek) -> Unit,
) {
    androidx.compose.foundation.layout.FlowRow(
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        for (day in DayOfWeek.entries) {
            val on = day in selected
            val dayEnabled = allowed == null || day in allowed
            val checked = on && dayEnabled
            FilterChip(
                enabled = dayEnabled,
                selected = checked,
                onClick = loggedClick("ScheduleTab:813") { onToggle(day) },
                leadingIcon = {
                    if (checked) {
                        Icon(
                            Icons.Filled.Check,
                            contentDescription = null,
                            modifier = Modifier.height(18.dp),
                        )
                    } else {
                        Spacer(Modifier.size(18.dp))
                    }
                },
                colors = FilterChipDefaults.filterChipColors(
                    containerColor = MaterialTheme.colorScheme.surface,
                    selectedContainerColor = MaterialTheme.colorScheme.primary,
                    labelColor = MaterialTheme.colorScheme.onSurface,
                    selectedLabelColor = MaterialTheme.colorScheme.onPrimary,
                    selectedLeadingIconColor = MaterialTheme.colorScheme.onPrimary,
                ),
                border = BorderStroke(
                    1.dp,
                    if (checked) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outline,
                ),
                label = { Text(DAY_SHORT[day] ?: "", fontSize = 18.sp) },
            )
        }
    }
}

/** Pilihan sumber bersifat radio: satu yang terpilih, wajib memilih satu. */
@Composable
private fun SourceOption(label: String, selected: Boolean, enabled: Boolean = true, onSelect: () -> Unit) {
    val labelColor = if (enabled) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurface.copy(alpha = 0.38f)
    Row(
        modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp).selectable(
            selected = selected,
            role = Role.RadioButton,
            enabled = enabled,
            onClick = loggedClick("ScheduleTab:850", onSelect),
        ),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        RadioButton(selected = selected, onClick = null, enabled = enabled)
        Text(label, modifier = Modifier.padding(start = 8.dp).weight(1f), fontSize = 20.sp, lineHeight = 28.sp, color = labelColor)
    }
}


@Composable
internal fun ModelActionDialog(delete: Boolean, onDismiss: () -> Unit, onConfirm: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(if (delete) "Hapus AI isi otomatis?" else "Unduh AI isi otomatis?") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                if (delete) {
                    Text("File AI (${ModelStore.DOWNLOAD_SIZE_MB} MB) akan dihapus dari ponsel untuk mengosongkan penyimpanan")
                    Text("Mode Otomatis tidak dapat dipakai sampai file diunduh lagi. Jika Pengisian darurat memakai mode Otomatis, fitur itu akan dimatikan")
                } else {
                    Text("AI offline ini (${ModelStore.DOWNLOAD_SIZE_MB} MB) dipakai untuk menulis ulang laporan hari kerja sebelumnya dengan kalimat baru")
                    Text("• Berjalan langsung di ponsel Anda (offline)\n• Makna kalimat dapat berubah. Periksa draf sebelum mengirim\n• Dapat dihapus kapan saja dari kartu Pengisian darurat")
                }
            }
        },
        confirmButton = { TextButton(onClick = loggedClick("ScheduleTab:869", onConfirm)) { Text(if (delete) "Hapus" else "Unduh") } },
        dismissButton = { TextButton(onClick = loggedClick("ScheduleTab:870", onDismiss)) { Text("Batal") } },
    )
}

@Composable
internal fun EditorField(
    label: String,
    hint: String,
    value: String,
    onChange: (String) -> Unit,
) {
    val context = LocalContext.current
    val trimmed = value.trim().length
    OutlinedTextField(
        value = value,
        onValueChange = {
            if (id.ohmymonev.android.BuildConfig.DEBUG) {
                id.ohmymonev.android.data.ActionLog.record(context, "ui.field.change", "$label chars=${it.length}")
            }
            onChange(it)
        },
        label = { Text(label) },
        placeholder = { Text(hint, style = MaterialTheme.typography.bodySmall) },
        minLines = 3,
        isError = trimmed > 5000,
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(12.dp),
        supportingText = {
            Text(
                text = if (trimmed > 5000) "$trimmed karakter (maks. 5000)" else "$trimmed / 100 karakter",
                style = MaterialTheme.typography.labelSmall,
                color = when {
                    trimmed > 5000 -> MaterialTheme.colorScheme.error
                    trimmed in 100..5000 -> MaterialTheme.colorScheme.primary
                    else -> MaterialTheme.colorScheme.onSurfaceVariant
                },
            )
        },
    )
}
