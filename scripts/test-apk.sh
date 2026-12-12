#!/usr/bin/env bash
# 仅在 Actions 的临时模拟器执行，不连接用户手机。
set -euo pipefail
app=com.lulucamera.app.debug
apk=android/app/build/outputs/apk/debug/app-debug.apk
test_apk=android/app/build/outputs/apk/androidTest/debug/app-debug-androidTest.apk
adb install -r "$apk"
adb install -r -t "$test_apk"
adb shell am instrument -w "$app.test/androidx.test.runner.AndroidJUnitRunner" | tee instrumentation.log
grep -Eq 'OK \([1-9][0-9]* tests?\)' instrumentation.log
adb shell pm grant "$app" android.permission.CAMERA
adb shell am start -W -n "$app/com.lulucamera.app.MainActivity" | tee launch.log
grep -q 'Status: ok' launch.log
sleep 8
adb shell pidof "$app"
adb shell uiautomator dump /sdcard/lulu.xml
adb exec-out cat /sdcard/lulu.xml > ui.xml
grep -q '拍照' ui.xml
if unzip -Z1 "$apk" | grep 'lib/x86_64/.*mediapipe' > /dev/null; then
    grep -q '已识别' ui.xml || { echo "::error::模拟器没有交付首个分析帧"; cat ui.xml; exit 1; }
fi
