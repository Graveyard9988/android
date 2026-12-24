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
        "profile-restrictions",
        "proxy-list-menu",
        "ask-voice-chat-identity",
        "search-joined-channels",
        "strict-downloads",
        "shared-media-range",
        "mute-camera-shutter",
        "read-notifications",
        "group-read-notifications",
        "save-contact-photos",
        "skip-deleted-bot-messages",
        "app-name-telegram",
        "markdown-links",
        "chat-keep-position-on-reply",
    )

    val active: Boolean get() = SLUGS.isNotEmpty()

    fun isNew(slug: String): Boolean = slug in SLUGS
}
