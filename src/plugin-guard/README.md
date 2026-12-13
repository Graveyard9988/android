# Android scanner bridge

The analyzer source, tests and ABI-specific modules live in [entinyGram/engine](https://github.com/entinyGram/engine/tree/main/scanner). This library builds only the loader and the isolated Android service. The app pins the expected version and SHA-256 for each ABI in [scanner.properties](scanner.properties).

The scanner is enabled by default. The first manual plugin install downloads it unless it was installed in Plugins. An unavailable module or invalid report prevents installation. Disabling or removing the scanner requires a separate confirmation after ten seconds. Manual installs then show an explicit unscanned warning and retain the permission review. Developer installs still require a scanner.

PluginGuard sends the verified read-only file descriptor to the isolated worker. The worker copies the module to a sealed memory file and loads it with android_dlopen_ext. Scan approvals stay bound to the original plugin bytes. Removing the module leaves installed plugins intact.
