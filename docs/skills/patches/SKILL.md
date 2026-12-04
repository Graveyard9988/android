---
name: patches
description: Create, update, name, and export entinyGram patches with Jujutsu. Use for stock-code changes, patch takeovers, and stack export.
---

# patches

The `inugram` bookmark selects the linear Jujutsu stack in `worktree/`. Local setup links resources and updates submodules in the active workspace. Keep the resource deletion patch first so the seven build overrides can be ignored symlinks. `cargo entiny setup` initializes the stack from patches.toml or reuses the existing Jujutsu workspace. Git and Jujutsu mutations require approval per action under AGENTS.md.

`patches.toml` lists patches in application order and stores their authors, dates and commit messages. `patches/` contains the diffs. Regenerate both with `cargo entiny export`. The exporter uses Jujutsu for text diffs and Git for binary payloads and submodule updates.

## ownership and messages

New entinyGram changes go in `entiny/<short-name>.patch`. Keep upstream patches in their existing groups. Preserve the original author's name, email, author date and message when importing upstream work. Taking ownership of an upstream patch moves its path to `entiny/` and retains its authorship.

For a patch written here, use your configured Jujutsu author and the real author date. Write an imperative English sentence, starting with a capital and ending in a period. Explain the change in terms of what it does. Use a second plain sentence only if needed. Patch messages have no bracketed area, Conventional Commit prefix or attribution trailer. The repository commit still uses the separate `[area] subject` convention.

```toml
[patches."entiny/pager-theme-crash.patch"]
author = "Oleksii Kulinich entaytion@gmail.com"
date = "2026-12-01T10:40:42+02:00"
message = "Skip missing theme descriptions when updating pager fragments."
```

Set your identity with `jj config` before creating your own changes. The exporter reads these values from the commit.

## create and update

1. Check `jj -R worktree diff` and `jj -R worktree log -r @-`. The working change should directly follow `inugram` for a new patch.
2. Create a change from your paths only with `jj commit -m "<sentence>" <path>...` from `worktree/`.
3. From the project root run `cargo entiny patch entiny/<name>.patch`. By default this registers `@-` and advances the stack bookmark to the new patch.
4. For a fix to an existing patch, use `jj squash --into <change-id> <path>...` from `worktree/`. Check the selected diff first. To rename a patch or take it over, run `cargo entiny patch entiny/<name>.patch <change-id>`. The path follows the change ID across rewrites.
5. To remove a patch, use `jj abandon --retain-bookmarks <change-id>`. Resolve conflicts in dependent changes with the rebase skill. Remove associated settings and helpers when retiring a feature.
6. Run `cargo entiny export`, `cargo entiny lint-patches`, and `cargo entiny export --check`.

Paths in Jujutsu commands are relative to the current working directory. Shared checkout edits can appear in the working change, so inspect the selected files and hunks before every commit or squash. Use interactive selection if your files also contain someone else's edits.
