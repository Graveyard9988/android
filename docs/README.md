# entinyGram contributor guide

## start here

1. Read [AGENTS.md](../AGENTS.md) for workspace, build and Git rules.
2. Install Git and Rust with Cargo. Setup creates symbolic links; on Windows, make sure the current user can create them.
3. Clone the Android repository and the separate Engine repository:

```sh
git clone https://github.com/entinyGram/android.git entinyGram
cd entinyGram
git clone https://github.com/entinyGram/engine.git engine
```

Use the Engine commit in the `repository: entinyGram/engine` checkout step of the [APK workflow](../.github/workflows/apk.yml). Check out that commit in `engine/`, then run `cargo entiny setup` from the Android repository root. This prepares the stock stack over [the pinned Telegram commit](../patches.toml) (`upstream`), sets up native dependencies, generates resources and bindings, and links fork code. Run other `cargo entiny` commands from the same root.

## where work belongs

| path | purpose |
| --- | --- |
| `src/fork/`, `src/fork-app/`, `src/res/` | edit fork code and resources here. Setup links them into the stock tree. |
| `worktree/` | the only editable stock patch stack, on branch `inugram`. Stock hooks, patch registration, rebase and export use this checkout. |
| `patches/`, `patches.toml` | tracked exports of the stack, not editable copies. See the [patch workflow](skills/patches/SKILL.md). |
| `out/b/` | disposable local build staging area. Generated bridge code and Gradle outputs in this copy do not belong in source control. |
| `engine/` | a separate [Engine repository](https://github.com/entinyGram/engine) checkout for bridge tooling, runtime providers and SDKs. It is not a second Android worktree. |

## building an Android host

The APK contains the Android app, plugin UI and bridge, and the trusted public key from [`src/engine/public-key.spki`](../src/engine/public-key.spki). The inugram JavaScript and exteraGram Python runtimes ship separately as signed engine packs. The app reads the signed catalog from the latest Engine release and picks packs by host API, ABI and Android version, not by app commit. A new build uses the published packs while `HOST_API` in [`EnginePackRepository.kt`](../src/fork/helpers/update/EnginePackRepository.kt) is unchanged; raise it when a host change breaks them.

### local preview

Build only when requested. Use JDK 21, Android SDK platform 36, build-tools 36.0.0, NDK 27.2.12479018 and CMake 3.31.6 as in CI. The local wrapper does not need Python, Bun, or Android-root Node packages (only Node.js if running `bridge check-plugin-syntax`). On Windows it invokes Git Bash.

- Seed `out/b/worktree/` once from the prepared `worktree/`, as a real copy with its Gradle wrapper and native dependencies. Preserve relative symlinks; do not point the stage back at the source tree. `build-apk` expects `out/b/worktree/TMessagesProj_Modules/` and does not create the initial staging checkout. Refresh the stage when the underlying stock base or native dependencies change.
- Make the pinned bridge source cache available. The local build uses `ENTINY_ENGINE_CACHE` or the bridge's default cache under `engine/exteragram/var/cache/`. The current local prepare path consumes existing cache entries; it does not fetch them.
- Run `cargo entiny build-apk` from the Android root. It defaults to ARM64; use `--beta` for a beta preview or `--abi armeabi-v7a` for 32-bit ARM. See the [wrapper's options](../tools/entiny/src/build_apk.rs).
- `--host-build` sets the full 40-hex identifier recorded in the APK. Without it the wrapper uses `out/engine-validation/host.txt` if available, then the full Android commit SHA. The identifier does not limit which published packs the app installs.

The wrapper checks the bridge, syncs local sources into `out/b/`, and prepares the bridge in the staging copy using Rust. It builds `:TMessagesProj_App:assembleRelease` with `-Pinu.external.engines=true`, `-Pinu.engine.hostBuild` and `-Pinu.engine.publicKey`. It verifies the APK with `cargo run --locked --manifest-path engine/Cargo.toml -- bridge check-host-apk` and copies it to `out/`. For local previews, the synced sources can include uncommitted edits. Do not use bare Gradle in the canonical `worktree/` or run the bridge CLI with `--apply` or `--fetch` there.

### release CI

The [APK workflow](../.github/workflows/apk.yml) checks out the pinned Engine files, runs `cargo entiny setup --ci`, then runs `cargo entiny prepare-host --apply --fetch` in its disposable runner. It builds and verifies one host APK per selected ABI: ARM64 by default, with an optional ARMv7 build. CI uses the full Android commit as `hostBuild` and signs the APK in a separate job. Engine packs are built and published separately by the Engine repository. See [release workflow and versioning](skills/release/SKILL.md) and the [engine bridge guide](https://github.com/entinyGram/engine/blob/main/bridge/README.md).

## plugin development

JavaScript plugin SDK checks use the dependencies in the separate Engine checkout. From the Android root:

```sh
bun install --cwd engine/inugram --frozen-lockfile --ignore-scripts
cargo run --locked --manifest-path engine/Cargo.toml -- bridge check-plugin-syntax
cargo entiny generate-tl
cargo entiny generate-grants
bun run --cwd engine/inugram typecheck
```

- [inugram JavaScript SDK](https://github.com/entinyGram/engine/tree/main/inugram/docs)
- [exteraGram Python SDK](https://github.com/entinyGram/engine/tree/main/exteragram/sdk)

## reference

| guide | contents |
| --- | --- |
| [features and patches](../FEATURES.md) | feature and patch catalog, including removed entries |
| [craft](skills/craft/SKILL.md) and [settings](skills/settings/SKILL.md) | small fixes, hooks and settings conventions |
| [patches](skills/patches/SKILL.md), [merge](skills/merge/SKILL.md) and [rebase](skills/rebase/SKILL.md) | stack editing, export and upstream updates |
| [translation](skills/translation/SKILL.md) | resource and locale checks |
| [release](skills/release/SKILL.md) and [changelog](skills/changelog/SKILL.md) | build labels, notes and publication |
| [gotchas](skills/gotcha/SKILL.md) and [leaks](skills/leaks/SKILL.md) | troubleshooting and heap analysis |
