package desu.inugram.ui.settings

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
    private val rows = HashMap<String, MenuOrderRow>()
    private val ids = HashMap<String, Int>()

    override fun getTitle(): CharSequence = when (surfaceFilter) {
        null -> LocaleController.getString(R.string.InuMenuItemsVisibility)
        else -> surfaceTitle(surfaceFilter)
    }

    override fun fillItems(items: ArrayList<UItem>, adapter: UniversalAdapter) {
        val discovered = MenuItemVisibilityHelper.items(surfaceFilter)
        if (surfaceFilter == null) {
            items.add(UItem.asShadow(LocaleController.getString(R.string.InuMenuItemsVisibilityInfo)))
        }
        if (discovered.isEmpty()) return
        val ctx = context
        var surface: String? = null
        for (entry in discovered) {
            if (entry.surface != surface) {
                surface = entry.surface
                items.add(UItem.asHeader(surfaceTitle(surface)))
            }
            val visible = !MenuItemVisibilityHelper.isHidden(entry.key)
            val id = ids.getOrPut(entry.key) { InuUtils.generateId() }
            if (ctx != null) {
                val row = rows.getOrPut(entry.key) { MenuOrderRow(ctx, showHandle = false) }
                if (entry.iconDrawable != null) {
                    row.bind(entry.title, entry.iconDrawable, entry.iconRes.takeIf { it != 0 } ?: R.drawable.entiny_options_menu)
                } else {
                    row.bind(entry.title, entry.iconRes)
                }
                row.setChecked(visible)
                items.add(UItem.asCustom(row, row.mainHeightDp).also {
                    it.id = id
                    it.`object` = entry
                })
            } else {
                items.add(UItem.asCheck(id, entry.title).setChecked(visible).also { it.`object` = entry })
            }
        }
        items.add(UItem.asShadow(null))
    }

    override fun onClick(item: UItem, view: View, position: Int, x: Float, y: Float) {
        val entry = item.`object` as? MenuItemVisibilityEntry ?: return
        val visible = MenuItemVisibilityHelper.isHidden(entry.key)
        MenuItemVisibilityHelper.setVisible(entry.key, visible)
        rows[entry.key]?.setChecked(visible)
    }

    private fun surfaceTitle(surface: String): CharSequence = when (surface) {
        "chat_menu_items" -> LocaleController.getString(R.string.InuChatMenuOrder)
        "message_menu_items" -> LocaleController.getString(R.string.InuMessageMenuOrder)
        "drawer_menu_items" -> LocaleController.getString(R.string.InuDrawerMenuOrder)
        "dialogs_menu_items" -> LocaleController.getString(R.string.InuDialogsMenuOrder)
        InuConfig.ATTACH_HIDDEN.key -> LocaleController.getString(R.string.InuAttachHideMenu)
        "formatting_popup_items" -> LocaleController.getString(R.string.InuFormattingPopupItems)
        "selection_process_text_items" -> LocaleController.getString(R.string.InuSelectionProcessTextItems)
        "ProfileActivity" -> LocaleController.getString(R.string.MyProfile)
        "DialogsActivity" -> LocaleController.getString(R.string.Chats)
        "ChatActivity" -> LocaleController.getString(R.string.InuChatMenuOrder)
        "StickerPreviewViewer", "EmojiView" -> LocaleController.getString(R.string.StickersName)
        "TranslateAlert2", "ChatMessageCell" -> LocaleController.getString(R.string.TranslateMessage)
        "ContactsActivity" -> LocaleController.getString(R.string.Contacts)
        "CallLogActivity" -> LocaleController.getString(R.string.Calls)
        "SettingsActivity" -> LocaleController.getString(R.string.Settings)
        else -> surface.removeSuffix("Activity")
    }
}
