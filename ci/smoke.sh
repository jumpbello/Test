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

# satu annotation dibatasi sekitar 4 KB, jadi log dan gambar dipotong-potong
grep -E "SmoothPlayer|SmoothCore|AndroidRuntime|Fatal signal|DEBUG   :|mpv +:.*(warn|error)" logcat.txt \
    | grep -v "stats source" | cut -c32-200 > short.txt
head -c 3500 short.txt | bash ci/annotate.sh notice log
grep "stats source" logcat.txt | tail -5 | cut -c32- | bash ci/annotate.sh notice stats
convert screen.png -resize 520x520 -quality 35 screen.jpg && base64 -w0 screen.jpg | split -b 3800 - part.
echo "png=$(wc -c < screen.png) jpg=$(wc -c < screen.jpg) convert=$(command -v convert)" | bash ci/annotate.sh warning gambar
n=0
for f in part.*; do
    [ $n -lt 8 ] && bash ci/annotate.sh notice "layar$n" < "$f"
    n=$((n + 1))
done

if grep -qE "FATAL EXCEPTION|Fatal signal" logcat.txt || [ -z "$alive" ]; then
    echo "aplikasi crash" | bash ci/annotate.sh error uji
    exit 1
fi
if ! grep -qE "stats source=[1-9]" logcat.txt; then
    echo "tidak ada frame video yang sampai ke layar" | bash ci/annotate.sh error uji
    exit 1
fi
