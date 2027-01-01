package desu.inugram

import android.content.Context
import android.content.SharedPreferences
import androidx.core.content.edit
import desu.inugram.helpers.ProcessTextConfig
import desu.inugram.helpers.ReleaseDefaultsFreeze
import desu.inugram.helpers.chat.DoubleTapActionHelper
import desu.inugram.helpers.chat.PinnedReactionsHelper
import desu.inugram.helpers.dialogs.LinkedChatsHelper
import desu.inugram.helpers.font.FontConfig
import desu.inugram.helpers.menu.ChatMenuConfig
import desu.inugram.helpers.menu.DialogsMenuConfig
import desu.inugram.helpers.menu.DrawerMenuConfig
import desu.inugram.helpers.menu.MainTabsMenuConfig
import desu.inugram.helpers.menu.MessageMenuConfig
import desu.inugram.helpers.menu.ForwardProButtonsConfig
import desu.inugram.helpers.menu.ProfileInfoMenuConfig
import desu.inugram.helpers.menu.ProfileMenuConfig
import desu.inugram.helpers.pillstack.PillStackMenuConfig
// #if PLUGINS
import desu.inugram.helpers.plugins.ui.PluginActionSettingsConfig
// #endif
import desu.inugram.ui.FormattingPopupConfig

object InuConfig {
    private const val PREFS_NAME = "inugram"

    lateinit var prefs: SharedPreferences
    private val _items = mutableListOf<Item<*>>()
    val items: List<Item<*>> get() = _items
    private val _stateKeys = HashSet<String>()
    val stateKeys: Set<String> get() = _stateKeys
    private val _keyPrefixes = mutableListOf<String>()
    val keyPrefixes: List<String> get() = _keyPrefixes

    internal fun stateKey(key: String): String = key.also { _stateKeys.add(it) }
    internal fun keyedPrefix(prefix: String): String = prefix.also { _keyPrefixes.add(it) }

    init {
        // entiny: keys written directly to prefs outside Item<T> must register before ConfigSanitizer.loadAll
        stateKey("menu_visibility_catalog")
        stateKey("profile_settings_discovered")
        stateKey("poll_last_multiple")
        stateKey("poll_last_open_answers")
        stateKey("poll_last_shuffle")

        keyedPrefix("blocked_messages_extra:")
        keyedPrefix("feed_excluded_channels:")
        keyedPrefix("forum_display:")
        keyedPrefix("last_folder_")
        keyedPrefix("remove_theme:")
        keyedPrefix("remove_wallpaper:")
    }

    fun load(context: Context) {
        prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        FontConfig.register() // entiny: ensure config items register before load
        ReleaseDefaultsFreeze.applyIfNeeded(context, prefs)
        if (!prefs.contains(HIDE_DIALOGS_MENU.key) && (prefs.contains("drawer_keep_options_menu") || prefs.contains(NAVIGATION_DRAWER.key))) {
            val hidden = prefs.getBoolean(NAVIGATION_DRAWER.key, false) && !prefs.getBoolean("drawer_keep_options_menu", false)
            prefs.edit { putBoolean(HIDE_DIALOGS_MENU.key, hidden).remove("drawer_keep_options_menu") }
        }
        if (prefs.getBoolean("streamer_mode", false)) {
            prefs.edit {
                putBoolean(HIDE_MY_PHONE_NUMBER.key, true)
                putBoolean(HIDE_OTHER_PHONE_NUMBERS.key, true)
                putBoolean(HIDE_NOTIFICATION_CONTENT.key, true)
                remove("streamer_mode")
            }
        }
        ConfigSanitizer.loadAll(prefs, _items)
        migrateDialogsFab()
        migrateCenterTitleDialogs()
        desu.inugram.helpers.vibration.HapticFeedbackConstants.sync()
    }

    // entiny: flush pending async apply() writes before exitProcess(0) kills QueuedWork
    fun flush() {
        if (::prefs.isInitialized) prefs.edit(commit = true) {}
    }

    fun migrateDialogsFab() {
        if (DIALOGS_FAB_MAIN_ACTION.value != 0) return
        prefs.edit {
            DIALOGS_FAB_HIDE.unsafeSet(true, this)
            DIALOGS_FAB_MAIN_ACTION.unsafeSet(DIALOGS_FAB_MAIN_ACTION.default, this)
        }
    }

    // entiny: the chat list title used to follow the chats toggle
    private fun migrateCenterTitleDialogs() {
        if (!prefs.contains(CENTER_TITLE_DIALOGS.key)) CENTER_TITLE_DIALOGS.value = CENTER_TITLE_CHATS.value
        if (IOS_CHAT_HEADER.value && !CENTER_TITLE_CHATS.value) CENTER_TITLE_CHATS.value = true
    }

    enum class PrefType { BOOL, INT, LONG, FLOAT, STRING, STRING_SET }

    abstract class Item<T>(val key: String, val default: T, val exportable: Boolean = true) {
        @Volatile
        private var currentValue: T = default

        abstract val prefType: PrefType

        open var value: T
            get() = currentValue
            set(v) {
                currentValue = v
                saveAsync()
            }

        init {
            _items.add(this)
        }

        fun reset() {
            currentValue = default
        }

        fun load(prefs: SharedPreferences) {
            currentValue = read(prefs)
        }

        // entiny: save() uses commit=true for atomic write; unsafeSet stages writes without commit
        fun save() {
            prefs.edit(commit = true) { write() }
        }

        fun saveAsync() {
            prefs.edit(commit = false) { write() }
        }

        // entiny: unsafeSet stages value+editor for batched writes without commit
        fun unsafeSet(value: T, editor: SharedPreferences.Editor) {
            currentValue = value
            editor.write()
        }

        protected abstract fun read(prefs: SharedPreferences): T
        protected abstract fun SharedPreferences.Editor.write()
    }

    open class BoolItem(key: String, default: Boolean, exportable: Boolean = true) :
        Item<Boolean>(key, default, exportable) {
        override val prefType = PrefType.BOOL
        override fun read(prefs: SharedPreferences): Boolean = prefs.getBoolean(key, default)
        override fun SharedPreferences.Editor.write() {
            putBoolean(key, value)
        }

        fun toggle(): Boolean {
            val new = !this.value
            this.value = new
            return new
        }
    }

    open class IntItem(key: String, default: Int, exportable: Boolean = true) : Item<Int>(key, default, exportable) {
        override val prefType = PrefType.INT
        override fun read(prefs: SharedPreferences): Int = prefs.getInt(key, default)
        override fun SharedPreferences.Editor.write() {
            putInt(key, value)
        }
    }

    class ReactionsInRowItem : IntItem("reactions_in_row", 8) {
        // entiny: more columns than the screen holds shrinks emoji in the picker into dots
        fun maxFit(): Int {
            val dm = android.content.res.Resources.getSystem().displayMetrics
            val minDp = minOf(dm.widthPixels, dm.heightPixels) / dm.density
            return ((minDp - 12f) / 36f).toInt().coerceAtLeast(6)
        }

        override var value: Int
            get() = super.value.coerceIn(6, maxFit())
            set(v) {
                super.value = v
            }
    }

    class FloatItem(key: String, default: Float, exportable: Boolean = true) : Item<Float>(key, default, exportable) {
        override val prefType = PrefType.FLOAT
        override fun read(prefs: SharedPreferences): Float = prefs.getFloat(key, default)
        override fun SharedPreferences.Editor.write() {
            putFloat(key, value)
        }
    }

    class StringItem(key: String, default: String, exportable: Boolean = true, private val allowed: Set<String>? = null) :
        Item<String>(key, default, exportable) {
        override val prefType = PrefType.STRING
        override fun read(prefs: SharedPreferences): String =
            prefs.getString(key, default)?.takeIf { allowed == null || it in allowed } ?: default
        override fun SharedPreferences.Editor.write() {
            putString(key, value)
        }
    }

    open class StringSetItem(key: String, default: Set<String> = emptySet(), exportable: Boolean = true) :
        Item<Set<String>>(key, default, exportable) {
        override val prefType = PrefType.STRING_SET
        override fun read(prefs: SharedPreferences): Set<String> =
            prefs.getStringSet(key, default)?.toSet() ?: default
        override fun SharedPreferences.Editor.write() {
            putStringSet(key, value)
        }
    }

    class LongItem(key: String, default: Long, exportable: Boolean = true) : Item<Long>(key, default, exportable) {
        override val prefType = PrefType.LONG
        override fun read(prefs: SharedPreferences): Long = prefs.getLong(key, default)
        override fun SharedPreferences.Editor.write() {
            putLong(key, value)
        }
    }

    private fun flag(key: String, exportable: Boolean = true) = BoolItem(key, InuDefaults.contains(key), exportable)
    private fun intFlag(key: String, default: Int = 0, exportable: Boolean = true) = IntItem(key, default, exportable)
    private fun longFlag(key: String, default: Long = 0L, exportable: Boolean = true) = LongItem(key, default, exportable)
    private fun floatFlag(key: String, default: Float, exportable: Boolean = true) = FloatItem(key, default, exportable)
    private fun strFlag(key: String, default: String = "", exportable: Boolean = true, allowed: Set<String>? = null) =
        StringItem(key, default, exportable, allowed)
    private fun strSetFlag(key: String, default: Set<String> = emptySet(), exportable: Boolean = true) =
        StringSetItem(key, default, exportable)

    @JvmField val HIDE_STORIES = flag("hide_stories")
    @JvmField val HIDE_STORY_AVATARS = flag("hide_story_avatars")
    @JvmField val DISABLE_OVERSCROLL_STORY = flag("disable_overscroll_story")
    @JvmField val WARN_LINK_MISMATCH = flag("warn_link_mismatch")
    @JvmField val POLL_PREVIEW = flag("poll_preview")
    @JvmField val BURN_MESSAGE = flag("burn_message")
    @JvmField val KEEP_FOR_ME = flag("keep_for_me")
    @JvmField val SHOW_SECONDS = flag("show_seconds")
    val CHAT_CALENDAR = StringItem("chat_calendar", "")
    @JvmField val HIDE_REPLY_BACKGROUND = flag("hide_reply_background")
    @JvmField val DISABLE_REPLY_CUSTOM_COLORS = flag("disable_reply_custom_colors")
    @JvmField val HIDE_REPLY_BACKGROUND_EMOJI = flag("hide_reply_background_emoji")
    @JvmField val DISABLE_ROUNDING = flag("disable_rounding")
    @JvmField val MATERIAL3_SWITCHES = flag("material3_switches")
    @JvmField val MATERIAL3_SLIDERS = flag("material3_sliders")
    @JvmField val MATERIAL3_FABS = flag("material3_fabs")
    @JvmField val M3_SECTIONS_STYLE = flag("m3_sections_style")
    @JvmField val HIDE_DIVIDERS = flag("hide_dividers")
    @JvmField val M3_HEADERS_IN_CARD = flag("m3_headers_in_card")
    val ACCENT_ICONS = flag("m3_accent_icons")
    @JvmField val COMPACT_SETTINGS = flag("compact_settings")
    @JvmField val FORUM_M3_SECTIONS = flag("forum_m3_sections")
    @JvmField val DIALOGS_M3_SECTIONS = flag("dialogs_m3_sections")
    @JvmField val DIALOGS_M3_MARGIN = intFlag("dialogs_m3_margin", 1)
    @JvmField val DIALOGS_M3_SEPARATE_PINNED = flag("dialogs_m3_separate_pinned")
    @JvmField val MATERIAL3_AVATARS = flag("material3_avatars")
    @JvmField val AVATAR_CORNERS = floatFlag("avatar_corners", 28.0f)
    @JvmField val CHAT_LIST_AVATAR_PERCENT = intFlag("chat_list_avatar_percent", 100)
    @JvmField val CHAT_LIST_SENDER_AVATAR = flag("chat_list_sender_avatar")
    @JvmField val UNIFIED_AVATAR_RADIUS = flag("unified_avatar_radius")
    @JvmField val MATERIAL_PROFILE_ACTIONS = flag("material_profile_actions")
    @JvmField val M3_NAVIGATION_ANIMATION = flag("m3_navigation_animation")
    @JvmField val MD3_PLAYER = flag("md3_player")
    @JvmField val MD3_PLAYER_ONLINE_LYRICS = flag("md3_player_online_lyrics")
    @JvmField val M3_BOTTOM_TABS = flag("m3_bottom_tabs")
    @JvmField val PLUGINS_ENABLED = flag("plugins_enabled")
    @JvmField val PLUGIN_SCANNER_DISABLED = flag("plugin_scanner_disabled", exportable = false)
    @JvmField val ENGINE_TELEGRAM_MIRROR = flag("engine_telegram_mirror")
    @JvmField val PYTHON_PLUGINS = flag("python_plugins")
    @JvmField val PYTHON_PLUGIN_ORDER = strFlag("python_plugin_order", "", exportable = false)
    @JvmField val EXTERA_PLUGIN_ORIGINS = strFlag("extera_plugin_origins", "", exportable = false)

    // json: ordered [{id, file, enabled}] — install id + source file + middleware order + per-plugin
    // enabled. the install ids live here and nowhere else, so losing it wipes every plugin's storage.
    // device-local, not exported
    @JvmField val PLUGINS_STATE = strFlag("plugins_state", "", exportable = false)
    @JvmField val PLUGINS_COMPACT_LIST = flag("plugins_compact_list")

    // json: [{channel, username, title}]
    @JvmField val PLUGIN_REPOS = strFlag("plugin_repos", "")

    // 0 newest first, 1 by name, 2 by author
    @JvmField val PLUGIN_REPO_SORT = intFlag("plugin_repo_sort", 0)

    // 0 default, 1 installed first, 2 by name, 3 by author
    @JvmField val MARKET_SORT = intFlag("market_sort", 0)

    // the "only install plugins you trust" warning was read and accepted: consent, not a
    // preference, so it is never carried over by an import
    @JvmField val PLUGINS_TRUSTED = flag("plugins_trusted", exportable = false)

    // the dev server warning was read and accepted, and the receiver is up: consent again, and one
    // that grants anything with adb access an unreviewed install, so it is never carried over
    @JvmField val PLUGINS_DEV_MODE = flag("plugins_dev_mode", exportable = false)

    // snapshot of theme state before Monet was enabled, "day|night|autoNightType"; empty = none
    @JvmField val MONET_PREV = strFlag("monet_prev", "", exportable = false)
    @JvmField val MONET_STYLE = intFlag("monet_style", 0)

    class PredictiveBackModeItem : IntItem("predictive_back_mode", MATERIAL3) {
        companion object {
            const val OFF = 0
            const val STOCK = 1
            const val MATERIAL3 = 2
        }
    }

    @JvmField val PREDICTIVE_BACK_MODE = PredictiveBackModeItem()

    class TabletModeItem : IntItem("tablet_mode", AUTO, exportable = false) {
        companion object {
            const val AUTO = 0
            const val ON = 1
            const val OFF = 2
        }
    }

    @JvmField val TABLET_MODE = TabletModeItem()

    class ClockFormatItem : IntItem("clock_format", SYSTEM) {
        companion object {
            const val SYSTEM = 0
            const val TWELVE_HOUR = 1
            const val TWENTY_FOUR_HOUR = 2
        }
    }

    @JvmField val CLOCK_FORMAT = ClockFormatItem()
    @JvmField val SHOW_SPOILERS_DIRECTLY = flag("show_spoilers_directly")
    @JvmField val ULTRA_LITE = flag("ultra_lite", exportable = false)
    @JvmField val ULTRA_LITE_BUTTON = flag("ultra_lite_button")
    @JvmField val HDR_IMAGES = flag("hdr_images", exportable = false)
    @JvmField val TRANSFER_PROGRESS_TEXT = flag("transfer_progress_text")

    class TextSpoilerModeItem : IntItem("text_spoiler_mode", SIMPLE) {
        companion object {
            const val DEFAULT = 0
            const val SIMPLE = 1
            const val EPSTEIN = 2
        }
    }

    @JvmField val TEXT_SPOILER_MODE = TextSpoilerModeItem()
    @JvmField val SPOILER_EXTEND_TO_LINE_END = flag("spoiler_extend_to_line_end")
    @JvmField val LINK_PREVIEW_SPOILER = flag("link_preview_spoiler")
    @JvmField val DISABLE_LINK_PREVIEWS = flag("disable_link_previews")

    class MediaSpoilerModeItem : IntItem("media_spoiler_mode", PILL) {
        companion object {
            const val TELEGRAM = 0
            const val PILL = 1
            const val CIRCLE = 2
        }
    }

    @JvmField val MEDIA_SPOILER_MODE = MediaSpoilerModeItem()

    class BlockedMessagesModeItem : IntItem("blocked_messages_mode", OFF) {
        companion object {
            const val OFF = 0
            const val SPOILER = 1
            const val HIDE = 2
        }
    }

    @JvmField val BLOCKED_MESSAGES_MODE = BlockedMessagesModeItem()
    @JvmField val BLOCKED_MESSAGES_HIDE_REPLIES = flag("blocked_messages_hide_replies")
    @JvmField val SHADOW_BAN = flag("shadow_ban")

    class AttachCameraModeItem : IntItem("attach_camera_mode", INSTANT) {
        companion object {
            const val INSTANT = 0
            const val STATIC = 1
            const val FAB = 2
            const val TAB = 3
        }
    }

    @JvmField val ATTACH_CAMERA_MODE = AttachCameraModeItem()
    @JvmField val GIF_SEEKBAR = flag("gif_seekbar")
    @JvmField val ALTERNATIVE_GIF_BEHAVIOR = flag("alternative_gif_behavior")
    @JvmField val BEST_STORY_PLAYBACK = flag("best_story_playback")
    @JvmField val PLAY_ORIGINAL_VIDEO = flag("play_original_video")
    @JvmField val PLAY_VIDEO_FILES = flag("play_video_files")
    @JvmField val PLAY_ORIGINAL_VIDEO_INLINE = flag("play_original_video_inline")
    @JvmField val SLEEP_TIMER_END_OF_TRACK = flag("sleep_timer_end_of_track")
    @JvmField val SHORTER_SWIPE_GESTURES = flag("shorter_swipe_gestures")
    @JvmField val REPLY_SWIPE_BOTH_WAYS = flag("reply_swipe_both_ways")
    @JvmField val DISABLE_VIDEO_MESSAGE_AUTOPLAY = flag("disable_video_message_autoplay")
    @JvmField val SEND_MP4_DOCUMENT_AS_VIDEO = flag("send_mp4_document_as_video")
    @JvmField val SMART_LONG_CAPTIONS = flag("smart_long_captions")
    @JvmField val BYPASS_GIF_RESTRICTIONS = flag("bypass_gif_restrictions")
    @JvmField val KEEP_CHATS_IN_STACK = flag("keep_chats_in_stack")
    @JvmField val SORT_ALBUMS_BY_SIZE = flag("sort_albums_by_size")
    @JvmField val ATTACH_CAMERA_SQUARE = flag("attach_camera_square")
    @JvmField val ATTACH_CAMERA_MIRROR_FRONT = flag("attach_camera_mirror_front")
    @JvmField val ATTACH_SAVED_MESSAGES = flag("attach_saved_messages")
    @JvmField val VIEWER_FORCE_ROTATION = flag("viewer_force_rotation")
    @JvmField val ATTACH_CAMERA_RESOLUTION = intFlag("attach_camera_resolution", 0)
    @JvmField val ATTACH_HIDDEN = strSetFlag("attach_hidden", emptySet())
    @JvmField val DOWNLOAD_DIRECTORY = strFlag("download_directory", "entinyGram", allowed = setOf("entinyGram", "Telegram"))
    @JvmField val SAVE_FILENAME_DATE = flag("save_filename_date")
    @JvmField val SHOW_ALL_RECENT_STICKERS = flag("show_all_recent_stickers")
    @JvmField val UNLIMITED_FAVORITE_STICKERS = flag("unlimited_favorite_stickers")
    @JvmField val UNLIMITED_PINNED_CHATS = flag("unlimited_pinned_chats")
    @JvmField val UNLIMITED_FOLDER_CHATS = flag("unlimited_folder_chats")
    @JvmField val ADD_TO_FOLDER_IN_FOLDER = flag("add_to_folder_in_folder")
    @JvmField val ADD_TO_FOLDER_IN_CHAT = flag("add_to_folder_in_chat")
    @JvmField val SYSTEM_FOLDERS_STATE = strFlag("system_folders_state", "")
    @JvmField val LOCAL_FOLDERS = flag("local_folders")
    @JvmField val HIDE_TRENDING_STICKERS = flag("hide_trending_stickers")
    @JvmField val NAVIGATION_DRAWER = flag("navigation_drawer")
    @JvmField val DRAWER_BACK_GESTURE = flag("drawer_back_gesture")
    @JvmField val HIDE_DIALOGS_MENU = flag("hide_dialogs_menu")
    @JvmField val DRAWER_BOTTOM_ACCOUNTS = flag("drawer_bottom_accounts")
    @JvmField val DRAWER_FLOATING = flag("drawer_floating")
    @JvmField val DRAWER_ITEMS_AT_BOTTOM = flag("drawer_items_at_bottom")
    @JvmField val SHOW_DRAWER_ACCOUNTS = flag("show_drawer_accounts")
    @JvmField val DRAWER_SHOW_BADGE = flag("drawer_show_badge")
    @JvmField val DRAWER_MENU_ITEMS = DrawerMenuConfig("drawer_menu_items")
    @JvmField val BOTTOM_TABS_HIDE = flag("bottom_tabs_hide")
    @JvmField val BOTTOM_TABS_COMPACT_MODE = flag("bottom_tabs_hide_compact_mode")
    @JvmField val BOTTOM_TABS_V2 = flag("bottom_tabs_v2")
    @JvmField val BOTTOM_TABS_LIFT = intFlag("bottom_tabs_lift", 0)
    val START_TAB = intFlag("start_tab", 0)
    @JvmField val BOTTOM_TABS_ORDER = MainTabsMenuConfig("bottom_tabs_order")
    @JvmField val BOTTOM_TABS_HIDE_TOP_SEARCH = flag("bottom_tabs_hide_top_search")
    @JvmField val BOTTOM_TABS_SEARCH_SEPARATE = flag("bottom_tabs_search_separate")
    @JvmField val BOTTOM_TABS_HIDE_ON_SCROLL = flag("bottom_tabs_hide_on_scroll")
    @JvmField val BOTTOM_TABS_DISABLE_PROFILE_SWIPE = flag("bottom_tabs_disable_profile_swipe")
    @JvmField val BOTTOM_TABS_HIDE_BADGES = flag("bottom_tabs_hide_badges")
    @JvmField val BOTTOM_TABS_HIDE_PROFILE_AVATAR = flag("bottom_tabs_hide_profile_avatar")
    @JvmField val BOTTOM_TABS_HIDE_FADE = flag("bottom_tabs_hide_fade")
    @JvmField val BOTTOM_TABS_WIDTH = intFlag("bottom_tabs_width", 0)
    @JvmField val DIALOGS_FAB_HIDE = flag("dialogs_fab_hide")
    @JvmField val DIALOGS_FAB_MAIN_ACTION = intFlag("dialogs_fab_main_action", 1)
    @JvmField val DIALOGS_FAB_SECONDARY_ACTION = intFlag("dialogs_fab_secondary_action", 2)
    @JvmField val DIALOGS_FAB_HIDE_ON_SCROLL = flag("dialogs_fab_hide_on_scroll")
    @JvmField val HIDE_DIALOG_PREVIEW = flag("hide_dialog_preview")
    @JvmField val DIALOGS_FAB_LEFT_SIDE = flag("dialogs_fab_left_side")
    @JvmField val HIDE_KEYBOARD_ON_SCROLL = flag("hide_keyboard_on_scroll")
    @JvmField val KEEP_KEYBOARD_WHILE_TYPING = flag("keep_keyboard_while_typing")
    @JvmField val DISABLE_PULL_TO_NEXT = flag("disable_pull_to_next")
    @JvmField val DISABLE_SENSITIVE = flag("disable_sensitive")
    @JvmField val DISABLE_CHAT_BACKGROUNDS = flag("disable_chat_backgrounds")
    @JvmField val DISABLE_CHAT_THEMES = flag("disable_chat_themes")
    @JvmField val DISABLE_BG_PARALLAX = flag("disable_bg_parallax")
    @JvmField val DISABLE_SWIPE_TO_UNARCHIVE = flag("disable_swipe_to_unarchive")
    @JvmField val DISABLE_SWIPE_TO_HIDE_GENERAL_TOPIC = flag("disable_swipe_to_hide_general_topic")
    @JvmField val DISABLE_CONTACTS_PERMISSION_NAG = flag("disable_contacts_permission_nag")
    @JvmField val DISABLE_LOCKSCREEN_PERMISSION_NAG = flag("disable_lockscreen_permission_nag")

    class PullDownActionItem : IntItem("pull_down_action", REVEAL_ARCHIVE) {
        companion object {
            const val DISABLED = 0
            const val REVEAL_ARCHIVE = 1
            const val OPEN_ARCHIVE = 2
            const val SAVED_MESSAGES = 3
            const val SEARCH = 4
        }
    }

    @JvmField val PULL_DOWN_ACTION = PullDownActionItem()
    @JvmField val APP_NAME_TELEGRAM = flag("app_name_telegram")
    @JvmField val MARKDOWN_LINKS = flag("markdown_links")
    @JvmField val CHAT_ALWAYS_SHOW_DOWN = flag("chat_always_show_down")
    @JvmField val CHAT_KEEP_POSITION_ON_REPLY = flag("chat_keep_position_on_reply")
    @JvmField val CHAT_TWO_FINGER_SELECT = flag("chat_two_finger_select")
    @JvmField val CHAT_REMEMBER_ALL_REPLIES = flag("chat_remember_all_replies")
    @JvmField val FORWARD_COMMENT_AFTER = flag("forward_comment_after")
    @JvmField val CHANNEL_BOTTOM_DISCUSS = flag("channel_bottom_discuss")
    val FORWARD_PRO_ENABLED = flag("forward_pro_enabled")
    val FORWARD_PRO_MENU = flag("forward_pro_menu")
    val FORWARD_PRO_SELECTION_BOTTOM = flag("forward_pro_selection_bottom")
    val FORWARD_PRO_SELECTION_TOP = flag("forward_pro_selection_top")
    val FORWARD_PRO_PROFILE = flag("forward_pro_profile")
    val FORWARD_PRO_SEARCH = flag("forward_pro_search")
    val FORWARD_PRO_DESTINATIONS = flag("forward_pro_destinations")
    val FORWARD_PRO_EDIT = flag("forward_pro_edit")
    val FORWARD_PRO_EDITOR_MAX_LINES = intFlag("forward_pro_editor_max_lines", 10)
    val FORWARD_PRO_SILENT = flag("forward_pro_silent")
    val FORWARD_PRO_COMMENT_ORDER = flag("forward_pro_comment_order_control")
    val FORWARD_PRO_COMMENT_FORMAT = flag("forward_pro_comment_format_control")
    val FORWARD_PRO_REPLACE = flag("forward_pro_replace")
    val FORWARD_PRO_NO_PREVIEW = flag("forward_pro_no_preview")
    val FORWARD_PRO_ALBUM = flag("forward_pro_album")
    val FORWARD_PRO_LINKS = flag("forward_pro_links")
    val FORWARD_PRO_CAPTION = flag("forward_pro_caption")
    val FORWARD_PRO_SENDER = flag("forward_pro_sender")
    val FORWARD_PRO_HAPTICS = flag("forward_pro_haptics")
    val FORWARD_PRO_NOTICE = flag("forward_pro_notice")
    val FORWARD_PRO_BUTTONS = ForwardProButtonsConfig("forward_pro_buttons")
    @JvmField val INSTANT_MARK_REACTIONS_READ = flag("instant_mark_reactions_read")
    @JvmField val DISABLE_BOT_DRAFT_TOP = flag("disable_bot_draft_top")
    @JvmField val MENTION_SEPARATOR = strFlag("mention_separator", "")
    @JvmField val MENTION_SEPARATOR_FOR_BOTS = flag("mention_separator_for_bots")
    @JvmField val HIDE_BOTTOM_BAR_JOINED = flag("hide_bottom_bar_joined")
    @JvmField val CLASSIC_CHANNEL_BUTTON = flag("classic_channel_button")
    @JvmField val HIDE_BOTTOM_BAR_NON_JOINED = flag("hide_bottom_bar_non_joined")
    @JvmField val HIDE_BOTTOM_BAR_NON_JOINED_GROUPS = flag("hide_bottom_bar_non_joined_groups")
    @JvmField val HIDE_BOTTOM_BAR_REPLIES = flag("hide_bottom_bar_replies")
    @JvmField val HIDE_BOTTOM_BAR_PINNED = flag("hide_bottom_bar_pinned")
    @JvmField val HIDE_BOT_SLASH_GROUPS = flag("hide_bot_slash_groups")
    @JvmField val CONFIRM_BOT_COMMANDS = flag("confirm_bot_commands")
    @JvmField val MEMBER_MESSAGES_MENU = flag("member_messages_menu")
    @JvmField val HIDE_BOT_SLASH_BOTS = flag("hide_bot_slash_bots")
    @JvmField val HIDE_BOT_WEBVIEW_INPUT = flag("hide_bot_webview_input")
    @JvmField val MULTI_ACCOUNT_SEND_AS = flag("multi_account_send_as")
    @JvmField val RESTORE_SENDER = flag("restore_sender")
    @JvmField val HIDE_SEND_AS_PICKER = flag("hide_send_as_picker")
    @JvmField val SEND_TO_DISCUSS_WITHOUT_JOIN = flag("send_to_discuss_without_join")
    val TYPING_SPOOF_CHATS = strSetFlag("typing_spoof_chats", exportable = false)
    @JvmField val CHAT_SNOWFLAKES = flag("chat_snowflakes")
    @JvmField val ACTION_BAR_SNOWFLAKES = flag("action_bar_snowflakes")
    @JvmField val LOGS_REDACT = flag("logs_redact")
    @JvmField val CONFIRM_SEND_VOICE = flag("confirm_send_voice")
    @JvmField val STREAM_VOICE_MESSAGES = flag("stream_voice_messages")
    @JvmField val VOICE_ENHANCE = flag("voice_enhance")
    @JvmField val CONFIRM_SEND_STICKER = flag("confirm_send_sticker")
    @JvmField val CONFIRM_SEND_GIF = flag("confirm_send_gif")
    @JvmField val HIDE_BOT_WEBVIEW_DIALOGS = flag("hide_bot_webview_dialogs")
    @JvmField val HIDE_AI_EDITOR = flag("hide_ai_editor")
    @JvmField val AI_CHAT_ACTIVE_PROVIDER = intFlag("ai_chat_active_provider", TRANSCRIBE_PROVIDER_GEMINI, exportable = false)
    @JvmField val AI_PROVIDERS = strFlag("ai_providers", "", exportable = false)
    @JvmField val AI_CHAT_PROVIDER_ID = strFlag("ai_chat_provider_id", "", exportable = false)
    @JvmField val AI_VOICE_PROVIDER_ID = strFlag("ai_voice_provider_id", "", exportable = false)
    @JvmField val AI_VOICE_MODEL = strFlag("ai_voice_model", "", exportable = false)
    @JvmField val AI_EDITOR_PROVIDER_ID = strFlag("ai_editor_provider_id", "", exportable = false)
    @JvmField val AI_EDITOR_MODEL = strFlag("ai_editor_model", "", exportable = false)
    @JvmField val AI_SUMMARY_PROVIDER_ID = strFlag("ai_summary_provider_id", "", exportable = false)
    @JvmField val AI_SUMMARY_MODEL = strFlag("ai_summary_model", "", exportable = false)
    @JvmField val AI_SUMMARY_TEMPERATURE = floatFlag("ai_summary_temperature", -1f)
    @JvmField val AI_PROVIDER_GROQ_KEY = strFlag("ai_provider_groq_key", "", exportable = false)
    @JvmField val AI_PROVIDER_GEMINI_KEY = strFlag("ai_provider_gemini_key", "", exportable = false)
    @JvmField val AI_PROVIDER_OPENAI_KEY = strFlag("ai_provider_openai_key", "", exportable = false)
    @JvmField val AI_CHAT_GROQ_MODEL = strFlag("ai_chat_groq_model", "", exportable = false)
    @JvmField val AI_CHAT_GEMINI_MODEL = strFlag("ai_chat_gemini_model", "", exportable = false)
    @JvmField val AI_CHAT_OPENAI_MODEL = strFlag("ai_chat_openai_model", "", exportable = false)
    @JvmField val AI_CHAT_OPENROUTER_KEY = strFlag("ai_chat_openrouter_key", "", exportable = false)
    @JvmField val AI_CHAT_OPENROUTER_MODEL = strFlag("ai_chat_openrouter_model", "", exportable = false)
    @JvmField val AI_CHAT_CUSTOM_URL = strFlag("ai_chat_custom_url", "", exportable = false)
    @JvmField val AI_CHAT_CUSTOM_KEY = strFlag("ai_chat_custom_key", "", exportable = false)
    @JvmField val AI_CHAT_CUSTOM_MODEL = strFlag("ai_chat_custom_model", "", exportable = false)
    @JvmField val AI_CHAT_CUSTOM_NAME = strFlag("ai_chat_custom_name", "", exportable = false)
    @JvmField val AI_SUMMARY_ENABLED = flag("ai_summary_enabled")
    @JvmField val AI_REASONING_ENABLED = flag("ai_reasoning_enabled")
    @JvmField val AI_REASONING_EFFORT = strFlag("ai_reasoning_effort", "medium")
    @JvmField val AI_ROLES = desu.inugram.helpers.ai.AiRolesConfig("ai_roles")
    @JvmField val AI_ACTIVE_ROLE = strFlag("ai_active_role", "", exportable = false)
    @JvmField val AI_ROLES_SEEDED = flag("ai_roles_seeded", exportable = false)
    @JvmField val AI_ONLY_ANSWER = flag("ai_only_answer")
    @JvmField val AI_ALLOW_INSECURE = flag("ai_allow_insecure")
    @JvmField val AI_INSERT_QUOTE = flag("ai_insert_quote")
    @JvmField val AI_TEMPERATURE = floatFlag("ai_temperature", 1.0f)

    const val TRANSCRIBE_PROVIDER_GROQ = 0
    const val TRANSCRIBE_PROVIDER_GEMINI = 1
    const val TRANSCRIBE_PROVIDER_OPENAI = 2
    const val TRANSCRIBE_PROVIDER_CF = 3
    const val TRANSCRIBE_PROVIDER_CUSTOM = 4
    const val AI_PROVIDER_OPENROUTER = 5

    @JvmField val AI_TRANSCRIBE_ENABLED = flag("ai_transcribe_enabled")
    @JvmField val AI_TRANSCRIBE_PROVIDER = intFlag("ai_transcribe_provider", TRANSCRIBE_PROVIDER_GROQ, exportable = false)
    @JvmField val AI_TRANSCRIBE_GROQ_MODEL = strFlag("ai_transcribe_groq_model", "", exportable = false)
    @JvmField val AI_TRANSCRIBE_GEMINI_MODEL = strFlag("ai_transcribe_gemini_model", "", exportable = false)
    @JvmField val AI_TRANSCRIBE_OPENAI_MODEL = strFlag("ai_transcribe_openai_model", "", exportable = false)
    @JvmField val AI_TRANSCRIBE_CF_ACCOUNT_ID = strFlag("ai_transcribe_cf_account_id", "", exportable = false)
    @JvmField val AI_TRANSCRIBE_CF_API_TOKEN = strFlag("ai_transcribe_cf_api_token", "", exportable = false)
    @JvmField val AI_TRANSCRIBE_CF_MODEL = strFlag("ai_transcribe_cf_model", "", exportable = false)
    @JvmField val AI_TRANSCRIBE_CUSTOM_URL = strFlag("ai_transcribe_custom_url", "", exportable = false)
    @JvmField val AI_TRANSCRIBE_CUSTOM_KEY = strFlag("ai_transcribe_custom_key", "", exportable = false)
    @JvmField val AI_TRANSCRIBE_CUSTOM_MODEL = strFlag("ai_transcribe_custom_model", "", exportable = false)
    @JvmField val AI_TRANSCRIBE_CUSTOM_NAME = strFlag("ai_transcribe_custom_name", "", exportable = false)
    @JvmField val AI_TRANSCRIBE_PROMPT = strFlag("ai_transcribe_prompt", "")
    @JvmField val AI_TRANSCRIBE_LANGUAGE = strFlag("ai_transcribe_language", "")
    @JvmField val HIDE_RICH_EDITOR_BUTTON = flag("hide_rich_editor_button")
    @JvmField val HIDE_MESSAGE_SUMMARY = flag("hide_message_summary")
    @JvmField val HIDE_IV_SUMMARY = flag("hide_iv_summary")
    @JvmField val HIDE_REPOST_TO_STORY = flag("hide_repost_to_story")
    @JvmField val HIDE_PAID_REACTION_UPSELL = flag("hide_paid_reaction_upsell")
    @JvmField val HIDE_CAPTION_LIMIT_UPSELL = flag("hide_caption_limit_upsell")
    @JvmField val HIDE_ATTACH_PREMIUM_BADGES = flag("hide_attach_premium_badges")
    @JvmField val HIDE_EMOJI_PREMIUM_UPSELL = flag("hide_emoji_premium_upsell")
    @JvmField val HIDE_HASHTAG_SUGGESTIONS = flag("hide_hashtag_suggestions")
    @JvmField val HIDE_GIFT_BUTTON_INPUT = flag("hide_gift_button_input")
    @JvmField val HIDE_GIFT_CARDS_IN_CHAT = flag("hide_gift_cards_in_chat")
    @JvmField val HIDE_GIVEAWAYS = flag("hide_giveaways")
    @JvmField val HIDE_CHANNEL_RECOMMENDATIONS = flag("hide_channel_recommendations")
    @JvmField val DISABLE_CALL_RATING = flag("disable_call_rating")
    @JvmField val CALL_INSIGHTS = flag("call_insights")
    @JvmField val HIDE_GROUP_STICKER_PACK = flag("hide_group_sticker_pack")
    @JvmField val DISABLE_PROFILE_SCROLL_SNAP = flag("disable_profile_scroll_snap")
    @JvmField val REDUCE_PROFILE_MOTION = flag("reduce_profile_motion")
    @JvmField val PROFILE_PREFER_MEDIA_TAB = flag("profile_prefer_media_tab")
    @JvmField val SHOW_PROFILE_GIFT_BUTTON = flag("show_profile_gift_button")
    @JvmField val HIDE_PROFILE_BALANCE = flag("hide_profile_balance")
    @JvmField val DISABLE_MOTION_PHOTOS = flag("disable_motion_photos")
    @JvmField val DISABLE_VOLUME_PLAY_VIDEO = flag("disable_volume_play_video")
    @JvmField val DISABLE_QUICK_SHARE = flag("disable_quick_share")
    @JvmField val MEMORY_TRIM = flag("memory_trim")
    @JvmField val USE_SYSTEM_EMOJI = flag("use_system_emoji")
    @JvmField val QUIET_VOICE_WHEN_LOCKED = flag("quiet_voice_when_locked")
    @JvmField val OPTIMIZED_ATTACHMENT_MENU = flag("optimized_attachment_menu")
    @JvmField val HIDE_CHANNEL_SHARE_BUTTON = flag("hide_channel_share_button")
    @JvmField val SIDE_BUTTON_ACTION = intFlag("side_button_action", 0)
    @JvmField val HIDE_PROFILE_STORY_BUTTON = flag("hide_profile_story_button")
    @JvmField val HIDE_PROFILE_GIFT_BUTTON = flag("hide_profile_gift_button")
    @JvmField val HIDE_PROFILE_LIVE_ACTIONS_BUTTON = flag("hide_profile_live_actions_button")
    @JvmField val HIDE_PREMIUM_BADGE = flag("hide_premium_badge")
    @JvmField val HIDE_COLLECTIBLE_STATUS = flag("hide_collectible_status")
    @JvmField val HIDE_STARS_RATING = flag("hide_stars_rating")
    @JvmField val HIDE_VERIFICATION_BADGE = flag("hide_verification_badge")
    @JvmField val HIDE_PROFILE_COLORFUL_BACKGROUND = flag("hide_profile_colorful_background")
    @JvmField val HIDE_GIFTS_AROUND_AVATAR = flag("hide_gifts_around_avatar")
    @JvmField val HIDE_PROFILE_GIFTS_TAB = flag("hide_profile_gifts_tab")
    @JvmField val HIDE_PROFILE_STORIES_TAB = flag("hide_profile_stories_tab")
    @JvmField val HIDE_SIMILAR_CHANNELS_TAB = flag("hide_similar_channels_tab")
    @JvmField val HIDE_PROFILE_ICONS = flag("hide_profile_icons")
    @JvmField val DISABLE_PROFILE_MUSIC_AUTOPLAY = flag("disable_profile_music_autoplay")
    @JvmField val DISABLE_NEXT_AUDIO_PRELOAD = flag("disable_next_audio_preload")
    @JvmField val DISABLE_NEXT_MUSIC_AUTOPLAY = flag("disable_next_music_autoplay")
    @JvmField val DISABLE_NEXT_VOICE_AUTOPLAY = flag("disable_next_voice_autoplay")
    @JvmField val REMEMBER_SHORT_POSITION = flag("remember_short_position")
    @JvmField val DISABLE_ANIMATED_AVATARS = flag("disable_animated_avatars")
    @JvmField val HIDE_REACTIONS_ENTRY = flag("hide_reactions_entry")
    @JvmField val HIDE_SUGGESTION_BIRTHDAY_SETUP = flag("hide_suggestion_birthday_setup")
    @JvmField val HIDE_SUGGESTION_BIRTHDAY_CONTACTS = flag("hide_suggestion_birthday_contacts")
    @JvmField val HIDE_SUGGESTION_PASSWORD = flag("hide_suggestion_password")
    @JvmField val HIDE_SUGGESTION_PHONE = flag("hide_suggestion_phone")
    @JvmField val HIDE_SUGGESTION_PREMIUM = flag("hide_suggestion_premium")
    @JvmField val HIDE_SUGGESTION_CUSTOM = flag("hide_suggestion_custom")
    @JvmField val HIDE_PROXY_SPONSOR_CHAT = flag("hide_proxy_sponsor_chat")
    @JvmField val HIDE_BUSINESS_BOT_BANNER = flag("hide_business_bot_banner")
    @JvmField val HIDE_PSA_PROMO_CHAT = flag("hide_psa_promo_chat")
    @JvmField val HIDE_GIFT_AUCTIONS_HINT = flag("hide_gift_auctions_hint")
    @JvmField val HIDE_CACHE_HINT = flag("hide_cache_hint")
    @JvmField val DELETE_FOR_BOTH_MESSAGES = flag("delete_for_both_messages")
    @JvmField val DELETE_FOR_BOTH_DMS = flag("delete_for_both_dms")
    @JvmField val DELETE_FOR_BOTH_GROUPS = flag("delete_for_both_groups")
    @JvmField val DOUBLE_TAP_ACTION_INCOMING = intFlag("double_tap_action_incoming", 1)
    @JvmField val DOUBLE_TAP_ACTION_OUTGOING = intFlag("double_tap_action_outgoing", 1)
    @JvmField val DOUBLE_TAP_ACTION_CHANNEL = intFlag("double_tap_action_channel", DoubleTapActionHelper.INHERIT_INCOMING)
    @JvmField val DOUBLE_TAP_DELAY = intFlag("double_tap_delay", 220)
    @JvmField val STICKER_SIZE = floatFlag("sticker_size", 14.0f)
    @JvmField val STICKER_SHAPE = intFlag("sticker_shape", 0)
    @JvmField val SMALL_GIFS = flag("small_gifs")

    class FoldersDisplayModeItem : IntItem("folders_display_mode", TITLES) {
        companion object {
            const val TITLES = 1
            const val TITLES_AND_ICONS = 2
            const val ICONS_ONLY = 3
        }
    }

    @JvmField val FOLDERS_DISPLAY_MODE = FoldersDisplayModeItem()

    class FoldersUnreadCounterModeItem : IntItem("folders_unread_counter_mode", REGULAR) {
        companion object {
            const val HIDE = 0
            const val REGULAR = 1
            const val EXCLUDE_MUTED = 2
            const val EXCLUDE_MUTED_NON_DMS = 3
        }
    }

    @JvmField val FOLDERS_UNREAD_COUNTER_MODE = FoldersUnreadCounterModeItem()
    @JvmField val HIDE_ALL_CHATS_TAB = flag("hide_all_chats_tab")
    @JvmField val REMEMBER_SELECTED_FOLDER = flag("remember_selected_folder")
    @JvmField val FOLDERS_INFINITE_SWIPE = flag("folders_infinite_swipe")
    @JvmField val FOLDER_GROUPS = flag("folder_groups")
    @JvmField val TAB_INDICATOR_STROKE = flag("tab_indicator_stroke")
    @JvmField val HIDE_ARCHIVE_FROM_CHAT_LIST = flag("hide_archive_from_chat_list")
    class UnreadChatsModeItem : IntItem("unread_chats_mode", OFF) {
        companion object {
            const val OFF = 0
            const val FIRST = 1
            const val ALPHABETICAL = 2
        }

        override var value: Int
            get() = super.value.let { if (it in OFF..ALPHABETICAL) it else OFF }
            set(v) {
                super.value = if (v in OFF..ALPHABETICAL) v else OFF
            }
    }

    @JvmField val UNREAD_CHATS_MODE = UnreadChatsModeItem()
    @JvmField val UNREAD_CHATS_FIRST_PINNED = flag("unread_chats_first_pinned")
    @JvmField val SHOW_ONLINE_INDICATOR = flag("show_online_indicator")
    @JvmField val FOLDER_TABS_AT_BOTTOM = flag("folder_tabs_at_bottom")
    @JvmField val SUGGEST_FOLDER_AFTER_JOIN = flag("suggest_folder_after_join")

    class CommunityDisplayModeItem : IntItem("community_display_mode", REGULAR) {
        companion object {
            const val REGULAR = 1
            const val LONG_TAP = 2
            const val INVISIBLE = 3
        }
    }

    @JvmField val COMMUNITY_DISPLAY_MODE = CommunityDisplayModeItem()

    class DialogsTitleTextItem : IntItem("dialogs_title_text", ENTINYGRAM) {
        companion object {
            const val ENTINYGRAM = 1
            const val USERNAME = 2
            const val FIRST_NAME = 3
            const val CHATS = 4
            const val FOLDER = 5
            const val CUSTOM = 6
        }
    }

    @JvmField val DIALOGS_TITLE_TEXT = DialogsTitleTextItem()
    @JvmField val DIALOGS_TITLE_TEXT_CUSTOM_TEXT = strFlag("dialogs_title_text_custom_text", "")
    @JvmField val DIALOGS_TITLE_TEXT_OVERRIDE_ARCHIVE = flag("dialogs_title_text_override_archive")

    class StickerTimeModeItem : IntItem("sticker_time_mode", SHOW) {
        companion object {
            const val SHOW = 1;
            const val HIDE_TIME = 2;
            const val HIDE_INCOMING = 3;
            const val HIDE_FULL = 4;
        }

        fun isHideTime(): Boolean = value == HIDE_TIME
        fun isHideIncoming(): Boolean = value == HIDE_INCOMING
        fun isHideFull(): Boolean = value == HIDE_FULL
    }

    @JvmField val STICKER_TIME_MODE = StickerTimeModeItem()
    @JvmField val CALL_CONFIRMATION = flag("call_confirmation")
    @JvmField val ASK_VOICE_CHAT_IDENTITY = flag("ask_voice_chat_identity")
    @JvmField val HD_BLUETOOTH_CALL_AUDIO = flag("hd_bluetooth_call_audio")
    @JvmField val CALL_ROTATION = flag("call_rotation")
    @JvmField val DISABLE_CALL_PROXIMITY = flag("disable_call_proximity")
    @JvmField val DISABLE_CALL_DEBUG_UPLOAD = flag("disable_call_debug_upload")
    @JvmField val FORCE_RELAY_CALLS = flag("force_relay_calls")
    @JvmField val PRESENCE_LOGGER_NOTIFY = flag("presence_logger_notify")

    class PresenceLogsTtlItem : IntItem("presence_logs_ttl", NEVER) {
        companion object {
            const val NEVER = 0
            const val ONE_DAY = 1
            const val ONE_WEEK = 7
            const val ONE_MONTH = 30
        }
    }

    @JvmField val PRESENCE_LOGS_TTL = PresenceLogsTtlItem()
    @JvmField val CONFIRM_INTERNAL_LINKS = flag("confirm_internal_links")
    @JvmField val SKIP_LINK_CONFIRM = flag("skip_link_confirm")
    @JvmField val AUTO_INSTANT_VIEW = flag("auto_instant_view")
    @JvmField val DISABLE_BROWSER_SWIPE_COLLAPSE = flag("disable_browser_swipe_collapse")
    @JvmField val CONFIRM_REACTION_NON_MEMBER = flag("confirm_reaction_non_member")
    @JvmField val HIDE_REACTIONS_DISPLAY = flag("hide_reactions_display")
    @JvmField val HIDE_REACTIONS_SET = flag("hide_reactions_set")
    @JvmField val HIDE_REACTIONS_BADGES = flag("hide_reactions_badges")
    @JvmField val HIDE_CALL_ACTION_BUTTON = flag("hide_call_action_button")

    class ProfileIdModeItem : IntItem("profile_id_mode", BOT_API_ID) {
        companion object {
            const val OFF = 0
            const val BOT_API_ID = 2
        }
    }

    @JvmField val PROFILE_ID_MODE = ProfileIdModeItem()
    @JvmField val SHOW_PROFILE_REG_DATE = flag("show_profile_reg_date")
    @JvmField val PHONE_COUNTRY = flag("phone_country")
    @JvmField val PROFILE_RESTRICTIONS = flag("profile_restrictions")

    // entiny: brings back the accounts list on the settings screen that customizable-settings-rows hid
    @JvmField val SETTINGS_SHOW_ACCOUNTS = flag("settings_show_accounts")
    @JvmField val DISABLE_CHAT_BUBBLES = flag("disable_chat_bubbles")
    @JvmField val WEB_PREVIEW_REPLACEMENTS_ENABLED = flag("web_preview_replacements_enabled")
    @JvmField val WEB_PREVIEW_REPLACEMENTS = strFlag("web_preview_replacements", "")
    @JvmField val WEB_PREVIEW_REPLACE_ON_PASTE = flag("web_preview_replace_on_paste")
    @JvmField val STRIP_TRACKING_PARAMS_ON_OPEN = flag("strip_tracking_params")
    @JvmField val STRIP_TRACKING_PARAMS_ON_PASTE = flag("strip_tracking_params_on_paste")
    @JvmField val RESOLVE_TRACKABLE_REDIRECTS = flag("resolve_trackable_redirects")
    @JvmField val DISABLE_INTRO_STICKER = flag("disable_intro_sticker")
    @JvmField val DISABLE_DRAFT_UPLOAD = flag("disable_draft_upload")
    @JvmField val DISABLE_TELEMETRY = flag("disable_telemetry")
    @JvmField val COMPACT_MODE_CHANNELS = flag("compact_mode_channels")
    @JvmField val COMPACT_MODE_GROUPS = flag("compact_mode_groups")
    @JvmField val COMPACT_MODE_DMS = flag("compact_mode_dms")
    @JvmField val COLLAPSE_LONG_MESSAGES = flag("collapse_long_messages")
    @JvmField val WIDE_CHANNEL_POSTS = flag("wide_channel_posts")
    @JvmField val WIDE_CHANNEL_POSTS_INSET = floatFlag("wide_channel_posts_inset", 8.0f)
    @JvmField val DONT_AUTOPLAY_WIDGETS = flag("dont_autoplay_widgets")

    @JvmField val MUTE_CAMERA_SHUTTER = flag("mute_camera_shutter")
    // entiny: 1=Front, 2=Rear, 3=Ask
    @JvmField val ROUND_DEFAULT_CAMERA = intFlag("round_default_camera", 1)
    @JvmField val ROUND_RECORDER_MIRROR_FRONT = flag("round_recorder_mirror_front")
    @JvmField val ROUND_RECORDER_ZOOM_SLIDER = flag("round_recorder_zoom_slider")
    @JvmField val ROUND_PORTRAIT_BLUR = flag("round_portrait_blur")
    @JvmField val ROUND_STUDIO_LIGHT = flag("round_studio_light")
    @JvmField val ROUND_RECORDER_DUAL_CAMERA = flag("round_recorder_dual_camera")
    @JvmField val ROUND_AUDIO_BITRATE = intFlag("round_audio_bitrate", 0)
    @JvmField val ROUND_AUDIO_SOURCE = intFlag("round_audio_source", 0)
    @JvmField val NON_ISLAND_FOLDERS_BAR = flag("non_island_folders_bar")
    @JvmField val NON_ISLAND_SHARED_MEDIA_TABS = flag("non_island_shared_media_tabs")
    @JvmField val NON_ISLAND_GLOBAL_SEARCH = flag("non_island_global_search")
    @JvmField val NON_ISLAND_CHAT_ELEMENTS = flag("non_island_chat_elements")
    @JvmField val NON_ISLAND_HEADERS = flag("non_island_headers")
    @JvmField val NON_ISLAND_PHOTO_VIEWER = flag("non_island_photo_viewer")
    @JvmField val HIDE_FADE_VIEW = flag("hide_fade_view")
    @JvmField val DISABLE_SCRIM_BLUR = flag("disable_scrim_blur")
    @JvmField val SCRIM_BLUR_STRENGTH = intFlag("scrim_blur_strength", 100)
    @JvmField val DISABLE_GLASS_GLARE = flag("disable_glass_glare")
    @JvmField val GLASS_GLARE_SOLID = flag("glass_glare_solid")
    @JvmField val LIQUID_GLASS_ANGLE = intFlag("liquid_glass_angle", 0)
    @JvmField val LIQUID_GLASS_INTENSITY = intFlag("liquid_glass_intensity", 75)
    @JvmField val LIQUID_GLASS_TINT = intFlag("liquid_glass_tint", 100)
    @JvmField val LIQUID_GLASS_BLUR = intFlag("liquid_glass_blur", 100)
    @JvmField val IOS_BOTTOM_BAR_TRANSPARENCY = intFlag("ios_bottom_bar_transparency", 0)
    const val IOS_BOTTOM_BAR_MAX_TRANSPARENCY = 75

    @JvmField val REDUCE_MENU_MOTION = flag("reduce_menu_motion")
    @JvmField val LOCAL_PROFILE_PHOTOS = flag("local_profile_photos")
    @JvmField val PROFILE_PHOTO_GRADIENT_FADE = flag("profile_photo_gradient_fade")
    @JvmField val SIMPLE_ATTACH_POPUP_ANIMATION = flag("simple_attach_popup_animation")
    @JvmField val KEEP_SCREEN_ON_RECORDING = flag("keep_screen_on_recording")
    @JvmField val CHAT_VOICE_IN_ATTACH = flag("chat_voice_in_attach")
    @JvmField val CHAT_VIEWS_BOTTOM = flag("chat_views_bottom")
    @JvmField val DISABLE_CHAT_TITLE_PHONE = flag("disable_chat_title_phone")
    @JvmField val ADVANCED_GLOBAL_SEARCH = flag("advanced_global_search")
    @JvmField val SEARCH_FROM_GLOBAL = flag("search_from_global")
    @JvmField val SEARCH_SERVER_FILTERS = flag("search_server_filters")
    @JvmField val SEARCH_JOINED_CHANNELS = flag("search_joined_channels")
    @JvmField val HIDE_MY_PHONE_NUMBER = flag("hide_my_phone_number")
    @JvmField val HIDE_OTHER_PHONE_NUMBERS = flag("hide_other_phone_numbers")
    @JvmField val HIDE_NOTIFICATION_CONTENT = flag("hide_notification_content")
    @JvmField val HIDE_SYSTEM_ACCOUNT = flag("hide_system_account")
    @JvmField val INCOGNITO_KEYBOARD = flag("incognito_keyboard")
    @JvmField val ANONYMOUS_FILE_NAMES = flag("anonymous_file_names")
    @JvmField val HIDE_RECENTS_PREVIEW = flag("hide_recents_preview")
    @JvmField val NO_JOINED_NOTIFICATIONS = flag("no_joined_notifications")
    @JvmField val CHAT_PREVIEW_BUTTONS = flag("chat_preview_buttons")
    @JvmField val VOICE_SKIP_IN_SESSION = flag("voice_skip_in_session")
    @JvmField val PINNED_JUMP_RETURN = flag("pinned_jump_return")
    @JvmField val REACTIONS_IN_ROW = ReactionsInRowItem()
    @JvmField val CHAT_INPUT_MAX_LINES = intFlag("chat_input_max_lines", 8)
    @JvmField val CURRENCY_LENS = flag("currency_lens")
    @JvmField val CURRENCY_LENS_TARGET = strFlag("currency_lens_target", "AUTO")
    @JvmField val CHAT_INPUT_TEXT_SIZE = intFlag("chat_input_text_size", 18)
    @JvmField val MESSAGE_TIME_SIZE = intFlag("message_time_size", 12)
    val SYSTEM_MESSAGE_FONT_SCALE = flag("system_message_font_scale")
    @JvmField val IOS_INPUT_BUTTON_PLACEMENT = flag("ios_button_placement")
    @JvmField val IOS_INPUT_APPEARANCE = flag("ios_input_appearance")
    @JvmField val COMPACT_INPUT_SIZE = flag("compact_input_size")
    @JvmField val IOS_INPUT_COMMANDS_NEAR_STICKERS = flag("ios_input_commands_near_stickers")
    @JvmField val ACTION_BUTTON_STYLE = intFlag("action_button_style", 0)
    @JvmField val REACTION_BAR_BELOW = flag("reaction_bar_below")
    @JvmField val ZALGO_FILTER = flag("zalgo_filter")
    @JvmField val LOCAL_REACTIONS = flag("local_reactions")
    @JvmField val PINNED_REACTIONS_ENABLED = flag("pinned_reactions_enabled")
    @JvmField val PINNED_REACTIONS = PinnedReactionsHelper.ConfigItem("pinned_reactions")
    @JvmField val OLD_MENTION_INDICATOR = flag("old_mention_indicator")
    @JvmField val SHOW_FORWARD_TIME = flag("show_forward_time")

    class ForwardHeaderModeItem : IntItem("forward_header_mode", REGULAR) {
        companion object {
            const val REGULAR = 0
            const val ICON = 1
            const val COMPACT = 2
        }
    }

    @JvmField val FORWARD_HEADER_MODE = ForwardHeaderModeItem()
    @JvmField val COMPACT_EDITED = flag("compact_edited")

    class EditedMessageDateModeItem : IntItem("edited_message_date_mode", TELEGRAM) {
        companion object {
            const val TELEGRAM = 0
            const val EDIT_DATE = 1
            const val SEND_DATE = 2
        }
    }

    @JvmField val EDITED_MESSAGE_DATE_MODE = EditedMessageDateModeItem()
    @JvmField val SHOW_FORWARDS_COUNT = flag("show_forwards_count")
    @JvmField val SHOW_MEDIA_SIZE = flag("show_media_size")
    @JvmField val BUBBLE_TAILS = flag("bubble_tails")
    @JvmField val INTERACTIVE_CHAT_PREVIEW = flag("disable_chat_preview_expand")
    @JvmField val FORMATTING_POPUP = flag("formatting_popup")
    @JvmField val FORMATTING_POPUP_TEXT = flag("formatting_popup_text")
    @JvmField val SUGGEST_CUSTOM_EMOJI_AFTER = flag("suggest_custom_emoji_after")

    class TextClassifierModeItem : IntItem("text_classifier_mode", IMPROVED) {
        companion object {
            const val NATIVE = 1
            const val IMPROVED = 2
            const val OFF = 3
        }
    }

    @JvmField val TEXT_CLASSIFIER_MODE = TextClassifierModeItem()
    @JvmField val SELECTION_PROCESS_TEXT = flag("selection_process_text")
    @JvmField val SELECTION_PROCESS_TEXT_ITEMS = ProcessTextConfig("selection_process_text_items")
    @JvmField val FORMATTING_POPUP_ITEMS = FormattingPopupConfig("formatting_popup_items")
    @JvmField val MESSAGE_MENU_ITEMS = MessageMenuConfig("message_menu_items")
    @JvmField val MESSAGE_MENU_BOTTOM_ROW = flag("message_menu_bottom_row")
    @JvmField val MESSAGE_MENU_CARDS = flag("message_menu_cards")
    @JvmField val MESSAGE_MENU_QUICK_ACTIONS_TOP = flag("message_menu_quick_actions_top")
    @JvmField val CHAT_MENU_ITEMS = ChatMenuConfig("chat_menu_items")
    @JvmField val PROFILE_SETTINGS_ROWS = ProfileMenuConfig("profile_settings_rows")
    @JvmField val PROFILE_INFO_ROWS = ProfileInfoMenuConfig("profile_info_rows")
    @JvmField val DIALOGS_MENU_ITEMS = DialogsMenuConfig("dialogs_menu_items")
    @JvmField val HIDDEN_MENU_ITEMS = strSetFlag("hidden_menu_actions")

    class ForwardLongTapItem : IntItem("forward_long_tap_action", OFF) {
        companion object {
            const val OFF = 0
            const val WITHOUT_AUTHOR = 2
            const val WITHOUT_CAPTION = 3
        }
    }

    @JvmField val FORWARD_LONG_TAP_ACTION = ForwardLongTapItem()

    class ReplyLongTapItem : IntItem("reply_long_tap_action", OFF) {
        companion object {
            const val OFF = 0
            const val REPLY_IN = 2
            const val REPLY_IN_DMS = 3
        }
    }

    @JvmField val REPLY_LONG_TAP_ACTION = ReplyLongTapItem()

    class RepeatModeItem : IntItem("repeat_mode", COPY) {
        companion object {
            const val COPY = 0
            const val FORWARD = 1
        }
    }

    @JvmField val REPEAT_MODE = RepeatModeItem()
    @JvmField val ANIMATION_SPEED = floatFlag("animation_speed", 1.0f)
    @JvmField val SPRING_ANIMATIONS = flag("spring_animations")
    @JvmField val ICON_PACKS = strFlag("icon_packs", "")
    @JvmField val ICON_PACKS_ORDER = strFlag("icon_packs_order", "")
    @JvmField val CENTER_TITLE_CHATS = flag("center_title_chats")
    @JvmField val CENTER_TITLE_DIALOGS = flag("center_title_dialogs")
    @JvmField val CENTER_TITLE_PAGES = flag("center_title_pages")
    @JvmField val CENTER_TITLE_RIGHT_AVATAR = flag("center_title_right_avatar")
    @JvmField val IOS_BOTTOM_NAVIGATION_BAR = flag("ios_bottom_navigation_bar")
    @JvmField val IOS_CHATS_TAB_RETURNS_TO_FIRST_FOLDER = flag("ios_chats_tab_returns_to_first_folder")
    @JvmField val DIALOG_AVATAR_OPENS_PROFILE = flag("dialog_avatar_opens_profile")
    @JvmField val ALWAYS_SHOW_DOWNLOADS = flag("always_show_downloads")
    @JvmField val HIDE_DOWNLOADS_BUTTON = flag("hide_downloads_button")
    @JvmField val IOS_CHAT_HEADER = flag("ios_chat_header")
    @JvmField val IOS_CHAT_LIST = flag("ios_chat_list")
    @JvmField val IOS_LIQUID_PRESS = flag("ios_liquid_press")
    @JvmField val IOS_MESSAGE_MENU = flag("ios_message_menu")
    @JvmField val IOS_MESSAGE_MENU_TRIGGER = intFlag("ios_message_menu_trigger", 0)
    @JvmField val IOS_MESSAGE_MENU_SWIPE = flag("ios_message_menu_swipe")
    @JvmField val HIDE_CHAT_AVATAR = flag("hide_chat_avatar")
    @JvmField val IOS_CHAT_HEADER_AVATAR_SLOT = flag("ios_chat_header_avatar_slot")
    @JvmField val IOS_CHAT_HEADER_AVATAR_SWAP = flag("ios_chat_header_avatar_swap")
    @JvmField val IOS_CHAT_HEADER_AVATAR_STATIC = flag("ios_chat_header_avatar_static")
    @JvmField val CHAT_HEADER_NO_PILL = flag("chat_header_no_pill")
    @JvmField val CHAT_TITLE_MARQUEE = flag("chat_title_marquee")
    @JvmField val UNREAD_BADGE_ON_BACK_BUTTON = flag("unread_badge_on_back_button")
    @JvmField val UNREAD_BADGE_ON_BACK_BUTTON_IOS = flag("unread_badge_on_back_button_ios")
    @JvmField val SAVE_SELF_DESTRUCT_MEDIA = flag("save_self_destruct_media")
    @JvmField val SAVE_SELF_DESTRUCT_TEXT = flag("save_self_destruct_text")
    @JvmField val SKIP_DELETED_BOT_MESSAGES = flag("skip_deleted_bot_messages")
    @JvmField val SAVE_VIEW_ONCE_MEDIA = flag("save_view_once_media")
    @JvmField val VIEW_ONCE_SHOW_NORMAL = flag("view_once_show_normal")
    @JvmField val ONE_TIME_PEEK = flag("one_time_peek")
    @JvmField val AUTO_SAVE_ONE_TIME = flag("auto_save_one_time")
    @JvmField val SAVE_TIMED_MESSAGES = flag("save_timed_messages")
    @JvmField val SAVE_ANY_STORY = flag("save_any_story")
    @JvmField val SAVE_SELECTED_FILES = flag("save_selected_files")
    @JvmField val SHARED_MEDIA_RANGE = flag("shared_media_range")
    @JvmField val LOCAL_NAMES = flag("local_names")
    @JvmField val LOCAL_MESSAGE_EDIT = flag("local_message_edit")
    @JvmField val AUTO_SAVE_STORIES = flag("auto_save_stories")
    @JvmField val SAVE_DELETED_MESSAGES = flag("save_deleted_messages")
    @JvmField val KEEP_DELETED_NOTIFICATIONS = flag("keep_deleted_notifications")
    @JvmField val SAVE_DELETED_PRIVATE = flag("save_deleted_private", exportable = false)
    @JvmField val SAVE_DELETED_GROUPS = flag("save_deleted_groups", exportable = false)
    @JvmField val SAVE_DELETED_CHANNELS = flag("save_deleted_channels", exportable = false)
    @JvmField val SAVE_DELETED_BOTS = flag("save_deleted_bots", exportable = false)
    @JvmField val SAVE_DELETED_SECRET = flag("save_deleted_secret", exportable = false)
    @JvmField val SAVE_DELETED_OWN = flag("save_deleted_own")
    @JvmField val DISABLE_DELETED_REPLIES = flag("disable_deleted_replies")
    @JvmField val QUOTE_DELETED_REPLIES = flag("quote_deleted_replies")
    @JvmField val OPEN_UNAVAILABLE_CHATS = flag("open_unavailable_chats")
    @JvmField val COPY_USERNAME_AS_HANDLE = flag("copy_username_as_handle")
    @JvmField val TRANSLATE_SHEET_SWITCHER = flag("translate_sheet_switcher")
    @JvmField val KEEP_REMOVED_CHATS = flag("keep_removed_chats")
    @JvmField val ALLOW_FORWARD_RESTRICTED = flag("allow_forward_restricted")
    @JvmField val ALLOW_SCREENSHOTS = flag("allow_screenshots")

    @JvmField val FORCE_NO_VIBRATION = object : BoolItem("force_no_vibration", false) {
        override var value: Boolean
            get() = super.value
            set(v) {
                super.value = v
                desu.inugram.helpers.vibration.HapticFeedbackConstants.sync()
            }
    }

    @JvmField val SUPPRESS_SCREENSHOT_NOTIFICATION = flag("suppress_screenshot_notification")
    @JvmField val HIDE_SPONSORED_MESSAGES = flag("hide_sponsored_messages")
    @JvmField val SAVE_EDITED_MESSAGES = flag("save_edited_messages")
    @JvmField val ARCHIVE_SCOPE_MODE = intFlag("archive_scope_mode", 0, exportable = false)
    @JvmField val ARCHIVE_SCOPE_NEVER = strFlag("archive_scope_never", "", exportable = false)
    @JvmField val ARCHIVE_SCOPE_ONLY = strFlag("archive_scope_only", "", exportable = false)
    @JvmField val ARCHIVE_SCOPE_MIGRATED = flag("archive_scope_migrated", exportable = false)
    @JvmField val ARCHIVE_MEDIA_QUOTA_GB = intFlag("archive_media_quota_gb", desu.inugram.helpers.archive.ArchiveFiles.DEFAULT_LIMIT_GB)

    // entiny: true while no file waits to be moved into the archive
    @JvmField val ARCHIVE_FILES_SETTLED = flag("archive_files_settled", exportable = false)
    // entiny: set only by older versions, for files they kept in place
    @JvmField val ARCHIVE_KEPT_MEDIA_PRESENT = flag("archive_kept_media_present", exportable = false)
    @JvmField val ARCHIVE_SCOPE_KINDS_MIGRATED = flag("archive_scope_kinds_migrated", exportable = false)
    @JvmField val ARCHIVE_SCOPE_DELETED = strFlag("archive_scope_deleted", "")
    @JvmField val ARCHIVE_SCOPE_EDITED = strFlag("archive_scope_edited", "")
    @JvmField val ARCHIVE_MEDIA_ENABLED = flag("archive_media_enabled")
    @JvmField val ARCHIVE_MEDIA_LIMIT_WIFI = intFlag("archive_media_limit_wifi", 0)
    @JvmField val ARCHIVE_MEDIA_LIMIT_MOBILE = intFlag("archive_media_limit_mobile", 0)
    @JvmField val ARCHIVE_MEDIA_PUBLIC = flag("archive_media_public")
    @JvmField val SHOW_EDIT_HISTORY_DIFF = flag("show_edit_history_diff")

    // #if PLUGINS
    @JvmField val MESSAGE_PLUGIN_ACTIONS = PluginActionSettingsConfig("message_plugin_actions")
    // #endif

    @JvmField val SAVE_LAST_SEEN = flag("save_confirmed_last_seen")
    @JvmField val SAVE_USER_INFO = flag("save_user_info")
    @JvmField val CONTACT_PHOTO_QUALITY = intFlag("contact_photo_quality")
    @JvmField val SAVE_CONTACT_PHOTOS = flag("save_contact_photos")
    @JvmField val READ_NOTIFICATIONS = flag("read_notifications")
    @JvmField val GROUP_READ_NOTIFICATIONS = flag("group_read_notifications")
    @JvmField val READ_NOTIFICATIONS_PICKED = flag("read_notifications_picked")
    @JvmField val NOTIFY_ON_READ = flag("notify_on_read")
    @JvmField val SAVE_READ_TIME = flag("save_read_time")
    @JvmField val SHOW_MUTUAL_CONTACT_ICON = flag("show_mutual_contact_icon")
    @JvmField val SHOW_MUTUAL_CONTACT_IN_CHATS = flag("show_mutual_contact_in_chats")
    @JvmField val MUTUAL_CONTACT_ICON_LEFT = flag("mutual_contact_icon_left")
    // #if PLUGINS
    @JvmField val CHAT_PLUGIN_ACTIONS = PluginActionSettingsConfig("chat_plugin_actions")
    // #endif

    class DeletedMessagesTtlItem : IntItem("deleted_messages_ttl", NEVER) {
        companion object {
            const val NEVER = 0
            const val ONE_DAY = 1
            const val ONE_WEEK = 7
            const val ONE_MONTH = 30
        }
    }

    @JvmField val DELETED_MESSAGES_TTL = DeletedMessagesTtlItem()
    @JvmField val REGEX_FILTER_ENABLED = flag("regex_filter_enabled")
    @JvmField val REGEX_FILTERS_JSON = strFlag("regex_filters_json", "[]")
    @JvmField val REGEX_FILTER_EXCLUSIONS_JSON = strFlag("regex_filter_exclusions_json", "[]")
    @JvmField val REGEX_FILTER_HIDE_REPLIES = flag("regex_filter_hide_replies")
    @JvmField val REGEX_FILTER_BUTTONS = flag("regex_filter_buttons")

    class RegexFilterModeItem : IntItem("regex_filter_mode", HIDE) {
        companion object {
            const val HIDE = 0
            const val SPOILER = 1
        }
    }

    @JvmField val REGEX_FILTER_MODE = RegexFilterModeItem()

    class NotificationIconItem : IntItem("notification_icon", ENTINYGRAM) {
        companion object {
            const val TELEGRAM = 0
            const val ENTINYGRAM = 1
            const val OLD_ENTINYGRAM = 2
        }
    }

    @JvmField val NOTIFICATION_ICON = NotificationIconItem()

    class MapProviderItem : IntItem("map_provider", GOOGLE) {
        // entiny: a plugin's tile source only exists on the osmdroid map, the stored choice stays untouched
        override var value: Int
            get() = if (desu.inugram.helpers.maps.EntinyMapTiles.active != null) OSM_LITE else super.value
            set(v) {
                super.value = v
            }

        override fun SharedPreferences.Editor.write() {
            putInt(key, super.value)
        }

        companion object {
            const val GOOGLE = 0
            const val OSM_LITE = 2 // osmdroid raster renderer (pure java, no native libs)
        }
    }

    @JvmField val MAP_PROVIDER = MapProviderItem()

    class MapPreviewProviderItem : IntItem("map_preview_provider", DEFAULT) {
        companion object {
            const val DEFAULT = 0
            const val TELEGRAM = 1
            const val GOOGLE = 2
            const val DISABLED = 4
        }
    }

    @JvmField val MAP_PREVIEW_PROVIDER = MapPreviewProviderItem()
    @JvmField val UPDATES_ENABLED = flag("updates_enabled", exportable = false)
    @JvmField val EXTRA_DEBUG_LOGS = flag("extra_debug_logs", exportable = false)
    @JvmField val UPDATES_INCLUDE_BETA = flag("updates_include_beta")

    // entiny: push through a UnifiedPush distributor (ntfy etc.) instead of Firebase
    @JvmField val UNIFIED_PUSH = flag("unified_push")
    val UNIFIED_PUSH_GATEWAY = strFlag("unified_push_gateway", "https://p2p.belloworld.it/", exportable = false)
    @JvmField val RESYNC_ON_RECONNECT = flag("resync_on_reconnect")
    @JvmField val FOREGROUND_PUSH_SERVICE = flag("foreground_push_service")
    @JvmField val DEVICE_SPOOF = flag("device_spoof")
    @JvmField val DEVICE_SPOOF_PRESET = strFlag("device_spoof_preset", "oneplus_13r")
    @JvmField val DEVICE_SPOOF_MODEL = strFlag("device_spoof_model", "")
    @JvmField val DEVICE_SPOOF_SYSTEM = strFlag("device_spoof_system", "")
    @JvmField val DEVICE_SPOOF_APP = strFlag("device_spoof_app", "")
    @JvmField val DEVICE_SPOOF_HIDE_TZ = flag("device_spoof_hide_tz")
    @JvmField val DEVICE_SPOOF_HIDE_INSTALLER = flag("device_spoof_hide_installer")
    @JvmField val VOICE_HINT_SHOWN = flag("voice_hint_shown", exportable = false)
    @JvmField val MINIMIZE_STICKERS_CREATOR = flag("minimize_stickers_creator", exportable = false)
    @JvmField val UPDATE_LAST_CHECK_MS = longFlag("update_last_check_ms", 0L, exportable = false)
    @JvmField val UPDATE_SNOOZE_CODE = intFlag("update_snooze_code", 0, exportable = false)
    @JvmField val UPDATE_SNOOZE_UNTIL_MS = longFlag("update_snooze_until_ms", 0L, exportable = false)
    @JvmField val UPDATE_PENDING_LABEL = strFlag("update_pending_label", "", exportable = false)
    @JvmField val LAST_EXIT_REASON_MS = longFlag("last_exit_reason_ms", 0L, exportable = false)
    @JvmField val CLOUD_SYNC_ACCOUNT_ID = longFlag("cloud_sync_account_id", 0L, exportable = false)
    @JvmField val CLOUD_SYNC_AUTO = flag("cloud_sync_auto", exportable = false)
    @JvmField val CLOUD_SYNC_AUTO_USER_SET = flag("cloud_sync_auto_user_set", exportable = false)
    @JvmField val EVENT_LOG_CHAR_DIFF = flag("event_log_char_diff")
    @JvmField val IN_PLACE_TRANSLATION = flag("in_place_translation")
    @JvmField val TRANSLATE_WEB_PREVIEWS = flag("translate_web_previews")
    @JvmField val KEEP_ORIGINAL_AFTER_TRANSLATION = flag("keep_original_after_translation")
    @JvmField val TRANSLATE_AUTO_DETECT_LANG = flag("translate_auto_detect_lang")

    // entiny: keep global target language separate so per-dialog translations do not overwrite user preference
    @JvmField val TRANSLATE_TARGET_LANGUAGE = strFlag("translate_target_language", "")
    @JvmField val FORCE_TRANSLATE = flag("force_translate")
    @JvmField val AUTO_TRANSLATE_ALL = flag("auto_translate_all")
    @JvmField val TRANSLATE_OUTGOING = flag("translate_outgoing")
    @JvmField val INPUT_TRANSLATE = flag("input_translate")
    @JvmField val TRANSLATE_ON_SEND = flag("translate_on_send")

    // empty: the same language as incoming translations
    @JvmField val INPUT_TRANSLATE_LANGUAGE = strFlag("input_translate_language", "")
    @JvmField val TRANSLATE_IN_SEND_PREVIEW = flag("translate_in_send_preview")
    @JvmField val TRANSLATE_PROVIDER = intFlag("translate_provider", 0)
    val TRANSLATE_FALLBACK_EXCLUDED = strSetFlag("translate_fallback_excluded")
    @JvmField val TRANSLATE_AUTO_FALLBACK = flag("translate_auto_fallback")
    @JvmField val TRANSLATE_NEW_GOOGLE = flag("translate_new_google")

    // entiny: skip stock 6-message detection sample threshold so translate banner shows on first detected foreign message
    @JvmField val INSTANT_TRANSLATE_BANNER = flag("instant_translate_banner")
    @JvmField val IGNORE_TRANSLATIONS_DISABLED = flag("ignore_translations_disabled")
    @JvmField val TRANSLATE_DEEPL_KEY = strFlag("translate_deepl_key", "", exportable = false)
    @JvmField val TRANSLATE_MICROSOFT_KEY = strFlag("translate_microsoft_key", "", exportable = false)
    @JvmField val TRANSLATE_MICROSOFT_REGION = strFlag("translate_microsoft_region", "", exportable = false)
    @JvmField val TRANSLATE_CHAT_CONTROLS = flag("translate_chat_controls")
    @JvmField val TRANSLATE_GLOSSARY = strFlag("translate_glossary", "", exportable = false)
    @JvmField val TRANSLATE_LIBRE_URL = strFlag("translate_libre_url", "", exportable = false)
    @JvmField val TRANSLATE_LIBRE_KEY = strFlag("translate_libre_key", "", exportable = false)
    @JvmField val TRANSLATE_CLOUD_KEY = strFlag("translate_cloud_key", "", exportable = false)
    @JvmField val TRANSLATE_AI_ID = strFlag("translate_ai_id", "")
    @JvmField val TRANSLATE_AI_MODEL = strFlag("translate_ai_model", "")
    @JvmField val TRANSLATE_STYLE = intFlag("translate_style", 0)
    @JvmField val TRANSLATE_LLM_URL = strFlag("translate_llm_url", "", exportable = false)
    @JvmField val TRANSLATE_LLM_KEY = strFlag("translate_llm_key", "", exportable = false)
    @JvmField val TRANSLATE_LLM_MODEL = strFlag("translate_llm_model", "")
    @JvmField val TRANSLATE_LLM_PROMPT = strFlag("translate_llm_prompt", "")
    @JvmField val TRANSLATE_LLM_CONTEXT = intFlag("translate_llm_context", 0)
    @JvmField val TRANSLATE_LLM_TEMPERATURE = floatFlag("translate_llm_temperature", 0.3f)
    @JvmField val TRANSLATION_PROVIDER = strFlag("translation_provider", "", exportable = false)
    @JvmField val ACCOUNT_ORDER = strFlag("account_order", "", exportable = false)
    @JvmField val LINKED_CHATS = flag("linked_chats")
    @JvmField val LINKED_CHATS_LIST = LinkedChatsHelper.LinksItem()
    @JvmField val ACCOUNT_SWITCH_SHORTCUT = flag("account_switch_shortcut")
    @JvmField val RECENT_CHATS_ENABLED = flag("recent_chats_enabled")
    @JvmField val BOOKMARKS_ENABLED = flag("bookmarks_enabled")
    @JvmField val HIDE_RECENT_CHATS_SHORTCUTS = flag("hide_recent_chats_shortcuts")

    class RecentChatsStyleItem : IntItem("recent_chats_style", POPUP) {
        companion object {
            const val POPUP = 0
            const val SIDEBAR = 1
            const val PAGE = 2
            const val STRIP = 3
        }
    }

    @JvmField val RECENT_CHATS_STYLE = RecentChatsStyleItem()
    @JvmField val RECENT_CHATS_LIMIT = intFlag("recent_chats_limit", 25)
    @JvmField val CHAT_EXPORT = flag("chat_export")
    @JvmField val SPLIT_CONVERSATION = flag("split_conversation")
    @JvmField val NOTIFY_BELL_IN_MENU = flag("notify_bell_in_menu")
    @JvmField val CHAT_EXPORT_HTML = flag("chat_export_html")
    @JvmField val CHAT_EXPORT_MEDIA = intFlag("chat_export_media", 0x7F)
    @JvmField val CHAT_EXPORT_SIZE_LIMIT = intFlag("chat_export_size_limit", 100)
    @JvmField val FASTER_DOWNLOADS = flag("faster_downloads")
    @JvmField val STRICT_DOWNLOADS = flag("strict_downloads")
    @JvmField val PROXY_LIST_MENU = flag("proxy_list_menu")
    @JvmField val PROXY_SORT_BY_DATE = flag("proxy_sort_by_date")
    @JvmField val AUTO_DISABLE_PROXY_ON_VPN = flag("auto_disable_proxy_on_vpn")
    @JvmField val PROXY_SUPPRESSED_BY_VPN = flag("proxy_suppressed_by_vpn", exportable = false)
    @JvmField val CLEAN_MEDIA_METADATA = flag("clean_media_metadata")
    @JvmField val RENAME_DOCUMENTS = flag("rename_documents")
    @JvmField val BEST_STORY_POSTS = flag("best_story_posts")
    @JvmField val ALWAYS_SEND_VIDEOS_HD = flag("always_send_videos_hd")
    @JvmField val SEND_VIDEO_2K = flag("send_video_2k")
    @JvmField val PREVIEW_PRIVATE_CHANNELS = flag("preview_private_channels")
    @JvmField val PASTE_PHOTO_IN_EDIT = flag("paste_photo_in_edit")
    @JvmField val CALCULATOR = flag("calculator")
    @JvmField val MATH_FORMULAS = flag("math_formulas")
    @JvmField val MERGE_MESSAGES = flag("merge_messages")
    @JvmField val MESSAGE_SHOT = flag("message_shot")
    @JvmField val FASTER_UPLOADS = flag("faster_uploads")
    @JvmField val BIOMETRIC_CONFIRM_DELETE_CHAT = flag("biometric_confirm_delete_chat")
    @JvmField val BIOMETRIC_CONFIRM_LOGOUT = flag("biometric_confirm_logout")
    @JvmField val BIOMETRIC_REQUIRE_CONFIRMATION_PASSCODE = flag("biometric_require_confirmation_passcode")
    @JvmField val BIOMETRIC_REQUIRE_CONFIRMATION_BOTS = flag("biometric_require_confirmation_bots")
    @JvmField val BIOMETRIC_REQUIRE_CONFIRMATION_ACTIONS = flag("biometric_require_confirmation_actions")
    @JvmField val BIOMETRIC_ALLOW_DEVICE_CREDENTIAL = flag("biometric_allow_device_credential")
    @JvmField val BIOMETRIC_LOCK_ARCHIVE = flag("biometric_lock_archive")
    @JvmField val BIOMETRIC_LOCK_ARCHIVE_EVERY_TIME = flag("biometric_lock_archive_every_time")
    @JvmField val GHOST_MODE_ENABLED = flag("ghost_mode_enabled")
    @JvmField val GHOST_HIDE_READ = flag("ghost_hide_read")
    @JvmField val GHOST_READ_ON_SEND = flag("ghost_read_on_send")
    @JvmField val GHOST_MARK_READ_LOCALLY = flag("ghost_mark_read_locally")
    @JvmField val GHOST_HIDE_SEEN_MENTIONS = flag("ghost_hide_seen_mentions")
    @JvmField val GHOST_HIDE_VOICE_READ = flag("ghost_hide_voice_read")
    @JvmField val GHOST_HIDE_STORY_READ = flag("ghost_hide_story_read")
    @JvmField val GHOST_HIDE_POST_VIEWS = flag("ghost_hide_post_views")
    @JvmField val GHOST_HIDE_TYPING = flag("ghost_hide_typing")
    @JvmField val GHOST_LIVE_ANONYMOUS = flag("ghost_live_anonymous")

    class GhostLiveFallbackItem : IntItem("ghost_live_fallback", ASK) {
        companion object {
            const val ASK = 0
            const val JOIN = 1
            const val SKIP = 2
        }
    }

    @JvmField val GHOST_LIVE_FALLBACK = GhostLiveFallbackItem()

    class GhostPresenceModeItem : IntItem("ghost_presence_mode", NORMAL) {
        companion object {
            const val NORMAL = 0
            const val HIDDEN = 1
            const val DELAYED = 2
        }
    }

    @JvmField val GHOST_PRESENCE_MODE = GhostPresenceModeItem()

    class GhostSilentModeItem : IntItem("ghost_silent_send", OFF) {
        companion object {
            const val OFF = 0
            const val GHOST = 1
            const val ALWAYS = 2
        }
    }

    @JvmField val GHOST_SILENT_SEND = GhostSilentModeItem()
    @JvmField val GHOST_STORY_ALERT = flag("ghost_story_alert")
    @JvmField val GHOST_SCHEDULE_SEND = flag("ghost_schedule_send")
    @JvmField val OFFLINE_AFTER_BACKGROUND_SEND = flag("offline_after_background_send")
    @JvmField val GHOST_HIDE_APP_BAR_ICON = flag("ghost_hide_app_bar_icon")
    @JvmField val GHOST_HIDE_DIALOG_LIST_ICON = flag("ghost_hide_dialog_list_icon")
    @JvmField val GHOST_MODE_LAUNCHER_SHORTCUT = flag("ghost_mode_launcher_shortcut")

    val GHOST_LOCKS = strSetFlag("ghost_locks")

    // entiny: per-chat overrides as "dialogId:read:typing[:live]" (0 default, 1 always, 2 never)
    val GHOST_CHAT_OVERRIDES = strSetFlag("ghost_chat_overrides", emptySet())

    // entiny: which chat types global ghost mode covers; ghost chats ignore these
    val GHOST_SCOPE_USERS = flag("ghost_scope_users")
    val GHOST_SCOPE_GROUPS = flag("ghost_scope_groups")
    val GHOST_SCOPE_CHANNELS = flag("ghost_scope_channels")
    @JvmField val LOCAL_PREMIUM = flag("local_premium")
    @JvmField val LOCAL_CUSTOM_EMOJI = flag("local_custom_emoji")
    @JvmField val HIDE_DEV_BADGES = flag("hide_dev_badges")
    @JvmField val SETTINGS_WEB_LINKS = flag("settings_web_links")
    @JvmField val DELETED_MESSAGES_TRANSPARENT = flag("deleted_messages_transparent")
    @JvmField val DELETED_MARK_COLOR = intFlag("deleted_mark_color", 0)

    class DeletedMarkStyleItem : IntItem("deleted_mark_style", TRASH_BIN) {
        companion object {
            const val NOTHING = 0
            const val TRASH_BIN = 1
            const val CROSS = 2
            const val EYE_CROSSED = 3
            const val TRASH_BIN_OUTLINE = 4
            const val TEXT = 5
        }
    }

    @JvmField val DELETED_MARK_STYLE = DeletedMarkStyleItem()
    @JvmField val OPEN_BY_USER_ID = flag("open_by_user_id")

    class SelectionNoQuote(key: String, private val proEntry: BoolItem) {
        val setting = flag(key)
        val available get() = !(FORWARD_PRO_ENABLED.value && proEntry.value && FORWARD_PRO_SENDER.value)
        val value get() = setting.value && available
    }

    @JvmField val SELECTION_TOP_NO_QUOTE = SelectionNoQuote("selection_top_no_quote", FORWARD_PRO_SELECTION_TOP)
    @JvmField val SELECTION_BOTTOM_NO_QUOTE = SelectionNoQuote("selection_bottom_no_quote", FORWARD_PRO_SELECTION_BOTTOM)
    @JvmField val ENABLE_LOCAL_SPEECH_TO_TEXT = flag("enable_local_speech_to_text")

    @JvmField val NEWS_READING = flag("news_reading")

    class FeedModeItem : IntItem("feed_mode", TELEGRAM_NEWS) {
        companion object {
            const val TELEGRAM_NEWS = 0
            const val CUSTOM = 1
        }
    }

    @JvmField val FEED_MODE = FeedModeItem()
    @JvmField val FEED_INCLUDE_ARCHIVED = flag("feed_include_archived")
    @JvmField val FEED_NEWEST_ON_TOP = flag("feed_newest_on_top")
    @JvmField val FEED_MARK_READ_ON_SCROLL = flag("feed_mark_read_on_scroll")
    @JvmField val FEED_UNREAD_COUNTER = flag("feed_unread_counter")
    @JvmField val FEED_CATEGORIES = strFlag("feed_categories", "{}")

    // entiny: Pill Stack, ported from exteraGram/exteraless -- see src/fork/helpers/pillstack/.
    @JvmField val PILL_STACK_ENABLED = flag("pill_stack_enabled")
    @JvmField val PILL_STACK_VISIBLE_COUNT = intFlag("pill_stack_visible_count", 1)
    @JvmField val PILL_STACK_INFINITE_SCROLL = flag("pill_stack_infinite_scroll")
    @JvmField val PILL_STACK_SLOTS = strFlag("pill_stack_slots")
    @JvmField val PILL_STACK_PINNED = strFlag("pill_stack_pinned")
    @JvmField val PILL_STACK_ROTATE = intFlag("pill_stack_rotate")
    @JvmField val PILL_STACK_COMPACT = intFlag("pill_stack_compact")
    @JvmField val PILL_STACK_OVERVIEW = flag("pill_stack_overview")
    @JvmField val PILL_STACK_LIVE = intFlag("pill_stack_live")
    @JvmField val PILL_STACK_TIMER = longFlag("pill_stack_timer", 0L, exportable = false)
    @JvmField val PILL_STACK_GHOST_UNTIL = longFlag("pill_stack_ghost_until", 0L, exportable = false)
    @JvmField val PILL_STACK_CUSTOM = strFlag("pill_stack_custom", exportable = false)
    @JvmField val PILL_STACK_SECRETS = strFlag("pill_stack_secrets", exportable = false)
    @JvmField val PILL_STACK_PLUGINS = strFlag("pill_stack_plugins", exportable = false)
    @JvmField val PILL_STACK_ACTIVE_PILLS = strFlag("pill_stack_active_pills", "")
    @JvmField val PILL_STACK_HIDDEN_PILLS = strFlag("pill_stack_hidden_pills", "")
    @JvmField val PILL_STACK_LAYOUT = PillStackMenuConfig("pill_stack_layout")
    @JvmField val PILL_STACK_RATE_INSTANCES = strFlag("pill_stack_rate_instances", "")
    @JvmField val PILL_STACK_RATE_CACHE = strFlag("pill_stack_rate_cache", "", exportable = false)
    @JvmField val PILL_STACK_RATE_CACHE_TIME = longFlag("pill_stack_rate_cache_time", 0L, exportable = false)
    @JvmField val PILL_STACK_GOLD_CACHE = strFlag("pill_stack_gold_cache", "", exportable = false)
    @JvmField val PILL_STACK_GOLD_CACHE_TIME = longFlag("pill_stack_gold_cache_time", 0L, exportable = false)

    // entiny: which pill id each visible slot last settled on, so a rebuild (e.g. reattaching the search bar) doesn't snap back to slot 0.
    @JvmField val PILL_STACK_LAST_ACTIVE = strFlag("pill_stack_last_active", "", exportable = false)

    // entiny: niche -- render the pills in the action bar next to the menu instead of inside the chats search bar
    @JvmField val PILL_STACK_IN_HEADER = flag("pill_stack_in_header")
    @JvmField val PILL_STACK_PROXY_COUNTRY = flag("pill_stack_proxy_country")

    // entiny: weather pill location -- the device position by default, or a point picked on the map (no location permission)
    @JvmField val WEATHER_USE_CURRENT_LOCATION = flag("weather_use_current_location")
    @JvmField val WEATHER_FAHRENHEIT = flag("weather_fahrenheit")
    @JvmField val WEATHER_LOCATION = strFlag("weather_location", "")
    @JvmField val WEATHER_LOCATION_ADDRESS = strFlag("weather_location_address", "")
    val RELEASE1_DEFAULTS_FROZEN = flag("entiny_release1_defaults_frozen", exportable = false)
}
