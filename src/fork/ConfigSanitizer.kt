package desu.inugram

import android.content.SharedPreferences
import android.util.Log
import org.telegram.messenger.BuildConfig

object ConfigSanitizer {
    fun loadAll(
        prefs: SharedPreferences,
        items: List<InuConfig.Item<*>>,
        stateKeys: Set<String> = InuConfig.stateKeys,
        keyPrefixes: List<String> = InuConfig.keyPrefixes,
    ) {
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

        val activeKeys = items.mapTo(HashSet(items.size * 2)) { it.key }
        if (BuildConfig.INU_PLUGINLESS) {
            activeKeys.add("chat_plugin_actions")
            activeKeys.add("message_plugin_actions")
        }
        for (key in prefs.all.keys) {
            if (isPreserved(key, activeKeys, stateKeys, keyPrefixes)) continue
            if (editor == null) editor = prefs.edit()
            editor.remove(key)
        }
        editor?.apply()
    }

    private fun isPreserved(
        key: String,
        activeKeys: Set<String>,
        stateKeys: Set<String>,
        keyPrefixes: List<String>,
    ): Boolean =
        key in activeKeys ||
            key in stateKeys ||
            key.contains("plugin") ||
            keyPrefixes.any { key.startsWith(it) }
}
