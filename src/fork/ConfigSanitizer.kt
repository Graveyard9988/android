package desu.inugram

import android.content.SharedPreferences
import android.util.Log
import org.telegram.messenger.BuildConfig

object ConfigSanitizer {
    private val stateKeys = setOf(
        "menu_visibility_catalog",
        "profile_settings_discovered",
        "poll_last_multiple",
        "poll_last_open_answers",
        "poll_last_shuffle",
    )

    private val stateKeyPrefixes = listOf(
        "blocked_messages_extra:",
        "feed_excluded_channels:",
        "forum_display:",
        "last_folder_",
        "remove_theme:",
        "remove_wallpaper:",
    )

    fun loadAll(prefs: SharedPreferences, items: List<InuConfig.Item<*>>) {
        var editor: SharedPreferences.Editor? = null
        for (item in items) {
            val broken = try {
                item.load(prefs)
                val v = item.value
                v is Float && !v.isFinite()
            } catch (e: Exception) {
                true
            }
            if (!broken) continue
            Log.w("ConfigSanitizer", "reset broken setting ${item.key}")
            if (editor == null) editor = prefs.edit()
            editor.remove(item.key)
            item.reset()
        }

        val activeKeys = items.mapTo(HashSet()) { it.key }
        if (BuildConfig.INU_PLUGINLESS) {
            activeKeys.add("chat_plugin_actions")
            activeKeys.add("message_plugin_actions")
        }
        for (key in prefs.all.keys) {
            if (key in activeKeys || key in stateKeys || stateKeyPrefixes.any { key.startsWith(it) }) continue
            if (editor == null) editor = prefs.edit()
            editor.remove(key)
        }
        editor?.apply()
    }
}
