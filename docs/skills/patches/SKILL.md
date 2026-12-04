---
name: patches
description: Create, update, name, and export entinyGram patches with plain git. Use for stock-code changes, patch takeovers, and stack export.
---

# patches

The `inugram` branch in `worktree/` is the patch stack: one commit per patch, linear over the pinned stock commit. Local setup links resources and updates submodules in the same checkout. Keep the resource deletion patch first so the seven build overrides can be ignored symlinks. `cargo entiny setup` imports the stack from patches.toml or reuses the existing one. `setup --force` rebuilds it and keeps the previous tip in `refs/entiny/backup`. Git mutations require approval per action under AGENTS.md.

`patches.toml` lists patches in application order and stores their authors, dates and commit messages. `patches/` contains the diffs. Regenerate both with `cargo entiny export`. The exporter writes them with `git diff-tree`.

## ownership and messages

New entinyGram changes go in `entiny/<short-name>.patch`. Keep upstream patches in their existing groups. Preserve the original author's name, email, author date and message when importing upstream work. Taking ownership of an upstream patch moves its path to `entiny/` and retains its authorship.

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
3. From the project root run `cargo entiny patch entiny/<name>.patch`. By default this names `HEAD`.
4. For a fix to an existing patch, stage the paths, run `git commit --fixup=<sha>`, then `git rebase --autosquash --autostash <base>`. The base is the content of `upstream-commit`. To rename a patch or take it over, run `cargo entiny patch entiny/<name>.patch <sha>`.
5. To remove a patch, use `git rebase --autostash --onto <sha>^ <sha> inugram`. Resolve conflicts in dependent patches with the rebase skill. Remove associated settings and helpers when retiring a feature.
6. Run `cargo entiny export`, `cargo entiny lint-patches`, and `cargo entiny export --check`.

The checkout is shared. `--autostash` puts other people's uncommitted edits aside and back, so check `git status` after every rebase and never commit hunks you did not write.
