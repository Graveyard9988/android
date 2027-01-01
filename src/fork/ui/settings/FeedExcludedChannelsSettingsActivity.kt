package desu.inugram.ui.settings

import android.content.Context
import android.view.View
import desu.inugram.InuConfig
import desu.inugram.SearchRegistry
import desu.inugram.helpers.InuUtils
import desu.inugram.helpers.feed.FeedCategories
import desu.inugram.helpers.feed.FeedChannelSet
import desu.inugram.helpers.feed.FeedConfig
import desu.inugram.helpers.feed.FeedController
import desu.inugram.helpers.feed.FeedHelper
import desu.inugram.ui.showInputDialog
import org.telegram.messenger.LocaleController
import org.telegram.messenger.NotificationCenter
import org.telegram.messenger.R
import org.telegram.ui.ActionBar.ActionBar
import org.telegram.ui.ActionBar.ActionBarMenuItem
import org.telegram.ui.Components.UItem
import org.telegram.ui.Components.UniversalAdapter
import java.util.Locale
import org.telegram.tlgen.*

// entiny: channel list layout ported from exteraless (https://github.com/exteraless/exteraless)
class FeedExcludedChannelsSettingsActivity : SettingsPageActivity() {

    private val channels = ArrayList<TLGen_Chat>()
    private var otherItem: ActionBarMenuItem? = null
    private var query: String? = null
    private var searching = false

    private val needReloadListener: (Boolean) -> Unit = { reloadChannels() }

    override fun getTitle(): CharSequence = LocaleController.getString(R.string.InuFeed)

    override fun createView(context: Context): View {
        val view = super.createView(context)
        simpleActionBar.setActionBarMenuOnItemClick(object : ActionBar.ActionBarMenuOnItemClick() {
            override fun onItemClick(id: Int) {
                when (id) {
                    -1 -> finishFragment()
                    MENU_SELECT_ALL -> setAllExcluded(false)
                    MENU_DESELECT_ALL -> setAllExcluded(true)
                }
            }
        })
        addSearch(MENU_SEARCH, Locale.ROOT, trim = true, onExpand = { expanded ->
            searching = expanded
            if (expanded) {
                otherItem?.visibility = View.GONE
            } else {
                query = null
                updateOverflowVisibility()
                listView?.adapter?.update(true)
            }
        }) {
            query = it
            listView?.adapter?.update(true)
        }
        otherItem = simpleActionBar.createMenu().addItem(MENU_OTHER, R.drawable.ic_ab_other).also {
            it.addSubItem(MENU_SELECT_ALL, R.drawable.msg_select, LocaleController.getString(R.string.SelectAll))
            it.addSubItem(MENU_DESELECT_ALL, R.drawable.msg_cancel, LocaleController.getString(R.string.DeselectAll))
        }
        updateOverflowVisibility()
        listView.allowReorder(true)
        listView.listenReorder { _, items ->
            val ids = items.mapNotNull { (it.`object` as? FeedCategories.Category)?.id }
            if (ids.isNotEmpty()) FeedConfig.getInstance(currentAccount).categories.reorder(ids)
        }
        reloadChannels()
        return view
    }

    override fun onResume() {
        super.onResume()
        updateOverflowVisibility()
        listView?.adapter?.update(true)
    }

    override fun onFragmentCreate(): Boolean {
        FeedController.getInstance(currentAccount).addNeedReloadListener(needReloadListener)
        return super.onFragmentCreate()
    }

    override fun onFragmentDestroy() {
        FeedController.peekInstance(currentAccount)?.removeNeedReloadListener(needReloadListener)
        super.onFragmentDestroy()
    }

    override fun onBackPressed(invoked: Boolean): Boolean {
        if (!searching) return super.onBackPressed(invoked)
        if (invoked) simpleActionBar.closeSearchField()
        return false
    }

    private fun reloadChannels() {
        if (!FeedHelper.isCustomFeed()) return
        FeedController.getInstance(currentAccount).loadChannels { loaded, _ ->
            channels.clear()
            channels.addAll(loaded)
            channels.sortBy { it.title?.lowercase(Locale.ROOT) ?: "" }
            listView?.adapter?.update(true)
        }
    }

    private fun updateOverflowVisibility() {
        otherItem?.visibility = if (!searching && FeedHelper.isCustomFeed()) View.VISIBLE else View.GONE
    }

    private fun setAllExcluded(excluded: Boolean) {
        val config = FeedConfig.getInstance(currentAccount)
        if (excluded) config.excludeAll(channels.map { -it.id }) else config.clearExcluded()
        FeedChannelSet.invalidate(currentAccount)
        listView?.adapter?.update(true)
    }

    private fun selectFeedMode(mode: Int) {
        if (InuConfig.FEED_MODE.value == mode) return
        InuConfig.FEED_MODE.value = mode
        updateOverflowVisibility()
        if (mode == InuConfig.FeedModeItem.CUSTOM) reloadChannels()
        FeedHelper.refreshUnreadCounter(currentAccount)
        NotificationCenter.getInstance(currentAccount).postNotificationName(NotificationCenter.updateInterfaces, 0)
        softRebuild()
        listView?.adapter?.update(true)
    }

    override fun fillItems(items: ArrayList<UItem>, adapter: UniversalAdapter?) {
        val config = FeedConfig.getInstance(currentAccount)
        val q = query
        val noQuery = q.isNullOrEmpty()
        val isCustom = FeedHelper.isCustomFeed()
        if (noQuery) {
            items.add(UItem.asHeader(LocaleController.getString(R.string.InuFeedMode)))
            items.add(
                UItem.asRadio(MODE_TELEGRAM_NEWS, LocaleController.getString(R.string.InuFeedModeTelegramNews))
                    .setChecked(!isCustom)
            )
            items.add(
                UItem.asRadio(MODE_CUSTOM_FEED, SettingsBadge.title(LocaleController.getString(R.string.InuFeedModeCustom), slug = "feed-mode"))
                    .setChecked(isCustom)
            )
            items.add(UItem.asShadow(LocaleController.getString(R.string.InuFeedModeInfo)))
            if (!isCustom) {
                items.add(UItem.asCheck(TOGGLE_NEWS_READING, SettingsBadge.title(LocaleController.getString(R.string.InuNewsReader), slug = "news-reading")).setChecked(InuConfig.NEWS_READING.value))
                items.add(UItem.asShadow(null))
                return
            }

            items.add(UItem.asCheck(TOGGLE_UNREAD_COUNTER, LocaleController.getString(R.string.InuFeedUnreadCounter)).setChecked(InuConfig.FEED_UNREAD_COUNTER.value))
            items.add(UItem.asCheck(TOGGLE_INCLUDE_ARCHIVED, LocaleController.getString(R.string.InuFeedIncludeArchived)).setChecked(InuConfig.FEED_INCLUDE_ARCHIVED.value))
            items.add(mkTwoLineCheckItem(TOGGLE_NEWEST_ON_TOP, R.string.InuFeedNewestOnTop, R.string.InuFeedNewestOnTopInfo, InuConfig.FEED_NEWEST_ON_TOP.value))
            items.add(mkTwoLineCheckItem(TOGGLE_MARK_READ_ON_SCROLL, R.string.InuFeedMarkReadOnScroll, R.string.InuFeedMarkReadOnScrollInfo, InuConfig.FEED_MARK_READ_ON_SCROLL.value))
            items.add(UItem.asShadow(null))
            items.add(UItem.asHeader(LocaleController.getString(R.string.InuFeedCategories)))
            adapter?.reorderSectionStart()
            for ((index, category) in config.categories.categories.withIndex()) {
                val item = UItem.asButton(
                    CATEGORY_BASE + index, R.drawable.msg_folders, category.title,
                    if (category.hidden) LocaleController.getString(R.string.InuFeedCategoryHidden) else ""
                )
                item.`object` = category
                items.add(item)
            }
            adapter?.reorderSectionEnd()
            items.add(UItem.asButton(CREATE_CATEGORY, R.drawable.msg_add, LocaleController.getString(R.string.InuFeedCategoryCreate)))
            items.add(UItem.asShadow(LocaleController.getString(R.string.InuFeedCategoriesInfo)))
        } else if (!isCustom) {
            return
        }

        val shown = ArrayList<UItem>()
        val hidden = ArrayList<UItem>()
        for ((index, chat) in channels.withIndex()) {
            if (!noQuery && chat.title?.lowercase(Locale.ROOT)?.contains(q!!) != true) continue
            val excluded = config.isExcluded(-chat.id)
            val item = UItem.asUserCheckbox(CHANNEL_BASE + index, chat).setChecked(!excluded)
            (if (excluded) hidden else shown).add(item)
        }

        if (shown.isNotEmpty()) {
            items.add(UItem.asHeader(LocaleController.getString(R.string.InuFeedShownChannels)))
            items.addAll(shown)
        }
        if (hidden.isNotEmpty()) {
            if (shown.isNotEmpty()) items.add(UItem.asShadow(null))
            items.add(UItem.asHeader(LocaleController.getString(R.string.InuFeedHiddenChannels)))
            items.addAll(hidden)
        }
        if (noQuery && shown.isEmpty() && hidden.isEmpty()) {
            items.add(UItem.asShadow(LocaleController.getString(R.string.InuFeedNoChannels)))
        }
    }

    override fun onClick(item: UItem, view: View, position: Int, x: Float, y: Float) {
        val category = item.`object` as? FeedCategories.Category
        if (category != null) {
            presentFragment(FeedCategoryEditActivity(category.id))
            return
        }
        val chat = item.`object` as? TLGen_Chat
        when {
            item.id == MODE_TELEGRAM_NEWS -> selectFeedMode(InuConfig.FeedModeItem.TELEGRAM_NEWS)
            item.id == MODE_CUSTOM_FEED -> selectFeedMode(InuConfig.FeedModeItem.CUSTOM)
            item.id == CREATE_CATEGORY -> showInputDialog(this, LocaleController.getString(R.string.InuFeedCategoryName)) { title ->
                if (title.isBlank()) return@showInputDialog false
                val created = FeedConfig.getInstance(currentAccount).categories.create(title)
                presentFragment(FeedCategoryEditActivity(created.id))
                true
            }
            item.id == TOGGLE_NEWS_READING -> {
                InuConfig.NEWS_READING.value = !InuConfig.NEWS_READING.value
                listView?.adapter?.update(true)
            }
            item.id == TOGGLE_UNREAD_COUNTER -> {
                InuConfig.FEED_UNREAD_COUNTER.value = !InuConfig.FEED_UNREAD_COUNTER.value
                FeedHelper.refreshUnreadCounter(currentAccount)
                NotificationCenter.getInstance(currentAccount).postNotificationName(NotificationCenter.updateInterfaces, 0)
                listView?.adapter?.update(true)
            }
            item.id == TOGGLE_INCLUDE_ARCHIVED -> {
                InuConfig.FEED_INCLUDE_ARCHIVED.value = !InuConfig.FEED_INCLUDE_ARCHIVED.value
                FeedChannelSet.invalidate(currentAccount)
                reloadChannels()
                listView?.adapter?.update(true)
            }
            item.id == TOGGLE_NEWEST_ON_TOP -> {
                InuConfig.FEED_NEWEST_ON_TOP.value = !InuConfig.FEED_NEWEST_ON_TOP.value
                softRebuild()
                listView?.adapter?.update(true)
            }
            item.id == TOGGLE_MARK_READ_ON_SCROLL -> {
                InuConfig.FEED_MARK_READ_ON_SCROLL.value = !InuConfig.FEED_MARK_READ_ON_SCROLL.value
                listView?.adapter?.update(true)
            }
            chat != null -> {
                val checked = !item.checked
                FeedConfig.getInstance(currentAccount).setExcluded(-chat.id, !checked)
                item.setChecked(checked)
                (listView?.findViewByItemId(item.id) as? org.telegram.ui.Cells.CheckBoxCell)?.setChecked(checked, true)
                listView?.adapter?.update(true)
            }
        }
    }

    companion object {
        private const val CATEGORY_BASE = 200_000
        private const val CHANNEL_BASE = 100_000
        private const val MENU_SEARCH = 0
        private const val MENU_SELECT_ALL = 1
        private const val MENU_DESELECT_ALL = 2
        private const val MENU_OTHER = 3

        private val MODE_TELEGRAM_NEWS = InuUtils.generateId()
        private val MODE_CUSTOM_FEED = InuUtils.generateId()
        private val CREATE_CATEGORY = InuUtils.generateId()
        private val TOGGLE_NEWS_READING = InuUtils.generateId()
        private val TOGGLE_UNREAD_COUNTER = InuUtils.generateId()
        private val TOGGLE_INCLUDE_ARCHIVED = InuUtils.generateId()
        private val TOGGLE_NEWEST_ON_TOP = InuUtils.generateId()
        private val TOGGLE_MARK_READ_ON_SCROLL = InuUtils.generateId()

        @JvmField
        val PAGE = SearchRegistry.Page(
            slug = "feed-channels",
            titleRes = R.string.InuFeed,
            iconRes = R.drawable.entiny_chat_feed,
            factory = ::FeedExcludedChannelsSettingsActivity,
            autoCollect = false,
            entries = listOf(
                SearchRegistry.Entry("feed-mode", R.string.InuFeedMode, MODE_CUSTOM_FEED, aliases = listOf("use-telegram-feed")),
                SearchRegistry.Entry("news-reading", R.string.InuNewsReader, TOGGLE_NEWS_READING),
                SearchRegistry.Entry("feed-unread-counter", R.string.InuFeedUnreadCounter, TOGGLE_UNREAD_COUNTER),
                SearchRegistry.Entry("feed-categories", R.string.InuFeedCategories, CREATE_CATEGORY),
                SearchRegistry.Entry("feed-include-archived", R.string.InuFeedIncludeArchived, TOGGLE_INCLUDE_ARCHIVED),
                SearchRegistry.Entry("feed-newest-on-top", R.string.InuFeedNewestOnTop, TOGGLE_NEWEST_ON_TOP),
                SearchRegistry.Entry("feed-mark-read-on-scroll", R.string.InuFeedMarkReadOnScroll, TOGGLE_MARK_READ_ON_SCROLL),
            ),
        )
    }
}
