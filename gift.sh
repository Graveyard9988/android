set -eu
adb install --no-incremental app.apk
adb shell pm path ua.entaytion.entinygram
adb shell 'toybox nc -w 5 149.154.167.40 443 </dev/null && echo TestDC-connected || echo TestDC-unavailable'
adb shell am start -W -n ua.entaytion.entinygram/org.telegram.messenger.DefaultIcon
sleep 8
adb shell dumpsys window | grep mCurrentFocus
adb shell uiautomator dump /sdcard/page.xml
adb exec-out cat /sdcard/page.xml | grep -o 'text="[^"]*"' |head -15
