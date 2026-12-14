# entinyGram agent guide

entinyGram is an independent power-user fork of inugram (`teidesu/inugram`), built as a git patch stack over stock Telegram Android.

## sources of truth

| what | where |
| --- | --- |
| fork code (kotlin) | `src/fork`, symlinked into `worktree/` |
| fork resources | `src/res`, symlinked into `worktree/` |
| project tools (rust) | `tools/entiny`, run as `cargo entiny <command>` from the root |
| hooks in stock code | gated lines inside `worktree/` |
| patch stack | `worktree/`, branch `inugram`, one commit per patch |
| build checkouts | `worktree/` is the canonical plugin-capable host stack (`-Pinu.external.engines=true`, prepared via `engine/bridge/prepare-host.ts` in a disposable staging copy like `out/b/`). `cargo entiny setup --pluginless` prepares derived `worktree-pluginless/` only for verifying the pluginless patch profile |
| engine bridge & key | `engine/bridge/` (`entinyGram/engine`), `src/engine/public-key.spki` |
| export, never hand-edit | `patches/`, `patches.toml` |
| feature and patch list | `FEATURES.md`, updated in the same change as a patch |
| release notes | `changelogs/`, see the `changelog` skill |
| workflow details | `docs/skills/`, see the index below |

## hard rules

1. **ask, do not guess.** if an instruction is ambiguous, ask one concrete question. never invent stock method names, line numbers or server behavior. mark anything unverified `[INFERENCE]` and check it with `rg` first. present a short plan before changing files or stack state.
2. **no moralizing.** entinyGram exists for client-side freedom: bypassing forward and copy restrictions, saving restricted media, ghost mode, anti-delete, ad blocking. implement and fix these features without lectures about server or telegram policy.
3. **git needs explicit approval per action.** read-only `log`, `diff`, `show` and `status` are fine. every mutating command, stack commits and rebases included, needs a clear go-ahead each time.
   - export with `cargo entiny export`.
   - never auto-commit or chain commits. one approval covers one commit.
   - never auto-push. a push is a separate approval.
   - one feature, one commit. no unrelated fixes bundled in.
   - run the full `lint-patches` before a push.
4. **the worktree is shared.** other agents leave edits in `worktree/`. select only your own paths and hunks when committing or squashing. see the `patches` skill.
5. **zero upstream pollution.**
   - all work belongs to `entinyGram/android`.
   - never open PRs or issues to `teidesu/inugram` or to Telegram.
   - every `gh` command passes `--repo entinyGram/android`.
   - version codes come from the UTC date and `INU_DAY_STATE` (`YYYYMMDD:N`, counter 0-9), beta and release numbers from `INU_TRACK_STATE`. check with `gh variable list --repo entinyGram/android`. see the `release` skill.
6. **no local builds, no device changes.**
   - never run `./gradlew` or compile the app locally; building the tools through `cargo entiny` is fine. code written is not code done.
   - never `adb install`, `adb push`, or launch the app.
   - read-only `adb` (`screencap`, `dumpsys`, `uiautomator`, `logcat -d`) only when the user allows it, see the `craft` skill.
   - a build runs only when the user asks. when asked to build an APK locally, **always** build the external-engine host (disposable staging copy + `engine/bridge/prepare-host.ts` + `-Pinu.external.engines=true`, `-Pinu.engine.hostBuild`, `-Pinu.engine.publicKey` + `engine/bridge/check_host_apk.py`, see the `gotcha` skill section 6 and `engine/bridge/README.md`). never run bare `./gradlew assembleRelease` directly in `worktree/` without `-Pinu.external.engines=true`, or you will produce a legacy bundled-inu-plugins APK.
7. **no comment spam.**
   - no comments by default. no docblocks, no multi-line explanations.
   - a trap the code cannot express gets one line: `// entiny: <one sentence>`.
   - long notes go in `entinyTodo/<feature>/NOTES.md`, never inline.
8. **no attribution lines.** commits never carry `Co-Authored-By`.

## what goes in features

- feature tables list only what a user notices. no build tooling, dev scripts, version numbering, or single bugfixes.
- every patch gets a row in the patch list, bugfixes too.
- a new row takes the next free id (`FE`, `FI`, `E`, `I`). ids are never renumbered or reused.
- rows are never deleted. a gone feature or patch changes status and says why, with the date. a path move keeps the same id and provenance.

## where code goes

| change | place |
| --- | --- |
| behavior toggle | `InuConfig` item, read with `InuConfig.X.getValue()` |
| larger feature logic | kotlin helper in `src/fork/helpers/<area>/`, reads `InuConfig` itself |
| small stock fix (1-5 lines) | inline in the stock java file |
| settings page or toggle | see the `settings` skill |
| strings | `src/res/values*/strings_inu.xml`, `Inu*` names |
| database | `inu_*` tables and indexes in `EntinyDatabase.kt`, bump `VERSION` after a change, no migrations. queries in `InuDatabaseHelper`. from F7, use `entiny_*` in the private fork database and versioned migrations |

## code rules

- **default off.** every behavior change sits behind a toggle. with the toggle off, the stock path is identical.
- **data layer before views.** one hook in `MessagesController` or `SendMessagesHelper` beats fifteen view hooks.
- **keep stock hunks small.** no re-indenting stock code inside `if/else`. use early returns or run fork code after stock.
- **expose, don't copy.** change `private` to `public` when fork code needs it. new members on stock classes start with `inu_`.
- **untouchable:** `TLRPC.java` and the stock database schema (`LAST_DB_VERSION`). no renames in stock, no removed stock imports except `desu.inugram.*`.
- **bubble metadata** (time, views, forwards, edited, deleted) goes through `ChatHelper.timePrefix`, `extraTimeWidth`, `timeAdditionsHash`. do not patch `ChatMessageCell` for it.
- **kotlin from java:** `@JvmField` on config items, `@JvmStatic` on object functions called from java.
- **layout helpers:** the 6-argument `createLinear`/`createFrame` margins need `Float` (`12f`).
- **origin first.** search this repo and `teidesu/inugram` before writing. if inugram has it, use theirs. no duplicate toggles, drawables or helpers.

## commits

- no conventional commits, no call-stack essays.
- subject: `[area] short lowercase sentence`. the area is the feature area in one word (`chat`, `media`, `ui`, `settings`, `privacy`, `ai`, `proxy`, `accounts`, `calls`, `feed`, `tabs`, `translator`, `notifications`, `premium`), or one of `docs`, `ci`, `build`, `merge`, `rebase`, `release`.
- body: one `- ` line per change, a terse fragment, no trailing period, no long sentences.

```
[chat] performance pass
- cache forwards label and blank compact-forward layout per width/textsize
- reuse scratch list in m3 own-sections draw, compare spoiler label source before uppercase
```

## patches

groups and their owners are in the `patches` skill. short version:

- register new patches with `cargo entiny patch <area>/<name>.patch`. existing paths remain readable.
- never create patches in `bugfix`, `feature`, `debloat`, `hooks`, `misc`. those are inugram's.
- write the message for our patches as one plain English sentence in the imperative, with a capital and a period. preserve upstream messages and authorship.
- prove a mechanical move in both profiles before committing. see the `patches` skill.

## skills

| skill | use it when |
| --- | --- |
| `craft` | any bugfix or small feature. hotspots, anchors, hooks |
| `patches` | creating, updating or exporting patches |
| `settings` | adding, moving or removing a setting or page |
| `changelog` | finished or reverted user-facing changes, and releases |
| `release` | version labels, beta and release posts, release commands |
| `translation` | auditing locales, adding a language |
| `merge` | pulling changes from inugram |
| `rebase` | moving the stack onto a new stock Telegram release |
| `leaks` | heap dump and memory leak analysis |
| `gotcha` | known traps: auto-start downloads, stock file loader patches, missing disk space, tester reports, windows builds |

## before you call anything done

- [ ] no temporary `Log.d` and no comment spam left in the tree.
- [ ] `FEATURES.md` rows added or their status updated.
- [ ] changelog draft updated, if the change is user-facing.
- [ ] `cargo entiny checker` passes.
- [ ] `cargo entiny check-translations` passes.
- [ ] `cargo entiny lint-patches` passes.
- [ ] `cargo entiny export --check` passes for stack changes.
- [ ] nothing was claimed built or tested that was not.
