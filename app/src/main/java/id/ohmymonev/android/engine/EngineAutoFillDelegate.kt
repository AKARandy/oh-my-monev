package id.ohmymonev.android.engine

import android.app.Notification
import android.content.Context
import android.util.Log
import id.ohmymonev.android.BuildConfig
import androidx.core.app.NotificationManagerCompat
import id.ohmymonev.android.data.AppStore
import id.ohmymonev.android.data.provenanceSummary
import id.ohmymonev.android.data.SessionRepository
import id.ohmymonev.core.enginecore.TodayState
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.withTimeoutOrNull
import id.ohmymonev.android.schedule.AlarmScheduler
import id.ohmymonev.android.schedule.AutoFillDelegate
import id.ohmymonev.android.schedule.AutoFillService
import id.ohmymonev.android.schedule.NotificationFactory
import id.ohmymonev.android.schedule.ReminderController
import id.ohmymonev.android.schedule.TimeSettingsStore
import id.ohmymonev.core.enginecore.EngineOutcome
import id.ohmymonev.core.enginecore.RunRecord
import id.ohmymonev.core.generator.GenerationOutcome
import id.ohmymonev.core.model.GenerationTier
import id.ohmymonev.core.schedule.ScheduleCalculator
import id.ohmymonev.core.schedule.ScheduleSettings
import id.ohmymonev.core.siteprofile.DEFAULT_SITE_PROFILE
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.cancelChildren
import java.time.LocalDate
import java.time.OffsetDateTime
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import java.io.IOException

/**
 * Kombinasi mesin + penyimpanan untuk AutoFillService (plan.md §5).
 * Selalu isi lalu kirim: baca-kembali divalidasi, kotak pernyataan dicentang,
 * lalu tombol Kirim ditekan.
 */
class EngineAutoFillDelegate(context: Context) : AutoFillDelegate {

    private val appContext = context.applicationContext
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    @Volatile private var activeEngine: WebViewEngine? = null
    override fun cancel() {
        activeEngine?.cancel()
        activeEngine = null
        scope.coroutineContext.cancelChildren()
    }

    override fun startAutoFill(context: Context) {
        val factory = NotificationFactory(appContext)
        factory.ensureChannels()
        scope.launch {
            try { runCycle(factory) }
            catch (e: CancellationException) { throw e }
            catch (_: Exception) {
                id.ohmymonev.android.data.ActionLog.record(appContext, "send.prepare.failed")
                post(factory, NotificationFactory.NOTIF_ID_REMINDER,
                    factory.info("Pengiriman terhenti", "Persiapan gagal. Draf tetap tersimpan. Cek ulang status laporan."))
                AutoFillService.finished(appContext)
            }
        }
    }

    private suspend fun runCycle(factory: NotificationFactory) {
        val store = AppStore(appContext)
        val settings = TimeSettingsStore(appContext).settingsOnce()
        val today = LocalDate.now(ScheduleCalculator.asiaJakarta)
        val todayIso = today.toString()

        // Tombol debug: satu putaran terhadap halaman tiruan untuk membuktikan mesin isi+kirim.
        if (DebugBench.consume()) {
            runBench(factory, settings, store, todayIso)
            return
        }

        SessionRepository.get(appContext).awaitLoaded()
        if (!settings.masterEnabled || !settings.escalationEnabled ||
            !id.ohmymonev.android.schedule.FeatureReadiness.read(appContext).ready
        ) {
            AutoFillService.finished(appContext)
            return
        }

        // Kasus malam tanpa internet: berhenti cepat, catat, dan andalkan tangga coba ulang.
        if (!NetworkStatus.isOnline(appContext)) {
            if (BuildConfig.DEBUG) Log.d("ohmymonev", "TIDAK ADA INTERNET: putaran dibatalkan")
            val record = RunRecord(
                date = todayIso,
                attemptedAtISO = nowIso(),
                outcome = EngineOutcome.RETRYABLE_ERROR,
                attempt = attemptToday(store, todayIso),
                detail = "tidak ada internet",
                trigger = "EMERGENCY",
                lastStage = "preflight",
                verification = null,
            )
            appendRecordSafely(store, record)
            post(
                factory,
                NotificationFactory.NOTIF_ID_REMINDER,
                factory.info(
                    "Tidak ada koneksi internet",
                    listOfNotNull(
                        "Laporan belum bisa diisi sekarang. Akan dicoba lagi otomatis.",
                        record.takeIf { it.contentSource != null }?.provenanceSummary(),
                    ).filter { it.isNotBlank() }.joinToString("\n"),
                ),
            )
            handleEmergencyFailure(record, store, settings)
            AutoFillService.finished(appContext)
            return
        }

        val status = withTimeoutOrNull(45_000) { SiteStatusProbe(appContext).check() }
            ?: SiteStatus(null, TodayState.UNKNOWN, null, emptyList(), "Pemeriksaan status terlalu lama.")
        if (status.sessionActive != true || status.today != id.ohmymonev.core.enginecore.TodayState.UNFILLED) {
            val outcome = when {
                status.sessionActive == false -> EngineOutcome.LOGIN_REQUIRED
                status.today == id.ohmymonev.core.enginecore.TodayState.FILLED -> EngineOutcome.ALREADY_FILLED
                status.today == id.ohmymonev.core.enginecore.TodayState.LIBUR ||
                    status.today == id.ohmymonev.core.enginecore.TodayState.LEAVE -> EngineOutcome.DAY_NOT_FILLABLE
                else -> EngineOutcome.RETRYABLE_ERROR
            }
            val detail = when (outcome) {
                EngineOutcome.ALREADY_FILLED -> "Laporan sudah tercatat di situs Monev."
                EngineOutcome.DAY_NOT_FILLABLE -> status.error ?: "Hari libur atau cuti."
                else -> status.error ?: "Laporan hari ini tidak perlu diisi."
            }
            val record = RunRecord(todayIso, nowIso(), outcome, attemptToday(store, todayIso),
                detail = detail,
                trigger = "EMERGENCY", lastStage = "preflight", verification = null)
            appendRecordSafely(store, record)
            if (outcome == EngineOutcome.RETRYABLE_ERROR) {
                handleEmergencyFailure(record, store, settings)
            } else if (outcome == EngineOutcome.LOGIN_REQUIRED && settings.escalationAlarmOnFail) {
                ReminderController.triggerEmergencyFailAlarm(appContext, todayIso)
            }
            if (outcome != EngineOutcome.DAY_NOT_FILLABLE && outcome != EngineOutcome.ALREADY_FILLED) {
                post(factory, NotificationFactory.NOTIF_ID_REMINDER,
                    factory.info("Laporan belum diisi", listOfNotNull(
                        status.error ?: "Periksa sesi di aplikasi.",
                        record.takeIf { it.contentSource != null }?.provenanceSummary(),
                    ).filter { it.isNotBlank() }.joinToString("\n")))
            }
            AutoFillService.finished(appContext)
            return
        }
        id.ohmymonev.android.data.ActionLog.record(appContext, "emergency.prepare")
        val prepared = PreparedReportService(appContext).prepare()
        val currentSessionVersion = SessionRepository.get(appContext).state.value.version
        if ((prepared.participantId.isNotBlank() && prepared.participantId != status.account) ||
            (prepared.sessionVersion != null && prepared.sessionVersion != currentSessionVersion)) {
            AutoFillService.finished(appContext)
            return
        }
        val outcome = if (prepared.date == todayIso) prepared.outcome() else GenerationOutcome.Failed(
            id.ohmymonev.core.generator.FailureReason.INVALID_REPORT, "Tanggal berubah. Perbarui pratinjau.",
        )

        when (outcome) {
            is GenerationOutcome.Generated -> {
                // Asal isian menentukan notifikasi setelah terkirim: templat minta
                // ditinjau ulang; lanjutan otomatis harus selalu disebut terang-terangan.
                val contentSource = when {
                    prepared.written != null -> "AUTHORED"
                    outcome.tier == GenerationTier.TEMPLATE -> "TEMPLATE"
                    outcome.tier == GenerationTier.PREVIOUS_REPORT -> "PREVIOUS_REPORT"
                    outcome.tier == GenerationTier.NEURAL -> "MODEL"
                    else -> "RULES"
                }
                val engine = WebViewEngine(appContext, DEFAULT_SITE_PROFILE, runCallbacks(
                    todayIso, store, factory, settings,
                    account = prepared.participantId,
                    contentSource = contentSource, sourceDate = prepared.sourceDate.ifBlank { null },
                    reusedPreview = prepared.reusedPreview,
                ))
                activeEngine = engine
                engine.runAutomation(
                    dateISO = todayIso,
                    draft = outcome.draft,
                    expectedSessionVersion = prepared.sessionVersion,
                    attempt = attemptToday(store, todayIso),
                )
            }

            is GenerationOutcome.Failed -> {
                val failureSource = when {
                    prepared.written != null -> "AUTHORED"
                    prepared.draft != null && settings.escalationSource == ScheduleSettings.ContentSource.TEMPLATE -> "TEMPLATE"
                    prepared.draft != null && settings.escalationSource == ScheduleSettings.ContentSource.PREVIOUS_REPORT -> "PREVIOUS_REPORT"
                    prepared.neural -> "MODEL"
                    else -> null
                }
                val failureRecord = RunRecord(
                        date = todayIso,
                        attemptedAtISO = nowIso(),
                        outcome = if (prepared.sourceUnavailable) EngineOutcome.RETRYABLE_ERROR else EngineOutcome.SUBMIT_FAILED,
                        attempt = attemptToday(store, todayIso),
                        detail = "generator: ${outcome.reason.name} (${outcome.detail})",
                        trigger = "EMERGENCY",
                        contentSource = failureSource,
                        sourceDate = prepared.sourceDate.takeIf { failureSource != null && it.isNotBlank() },
                        reusedPreview = prepared.reusedPreview,
                        lastStage = "prepare",
                        verification = "FAILED",
                    )
                appendRecordSafely(store, failureRecord)
                handleEmergencyFailure(failureRecord, store, settings)
                post(factory, NotificationFactory.NOTIF_ID_ESCALATION, factory.info("Perbaiki laporan hari ini",
                    listOfNotNull(
                        outcome.detail,
                        failureRecord.takeIf { it.contentSource != null }?.provenanceSummary("\n"),
                    ).filter { it.isNotBlank() }.joinToString("\n")))
                AutoFillService.finished(appContext)
            }
        }
    }

    /** Uji mesin terhadap halaman tiruan lokal: membuktikan jalur isi, centang, klik kirim. */
    private fun runBench(
        factory: NotificationFactory,
        settings: ScheduleSettings,
        store: AppStore,
        todayIso: String,
    ) {
        if (BuildConfig.DEBUG) Log.d("ohmymonev", "BENCH: mulai putaran uji mesin di halaman contoh")
        val engine = WebViewEngine(
            appContext,
            BenchSite.profile,
            runCallbacks(todayIso, store, factory, settings, bench = true),
        )
        activeEngine = engine
        engine.runAutomation(
            dateISO = todayIso,
            draft = BenchSite.draft,
            attempt = 1,
        )
    }

    private fun runCallbacks(
        dateIso: String,
        store: AppStore,
        factory: NotificationFactory,
        settings: ScheduleSettings,
        bench: Boolean = false,
        account: String? = null,
        contentSource: String? = null,
        sourceDate: String? = null,
        reusedPreview: Boolean? = null,
    ) = object : WebViewEngine.Callbacks {
        override fun onRunFinished(record: RunRecord) {
            activeEngine = null
            scope.launch {
                if (bench) {
                    // Bukti uji mesin: catat hasil, jangan masukkan ke riwayat dan jangan beri notifikasi.
                    if (BuildConfig.DEBUG) Log.d("ohmymonev", "BENCH selesai: ${record.outcome} (${record.detail})")
                    AutoFillService.finished(appContext)
                    return@launch
                }
                try {
                    val verified = try {
                        withTimeoutOrNull(45_000) { SiteStatusProbe(appContext).checkReminder(LocalDate.parse(dateIso), account) }
                    } catch (e: CancellationException) { throw e }
                    catch (_: Exception) { null }
                    val confirmed = account != null && verified?.account == account && verified.today == TodayState.FILLED
                    val finalRecord = record.copy(
                        outcome = when {
                            confirmed -> EngineOutcome.SUBMITTED
                            record.outcome == EngineOutcome.SUBMITTED -> EngineOutcome.RETRYABLE_ERROR
                            else -> record.outcome
                        },
                        detail = if (!confirmed && record.outcome == EngineOutcome.SUBMITTED)
                            "Pengiriman belum terkonfirmasi. Periksa status sebelum mencoba lagi."
                        else record.detail,
                        trigger = "EMERGENCY",
                        contentSource = contentSource,
                        sourceDate = sourceDate,
                        reusedPreview = reusedPreview,
                        verification = submissionVerification(verified, account),
                    )
                    appendRecordSafely(store, finalRecord)
                    when (finalRecord.outcome) {
                        EngineOutcome.SUBMITTED -> {
                            post(
                                factory,
                                NotificationFactory.NOTIF_ID_REMINDER,
                                factory.info("Pengisian darurat terkirim", finalRecord.provenanceSummary("\n")),
                            )
                        }

                        EngineOutcome.DAY_NOT_FILLABLE,
                        EngineOutcome.ALREADY_FILLED ->
                            // Hari sudah terisi atau libur: jangan pernah berbunyi "belum terkirim".
                            if (BuildConfig.DEBUG) Log.d("ohmymonev", "Hari ini tidak perlu diisi (sudah terisi atau libur).")

                        else -> {
                            post(factory, NotificationFactory.NOTIF_ID_ESCALATION, factory.escalation(finalRecord.provenanceSummary("\n")))
                            handleEmergencyFailure(finalRecord, store, settings)
                        }
                    }
                } finally {
                    AutoFillService.finished(appContext)
                }
            }
        }

        override fun onEvent(message: String) {
            if (BuildConfig.DEBUG) Log.d("ohmymonev", message)
        }
    }

    private suspend fun handleEmergencyFailure(record: RunRecord, store: AppStore, settings: ScheduleSettings) {
        val retried = maybeScheduleRetry(record, store, settings)
        if (!retried && settings.escalationAlarmOnFail &&
            record.outcome !in setOf(EngineOutcome.ALREADY_FILLED, EngineOutcome.DAY_NOT_FILLABLE)
        ) {
            ReminderController.triggerEmergencyFailAlarm(appContext, record.date)
        }
    }

    /** Menyiapkan tangga coba ulang; penerima memeriksa ulang hari kerja dan jeda saat alarm menyala. */
    private suspend fun maybeScheduleRetry(record: RunRecord, store: AppStore, settings: ScheduleSettings): Boolean {
        if (!settings.masterEnabled) return false
        if (record.outcome !in RETRYABLE_OUTCOMES) return false
        val records = store.records()
        val next = nextEmergencyRetryTime(
            records = records,
            dateIso = record.date,
            now = ZonedDateTime.now(ScheduleCalculator.asiaJakarta),
            retryLimit = settings.escalationRetryLimit,
            intervalMinutes = settings.escalationRetryIntervalMinutes,
        ) ?: run {
            if (settings.escalationRetryLimit > 0 &&
                records.count { it.date == record.date && it.trigger != "MANUAL" } > settings.escalationRetryLimit
            ) {
                Log.w("ohmymonev", "batas percobaan tercapai: ${record.date} tidak dijadwalkan coba lagi")
            }
            return false
        }
        AlarmScheduler.scheduleRetry(appContext, next)
        return true
    }

    private fun attemptToday(store: AppStore, dateIso: String): Int =
        store.records().count { it.date == dateIso && it.trigger != "MANUAL" } + 1

    private fun appendRecordSafely(store: AppStore, record: RunRecord) {
        try {
            store.appendRecord(record)
        } catch (_: IOException) {
            id.ohmymonev.android.data.ActionLog.record(appContext, "run.record.write.failed")
        }
    }

    private companion object {
        val RETRYABLE_OUTCOMES: Set<EngineOutcome> = setOf(
            EngineOutcome.RETRYABLE_ERROR,
            EngineOutcome.LOADING_TIMEOUT,
            EngineOutcome.LOCATION_CHECK_FAILS,
            EngineOutcome.SUBMIT_FAILED,
        )
    }

    private fun post(factory: NotificationFactory, id: Int, notification: Notification) {
        if (factory.canPostNotifications()) {
            NotificationManagerCompat.from(appContext).notify(id, notification)
        }
    }

    private fun nowIso(): String = DateTimeFormatter.ISO_OFFSET_DATE_TIME.format(OffsetDateTime.now())

}

internal fun nextEmergencyRetryTime(
    records: List<RunRecord>,
    dateIso: String,
    now: ZonedDateTime,
    retryLimit: Int = 2,
    intervalMinutes: Int = 10,
): ZonedDateTime? {
    if (retryLimit == 0) return null
    val failedCount = records.count { it.date == dateIso && it.trigger != "MANUAL" }
    if (retryLimit > 0 && failedCount > retryLimit) return null
    val date = runCatching { LocalDate.parse(dateIso) }.getOrNull() ?: return null
    val deadline = date.atTime(23, 59).atZone(ScheduleCalculator.asiaJakarta)
    val clampLimit = deadline.minusSeconds(1)
    if (!clampLimit.toInstant().isAfter(now.toInstant().plusSeconds(30))) return null
    val candidate = now.plusMinutes(intervalMinutes.coerceAtLeast(5).toLong())
    return if (candidate.toInstant().isAfter(clampLimit.toInstant())) clampLimit else candidate
}

internal fun submissionVerification(status: SiteStatus?, account: String?): String = when {
    account == null || status?.sessionActive != true || status.account != account -> "UNCONFIRMED"
    status.today == TodayState.FILLED -> "CONFIRMED"
    status.today == TodayState.UNKNOWN -> "UNCONFIRMED"
    else -> "FAILED"
}
