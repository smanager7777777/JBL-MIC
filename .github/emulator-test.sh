#!/usr/bin/env bash
# Ставит приложение на эмулятор, запускает проверки и сохраняет снимки экрана.
set -u
mkdir -p emulator-out
adb install -r -g app/build/outputs/apk/debug/app-debug.apk
adb install -r app/build/outputs/apk/androidTest/debug/app-debug-androidTest.apk
adb logcat -c
adb shell am instrument -w -r com.smanager.karaokemic.test/androidx.test.runner.AndroidJUnitRunner | tee emulator-out/tests.txt
adb pull /sdcard/Android/data/com.smanager.karaokemic/files/shots emulator-out/ || true
adb shell am start -W -n com.smanager.karaokemic/.MainActivity
sleep 4
adb exec-out screencap -p > emulator-out/real-app.png
adb logcat -d > emulator-out/logcat.txt
echo "--- KARAOKE ---"; grep -E "KARAOKE|AndroidRuntime" emulator-out/logcat.txt | tail -60
# Снимки экрана текстом, чтобы их можно было посмотреть прямо из журнала.
for f in emulator-out/shots/*.jpg; do echo "SHOT $(basename "$f") $(base64 -w0 "$f")"; done
grep -q "^OK (" emulator-out/tests.txt
