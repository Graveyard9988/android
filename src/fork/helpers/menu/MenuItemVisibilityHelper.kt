package desu.inugram.helpers.menu

import android.content.res.Resources
import android.view.View
import android.view.ViewGroup
import desu.inugram.InuConfig
import desu.inugram.helpers.ProcessTextConfig
import desu.inugram.helpers.ProcessTextHelper
import desu.inugram.helpers.chat.AttachHideHelper
import org.json.JSONArray
import org.json.JSONObject
import org.telegram.messenger.AndroidUtilities
import org.telegram.messenger.ApplicationLoader
import org.telegram.messenger.LocaleController
import org.telegram.ui.ActionBar.ActionBarMenuItem
import org.telegram.ui.ActionBar.ActionBarMenuSubItem
import org.telegram.ui.ActionBar.ActionBarPopupWindow
import org.telegram.ui.ActionBar.BaseFragment
import java.lang.ref.WeakReference
import java.util.WeakHashMap

data class MenuItemVisibilityEntry(
    val key: String,
    val surface: String,
    val title: String,
    val iconRes: Int,
    val iconName: String = "",
)

object MenuItemVisibilityHelper {
    private const val PREF_KEY = "menu_visibility_catalog"
    private const val BROKEN_POPUP_SURFACE = "ActionBarPopupWindow"
    private val entries = LinkedHashMap<String, MenuItemVisibilityEntry>()
    private var loaded = false
    private var dirty = false

    fun <I : MenuOrderItem> registerOrdered(
        config: MenuOrderConfig<I>,
        item: I?,
        id: Int,
        title: CharSequence?,
        icon: Int,
    ): Boolean {
        if (title.isNullOrBlank()) return true
        if (item != null) {
            config.value.firstOrNull { it.item == item }?.let { return it.enabled }
        }
        val key = "${config.key}:${item?.key ?: "#$id"}"
        if (item == null) discover(key, config.key, title, icon)
        return key !in InuConfig.HIDDEN_MENU_ITEMS.value
    }

    private val orderedConfigs by lazy {
        listOf(
            InuConfig.CHAT_MENU_ITEMS, InuConfig.MESSAGE_MENU_ITEMS,
            InuConfig.DRAWER_MENU_ITEMS, InuConfig.DIALOGS_MENU_ITEMS,
        ).associateBy { it.key }
    }

    fun isManagedConfig(configKey: String): Boolean = configKey in orderedConfigs

    private fun <I : MenuOrderItem> setOrderedEnabled(config: MenuOrderConfig<I>, key: String, enabled: Boolean): Boolean {
        val rows = config.value
        if (rows.none { it.item.key == key }) return false
        config.value = rows.map { if (it.item.key == key) it.copy(enabled = enabled) else it }
        return true
    }

    fun setVisible(key: String, visible: Boolean) {
        val configKey = key.substringBefore(':')
        val itemKey = key.substringAfter(':')
        when (configKey) {
            InuConfig.ATTACH_HIDDEN.key -> {
                AttachHideHelper.setHidden(itemKey, !visible)
                return
            }
            InuConfig.FORMATTING_POPUP_ITEMS.key -> {
                val config = InuConfig.FORMATTING_POPUP_ITEMS
                config.value = config.value.map { if (it.item.key == itemKey) it.copy(enabled = visible) else it }
                return
            }
            InuConfig.SELECTION_PROCESS_TEXT_ITEMS.key -> {
                val config = InuConfig.SELECTION_PROCESS_TEXT_ITEMS
                val rows = config.value ?: ProcessTextHelper.getOrderedActions().map { (action, enabled) ->
                    ProcessTextConfig.Entry(action.key, enabled)
                }
                config.value = if (rows.any { it.key == itemKey }) {
                    rows.map { if (it.key == itemKey) it.copy(enabled = visible) else it }
                } else {
                    rows + ProcessTextConfig.Entry(itemKey, visible)
                }
                return
            }
        }
        val config = orderedConfigs[configKey]
        if (config != null && setOrderedEnabled(config, itemKey, visible)) return
        val hidden = InuConfig.HIDDEN_MENU_ITEMS.value
        InuConfig.HIDDEN_MENU_ITEMS.value = if (visible) hidden - key else hidden + key
    }

    fun resetDiscovered(configKey: String) {
        val prefix = "$configKey:#"
        val hidden = InuConfig.HIDDEN_MENU_ITEMS.value
        val remaining = hidden.filterNotTo(LinkedHashSet()) { it.startsWith(prefix) }
        if (remaining.size != hidden.size) InuConfig.HIDDEN_MENU_ITEMS.value = remaining
    }

    @JvmStatic
    fun onActionBarItemAdded(menu: ActionBarMenuItem, id: Int, title: CharSequence?, iconRes: Int) {
        val surface = menu.inu_getVisibilitySurface()
        if (menu.inu_reorderable) return
        val scope = menu.inu_getVisibilityMenuScope()
        val key = "actionbar:$surface:$scope:$id"
        discover(key, surface, title, iconRes)
    }

    @JvmStatic
    fun actionBarItemHidden(menu: ActionBarMenuItem, id: Int): Boolean =
        !menu.inu_reorderable && isHidden("actionbar:${menu.inu_getVisibilitySurface()}:${menu.inu_getVisibilityMenuScope()}:$id")

    @JvmStatic
    fun source(owner: Class<*>): String = Throwable().stackTrace.firstOrNull {
        it.className != javaClass.name &&
            !it.className.startsWith("${javaClass.name}$") &&
            it.className != owner.name &&
            !it.className.startsWith("${owner.name}$") &&
            (it.className.startsWith("org.telegram.") || it.className.startsWith("desu.inugram."))
    }?.let {
        val method = it.methodName.removePrefix("lambda\$").substringBefore('$')
        "${it.className}/$method"
    }.orEmpty()

    @JvmStatic
    fun sourceSurface(owner: Class<*>): String = surfaceOf(source(owner))

    private fun surfaceOf(source: String): String =
        source.substringBefore('/').substringAfterLast('.').substringBefore('$')

    @JvmStatic
    fun filterOptions(root: ViewGroup, source: String, fragment: BaseFragment?, anchor: View?): Boolean {
        if (source.isEmpty()) return true
        val anchorClass = anchor?.javaClass?.simpleName.orEmpty()
        val surface = surfaceOf(source)
        if ((fragment?.javaClass?.simpleName == "ChatActivity" || surface == "ChatActivity") &&
            anchorClass.startsWith("ChatMessageCell")) return true
        val anchorName = anchor?.let { resourceName(it, it.id) } ?: anchorClass
        val scope = "options:$source:$anchorName"
        var hidden = false
        var visible = false
        visitOptions(root) { child ->
            val row = child as? ActionBarMenuSubItem
            val title = row?.textView?.text
            if (row == null || row.inu_skipMenuVisibility || !row.hasOnClickListeners() || title.isNullOrBlank()) {
                visible = visible || (child !is ActionBarPopupWindow.GapView && child.visibility == View.VISIBLE)
                return@visitOptions
            }
            val key = anonymousKey(row, scope, title)
            discover(key, surface, title, row.iconResId)
            val hideRow = isHidden(key)
            row.inu_setMenuHidden(hideRow)
            hidden = hidden || hideRow
            visible = visible || row.visibility == View.VISIBLE
        }
        if (root is ActionBarPopupWindow.ActionBarPopupWindowLayout) trimMenuGaps(root, hidden)
        flush()
        return !hidden || visible
    }

    private fun visitOptions(root: ViewGroup, visit: (View) -> Unit) {
        if (root is ActionBarPopupWindow.ActionBarPopupWindowLayout) {
            for (index in 0 until root.itemsCount) root.getItemAt(index)?.let(visit)
        } else {
            for (index in 0 until root.childCount) {
                val child = root.getChildAt(index)
                if (child is ActionBarPopupWindow.ActionBarPopupWindowLayout) visitOptions(child, visit) else visit(child)
            }
        }
    }

    @JvmStatic
    fun markConfiguredRows(root: ViewGroup) {
        visitOptions(root) { child ->
            if (child is ActionBarMenuSubItem) child.inu_skipMenuVisibility = true
        }
    }

    @JvmStatic
    fun filterAnonymousActionBarRow(menu: ActionBarMenuItem, row: ActionBarMenuSubItem) {
        val title = row.textView.text
        if (row.inu_skipMenuVisibility || !row.hasOnClickListeners() || title.isNullOrBlank()) return
        val surface = menu.inu_getVisibilitySurface()
        val key = anonymousKey(row, "actionbar-row:$surface:${menu.inu_getVisibilityMenuScope()}", title)
        discover(key, surface, title, row.iconResId)
        row.inu_setMenuHidden(isHidden(key))
    }

    private fun anonymousKey(row: ActionBarMenuSubItem, scope: String, title: CharSequence): String {
        val icon = resourceName(row, row.iconResId).orEmpty()
        val locale = LocaleController.getInstance().currentLocaleInfo?.langCode.orEmpty()
        return "$scope:$icon:$locale:${title.toString().trim()}"
    }

    private fun resourceName(view: View, id: Int): String? = try {
        view.resources.getResourceEntryName(id)
    } catch (_: Resources.NotFoundException) {
        null
    }

    private fun resolveDrawableName(iconRes: Int): String {
        if (iconRes == 0) return ""
        return try {
            ApplicationLoader.applicationContext.resources.getResourceEntryName(iconRes)
        } catch (_: Resources.NotFoundException) {
            ""
        }
    }

    private fun resolveDrawableId(name: String, fallbackId: Int): Int {
        val context = ApplicationLoader.applicationContext ?: return 0
        val res = context.resources
        if (name.isNotEmpty()) {
            val id = res.getIdentifier(name, "drawable", context.packageName)
            if (id != 0) return id
        }
        if (fallbackId != 0) {
            val valid = runCatching { res.getResourceTypeName(fallbackId) == "drawable" }.getOrDefault(false)
            if (valid) return fallbackId
        }
        return 0
    }

    fun discoveredFor(configKey: String): List<MenuItemVisibilityEntry> = synchronized(this) {
        ensureLoaded()
        val prefix = "$configKey:#"
        entries.values
            .filter { it.surface == configKey && it.key.startsWith(prefix) }
            .sortedWith(compareBy({ it.title.lowercase() }, { it.key }))
    }

    fun items(surfaceFilter: String?): List<MenuItemVisibilityEntry> = synchronized(this) {
        ensureLoaded()
        val attachSurface = InuConfig.ATTACH_HIDDEN.key
        val discovered = entries.values.filter { entry ->
            if (surfaceFilter != null && entry.surface != surfaceFilter ||
                surfaceFilter == null && entry.surface == attachSurface
            ) return@filter false
            val config = entry.key.substringBefore(':')
            !isManagedConfig(config) || entry.key.substringAfter(':').startsWith('#') &&
                (surfaceFilter != null || entry.surface != config)
        }
        val visible = if (surfaceFilter == attachSurface) {
            val attach = AttachHideHelper.items.map {
                MenuItemVisibilityEntry("$attachSurface:${it.key}", attachSurface, LocaleController.getString(it.titleRes), it.iconRes)
            }
            (attach + discovered).distinctBy { it.key }
        } else discovered
        visible.sortedWith(compareBy({ it.surface }, { it.title.lowercase() }, { it.key }))
    }

    @JvmStatic
    fun isHidden(key: String): Boolean {
        val configKey = key.substringBefore(':')
        val itemKey = key.substringAfter(':')
        when (configKey) {
            InuConfig.ATTACH_HIDDEN.key -> return AttachHideHelper.isHidden(itemKey)
            InuConfig.FORMATTING_POPUP_ITEMS.key ->
                return InuConfig.FORMATTING_POPUP_ITEMS.value.any { it.item.key == itemKey && !it.enabled }
            InuConfig.SELECTION_PROCESS_TEXT_ITEMS.key ->
                return InuConfig.SELECTION_PROCESS_TEXT_ITEMS.value?.none { it.key == itemKey && it.enabled } ?: false
        }
        val ordered = orderedConfigs[configKey]?.value?.firstOrNull { it.item.key == itemKey }
        return ordered?.let { !it.enabled } ?: (key in InuConfig.HIDDEN_MENU_ITEMS.value)
    }

    private fun discover(key: String, surface: String, title: CharSequence?, iconRes: Int) {
        if (surface.isEmpty() || surface == BROKEN_POPUP_SURFACE) return
        val label = title?.toString()?.trim().orEmpty()
        if (label.isEmpty()) return
        val iconName = resolveDrawableName(iconRes)
        synchronized(this) {
            ensureLoaded()
            val previous = entries[key]
            val entry = MenuItemVisibilityEntry(key, surface, label, iconRes, iconName)
            if (previous != entry) {
                entries[key] = entry
                if (!dirty) {
                    dirty = true
                    AndroidUtilities.runOnUIThread({ flush() }, 250)
                }
            }
        }
    }

    private fun ensureLoaded() {
        if (loaded) return
        loaded = true
        val json = runCatching { InuConfig.prefs.getString(PREF_KEY, "") }.getOrNull().orEmpty()
        if (json.isEmpty()) return
        runCatching {
            val array = JSONArray(json)
            for (i in 0 until array.length()) {
                val item = array.getJSONObject(i)
                val surface = item.optString("s")
                // entiny: drop stale entries collected before inner popup layout frames were skipped
                if (surface == BROKEN_POPUP_SURFACE) {
                    dirty = true
                    continue
                }
                val key = item.getString("k")
                val iconName = item.optString("n")
                val iconRes = resolveDrawableId(iconName, item.optInt("i"))
                val resolvedName = iconName.ifEmpty { resolveDrawableName(iconRes) }
                if (resolvedName != iconName) dirty = true
                entries[key] = MenuItemVisibilityEntry(key, surface, item.optString("t"), iconRes, resolvedName)
            }
        }
        if (dirty) AndroidUtilities.runOnUIThread({ flush() }, 250)
    }

    private val hiddenMenuGaps = WeakHashMap<ActionBarPopupWindow.ActionBarPopupWindowLayout, ArrayList<WeakReference<View>>>()

    @JvmStatic
    fun trimMenuGaps(layout: ActionBarPopupWindow.ActionBarPopupWindowLayout, hasHiddenRows: Boolean) {
        val hidden = hiddenMenuGaps[layout]
        if (hidden != null && hidden.isNotEmpty()) {
            for (gap in hidden) gap.get()?.visibility = View.VISIBLE
            hidden.clear()
        }
        if (!hasHiddenRows) return
        var hasVisibleRow = false
        var pendingGap: View? = null
        for (i in 0 until layout.itemsCount) {
            val row = layout.getItemAt(i) ?: continue
            if (row.visibility != View.VISIBLE) continue
            if (row is ActionBarPopupWindow.GapView) {
                if (hasVisibleRow && pendingGap == null) {
                    pendingGap = row
                } else {
                    hideMenuGap(layout, row)
                }
            } else {
                hasVisibleRow = true
                pendingGap = null
            }
        }
        if (pendingGap != null) hideMenuGap(layout, pendingGap)
    }

    private fun hideMenuGap(layout: ActionBarPopupWindow.ActionBarPopupWindowLayout, gap: View) {
        gap.visibility = View.GONE
        hiddenMenuGaps.getOrPut(layout) { ArrayList() }.add(WeakReference(gap))
    }

    @JvmStatic
    fun flush() = synchronized(this) {
        if (!dirty) return@synchronized
        val array = JSONArray()
        for (entry in entries.values) {
            val obj = JSONObject().put("k", entry.key).put("s", entry.surface).put("t", entry.title)
            if (entry.iconName.isNotEmpty()) obj.put("n", entry.iconName)
            array.put(obj)
        }
        InuConfig.prefs.edit().putString(PREF_KEY, array.toString()).apply()
        dirty = false
    }
}

class ActionBarMenuVisibility {
    private var explicitSurface: String? = null
    private var fallbackSurface: String? = null
    private val requestedVisibility = HashMap<Int, Boolean>()
    private val hiddenSubItems = HashSet<Int>()

    fun clear() {
        requestedVisibility.clear()
        hiddenSubItems.clear()
    }

    fun setSurface(surface: String?) {
        explicitSurface = surface
    }

    fun resolveSurface(menu: ActionBarMenuItem, fragment: BaseFragment?): String {
        val explicit = explicitSurface
        if (!explicit.isNullOrEmpty()) return explicit
        if (fragment != null) return fragment.javaClass.simpleName
        return fallbackSurface ?: MenuItemVisibilityHelper.sourceSurface(ActionBarMenuItem::class.java)
            .ifEmpty { menu.context.javaClass.simpleName }
            .also { fallbackSurface = it }
    }

    fun setRequested(id: Int, visible: Boolean) {
        requestedVisibility[id] = visible
    }

    fun hideAll(popupLayout: ActionBarPopupWindow.ActionBarPopupWindowLayout?) {
        if (popupLayout == null) return
        for (i in 0 until popupLayout.itemsCount) {
            val item = popupLayout.getItemAt(i) ?: continue
            val tag = item.tag
            if (tag is Int && requestedVisibility.containsKey(tag)) {
                requestedVisibility[tag] = false
            }
            item.visibility = View.GONE
        }
    }

    fun register(menu: ActionBarMenuItem, id: Int, view: View?, iconRes: Int) {
        val title = when (view) {
            is ActionBarMenuSubItem -> view.textView.text
            is android.widget.TextView -> view.text
            else -> null
        }
        register(menu, id, title, iconRes)
    }

    fun register(menu: ActionBarMenuItem, id: Int, title: CharSequence?, iconRes: Int) {
        if (!requestedVisibility.containsKey(id)) requestedVisibility[id] = true
        MenuItemVisibilityHelper.onActionBarItemAdded(menu, id, title, iconRes)
    }

    fun refresh(menu: ActionBarMenuItem): Boolean {
        val popupLayout = menu.popupLayout ?: return false
        var hasHidden = false
        var hasVisibleItems = false
        for (i in 0 until popupLayout.itemsCount) {
            val item = popupLayout.getItemAt(i)
            val tag = item?.tag
            if (tag is Int && requestedVisibility.containsKey(tag)) {
                apply(menu, tag, item)
            } else if (item is ActionBarMenuSubItem) {
                MenuItemVisibilityHelper.filterAnonymousActionBarRow(menu, item)
            }
            if (item == null || item is ActionBarPopupWindow.GapView) continue
            hasHidden = hasHidden || when {
                item is ActionBarMenuSubItem -> item.inu_isMenuHidden()
                tag is Int -> hiddenSubItems.contains(tag)
                else -> false
            }
            hasVisibleItems = hasVisibleItems || item.visibility == View.VISIBLE
        }
        MenuItemVisibilityHelper.trimMenuGaps(popupLayout, hasHidden)
        MenuItemVisibilityHelper.flush()
        return !hasHidden || hasVisibleItems
    }

    fun apply(menu: ActionBarMenuItem, id: Int, view: View?) {
        if (view == null) return
        val previousVisibility = view.visibility
        val hidden = MenuItemVisibilityHelper.actionBarItemHidden(menu, id)
        if (view is ActionBarMenuSubItem) {
            view.inu_setMenuHidden(hidden)
        } else if (hidden || hiddenSubItems.remove(id)) {
            if (hidden) hiddenSubItems.add(id)
            val wanted = requestedVisibility[id] ?: true
            view.visibility = if (hidden || !wanted) View.GONE else View.VISIBLE
        }
        if (previousVisibility != view.visibility) menu.measurePopup = true
    }
}
