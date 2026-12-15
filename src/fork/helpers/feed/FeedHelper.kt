package desu.inugram.helpers.feed

import desu.inugram.InuConfig
import desu.inugram.ui.feed.FeedActivity
import desu.inugram.ui.settings.FeedExcludedChannelsSettingsActivity
import org.telegram.messenger.UserConfig
import org.telegram.ui.ActionBar.BaseFragment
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
