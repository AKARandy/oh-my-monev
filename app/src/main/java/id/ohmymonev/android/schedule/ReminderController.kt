package id.ohmymonev.android.schedule

import android.app.NotificationManager
import android.content.Context
import android.content.Intent
import android.media.Ringtone
import android.media.RingtoneManager
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.os.Build
import android.os.PowerManager
import android.os.VibrationEffect
import android.os.Vibrator
import android.util.Log
import id.ohmymonev.android.BuildConfig
import id.ohmymonev.android.data.SessionRepository
import id.ohmymonev.android.engine.SiteStatusProbe
import id.ohmymonev.core.enginecore.TodayState
import id.ohmymonev.core.schedule.ScheduleCalculator
import id.ohmymonev.core.schedule.ScheduleSettings
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZonedDateTime
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map

/** One foreground owner for durable checks and the currently sounding alarm. */
internal class ReminderController(private val context: Context) {
    private sealed interface AlarmState {
        data object Idle : AlarmState
        data class Ringing(
            val key: String,
            var job: Job? = null,
            var ringtone: Ringtone? = null,
            var wakeLock: PowerManager.WakeLock? = null,
        ) : AlarmState
        data object Closed : AlarmState
    }

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val notifications = ReminderNotifications(context)
    private val preferences = store(context)
    private val sessions = SessionRepository.get(context)
    private val network: ConnectivityManager? = context.getSystemService(ConnectivityManager::class.java)
    private val manager: NotificationManager? = context.getSystemService(NotificationManager::class.java)
    private val vibrator: Vibrator? = context.getSystemService(Vibrator::class.java)
    private var reminderSettings = ScheduleSettings()
    private var initializedEnabled = false
    private var enabled = false
    private var listening = false
    private var online = false
    private var check: Job? = null
    private var rerun = false
    private var timer: Job? = null
    private var alarmState: AlarmState = AlarmState.Idle
    private val failures = mutableMapOf<String, Int>()
    private val warned = mutableSetOf<String>()
    private val missedRepeats = mutableMapOf<String, Int>()

    private val callback = object : ConnectivityManager.NetworkCallback() {
        override fun onCapabilitiesChanged(network: Network, capabilities: NetworkCapabilities) {
            scope.launch { connectivityChanged() }
        }
        override fun onLost(network: Network) {
            scope.launch { connectivityChanged() }
        }
    }

    init {
        scope.launch {
            TimeSettingsStore(context).settings.collect { settings ->
                reminderSettings = settings
                val active = settings.masterEnabled && settings.reminderEnabled
                if (!initializedEnabled || active != enabled) {
                    initializedEnabled = true
                    enabled = active
                    if (active) {
                        listening = runCatching {
                            network?.registerDefaultNetworkCallback(callback) != null
                        }.getOrDefault(false)
                        connectivityChanged()
                    } else {
                        stopListening()
                        check?.cancel()
                        timer?.cancel()
                        stopAlarm()
                        missedRepeats.clear()
                        withContext(Dispatchers.IO) { clear(context) }
                        failures.clear()
                        warned.clear()
                    }
                }
            }
        }
        scope.launch {
            sessions.state.map { Triple(it.initializing, it.usable, it.version) }
                .distinctUntilChanged().collect { (initializing, _, _) ->
                    if (!initializing) {
                        if (!FeatureReadiness.read(context).ready) {
                            stopAlarm()
                            withContext(Dispatchers.IO) { clear(context) }
                        }
                        requestCheck()
                    }
                }
        }
    }

    fun handle(intent: Intent?) {
        val key = intent?.data?.schemeSpecificPart
        if (intent?.action == ACTION_EMERGENCY_FAIL_ALARM && key != null) {
            val now = ZonedDateTime.now(ScheduleCalculator.asiaJakarta)
            if (now.toLocalTime() < LocalTime.of(23, 59)) {
                startAlarm(
                    key = key,
                    now = now,
                    title = "Pengisian darurat gagal.",
                    detail = "Semua percobaan gagal. Buka situs dan kirim laporan sebelum 23.59 WIB.",
                )
            }
            return
        }
        val current = alarmState
        if (key != null && current is AlarmState.Ringing && current.key == key) {
            when (intent.action) {
                "stop" -> {
                    missedRepeats.remove(key)
                    stopAlarm()
                }
                "snooze" -> {
                    missedRepeats.remove(key)
                    stopAlarm()
                    if (!key.startsWith("emergency/")) {
                        save(key, System.currentTimeMillis() + reminderSettings.reminderSnoozeMinutes * 60_000L)
                        warned.removeAll { it.startsWith("$key:") }
                    }
                }
            }
        }
        requestCheck()
    }

    private fun connectivityChanged() {
        val cm = network
        val connected = if (cm == null) false else runCatching {
            cm.getNetworkCapabilities(cm.activeNetwork)
                ?.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED) == true
        }.getOrDefault(false)
        if (connected && !online) {
            // Clear server backoff on reconnect, but preserve explicit snoozes.
            failures.keys.forEach { if (due(it) >= 0) save(it, 0) }
            failures.clear()
        }
        online = connected
        requestCheck()
    }

    private fun requestCheck() {
        if (!enabled || sessions.state.value.initializing) return
        if (check?.isActive == true) {
            rerun = true
            return
        }
        timer?.cancel()
        check = scope.launch(start = CoroutineStart.LAZY) {
            do {
                timer?.cancel()
                rerun = false
                runChecks()
            } while (rerun)
        }.also { it.start() }
    }

    private suspend fun runChecks() {
        val keys = withContext(Dispatchers.IO) { preferences.all.keys.sorted() }
        val cutoff = LocalDate.now(ScheduleCalculator.asiaJakarta).minusDays(7)
        val staleKeys = keys.filter { k ->
            due(k) == DONE && runCatching { LocalDate.parse(k.substringAfterLast('/')).isBefore(cutoff) }.getOrDefault(false)
        }
        if (staleKeys.isNotEmpty()) {
            withContext(Dispatchers.IO) {
                preferences.edit().apply { staleKeys.forEach(::remove) }.apply()
            }
        }
        val activeKeys = keys - staleKeys.toSet()
        val now = System.currentTimeMillis()
        for (key in activeKeys) {
            if (!enabled || !FeatureReadiness.read(context).ready) {
                stopAlarm()
                withContext(Dispatchers.IO) { clear(context) }
                return
            }
            val due = withContext(Dispatchers.IO) { due(key) }
            if (due < 0 || due > now) continue
            val date = LocalDate.parse(key.substringAfterLast('/'))
            val account = key.substringBeforeLast('/').takeUnless { it == UNBOUND }
            if (!online) {
                warn(key, "offline", "Tidak ada koneksi internet. Aplikasi akan memeriksa lagi saat internet tersedia.")
                continue
            }
            if (!sessions.state.value.hasToken) {
                if (!sessions.state.value.signedOut) NotificationFactory.notifySessionExpired(context)
                warn(key, "no_session", "Sesi berakhir. Login kembali.")
                continue
            }
            val result = try {
                withTimeoutOrNull(45_000) { SiteStatusProbe(context).checkReminder(date, account) }
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                null
            }
            if (result?.sessionActive == false && !sessions.state.value.signedOut) {
                NotificationFactory.notifySessionExpired(context)
            }
            if (!enabled || !FeatureReadiness.read(context).ready || this.due(key) != due ||
                !TimeSettingsStore(context).settingsOnce().let { it.masterEnabled && it.reminderEnabled }
            ) continue
            if (result?.credentialVersion != null && result.credentialVersion != sessions.state.value.version) {
                warn(key, "session_changed", "Sesi berubah. Aplikasi akan memeriksa lagi.")
                rerun = true
                continue
            }
            when {
                account != null && result?.account != null && result.account != account -> {
                    if (BuildConfig.DEBUG) Log.i(TAG, "Check failed date=$date reason=account_changed")
                    preferences.edit().remove(key).apply()
                    notifications.cancel(key)
                }
                result?.sessionActive != true || result.account == null ||
                    result.credentialVersion == null || result.today == TodayState.UNKNOWN -> {
                    warn(key, "status_unverified", result?.error ?: "Situs tidak merespons. Aplikasi akan memeriksa lagi.")
                    if (sessions.state.value.hasToken) {
                        val attempt = failures.getOrDefault(key, 0)
                        val delay = listOf(1, 5, 15)[attempt.coerceAtMost(2)] * 60_000L
                        failures[key] = (attempt + 1).coerceAtMost(2)
                        save(key, System.currentTimeMillis() + delay)
                    }
                }
                else -> {
                    val resolvedKey = "${result.account}/$date"
                    val alreadyHandled = resolvedKey != key && preferences.contains(resolvedKey)
                    preferences.edit().putLong(key, DONE).apply {
                        if (!alreadyHandled) putLong(resolvedKey, DONE)
                    }.apply()
                    failures.remove(key)
                    warned.removeAll { it.startsWith("$key:") }
                    if (resolvedKey != key) notifications.cancel(key)
                    if (!alreadyHandled) deliver(resolvedKey, date, result.today)
                }
            }
        }
        val next = withContext(Dispatchers.IO) { preferences.all.values.filterIsInstance<Long>().filter { it > now }.minOrNull() }
        if (next != null) timer = scope.launch {
            delay((next - System.currentTimeMillis()).coerceAtLeast(1))
            requestCheck()
        }
    }

    private fun warn(key: String, reason: String, detail: String) {
        val marker = "$key:$detail"
        if (warned.add(marker)) {
            if (BuildConfig.DEBUG) Log.i(TAG, "Check failed date=${key.substringAfterLast('/')} reason=$reason")
            notifications.post(key, "Status laporan belum dapat diperiksa.", detail)
        }
    }

    internal fun deliver(
        key: String,
        date: LocalDate,
        state: TodayState,
        now: ZonedDateTime = ZonedDateTime.now(ScheduleCalculator.asiaJakarta),
    ) {
        if (BuildConfig.DEBUG) Log.i(TAG, "Check complete date=$date state=$state")
        val today = date == now.toLocalDate()
        val day = if (today) "hari ini" else date.format(
            java.time.format.DateTimeFormatter.ofPattern("d MMMM yyyy", java.util.Locale.forLanguageTag("id")))
        when (state) {
            TodayState.FILLED -> {
                missedRepeats.remove(key)
                notifications.post(key, "Laporan $day sudah terkirim.",
                    "Tidak perlu mengisi lagi. Buka laporan untuk memeriksa isinya.", normal = today)
            }
            TodayState.LIBUR, TodayState.LEAVE -> {
                missedRepeats.remove(key)
                notifications.post(key, "Tidak perlu mengisi laporan $day.", "Periksa status di situs.")
            }
            TodayState.UNFILLED -> {
                if (today && now.toLocalTime() < LocalTime.of(23, 59)) {
                    startAlarm(key, now)
                } else {
                    missedRepeats.remove(key)
                    if (BuildConfig.DEBUG) Log.i(TAG, "Alarm suppressed date=$date reason=deadline_passed")
                    notifications.post(key, "Laporan $day belum terkirim.", "Periksa laporan di situs.")
                }
            }
            TodayState.UNKNOWN -> Unit
        }
    }

    @Suppress("DEPRECATION")
    private fun startAlarm(
        key: String,
        now: ZonedDateTime,
        title: String = "Laporan hari ini belum terkirim.",
        detail: String = "Buka situs dan kirim laporan sebelum 23.59 WIB.",
    ) {
        if (alarmState is AlarmState.Closed) return
        stopAlarm()
        val channel = notifications.alarmChannel()
        val isEmergency = key.startsWith("emergency/")
        if (!notifications.post(
                key = key,
                title = title,
                detail = detail,
                alarm = true,
                snoozeMinutes = reminderSettings.reminderSnoozeMinutes,
                allowSnooze = !isEmergency,
            )) {
            if (BuildConfig.DEBUG) Log.i(TAG, "Alarm suppressed date=${now.toLocalDate()} reason=notification_blocked")
            return
        }
        val maxRingMs = reminderSettings.reminderRingMinutes.coerceIn(1, 5) * 60_000L
        val duration = java.time.Duration.between(now, now.withHour(23).withMinute(59).withSecond(0).withNano(0))
            .toMillis().coerceIn(1, maxRingMs)
        val acquiredWakeLock = context.getSystemService(PowerManager::class.java)
            ?.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "oh-my-monev:reminder")
            ?.apply { acquire(duration) }
        val active = AlarmState.Ringing(key = key, wakeLock = acquiredWakeLock)
        alarmState = active
        active.job = scope.launch {
            var stoppedByReadiness = false
            try {
                val audio = context.getSystemService(android.media.AudioManager::class.java)
                val end = android.os.SystemClock.elapsedRealtime() + duration
                var firstCycle = true
                while (alarmState === active && android.os.SystemClock.elapsedRealtime() < end) {
                    if (!firstCycle && !FeatureReadiness.read(context).ready) {
                        stoppedByReadiness = true
                        break
                    }
                    val policy = manager?.currentInterruptionFilter ?: NotificationManager.INTERRUPTION_FILTER_ALL
                    val priorityCategories = runCatching { manager?.notificationPolicy?.priorityCategories ?: 0 }.getOrDefault(0)
                    val allowed = policy == NotificationManager.INTERRUPTION_FILTER_ALL ||
                        policy == NotificationManager.INTERRUPTION_FILTER_ALARMS ||
                        (policy == NotificationManager.INTERRUPTION_FILTER_PRIORITY &&
                            (priorityCategories and NotificationManager.Policy.PRIORITY_CATEGORY_ALARMS) != 0)
                    val sound = allowed && channel.sound != null &&
                        (audio?.getStreamVolume(android.media.AudioManager.STREAM_ALARM) ?: 0) > 0
                    val vibrate = allowed && channel.shouldVibrate() && vibrator?.hasVibrator() == true
                    if (sound) {
                        try {
                            active.ringtone = RingtoneManager.getRingtone(context, channel.sound)?.also {
                                it.audioAttributes = channel.audioAttributes
                                it.play()
                            }
                        } catch (_: RuntimeException) {
                            Log.w(TAG, "Alarm sound failed date=${now.toLocalDate()}")
                        }
                    }
                    var vibrationRequested = false
                    if (vibrate) {
                        try {
                            vibrator?.vibrate(VibrationEffect.createWaveform(longArrayOf(0, 500, 300, 500), -1),
                                android.media.AudioAttributes.Builder().setUsage(android.media.AudioAttributes.USAGE_ALARM).build())
                            vibrationRequested = true
                        } catch (_: RuntimeException) {
                            Log.w(TAG, "Alarm vibration failed date=${now.toLocalDate()}")
                        }
                    }
                    if (firstCycle) {
                        val date = now.toLocalDate()
                        if (BuildConfig.DEBUG) when {
                            active.ringtone != null || vibrationRequested ->
                                Log.i(TAG, "Alarm started date=$date sound=${active.ringtone != null} vibration=$vibrationRequested")
                            !allowed -> Log.i(TAG, "Alarm suppressed date=$date reason=interruption_filter")
                            else -> Log.i(TAG, "Alarm suppressed date=$date reason=no_enabled_output")
                        }
                        firstCycle = false
                    }
                    delay((end - android.os.SystemClock.elapsedRealtime()).coerceIn(1, 4_000))
                    active.ringtone?.stop()
                    active.ringtone = null
                    vibrator?.cancel()
                }
            } finally {
                if (alarmState === active) {
                    active.job = null
                    val timedOut = !stoppedByReadiness
                    stopAlarm(cancelNotification = !timedOut)
                    if (timedOut) {
                        notifications.post(
                            key,
                            title,
                            detail,
                            normal = true,
                        )
                        if (!isEmergency) {
                            val repeatLimit = reminderSettings.reminderRepeatLimit
                            val used = missedRepeats.getOrDefault(key, 0)
                            val canRepeat = repeatLimit < 0 || used < repeatLimit
                            val nextAt = System.currentTimeMillis() + reminderSettings.reminderSnoozeMinutes * 60_000L
                            val deadlineMs = now.withHour(23).withMinute(59).withSecond(0).withNano(0).toInstant().toEpochMilli()
                            if (canRepeat && nextAt < deadlineMs) {
                                missedRepeats[key] = used + 1
                                save(key, nextAt)
                                requestCheck()
                            }
                        }
                    }
                }
            }
        }
    }

    private fun stopAlarm(cancelNotification: Boolean = true, closing: Boolean = false) {
        val active = alarmState as? AlarmState.Ringing
        alarmState = when {
            closing || alarmState is AlarmState.Closed -> AlarmState.Closed
            else -> AlarmState.Idle
        }
        if (active == null) return
        active.job?.cancel()
        active.job = null
        active.ringtone?.stop()
        active.ringtone = null
        vibrator?.cancel()
        active.wakeLock?.let { if (it.isHeld) it.release() }
        active.wakeLock = null
        if (cancelNotification) notifications.cancel(active.key)
    }

    private fun stopListening() {
        if (listening) runCatching { network?.unregisterNetworkCallback(callback) }
        listening = false
        online = false
    }

    fun close() {
        stopListening()
        stopAlarm(cancelNotification = true, closing = true)
        scope.cancel()
    }

    private fun due(key: String) = preferences.getLong(key, DONE)
    private fun save(key: String, due: Long) = preferences.edit().putLong(key, due).apply()

    companion object {
        const val ACTION_EMERGENCY_FAIL_ALARM = "emergency_fail_alarm"
        private const val DONE = -1L
        private const val UNBOUND = "@unbound"
        private const val TAG = "MonevReminder"
        private fun store(context: Context) = context.getSharedPreferences("reminder_checks", Context.MODE_PRIVATE)

        fun triggerEmergencyFailAlarm(context: Context, dateIso: String) {
            val intent = Intent(context, GuardService::class.java)
                .setAction(ACTION_EMERGENCY_FAIL_ALARM)
                .setData(android.net.Uri.fromParts("monev-reminder", "emergency/$dateIso", null))
            runCatching {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                    context.startForegroundService(intent)
                } else {
                    context.startService(intent)
                }
            }
        }

        fun enqueue(context: Context, account: String?, date: LocalDate) {
            val store = store(context)
            val key = "${account ?: UNBOUND}/$date"
            if (store.contains(key) || store.getLong("$UNBOUND/$date", DONE) >= 0) return
            if (store.edit().putLong(key, 0).commit()) {
                val reason = if (account == null) "resolve_account" else "scheduled"
                if (BuildConfig.DEBUG) Log.i(TAG, "Check queued date=$date reason=$reason")
            } else {
                Log.w(TAG, "Check failed date=$date reason=queue_write")
            }
        }

        fun hasPending(context: Context) = store(context).all.values.any { it is Long && it >= 0 }

        fun clear(context: Context) {
            val store = store(context)
            store.all.keys.forEach { ReminderNotifications(context).cancel(it) }
            store.edit().clear().commit()
        }

        fun stopFromActivity(context: Context, key: String) {
            context.startService(Intent(context, GuardService::class.java).setAction("stop")
                .setData(android.net.Uri.fromParts("monev-reminder", key, null)))
        }
    }
}
