package desu.inugram.helpers.feed

import androidx.core.content.ContextCompat
import desu.inugram.InuConfig
import desu.inugram.ui.feed.FeedActivity
import desu.inugram.ui.settings.FeedExcludedChannelsSettingsActivity
import org.telegram.messenger.ImageLocation
import org.telegram.messenger.R
import org.telegram.messenger.UserConfig
import org.telegram.ui.ActionBar.BaseFragment
import org.telegram.ui.Components.AvatarDrawable
import org.telegram.ui.Components.ChatAvatarContainer
import org.telegram.ui.Components.glass.GlassTabView
import org.telegram.ui.NewsActivity
import java.lang.ref.WeakReference

object FeedHelper {
    private val counterTabs = arrayOfNulls<WeakReference<GlassTabView>>(UserConfig.MAX_ACCOUNT_COUNT)

    @JvmStatic
    fun isCustomFeed(): Boolean = InuConfig.FEED_MODE.value == InuConfig.FeedModeItem.CUSTOM

    @JvmStatic
    @JvmOverloads
    fun openFeed(hasMainTabs: Boolean = false): BaseFragment =
        if (isCustomFeed()) {
            FeedActivity(hasMainTabs = hasMainTabs)
        } else {
            NewsActivity().apply {
                if (!hasMainTabs) inu_standalone = true
            }
        }

    @JvmStatic
    fun openSettings(fragment: BaseFragment?) {
        fragment?.presentFragment(FeedExcludedChannelsSettingsActivity())
    }

    @JvmStatic
    fun openSettingsIfCustomFeed(fragment: BaseFragment?): Boolean {
        if (!isCustomFeed()) return false
        openSettings(fragment)
        return true
    }

    @JvmStatic
    fun applyFeedAvatar(avatarContainer: ChatAvatarContainer?, account: Int) {
        if (avatarContainer == null) return
        avatarContainer.inu_feedMode = true
        val drawable = avatarContainer.avatarDrawable
        drawable.setInfo(UserConfig.getInstance(account).getClientUserId())
        drawable.setAvatarType(AvatarDrawable.AVATAR_TYPE_SAVED)
        drawable.setCustomIcon(ContextCompat.getDrawable(avatarContainer.context, R.drawable.ic_feed_filled))
        avatarContainer.avatarImageView?.setImage(null as ImageLocation?, null as String?, drawable, null as Any?)
    }

    @JvmStatic
    fun updateUnreadCounter(account: Int, tab: GlassTabView?, animated: Boolean) {
        if (tab == null || account !in counterTabs.indices) return
        counterTabs[account] = WeakReference(tab)
        tab.setCounter(unreadBadge(account), false, animated)
    }

    fun unreadBadge(account: Int): String? {
        if (!isCustomFeed() || !InuConfig.FEED_UNREAD_COUNTER.value || InuConfig.BOTTOM_TABS_HIDE_BADGES.value) return null
        val count = FeedController.getInstance(account).getUnreadCount()
        return when {
            count <= 0 -> null
            count < 1000 -> count.toString()
            count < 1_000_000 -> "${count / 1000}K"
            else -> "${count / 1_000_000}M"
        }
    }

    // entiny: called after feed reads are applied, the main tabs only redraw the badge on their own events
    @JvmStatic
    fun refreshUnreadCounter(account: Int) {
        if (account !in counterTabs.indices) return
        val tab = counterTabs[account]?.get() ?: return
        tab.setCounter(unreadBadge(account), false, true)
    }

    internal fun resetSlot(account: Int) {
        if (account in counterTabs.indices) counterTabs[account] = null
    }
}
