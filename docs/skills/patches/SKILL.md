---
name: patches
description: Create, update, name, and export entinyGram patches with plain git. Use for stock-code changes, patch takeovers, and stack export.
---

# patches

The `inugram` branch in `worktree/` is the patch stack: one commit per patch, linear over the pinned stock commit. Local setup links resources and updates submodules in the same checkout. Keep the resource deletion patch first so the seven build overrides can be ignored symlinks. `cargo entiny setup` imports the stack from patches.toml or reuses the existing one. `setup --force` rebuilds it and keeps the previous tip in `refs/entiny/backup`. Git mutations require approval per action under AGENTS.md.

Host builds use the single plugin-capable source: local staging in `out/b/` or `setup --ci` in a disposable runner. No second worktree is needed. See the [workspace and build guide](../../README.md#where-work-belongs).

`patches.toml` lists patches in application order and stores their authors, dates and commit messages. `patches/` contains the diffs. Regenerate both with `cargo entiny export`. The exporter writes them with `git diff-tree`.

## ownership and messages

New entinyGram changes go in `<area>/<short-name>.patch`. Existing group paths remain readable. Keep the original author name, email, date, message and license notices when moving or importing a patch. Keep the same `FEATURES.md` ID. Upstream patches stay separate, with local follow-ups in their own layers.

Areas: `chat`, `media`, `appearance`, `dialogs`, `profile`, `accounts`, `notifications`, `settings`, `network`, `storage`, `premium`, `privacy`, `archive`, `calls`, `build`, `translation`, `feed`, `plugins`, `diagnostics`.

For a patch written here, use your configured git author and the real author date. Write an imperative English sentence, starting with a capital and ending in a period. Explain the change in terms of what it does. Use a second plain sentence only if needed. Patch messages have no bracketed area, Conventional Commit prefix or attribution trailer. The repository commit still uses the separate `[area] subject` convention.

```toml
[patches."entiny/pager-theme-crash.patch"]
author = "Oleksii Kulinich entaytion@gmail.com"
date = "2026-12-01T10:40:42+02:00"
message = "Skip missing theme descriptions when updating pager fragments."
```

The exporter reads these values from the commit. The last line of every stack commit is `Entiny-Patch: <group>/<name>.patch`; it names the file and never reaches `patches.toml`.

## create and update

Run git commands from `worktree/` or with `git -C worktree`.

1. Check `git status --short` and `git diff`. Never `git add -A`, `git add .` or `git clean`.
2. Stage your paths only (`git add <path>...`, `git add -p` for shared files) and commit with `git commit -m "<sentence>"`.
3. From the project root run `cargo entiny patch <area>/<name>.patch`. By default this names `HEAD`.
4. For a fix to an existing patch, stage the paths, run `git commit --fixup=<sha>`, then `git rebase --autosquash --autostash <base>`. The base is the content of `upstream-commit`. To rename a patch or take it over, run `cargo entiny patch <area>/<name>.patch <sha>`.
5. To remove a patch, use `git rebase --autostash --onto <sha>^ <sha> inugram`. Resolve conflicts in dependent patches with the rebase skill. Remove associated settings and helpers when retiring a feature.
6. Run `cargo entiny export`, `cargo entiny lint-patches`, and `cargo entiny export --check`.

## a contributor's patch

A pull request ships `patches/<area>/<name>.patch` and a `patches.toml` entry, but the stack in `worktree/` does not have it yet. Apply it with `git -C worktree apply`, stage only its files, commit with the contributor's `--author`, the entry's `--date` and message, then `cargo entiny patch` and `export`. See the `triage` skill.

## F2 path moves

After explicit approval for each mutation, move one area block at a time. Resolve each SHA by its exact `Entiny-Patch` trailer on the current `inugram` tip. Renaming a patch rewrites the following SHAs. Keep the basename and manifest order.

From the project root, run each step only after the previous one succeeds. Start with no staged root changes and stage only the moved files and the exported manifest.

```bash
cargo entiny patch <area>/<name>.patch <sha>
cargo entiny export
git add -- patches/<old-path> patches/<area>/<name>.patch patches.toml
cargo entiny verify-reorg HEAD $(git write-tree)
```

The verifier must show identical trees with and without plugins and matching IDs and author metadata. Run `export --check`, `checker`, `check-translations` and `lint-patches`. Review the staged diff before requesting commit approval.

The checkout is shared. `--autostash` puts other people's uncommitted edits aside and back, so check `git status` after every rebase and never commit hunks you did not write.
