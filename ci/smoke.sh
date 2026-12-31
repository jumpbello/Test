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
sleep 22

# ketuk tombol / item berdasarkan tulisannya
tap() {
    for attempt in 1 2 3; do
        adb shell uiautomator dump /sdcard/ui.xml > /dev/null 2>&1
        adb exec-out cat /sdcard/ui.xml > ui.xml
        xy=$(python3 ci/find.py "$1" ui.xml)
        if [ -n "$xy" ]; then
            adb shell input tap $xy
            sleep 1.5
            return 0
        fi
        # daftar menu panjang: geser ke atas lalu cari lagi (w dan h dari mode potret)
        adb shell input swipe $((h / 2)) $((w * 7 / 10)) $((h / 2)) $((w * 3 / 10)) 400
        sleep 1
    done
    echo "tidak ketemu: $1" >> problems.txt
    return 1
}
shot() {  # $1 = nama, $2 = jenis annotation
    adb exec-out screencap -p > screen.png
    rm -f part.*
    convert screen.png -resize 760x760 -quality 40 screen.jpg && base64 -w0 screen.jpg | split -b 3800 - part.
    n=0
    for f in part.*; do
        [ $n -lt 7 ] && bash ci/annotate.sh "$2" "$1$n" < "$f"
        n=$((n + 1))
    done
}

# ketuk layar (orientasi lanskap) untuk memunculkan tombol, lalu jeda
read -r w h < <(adb shell wm size | grep -oE '[0-9]+x[0-9]+' | head -1 | tr x ' ')
# jeda dulu lewat tombol media (sekaligus menguji tombol headset): uiautomator butuh layar yang diam
adb shell input keyevent KEYCODE_MEDIA_PAUSE
sleep 7
adb shell input tap $((h / 4)) $((w / 2))
sleep 2
shot layar notice
tap Audio && tap "Trek audio" && tap Batal
tap Subtitle && tap "Trek subtitle" && tap Batal
tap Video && tap "Rasio aspek" && tap "4:3"
tap Putaran && tap "Daftar bab"
tap Info && tap "Tampilkan"
tap Putar
sleep 3
shot kedua warning

adb logcat -d > logcat.txt
alive=$(adb shell pidof $PKG)
# satu annotation dibatasi sekitar 4 KB
grep -E "SmoothPlayer|SmoothCore|AndroidRuntime|Fatal signal|DEBUG   :|mpv +:.*(warn|error)" logcat.txt \
    | grep -v "stats source" | cut -c32-200 > short.txt
head -c 3500 short.txt | bash ci/annotate.sh notice log
grep "stats source" logcat.txt | tail -5 | cut -c32- | bash ci/annotate.sh notice stats
[ -f problems.txt ] && bash ci/annotate.sh error tombol < problems.txt

if grep -qE "FATAL EXCEPTION|Fatal signal" logcat.txt || [ -z "$alive" ]; then
    echo "aplikasi crash" | bash ci/annotate.sh error uji
    exit 1
fi
if ! grep -qE "stats source=[1-9]" logcat.txt; then
    echo "tidak ada frame video yang sampai ke layar" | bash ci/annotate.sh error uji
    exit 1
fi
