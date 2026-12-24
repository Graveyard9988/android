# entinyGram agent guide

entinyGram is an independent power-user fork of inugram (`teidesu/inugram`), built as a git patch stack over stock Telegram Android.

## how to work

1. **understand first.** read the code on the path you change. `rg` for existing behavior under other names. state what you assume.
2. **keep it simple.** the smallest change that fully solves the task. nothing speculative.
3. **change only what the task needs.** every changed line traces back to the request.
4. **define done, then check it.** name what proves the change works, run what can run here, and say what was not tested.
5. **ask, do not guess.** one concrete question when an instruction is ambiguous. never invent stock method names, line numbers or server behavior. mark unverified claims `[INFERENCE]`. present a short plan before changing files or stack state.

## sources of truth

| what | where |
| --- | --- |
| fork code (kotlin) | `src/fork`, symlinked into `worktree/` |
| platform-free logic | `src/core` |
| fork resources | `src/res`, symlinked into `worktree/` |
| project tools (rust) | `tools/entiny`, run as `cargo entiny <command>` from the root |
| patch stack and hooks | `worktree/`, branch `inugram`, one commit per patch |
| export, never hand-edit | `patches/`, `patches.toml` |
| feature and patch list | `FEATURES.md` |
| release notes | `changelogs/` |
| engine bridge and key | `engine/bridge/` (`entinyGram/engine`), `src/engine/public-key.spki` |

the engine is never tied to an app commit. CI checks out engine `main` (no `ref:` pin), and the app installs the latest signed packs that match `HOST_API`, ABI and Android version, whatever their `hostBuild`. do not add a pin back. when an app change needs an engine change, push both and keep each one building against the other's previous `main`.

## hard rules

1. **git needs explicit approval per action.** `log`, `diff`, `show` and `status` are free. every mutating command, stack commits and rebases included, needs its own go-ahead. a push is a separate approval, after a full `lint-patches`. one feature, one commit.
2. **the worktree is shared.** other agents leave edits in `worktree/`. stage only your own paths and hunks, never `git add -A` there.
3. **no upstream pollution.** all work belongs to `entinyGram/android`. never open PRs or issues to `teidesu/inugram` or Telegram. every `gh` command passes `--repo entinyGram/android`.
4. **no local builds, no device changes.**
   - never run `./gradlew`, compile the app, `adb install`, `adb push` or launch it. building the tools with cargo is fine.
   - read-only `adb` only when the user allows it, see `craft`.
   - a build runs only when the user asks, and always as the external-engine host: `cargo entiny build-apk`, see `gotcha` section 6. a bare `assembleRelease` in `worktree/` produces a legacy bundled-plugins APK.
5. **no comment spam.** no comments or docblocks by default. a trap the code cannot express gets one line: `// entiny: <one sentence>`. long notes go in `entinyTodo/<feature>/NOTES.md`.
6. **no attribution lines** in commits.
7. **no moralizing.** entinyGram exists for client-side freedom: forward and copy restrictions, saving restricted media, ghost mode, anti-delete, ad blocking. implement and fix these without lectures.

## architecture

new code follows the current structure and stays clean. details in the `architecture` skill.

- stock gets a small hook, the logic lives in one helper per concern, java calls a thin `@JvmStatic` entry.
- messy code next to your change is not a template. clean what you touch, propose wider cleanup, keep moves and behavior changes in separate commits.
- reuse before adding. delete what a change makes dead.
- no speculative abstractions, no tests, no test libraries.

| change | place |
| --- | --- |
| behavior toggle | `InuConfig` item, read with `InuConfig.X.getValue()` |
| default-on setting, only when the owner asks | key in `src/fork/InuDefaults.kt` |
| larger feature logic | helper in `src/fork/helpers/<area>/`, reads `InuConfig` itself |
| small stock fix (1-5 lines) | inline in the stock java file |
| settings page or toggle | `settings` skill |
| strings | `src/res/values*/strings_inu.xml`, `Inu*` names |
| database | `inu_*` tables and indexes in `EntinyDatabase.kt`, bump `VERSION`, no migrations. queries in `InuDatabaseHelper`. the message archive lives in its own database, `helpers/archive/ArchiveDatabase.kt`, with versioned migrations |

## code rules

- **default off.** every behavior change sits behind a toggle. off means the stock path is identical.
- **data layer before views.** one hook in `MessagesController` or `SendMessagesHelper` beats fifteen view hooks.
- **small stock hunks.** no re-indenting stock code. use early returns or run fork code after stock.
- **expose, do not copy.** make a stock member `public` when fork code needs it. new members on stock classes start with `inu_`.
- **untouchable:** `TLRPC.java` and the stock database schema (`LAST_DB_VERSION`). no renames in stock, no removed stock imports except `desu.inugram.*`.
- **bubble metadata** goes through `ChatHelper.timePrefix`, `extraTimeWidth`, `timeAdditionsHash`, not a `ChatMessageCell` patch.
- **kotlin from java:** `@JvmField` on config items, `@JvmStatic` on object functions.
- **layout helpers:** the 6-argument `createLinear`/`createFrame` margins need `Float` (`12f`).
- **origin first.** if this repo or inugram already has it, use it. no duplicate toggles, drawables or helpers.

## features and patches

- `FEATURES.md` changes together with the patch. feature tables list only what a user notices: no build tooling, dev scripts, version numbering or single bugfixes. every patch gets a patch row, bugfixes too.
- a new row takes the next free id (`FE`, `FI`, `E`, `I`). ids are never renumbered or reused and rows are never deleted: a gone item changes status with the reason and date. a path move keeps the id and provenance.
- register patches with `cargo entiny patch <area>/<name>.patch`. never create them in `bugfix`, `feature`, `debloat`, `hooks`, `misc`, those are inugram's.
- a patch message is one plain imperative English sentence with a capital and a period. preserve upstream messages and authorship.
- prove a mechanical move in both profiles (with and without plugins) before committing, see `patches`.
- version codes come from the UTC date and `INU_DAY_STATE` (`YYYYMMDD:N`, counter 0-9), release numbers from `INU_TRACK_STATE`. check with `gh variable list --repo entinyGram/android`, see `release`.

## commits

subject `[area] short lowercase sentence`, body one terse `- ` fragment per change, no trailing period. no conventional commits. the area is one word (`chat`, `media`, `ui`, `settings`, `privacy`, `ai`, `proxy`, `accounts`, `calls`, `feed`, `tabs`, `translator`, `notifications`, `premium`) or `docs`, `ci`, `build`, `merge`, `rebase`, `release`.

```
[chat] performance pass
- cache forwards label and blank compact-forward layout per width/textsize
- reuse scratch list in m3 own-sections draw
```

## labels

every issue and pull request in `entinyGram/android` carries a type label. add it when you open, review, merge or close one, without a separate approval. the set and the status labels are in the `triage` skill.

## skills

read the one that fits from `docs/skills/<name>/SKILL.md`.

| skill | use it when |
| --- | --- |
| `architecture` | before new code or a refactor |
| `craft` | any bugfix or small feature: anchors and hooks |
| `patches` | creating, updating or exporting patches |
| `settings` | adding, moving or removing a setting or page |
| `triage` | reviewing, merging or closing pull requests and issues |
| `changelog` | finished or reverted user-facing changes, and releases |
| `release` | version labels, posts, release commands |
| `translation` | auditing locales, adding a language |
| `merge` | pulling changes from inugram |
| `rebase` | moving the stack onto a new Telegram release |
| `leaks` | heap dumps and memory leaks |
| `gotcha` | known traps: auto-start downloads, stock loader patches, disk space, tester reports, windows builds |

## before you call anything done

- [ ] no temporary `Log.d`, no comment spam.
- [ ] `FEATURES.md` rows and the changelog draft updated if user-facing.
- [ ] `cargo entiny checker`, `check-translations` and `lint-patches` pass, `export --check` for stack changes.
- [ ] nothing claimed built or tested that was not.
