package desu.inugram.ui.settings

object NewFeatureBadges {
    // entiny: settings added in the current release cycle, keep in sync with the draft changelog (see changelog skill)
    private val SLUGS = setOf(
        "translate-chat-controls",
        "translate-glossary",
        "translate-offline",
        "pill-stack",
        "pill-stack-create",
        "pill-stack-gallery",
        "pill-stack-import",
        "pill-stack-live",
        "pill-stack-rotate",
        "pill-stack-compact",
        "pill-stack-overview",
        "phone-country",
        "hide-dialogs-menu",
        "clean-media-metadata",
        "ghost-hide-dialog-list-icon",
        "forward-pro-editor-max-lines",
        "menu-items-visibility",
        "classic-channel-button",
        "spring-animations",
        "folder-groups",
        "folder-groups-manage",
        "poll-preview",
        "save-confirmed-last-seen",
        "shadow-ban",
        "feed-mode",
        "profile-restrictions",
        "proxy-list-menu",
        "ask-voice-chat-identity",
        "search-joined-channels",
        "strict-downloads",
        "shared-media-range",
    )

    val active: Boolean get() = SLUGS.isNotEmpty()

    fun isNew(slug: String): Boolean = slug in SLUGS
}
