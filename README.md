# SmoothPlayer

Video player Android dengan interpolasi gerak (MEMC) real-time. Decoding memakai libmpv
(hardware, otomatis pindah ke software), interpolasi memakai engine Rust di GPU.

## Sudah ada (tahap 1)
- **Putar:** lompat akurat/cepat, maju-mundur per frame, 0.25x–4x, A-B repeat, bab, lanjut dari posisi terakhir.
- **Audio:** pilih trek, geser suara (lip-sync), boost sampai 300%, downmix dengan dialog diperjelas,
  jeda saat ada telepon / headset dicabut, tombol headset.
- **Subtitle:** ASS/SSA, SRT, VTT, PGS, VobSub; dua subtitle sekaligus, delay, ukuran, posisi,
  warna, encoding, font sendiri.
- **Layar:** rasio aspek, zoom dan geser, putar, cermin, area poni, PiP, screenshot, HDR ke SDR.
- **Gestur:** kecerahan (kiri), volume (kanan), geser untuk lompat, ketuk ganda, tahan untuk 2x, kunci layar.
- **Lain:** buka URL (HTTP, HLS, DASH, RTSP) dengan header kustom, statistik, bagikan log.

## Belum ada
- Tahap 2: pustaka video, putar di latar belakang dengan notifikasi, brankas, jalur SurfaceView langsung.
- Tahap 3: SMB/WebDAV/NFS, DLNA, unduhan offline, Chromecast, Android TV, ponsel lipat,
  audio passthrough, Spatial Audio.
- Tidak bisa bersama interpolasi: DRM Widevine L1, output HDR/Dolby Vision asli.

## Mendapatkan APK
Tab **Actions** → **Build APK** → unduh **SmoothPlayer-apk** (arm64, Android 8+, OpenGL ES 3.1).
Kalau gagal dipasang di atas versi lama, uninstall dulu (kunci debug berbeda tiap build).

Build sendiri (Rust, Android SDK + NDK, JDK 17, Gradle 8.14):

    export ANDROID_NDK_HOME=/path/ke/ndk
    ./build-rust.sh && gradle assembleDebug

## Susunan kode
| File | Isi |
|---|---|
| `rust/` | engine interpolasi (shader GPU) |
| `.../Mpv.java` | decoding, audio, subtitle lewat libmpv |
| `.../PlayerView.java` | gambar ke layar lewat engine |
| `.../MainActivity.java`, `Controls`, `Menus`, `Gestures` | antarmuka |
| `.../Integration.java` | audio focus, tombol headset, PiP |
| `ci/smoke.sh` | uji jalan di emulator |

Aplikasi memakai [libmpv-android](https://github.com/jarnedemeulemeester/libmpv-android), sehingga
kalau APK ini dibagikan ke orang lain, berlaku lisensi GPL-3.0 (kode sumbernya harus ikut tersedia).
