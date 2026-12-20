package desu.inugram.ui.settings

import android.view.View
import desu.inugram.InuConfig
import desu.inugram.SearchRegistry
import desu.inugram.helpers.InuUtils
import desu.inugram.helpers.menu.DialogsMenuConfig
import org.telegram.messenger.LocaleController
import org.telegram.messenger.R
import org.telegram.ui.Components.UItem
import org.telegram.ui.Components.UniversalAdapter

class DialogsMenuOrderActivity : MenuOrderActivity<DialogsMenuConfig.Item>() {
    override val config get() = InuConfig.DIALOGS_MENU_ITEMS
    override val infoStringRes = R.string.InuDialogsMenuOrderInfo
    override val headerStringRes = R.string.InuDialogsMenuItems
    override val resetStringRes = R.string.InuDialogsMenuReset

    override fun getTitle(): CharSequence = LocaleController.getString(R.string.InuDialogsMenuOrder)

    override fun fillItems(items: ArrayList<UItem>, adapter: UniversalAdapter) {
        val hideMenu = InuConfig.HIDE_DIALOGS_MENU.value
        items.add(
            UItem.asCheck(
                TOGGLE_HIDE_MENU,
                SettingsBadge.title(LocaleController.getString(R.string.InuHideDialogsMenu), slug = "hide-dialogs-menu"),
            ).setChecked(hideMenu),
        )
        if (hideMenu) {
            items.add(UItem.asShadow(SHADOW_HIDDEN, null))
            return
        }
        super.fillItems(items, adapter)
    }

    override fun onClick(item: UItem, view: View, position: Int, x: Float, y: Float) {
        if (item.id == TOGGLE_HIDE_MENU) {
            val checked = InuConfig.HIDE_DIALOGS_MENU.toggle()
            setCellChecked(view, checked)
            listView.adapter.update(true)
            softRebuild()
            return
        }
        super.onClick(item, view, position, x, y)
    }

    companion object {
        private val TOGGLE_HIDE_MENU = InuUtils.generateId()
        private val SHADOW_HIDDEN = InuUtils.generateId()

        @JvmField
        val PAGE = SearchRegistry.Page(
            slug = "dialogs-menu-order",
            titleRes = R.string.InuDialogsMenuOrder,
            iconRes = R.drawable.entiny_compact_view,
            factory = ::DialogsMenuOrderActivity,
            aliases = listOf("dialogs-menu-open"),
            parentTitleRes = R.string.InuMenuItemsVisibility,
            autoCollect = false,
            entries = listOf(
                SearchRegistry.Entry(
                    "hide-dialogs-menu",
                    R.string.InuHideDialogsMenu,
                    TOGGLE_HIDE_MENU,
                    aliases = listOf("drawer-keep-options-menu"),
                ),
            ),
        )
    }
}
