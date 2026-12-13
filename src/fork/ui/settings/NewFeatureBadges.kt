package desu.inugram.ui.settings

object NewFeatureBadges {
    // entiny: settings added in the current release cycle, keep in sync with the draft changelog (see changelog skill)
    private val SLUGS = setOf(
        "phone-country",
        "hide-dialogs-menu",
        "clean-media-metadata",
        "bookmarks-master",
        "hide-profile-stories-tab",
        "chat-list-avatar-percent",
        "voice-enhance",
        "bottom-tabs-open",
        "settings-web-links",
        "profile-new-design",
        "ios-message-menu-trigger",
        "ios-message-menu-swipe",
        "ghost-live-anonymous",
        "ghost-hide-dialog-list-icon",
        "chat-preview-sheet",
        "calculator",
        "streamer-mode",
        "merge-messages",
        "message-shot",
        "reply-swipe-both-ways",
        "forward-pro-open",
        "forward-pro-editor-max-lines",
        "folder-groups",
        "folder-groups-manage",
    )

    val active: Boolean get() = SLUGS.isNotEmpty()

    fun isNew(slug: String): Boolean = slug in SLUGS
}
