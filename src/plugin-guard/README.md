# entiny scanner

The Android library wraps Plugin Analyzer `1.0.0-rc.7`, based on the supplied
`1.0.0-rc.6` sources. The Rust analyzer and its JNI crate
are under `analyzer/`. The APK packages NDK r29 binaries for
arm64-v8a, armeabi-v7a, and x86_64. Their ELF load segments are 16 KiB aligned.

The analyzer runs offline in the isolated `:plugin_analyzer` service.
The supplied binaries target Android 8.0 (API 26). A scan on an older
version returns a scan failure and installation stays disabled.

`PluginGuard` approves immutable input bytes. Installation stops on
`BLOCK` or a missing report. A validated `REVIEW` or `INCOMPLETE` report
requires acknowledgment in the installation sheet. Unattended imports
can approve only `NO_FINDINGS`.

To refresh the native binaries when an Android build is requested, use
`analyzer/android/build-android.ps1` with NDK r28+ and cargo-ndk. Keep the
Rust ruleset, Java bridge, and all packaged ABIs on the same version.
