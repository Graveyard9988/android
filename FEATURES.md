# features

everything entinyGram has or had: features, then every patch. most things are toggled in **settings → entinygram**. built on [inugram](https://github.com/teidesu/inugram).

- one list: a removed or replaced feature stays as a row, with the status, the reason and the date
- ids are permanent. a new row takes the next free id, nothing is renumbered
- sections: [entinyGram additions](#entinygram-additions), [inugram base](#inugram-base), [patch list](#patch-list)

| status | meaning |
| --- | --- |
| active | in the app or in the current stack. not a promise that it works |
| inherited | listed by inugram, not checked in our build |
| merged | folded into another patch, the code may still be there |
| replaced | another implementation took its place |
| upstream | fixed upstream, patch no longer needed |
| plugin | moved out to a plugin |
| removed | deleted |
| dropped | disappeared in a rebase or sync, reason not recorded |
| unknown | not traced |

## highlights

| area | what you get |
| --- | --- |
| [privacy & protection](#privacy--protection) | ghost mode, deleted messages and edit history kept |
| [unlocks & restrictions](#unlocks--restrictions) | copy and save from protected chats, local names and premium ui |
| [translation & ai](#translation--ai) | whole-chat translation and transcription on your own keys |
| [appearance & customization](#appearance--customization) | ios-style layout, themes, tabs, player |
| [messages & sending](#messages--sending) | round videos, bookmarks, export |
| [media, camera & player](#media-camera--player) | downloads, hd photos, camera and player tweaks |
| [chat list & folders](#chat-list--folders) | local folders, unread chats first |
| [notifications & calls](#notifications--calls) | unifiedpush, background service, call fixes |
| [proxy, plugins & performance](#proxy-plugins--performance) | plugin market, osmdroid map, smaller apk |
| [debloat & premium noise](#debloat--premium-noise) | hide gifts, premium badges, upsells and banners |

## entinygram additions

### privacy & protection

| id | feature | status | details |
| --- | --- | --- | --- |
| FE001 | ghost mode | active | turning it on with nothing chosen hides everything and keeps the online status always hidden. long-press a protection to always hide, never hide or follow the master switch within the selected chat types. per-chat overrides take priority. hide read receipts, post read metrics, News feed events and read position, story views, channel post views, online status, typing, recording and upload indicators. read-on-send, local mark-as-read, an optional return to offline after sending from a notification or a background upload, per-chat overrides, quick toggle in the drawer and chats menu, anonymous live joins with per-chat overrides, and an optional title indicator |
| FE002 | anti-deletion & edit history | active | deleted messages stay in the chat under a 🗑️ mark. deleted text, media and every edit revision go to an archive with green highlights for added words and red for removed words in text and captions. a chat's archive loads in pages in a read-only stock chat, deleted and edited switched from ⋮. archive has search, ttl, selective deletion and json export. ttl removes expired deleted messages and edit revisions in batches. attachments follow the same chats as deleted messages and are moved out of telegram's folders into the archive's own hidden folder, one file per content, capped per network; stickers, public gallery files and files in use are copied instead. one limit for all accounts (1, 2, 5 or 10 GiB, 5 by default) removes the oldest attachments and keeps the messages. an archive that is already over the limit saves nothing new until a limit is chosen, and says so once per app start and in cache management. a deleted message that could not be archived stays in the chat. the archive lives in its own database, so resetting or repairing telegram's database and signing out keep it, and it is back after the same account signs in again; the sign-out dialog has a checkbox to erase it, a panic logout always does. a secret chat wiped or deleted by the other side is archived first. media you replaced yourself and several edits within one second are kept. telegram's cleanup leaves a file alone only until it is in the archive. one attachments screen, also opened from cache management, shows the used size, reviews files by page, trims an over-limit archive, removes files that no saved message points to and deletes everything, each after confirmation, keeping the message history. deleted channel posts survive history resyncs. media of a deleted message that is not on the device is downloaded within the limit, in public groups and channels only when allowed. a message that arrived while the app was closed is kept from its notification text when deleted - *inspired by gettele/android (tangenx)* for ttl batching |
| FE285 | keep for me | active | When deleting messages for both sides in a private chat, optionally keep a copy on this device. Works for single messages, selections and albums. | |
| FE201 | burn message | active | a menu item on your own messages deletes the message for the other side and keeps your copy in the chat whatever the anti-deletion switches say; off by default (2026-12-13) |
| FE256 | archive quick exclusions | active | per-chat and per-user/bot Delete exclusion and Edit exclusion quick toggles in the chat entinyGram menu and profile overflow menu (Default, Never save, Always save), backed by Where to save; setting Never save for a user or bot excludes them in both DMs and group chats |
| FE257 | disable local reply to deleted messages | active | optional toggle under Save deleted messages that disables replying and quoting on locally kept deleted messages, clears the reply bar if a target message is deleted while composing, and strips the reply before sending; off by default |
| FE260 | archive import | active | export the archive as a zip with formatting and media, and restore it, import an AyuGram database with its attachments folder, or exchange deleted messages and edits in an unencrypted AyuGram ZIP (database-export.sqlite and media/). Use the native ZIP to preserve full message metadata |
| FE261 | liquid press | active | round buttons swell and stretch after the finger while pressed, off by default in the iOS design group - *inspired by iOS Experience* |
| FE262 | pop-up message menu | active | split the message menu into separate cards that spring into place, off by default - *inspired by the AyuGram menu, issue #272* |
| FE205 | hidden message details | removed | separate switch retired when the extra rows were merged into FE104 (2026-12-20) |
| FE203 | profile insights | removed | the profile menu dump duplicated the profile and the photo viewer (2026-12-20) |
| FE003 | keep removed chats | active | when a group or channel removes or bans you, the chat and its saved messages stay on the device to read. off by default - *inspired by HushTelegram* |
| FE004 | self-destructing media | active | keep view-once media with a 1 next to the time when shown as regular media, mark it as viewed manually when automatic receipts are off, and keep secret-chat media and timed text playable |
| FE005 | save user info | active | phone country, registration date, change log of name, username, bio and photo |
| FE252 | silent read notifications | active | optional private and group alerts with per-account chat selection from the entinyGram menu |
| FE006 | read time | active | tap the time of your outgoing private message to see the saved read time, including while local history loads. optionally show an in-app alert when a private chat sends a new read receipt |
| FE007 | presence logger | active | per-contact online and offline history with notifications |
| FE008 | force relay calls | active | route calls through telegram servers to hide your ip |
| FE009 | sign-up privacy | active | ask telegram not to tell contacts when you register a new number |
| FE010 | hide account in system | active | removes entinyGram from android's system accounts list and stops creating it; contacts are not synced to the phone book while it is on. off by default - *inspired by Nagram* |
| FE011 | chat preview buttons | active | open chat and close buttons in the press-and-hold chat preview menu |
| FE012 | adblock & content filtering | active | hide sponsored messages, proxy sponsor chat, stories of unjoined channels and business bot banner |
| FE013 | regex filters | active | regex rules spoiler or hide messages, including inline buttons, or cut matched fragments out of message text and captions (text cleaner), under "hide the clutter"; named rules with pattern validation and a live test on sample text; in hide mode the chat list preview shows the last unfiltered message instead of a blank one, and hidden posts no longer keep the chat unread; the message menu adds a picked word or phrase as a new rule or appends it to an existing one |
| FE014 | hide last message preview | active | chat list previews show under a spoiler |
| FE015 | ghost icons in chat list and headers | active | show ghost indicators for chats where activity is hidden, with separate options to hide them in the chat list and in headers; removed before: marked every chat covered by ghost mode; showed even when nothing was hidden (2026-11-30); restored (2026-12-05) |
| FE016 | send without sound (ghost mode) | active | send silently while ghost mode is active; removed before: already in the send button menu (2026-11-30); restored (2026-12-05) |
| FE017 | send as scheduled (ghost mode) | active | send messages shortly ahead of the current time while ghost mode is active, including rich copies and ordered comments with or without Forward Pro; removed before: sent messages about 12 seconds ahead; delayed every message (2026-11-30); restored (2026-12-05) |
| FE018 | ask before opening stories | active | ask before opening unread stories while ghost mode is active; removed before: asked even with ghost mode off (2026-11-30); restored (2026-12-05) |
| FE019 | ghost mode "apply to" | active | apply ghost mode to selected chat types; removed before: limited ghost mode by chat type; one mode for all chats is simpler (2026-11-30); restored (2026-12-05) |
| FE020 | ghost mode launcher shortcut | active | toggle ghost mode from a launcher shortcut; removed before: duplicated the drawer switch (2026-11-30); restored (2026-12-05) |
| FE021 | hide seen mentions | active | hide mention indicators after reading locally; removed before: cosmetic only (2026-11-30); restored (2026-12-05) |
| FE022 | save last seen | active | restored 2026-12-13 with labeled, confirmed offline timestamps only (inaccurate version removed 2026-11-29) |
| FE023 | mask app name on the server | removed | changed only what this device showed (2026-11-29) |
| FE024 | estimated registration date | removed | guessed registration date of users; reason not recorded (4a4956924) (2026-10-22) |
| FE025 | compact deleted archive view | removed | broken, with its diff toggle (2026-10-20) |
| FE185 | hide numbers and notifications | active | expandable group of toggles for hiding your phone number, other people's numbers, numbers in chat titles (pinned on while other people's numbers are hidden), and notification text on your screen; does not force FLAG_SECURE or block screenshots. existing streamer mode users migrate to the individual toggles - *idea from [tele](https://github.com/gettele/android)* |
| FE267 | privacy check | active | read-only checklist in Anonymity showing current Telegram account privacy rules (phone number, find by number, profile photo, forwards, calls, peer-to-peer), two-step verification, other active sessions, connected websites and contact sync, with a tap to open the stock screen to change each one |
| FE268 | incognito keyboard | active | optional toggle in Anonymity that asks keyboards supporting incognito mode not to learn typed text across all chats and text fields; off by default |
| FE269 | anonymous file names | active | optional toggle in Anonymity that replaces original image and video file names with neutral photo.ext / video.ext names when sending them as files, keeping extensions, other documents and explicit custom names intact; off by default |
| FE270 | hide preview in recent apps | active | optional toggle in Anonymity on Android 13+ that hides app content in the Recents switcher without blocking screenshots or overriding passcode FLAG_SECURE; off by default |
| FE271 | open unavailable chats | active | optional toggle that opens chats, channels and bots behind a "not available" popup and shows the reason in the profile, leaving age restrictions and server bans unchanged; idea from a plugin by t.me/zokav; off by default |
| FE272 | copy username as @handle | active | optional toggle that makes tapping a profile username copy @name instead of a t.me link; idea from a plugin by t.me/zokav; off by default |
| FE273 | quote deleted messages | active | optional toggle that sends a reply to a kept deleted message as a quote and forwards it as a copy; idea from a plugin by t.me/zokav; off by default |
| FE274 | translation window switcher | active | optional toggle that picks the translator from the title of the translation window and adds a Copy button; idea from a plugin by t.me/zokav; off by default |
| FE283 | story quality | active | two off-by-default switches for the best available playback copy and posting at 3 Mbps or 1080 × 1920 for photos. Inspired by [HushTelegram](https://github.com/SysAdminDoc/HushTelegram/commit/46f29f8588f18ecd3846f9f1d9517739dfdeb7ad) |

### unlocks & restrictions

| id | feature | status | details |
| --- | --- | --- | --- |
| FE026 | device spoof | active | available from the login menu before sign-in, session identity preview, custom device name (or a random pick from 16 phone presets per launch), system and app version, hidden time zone and install source |
| FE027 | screenshots anywhere | active | disable FLAG_SECURE in protected windows, secret chats, expiring media and protected stories. applies immediately, including in chat folders |
| FE028 | protected chats | active | one switch: forward, copy, select text and save media from private channels and chats where telegram forbids it, including albums, with background bulk download |
| FE029 | protected content | active | save any story or auto-save viewed ones, forward without the "Forwarded from" header, re-send saved view-once media |
| FE030 | **quote protected posts** into another chat as a bold… | active | **quote protected posts** into another chat as a bold title and blockquote |
| FE031 | share button action | active | the round button next to channel posts can forward, save, edit, delete, translate, copy or show details |
| FE032 | local reactions | active | up to 3 reactions on a message without premium: the server keeps only the newest one, the older ones stay on this device and nobody else sees them, toggle under local premium |
| FE033 | local unlocks | active | premium ui and limits on the client, premium custom emoji without premium, local names (name, username, photo, bio, badges, emoji status) visible only to you, with export and import |
| FE034 | local message edit | active | full-screen editor with a live bubble preview, resettable anytime |
| FE035 | official-app emulation | active | purchases and premium checkout without official-app blocks |
| FE036 | wallet for everyone | active | the gram wallet entry is always available |
| FE037 | raised limits | active | pins, favorite stickers and gifs kept locally past the server cap, and folders |
| FE038 | protected chats slider | replaced | off, copy only or full bypass; now one switch (2026-11-29) |
| FE039 | hidden star gifts | removed | the feature was broken (2026-09-16) |

### translation & ai

| id | feature | status | details |
| --- | --- | --- | --- |
| FE040 | **whole-chat translation without premium** via google | active | **whole-chat translation without premium** via google, deepl, bing, azure, mymemory or any openai-compatible llm. auto-translate per chat with exceptions |
| FE041 | translate before sending | active | in the send preview, as you send, and drafts from the input menu with undo until the next edit |
| FE042 | **llm translation with conversation context** | active | **llm translation with conversation context**, auto-detected endpoints, models picked from the provider list |
| FE043 | ai providers as cards | active | any number of gemini, openai, groq, openrouter, cloudflare or custom openai-compatible endpoints. choose which one serves chat and voice. the model picker groups efficient and higher-quality options, filters incompatible models and keeps manual entry |
| FE044 | ai by task | active | voice-to-text, AI editor and summaries each get their own provider and model. Editor and summary temperatures apply where supported |
| FE045 | ai compose & tools | active | the stock ai editor (styles, translate, fix, emojis) on your own endpoint, in the rich editor too |
| FE223 | offline translation | active | download and remove Google ML Kit language packs for on-device translation over Wi-Fi |
| FE224 | chat translation controls | active | hold the translation bar to set incoming and outgoing languages, provider and translation on send for a chat |
| FE225 | alternate translation | active | try another provider for a message or retry a failed send without changing the default |
| FE226 | translation glossary | active | keep selected words or substitute preferred terms |
| FE227 | translation providers | active | connect LibreTranslate or Google Cloud, select Google fallback services, test a provider and use a saved AI profile with a translation style |
| FE232 | previous contact photos | active | optionally keep up to ten local photos per contact at thumbnail, medium or high quality in the change log when Save user info is enabled |
| FE233 | filter from selected text | active | with message filters on, add exactly the selected text to a new or existing rule from the text selection menu | |
| FE234 | confirm bot commands | active | optionally ask before a tapped bot command is sent, from a message or the bot menu | |
| FE263 | keep deleted messages in notifications | active | optionally keep existing alerts for incoming messages covered by anti-deletion until read or dismissed | |
| FE264 | dual story camera setting | active | choose in Camera & Sound whether Stories open with the front and rear cameras together, on supported devices | |
| FE265 | sync after reconnecting | active | optionally check for missed messages once the connection returns, off by default - *inspired by Oxigram-Ayu* | |
| FE235 | skip deleted bot messages | active | optionally drop deleted bot messages from chats while still saving them to the deleted messages archive | |
| FE236 | member messages | active | optionally open a member's messages in a group from the long-press menu in the member list | |
| FE238 | profile restrictions | active | an optional profile row says that voice messages or calls are blocked, writing needs Premium or Stars, or the read time is hidden; off by default |
| FE275 | advanced global message search | active | optional operators, case: and regex: in main search message results |
| FE240 | joined channel search | active | optionally include joined channels from personal results in Channels search | |
| FE242 | proxy list menu | active | an optional three-dot menu in the proxy list sorts by ping or by date added, checks all proxies, imports links from the clipboard, copies or shares all of them and deletes unavailable ones | |
| FE284 | Ultra Lite | active | optional tap-to-load media, essential chats, deferred channel updates and a chat list shortcut. Inspired by [HushTelegram](https://github.com/SysAdminDoc/HushTelegram/commit/3c1b7700455ef150a9ab298fa070f3a955cb66e1) |
| FE241 | strict downloads | active | optionally reject incomplete downloads and ignore late chunks on cancellation | |
| FE046 | **voice transcription** | active | voice transcription via Groq Whisper, Gemini audio input, OpenAI Whisper or GPT transcription models, Cloudflare AI or a custom endpoint |
| FE047 | insecure endpoints opt-in | active | plain-http providers (e.g. ollama on your lan) work behind an explicit toggle. secure by default |

### appearance & customization

| id | feature | status | details |
| --- | --- | --- | --- |
| FE048 | Telegram News | active | optional bottom bar tab, drawer item and chat list menu entry, all off by default |
| FE282 | News reading preferences | active | local word, limited regex, channel and language filters, cross-channel text deduplication, newest first in Added, manual post media and up to 100 offline texts per account |
| FE049 | what's new | active | a separate row above the single list of settings categories opens the last 12 releases in your language. settings added in the current release cycle get a `new` pill on the right, on their rows and on the group they sit in |
| FE050 | hide fab | active | hide chat-list buttons with a separate toggle, keep your chosen actions |
| FE051 | ios-style design | active | compact bottom bar, compact header pill with adjustable avatar placement, ios input bar with borderless accent buttons and a voice-reactive recording panel, taller chat list rows, message menu as a card over a blurred chat, unread counter on the header back button - *inspired by iOs_pop_up (Gabiitha)* |
| FE052 | liquid glass controls | active | live preview, separate ios bottom-bar transparency, and a reset for glass settings - *inspired by LiquidGram and Easygram* |
| FE053 | ios glass details | active | a brief highlight on the selected tab, denser glass behind message actions, and a soft blur under the chat header |
| FE054 | ios profile | upstream | Telegram 13.5.0 shows the redesigned profile on high-performance devices by itself, the fork toggle is gone (2026-12-30) |
| FE055 | ios message menu gestures | active | open the ios-style message menu on long press, with selection moved to a Select item, and slide your finger to an action - *inspired by iOS Message Menu (@nufxa)* |
| FE056 | themes & chrome | active | standalone amoled, Tele Material You colors for Monet themes, liquid-glass refraction, tint and blur strength, avatar corner radius, action button colors, chat input text size, optional font scaling for messages |
| FE057 | adjustable backdrop blur behind message menus -… | active | adjustable backdrop blur behind message menus - *inspired by NagramXF* |
| FE058 | glass glare | active | disabled, default or solid outline |
| FE059 | notification icon picker | active | choose the telegram, entinygram, or legacy status bar icon in appearance settings; entinygram by default |
| FE060 | chat headers | active | live preview, choice of centered titles, auto marquee for long names |
| FE061 | bottom tabs | active | dedicated editor with an interactive bar preview, Telegram, Material 3, iOS and floating pill styles, draggable tabs including Plugins, Saved Messages and Archive shortcuts, optional separate search, a start tab, and controls for width, lift, badges, profile avatar, fade and scrolling. the separate tab titles switch was removed in favor of compact mode (2026-12-10) |
| FE062 | profile swipe | active | disable swipe-up on profile to open the account menu, long press still works |
| FE063 | floating pill bottom bar | active | the active tab stretches into a pill with icon and label in one row, the rest show icons only; replaces the material 3, ios and compact bar looks, off by default |
| FE064 | system folders | active | administrator, bots, unread, groups and channels tabs in the folder bar, each switchable on this device |
| FE065 | pill stack | active | up to three swipeable stacks in the search bar or header, pinned and rotating pills, Telegram counters, live events, plugin pills and a custom .pill editor with templates and sharing |
| FE066 | recent chats | active | preview the popup, side panel, full page or strip under folders and choose a history limit |
| FE067 | material 3 music player | active | full-screen player with cover-based colors, wavy seek bar, queue, synced lyrics and mini player |
| FE068 | online dots | active | hide the standard online indicator |
| FE069 | messages appearance | active | hide reply background, custom reply colors, show spoilers directly, forum topics as material 3 cards, snowflakes over the chat |
| FE070 | wide channel posts | active | posts and albums stretch to chat width with adjustable side padding - *inspired by [exteraless](https://github.com/exteraless/exteraless)* |
| FE071 | tablet mode | active | force tablet layout on or off, or follow screen size |
| FE072 | settings screen | active | related entinyGram settings are grouped into sections, accent-colored row icons, compact rows without descriptions, reorder and hide rows, hide the accounts list, custom my profile rows, downloads button mode, expandable app icon grid with direct selection and a Telegram launcher preset, launch splash that follows the chosen icon, clock format independent of telegram language |
| FE278 | additional interface languages | active | Urdu, Sorani Kurdish, Swahili, Nepali, Turkmen, Pashto, Vietnamese, Turkish, Kazakh, Uzbek, Tajik, Bengali, Filipino, Korean and Japanese for entinyGram controls, with right-to-left layout for Urdu, Sorani and Pashto |
| FE073 | menu shortcuts | active | clear cache and restart in the chats menu, restart and plugin settings in the side menu |
| FE074 | **disable vibration** across the app | active | **disable vibration** across the app, calls and notifications |
| FE075 | sticker shape | active | crop stickers in chat to default, rounded or message-bubble corners |
| FE076 | message appearance preview | active | a sample chat with a square cat sticker updates as you tune sticker shape, size and time, input text, timestamps and bubbles |
| FE077 | message time size | active | slider for the size of the time, views and forwards in message bubbles, 10 to 18, default 12 |
| FE078 | convenient link copying | active | copy links to settings as `t.me/entinySettings` links that are easy to share, off by default |
| FE079 | custom channel feed | active | all subscribed channels in one chat-style timeline with grouped albums, a jump button for newer posts, categories, folders, Liquid Glass and a mode switch alongside Telegram News |
| FE255 | shorten long messages | active | cut long messages, posts and captions in all chats and the channel feed after a few lines with an inline Show more link |
| FE276 | local profile photos | active | hide or restore selected people’s avatars from their profile, independently per account |
| FE080 | blocked avatars | plugin | replaced avatars of blocked users; moved to a [plugin](https://github.com/entinyGram/plugins/tree/main/plugins/features/blocked-avatars) (2026-12-02) |
| FE081 | colored online dots | plugin | colored presence dots; moved to a [plugin](https://github.com/entinyGram/plugins/tree/main/plugins/features/presence-dots) (2026-12-02) |
| FE082 | disable profile avatar blur | removed | duplicate of the profile photo blur switch (2026-11-30) |
| FE083 | thicken bold text | removed | did almost nothing, synthetic bold stays on (2026-11-20) |
| FE084 | drawer material 3 sections | replaced | by the inugram drawer redesign (2026-11-17) |
| FE085 | own icon packs | replaced | phosphor and vkui sets; replaced by inugram `.icons` packs (2026-10-26) |
| FE086 | retro mode | removed | retro views (2026-10-21) |
| FE087 | chat list card sections | removed | never worked properly, forum cards stayed (2026-11-01) |
| FE088 | cpu pill | removed | dropped from the pill stack; reason not recorded (d2b8b7bab) (2026-09-17) |

### profile & identity

| id | feature | status | details |
| --- | --- | --- | --- |
| FE089 | **developer badges** in chat headers and profiles | active | server-managed developer badges refresh when the app starts and stay available offline after the first successful sync |
| FE090 | **mutual contact icon** left of the avatar | active | **mutual contact icon** left of the avatar |
| FE091 | **estimated registration date & dc** in profiles | active | estimated registration date behind a calendar icon in the id row, or as its own row when the id is hidden; datacenter shown under the id row. Open the calendar for group membership dates, creation, upgrade or earliest visible history |
| FE092 | cleanup | active | delete profile photos (all or selected), delete your own messages in any chat, remove all your reactions in a chat or channel, its comments included |
| FE093 | identity tools | active | open a chat by numeric id |
| FE094 | bot accounts stay in sync | active | bot tokens keep receiving new messages after long offline gaps |

### messages & sending

| id | feature | status | details |
| --- | --- | --- | --- |
| FE095 | prices in messages | active | tap a highlighted price to see the conversion next to it, or open the message menu to see all prices. |
| FE096 | no forward limit | active | "forward all messages" in the chat menu sends the whole chat or topic in batches of 100, oldest first, to any chats you pick. chats and shared media get "select all" in the selection menu for everything already loaded. idea and credit: [@zwylair](https://t.me/zwylair) and his NoForwardLimit plugin |
| FE243 | shared media range | active | optionally select loaded items between two selections in shared media |  |
| FE097 | round videos | active | send from the gallery, pinch zoom, optional zoom arc with lens presets under the circle, output up to 640p with 60 fps and video bitrate up to 2 Mbps or an auto mode that keeps a full minute under the round size limit |
| FE281 | round portrait effects | active | independent background blur and studio light settings for round videos |
| FE098 | send as sticker | active | long-press send on photos to send 512 px stickers |
| FE280 | split conversations | active | open two chats side by side or stacked and resize the panes |
| FE099 | confirm before sending | active | one switch for voice and video message previews on release, alongside stickers and GIFs in Confirm before sending. Keep screen on while recording remains in Voice messages |
| FE100 | voice enhance | active | automatic gain on recorded voice messages, with platform noise suppression when rnnoise is off |
| FE101 | typing status spoof | active | fake typing, recording or uploading in any chat |
| FE102 | input actions | active | link preview toggle, find & replace and attachment picker in the input menu |
| FE103 | link previews | active | never generate or send them, or send the preview's media straight from its menu |
| FE104 | message menu | active | message details open as a page with the id, text, chat, sender, date, file and media facts, link targets, bot button data, video qualities, data centers, restrictions, fact checks, view-once status, file metadata and location records, with the raw JSON built on the device underneath. Hide a message until you leave the chat or copy a photo |
| FE105 | **export chat** as json or html with media | active | **export chat** as json or html with media, including voice and video messages |
| FE106 | bookmarks | active | enable from home & chat list settings, save up to 500 per chat, and tap a bookmark to jump to its message. bookmarked messages show a star next to the time, and category filters appear when they can narrow the list |
| FE107 | silent broadcast bell | active | moved out of the input into the chat menu |
| FE108 | reactions | active | hide them, disable setting them, hide chat-list badges, mark read instantly |
| FE109 | chat menu | active | privacy and local-data actions grouped under entinygram, with its own order section |
| FE110 | text & input fixes | active | better url parsing, separator after mention, keyboard stays up when scrolling a chat with a draft |
| FE111 | long-press to close the pinned panel | active | until a new pin, or always in this chat |
| FE112 | return after a pinned jump | active | the down button takes you back to where you were reading after jumping to a pinned message |
| FE279 | message formulas | active | render inline and display LaTeX locally without rewriting message text |
| FE113 | no confirmation for links | active | external links open without the "Open link" dialog |
| FE114 | zalgo filter | active | limits stacked marks in messages, captions, names, profiles, previews, stories and notifications without editing the original text |
| FE182 | no-quote forward next to forward in the selection bar | active | optional top-bar No-Quote forward button beside Forward in message selection mode (off by default, hidden when Forward Pro offers the same sender control) - *inspired by Novagram (azadevs), PR #121 (Graveyard9988)* |
| FE228 | Forward Pro bulk replace | active | find literal text across selected messages and captions, review edits before sending |
| FE115 | forward pro | active | optional share sheet with opt-in destination tabs and confirmed bulk selection (off by default), optional per-account preferences and recent forwarding history, scheduled forwarding, synced and local folders, labeled controls in a custom order, a post share button action, a resizable text and caption editor, sender, link and sound controls, and gear controls for haptic feedback and send notices; switching accounts inside the sheet and the formatting menu in its comment field; returned 2026-12-08, inspired by fox77e's Forward Pro+ |
| FE277 | send with another account | active | select another visible member account in the group sender menu, with separate drafts and optional return after delivery |
| FE116 | custom edited and deleted marks | plugin | moved to a [plugin](https://github.com/entinyGram/plugins/tree/main/plugins/features/custom-marks) (2026-11-13) |
| FE117 | emoji picker in name fields | removed | dropped in the 13.2.1 rebase (2026-11-08) |
| FE118 | hijri and persian calendar | plugin | calendar systems moved to plugins (2026-10-07) |
| FE119 | poll results before voting | experimental | restored 2026-12-13 for retractable public and anonymous polls with confirmation before a temporary vote (removed 2026-10-03) |
| FE120 | live typing drafts | removed | disabled server side (2026-05-19) |
| FE121 | yandex translate and yandex map preview | plugin | providers now come from plugins (2026-10-07) |
| FE122 | lingo and transmart translate providers | removed | narrow language lists covered by other providers (2026-09-19) |
| FE184 | calculator in messages | active | a message or caption like `=2+2*3` is sent as `2+2*3 = 8`, counted on the device; anything that is not a calculation goes as typed. off by default - *idea from [tele](https://github.com/gettele/android)* |
| FE186 | merge my messages | active | text typed within 2 minutes of your own last message is added to it by editing, so others get one bubble; the send menu can send it separately. not in channels, bots, secret chats, replies or paid chats. off by default - *ported from [tele](https://github.com/gettele/android)* |
| FE187 | save messages as a picture | active | select up to 50 messages and turn them into a picture over the chat wallpaper, then share it or save it to the gallery; album photos become separate bubbles. off by default - *idea from [tele](https://github.com/gettele/android)* |
| FE245 | stay in place after replying | active | while unread messages remain below, sending a reply keeps your reading position instead of jumping to the bottom. off by default |
| FE246 | call the app Telegram | active | show the name Telegram in the launcher and inside the app while keeping the chosen icon; the system notification header keeps the package name. off by default |
| FE247 | inline markdown links | active | a message typed as `[text](https://…)` is sent as a link. off by default |
| FE189 | reply by swiping either way | active | swiping a message right replies too, instead of going back; off by default |
| FE208 | advanced in-chat search | active | optional combined server-side sender, media and date filters with local verification, regex toggle with a per-message time limit, case-sensitive toggle, operators `from:` `type:` `ext:` `after:` `before:`, "exact phrases" and `-exclusions`, matching inside hidden link targets and document file names, and three new filter items (links, stickers, forwarded) - *tracks [HushTelegram#139](https://github.com/SysAdminDoc/HushTelegram/issues/139)* |
| FE197 | shadow ban | active | hide messages from selected users, bots and channels across groups, comments and notifications without blocking them on Telegram, straight from the message menu, profile menu or the Shadow ban list; off by default |
| FE198 | remove media metadata | active | remove location, camera and date tags from outgoing JPEG, PNG, WebP, HEIC, HEIF, AVIF, MP4 and MOV copies, including files. off by default - *inspired by [wwgtr](https://github.com/wwgtr/android/commit/60cca95a907ec16d29ea56f97459c3193e37a8bc)* |
| FE230 | misleading link warning | active | optional warning on message and caption links when the destination differs from the displayed domain or Telegram path |
| FE221 | smart long captions | active | type up to 65,536 characters for photos and videos. after delivery, excess text is sent as replies to the corresponding media. off by default |
| FE222 | chat calendar | active | choose a local calendar for chat dates in Interface, with today’s date shown beside each option. defaults to Telegram dates |
| FE229 | rename before sending | active | edit outgoing filenames including photos sent as files, without changing local files |
| FE231 | paste photo in edit | active | optionally bind a pasted photo to the current edit and keep its URI out of the caption |
| FE199 | phone number country | active | show a flag and localized country under visible profile numbers, or an anonymous label for +888. off by default - *ported from [wwgtr/android](https://github.com/wwgtr/android/commit/dc79146cf0c4a28b034aec5a21a2d95340ebb18d)* |
| FE220 | call debug upload | active | stop the phone from sending call problem reports and call log files to telegram when its server asks for them after a call, on by default |
| FE215 | media size on voice and kept self-destruct media | active | show the file size next to a voice message duration and on self-destruct media while keeping it is enabled. follows the show media size toggle. stickers and GIFs never show a size - *requested in [HushTelegram#169](https://github.com/SysAdminDoc/HushTelegram/issues/169)* |
| FE216 | rich post forward parity | active | hide sender and hide caption now work on rich posts (sent as a copy, or just their media), and a single rich post can be edited in the rich editor before forwarding, both in Forward Pro and in the forward preview. free accounts are asked before the post is converted to text - *ported from [NagramXTurbo](https://github.com/temporaryna/NagramXTurbo/commit/5b2389d9ab831465a3451fa6102f5f0a7f6f2ff2) ([second commit](https://github.com/temporaryna/NagramXTurbo/commit/63f1bce40dd5d684e25406f18325c615dc2a177e))* |
| FE217 | hidden accounts leave no trace | active | a passcode-hidden account no longer counts in the launcher badge, shows no widget content, creates no Android system account, no popups or group call invites, and drops its notification categories from system settings; it is not named in notification or call branding. logging in with its number or a passkey asks for its passcode instead of saying it is already logged in. showing the account again brings it all back - *from [Novagram](https://github.com/Novagramorg/android/commit/94fac298846464c05744db856b625ad3d8655094), requested in #110* |
| FE258 | send comment after forwarded messages | active | optional toggle in Forwarding & Replies that sends text typed while forwarding below the forwarded messages instead of above, across both the share sheet and in-chat forwarding; off by default |
| FE259 | show group instead of mute in channels | active | optional toggle in Input Bar that replaces the Mute/Unmute bottom bar button in joined channels with a linked discussion group with a View Discussion button; off by default |

### media, camera & player

| id | feature | status | details |
| --- | --- | --- | --- |
| FE123 | save what you see | active | background downloads with progress and cancel, download button for selected files in profile media and search, "save to downloads" for voice messages, file-size badge on photos, date in saved file names |
| FE124 | outgoing media shows conversion percentage while… | active | outgoing media shows conversion percentage while processing and byte progress during upload - *inspired by NagramXTurbo (@temporaryna)* |
| FE125 | photos, gifs & stickers | active | hd photos at q87 without double compression, small gifs in bubbles, whole sticker or emoji pack as zip |
| FE126 | square camera tile | active | the attach gallery camera takes one cell |
| FE127 | attach menu hiding | active | hide the camera preview tile, the record button or any attach tab (gallery, camera, files, poll, location and more) from the attach menu, chosen in camera and sound settings |
| FE253 | mute camera shutter | active | silence attachment and story photos where Android permits it |
| FE128 | camera, player & gestures | active | mirrored front camera, original-quality video playback, tap-to-fullscreen gifs, music sleep timer, halved swipe distances, no pull-down-to-stories |
| FE214 | play video files in the app | active | tapping a video sent as a file (mp4, m4v, mov, mkv, webm, 3gp) plays it in the built-in player while it downloads, instead of waiting for the full download and an external app; the download button still saves it; messages still sending and secret chat videos play from their local file once it exists; off by default (HushTelegram issue #121) |
| FE237 | branded round videos | active | round videos you record carry the entinyGram icon and name in place of the Telegram ones |
| FE178 | saved messages in the attach menu | active | the files tab of the attach menu lists your Saved Messages files, photos, videos and music, and sends the picked ones without the author |
| FE179 | forced rotation in the media viewer | active | photos and videos follow the device rotation even when auto-rotate is off |
| FE180 | 2k video sending | active | an extra 2K step in the video quality slider for videos larger than Full HD |
| FE181 | private channel preview | active | an invite link opens the channel to read; Join keeps it, closing it leaves. admins see the join and the leave. idea from [HushTelegram](https://github.com/SysAdminDoc/HushTelegram) via [wbydc/TelegramPatches](https://github.com/wbydc/TelegramPatches), own implementation |
| FE249 | all files access | active | the app is listed under "All files access" in Android settings; granting it there is optional and lets the attach menu browse storage directly. a user report says it also cures a freeze on some devices |
| FE250 | iOS design switch | active | one group under design style turns the iOS chat list, chat header, input bar, button placement, message menu and bottom bar on or off together, each still adjustable on its own screen |
| FE251 | tabbed settings pages | active | bottom bar, chat header, message design, input bar, appearance and chat list settings are split into tabs, with the preview pinned on top where the page has one. bar style and search place are one choice each |
| FE211 | transfer progress text | active | optional estimated transfer speed above and percentage and loaded/total size below the download or upload circle on photos, videos and gifs; off by default (issue #168) |
| FE177 | external media share | active | share photos, not-yet-downloaded media and protected media to other apps via Share, and save not-yet-downloaded photos to the gallery |
| FE129 | legacy round-video recorder | removed | old camera engine for video messages; removed by Telegram 13.4.0 (2026-12-01) |
| FE130 | download queue | removed | large files one at a time; caused download problems (2026-11-15) |
| FE131 | keep downloads in background | removed | caused download problems (2026-11-15) |

### chat list & folders

| id | feature | status | details |
| --- | --- | --- | --- |
| FE132 | **Restricted Features** includes on-device speech… | active | **Restricted Features** includes on-device speech recognition without Premium. |
| FE133 | **message appearance** lets you hide the standard online… | active | **message appearance** lets you hide the standard online dot and preview the change on the forwarded message. |
| FE134 | **Slop Features** groups proxy settings and retired… | active | **Slop Features** groups proxy settings and retired features such as colored online dots, with links to replacements when available. |
| FE135 | **updates** can be checked manually in About | active | Check for updates in About. Switching APKs for plugins was retired on 2026-12-12 in favor of downloadable engines. |
| FE136 | chat list sections | active | rounded material 3 cards with adjustable side margins, separate pinned chats - *inspired by Modular Sections (@RnPlugins)* |
| FE137 | **local folders** once the server limit is reached | active | **local folders** once the server limit is reached, folder icon picker, the list opens on the folder you used last |
| FE138 | add to folder from any folder | active | the chat selection menu offers "add to folder" inside folders too, so a chat moves between folders without the All chats tab; off by default |
| FE139 | add to folder from the chat menu | active | the three-dot menu inside a chat offers "add to folder", so a freshly opened chat goes straight into a folder; off by default |
| FE140 | unread chats first | active | unread chats, muted ones too, go above read ones in every folder; pinned chats stay on top unless unread-first among pinned is on; a mode sorts the unread ones by name |
| FE141 | **tap avatar** to open the profile from the chat list | active | **tap avatar** to open the profile from the chat list |
| FE142 | hide the three-dot menu | active | hide the main chat list menu independently of the drawer, bots and plugins. existing drawer users keep their previous button visibility |
| FE143 | extra pinned chats slider | removed | local pins are unlimited now (2026-11-29) |
| FE144 | offset for bottom bar | removed | had no effect (2026-11-26) |
| FE145 | raise fab buttons | removed | had no effect (2026-11-17) |
| FE183 | chat preview sheet | removed | retired in favor of the standard avatar long-press preview (2026-12-13) - *ported from [Novagram](https://github.com/Novagramorg/android) (@azadevs)* |
| FE193 | hidden forum topics | active | hide selected topics locally in the forum list, tabs and side panel. restore one or all from Hidden topics or by holding All. separate for each account and forum |
| FE196 | folder groups | active | group two or more chat folders under one tab on this device. switch between the combined list and individual folders, reorder them or remove the group without changing the folders. separate for each account and off by default |

### notifications & calls

| id | feature | status | details |
| --- | --- | --- | --- |
| FE146 | **unifiedpush** notifications without google play | active | **unifiedpush** notifications without google play |
| FE147 | background service | active | optional always-on connection for on-time notifications, at a battery cost |
| FE148 | notification fixes | active | topic settings stay scoped to their topic, in-app vibration switch takes effect, next and previous for voice messages in the media session |
| FE149 | calls | active | rotate the call screen, keep the screen on by ignoring the proximity sensor |
| FE202 | call insights | active | a "Call details" item in the group call menu and a long press on the encryption key emojis of a private call open what the call screen hides: ids, dates, protocol, Telegram relay servers, every participant's record and call settings. the other person's address is always masked and relay credentials are never shown (2026-12-13) |
| FE239 | voice chat identity | active | optionally ask which identity to use when joining voice chats |  |
| FE150 | audio | active | fix playback stuck on pause (miui and some dsps), no preloading or auto-play of the next track or voice message, remembered playback position for short videos and audio |

### proxy, plugins & performance

| id | feature | status | details |
| --- | --- | --- | --- |
| FE151 | entiny scanner | active | downloadable local scanner enabled by default, updated independently of app builds, with a findings report, blocking for critical results and a 10-second confirmation to turn it off and remove the module. |
| FE152 | experimental proxy page | removed | ping all and delete failed proxies, sort by ping or addition order, proxy list menu with TXT import and export, copy and share all links, save a proxy without connecting, custom proxy link sheet with status check, aggressive rotation, websocket tunnel and leak guard; removed in favor of plugins (2026-12-15) |
| FE153 | plugin market | active | themed catalog with filters, version badges, authors and tags, a dedicated page and automatic sdk installation |
| FE248 | exteraGram plugins in repositories | active | channel repositories and the market also list exteraGram `.plugin`, `.elyx` and `.eaf` files on devices that can run the engine, with an engine filter, a badge, installation through the exteraGram install window and updates from the channel a plugin came from |
| FE154 | osmdroid map view | active | optional pure-java openstreetmap renderer replacing maplibre, about 12 MB less native code |
| FE155 | **faster cold start** | active | **faster cold start**, locale caching and a smaller apk without android auto |
| FE156 | adaptive faster uploads | dropped | removed 2026-12-27: uploads could stay at one parallel request on slower connections |
| FE157 | memory | active | image caches freed shortly after minimize, closed chats and photo viewers no longer leak through the emoji panel |
| FE158 | system emoji | active | draw emoji with the system font |
| FE159 | quiet voice messages when locked | active | headset, car or lock screen controls cannot start voice or round messages on a locked phone - *inspired by HushTelegram* |
| FE160 | cache management | active | stock storage chart per category, every category opens: archives, saved media browser (newest first by default, optional largest first across pages), or a clear sheet |
| FE204 | clear everything, keep the login | active | an item in the storage usage menu (three dots) restarts the app and deletes every internal file: cache, media, chat database, downloads, imported fonts and packs, saved deleted messages. the login keys of every account and the settings stay; secret chats are lost (2026-12-13) |
| FE161 | stability & ui fixes | active | photo viewer close crash, topics panel flicker, interrupted theme switches recover, rtl truncation in the header |
| FE162 | **push notifications** in optimized builds | active | **push notifications** in optimized builds |
| FE163 | lock max refresh rate | removed | did not hold the high rate (2026-11-30) |
| FE164 | dc status page | removed | state and ping of every datacenter; rarely used (2026-11-12) |
| FE165 | old config migrations | removed | old keys are no longer read (2026-11-12) |
| FE166 | proxy list management | removed | bulk delete and ping, save without connecting; dropped in the 13.2.1 rebase (2026-11-08) |
| FE167 | github releases updater | removed | in-app updater over GitHub Releases (2026-09-21) |
| FE168 | per-category log capture | removed | dropped in the settings refactor (2026-10-01) |
| FE169 | fast resend login code | removed | skipped the login code countdown; dropped in the settings refactor (2026-10-01) |
| FE170 | delete failed proxies action | removed | dropped after the translator audit commit (2026-09-19) |
| FE188 | android 6 support | active | the default APK requires Android 6.0 or later; plugins still need Android 8 |
| FE194 | downloadable plugin engines | active | choose inugram for JavaScript or exteraGram for Python in Plugins on ARM64 devices with Android 8 or later. install and update compatible stable engines independently of app builds, manage Python plugins through adb developer mode, download engines from Telegram by default with GitHub as a fallback, verify each download, see Xposed startup errors and keep plugins when removing the engine |
| FE195 | supporter badges | active | open support options and manage your badge from About or by tapping a supporter badge in a profile. A supporter's card shows their own number and the month they joined |
| FE244 | settings and plugin backups | active | share a .entiny archive or save it to Downloads. Review scanner results and choose which JavaScript and exteraGram plugins to install with their settings. Existing plugins are skipped. |

### debloat & premium noise

| id | feature | status | details |
| --- | --- | --- | --- |
| FE171 | profile & gifts | active | hide story, gift and live stream buttons, gift entries, gift service messages, the gift ring and gifts tab, similar channels and bots tab |
| FE172 | premium noise | active | hide premium and verified badges, stars rating, collectible styling, animated pattern icons, upsells and lock badges in chats |
| FE173 | banners & prompts | active | hide gift auctions, cache cleanup card, psa promo chats, similar-channels card; disable the post-call rating and permission prompts on start |
| FE174 | **hide channel share button** | active | **hide channel share button** |
| FE175 | **hide recent and frequent chats** from the app icon… | active | **hide recent and frequent chats** from the app icon long-press menu |
| FE176 | hide story avatars | active | tapping an avatar opens the profile instead of stories |
| FE177 | stream voice messages | active | play voice messages while downloading when media streaming is enabled. voice messages kept after deletion play from a local copy or offer a download if the file is missing |
| FE190 | hide menu items | active | open the existing menu editors from Cleanup and manage automatically discovered profile, context, and popup actions without duplicate switches |
| FE191 | classic channel button | active | restore Join and the direct notification toggle in the channel bottom bar, also used when all News entry points are hidden |
| FE192 | spring animations | active | spring motion for navigation, menus, sheets, tabs, lists, switches, media viewers and the player. the Material 3 tab indicator adjusts its size and opacity independently when switching tabs |
| FE209 | sender avatar in chat list | active | optional small avatar of the last sender before the preview text in group chats, under chat list appearance |

## inugram base

from inugram's `FEATURES.md` at the last common commit 65b25bd0b. presence in our build is not checked row by row. 🐶 marks what inugram calls its own.

### appearance & general

| id | feature | status | details |
| --- | --- | --- | --- |
| FI001 | navigation drawer | inherited | navigation drawer, like in older Telegram versions; can be used alongside or instead of the bottom tabs<br>· 🐶 an option to (ab)use predictive back to open the drawer<br>· 🐶 md3 predictive back closes an open drawer<br>· customizable drawer items<br>· 🐶 optional bottom account switcher<br>· · 🐶 items stacked at the bottom, next to the account switcher<br>· · · 🐶 floating drawer: a rounded card as tall as its content<br>· 🐶 night mode switch item<br>· 🐶 swiping right on the bottom tabs opens the drawer from any tab or folder<br>· 🐶 material 3 styling: pill rows, rounded edge, inline account list, floating theme toggle |
| FI002 | monet | inherited | monet (material you) theme support - *based on [NagramX](https://github.com/risin42/NagramX)*, 🐶 improved. plus a quick switcher in appearance settings (light/dark/amoled/auto) |
| FI003 | classic ui mode for folders bar | inherited | 🐶 classic ui mode for folders bar, shared media tabs, global search, chat elements and screen headers (reverts the >12.6 "liquid glass" look) |
| FI004 | icon packs | inherited | icon packs: stackable `.icons` packs (svg/png/webp icons and `lottie:` animations + metadata.json), installed from a file or by opening them in a chat; bundled solar pack by [@r4in80w](https://t.me/r4in80w) - *ported from [NagramX](https://github.com/risin42/NagramX)* |
| FI005 | notification icon | inherited | notification icon: Telegram (default) or Inugram |
| FI006 | animated splash screen follows the selected app icon and… | inherited | 🐶 animated splash screen follows the selected app icon and Monet theme (Android 12+) |
| FI007 | show seconds in timestamps | inherited | show seconds in timestamps |
| FI008 | override Telegram's detected device performance class | inherited | override Telegram's detected device performance class |
| FI009 | disable animated avatars in chats independently of video… | inherited | 🐶 disable animated avatars in chats independently of video autoplay from Power Saving → Effects in chats |
| FI010 | customizable animation speed multiplier | inherited | 🐶 customizable animation speed multiplier (incl. instant) |
| FI011 | estimated registration date in profile - *ported from… | inherited | estimated registration date in profile - *ported from [NagramX](https://github.com/risin42/NagramX), datapoints from [telegram-id-age-research](https://github.com/sepiol026-wq/telegram-id-age-research)* |
| FI012 | join/creation date in group & channel profiles | inherited | join/creation date in group & channel profiles |
| FI013 | show linked channel in discussion group profile similar… | inherited | show linked channel in discussion group profile similar to personal channel |
| FI014 | hide own phone number from ui | inherited | hide own phone number from ui |
| FI015 | fonts | inherited | fonts: manage a list of fonts used in the media editor text tool; device system fonts can be toggled on/off. install fonts from .ttf/.otf/.ttc files right from the chats (whole family at once when sent as an album). |
| FI016 | extra meme-style outlined text style in the media editor… | inherited | extra meme-style outlined text style in the media editor text tool |
| FI017 | app-font *stack* | inherited | 🐶 app-font *stack*: pick a user-provided TTF/OTF/TTC family as the whole-app font, optionally with fallbacks (e.g. for other scripts) |
| FI018 | separate monospace font | inherited | 🐶 separate monospace font: pick any roster font for code blocks (inline + pre), previewed live alongside the stack |
| FI019 | hide fade views | inherited | 🐶 hide fade views |
| FI020 | old | inherited | 🐶 old (pre-12.6) mention/reaction indicator |
| FI021 | toggleable scrim blur | inherited | 🐶 toggleable scrim blur |
| FI022 | toggle to disable glass glare | inherited | toggle to disable glass glare |
| FI023 | reduce menu motion | inherited | 🐶 reduce menu motion: skip context menu stagger and reaction bar slide-in/scale animations, plain popups instead of glass header menus |
| FI024 | material 3: | inherited | material 3:<br>· switches<br>· sliders<br>· fabs<br>· predictive back<br>· navigation animation<br>· lists & sections<br>· avatars (tonal on-container initials instead of white)<br>· profile action buttons |
| FI025 | toggle to replace profile photo bottom blur with a plain… | inherited | 🐶 toggle to replace profile photo bottom blur with a plain gradient fade |
| FI026 | disable number rounding | inherited | disable number rounding |
| FI027 | export/import settings to/from json file | inherited | export/import settings to/from json file |
| FI028 | cloud sync of settings via web app storage api | inherited | cloud sync of settings via web app storage api |
| FI029 | search and deeplinks for fork settings | inherited | search and deeplinks for fork settings |
| FI030 | map view | inherited | defaults to Google Maps; optional OSM Lite (osmdroid raster maps) |
| FI031 | customizable map preview provider | inherited | customizable map preview provider |
| FI032 | in-app updater - *ported from… | inherited | in-app updater - *ported from [Nekogram](https://github.com/Nekogram/Nekogram)* |
| FI033 | crash report sheet | inherited | 🐶 crash report sheet: catches uncaught exceptions, offers to share the log on next launch, posts a tap-to-restart notification |
| FI034 | keep search query after picking a result in peer… | inherited | keep search query after picking a result in peer selection screens |

### dialogs list / main page

| id | feature | status | details |
| --- | --- | --- | --- |
| FI035 | bottom tabs | inherited | bottom tabs: 🐶 compact mode, reorder and pick tabs (news, contacts, calls, settings, profile), hide bar entirely, hide on scroll (chats, news) |
| FI036 | bottom tabs | inherited | bottom tabs: material design 3 style with a pill indicator behind the selected icon |
| FI037 | double-tap account tab to switch to next account | inherited | double-tap account tab to switch to next account |
| FI038 | long-tap "chats" tab to pick folder from menu | inherited | long-tap "chats" tab to pick folder from menu |
| FI039 | cross-account chats | inherited | cross-account chats (experimental, off by default): add a chat to another account's chat list, then open it and send messages from there without switching accounts |
| FI040 | cross-account forwards | inherited | 🐶 cross-account forwards: switch account in the forward picker to forward messages from one account to a chat of another (relayed through the private chat between the two accounts, then cleaned up) |
| FI041 | folder display modes | inherited | folder display modes: titles / titles+icons / icons-only |
| FI042 | folder unread counter modes | inherited | folder unread counter modes: hide / regular / exclude muted / 🐶 exclude muted non-dms |
| FI043 | hide "all chats" folder tab | inherited | hide "all chats" folder tab |
| FI044 | move folder tabs to the bottom of the chat list and… | inherited | move folder tabs to the bottom of the chat list and forward picker |
| FI045 | suggest adding newly joined channels and groups to a folder | inherited | suggest adding newly joined channels and groups to a folder, like Telegram Desktop |
| FI046 | custom title text | inherited | custom title text: Inugram / @username / first name / "Chats" / active folder name |
| FI047 | dialogs fab customization | inherited | 🐶 dialogs fab customization: main + secondary actions, hide-on-scroll, left-side |
| FI048 | "create as supergroup" toggle in group creation | inherited | 🐶 "create as supergroup" toggle in group creation |
| FI049 | deeplink / username / cached peer ID quick-open from… | inherited | 🐶 deeplink / username / cached peer ID quick-open from global search |
| FI050 | mutual contact icon in contacts list | inherited | mutual contact icon in contacts list |
| FI051 | customizable dialogs list pull-down action | inherited | customizable dialogs list pull-down action: reveal archive (stock), open archive directly (🐶 done right, without revealing the cell), open saved messages, open search, or disabled entirely. when the pull-down no longer leads to the archive, the archive row is hidden from the list and an "Archived Chats" entry appears in the drawer/overflow menu instead |
| FI052 | interactive chat preview | inherited | interactive chat preview (long-tap avatar): tappable bubbles, no tap-to-expand, no listened or watched receipts for ordinary voice and round video playback in preview |
| FI053 | community display modes | inherited | 🐶 community display modes: regular / open on avatar long-tap / invisible |
| FI054 | "select all" in the chat selection three-dot menu | inherited | "select all" in the chat selection three-dot menu (selects all loaded chats in the current folder tab) |
| FI216 | news in the navigation drawer | inherited | 🐶 news item, opens the news feed as a standalone page |
| FI217 | remembered news feed | upstream | Telegram 13.4.6 remembers the last selected feed (For You / Added) in News settings (2026-12-08) |
| FI218 | news reactions and comments | inherited | 🐶 news: interactive reactions bar and comments button under expanded posts |
| FI219 | save not yet downloaded media | inherited | "Save to Gallery" / "Save to Downloads" for not yet downloaded media (downloads first, also in albums and selection mode) |
| FI220 | disable telemetry | inherited | 🐶 disable telemetry (read metrics and feed events; likes/dislikes still go) |

### chats

| id | feature | status | details |
| --- | --- | --- | --- |
| FI055 | customizable sticker size - *ported from… | inherited | customizable sticker size - *ported from [Nekogram](https://github.com/Nekogram/Nekogram)* |
| FI056 | full-quality sticker previews in sticker sheets & emoji… | inherited | 🐶 full-quality sticker previews in sticker sheets & emoji panel (instead of blurry 90px thumbs; only on unmetered network or when already downloaded) |
| FI057 | show all recent stickers | inherited | show all recent stickers |
| FI058 | minimize sticker creator button in recent stickers | inherited | minimize sticker creator button in recent stickers |
| FI059 | sticker time overlay modes | inherited | sticker time overlay modes: show / 🐶 hide time / 🐶 hide on incoming / hide completely |
| FI060 | "Refresh" in the sticker/emoji pack menu | inherited | "Refresh" in the sticker/emoji pack menu |
| FI061 | edited-message display | inherited | edited-message display: compact pencil indicator and configurable primary timestamp |
| FI062 | toggleable message bubble tails | inherited | toggleable message bubble tails |
| FI063 | compact mode per chat type | inherited | 🐶 compact mode per chat type (channels, groups, private chats) |
| FI064 | jump-to-discussion button from comments | inherited | 🐶 jump-to-discussion button from comments |
| FI065 | jump-to-beginning button in calendar popup - *ported… | inherited | jump-to-beginning button in calendar popup - *ported from [Nekogram](https://github.com/Nekogram/Nekogram)* |
| FI066 | remember all clicked replies when jumping back via the… | inherited | remember all clicked replies when jumping back via the down-button |
| FI067 | keep bot draft messages at the bottom | inherited | 🐶 keep bot draft messages at the bottom |
| FI068 | long-press reply panel in "Replies" chat opens… | inherited | 🐶 long-press reply panel in "Replies" chat opens discussion group |
| FI069 | show a "Deleted message" placeholder for deleted messages | inherited | show a "Deleted message" placeholder for deleted messages |
| FI070 | hide pinned panel | inherited | hide pinned panel |
| FI071 | hide channel | inherited | hide channel, group preview (🐶) and replies (🐶) bottom bar (mute/join/etc) |
| FI072 | send message to discussion group without joining | inherited | send message to discussion group without joining |
| FI073 | member count on private invite sheets | inherited | 🐶 member count on private invite sheets (instead of "private group/channel"; like tdesktop) |
| FI074 | search | inherited | 🐶 search: media-type filters, combined sender + media filtering, and "show only matches" |
| FI075 | tapping a hashtag in a public channel defaults to the… | inherited | tapping a hashtag in a public channel defaults to the "This Chat" tab |
| FI076 | "from user" picker in search also finds users not in… | inherited | 🐶 "from user" picker in search also finds users not in chat by name, username, or cached user ID (like tdesktop) |
| FI077 | static pinned reactions in the reaction bar | inherited | static pinned reactions in the reaction bar |
| FI078 | reachable reactions bar | inherited | 🐶 reachable reactions bar (moved to the bottom of message menu) |
| FI079 | reachable "seen by" | inherited | 🐶 reachable "seen by" (moved to bottom of message menu) |
| FI080 | double-tap message actions | inherited | double-tap message actions (separate for incoming/outgoing/editable channel posts), 🐶 customizable double-tap delay |
| FI081 | hide keyboard on scroll | inherited | hide keyboard on scroll |
| FI082 | always show go-to-bottom button | inherited | always show go-to-bottom button (don't hide on scroll-down) |
| FI083 | web preview replacements | inherited | web preview replacements (e.g. twitter→fixupx), optionally applied when pasting links. if a replacement fails, try the original preview once |
| FI084 | strip tracking params | inherited | 🐶 strip tracking params (utm_*, fbclid, si, erid, Instagram igsi and rotating share tags, …) from links before opening and/or when pasting — *rules from AdGuard URL Tracking filter* |
| FI085 | resolve trackable share redirects | inherited | 🐶 resolve trackable share redirects (TikTok, SoundCloud and more) when pasting/opening |
| FI086 | unwrap redirect links | inherited | 🐶 unwrap redirect links (Google, YouTube, Facebook, Instagram, VK, Steam) along with tracking param stripping |
| FI087 | web preview refetch from menu | inherited | 🐶 web preview refetch from menu |
| FI088 | disable web preview limit on twitter-like websites | inherited | 🐶 disable web preview limit on twitter-like websites |
| FI089 | spoiler web previews | inherited | 🐶 spoiler web previews: when the preview-generating link is under a spoiler, cover the whole preview card too |
| FI090 | tap a web preview photo to open it in the photo viewer | inherited | tap a web preview photo to open it in the photo viewer |
| FI091 | tap the photo/video in the bot "What can this bot do?"… | inherited | 🐶 tap the photo/video in the bot "What can this bot do?" card to open it in the photo viewer |
| FI092 | "Preview" in the link long-tap menu | inherited | 🐶 "Preview" in the link long-tap menu: peek a t.me message link (public or private) as a chat preview at that exact message |
| FI093 | message details from menu | inherited | message details from menu (+ show json) |
| FI094 | per-message statistics from message menu | inherited | per-message statistics from message menu |
| FI095 | remove single message's file from cache from the message… | inherited | remove single message's file from cache from the message menu |
| FI096 | "Repeat" in message menu - re-send the same message to… | inherited | "Repeat" in message menu - re-send the same message to the same chat |
| FI097 | "Save to Downloads" for stickers & custom emoji | inherited | "Save to Downloads" for stickers & custom emoji (both in chat and in egs/sheets) |
| FI098 | "Send without pack" in the sticker preview menu | inherited | "Send without pack" in the sticker preview menu: re-uploads the sticker (once, later sends reuse the upload) so it arrives without a link to its pack |
| FI099 | customizable message context menu - reorder and hide… | inherited | customizable message context menu - reorder and hide items + long-tap forward/reply items + quick actions row (*ported from [NagramX](https://github.com/risin42/NagramX)*) |
| FI100 | customizable chat menu + extra actions: | inherited | customizable chat menu + extra actions:<br>· Recent actions<br>· Go to beginning<br>· Go to message by ID<br>· Delete my messages<br>· Statistics / Administrators / Permissions / Invite links (admin shortcuts) |
| FI101 | disable custom wallpaper and theme per chat | inherited | 🐶 disable custom wallpaper and theme per chat |
| FI102 | per-forum client-side topics layout override | inherited | per-forum client-side topics layout override (tabs/list/sidebar) from the profile menu |
| FI103 | read-only chat "admin" page for non-admins | inherited | read-only chat "admin" page for non-admins |
| FI104 | split media restriction toggles for stickers / gifs /… | inherited | split media restriction toggles for stickers / gifs / games / inline |
| FI105 | show id in profile | inherited | show id in profile, show user json |
| FI106 | long-tap the name in profile to copy it | inherited | long-tap the name in profile to copy it |
| FI107 | long-tap a selected user chip | inherited | long-tap a selected user chip (privacy exceptions, add members, etc.) to open their profile (channels open the chat instead) |
| FI108 | "Open Profile" in the join request preview menu | inherited | "Open Profile" in the join request preview menu |
| FI109 | long-tap the join requests top bar to open the full… | inherited | long-tap the join requests top bar to open the full requests page |
| FI110 | "Stop" button in a bot profile stops | inherited | "Stop" button in a bot profile stops (blocks) the bot instead of offering to delete the chat |
| FI111 | drag the pinned-music sheet by its header to… | inherited | 🐶 drag the pinned-music sheet by its header to scroll/expand the playlist |
| FI112 | long-tap inline callback button to copy text or callback… | inherited | long-tap inline callback button to copy text or callback data |
| FI113 | "select between messages" | inherited | "select between messages" (🐶 done right) |
| FI114 | lift 100-message selection cap | inherited | 🐶 lift 100-message selection cap (forwards/saves/deletes are auto-chunked) |
| FI115 | two-finger swipe over messages to select/deselect them | inherited | 🐶 two-finger swipe over messages to select/deselect them |
| FI116 | long-tap a message that failed to send to select it like… | inherited | 🐶 long-tap a message that failed to send to select it like any other, so failed messages can be deleted in bulk (tap still opens Retry/Delete) |
| FI117 | more bulk actions in message selection mode | inherited | more bulk actions in message selection mode (save, translate, gallery, pin/unpin, no-quote forward) |
| FI118 | three-dot menu in shared media selection mode | inherited | three-dot menu in shared media selection mode (save, gallery, no-quote forward, plugin actions) |
| FI119 | in-place message translation | inherited | in-place message translation, with optional web preview translation, original-text appending and on-device source-language auto-detection (hides Translate when already in your language) |
| FE254 | automatic instant view | active | locally extract readable articles on first load in the built-in browser |
| FI120 | instant view pages translator | inherited | instant view pages translator |
| FI121 | show original time/date in the forwarded header | inherited | show original time/date in the forwarded header, with regular, icon-only label, and compact one-line modes |
| FI122 | show forward count next to the view count on channel posts | inherited | show forward count next to the view count on channel posts |
| FI123 | long-tap forward bar | inherited | long-tap forward bar (above input) to cycle between regular / without sender / without caption |
| FI124 | long-tap a mention in a message to insert a name-mention… | inherited | long-tap a mention in a message to insert a name-mention into the input with custom text |
| FI125 | send inline bot results as regular messages | inherited | send inline bot results as regular messages (without "via @bot"): long-tap a result, or toggle it in the send menu of the media preview; in chats where inline bots are restricted, results are still shown and sent this way |
| FI126 | restrict/ban menu items the avatar long-tap menu | inherited | 🐶 restrict/ban menu items the avatar long-tap menu |
| FI127 | hide messages from blocked users | inherited | hide messages from blocked users: with a spoiler or completely - *partially ported from [Nekogram](https://github.com/Nekogram/Nekogram)*<br>· "show hidden messages" in the chat menu, to see a chat as sent until it is closed<br>· also hide messages from a custom list of users/channels without blocking them (via settings picker or profile menu)<br>· never applied inside the peer's own chat (their DM, or the hidden channel itself)<br>· optionally also hide replies to those users |

### message input / formatting

| id | feature | status | details |
| --- | --- | --- | --- |
| FI128 | customizable max input lines | inherited | 🐶 customizable max input lines (and bumped default) |
| FI129 | voice recorder moved into attachments drawer | inherited | 🐶 voice recorder moved into attachments drawer |
| FI130 | camera placement in the attach panel | inherited | 🐶 camera placement in the attach panel: instant (stock), static, floating button or bottom tab. the last two free up the grid cell |
| FI131 | custom formatting popup ui | inherited | 🐶 custom formatting popup ui (better ux for span manipulation), optionally with text labels instead of icons |
| FI132 | customizable text classifier | inherited | 🐶 customizable text classifier (native / improved / off) - reduces false positive expansions |
| FI133 | show custom emoji *after* regular ones in `:smile` emoji… | inherited | show custom emoji *after* regular ones in `:smile` emoji suggestion popup |
| FI134 | "delete for both/all" default checkbox state | inherited | "delete for both/all" default checkbox state |
| FI135 | edit text messages that are still sending | inherited | 🐶 edit text messages that are still sending: the queued request is rewritten in place (keeps order), or the edit is applied right after the send lands |
| FI136 | hide "send as" picker | inherited | hide "send as" picker (long-tap stickers button to reveal) |
| FI137 | round recorder: | inherited | round recorder:<br>· zoom slider below the video feed<br>· keep zoom on pinch release<br>· gentler exponential zoom curve (like in normal camera apps)<br>· toggle to disable dual-camera mode<br>· 640p output and up to 4 Mbps bitrate in recorder settings |
| FI138 | stock experimental voice/round recorder settings visible… | upstream | available through the stock debug menu in release builds since Telegram 13.4.6 (2026-12-08) |

### photo viewer

| id | feature | status | details |
| --- | --- | --- | --- |
| FI139 | Ultra HDR and PQ/HLG photos with HDR-capable displays -… | inherited | Ultra HDR and PQ/HLG photos with HDR-capable displays - *based on [NagramX](https://github.com/risin42/NagramX)* |
| FI140 | "hide with spoiler" toggle | inherited | "hide with spoiler" toggle |
| FI141 | "copy photo" / "copy frame" menu actions | inherited | "copy photo" / "copy frame" menu actions |
| FI142 | show dc + platform of the photo in menu | inherited | show dc + platform of the photo in menu |
| FI143 | seek bar for mp4 gifs | inherited | seek bar for mp4 gifs |
| FI144 | always use the modern speed-control rewind on long-press | inherited | always use the modern speed-control rewind on long-press |
| FI145 | mark public | inherited | mark public (fallback) / personal profile photos next to the date |

### admin / event log

| id | feature | status | details |
| --- | --- | --- | --- |
| FI146 | inline diff for message edits | inherited | 🐶 inline diff for message edits |
| FI147 | "ban member" confirmation | inherited | 🐶 "ban member" confirmation |
| FI148 | expanded message details | inherited | 🐶 expanded message details |

### accounts

| id | feature | status | details |
| --- | --- | --- | --- |
| FI149 | passkey login | inherited | passkey login |
| FI150 | qr login | inherited | qr login |
| FI151 | scan qr codes from gallery | inherited | scan qr codes from gallery (link desktop, web apps, contacts) |
| FI152 | password autofill hints in login | inherited | password autofill hints in login (for password managers) |
| FI153 | account limit raised to 16 | inherited | up to 16 accounts (premium gating disabled) |
| FI154 | customizable account order | inherited | 🐶 customizable account order |
| FI155 | launcher shortcut that asks which account to open | inherited | 🐶 launcher shortcut that asks which account to open |
| FI156 | per-account passcodes | inherited | per-account passcodes, hidden accounts, panic code, hidden settings deeplink - *ported from [Nekogram](https://github.com/Nekogram/Nekogram)* |
| FI157 | paranoia mode | inherited | 🐶 paranoia mode: pick chats/channels to hide everywhere; all secret chats hidden too; exit by typing a custom code in chat search; optionally switch to a chosen account on entry<br>· optional whitelist mode: hide everything *except* the picked chats (service notifications stay visible)<br>· optionally hide the Inugram settings entirely when enabled<br>· optionally disguise as stock Telegram when enabled<br>· optionally silence all notifications while enabled<br>· optionally hide all other accounts while enabled<br>· optionally collapse folder tabs (show only All Chats) while enabled<br>· optionally hide your own stories (ring, profile tabs, archive) while enabled<br>· optionally show Telegram Stars balance as 0 with no transactions or stats, and hide paid subscriptions and your own rating, while enabled<br>· optionally hide your own gifts (profile tab, collections, around the avatar, gift lists) on this device while enabled<br>· optionally hide the Money wallet and show Gram Earnings as 0 with no transactions or stats while enabled<br>· optional launcher long-press shortcut to enter it quickly (hidden while active) |
| FI158 | biometric confirmation before deleting/clearing a chat… | inherited | biometric confirmation before deleting/clearing a chat or logging out - *inspired by [Cherrygram](https://github.com/arsLan4k1390/Cherrygram)* |
| FI159 | import the Money wallet from raw ed25519 private key | inherited | import the Money wallet from raw ed25519 private key (+ support for 12 words rotation) - *engine patch from [gettele/money](https://github.com/gettele/money)*<br>· replace an imported key with 12 new words via an on-chain key rotation, offered once right after import - *inspired by [tele](https://github.com/nitreojs/tele)* |
| FI160 | "View in Explorer" for Money wallet addresses | inherited | "View in Explorer" for Money wallet addresses: in the My Money menu and on the profile wallet card |

### behavior

| id | feature | status | details |
| --- | --- | --- | --- |
| FI161 | bulletin with the error code when the server keeps… | inherited | 🐶 bulletin with the error code when the server keeps failing to deliver a message, so it doesn't just look stuck |
| FI162 | call confirmation | inherited | call confirmation |
| FI163 | HD call audio on Bluetooth | inherited | HD call audio on Bluetooth |
| FI164 | reaction confirmation in non-joined chats | inherited | 🐶 reaction confirmation in non-joined chats |
| FI165 | internal link confirmation | inherited | 🐶 internal link confirmation (tg://, t.me/…) |
| FI166 | support `tg://user?id=…` links | inherited | support `tg://user?id=…` links (opens the profile; user must be known locally) |
| FI167 | disable swipe-down to minimize the in-app browser | inherited | 🐶 disable swipe-down to minimize the in-app browser (only the minimize button collapses it) |
| FI168 | predictive back mode selector | inherited | predictive back mode selector<br>· 🐶 md3 predictive back for bottom sheets, the photo viewer and stories |
| FI169 | disable pull-to-next-channel | inherited | disable pull-to-next-channel |
| FI170 | disable swipe-to-unarchive | inherited | disable swipe-to-unarchive |
| FI171 | disable swipe-to-hide the General topic in the forum… | inherited | 🐶 disable swipe-to-hide the General topic in the forum topics list |
| FI172 | disable motion photos | inherited | disable motion photos (rendering + detection, in picker and in messages) |
| FI173 | disable notification chat bubbles | inherited | disable notification chat bubbles |
| FI174 | keep previous chats in the back stack when opening… | inherited | 🐶 keep previous chats in the back stack when opening another chat |
| FI175 | disable cloud drafts upload | inherited | 🐶 disable cloud drafts upload |
| FI176 | don't autoplay widgets | inherited | 🐶 don't autoplay widgets: widget messages show a placeholder and only start their engine after a tap |
| FI177 | disable wallpaper parallax | inherited | 🐶 disable wallpaper parallax |
| FI178 | disable scroll-snap in profile and settings | inherited | 🐶 disable scroll-snap in profile and settings |
| FI179 | reduce profile motion | inherited | 🐶 reduce profile motion (skip various enter animations, disable avatar scale-on-scroll effect, also in settings) |
| FI180 | prefer "Media" tab in profile over Gifts/Posts | inherited | 🐶 prefer "Media" tab in profile over Gifts/Posts |
| FI181 | "Send a gift" in profile menu | inherited | "Send a gift" in profile menu (stock hides it without billing), optional "Gift" header action button |
| FI182 | hide wallet balance chip in profile | inherited | hide wallet balance chip in profile |
| FI183 | recyclerlistview instant-tap | inherited | 🐶 recyclerlistview instant-tap |
| FI184 | open bottom-tab menus early by swiping up; open header… | inherited | open bottom-tab menus early by swiping up; open header menus by dragging down from the button and release on an item; flat highlight (not ripple) on menu hover |
| FI185 | faster downloads/uploads | inherited | faster downloads/uploads |
| FI186 | auto-disable the configured proxy while a VPN is active | inherited | auto-disable the configured proxy while a VPN is active; restored (2026-12-27) |
| FI187 | batch import proxy links from clipboard | removed | batch import proxy links from clipboard (one per line); removed with the proxy page (2026-12-15) |
| FI188 | send MP4 files attached through Files as playable videos… | inherited | send MP4 files attached through Files as playable videos without conversion |
| FI189 | enable muting | inherited | enable muting, quality changes, and cropping for AV1 and other video formats when Android provides a compatible decoder; conversion selects a decoder matching the video format, including software decoders |
| FI190 | sort attach panel albums by photo count instead of recency | inherited | sort attach panel albums by photo count instead of recency |
| FI191 | optimized attachment menu setting | inherited | 🐶 optimized attachment menu setting: [smoother animations](https://github.com/teidesu/inugram/pull/56) when opening photos and videos, large photos open at up to 1920px, with full quality loaded when zooming or editing; disables background blur in the media viewer |
| FI192 | "Minimize" option in the attach panel discard prompt to… | inherited | 🐶 "Minimize" option in the attach panel discard prompt to keep the selection (e.g. to choose a message to reply to) |
| FI193 | choose the media save folder | inherited | choose the media save folder (Inugram/Telegram) used for saved photos, videos, music and downloads |
| FI194 | original video quality option in quality picker | inherited | original video quality option in quality picker: send unedited videos unchanged regardless of codec or container; remove audio from H.264/HEVC videos without re-encoding |
| FI195 | remember last used settings in polls + reasonable defaults | inherited | remember last used settings in polls + reasonable defaults |
| FI196 | "Web search" | inherited | 🐶 "Web search" (stock in-app browser search engine) and actions from other apps (e.g. "Ask Claude") in the message text selection overflow menu (reorderable, toggleable) |

### annoyances

| id | feature | status | details |
| --- | --- | --- | --- |
| FI197 | hide trending stickers/emoji in egs | inherited | hide trending stickers/emoji in egs |
| FI198 | hide ai features | inherited | 🐶 hide ai features |
| FI199 | hide stories | inherited | hide stories |
| FI200 | hide voice hint | inherited | hide voice hint |
| FI201 | hide paid reaction upsell | inherited | hide paid reaction upsell |
| FI202 | hide hashtag suggestions in chat input | inherited | hide hashtag suggestions in chat input |
| FI203 | hide rich text editor button in chat input | inherited | hide rich text editor button in chat input |
| FI204 | hide repost to story | inherited | hide repost to story |
| FI205 | hide bot commands and webview buttons | inherited | 🐶 hide bot commands and webview buttons |
| FI206 | hide intro greeting + non-clickable custom intro sticker | inherited | hide intro greeting + non-clickable custom intro sticker |
| FI207 | hide server-pushed suggestions | inherited | 🐶 hide server-pushed suggestions |
| FI208 | disable phone number in chat title | inherited | disable phone number in chat title |
| FI209 | hide call button in chat title | inherited | hide call button in chat title (still in overflow menu) |
| FI210 | hide reactions send animation | inherited | hide reactions send animation |
| FI211 | simple | inherited | 🐶 simple (non-bouncy) attach panel animation |
| FI212 | disable notification bubbles | inherited | disable notification bubbles |
| FI213 | disable volume keys playing visible video with sound in chat | inherited | disable volume keys playing visible video with sound in chat |
| FI214 | disable quick share | inherited | disable quick share (long-tap share button → send to frequent contact without confirmation) |
| FI215 | disable auto-play when opening the pinned music player… | inherited | disable auto-play when opening the pinned music player on a profile |
| FI216 | translate button on the "What's new" page | inherited | translate button on the "What's new" page |

## patch list

every patch that ever existed on `main`, built from git history. `E` lived in the `entiny` group, `I` lived in an inugram group. patches with neither go by the first author.

### patches: entinyGram (532)

| id | patch | status | what | why / when |
| --- | --- | --- | --- | --- |
| E001 | id-in-profile | active | show peer id in profile |  |
| E002 | multi-account | active | increase account limit to 8, disable premium enforcement |  |
| E619 | multi-account-send-as | active | route group sender choices through the selected account and retain channel senders | |
| E003 | mutual-contact-icon | active | show mutual contact icon in user lists and chat member lists with auto-shifted tags |  |
| E004 | branding | active | entinyGram branding |  |
| E005 | translator | active | translation providers, language controls and banner preferences |  |
| E621 | interface-locales | active | register additional built-in interface languages and handle right-to-left layout and Sorani plurals | |
| E006 | two-finger-select | active | swipe with two fingers to select messages |  |
| E007 | attach-preview-caption-reorder | merged | fix attach caption handling when reordering photos in preview | squashed into a bigger patch (2026-11-10, 6f29ed0db) |
| E008 | regex-filter | removed | add custom regex and adblock content filter | the patch was empty (2026-08-15, bc450df86) |
| E009 | save-deleted-edited-messages | merged | save deleted and edited messages history | split into focused patches (2026-08-15, bc450df86) |
| E010 | save-self-destruct | active | allow saving self-destructing media |  |
| E011 | save-stories | active | allow saving any story to gallery without premium requirement |  |
| E012 | title-alignment | merged | center chat title/subtitle alignment; fix subtitle EXACTLY-width mismatch | squashed into a bigger patch (2026-09-17, b7b5ac938) |
| E013 | unlock-icons | merged | unlock premium app icons for all users | into protected content and screenshot patches (2026-08-19, 34e433191) |
| E014 | enable-premium-purchase | active | enable Premium purchase via invoice and PremiumBot |  |
| E015 | save-deleted-all-chats | merged | save deleted messages in non-channel chats | split into focused patches (2026-08-15, bc450df86) |
| E016 | ai-compose | active | client-side AI compose with custom endpoints |  |
| E561 | auto-rewrite | active | show auto-rewrite on classic send buttons and let users turn it off in the chat after a failed rewrite | |
| E562 | account-queue | merged | separate translation requests, cancellations and language choices by account and chat | squashed into `translation/translator` (2026-12-20) |
| E563 | outgoing-routing | merged | coordinate translation on send with auto-rewrite and cancel obsolete sends | squashed into `translation/input-translate` (2026-12-20) |
| E564 | chat-controls | merged | open per-chat settings from the translation bar and show the effective service | squashed into `translation/translator` (2026-12-20) |
| E565 | offline-models | merged | enable local language models for offline translation, merged into build-configuration (2026-12-16) | |
| E566 | paranoia-channels | active | keep chats hidden by paranoia mode out of the Channels search tab |  |
| E598 | paranoia-gifts-subscriptions | active | hide own gifts, paid subscriptions and the stars rating in paranoia mode |  |
| E599 | proxy-sponsor-stories | active | hide stories of channels you have not joined, together with the proxy sponsor chat |  |
| E628 | story-quality | active | select story playback and publishing quality independently | |
| E017 | bypass-noforwards | merged | allow forwarding from content-protected chats | into protected content and screenshot patches (2026-08-19, 34e433191) |
| E018 | abi-toggle | merged | add ABI filter toggle driven by ABI_FILTERS env var | squashed into a bigger patch (2026-08-16, 773f2e065) |
| E019 | unlock-chat-translation | merged | allow translating whole chats without premium | squashed into a bigger patch (2026-08-17, f08e67d30) |
| E020 | chat-ai-deeplink | active | handle tg://settings deeplinks in chat messages and enlarge the AI star drawable |  |
| E021 | local-build-number | merged | auto-increment local build code and ignore release output | squashed into a bigger patch (2026-08-16, 773f2e065) |
| E022 | night-theme-colors | removed | night theme background color tweaks | empty patch (2026-10-17, bb0936862) |
| E023 | rebase-leftover-fixes | merged | post-rebase fixes and minor cosmetic stock UI corrections | split into focused patches (2026-08-15, bc450df86) |
| E024 | translator-without-premium | merged | unlock translator without premium and fix emulator crash | squashed into a bigger patch (2026-08-17, f08e67d30) |
| E025 | gore-ui-fixes | merged | adapt colorful icons, Monet theme transitions, dialog inputs, and popups | split into focused patches (2026-08-15, bc450df86) |
| E026 | build-optimizations | merged | optimize release build resources and proguard keep rules | squashed into a bigger patch (2026-08-16, 773f2e065) |
| E027 | fix-url-parsing | active | fix link parsing and clickability |  |
| E028 | save-user-info | merged | save user info fields before server drops them | split into focused patches (2026-08-15, bc450df86) |
| E029 | post-forwards-count | replaced | show post forwards count between time and views | upstream post forwards count (2026-08-13, 9b275830b) |
| E030 | session-app-name | unknown | show real app name in the session list | squashed, but only 0% of its code is found today (2026-08-13, 098ff29bb) |
| E031 | api-credentials | merged | use registered entinyGram api credentials | squashed into a bigger patch (2026-08-13, 098ff29bb) |
| E032 | adblock | active | block sponsored messages, video ads and News feed ads |  |
| E033 | github-updater | removed | switch in-app updater to GitHub Releases API | github updater dropped (2026-09-21, 824f6ce2f) |
| E034 | ghost-mode | active | ghost mode with persistent local reads |  |
| E035 | unreader | merged | don't mark messages as read (unreader) | into ghost mode (2026-08-20, 23477de9c) |
| E036 | tos-per-category-save | merged | preserve self-destructing content and timed messages per-category | split into focused patches (2026-08-15, bc450df86) |
| E037 | sverklo-gitignore | removed | ignore sverklo state files | tool no longer used (2026-08-14, 29acc5236) |
| E038 | save-messages-extended | merged | refactor tos saving to use SavedMessagesHelper | split into focused patches (2026-08-15, bc450df86) |
| E039 | free-transcription | active | free AI Voice-to-Text transcription without Telegram Premium |  |
| E040 | colorful-icons-and-popups | active | adapt colorful icons, Monet theme transitions, dialog inputs, and popups |  |
| E041 | edited-time-display | merged | respect compact edited message display | into edited message date (2026-11-29, 03c1a868b) |
| E042 | message-persistence | replaced | preserve message history and saved deletions | save deleted messages rework (2026-10-27, 13465d06b) |
| E043 | r8-rule-cleanup | merged | remove duplicate R8 keep rule | squashed into a bigger patch (2026-08-16, 773f2e065) |
| E044 | send-message-hooks | merged | add send message persistence and forwarding hooks | into protected content and screenshot patches (2026-08-19, 34e433191) |
| E045 | settings-api-compat | active | keep settings cell APIs compatible |  |
| E046 | webrtc-audio-fix | merged | fix WebRTC audio track initialization | 100% of its code is still found (2026-10-06, e0973c903) |
| E047 | local-premium | active | unlock local premium features and client restrictions |  |
| E048 | allow-screenshots-and-copy | merged | allow screenshots and copying in protected chats | into protected content and screenshot patches (2026-08-19, 34e433191) |
| E049 | build-configuration | active | entinyGram build configuration with direct CommonMark table and strikethrough extensions and ML Kit translation |  |
| E050 | profile-actionbar-lifecycle | active | fix profile crashes and shared media scroll |  |
| E051 | hidden-star-gifts | removed | add hidden star gifts support in gifts catalog | the feature was broken (2026-09-16, bf8022c99) |
| E052 | chat-activity-layout-crash | active | prevent ChatActivity layout inconsistency crash in debug builds |  |
| E053 | deleted-message-styling | merged | make deleted messages semi-transparent | into protected content and screenshot patches (2026-08-19, 34e433191) |
| E054 | allow-screenshots | active | allow screenshots in chats and stories |  |
| E055 | content-protection-bypass | active | bypass content protection (bot banners, downloads, news, profile links and round PiP included), hint where to enable protected chats, and safely forward restricted messages |  |
| E056 | developer-badges | replaced | developer badges | remote badges (2026-09-08, 227612c17) |
| E057 | name-emoji-picker | removed | add emoji picker to name and surname fields in account settings | dropped in 13.2.1 rebase (2026-11-08, f452a5c3f) |
| E058 | adaptive-title-font-size | removed | shrink the centered chat title font to fit, like iOS | ios adaptive title was broken (2026-08-21, 5a929d1f1) |
| E059 | allow-screenshots-stories-fix | merged | fix Allow Screenshots not applying to the story viewer | squashed into a bigger patch (2026-09-27, 9b9750b3e) |
| E060 | force-relay-calls | active | force calls to relay through Telegram's servers instead of P2P |  |
| E061 | self-destruct-consolidation | merged | consolidate legacy self-destruct file-cache flag into SAVE_SELF_DESTRUCT_MEDIA | into one self-destruct setting (2026-08-22, 5c5066dc0) |
| E062 | suppress-screenshot-notification | merged | don't notify the other side when you screenshot a secret chat; merged into allow-screenshots (2026-12-06) |  |
| E063 | unlimited-fav-stickers | active | remove the local storage cap on favorite stickers and GIFs |  |
| E064 | unlimited-folder-chats | active | allow folders to include more chats than Telegram's server-side |  |
| E065 | unlimited-pinned-chats | active | allow extra local chat pins and offer to enable them when the pin limit is reached |  |
| E066 | open-by-user-id | active | allow opening user profile by numeric ID from message numbers |  |
| E067 | reply-icon-span-width | active | fix reply-header icon span reserving less width than it draws |  |
| E068 | archive-biometric-lock | active | gate opening Archived Chats behind biometric auth |  |
| E069 | avatar-corners | active | add customizable avatar corner radius |  |
| E070 | folder-tabs-customization | active | add folder tab customization: indicator stroke, bottom placement, hide archive from chat list |  |
| E071 | main-tabs-customize | active | add customizable bottom tabs: independent Contacts/Settings/Calls/Profile reorder and show/hide |  |
| E072 | show-spoilers-directly | active | add auto-reveal spoilers option (show text spoilers without tapping) |  |
| E073 | remove-dump-canvas | active | remove the debug-only "Dump Canvas" menu entries |  |
| E074 | auto-marquee | active | scroll overflowing action bar, chat header and profile titles automatically | split out non-marquee concerns into E576–E581 (2026-12-20) |
| E075 | keep-downloads-in-background | removed | keep chat downloads alive in the background, and never cancel a download the archive started… | caused download problems (2026-11-15, 21f4b60ab) |
| E076 | dialogs-title-text | active | show custom title text on the dialogs list, with an option for the archive |  |
| E077 | poll-show-results-before-vote | removed | show poll results before voting | server sends no results before voting (2026-10-03, 505fc1e20) |
| E078 | send-round-video | active | add option to send any gallery video as a round video note |  |
| E079 | gif-restriction-bypass | merged | bypass GIF-only chat restrictions by sending as video | squashed into `entiny/content-protection-bypass` (2026-12-05) |
| E080 | redundant-lang-code-native-calls | active | remove redundant per-account loop around ConnectionsManager.setLangCode |  |
| E081 | optimize-build | merged | remove unused Android Auto/referrer integration and ignore local CMake artifacts | squashed into a bigger patch (2026-10-03, 8ff75e826) |
| E082 | ios-bottom-navigation-bar | active | add an iOS-style wide bottom navigation bar |  |
| E083 | ios-chat-header | merged | iOS-style chat header + adaptive width | squashed into a bigger patch (2026-09-17, b7b5ac938) |
| E084 | ios-chats-tab-first-folder | merged | return to the first folder when tapping the already-selected Chats tab | squashed into a bigger patch (2026-11-10, 6f29ed0db) |
| E085 | material3-progress | unknown | add M3 Expressive wavy progress indicator | reason not found, 0% of its code is found today (2026-09-02, 7b55d54cf) |
| E086 | fix-beta-app-detection | unknown | fix isBetaApp() to recognize our own beta package name | squashed, but only 0% of its code is found today (2026-09-27, 9b9750b3e) |
| E087 | log-categories | removed | add per-category log capture (auto-detected from caller) | category logger dropped in settings refactor (2026-09-27, 9b9750b3e) |
| E088 | hide-channel-share-button | active | add a toggle to hide the channel share button |  |
| E089 | md3-sections-textcell-fix | active | textCell layout fixes |  |
| E090 | popup-swipeback-live-blur | active | keep swipeback submenu pages transparent over a live blur3 popup background |  |
| E091 | selection-no-quote | active | add No-Quote button option to the message selection bar |  |
| E092 | wide-channel-posts | active | stretch channel posts, photos and albums to the chat width |  |
| E093 | ccache-detect-fallback | merged | don't hard-crash Gradle sync when ccache detection has no POSIX shell | squashed into a bigger patch (2026-09-05, cc28a81e9) |
| E094 | amoled-theme | merged | add a standalone true-black AMOLED theme (independent of Monet) | squashed into a bigger patch (2026-11-10, 6f29ed0db) |
| E632 | ghost-receipt-scope | active | Keep secret media receipts and live joins scoped to the current account | |
| E095 | customizable-settings-rows | active | let the Settings screen and My Profile info rows be reordered and hidden |  |
| E096 | disable-call-rating | active | allow disabling the post-call rating prompt |  |
| E097 | hide-attach-emoji-premium-upsells | active | add toggles to hide premium upsells in the attach menu and emoji panel |  |
| E098 | hide-dialogs-banners | merged | allow hiding chat-list banners, PSA promo, and startup permission nags | squashed into a bigger patch (2026-11-10, 6f29ed0db) |
| E099 | hide-gift-elements | active | allow hiding gift, premium and story elements across profile and chat |  |
| E100 | hide-profile-similar-gifts-tabs | active | add toggles to hide the Gifts and Similar Channels profile tabs |  |
| E101 | session-version-display | merged | clean up session app_version display (strip build git-sha suffix) | squashed into a bigger patch (2026-09-27, 9b9750b3e) |
| E102 | round-recorder-zoom-buttons | unknown | add fixed zoom-level buttons (1x/2x/3x/5x/10x) to the round-video recorder | squashed, but only 5% of its code is found today (2026-10-13, 85c48cef1) |
| E103 | non-island-shared-media-scroll | merged | fix shared-media list not scrolling once the flat (non-island) tab bar is docked | code cleanup squash (2026-11-02, 565ebf127) |
| E104 | sticker-maker-segmentation-crash | active | guard ML Kit subject segmentation client creation against missing module crash |  |
| E105 | osmdroid-provider-wiring | active | actually select the osmdroid maps provider when InuConfig.MAP_PROVIDER is set to OSM_LITE |  |
| E106 | translate-debug-logging | removed | add InuTranslate debug logging for banner investigation | temporary diagnostics (2026-09-09, 90b32b651) |
| E107 | remote-badges | merged | fill bot_verification_icon from the remote badge registry | code cleanup squash (2026-11-02, 565ebf127) |
| E108 | simple-text-view-right-slot | active | add left and second right drawable click slots to SimpleTextView | fixed duplicate fields and merged E115 (2026-12-20) |
| E109 | badge-tap-bulletin | merged | show an info bulletin when tapping a dev badge in a profile; merged into premium-badge-dialogs (2026-12-06) |  |
| E110 | chat-menu-live-reorder | active | re-apply the chat menu order without reopening the chat |  |
| E111 | contact-emoji-picker | removed | add emoji picker to contact first/last name fields | dropped in 13.2.1 rebase (2026-11-08, f452a5c3f) |
| E112 | gitignore-hygiene | merged | ignore local build artifacts CMake leaves behind (.cxx, .kotlin, .local_build_number) | squashed into a bigger patch (2026-09-17, b7b5ac938) |
| E113 | local-custom-emoji | active | send premium custom emoji as local emoji links |  |
| E114 | settings-search-uppercase | merged | fix settings search finding nothing for a capitalised query; merged into settings-search-history (2026-12-06) |  |
| E115 | simple-text-view-left-slot | merged | add a left-drawable click slot to SimpleTextView, mirroring the existing right one | squashed into `appearance/simple-text-view-right-slot` (2026-12-20) |
| E116 | translate-banner-overrides | merged | add instant translate banner and ignore-translations-disabled overrides | squashed into a bigger patch (2026-09-17, b7b5ac938) |
| E117 | translate-optout-without-premium | merged | let non-premium users opt out of the translate bar | squashed into a bigger patch (2026-09-17, b7b5ac938) |
| E118 | debug-animation-jank | removed | log chat-open animation jank behind extra debug logs | temporary diagnostics (2026-09-14, 8208e7f48) |
| E119 | fast-resend-login-code | removed | skip the login code countdown on confirmation | settings refactor (2026-10-01, cd6f0ce11) |
| E120 | parallel-account-init | active | parallelize secondary-account init on cold start |  |
| E121 | positional-format-args | active | pin implicit %s/%d format args to explicit positions in strings.xml |  |
| E122 | translate-target-language-override | merged | route translation target language through the fork's global setting | squashed into a bigger patch (2026-10-03, 8ff75e826) |
| E123 | delete-failed-proxies | removed | add a "Delete Failed Proxies" action to the proxy list | dropped after translator audit (2026-09-19, e6bf39ce4) |
| E124 | preserve-media-cache-fallback | unknown | fall back to the archived copy when a preserved message's cache is gone | squashed, but only 0% of its code is found today (2026-10-03, 8ff75e826) |
| E125 | feed-menu-entry | active | open Telegram News from the chat menu and bottom tab bar |  |
| E626 | news-reading | active | filter loaded News posts and save selected text offline | |
| E126 | dialogs-menu-customization | active | customize the dialogs menu entries |  |
| E127 | small-gifs | active | allow displaying GIFs as compact 120dp thumbnails |  |
| E128 | startup-optimizations | merged | fast binary cache and eliminate redundant reload in LocaleController | squashed into `accounts/parallel-account-init` (2026-12-16) |
| E129 | forward-pro | removed | forward Pro: quick toggles, edit before forward, comment format and order | forward pro removed later (2026-11-29, c05433f80) |
| E130 | round-recorder-60fps-and-exposure-lock | merged | round recorder frame rate up to 60 fps | AE lock removed (2026-12-05); squashed into `entiny/round-video-recorder` (2026-12-05) |
| E131 | feed-bottom-tab | merged | add Feed as a selectable bottom tab | squashed into a bigger patch (2026-09-17, b7b5ac938) |
| E132 | recent-chats | active | add a Recent Chats quick-switcher |  |
| E133 | expired-media-refresh | merged | refresh the chat row when a self-destruct/once-view message is force-expired | squashed into a bigger patch (2026-11-10, 6f29ed0db) |
| E134 | instant-mark-reactions-read | active | mark all reactions read immediately by tapping or holding the reactions button |  |
| E135 | pill-stack | active | pill stack |  |
| E136 | translate-restrictions | merged | restrict translation to allowed languages, without the premium gate | squashed into a bigger patch (2026-10-03, 8ff75e826) |
| E137 | dialog-avatar-tap-profile | merged | add an option to open a chat's profile by tapping its avatar in the chat list | squashed into a bigger patch (2026-11-10, 6f29ed0db) |
| E138 | proxy-management | removed | add proxy list management: bulk delete/ping, and save without connecting | dropped in 13.2.1 rebase (2026-11-08, f452a5c3f) |
| E139 | translate-bugfixes | merged | fix stock-side translation hooks | squashed into a bigger patch (2026-10-03, 8ff75e826) |
| E140 | confirm-before-sending | active | confirm before sending |  |
| E141 | hijri-calendar | plugin | add Hijri/Persian calendar display option | calendar systems moved to plugins (2026-10-07, 662d7deda) |
| E142 | input-translate | active | input message translation and enter view actions |  |
| E143 | ios-input-bar | active | add the iOS-style input bar and keep its layout and glass lightweight |  |
| E144 | folder-icons | active |  |  |
| E145 | local-folders | active |  |  |
| E146 | burn-keep-copy | replaced | burn once-view media after saving a copy | one-time media rework (2026-10-27, e3734db9e) |
| E147 | burn-voice-round | merged | burn one-time voice and round videos | squashed into a bigger patch (2026-11-10, 6f29ed0db) |
| E148 | ios-editor-send-icon | merged | fix white send icon in photo editor | squashed into a bigger patch (2026-09-27, 9b9750b3e) |
| E149 | no-forward-selection-cap | active | lift 100-message selection cap in search and profile media |  |
| E150 | poll-results-before-vote-fix | removed | fix poll results before vote | server sends no results before voting (2026-09-27, 9b9750b3e) |
| E151 | mention-separator | active | separator after mention |  |
| E152 | anticensorship | removed | add the optional websocket tunnel and leak guard hooks in the connections manager, both behind… | removed with FE152 in favor of plugins (2026-12-15) |
| E153 | hide-pinned-forever | merged | hide pinned messages forever per chat | squashed into a bigger patch (2026-11-10, 6f29ed0db) |
| E154 | legacy-stripe | merged | use stock stripe-android 2.0.2 for card tokenization | squashed into a bigger patch (2026-09-27, 9b9750b3e) |
| E155 | settings-accounts | active | optional accounts list on the settings screen |  |
| E156 | new-contact-default-account | active | don't crash saving a new contact on cloud-default devices |  |
| E157 | unified-push | active | unifiedPush as a push provider |  |
| E158 | contacts-debug | removed | temporary contacts diagnostics | temporary diagnostics (2026-09-24, d5c254edc) |
| E159 | diag-probes | removed | diag probes for server requests and updates | temporary diagnostics (2026-09-24, d5c254edc) |
| E160 | liquid-glass-controls | active | add angle and intensity controls for the Liquid Glass refraction effect |  |
| E161 | disable-profile-avatar-blur | removed | add a toggle to disable the profile avatar blur/frost effect | duplicate switch (2026-11-30, a41ca3381) |
| E162 | chat-input-match-font-size | active | add a toggle to match the chat input text size to the message font size |  |
| E163 | fix-lingering-music-notification | dropped | fix music player notification session never being released | gone after a rebase or sync (2026-10-06, e0973c903) |
| E164 | presence-color-dots | plugin | presence color dots | moved to a plugin (2026-12-02, d26dc4ee9) |
| E165 | centered-header-fixes | merged | fix compact pill clipping, avatar dots, and profile transition jitter | 87% of its code is still found (2026-11-09, 9591dea20) |
| E166 | disable-audiotrack-playback-params | merged | disable AudioTrack playback params to prevent stuck audio on pause | squashed into a bigger patch (2026-11-10, 6f29ed0db) |
| E167 | hide-recent-chats-shortcut | merged | add a setting to hide recent chats from the app icon's shortcut menu | squashed into a bigger patch (2026-10-13, 85c48cef1) |
| E168 | theme-switch-recovery | active | theme switch recovery for Android 17 and Monet ROMs |  |
| E169 | ci-beta-detection | merged | detect CI beta builds with one application ID | squashed into a bigger patch (2026-10-08, 2dca54fd8) |
| E170 | clock-format | active | clock format |  |
| E171 | translate-in-send-preview | merged | translate in send preview menu | squashed into a bigger patch (2026-10-13, 85c48cef1) |
| E172 | translate-preview-fixes | merged | fix send preview translation | squashed into a bigger patch (2026-10-13, 85c48cef1) |
| E173 | main-tabs-search-layout | merged | finish separate bottom search tab | squashed into a bigger patch (2026-10-13, 85c48cef1) |
| E174 | main-tabs-separate-search | active | separate bottom search tab |  |
| E175 | chat-header-no-pill | merged | hide chat header pill background | squashed into a bigger patch (2026-10-13, 85c48cef1) |
| E176 | animated-preview-speed-fix | active | slow animated previews in chats |  |
| E177 | badge-emoji-size | merged | scale entiny badge emoji | code cleanup squash (2026-11-02, 565ebf127) |
| E178 | confirm-send-preview-fix | merged | fix confirm send GIF preview actions and send flow | squashed into a bigger patch (2026-10-03, 8ff75e826) |
| E179 | ios-input-slowmode-fix | merged | fix slowmode pill and iOS input bar layout | squashed into a bigger patch (2026-09-30, 0ab3b24c7) |
| E180 | presence-dots-ttl-overlap | merged | presence dots overlapping one-time chat badge | squashed into a bigger patch (2026-10-03, 8ff75e826) |
| E181 | push-service-foreground | active | background push service |  |
| E182 | liquid-glass-live-update | unknown | refresh liquid glass settings | reason not found (2026-11-09, 9591dea20) |
| E183 | auto-save-one-time | replaced | auto-save view-once media | one-time media rework (2026-10-27, e3734db9e) |
| E184 | auto-save-stories | merged | auto-save viewed stories | squashed into a bigger patch (2026-10-13, 85c48cef1) |
| E185 | saved-deleted-capture | merged | capture deleted messages before storage cleanup | into message persistence (2026-10-20, 653f7b3ee) |
| E186 | archive-lock-once | merged | ask for the archive lock once per opening | squashed into a bigger patch (2026-10-13, 85c48cef1) |
| E187 | chat-header-avatar-slot-fix | merged | fix chat header avatar slot | squashed into a bigger patch (2026-10-13, 85c48cef1) |
| E188 | chat-header-light-colors | merged | readable chat header colors on light wallpapers | squashed into `entiny/auto-marquee` (2026-12-05); restored in E578 (2026-12-20) |
| E189 | feed-header-no-pill | merged | feed header no pill | squashed into a bigger patch (2026-10-13, 85c48cef1) |
| E190 | ios-input-button-spacing | merged | tighten ios input button spacing | squashed into a bigger patch (2026-09-30, 0ab3b24c7) |
| E191 | main-tabs-search-gap | merged | reduce separate search button gap | squashed into a bigger patch (2026-10-13, 85c48cef1) |
| E192 | main-tabs-search-tuck | merged | tuck the separate search button 4dp away | squashed into a bigger patch (2026-10-13, 85c48cef1) |
| E193 | share-caption-clear | active | clear removed shared captions |  |
| E194 | translate-failure-bulletin | merged | one translation failure bulletin at a time | squashed into a bigger patch (2026-10-13, 85c48cef1) |
| E195 | proxy-link-alert | removed | proxy link alert | dropped in 13.2.1 rebase (2026-11-08, f452a5c3f) |
| E196 | pill-stack-in-header | merged | pill stack in the top bar | squashed into a bigger patch (2026-10-03, 8ff75e826) |
| E197 | call-rotation | active | rotate the call screen |  |
| E198 | input-menu-reserve | merged | reserve room for the input menu button | squashed into a bigger patch (2026-11-10, 6f29ed0db) |
| E199 | ios-rich-button-gap | merged | more room between the expand and send buttons | squashed into a bigger patch (2026-09-30, 0ab3b24c7) |
| E200 | recent-chats-sidebar | merged | recent chats sidebar | squashed into a bigger patch (2026-10-13, 85c48cef1) |
| E201 | recent-chats-strip | merged | recent chats strip under folders | squashed into a bigger patch (2026-10-13, 85c48cef1) |
| E202 | background-service-toggle | merged | background service toggle | squashed into a bigger patch (2026-10-03, 8ff75e826) |
| E203 | device-spoof | active | device spoof |  |
| E204 | ai-summary-inline | merged | ai summary inline | squashed into `translation/translator` (2026-12-20) |
| E205 | m3-tabs-full-width | merged | lay out full-width Material 3 bottom tabs and align their icons | squashed into `entiny/main-tabs-separate-search` (2026-12-05) |
| E206 | service-notification-icon | merged | service notification icon | squashed into a bigger patch (2026-10-03, 8ff75e826) |
| E207 | voice-preview-no-confirm | merged | no voice confirm in recording preview | squashed into a bigger patch (2026-10-03, 8ff75e826) |
| E208 | media-size | active | media size badge |  |
| E209 | animated-file-drawable-recycle-crash | active | fix crash when recycling AnimatedFileDrawable off-thread |  |
| E210 | hide-reactions-overlay | active | hide the fullscreen reaction overlay |  |
| E211 | m3-tabs-alignment | merged | m3 bottom tabs icon alignment | squashed into a bigger patch (2026-12-01, 0f2c59ac8) |
| E212 | remember-selected-folder | merged | remember selected folder | squashed into a bigger patch (2026-11-10, 6f29ed0db) |
| E213 | attach-camera-square | merged | square camera tile in attach gallery | squashed into a bigger patch (2026-11-10, 6f29ed0db) |
| E214 | feed-chatactivity | removed | embed the feed into ChatActivity search mode | custom feed replaced by Telegram News (2026-12-04, 6c5abd888) |
| E215 | chat-header-pill-bounds | merged | chat header hidden pill no longer paints over the chat | squashed into a bigger patch (2026-10-13, 85c48cef1) |
| E216 | restore-archived-media | merged | preserve and restore archived media; merged into kept-media (2026-12-06) |  |
| E217 | save-selected-files | active | save selected files from profile media and search |  |
| E218 | local-names | active | local names, photos and bios |  |
| E219 | collapsed-quote-link-highlight | active | collapsed quote link highlight stays inside the quote |  |
| E220 | folder-tags-local-premium | merged | keep folder tags on with local premium | squashed into `entiny/local-folders` (2026-12-05) |
| E221 | ios-input-top-icons-gap | merged | ios input top icons keep compact offset | squashed into a bigger patch (2026-10-13, 85c48cef1) |
| E222 | logs-respect-toggle | active | respect the logs toggle and redact sensitive data in logs |  |
| E223 | round-recorder-remember-exposure | merged | remember round recorder exposure | squashed into a bigger patch (2026-10-13, 85c48cef1) |
| E224 | rtl-checkbox-text | active | fix clipped checkbox text in rtl |  |
| E225 | hide-chat-avatar | active | entiny__hide-chat-avatar: option to hide the chat header avatar |  |
| E226 | always-show-downloads | active | entiny__always-show-downloads: always show the downloads button in the chats header |  |
| E227 | clown-avatar-blocked | plugin | clown avatar for blocked users | moved to a plugin (2026-12-02, 26b0113af) |
| E228 | hide-message | merged | hide message | squashed into a bigger patch (2026-11-10, 6f29ed0db) |
| E229 | inapp-notification-vibration | active | in-app notification vibration |  |
| E230 | agp-9 | merged | aGP 9.4.0, Gradle 9.6.0, target SDK 37 | squashed into a bigger patch (2026-10-08, 2dca54fd8) |
| E231 | concept-launcher-icons | active | launcher icons: concept set, round icon, old alias and splash theme | atomic icon switching on Android 13+ and per-icon press feedback |
| E232 | forum-search-back | merged | forum search back | squashed into a bigger patch (2026-11-10, 6f29ed0db) |
| E233 | topic-icon-inset | merged | topic icon inset in header | squashed into a bigger patch (2026-11-10, 6f29ed0db) |
| E234 | no-vibration | active | disable vibration across the app |  |
| E235 | restricted-message-flag | merged | message-level noforwards respects restricted forward toggle | into content protection bypass (2026-10-20, d43c39339) |
| E236 | many-accounts-warning | active | warn when adding more than 8 accounts |  |
| E237 | plugins-gradle-fixes | merged | plugins gradle: AGP 9 source sets, Windows bindgen/libclang | squashed into a bigger patch (2026-10-08, 2dca54fd8) |
| E238 | app-icon-round | merged | round app icon selector | squashed into a bigger patch (2026-10-08, 2dca54fd8) |
| E239 | feed-media-channel-name | merged | feed channel name on media posts | squashed into a bigger patch (2026-10-13, 85c48cef1) |
| E240 | premium-badge-dialogs | active | show premium badges in chat titles and dialogs |  |
| E241 | share-intent-lag | active | share intent doesn't freeze ui |  |
| E242 | splash-icon-theme | merged | splash theme per app icon | squashed into a bigger patch (2026-10-08, 2dca54fd8) |
| E243 | drawer-keep-options-menu | merged | keep three-dot menu with side menu | squashed into a bigger patch (2026-11-10, 6f29ed0db) |
| E244 | keep-screen-on-recording | active | keep screen on while recording |  |
| E245 | keyboard-scroll-typing | merged | keep keyboard while typing | squashed into a bigger patch (2026-11-10, 6f29ed0db) |
| E246 | android-auto-cleanup | active | remove Android Auto integration |  |
| E247 | inu-build-support | active | build support stuff for fork-specific code: - added kotlin - bumped min sdk to 26, removed… |  |
| E248 | read-time | merged | show the time the other side read your private messages | squashed into a bigger patch (2026-11-10, 6f29ed0db) |
| E249 | last-seen | removed | keep the last seen time visible after a contact hides their status | could show a wrong time (2026-11-29, a7ac14d2d) |
| E250 | contact-changes | merged | log name, username, bio and photo changes of contacts | squashed into a bigger patch (2026-11-10, 6f29ed0db) |
| E251 | md3-player | active | md3 player |  |
| E252 | app-icon-picker | active | app icon picker with a Telegram launcher preset | issue #152 |
| E253 | system-folders | active | system folders with recommended folder entries |  |
| E254 | proxy-menu | removed | proxy list menu with ping, delete and copy actions | dropped in 13.2.1 rebase (2026-11-08, f452a5c3f) |
| E255 | notifications-channel-scope | active | scope system notification channel mutes |  |
| E256 | topics-panel-redraw-storm | active | stop topics panel redraw storm |  |
| E257 | folder-empty-on-switch | merged | fix folders opening empty | squashed into a bigger patch (2026-11-10, 6f29ed0db) |
| E258 | movable-chats-tab | merged | movable chats tab in bottom tabs | squashed into `entiny/main-tabs-separate-search` (2026-12-05) |
| E259 | chat-header-pill-width | merged | chat header pill covers the full title width | squashed into a bigger patch (2026-10-13, 85c48cef1) |
| E260 | edit-stale-message-object | active | keep edited message object in sync with replacements |  |
| E261 | reaction-read-sync | active | various fixes for stale unread reactions |  |
| E262 | unread-badge-on-back-button | merged | unread counter on chat header back button | squashed into `entiny/auto-marquee` (2026-12-05); restored in E579 (2026-12-20) |
| E263 | reply-background | active | customize reply quote background and colors |  |
| E264 | photo-viewer-null-stop-scroll | dropped | prevent PhotoViewer null crash | gone in a merge commit |
| E265 | feed-reading-fixes | unknown | feed unread and scroll fixes | squashed, but only 0% of its code is found today (2026-10-13, 85c48cef1) |
| E266 | archive-persistence-fixes | merged | archive persistence fixes | into message persistence (2026-10-20, 653f7b3ee) |
| E267 | local-message-edit | active | edit message text locally |  |
| E268 | force-wallet | active | force wallet availability |  |
| E269 | chat-snowflakes | active | honor the chat and app bar snowflake settings even in Lite Mode |  |
| E270 | log-redaction | merged | redact sensitive data in logs | code cleanup squash (2026-11-02, 565ebf127) |
| E271 | folders-bottom-glass | removed | glass behind bottom folders bar | dropped in 13.2.1 rebase (2026-11-08, f452a5c3f) |
| E272 | hide-reactions | active | hide reactions |  |
| E273 | local-pins-order | merged | keep local pins in order after folder edits | squashed into a bigger patch (2026-11-10, 6f29ed0db) |
| E274 | sticker-pack-zip | active | sticker pack ZIP download |  |
| E275 | send-as-sticker | active | send photo as sticker |  |
| E276 | chat-presence-dots | plugin | online dots in chats | moved to a plugin (2026-12-02, d26dc4ee9) |
| E277 | bot-account-updates | active | bot account updates after long gap |  |
| E278 | hide-dialog-preview | merged | hide last message preview | squashed into a bigger patch (2026-11-10, 6f29ed0db) |
| E279 | light-status-bar-insets | active | light status bar icons on android 15 |  |
| E280 | reply-quote-command-color | merged | bot command color in reply quotes; merged into reply-background (2026-12-06) |  |
| E281 | hidden-undeletable-dialogs | merged | keep undeletable dialogs hidden | squashed into a bigger patch (2026-11-10, 6f29ed0db) |
| E282 | next-audio-controls | active | next audio controls |  |
| E283 | dialogs-m3-sections | active | material 3 sections in dialogs |  |
| E284 | bottom-tabs-lift | merged | raise the bottom bar and add a start tab option | squashed into `dialogs/main-tabs-separate-search` (2026-12-20) |
| E285 | forum-m3-sections | merged | forum topic card sections | squashed into a bigger patch (2026-11-10, 6f29ed0db) |
| E286 | saved-media-date | active | message date in saved file names |  |
| E287 | topics-lazy-views | unknown | lazy topics fragment views | squashed, but only 5% of its code is found today (2026-11-10, 6f29ed0db) |
| E288 | public-media-lookup | active | fix media lost after restart when saved to public dir |  |
| E289 | retro-views | removed | retro mode | retro mode dropped (2026-10-21, 2b715419c) |
| E290 | chat-blur-resume-settle | active | chat blur resume settle |  |
| E291 | infinite-folder-swipe | active | infinite folder swipe |  |
| E292 | restricted-quote-reply | active | quote restricted posts into other chats |  |
| E293 | quote-keyboard | merged | open keyboard after quoting into another chat | squashed into a bigger patch (2026-11-10, 6f29ed0db) |
| E294 | side-button-action | active | share button action |  |
| E295 | contact-link-query | active | phone book contact links open the chat |  |
| E296 | user-info-saver | merged | save user info for non-contacts | squashed into a bigger patch (2026-11-10, 6f29ed0db) |
| E297 | system-folders-recommended | merged | system folders via recommended folders | squashed into a bigger patch (2026-11-10, 6f29ed0db) |
| E298 | translate-on-send | merged | translate on send | squashed into `entiny/input-translate` (2026-12-05) |
| E299 | proxy-rotation-fix | merged | keep proxy rotation alive when a check never returns or every proxy fails, and fix the enabled…; merged into proxy-settings (2026-12-06) |  |
| E300 | scheduled-first-message | upstream | keep the first scheduled message button | fixed in a stock patch (2026-10-26, 9396ad1d9) |
| E301 | photoviewer-stickermaker-npe | active | photo viewer sticker maker crash |  |
| E302 | wallet-delete-npe | active | wallet delete crash |  |
| E303 | start-tab | merged | choose which bottom tab opens first | code cleanup squash (2026-11-02, 565ebf127) |
| E304 | tab-counter-default | active | show unread counter on the All chats tab on cold start |  |
| E305 | plugin-dev-provider | active | let the plugin cli write plugin-dev files through a provider |  |
| E306 | animated-cache-retry-loop | active | stop the animated cache retry loop when the cache file cannot be created |  |
| E307 | emoji-view-observer-leak | upstream | fix emoji view observer leak | fixed upstream (2026-11-02, 63e1aeb15) |
| E308 | rtl-gradient-ellipsize | active | show the logical start of truncated RTL text in gradient-ellipsized views |  |
| E309 | dialogs-menu-proxy | merged | option to hide the proxy entry in the dialogs menu | squashed into a bigger patch (2026-11-10, 6f29ed0db) |
| E310 | safe-editable-spans | active | guard span queries against a framework crash in IME cursor updates |  |
| E311 | settings-search-history | active | delete single entries from the settings search history with a long tap |  |
| E312 | faster-downloads-byte-budget | removed | faster downloads also lift the byte budget and connections for non-premium accounts | dropped in 13.2.1 rebase (2026-11-08, f452a5c3f) |
| E313 | send-videos-hd | active | send videos and photos in HD |  |
| E314 | forward-pro-comment-order | active | forward pro comment position toggle | restored as an optional sheet control for FE115 |
| E315 | forward-pro-comment-format | active | forward pro comment formatting menu | restored as an optional sheet control for FE115 |
| E316 | ghost-hide-seen-mentions | removed | ghost mode hide seen mentions | ghost mode extras cut (2026-11-10, 6f29ed0db) |
| E317 | bottom-tabs-hide-on-scroll | active | add option to hide bottom tabs on scroll |  |
| E318 | edit-history | merged | edit history hooks | squashed into `archive/save-deleted-messages` (2026-12-16) |
| E319 | save-deleted-chat | merged | save deleted messages: chat and delete hooks | squashed into a bigger patch (2026-11-10, 6f29ed0db) |
| E320 | save-deleted-core | merged | save deleted messages: core storage hooks | squashed into a bigger patch (2026-11-10, 6f29ed0db) |
| E321 | save-deleted-ui | merged | save deleted messages: bubble marker and time tap | squashed into a bigger patch (2026-11-10, 6f29ed0db) |
| E322 | one-time-peek | merged | burn once-view media after saving a copy; merged into save-self-destruct (2026-12-06) |  |
| E323 | suggest-emoji-crash | active | emoji suggestion bar crash |  |
| E324 | ios-chat-list | merged | iOS-style chat list | squashed into a bigger patch (2026-11-10, 6f29ed0db) |
| E325 | ios-message-menu | active | open the iOS-style message menu and select actions with gestures |  |
| E326 | rich-editor-media-caption | active | rich editor crash on media without caption |  |
| E327 | slowmode-forward-album | active | slow mode counts a forwarded album once |  |
| E328 | profile-add-animation-crash | merged | profile crash on row add animation | code cleanup squash (2026-11-02, 565ebf127) |
| E329 | monet-m3-style | merged | monet material 3 theme set | squashed into a bigger patch (2026-11-10, 6f29ed0db) |
| E330 | unread-chats-first | active | unread chats first |  |
| E331 | forward-pro-replaces-forward | removed | forward pro replaces forward | forward pro removed later (2026-11-02, 565ebf127) |
| E332 | new-bot-link-crash | active | crash opening a new-bot link after the chat closed |  |
| E333 | hd-photo-q87 | merged | encode HD photos at q87 | code cleanup squash (2026-11-02, 565ebf127) |
| E334 | call-proximity-sensor | active | disable proximity sensor in calls |  |
| E335 | hide-business-bot-banner | merged | hide business bot banner | squashed into a bigger patch (2026-11-10, 6f29ed0db) |
| E336 | notify-bell-in-menu | active | move the silent broadcast bell to the chat menu |  |
| E337 | reactions-overlay-null-media | merged | crash selecting deleted media messages | code cleanup squash (2026-11-02, 565ebf127) |
| E338 | material3-dialogs | replaced | material 3 dialogs and sheets | material 3 dialogs reworked in settings cleanup (2026-11-01, 68855bbd5) |
| E339 | settings-headers-dividers | active | settings headers in card and hide dividers |  |
| E340 | confirm-links | active | confirm internal links |  |
| E341 | expandable-switch-theme | active | expandable switch colors after theme change |  |
| E342 | show-online-indicator | active | add a toggle to hide the online indicator everywhere |  |
| E343 | video-near-end-freeze | merged | fix looping videos freezing when seeking near the end | squashed into a bigger patch (2026-11-10, 6f29ed0db) |
| E344 | forbidden-record-button-mode | merged | show the dimmed voice icon when voice and round video are both forbidden; merged into ios-input-bar (2026-12-06) |  |
| E625 | round-portrait | active | apply optional subject-aware blur and studio lighting to round video preview and recording | |
| E345 | gif-recycle-interrupt | active | clear a pending interrupt before recycling animated drawables |  |
| E346 | play-original-video | active | play videos in original quality behind a toggle |  |
| E347 | disable-overscroll-story | merged | add a toggle to disable pull down to open stories | squashed into a bigger patch (2026-11-10, 6f29ed0db) |
| E348 | sleep-timer | active | add a sleep timer to the music player |  |
| E349 | shorter-swipe-gestures | active | count swipe gestures at half the distance |  |
| E350 | video-message-autoplay | active | add a video message autoplay toggle |  |
| E351 | alternative-gif-behavior | active | open GIFs fullscreen when autoplay is off |  |
| E352 | mirror-front-attach-camera | active | mirror the front attach camera |  |
| E353 | mirror-front-video-message | active | mirror the front round video camera |  |
| E354 | disable-link-previews | active | disable link previews |  |
| E355 | send-link-preview-media | active | send media from the link preview menu |  |
| E356 | wallet-engine-source-build | replaced | build patched wallet-engine from source | replaced by inugram's `misc/wallet-engine-source-build`, see I533 (2026-12-05) |
| E357 | attach-camera-exposure | active | attach camera resolution presets | exposure buttons removed (2026-12-05) |
| E358 | tablet-mode | removed | tablet mode: on, off or automatic | fully replaced by `appearance/tablet-mode-display-metrics` (2026-12-16) |
| E359 | glass-glare-styles | merged | glass glare styles; merged into liquid-glass-controls (2026-12-06) |  |
| E360 | hide-story-avatars | active | hide story avatars |  |
| E361 | icon-pack-alpha-cast | dropped | icon pack media menu crash | gone in a merge commit |
| E362 | ai-compose-hook | merged | answer the stock AI editor with custom endpoints | squashed into a bigger patch (2026-11-10, 6f29ed0db) |
| E363 | round-video-512p | merged | add 512p output for round videos | zoom slider and manual exposure controls removed (2026-12-05); squashed into `entiny/round-video-recorder` (2026-12-05) |
| E364 | round-video-cg-controls | replaced | cherryGram zoom and exposure sliders for the round recorder | per-feature camera patches (2026-11-05, 1b3cd872e) |
| E365 | round-ev-slider-side | unknown | add side option for the round exposure slider | squashed, but only 0% of its code is found today (2026-11-10, 6f29ed0db) |
| E366 | round-ev-slider-view | unknown | add round recorder exposure slider type to SliderView | squashed, but only 0% of its code is found today (2026-11-10, 6f29ed0db) |
| E367 | round-video-cg-ui | replaced | cherryGram zoom and exposure controls for round videos | rewritten from scratch (2026-11-11, efe988014) |
| E368 | round-video-zoom-ratio | merged | add zoom-ratio API to the round recorder engine | squashed into a bigger patch (2026-12-01, 0f2c59ac8) |
| E369 | round-zoom-slider-view | unknown | port CherryGram zoom slider view | squashed, but only 2% of its code is found today (2026-11-10, 6f29ed0db) |
| E370 | round-video-exposure | merged | camera exposure and AE lock for the round-video engine | manual exposure and AE lock retired (2026-12-05); squashed into `entiny/round-video-recorder` (2026-12-05) |
| E371 | build-number-config | merged | read local build number from YAML | squashed into a bigger patch (2026-11-10, 6f29ed0db) |
| E372 | cg-camera-integration | merged | fix camera controls integration with the CG rework | squashed into a bigger patch (2026-11-10, 6f29ed0db) |
| E373 | forward-messages-copy | merged | copy forward message list before async and restricted split | squashed into a bigger patch (2026-11-10, 6f29ed0db) |
| E374 | file-ref-stale-cache-stall | active | fix downloads stalling forever after a repeated file reference expiry |  |
| E375 | port-7291-fixes | merged | fixes after the 7291 port: android auto removal, reply background, splash icons, class closing… | squashed into a bigger patch (2026-11-08, aeaffb5ea) |
| E376 | ai-button-spacing | merged | separate the AI and emoji buttons | squashed into a bigger patch (2026-11-10, 6f29ed0db) |
| E377 | avatar-delete-draw | active | prevent deleted message avatars from overlapping |  |
| E378 | live-media-upload-progress | active | show live media conversion and upload progress |  |
| E379 | timed-profile-media | merged | show locally saved timed media in profiles | squashed into `privacy/save-self-destruct` (2026-12-20) |
| E380 | ghost-topic-local-read | merged | preserve locally read forum topics in ghost mode | squashed into a bigger patch (2026-11-10, 6f29ed0db) |
| E381 | translation-banner-opt-out | merged | respect translation banner opt-outs | squashed into a bigger patch (2026-11-10, 6f29ed0db) |
| E382 | chat-send-restriction-background | active | theme the send restriction background |  |
| E383 | profile-centered-title-transition | merged | fix centered title transition to profile | squashed into a bigger patch (2026-11-10, 6f29ed0db) |
| E384 | system-message-font-scale | active | follow Android font scaling for messages |  |
| E385 | menu-backdrop-blur-strength | merged | adjust blur behind message menus; merged into ios-message-menu (2026-12-06) |  |
| E386 | attach-photo-layout | active | attach photo layout: square camera and preview caption reorder |  |
| E387 | chat-dialog-state | active | local pins order, read time and hidden undeletable dialogs |  |
| E388 | chat-hide-elements | active | chat: hide business bot banner, hide message and hide pinned forever |  |
| E389 | chat-keyboard | active | chat keyboard: scroll on typing and quote keyboard |  |
| E631 | keep-for-me | active | Offer local retention in the private message deletion dialog. | |
| E390 | chat-media-fixes | merged | chat media: burn voice and round messages, refresh expired media; merged into save-self-destruct (2026-12-06) |  |
| E391 | video-player-fixes | active | video player fixes: audiotrack playback params and near-end freeze |  |
| E392 | privacy-contacts | active | contact changes and user info saver |  |
| E393 | save-deleted-messages | active | preserve deleted messages in storage and chats |  |
| E394 | folders-tabs | merged | folder tabs: keep drawer options menu, empty folder on switch, iOS chats tab first folder and…; merged into folder-tabs-customization (2026-12-06) |  |
| E395 | dialog-cell-ios | active | dialog cell: hide message preview and iOS chat list |  |
| E396 | dialogs-tweaks | active | dialogs list: forum search back, avatar tap opens profile, hidden banners and no story overscroll |  |
| E397 | stories-premium-badge-overlap | active | hide the overlapping premium badge in stories |  |
| E398 | theme-m3 | active | standalone AMOLED theme and Monet Material You style using the built-in HCT color utilities | Material You palettes and theme tables ported from Tele |
| E399 | topics-fragment | active | forum topics: M3 sections and lazy view creation |  |
| E400 | download-queue | removed | let large file downloads run one at a time through a single queue | caused download problems (2026-11-15, 21f4b60ab) |
| E401 | quiet-voice-locked | active | keep voice and round video messages from starting while the phone is locked |  |
| E402 | ios-design-fixes | merged | fix the iOS-style header, message menu and input bar | squashed into a bigger patch (2026-11-19, 951afa926) |
| E403 | round-video-controls | merged | zoom slider, exposure rail and pinch controls for round video recording | squashed into a bigger patch (2026-12-01, 0f2c59ac8) |
| E404 | chat-list-and-glass-fixes | active | fix chat list avatar tap, pins drag, empty menu button, glass tint and blur |  |
| E405 | icon-pack-bugfixes | active | fix icon pack crashes |  |
| E406 | restore-lost-hooks | active | restore chat-list banner hiding, read time saving, remembered folder, first-folder return,… |  |
| E407 | dialogs-title-visibility | active | keep the chat list title visible: do not inherit a mid-fade alpha on overlay changes and ignore… |  |
| E408 | snowflakes-ignore-lite-mode | merged | draw the chat and app bar snowflakes even when Lite Mode disables chat backgrounds, and create… | squashed into a bigger patch (2026-12-01, 0f2c59ac8) |
| E409 | no-forward-limit | merged | adds forward all messages to the chat menu and select all to the shared media selection menu | squashed into `chat/no-forward-selection-cap` (2026-12-16) |
| E410 | add-to-folder-in-folder | merged | show Add to folder in the chat selection menu inside folders when the toggle is on | squashed into `entiny/unlimited-folder-chats` (2026-12-05) |
| E411 | archive-chat | active | open a chat's archive in ChatActivity as a read-only local history without a peer |  |
| E412 | copy-restricted | active | bring Copy back in the message menu and text selection of protected chats when the protected… |  |
| E413 | story-ghost-alert | merged | ask before opening an unread story when ghost mode is not hiding story views | ghost mode extras cut (2026-11-30, 568c60588); restored in E478 (2026-12-05) |
| E414 | ghost-schedule-send | merged | send ghost mode messages as scheduled about 12 seconds ahead so the sender is not seen online | ghost mode extras cut (2026-11-30, 568c60588); restored in E478 (2026-12-05) |
| E415 | round-auto-bitrate | merged | let the round video bitrate lower itself while recording so a round up to a minute stays under… | squashed into `entiny/round-video-recorder` (2026-12-05) |
| E416 | short-media-position | active | optional remembered playback position for videos and audio longer than ten seconds |  |
| E417 | signup-no-notify | active | optional sign-up flag that asks Telegram not to notify contacts about a new account |  |
| E418 | chat-preview-buttons | active | optional Open chat and Close buttons in the press-and-hold chat preview menu |  |
| E419 | voice-skip-session | active | optional next and previous controls for voice messages in the media session |  |
| E420 | pinned-jump-return | active | optional return to the reading position after jumping to a pinned message |  |
| E421 | dialogs-selection-npe | active | fix a crash when selecting a chat in the dialogs list before the selection counter exists |  |
| E422 | deleted-media-dead-refs | removed | stop requesting media of a saved deleted message once the server refuses to refresh its file… | caused download problems (2026-11-15, 21f4b60ab) |
| E423 | accent-icons-compact-settings | merged | accent-colored settings icons draw flat rounded plates in monet tones, compact settings rows… | squashed into `entiny/colorful-icons-and-popups` (2026-12-05) |
| E424 | system-emoji-config | active | system emoji setting is read from the fork config instead of the stock preference |  |
| E425 | regex-text-cleaner | active | rewrites message text and captions and applies the Zalgo filter across display surfaces and notifications |  |
| E426 | sticker-shape | active | crops stickers in chat to a rounded or message-bubble shape when sticker shape is set |  |
| E427 | kept-media | active | open archived media from the archive and keep the stock cleanup away from files on their way there | no longer protects files in telegram's folders for good (2026-12-22) |
| E428 | keep-removed-chats | active | keep chats you were removed or banned from, with their saved history, when the toggle is on |  |
| E429 | regex-hidden-read | merged | chat list preview shows the last unfiltered message in hide mode, and hidden unread posts no… | squashed into `chat/regex-text-cleaner` (2026-12-16) |
| E430 | forward-hide-sender-reply | merged | drop the reply quote from forwarded copies when the sender is hidden | squashed into `entiny/restricted-quote-reply` (2026-12-05) |
| E431 | real-premium-flag | merged | keep real Premium apart from local Premium so reaction limits follow the server | squashed into `premium/local-premium` (2026-12-20) |
| E432 | action-button-style | merged | apply the chosen action button style to the send button, the voice button and the rich editor…; merged into ios-input-bar (2026-12-06) |  |
| E433 | ios-header-alignment | merged | keep the iOS chat header centered through transitions | squashed into `entiny/auto-marquee` (2026-12-05); restored in E580 (2026-12-20) |
| E434 | ios-voice-icon-state | merged | keep the voice and video icon in sync when its state is reapplied without animation; merged into ios-input-bar (2026-12-06) |  |
| E435 | ios-tab-glint | active | flash the selected iOS tab briefly when tapped |  |
| E436 | ios-message-menu-glass | merged | make the iOS message action card easier to read | squashed into a bigger patch (2026-12-01, 0f2c59ac8) |
| E437 | ios-glass-customization | active | apply bottom bar transparency and glass blur customization |  |
| E438 | ios-tabs-first-folder | merged | limit the first folder action to the iOS bottom bar | squashed into `dialogs/restore-lost-hooks` (2026-12-20) |
| E439 | ios-chat-header-blur | active | fade the shared chat blur beneath the iOS header |  |
| E440 | bottom-tabs-v2 | merged | add customizable bottom navigation and its tab editor | squashed into `entiny/main-tabs-separate-search` (2026-12-05) |
| E441 | proxy-settings | removed | add the optional proxy toolkit: list tools, connect choice, link alert and stronger rotation,… | removed with FE152 in favor of plugins (2026-12-15) |
| E442 | pin-limit-hint | merged | offer to enable unlimited pinned chats when the pin limit is hit instead of the Premium upsell | squashed into a bigger patch (2026-12-01, 0f2c59ac8) |
| E443 | local-reactions | active | keep reactions beyond the server limit on this device and merge them back into message reactions… | use the real Premium tier for the server limit |
| E444 | cache-cleanup | active | report the log size that can be cleared and the bytes actually removed | archive attachment usage and cleanup are shown separately in fork settings |
| E445 | all-chats-long-tap | active | long tap on the chats title opens the hidden all chats tab and hides it again after switching to… |  |
| E446 | add-to-folder-in-chat | active | add to folder in the chat three-dot menu, behind a toggle that is off by default |  |
| E447 | hide-system-account | active | add a switch that hides entinyGram from the system accounts list |  |
| E448 | message-time-size | active | let the size of the time, views and forwards in message bubbles follow a setting instead of a… |  |
| E449 | voice-enhance | active | add platform gain and noise suppression effects to the voice recorder behind a toggle |  |
| E450 | hide-profile-stories-tab | merged | hide the stories tab on profiles behind a toggle that is off by default | squashed into `profile/hide-profile-similar-gifts-tabs` (2026-12-16) |
| E451 | chat-list-avatar-size | active | add a chat list avatar size slider that shrinks avatars inside their slot, default 100 percent |  |
| E452 | bottom-tabs-editor | merged | connect the bottom navigation editor and Plugins tab to the main tabs | squashed into a bigger patch (2026-12-01, 0f2c59ac8) |
| E453 | restore-joined-channel-dialog | active | restore missing dialogs for channels the account has joined |  |
| E454 | settings-title-lifecycle | active | cancel the settings title animation when its views are cleared |  |
| E455 | cast-button-crash | active | fix a crash when opening a video on devices where AppCompat fails its vector drawable check |  |
| E456 | attach-menu-hide | active | hides the camera preview, record button and attach tabs from the attach menu |  |
| E457 | ios-profile | replaced | add an iOS-style profile with an avatar backdrop, tinted page, round actions, music equalizer… | replaced with Telegram 13.4.6's native profile redesign (2026-12-08) |
| E458 | ios-message-menu-gestures | merged | open the iOS-style message menu on long press and pick its actions by sliding | squashed into a bigger patch (2026-12-01, 0f2c59ac8) |
| E459 | null-entities-guard | active | guard against messages without a formatting list |  |
| E460 | profile-name-marquee | merged | stop the profile name marquee once the name fits again, and fade the scrolling name next to a… | squashed into `entiny/auto-marquee` (2026-12-05) |
| E461 | attach-camera-park | merged | turn the attach menu camera off while its tile is scrolled off screen, under the optimized… | squashed into `entiny/attach-photo-layout` (2026-12-05) |
| E462 | incoming-album-time-width | active | fit the time, views and signature of an incoming album row inside its bubble |  |
| E463 | local-folders-sheet-limit | merged | let the add to folder sheet create local folders past the server folder limit | squashed into `dialogs/local-folders` (2026-12-20) |
| E464 | pager-theme-crash | active | skip missing theme descriptions when updating pager fragments |  |
| E465 | build-resource-links | active | reserve stock resource paths for local build symlinks |  |
| E466 | slop-features | active | add Telegram News and local speech recognition controls |  |
| E467 | plugin-scanner | active | integrate the isolated plugin scanner into Android builds |  |
| E468 | folder-config-compat | merged | read folder limits from the Telegram account configuration | squashed into `entiny/local-folders` (2026-12-05) |
| E469 | android-build-compat | merged | update Android build configuration and link Rust against bundled SQLite | squashed into `build/build-configuration` (2026-12-16) |
| E470 | feed-reports-account-init | merged | resume feed reports when initializing an account | squashed into `accounts/parallel-account-init` (2026-12-20) |
| E471 | album-photo-open-result | removed | keep the photo viewer result when opening an album | custom feed replaced by Telegram News (2026-12-04, 6c5abd888) |
| E472 | audio-waveform-dark-pollen | active | use the dark theme state when drawing recorded audio particles |  |
| E473 | commented-account-config | removed | update account configuration references in disabled code; dropped, it only touched comments in disabled code (2026-12-06) |  |
| E474 | currency-lens | active | highlight and convert prices in messages |  |
| E475 | non-island-dictation-and-news-tabs | merged | fix dictation icon tint and news indicator padding in non-island mode | duplicate line dropped; remaining line squashed into `dialogs/folder-tabs-customization` (2026-12-20) |
| E476 | round-video-recorder | active | round video recorder resolution, frame rate, bitrate and controls |  |
| E477 | reaction-premium-limit | merged | local premium does not raise the server reaction limit; merged into local-reactions (2026-12-06) |  |
| E478 | ghost-live-anonymous | active | restore ghost mode controls and watch live streams and calls with ghost mode join-as and fallback rules |  |
| E479 | external-media-share | active | share photos, uncached and protected media externally and save uncached photos to gallery |  |
| E480 | selection-top-no-quote | active | expose selection Forward id and reset hide-sender flags inside openForward | inspired by Novagram (azadevs), PR #121 (Graveyard9988) |
| E481 | message-menu-fit | active | fit the classic message menu inside the visible area and keep it scrollable |  |
| E482 | light-navigation-bar-flag | active | keep dark system navigation buttons on light backgrounds: keep the legacy flag at startup and also request it through the window insets controller |  |
| E483 | hidden-tabs-chats-position | replaced | open the Chats page when the bottom tabs are hidden even if another tab is first | superseded by inugram feature/bottom-tabs (2026-12-08) |
| E484 | attach-saved-messages | active | pick Saved Messages items from the files tab of the attach menu |  |
| E485 | viewer-force-rotation | active | follow the device rotation while the media viewer is open |  |
| E486 | skip-unsent-date-scan | active | skip the date lookup over chat history when the chat has no unsent messages |  |
| E487 | folder-tabs-bottom-fab | replaced | raise the floating buttons above bottom folder tabs that size themselves | superseded by inugram feature/folder-tabs-bottom (2026-12-08) |
| E488 | send-video-2k | merged | add a 2K step with a higher bitrate to the video quality slider | squashed into `media/send-videos-hd` (2026-12-16) |
| E489 | private-channel-preview | active | open a private channel from its invite link for reading and leave it on close |  |
| E490 | chat-preview-sheet | removed | optional bottom sheet chat preview on avatar long-press that sends no read, listened or watched receipts | removed with FE183 (2026-12-13) |
| E491 | calculator | active | compute messages that start with = on the device before sending |  |
| E492 | streamer-mode | active | split streamer mode into phone and notification hiding without forcing FLAG_SECURE |  |
| E493 | merge-messages | active | append typed text to your own last message by editing it, with a send as new message entry |  |
| E494 | skip-kept-history-rows | merged | do not delete already kept messages again when channel history is refreshed | squashed into `archive/save-deleted-messages` (2026-12-16) |
| E495 | min-sdk-23 | merged | set the app and native minimum to Android 6 and enable core library desugaring | folded into `build/inu-build-support`, `build/build-configuration` and `notifications/push-service-foreground` (2026-12-20) |
| E496 | reply-swipe-both-ways | active | let a message be swiped either way to reply |  |
| E497 | ghost-content-reads | merged | apply ghost mode chat exceptions to listened and viewed marks in private chats and small groups | squashed into `privacy/ghost-mode` (2026-12-16) |
| E498 | forward-pro-sheet | active | use the share sheet for Forward Pro with optional preview removal and album or separate copies of 2–10 photos and videos, resolve original channel posts in the feed and keep send controls above system navigation | restores FE115 with a new implementation (2026-12-08) |
| E499 | native-profile-icons | active | use entiny icons for the redesigned profile actions and music pill |  |
| E500 | ghost-seen-mentions | merged | clear unread mention flags when marking all mentions read | squashed into `privacy/ghost-mode` (2026-12-16) |
| E501 | instant-reactions-button | merged | mark reactions read immediately when the side button is tapped | squashed into `chat/instant-mark-reactions-read` (2026-12-20) |
| E502 | stream-voice-messages | active | enable early playback for eligible voice messages in chats and shared audio |  |
| E508 | automatic-menu-visibility | active | discover popup actions and share visibility controls with existing menu settings | issue #153 |
| E503 | dialog-name-paint-crash | active | use the chat name layout's paint to avoid a crash during theme resource reloads |  |
| E504 | dialogs-options-menu-order | merged | build the chats options menu in the configured order and hide disabled items | GitHub #140, squashed into `dialogs/dialogs-menu-customization` (2026-12-16) |
| E505 | ios-input-back-gesture | merged | allow system back swipes beside both chat input styles when composing | squashed into `chat/ios-input-bar` (2026-12-16) |
| E506 | profile-channel-empty-preview | active | finish loading profile channel previews when the server returns no posts |  |
| E507 | regex-channel-preview-history | merged | find the latest unfiltered channel preview in local history | GitHub #154, squashed into `chat/regex-text-cleaner` (2026-12-16) |
| E509 | classic-channel-button | active | restore the classic bottom button in channels |  |
| E510 | channel-deletion-archive | merged | archive deleted posts cached in News and match deletion events to the correct channel | squashed into `archive/save-deleted-messages` (2026-12-16) |
| E511 | stop-media-session | active | stop playback from system controls and remove the media notification when playback stops |  |
| E512 | spring-animations | active | add an optional spring curve to shared interface transitions | one shared gate for the Animated* classes and tab strips; article viewer, action bar search and video quality chooser left stock (2026-12-16) |
| E513 | ios-recording-transitions | merged | coordinate recording controls and restore accent-colored recording waves in the iOS input bar | squashed into `chat/ios-input-bar` (2026-12-16) |
| E514 | ignore-stale-dialog-diffs | active | discard superseded asynchronous chat-list updates in debug builds | |
| E515 | save-photo-albums-from-cache | active | "save all" in the media viewer saves the whole album, downloading missing files first | |
| E516 | preserve-local-folder-order | merged | keep local chat folder positions when the synced folder order refreshes | squashed into `dialogs/local-folders` (2026-12-16) |
| E517 | allocate-folder-id-in-editor-account | merged | allocate a new folder from the account that owns the editor | squashed into `dialogs/local-folders` (2026-12-16) |
| E518 | restore-chat-list-membership | merged | list joined channels and returning chats, and sort sent messages by their confirmed time | squashed into `storage/restore-joined-channel-dialog` (2026-12-16) |
| E519 | hide-forum-topics | active | hide and restore local forum topics while preserving pinned order and topic pickers | |
| E520 | chat-glass-transitions | active | keep header buttons visible, fit long names during profile transitions and merge the recording panel as it reacts to speech | |
| E521 | ios-message-menu-placement | merged | align the message, actions and reactions when the menu changes size or scrolls | squashed into `chat/ios-message-menu` (2026-12-20) |
| E522 | shared-spring-motion | merged | apply the spring setting to shared animations, controls, gestures after release and media transitions | squashed into `appearance/spring-animations` (2026-12-16) |
| E523 | kept-voice-playback | active | use saved files for deleted voice messages and show the download state in chats and shared audio | |
| E524 | external-engines | active | keep the plugin bridge and ARM64 ShadowHook initialization probe in the APK and load signed engines separately | |
| E618 | on-device-speech | active | expose optional local voice transcription hooks to compatible plugins | |
| E525 | m3-tab-springs | merged | animate the Material 3 tab indicator with separate size and opacity springs | squashed into `appearance/spring-animations` (2026-12-16) |
| E526 | folder-groups | active | show local folder groups and their subfolders in the chat list and Chats menu | |
| E527 | system-pip-close | active | hide the chat during system picture-in-picture and close the video without reopening the viewer window | |
| E528 | poll-preview | active | prevent a second vote while previewing poll results | |
| E529 | saved-last-seen | active | label the last known offline time when Telegram shows an approximate status | |
| E530 | proxy-list-actions | removed | keep bulk actions in the proxy menu, import and export TXT lists and sort by ping or addition order | removed with FE152 in favor of plugins (2026-12-15) |
| E531 | custom-feed | active | embed the custom channel feed in ChatActivity search mode with Liquid Glass support and a dual-mode switch with Telegram News | |
| E532 | main-menu-visibility | active | hide the main chat list menu independently | ActionBar centering moved into E576 (2026-12-20) |
| E533 | clean-media-metadata | active | clean uploads and video covers and bypass previously sent media when metadata removal is enabled | |
| E534 | phone-country | active | label visible profile phone numbers by country or anonymous number | ported from [wwgtr/android](https://github.com/wwgtr/android/commit/dc79146cf0c4a28b034aec5a21a2d95340ebb18d) |
| E535 | custom-feed-glass-fix | merged | avoid synchronous glass invalidation recursion between ChatActivity and MainTabsActivity in the custom channel feed | squashed into `feed/custom-feed` (2026-12-16) |
| E600 | collapse-long-messages | active | shorten long messages and captions with an inline Show more link | |
| E601 | disable-deleted-replies | active | disable local replying and quoting on kept deleted messages, clear the reply bar on live delete, and strip disabled replies before sending | |
| E602 | voice-auto-download | active | honor automatic media download settings for voice notes in chat, notification previews and next-message preloading | |
| E623 | message-formulas | active | render supported message formulas in the layout while keeping the original text | |
| E603 | forward-comment-after | active | send typed comment after forwarded messages in the share sheet and in-chat forward bar when enabled | |
| E604 | channel-bottom-discuss | active | show a View Discussion button in place of Mute in joined channels with a linked discussion group | |
| E536 | external-engine-host-build-fixes | merged | apply host.pro in library R8 release builds | custom feed parts moved into `feed/custom-feed` (2026-12-16); squashed into `plugins/external-engines` (2026-12-20) |
| E537 | local-folders-pins-and-tabs | merged | prevent sharing local folders, skip local pins when reordering server pins, keep tab badges clear of labels and guard the debug canvas action | squashed into `dialogs/local-folders`, debug canvas hunk dropped (2026-12-16) |
| E557 | full-wipe | active | add a clear-everything item to the storage usage menu | 2026-12-13 |
| E544 | transfer-progress | active | draw the percentage and size label under the media transfer circle | |
| E547 | play-video-files | active | let a tap on a not yet downloaded video file card reach the click handler | |
| E558 | smart-long-captions | active | extend the chat gallery caption editor and reply with overflow after the server confirms delivery | |
| E559 | ghost-account-state | merged | isolate temporary read and schedule state by account and wait for successful sends before marking chats read | squashed into `privacy/ghost-mode` (2026-12-20) |
| E634 | hold-pending-opened | active | keep manual viewed receipts held when pending tasks are replayed | |
| E635 | cached-video-quality | active | save the complete original video from the cache in both media save paths | |
| E633 | calendar-labels | active | Use chat calendar labels for search and scheduled sends | |
| E560 | chat-calendar | active | format chat date labels with the selected ICU calendar | |
| E568 | rename-documents | active | prompt for outgoing document names before upload | |
| E569 | link-mismatch | active | check chat links before opening | |
| E570 | paste-photo-in-edit | active | guard clipboard photo edits against a changed target | |
| E571 | remote-secret-delete | merged | distinguish remote secret chat deletion from normal timer expiry | squashed into `archive/save-deleted-messages` (2026-12-20) |
| E572 | confirm-bot-commands | active | confirm tapped bot commands before sending |  |
| E573 | member-messages | active | search a member's messages from the member menu |  |
| E574 | keep-view-once | merged | reopen kept view-once photos from the encrypted cache in the regular viewer | squashed into `privacy/save-self-destruct` (2026-12-20) |
| E575 | view-once-video-autoplay | merged | mark a view-once video as viewed only when opened, never during inline autoplay | squashed into `privacy/save-self-destruct` (2026-12-20) |
| E576 | centered-action-bar-titles | active | center action bar titles on dialogs, chats and pages with badge-aware alignment | extracted from `appearance/auto-marquee` with `ActionBarTitleHelper` (2026-12-20) |
| E577 | centered-chat-header | active | center the chat header pill and support configurable avatar placement and menu-slot avatar | extracted from `appearance/auto-marquee` with `ChatHeaderPill`, `ChatHeaderLayoutHelper`, `ChatHeaderMenuSlotHelper` (2026-12-20) |
| E578 | chat-header-no-pill | active | hide the chat header glass pill and switch header colors on light wallpapers | extracted from `appearance/auto-marquee`, extends `ChatHeaderThemeHelper` (2026-12-20) |
| E579 | unread-back-badge | active | show the unread chats counter on the chat header back button | extracted from `appearance/auto-marquee`, uses `UnreadBackBadgeHelper` (2026-12-20) |
| E580 | profile-header-transition | active | capture chat header geometry for smooth profile open and close transitions | extracted from `appearance/auto-marquee` with `ProfileHeaderTransition` (2026-12-20) |
| E581 | chat-avatar-cutout-clip | active | clip chat avatar timer and community cutouts without saveLayer in glass headers | extracted from `appearance/auto-marquee` (2026-12-20) |
| E582 | round-video-branding | active | brand round videos with the entinyGram icon and name |  |
| E583 | reg-date-icon | active | open the registration date from a calendar icon in the profile id row |  |
| E584 | profile-restrictions | active | show what writing or calling a person will run into in their profile |  |
| E585 | preview-read-guard | active | guard preview mentions, contact sign-ups and voice or round video playback |  |
| E624 | split-conversations | active | open two chat panes with independent navigation and a draggable divider | |
| E586 | voice-chat-identity | active | optionally ask which identity to use when joining voice chats |  |
| E587 | joined-channel-results | active | optionally show joined channels returned by personal channel search |  |
| E588 | incomplete-media-downloads | active | optionally reject short or gapped downloads and late chunks after cancel, off by default |  |
| E589 | story-text-outline | active | cycle through all five existing text styles in the story editor |  |
| E590 | proxy-list-menu | active | add an optional compact menu and sort mode to the stock proxy list |  |
| E596 | group-read-notifications | active | observe group read receipts before their outbox boundary advances | |
| E597 | grouped-mentions | active | alert on mentions from allowed senders in muted groups and forum topics |  |
| E591 | shared-media-range | active | optionally select loaded items between two selections in shared media |  |
| E595 | local-instant-view | active | try local article extraction after the browser finishes loading | |
| E592 | separate-database | active | hand the message archive over before telegram's database is deleted and offer to erase it on logout |  |
| E594 | camera-shutter | active | apply the shutter preference before legacy camera capture | |
| E593 | all-files-access | active | declare all files access so it can be granted in system settings | a user reported freezes without it |
| E538 | kept-photo-loading | active | open saved photos, stickers, gifs and videos from the archive when the original cache entry is missing | |
| E539 | sender-avatar-preview | active | draw a small sender avatar before the last message preview in group chat rows | |
| E540 | closed-screen-leaks | active | release closed chats, dialog lists and profiles held by listeners, the photo viewer, navigation and thumbnail or link caches | |
| E556 | disable-call-debug-upload | active | skip the call debug report and log file upload that the server requests after a call |  |
| E548 | call-insights | active | add a call details item to the group call menu and open it with a long press on the private call key | 2026-12-13 |
| E567 | voip-audio-video | active | keep video attached during PiP transitions and respect the HD audio route when toggling the speaker | 2026-12-17 |
| E549 | voice-size | active | media size next to the voice message duration | |
| E550 | rich-forward | active | forward rich posts as a copy, media only or an edited rich post | |
| E551 | hidden-accounts-no-trace | active | hidden accounts stay out of the badge, widgets, system accounts, call invites and login prompts | |
| E555 | preview-fallback | active | retry the original URL once when a replacement returns no usable preview | |
| E605 | liquid-press | active | swell and stretch round buttons under the finger, with the header glass following | |
| E606 | message-menu-cards | active | split the message menu into separate cards that spring into place | |
| E607 | keep-deleted-notifications | active | keep eligible alerts on remote deletion until read or dismissed | |
| E609 | incognito-keyboard | active | set the no-personalized-learning flag on every text field when the toggle is on | |
| E610 | anonymous-file-names | active | replace the upload name of photos and videos sent as files when the toggle is on | |
| E611 | open-unavailable | active | ignore non-sensitive restriction reasons and show them in the profile when the toggle is on | |
| E630 | ultra-lite | active | hold remote images, automatic downloads, background channel differences and nonessential chat alerts with an optional chat list shortcut | |
| E612 | copy-username-handle | active | copy a tapped profile username as @name when the toggle is on | |
| E627 | local-profile-photos | active | use initials for selected people in avatar views, profiles, widgets, calls and notifications |
| E613 | deleted-reply-quote | active | send replies to kept deleted messages as quotes and their forwards as copies | |
| E617 | global-message-search | active | narrow message pages in the main search adapter |
| E614 | sheet-switcher | active | pick the translator and copy the result from the translation window | |
| E615 | thanos-empty-view | active | keep the delete animation from crashing on a row with no size | |
| E616 | push-registration-writes | active | avoid full account saves during push registration | |
| E629 | lifecycle-memory-leaks | active | release closed activities, chats, dialogs, rich message blocks, preview players, camera threads and voip listeners held across teardown | |

### patches: inugram (572)

| id | patch | status | what | why / when |
| --- | --- | --- | --- | --- |
| I001 | attach-panel-close | removed | prevent the app from getting stuck when closing the attach panel before it fully opens | removed by inugram in its Telegram 13.4.4 update (2026-12-05) |
| I002 | attach-panel-perf | active | improve attach sheet performance |  |
| I003 | clickable-behind-bottom-bar | replaced | make area to the left/right of the bottom bar tabs click-through | reworked in the fade view fix (2026-05-08, 234412129) |
| I004 | dialogs-list-scrolling | active | fix some glitches with the pull-to-reveal-archive mode in dialogs list |  |
| I005 | formatting-regular | active | fix for "Regular" option in formatting popup not properly handling cases when the selection does… |  |
| I006 | keyboard-image-paste | active | fix for a bug causing images pasted from gboard to be sent directly, without PhotoViewer |  |
| I007 | message-send-ime-jump | active | fix bubble jump when ime height changes while send animation is pending |  |
| I008 | missing-replace-emoji | active | added some missing Emoji.replaceEmoji calls in various places |  |
| I009 | paid-reaction-animation | active | disable paid reaction animation via LiteMode flag |  |
| I010 | photo-spoiler-power-saving | active | disabling animated spoiler in power settings doesn't apply to photos |  |
| I011 | reaction-counter-jump | dropped | fix reaction counter shift during long-tap menu | gone after a rebase or sync (2026-11-12, cc15665ea) |
| I012 | recyclerlist-double-tap | active | stock incorrectly handles double-taps in RecyclerListView by not checking if the second tap came… |  |
| I013 | shared-media-player | active | fixed a few visual glitches with the media player inside the shared media view |  |
| I014 | always-show-go-to-down | active | disable the "only show go to bottom button when scrolling up" behavior in chat |  |
| I015 | chat-hide-bottom-bar | active | disable channel bottom bar (mute and join buttons) |  |
| I016 | disable-chat-themes | active | disable per-chat backgrounds and themes |  |
| I017 | disable-chat-title-phone | active | disable showing phone number instead of the display name in chat title |  |
| I018 | disable-instant-camera | replaced | disable instant camera in attachment view | photo in the attach panel as button and tab (2026-08-31, 3e18aa479) |
| I019 | disable-predictive-back | replaced | disable predictive back | material 3 predictive back setting (2026-05-20, 5ca6d3127) |
| I020 | disable-pull-to-next | active | disable pull to next channel |  |
| I021 | disable-rounding | active | disable number rounding |  |
| I022 | disable-sensitive | active | disable local sensitive filtering |  |
| I023 | disable-swipe-to-unarchive | active | disable swipe left gesture to unarchive chats |  |
| I024 | hide-ai-features | active | hide ai features |  |
| I025 | hide-bot-elements | active | hide bot commands menu button and webview button |  |
| I026 | hide-fade-views | active | hide fade views |  |
| I027 | hide-paid-reaction-upsell | active | hide paid reactions upsell (particles, not showing when empty, reactions menu gradient) |  |
| I028 | hide-reactions-entry | active | hide animation when sending a reaction |  |
| I029 | hide-sticker-time | merged | hide sticker time overlay | squashed into a bigger patch (2026-05-25, e4bd12c53) |
| I030 | hide-stories | active | hide stories |  |
| I031 | hide-suggestions | active | hide server-pushed suggestions throughout the app |  |
| I032 | hide-trending-stickers | active | hide trending stickers and emoji packs in egs |  |
| I033 | hide-voice-hint | active | show voice/video button hint only once |  |
| I034 | intro-sticker | active | hide default random greeting suggestion + make the custom intro sticker non-clickable |  |
| I035 | simple-attachalert-anim | active | remove the bouncy animation in ChatAttachAlert |  |
| I036 | all-recent-stickers | active | show all recent stickers |  |
| I037 | autofill-hints | active | add password autofill hints for password managers |  |
| I038 | bottom-tabs | active | bottom tabs tweaks: compact mode, hiding contacts, hiding it completely |  |
| I039 | call-confirmation | active | confirmation before calling |  |
| I040 | custom-formatting-ui | active | custom formatting ui for rich text fields with better ux |  |
| I041 | customize-text-classifier | active | customizable TextClassifier used by the input fields, primarily to reduce false positive expansions |  |
| I042 | default-delete-for-both | active | configurable defaults for "delete for both/all" checkboxes |  |
| I043 | dialogs-fab | active | tweaks for the dialogs list fab |  |
| I044 | double-tap-action | active | double-tap messages actions |  |
| I045 | double-tap-delay | active | customizable double-tap delay |  |
| I046 | folders-display-mode | active | dialog folders display mode customizations |  |
| I047 | hide-keyboard-on-scroll | active | hide keyboard when scrolling the chat |  |
| I048 | hide-my-phone | active | hide the current user's phone number from the ui |  |
| I049 | hide-spoiler-pending | active | add "hide with spoiler" action to toggle spoiler inside photo viewer |  |
| I050 | ios-menu-gesture | active | improved ios-style release-to-activate gestures: plain backgrounds, gesture detection |  |
| I051 | jump-to-discussion | active | a button to jump from comments to discussion group |  |
| I052 | max-chat-input-lines | active | customizable max chat input lines (+ bumped default) |  |
| I053 | minimize-sticker-creator | active | toggle minimizing of the sticker creator button in recent stickers |  |
| I054 | monet-theme | active | monet theme, almost directly ported from NagramX |  |
| I055 | no-join-discuss | active | allow sending message to discussion group without joining |  |
| I056 | non-island-ui | active | non-island ui in various parts of the app |  |
| I057 | old-mention-indicator | active | forward-port of the old (pre-12.6) mention and reaction indicators |  |
| I058 | reactions-menu | replaced | visual tweaks for the reactions bar in the message menu | bottom buttons in the message menu (2026-06-08, 2703fc5e6) |
| I059 | remember-all-replies | active | remember all clicked replies when jumping back via the down button in chat |  |
| I060 | reset-pending-login | unknown | a menu to reset pending login session | reason not found, 15% of its code is found today (2026-05-05, dc7593fa5) |
| I061 | seen-view-below | replaced | move the "seen by" menu item to the bottom of the menu | bottom buttons in the message menu (2026-06-08, 2703fc5e6) |
| I062 | show-seconds | active | show seconds in timestamps |  |
| I063 | sticker-size | merged | customizable sticker size | squashed into a bigger patch (2026-05-25, e4bd12c53) |
| I064 | voice-recorder | active | move the voice record button into attachments drawer |  |
| I065 | web-preview-replacements | merged | replacements for web previews | squashed into a bigger patch (2026-05-25, e4bd12c53) |
| I066 | chat-menu-items | merged | "save to saved messages" message menu item | 67% of its code is still found (2026-05-01, 5a1af4600) |
| I067 | internal-web-app | dropped | added some infra for internal web apps (mostly ported from nekogram) | gone after a rebase or sync, 0% of its code is found today (2026-10-14, 4ab88a890) |
| I068 | photo-viewer-menu | active | "copy photo" in photo viewer |  |
| I069 | profile-menu | active | hook into profile action menu |  |
| I070 | build-support | dropped | initial wip | gone in a merge commit |
| I071 | database | active | fork-specific database migration hook |  |
| I072 | defaults | active | improved opinionated defaults |  |
| I073 | remove-play | active | remove play services stuff only available for official apps |  |
| I074 | settings-ui | active | settings ui |  |
| I075 | lazy-chromecast | merged | lazy chromecast init in photoviewer | squashed into a bigger patch (2026-05-25, e4bd12c53) |
| I076 | lazy-face-detect | merged | avoid running face detect eagerly for every photo, instead do that right when the filters tab is… | squashed into a bigger patch (2026-05-25, e4bd12c53) |
| I077 | photo-viewer-blur | active | photo viewer ui elements not respecting LiteMode blur |  |
| I078 | recyclerview-instant-tap | active | enable "instant tap" mode in recyclerlistview by default |  |
| I079 | opt-in-motion-photos | replaced | disable "motion photos" in attach picker by default | motion photos are disabled completely (2026-05-18, 35f61963f) |
| I080 | long-press-reply-in-replies | active | long-press reply panel in "Replies" chat opens discussion group instead of thread |  |
| I081 | animation-multiplier | active | customizable animation speed multiplier for most animations |  |
| I082 | search-media-type-filter | replaced | media type filter + "show only matches" in chat search | combined sender and media filters (2026-10-12, 2221ccf16) |
| I083 | disable-bg-parallax | active | add a toggle to disable wallpaper parallax (gyro-driven background motion) |  |
| I084 | prev-media-in-admin-logs | merged | show previous media before the edit in admin logs | squashed into a bigger patch (2026-04-23, 6f8d6bb99) |
| I085 | admin-logs | active | hooks inside admin logs activity |  |
| I086 | hide-pinned-panel | active | hiding pinned panel from the chat |  |
| I087 | cloud-drafts | active | disable uploading drafts to cloud |  |
| I088 | media-loading-perf | active | a very experimental patch that might actually break a lot and might not actually be that much… |  |
| I089 | tap-to-open-preview | replaced | prevent tapping the chat preview from expanding it to avoid accidentally opening it | bubbles stay interactive instead (2026-05-04, 027c38182) |
| I090 | shared-media-spoiler | active | fix spoiler positioning in shared media tab |  |
| I091 | notification-bubbles | active | disable notification bubbling |  |
| I092 | app-loader | active | hooks for the app loader: our own ApplicationLoaderImpl, and the boot point at the tail of… |  |
| I093 | nav-stack-lockup | active | hopefully fix nav stack sometimes locking up after rapid back swipes |  |
| I094 | no-sticker-extra-padding | merged | remove extra bottom padding from sticker bubbles | squashed into a bigger patch (2026-05-25, e4bd12c53) |
| I095 | static-pinned-reactions | active | cusomizable static pinned reactions for the reaction bar |  |
| I096 | icon-replacement | active | add custom resource loader for icon replacement |  |
| I097 | jump-to-beginning | active | "jump to the beginning" button in calendar popup |  |
| I098 | refetch-web-preview | merged | menu option to refetch web preview in message input | squashed into a bigger patch (2026-05-25, e4bd12c53) |
| I099 | chat-editor | active | chat editor improvements: - make it available for everyone (as a read-only view) - split media… |  |
| I100 | web-preview-all-lines | active | prevent web preview from being limited to 6 lines for twitter-like websites |  |
| I101 | chats-long-tap-folders | active | show folders as a menu when long-tapping the "Chats" tab in the main page |  |
| I102 | disable-scrim-blur | active | option to disable scrim blur throughout the app |  |
| I103 | profile-scroll-snap | active | disable scroll snapping in profile |  |
| I104 | chat-activity | active | hooks into various places inside ChatActivity |  |
| I105 | deeplink-in-search | active | quickly open deeplinks or usernames from the global search |  |
| I106 | interactive-chat-preview | active | prevent tapping the chat preview from expanding it to avoid accidentally opening it, and also… |  |
| I107 | main-tabs-double-tap | active | double-tap the account tab to quickly switch account to the next one |  |
| I108 | reorder-accounts | active | customizable accounts order in settings and quick account switcher |  |
| I109 | create-as-supergroup | active | "create as supergroup" toggle when creating a group |  |
| I110 | profile-scroll-jump | active | fix profile scroll position jumping when opening uncached user |  |
| I111 | login-options | active | support patch for passkey and qr login |  |
| I112 | loginactivity | active | hooks inside LoginActivity |  |
| I113 | dialogs-list-offset-leak | merged | makes DialogsActivity.viewOffset non-static, preventing leakage between instances | squashed into a bigger patch (2026-05-25, e4bd12c53) |
| I114 | open-archive-on-pull | replaced | open archive when pulling up in the dialogs list | inugram pull down actions restored (2026-11-30, df6b7054e) |
| I115 | maps | active | our own google maps token + support for maplibre |  |
| I116 | messagescontroller | active | hook to access MessageController instances as they are created |  |
| I117 | global-from-user-search | active | also use global contacts.search for "from user" picker in search |  |
| I118 | live-typing-draft | removed | stream drafts while typing the message for shits and giggles | live typing drafts are disabled server side (2026-05-19, f75a53426) |
| I119 | non-bot-drafts | removed | fixed live draft handling for non-bot users | live typing drafts are disabled server side (2026-05-19, f75a53426) |
| I120 | forwarded-time-inline | replaced | show forwarded time inline | compact forward header (2026-07-23, d6e3605bc) |
| I121 | profile-photo-blur | active | disable profile photo blur, replacing it with a simple fade gradient |  |
| I122 | reaction-sending-race | active | fix reactions silently disappearing right after being sent |  |
| I123 | custom-emoji-after-regular | active | show custom emoji after regular in :shortcode emoji suggestion popup |  |
| I124 | force-system-font | replaced | force system font for ui | custom fonts (2026-05-17, 009de21a2) |
| I125 | profile-reduce-motion | active | reduce motion in profile |  |
| I126 | profile-black-bar | active | fix black bar glitch in profiles with peercolor |  |
| I127 | prefer-media-tab | active | prefer media tab in profile shared media |  |
| I128 | ignore-xmp-errors | unknown | do not log xmp parser exceptions | reason not found (2026-05-16, e2447172d) |
| I129 | hide-send-as | active | hide "send as" behind long-tapping the stickers button |  |
| I130 | hide-call-action | active | hide the "call" button from the chat header |  |
| I131 | top-peers-unread-counter | active | fix top peers unread counter from going stale |  |
| I132 | stale-unread-mention | active | fix stale unread mention from breaking "jump to mention" button |  |
| I133 | forward-options | active | long-tap forward in message menu to forward without sender or caption |  |
| I134 | popup-swipeback | active | expose foreground translation and unified touch coords on swipeback popup |  |
| I135 | hashtag-suggestions | active | disable hashtag suggestions in message input |  |
| I136 | faster-file-load | active | faster upload&download by tweaking chunk size params |  |
| I137 | faster-gallery | active | faster gallery handling in attach sheet |  |
| I138 | sticker-over-side-controls | active | fix sticker send animation drawing on top of the side controls |  |
| I139 | cycle-forward-mode | active | cycle forward mode by long-tapping the bar (similar to rmb in tdesktop) |  |
| I140 | long-tap-mention-name | active | long-tap user in mentions suggestions for a custom name-mention |  |
| I141 | search-emoji-size | active | fix emoji-only message size in search results |  |
| I142 | custom-font | active | force system font for ui |  |
| I143 | passcode | active | passcode-related features (per-account pin, panic pin, hidden accounts) |  |
| I144 | reduce-message-input-motion | removed | reduce message input motion | reverted (2026-05-18, 3ce098eba) |
| I145 | motion-photo-with-caption | active | correctly handle sending motion photos with caption |  |
| I146 | motion-photos | active | disable "motion photos" throughout the app, both sending and rendering |  |
| I147 | strip-tracking | active | strip tracking parameters from urls |  |
| I148 | universal-recycler | dropped | few extra features in UniversalRecyclerView, used by settings pages | gone after a rebase or sync (2026-07-17, 4417e799d) |
| I149 | reduce-menu-motion | active | reduce menu motion (disable stagger in some menus, simplify chat context menu animation) |  |
| I150 | predictive-back | active | disable predictive back, or opt into material3-style one |  |
| I151 | paranoia | active | paranoia mode (hide chats, accounts, disguise as stock app) |  |
| I152 | md3-switches | merged | support patch for material 3 switches | 86% of its code is still found (2026-05-26, 363e9c0bd) |
| I153 | universal-fragment-theme-change | dropped | somewhat handle theme changing in UniversalFragment-s | gone after a rebase or sync, 0% of its code is found today (2026-11-07, 2c78ef9bd) |
| I154 | sdk33-callback-leak | unknown | leaking onBackInvokedCallback on sdk = 33 | reason not found (2026-07-02, 6d2d0ce70) |
| I155 | admin-logs-scroll | active | fix scroll positioning when admin log entries load |  |
| I156 | clickable-web-preview-photos | active | click to open photos in webpage preview |  |
| I157 | photo-viewer-crop-dismiss | merged | fix glitch when quickly dismissing editor after cropping | squashed into a bigger patch (2026-05-25, e4bd12c53) |
| I158 | photo-viewer-rotate-crop | merged | persist crop when rotating the image in PhotoViewer | squashed into a bigger patch (2026-05-25, e4bd12c53) |
| I159 | volume-keys-videos | active | prevent videos from playing with sound when pressing volume keys |  |
| I160 | better-spoilers | active | configurable text + media spoiler styles, with line-extension toggle |  |
| I161 | chat-preview-reactions-read | active | fix reactions/poll votes being read when in chat preview |  |
| I162 | emoji-panel-keywords | dropped | search by keywords in emoji panel | gone after a rebase or sync, 0% of its code is found today (2026-06-17, b83edf6a8) |
| I163 | old-layout-nav | active | restore hamburger side drawer for old layout mode |  |
| I164 | camera2-av-sync | removed | fix a/v sync in round messages with camera2 | broken, new camera2 recorder used (2026-10-22, 87039c724) |
| I165 | round-recorder | active | improvements to the round recorder |  |
| I166 | cross-peer-reply-stale-quote | active | hopefully fix stale state issue with cross-chat replies after cross-chat quote replies |  |
| I167 | phantom-photo-seekbar | active | hopefully fix phantom video seekbar on photos |  |
| I168 | phantom-peek-dialogs | active | hopefully fix phantom non-joined chats (from channels/comments) appearing in the dialogs list |  |
| I169 | web-preview-refetch | active | prevent web preview from refetching the same link when typing |  |
| I170 | lazy-photoviewer-init | active | avoid running face detect eagerly for every photo, instead do that right when the filters tab is… |  |
| I171 | photo-viewer-crop | active | fix glitch when quickly dismissing editor after cropping + persist crop when rotating the image… |  |
| I172 | stickers | active | customizable sticker size + hide sticker time overlay |  |
| I173 | web-preview | active | replacements for web previews + menu option to refetch web preview in message input |  |
| I174 | notifications-controller | active | hooks inside NotificationsController |  |
| I175 | expand-emoji-tabs | active | expand emoji tabs when there's enough space to fit without scrolling |  |
| I176 | spoiler-reveal-reply-keep | replaced | keep spoiler reveal for new replies and message edits | wider spoiler reveal fix (2026-05-26, bc614bd02) |
| I177 | reaction-confirm-non-member | active | confirm sending reactions when not a member |  |
| I178 | confirm-internal-links | merged | confirm internal links | into confirm links (2026-11-02, 40ad88c28) |
| I179 | hq-stickers-editor | dropped | fix photos from sticker editor being sent as photos when hq is configured | gone after a rebase or sync (2026-08-03, 4f94583cf) |
| I180 | no-selection-cap | active | remove 100 messages selection cap + add 100-batching when deleting messages |  |
| I181 | seekable-gifs | active | add seekbar to gifs |  |
| I182 | disable-browser-collapse | active | disable swipe-to-collapse in the in-app browser |  |
| I183 | pause-on-media-transient | active | use AUDIOFOCUS_GAIN_TRANSIENT for voice/round when "pause music on media" is set |  |
| I184 | md3-components | active | support patch for material 3 stylized switches and fabs |  |
| I185 | spoiler-reveal-keep | active | keep spoiler reveal for new replies and message edits |  |
| I186 | md3-sections | active | md3-style sections redesign |  |
| I187 | quick-share | active | disable channels quick share on long tap |  |
| I188 | apply-style-overlapping-spans | active | fix formatting over overlapping different entities spilling the last one |  |
| I189 | painter-pan-bounds | active | fix pan bounds when zoomed-in in painter |  |
| I190 | linked-channel-in-profile | active | show linked channel in discussion group profile similar to personal channel |  |
| I191 | statistics-shared-message-text | active | large emoji shrinking after opening message statistics |  |
| I192 | keep-search-peer-select | active | keep search in peer selection screen (GroupCreateActivity) |  |
| I193 | theme-tint | active | fix hardcoded usage of white color instead of theme colors |  |
| I194 | sheet-bg-bottom-gap | active | fix bottom transparent gap in some bottom sheets |  |
| I195 | message-persist-transient | active | persist transient state on the message so that revealed quotes stay |  |
| I196 | audio-alert-search | active | fix back button overlapping search field in audio player |  |
| I197 | music-bar-dismiss-scroll-jump | dropped | fix scroll jump when dismissing music bar | gone after a rebase or sync (2026-06-17, b83edf6a8) |
| I198 | photo-viewer-apply-caption | active | apply caption in sendPressed to avoid losing it |  |
| I199 | hide-blocked-messages | active | hiding messages from blocked users (with a spoiler or completely) |  |
| I200 | reply-name-end-padding | active | fix not enough padding at the end of reply layout when title is longer than subtitle |  |
| I201 | show-deleted-replies | active | show deleted replies like tdesktop + click to go near |  |
| I202 | image-loader-leak | active | hopefully fix memory leak in ImageLoader |  |
| I203 | video-ads-leak | dropped | hopefully fix video ads leak | gone after a rebase or sync, 0% of its code is found today (2026-10-06, 0faa4e6f7) |
| I204 | chat-avatar-leak | active | hopefully fix chat avatar listener leak (causing a ChatActivity memory leak) |  |
| I205 | chat-attach-alert-adapter-leak | active | add missing mentionContainer.getAdapter().onDestroy() in ChatAttachAlert's onDestroy to prevent… |  |
| I206 | edittextemoji-observer-leak | dropped | fix NotificationCenter observer leak in EditTextEmoji | gone after a rebase or sync, 43% of its code is found today (2026-07-17, 4417e799d) |
| I207 | launch-activity-bulletin-leak | unknown | add missing Bulletin.removeDelegate in LaunchActivity to prevent leaking it | reason not found (2026-07-02, 6d2d0ce70) |
| I208 | sponsored-data-saver | active | make sponsored messages respect data saver |  |
| I209 | message-menu | active | visual tweaks for the message menu |  |
| I210 | original-video-quality | active | "original" toggle in video quality selector to skip re-encoding |  |
| I211 | correct-folder-pin-count | active | fix being unable to pin chats in a folder when there are >100 chats manually added |  |
| I212 | photo-crop-not-applied-on-send | active | hopefully fix cropping not saving sometimes in PhotoViewer |  |
| I213 | media-cancel-race | active | hopefully fix cancelling sending media |  |
| I214 | keep-bot-drafts-at-bottom | active | keep bot drafts (streaming) at the bottom of the dialog |  |
| I215 | channel-history-stuck-forward | active | fix non-joined channels history getting stuck in the past |  |
| I216 | instant-camera-cancel-race | dropped | fix round recorder cancel crash | gone after a rebase or sync (2026-12-01, 592407f95) |
| I217 | zoom-reset-on-edit | active | fix photo zoom/video progress resetting on message edit |  |
| I218 | pip-empty-snapshot | active | hopefully fix pip opening with failed red snapshot |  |
| I219 | search-list-background-blur | active | fix "show as list" in search not respecting litemode |  |
| I220 | photo-viewer-keyboard-dismiss | active | fix photo viewer dismissing keyboard (and also breaking close animation target), by essentially… |  |
| I221 | owner-admin-check-npe | active | fix rare NPE in MessageController.isAdmin/isOwner |  |
| I222 | restore-comments-thread | active | fix comments/topic thread restored as plain discussion group/chat after recreation |  |
| I223 | spoiler-tile-blink | removed | fix 12.8 issue where spoilers blink when scrolling | removed by inugram in its Telegram 13.4.4 update (2026-12-05) |
| I224 | deeplink-album-member-anchor | active | fix deeplinking to a non-primary album member sometimes mis-anchoring |  |
| I225 | biometric-confirmation | active | client-side biometric confirmation in various places |  |
| I226 | paint-outlined-text-style | merged | outlined text style for painter | 100% of its code is still found (2026-07-04, 80e1c898d) |
| I227 | chat-background-leak | dropped | fix chat wallpaper drawable leaking every closed chat | gone after a rebase or sync (2026-11-07, 2c78ef9bd) |
| I228 | launch-activity-leaks | active | fix various memory leaks in LaunchActivity |  |
| I229 | notification-center-leaks | active | various leaks related to NotificationCenter delegates not being unregistered |  |
| I230 | photo-viewer-leaks | active | various memory leaks fixes in PhotoViewer |  |
| I231 | reaction-overlay-fragment-leak | active | dismiss reaction effect overlays on chat destroy |  |
| I232 | launch-activity | active | hooks inside LaunchActivity |  |
| I233 | high-quality-crop | active | high-quality photo cropping in PhotoViewer (crop *before* downscaling) |  |
| I234 | notification-channel-id | active | correctly handle notification channels on android 16+, fixes heads-up notifications when there… |  |
| I235 | reply-longpress-cancel | active | cancel pending long press when reply touch is cancelled |  |
| I236 | open-in-preview | active | correctly handle "Open in..." in ChatAttachAlert: open editor before sending + support multi-attach |  |
| I237 | topic-separator-avatar-hitbox | active | fix avatar hit area on messages below a topic separator |  |
| I238 | expandable-switch-badge-overlap | active | fix expandable switch counter badge overlapping the switch on long titles |  |
| I239 | image-filter-downsample | active | fix blurry filtered images decoded below the requested size |  |
| I240 | hq-sticker-previews | active | full-quality sticker previews |  |
| I241 | lingering-media-session | active | fix lingering system media session after playback ends |  |
| I242 | painter-text | active | outlined text style for painter + toggle word-wrap for text layers |  |
| I243 | catch-shared-media-swipe | active | properly handle swipes while switching tabs in shared media panel |  |
| I244 | recyclerlist-ripple | active | improved ripple handling in RecyclerListView |  |
| I245 | popup-drag-select-high-ids | active | drop the 100 id ceilling for action bar drag-to-select |  |
| I246 | web-preview-spoiler | active | spoilers for web previews (when the link is covered with a spoiler) |  |
| I247 | edit-cover-null-frame | active | fix crash when video cover frame fails to decode |  |
| I248 | profile-note-npe | active | fix crash when opening a profile whose note was removed server-side |  |
| I249 | webm-sticker-precache-centering | active | fix non-square webm stickers rendering off-center in the emoji panel |  |
| I250 | stale-notifications | active | hopefully fix stale notifications for chats read on another device |  |
| I251 | profile-photo-location-dc-id | active | correctly handle TL_fileLocationToBeDeprecated dc_id |  |
| I252 | chat-activity-scroll | active | fix various scroll-related issues in ChatActivity |  |
| I253 | sticker-maker-recycled-bitmap | active | fix crash drawing recycled source bitmap during sticker segmentation |  |
| I254 | universal-adapter-reorder-npe | active | fix NPE binding reorder state on cached holders in UniversalAdapter |  |
| I255 | community-dialogs | active | display options for communities in chat list |  |
| I256 | profile-copy-name | active | copy name by long-tapping it in the profile |  |
| I257 | join-request-member-count | active | show member count on the join request sheet |  |
| I258 | folder-pins-missing-dialogs | active | fix folder pins missing when the pinned dialog is not in the local cache |  |
| I259 | select-all-dialogs | active | "select all" in dialogs list |  |
| I260 | forward-bar-stale-count | active | update forward bar count after deselecting messages in forward options |  |
| I261 | video-audio-focus | active | system-level transient audio focus when playing videos |  |
| I262 | reorder-sync-dispatch | active | fix pinned reorder glitching when background list diffing is enabled |  |
| I263 | optimistic-hidden-forwards | active | optimistically handle hidden forwards + properly update bubble on miss |  |
| I264 | file-load-cancel-stuck | active | hopefully fix stuck stickers |  |
| I265 | hide-bubble-tails | active | an option to hide bubble tails |  |
| I266 | ime-insets-animation-desync | active | fix chat permanently not following keyboard during predictive back |  |
| I267 | disable-swipe-to-hide-general-topic | active | disable swipe to hide the General topic |  |
| I268 | list-row-dead-zones | active | fix dead zones in list rows from hidden clickable children |  |
| I269 | storage-usage-nested-scroll | active | hopefully fix storage usage nested scroll |  |
| I270 | preserve-download-filename | active | preserve filenames when saving to downloads |  |
| I271 | send-mp4-as-video | active | send mp4 from Files as a proper video |  |
| I272 | admin-sort-overflow | active | fix crash after transferring channel ownership |  |
| I273 | forwarded-time | active | tweaks for the forwarded header: show time + compact one-line mode |  |
| I274 | reaction-animation-alignment | active | fix reaction alignment after move animation |  |
| I275 | dialog-preview-code-color | active | strip mono from DialogCell preview |  |
| I276 | recyclerview-null-holder | active | avoid crash when recycling stale RecyclerView children |  |
| I277 | sticky-date-jump | active | fix sticky date pill in chat jumping when sticking |  |
| I278 | md3-profile-actions | active | md3-style actions in profile |  |
| I279 | message-cache-fallback | active | fetch messages when cached history is unusable |  |
| I280 | sections-adapter-first-diff | active | fix hashes crash in RecyclerListView.SectionsAdapter |  |
| I281 | refresh-sticker-set | active | refresh sticker/emoji sets |  |
| I282 | profile-menu-duplicate-actions | active | duplicate edit-info and profile-photo actions in the standalone self-profile overflow menu |  |
| I283 | album-caption-link-ripple | active | fix link ripple in album captions |  |
| I284 | recyclerview-prelayout-space-change | active | fix chat list drifting off the input when hiding keyboard during a message animation |  |
| I285 | save-uncached-documents-to-downloads | replaced | save uncached documents to Downloads on the first attempt | replaced by `feature/save-uncached-media`, see I540 (2026-12-05) |
| I286 | album-caption-spoiler-reset | active | fix revealed album caption spoilers re-hiding after scroll |  |
| I287 | story-privacy-hint-npe | active | fix crash tapping the story privacy badge when the poster has no first name |  |
| I288 | preview-rotation-black-screen | active | fix black screen when rotating the screen with a chat preview open |  |
| I289 | dead-animated-drawable | removed | fix webm stickers stuck blank until app restart | broken (2026-10-10, 0085db596) |
| I290 | community-admin-list-spam | active | don't request the admin list for communities where we're not an admin |  |
| I291 | unified-video-rewind | active | always use the modern rewind UI in the video player |  |
| I292 | user-deeplink | active | support for tg://user deeplinks |  |
| I293 | community-picker-avatar-npe | active | fix crash updating the community avatar in the forward picker |  |
| I294 | markdown-inside-links | dropped | don't parse markdown inside auto-detected links | gone after a rebase or sync (2026-10-26, 631eb5f80) |
| I295 | remember-poll-settings | active | remember last used poll creation settings + reasonable defaults |  |
| I296 | reply-bar-revealed-spoiler | active | don't re-spoiler revealed spoilers in the reply bar |  |
| I297 | profile-music-autoplay | active | dont auto-play music when opening the profile music player |  |
| I298 | override-forum-mode | active | local overrides for forum topics view |  |
| I299 | profile-music-sheet-layout | active | music sheet bugfixes |  |
| I300 | edge-to-edge-iv | active | proper edge-to-edge for instant view |  |
| I301 | webm-sticker-speed | active | fix webm stickers playback speed |  |
| I302 | call-end-lockscreen-flash | active | dont flash the dialogs list over the lockscreen after ending a call |  |
| I303 | dialogs-pull-down | active | customizable dialogs list pull down action |  |
| I304 | reply-preview-shared-emoji-spans | active | fix big emoji glitching and sizing when shown in reply previews |  |
| I305 | video-stream-cancel-restart | active | fix cancelled video downloads restarting forever after streaming |  |
| I306 | hd-bluetooth-call-audio | active | play call audio as media on Bluetooth to avoid the low-quality HFP profile |  |
| I307 | video-bubble-progress | active | make the video bubble progress bar follow inline playback |  |
| I308 | glass-panel-keyboard-tint | upstream | fix out-of-bubble panel tint jumping when the keyboard opens | Telegram 13.5.0 ships the fix (2026-12-30) |
| I309 | bot-stop-without-delete | active | stop the bot instead of deleting the chat from the profile Stop button |  |
| I310 | long-tap-chip-profile | active | open profile by long tapping a selected user chip |  |
| I311 | custom-emoji-reaction-litemode | active | respect lite mode for the custom emoji reaction burst |  |
| I312 | qr-scanner-corner-points | active | fix crash when QR scanner returns less than 4 corner points |  |
| I313 | music-session-album | active | publish album name in media session metadata for streamed music |  |
| I314 | stale-emoji-suggestions | active | ignore late emoji suggestion results after input changed |  |
| I315 | recycler-stale-longpress-position | active | fix crash on long tapping a dialog while the list is changing |  |
| I316 | message-drawable-oom-cache | active | rebuild bubble drawables after a failed bitmap allocation |  |
| I317 | switch-account-shortcut | active | support patch for "switch account from launcher" feature |  |
| I318 | md3-navbar | active | md3-styled bottom navigation bar |  |
| I319 | stale-unread-reaction | removed | correctly handle unread reactions (and poll votes) | failed fix, reverted (2026-10-06, 20f0e4121) |
| I320 | bot-location-context | active | dont cache activity context in BotLocation |  |
| I321 | chat-reply-line-leak | active | detach reply line sticker emoji |  |
| I322 | native-byte-buffer-pool | active | bounded NativeByteBuffer wrapper pool |  |
| I323 | story-viewer-leaks | active | destroy story input views on release |  |
| I324 | video-speed-artifacts | active | use low-latency audio stack to avoid crackling artifacts when changing video speed |  |
| I325 | hashtag-default-tab | active | default to "this channel" when tapping hashtag |  |
| I326 | forward-hide-caption-strips-text | active | fix forwarding without captions blanking text-only messages sometimes |  |
| I327 | hide-rich-editor-button | active | option to hide rich input button in composer |  |
| I328 | playback-progress-on-message-replace | active | persist playback position when message object is replaced (e.g |  |
| I329 | action-bar-overlay-animation | active | prevent connection status title from getting stuck |  |
| I330 | hdr-images | active | display Ultra HDR images on supported screens |  |
| I331 | remove-unused-apptests | removed | remove unused stock instrumented test module | unused stock modules (2026-09-19, 126ab153d) |
| I332 | remove-unused-hockeyapp | removed | remove unused stock HockeyApp app-variant module | unused stock modules (2026-09-19, 126ab153d) |
| I333 | remove-unused-huawei | removed | remove unused stock Huawei app-variant module | unused stock modules (2026-09-19, 126ab153d) |
| I334 | remove-unused-standalone | removed | remove unused stock Standalone app-variant module | broke ci, cosmetic only (2026-08-29, ed70fc030) |
| I335 | topics-hidden-general-indicator | removed | fix dead branch hiding the General-topic swipe indicator state | caused an empty topic preview (2026-08-30, cea53f350) |
| I336 | sort-albums-by-size | active | sort attach panel albums by photo count |  |
| I337 | debug-stale-reactions | active | temporary patch with extra debug logs for reactions |  |
| I338 | debug-notifications | active | temporary patch with extra debug logs for various notifications-related issues |  |
| I339 | share-alert-search-dead-zone | active | fix unclickable share sheet search results |  |
| I340 | debug-media-upload | dropped | debug logs for media uploads | gone in a merge commit |
| I341 | channel-reactions-toggle | active | fix channel reaction configuration page - all->off and vice versa |  |
| I342 | sections-scroll-view-alpha | active | respect container alpha when drawing section backgrounds |  |
| I343 | group-call-record-timer | active | fix nonsense group call recording timer before the start date arrives |  |
| I344 | download-stickers | active | download stickers from the previewer |  |
| I345 | chat-preview-scroll-persist | active | dont persist scroll position from a chat preview |  |
| I346 | nomedia-media-cache | active | hide media cache from system gallery |  |
| I347 | profile-transition-from-topics | dropped | fix some visual issues with topics list -> forum profile transitions | gone after a rebase or sync, 0% of its code is found today (2026-11-12, cc15665ea) |
| I348 | reaction-tag-text-baseline | active | fix saved messages tag text alignment |  |
| I349 | image-cache-large-heap | active | size the image memory cache against the large heap, to avoid too many evictions in shared media |  |
| I350 | shared-media-blank-cells | active | fix blank cells in shared media grid after opening a photo |  |
| I351 | shared-media-photo-transition-offset | active | fix shared media photo transition offset by the grid spacing |  |
| I352 | stale-cross-chat-reply-quote | active | fix stale quote leaking into reply-in-another-chat via swipe |  |
| I353 | instant-camera-mode | active | customizable instant camera in attach alert (stock/static/fab/tab) |  |
| I354 | minimize-attach-panel | active | allow minimizing the attach panel without discarding the selection |  |
| I355 | link-scrim-offset | active | fix link long-tap scrim being drawn 2dp left of the link |  |
| I356 | scrim-touch-lock | active | lock scroll/swipes when long-tap scrim is rendered in ChatActivity |  |
| I357 | remove-unused-appstandalone | removed | remove unused stock standalone app-variant module | unused stock modules (2026-09-19, 126ab153d) |
| I358 | r8-guava-j2objc-dontwarn | merged | silence R8 missing-class error for guava j2objc annotations | squashed into a bigger patch (2026-09-05, cc28a81e9) |
| I359 | old-icon-alias-theme | merged | fix missing style reference on the OldIcon launcher activity-alias | squashed into a bigger patch (2026-10-08, 2dca54fd8) |
| I360 | settings-activity-bulletin | active | fix placement for bulletins in SettingsActivity |  |
| I361 | plugins | active | add the QuickJS plugin engine (hooks, action rows) |  |
| I362 | send-preview | active | hook for fork rows in the send preview sheet |  |
| I363 | table-spans | active | fix crash on tables with oversized spans or rows wider than the first |  |
| I364 | avatar-preview-file-ref | active | fix avatar long-press preview stuck on blurred placeholder |  |
| I365 | article-selection-null-text | active | fix crash copying multi-block article selection with empty blocks |  |
| I366 | chat-keyboard-transition-gap | active | fix blank area where keyboard was when leaving chat |  |
| I367 | keyboard-transition-delay | active | don't wait for keyboard to hide before screen transitions |  |
| I368 | rich_preview_entities | active | fix hashtags and custom emoji missing from rich message previews |  |
| I369 | reactions-cull-during-change | active | fix reactions flicker during message change animation |  |
| I370 | persistent-bot-keyboard-back | dropped | fix system back with persistent bot keyboard | gone after a rebase or sync, 0% of its code is found today (2026-10-21, 873edf21a) |
| I371 | bot-description-media-viewer | active | open bot description photo/video in photo viewer |  |
| I372 | forward-sender-avatar | active | fix sender avatar tap opening forward source |  |
| I373 | search-highlight-block-offset | active | fix search highlight offset in messages with quotes/code blocks |  |
| I374 | video-no-thumb-placeholder | active | black placeholder blinking on videos without thumbs |  |
| I375 | proxy-batch-import | removed | batch import proxies from clipboard | removed with FE152 in favor of plugins (2026-12-15) |
| I376 | channel-updates-queue-pts | active | fix channel update queue replaying same update after pts advances |  |
| I377 | keep-chats-in-stack | active | keep nav stack when opening another chat |  |
| I378 | debug-photo-crop | removed | temporary patch adding debug logs for black screen when opening crop in PhotoViewer | temporary diagnostics (2026-10-13, 85c48cef1) |
| I379 | md3-sliders | active | material 3 style sliders |  |
| I380 | debug-webm-stickers | removed | temporary patch with extra debug logs for stuck webm stickers | temporary diagnostics (2026-10-13, 85c48cef1) |
| I381 | explicit-biometric-confirmation | active | allow configuring explicit biometric confirmation |  |
| I382 | attachment-preview-resolution | active | open attachment photos at up to 1920px |  |
| I383 | optimized-attachment-menu | active | optimize attachment photo and video opening |  |
| I384 | sticker-mask-alpha | active | preserve image quality across sticker cutout edits |  |
| I385 | sent-message-server-entities | active | correctly update server-detected links in sent messages |  |
| I386 | debug-folder-slots | removed | add debug logging for dialog folder slot changes | temporary diagnostics (2026-10-14, 07b945d2e) |
| I387 | scrim-menu-theme | dropped | respect popup menu themes | gone after a rebase or sync (2026-11-07, 2c78ef9bd) |
| I388 | background-pending-requests | active | keep tgnet awake for pending requests in background |  |
| I389 | tgnet-session-reset | dropped | fix tgnet clock offset and stale requests after session reset | Telegram 13.5.0 removed the tgnet code it patched (2026-12-30) |
| I390 | emoji-status-tabs | active | fix emoji status tabs without gifts |  |
| I391 | case-insensitive-settings-search | active | make settings search case-insensitive |  |
| I392 | edited-message-date | active | customizable edit date mode (send date vs edit date) |  |
| I393 | photo-viewer-selection-crash | active | hopefully fix PhotoViewer crash when scheduling |  |
| I394 | forum-cache-race | active | serialize forum type cache access |  |
| I395 | code-highlight-spans | active | expose code highlight service and syntax font span |  |
| I396 | shared-media-selection-menu | active | add three-dot menu to shared media selection |  |
| I397 | extended-grid-layout-cache | active | fix extended grid layout cache invalidation |  |
| I398 | forum-bot-menu-layering | active | fix forum bot command menu layering |  |
| I399 | deleted-bot-bottom-overlay | active | fix deleted bot bottom overlay |  |
| I400 | emoji-panel-blur | active | respect Power Saving blur setting in the emoji panel |  |
| I401 | rich-message-state | active | preserve rich message state on message object replace |  |
| I402 | optimistic-saved-forward-ownership | active | fix Saved Messages forward ownership before server confirmation (fixes album layout) |  |
| I403 | photo-editor-blur-outline | active | fix blur outlines after reopening photo editor |  |
| I404 | notification-avatar-reload | active | download missing notification avatars and update the notification once loaded |  |
| I405 | profile-post-button-flicker | active | prevent Add post from flashing when opening your profile |  |
| I406 | sticker-pack-edit | active | fix ignored taps on sticker pack Edit buttons |  |
| I407 | forum-title-overlay | active | fix connection title over forum header |  |
| I408 | animated-drawable-recycle-interrupt | dropped | fix crash when a GIF preview load is cancelled while scrolling | gone after a rebase or sync (2026-11-07, 2c78ef9bd) |
| I409 | story-reactions-window-keyboard | active | fix story reactions window staying open after keyboard is hidden |  |
| I410 | chat-search-filters | active | support sender + media filters and "show only matches" in chat search |  |
| I411 | folder-slot-stolen-by-picker | active | fix folder showing all chats after forward picker switched folders |  |
| I412 | transcription-on-message-replace | active | keep voice transcription when message object is replaced |  |
| I413 | sheet-dialog-dismiss | active | pass dismiss listener to attached sheets showing a dialog |  |
| I414 | item-options-touch-through | active | block touches behind context menu until its window takes input |  |
| I415 | join-request-open-profile | active | add Open Profile to join request preview menu |  |
| I416 | join-request-open-page | active | open full "join requests" page on long tap |  |
| I417 | adaptive-shortcut-icons | active | use adaptive icons for launcher shortcuts |  |
| I418 | photo-viewer-reparent | active | hopefully fix crop, captions and pip breaking randomly |  |
| I419 | pin-unloaded-dialog | active | fix pinning chats found in search |  |
| I420 | storage-query-plans | active | fix sqlite picking slow plans on some storage queries |  |
| I421 | keep-history-on-channel-too-long | active | keep cached channel history on updateChannelDifferenceTooLong and drop messages missing from… |  |
| I422 | keep-channel-queue-during-diff | active | keep queued channel updates while channel difference is in flight |  |
| I423 | app-icon-splash | active | match splash screen to the selected app icon and monet theme |  |
| I424 | profile-gift-button | active | show send gift in profile menu, toggle for header gift action |  |
| I425 | expanded-dark-theme | active | opt out of android 16 expanded dark theme |  |
| I426 | no-quick-ack-sent-state | active | don't mark messages as sent on transport quick ack |  |
| I427 | sent-message-server-order | active | reorder media bubbles locally after they are sent to match server-side order |  |
| I428 | settings-camera-button-clip | active | fix settings camera button clipping on fractional density |  |
| I429 | settings-header-avatar | active | fix settings avatar resolution |  |
| I430 | animated-avatars | active | add animated avatar controls to power saving |  |
| I431 | experimental-settings-in-release | upstream | show stock "experimental" settings in release builds | Telegram 13.4.6 moved these settings to its debug menu and removed the flag (2026-12-08) |
| I432 | attach-sheet-ime-insets | dropped | fix chat dropping keyboard insets while attach sheet dismissal is deferred | gone after a rebase or sync (2026-10-26, 631eb5f80) |
| I433 | round-recorder-ae-lock-toggle | removed | round recorder: AE lock button ignored the setting it was toggling | telegram removed the old camera engine (2026-12-01, 2548327e2) |
| I434 | article-sheet-observers-leak | active | fix instant view sheets never unregistering observers |  |
| I435 | audio-player-cover-source | active | show embedded audio cover in player playlist, matching the player |  |
| I436 | caption-clip-reactions-appear | active | fix media caption hiding when reactions first appear |  |
| I437 | chat-hint-runnable-leak | active | fix chat hint timers leaking closed chats |  |
| I438 | detached-cell-emoji-leak | active | fix detached message cells leaking chats through animated emoji |  |
| I439 | file-load-resume-holes | active | fix interrupted downloads resuming with unfilled gaps |  |
| I440 | frozen-overlay-search | active | fix frozen account bar overlapping message search |  |
| I441 | hashtag-search | active | fix hashtag search layout, preview shifting and reaction long-tap |  |
| I442 | hidden-members-self | active | show own account in members list when members are hidden |  |
| I443 | link-preview-above-audio-height | active | fix text overflowing bubble with audio link preview above text |  |
| I444 | profile-channel-stale-post | active | fix personal channel post in profile stuck on an older cached message |  |
| I445 | profile-member-tap-mismatch | active | fix member long-taps hitting wrong user while list refreshes |  |
| I446 | rich-message-auto-entities | active | fix editing rich messages with hashtags and mentions |  |
| I447 | rich-message-hashtag-tap | dropped | fix tapping hashtags in rich messages doing nothing | gone after a rebase or sync (2026-11-07, 2c78ef9bd) |
| I448 | rich-table-emoji-height | active | fix emoji-only table cells stretching row height to column width |  |
| I449 | saved-music-dont-restart | active | dont restart saved music playlist when re-opening from profile |  |
| I450 | saved-music-play-order | active | play saved music top to bottom |  |
| I451 | scheduled-self-delete | active | fix newly scheduled messages disappearing until reload |  |
| I452 | search-all-chats-crash | active | fix crash on 'search in all chats' after empty filtered search |  |
| I453 | slowmode-blocks-media-edit | active | allow adding or replacing message media while slow mode is active |  |
| I454 | slowmode-edit-record-button | active | fix voice button staying invisible after editing a message during slow mode |  |
| I455 | suggest-photo-notification | active | fix empty notification for suggested profile photo |  |
| I456 | tgnet-msg-id-checks | dropped | check incoming msg_ids like tdlib so requests don't hang after reconnect | Telegram 13.5.0 removed the tgnet code it patched (2026-12-30) |
| I457 | transcribe-icon-stuck | active | fix voice transcribe icon animation getting stuck midway |  |
| I458 | adaptive-action-bar-shadow | active | reduce action bar shadow |  |
| I459 | tgnet-msg-id-binary-search | dropped | look up processed msg_ids with binary search | Telegram 13.5.0 removed the tgnet code it patched (2026-12-30) |
| I460 | emoji-pager-fake-drag-crash | active | fix crash when emoji panel touch is cancelled during tab strip fake drag |  |
| I461 | message-preview-open-anim | active | fix height animation when opening reply/forward options |  |
| I462 | private-reply-multiline | active | show full text of replies to inaccessible chats |  |
| I463 | reaction-order | active | order tied reactions deterministically so they don't swap |  |
| I464 | secret-media-viewer-hd-photo | active | fix disappearing hd photos showing thumbnail in secret chats |  |
| I465 | signature-profiles-own-post | active | fix own channel post showing signature with author profiles enabled |  |
| I466 | sticker-bottom-padding | active | remove extra bottom padding under stickers |  |
| I467 | video-codec-support | active | enable video editing when Android provides a decoder |  |
| I468 | selection-process-text | active | actions from other apps in message text selection menu |  |
| I469 | alert-dialog-vertical-buttons | active | fix alert dialog buttons overflowing instead of stacking vertically |  |
| I470 | wallet-private-key | active | import wallets from a private key and replace it with 12 words |  |
| I471 | preview-status-bar-color | active | fix status bar icon color when expanding or closing chat preview |  |
| I472 | dialogs-title-folder-name | dropped | folder name option for dialogs title, override stories header | gone in a merge commit |
| I473 | time-format-system-locale | dropped | fix 12/24h time format following telegram language instead of system locale | gone in a merge commit |
| I474 | forum-topics-transition | active | fix dialog list jumping when opening and closing forum topics |  |
| I475 | glass-lite-mode-blur | active | respect lite mode blur setting in glass panels |  |
| I476 | inline-restriction-check | active | check the inline bot permission instead of the stickers one |  |
| I477 | ipv6-proxy | removed | fix connecting to ipv6 proxies | ipv6 proxy patch dropped (2026-11-20, c1adea392) |
| I478 | paint-density-scale | active | fix drawings on HD photos shrinking into a corner on low-end devices |  |
| I479 | video-auto-quality-label | merged | show the playing quality next to auto in the video quality menu | squashed into a bigger patch (2026-12-01, 0f2c59ac8) |
| I480 | video-auto-quality | active | fix automatic video quality selection and its menu display |  |
| I481 | video-quality-menu-check-color | merged | fix black checkmark in the video quality menu on light themes | squashed into a bigger patch (2026-12-01, 0f2c59ac8) |
| I482 | compact-mode-per-chat-type | active | add per chat type compact mode |  |
| I483 | dont-autoplay-widgets | active | skip widget autoplay and engine prewarming until manual activation |  |
| I484 | folder-tabs-bottom | active | add option to move folder tabs to the bottom |  |
| I485 | inline-send-without-via | active | send inline bot results as regular messages |  |
| I486 | send-server-error-bulletin | active | show a bulletin when the server keeps failing to deliver a message |  |
| I487 | send-sticker-without-pack | active | send stickers without their sticker pack |  |
| I488 | debug-mentions | active | temporary patch with extra debug logs for mentions |  |
| I489 | bitmaps-cache-recycled-shared-bitmaps | upstream | fix crash compressing recycled bitmap after cancelled sticker cache generation | Telegram 13.4.4 rewrote the compression wait and checks recycled bitmaps (2026-12-05) |
| I490 | profile-media-undock-rows-hidden | active | fix profile rows hidden while media undock |  |
| I491 | widget-resize-at-chat-bottom | active | keep chat pinned to bottom when the last widget resizes |  |
| I492 | stale-wallpaper-load | active | drop stale async wallpaper loads that overwrite a newer theme's wallpaper |  |
| I493 | wallet_explorer_links | active | wallet: view address in explorer from profile card and My Money menu |  |
| I494 | non-selected-account-media | active | load media and search through the owning account on a non-selected account |  |
| I495 | cross-account-chats | active | cross-account chats: show a chat from another account in the chat list |  |
| I496 | fragment-lifecycle | active | fragment resume/pause hooks |  |
| I497 | bottom-bar-ripple-origin | active | fix chat bottom bar button ripple starting off-center instead of at the touch point |  |
| I498 | twidget-security-bump | dropped | update widget renderer to cap widget image memory | gone after a rebase or sync (2026-12-01, 592407f95) |
| I499 | share-alert-keyboard | active | share alert: fix emoji panel stuck after switching to keyboard, caption lagging behind keyboard,… |  |
| I500 | ime-insets-animation-count | active | fix chat not following keyboard after a cancelled ime animation on android 17 |  |
| I501 | qr_scan_from_gallery | active | qr scanner: scan from gallery |  |
| I502 | cross-account-forward | active | cross-account forwards: forward messages to another account's chat via the accounts' private chat |  |
| I503 | webm-stream-lost-wakeup | active | fix animated sticker stream hanging forever when download finishes during read |  |
| I504 | xml-referenced-strings | active | keep stock strings referenced from resource xml (widget descriptions, account settings) in… |  |
| I505 | dialogs-select-scroll | active | fix dialogs list not scrolling when dragging right after long-tap select |  |
| I506 | lottie-aspect-fit | active | fit non-square lottie animations instead of stretching them |  |
| I507 | dialogs-switch-account-after-search | active | show account switcher again after closing dialogs search |  |
| I508 | edit-pending-messages | active | edit text messages that are still sending |  |
| I509 | album-caption-quotes | active | fix caption quotes in albums: width, clipping, touch, press animation |  |
| I510 | widget-png-bounds | active | bound widget PNG decoding against hostile chunk lengths and deflate bombs |  |
| I511 | zalgo-cap | active | cap combining diacritics at 2 per character like desktop, marks of real scripts are kept |  |
| I512 | paste-image-caption | active | keep input text as caption when pasting an image |  |
| I513 | network-state-latch | active | re-check network on default network callback so accounts don't stay waiting for network |  |
| I514 | search-unread-counter | active | fix unread counter alignment in search results |  |
| I515 | rich-audio-layout | active | cover art on rich message audio |  |
| I516 | scrim-double-service | active | fix service panels snapping back after the message menu closes |  |
| I517 | forward-ripple-hotspot | active | start forward header ripple from the touch point |  |
| I518 | about-link-collapsed-ripple | active | fix link highlight position in collapsed profile description |  |
| I519 | unsent-message-date-cursor | active | fix unsent messages bunching and skipping history after jumping to a message |  |
| I520 | suggest-folder-after-join | active | suggest adding newly joined chats to folders |  |
| I521 | photo-viewer-close-ripple | active | fix photo viewer back arrow ripple stalling the close animation |  |
| I522 | select-failed-messages | active | allow long-tap selecting messages that failed to send |  |
| I523 | voice-dust-theme-colors | active | make voice recorder dust follow the theme color |  |
| I524 | voice-dust-litemode | active | respect lite mode dust deletion effect in voice recorder |  |
| I525 | preview-stale-insets | active | fix extra bottom space in chat preview on first open |  |
| I526 | spoiler-emoji-reveal | active | fix custom emoji not showing when revealing a spoiler |  |
| I527 | iv-emoji-loaded | active | fix emoji staying as placeholders in instant view |  |
| I528 | folder-limit-config | active | use the configured folder limit instead of a hardcoded 10 |  |
| I529 | hide-profile-balance | active | hide wallet balance chip in profile |  |
| I530 | compact-sticker-name-status | active | keep the topic chip aligned on stickers in compact mode |  |
| I531 | star-gift-upgrade-peer | active | fix prepaid gift upgrade failing with STARGIFT_PEER_INVALID |  |
| I532 | tag-editor-compact-mode | active | fix member tag editor preview in compact mode |  |
| I533 | wallet-engine-source-build | active | build the wallet engine from source as a rust bundle |  |
| I534 | call-background-rotation-gap | active | fix a gap in the call background after rotation |  |
| I535 | reconnect-on-foreground | dropped | restart connection attempts when the app returns from background | Telegram 13.5.0 removed the tgnet code it patched (2026-12-30) |
| I536 | profile-photo-counter-overlap | active | keep the expanded profile photo counter off the edit button |  |
| I537 | profile-shared-media-recycle-crash | active | fix a profile crash when shared media reappears before layout |  |
| I538 | debug-dialogs-list | active | debug helpers for the dialogs list |  |
| I539 | emoji-comment-button-over-reply | upstream | keep the comment button of emoji-only posts off the reply panel | Telegram 13.5.0 ships the fix (2026-12-30) |
| I540 | save-uncached-media | active | save not yet downloaded media to Gallery and Downloads |  |
| I541 | news-standalone | active | open news as a standalone page from the drawer |  |
| I542 | news-feed-offthread-messages | active | build news feed messages off the main thread |  |
| I543 | news-post-text-redraw | active | stop animated emoji redrawing whole news posts every frame |  |
| I544 | disable-telemetry | active | toggle to disable news read metrics and feed events |  |
| I545 | news-remember-feed | upstream | remember the selected news feed | Telegram 13.4.6 saves the tab in News settings (2026-12-08) |
| I546 | news-hide-tabs-on-scroll | active | hide bottom tabs while scrolling the news feed |  |
| I547 | news-post-bottom-gap | active | fix the empty space under the newest post opened from news |  |
| I548 | news-post-footer | active | reactions bar and comments button under expanded news posts |  |
| I549 | news-text-action-ripple | active | stop news posts lighting up when a tap does not open them |  |
| I550 | scheduled-overwrites-history | active | prevent scheduled messages and quick replies from overwriting chat history |  |
| I551 | vector-long-response | upstream | decode 64-bit vector RPC responses without truncating values | Telegram 13.5.0 ships the fix (2026-12-30) |
| I552 | forum-mark-as-read | active | mark forums with unread topics as read from the chat list |  |
| I553 | gift-sheet-swipe-dismiss | active | keep the gift sheet gesture active during sideways drift |  |
| I554 | photo-paint-quality | active | preserve drawing and text quality when sending HD photos |  |
| I555 | emoji-suggestion-icons | active | refresh emoji icons in keyword suggestions |  |
| I556 | about-ripple-origin | active | start profile bio ripples at the touch point |  |
| I557 | tablet-mode-display-metrics | active | refresh display metrics when applying the tablet mode override |  |
| I558 | story-search-pager-crash | active | fix a story viewer crash when more search results load |  |
| I559 | cross-chat-reply-draft-loss | active | keep both chats' drafts when replying in another chat |  |
| I560 | video-play-icon-streaming-off | active | fix the play icon on videos that only download when streaming is disabled |  |
| I561 | forwarded-music-reactions-offset | active | keep reactions inside the bubble on own forwarded music with a caption |  |
| I562 | live-captions-codec-crash | active | fix a native crash in live captions when quickly swiping through videos |  |
| I563 | lost-notification-alerts | active | fix messages arriving without a heads-up after a reaction or a read |  |
| I564 | sent-message-read-race | active | fix a sent message staying unread when read before the send was confirmed |  |
| I565 | restored-chat-animations | active | restore message animations after activity recreation |  |
| I566 | search-selection-keyboard | active | keep the keyboard open when selecting chats in search results |  |
| I567 | round-video-overscroll | active | make a playing round video follow the overscroll stretch |  |
| I568 | round-video-black | active | fix a black round video after the floating player closes |  |
| I569 | converted-video-upload | active | fix uploading converted videos that come out larger than estimated |  |
| I570 | video-size-estimate | active | include audio in the estimated size of converted videos |  |
| I571 | archived-secret-chats-in-folders | active | hide archived secret chats from folders that exclude archived chats |  |
| I572 | attach-hd-chip-deselect | active | remove the HD chip from deselected photos in the attach menu |  |
| I573 | dictation-and-pkpass-leaks | active | fix dictation, pkpass and live captions leaks |  |
| I574 | image-loader-fd-and-progress-leak | active | close leaked image loader files and clear upload progress |  |
| I575 | mediacodec-video-leaks | active | release video and audio encoder resources |  |
| I576 | storage-cursor-leaks | active | close leaked database statements, cursors and buffers |  |
| I577 | story-leaks | active | fix story editor surface and stream leaks |  |
| I578 | ui-emoji-and-spoiler-leaks | active | fix emoji, avatar span and spoiler thread leaks |  |
| I579 | jni-native-leaks | active | fix native JNI resource, bitmap lock and reference leaks |  |
| I580 | webm-encoder-leaks | active | fix WebM encoder native resource leaks |  |

## docs

- [release notes](changelogs/): released changes
