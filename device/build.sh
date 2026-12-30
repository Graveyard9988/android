set -eu
git apply device/changes.diff
git apply device/pending.diff
python3 docs/scripts/locales/apply.py
export PATH="$ANDROID_HOME/build-tools/36.0.0:$PATH"
JAR=$(ls "$ANDROID_HOME"/platforms/*/android.jar|sort -V|tail -1)
mkdir -p tmp/classes tmp/dex
cd tmp
cat >AndroidManifest.xml <<'XML'
<manifest xmlns:android="http://schemas.android.com/apk/res/android" package="test.sender">
<uses-sdk android:minSdkVersion="29" android:targetSdkVersion="31"/>
<application android:hasCode="true" android:supportsRtl="true"/>
<instrumentation android:name="test.sender.Check" android:targetPackage="test.sender"/>
</manifest>
XML
javac -source 8 -target 8 -cp "$JAR" -d classes ../device/Check.java
d8 --lib "$JAR" --min-api 29 --output dex classes/test/sender/*.class
mkdir res
for xml in ../src/res/values*/strings_inu.xml; do aapt2 compile "$xml" -o res;done
aapt2 link -I "$JAR" --manifest AndroidManifest.xml -o check.apk res/*.flat
zip -j check.apk dex/classes.dex
keytool -genkeypair -keystore debug.jks -storepass android -keypass android -alias debug -dname CN=Emulator -keyalg RSA
for file in check.apk ../app.apk; do
  if test -f "$file"; then
    apksigner sign --ks debug.jks --ks-pass pass:android "$file"
    apksigner verify "$file"
  fi
done
