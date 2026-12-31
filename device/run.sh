set -eu
adb install --no-incremental app.apk
adb install --no-incremental tmp/check.apk
trap 'adb shell pm clear ua.entaytion.entinygram >/dev/null' EXIT
adb shell pm grant ua.entaytion.entinygram android.permission.READ_EXTERNAL_STORAGE || true
timeout 500 adb shell am instrument -w test.sender/.Check > tmp/results
grep -Eo 'STEP [A-Za-z0-9_]+|FAIL phase=[A-Za-z0-9_]+ error=[A-Za-z]+|PASS authenticated|INSTRUMENTATION_FAILED|Process crashed|Process died' tmp/results || true
grep -q 'PASS authenticated' tmp/results