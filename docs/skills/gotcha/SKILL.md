---
name: gotcha
description: Known traps in entinyGram, each with how it bites and what to do instead. Read before adding anything that starts a download, before touching the stock file loader classes, before diagnosing disk usage or a tester report, and before building on this windows machine. Add a new entry whenever the same mistake costs time twice.
---

# gotcha

traps that already cost real time. each entry: the trap, why it bites, what to do instead. entries marked `[INFERENCE]` were not proven.

## how to add an entry

- one trap per entry, written so a stranger recognises the situation before it happens.
- say how it bites (the symptom someone will actually see) and what to do instead.
- keep facts that were measured apart from guesses.
- do not write what was done or who did it. that belongs in the commit message.

## 1. a hook that downloads on its own

**trap.** a hook on every incoming message calls `FileLoader.loadFile` so something is "already there when needed" (arrival prefetch for the deleted-message archive was exactly this).

**how it bites.**

- it runs for every user, not only those who want the feature: the toggle it hung on (`ARCHIVE_MEDIA_ENABLED`) was on by default.
- it ignores everything stock uses to decide whether to download: per-network presets, per-type size limits, chat kind, contacts or not. testers saw apks from channels download "regardless of size" with auto-download switched off.
- traffic and storage grow without any user action, so it looks like a leak, not a feature.
- a second patch can make it worse. `keep-downloads-in-background` got an exception so scrolling away did not cancel these downloads either.

**instead.**

- a hook that starts a download is a behaviour change: toggle, **default off**.
- pass `DownloadController.canDownloadMedia(messageObject)`. do not write your own size cap and do not read only a preset `enabled` flag.
- a half gate looks like a fix and is not one: `getCurrentDownloadMask() == 0` skips only when auto-download is off everywhere. with one type enabled the mask is non-zero and everything up to the cap downloads again.
- if the right gate makes the feature almost inert, that is the honest result. do not widen the gate to save the feature.
- before writing any auto-start, search who else already starts downloads: `rg -n "loadFile\(" src/fork patches`.

## 2. patching the stock file loader for a fork feature

**trap.** `FileLoader`, `FileLoadOperation`, `FileRefController`, `FileStreamLoadOperation`, `DownloadController` and the loader queues are shared by every media path. a fork feature needs "just a small guard" in one of them.

**how it bites.**

- the guard breaks paths far from the feature: stuck photos until restart, downloads retrying in a loop, error toasts for media that no longer exists.
- each patch calls for the next one. three edits of one patch in three days (`file-ref-stale-cache-stall`) was the sign, not progress.
- fixes written without reproducing the stall cannot be told apart from guesses.

**instead.**

- do not touch these classes unless the stall is reproduced on a debug build first.
- a third edit of the same patch means stop and reproduce, not keep patching.
- prefer a fork-side change that runs before or after stock over a change inside stock.
- keep an inugram patch in its own layer even after a path move. put a local follow-up in a separate small area patch.
- when an inugram patch is wrong for us, compare with the version in `f452a5c3` (the 13.2.1 stack) before rewriting it.

## 3. the missing gigabytes

**trap.** android shows 13.64 gb for the app, the in-app storage screen shows 1 gb, so "the app stores too much" is assumed and a cache cleaner is written.

**what was measured on the phone.**

| source | size |
| --- | --- |
| `/sdcard/Android/data/<pkg>` | 1.7 gb, 595 mb of it a leftover `LumineGram` folder |
| `/sdcard/Download/entinyGram` | 56 mb |
| `dumpsys diskstats` for the package | about 2.7 gb, a cached snapshot |
| private `/data/data/<pkg>` (debug build) | 254 mb |
| free space on `/data` | 78.9 gb before a reinstall, 90.8 gb right after, data intact |

**how it bites.**

- the 12 gb vanished when the process was killed. the mechanism that fits is **deleted files still held open by the process**. `du` and the storage screen cannot see them. `[INFERENCE]` likely holders are `.temp` files of cancelled or restarted downloads.
- no file names were ever captured, so the holder is still unknown.

**instead.**

- measure with the open-file list, on a debug build, after hours of use (right after install it is empty):

```bash
adb shell "run-as ua.entaytion.entinygram sh -c 'ls -l /proc/$(pidof ua.entaytion.entinygram)/fd | grep -i deleted'"
```

- compare free space on `/data` before and after a force stop. a jump without any file removed means open deleted files.
- do not trust `diskstats` for current numbers, it is a snapshot that refreshes rarely.

## 4. reading private data from a release build

**trap.** "install shizuku and look" or "just `adb shell du` the data folder".

**how it bites.**

- shizuku gives the same rights as `adb shell`, and `adb shell` cannot read `/data/data/<pkg>` (permissions and selinux). `run-as` answers "package not debuggable" on a release build.
- installing a debug build over a release one works only with the same package, the same signing key and a `versionCode` that is not lower. a downgrade or a different key wipes the data you wanted to measure.

**instead.**

- install the debug build with `adb install -r` over the same signing key, version code not lower, then use `run-as`.
- or have the app report its own private sizes. the in-app cache screen counts only some folders today.
- a rooted phone is the other way, with `su -c`.

## 5. "it used to work" from a tester

**trap.** a tester says the last build was fine, so the last commit is blamed, or the other way round.

**how it bites.** the tester may be on the private channel build, which is a different build from the public one. a fix shipped in one build then looks like it did nothing. one tester reported "still downloads" while his build did not contain the fix `[INFERENCE]`.

**instead.** ask in this order:

1. the version from the app info screen (`13.2.2-<hash>`). the hash is a worktree commit, `git -C worktree log` maps it.
2. which toggles are on, with a screenshot, or the `.entiny-settings.json` export, whose author is known.
3. what exactly downloads, from which chat kind, how large.
4. whether it stops when "save attachments" is turned off.

a settings export posted in a chat may belong to someone else. do not reason from it as the reporter's config.

## 6. building on this windows machine

**trap.** running `cargo entiny gradle`, `bash ./gradlew`, or bare `./gradlew TMessagesProj_App:assembleRelease` directly inside `worktree/` without the external-engine host flags.

**how it bites.**

- bare `./gradlew TMessagesProj_App:assembleRelease` builds with `inu.external.engines=false` — it bundles `libinu_native.so` (legacy monolithic inu-plugins-only APK) and omits the downloadable JS + Python engine bridge (`ExternalPythonHost`, `host.pro`, `INU_ENGINE_HOST_BUILD`, `INU_ENGINE_PUBLIC_KEY`). `engine/bridge/check_host_apk.py` rejects it.
- running `prepare-host.ts --apply` directly in the main repo dirties `src/fork/InuHooks.kt`, `src/fork/helpers/plugins/PythonEngineBridge.kt`, and `worktree/` in a shared workspace (and `prepare-host.ts` blocks `--apply` outside `GITHUB_ACTIONS=true` for that reason).
- `cargo entiny gradle` calls `gradlew.bat`, which `worktree/` does not have.
- `bash` in powershell resolves to wsl, which has no distribution here, and exits with a wsl help text.
- the release build takes about 8–10 minutes (2–4 minutes incremental in a warm staging copy), with r8 on unless `INU_BUILD_TYPE=beta`.
- the release `versionCode` is `YYYYMMDD * 100 + counter * 10`. a hand-picked code such as `2026111501` is lower than `2026111510`, so the in-app updater and `adb install -r` can treat it as a downgrade.

**instead.**

1. stage a disposable copy in `out/b/` (copy `src/`, `worktree/` preserving symlinks into `out/b/src/`, and copy `engine/bridge/host.pro` into `out/b/tools/engine-packs/host.pro`), then apply `prepare(resolve("out/b"), false, false)` from `engine/bridge/prepare-host.ts` inside `out/b/` — never modify the shared root `src/` or `worktree/` with host-bridge overlays.
2. run preflight checks from repo root:
   - `node engine/bridge/trust.mjs`
   - `python -B engine/bridge/check_inugram_boundary.py`
3. choose `hostBuild` (40 hex chars):
   - for a published release commit, use the full 40-char Android commit SHA (and publish matching signed packs under `engines-<hostBuild>` on `entinyGram/engine`).
   - for a local preview APK that should download an existing signed engine release from `entinyGram/engine/releases` (check with `gh release list --repo entinyGram/engine --limit 5`), pass that release's `hostBuild` and verify link compatibility against its `extera-*.egengine` with `check_host_apk.py --extera ... --sdk ...`.
4. build inside `out/b/worktree` via Git Bash with all three external-engine properties:

```powershell
$env:INU_BUILD = "<versionCode>"
$env:ABI_FILTERS = "arm64-v8a"
$key = (Get-Content src/engine/public-key.spki -Raw).Trim()
Set-Location out/b/worktree
& "C:\Program Files\Git\bin\bash.exe" ./gradlew --no-daemon :TMessagesProj_App:assembleRelease `
  "-Pinu.external.engines=true" `
  "-Pinu.engine.hostBuild=<40-hex-hostBuild>" `
  "-Pinu.engine.publicKey=$key" `
  --console=plain
```

5. verify the built APK before sharing or keeping it:
   - `python -B engine/bridge/check_host_apk.py out/b/worktree/TMessagesProj_App/build/outputs/apk/release/app.apk` (must report `Bridge present, no bundled engine`; add `--extera <extera.egengine> --sdk "$env:LOCALAPPDATA\Android\Sdk"` to verify provider link compatibility when targeting an existing pack).
   - `aapt2 dump badging` (confirm package `ua.entaytion.entinygram`, `versionCode`, `arm64-v8a`) and `apksigner verify --print-certs`.
- copy the verified APK to `out/entinygram-release-arm64-<base>-<versionCode>-<shortSha>.apk` (or `-beta-` for beta builds).
- a local build runs only when the user asks for it.

## 7. changing the stack and the tree together

**trap.** reverting fork code (`src/fork`) while the patch stack in `worktree/` still calls it, or the other way round.

**how it bites.** the tree does not compile: patches keep calling helper functions that were deleted. nothing warns until a build.

**instead.**

- search the patches for every symbol before deleting it from `src/fork`: `rg -n "symbol" patches`.
- remove the patch, the hook, the config item, the settings row and the strings in every locale in the same change.
- removing a patch from the stack rebases everything after it. finish that rebase before exporting.
- `cargo entiny export` rewrites many unrelated patch files with context offsets. that is noise, not a mistake.
- in `FEATURES.md` set the feature and patch rows to `removed` with a short reason and the date, written so it can be shown publicly.
