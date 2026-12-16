package desu.inugram.helpers.pillstack

import android.content.SharedPreferences
import android.os.Build
import android.text.Editable
import android.text.TextWatcher
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.ViewTreeObserver
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.LinearLayout
import desu.inugram.InuConfig
import desu.inugram.helpers.theme.NonIslandHelper
import org.telegram.messenger.AndroidUtilities
import org.telegram.messenger.LocaleController
import org.telegram.ui.ActionBar.Theme
import org.telegram.ui.Components.FragmentSearchField
import org.telegram.ui.Components.LayoutHelper
import org.telegram.ui.DialogsActivity

// entiny: glues a row of PillStackView "slots" onto the search field, exteraGram/exteraless-style -- 6dp margins, own child, not routed through the shared additionalIconsLayout (that's sized for one small icon and clips a wide pill's tail). With PILL_STACK_IN_HEADER the same row lives in the action bar menu, left of the icons.
class PillStackController(
    private val searchField: ViewGroup,
    private val headerHost: ViewGroup?,
    private val editText: EditText?,
    private val dialogs: DialogsActivity?,
) {

    private val events = dialogs?.let { PillLive(it) }
    private var host: ViewGroup = resolveHost()
    private var rowLayout: LinearLayout? = null
    private val slots = ArrayList<PillStackView>()
    private var attached = false
    // entiny: pills must not pop in while the dialogs screen is covered (e.g. search auto-clear when a chat opens)
    private var screenOn = true
    // entiny: the search screen keeps the search field visible, so focus/text alone is not enough to keep the pills out of it
    private var searchOpen = false
    // entiny: the forum topics panel slides over the dialogs screen, which stays visible, so the screen probe alone cannot hide the pills
    private var sideFragmentOpen = false

    private val screenProbe = object : View(searchField.context) {
        override fun onVisibilityAggregated(isVisible: Boolean) {
            super.onVisibilityAggregated(isVisible)
            setScreenVisible(isVisible)
        }

        override fun onVisibilityChanged(changedView: View, visibility: Int) {
            super.onVisibilityChanged(changedView, visibility)
            if (Build.VERSION.SDK_INT < 24 && isAttachedToWindow) setScreenVisible(isShown && windowVisibility == VISIBLE)
        }

        override fun onWindowVisibilityChanged(visibility: Int) {
            super.onWindowVisibilityChanged(visibility)
            if (Build.VERSION.SDK_INT < 24) setScreenVisible(isShown && visibility == VISIBLE)
        }

        private fun setScreenVisible(isVisible: Boolean) {
            if (screenOn == isVisible) return
            screenOn = isVisible
            updateVisibility()
        }
    }

    private val applyChanges = Runnable { if (attached) rebuild() }
    private val changed: () -> Unit = {
        searchField.removeCallbacks(applyChanges)
        searchField.post(applyChanges)
        Unit
    }
    private val prefsListener = SharedPreferences.OnSharedPreferenceChangeListener { _, key ->
        if (key != null && key in REFRESH_KEYS) changed()
        else if (key == InuConfig.PILL_STACK_TIMER.key || key == InuConfig.PILL_STACK_GHOST_UNTIL.key ||
            key == InuConfig.GHOST_MODE_ENABLED.key) events?.refresh()
    }

    init {
        host.addView(screenProbe, FrameLayout.LayoutParams(0, 0))
        host.addOnAttachStateChangeListener(object : View.OnAttachStateChangeListener {
            override fun onViewAttachedToWindow(v: View) {
                attached = true
                PluginPills.listeners.add(changed)
                InuConfig.prefs.registerOnSharedPreferenceChangeListener(prefsListener)
                rebuild()
            }

            override fun onViewDetachedFromWindow(v: View) {
                attached = false
                searchField.removeCallbacks(applyChanges)
                PluginPills.listeners.remove(changed)
                events?.attach(null)
                InuConfig.prefs.unregisterOnSharedPreferenceChangeListener(prefsListener)
            }
        })

        editText?.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {}
            override fun afterTextChanged(s: Editable) {
                updateVisibility()
            }
        })
        // entiny: use global focus listener instead of setOnFocusChangeListener to avoid clobbering stock handler
        editText?.let { field ->
            val listener = ViewTreeObserver.OnGlobalFocusChangeListener { oldFocus, newFocus ->
                if (newFocus === field || oldFocus === field) updateVisibility()
            }
            field.addOnAttachStateChangeListener(object : View.OnAttachStateChangeListener {
                override fun onViewAttachedToWindow(v: View) {
                    v.viewTreeObserver.addOnGlobalFocusChangeListener(listener)
                }

                override fun onViewDetachedFromWindow(v: View) {
                    v.viewTreeObserver.removeOnGlobalFocusChangeListener(listener)
                }
            })
            if (field.isAttachedToWindow) field.viewTreeObserver.addOnGlobalFocusChangeListener(listener)
        }

        if (host.isAttachedToWindow) {
            attached = true
            PluginPills.listeners.add(changed)
            InuConfig.prefs.registerOnSharedPreferenceChangeListener(prefsListener)
            rebuild()
        }
    }

    fun isAttached(): Boolean = attached

    fun onSearchStateChanged(open: Boolean) {
        if (searchOpen == open) return
        searchOpen = open
        updateVisibility()
    }

    fun onSideFragmentChanged(open: Boolean) {
        if (sideFragmentOpen == open) return
        sideFragmentOpen = open
        updateVisibility()
    }

    fun rebuild() {
        moveToHost()
        if (!InuConfig.PILL_STACK_ENABLED.value || (host is FragmentSearchField && NonIslandHelper.globalSearch())) {
            removeRow()
            return
        }
        rowLayout?.visibility = View.GONE
        events?.attach(null)
        val buckets = PillStackLayout.buckets()
        if (buckets.all { it.isEmpty() } && InuConfig.PILL_STACK_LIVE.value == 0) {
            removeRow()
            return
        }

        val slotCount = buckets.size

        var row = rowLayout
        if (row == null) {
            row = PillRow(host.context)
            row.visibility = View.GONE
            row.orientation = LinearLayout.HORIZONTAL
            // entiny: row itself is MATCH_PARENT height (like exteraless's single stackView); center the WRAP_CONTENT slots within it.
            row.gravity = Gravity.CENTER_VERTICAL
            host.addView(row, if (host is LinearLayout) 0 else -1, rowParams())
            rowLayout = row
        }

        while (slots.size > slotCount) {
            val extra = slots.removeAt(slots.size - 1)
            extra.clearPills()
            row.removeView(extra)
        }
        while (slots.size < slotCount) {
            val slot = PillStackView(host.context, dialogs)
            slots.add(slot)
            row.addView(slot, LayoutHelper.createLinear(LayoutHelper.WRAP_CONTENT, LayoutHelper.WRAP_CONTENT))
        }

        val lastActive = readLastActive()
        val resourcesProvider = dialogs?.resourceProvider ?: host as? Theme.ResourcesProvider
        for (i in 0 until slotCount) {
            val slot = slots[i]
            val entries = buckets[i].mapNotNull { PillRegistry.createPill(it, host.context, resourcesProvider) }
            slot.bind(entries, lastActive.getOrNull(i), PillStackLayout.pinned(buckets[i]))
            slot.onCurrentPillChanged = { persistLastActive() }
        }
        updateVisibility()
    }

    private fun resolveHost(): ViewGroup =
        if (headerHost != null && InuConfig.PILL_STACK_IN_HEADER.value) headerHost else searchField

    // entiny: the host is a setting, so rebuilding after a toggle has to carry the row and its probe over to the other container
    private fun moveToHost() {
        val target = resolveHost()
        if (target === host) return
        removeRow()
        host.removeView(screenProbe)
        host = target
        host.addView(screenProbe, FrameLayout.LayoutParams(0, 0))
    }

    private fun rowParams(): ViewGroup.MarginLayoutParams {
        // entiny: tighter gap on the menu side, so the pill sits closer to the three dots
        val menuSide = 2f
        val otherSide = 10f
        val left = if (LocaleController.isRTL) menuSide else otherSide
        val right = if (LocaleController.isRTL) otherSide else menuSide
        if (host is LinearLayout) {
            return LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.MATCH_PARENT
            ).apply {
                leftMargin = AndroidUtilities.dp(left)
                rightMargin = AndroidUtilities.dp(right)
            }
        }
        return LayoutHelper.createFrame(
            LayoutHelper.WRAP_CONTENT, LayoutHelper.MATCH_PARENT.toFloat(),
            (if (LocaleController.isRTL) Gravity.LEFT else Gravity.RIGHT) or Gravity.CENTER_VERTICAL,
            left, 0f, right, 0f
        )
    }

    private fun readLastActive(): List<Int> =
        InuConfig.PILL_STACK_LAST_ACTIVE.value.split(",").mapNotNull { it.toIntOrNull() }

    private fun persistLastActive() {
        InuConfig.PILL_STACK_LAST_ACTIVE.value = slots.joinToString(",") { (it.getCurrentPillId() ?: -1).toString() }
    }

    private fun removeRow() {
        rowLayout?.visibility = View.GONE
        events?.attach(null)
        if (!InuConfig.PILL_STACK_ENABLED.value) desu.inugram.helpers.pillstack.custom.PillRequest.clear()
        val row = rowLayout ?: return
        for (slot in slots) slot.clearPills()
        slots.clear()
        host.removeView(row)
        rowLayout = null
    }

    private fun updateVisibility() {
        val searchActive = searchOpen || editText?.hasFocus() == true || !editText?.text.isNullOrEmpty()
        val show = attached && !searchActive && !sideFragmentOpen && screenOn && InuConfig.PILL_STACK_ENABLED.value
        val target = if (show && InuConfig.PILL_STACK_LIVE.value != 0)
            slots.lastOrNull { it.getPillsCount() > 0 && !it.isPinned() } ?: slots.firstOrNull { it.getPillsCount() == 0 }
        else null
        if (!show) rowLayout?.visibility = View.GONE
        events?.attach(target)
        for (slot in slots) slot.visibility = if (slot.getPillsCount() > 0 || slot === target) View.VISIBLE else View.GONE
        if (show) rowLayout?.visibility = View.VISIBLE
    }

    fun updateColors() {
        for (slot in slots) slot.updateColors()
    }

    class PillRow(context: android.content.Context) : LinearLayout(context) {
        override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
            val maxWidth = (AndroidUtilities.displaySize.x * 0.64f).toInt()
            val limit = if (MeasureSpec.getMode(widthMeasureSpec) == MeasureSpec.UNSPECIFIED) maxWidth
                else minOf(MeasureSpec.getSize(widthMeasureSpec), maxWidth)
            val gap = AndroidUtilities.dp(6f)
            var count = 0
            for (i in 0 until childCount) {
                val child = getChildAt(i) as PillStackView
                val visible = child.visibility != GONE && child.childCount > 0
                val space = if (visible && count > 0) gap else 0
                val params = child.layoutParams as LayoutParams
                params.leftMargin = if (LocaleController.isRTL) 0 else space
                params.rightMargin = if (LocaleController.isRTL) space else 0
                if (visible) count++
            }
            val available = ((limit - gap * (count - 1)) / count.coerceAtLeast(1)).coerceAtLeast(1)
            for (i in 0 until childCount) (getChildAt(i) as PillStackView).maxSlotWidth = available
            super.onMeasure(widthMeasureSpec, heightMeasureSpec)
        }
    }

    companion object {
        private val REFRESH_KEYS = setOf(
            InuConfig.PILL_STACK_ENABLED.key,
            InuConfig.PILL_STACK_VISIBLE_COUNT.key,
            InuConfig.PILL_STACK_CUSTOM.key,
            InuConfig.PILL_STACK_SECRETS.key,
            InuConfig.PILL_STACK_SLOTS.key,
            InuConfig.PILL_STACK_PINNED.key,
            InuConfig.PILL_STACK_ROTATE.key,
            InuConfig.PILL_STACK_COMPACT.key,
            InuConfig.PILL_STACK_PROXY_COUNTRY.key,
            InuConfig.PILL_STACK_LIVE.key,
            InuConfig.PILL_STACK_LAYOUT.key,
            InuConfig.PILL_STACK_ACTIVE_PILLS.key,
            InuConfig.PILL_STACK_HIDDEN_PILLS.key,
            InuConfig.PILL_STACK_RATE_INSTANCES.key,
            InuConfig.PILL_STACK_IN_HEADER.key,
            InuConfig.WEATHER_USE_CURRENT_LOCATION.key,
            InuConfig.WEATHER_LOCATION.key,
            InuConfig.NON_ISLAND_GLOBAL_SEARCH.key,
        )
    }
}
