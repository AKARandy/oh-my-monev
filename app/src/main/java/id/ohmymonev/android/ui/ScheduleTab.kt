@file:OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class,
    androidx.compose.foundation.layout.ExperimentalLayoutApi::class)

package id.ohmymonev.android.ui

import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutLinearInEasing
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowLeft
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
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
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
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
fun ScheduleTab(
    modifier: Modifier = Modifier,
    onOpenSession: () -> Unit = {},
    onFullScreenChanged: (Boolean) -> Unit = {},
) {
    val context = LocalContext.current
    val store = remember { TimeSettingsStore(context) }
    val appStore = remember { AppStore(context) }
    val scope = rememberCoroutineScope()
    val saveMutex = TimeSettingsStore.saveMutex

    val currentState by store.settings.collectAsState(initial = null)
    var workingDays by remember { mutableStateOf<Set<java.time.DayOfWeek>?>(null) }
    var editing by remember { mutableStateOf<AlarmId?>(null) }
    var enableOnSave by remember { mutableStateOf(false) }
    var escalationInitialSubPage by remember { mutableStateOf(EditorSubPage.MAIN) }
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
            enableOnSave = false
            escalationInitialSubPage = EditorSubPage.MAIN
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
    val fullScreenEditorOpen = current != null && ready && (editing != null || editingTemplate)
    LaunchedEffect(fullScreenEditorOpen) {
        onFullScreenChanged(fullScreenEditorOpen)
    }
    DisposableEffect(Unit) {
        onDispose {
            onFullScreenChanged(false)
        }
    }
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
                val raw = update(latest)
                val settings = raw.copy(masterEnabled = raw.reminderEnabled || raw.escalationEnabled)
                if (settings == latest) return@withLock
                store.save(settings)
                withContext(Dispatchers.IO) {
                    AlarmScheduler.armAll(context, settings)
                    if (settings.masterEnabled) GuardService.tryEnsure(context) else GuardService.stop(context)
                }
                android.os.Handler(android.os.Looper.getMainLooper()).post {
                    Toast.makeText(context, "Tersimpan", Toast.LENGTH_SHORT).show()
                }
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
    Box(modifier = modifier.fillMaxSize()) {
    Column(
        modifier = Modifier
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

        AlarmCard(
            title = "Alarm absen",
            time = current.reminderTime,
            days = workingDays?.let { current.reminderDays intersect it } ?: current.reminderDays,
            enabled = current.reminderEnabled,
            controlsEnabled = ready && !modelBusy,
            effective = ready && current.reminderEnabled,
            paused = !ready && current.reminderEnabled,
            onToggle = { on -> save { it.copy(reminderEnabled = on) } },
        ) {
            enableOnSave = false
            editing = AlarmId.REMINDER
        }

        AlarmCard(
            title = "Pengisian darurat",
            inactiveSubtitle = "Kirim laporan otomatis jika lupa absen",
            modeBadge = when (current.escalationSource) {
                ScheduleSettings.ContentSource.TEMPLATE -> "Mode: Template"
                ScheduleSettings.ContentSource.PREVIOUS_REPORT -> "Mode: Laporan sebelumnya"
                ScheduleSettings.ContentSource.AUTOMATIC -> "Mode: AI"
            },
            time = current.escalationTime,
            days = workingDays?.let { current.escalationDays intersect it } ?: current.escalationDays,
            enabled = current.escalationEnabled,
            controlsEnabled = ready && !modelBusy,
            effective = ready && current.escalationEnabled,
            paused = !ready && current.escalationEnabled,
            onToggle = { on ->
                if (!on) save { it.copy(escalationEnabled = false) }
                else if (current.escalationSource == ScheduleSettings.ContentSource.AUTOMATIC && !modelReady ||
                    current.escalationSource == ScheduleSettings.ContentSource.TEMPLATE && template == null
                ) {
                    enableOnSave = true
                    escalationInitialSubPage = EditorSubPage.SOURCE
                    editing = AlarmId.ESCALATION
                }
                else pendingSubmit = { save { it.copy(escalationEnabled = true) } }
            },
        ) {
            enableOnSave = false
            escalationInitialSubPage = EditorSubPage.MAIN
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

    val editorEnter = slideInVertically(
        animationSpec = tween(260, easing = FastOutSlowInEasing),
        initialOffsetY = { it / 6 },
    ) + fadeIn(tween(220))
    val editorExit = slideOutVertically(
        animationSpec = tween(200, easing = FastOutLinearInEasing),
        targetOffsetY = { it / 8 },
    ) + fadeOut(tween(180))

    AnimatedVisibility(
        visible = ready && editing == AlarmId.REMINDER,
        modifier = Modifier.fillMaxSize(),
        enter = editorEnter,
        exit = editorExit,
        label = "reminder-editor",
    ) {
        AlarmEditor(
            title = "Alarm absen",
            initialTime = current.reminderTime,
            initialEnabled = current.reminderEnabled,
            initialDays = current.reminderDays,
            initialSource = null,
            templateReady = template != null,
            autoReady = modelReady && modelProgress == null,
            modelProgress = modelProgress,
            modelError = modelError,
            profileDays = workingDays,
            initialSnoozeMinutes = current.reminderSnoozeMinutes,
            initialRingMinutes = current.reminderRingMinutes,
            initialRepeatLimit = current.reminderRepeatLimit,
            onOpenSoundSettings = {
                id.ohmymonev.android.schedule.ReminderNotifications(context).openSettings()
            },
            onOpenTemplate = null,
            onDownloadModel = { confirmDownload = true },
            onCancelDownload = { ModelTransferController.cancelDownload() },
            onDeleteModel = null,
            modelDeleteError = null,
            onDismiss = {
                editing = null
                enableOnSave = false
            },
            onSave = { _, _, _, _ -> },
            onSaveWithExtras = { time, enabled, days, _, extras ->
                if (editing != AlarmId.REMINDER) return@AlarmEditor
                save { latest ->
                    latest.copy(
                        reminderTime = time,
                        reminderEnabled = enabled,
                        reminderDays = days,
                        reminderSnoozeMinutes = extras.snoozeMinutes,
                        reminderRingMinutes = extras.ringMinutes,
                        reminderRepeatLimit = extras.repeatLimit,
                    )
                }
                editing = null
                enableOnSave = false
            },
        )
    }

    AnimatedVisibility(
        visible = ready && editing == AlarmId.ESCALATION,
        modifier = Modifier.fillMaxSize(),
        enter = editorEnter,
        exit = editorExit,
        label = "escalation-editor",
    ) {
        AlarmEditor(
            title = "Pengisian darurat",
            initialTime = current.escalationTime,
            initialEnabled = enableOnSave || current.escalationEnabled,
            initialDays = current.escalationDays,
            initialSource = current.escalationSource,
            initialSubPage = escalationInitialSubPage,
            templateReady = template != null,
            autoReady = modelReady && modelProgress == null,
            modelProgress = modelProgress,
            modelError = modelError,
            profileDays = workingDays,
            initialRetryLimit = current.escalationRetryLimit,
            initialRetryIntervalMinutes = current.escalationRetryIntervalMinutes,
            initialAiFallback = current.escalationAiFallback,
            initialAlarmOnFail = current.escalationAlarmOnFail,
            onOpenTemplate = { editingTemplate = true },
            onDownloadModel = { confirmDownload = true },
            onCancelDownload = { ModelTransferController.cancelDownload() },
            onDeleteModel = if (modelReady && !modelBusy) { { confirmModelDelete = true } } else null,
            modelDeleteError = modelDeleteError,
            onDismiss = {
                editing = null
                enableOnSave = false
                escalationInitialSubPage = EditorSubPage.MAIN
            },
            onSave = { _, _, _, _ -> },
            onSaveWithExtras = { time, enabled, days, source, extras ->
                if (editing != AlarmId.ESCALATION) return@AlarmEditor
                val persist: () -> Unit = {
                    save { latest ->
                        latest.copy(
                            escalationTime = time,
                            escalationEnabled = enabled,
                            escalationDays = days,
                            escalationSource = source,
                            escalationRetryLimit = extras.retryLimit,
                            escalationRetryIntervalMinutes = extras.retryIntervalMinutes,
                            escalationAiFallback = extras.aiFallback,
                            escalationAlarmOnFail = extras.alarmOnFail,
                        )
                    }
                    editing = null
                    enableOnSave = false
                    escalationInitialSubPage = EditorSubPage.MAIN
                }
                when {
                    source == ScheduleSettings.ContentSource.AUTOMATIC &&
                        current.escalationSource != ScheduleSettings.ContentSource.AUTOMATIC &&
                        enabled && !current.escalationEnabled -> pendingAutoAndSubmit = persist
                    // Ganti ke otomatis: dialog peringatannya sudah mencakup persetujuan kirim.
                    source == ScheduleSettings.ContentSource.AUTOMATIC &&
                        current.escalationSource != ScheduleSettings.ContentSource.AUTOMATIC -> pendingAuto = persist
                    enabled && !current.escalationEnabled -> pendingSubmit = persist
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
            title = { Text("Pakai AI dan nyalakan kirim otomatis?") },
            text = {
                Text(
                    "AI menulis ulang laporan sebelumnya secara offline di ponsel, lalu mengirimnya otomatis ke situs. Cek Preview di Beranda sebelum mengaktifkan",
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
            title = { Text("Pakai AI (eksperimental)?") },
            text = {
                Text(
                    "AI menulis ulang laporan sebelumnya secara offline di ponsel. Cek Preview di Beranda sebelum mengaktifkan",
                )
            },
            confirmButton = {
                TextButton(onClick = loggedClick("ScheduleTab:408") {
                    pendingAuto?.invoke()
                    pendingAuto = null
                }) { Text("Paham, pakai AI") }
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
                    "Aplikasi mengisi formulir, mencentang pernyataan, lalu mengirim laporan ke situs. Cek Preview di Beranda sebelum mengaktifkan",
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

    AnimatedVisibility(
        visible = ready && editingTemplate,
        modifier = Modifier.fillMaxSize(),
        enter = editorEnter,
        exit = editorExit,
        label = "template-editor",
    ) {
        TemplateEditor(
            current = template,
            clearBlocked = current.escalationEnabled &&
                current.escalationSource == ScheduleSettings.ContentSource.TEMPLATE,
            onDismiss = { editingTemplate = false },
            onSave = { saved ->
                if (!editingTemplate) return@TemplateEditor
                scope.launch {
                    withContext(Dispatchers.IO) { appStore.saveTemplate(saved) }
                    template = saved
                    editingTemplate = false
                    android.os.Handler(android.os.Looper.getMainLooper()).post {
                    Toast.makeText(context, "Tersimpan", Toast.LENGTH_SHORT).show()
                }
                }
            },
            onClear = {
                if (!editingTemplate) return@TemplateEditor
                scope.launch {
                    withContext(Dispatchers.IO) { appStore.clearTemplate() }
                    template = null
                    editingTemplate = false
                }
            },
        )
    }
    }
}

internal data class AlarmEditorExtras(
    val snoozeMinutes: Int = 5,
    val ringMinutes: Int = 5,
    val repeatLimit: Int = 2,
    val retryLimit: Int = 2,
    val retryIntervalMinutes: Int = 10,
    val aiFallback: ScheduleSettings.AiFallback = ScheduleSettings.AiFallback.NONE,
    val alarmOnFail: Boolean = true,
)

internal enum class EditorSubPage { MAIN, SNOOZE, RING, SOURCE, RETRY }

@Composable
internal fun AlarmEditor(
    title: String,
    initialTime: LocalTime,
    initialEnabled: Boolean,
    initialDays: Set<DayOfWeek>,
    initialSource: ScheduleSettings.ContentSource? = null,
    initialSubPage: EditorSubPage = EditorSubPage.MAIN,
    templateReady: Boolean = true,
    autoReady: Boolean = true,
    modelProgress: Int? = null,
    modelError: String? = null,
    profileDays: Set<DayOfWeek>? = null,
    initialSnoozeMinutes: Int = 5,
    initialRingMinutes: Int = 5,
    initialRepeatLimit: Int = 2,
    onOpenSoundSettings: (() -> Unit)? = null,
    initialRetryLimit: Int = 2,
    initialRetryIntervalMinutes: Int = 10,
    initialAiFallback: ScheduleSettings.AiFallback = ScheduleSettings.AiFallback.NONE,
    initialAlarmOnFail: Boolean = true,
    onOpenTemplate: (() -> Unit)? = null,
    onDownloadModel: (() -> Unit)? = null,
    onCancelDownload: (() -> Unit)? = null,
    onDeleteModel: (() -> Unit)? = null,
    modelDeleteError: String? = null,
    onDismiss: () -> Unit,
    onSave: (LocalTime, Boolean, Set<DayOfWeek>, ScheduleSettings.ContentSource) -> Unit,
    onSaveWithExtras: ((LocalTime, Boolean, Set<DayOfWeek>, ScheduleSettings.ContentSource, AlarmEditorExtras) -> Unit)? = null,
) {
    var days by remember(title, initialTime, initialEnabled, initialDays, initialSource) { mutableStateOf(initialDays) }
    var source by remember(title, initialTime, initialEnabled, initialDays, initialSource) {
        mutableStateOf(initialSource ?: ScheduleSettings.ContentSource.PREVIOUS_REPORT)
    }
    var snoozeMinutes by remember(title, initialSnoozeMinutes) { mutableStateOf(initialSnoozeMinutes) }
    var ringMinutes by remember(title, initialRingMinutes) { mutableStateOf(initialRingMinutes) }
    var repeatLimit by remember(title, initialRepeatLimit) { mutableStateOf(initialRepeatLimit) }
    var lastActiveRepeat by remember(title) { mutableStateOf(if (initialRepeatLimit != 0) initialRepeatLimit else 2) }
    var retryLimit by remember(title, initialRetryLimit) { mutableStateOf(initialRetryLimit) }
    var lastActiveRetry by remember(title) { mutableStateOf(if (initialRetryLimit != 0) initialRetryLimit else 2) }
    var retryIntervalMinutes by remember(title, initialRetryIntervalMinutes) { mutableStateOf(initialRetryIntervalMinutes) }
    var aiFallback by remember(title, initialAiFallback) { mutableStateOf(initialAiFallback) }
    var alarmOnFail by remember(title, initialAlarmOnFail) { mutableStateOf(initialAlarmOnFail) }
    var subPage by remember(title, initialSubPage) { mutableStateOf(initialSubPage) }
    val context = LocalContext.current
    val resolvedProfileDays = profileDays ?: remember(context) {
        id.ohmymonev.android.schedule.WorkDaysStore(context).days()
    }
    val editorScrollState = rememberScrollState()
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
    val canSave = effectiveDays.isNotEmpty() && selectedTime != null && !sourceNotReady
    val hasChanges = hour != initialTime.hour.toString().padStart(2, '0') ||
        minute != initialTime.minute.toString().padStart(2, '0') ||
        days != initialDays ||
        if (initialSource == null) {
            snoozeMinutes != initialSnoozeMinutes ||
                ringMinutes != initialRingMinutes ||
                repeatLimit != initialRepeatLimit
        } else {
            source != initialSource ||
                retryLimit != initialRetryLimit ||
                retryIntervalMinutes != initialRetryIntervalMinutes ||
                aiFallback != initialAiFallback ||
                alarmOnFail != initialAlarmOnFail
        }
    var confirmUnsaved by remember { mutableStateOf(false) }
    val requestDismiss = {
        if (hasChanges) confirmUnsaved = true else onDismiss()
    }
    val triggerSave = {
        editorView.clearFocus()
        parseTimeParts(hour, minute)?.let { parsed ->
            val extras = AlarmEditorExtras(
                snoozeMinutes = snoozeMinutes,
                ringMinutes = ringMinutes,
                repeatLimit = repeatLimit,
                retryLimit = retryLimit,
                retryIntervalMinutes = retryIntervalMinutes,
                aiFallback = aiFallback,
                alarmOnFail = alarmOnFail,
            )
            if (onSaveWithExtras != null) {
                onSaveWithExtras(parsed, initialEnabled, days, source, extras)
            } else {
                onSave(parsed, initialEnabled, days, source)
            }
        }
    }

    val wheelSection: @Composable (Modifier) -> Unit = { sectionModifier ->
        Column(
            modifier = sectionModifier,
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            TimeWheels(hour, minute, { hour = it }, { minute = it })
            if (selectedTime == null) {
                Text(
                    "Masukkan jam 00–23 dan menit 00–59",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.error,
                )
            }
        }
    }

    val daysSection: @Composable () -> Unit = {
        Text(
            "Hari untuk fitur ini",
            fontSize = 18.sp,
            fontWeight = FontWeight.SemiBold,
            color = MaterialTheme.colorScheme.onSurface,
        )
        DayChipsRow(days, resolvedProfileDays) { day -> days = if (day in days) days - day else days + day }
        if (effectiveDays.isEmpty()) {
            Text(
                if (days.isEmpty()) "Pilih minimal satu hari" else "Semua hari yang dipilih sedang libur. Pilih hari kerja",
                fontSize = 16.sp,
                color = if (days.isEmpty()) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.error,
            )
        }
    }

    val optionsCard: @Composable (Modifier) -> Unit = { boxModifier ->
        Box(
            modifier = boxModifier,
            contentAlignment = Alignment.TopCenter,
        ) {
            Surface(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(24.dp),
                color = MaterialTheme.colorScheme.surface,
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .scrollIndicator(editorScrollState)
                        .verticalScroll(editorScrollState)
                        .padding(horizontal = 20.dp, vertical = 16.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    daysSection()
                    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                    if (initialSource == null) {
                        val snoozeSubtitle = when (repeatLimit) {
                            0 -> "Tunda $snoozeMinutes menit, tidak diulang"
                            -1 -> "$snoozeMinutes menit, terus"
                            else -> "$snoozeMinutes menit, ${repeatLimit}x ulang"
                        }
                        EditorSummaryRow(
                            title = "Tunda & ulangi",
                            subtitle = snoozeSubtitle,
                            subtitleColor = if (repeatLimit != 0) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                            rowTestTag = "editor-row-snooze",
                            switchChecked = repeatLimit != 0,
                            switchTestTag = "editor-toggle-snooze",
                            onSwitchChange = { on ->
                                repeatLimit = if (on) lastActiveRepeat else 0
                            },
                            onClick = { subPage = EditorSubPage.SNOOZE },
                        )
                        EditorSummaryRow(
                            title = "Durasi dering",
                            subtitle = "$ringMinutes menit",
                            subtitleColor = MaterialTheme.colorScheme.primary,
                            rowTestTag = "editor-row-ring",
                            showDivider = onOpenSoundSettings != null,
                            onClick = { subPage = EditorSubPage.RING },
                        )
                        if (onOpenSoundSettings != null) {
                            EditorSummaryRow(
                                title = "Suara dan getar",
                                subtitle = "Pengaturan notifikasi Android",
                                subtitleColor = MaterialTheme.colorScheme.onSurfaceVariant,
                                rowTestTag = "editor-sound-settings",
                                showDivider = false,
                                onClick = onOpenSoundSettings,
                            )
                        }
                    } else {
                        val sourceSubtitle = when {
                            templateBlocked -> "Template belum lengkap"
                            autoBlocked -> "AI belum diunduh"
                            source == ScheduleSettings.ContentSource.TEMPLATE -> "Template saya"
                            source == ScheduleSettings.ContentSource.PREVIOUS_REPORT -> "Laporan sebelumnya"
                            aiFallback == ScheduleSettings.AiFallback.PREVIOUS_REPORT -> "AI, cadangan Laporan sebelumnya"
                            aiFallback == ScheduleSettings.AiFallback.TEMPLATE -> "AI, cadangan Template"
                            else -> "AI (eksperimental)"
                        }
                        val sourceColor = if (templateBlocked || autoBlocked) {
                            MaterialTheme.colorScheme.error
                        } else {
                            MaterialTheme.colorScheme.primary
                        }
                        EditorSummaryRow(
                            title = "Sumber isian",
                            subtitle = sourceSubtitle,
                            subtitleColor = sourceColor,
                            rowTestTag = "editor-row-source",
                            onClick = { subPage = EditorSubPage.SOURCE },
                        )
                        val retrySubtitle = when (retryLimit) {
                            0 -> "Mati"
                            -1 -> "$retryIntervalMinutes menit, terus"
                            else -> "$retryIntervalMinutes menit, ${retryLimit}x"
                        }
                        EditorSummaryRow(
                            title = "Coba lagi jika gagal",
                            subtitle = retrySubtitle,
                            subtitleColor = if (retryLimit != 0) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                            rowTestTag = "editor-row-retry",
                            switchChecked = retryLimit != 0,
                            switchTestTag = "editor-toggle-retry",
                            onSwitchChange = { on ->
                                retryLimit = if (on) lastActiveRetry else 0
                            },
                            onClick = { subPage = EditorSubPage.RETRY },
                        )
                        EditorSummaryRow(
                            title = "Alarm jika gagal total",
                            subtitle = if (alarmOnFail) "Aktif" else "Mati",
                            subtitleColor = if (alarmOnFail) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                            showDivider = false,
                            switchChecked = alarmOnFail,
                            switchTestTag = "editor-alarm-on-fail",
                            onSwitchChange = { alarmOnFail = it },
                            onClick = { alarmOnFail = !alarmOnFail },
                        )
                    }
                }
            }
        }
    }

    val actionButtonsRow: @Composable (Modifier) -> Unit = { rowModifier ->
        Row(
            modifier = rowModifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(12.dp, Alignment.CenterHorizontally),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            OutlinedButton(
                onClick = loggedClick("ScheduleTab:595", requestDismiss),
                modifier = Modifier.weight(1f).heightIn(min = 48.dp),
            ) { Text("Batal", fontSize = 17.sp) }
            Button(
                enabled = canSave,
                onClick = loggedClick("ScheduleTab:592") { triggerSave() },
                modifier = Modifier.weight(1f).heightIn(min = 48.dp),
            ) { Text("Simpan", fontSize = 17.sp) }
        }
    }
    val bottomActionsBar: @Composable () -> Unit = {
        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
        actionButtonsRow(Modifier.padding(horizontal = 20.dp, vertical = 14.dp))
    }

    BackHandler {
        if (subPage != EditorSubPage.MAIN) {
            subPage = EditorSubPage.MAIN
        } else {
            requestDismiss()
        }
    }
    Surface(
        modifier = Modifier.fillMaxSize().testTag("alarm-editor-screen"),
        color = MaterialTheme.colorScheme.background,
    ) {
        AnimatedContent(
            targetState = subPage,
            transitionSpec = {
                if (targetState != EditorSubPage.MAIN) {
                    (slideInHorizontally(tween(220)) { it / 5 } + fadeIn(tween(180))) togetherWith
                        (slideOutHorizontally(tween(180)) { -it / 6 } + fadeOut(tween(150)))
                } else {
                    (slideInHorizontally(tween(220)) { -it / 5 } + fadeIn(tween(180))) togetherWith
                        (slideOutHorizontally(tween(180)) { it / 6 } + fadeOut(tween(150)))
                }
            },
            label = "editor-subpage",
        ) { page ->
            when (page) {
                EditorSubPage.MAIN -> {
                    Column(modifier = Modifier.fillMaxSize()) {
                        Box(
                            modifier = Modifier
                                .weight(2f)
                                .fillMaxWidth()
                                .padding(horizontal = 20.dp),
                            contentAlignment = Alignment.Center,
                        ) {
                            wheelSection(Modifier.fillMaxWidth())
                        }
                        optionsCard(
                            Modifier
                                .weight(3f)
                                .fillMaxWidth()
                                .padding(horizontal = 16.dp, vertical = 8.dp),
                        )
                        bottomActionsBar()
                    }
                }
                EditorSubPage.SNOOZE -> {
                    SubPageScaffold(
                        title = "Tunda & ulangi",
                        onBack = { subPage = EditorSubPage.MAIN },
                    ) {
                        SubPageSectionLabel("Jeda tunda")
                        SubPageCard {
                            RadioChoiceList(
                                options = listOf(5 to "5 menit", 10 to "10 menit", 15 to "15 menit", 30 to "30 menit"),
                                selected = snoozeMinutes,
                                onSelect = { snoozeMinutes = it },
                            )
                        }
                        SubPageSectionLabel("Ulangi jika terlewat")
                        SubPageCard {
                            RadioChoiceList(
                                options = listOf(0 to "Tidak", 1 to "1x", 2 to "2x", -1 to "Terus"),
                                selected = repeatLimit,
                                onSelect = { next ->
                                    repeatLimit = next
                                    if (next != 0) lastActiveRepeat = next
                                },
                            )
                        }
                    }
                }
                EditorSubPage.RING -> {
                    SubPageScaffold(
                        title = "Durasi dering",
                        onBack = { subPage = EditorSubPage.MAIN },
                    ) {
                        SubPageCard {
                            RadioChoiceList(
                                options = listOf(1 to "1 menit", 3 to "3 menit", 5 to "5 menit"),
                                selected = ringMinutes,
                                onSelect = { ringMinutes = it },
                            )
                        }
                    }
                }
                EditorSubPage.SOURCE -> {
                    SubPageScaffold(
                        title = "Sumber isian",
                        onBack = { subPage = EditorSubPage.MAIN },
                    ) {
                        SubPageSectionLabel("Pilih satu")
                        SubPageCard {
                            RadioChoiceList(
                                options = listOf(
                                    ScheduleSettings.ContentSource.TEMPLATE to "Template saya",
                                    ScheduleSettings.ContentSource.PREVIOUS_REPORT to "Laporan sebelumnya",
                                    ScheduleSettings.ContentSource.AUTOMATIC to "AI (eksperimental)",
                                ),
                                selected = source,
                                onSelect = { source = it },
                            )
                            if (source == ScheduleSettings.ContentSource.TEMPLATE) {
                                if (templateBlocked) {
                                    Text(
                                        "Template belum lengkap",
                                        modifier = Modifier.padding(horizontal = 20.dp, vertical = 6.dp),
                                        fontSize = 15.sp,
                                        color = MaterialTheme.colorScheme.error,
                                    )
                                }
                                if (onOpenTemplate != null) {
                                    OutlinedButton(
                                        onClick = loggedClick("ScheduleTab:editorOpenTemplate", onOpenTemplate),
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .padding(start = 20.dp, end = 20.dp, top = 4.dp, bottom = 16.dp)
                                            .testTag("editor-open-template"),
                                    ) { Text(if (templateReady) "Ubah template" else "Atur template", fontSize = 16.sp) }
                                }
                            }
                        }
                        if (source == ScheduleSettings.ContentSource.AUTOMATIC) {
                            SubPageCard {
                                Column(
                                    modifier = Modifier.padding(20.dp),
                                    verticalArrangement = Arrangement.spacedBy(10.dp),
                                ) {
                                    Text(
                                        "Menulis ulang laporan sebelumnya dengan kalimat berbeda. Berisiko",
                                        fontSize = 15.sp,
                                        lineHeight = 22.sp,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    )
                                    if (!autoReady) {
                                        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                                        Text(
                                            "Cara kerja: aplikasi membaca laporan terakhir Anda, lalu menyusun ulang kalimatnya di ponsel (offline) agar tidak persis sama",
                                            fontSize = 15.sp,
                                            lineHeight = 22.sp,
                                            color = MaterialTheme.colorScheme.onSurface,
                                        )
                                        Text(
                                            "Perlu unduh AI offline (${ModelStore.DOWNLOAD_SIZE_MB} MB) satu kali. Dapat dihapus kapan saja",
                                            fontSize = 14.sp,
                                            lineHeight = 20.sp,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        )
                                        when {
                                            modelProgress != null -> {
                                                Text(
                                                    if (modelProgress == 100) "Memeriksa AI…" else "Mengunduh AI… $modelProgress%",
                                                    fontSize = 16.sp,
                                                    color = MaterialTheme.colorScheme.primary,
                                                )
                                                if (onCancelDownload != null) {
                                                    TextButton(onClick = loggedClick("ScheduleTab:cancelEditorDownload", onCancelDownload)) {
                                                        Text("Batalkan", fontSize = 16.sp)
                                                    }
                                                }
                                            }
                                            onDownloadModel != null -> Button(
                                                onClick = loggedClick("ScheduleTab:578", onDownloadModel),
                                                modifier = Modifier.fillMaxWidth().testTag("download-model"),
                                            ) { Text(if (modelError == null) "Unduh AI isi otomatis" else "Coba lagi", fontSize = 16.sp) }
                                        }
                                        modelError?.let {
                                            Text(it, fontSize = 14.sp, color = MaterialTheme.colorScheme.error)
                                        }
                                    } else {
                                        onDeleteModel?.let {
                                            TextButton(
                                                onClick = loggedClick("ScheduleTab:editorDeleteModel", it),
                                                modifier = Modifier.testTag("editor-delete-model"),
                                            ) {
                                                Text("Hapus AI isi otomatis", fontSize = 16.sp)
                                            }
                                        }
                                        modelDeleteError?.let {
                                            Text(it, fontSize = 14.sp, color = MaterialTheme.colorScheme.error)
                                        }
                                    }
                                }
                            }
                            SubPageSectionLabel("Cadangan jika AI gagal kirim")
                            SubPageCard {
                                RadioChoiceList(
                                    options = listOf(
                                        ScheduleSettings.AiFallback.NONE to "Mati",
                                        ScheduleSettings.AiFallback.PREVIOUS_REPORT to "Laporan sebelumnya",
                                        ScheduleSettings.AiFallback.TEMPLATE to "Template",
                                    ),
                                    selected = aiFallback,
                                    onSelect = { aiFallback = it },
                                )
                            }
                        }
                    }
                }
                EditorSubPage.RETRY -> {
                    val retryEnabled = retryLimit != 0
                    SubPageScaffold(
                        title = "Coba lagi jika gagal",
                        onBack = { subPage = EditorSubPage.MAIN },
                    ) {
                        val onToggleRetry = loggedClick("ScheduleTab:retryMaster") {
                            retryLimit = if (retryEnabled) 0 else lastActiveRetry
                        }
                        Surface(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(24.dp))
                                .toggleable(
                                    value = retryEnabled,
                                    role = Role.Switch,
                                    onValueChange = { onToggleRetry() },
                                ),
                            shape = RoundedCornerShape(24.dp),
                            color = MaterialTheme.colorScheme.surfaceContainerHigh,
                            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 12.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Text(
                                    if (retryEnabled) "Aktif" else "Mati",
                                    fontSize = 17.sp,
                                    fontWeight = FontWeight.Medium,
                                    color = if (retryEnabled) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                                    modifier = Modifier.weight(1f),
                                )
                                Switch(
                                    checked = retryEnabled,
                                    onCheckedChange = null,
                                    modifier = Modifier.testTag("subpage-retry-switch"),
                                )
                            }
                        }
                        SubPageSectionLabel("Jeda coba lagi")
                        SubPageCard(enabled = retryEnabled) {
                            RadioChoiceList(
                                options = listOf(5 to "5 menit", 10 to "10 menit", 15 to "15 menit", 30 to "30 menit"),
                                selected = retryIntervalMinutes,
                                enabled = retryEnabled,
                                onSelect = { retryIntervalMinutes = it },
                            )
                        }
                        SubPageSectionLabel("Batas coba")
                        SubPageCard(enabled = retryEnabled) {
                            RadioChoiceList(
                                options = listOf(2 to "2x", 4 to "4x", -1 to "Terus"),
                                selected = if (retryEnabled) retryLimit else lastActiveRetry,
                                enabled = retryEnabled,
                                onSelect = { next ->
                                    retryLimit = next
                                    lastActiveRetry = next
                                },
                            )
                        }
                    }
                }
            }
        }
    }
    if (confirmUnsaved) {
        UnsavedChangesDialog(
            canSave = canSave,
            onSave = {
                confirmUnsaved = false
                triggerSave()
            },
            onDiscard = {
                confirmUnsaved = false
                onDismiss()
            },
            onCancel = { confirmUnsaved = false },
        )
    }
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
    BackHandler { if (dirty) confirmDiscard = true else onDismiss() }
    Surface(
        modifier = Modifier.fillMaxSize().testTag("template-editor-screen"),
        color = MaterialTheme.colorScheme.background,
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .imePadding(),
        ) {
            Box(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth()
                    .padding(start = 16.dp, end = 16.dp, top = 16.dp, bottom = 8.dp),
                contentAlignment = Alignment.TopCenter,
            ) {
                Surface(
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(24.dp),
                    color = MaterialTheme.colorScheme.surface,
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .scrollIndicator(editorScrollState)
                            .verticalScroll(editorScrollState)
                            .padding(20.dp),
                        verticalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        Text(
                            "Template laporan",
                            style = MaterialTheme.typography.titleLarge,
                            color = MaterialTheme.colorScheme.secondary,
                        )
                        Text(
                            "Teks ini menjadi isi laporan saat memakai mode Template",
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
                                "Mode Template aktif. Ganti sumber di Pengisian darurat dahulu",
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        if (current != null && !clearBlocked) {
                            TextButton(
                                onClick = loggedClick("ScheduleTab:698") { confirmClear = true },
                                colors = ButtonDefaults.textButtonColors(contentColor = MaterialTheme.colorScheme.error),
                            ) { Text("Hapus", fontSize = 16.sp) }
                        }
                    }
                }
            }

            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 20.dp, vertical = 14.dp),
                horizontalArrangement = Arrangement.spacedBy(12.dp, Alignment.CenterHorizontally),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                OutlinedButton(
                    onClick = loggedClick("ScheduleTab:700") {
                        if (dirty) confirmDiscard = true else onDismiss()
                    },
                    modifier = Modifier.weight(1f).heightIn(min = 48.dp),
                ) { Text("Batal", fontSize = 17.sp) }
                Button(
                    enabled = issues.isEmpty(),
                    onClick = loggedClick("ScheduleTab:692") { onSave(ReportTemplate(aktivitas, pelajaran, kendala)) },
                    modifier = Modifier.weight(1f).heightIn(min = 48.dp),
                ) { Text("Simpan", fontSize = 17.sp) }
            }
        }
    }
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
        UnsavedChangesDialog(
            canSave = issues.isEmpty(),
            onSave = {
                confirmDiscard = false
                onSave(ReportTemplate(aktivitas, pelajaran, kendala))
            },
            onDiscard = {
                confirmDiscard = false
                onDismiss()
            },
            onCancel = { confirmDiscard = false },
        )
    }
}

@Composable
private fun UnsavedChangesDialog(
    canSave: Boolean,
    onSave: () -> Unit,
    onDiscard: () -> Unit,
    onCancel: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = onCancel,
        title = { Text("Simpan perubahan?") },
        text = { Text("Perubahan belum disimpan") },
        confirmButton = {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                TextButton(
                    onClick = loggedClick("ScheduleTab:cancelDiscard", onCancel),
                    modifier = Modifier.testTag("unsaved-cancel"),
                ) { Text("Batal") }
                TextButton(
                    onClick = loggedClick("ScheduleTab:confirmDiscard", onDiscard),
                    colors = ButtonDefaults.textButtonColors(contentColor = MaterialTheme.colorScheme.error),
                    modifier = Modifier.testTag("unsaved-discard"),
                ) { Text("Buang") }
                Button(
                    enabled = canSave,
                    onClick = loggedClick("ScheduleTab:saveDiscard", onSave),
                    modifier = Modifier.testTag("unsaved-save"),
                ) { Text("Simpan") }
            }
        },
    )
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
    inactiveSubtitle: String? = null,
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
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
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
                AnimatedVisibility(
                    visible = !enabled && !inactiveSubtitle.isNullOrBlank(),
                    enter = expandVertically(tween(180)) + fadeIn(tween(160)),
                    exit = shrinkVertically(tween(150)) + fadeOut(tween(120)),
                ) {
                    Text(
                        inactiveSubtitle.orEmpty(),
                        modifier = Modifier.testTag("alarm-inactive-subtitle-$title"),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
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

@Composable
private fun RowScope.OptionPill(
    label: String,
    selected: Boolean,
    enabled: Boolean = true,
    role: Role = Role.Checkbox,
    fontSizeSp: Int = 14,
    onClick: () -> Unit,
) {
    val shape = RoundedCornerShape(12.dp)
    val targetContainer = when {
        !enabled -> MaterialTheme.colorScheme.surface
        selected -> MaterialTheme.colorScheme.primary
        else -> MaterialTheme.colorScheme.surface
    }
    val targetBorder = when {
        !enabled -> MaterialTheme.colorScheme.outlineVariant
        selected -> MaterialTheme.colorScheme.primary
        else -> MaterialTheme.colorScheme.outline
    }
    val targetContent = when {
        !enabled -> MaterialTheme.colorScheme.onSurface.copy(alpha = 0.38f)
        selected -> MaterialTheme.colorScheme.onPrimary
        else -> MaterialTheme.colorScheme.onSurface
    }
    val containerColor by animateColorAsState(targetContainer, tween(180), label = "pill-bg")
    val borderColor by animateColorAsState(targetBorder, tween(180), label = "pill-border")
    val contentColor by animateColorAsState(targetContent, tween(180), label = "pill-fg")
    val interactionSource = remember { MutableInteractionSource() }
    val pressed by interactionSource.collectIsPressedAsState()
    val pressScale by animateFloatAsState(
        targetValue = if (pressed) 0.92f else 1f,
        animationSpec = spring(dampingRatio = Spring.DampingRatioMediumBouncy, stiffness = Spring.StiffnessMediumLow),
        label = "pill-press-scale",
    )
    val popScale = remember { Animatable(1f) }
    var initialized by remember { mutableStateOf(false) }
    LaunchedEffect(selected) {
        if (!initialized) {
            initialized = true
            return@LaunchedEffect
        }
        if (selected) {
            popScale.animateTo(1.07f, tween(80))
            popScale.animateTo(1f, spring(dampingRatio = 0.45f, stiffness = Spring.StiffnessMedium))
        } else {
            popScale.animateTo(0.94f, tween(70))
            popScale.animateTo(1f, spring(dampingRatio = 0.6f, stiffness = Spring.StiffnessMedium))
        }
    }
    Surface(
        modifier = Modifier
            .weight(1f)
            .heightIn(min = 38.dp)
            .graphicsLayer {
                val s = pressScale * popScale.value
                scaleX = s
                scaleY = s
            }
            .clip(shape)
            .toggleable(
                value = selected,
                enabled = enabled,
                role = role,
                interactionSource = interactionSource,
                indication = LocalIndication.current,
                onValueChange = { onClick() },
            ),
        shape = shape,
        color = containerColor,
        contentColor = contentColor,
        border = BorderStroke(1.dp, borderColor),
    ) {
        Box(
            modifier = Modifier.padding(horizontal = 4.dp, vertical = 6.dp),
            contentAlignment = Alignment.Center,
        ) {
            Text(
                label,
                fontSize = fontSizeSp.sp,
                lineHeight = (fontSizeSp + 4).sp,
                fontWeight = FontWeight.SemiBold,
                textAlign = TextAlign.Center,
                maxLines = 2,
            )
        }
    }
}

@Composable
private fun EditorSummaryRow(
    title: String,
    subtitle: String,
    subtitleColor: androidx.compose.ui.graphics.Color,
    rowTestTag: String? = null,
    showDivider: Boolean = true,
    switchChecked: Boolean? = null,
    switchTestTag: String? = null,
    onSwitchChange: ((Boolean) -> Unit)? = null,
    onClick: () -> Unit,
) {
    val clickModifier = if (rowTestTag != null) Modifier.testTag(rowTestTag) else Modifier
    Column(modifier = Modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = 52.dp)
                .padding(vertical = 2.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(
                modifier = Modifier
                    .weight(1f)
                    .then(clickModifier)
                    .clickable(onClick = loggedClick("ScheduleTab:summaryRow", onClick))
                    .padding(vertical = 4.dp),
                verticalArrangement = Arrangement.spacedBy(2.dp),
            ) {
                Text(
                    title,
                    fontSize = 16.sp,
                    fontWeight = FontWeight.Medium,
                    color = MaterialTheme.colorScheme.onSurface,
                )
                Text(
                    subtitle,
                    fontSize = 13.sp,
                    lineHeight = 18.sp,
                    color = subtitleColor,
                    maxLines = 2,
                )
            }
            if (switchChecked != null && onSwitchChange != null) {
                Box(
                    modifier = Modifier
                        .padding(horizontal = 10.dp)
                        .width(1.dp)
                        .height(26.dp)
                        .background(MaterialTheme.colorScheme.outlineVariant),
                )
                Switch(
                    checked = switchChecked,
                    onCheckedChange = onSwitchChange,
                    modifier = if (switchTestTag != null) Modifier.testTag(switchTestTag) else Modifier,
                )
            } else {
                Icon(
                    Icons.AutoMirrored.Filled.KeyboardArrowRight,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.clickable(onClick = loggedClick("ScheduleTab:summaryChevron", onClick)),
                )
            }
        }
        if (showDivider) {
            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
        }
    }
}

@Composable
private fun SubPageScaffold(
    title: String,
    onBack: () -> Unit,
    content: @Composable ColumnScope.() -> Unit,
) {
    val scroll = rememberScrollState()
    Column(modifier = Modifier.fillMaxSize()) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(start = 8.dp, end = 20.dp, top = 20.dp, bottom = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            IconButton(
                onClick = loggedClick("ScheduleTab:subpageBack", onBack),
                modifier = Modifier.testTag("subpage-back"),
            ) {
                Icon(
                    Icons.AutoMirrored.Filled.KeyboardArrowLeft,
                    contentDescription = "Kembali",
                    tint = MaterialTheme.colorScheme.onSurface,
                )
            }
            Text(
                title,
                style = MaterialTheme.typography.titleLarge,
                color = MaterialTheme.colorScheme.onSurface,
            )
        }
        Column(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
                .scrollIndicator(scroll)
                .verticalScroll(scroll)
                .padding(horizontal = 16.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
            content = content,
        )
    }
}

@Composable
private fun SubPageSectionLabel(text: String) {
    Text(
        text,
        modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp),
        fontSize = 14.sp,
        fontWeight = FontWeight.Medium,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
}

@Composable
private fun SubPageCard(
    enabled: Boolean = true,
    content: @Composable ColumnScope.() -> Unit,
) {
    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .alpha(if (enabled) 1f else 0.42f),
        shape = RoundedCornerShape(24.dp),
        color = MaterialTheme.colorScheme.surface,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
    ) {
        Column(modifier = Modifier.fillMaxWidth(), content = content)
    }
}

@Composable
private fun <T> RadioChoiceList(
    options: List<Pair<T, String>>,
    selected: T,
    enabled: Boolean = true,
    onSelect: (T) -> Unit,
) {
    options.forEachIndexed { index, (value, label) ->
        val onChoiceClick = loggedClick("ScheduleTab:radioChoice") { onSelect(value) }
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = 52.dp)
                .toggleable(
                    value = value == selected,
                    enabled = enabled,
                    role = Role.RadioButton,
                    onValueChange = { onChoiceClick() },
                )
                .padding(horizontal = 16.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            RadioButton(
                selected = value == selected,
                onClick = null,
                enabled = enabled,
            )
            Text(
                label,
                modifier = Modifier.padding(start = 12.dp).weight(1f),
                fontSize = 16.sp,
                lineHeight = 22.sp,
                color = MaterialTheme.colorScheme.onSurface,
            )
        }
        if (index < options.lastIndex) {
            HorizontalDivider(
                modifier = Modifier.padding(horizontal = 16.dp),
                color = MaterialTheme.colorScheme.outlineVariant,
            )
        }
    }
}

/**
 * Tombol hari lebar tetap 4+3: terisi penuh saat aktif, bingkai kosong saat tidak.
 */
@Composable
private fun DayChipsRow(
    selected: Set<DayOfWeek>,
    allowed: Set<DayOfWeek>?,
    onToggle: (DayOfWeek) -> Unit,
) {
    Column(
        modifier = Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        DayOfWeek.entries.chunked(4).forEach { rowDays ->
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                rowDays.forEach { day ->
                    val on = day in selected
                    val dayEnabled = allowed == null || day in allowed
                    val checked = on && dayEnabled
                    val onDayToggle = loggedClick("ScheduleTab:813") { onToggle(day) }
                    OptionPill(
                        label = DAY_SHORT[day] ?: "",
                        selected = checked,
                        enabled = dayEnabled,
                        role = Role.Checkbox,
                        fontSizeSp = 14,
                        onClick = onDayToggle,
                    )
                }
                repeat(4 - rowDays.size) {
                    Spacer(Modifier.weight(1f))
                }
            }
        }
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
