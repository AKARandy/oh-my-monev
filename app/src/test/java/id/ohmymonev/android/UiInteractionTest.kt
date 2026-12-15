package id.ohmymonev.android

import android.app.Application
import android.app.NotificationManager
import android.content.Context
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertHasNoClickAction
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.core.app.ApplicationProvider
import id.ohmymonev.android.data.ReportTemplate
import id.ohmymonev.android.data.SessionRepository
import id.ohmymonev.android.data.SessionTokenStore
import id.ohmymonev.android.data.StoredDraft
import id.ohmymonev.android.engine.PreparedReport
import id.ohmymonev.android.engine.SiteStatus
import id.ohmymonev.android.schedule.TimeSettingsStore
import id.ohmymonev.android.ui.AlarmEditor
import id.ohmymonev.android.ui.HomeTab
import id.ohmymonev.android.ui.OhMyMonevTheme
import id.ohmymonev.android.ui.PratinjauCard
import id.ohmymonev.android.ui.RecordRow
import id.ohmymonev.android.ui.TemplateEditor
import id.ohmymonev.core.enginecore.EngineOutcome
import id.ohmymonev.core.enginecore.RunRecord
import id.ohmymonev.core.enginecore.TodayState
import id.ohmymonev.core.schedule.ScheduleSettings
import java.time.DayOfWeek
import java.time.LocalTime
import javax.crypto.spec.SecretKeySpec
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.runBlocking
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class, qualifiers = "w411dp-h1200dp-xhdpi")
class UiInteractionTest {
    @get:Rule val compose = createComposeRule()

    @Test
    fun templateModePratinjauOpensPreviewPageWithoutCrash() {
        val aktivitas = "Menyusun laporan aktivitas harian dari templat dengan rincian yang lengkap dan jelas."
        val pelajaran = "Mempelajari keteraturan pelaporan harian menggunakan templat yang terstruktur."
        val kendala = "Tidak ada kendala berarti dalam menjalankan tugas harian hari ini."
        val prepared = PreparedReport(
            date = "2026-11-08",
            participantId = "participant",
            sourceDate = "",
            source = "Templat Anda",
            draft = StoredDraft("2026-11-08", aktivitas, pelajaran, kendala, "participant"),
            issues = emptyList(),
            templateKey = "TEMPLATE:abc",
            sourceReadComplete = true,
        )
        compose.setContent {
            OhMyMonevTheme {
                Surface(color = MaterialTheme.colorScheme.background) {
                    PratinjauCard(prepared = prepared, loading = false, onRefresh = {})
                }
            }
        }
        compose.onNodeWithText("Pakai template yang tersimpan").assertExists()
        compose.onNodeWithText("Lihat isi").performClick()
        compose.waitForIdle()
        compose.onNodeWithTag("preview-page").assertExists()
        compose.onNodeWithText("Preview laporan").assertExists()
        compose.onNodeWithText(pelajaran).assertExists()
        compose.onNodeWithText(kendala).assertExists()
    }

    @Test
    fun alarmEditorDisablesSaveWhenOnlyOffDaysAreSelected() {
        compose.setContent {
            OhMyMonevTheme {
                AlarmEditor(
                    title = "Pengingat",
                    initialTime = LocalTime.of(20, 0),
                    initialEnabled = true,
                    initialDays = setOf(DayOfWeek.SUNDAY),
                    profileDays = setOf(DayOfWeek.MONDAY, DayOfWeek.TUESDAY, DayOfWeek.WEDNESDAY, DayOfWeek.THURSDAY, DayOfWeek.FRIDAY),
                    onDismiss = {},
                    onSave = { _, _, _, _ -> },
                )
            }
        }
        compose.waitForIdle()
        compose.onNodeWithText("Simpan").assertIsNotEnabled()
    }

    @Test
    fun templateEditorPromptsConfirmationBeforeDeletingTemplate() {
        var cleared = false
        val body = "Menjalankan kegiatan harian dan mencatat rincian pekerjaan sesuai target mingguan tim."
        compose.setContent {
            OhMyMonevTheme {
                TemplateEditor(
                    current = ReportTemplate(body, body, body),
                    clearBlocked = false,
                    onDismiss = {},
                    onSave = {},
                    onClear = { cleared = true },
                )
            }
        }
        compose.waitForIdle()
        compose.onNodeWithText("Hapus").performClick()
        compose.waitForIdle()
        org.junit.Assert.assertFalse("onClear should wait for confirmation dialog", cleared)
        compose.onNodeWithText("Hapus templat laporan?").assertExists()
        compose.onAllNodesWithText("Hapus").let { nodes ->
            nodes[nodes.fetchSemanticsNodes().lastIndex].performClick()
        }
        compose.waitForIdle()
        org.junit.Assert.assertTrue("Confirmed delete should invoke onClear", cleared)
    }

    @Test
    fun logTabRecordWithoutProvenanceDetailsIsNotClickable() {
        val record = RunRecord(
            date = "2026-11-12",
            attemptedAtISO = "2026-11-12T20:00:00+07:00",
            outcome = EngineOutcome.DAY_NOT_FILLABLE,
            attempt = 1,
        )
        compose.setContent {
            OhMyMonevTheme {
                Surface(color = MaterialTheme.colorScheme.background) {
                    RecordRow(record)
                }
            }
        }
        compose.waitForIdle()
        compose.onAllNodesWithText("Lihat rincian").fetchSemanticsNodes().let {
            org.junit.Assert.assertTrue(it.isEmpty())
        }
        compose.onNodeWithText("2026-11-12").assertHasNoClickAction()
    }

    @Test
    fun emergencyEditorFreezesSaveWhenSourceNotReadyAndRemovesEnableToggle() {
        compose.setContent {
            OhMyMonevTheme {
                AlarmEditor(
                    title = "Pengisian darurat",
                    initialTime = LocalTime.of(22, 30),
                    initialEnabled = false,
                    initialDays = setOf(DayOfWeek.MONDAY),
                    initialSource = ScheduleSettings.ContentSource.TEMPLATE,
                    templateReady = false,
                    autoReady = false,
                    profileDays = setOf(DayOfWeek.MONDAY, DayOfWeek.TUESDAY),
                    onDismiss = {},
                    onSave = { _, _, _, _ -> },
                )
            }
        }
        compose.waitForIdle()
        org.junit.Assert.assertTrue(
            compose.onAllNodesWithTag("editor-enable-toggle").fetchSemanticsNodes().isEmpty(),
        )
        org.junit.Assert.assertTrue(
            compose.onAllNodesWithText("Buat template dulu untuk mengaktifkan").fetchSemanticsNodes().isEmpty(),
        )
        compose.onNodeWithText("Simpan").assertIsNotEnabled()

        compose.onNodeWithTag("editor-row-source").performClick()
        compose.waitForIdle()
        compose.onNodeWithText("AI (eksperimental)").performClick()
        compose.waitForIdle()
        compose.onNodeWithTag("subpage-back").performClick()
        compose.waitForIdle()
        compose.onNodeWithText("Simpan").assertIsNotEnabled()
    }

    @Test
    fun previousReportOptionEnablesSaveWithoutTemplateOrModel() {
        var savedEnabled: Boolean? = null
        var savedSource: ScheduleSettings.ContentSource? = null
        compose.setContent {
            OhMyMonevTheme {
                AlarmEditor(
                    title = "Pengisian darurat",
                    initialTime = LocalTime.of(22, 30),
                    initialEnabled = true,
                    initialDays = setOf(DayOfWeek.MONDAY),
                    initialSource = ScheduleSettings.ContentSource.TEMPLATE,
                    templateReady = false,
                    autoReady = false,
                    profileDays = setOf(DayOfWeek.MONDAY, DayOfWeek.TUESDAY),
                    onDismiss = {},
                    onSave = { _, en, _, src ->
                        savedEnabled = en
                        savedSource = src
                    },
                )
            }
        }
        compose.waitForIdle()
        compose.onNodeWithText("Simpan").assertIsNotEnabled()

        compose.onNodeWithTag("editor-row-source").performClick()
        compose.waitForIdle()
        compose.onNodeWithText("Laporan sebelumnya").performClick()
        compose.waitForIdle()
        compose.onNodeWithTag("subpage-back").performClick()
        compose.waitForIdle()
        org.junit.Assert.assertTrue(
            compose.onAllNodesWithText("Memakai laporan hari kerja sebelumnya sama persis").fetchSemanticsNodes().isEmpty(),
        )
        compose.onNodeWithText("Simpan").assertIsEnabled().performClick()
        compose.waitForIdle()
        org.junit.Assert.assertEquals(true, savedEnabled)
        org.junit.Assert.assertEquals(ScheduleSettings.ContentSource.PREVIOUS_REPORT, savedSource)
    }

    @Test
    fun homeTabHidesEmergencyPreviewWhileCheckingStatusAndWhenNotRequired() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val app = context as Application
        Shadows.shadowOf(app).denyPermissions(android.Manifest.permission.POST_NOTIFICATIONS)
        Shadows.shadowOf(context.getSystemService(NotificationManager::class.java)).setNotificationsEnabled(false)

        val session = runBlocking {
            TimeSettingsStore(context).save(
                ScheduleSettings(
                    masterEnabled = true,
                    escalationEnabled = true,
                    escalationSource = ScheduleSettings.ContentSource.PREVIOUS_REPORT,
                ),
            )
            val vault = SessionTokenStore(context) { SecretKeySpec(ByteArray(16) { 2 }, "AES") }
            vault.save("fixture-token")
            SessionRepository(context, vault).also {
                it.confirm(requireNotNull(it.credentials()))
            }
        }

        var gate = CompletableDeferred<SiteStatus>()
        compose.setContent {
            OhMyMonevTheme {
                Surface(color = MaterialTheme.colorScheme.background) {
                    HomeTab(
                        sessionRepository = session,
                        checkStatus = { _, _ -> gate.await() },
                    )
                }
            }
        }

        compose.waitUntil(5_000) {
            compose.onAllNodesWithText("Memeriksa status…").fetchSemanticsNodes().isNotEmpty()
        }
        compose.waitForIdle()
        org.junit.Assert.assertTrue(
            "Preview card must stay hidden while checking status",
            compose.onAllNodesWithTag("automatic-preview").fetchSemanticsNodes().isEmpty(),
        )

        gate.complete(SiteStatus(sessionActive = true, today = TodayState.LIBUR, deadline = null, days = emptyList(), account = "participant"))
        compose.waitUntil(5_000) {
            compose.onAllNodesWithText("Tidak perlu laporan").fetchSemanticsNodes().isNotEmpty()
        }
        compose.waitForIdle()
        org.junit.Assert.assertTrue(
            "Preview card must stay hidden on off-days",
            compose.onAllNodesWithTag("automatic-preview").fetchSemanticsNodes().isEmpty(),
        )

        gate = CompletableDeferred()
        compose.onNodeWithText("Cek ulang").performClick()
        compose.waitUntil(5_000) {
            compose.onAllNodesWithText("Memeriksa status…").fetchSemanticsNodes().isNotEmpty()
        }
        org.junit.Assert.assertTrue(
            "Preview card must hide again during recheck",
            compose.onAllNodesWithTag("automatic-preview").fetchSemanticsNodes().isEmpty(),
        )

        gate.complete(SiteStatus(sessionActive = null, today = TodayState.UNKNOWN, deadline = null, days = emptyList(), error = "Offline"))
        compose.waitUntil(5_000) {
            compose.onAllNodesWithText("Status belum dapat diperiksa").fetchSemanticsNodes().isNotEmpty()
        }
        compose.waitForIdle()
        org.junit.Assert.assertTrue(
            "Preview card must stay hidden when status is unavailable",
            compose.onAllNodesWithTag("automatic-preview").fetchSemanticsNodes().isEmpty(),
        )

        gate = CompletableDeferred()
        compose.onNodeWithText("Cek ulang").performClick()
        compose.waitUntil(5_000) {
            compose.onAllNodesWithText("Memeriksa status…").fetchSemanticsNodes().isNotEmpty()
        }
        gate.complete(SiteStatus(sessionActive = false, today = TodayState.UNKNOWN, deadline = null, days = emptyList()))
        compose.waitUntil(5_000) {
            compose.onAllNodesWithText("Login untuk melanjutkan").fetchSemanticsNodes().isNotEmpty()
        }
        compose.waitForIdle()
        org.junit.Assert.assertTrue(
            "Preview card must stay hidden when login is required",
            compose.onAllNodesWithTag("automatic-preview").fetchSemanticsNodes().isEmpty(),
        )

        gate = CompletableDeferred()
        compose.onNodeWithText("Cek ulang").performClick()
        compose.waitUntil(5_000) {
            compose.onAllNodesWithText("Memeriksa status…").fetchSemanticsNodes().isNotEmpty()
        }
        gate.complete(SiteStatus(sessionActive = true, today = TodayState.UNFILLED, deadline = "23:59", days = emptyList(), account = "participant"))
        compose.waitUntil(5_000) {
            compose.onAllNodesWithText("Belum terkirim").fetchSemanticsNodes().isNotEmpty() &&
                compose.onAllNodesWithTag("automatic-preview").fetchSemanticsNodes().isNotEmpty()
        }
        compose.onNodeWithTag("automatic-preview").assertExists()
    }

    @Test
    fun tappingScheduleTimeOrModeBadgeOpensAlarmEditorDirectly() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        id.ohmymonev.android.schedule.readySession(context)
        runBlocking {
            TimeSettingsStore(context).save(
                ScheduleSettings(
                    masterEnabled = true,
                    escalationSource = ScheduleSettings.ContentSource.PREVIOUS_REPORT,
                ),
            )
        }
        compose.setContent {
            OhMyMonevTheme {
                Surface(color = MaterialTheme.colorScheme.background) {
                    id.ohmymonev.android.ui.ScheduleTab()
                }
            }
        }
        compose.waitUntil(5_000) {
            compose.onAllNodesWithText("Mode: Laporan sebelumnya").fetchSemanticsNodes().isNotEmpty()
        }
        compose.waitForIdle()

        compose.onNodeWithText("20:00").performClick()
        compose.waitForIdle()
        compose.onNodeWithTag("alarm-editor-screen").assertExists()
        compose.onNodeWithText("Batal").performClick()
        compose.waitForIdle()

        compose.onNodeWithText("Mode: Laporan sebelumnya").performClick()
        compose.waitForIdle()
        compose.onNodeWithTag("editor-row-source").assertExists()
        compose.onNodeWithText("Batal").performClick()
        compose.waitForIdle()

        compose.onNodeWithText("22:30").performClick()
        compose.waitForIdle()
        compose.onNodeWithTag("editor-row-source").assertExists()
        compose.onNodeWithText("Batal").performClick()
        compose.waitForIdle()

        compose.onNodeWithText("Alarm absen").performClick()
        compose.waitForIdle()
        compose.onNodeWithTag("alarm-editor-screen").assertExists()
        compose.onNodeWithText("Batal").performClick()
        compose.waitForIdle()

        compose.onNodeWithText("Pengisian darurat").performClick()
        compose.waitForIdle()
        compose.onNodeWithTag("editor-row-source").assertExists()
    }

    @Test
    fun selectingTemplateSayaUpdatesBodyCopyWithoutEnableHelperAndShowsAturTemplate() {
        compose.setContent {
            OhMyMonevTheme {
                AlarmEditor(
                    title = "Pengisian darurat",
                    initialTime = LocalTime.of(22, 30),
                    initialEnabled = false,
                    initialDays = setOf(DayOfWeek.MONDAY),
                    initialSource = ScheduleSettings.ContentSource.PREVIOUS_REPORT,
                    templateReady = false,
                    autoReady = false,
                    profileDays = setOf(DayOfWeek.MONDAY, DayOfWeek.TUESDAY),
                    onOpenTemplate = {},
                    onDismiss = {},
                    onSave = { _, _, _, _ -> },
                )
            }
        }
        compose.waitForIdle()
        compose.onNodeWithTag("editor-row-source").performClick()
        compose.waitForIdle()
        compose.onNodeWithText("Template saya").performClick()
        compose.waitForIdle()
        org.junit.Assert.assertTrue(
            compose.onAllNodesWithText("Mengirim teks dari template laporan yang anda buat").fetchSemanticsNodes().isEmpty(),
        )
        org.junit.Assert.assertTrue(
            compose.onAllNodesWithText("Buat template dulu untuk mengaktifkan").fetchSemanticsNodes().isEmpty(),
        )
        compose.onNodeWithTag("editor-open-template").assertExists()
        compose.onNodeWithText("Atur template").assertExists()
    }

    @Test
    fun alarmAbsenDrillDownUpdatesSummaryAndCleanBackDoesNotPromptDiscard() {
        var dismissed = 0
        compose.setContent {
            OhMyMonevTheme {
                AlarmEditor(
                    title = "Alarm absen",
                    initialTime = LocalTime.of(20, 0),
                    initialEnabled = true,
                    initialDays = setOf(DayOfWeek.MONDAY),
                    profileDays = setOf(DayOfWeek.MONDAY, DayOfWeek.TUESDAY),
                    onDismiss = { dismissed++ },
                    onSave = { _, _, _, _ -> },
                )
            }
        }
        compose.waitForIdle()
        compose.onNodeWithText("5 menit, 2x ulang").assertExists()
        compose.onNodeWithText("Batal").performClick()
        compose.waitForIdle()
        org.junit.Assert.assertEquals(1, dismissed)

        compose.onNodeWithTag("editor-row-snooze").performClick()
        compose.waitForIdle()
        compose.onNodeWithText("15 menit").performClick()
        compose.waitForIdle()
        compose.onNodeWithTag("subpage-back").performClick()
        compose.waitForIdle()
        compose.onNodeWithText("15 menit, 2x ulang").assertExists()
    }

    @Test
    fun alarmEditorPromptsSaveDiscardCancelWhenClosingWithUnsavedChanges() {
        var dismissed = 0
        compose.setContent {
            OhMyMonevTheme {
                AlarmEditor(
                    title = "Alarm absen",
                    initialTime = LocalTime.of(20, 0),
                    initialEnabled = true,
                    initialDays = setOf(DayOfWeek.MONDAY),
                    profileDays = setOf(DayOfWeek.MONDAY, DayOfWeek.TUESDAY),
                    onDismiss = { dismissed++ },
                    onSave = { _, _, _, _ -> },
                )
            }
        }
        compose.waitForIdle()
        compose.onNodeWithText("Sel").performClick()
        compose.waitForIdle()
        compose.onNodeWithText("Batal").performClick()
        compose.waitForIdle()
        compose.onNodeWithText("Simpan perubahan?").assertExists()
        compose.onNodeWithTag("unsaved-cancel").performClick()
        compose.waitForIdle()
        org.junit.Assert.assertEquals(0, dismissed)
        org.junit.Assert.assertTrue(compose.onAllNodesWithText("Simpan perubahan?").fetchSemanticsNodes().isEmpty())

        compose.onNodeWithText("Batal").performClick()
        compose.waitForIdle()
        compose.onNodeWithTag("unsaved-discard").performClick()
        compose.waitForIdle()
        org.junit.Assert.assertEquals(1, dismissed)
    }

    @Test
    fun settingsScreenSwitchesAndPersistsThemeAndReturnsToBeranda() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        context.getSharedPreferences("app_theme", Context.MODE_PRIVATE).edit().clear().commit()
        compose.setContent {
            id.ohmymonev.android.ui.AppRoot()
        }
        compose.waitForIdle()
        compose.onNodeWithTag("open-settings").performClick()
        compose.waitForIdle()
        compose.onNodeWithTag("settings-screen").assertExists()

        compose.onNodeWithTag("theme-option-dark").performClick()
        compose.waitForIdle()
        org.junit.Assert.assertEquals(
            id.ohmymonev.android.data.ThemeMode.DARK,
            id.ohmymonev.android.data.ThemeStore.read(context),
        )

        compose.onNodeWithTag("settings-back").performClick()
        compose.waitForIdle()
        compose.onNodeWithText("Status laporan hari ini").assertExists()
    }

    @Test
    fun emergencySubtitleOnlyWhenOffAndUnreadySwitchOpensSourceSubPage() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        id.ohmymonev.android.schedule.readySession(context)
        id.ohmymonev.android.data.AppStore(context).clearTemplate()
        runBlocking {
            TimeSettingsStore(context).save(
                ScheduleSettings(
                    masterEnabled = true,
                    escalationEnabled = false,
                    escalationSource = ScheduleSettings.ContentSource.TEMPLATE,
                    escalationDays = setOf(DayOfWeek.MONDAY, DayOfWeek.TUESDAY),
                ),
            )
        }
        compose.setContent {
            OhMyMonevTheme {
                Surface(color = MaterialTheme.colorScheme.background) {
                    id.ohmymonev.android.ui.ScheduleTab()
                }
            }
        }
        compose.waitUntil(5_000) {
            compose.onAllNodesWithText("Pengisian darurat").fetchSemanticsNodes().isNotEmpty()
        }
        compose.waitForIdle()

        compose.onNodeWithTag("alarm-inactive-subtitle-Pengisian darurat", useUnmergedTree = true).assertExists()
        compose.onNodeWithText("Kirim laporan otomatis jika lupa absen", useUnmergedTree = true).assertExists()

        // Menyalakan switch saat Template belum lengkap langsung membuka sub-halaman Sumber isian.
        compose.onNodeWithTag("alarm-toggle-Pengisian darurat").performClick()
        compose.waitUntil(5_000) {
            compose.onAllNodesWithTag("editor-open-template").fetchSemanticsNodes().isNotEmpty()
        }
        compose.waitForIdle()

        // Pilih sumber siap pakai, kembali ke halaman utama editor, Simpan & konfirmasi.
        compose.onNodeWithText("Laporan sebelumnya").performClick()
        compose.waitForIdle()
        compose.onNodeWithTag("subpage-back").performClick()
        compose.waitForIdle()
        compose.onNodeWithText("Simpan").assertIsEnabled().performClick()
        compose.waitForIdle()
        compose.onNodeWithText("Nyalakan kirim otomatis?").assertExists()
        compose.onNodeWithText("Nyalakan").performClick()
        compose.waitUntil(5_000) {
            compose.onAllNodesWithTag("alarm-inactive-subtitle-Pengisian darurat", useUnmergedTree = true).fetchSemanticsNodes().isEmpty()
        }
    }
}
