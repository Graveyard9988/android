---
name: merge
description: Manually port selected inugram changes into entinyGram. Use when asked to take an inugram change. Use rebase for a new stock Telegram base.
---

# merge

Review the requested inugram change and port only the approved delta. See `AGENTS.md` for approval per Git mutation, canonical repository rules, and the separate commit and push approvals.

1. Read the upstream diff and find the corresponding local hook, settings and patch. Keep local behavior outside the approved port.
2. Preserve original author name, email, author date, message and license notices. Keep imported patches separate, with local follow-ups in their own layers. Use the area path rules from the patches skill.
3. Keep our `FEATURES.md` and changelogs. Add FI/I rows for newly imported features or patches. Preserve IDs for work already listed.
4. Until F7, port fork database tables and columns to `EntinyDatabase.kt` and bump `VERSION` under the current database rule. From F7 follow the private `entiny_*` database and versioned migration contract. The stock schema remains protected.
5. Export with `cargo entiny export`. Verify `export --check`, both profiles, `checker`, `check-translations` and `lint-patches`. Keep any mechanical reorganization separate and prove both trees with the patches skill.

## known traps

| trap | fix |
| --- | --- |
| upstream "what's new" sheet and settings page | drop them, keep our updater |
| `NON_ISLAND_SHARED_MEDIA_TABS` | keep it OFF. upstream `SharedMediaLayout.inu_dockOffset()` clips the list bottom |
| `google-services.json` and the `branding` patch | keep the stock resource deletion patch first and run `cargo entiny setup` to restore the links |
| API renames (`text2` to `subtext`) | grep `src/fork` for the old name |
| a new locale | needs all three: `LOCALES` in `tools/entiny/src/config.rs`, `localeFilters` in `TMessagesProj_App/build.gradle`, and the symlink from `cargo entiny setup` |
| old config keys from a backup | `ConfigSanitizer` resets broken values. startup drops keys outside the registry and state allowlist |
| sed edits by line number | use the editor tool |


Use the rebase skill for stock compatibility checks. A build or device check requires the user's approval under `AGENTS.md`.
