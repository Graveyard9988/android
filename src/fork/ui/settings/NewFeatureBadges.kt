package desu.inugram.ui.settings

object NewFeatureBadges {
    // entiny: settings added in the current release cycle, keep in sync with the draft changelog (see changelog skill)
    private val SLUGS = setOf(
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
        "video-messages-spoiler",
        "poll-preview",
        "save-confirmed-last-seen",
        "shadow-ban",
        "feed-mode",
    )

    val active: Boolean get() = SLUGS.isNotEmpty()

    fun isNew(slug: String): Boolean = slug in SLUGS
}
