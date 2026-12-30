set -eu
adb install tmp/check.apk
adb shell am instrument -w test.sender/.Check | tee report
grep 'PASS all' report
