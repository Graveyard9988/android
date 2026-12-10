package desu.inugram.helpers.menu

import android.content.res.Resources
import android.view.View
import android.view.ViewGroup
import desu.inugram.InuConfig
import desu.inugram.helpers.ProcessTextConfig
import desu.inugram.helpers.ProcessTextHelper
import desu.inugram.helpers.chat.AttachHideHelper
import desu.inugram.ui.FormattingPopupConfig
import org.json.JSONArray
import org.json.JSONObject
import org.telegram.messenger.AndroidUtilities
import org.telegram.messenger.LocaleController
import org.telegram.ui.ActionBar.ActionBarMenuItem
import org.telegram.ui.ActionBar.ActionBarMenuSubItem
import org.telegram.ui.ActionBar.ActionBarPopupWindow
import org.telegram.ui.ActionBar.BaseFragment

data class MenuItemVisibilityEntry(
    val key: String,
    val surface: String,
    val title: String,
    val iconRes: Int,
)

object MenuItemVisibilityHelper {
    private const val PREF_KEY = "menu_visibility_catalog"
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
        val key = "${config.key}:${item?.key ?: "#$id"}"
        val entry = config.value.firstOrNull { it.item == item }
        if (item == null) discover(key, config.key, title, icon)
        return entry?.enabled ?: (key !in InuConfig.HIDDEN_MENU_ITEMS.value)
    }

    private val orderedConfigs get() = listOf(
        InuConfig.CHAT_MENU_ITEMS, InuConfig.MESSAGE_MENU_ITEMS,
        InuConfig.DRAWER_MENU_ITEMS, InuConfig.DIALOGS_MENU_ITEMS,
    )

    private fun orderedConfig(key: String): MenuOrderConfig<out MenuOrderItem>? =
        orderedConfigs.firstOrNull { it.key == key.substringBefore(':') }

    private fun listed(entry: MenuOrderEntry<out MenuOrderItem>): Boolean =
        !entry.item.isSlot && (entry.item as? DrawerMenuConfig.Item)?.isDivider != true &&
            entry.item != ChatMenuConfig.Item.ENTINY_MENU && entry.item.isFeatureOn

    private fun <I : MenuOrderItem> setOrderedEnabled(config: MenuOrderConfig<I>, key: String, enabled: Boolean): Boolean {
        val rows = config.value
        if (rows.none { it.item.key == key }) return false
        config.value = rows.map { if (it.item.key == key) it.copy(enabled = enabled) else it }
        return true
    }

    fun setVisible(key: String, visible: Boolean) {
        val itemKey = key.substringAfter(':')
        when (key.substringBefore(':')) {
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
        val config = orderedConfig(key)
        if (config != null && setOrderedEnabled(config, itemKey, visible)) return
        val hidden = InuConfig.HIDDEN_MENU_ITEMS.value
        InuConfig.HIDDEN_MENU_ITEMS.value = if (visible) hidden - key else hidden + key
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
        it.className != javaClass.name && it.className != owner.name &&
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
        if (root is ActionBarPopupWindow.ActionBarPopupWindowLayout) root.inu_trimMenuGaps(hidden)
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

    @JvmStatic
    fun items(): List<MenuItemVisibilityEntry> = synchronized(this) {
        ensureLoaded()
        val configured = orderedConfigs.flatMap { config ->
            config.value.filter(::listed).map { (item) ->
                MenuItemVisibilityEntry("${config.key}:${item.key}", config.key, item.label.toString(), item.iconRes)
            }
        }
        val formatting = InuConfig.FORMATTING_POPUP_ITEMS.let { config ->
            config.value.filter { it.item != FormattingPopupConfig.Item.DIVIDER }.map { (item) ->
                MenuItemVisibilityEntry("${config.key}:${item.key}", config.key, LocaleController.getString(item.labelRes), item.iconRes)
            }
        }
        val processText = ProcessTextHelper.getOrderedActions().map { (action) ->
            val surface = InuConfig.SELECTION_PROCESS_TEXT_ITEMS.key
            MenuItemVisibilityEntry("$surface:${action.key}", surface, action.label.toString(), 0)
        }
        val attach = AttachHideHelper.items.map { (key, titleRes) ->
            val surface = InuConfig.ATTACH_HIDDEN.key
            MenuItemVisibilityEntry("$surface:$key", surface, LocaleController.getString(titleRes), 0)
        }
        val discovered = entries.values.filter {
            orderedConfig(it.key) == null || it.key.substringAfter(':').startsWith('#')
        }
        (configured + formatting + processText + attach + discovered)
            .sortedWith(compareBy({ it.surface }, { it.title.lowercase() }, { it.key }))
    }

    @JvmStatic
    fun isHidden(key: String): Boolean {
        val itemKey = key.substringAfter(':')
        when (key.substringBefore(':')) {
            InuConfig.ATTACH_HIDDEN.key -> return AttachHideHelper.isHidden(itemKey)
            InuConfig.FORMATTING_POPUP_ITEMS.key ->
                return InuConfig.FORMATTING_POPUP_ITEMS.value.any { it.item.key == itemKey && !it.enabled }
            InuConfig.SELECTION_PROCESS_TEXT_ITEMS.key ->
                return InuConfig.SELECTION_PROCESS_TEXT_ITEMS.value?.none { it.key == itemKey && it.enabled } ?: false
        }
        val ordered = orderedConfig(key)?.value?.firstOrNull { it.item.key == itemKey }
        return ordered?.let { !it.enabled } ?: (key in InuConfig.HIDDEN_MENU_ITEMS.value)
    }

    private fun discover(key: String, surface: String, title: CharSequence?, iconRes: Int) {
        if (surface.isEmpty()) return
        val label = title?.toString()?.trim().orEmpty()
        if (label.isEmpty()) return
        synchronized(this) {
            ensureLoaded()
            val previous = entries[key]
            val entry = MenuItemVisibilityEntry(key, surface, label, iconRes)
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
                val key = item.getString("k")
                entries[key] = MenuItemVisibilityEntry(
                    key,
                    item.optString("s"),
                    item.optString("t"),
                    item.optInt("i"),
                )
            }
        }
    }

    @JvmStatic
    fun flush() = synchronized(this) {
        if (!dirty) return@synchronized
        val array = JSONArray()
        for (entry in entries.values) {
            array.put(JSONObject().put("k", entry.key).put("s", entry.surface).put("t", entry.title).put("i", entry.iconRes))
        }
        InuConfig.prefs.edit().putString(PREF_KEY, array.toString()).apply()
        dirty = false
    }
}
