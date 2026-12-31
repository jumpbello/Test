#!/usr/bin/env bash
# Uji jalan di emulator: pasang APK, putar video contoh, pastikan tidak crash.
PKG=com.example.smoothplayer
adb install -r app/build/outputs/apk/debug/app-debug.apk || exit 1
adb shell settings put secure immersive_mode_confirmations confirmed
adb push ci/test.mkv /data/local/tmp/test.mkv
adb shell "cat /data/local/tmp/test.mkv | run-as $PKG sh -c 'mkdir -p files && cat > files/test.mkv'"
adb logcat -c
adb shell am start -W -n $PKG/.MainActivity -a android.intent.action.VIEW \
    -d file:///data/data/$PKG/files/test.mkv
sleep 25
adb exec-out screencap -p > screen.png
adb logcat -d > logcat.txt
alive=$(adb shell pidof $PKG)

grep -E "SmoothPlayer|SmoothCore|AndroidRuntime|Fatal signal|DEBUG   :|mpv +:" logcat.txt \
    | grep -v "stats source" | tail -80 | bash ci/annotate.sh notice log
grep "stats source" logcat.txt | tail -5 | bash ci/annotate.sh notice stats
convert screen.png -resize 640x640 -quality 55 screen.jpg && base64 -w0 screen.jpg | bash ci/annotate.sh notice layar

if grep -qE "FATAL EXCEPTION|Fatal signal" logcat.txt || [ -z "$alive" ]; then
    echo "aplikasi crash" | bash ci/annotate.sh error uji
    exit 1
fi
if ! grep -qE "stats source=[1-9]" logcat.txt; then
    echo "tidak ada frame video yang sampai ke layar" | bash ci/annotate.sh error uji
    exit 1
fi
