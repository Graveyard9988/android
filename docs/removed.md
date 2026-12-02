# removed features

## moved to plugins

- **blocked avatars** ? moved to the [blocked avatars plugin](https://github.com/entinyGram/plugins/tree/main/plugins/features/blocked-avatars)
- **colored online dots** — moved to the [colored online dots plugin](https://github.com/entinyGram/plugins/tree/main/plugins/features/presence-dots)
- **custom edited and deleted marks** — moved to the [custom marks plugin](https://github.com/entinyGram/plugins/tree/main/plugins/features/custom-marks)

## ghost mode

- **ghost icons in the chat list and headers** — appeared even when ghost mode hid nothing
- **send without sound** — already in the send button menu
- **send as scheduled** — delayed every message by about 12 seconds
- **ask before opening stories** — prompted even with ghost mode off
- **apply to** — simplified ghost mode to cover all chat types
- **launcher shortcut** — duplicated the drawer toggle
- **hide seen mentions** — only changed the badges and jump button

## privacy & messaging

- **save last seen** — could show the wrong time
- **protected chats slider** — replaced with one switch
- **forward pro** — too costly to maintain
- **mask app name on the server** — only changed the name shown on this device

## chat list & appearance

- **extra pinned chats slider** — local pins are now unlimited
- **raise fab buttons** — had no effect
- **offset for bottom bar** — had no effect
- **drawer material 3 sections** — replaced by inugram’s drawer redesign
- **own icon packs** — replaced by upstream `.icons` packs
- **thicken bold text** — synthetic bold is always on
- **disable profile avatar blur** — duplicated the profile photo blur switch
- **lock max refresh rate** — failed to hold the maximum rate

## downloads & media

- **download queue** — caused download problems
- **keep downloads in background** — caused download problems
- **legacy round-video recorder** — telegram 13.4.0 removed the old camera engine

## diagnostics & compatibility

- **dc status page** — rarely used
- **old config migrations** — the legacy keys are no longer read
