<div align="center">

<picture>
  <source media="(prefers-color-scheme: dark)" srcset="assets/banner-dark.svg" />
  <source media="(prefers-color-scheme: light)" srcset="assets/banner-light.svg" />
  <img src="assets/banner-light.svg" alt="oh my monev" width="500" />
</picture>

<h3>Pengingat dan pengisian darurat laporan harian MagangHub</h3>

<p>
  <a href="https://github.com/AKARandy/oh-my-monev/releases/latest">
    <img src="https://img.shields.io/badge/Download_APK-Rilis_Terbaru-0A6BFF?style=for-the-badge&logo=android&logoColor=white" alt="Download APK Rilis Terbaru" />
  </a>
</p>

<!-- <p>
  <a href="https://github.com/AKARandy/oh-my-monev/releases/tag/dev">Dev build</a> (untuk debugging)
</p> -->

<p>
  <a href="#tampilan">Tampilan</a> |
  <a href="#mode-pengisian-darurat">Mode pengisian</a> |
  <a href="#kendali-dan-keamanan">Keamanan</a> |
  <a href="#build">Build</a> |
  <a href="README.en.md">English</a>
</p>

<p>
  <a href="https://github.com/AKARandy/oh-my-monev/releases/latest"><img src="https://img.shields.io/github/v/release/AKARandy/oh-my-monev?style=flat-square&label=release&color=0A6BFF" alt="Release" /></a>
  <a href="https://github.com/AKARandy/oh-my-monev/releases"><img src="https://img.shields.io/github/downloads/AKARandy/oh-my-monev/total?style=flat-square&color=1B5E20" alt="Downloads" /></a>
  <a href="https://github.com/AKARandy/oh-my-monev/releases/latest"><img src="https://img.shields.io/badge/Android-8.0%2B%20(ARM64)-3DDC84?style=flat-square&logo=android&logoColor=white" alt="Android 8.0+ ARM64" /></a>
  <a href="https://github.com/AKARandy/oh-my-monev/actions/workflows/build.yml"><img src="https://img.shields.io/github/actions/workflow/status/AKARandy/oh-my-monev/build.yml?branch=main&style=flat-square&label=build" alt="Build" /></a>
  <a href="LICENSE"><img src="https://img.shields.io/github/license/AKARandy/oh-my-monev?style=flat-square" alt="License" /></a>
</p>

</div>

---

**oh my monev** membantu peserta MagangHub (Kemnaker) menjaga laporan harian di [monev.maganghub.kemnaker.go.id](https://monev.maganghub.kemnaker.go.id). Jika laporan belum terkirim sebelum pukul `23:59 WIB`, uang saku hari itu hangus, sehingga aplikasi ini mengingatkan tepat waktu dan menyiapkan pengisian darurat otomatis.

- **Alarm absen:** berbunyi pada jam pilihan kamu (default `20:00 WIB`) jika laporan hari ini belum terkirim
- **Pengisian darurat:** mengisi dan mengirim formulir otomatis (default `22:30 WIB`) memakai salah satu dari 3 mode: **Template**, **Laporan sebelumnya**, atau **AI** (offline di perangkat)
- **Verifikasi ketat:** memeriksa panjang tiap bagian (`100` sampai `5.000` karakter), membaca ulang isi formulir, lalu memastikan pengiriman lewat API Monev
- **Penjaga sesi & pembaruan:** memeriksa sesi di latar belakang tiap 8 jam, mencoba ulang otomatis hingga 3 kali saat gagal koneksi, dan bisa melakukan update langsung dari dalam aplikasi

## Tampilan

Diambil langsung dari hp asli

<table>
  <tr>
    <th width="50%">Beranda</th>
    <th width="50%">Automasi</th>
  </tr>
  <tr>
    <td align="center"><img src="screenshots/beranda.jpg" alt="Beranda oh my monev" width="280" /></td>
    <td align="center"><img src="screenshots/automasi.jpg" alt="Automasi oh my monev" width="280" /></td>
  </tr>
  <tr>
    <td>Status laporan hari ini, Preview pengisian darurat, dan jadwal alarm berikutnya</td>
    <td>Sakelar utama, Alarm absen, dan Pengisian darurat lengkap dengan badge mode</td>
  </tr>
</table>

## Mode pengisian darurat

| Mode | Cara kerja | Kebutuhan | Catatan |
| :--- | :--- | :--- | :--- |
| **Template** | Mengisi dari template buatan Anda | Atur template di editor **Pengisian darurat** | Paling aman dan konsisten |
| **Laporan sebelumnya** | Menyalin persis laporan hari kerja terakhir berstatus **Hadir** | Minimal satu laporan **Hadir** sebelumnya | Tidak mengubah kalimat sumber |
| **AI (eksperimental)** | Menulis ulang aktivitas laporan sebelumnya secara offline | Unduh model offline satu kali (~499 MB, bisa hapus kapan saja) | Makna dapat berubah, beresiko |

## Kendali dan keamanan

- Bukan layanan resmi Kemnaker atau MagangHub; aplikasi memakai akun dan sesi Anda sendiri, dan isi laporan tetap menjadi tanggung jawab Anda
- Token akses dienkripsi dengan Android Keystore sebelum disimpan di perangkat
- Semua percobaan tercatat rapi di tab **Log** (terkirim, sudah diisi di luar aplikasi, libur/cuti, atau gagal beserta penyebabnya)
- Pembaruan APK dalam aplikasi memverifikasi checksum SHA-256 sebelum pemasangan
- Tekan lama ikon aplikasi lalu pilih **Diagnostik** untuk mengekspor log ZIP di proses terpisah tanpa membuka aplikasi utama

## Struktur

- `:core`: logika Kotlin murni (validasi panjang teks, pembuat draf, penghitung jadwal, parser update)
- `:app`: aplikasi Android (layar Jetpack Compose, pengendali WebView, alarm, layanan latar depan)
- `specs/`: spesifikasi formal TLA+ untuk verifikasi mesin status inti
- `docs/`: aturan situs Monev (`docs/monev-logic.md`) dan catatan teknis

## Build

Memerlukan JDK 21, Gradle 8.10.2, dan Android SDK (`compileSdk 35`) yang ditulis di `local.properties`.

```bash
gradle :core:test          # tes logika inti (tanpa Android SDK)
gradle :app:assembleDebug  # bangun APK debug
```

<details>
<summary>Cara kerja teknis: sesi, jadwal, dan pengiriman</summary>

- **Sesi & keep-alive:** Anda masuk melalui WebView di tab **Sesi**. Aplikasi mengenkripsi token dengan Android Keystore, lalu menjalankan `SessionKeepAliveWorker` setiap 8 jam untuk memperbarui sesi dan memberi notifikasi lebih awal jika sesi habis.
- **Jadwal & coba ulang:** `AlarmManager` menjadwalkan **Alarm absen** dan **Pengisian darurat** mengikuti hari kerja profil Monev (WIB). Saat pengisian darurat berjalan, layanan latar depan melewati hari libur, cuti, atau laporan yang sudah diisi di luar aplikasi (`ALREADY_FILLED`), dan menjadwalkan coba ulang hingga 3 kali sebelum `23:59 WIB` bila koneksi bermasalah.
- **Pengisian & konfirmasi:** mesin meminta lokasi perangkat terlebih dahulu (dengan fallback perkiraan lokasi IP), mengisi kolom aktivitas, pelajaran, dan kendala lewat JavaScript, membaca kembali ketiga kolom (`100` sampai `5.000` karakter), mencentang pernyataan, menekan **Simpan dan Kirim**, lalu memverifikasi laporan langsung lewat API Monev sebelum menandai berhasil di tab **Log**.

Kode terkait: [penjadwalan](app/src/main/java/id/ohmymonev/android/schedule/AlarmScheduler.kt), [penjaga sesi](app/src/main/java/id/ohmymonev/android/schedule/SessionKeepAliveWorker.kt), [penyusunan draf](app/src/main/java/id/ohmymonev/android/engine/PreparedReportService.kt), [pengisian formulir](app/src/main/java/id/ohmymonev/android/engine/WebViewEngine.kt), [konfirmasi pengiriman](app/src/main/java/id/ohmymonev/android/engine/EngineAutoFillDelegate.kt), dan [pembaruan aplikasi](app/src/main/java/id/ohmymonev/android/data/AppUpdateController.kt).

</details>
