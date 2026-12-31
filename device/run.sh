set -eu
adb install --no-incremental app.apk
adb install --no-incremental tmp/check.apk
trap 'adb shell pm clear ua.entaytion.entinygram >/dev/null' EXIT
timeout 300 adb shell am instrument -w test.sender/.Check > tmp/results || true
grep -Eo 'STEP [A-Za-z0-9_]+|FAIL phase=[A-Za-z0-9_]+ error=[A-Za-z]+|PASS authenticated|INSTRUMENTATION_FAILED|Process crashed|Process died' tmp/results || true
grep -q 'PASS authenticated' tmp/results