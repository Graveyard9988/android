<p align="center">
  <img src="assets/banner.svg" width="100%" alt="entinyGram" />
</p>

# entinyGram

an independent patchset on top of official Telegram and Inugram.

[download](https://github.com/entinyGram/android/releases) · [website](https://entaytion.is-a.dev/entinygram) · [channel](https://t.me/entinyGram) · [donate](https://entaytion.is-a.dev/donate)

## highlights

everything entinygram adds lives in **settings → entinygram**, grouped into pages. the full list is in [FEATURES.md](FEATURES.md).

- [ghost mode](FEATURES.md#privacy--protection): hide read receipts, story views, online status and typing.
- [kept deleted messages](FEATURES.md#privacy--protection): keep deleted messages and browse the edit history.
- [protected content](FEATURES.md#unlocks--restrictions): copy, save and forward from protected chats.
- [translation & ai](FEATURES.md#translation--ai): translate chats, transcribe voice, use your own ai providers.
- [local chat folders](FEATURES.md#chat-list--folders): create more folders after reaching telegram's limit.
- [custom interface](FEATURES.md#appearance--customization): themes, tabs, chat layout and message menus.
- [plugin system](FEATURES.md#proxy-plugins--performance): plugins from the catalog or your own with the sdk.

## docs

| guide | contents |
| --- | --- |
| [features and patches](FEATURES.md) | every feature and patch, including removed ones and why |
| [build guide](https://entaytion.is-a.dev/entinygram/build) | prerequisites, setup and signing |
| [JavaScript SDK](https://github.com/entinyGram/engine/tree/main/inugram/docs) and [Python SDK](https://github.com/entinyGram/engine/tree/main/exteragram/sdk) | plugin api and authoring |
| [docs index](docs/README.md) | contributor guides and skills |

## quick start

signed apks are on the [releases](https://github.com/entinyGram/android/releases) page.

```sh
git clone https://github.com/entinyGram/android.git entinyGram
cd entinyGram
git clone https://github.com/entinyGram/engine.git engine
cargo entiny setup
```

Install Git and Rust before running local setup. Project tools live in `tools/entiny` and run as `cargo entiny <command>` from the repository root. Edit stock patches in `worktree/`. Local setup links resources and prepares submodules in the same directory. Local Gradle builds include uncommitted stock edits. Finish the build before switching or rebasing the shared workspace. The [patch workflow](docs/skills/patches/SKILL.md) describes how to edit the stack and regenerate the ordered manifest and diffs.

## credits

entinygram builds on [inugram](https://github.com/teidesu/inugram) by [@teidesu](https://github.com/teidesu) and the official [telegram for android](https://github.com/TelegramMessenger/Telegram-Android) client. thanks to the forks credited next to each feature in [FEATURES.md](FEATURES.md).

## license

the patchset and fork code are released under the [MIT license](LICENSE). the built app contains telegram for android (GPL-2.0-or-later) and other third-party components under their own licenses.
