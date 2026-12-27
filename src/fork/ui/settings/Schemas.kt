package desu.inugram.ui.settings

import desu.inugram.ui.settings.schemas.AppearanceSchemas
import desu.inugram.ui.settings.schemas.ChatSchemas
import desu.inugram.ui.settings.schemas.InterfaceSchemas
import desu.inugram.ui.settings.schemas.MediaSchemas
import desu.inugram.ui.settings.schemas.PrivacySchemas
import desu.inugram.ui.settings.schemas.SystemNetworkSchemas

object Schemas {
    // entiny: pre-schema deeplink slugs (tg://entinySettings/<slug>) that must keep resolving
    val LEGACY_ENTRY_SLUGS: Map<String, List<String>> = mapOf(
        "always-show-downloads" to listOf("hide-downloads-button"),
        "allow-screenshots" to listOf("disable-flag-secure"),
        "blocked-messages-hide-replies" to listOf("blocked-messages-replies"),
        "shadow-ban-list" to listOf("blocked-messages-extra"),
        "clown-avatar-blocked" to listOf("blocked-avatars"),
        "clown-avatar-blocked-me" to listOf("blocked-avatars"),
        "clown-avatar-emoji" to listOf("blocked-avatars"),
        "confirm-before-sending" to listOf("confirm-send-voice", "confirm-send-sticker", "confirm-send-gif"),
        "disable-call-proximity" to listOf("call-proximity"),
        "dialogs-fab-hide-on-scroll" to listOf("dialogs-fab-offset-for-bottom-bar"),
        "hide-bottom-bar-non-joined" to listOf("hide-join-bar"),
        "hide-reactions-entry" to listOf("hide-reaction-entry"),
        "mention-separator-for-bots" to listOf("mention-separator-bots"),
        "recent-chats-enabled" to listOf("recent-chats-open", "recent-chats-toggle"),
        "save-read-time" to listOf("save-last-seen"),
        "strip-tracking-params-on-paste" to listOf("strip-tracking-params-paste"),
        "hide-archive-from-chat-list" to listOf("hide-archive"),
        "unread-chats-mode" to listOf("unread-chats-first", "unread-chats-alphabetical"),
        "dialogs-title-text" to listOf("title-text"),
        "dialogs-title-text-override-archive" to listOf("title-text-override-archive"),
        "force-no-vibration" to listOf("mask-server-app-name"),
        "memory-trim" to listOf("lock-max-refresh-rate"),
        "bottom-tabs-open" to listOf("dialogs-bottom-tabs-open"),
        "snowflakes" to listOf("chat-snowflakes", "action-bar-snowflakes"),
        "unlimited-pinned-chats" to listOf("unlimited-pinned-chats-count"),
        "bottom-tabs-style" to listOf("bottom-tabs-v2", "m3-bottom-tabs", "ios-bottom-bar", "ios-bottom-navigation-bar", "bottom-tabs-hide"),
        "ios-chats-tab-returns-to-first-folder" to listOf("ios-chats-tab-first-folder"),
        "bottom-tabs-hide-compact-mode" to listOf("compact-mode", "bottom-tabs-show-titles", "show-tab-titles"),
        "bottom-tabs-search" to listOf("bottom-tabs-search-separate", "separate-search-tab", "bottom-tabs-hide-top-search"),
        "bottom-tabs-reset" to listOf("customize-bottom-tabs"),
        "fab-main-action" to listOf("dialogs-fab-main-action"),
        "fab-secondary-action" to listOf("dialogs-fab-secondary-action"),
        "unified-avatar-radius" to listOf("unified-corner-radius"),
        "optimized-attachment-menu" to listOf("lightweight-attachment-animation"),
        "center-titles" to listOf("center-title-chats", "center-title-dialogs", "center-title-pages"),
        "ios-ui" to listOf("ios-style", "ios-style-open"),
        "non-island-ui" to listOf("non-island-folders-bar", "non-island-shared-media-tabs", "non-island-global-search", "non-island-chat-elements", "hide-fade-view"),
        "profile-photo-gradient-fade" to listOf("disable-profile-avatar-blur"),
        "profile-new-design" to listOf(
            "ios-profile-avatar-backdrop", "ios-profile-palette", "ios-profile-tinted-cards", "ios-profile-round-actions",
            "ios-profile-lowercase-labels", "ios-profile-music-react", "ios-profile-avatar-pulse", "ios-profile-gift-bubbles",
        ),
        "hide-stories" to listOf("hide-story-avatars", "disable-overscroll-story", "hide-repost-to-story", "hide-profile-story-button", "hide-profile-stories-tab", "hide-profile-menu-archived-stories"),
        "hide-profile" to listOf("hide-stars-rating", "hide-verification-badge", "hide-profile-colorful-background", "hide-gifts-around-avatar", "hide-profile-icons", "hide-profile-live-actions-button"),
        "hide-gifts" to listOf("hide-profile-gifts-tab", "hide-profile-gift-button", "hide-profile-menu-send-gift", "hide-gift-button-input", "hide-gift-cards-in-chat", "hide-gift-auctions-hint", "hide-giveaways"),
        "hide-premium" to listOf("hide-premium-badge", "hide-collectible-status", "hide-attach-premium-badges", "hide-emoji-premium-upsell", "hide-caption-limit-upsell", "hide-paid-reaction-upsell"),
        "hide-hashtag-suggestions" to listOf("hide-interface"),
        "hide-channels" to listOf("hide-similar-channels-tab", "hide-channel-recommendations", "hide-channel-share-button", "hide-psa-promo-chat"),
        "allow-forward-restricted" to listOf("restricted-content", "allow-copy-restricted"),
        "customize-messages" to listOf("hide-reply-background", "disable-reply-custom-colors", "hide-reply-background-emoji"),
        "hide-proxy-sponsor-chat" to listOf("proxy-sponsor-open"),
        "streamer-mode" to listOf("hide-my-phone-number", "disable-chat-title-phone"),
    )

    val LEGACY_PAGE_SLUGS: Map<String, List<String>> = mapOf(
        "interface" to listOf("appearance", "home", "main-screen", "menus"),
        "dialogs" to listOf("recent-chats", "chat-preview-sheet"),
        "profile" to listOf("profile-accounts", "user-profile", "ios-profile", "ios-profile-open"),
        "cleanup" to listOf("annoyances"),
        "bottom-tabs" to listOf("ios-bottom-tabs-open", "material3-bottom-tabs-open"),
        "chats-messages" to listOf("chats", "behavior", "messages", "messages-open"),
        "privacy-freedom" to listOf("tos", "stalker-pack", "anti-censorship"),
        "system" to listOf("network-notifications"),
        "plugins" to listOf("slop-features"),
    )

    val INTERFACE: Schema = InterfaceSchemas.INTERFACE
    val FOLDERS: Schema = InterfaceSchemas.FOLDERS
    val DIALOGS: Schema = InterfaceSchemas.DIALOGS
    val BOTTOM_TABS: Schema = InterfaceSchemas.BOTTOM_TABS
    val SIDE_MENU: Schema = InterfaceSchemas.SIDE_MENU

    val PROFILE: Schema = AppearanceSchemas.PROFILE
    val STYLE: Schema = AppearanceSchemas.STYLE
    val CLEANUP: Schema = AppearanceSchemas.CLEANUP

    val CHATS: Schema = ChatSchemas.CHATS
    val CHAT_INPUT: Schema = ChatSchemas.CHAT_INPUT
    val CHAT_GESTURES: Schema = ChatSchemas.CHAT_GESTURES
    val CHAT_FORWARDING: Schema = ChatSchemas.CHAT_FORWARDING
    val CHAT_REACTIONS_STICKERS: Schema = ChatSchemas.CHAT_REACTIONS_STICKERS
    val CHAT_LINKS_SEARCH: Schema = ChatSchemas.CHAT_LINKS_SEARCH
    val CHAT_FILTERS: Schema = ChatSchemas.CHAT_FILTERS
    val CHAT_CONFIRMATIONS: Schema = ChatSchemas.CHAT_CONFIRMATIONS
    val FORWARD_PRO: Schema = ChatSchemas.FORWARD_PRO

    val MEDIA: Schema = MediaSchemas.MEDIA
    val MEDIA_PHOTOS_VIDEO: Schema = MediaSchemas.MEDIA_PHOTOS_VIDEO
    val MEDIA_VOICE_MUSIC: Schema = MediaSchemas.MEDIA_VOICE_MUSIC
    val MEDIA_CALLS: Schema = MediaSchemas.MEDIA_CALLS

    val PRIVACY: Schema = PrivacySchemas.PRIVACY
    val PRIVACY_SECURITY: Schema = PrivacySchemas.PRIVACY_SECURITY
    val PRIVACY_ANONYMITY: Schema = PrivacySchemas.PRIVACY_ANONYMITY
    val RESTRICTED: Schema = PrivacySchemas.RESTRICTED
    val AI_TRANSLATOR: Schema = PrivacySchemas.AI_TRANSLATOR

    val SYSTEM: Schema = SystemNetworkSchemas.SYSTEM
    val PROXY: Schema = SystemNetworkSchemas.PROXY
    val PERFORMANCE: Schema = SystemNetworkSchemas.PERFORMANCE
    val NOTIFICATIONS: Schema = SystemNetworkSchemas.NOTIFICATIONS
    val DOWNLOADS: Schema = SystemNetworkSchemas.DOWNLOADS
}
