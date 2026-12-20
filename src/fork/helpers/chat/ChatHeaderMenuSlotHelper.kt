package desu.inugram.helpers.chat

import android.view.View
import org.telegram.messenger.AndroidUtilities
import org.telegram.ui.ActionBar.ActionBar
import org.telegram.ui.ActionBar.ActionBarMenu
import org.telegram.ui.ActionBar.ActionBarMenuItem
import org.telegram.ui.ChatActivity
import org.telegram.ui.Components.ChatAvatarContainer
import java.util.WeakHashMap

object ChatHeaderMenuSlotHelper {

    private class SlotState(var wired: Boolean = false, var active: Boolean = false)

    private val states = WeakHashMap<ChatActivity, SlotState>()

    @JvmStatic
    fun reset(activity: ChatActivity) {
        states.remove(activity)
    }

    @JvmStatic
    fun openMenu(headerItem: ActionBarMenuItem?): Boolean {
        if (headerItem == null) return false
        headerItem.setShowSubmenuByMove(false)
        headerItem.toggleSubMenu()
        return true
    }

    @JvmStatic
    fun wireHeaderItem(
        activity: ChatActivity,
        actionBar: ActionBar,
        menu: ActionBarMenu,
        headerItem: ActionBarMenuItem,
        avatarContainer: ChatAvatarContainer?,
        attachCell: ActionBarMenuItem?,
    ) {
        if (avatarContainer == null) return
        val state = states.getOrPut(activity) { SlotState() }
        state.wired = true
        headerItem.setOnClickListener { v ->
            if (!avatarContainer.inu_isIosMenuSlotAvatar()) {
                // entiny: mirrors ActionBarMenu#addItem click dispatch when the slot option is off
                if (headerItem.hasSubMenu()) {
                    if (actionBar.actionBarMenuOnItemClick == null || actionBar.actionBarMenuOnItemClick.canOpenMenu()) {
                        headerItem.toggleSubMenu()
                    }
                } else if (headerItem.isSearchField) {
                    actionBar.onSearchFieldVisibilityChanged(headerItem.toggleSearch(true))
                } else if (v.tag is Int) {
                    menu.onItemClick(v.tag as Int)
                }
                return@setOnClickListener
            }
            avatarContainer.inu_onAvatarTap()
        }
        headerItem.setOnLongClickListener { avatarContainer.inu_onAvatarHold() }
        syncVisibility(activity, actionBar, avatarContainer, headerItem, attachCell)
    }

    @JvmStatic
    fun hasMenuSlot(
        activity: ChatActivity,
        headerItem: ActionBarMenuItem?,
        topicsSidebarEnabled: Boolean,
        inPreviewMode: Boolean,
        inMenuMode: Boolean,
    ): Boolean =
        headerItem != null &&
            states[activity]?.wired == true &&
            !topicsSidebarEnabled &&
            !inPreviewMode &&
            !inMenuMode

    @JvmStatic
    fun syncVisibility(
        activity: ChatActivity,
        actionBar: ActionBar?,
        avatarContainer: ChatAvatarContainer?,
        headerItem: ActionBarMenuItem?,
        attachCell: ActionBarMenuItem?,
    ) {
        if (avatarContainer == null) return
        val active = avatarContainer.inu_isIosMenuSlotAvatar()
        val state = states[activity]
        val wasActive = state?.active == true
        if (!active && !wasActive) return

        val current = state ?: SlotState().also { states[activity] = it }
        val stateChanged = current.active != active
        current.active = active

        // entiny: INVISIBLE rather than alpha 0 because ActionBarMenu resets icon alpha to 1 when search closes
        val visibility = if (active) View.INVISIBLE else View.VISIBLE
        var changed = false
        if (headerItem != null) {
            headerItem.setShowSubmenuByMove(!active)
            val icon = headerItem.iconView
            if (icon != null && icon.visibility != visibility) {
                icon.visibility = visibility
                changed = true
            }
        }
        val attachIcon = attachCell?.iconView
        if (attachIcon != null && attachIcon.visibility != visibility) {
            attachIcon.visibility = visibility
            changed = true
        }
        if ((changed || stateChanged) && actionBar != null) {
            if (actionBar.isInLayout || avatarContainer.isInLayout) {
                AndroidUtilities.runOnUIThread { avatarContainer.requestLayout() }
            } else {
                avatarContainer.requestLayout()
            }
        }
    }

    @JvmStatic
    fun isAvatarMenuAnchor(item: ActionBarMenuItem?, menu: ActionBarMenu?, container: ChatAvatarContainer?): Boolean =
        item != null &&
            item.parent === menu &&
            container != null &&
            container.inu_isIosMenuSlotAvatar() &&
            item.iconView != null &&
            item.iconView.visibility == View.INVISIBLE
}
