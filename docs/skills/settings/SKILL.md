---
name: settings
description: Add, move, or retire an entinyGram settings toggle or page. Covers InuConfig items, Schemas.kt sections, SearchRegistry slugs and legacy aliases, strings in all locales, and the backup rules. Use when a setting is added, moved between pages, renamed, or removed.
---

# settings

## the pieces

| piece | where | role |
| --- | --- | --- |
| config item | `src/fork/InuConfig.kt` | the stored value: `flag()` (a `BoolItem`), `IntItem`, `StringItem`, `StringSetItem`. default-on flags are listed in `InuDefaults.kt` |
| page schema | `src/fork/ui/settings/schemas/*.kt` | the layout DSL: `schema(slug, titleRes, iconRes) { section(...) { toggle(...) } }` |
| settings page | `*SettingsActivity` extending `SettingsPageActivity` | pages that are not schema-driven |
| search and deeplinks | `src/fork/SearchRegistry.kt`, `src/fork/ui/settings/Schemas.kt` | `pages` list, `entries`, slugs in the registry; `LEGACY_ENTRY_SLUGS`, `LEGACY_PAGE_SLUGS` in `Schemas.kt` |
| strings | `src/res/values*/strings_inu.xml` | `Inu*` titles, `*Info` subtitles |

## add a toggle

1. declare the item in `InuConfig`:

```kotlin
@JvmField val HIDE_STORIES = flag("hide_stories")
```

2. add it to a `section` in the matching file of `schemas/`:

```kotlin
toggle(InuConfig.HIDE_STORIES, R.string.InuHideStories, R.string.InuHideStoriesInfo)
```

3. write the english and ukrainian strings. add the keys to every other checked locale, using its plural forms, so `cargo entiny check-translations` passes. preserve existing translations.
4. default off: with the toggle off, no fork logic may change ui or network.
5. read it from java as `InuConfig.HIDE_STORIES.getValue()`, never `.value`.

## move a setting

- the page slug stays. a moved setting keeps its entry slug.
- if a page slug disappears, add it to `LEGACY_PAGE_SLUGS` with the page it now lives on, so old `tg://entinySettings/<slug>` links still open.
- a retired entry slug goes into `LEGACY_ENTRY_SLUGS` the same way.

## rules

| rule | why |
| --- | --- |
| one editor per key and stable slugs | moved settings keep their entry slug and retired links keep an alias |
| no duplicate toggle when inugram has one | use theirs (`InuConfig` origin check) |
| `exportable = false` for run-records | a backup must not re-arm a one-shot migration |
| backup import takes only registered items | remove an item, and a backup key for it is ignored |
| broken values reset to default | `ConfigSanitizer` checks types on load |
| no description subtitles on root pages | the root stays minimal: icon and title only |

## remove a setting

1. remove the item from `InuConfig`, its key from `InuDefaults` and its row from `schemas/`. Startup drops keys without a registered setting or a state entry in `ConfigSanitizer`. Backup import skips unregistered keys.
2. remove its strings from every locale (`cargo entiny checker` reports dead strings).
3. if the slug was public, keep a `LEGACY_*` alias.
4. in `FEATURES.md` set the matching row to `removed` with the reason and the date.
5. remove its changelog line when the feature goes.

## check

- `cargo entiny checker` passes (duplicate slugs, dead strings, aapt2-safe resources).
- `cargo entiny check-translations` passes.
- the setting is found by the settings search.
