package desu.inugram.ui.settings

object NewFeatureBadges {
    // entiny: settings added in the current release cycle, keep in sync with the draft changelog (see changelog skill)
    private val SLUGS = setOf(
        "math-formulas",
        "best-story-playback",
        "best-story-posts",
        "local-profile-photos",
        "advanced-global-search",
        "search-server-filters",
        "formatting-popup",
        "message-menu-order",
        "ios-liquid-press",
        "forward-pro-order",
        "forward-comment-after",
        "channel-bottom-discuss",
        "collapse-long-messages",
        "unread-chats-mode",
        "confirmations",
        "keep-deleted-notifications",
        "disable-deleted-replies",
        "quote-deleted-replies",
        "open-unavailable-chats",
        "copy-username-as-handle",
        "translate-sheet-switcher",
        "resync-on-reconnect",
        "auto-disable-proxy-on-vpn",
        "story-dual-camera",
        "privacy-check",
        "incognito-keyboard",
        "anonymous-file-names",
        "hide-recents-preview",
        "split-conversation",
        "multi-account-send-as",
        "restore-sender",
        "round-portrait-blur",
        "round-studio-light",
        "news-reading",
        "keep-for-me",
        "ultra-lite",
        "ultra-lite-button",
    )

    val active: Boolean get() = SLUGS.isNotEmpty()

    fun isNew(slug: String): Boolean = slug in SLUGS
}
