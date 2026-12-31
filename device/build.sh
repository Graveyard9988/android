set -eu
export PATH="$ANDROID_HOME/build-tools/36.0.0:$PATH"
JAR=$(ls "$ANDROID_HOME"/platforms/*/android.jar|sort -V|tail -1)
mkdir -p tmp/classes tmp/dex
cd tmp
mkdir -p assets
ffmpeg -v error -f lavfi -i color=blue:size=320x160:rate=10 -t 1 -c:v libx264 -pix_fmt yuv420p assets/clip.mp4
cat >AndroidManifest.xml <<'XML'
<manifest xmlns:android="http://schemas.android.com/apk/res/android" package="test.sender">
<uses-sdk android:minSdkVersion="29" android:targetSdkVersion="31"/>
<application android:hasCode="true"/>
<instrumentation android:name="test.sender.Check" android:targetPackage="ua.entaytion.entinygram"/>
</manifest>
XML
javac -source 8 -target 8 -cp "$JAR" -d classes ../device/Check.java
d8 --lib "$JAR" --min-api 29 --output dex classes/test/sender/*.class
aapt2 link -I "$JAR" --manifest AndroidManifest.xml -o check.apk
zip -j check.apk dex/classes.dex
zip check.apk assets/clip.mp4
keytool -genkeypair -keystore debug.jks -storepass android -keypass android -alias debug -dname CN=Emulator -keyalg RSA
for file in check.apk ../app.apk; do
  if test -f "$file"; then
    apksigner sign --ks debug.jks --ks-pass pass:android "$file"
    apksigner verify "$file"
  fi
done
