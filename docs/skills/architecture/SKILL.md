---
name: architecture
description: How to shape new or refactored entinyGram code so it stays clean. Use before writing a new feature, helper, settings page or tool command, and when a file grows or starts mixing concerns.
---

# architecture

New code is written to the current structure, not to the shape of the old code next to it. Stock Telegram stays untouched except for small hooks.

## layers

| layer | holds | rule |
| --- | --- | --- |
| stock (`worktree/`) | 1 to 5 line hooks | call a helper, no logic, no fork state |
| facade (`ChatHelper`, `InuHooks`) | what java calls | new entries are thin `@JvmStatic` forwards, existing logic moves out when touched |
| helpers (`src/fork/helpers/<area>/`) | the feature logic | one concern per file, reads `InuConfig` itself |
| settings (`ui/settings/schemas/`) | declarative rows | no logic in the schema |
| pure logic (`src/core/`) | code with no android or telegram types | parsers, splitting, formatting |
| tools (`tools/entiny/`) | project commands | new commands are rust, not side scripts |

## before writing

1. `rg` for the behavior under other names. extend what exists.
2. name the one place the data passes and hook there, not every view that shows it.
3. say which files change and how many stock lines. if a feature needs a large stock hunk, say so first.

## shape

- a new feature gets its own helper. do not grow a catch-all. when a file mixes concerns, move one out and keep the old entry point as a forward.
- one owner per piece of state. state keyed by account and dialog, checked against the slot after any callback, and cleared when it is done.
- the off path returns at the first line.
- nothing allocated per frame or per bind that can be cached.
- no speculative options, interfaces with one implementation or unused parameters.
- remove what a change makes dead: code, strings, config keys, patches rows.
- no tests and no test libraries.

## refactoring

- a move and a behavior change are separate commits.
- prove a mechanical move with `verify-reorg` for stock patches, see the `patches` skill.
- run `cargo entiny checker` and `lint-patches` after it.
- rewrite only the part being worked on. a wider cleanup is proposed, not slipped in.
