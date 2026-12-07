<div align="center">

<picture>
  <source media="(prefers-color-scheme: dark)" srcset="assets/banner-dark.svg" />
  <source media="(prefers-color-scheme: light)" srcset="assets/banner-light.svg" />
  <img src="assets/banner-light.svg" alt="oh my monev" width="500" />
</picture>

<h3>Daily attendance reminder and emergency submitter for MagangHub</h3>

<p>
  <a href="https://github.com/AKARandy/oh-my-monev/releases/latest">
    <img src="https://img.shields.io/badge/Download_APK-Latest_Release-0A6BFF?style=for-the-badge&logo=android&logoColor=white" alt="Download APK Latest Release" />
  </a>
</p>

<p>
  <a href="https://github.com/AKARandy/oh-my-monev/releases/tag/dev">Dev build</a> (for debugging)
</p>

<p>
  <a href="#screenshots">Screenshots</a> |
  <a href="#emergency-fill-modes">Fill modes</a> |
  <a href="#control-and-safety">Safety</a> |
  <a href="#build">Build</a> |
  <a href="README.md">Bahasa Indonesia</a>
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

**oh my monev** helps MagangHub interns (Kemnaker, Indonesia) keep their daily attendance on [monev.maganghub.kemnaker.go.id](https://monev.maganghub.kemnaker.go.id). Participants who miss the `23:59 WIB` cutoff lose that day's allowance, so the app reminds you on schedule and runs emergency auto-submission when needed.

- **Attendance alarm:** rings at your chosen time (default `20:00 WIB`) if today's report is still missing, staying exact even when the phone is idle
- **Emergency submission:** fills and submits the form automatically (default `22:30 WIB`) using one of 3 modes: **Template**, **Laporan sebelumnya** (previous report), or **AI** (offline on device)
- **Strict verification:** checks text length (`100` to `5,000` characters per section), reads back all form fields, and confirms the submission via the Monev API
- **Session guard & updates:** checks session status every 8 hours in the background, retries up to 3 times on transient errors, and provides an in-app APK updater with SHA-256 verification

## Screenshots

Captured directly from a real phone.

<table>
  <tr>
    <th width="50%">Beranda (Home)</th>
    <th width="50%">Automasi (Automation)</th>
  </tr>
  <tr>
    <td align="center"><img src="screenshots/beranda.jpg" alt="Beranda oh my monev" width="280" /></td>
    <td align="center"><img src="screenshots/automasi.jpg" alt="Automasi oh my monev" width="280" /></td>
  </tr>
  <tr>
    <td>Today's report status, emergency fill Preview, and next alarm schedule</td>
    <td>Master switch, attendance alarm, and emergency fill card with active mode badge</td>
  </tr>
</table>

## Emergency fill modes

| Mode | How it works | Requirement | Notes |
| :--- | :--- | :--- | :--- |
| **Template** | Fills from your saved template and replaces `{tanggal}` automatically | Set up a template inside the **Pengisian darurat** editor | Safest and most consistent |
| **Laporan sebelumnya** | Copies your latest workday report marked **Hadir** verbatim | At least one prior **Hadir** report | Keeps original text unchanged |
| **AI (experimental)** | Rewrites the previous report's activities offline (verb rules + IndoT5 ONNX) | One-time offline model download (~499 MB, removable anytime) | Meaning can change; check **Preview** on Home before enabling |

## Control and safety

- Not an official Kemnaker or MagangHub service; the app uses your own account and session, and you remain responsible for submitted content
- Access tokens are encrypted with Android Keystore before being saved on your device
- Every attempt is recorded in the **Log** tab (submitted, already filled outside the app, holiday/leave, or failure details)
- The in-app updater verifies SHA-256 checksums before launching installation
- Long-press the app icon and select **Diagnostik** to export a diagnostic ZIP in an isolated process without opening the main app

## Structure

- `:core`: pure Kotlin logic (length validation, draft generation, schedule calculation, update parsing)
- `:app`: Android app (Jetpack Compose UI, WebView engine, alarms, foreground service)
- `specs/`: TLA+ formal specifications verifying core state machines
- `docs/`: Monev website rules (`docs/monev-logic.md`) and technical notes

## Build

Requires JDK 21, Gradle 8.10.2, and Android SDK (`compileSdk 35`) configured in `local.properties`.

```bash
gradle :core:test          # pure logic tests (no Android SDK required)
gradle :app:assembleDebug  # build debug APK
```

<details>
<summary>Technical details: session, scheduling, and submission</summary>

- **Session & keep-alive:** you sign in through the WebView in the **Sesi** tab. The app encrypts the token with Android Keystore and runs `SessionKeepAliveWorker` every 8 hours to keep the session fresh and warn early if login expires.
- **Scheduling & retries:** `AlarmManager` schedules the attendance alarm and **Pengisian darurat** on your Monev profile workdays (WIB). When triggered, the foreground service skips holidays, leave days, or reports already submitted externally (`ALREADY_FILLED`), and schedules up to 3 retries before `23:59 WIB` on transient failures.
- **Filling & confirmation:** the engine requests device location first (falling back to IP geolocation), fills activities, lessons learned, and obstacles via JavaScript, reads back all three fields (`100` to `5,000` characters), checks the declaration box, clicks **Simpan dan Kirim**, and verifies the report through the Monev API before marking success in **Log**.

Source code: [scheduling](app/src/main/java/id/ohmymonev/android/schedule/AlarmScheduler.kt), [session keep-alive](app/src/main/java/id/ohmymonev/android/schedule/SessionKeepAliveWorker.kt), [draft preparation](app/src/main/java/id/ohmymonev/android/engine/PreparedReportService.kt), [form filling](app/src/main/java/id/ohmymonev/android/engine/WebViewEngine.kt), [submission confirmation](app/src/main/java/id/ohmymonev/android/engine/EngineAutoFillDelegate.kt), and [in-app updater](app/src/main/java/id/ohmymonev/android/data/AppUpdateController.kt).

</details>
