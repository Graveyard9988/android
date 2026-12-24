---
name: triage
description: Review, merge or close entinyGram pull requests and issues. Use when given a PR or issue link, or asked what is worth taking.
---

# triage

Review first, report, then act. Merging, pushing, commenting, labelling and closing each follow the approval rules in `AGENTS.md`. Every `gh` command passes `--repo entinyGram/android`.

## judge

| take | close as `status: wontfix` |
| --- | --- |
| privacy, ghost, anti-delete, restriction bypass | plugin-sized features (whole screens, feeds, recorders) |
| fixes of stock behavior users hit | built-in proxy and download queue work, removed on purpose |
| small, default-off, few stock lines | large stock hunks for a rare need |

Say the cost in stock lines and files next to the value. Before writing anything for a feature request, `rg` for an existing implementation under another name.

## labels

Every issue and PR gets at least one type label, by what the user gets:

| type | use it for |
| --- | --- |
| `bug` | a fix of broken behavior or a crash |
| `feature` | new or extended behavior |
| `performance` | speed, memory, battery |
| `question` | a question or discussion |
| `upstream` | stock Telegram or inugram behavior, added next to the type |

A PR that both fixes and adds gets `bug` and `feature`.

| status | set it | drop it |
| --- | --- | --- |
| `status: needs info` | waiting for steps, logs or details | on the answer, merge or close |
| `status: planned` | accepted and queued | when done or closed |
| `status: wontfix` | closed as out of scope | on reopen |
| `status: duplicate` | closed as tracked elsewhere | on reopen |

In `entinyGram/engine` use its own labels: `bug`, `enhancement`, `question`.

## review

1. `git fetch origin 'refs/pull/*/head:refs/remotes/origin/pr/*'`.
2. Read the body, `git log origin/main..origin/pr/N` and `git diff origin/main...origin/pr/N`. A branch stacked on another PR carries that PR's code, including parts we removed afterwards.
3. `git merge-tree --write-tree origin/main origin/pr/N` for conflicts.
4. For a patch: `git -C worktree apply --check <patch>`.
5. Check new `FE` and `E` ids against `main`. Two rows with one id merge without a conflict.
6. Check the stock symbols it reads exist with the right types.
7. No build happens. Say what was read and what was not tested.

Look for: missing gate or broken off path, work on every frame, state that is never cleared, guesses shown next to facts, account or slot mixups, tests (drop them), comment spam.

## merge

1. `git merge --no-ff origin/pr/N -m "[merge] <what> from #N"`. In `FEATURES.md`, `patches.toml` and locale files keep both sides.
2. Never stage a file that still has conflict markers: `git add` marks it resolved.
3. For a PR with a patch, apply it in `worktree/`, stage its files only and commit with the contributor's author, the `date` and `message` from `patches.toml`. If `date` is missing, `git commit --date` fails: take the PR commit date.
4. `cargo entiny patch <area>/<name>.patch`, then `export`, `export --check`, `check-translations`, `checker --res-only`, `lint-patches`.
5. Fixes of review findings go on top, and the comment says why.
6. Push, confirm the PR shows `MERGED`, comment in English: what changed, what to test on a device.

## close and issues

- close with a short English comment giving the reason, add `status: wontfix`.
- an issue already covered: say where the feature lives (menu, setting), then close as completed. If only the code was read, ask the reporter to confirm and leave it open.
