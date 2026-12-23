package desu.inugram.ui.settings

import android.view.View
import desu.inugram.InuConfig
import desu.inugram.SearchRegistry
import desu.inugram.helpers.InuUtils
import org.telegram.messenger.LocaleController
import org.telegram.messenger.R
import org.telegram.ui.Cells.TextCheckCell
import org.telegram.ui.Components.UItem
import org.telegram.ui.Components.UniversalAdapter

class ChatHeaderSettingsActivity : SettingsPageActivity() {

    private var previewCell: ChatHeaderPreviewCell? = null

    private val centerTitlesGroup = ExpandableBoolGroup(
        LocaleController.getString(R.string.InuCenterTitles),
        listOf(
            ExpandableBoolGroup.Option(R.string.InuCenterTitleDialogs, InuConfig.CENTER_TITLE_DIALOGS),
            ExpandableBoolGroup.Option(R.string.InuCenterTitleChats, InuConfig.CENTER_TITLE_CHATS),
            ExpandableBoolGroup.Option(R.string.InuCenterTitlePages, InuConfig.CENTER_TITLE_PAGES),
        ),
        sectionId = SECTION_CENTER_TITLES,
    )

    override val expandableGroups: List<ExpandableBoolGroup> get() = listOf(centerTitlesGroup)

    override fun getTitle(): CharSequence = LocaleController.getString(R.string.InuChatHeaderSettings)

    override val headerTabs: List<Int> get() = listOf(R.string.InuCategoryAppearance, R.string.InuTitleText, R.string.InuSettingsTabElements)

    override fun headerPreview(tab: Int): View? {
        val ctx = context ?: return null
        return previewCell?.takeIf { it.context === ctx } ?: ChatHeaderPreviewCell(ctx, this).also { previewCell = it }
    }

    override fun tabOf(itemId: Int): Int = when (itemId) {
        SECTION_CENTER_TITLES, TOGGLE_CHAT_TITLE_MARQUEE -> TAB_TITLE
        TOGGLE_HIDE_CALL_ACTION_BUTTON, TOGGLE_NOTIFY_BELL_IN_MENU,
        TOGGLE_UNREAD_BADGE_ON_BACK_BUTTON, TOGGLE_UNREAD_BADGE_ON_BACK_BUTTON_IOS,
        -> TAB_ELEMENTS
        else -> if (centerTitlesGroup.options.any { it.id == itemId }) TAB_TITLE else 0
    }

    override fun fillItems(items: ArrayList<UItem>, adapter: UniversalAdapter) {
        when (currentTab) {
            TAB_TITLE -> fillTitle(items)
            TAB_ELEMENTS -> fillElements(items)
            else -> fillLook(items)
        }
    }

    private fun fillLook(items: ArrayList<UItem>) {
        items.add(
            mkTwoLineCheckItem(
                TOGGLE_HIDE_CHAT_AVATAR,
                R.string.InuHideChatAvatar,
                R.string.InuHideChatAvatarInfo,
                InuConfig.HIDE_CHAT_AVATAR.value,
            )
        )
        items.add(
            mkTwoLineCheckItem(
                TOGGLE_IOS_CHAT_HEADER,
                R.string.InuIosChatHeader,
                R.string.InuIosChatHeaderInfo,
                InuConfig.IOS_CHAT_HEADER.value,
            )
        )
        if (InuUtils.centerChatTitle()) {
            if (InuUtils.compactChatPill() && !InuUtils.hideChatAvatar()) {
                items.add(
                    mkTwoLineCheckItem(
                        TOGGLE_IOS_CHAT_HEADER_AVATAR_SLOT,
                        R.string.InuIosChatHeaderAvatarSlot,
                        R.string.InuIosChatHeaderAvatarSlotInfo,
                        InuConfig.IOS_CHAT_HEADER_AVATAR_SLOT.value,
                    )
                )
                if (InuConfig.IOS_CHAT_HEADER_AVATAR_SLOT.value) {
                    items.add(
                        mkTwoLineCheckItem(
                            TOGGLE_IOS_CHAT_HEADER_AVATAR_SWAP,
                            R.string.InuIosChatHeaderAvatarSwap,
                            R.string.InuIosChatHeaderAvatarSwapInfo,
                            InuConfig.IOS_CHAT_HEADER_AVATAR_SWAP.value,
                        )
                    )
                } else {
                    items.add(
                        mkTwoLineCheckItem(
                            TOGGLE_IOS_CHAT_HEADER_AVATAR_STATIC,
                            R.string.InuIosChatHeaderAvatarStatic,
                            R.string.InuIosChatHeaderAvatarStaticInfo,
                            InuConfig.IOS_CHAT_HEADER_AVATAR_STATIC.value,
                        )
                    )
                }
            }
            if (!InuConfig.HIDE_CHAT_AVATAR.value && (!InuConfig.IOS_CHAT_HEADER.value ||
                (!InuConfig.IOS_CHAT_HEADER_AVATAR_SLOT.value && !InuConfig.IOS_CHAT_HEADER_AVATAR_STATIC.value))
            ) {
                items.add(
                    UItem.asCheck(
                        TOGGLE_CENTER_TITLE_RIGHT_AVATAR,
                        LocaleController.getString(R.string.InuCenterTitleRightAvatar),
                    ).setChecked(InuConfig.CENTER_TITLE_RIGHT_AVATAR.value)
                )
            }
        }
        if (!InuConfig.NON_ISLAND_CHAT_ELEMENTS.value) {
            items.add(
                mkTwoLineCheckItem(
                    TOGGLE_CHAT_HEADER_NO_PILL,
                    R.string.InuChatHeaderNoPill,
                    R.string.InuChatHeaderNoPillInfo,
                    InuConfig.CHAT_HEADER_NO_PILL.value,
                )
            )
        }
        items.add(UItem.asShadow(null))
    }

    private fun fillTitle(items: ArrayList<UItem>) {
        centerTitlesGroup.addTo(items) { changed -> onCenterTitlesChanged(changed.map { it.config }) }
        items.add(
            mkTwoLineCheckItem(
                TOGGLE_CHAT_TITLE_MARQUEE,
                R.string.InuChatTitleMarquee,
                R.string.InuChatTitleMarqueeInfo,
                InuConfig.CHAT_TITLE_MARQUEE.value,
                experimental = true,
            )
        )
        items.add(UItem.asShadow(null))
    }

    private fun fillElements(items: ArrayList<UItem>) {
        items.add(UItem.asHeader(LocaleController.getString(R.string.InuChatHeaderElements)))
        items.add(
            mkTwoLineCheckItem(
                TOGGLE_HIDE_CALL_ACTION_BUTTON,
                R.string.InuHideCallActionButton,
                0,
                InuConfig.HIDE_CALL_ACTION_BUTTON.value,
            )
        )
        items.add(
            mkTwoLineCheckItem(
                TOGGLE_NOTIFY_BELL_IN_MENU,
                R.string.InuNotifyBellInMenu,
                R.string.InuNotifyBellInMenuInfo,
                InuConfig.NOTIFY_BELL_IN_MENU.value,
            )
        )
        items.add(UItem.asShadow(null))

        items.add(UItem.asHeader(LocaleController.getString(R.string.InuFoldersUnreadCounter)))
        items.add(
            mkTwoLineCheckItem(
                TOGGLE_UNREAD_BADGE_ON_BACK_BUTTON,
                R.string.InuUnreadBadgeOnBackButton,
                R.string.InuUnreadBadgeOnBackButtonInfo,
                InuConfig.UNREAD_BADGE_ON_BACK_BUTTON.value,
            )
        )
        if (InuConfig.UNREAD_BADGE_ON_BACK_BUTTON.value) {
            items.add(
                mkTwoLineCheckItem(
                    TOGGLE_UNREAD_BADGE_ON_BACK_BUTTON_IOS,
                    R.string.InuUnreadBadgeOnBackButtonIos,
                    0,
                    InuConfig.UNREAD_BADGE_ON_BACK_BUTTON_IOS.value,
                )
            )
        }
        items.add(UItem.asShadow(null))
    }

    private fun onCenterTitlesChanged(changed: List<InuConfig.BoolItem>) {
        if (InuConfig.CENTER_TITLE_CHATS in changed && !InuConfig.CENTER_TITLE_CHATS.value) InuConfig.IOS_CHAT_HEADER.value = false
        if (InuConfig.CENTER_TITLE_PAGES in changed) rebuildAll()
        else if (InuConfig.CENTER_TITLE_DIALOGS in changed) softRebuild()
        refreshAll()
    }

    override fun onClick(item: UItem, view: View, position: Int, x: Float, y: Float) {
        if (centerTitlesGroup.handleClick(item, view) { opt ->
            if (opt != null) onCenterTitlesChanged(listOf(opt.config))
            else refreshAll()
        }) return
        when (item.id) {
            TOGGLE_HIDE_CHAT_AVATAR -> {
                view.updateSettingsCheck(InuConfig.HIDE_CHAT_AVATAR.toggle())
                refreshAll()
            }

            TOGGLE_IOS_CHAT_HEADER -> {
                val enabled = InuConfig.IOS_CHAT_HEADER.toggle()
                if (enabled) InuConfig.CENTER_TITLE_CHATS.value = true
                view.updateSettingsCheck(enabled)
                refreshAll()
            }

            TOGGLE_IOS_CHAT_HEADER_AVATAR_SLOT -> {
                view.updateSettingsCheck(InuConfig.IOS_CHAT_HEADER_AVATAR_SLOT.toggle())
                refreshAll()
            }

            TOGGLE_IOS_CHAT_HEADER_AVATAR_STATIC -> {
                view.updateSettingsCheck(InuConfig.IOS_CHAT_HEADER_AVATAR_STATIC.toggle())
                refreshAll()
            }

            TOGGLE_IOS_CHAT_HEADER_AVATAR_SWAP -> {
                view.updateSettingsCheck(InuConfig.IOS_CHAT_HEADER_AVATAR_SWAP.toggle())
                refreshAll()
            }

            TOGGLE_CENTER_TITLE_RIGHT_AVATAR -> {
                (view as? TextCheckCell)?.isChecked = InuConfig.CENTER_TITLE_RIGHT_AVATAR.toggle()
                refreshAll()
            }

            TOGGLE_CHAT_HEADER_NO_PILL -> {
                view.updateSettingsCheck(InuConfig.CHAT_HEADER_NO_PILL.toggle())
                refreshAll()
            }

            TOGGLE_CHAT_TITLE_MARQUEE -> {
                view.updateSettingsCheck(InuConfig.CHAT_TITLE_MARQUEE.toggle())
                refreshAll()
            }

            TOGGLE_UNREAD_BADGE_ON_BACK_BUTTON -> {
                view.updateSettingsCheck(InuConfig.UNREAD_BADGE_ON_BACK_BUTTON.toggle())
                refreshAll()
            }

            TOGGLE_UNREAD_BADGE_ON_BACK_BUTTON_IOS -> {
                view.updateSettingsCheck(InuConfig.UNREAD_BADGE_ON_BACK_BUTTON_IOS.toggle())
                refreshAll()
            }

            TOGGLE_HIDE_CALL_ACTION_BUTTON -> view.updateSettingsCheck(InuConfig.HIDE_CALL_ACTION_BUTTON.toggle())

            TOGGLE_NOTIFY_BELL_IN_MENU -> view.updateSettingsCheck(InuConfig.NOTIFY_BELL_IN_MENU.toggle())
        }
    }

    private fun refreshAll() {
        previewCell?.refresh()
        listView.adapter.update(true)
    }

    companion object {
        private const val TAB_TITLE = 1
        private const val TAB_ELEMENTS = 2
        private val TOGGLE_CENTER_TITLE_RIGHT_AVATAR = InuUtils.generateId()
        private val TOGGLE_HIDE_CHAT_AVATAR = InuUtils.generateId()
        private val TOGGLE_IOS_CHAT_HEADER = InuUtils.generateId()
        private val TOGGLE_IOS_CHAT_HEADER_AVATAR_SLOT = InuUtils.generateId()
        private val TOGGLE_IOS_CHAT_HEADER_AVATAR_SWAP = InuUtils.generateId()
        private val TOGGLE_IOS_CHAT_HEADER_AVATAR_STATIC = InuUtils.generateId()
        private val TOGGLE_CHAT_HEADER_NO_PILL = InuUtils.generateId()
        private val TOGGLE_CHAT_TITLE_MARQUEE = InuUtils.generateId()
        private val TOGGLE_UNREAD_BADGE_ON_BACK_BUTTON = InuUtils.generateId()
        private val TOGGLE_UNREAD_BADGE_ON_BACK_BUTTON_IOS = InuUtils.generateId()
        private val SECTION_CENTER_TITLES = InuUtils.generateId()
        private val TOGGLE_HIDE_CALL_ACTION_BUTTON = InuUtils.generateId()
        private val TOGGLE_NOTIFY_BELL_IN_MENU = InuUtils.generateId()

        @JvmField
        val PAGE = SearchRegistry.Page(
            slug = "chat-header",
            titleRes = R.string.InuChatHeaderSettings,
            iconRes = R.drawable.entiny_chat_header,
            factory = ::ChatHeaderSettingsActivity,
            parentTitleRes = R.string.InuRootInterface,
            entries = listOf(
                SearchRegistry.Entry("hide-chat-avatar", R.string.InuHideChatAvatar, TOGGLE_HIDE_CHAT_AVATAR),
                SearchRegistry.Entry("center-title-right-avatar", R.string.InuCenterTitleRightAvatar, TOGGLE_CENTER_TITLE_RIGHT_AVATAR),
                SearchRegistry.Entry("ios-chat-header", R.string.InuIosChatHeader, TOGGLE_IOS_CHAT_HEADER),
                SearchRegistry.Entry("ios-chat-header-avatar-slot", R.string.InuIosChatHeaderAvatarSlot, TOGGLE_IOS_CHAT_HEADER_AVATAR_SLOT),
                SearchRegistry.Entry("ios-chat-header-avatar-swap", R.string.InuIosChatHeaderAvatarSwap, TOGGLE_IOS_CHAT_HEADER_AVATAR_SWAP),
                SearchRegistry.Entry("ios-chat-header-avatar-static", R.string.InuIosChatHeaderAvatarStatic, TOGGLE_IOS_CHAT_HEADER_AVATAR_STATIC),
                SearchRegistry.Entry("chat-header-no-pill", R.string.InuChatHeaderNoPill, TOGGLE_CHAT_HEADER_NO_PILL),
                SearchRegistry.Entry("chat-title-marquee", R.string.InuChatTitleMarquee, TOGGLE_CHAT_TITLE_MARQUEE),
                SearchRegistry.Entry("center-titles", R.string.InuCenterTitles, SECTION_CENTER_TITLES, Schemas.LEGACY_ENTRY_SLUGS["center-titles"].orEmpty()),
                SearchRegistry.Entry("hide-call-action-button", R.string.InuHideCallActionButton, TOGGLE_HIDE_CALL_ACTION_BUTTON),
                SearchRegistry.Entry("notify-bell-in-menu", R.string.InuNotifyBellInMenu, TOGGLE_NOTIFY_BELL_IN_MENU),
                SearchRegistry.Entry("unread-badge-on-back-button", R.string.InuUnreadBadgeOnBackButton, TOGGLE_UNREAD_BADGE_ON_BACK_BUTTON),
                SearchRegistry.Entry("unread-badge-on-back-button-ios", R.string.InuUnreadBadgeOnBackButtonIos, TOGGLE_UNREAD_BADGE_ON_BACK_BUTTON_IOS),
            ),
        )
    }
}
