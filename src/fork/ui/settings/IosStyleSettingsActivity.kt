package desu.inugram.ui.settings

import android.view.View
import desu.inugram.InuConfig
import desu.inugram.SearchRegistry
import desu.inugram.helpers.InuUtils
import org.telegram.messenger.LocaleController
import org.telegram.messenger.R
import org.telegram.ui.Components.UItem
import org.telegram.ui.Components.UniversalAdapter

class IosStyleSettingsActivity : SettingsPageActivity() {
    private val iosGroup = ExpandableBoolGroup(
        LocaleController.getString(R.string.InuIosStyle),
        listOf(
            ExpandableBoolGroup.Option(R.string.InuIosChatList, InuConfig.IOS_CHAT_LIST, TOGGLE_IOS_CHAT_LIST),
            ExpandableBoolGroup.Option(R.string.InuIosMessageMenu, InuConfig.IOS_MESSAGE_MENU, TOGGLE_IOS_MESSAGE_MENU),
        ),
    ).apply { expanded = true }

    override val expandableGroups get() = listOf(iosGroup)

    override fun getTitle(): CharSequence = LocaleController.getString(R.string.InuIosSettings)

    override fun fillItems(items: ArrayList<UItem>, adapter: UniversalAdapter) {
        iosGroup.addTo(items) { listView.adapter.update(true) }
        if (InuConfig.IOS_MESSAGE_MENU.value) {
            items.add(
                UItem.asButton(
                    BUTTON_MESSAGE_MENU_TRIGGER,
                    LocaleController.getString(R.string.InuMessageMenuTrigger),
                    LocaleController.getString(MESSAGE_MENU_TRIGGERS.getOrElse(InuConfig.IOS_MESSAGE_MENU_TRIGGER.value) { MESSAGE_MENU_TRIGGERS[0] }),
                )
            )
            items.add(
                mkTwoLineCheckItem(
                    TOGGLE_MESSAGE_MENU_SWIPE,
                    R.string.InuMessageMenuSwipe,
                    R.string.InuMessageMenuSwipeInfo,
                    InuConfig.IOS_MESSAGE_MENU_SWIPE.value,
                    slug = "ios-message-menu-swipe",
                )
            )
        }
        items.add(UItem.asShadow(null))
    }

    override fun onClick(item: UItem, view: View, position: Int, x: Float, y: Float) {
        if (iosGroup.handleClick(item, view) { listView.adapter.update(true) }) return
        when (item.id) {
            BUTTON_MESSAGE_MENU_TRIGGER -> {
                val ctx = context ?: return
                showDialog(
                    RadioDialogBuilder(ctx, getResourceProvider())
                        .setTitle(LocaleController.getString(R.string.InuMessageMenuTrigger))
                        .setItems(
                            MESSAGE_MENU_TRIGGERS.map { RadioDialogBuilder.Item(LocaleController.getString(it)) },
                            InuConfig.IOS_MESSAGE_MENU_TRIGGER.value,
                        ) { _, which ->
                            if (InuConfig.IOS_MESSAGE_MENU_TRIGGER.value == which) return@setItems
                            InuConfig.IOS_MESSAGE_MENU_TRIGGER.value = which
                            listView.adapter.update(true)
                        }.create()
                )
            }

            TOGGLE_MESSAGE_MENU_SWIPE -> {
                val new = InuConfig.IOS_MESSAGE_MENU_SWIPE.toggle()
                view.updateSettingsCheck(new)
            }
        }
    }

    companion object {
        private val TOGGLE_IOS_CHAT_LIST = InuUtils.generateId()
        private val TOGGLE_IOS_MESSAGE_MENU = InuUtils.generateId()
        private val BUTTON_MESSAGE_MENU_TRIGGER = InuUtils.generateId()
        private val TOGGLE_MESSAGE_MENU_SWIPE = InuUtils.generateId()
        private val MESSAGE_MENU_TRIGGERS = intArrayOf(
            R.string.InuMessageMenuTriggerTap,
            R.string.InuMessageMenuTriggerLongPress,
            R.string.InuMessageMenuTriggerBoth,
        )

        @JvmField
        val PAGE = SearchRegistry.Page(
            slug = "ios-style",
            titleRes = R.string.InuIosSettings,
            iconRes = R.drawable.msg_newphone,
            factory = ::IosStyleSettingsActivity,
            parentTitleRes = R.string.InuRootInterface,
            entries = listOf(
                SearchRegistry.Entry("ios-chat-list", R.string.InuIosChatList, TOGGLE_IOS_CHAT_LIST),
                SearchRegistry.Entry("ios-message-menu", R.string.InuIosMessageMenu, TOGGLE_IOS_MESSAGE_MENU),
                SearchRegistry.Entry("ios-message-menu-trigger", R.string.InuMessageMenuTrigger, BUTTON_MESSAGE_MENU_TRIGGER),
                SearchRegistry.Entry("ios-message-menu-swipe", R.string.InuMessageMenuSwipe, TOGGLE_MESSAGE_MENU_SWIPE),
            ),
        )
    }
}
