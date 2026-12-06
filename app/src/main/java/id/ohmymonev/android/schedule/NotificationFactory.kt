package id.ohmymonev.android.schedule

import android.Manifest
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.media.AudioAttributes
import android.media.RingtoneManager
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import id.ohmymonev.android.MainActivity

/**
 * Pabrik notifikasi: 3 kanal + tingkat importance sesuai tangga malam (D4).
 * Semua teks pengguna bahasa Indonesia. Dependensi: androidx.core (lead).
 */
class NotificationFactory(private val context: Context) {

    // ------------------------------------------------------------------ kanal

    fun ensureChannels() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
        val manager = context.getSystemService(NotificationManager::class.java) ?: return

        val reminder = NotificationChannel(
            CHANNEL_REMINDER,
            "Pengingat laporan",
            NotificationManager.IMPORTANCE_DEFAULT,
        ).apply { description = "Pengingat lembut: cek laporan MagangHub hari ini" }

        val autofill = NotificationChannel(
            CHANNEL_AUTOFILL,
            "Pengisian darurat",
            NotificationManager.IMPORTANCE_LOW,
        ).apply { description = "Notifikasi layar depan (foreground service) saat mesin mengisi laporan" }

        val escalation = NotificationChannel(
            CHANNEL_ESCALATION,
            "Eskalasi malam terakhir",
            NotificationManager.IMPORTANCE_HIGH,
        ).apply {
            description = "Peringatan keras sebelum tengah malam; laporan terlewat = stipend hilang"
            setSound(
                RingtoneManager.getDefaultUri(RingtoneManager.TYPE_NOTIFICATION),
                AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_NOTIFICATION)
                    .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                    .build(),
            )
            enableVibration(true)
        }
        val guard = NotificationChannel(
            CHANNEL_GUARD,
            "Penjaga otomatisasi",
            NotificationManager.IMPORTANCE_MIN,
        ).apply {
            description = "Notifikasi tetap: bukti alarm otomatis menyala. Aman untuk disembunyikan."
            setShowBadge(false)
        }
        manager.createNotificationChannels(listOf(reminder, autofill, escalation, guard))
    }

    // -------------------------------------------------------------- izin aman

    /** POST_NOTIFICATIONS aman: cek runtime (API 33+) sebelum notify. */
    fun canPostNotifications(): Boolean {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) return true
        return ContextCompat.checkSelfPermission(
            context,
            Manifest.permission.POST_NOTIFICATIONS,
        ) == PackageManager.PERMISSION_GRANTED
    }

    // ------------------------------------------------------------- notifikasi

    /** Notifikasi informasi netral: hanya boleh menyatakan fakta yang benar-benar diketahui pemanggil. */
    fun info(title: String, text: String): Notification =
        builder(CHANNEL_REMINDER)
            .setContentTitle(title)
            .setContentText(text)
            .setStyle(NotificationCompat.BigTextStyle().bigText(text))
            .setPriority(NotificationCompat.PRIORITY_DEFAULT)
            .build()

    /** Notifikasi penjaga (permanen): bukti status otomatisasi. Tanpa suara, tanpa badge. */
    fun guard(
        nextFireISO: String?,
        feature: String = "Jadwal",
        error: String? = null,
        today: java.time.LocalDate = java.time.LocalDate.now(WIB_OFFSET),
    ): Notification {
        val (title, text) = when {
            error != null -> "Periksa alarm" to error
            nextFireISO != null -> "$feature berikutnya" to formatFire(nextFireISO, today)
            else -> "Tidak ada jadwal aktif" to
                "Periksa pilihan fitur dan hari di tab Automasi."
        }
        return builder(CHANNEL_GUARD)
            .setContentTitle(title)
            .setContentText(text)
            .setStyle(NotificationCompat.BigTextStyle().bigText(text))
            .setOngoing(true)
            .setAutoCancel(false)
            .setPriority(NotificationCompat.PRIORITY_MIN)
            .build()
    }

    private fun formatFire(nextFireISO: String, today: java.time.LocalDate): String = try {
        val zoned = java.time.OffsetDateTime.parse(nextFireISO)
            .atZoneSameInstant(WIB_OFFSET)
        if (zoned.toLocalDate() == today) {
            "Hari ini, " + zoned.format(java.time.format.DateTimeFormatter.ofPattern("HH.mm", ID_LOCALE)) + " WIB"
        } else {
            zoned.format(java.time.format.DateTimeFormatter.ofPattern("EEEE, d MMMM '·' HH.mm", ID_LOCALE)) + " WIB"
        }
    } catch (_: Exception) {
        nextFireISO
    }

    /** Peringatan bersyarat: hanya berlaku kalau laporan memang belum terkirim. */
    fun escalation(metadata: String? = null): Notification {
        val openApp = PendingIntent.getActivity(
            context,
            REQUEST_OPEN_APP,
            Intent(context, MainActivity::class.java),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        return builder(CHANNEL_ESCALATION)
            .setContentTitle("Cek: laporan malam ini sudah terkirim?")
            .setContentText("Kalau belum, kirim sekarang sebelum 23.59 WIB. Kalau sudah, abaikan pesan ini.")
            .setStyle(NotificationCompat.BigTextStyle().bigText(listOf(
                "Kalau belum, kirim sekarang sebelum 23.59 WIB. Kalau sudah, abaikan pesan ini.",
                metadata?.takeIf { it.isNotBlank() },
            ).filterNotNull().joinToString("\n")))
            .setCategory(NotificationCompat.CATEGORY_ALARM)
            .setFullScreenIntent(openApp, true)
            .setContentIntent(openApp)
            .setPriority(NotificationCompat.PRIORITY_MAX)
            .build()
    }

    /** Notifikasi layar depan untuk AutoFillService. */
    fun autofillProgress(): Notification =
        builder(CHANNEL_AUTOFILL)
            .setOngoing(true)
            .setContentTitle("Mengisi laporan…")
            .setContentText("Mesin sedang mengisi laporan MagangHub. Jangan tutup aplikasi.")
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .build()

    /** Peringatan saat sesi login Monev berakhir agar pengguna masuk ulang di tab Sesi. */
    fun sessionExpired(): Notification {
        val text = "Ketuk untuk login kembali di tab Sesi agar jadwal tetap berjalan"
        val openSession = PendingIntent.getActivity(
            context,
            REQUEST_OPEN_SESSION,
            Intent(context, MainActivity::class.java)
                .putExtra(EXTRA_OPEN_TAB, TAB_SESSION_EXTRA)
                .addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        return builder(CHANNEL_REMINDER)
            .setContentTitle("Sesi Monev berakhir")
            .setContentText(text)
            .setStyle(NotificationCompat.BigTextStyle().bigText(text))
            .setContentIntent(openSession)
            .setPriority(NotificationCompat.PRIORITY_DEFAULT)
            .build()
    }

    // ------------------------------------------------------------- internal

    private fun builder(channelId: String): NotificationCompat.Builder =
        NotificationCompat.Builder(context, channelId)
            .setSmallIcon(id.ohmymonev.android.R.drawable.ic_launcher_foreground)
            .setAutoCancel(true)
            .setContentIntent(launchApp())

    private fun launchApp(): PendingIntent = PendingIntent.getActivity(
        context,
        REQUEST_OPEN_APP,
        Intent(context, MainActivity::class.java),
        PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
    )

    companion object {
        private val WIB_OFFSET = java.time.ZoneOffset.ofHours(7)
        private val ID_LOCALE = java.util.Locale.forLanguageTag("id-ID")

        const val CHANNEL_REMINDER = "reminder"
        const val CHANNEL_AUTOFILL = "autofill"
        const val CHANNEL_ESCALATION = "escalation"
        const val CHANNEL_GUARD = "guard"

        const val NOTIF_ID_REMINDER = 2001
        const val NOTIF_ID_AUTOFILL = 2002 // juga ID startForeground layanan
        const val NOTIF_ID_ESCALATION = 2003
        const val NOTIF_ID_GUARD = 2004
        const val NOTIF_ID_SESSION_EXPIRED = 2005

        const val EXTRA_OPEN_TAB = "open_tab"
        const val TAB_SESSION_EXTRA = "session"

        private const val REQUEST_OPEN_APP = 3001
        private const val REQUEST_OPEN_SESSION = 3002

        fun notifySessionExpired(context: Context) {
            val factory = NotificationFactory(context)
            factory.ensureChannels()
            if (factory.canPostNotifications()) {
                NotificationManagerCompat.from(context).notify(NOTIF_ID_SESSION_EXPIRED, factory.sessionExpired())
            }
            id.ohmymonev.android.data.ActionLog.record(context, "session.expired.notified")
        }

        fun cancelSessionExpired(context: Context) {
            NotificationManagerCompat.from(context).cancel(NOTIF_ID_SESSION_EXPIRED)
        }
    }
}
