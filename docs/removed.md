# removed features

what entinygram used to have and no longer ships, and why. one row per feature, rows are not rewritten.

## removed

| feature | what it did | why it is gone |
| --- | --- | --- |
| legacy round-video recorder | selected the old camera engine for video messages | Telegram 13.4.0 removed the engine. Round videos use the current recorder |
| dc status page | showed the state and ping of every telegram datacenter | rarely used and hard to find. the code is deleted: `DatacenterStatusActivity`, `DatacenterPing`, `TelegramDc`, `Obfuscated2` |
| old config migrations | imported legacy keys for ghost mode, self-destruct, regex filter, translation language and feed | old keys are no longer read. `ConfigSanitizer` resets a broken value to its default on load. only recent migrations stay: archive scope, dialogs fab, center title |
| own icon packs | entinygram's own phosphor and vkui icon sets | upstream `.icons` packs from inugram are used instead |
| download queue | large files downloaded one at a time in request order, with a downloads list in the chats menu and cancel | the author does not use it and some of its parts caused download problems. the file reference and download patches it touched were rolled back to the upstream versions |
| keep downloads in background | downloads kept running when you scrolled away or left the chat, with an optional wake lock while downloading | the author does not use it and some of its parts caused problems with downloads. the wake lock option only worked under it and went with it |
| custom edited and deleted marks | your own text for the "edited" and "deleted" labels on messages | too narrow for the core app. it lives in the [custom marks](https://github.com/entinyGram/plugins/tree/main/plugins/features/custom-marks) plugin instead |
| drawer material 3 sections | grouped side drawer rows into rounded cards | inugram shipped its own material 3 drawer redesign, kept as the base after the merge so the two styles do not stack |
| raise fab buttons | a toggle that lifted the chat-list buttons a few dp | it had no effect: the code that read it was never called |
| offset for bottom bar | a toggle for how far the chat-list buttons sit above the bottom bar | it had no effect: the code that read it was never called. `tg://entinySettings/dialogs-fab-offset-for-bottom-bar` now opens the hide on scroll row |
| thicken bold text | a fonts toggle that faked a bold weight for custom fonts without one | it only touched non-variable fonts lacking a bold face and needed a restart, so it did almost nothing. the fake bold stays always on. `tg://entinySettings/thicken-bold-text` now opens the fonts page |
| save last seen | kept showing a contact's last online time after they hid their status | it worked only some of the time and could show a wrong time, so it needs more work before it can come back. `tg://entinySettings/save-last-seen` now opens the save read time row |
| forward pro | a full-screen forward editor with a message preview, comment placement and extra send toggles on top of stock forwarding | it was hard to maintain, caused more trouble than it was worth and the project does not need it. local message edit and forwarding without the sender header stay. `tg://entinySettings/forward-pro` and `tg://entinySettings/forward-pro-replace` now open the remember all replies row |
| mask app name on the server | replaced the inugram or entinyGram name in the sessions list with the app name and cut the build hash from the version | it only changed what this device showed and hid nothing from the server or other devices. `tg://entinySettings/mask-server-app-name` now opens the force no vibration row |
| extra pinned chats slider | capped how many chats could be pinned beyond the telegram limit, from 5 to 500, dropping the oldest local pin when full | one more setting than the feature needs, local pins are now unlimited. `tg://entinySettings/unlimited-pinned-chats-count` now opens the unlimited pinned chats row |
| protected chats slider | a three-stop slider for protected chats: off, copy only, or full bypass of forwarding, copying and saving | copy only was a half step nobody needed, so it is one switch again. anyone who had copy only or full bypass gets the switch on after the update. `tg://entinySettings/restricted-content` and `tg://entinySettings/allow-copy-restricted` now open the protected chats switch |
| disable profile avatar blur | switched off the blur under the expanded profile photo | it duplicated the disable profile photo blur switch and left a flat colored strip under the buttons. anyone who had it on gets that switch on after the update. `tg://entinySettings/disable-profile-avatar-blur` now opens the disable profile photo blur row |
| lock max refresh rate | asked the system to keep the app screen at its highest refresh rate | it did not hold the high rate in use, the screen still dropped to 60 hz after scrolling. `tg://entinySettings/lock-max-refresh-rate` now opens the memory trim row |
| ghost icons in the chat list and chat headers, with the hide indicator in header switch | marked every chat covered by ghost mode | they showed up even when ghost mode hid nothing. one icon stays by the main title while something is hidden. `tg://entinySettings/ghost-hide-app-bar-icon` now opens the ghost mode switch |
| send without sound (ghost mode) | sent messages silently, in ghost mode or always | the always option had nothing to do with ghost mode, and holding the send button already offers it. `tg://entinySettings/ghost-silent-send` now opens the ghost mode switch |
| send as scheduled | sent messages as scheduled about 12 seconds ahead | a delay hack that held every message back. `tg://entinySettings/ghost-schedule-send` now opens the ghost mode switch |
| ask before opening stories | asked before opening a story whose view would be sent | it fired even with ghost mode off, the hide story views switch covers the need. `tg://entinySettings/ghost-story-alert` now opens the ghost mode switch |
| apply to | limited ghost mode to private chats, groups or channels | an extra layer over the per-chat settings. ghost mode now covers all chat types |
| ghost mode launcher shortcut | toggled ghost mode from the app icon | it duplicated the drawer switch. `tg://entinySettings/ghost-launcher-shortcut` now opens the ghost mode switch |
| hide seen mentions | hid mention badges and the jump button in chats read only locally | a cosmetic layer over the stock unread counters in many places. `tg://entinySettings/ghost-hide-seen-mentions` now opens the ghost mode switch |

## how to add a row

- name the feature the way the settings page did.
- say what it did in one short phrase.
- give the reason in a form that is fine to show publicly.
