package desu.inugram.ui.settings

import android.content.Context
import android.view.View
import desu.inugram.InuConfig
import desu.inugram.helpers.InuUtils
import desu.inugram.helpers.menu.MenuItemVisibilityEntry
import desu.inugram.helpers.menu.MenuItemVisibilityHelper
import org.telegram.messenger.LocaleController
import org.telegram.messenger.R
import org.telegram.ui.Components.UItem
import org.telegram.ui.Components.UniversalAdapter

class MenuItemVisibilityActivity(private val surfaceFilter: String? = null) : SettingsPageActivity() {
    private val discoveredRows = DiscoveredMenuRows()
    private val surfaceIds = HashMap<String, Int>()

    override fun getTitle(): CharSequence = surfaceFilter?.let(::surfaceTitle)
        ?: LocaleController.getString(R.string.InuMenuItemsVisibility)

    override fun onResume() {
        super.onResume()
        if (surfaceFilter == null) listView?.adapter?.update(true)
    }

    override fun fillItems(items: ArrayList<UItem>, adapter: UniversalAdapter) {
        if (surfaceFilter == null) {
            for (editor in EDITORS) {
                items.add(mkSubPageButton(editor.title, editor.icon, LocaleController.getString(editor.title)).also {
                    it.`object` = editor
                })
            }
            items.add(UItem.asShadow(LocaleController.getString(R.string.InuMenuItemsVisibilityInfo)))
            val grouped = MenuItemVisibilityHelper.items(null).groupBy { it.surface }
            if (grouped.isEmpty()) return
            items.add(UItem.asHeader(LocaleController.getString(R.string.InuMenuItemsDiscovered)))
            for ((surface, entries) in grouped) {
                val visible = entries.count { !MenuItemVisibilityHelper.isHidden(it.key) }
                val value = if (visible == entries.size) "${entries.size}" else "$visible/${entries.size}"
                val id = surfaceIds.getOrPut(surface) { InuUtils.generateId() }
                items.add(mkSubPageButton(id, surfaceTitle(surface), value).also {
                    it.`object` = surface
                })
            }
            items.add(UItem.asShadow(null))
            return
        }
        val discovered = MenuItemVisibilityHelper.items(surfaceFilter)
        if (discovered.isEmpty()) return
        val ctx = context
        for (entry in discovered) {
            items.add(discoveredRows.build(ctx, entry))
        }
        items.add(UItem.asShadow(null))
    }

    override fun onClick(item: UItem, view: View, position: Int, x: Float, y: Float) {
        when (val entry = item.`object`) {
            is Editor -> presentFragment(entry.create())
            is String -> presentFragment(MenuItemVisibilityActivity(entry))
            is MenuItemVisibilityEntry -> discoveredRows.toggle(entry)
        }
    }

    private fun surfaceTitle(surface: String): CharSequence = when (surface) {
        "chat_menu_items" -> LocaleController.getString(R.string.InuChatMenuOrder)
        "message_menu_items" -> LocaleController.getString(R.string.InuMessageMenuOrder)
        "drawer_menu_items" -> LocaleController.getString(R.string.InuDrawerMenuOrder)
        "dialogs_menu_items" -> LocaleController.getString(R.string.InuDialogsMenuOrder)
        InuConfig.ATTACH_HIDDEN.key -> LocaleController.getString(R.string.InuAttachHideMenu)
        "ProfileActivity" -> LocaleController.getString(R.string.MyProfile)
        "DialogsActivity" -> LocaleController.getString(R.string.Chats)
        "StickerPreviewViewer", "EmojiView" -> LocaleController.getString(R.string.StickersName)
        "TranslateAlert2", "ChatMessageCell" -> LocaleController.getString(R.string.TranslateMessage)
        "ContactsActivity" -> LocaleController.getString(R.string.Contacts)
        "CallLogActivity" -> LocaleController.getString(R.string.Calls)
        "SettingsActivity" -> LocaleController.getString(R.string.Settings)
        else -> surface.removeSuffix("Activity")
    }

    private class Editor(val title: Int, val icon: Int, val create: () -> SettingsPageActivity)

    companion object {
        private val EDITORS = listOf(
            Editor(R.string.InuChatMenuOrder, R.drawable.entiny_options_menu, ::ChatMenuOrderActivity),
            Editor(R.string.InuMessageMenuOrder, R.drawable.entiny_message_menu, ::MessageMenuOrderActivity),
            Editor(R.string.InuDialogsMenuOrder, R.drawable.entiny_compact_view, ::DialogsMenuOrderActivity),
            Editor(R.string.InuDrawerMenuOrder, R.drawable.entiny_side_menu, ::DrawerMenuOrderActivity),
            Editor(R.string.InuProfileInfoRowsOrder, R.drawable.entiny_profile_info_order, ::ProfileInfoMenuOrderActivity),
            Editor(R.string.InuProfileSettingsRowsOrder, R.drawable.entiny_profile_settings_order, ::ProfileSettingsMenuOrderActivity),
        )
    }
}

internal class DiscoveredMenuRows {
    private val rows = HashMap<String, MenuOrderRow>()
    private val ids = HashMap<String, Int>()

    fun build(context: Context?, entry: MenuItemVisibilityEntry): UItem {
        val visible = !MenuItemVisibilityHelper.isHidden(entry.key)
        val id = ids.getOrPut(entry.key) { InuUtils.generateId() }
        return if (context != null) {
            val row = rows.getOrPut(entry.key) { MenuOrderRow(context, showHandle = false) }
            row.bind(entry.title, entry.iconRes)
            row.setChecked(visible)
            UItem.asCustom(row, row.mainHeightDp).also { it.id = id }
        } else {
            UItem.asCheck(id, entry.title).setChecked(visible)
        }.also { it.`object` = entry }
    }

    fun toggle(entry: MenuItemVisibilityEntry) {
        val visible = MenuItemVisibilityHelper.isHidden(entry.key)
        MenuItemVisibilityHelper.setVisible(entry.key, visible)
        rows[entry.key]?.setChecked(visible)
    }
}
