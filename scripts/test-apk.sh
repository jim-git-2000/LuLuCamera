#!/usr/bin/env bash
# 仅在 Actions 的临时模拟器执行，不连接用户手机。
set -euo pipefail
[[ "${GITHUB_ACTIONS:-}" == true && "$(adb get-serialno)" == emulator-* ]]
trap 'adb logcat -b crash -d > crash.log' ERR
app=com.lulucamera.app.debug
apk=android/app/build/outputs/apk/debug/app-debug.apk
test_apk=android/app/build/outputs/apk/androidTest/debug/app-debug-androidTest.apk
adb install -r "$apk"
adb install -r -t "$test_apk"
adb shell pm grant "$app" android.permission.CAMERA
adb shell am instrument -w -e preparePreview yes "$app.test/androidx.test.runner.AndroidJUnitRunner" | tee instrumentation.log
# 即使后续断言失败，也保留模拟样张供检查。只读取新装测试程序生成的白名单文件。
for sample in wave-a wave-b waist close hardware; do
  if adb shell run-as "$app" test -f "files/$sample.png"; then
    adb exec-out run-as "$app" cat "files/$sample.png" > "$sample.png"
  fi
done
grep -Eq 'OK \([1-9][0-9]* tests?\)' instrumentation.log || { cat instrumentation.log; exit 1; }
adb shell am start -W -n "$app/com.lulucamera.app.MainActivity" | tee launch.log
grep -q 'Status: ok' launch.log
python3 scripts/test-camera-ui.py 2>&1 | tee -a launch.log
