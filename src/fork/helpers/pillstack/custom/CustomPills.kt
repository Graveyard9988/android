package desu.inugram.helpers.pillstack.custom

import desu.inugram.InuConfig
import desu.inugram.helpers.pillstack.PillRegistry
import desu.inugram.helpers.pillstack.PillStackLayout
import org.json.JSONArray
import org.json.JSONObject

internal object CustomPills {
    const val MAX_COUNT = 32
    private val range = 1000 until 1000 + MAX_COUNT
    private val specs = LinkedHashMap<Int, PillSpec>()
    private var loaded = false

    fun ensureLoaded() {
        if (loaded) return
        loaded = true
        val array = runCatching { JSONArray(InuConfig.PILL_STACK_CUSTOM.value) }.getOrNull() ?: return
        for (i in 0 until array.length()) {
            val spec = runCatching { PillSpec.parse(array.getJSONObject(i), true) }.getOrNull() ?: continue
            if (spec.id in range && spec.source in TelegramPills.sources) register(spec)
        }
    }

    fun ids(): Set<Int> {
        ensureLoaded()
        return specs.keys
    }

    fun get(id: Int): PillSpec? {
        ensureLoaded()
        return specs[id]
    }

    fun canAdd() = ids().size < range.count()

    private fun secretStore() = runCatching { JSONObject(InuConfig.PILL_STACK_SECRETS.value) }.getOrNull() ?: JSONObject()

    fun keys(id: Int): Map<String, String> {
        val obj = secretStore().optJSONObject(id.toString()) ?: return emptyMap()
        return obj.keys().asSequence().associateWith { obj.getString(it) }
    }

    private fun register(spec: PillSpec) {
        specs[spec.id] = spec
        PillRegistry.register(PillRegistry.PillInfo(spec.id, PillStyle.resource(spec.icon)) { context, theme ->
            CustomPill(context, theme, spec)
        })
    }

    fun save(draft: PillSpec, keys: Map<String, String>): Boolean {
        PillStackLayout.ensureLoaded()
        if (!draft.valid()) return false
        val adding = draft.id == 0
        val id = if (adding) range.firstOrNull { it !in specs } ?: return false else draft.id
        if (!adding && id !in specs) return false
        val spec = draft.copy(id = id)
        val old = specs[id]
        if (old != null && old.http) {
            val previousKeys = this.keys(id)
            if (!spec.http || old.url != spec.url || old.method != spec.method || old.body != spec.body ||
                old.headers != spec.headers || previousKeys != keys) PillRequest.forget(old, previousKeys)
        }
        register(spec)
        persist(id, keys.filterKeys { it in spec.secretNames() })
        if (adding) PillStackLayout.setPillActive(id, true)
        return true
    }

    fun remove(id: Int) {
        val spec = specs.remove(id) ?: return
        if (spec.http) PillRequest.forget(spec, keys(id))
        PillRegistry.unregister(id)
        PillStackLayout.forget(id)
        persist(id, emptyMap())
    }

    private fun persist(id: Int, keys: Map<String, String>) {
        val store = secretStore()
        if (keys.isEmpty()) store.remove(id.toString()) else store.put(id.toString(), JSONObject(keys))
        val editor = InuConfig.prefs.edit()
        InuConfig.PILL_STACK_SECRETS.unsafeSet(store.toString(), editor)
        InuConfig.PILL_STACK_CUSTOM.unsafeSet(JSONArray(specs.values.map { it.json(true) }).toString(), editor)
        editor.apply()
    }
}
