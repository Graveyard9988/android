set -eu
adb shell getprop ro.product.cpu.abilist
adb shell getprop ro.dalvik.vm.native.bridge
adb shell getprop ro.kernel.qemu |grep 1
if [ ! -f app.apk ]; then exit 0; fi
adb install app.apk
adb install tmp/check.apk
trap 'adb logcat -d -s AndroidRuntime:E | tail -65' EXIT
for mode in local live; do
  adb shell pm clear ua.entaytion.entinygram
  if [ "$mode" = local ]; then
    adb shell svc wifi disable
    adb shell svc data disable
  else
    adb shell svc wifi enable
    adb shell svc data enable
    sleep 6
  fi
  timeout 300 adb shell am instrument -w -e mode "$mode" test.sender/.Check | tee "$mode.txt"
done
grep 'PASS popup' local.txt
grep 'PASS live' live.txt
