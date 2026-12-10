package desu.inugram.ui.settings

import android.view.View
import desu.inugram.InuConfig
import desu.inugram.helpers.InuUtils
import desu.inugram.helpers.menu.MenuItemVisibilityHelper
import desu.inugram.helpers.menu.MenuItemVisibilityEntry
import org.telegram.messenger.LocaleController
import org.telegram.messenger.R
import org.telegram.ui.Components.UItem
import org.telegram.ui.Components.UniversalAdapter

class MenuItemVisibilityActivity : SettingsPageActivity() {
    private var displayed = emptyList<MenuItemVisibilityEntry>()
    override fun getTitle(): CharSequence = LocaleController.getString(R.string.InuMenuItemsVisibility)

    override fun fillItems(items: ArrayList<UItem>, adapter: UniversalAdapter) {
        val discovered = MenuItemVisibilityHelper.items()
        displayed = discovered
        items.add(UItem.asShadow(LocaleController.getString(R.string.InuMenuItemsVisibilityInfo)))
        if (discovered.isEmpty()) {
            return
        }
        var surface: String? = null
        discovered.forEachIndexed { index, entry ->
            val entrySurface = entry.surface
            if (entrySurface != surface) {
                surface = entrySurface
                val title = when (entrySurface) {
                    "chat_menu_items" -> LocaleController.getString(R.string.InuChatMenuOrder)
                    "message_menu_items" -> LocaleController.getString(R.string.InuMessageMenuOrder)
                    "drawer_menu_items" -> LocaleController.getString(R.string.InuDrawerMenuOrder)
                    "dialogs_menu_items" -> LocaleController.getString(R.string.InuDialogsMenuOrder)
                    InuConfig.ATTACH_HIDDEN.key -> LocaleController.getString(R.string.InuAttachHideMenu)
                    "formatting_popup_items" -> LocaleController.getString(R.string.InuFormattingPopupItems)
                    "selection_process_text_items" -> LocaleController.getString(R.string.InuSelectionProcessTextItems)
                    "ProfileActivity" -> LocaleController.getString(R.string.MyProfile)
                    else -> entrySurface.removeSuffix("Activity")
                }
                items.add(UItem.asHeader(title))
            }
            items.add(
                UItem.asCheck(BASE_ID + index, entry.title)
                    .setChecked(!MenuItemVisibilityHelper.isHidden(entry.key))
            )
        }
        items.add(UItem.asShadow(null))
    }

    override fun onClick(item: UItem, view: View, position: Int, x: Float, y: Float) {
        val entry = displayed.getOrNull(item.id - BASE_ID) ?: return
        val visible = MenuItemVisibilityHelper.isHidden(entry.key)
        MenuItemVisibilityHelper.setVisible(entry.key, visible)
        setCellChecked(view, visible)
    }

    companion object {
        private val BASE_ID = InuUtils.generateId()
    }
}
