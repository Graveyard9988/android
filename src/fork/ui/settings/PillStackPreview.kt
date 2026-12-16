package desu.inugram.ui.settings

import android.content.Context
import android.view.Gravity
import android.widget.FrameLayout
import desu.inugram.InuConfig
import desu.inugram.helpers.pillstack.PillRegistry
import desu.inugram.helpers.pillstack.PillStackController
import desu.inugram.helpers.pillstack.PillStackLayout
import desu.inugram.helpers.pillstack.PillStackView
import desu.inugram.helpers.pillstack.PluginPills
import org.telegram.ui.ActionBar.Theme
import org.telegram.ui.Components.LayoutHelper

internal class PillStackPreview(context: Context, private val theme: Theme.ResourcesProvider?) : FrameLayout(context) {
    private val row = PillStackController.PillRow(context)
    private var signature: List<Any> = emptyList()

    init {
        row.gravity = Gravity.CENTER
        addView(row, LayoutHelper.createFrame(LayoutHelper.WRAP_CONTENT, LayoutHelper.WRAP_CONTENT, Gravity.CENTER))
    }

    fun update(buckets: List<List<Int>>) {
        val pins = buckets.map { PillStackLayout.pinned(it) }
        val config = listOf(buckets, pins, InuConfig.PILL_STACK_COMPACT.value, InuConfig.PILL_STACK_CUSTOM.value,
            InuConfig.PILL_STACK_RATE_INSTANCES.value, InuConfig.PILL_STACK_LAST_ACTIVE.value, PluginPills.revision,
            InuConfig.PILL_STACK_PROXY_COUNTRY.value, InuConfig.WEATHER_LOCATION.value, InuConfig.WEATHER_USE_CURRENT_LOCATION.value)
        if (signature == config) return
        signature = config
        val selected = InuConfig.PILL_STACK_LAST_ACTIVE.value.split(",").map { it.toIntOrNull() }
        row.removeAllViews()
        for ((i, group) in buckets.withIndex()) {
            if (group.isEmpty()) continue
            val slot = PillStackView(context)
            slot.preview = true
            slot.bind(group.mapNotNull { PillRegistry.createPill(it, context, theme) }, selected.getOrNull(i), pins[i])
            row.addView(slot, LayoutHelper.createLinear(LayoutHelper.WRAP_CONTENT, LayoutHelper.WRAP_CONTENT))
        }
    }
}
