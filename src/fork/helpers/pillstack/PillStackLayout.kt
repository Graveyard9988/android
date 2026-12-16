package desu.inugram.helpers.pillstack

import desu.inugram.InuConfig
import desu.inugram.helpers.pillstack.custom.CustomPills

// entiny: active and hidden pills layout management (exteraGram pattern)
object PillStackLayout {

    private val sync = Any()
    private val activePills = ArrayList<Int>()
    private val hiddenPills = ArrayList<Int>()
    private var loaded = false

    private val DEFAULT_ACTIVE = listOf(
        PillType.CACHE.id,
        PillType.PROXY.id,
        PillType.CLOCK.id,
        RateInstances.FIRST_ID,
    )

    fun ensureLoaded() {
        synchronized(sync) {
            if (loaded) return
            loaded = true
            RateInstances.ensureLoaded()
            CustomPills.ensureLoaded()
            val rawActive = InuConfig.PILL_STACK_ACTIVE_PILLS.value
            val rawHidden = InuConfig.PILL_STACK_HIDDEN_PILLS.value
            if (rawActive.isEmpty() && rawHidden.isEmpty()) {
                val layout = InuConfig.PILL_STACK_LAYOUT.value
                val hasCustom = layout.any { !it.enabled }
                if (hasCustom) {
                    for (entry in layout) {
                        if (entry.enabled) activePills.add(entry.item.id) else hiddenPills.add(entry.item.id)
                    }
                    for (rate in RateInstances.getAll()) {
                        if (!activePills.contains(rate.id) && !hiddenPills.contains(rate.id)) {
                            activePills.add(rate.id)
                        }
                    }
                } else {
                    activePills.addAll(DEFAULT_ACTIVE)
                }
                persist()
            } else {
                activePills.clear()
                activePills.addAll(parseList(rawActive))
                hiddenPills.clear()
                hiddenPills.addAll(parseList(rawHidden).filter { !activePills.contains(it) })
            }
            sanitize()
        }
    }

    private fun parseList(data: String): List<Int> {
        if (data.isBlank()) return emptyList()
        return data.split(",").mapNotNull { it.trim().toIntOrNull() }.distinct()
    }

    private fun serializeList(list: List<Int>): String = list.joinToString(",")

    private fun persist() {
        InuConfig.PILL_STACK_ACTIVE_PILLS.value = serializeList(activePills)
        InuConfig.PILL_STACK_HIDDEN_PILLS.value = serializeList(hiddenPills)
    }

    fun sanitize() {
        val allKnown = (PillType.entries.map { it.id } + RateInstances.getAll().map { it.id } +
            CustomPills.ids() + PluginPills.knownIds()).toSet()
        activePills.retainAll { allKnown.contains(it) }
        hiddenPills.retainAll { allKnown.contains(it) && !activePills.contains(it) }
        for (id in allKnown) {
            if (!activePills.contains(id) && !hiddenPills.contains(id)) {
                hiddenPills.add(id)
            }
        }
    }

    fun getActivePills(): ArrayList<Int> {
        ensureLoaded()
        synchronized(sync) { return ArrayList(activePills) }
    }

    fun getHiddenPills(): ArrayList<Int> {
        ensureLoaded()
        synchronized(sync) {
            sanitize()
            return ArrayList(hiddenPills)
        }
    }

    fun saveLayout(active: List<Int>, hidden: List<Int>) {
        ensureLoaded()
        synchronized(sync) {
            activePills.clear()
            activePills.addAll(active)
            hiddenPills.clear()
            hiddenPills.addAll(hidden)
            sanitize()
            persist()
        }
    }

    fun setPillActive(id: Int, active: Boolean) {
        ensureLoaded()
        synchronized(sync) {
            activePills.remove(id)
            hiddenPills.remove(id)
            if (active) {
                PluginPills.remember(id)
                activePills.add(id)
            } else hiddenPills.add(id)
            if (!active) unpin(id)
            persist()
        }
    }

    fun assignments(): Map<Int, Int> = InuConfig.PILL_STACK_SLOTS.value.split(',').mapNotNull {
        val id = it.substringBefore(':').toIntOrNull() ?: return@mapNotNull null
        val slot = it.substringAfter(':', "").toIntOrNull() ?: return@mapNotNull null
        if (slot in 0..2) id to slot else null
    }.toMap()

    fun assign(id: Int, slot: Int?) {
        unpin(id)
        saveAssignment(id, slot)
    }

    private fun saveAssignment(id: Int, slot: Int?) {
        val slots = assignments().toMutableMap()
        if (slot == null) slots.remove(id) else slots[id] = slot
        InuConfig.PILL_STACK_SLOTS.value = slots.entries.joinToString(",") { "${it.key}:${it.value}" }
    }

    fun buckets(ids: List<Int> = PillRegistry.activePillIds()): List<List<Int>> {
        val count = InuConfig.PILL_STACK_VISIBLE_COUNT.value.coerceIn(1, 3)
        val slots = assignments()
        val result = List(count) { ArrayList<Int>() }
        val pins = parseList(InuConfig.PILL_STACK_PINNED.value).filter { it in ids }
        val reserved = pins.mapNotNull { slots[it] }.toSet()
        val free = result.indices.filter { it !in reserved }
        var autoIndex = 0
        for ((i, id) in ids.withIndex()) {
            val choice = slots[id]?.takeIf { it < count }
            val index = when {
                choice != null && (id in pins || choice !in reserved || free.isEmpty()) -> choice
                free.isEmpty() || free.size == count -> i % count
                else -> free[autoIndex++ % free.size]
            }
            result[index].add(id)
        }
        return result
    }

    fun pinned(ids: List<Int>): Int? {
        val slots = assignments()
        val count = InuConfig.PILL_STACK_VISIBLE_COUNT.value.coerceIn(1, 3)
        return parseList(InuConfig.PILL_STACK_PINNED.value).firstOrNull { it in ids && (slots[it] ?: 0) < count }
    }

    fun togglePin(id: Int) {
        val groups = buckets()
        val index = groups.indexOfFirst { id in it }
        if (index < 0) return
        val current = pinned(groups[index])
        val pins = parseList(InuConfig.PILL_STACK_PINNED.value).filterNot { it == current || it == id }.toMutableList()
        if (current != id) {
            saveAssignment(id, index)
            pins.add(0, id)
        }
        InuConfig.PILL_STACK_PINNED.value = serializeList(pins)
    }

    private fun unpin(id: Int) {
        val pins = parseList(InuConfig.PILL_STACK_PINNED.value)
        if (id in pins) InuConfig.PILL_STACK_PINNED.value = serializeList(pins - id)
    }

    fun forget(id: Int) {
        ensureLoaded()
        synchronized(sync) {
            activePills.remove(id)
            hiddenPills.remove(id)
            assign(id, null)
            persist()
        }
    }

    fun resetLayout() {
        ensureLoaded()
        synchronized(sync) {
            activePills.clear()
            activePills.addAll(DEFAULT_ACTIVE)
            hiddenPills.clear()
            InuConfig.PILL_STACK_SLOTS.value = ""
            InuConfig.PILL_STACK_PINNED.value = ""
            InuConfig.PILL_STACK_LAST_ACTIVE.value = ""
            sanitize()
            persist()
        }
    }
}
