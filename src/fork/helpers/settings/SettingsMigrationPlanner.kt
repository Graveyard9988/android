package desu.inugram.helpers.settings

import desu.inugram.InuConfig
import desu.inugram.InuConfig.PrefType
import desu.inugram.helpers.ai.AiComposeHelper
import desu.inugram.helpers.ai.AiProviderStore
import desu.inugram.helpers.pillstack.PillType
import org.json.JSONArray
import org.json.JSONObject
import java.util.UUID

internal object SettingsMigrationPlanner {
    const val SCHEMA_VERSION = "entiny_settings_schema_version"
    const val PENDING_LITE_MODE = "pending_v1_lite_mode_freeze"
    private const val PREVIOUS_FREEZE = "entiny_release1_defaults_frozen"

    class Snapshot(
        val inugramFileExists: Boolean,
        val files: Set<String>,
        val legacy: Map<String, Any?>,
        val settings: Map<String, Any?> = emptyMap(),
        val secrets: Map<String, Any?> = emptyMap(),
        val state: Map<String, Any?> = emptyMap(),
        val mainconfig: Map<String, Any?> = emptyMap(),
    )

    enum class Install { FRESH, LEGACY, MIGRATED }

    class Plan(
        val install: Install,
        val secrets: Map<String, Any> = emptyMap(),
        val state: Map<String, Any> = emptyMap(),
        val mainconfig: Map<String, Any> = emptyMap(),
        val settings: Map<String, Any> = emptyMap(),
        val invalidKeys: Set<String> = emptySet(),
    ) {
        fun settingsWithMarker(prerequisitesCommitted: Boolean): Map<String, Any> =
            if (install != Install.MIGRATED && prerequisitesCommitted) settings + (SCHEMA_VERSION to 2) else settings
    }

    private val forkFiles = setOf(
        "inugram_passcode.xml", "inugram_hidden.xml", "inugram_wallet.xml", "inupremium_local.xml",
        "inu_device_pin.xml", "inu_local_names.xml", "inu_local_edits.xml", "inu_local_reactions.xml",
        "inugram_folder_tags.xml", "inu_auto_saved_stories.xml", "inugram_notifications.xml", "inugram_packless_stickers.xml",
    )

    private val secretKeys = setOf(
        "ai_providers", "ai_chat_provider_id", "ai_voice_provider_id", "ai_voice_model",
        "ai_editor_provider_id", "ai_editor_model", "ai_summary_provider_id", "ai_summary_model",
        "translate_deepl_key", "translate_microsoft_key", "translate_microsoft_region", "translate_llm_url",
        "translate_llm_key", "unified_push_gateway", "anticensor_ws_secret",
    )

    private val stateTypes = mapOf(
        "plugins_state" to PrefType.STRING, "plugins_trusted" to PrefType.BOOL,
        "monet_prev" to PrefType.STRING, "proxy_suppressed_by_vpn" to PrefType.BOOL,
        "anticensor_ws_port" to PrefType.INT, "news_feed_page" to PrefType.INT,
        "ai_roles_seeded" to PrefType.BOOL, "archive_kept_media_present" to PrefType.BOOL,
        "voice_hint_shown" to PrefType.BOOL, "update_last_check_ms" to PrefType.LONG,
        "update_snooze_code" to PrefType.INT, "update_snooze_until_ms" to PrefType.LONG,
        "update_pending_label" to PrefType.STRING, "last_exit_reason_ms" to PrefType.LONG,
        "pill_stack_rate_cache" to PrefType.STRING, "pill_stack_rate_cache_time" to PrefType.LONG,
        "pill_stack_gold_cache" to PrefType.STRING, "pill_stack_gold_cache_time" to PrefType.LONG,
        "pill_stack_last_active" to PrefType.STRING,
        "poll_last_multiple" to PrefType.BOOL, "poll_last_open_answers" to PrefType.BOOL,
        "poll_last_shuffle" to PrefType.BOOL, "typing_spoof_chats" to PrefType.STRING_SET,
    )

    private val statePrefixes = mapOf(
        "blocked_messages_extra:" to PrefType.STRING_SET,
        "feed_excluded_channels:" to PrefType.STRING_SET,
        "remove_theme:" to PrefType.BOOL, "remove_wallpaper:" to PrefType.BOOL,
        "forum_display:" to PrefType.INT, "last_folder_" to PrefType.INT,
    )

    private val archiveCategories = mapOf(
        "save_deleted_private" to 3, "save_deleted_groups" to 4, "save_deleted_channels" to 8,
        "save_deleted_bots" to 16, "save_deleted_secret" to (1 shl 20),
    )

    private val archiveScopeKeys = listOf("archive_scope_deleted", "archive_scope_edited")

    private val excludedSettings = archiveCategories.keys + archiveScopeKeys + setOf(
        "archive_scope_mode", "archive_scope_never", "archive_scope_only",
        SCHEMA_VERSION, PREVIOUS_FREEZE, PENDING_LITE_MODE, "profile_settings_discovered",
        "archive_scope_migrated", "archive_scope_kinds_migrated", "pill_stack_layout", "cloud_sync_auto_user_set",
        "whats_new_on_update", "whats_new_seen_build", "whats_new_stash",
        "ai_chat_active_provider", "ai_transcribe_provider", "ai_chat_openrouter_key", "ai_chat_openrouter_model",
        "ai_transcribe_cf_account_id", "ai_transcribe_cf_api_token", "ai_transcribe_cf_model",
    ) + listOf("gemini", "openai", "groq").flatMap {
        listOf("ai_provider_${it}_key", "ai_chat_${it}_model", "ai_transcribe_${it}_model")
    } + listOf("key", "url", "name", "model").flatMap { listOf("ai_chat_custom_$it", "ai_transcribe_custom_$it") }

    // entiny: release.1 values from the settings migration specification, including the pending opt-in hooks
    private val releaseDefaults: Map<String, Any> = mapOf(
        "add_to_folder_in_folder" to true,
        "attach_camera_square" to true,
        "call_confirmation" to true,
        "chat_always_show_down" to true,
        "chat_input_max_lines" to 8,
        "chat_remember_all_replies" to true,
        "chat_two_finger_select" to true,
        "delete_for_both_messages" to true,
        "disable_bg_parallax" to true,
        "disable_bot_draft_top" to true,
        "disable_browser_swipe_collapse" to true,
        "disable_chat_bubbles" to true,
        "disable_chat_preview_expand" to true,
        "disable_chat_title_phone" to true,
        "disable_intro_sticker" to true,
        "disable_motion_photos" to true,
        "disable_profile_music_autoplay" to true,
        "disable_profile_scroll_snap" to true,
        "disable_pull_to_next" to true,
        "disable_quick_share" to true,
        "disable_rounding" to false,
        "disable_swipe_to_hide_general_topic" to true,
        "disable_swipe_to_unarchive" to true,
        "disable_volume_play_video" to true,
        "dont_autoplay_widgets" to true,
        "double_tap_delay" to 220,
        "event_log_char_diff" to true,
        "faster_downloads" to true,
        "faster_uploads" to true,
        "force_wallet" to true,
        "formatting_popup" to true,
        "gif_seekbar" to true,
        "hd_bluetooth_call_audio" to true,
        "hide_bot_slash_groups" to true,
        "hide_bot_webview_dialogs" to true,
        "hide_call_action_button" to true,
        "hide_hashtag_suggestions" to true,
        "hide_keyboard_on_scroll" to true,
        "hide_my_phone_number" to true,
        "hide_paid_reaction_upsell" to true,
        "hide_proxy_sponsor_chat" to true,
        "hide_repost_to_story" to true,
        "hide_suggestion_premium" to true,
        "hide_trending_stickers" to true,
        "in_place_translation" to true,
        "instant_list_tap" to true,
        "instant_translate_banner" to true,
        "link_preview_spoiler" to true,
        "material3_fabs" to true,
        "media_spoiler_mode" to 1,
        "memory_trim" to true,
        "minimize_stickers_creator" to true,
        "notification_icon" to 0,
        "old_mention_indicator" to true,
        "open_by_user_id" to true,
        "optimized_attachment_menu" to true,
        "predictive_back_mode" to 2,
        "profile_id_mode" to 2,
        "profile_prefer_media_tab" to true,
        "reduce_menu_motion" to true,
        "reduce_profile_motion" to true,
        "search_from_global" to true,
        "selection_process_text" to true,
        "send_mp4_document_as_video" to true,
        "send_to_discuss_without_join" to true,
        "show_all_recent_stickers" to true,
        "show_forward_time" to true,
        "show_mutual_contact_icon" to true,
        "show_mutual_contact_in_chats" to true,
        "show_profile_gift_button" to false,
        "show_profile_reg_date" to true,
        "show_seconds" to false,
        "sort_albums_by_size" to true,
        "strip_tracking_params" to true,
        "strip_tracking_params_on_paste" to true,
        "suggest_custom_emoji_after" to true,
        "text_classifier_mode" to 2,
        "text_spoiler_mode" to 1,
        "translate_auto_detect_lang" to true,
        "translate_auto_fallback" to true,
        "translate_web_previews" to true,
        "web_preview_replacements_enabled" to true,
    )

    private class CheckedPrefs(private val values: Map<String, Any?>, val invalid: MutableSet<String>) {
        operator fun contains(key: String) = key in values

        fun read(key: String, type: PrefType): Any? {
            if (key !in values) return null
            val value = values[key]
            val checked = when (type) {
                PrefType.BOOL -> value as? Boolean
                PrefType.INT -> value as? Int
                PrefType.LONG -> value as? Long
                PrefType.FLOAT -> (value as? Float)?.takeIf { it.isFinite() }
                PrefType.STRING -> value as? String
                PrefType.STRING_SET -> (value as? Set<*>)?.takeIf { it.all { item -> item is String } }?.toSet()
            }
            if (checked == null) invalid.add(key)
            return checked
        }

        fun string(key: String) = read(key, PrefType.STRING) as? String
        fun int(key: String) = read(key, PrefType.INT) as? Int
        fun bool(key: String) = read(key, PrefType.BOOL) as? Boolean
    }

    fun plan(snapshot: Snapshot, settingsTypes: Map<String, PrefType>): Plan {
        val invalid = linkedSetOf<String>()
        val version = CheckedPrefs(snapshot.settings, invalid).int(SCHEMA_VERSION)
        if (version != null && version >= 2) return Plan(Install.MIGRATED)
        val hasLegacy = snapshot.inugramFileExists && snapshot.legacy.keys.any { it != PREVIOUS_FREEZE }
        if (!hasLegacy && snapshot.files.none { it in forkFiles }) return Plan(Install.FRESH, invalidKeys = invalid)

        val legacy = CheckedPrefs(snapshot.legacy, invalid)
        val settings = linkedMapOf<String, Any>()
        val state = linkedMapOf<String, Any>()
        for (key in snapshot.legacy.keys) {
            val stateType = stateTypes[key] ?: when {
                key == "profile_settings_discovered" -> PrefType.STRING
                else -> statePrefixes.entries.firstOrNull { key.startsWith(it.key) }?.value
            }
            if (stateType != null) {
                if (key in snapshot.state) continue
                val value = legacy.read(key, stateType) ?: continue
                if (key == "profile_settings_discovered" && !validJson(key, invalid) {
                    (value as String).isEmpty() || JSONArray(value).let { rows ->
                        (0 until rows.length()).all { rows.optJSONObject(it)?.opt("id") is Int }
                    }
                }) continue
                state[key] = value
            } else if (key !in secretKeys && key !in excludedSettings && key !in snapshot.settings) {
                val type = settingsTypes[key] ?: when (key) {
                    "chat_plugin_actions", "message_plugin_actions" -> PrefType.STRING
                    else -> continue
                }
                val value = legacy.read(key, type) ?: continue
                settings[key] = value
            }
        }
        val target = CheckedPrefs(snapshot.settings, invalid)
        for ((key, value) in releaseDefaults) {
            val type = if (value is Boolean) PrefType.BOOL else PrefType.INT
            if (target.read(key, type) == null) settings[key] = legacy.read(key, type) ?: value
        }
        migrateSettings(legacy, target, settings)

        val stock = CheckedPrefs(snapshot.mainconfig, invalid)
        if (stock.int("lite_mode6") == null && snapshot.state[PENDING_LITE_MODE] != true) state[PENDING_LITE_MODE] = true
        val mainconfig = linkedMapOf<String, Any>()
        for ((key, value) in mapOf("suggestAnimatedEmoji" to false, "photoHighQualityDefault" to true)) {
            if (stock.bool(key) == null) mainconfig[key] = value
        }
        return Plan(Install.LEGACY, planSecrets(legacy, snapshot.secrets), state, mainconfig, settings, invalid)
    }

    private fun migrateSettings(legacy: CheckedPrefs, target: CheckedPrefs, out: MutableMap<String, Any>) {
        fun put(key: String, value: Any) {
            if (key !in target) out[key] = value
        }

        if (legacy.int("dialogs_fab_main_action") == 0) {
            put("dialogs_fab_hide", true)
            put("dialogs_fab_main_action", 1)
        }
        val chatsKey = "center_title_chats"
        val dialogsKey = "center_title_dialogs"
        val targetChats = target.bool(chatsKey)
        val legacyChats = legacy.bool(chatsKey)
        if (target.bool(dialogsKey) == null) {
            val dialogs = legacy.bool(dialogsKey) ?: legacyChats
            if (dialogs != null || dialogsKey in legacy || dialogsKey in target) out[dialogsKey] = dialogs ?: false
        }
        if ((target.bool("ios_chat_header") ?: legacy.bool("ios_chat_header")) == true) {
            if (targetChats != true) out[chatsKey] = true
        } else if (targetChats == null && (chatsKey in legacy || chatsKey in target)) {
            out[chatsKey] = legacyChats ?: false
        }
        if (legacy.bool("cloud_sync_auto") == true && legacy.bool("cloud_sync_auto_user_set") != true) {
            put("cloud_sync_auto", false)
        }

        val missingScopes = archiveScopeKeys.filter { key ->
            if (readScope(target, key) != null) return@filter false
            val raw = readScope(legacy, key)
            if (raw != null) out[key] = raw
            raw == null
        }
        if (missingScopes.isNotEmpty() && legacy.bool("archive_scope_kinds_migrated") != true) {
            planArchiveScope(legacy)?.let { scope -> missingScopes.forEach { out[it] = scope } }
        }

        migratePills(legacy, target, out)
    }

    private fun readScope(prefs: CheckedPrefs, key: String): String? {
        val raw = prefs.string(key)?.takeUnless { it.isBlank() } ?: return null
        return raw.takeIf { validJson(key, prefs.invalid) { scopeObject(JSONObject(raw)) } }
    }

    private fun migratePills(legacy: CheckedPrefs, target: CheckedPrefs, out: MutableMap<String, Any>) {
        val activeKey = "pill_stack_active_pills"
        val hiddenKey = "pill_stack_hidden_pills"
        val targetActive = target.string(activeKey)
        val targetHidden = target.string(hiddenKey)
        if (!targetActive.isNullOrBlank()) return

        val legacyActive = legacy.string(activeKey).orEmpty()
        val legacyHidden = legacy.string(hiddenKey).orEmpty()
        if (legacyActive.isNotBlank() || legacyHidden.isNotBlank()) {
            out[activeKey] = legacyActive
            if (targetHidden.isNullOrBlank()) out[hiddenKey] = legacyHidden
            return
        }

        val (plannedActive, plannedHidden) = planPills(legacy)
        val hidden = targetHidden?.takeUnless { it.isBlank() }?.split(',')?.mapNotNull { it.trim().toIntOrNull() }
            ?: plannedHidden
        val hiddenIds = hidden.toMutableSet()
        val active = plannedActive.filterNot { it in hiddenIds }.ifEmpty {
            val first = plannedActive.first()
            hiddenIds.remove(first)
            listOf(first)
        }
        out[activeKey] = active.joinToString(",")
        out[hiddenKey] = hiddenIds.joinToString(",")
    }

    private fun validJson(key: String, invalid: MutableSet<String>, validate: () -> Boolean): Boolean {
        val valid = runCatching(validate).getOrDefault(false)
        if (!valid) invalid.add(key)
        return valid
    }

    private fun scopeEntry(entry: JSONObject): Boolean {
        if (entry.has("flags") && entry.opt("flags") !is Int) return false
        if (entry.isNull("ids")) return true
        val ids = entry.optJSONArray("ids") ?: return false
        return (0 until ids.length()).all { ids.opt(it) is Int || ids.opt(it) is Long }
    }

    private fun scopeObject(scope: JSONObject): Boolean {
        if (scope.has("mode")) {
            val mode = scope.opt("mode") as? Int ?: return false
            if (mode !in 0..1) return false
        }
        return listOf("never", "only").all { scope.isNull(it) || scope.optJSONObject(it)?.let(::scopeEntry) == true }
    }

    private fun planArchiveScope(legacy: CheckedPrefs): String? {
        fun readEntry(key: String): JSONObject? {
            val raw = legacy.string(key) ?: return null
            if (raw.isEmpty()) return JSONObject()
            val entry = runCatching { JSONObject(raw).takeIf(::scopeEntry) }.getOrNull()
            if (entry == null) legacy.invalid.add(key)
            return entry
        }

        val never = readEntry("archive_scope_never")
        val only = readEntry("archive_scope_only")
        val legacyMode = legacy.int("archive_scope_mode")?.takeIf {
            if (it in 0..1) true else {
                legacy.invalid.add("archive_scope_mode")
                false
            }
        }
        val masterEnabled = legacy.bool("save_deleted_messages") == true
        val categories = archiveCategories.keys.associateWith(legacy::bool)
        if (never == null && only == null && legacyMode == null && !masterEnabled && categories.values.all { it == null }) {
            return null
        }

        val mode = legacyMode ?: 0
        var flags = never?.optInt("flags") ?: 0
        if (legacy.bool("archive_scope_migrated") != true && masterEnabled) {
            for ((key, mask) in archiveCategories) {
                if (categories[key] != true) flags = flags or mask
            }
        }
        val neverIds = never?.optJSONArray("ids") ?: JSONArray()
        val onlyIds = only?.optJSONArray("ids") ?: JSONArray()
        val onlyFlags = only?.optInt("flags") ?: 0
        if (mode == 0 && flags == 0 && onlyFlags == 0 && neverIds.length() == 0 && onlyIds.length() == 0) return null
        return JSONObject().put("mode", mode)
            .put("never", JSONObject().put("flags", flags).put("ids", neverIds))
            .put("only", JSONObject().put("flags", onlyFlags).put("ids", onlyIds))
            .toString()
    }

    private fun planPills(legacy: CheckedPrefs): Pair<List<Int>, List<Int>> {
        val raw = legacy.string("pill_stack_layout").orEmpty()
        val ordered = linkedMapOf<PillType, Boolean>()
        if (raw.isNotBlank() && !validJson("pill_stack_layout", legacy.invalid) {
            val entries = JSONArray(raw)
            for (index in 0 until entries.length()) {
                val entry = entries.getJSONObject(index)
                val key = entry.opt("k") as? String ?: return@validJson false
                val enabled = if (entry.has("e")) entry.opt("e") as? Boolean ?: return@validJson false else true
                val pill = PillType.entries.firstOrNull { it.key == key } ?: continue
                ordered.putIfAbsent(pill, enabled)
            }
            true
        }) ordered.clear()

        val onByDefault = setOf(PillType.CLOCK, PillType.CACHE, PillType.PROXY, PillType.GHOST)
        for (pill in PillType.entries) ordered.putIfAbsent(pill, pill in onByDefault)
        val rateIds = legacy.string("pill_stack_rate_instances").orEmpty().split(';').mapNotNull { entry ->
            val separator = entry.indexOf(':')
            val arrow = entry.indexOf('>')
            if (separator <= 0 || arrow <= separator + 1 || arrow == entry.lastIndex) return@mapNotNull null
            if (entry.substring(separator + 1, arrow).isBlank() || entry.substring(arrow + 1).isBlank()) return@mapNotNull null
            entry.substring(0, separator).trim().toIntOrNull()?.takeIf { it >= 100 }
        }.distinct().ifEmpty { listOf(100) }

        if (ordered.values.all { it }) {
            return listOf(PillType.CACHE.id, PillType.PROXY.id, PillType.CLOCK.id, 100) to emptyList()
        }
        val active = ordered.filterValues { it }.keys.map { it.id } + rateIds
        val hidden = ordered.filterValues { !it }.keys.map { it.id }
        return active to hidden
    }

    private fun planSecrets(legacy: CheckedPrefs, target: Map<String, Any?>): Map<String, Any> {
        val writes = linkedMapOf<String, Any>()
        for (key in secretKeys) {
            if (key == "ai_providers" || key in target) continue
            legacy.string(key)?.let { writes[key] = it }
        }
        if ("ai_providers" in target) return writes
        val raw = legacy.string("ai_providers")
        if (!raw.isNullOrBlank()) {
            if (validJson("ai_providers", legacy.invalid) {
                val cards = JSONArray(raw)
                (0 until cards.length()).all { index ->
                    val card = cards.getJSONObject(index)
                    card.opt("id") is String && card.opt("kind") is Int &&
                        listOf("name", "url", "key", "account", "chat", "voice").all { !card.has(it) || card.opt(it) is String }
                }
            }) writes["ai_providers"] = raw
        } else {
            for ((key, value) in planLegacyAi(legacy)) {
                if (key !in target && writes[key] != AiProviderStore.NONE) writes[key] = value
            }
        }
        return writes
    }

    private fun planLegacyAi(legacy: CheckedPrefs): Map<String, String> {
        fun text(key: String) = legacy.string(key).orEmpty().trim()
        fun card(kind: Int, slot: String, key: String, url: String = "", displayName: String = "",
                 chat: String = "", voice: String = "", account: String = "") = AiProviderStore.Provider(
            id = UUID.nameUUIDFromBytes("entiny-v1-ai:$slot".toByteArray(Charsets.UTF_8)).toString(),
            kind = kind,
            name = displayName.ifBlank { AiProviderStore.defaultName(kind) },
            url = url,
            key = key,
            accountId = account,
            chatModel = chat.ifBlank { AiProviderStore.defaultChatModel(kind) },
            voiceModel = voice.ifBlank { AiProviderStore.defaultVoiceModel(kind) },
        )

        val presets = linkedMapOf<Int, AiProviderStore.Provider>()
        for ((kind, name) in listOf(
            InuConfig.TRANSCRIBE_PROVIDER_GEMINI to "gemini",
            InuConfig.TRANSCRIBE_PROVIDER_OPENAI to "openai",
            InuConfig.TRANSCRIBE_PROVIDER_GROQ to "groq",
        )) {
            val key = text("ai_provider_${name}_key")
            if (key.isNotEmpty()) presets[kind] = card(kind, name, key, chat = text("ai_chat_${name}_model"),
                voice = text("ai_transcribe_${name}_model"))
        }
        val openrouter = text("ai_chat_openrouter_key")
        if (openrouter.isNotEmpty()) presets[InuConfig.AI_PROVIDER_OPENROUTER] = card(InuConfig.AI_PROVIDER_OPENROUTER, "openrouter", openrouter, chat = text("ai_chat_openrouter_model"))
        val cloudflare = text("ai_transcribe_cf_api_token")
        if (cloudflare.isNotEmpty()) presets[InuConfig.TRANSCRIBE_PROVIDER_CF] = card(InuConfig.TRANSCRIBE_PROVIDER_CF, "cloudflare", cloudflare,
            voice = text("ai_transcribe_cf_model"), account = text("ai_transcribe_cf_account_id"))

        val chatUrl = text("ai_chat_custom_url")
        val voiceUrl = text("ai_transcribe_custom_url").trimEnd('/').removeSuffix("/audio/transcriptions")
        val chatKey = text("ai_chat_custom_key")
        val voiceKey = text("ai_transcribe_custom_key")
        val shared = chatUrl.isNotEmpty() && voiceUrl.isNotEmpty() &&
            AiComposeHelper.normalizeBase(chatUrl) == AiComposeHelper.normalizeBase(voiceUrl) &&
            (chatKey == voiceKey || chatKey.isEmpty() || voiceKey.isEmpty())
        val chat = if (chatUrl.isNotEmpty()) card(InuConfig.TRANSCRIBE_PROVIDER_CUSTOM, "custom-chat", chatKey.ifEmpty { if (shared) voiceKey else "" },
            chatUrl, text("ai_chat_custom_name"), text("ai_chat_custom_model"),
            voice = if (shared) text("ai_transcribe_custom_model") else "") else null
        val voice = if (voiceUrl.isNotEmpty() && !shared) card(InuConfig.TRANSCRIBE_PROVIDER_CUSTOM, "custom-voice", voiceKey,
            voiceUrl, text("ai_transcribe_custom_name"), voice = text("ai_transcribe_custom_model")) else null

        val chatKind = legacy.int("ai_chat_active_provider") ?: InuConfig.TRANSCRIBE_PROVIDER_GEMINI
        val voiceKind = legacy.int("ai_transcribe_provider") ?: InuConfig.TRANSCRIBE_PROVIDER_GROQ
        val chatId = if (chatKind == InuConfig.TRANSCRIBE_PROVIDER_CUSTOM) chat?.id else presets[chatKind]?.takeIf { chatKind != InuConfig.TRANSCRIBE_PROVIDER_CF }?.id
        val voiceId = if (voiceKind == InuConfig.TRANSCRIBE_PROVIDER_CUSTOM) (voice ?: chat)?.id else presets[voiceKind]?.takeIf { voiceKind != InuConfig.AI_PROVIDER_OPENROUTER }?.id
        val providers = presets.values + listOfNotNull(chat, voice)
        if (providers.isEmpty()) return emptyMap()

        val cards = JSONArray()
        for (provider in providers) {
            cards.put(JSONObject()
                .put("id", provider.id).put("kind", provider.kind).put("name", provider.name).put("url", provider.url)
                .put("key", provider.key).put("account", provider.accountId)
                .put("chat", provider.chatModel).put("voice", provider.voiceModel))
        }
        return mapOf("ai_providers" to cards.toString(), "ai_chat_provider_id" to chatId.orEmpty(),
            "ai_voice_provider_id" to voiceId.orEmpty())
    }

    private const val RELEASE_LITE_LOW = 2076
    private const val RELEASE_LITE_MEDIUM = 7262
    private const val RELEASE_LITE_HIGH = 35906

    enum class Performance { LOW, MEDIUM, HIGH }

    class LiteModePlan(val maskToWrite: Int?, val invalidKeys: Set<String> = emptySet()) {
        fun stateAfter(maskCommitted: Boolean): Map<String, Any> =
            if (maskToWrite == null || maskCommitted) mapOf(PENDING_LITE_MODE to false) else emptyMap()
    }

    fun planLiteMode(mainconfig: Map<String, Any?>, pending: Boolean, performance: Performance): LiteModePlan? {
        if (!pending) return null
        val invalid = linkedSetOf<String>()
        val stock = CheckedPrefs(mainconfig, invalid)
        if (stock.int("lite_mode6") != null) return LiteModePlan(null)
        for (version in 5 downTo 2) {
            var mask = stock.int("lite_mode$version") ?: continue
            if (version <= 2) mask = mask or 65536
            if (version <= 3) mask = mask or 131072
            return LiteModePlan(mask and (1 shl 18).inv(), invalid)
        }
        stock.int("lite_mode")?.let { return LiteModePlan(if (it == 4095) RELEASE_LITE_HIGH else it, invalid) }

        val light = stock.int("light_mode")
        var mask = if (light != null) {
            if (light and 1 != 0) RELEASE_LITE_LOW else RELEASE_LITE_HIGH
        } else when (performance) {
            Performance.LOW -> RELEASE_LITE_LOW
            Performance.MEDIUM -> RELEASE_LITE_MEDIUM
            Performance.HIGH -> RELEASE_LITE_HIGH
        }
        fun override(flag: Int, enabled: Boolean?) {
            if (enabled != null) mask = if (enabled) mask or flag else mask and flag.inv()
        }
        override(2, stock.bool("loopStickers"))
        override(1024, stock.bool("autoplay_video")?.let { it || stock.bool("autoplay_video_liteforce") == true })
        override(2048, stock.bool("autoplay_gif"))
        override(256, stock.bool("chatBlur"))
        return LiteModePlan(mask, invalid)
    }
}
