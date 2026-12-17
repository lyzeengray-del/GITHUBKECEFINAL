# NOVA TOUCH BY LVNG

**NOVA TOUCH** adalah aplikasi Android Game Space & Game Control native (Kotlin + Jetpack Compose) dengan tema Dark Purple Gaming, floating overlay, sistem macro **3-titik Hold-to-Repeat**, touch mapping, sensitivity profiles, integrasi Shizuku, telemetry performa real-time, Diagnostics Center, serta Backup & Restore JSON.

---

## Arsitektur Modul

- `com.example.model` — Model domain (Macro 3-titik, Touch Layout, Sensitivity, Crosshair, Telemetry, Shizuku, Diagnostics).
- `com.example.data` — Room Database (`NovaDatabase`, `NovaDaos`, `NovaEntities`) & DataStore Preferences (`PreferencesRepository`).
- `com.example.game` — Game Library (`GameLibraryRepository`), membaca aplikasi terpasang & meluncurkan game dengan histori bermain terakhir.
- `com.example.overlay` — Foreground Service (`NovaOverlayService`) & custom Views (`FloatingBubbleView`, panel futuristik `ChamferedPanelContainer`, `SegmentedTelemetryGaugeView`, `FloatingMacroButtonView`, `CrosshairOverlayView`).
- `com.example.macro` — Macro Engine (`MacroEngine`, `MacroRepository`) dengan koordinat ternormalisasi `(X, Y)` dan durasi `Z × 100 ms`, serta mekanisme **Press & Hold-to-Repeat**.
- `com.example.mapping` — Touch Mapping layout & button binding (`TouchMappingRepository`).
- `com.example.sensitivity` — Manajemen profil sensitivitas (`SensitivityRepository`).
- `com.example.shizuku` — Integrasi `dev.rikka.shizuku` (`ShizukuManager`, `INovaShizukuService.aidl`, `NovaShizukuUserService`).
- `com.example.input` — `NovaAccessibilityService` (opsional dengan persetujuan eksplisit pengguna).
- `com.example.monitor` — Pengukuran real FPS (`Choreographer`), RAM (`ActivityManager`), CPU (`/proc/stat` atau sysfs CPU freq), dan RAM cleaner resmi Android.
- `com.example.diagnostics` — Diagnostics Center (`DiagnosticsManager`) & persisted error log.
- `com.example.backup` — Export, Import, Restore, dan Delete konfigurasi dalam format JSON tervalidasi (`BackupRepository`).

---

## Panduan Instalasi & Build

1. Buka folder proyek di **Android Studio** (AGP 9.x, JDK 17/21, `minSdk = 26`, `targetSdk = 36`).
2. Jalankan build debug:
   ```bash
   ./gradlew assembleDebug
   ```
3. Jalankan unit & Robolectric integration test:
   ```bash
   ./gradlew :app:testDebugUnitTest
   ```
4. APK debug berada di `app/build/outputs/apk/debug/app-debug.apk`.

---

## Panduan Konfigurasi Shizuku (Android 11+)

1. Pasang aplikasi **Shizuku** resmi di perangkat Anda.
2. Buka **Pengaturan > Tentang Ponsel**, ketuk *Build Number* 7x untuk mengaktifkan **Opsi Developer**.
3. Masuk ke **Opsi Developer**, aktifkan **USB Debugging** dan **Wireless Debugging**.
4. Buka aplikasi **Shizuku > Pairing**, lalu masukkan kode pairing 6 digit pada notifikasi Wireless Debugging.
5. Tekan **Start** di aplikasi Shizuku sampai layanan berstatus berjalan.
6. Buka **NOVA TOUCH > Setelan > Status Shizuku > Minta Izin**, lalu izinkan akses untuk NOVA TOUCH.
7. Alternatif tanpa Shizuku: aktifkan **NOVA TOUCH Input Engine** di **Setelan > Aksesibilitas**.

---

## Batasan Teknis OS Android

- **Macro & Touch Injection**: Eksekusi sentuhan lintas-aplikasi ditolak secara ketat jika baik **Shizuku** maupun **Accessibility Service** belum diizinkan. Implementasi memakai single-pointer dispatch per titik.
- **FPS & CPU Monitoring**: FPS diukur dari `Choreographer` saat collector aktif (menampilkan `--`/`N/A` jika tidak tersedia). CPU membaca `/proc/stat` atau rasio frekuensi `sysfs`, atau menampilkan `Dibatasi OS` jika diblokir SELinux.
- **Resolusi Layar**: Mengubah skala resolusi sistem (`wm size`) hanya dijalankan apabila `Shizuku UserService` terhubung. Tanpa itu, aplikasi menyimpan pilihan sebagai profil saja.
- **Sensitivity**: Parameter response diterapkan di kontrol NOVA TOUCH; preset ADS/Scope bersifat rekomendasi karena aplikasi lain mengunci sensitivitas internalnya masing-masing.
