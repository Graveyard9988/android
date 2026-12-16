package desu.inugram.helpers.pillstack

import android.content.Context
import androidx.annotation.Keep
import desu.inugram.InuConfig
import desu.inugram.helpers.pillstack.custom.FacePill
import desu.inugram.helpers.pillstack.custom.PillFace
import desu.inugram.helpers.pillstack.custom.PillIcon
import desu.inugram.helpers.pillstack.custom.PillStyle
import org.json.JSONObject
import org.telegram.messenger.AndroidUtilities
import org.telegram.messenger.FileLog
import org.telegram.ui.ActionBar.Theme

@Keep
object PluginPills {
    private class Entry(
        val owner: Any,
        val token: Int,
        val key: String,
        val id: Int,
        var title: String,
        var face: PillFace,
        val click: (Boolean) -> Unit,
        val secondary: Boolean,
    ) {
        val views = mutableSetOf<PluginView>()
    }

    private class PluginView(context: Context, theme: Theme.ResourcesProvider?, val entry: Entry) :
        FacePill(context, theme, entry.id) {
        init { showFace(entry.face) }

        override fun getRefreshInterval() = 0L
        override fun onUpdateData(force: Boolean) = showFace(entry.face)
        override fun onPillSelected() {
            super.onPillSelected()
            showFace(entry.face)
        }
        override fun onStackVisibilityChanged(visible: Boolean) {
            super.onStackVisibilityChanged(visible)
            if (visible) showFace(entry.face)
        }
        override fun onPillClicked() { if (entries[entry.id] === entry) fire(entry.key, false) }
        override fun onPillLongClicked(): Boolean {
            if (!entry.secondary) return showPillMenu { addSettingsEntry() }
            if (entries[entry.id] === entry) fire(entry.key, true)
            return true
        }

        override fun onAttachedToWindow() {
            super.onAttachedToWindow()
            entry.views.add(this)
            showFace(entry.face)
        }

        override fun onDetachedFromWindow() {
            entry.views.remove(this)
            super.onDetachedFromWindow()
        }
    }

    private val idRange = 2000..9999
    private val entries = LinkedHashMap<Int, Entry>()
    private val saved by lazy {
        runCatching { JSONObject(InuConfig.PILL_STACK_PLUGINS.value) }.getOrNull() ?: JSONObject()
    }
    private val known by lazy {
        val ids = LinkedHashMap<String, Int>()
        for (key in saved.keys()) {
            val id = saved.optInt(key)
            if (id in idRange && id !in ids.values) ids[key] = id
        }
        ids
    }
    internal val listeners = mutableSetOf<() -> Unit>()
    internal var revision = 0L
        private set

    internal fun knownIds() = known.values
    internal fun title(id: Int) = entries[id]?.title
    internal fun choices() = entries.values.map { it.key to it.title }

    internal fun remember(id: Int) {
        if (id !in idRange) return
        val entry = entries[id] ?: return
        if (saved.optInt(entry.key) != id) InuConfig.PILL_STACK_PLUGINS.value = saved.put(entry.key, id).toString()
    }

    internal fun fire(key: String, secondary: Boolean) {
        if (!InuConfig.PILL_STACK_ENABLED.value) return
        val entry = entries[known[key] ?: return] ?: return
        if (entry.key == key) {
            try {
                entry.click(secondary)
            } catch (e: Exception) {
                FileLog.e(e)
            }
        }
    }

    internal fun publish(owner: Any, token: Int, namespace: String, data: JSONObject, click: (Boolean) -> Unit) {
        val name = data.optString("pillId")
        if (name.length !in 1..64) return
        val key = "$namespace:$name"
        val existing = known[key]?.let { entries[it] }
        val update = existing != null && existing.owner === owner && existing.token == token
        val previous = existing?.takeIf { update }
        val title = data.optString("title", previous?.title ?: name).take(48).ifBlank { name }
        val content = data.optString("text", previous?.face?.text ?: title).replace('\n', ' ').take(128)
        val icon = if (data.has("icon")) icon(data.optString("icon")) else previous?.face?.icon ?: PillIcon.default
        val face = PillFace(content, icon, data.optString("color", previous?.face?.color ?: "NEUTRAL").take(32))
        if (previous != null) {
            val renamed = previous.title != title
            previous.title = title
            previous.face = face
            if (InuConfig.PILL_STACK_ENABLED.value) {
                for (view in previous.views) if (view.isShown) view.showFace(face)
                if (renamed) changed()
            }
            return
        }
        if (existing == null && entries.size >= 128) return
        val id = known[key] ?: idRange.firstOrNull { it !in known.values } ?: return
        known[key] = id
        val entry = Entry(owner, token, key, id, title, face, click, data.optBoolean("secondary"))
        entries[id] = entry
        PillRegistry.register(PillRegistry.PillInfo(id, PillStyle.resource(icon)) { context, theme ->
            PluginView(context, theme, entry)
        })
        changed()
    }

    private fun icon(value: String): PillIcon = when {
        value.startsWith("emoji:") && (value.removePrefix("emoji:").toLongOrNull() ?: 0L) != 0L ->
            PillIcon("custom_emoji", value.removePrefix("emoji:"))
        value in PillStyle.icons -> PillIcon("res", value)
        else -> PillIcon("emoji", value.take(32))
    }

    internal fun remove(owner: Any, token: Int? = null) {
        val removed = entries.values.filter { it.owner === owner && (token == null || it.token == token) }
        if (removed.isEmpty()) return
        for (entry in removed) {
            entries.remove(entry.id)
            PillRegistry.unregister(entry.id)
            if (saved.optInt(entry.key) != entry.id) known.remove(entry.key)
        }
        changed()
    }

    private fun changed() {
        revision++
        if (!InuConfig.PILL_STACK_ENABLED.value) return
        PillStackLayout.ensureLoaded()
        PillStackLayout.sanitize()
        listeners.toList().forEach { it() }
    }

    @Keep
    class PythonHandle internal constructor(private val namespace: String, private val id: String,
        private val callback: Runnable, private val secondary: Runnable?) {
        @Volatile private var disposed = false
        private var registered = false

        fun update(content: String) {
            if (disposed || content.length > 4096) return
            val data = JSONObject(content).put("pillId", id).put("secondary", secondary != null)
            AndroidUtilities.runOnUIThread {
                if (disposed) return@runOnUIThread
                if (registered && known["$namespace:$id"]?.let { entries[it]?.owner } !== this) return@runOnUIThread
                registered = true
                publish(this, 0, namespace, data) { long ->
                    if (!disposed) (if (long) secondary else callback)?.run()
                }
            }
        }

        fun dispose() {
            disposed = true
            AndroidUtilities.runOnUIThread { remove(this) }
        }
    }

    @JvmStatic
    fun registerPython(plugin: String, id: String, content: String, click: Runnable, secondary: Runnable?): PythonHandle {
        require(plugin.isNotBlank() && id.matches(Regex("[a-zA-Z0-9_.-]{1,64}")))
        return PythonHandle("python:$plugin", id, click, secondary).apply { update(content) }
    }
}
