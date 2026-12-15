package id.ohmymonev.core.schedule

import java.time.DayOfWeek
import java.time.LocalTime

/**
 * Konfigurasi tangga jadwal malam. Harga kegagalannya permanen:
 * laporan harian yang terlewat = stipend hari itu hilang, titik.
 * Semua waktu adalah jam dinding lokal WIB (Asia/Jakarta, tanpa DST).
 *
 * Dua fitur saja: Pengingat, dan Pengisian darurat — satu-satunya fitur isi
 * otomatis, dan selalu mengisi lalu mengirim.
 */
data class ScheduleSettings(
    /** Alarm pengingat "laporan belum diisi". Default 20:00. */
    val reminderTime: LocalTime = LocalTime.of(20, 0),

    /** Alarm pengisian darurat. Default 22:30. */
    val escalationTime: LocalTime = LocalTime.of(22, 30),

    val reminderDays: Set<DayOfWeek> = DayOfWeek.entries.toSet(),
    val escalationDays: Set<DayOfWeek> = DayOfWeek.entries.toSet(),

    /** Pengaturan otomatis: kalau mati, tidak ada alarm otomatis sama sekali. */
    val masterEnabled: Boolean = true,

    /** Pengingat malam boleh menyala? */
    val reminderEnabled: Boolean = true,

    /** Pengisian darurat boleh jalan? Selalu isi lalu kirim. */
    val escalationEnabled: Boolean = false,

    /** Sumber isian pengisian darurat: templat pengguna, laporan hari kerja sebelumnya, atau lanjutan otomatis (eksperimen). Wajib pilih satu. */
    val escalationSource: ContentSource = ContentSource.PREVIOUS_REPORT,

    /** Durasi tunda (snooze) alarm absen dalam menit: 5, 10, 15, atau 30. */
    val reminderSnoozeMinutes: Int = 5,

    /** Durasi maksimum dering alarm absen dalam menit: 1, 3, atau 5. */
    val reminderRingMinutes: Int = 5,

    /** Batas pengulangan otomatis jika alarm terlewat: 0 (Tidak), 1, 2, atau -1 (Terus). */
    val reminderRepeatLimit: Int = 2,

    /** Batas percobaan ulang pengisian darurat: 0 (Tidak), 2, 4, atau -1 (Terus). */
    val escalationRetryLimit: Int = 2,

    /** Jeda antar percobaan ulang pengisian darurat dalam menit: 5, 10, 15, atau 30. */
    val escalationRetryIntervalMinutes: Int = 10,

    /** Cadangan jika mode AI gagal membuat atau memvalidasi draf. */
    val escalationAiFallback: AiFallback = AiFallback.NONE,

    /** Bunyikan alarm keras jika semua percobaan pengisian darurat gagal sebelum 23:59. */
    val escalationAlarmOnFail: Boolean = true,
) {
    enum class ContentSource { TEMPLATE, PREVIOUS_REPORT, AUTOMATIC }
    enum class AiFallback { NONE, PREVIOUS_REPORT, TEMPLATE }
}
