set -eu
pkg=ua.entaytion.entinygram
adb shell svc wifi disable
adb shell svc data disable
adb install --no-incremental app.apk
adb install --no-incremental tmp/check.apk
for round in 1 2; do
  adb shell pm clear "$pkg" | grep -q Success
  adb logcat -b events -c
  timeout 130 adb shell am instrument -w test.sender/.Check > tmp/results || true
  grep -Eo 'STEP [a-z]+|INSTRUMENTATION_FAILED|Process crashed|Process died|INSTRUMENTATION_CODE: [-0-9]+' tmp/results || true
  adb logcat -d -s AndroidRuntime:E | grep -Eo '(java|android|org)\\.[A-Za-z0-9.]+(Exception|Error)' | sort -u || true
  grep -Eo 'PASS slots=16 callbacks=32 maxGapMs=[0-9]+|FAIL phase=[a-z]+ error=[A-Za-z]+' tmp/results || true
  adb logcat -b events -d -s am_anr am_crash > tmp/events
  if grep -Fq "$pkg" tmp/events; then echo "ANR or crash"; exit 1; fi
  grep -q 'PASS slots=16 callbacks=32' tmp/results
done
