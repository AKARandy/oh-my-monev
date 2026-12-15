package id.ohmymonev.android

import android.app.Application
import android.content.Context
import android.content.ContextWrapper
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.ui.unit.sp
import id.ohmymonev.android.ui.scrollIndicator
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.ui.unit.dp
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.isRoot
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onLast
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.unit.Density
import androidx.test.core.app.ApplicationProvider
import com.github.takahirom.roborazzi.captureRoboImage
import id.ohmymonev.android.schedule.TimeSettingsStore
import id.ohmymonev.android.ui.AlarmEditor
import id.ohmymonev.android.ui.AppRoot
import id.ohmymonev.android.ui.OhMyMonevTheme
import id.ohmymonev.android.ui.ScheduleTab
import id.ohmymonev.android.ui.SessionStatusCard
import id.ohmymonev.android.ui.PratinjauCard
import id.ohmymonev.android.data.SessionSnapshot
import id.ohmymonev.android.data.SessionRecord
import id.ohmymonev.core.generator.GenerationOutcome
import id.ohmymonev.core.model.GenerationTier
import id.ohmymonev.core.model.ReportDraft
import id.ohmymonev.core.schedule.ScheduleSettings
import java.io.File
import java.time.DayOfWeek
import java.time.LocalTime
import java.util.UUID
import kotlinx.coroutines.runBlocking
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** Render-only fixtures: no taps, typing, or scrolling. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], application = Application::class, qualifiers = "w411dp-h891dp-xhdpi")
class UiRenderTest {
    @get:Rule val compose = createComposeRule()

    private fun screenshotPath(name: String): String {
        val root = requireNotNull(File(requireNotNull(System.getProperty("user.dir"))).parentFile)
        return File(root, "app/build/screenshots/$name.png").apply { parentFile?.mkdirs() }.absolutePath
    }

    private fun capture(name: String, readyText: String, fontScale: Float = 1f, captureCards: Boolean = false, captureTag: String? = null, masterEnabled: Boolean = true, source: ScheduleSettings.ContentSource = ScheduleSettings.ContentSource.TEMPLATE, darkTheme: Boolean = false, content: @Composable () -> Unit) {
        RuntimeEnvironment.setFontScale(fontScale)
        val context = ApplicationProvider.getApplicationContext<Context>()
        id.ohmymonev.android.schedule.WorkDaysStore(context).save(org.json.JSONObject().put("id", "fixture")
            .put("off_days", org.json.JSONArray().put("SUNDAY")))
        runBlocking {
            TimeSettingsStore(context).save(ScheduleSettings(
                masterEnabled = masterEnabled,
                reminderDays = setOf(DayOfWeek.MONDAY, DayOfWeek.WEDNESDAY, DayOfWeek.FRIDAY),
                escalationDays = setOf(DayOfWeek.SATURDAY, DayOfWeek.SUNDAY),
                escalationSource = source,
            ))
        }
        compose.setContent {
            val density = LocalDensity.current
            CompositionLocalProvider(LocalDensity provides Density(density.density, fontScale)) {
                OhMyMonevTheme(darkTheme = darkTheme) {
                    Surface(modifier = Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
                        Box(Modifier.fillMaxSize()) {
                            if (captureTag == null) content()
                            else Box(Modifier.fillMaxWidth().padding(20.dp)) { content() }
                        }
                    }
                }
            }
        }
        compose.waitUntil(8_000) {
            compose.onAllNodesWithText(readyText, substring = true).fetchSemanticsNodes().isNotEmpty()
        }
        compose.waitForIdle()
        if (captureTag == "automatic-preview") {
            for (label in listOf("Rincian", "Tutup rincian", "Tutup laporan", "Lihat laporan")) {
                compose.onAllNodesWithText(label).assertCountEquals(0)
            }
        }
        if (name == "locked-schedule") {
            for (title in listOf("Alarm absen", "Pengisian darurat")) {
                compose.onNodeWithTag("alarm-toggle-$title").assertIsNotEnabled()
                compose.onNodeWithTag("alarm-edit-$title").assertIsNotEnabled()
            }
        }
        if (captureTag == "download-logs") compose.onNodeWithTag(captureTag).performScrollTo()
        val outputPath = screenshotPath(name)
        if (captureTag == null) compose.onAllNodes(isRoot()).onLast().captureRoboImage(outputPath)
        else compose.onNodeWithTag(captureTag).captureRoboImage(outputPath)
        if (captureCards) {
            listOf("Alarm absen", "Pengisian darurat").forEachIndexed { index, title ->
                compose.onNodeWithTag("alarm-card-$title")
                    .captureRoboImage(screenshotPath("forge-card-${index + 1}${if (masterEnabled) "" else "-disabled"}${if (fontScale > 1f) "-large-text" else ""}"))
            }
        }
    }

    private fun signedOutHome(name: String, fontScale: Float = 1f) {
        id.ohmymonev.android.data.SessionTokenStore(ApplicationProvider.getApplicationContext()).clear(signedOut = true)
        capture(name, "Login untuk", fontScale) { AppRoot() }
    }

    @Test fun home() = signedOutHome("forge-home")
    @Test @Config(qualifiers = "w411dp-h2400dp-xhdpi")
    fun schedule() = capture("forge-schedule", "Alarm absen") { ScheduleTab() }
    @Test @Config(qualifiers = "w411dp-h2400dp-xhdpi")
    fun scheduleExplained() = capture("forge-schedule-explained", "Alarm absen", captureCards = true) { ScheduleTab() }
    @Test @Config(qualifiers = "w360dp-h800dp-xhdpi")
    fun scheduleLargeText() = capture("forge-schedule-large-text", "Alarm absen", 1.3f) { ScheduleTab() }
    @Test fun timeEditor() = capture("forge-time-editor", "Hari untuk fitur ini") {
        AlarmEditor(
            title = "Pengingat", initialTime = LocalTime.of(20, 0), initialEnabled = true,
            initialDays = setOf(DayOfWeek.MONDAY, DayOfWeek.WEDNESDAY, DayOfWeek.FRIDAY),
            onOpenSoundSettings = {},
            onDismiss = {}, onSave = { _, _, _, _ -> },
        )
    }
    @Test @Config(qualifiers = "w360dp-h800dp-xhdpi")
    fun timeEditorLargeText() = capture("forge-time-editor-large-text", "Hari untuk fitur ini", 1.3f) {
        AlarmEditor(
            title = "Pengingat", initialTime = LocalTime.of(20, 0), initialEnabled = true,
            initialDays = setOf(DayOfWeek.MONDAY, DayOfWeek.WEDNESDAY, DayOfWeek.FRIDAY),
            onOpenSoundSettings = {},
            onDismiss = {}, onSave = { _, _, _, _ -> },
        )
    }
    @Test @Config(qualifiers = "w360dp-h800dp-xhdpi")
    fun homeLargeText() = signedOutHome("forge-home-large-text", 1.3f)
    @Test fun emergencyEditorTemplate() {
        compose.setContent {
            OhMyMonevTheme {
                Surface(color = MaterialTheme.colorScheme.background) {
                    AlarmEditor(
                        title = "Pengisian darurat", initialTime = LocalTime.of(22, 30), initialEnabled = false,
                        initialDays = setOf(DayOfWeek.SATURDAY, DayOfWeek.SUNDAY),
                        initialSource = ScheduleSettings.ContentSource.PREVIOUS_REPORT, templateReady = false,
                        onOpenTemplate = {},
                        onDismiss = {}, onSave = { _, _, _, _ -> },
                    )
                }
            }
        }
        compose.waitForIdle()
        compose.onNodeWithTag("editor-row-source").performClick()
        compose.waitForIdle()
        compose.onNodeWithText("Template saya").performClick()
        compose.waitForIdle()
        compose.onNodeWithTag("editor-open-template").assertExists()
        compose.onAllNodes(isRoot()).onLast().captureRoboImage(screenshotPath("forge-emergency-editor"))
    }
    @Test fun emergencyEditorAutomatic() = capture("forge-emergency-editor-automatic", "Hari untuk fitur ini") {
        AlarmEditor(
            title = "Pengisian darurat", initialTime = LocalTime.of(22, 30), initialEnabled = true,
            initialDays = setOf(DayOfWeek.SATURDAY, DayOfWeek.SUNDAY),
            initialSource = ScheduleSettings.ContentSource.AUTOMATIC,
            onDismiss = {}, onSave = { _, _, _, _ -> },
        )
    }
    @Test @Config(qualifiers = "w411dp-h2400dp-xhdpi")
    fun emergencyEditorDownloadModel() {
        compose.setContent {
            OhMyMonevTheme {
                Surface(color = MaterialTheme.colorScheme.background) {
                    AlarmEditor(
                        title = "Pengisian darurat", initialTime = LocalTime.of(22, 30), initialEnabled = true,
                        initialDays = setOf(DayOfWeek.SATURDAY, DayOfWeek.SUNDAY),
                        initialSource = ScheduleSettings.ContentSource.AUTOMATIC, autoReady = false,
                        onDownloadModel = {},
                        onDismiss = {}, onSave = { _, _, _, _ -> },
                    )
                }
            }
        }
        compose.waitForIdle()
        compose.onNodeWithTag("editor-row-source").performClick()
        compose.waitUntil(5_000) {
            compose.onAllNodesWithText("Unduh AI isi otomatis", substring = true).fetchSemanticsNodes().isNotEmpty()
        }
        compose.waitForIdle()
        compose.onAllNodes(isRoot()).onLast().captureRoboImage(screenshotPath("forge-emergency-editor-download"))
    }
    @Test fun templateDialog() = capture("forge-template-dialog", "Teks ini menjadi isi laporan") {
        id.ohmymonev.android.ui.TemplateEditor(
            current = null, clearBlocked = false,
            onDismiss = {}, onSave = {}, onClear = {},
        )
    }

    @Test fun sessionRememberedDuringNetworkFailure() = capture("forge-session-remembered", "Status terakhir: aktif", captureTag = "session-status") {
        SessionStatusCard(SessionSnapshot(SessionRecord(true, "2026-11-07T10:00:00+07:00"), hasToken = true,
            issue = "Aplikasi belum dapat menghubungi situs. Status login terakhir tidak berubah."), false, {})
    }

    @Test fun sessionActuallyExpired() = capture("forge-session-expired", "Login diperlukan", captureTag = "session-status") {
        SessionStatusCard(SessionSnapshot(SessionRecord(false, "2026-11-07T10:00:00+07:00"), issue = "Sesi berakhir. Login kembali."), false, {})
    }

    private fun preview(issues: List<String> = emptyList()): id.ohmymonev.android.engine.PreparedReport {
        val original = id.ohmymonev.android.engine.SourceReport("participant", "2026-11-06", "PRESENT", "SUBMITTED",
            "- Memeriksa kelengkapan data penerbangan untuk laporan mingguan.\n- Menguji hasil pemeriksaan dengan dokumen pendukung.\n- Menyusun catatan hasil pemeriksaan untuk tim.",
            "Memahami urutan pemeriksaan kelengkapan data dan cara mencatat hasil pemeriksaan agar setiap perubahan dapat ditelusuri kembali.",
            "Sebagian data masih memerlukan pemeriksaan lanjutan karena rincian sumber belum lengkap dan perlu dibandingkan dengan dokumen pendukung.")
        val source = if (issues.isEmpty()) original else original.copy(aktivitas = original.aktivitas.replace("Memeriksa", "Membikin"))
        val generated = id.ohmymonev.core.generator.ContinuationRuleEngine().bullets(source.aktivitas)?.joinToString("\n") { "- $it" }
        return id.ohmymonev.android.engine.PreparedReport("2026-11-08", "participant", source.date, "Hadir · ${source.label()}",
            if (issues.isEmpty()) id.ohmymonev.android.data.StoredDraft("2026-11-08", requireNotNull(generated), source.pelajaran, source.kendala) else null,
            issues, sourceReport = source, sourceReadComplete = true)
    }

    @Test @Config(qualifiers = "w411dp-h1800dp-xhdpi")
    fun automaticPreviewReady() = capture("forge-preview-ready", "Preview pengisian darurat", captureTag = "automatic-preview") {
        PratinjauCard(preview(), false, {})
    }
    @Test @Config(qualifiers = "w411dp-h1800dp-xhdpi")
    fun aiOptionalPreviewCardProof() {
        capture("forge-preview-ai-optional", "Coba cek hasil AI", captureTag = "automatic-preview") {
            PratinjauCard(
                prepared = id.ohmymonev.android.engine.PreparedReport(
                    date = "2026-11-08",
                    participantId = "participant",
                    sourceDate = "2026-11-08",
                    source = "Pratinjau otomatis belum dibuat hari ini.",
                    draft = null,
                    issues = listOf("Pratinjau otomatis belum dibuat hari ini. Tekan Perbarui."),
                    sourceReadComplete = false,
                ),
                loading = false,
                onRefresh = {},
                isAutomatic = true,
            )
        }
        compose.onNodeWithText("Opsional, cuma buat lihat kira-kira hasil AI nanti").assertExists()
        compose.onNodeWithText("Coba cek hasil AI").assertExists()
    }
    @Test @Config(qualifiers = "w411dp-h1800dp-xhdpi")
    fun sourceSurvivesFailedGeneration() = capture("forge-preview-needs-edit", "Lihat isi", captureTag = "automatic-preview") {
        PratinjauCard(preview(listOf("Butir 1: Membikin ringkasan data.")), false, {})
    }
    @Test fun missingSource() = capture("forge-preview-empty", "Belum ada laporan Hadir", captureTag = "automatic-preview") {
        PratinjauCard(id.ohmymonev.android.engine.PreparedReport("2026-11-08", "participant", "", "", null,
            listOf("Belum ada laporan Hadir yang dapat digunakan"), sourceReadComplete = true), false, {})
    }
    @Test fun templateMissingReasonIsVisible() = capture("forge-preview-template-missing", "Templat belum dibuat", captureTag = "automatic-preview") {
        PratinjauCard(id.ohmymonev.android.engine.PreparedReport("2026-11-08", "participant", "", "", null,
            listOf("Templat belum dibuat. Buka tab Jadwal, kartu Templat laporan."), sourceReadComplete = true), false, {})
    }
    @Test fun unavailableSource() = capture("forge-preview-unavailable", "Situs belum dapat dihubungi", captureTag = "automatic-preview") {
        PratinjauCard(id.ohmymonev.android.engine.PreparedReport("2026-11-08", "participant", "", "", null,
            listOf("Situs belum dapat dihubungi. Coba Perbarui kembali."), sourceUnavailable = true), false, {})
    }
    @Test @Config(qualifiers = "w360dp-h2200dp-xhdpi")
    fun previewLargeText() = capture("forge-preview-large-text", "Preview pengisian darurat", 1.3f, captureTag = "automatic-preview") {
        PratinjauCard(preview(), false, {}, holiday = true)
    }
    @Test @Config(qualifiers = "w411dp-h1800dp-xhdpi")
    fun fullSourceDetails() = capture("forge-preview-source-full", "Laporan sumber", captureTag = "report-details") {
        id.ohmymonev.android.ui.ReportDetails(requireNotNull(preview().sourceReport).report(), "Laporan sumber")
    }

    @Test @Config(qualifiers = "w411dp-h2400dp-xhdpi")
    fun scheduleAutomaticDescriptions() = capture(
        "forge-schedule-automatic",
        "Alarm absen",
        source = ScheduleSettings.ContentSource.AUTOMATIC,
    ) { ScheduleTab() }

    @Test @Config(qualifiers = "w411dp-h2400dp-xhdpi")
    fun scheduleDisabled() = capture("forge-schedule-disabled", "Alarm absen", captureCards = true, masterEnabled = false) { ScheduleTab() }

    @Test @Config(qualifiers = "w360dp-h3200dp-xhdpi")
    fun scheduleDisabledLargeText() = capture("forge-schedule-disabled-large-text", "Alarm absen", 1.3f, captureCards = true, masterEnabled = false) { ScheduleTab() }

    @Test fun configuredSchedule() = capture("forge-schedule-status", "Jadwal berikutnya", captureTag = "schedule-status") {
        id.ohmymonev.android.ui.ScheduleStatus(
            id.ohmymonev.android.schedule.AlarmScheduler.ArmedState(true, "2026-11-07T15:30:00Z", "Pengisian darurat"), {})
    }
    @Test fun disabledScheduleStatus() = capture("forge-schedule-status-disabled", "Semua fitur nonaktif", captureTag = "schedule-status") {
        id.ohmymonev.android.ui.ScheduleStatus(
            id.ohmymonev.android.schedule.AlarmScheduler.ArmedState(false, null, "Semua fitur nonaktif"), {})
    }
    @Test @Config(qualifiers = "w411dp-h1800dp-xhdpi")
    fun holidayPreview() = capture("forge-preview-holiday", "Hari libur", captureTag = "automatic-preview") {
        PratinjauCard(preview(), false, {}, holiday = true)
    }
    @Test @Config(qualifiers = "w360dp-h3200dp-xhdpi")
    fun scheduleLargeTextExplained() = capture("forge-schedule-explained-large-text", "Alarm absen", 1.3f, captureCards = true) { ScheduleTab() }


    @androidx.compose.runtime.Composable
    private fun ScrollFixture(initial: Int) {
        val scroll = rememberScrollState(initial)
        Column(Modifier.fillMaxWidth().height(440.dp).scrollIndicator(scroll).verticalScroll(scroll).padding(20.dp)) {
            repeat(25) { Text("Baris laporan ${it + 1}", fontSize = 20.sp, modifier = Modifier.padding(bottom = 20.dp)) }
        }
    }
    @Test fun scrollbarTop() = capture("forge-scrollbar-top", "Baris laporan") { ScrollFixture(0) }
    @Test fun scrollbarMiddle() = capture("forge-scrollbar-middle", "Baris laporan") { ScrollFixture(600) }
    @Test fun scrollbarBottom() = capture("forge-scrollbar-bottom", "Baris laporan") { ScrollFixture(100000) }

    @Test @Config(qualifiers = "w411dp-h1800dp-xhdpi")
    fun paragraphSourceIsVisibleOnceWithoutOpeningAnything() {
        val paragraph = "Mengikuti apel akhir minggu. Menjadwalkan pengolahan otomatis pada Windows agar pemeriksaan bulanan berjalan sesuai jadwal. Memperbarui panduan operasi agar sesuai kondisi terbaru."
        val original = preview(listOf("Butir 1: $paragraph"))
        capture("forge-preview-paragraph", "Preview laporan", captureTag = "preview-page") {
            id.ohmymonev.android.ui.PreviewPage(original.copy(sourceReport = original.sourceReport!!.copy(aktivitas = paragraph)), {})
        }
        compose.onAllNodesWithText(paragraph).assertCountEquals(1)
        compose.onAllNodesWithText("Butir 1: $paragraph").assertCountEquals(0)
        org.junit.Assert.assertEquals("Butir 1 belum dapat diolah otomatis", id.ohmymonev.android.ui.previewIssueSummary(listOf("Periksa aktivitas berikut:\nButir 1: $paragraph")))
    }

    @Test fun separateTimeTyping() = capture("forge-time-typing", ":") {
        id.ohmymonev.android.ui.TimeWheels("05", "00", {}, {})
    }

    @Test @Config(qualifiers = "w411dp-h1000dp-xhdpi")
    fun wheelBoundaryAtLargeSystemText() = capture("forge-wheel-boundary", "Hari untuk fitur ini", 2f) {
        Column(Modifier.fillMaxWidth().padding(20.dp)) {
            id.ohmymonev.android.ui.TimeWheels("16", "00", {}, {})
            Text("Hari untuk fitur ini", fontSize = 20.sp, modifier = Modifier.padding(top = 20.dp))
        }
    }

    @Test
    fun templateChecksDeliveryRulesAfterDateReplacement() {
        val detail = "Saya memeriksa urutan pemrosesan data dan mencatat hasil pemeriksaan untuk tim yang memelihara aplikasi."
        val activities = "- Memeriksa data peserta pada {tanggal} sebelum memperbarui daftar.\n" +
            "- Menulis hasil pemeriksaan untuk tim yang menangani daftar.\n" +
            "- Memperbaiki data peserta yang belum sesuai dengan catatan."
        val issues = id.ohmymonev.android.ui.templateIssues(activities, detail, detail)
        org.junit.Assert.assertTrue("Unexpected issues: $issues", issues.isEmpty())
        org.junit.Assert.assertTrue(
            id.ohmymonev.android.ui.templateIssues(detail, detail, detail).isEmpty(),
        )
        org.junit.Assert.assertFalse(
            id.ohmymonev.android.ui.templateIssues(activities, "Terlalu pendek", detail).isEmpty(),
        )
    }

    @Test fun expandedLogProvenanceProof() {
        val base = ApplicationProvider.getApplicationContext<Context>()
        val directory = File(base.cacheDir, "provenance-log-${UUID.randomUUID()}").apply { mkdirs() }
        val fixtureContext = object : ContextWrapper(base) {
            override fun getFilesDir() = directory
        }
        id.ohmymonev.android.data.AppStore(fixtureContext).appendRecord(
            id.ohmymonev.core.enginecore.RunRecord(
                date = "2026-11-12",
                attemptedAtISO = "2026-11-12T21:00:00+07:00",
                outcome = id.ohmymonev.core.enginecore.EngineOutcome.SUBMITTED,
                attempt = 1,
                trigger = "EMERGENCY",
                contentSource = "TEMPLATE",
                sourceDate = "2026-11-12",
                reusedPreview = true,
                locationSource = "IP",
                fallbackReason = "disabled",
                lastStage = "submit",
                verification = "CONFIRMED",
            ),
        )
        capture("expanded-log-provenance", "Catatan") {
            CompositionLocalProvider(LocalContext provides fixtureContext) {
                id.ohmymonev.android.ui.LogTab()
            }
        }
        compose.onNodeWithText("Lihat rincian").performClick()
        compose.onNodeWithText("Tanggal sumber").assertExists()
        compose.onNodeWithText("Alasan IP").assertExists()
        compose.onNodeWithText("Terkonfirmasi").assertExists()
        compose.waitForIdle()
        compose.onAllNodes(isRoot()).onLast().captureRoboImage(screenshotPath("expanded-log-provenance"))
    }

    @Test fun manualResultProof() = capture("report-status-colors", "Sudah terkirim") {
        Column(Modifier.padding(20.dp)) {
            for (status in id.ohmymonev.android.ui.ReportStatusLabel.entries) {
                id.ohmymonev.android.ui.ReportStatus(status, true, {})
            }
        }
    }


    @Test fun indoT5DownloadProof() = capture("indot5-download-confirmation", "Unduh AI isi otomatis?") {
        id.ohmymonev.android.ui.ModelActionDialog(false, {}, {})
    }

    @Test fun indoT5DeleteProof() = capture("indot5-delete-confirmation", "Hapus AI isi otomatis?") {
        id.ohmymonev.android.ui.ModelActionDialog(true, {}, {})
    }

    @Test fun lockedScheduleProof() = capture("locked-schedule", "Login ke Monev dulu") {
        ScheduleTab()
    }


    @Test fun emergencyEnabledControlsProof() {
        id.ohmymonev.android.schedule.readySession(ApplicationProvider.getApplicationContext<Context>())
        capture("diagnostic-emergency-controls", "Pengisian darurat") { ScheduleTab() }
        compose.onNodeWithTag("alarm-toggle-Pengisian darurat").assertIsEnabled()
        compose.onNodeWithTag("alarm-edit-Pengisian darurat").assertIsEnabled()
    }


    @Test fun downloadLogsProof() = capture("download-logs-button", "Download logs", captureTag = "download-logs") {
        id.ohmymonev.android.ui.HomeTab()
    }

    @Test @Config(qualifiers = "w411dp-h1800dp-xhdpi")
    fun templatePreviewIsVisible() {
        val draftText = "Menyiapkan dan memeriksa kelengkapan dokumen kegiatan harian peserta secara terstruktur."
        val prepared = id.ohmymonev.android.engine.PreparedReport(
            date = "2026-11-08",
            participantId = "participant",
            sourceDate = "",
            source = "Templat Anda",
            draft = id.ohmymonev.android.data.StoredDraft("2026-11-08", draftText, draftText, draftText, "participant"),
            issues = emptyList(),
            templateKey = "TEMPLATE:1",
            sourceReadComplete = true,
        )
        capture("forge-preview-template", "Pakai template yang tersimpan", captureTag = "automatic-preview") {
            PratinjauCard(prepared, false, {})
        }
        compose.onNodeWithText("Lihat isi").assertExists()
    }

    @Test @Config(qualifiers = "w411dp-h1400dp-xhdpi")
    fun emergencyCardDeleteFileProof() {
        val app = ApplicationProvider.getApplicationContext<Context>()
        id.ohmymonev.android.schedule.readySession(app)
        val modelDir = File(app.filesDir, "model").apply { mkdirs() }
        try {
            for (name in id.ohmymonev.android.data.ModelStore.REQUIRED_FILES) {
                val content = if (name == "META.json") """{"version":"${id.ohmymonev.android.data.ModelStore.VERSION}"}""" else "ok"
                File(modelDir, name).writeText(content)
            }
            compose.setContent {
                OhMyMonevTheme {
                    Surface(color = MaterialTheme.colorScheme.background) { ScheduleTab() }
                }
            }
            compose.waitUntil(5_000) {
                compose.onAllNodesWithText("Pengisian darurat").fetchSemanticsNodes().isNotEmpty()
            }
            compose.waitForIdle()
            org.junit.Assert.assertTrue(
                compose.onAllNodesWithText("Hapus AI isi otomatis").fetchSemanticsNodes().isEmpty(),
            )
            org.junit.Assert.assertTrue(
                compose.onAllNodesWithTag("template-card").fetchSemanticsNodes().isEmpty(),
            )
        } finally {
            modelDir.deleteRecursively()
        }
    }

    @Test fun emergencyEditorDeleteModelProof() {
        compose.setContent {
            OhMyMonevTheme {
                Surface(color = MaterialTheme.colorScheme.background) {
                    AlarmEditor(
                        title = "Pengisian darurat",
                        initialTime = LocalTime.of(22, 30),
                        initialEnabled = true,
                        initialDays = setOf(DayOfWeek.MONDAY, DayOfWeek.TUESDAY),
                        initialSource = ScheduleSettings.ContentSource.AUTOMATIC,
                        autoReady = true,
                        onDeleteModel = {},
                        onDismiss = {},
                        onSave = { _, _, _, _ -> },
                    )
                }
            }
        }
        compose.waitForIdle()
        compose.onNodeWithTag("editor-row-source").performClick()
        compose.waitUntil(5_000) {
            compose.onAllNodesWithTag("editor-delete-model").fetchSemanticsNodes().isNotEmpty()
        }
        compose.onNodeWithTag("editor-delete-model").performScrollTo()
        compose.waitForIdle()
        compose.onNodeWithTag("editor-delete-model").assertExists()
        compose.onAllNodes(isRoot()).onLast().captureRoboImage(screenshotPath("schedule-delete-in-editor"))
    }

    @Test @Config(qualifiers = "w411dp-h1400dp-xhdpi")
    fun scheduleGuideExpandedProof() {
        val app = ApplicationProvider.getApplicationContext<Context>()
        id.ohmymonev.android.schedule.readySession(app)
        compose.setContent {
            OhMyMonevTheme {
                Surface(color = MaterialTheme.colorScheme.background) { ScheduleTab() }
            }
        }
        compose.waitUntil(5_000) {
            compose.onAllNodesWithText("Cara kerja").fetchSemanticsNodes().isNotEmpty()
        }
        compose.waitForIdle()
        compose.onNodeWithTag("schedule-guide-toggle").performScrollTo().performClick()
        compose.waitUntil(5_000) {
            compose.onAllNodesWithText("Tutup cara kerja").fetchSemanticsNodes().isNotEmpty()
        }
        compose.waitForIdle()
        compose.onNodeWithTag("schedule-guide-card").assertExists()
        compose.onAllNodes(isRoot()).onLast().captureRoboImage(screenshotPath("forge-schedule-guide-expanded"))
    }

    @Test fun updateBannerAvailableProof() {
        val release = id.ohmymonev.core.update.UpdateRelease(
            tag = "v1.2.0",
            versionName = "1.2.0",
            notes = "Pembaruan langsung di dalam aplikasi tanpa membuka GitHub.",
            apkUrl = "https://github.com/AKARandy/oh-my-monev/releases/download/v1.2.0/oh-my-monev-v1.2.0.apk",
            apkName = "oh-my-monev-v1.2.0.apk",
            apkSizeBytes = 26_500_000L,
            expectedSha256 = "a".repeat(64),
            sha256Url = null,
        )
        capture("update-banner-available", "Pembaruan tersedia", captureTag = "update-banner") {
            id.ohmymonev.android.ui.UpdateBannerCard(
                phase = id.ohmymonev.android.data.AppUpdatePhase.Available(release),
                onDownload = {}, onCancel = {}, onInstall = {}, onDismiss = {}, onClearError = {},
            )
        }
    }

    @Test fun updateBannerDownloadingProof() {
        val release = id.ohmymonev.core.update.UpdateRelease(
            tag = "v1.2.0",
            versionName = "1.2.0",
            notes = "",
            apkUrl = "https://github.com/AKARandy/oh-my-monev/releases/download/v1.2.0/oh-my-monev-v1.2.0.apk",
            apkName = "oh-my-monev-v1.2.0.apk",
            apkSizeBytes = 26_500_000L,
            expectedSha256 = "a".repeat(64),
            sha256Url = null,
        )
        capture("update-banner-downloading", "Mengunduh pembaruan", captureTag = "update-banner") {
            id.ohmymonev.android.ui.UpdateBannerCard(
                phase = id.ohmymonev.android.data.AppUpdatePhase.Downloading(release, 62),
                onDownload = {}, onCancel = {}, onInstall = {}, onDismiss = {}, onClearError = {},
            )
        }
    }

    @Test fun updateChangelogDialogProof() {
        val changelog = id.ohmymonev.android.data.PendingChangelog(
            versionName = "1.2.0",
            notes = """
                Added:
                - Menambahkan X
                - Menambahkan Y
                - Modifikasi Z

                Removed:
                - Menghilangkan A
            """.trimIndent(),
        )
        capture("update-changelog-dialog", "Update v1.2.0") {
            id.ohmymonev.android.ui.UpdateChangelogDialog(changelog = changelog, onDismiss = {})
        }
        compose.onNodeWithText("Added:").assertExists()
        compose.onNodeWithText("Removed:").assertExists()
        compose.onNodeWithText("- Menghilangkan A").assertExists()
    }

    @Test fun updateBannerReadyProof() {
        val release = id.ohmymonev.core.update.UpdateRelease(
            tag = "v1.2.0",
            versionName = "1.2.0",
            notes = "",
            apkUrl = "https://github.com/AKARandy/oh-my-monev/releases/download/v1.2.0/oh-my-monev-v1.2.0.apk",
            apkName = "oh-my-monev-v1.2.0.apk",
            apkSizeBytes = 26_500_000L,
            expectedSha256 = "a".repeat(64),
            sha256Url = null,
        )
        capture("update-banner-ready", "Pasang sekarang", captureTag = "update-banner") {
            id.ohmymonev.android.ui.UpdateBannerCard(
                phase = id.ohmymonev.android.data.AppUpdatePhase.ReadyToInstall(release, File("update.apk"), needsPermissionHint = true),
                onDownload = {}, onCancel = {}, onInstall = {}, onDismiss = {}, onClearError = {},
            )
        }
    }

    @Test @Config(qualifiers = "w411dp-h1400dp-xhdpi")
    fun emergencyEditorPreviousReport() = capture(
        "forge-emergency-editor-previous-report",
        "Laporan sebelumnya",
    ) {
        AlarmEditor(
            title = "Pengisian darurat",
            initialTime = LocalTime.of(22, 30),
            initialEnabled = true,
            initialDays = setOf(DayOfWeek.SATURDAY, DayOfWeek.SUNDAY),
            initialSource = ScheduleSettings.ContentSource.PREVIOUS_REPORT,
            templateReady = false,
            autoReady = false,
            onDismiss = {},
            onSave = { _, _, _, _ -> },
        )
    }

    @Test @Config(qualifiers = "w411dp-h2400dp-xhdpi")
    fun schedulePreviousReport() = capture(
        "forge-schedule-previous-report",
        "Mode: Laporan sebelumnya",
        source = ScheduleSettings.ContentSource.PREVIOUS_REPORT,
    ) { ScheduleTab() }

    private fun previousReportFixture(): id.ohmymonev.android.engine.PreparedReport {
        val basePreview = preview()
        val original = requireNotNull(basePreview.sourceReport)
        return basePreview.copy(
            source = "Hadir · ${original.label()}",
            draft = id.ohmymonev.android.data.StoredDraft(
                "2026-11-08",
                original.aktivitas,
                original.pelajaran,
                original.kendala,
            ),
            templateKey = id.ohmymonev.android.engine.PreparedReportService.PREVIOUS_REPORT_KEY,
            neural = false,
        )
    }

    @Test @Config(qualifiers = "w411dp-h1800dp-xhdpi")
    fun previousReportPreviewCard() = capture(
        "forge-preview-previous-report",
        "Menyalin laporan",
        captureTag = "automatic-preview",
    ) {
        PratinjauCard(previousReportFixture(), false, {})
    }

    @Test @Config(qualifiers = "w411dp-h1800dp-xhdpi")
    fun previousReportPreviewPage() {
        capture(
            "forge-preview-page-previous-report",
            "Menyalin laporan",
            captureTag = "preview-page",
        ) {
            id.ohmymonev.android.ui.PreviewPage(previousReportFixture(), {})
        }
        compose.onAllNodesWithText("Sumber").assertCountEquals(0)
        compose.onAllNodesWithText("Hasil AI").assertCountEquals(0)
    }

    @Test
    fun homeDark() {
        id.ohmymonev.android.data.SessionTokenStore(ApplicationProvider.getApplicationContext()).clear(signedOut = true)
        capture("dark-home", "Login untuk", darkTheme = true) {
            AppRoot(initialThemeMode = id.ohmymonev.android.data.ThemeMode.DARK)
        }
    }

    @Test
    fun settingsDark() = capture("dark-settings", "Ikuti sistem", darkTheme = true) {
        id.ohmymonev.android.ui.SettingsScreen(
            themeMode = id.ohmymonev.android.data.ThemeMode.DARK,
            onSelectTheme = {},
            onBack = {},
        )
    }

    @Test @Config(qualifiers = "w411dp-h2400dp-xhdpi")
    fun scheduleDark() = capture("dark-schedule", "Alarm absen", darkTheme = true) {
        ScheduleTab()
    }

    @Test
    fun logDark() {
        val base = ApplicationProvider.getApplicationContext<Context>()
        val directory = File(base.cacheDir, "dark-log-${UUID.randomUUID()}").apply { mkdirs() }
        val fixtureContext = object : ContextWrapper(base) {
            override fun getFilesDir() = directory
        }
        val store = id.ohmymonev.android.data.AppStore(fixtureContext)
        store.appendRecord(
            id.ohmymonev.core.enginecore.RunRecord(
                date = "2026-11-12",
                attemptedAtISO = "2026-11-12T21:00:00+07:00",
                outcome = id.ohmymonev.core.enginecore.EngineOutcome.SUBMITTED,
                attempt = 1,
            ),
        )
        store.appendRecord(
            id.ohmymonev.core.enginecore.RunRecord(
                date = "2026-11-13",
                attemptedAtISO = "2026-11-13T22:30:00+07:00",
                outcome = id.ohmymonev.core.enginecore.EngineOutcome.SUBMIT_FAILED,
                attempt = 1,
                detail = "Koneksi terputus",
            ),
        )
        capture("dark-log", "Catatan", darkTheme = true) {
            CompositionLocalProvider(LocalContext provides fixtureContext) {
                id.ohmymonev.android.ui.LogTab()
            }
        }
    }

    @Test
    fun reportStatusColorsDark() = capture("dark-report-status-colors", "Sudah terkirim", darkTheme = true) {
        Column(Modifier.padding(20.dp)) {
            for (status in id.ohmymonev.android.ui.ReportStatusLabel.entries) {
                id.ohmymonev.android.ui.ReportStatus(status, true, {})
            }
        }
    }

    @Test
    fun timeEditorDark() = capture("dark-time-editor", "Hari untuk fitur ini", darkTheme = true) {
        AlarmEditor(
            title = "Alarm absen",
            initialTime = LocalTime.of(19, 0),
            initialEnabled = true,
            initialDays = setOf(DayOfWeek.MONDAY, DayOfWeek.WEDNESDAY, DayOfWeek.FRIDAY),
            onOpenSoundSettings = {},
            onDismiss = {},
            onSave = { _, _, _, _ -> },
        )
    }

    @Test
    fun emergencyEditorDark() = capture("dark-emergency-editor", "Hari untuk fitur ini", darkTheme = true) {
        AlarmEditor(
            title = "Pengisian darurat",
            initialTime = LocalTime.of(22, 30),
            initialEnabled = true,
            initialDays = setOf(DayOfWeek.MONDAY, DayOfWeek.TUESDAY, DayOfWeek.WEDNESDAY, DayOfWeek.THURSDAY, DayOfWeek.FRIDAY),
            initialSource = ScheduleSettings.ContentSource.TEMPLATE,
            templateReady = true,
            onOpenTemplate = {},
            onDismiss = {},
            onSave = { _, _, _, _ -> },
        )
    }

    @Test
    fun emergencyRetrySubPageDark() {
        compose.setContent {
            OhMyMonevTheme(darkTheme = true) {
                Surface(modifier = Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
                    AlarmEditor(
                        title = "Pengisian darurat",
                        initialTime = LocalTime.of(22, 30),
                        initialEnabled = true,
                        initialDays = setOf(DayOfWeek.MONDAY, DayOfWeek.TUESDAY, DayOfWeek.WEDNESDAY, DayOfWeek.THURSDAY, DayOfWeek.FRIDAY),
                        initialSource = ScheduleSettings.ContentSource.PREVIOUS_REPORT,
                        onDismiss = {},
                        onSave = { _, _, _, _ -> },
                    )
                }
            }
        }
        compose.waitForIdle()
        compose.onNodeWithTag("editor-row-retry").performClick()
        compose.waitForIdle()
        compose.onNodeWithText("Jeda coba lagi").assertExists()
        compose.onAllNodes(isRoot()).onLast().captureRoboImage(screenshotPath("dark-retry-subpage"))
    }

    private fun captureAlarmSheetOverAutomasi(name: String, darkTheme: Boolean) {
        val context = ApplicationProvider.getApplicationContext<Context>()
        id.ohmymonev.android.schedule.readySession(context)
        id.ohmymonev.android.schedule.WorkDaysStore(context).save(
            org.json.JSONObject().put("id", "fixture")
                .put("off_days", org.json.JSONArray().put("SUNDAY")),
        )
        runBlocking {
            TimeSettingsStore(context).save(
                ScheduleSettings(
                    masterEnabled = true,
                    reminderDays = setOf(DayOfWeek.MONDAY, DayOfWeek.WEDNESDAY, DayOfWeek.FRIDAY),
                    escalationDays = setOf(DayOfWeek.SATURDAY, DayOfWeek.SUNDAY),
                ),
            )
        }
        compose.setContent {
            OhMyMonevTheme(darkTheme = darkTheme) {
                Surface(modifier = Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
                    ScheduleTab()
                }
            }
        }
        compose.waitUntil(8_000) {
            compose.onAllNodesWithText("Alarm absen").fetchSemanticsNodes().isNotEmpty()
        }
        compose.waitForIdle()
        compose.onNodeWithTag("alarm-edit-Alarm absen").performClick()
        compose.waitUntil(5_000) {
            compose.onAllNodesWithTag("alarm-editor-screen").fetchSemanticsNodes().isNotEmpty()
        }
        compose.waitForIdle()
        @OptIn(com.github.takahirom.roborazzi.ExperimentalRoborazziApi::class)
        com.github.takahirom.roborazzi.captureScreenRoboImage(screenshotPath(name))
    }

    @Test
    fun alarmSheetOverAutomasi() = captureAlarmSheetOverAutomasi("sheet-over-automasi", darkTheme = false)

    @Test
    fun alarmSheetOverAutomasiDark() = captureAlarmSheetOverAutomasi("dark-sheet-over-automasi", darkTheme = true)

}
