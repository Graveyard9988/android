package desu.inugram.helpers.search

import android.graphics.PorterDuff
import android.graphics.PorterDuffColorFilter
import android.graphics.drawable.GradientDrawable
import android.view.Gravity
import android.view.View
import android.widget.FrameLayout
import android.widget.ImageView
import desu.inugram.InuConfig
import org.telegram.messenger.LocaleController
import org.telegram.messenger.MessageObject
import org.telegram.messenger.MediaDataController
import org.telegram.messenger.MessagesController
import org.telegram.messenger.MessagesStorage
import org.telegram.messenger.UserConfig
import org.telegram.messenger.R
import org.telegram.tgnet.ConnectionsManager
import org.telegram.tgnet.TLRPC
import org.telegram.tgnet.TLRPC.MessagesFilter
import org.telegram.ui.ActionBar.ActionBarMenuSubItem
import org.telegram.ui.ActionBar.Theme
import org.telegram.ui.Cells.ChatMessageCell
import org.telegram.ui.ChatActivity
import org.telegram.ui.Components.ItemOptions
import org.telegram.ui.Components.LayoutHelper
import org.telegram.ui.Components.Reactions.ReactionsLayoutInBubble
import java.lang.ref.WeakReference
import kotlin.math.abs

class SearchFilterHelper(
    private val fragment: ChatActivity,
    searchContainer: FrameLayout,
) {
    init {
        registry.values.removeAll { it.get() == null }
        registry[fragment.classGuid] = WeakReference(this)
    }

    var onlyMatches: Boolean = false
        private set


    enum class FilterItem(val labelRes: Int) {
        GIFS(R.string.InuSearchFilterGifs),
        MUSIC(R.string.InuSearchFilterMusic),
        PHOTOS(R.string.InuSearchFilterPhotos),
        FILES(R.string.InuSearchFilterFiles),
        VIDEOS(R.string.InuSearchFilterVideos),
        VOICE(R.string.InuSearchFilterVoice),
        ROUND(R.string.InuSearchFilterRound),
        POLL(R.string.InuSearchFilterPoll),
        LINKS(R.string.InuSearchFilterLinks),
        STICKERS(R.string.InuSearchFilterStickers),
        FORWARDED(R.string.InuSearchFilterForwarded),
    }

    private val selection: MutableSet<FilterItem> = mutableSetOf()
    private var replyGuid = 0
    private var pageCache: SearchMediaScan.PageCache? = null
    private var cacheContext: SearchContext? = null

    private data class SearchContext(
        val query: String,
        val dialogId: Long,
        val mergeDialogId: Long,
        val threadId: Long,
        val senderId: Long,
        val reactionEmoji: String?,
        val reactionDocumentId: Long?,
        val reactionPaid: Boolean,
        val advancedKey: Int,
    )

    val button: ImageView = ImageView(searchContainer.context).also { b ->
        b.scaleType = ImageView.ScaleType.CENTER
        b.setImageResource(R.drawable.entiny_regex_filter)
        b.colorFilter = PorterDuffColorFilter(
            fragment.getThemedColor(Theme.key_chat_searchPanelIcons),
            PorterDuff.Mode.MULTIPLY,
        )
        b.background =
            Theme.createSelectorDrawable(fragment.getThemedColor(Theme.key_actionBarActionModeDefaultSelector), 1)
        b.contentDescription = LocaleController.getString(R.string.InuSearchFilter)
        b.setOnClickListener { showMenu(b) }
        if (fragment.chatMode == ChatActivity.MODE_SEARCH) {
            b.visibility = View.GONE
        }
        searchContainer.addView(
            b,
            LayoutHelper.createFrame(44, 44f, Gravity.LEFT or Gravity.TOP, 0f, 0f, 0f, 0f),
        )
    }

    fun reset() {
        cancelScan()
        if (onlyMatches) {
            onlyMatches = false
            applyOnlyMatches()
        }
        selection.clear()
    }

    fun cancelScan() {
        clearCache()
        fragment.mediaDataController.inu_cancelSearchScan(fragment.classGuid)
    }

    private fun clearCache() {
        pageCache?.pages?.evictAll()
        pageCache = null
        cacheContext = null
    }

    fun invalidateCacheForEdits(messages: List<MessageObject>) {
        val senderId = cacheContext?.senderId ?: return
        if (senderId == 0L || messages.any { it.fromChatId == senderId }) clearCache()
    }

    fun invalidateCacheForDeletion(messageIds: List<Int>) {
        val senderId = cacheContext?.senderId ?: return
        val cache = pageCache ?: return
        for (page in cache.pages.snapshot().values) {
            if (page.messages.any { it.id in messageIds && (senderId == 0L || MessageObject.getFromChatId(it) == senderId) }) {
                clearCache()
                return
            }
        }
    }

    fun rerunSearch() {
        fragment.mediaDataController.searchMessagesInChat(
            fragment.searchingQuery,
            fragment.dialogId,
            fragment.mergeDialogId,
            fragment.classGuid,
            0,
            fragment.threadMessageId,
            fragment.searchingUserMessages,
            fragment.searchingChatMessages,
            fragment.searchingReaction
        )
    }

    private fun isSearchingByUser(): Boolean =
        fragment.searchingUserMessages != null || fragment.searchingChatMessages != null

    fun getFilter(): MessagesFilter = if (isSearchingByUser()) {
        TLRPC.TL_inputMessagesFilterEmpty()
    } else selectedFilter()

    private fun selectedFilter(): MessagesFilter = when (selection) {
        setOf(FilterItem.GIFS) -> TLRPC.TL_inputMessagesFilterGif()
        setOf(FilterItem.MUSIC) -> TLRPC.TL_inputMessagesFilterMusic()
        setOf(FilterItem.PHOTOS) -> TLRPC.TL_inputMessagesFilterPhotos()
        setOf(FilterItem.FILES) -> TLRPC.TL_inputMessagesFilterDocument()
        setOf(FilterItem.VIDEOS) -> TLRPC.TL_inputMessagesFilterVideo()
        setOf(FilterItem.VOICE) -> TLRPC.TL_inputMessagesFilterVoice()
        setOf(FilterItem.ROUND) -> TLRPC.TL_inputMessagesFilterRoundVideo()
        setOf(FilterItem.POLL) -> TLRPC.TL_inputMessagesFilterPoll()
        setOf(FilterItem.LINKS) -> TLRPC.TL_inputMessagesFilterUrl()
        setOf(FilterItem.PHOTOS, FilterItem.VIDEOS) -> TLRPC.TL_inputMessagesFilterPhotoVideo()
        setOf(FilterItem.VOICE, FilterItem.ROUND) -> TLRPC.TL_inputMessagesFilterRoundVoice()
        else -> TLRPC.TL_inputMessagesFilterEmpty()
    }

    private fun toggle(item: FilterItem) {
        if (item in selection) {
            val candidate = selection - item
            if (candidate in VALID_COMBOS) {
                selection.remove(item)
            } else {
                selection.clear()
            }
        } else {
            val candidate = selection + item
            if (candidate in VALID_COMBOS) {
                selection.add(item)
            } else {
                selection.clear()
                selection.add(item)
            }
        }
    }

    private fun applyOnlyMatches() {
        val mdc = fragment.mediaDataController
        if (onlyMatches) {
            val found = ArrayList(mdc.foundMessageObjects)
            val sel = mdc.searchPosition
            val targetId = if (sel in 0 until found.size) found[sel].id else 0
            fragment.setFilterMessages(true, true, false)
            loadRepliesForGuid(fragment.currentAccount, found, fragment.dialogId, fragment.threadMessageId, {
                fragment.updateFilteredMessages(true)
                if (targetId != 0) fragment.scrollToMessageId(targetId, 0, true, 0, true, 0)
            }, fragment.classGuid)
        } else {
            val middleId = findMiddleVisibleMessageId()
            var idx = -1
            if (middleId != 0) {
                val found = mdc.foundMessageObjects
                for (i in found.indices) {
                    if (found[i].id == middleId) {
                        idx = i
                        break
                    }
                }
            }
            fragment.setFilterMessages(false, true, false)
            if (idx >= 0) mdc.jumpToSearchedMessage(fragment.classGuid, idx)
        }
    }

    private fun findMiddleVisibleMessageId(): Int {
        val list = fragment.chatListView ?: return 0
        val center = list.measuredHeight / 2
        var best = Int.MAX_VALUE
        var id = 0
        for (i in 0 until list.childCount) {
            val child = list.getChildAt(i)
            if (child !is ChatMessageCell) continue
            val msg: MessageObject = child.messageObject ?: continue
            if (msg.id == 0) continue
            val d = abs((child.top + child.bottom) / 2 - center)
            if (d < best) {
                best = d
                id = msg.id
            }
        }
        return id
    }

    private fun moveCheckRight(sub: ActionBarMenuSubItem) {
        sub.checkView?.let { sub.removeView(it) }
        sub.makeCheckView(2)
    }

    private fun showMenu(anchor: View) {
        val options = ItemOptions
            .makeOptions(fragment, anchor)
            .setLongPressSelectionEnabled(false)
            .setScrimViewBackground(GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(fragment.getThemedColor(Theme.key_chat_messagePanelBackground))
            })
            .setDismissWithButtons(false)
            .setMinWidth(180)
            .setGravity(Gravity.LEFT)
            .forceTop(true)

        val subItems = MENU_ORDER.map { item ->
            val sub = options.addChecked()
            moveCheckRight(sub)
            sub.setText(LocaleController.getString(item.labelRes))
            item to sub
        }
        options.addGap()
        val onlyMatchesSub = options.addChecked()
        moveCheckRight(onlyMatchesSub)
        onlyMatchesSub.setText(LocaleController.getString(R.string.InuSearchFilterOnlyMatches))

        val modeItems = if (AdvancedSearchSupport.enabled()) listOf(
            R.string.InuSearchRegex to InuConfig.SEARCH_REGEX,
            R.string.InuSearchExactPhrase to InuConfig.SEARCH_EXACT_PHRASE,
            R.string.InuSearchCaseSensitive to InuConfig.SEARCH_CASE_SENSITIVE,
            R.string.InuSearchLinksAndFiles to InuConfig.SEARCH_LINKS_AND_FILES,
        ) else emptyList()
        if (modeItems.isNotEmpty()) options.addGap()
        val modeSubs = modeItems.map { (label, item) ->
            val sub = options.addChecked()
            moveCheckRight(sub)
            sub.setText(LocaleController.getString(label))
            item to sub
        }

        val update = Runnable {
            for ((item, sub) in subItems) sub.setChecked(item in selection)
            onlyMatchesSub.setChecked(onlyMatches)
            for ((item, sub) in modeSubs) sub.setChecked(item.value)
        }
        update.run()

        for ((item, sub) in modeSubs) {
            sub.setOnClickListener {
                item.value = !item.value
                clearCache()
                update.run()
                rerunSearch()
            }
        }

        for ((item, sub) in subItems) {
            sub.setOnClickListener {
                toggle(item)
                update.run()
                rerunSearch()
            }
        }
        onlyMatchesSub.setOnClickListener {
            onlyMatches = !onlyMatches
            applyOnlyMatches()
            options.dismiss()
        }

        options.show()
    }

    companion object {
        private val registry = mutableMapOf<Int, WeakReference<SearchFilterHelper>>()

        @JvmStatic
        fun loadRepliesForGuid(
            account: Int, messages: ArrayList<MessageObject>, dialogId: Long, threadId: Long,
            callback: Runnable, guid: Int,
        ) {
            val controller = MediaDataController.getInstance(account)
            val helper = registry[guid]?.get()
            if (helper == null) {
                controller.loadReplyMessagesForMessages(messages, dialogId, 0, threadId, callback, guid, null)
                return
            }
            if (helper.replyGuid == 0) helper.replyGuid = ConnectionsManager.generateClassGuid()
            val replyGuid = helper.replyGuid
            controller.loadReplyMessagesForMessages(messages, dialogId, 0, threadId, {
                if (helper.replyGuid == replyGuid) callback.run()
            }, replyGuid, null)
        }

        @JvmStatic
        fun cancelRepliesForGuid(guid: Int) {
            val helper = registry[guid]?.get() ?: return
            val replyGuid = helper.replyGuid
            if (replyGuid == 0) return
            helper.replyGuid = 0
            val account = helper.fragment.currentAccount
            val connections = ConnectionsManager.getInstance(account)
            connections.cancelRequestsForGuid(replyGuid)
            // Cache lookups already queued by the reply loader can still start requests.
            MessagesStorage.getInstance(account).storageQueue.postRunnable {
                connections.cancelRequestsForGuid(replyGuid)
            }
        }

        @JvmStatic
        fun createScan(
            query: String, dialogId: Long, mergeDialogId: Long, guid: Int, threadId: Long,
            user: TLRPC.User?, chat: TLRPC.Chat?, reaction: ReactionsLayoutInBubble.VisibleReaction?,
            jumpToMessage: Boolean,
        ): SearchMediaScan? = createScan(
            query, dialogId, mergeDialogId, guid, threadId, user, chat, reaction, jumpToMessage, true,
        )

        private fun createScan(
            query: String, dialogId: Long, mergeDialogId: Long, guid: Int, threadId: Long,
            user: TLRPC.User?, chat: TLRPC.Chat?, reaction: ReactionsLayoutInBubble.VisibleReaction?,
            jumpToMessage: Boolean, allowAdvanced: Boolean,
        ): SearchMediaScan? {
            val helper = registry[guid]?.get() ?: return null
            val account = helper.fragment.currentAccount
            val parsed = if (allowAdvanced && reaction == null && helper.fragment.chatMode != ChatActivity.MODE_SEARCH) {
                AdvancedSearchSupport.parse(query)
            } else null
            val fromName = parsed?.from
            var sender: TLRPC.InputPeer? = null
            var senderId = 0L
            if (user != null) {
                sender = MessagesController.getInputPeer(user)
                senderId = user.id
            } else if (chat != null) {
                sender = MessagesController.getInputPeer(chat)
                senderId = -chat.id
            } else if (fromName != null) {
                when (val found = AdvancedSearchSupport.resolveSender(account, fromName)) {
                    is TLRPC.User -> {
                        sender = MessagesController.getInputPeer(found)
                        senderId = found.id
                    }
                    is TLRPC.Chat -> {
                        sender = MessagesController.getInputPeer(found)
                        senderId = -found.id
                    }
                }
            }
            // entiny: stickers and forwarded have no server filter, so they are narrowed on the device
            val localOnly = helper.selection.any { it == FilterItem.STICKERS || it == FilterItem.FORWARDED }
            if (sender == null && parsed == null && !localOnly) {
                helper.clearCache()
                return null
            }
            val filter: MessagesFilter = when {
                helper.selection.isNotEmpty() -> helper.selectedFilter()
                parsed != null -> AdvancedSearchSupport.serverFilter(parsed.types) ?: TLRPC.TL_inputMessagesFilterEmpty()
                else -> TLRPC.TL_inputMessagesFilterEmpty()
            }
            val history = (parsed != null && (
                parsed.needsFullScan ||
                    (!parsed.hasTextTerms && filter is TLRPC.TL_inputMessagesFilterEmpty && (sender == null || dialogId > 0))
                )) || (parsed == null && localOnly && sender == null && query.isBlank())
            if (history) {
                val self = UserConfig.getInstance(account).clientUserId
                // entiny: saved and monoforum sub-dialogs have no plain history request, so they keep the stock search
                if (threadId != 0L && (dialogId == self || MessagesStorage.getInstance(account).isMonoForum(dialogId))) {
                    return if (allowAdvanced) createScan(query, dialogId, mergeDialogId, guid, threadId, user, chat, reaction, jumpToMessage, false) else null
                }
            }
            val context = SearchContext(
                query, dialogId, mergeDialogId, threadId, senderId,
                reaction?.emojicon, reaction?.documentId, reaction?.isStar == true,
                if (parsed != null) AdvancedSearchSupport.optionsKey() + 1 else 0,
            )
            if (helper.cacheContext != context) {
                helper.clearCache()
                helper.cacheContext = context
            }
            if (parsed == null && helper.selection.isEmpty()) return null
            var cache = helper.pageCache
            if (cache == null) {
                cache = SearchMediaScan.PageCache()
                helper.pageCache = cache
            }
            return SearchMediaScan(
                account, guid, query, dialogId, mergeDialogId, threadId,
                sender, senderId, filter, helper.selection.toSet(), reaction, jumpToMessage, cache,
                parsed, history,
            )
        }

        @JvmStatic
        fun scanForGuid(account: Int, guid: Int): SearchMediaScan? {
            val scan = MediaDataController.getInstance(account).inu_searchScan ?: return null
            if (scan.guid != guid) return null
            return scan
        }

        @JvmStatic
        fun filterForGuid(classGuid: Int): MessagesFilter =
            registry[classGuid]?.get()?.getFilter() ?: TLRPC.TL_inputMessagesFilterEmpty()

        @JvmStatic
        fun isOnlyMatchesForGuid(classGuid: Int): Boolean =
            registry[classGuid]?.get()?.onlyMatches == true

        private val MENU_ORDER = listOf(
            FilterItem.PHOTOS,
            FilterItem.VIDEOS,
            FilterItem.FILES,
            FilterItem.VOICE,
            FilterItem.ROUND,
            FilterItem.GIFS,
            FilterItem.MUSIC,
            FilterItem.POLL,
            FilterItem.LINKS,
            FilterItem.STICKERS,
            FilterItem.FORWARDED,
        )

        private val VALID_COMBOS: Set<Set<FilterItem>> = setOf(
            emptySet(),
            setOf(FilterItem.GIFS),
            setOf(FilterItem.MUSIC),
            setOf(FilterItem.PHOTOS),
            setOf(FilterItem.FILES),
            setOf(FilterItem.VIDEOS),
            setOf(FilterItem.VOICE),
            setOf(FilterItem.ROUND),
            setOf(FilterItem.POLL),
            setOf(FilterItem.LINKS),
            setOf(FilterItem.STICKERS),
            setOf(FilterItem.FORWARDED),
            setOf(FilterItem.PHOTOS, FilterItem.VIDEOS),
            setOf(FilterItem.VOICE, FilterItem.ROUND),
        )
    }
}
