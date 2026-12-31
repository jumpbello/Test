# SmoothPlayer

Video player Android dengan interpolasi gerak (MEMC) real-time, seperti SVPlayer versi sederhana.
Engine-nya ditulis dengan Rust (OpenGL ES 3.1, tanpa crate tambahan), aplikasinya Java tanpa library tambahan.

**Status: versi awal.** Engine sudah diuji di Linux dengan video sintetis. APK belum pernah
di-build maupun dicoba di HP.

## Mendapatkan APK

**Lewat GitHub (tanpa Android Studio):**
1. Buat repository baru, masukkan seluruh isi folder ini (termasuk folder `.github`).
2. Buka tab **Actions** → **Build APK**, tunggu sampai selesai.
3. Unduh artifact **SmoothPlayer-apk**, ekstrak, lalu pasang `app-debug.apk`.

**Di komputer sendiri:** pasang Rust (rustup), Android SDK + NDK, JDK 17, Gradle 8.14, lalu:

    export ANDROID_NDK_HOME=/path/ke/ndk
    ./build-rust.sh
    gradle assembleDebug

Kalau build baru gagal dipasang di atas build lama, uninstall dulu (kunci debug bisa berbeda).

## Cara pakai
- **Buka video**, lalu pilih file (atau "Buka dengan" dari file manager).
- **Halus: HIDUP / MATI / Bandingkan**: mode bandingkan membagi layar, kiri asli, kanan interpolasi.
- **60 / 90 / 120 fps**: target, tetap dibatasi refresh rate layar HP.
- **720p / 1080p**: resolusi proses. Pakai 720p kalau patah-patah atau HP panas.
- Pojok kiri atas menunjukkan fps sumber dan fps tampil.

## Syarat HP
Android 8+, prosesor arm64, OpenGL ES 3.1.

## Keterbatasan
- Bisa muncul artefak di tepi objek yang bergerak cepat atau saling menutupi, juga pada pola berulang.
- Gambar tertinggal sekitar satu frame (±40 ms) dari suara.
- Belum ada: subtitle, pilihan track audio, HDR, dan daftar file.
- Boros baterai.

## Cara kerja
    MediaPlayer → SurfaceTexture → piramida luma 4 level → block matching (compute shader)
    → median filter → deteksi ganti adegan → warp ke waktu t → layar

| File | Isi |
|---|---|
| `rust/src/engine.rs` | alur GPU |
| `rust/shaders/motion.comp` | estimasi gerak |
| `rust/shaders/warp.frag` | pembuatan frame antara |
| `rust/src/clock.rs` | pengatur waktu frame |
| `app/src/main/java/...` | player dan UI |

## Menguji engine di Linux (butuh Mesa EGL/GLES)
    cargo test --release --manifest-path rust/Cargo.toml
