package desu.inugram.helpers.feed

import android.os.Looper
import android.util.SparseArray
import android.util.SparseIntArray
import androidx.collection.LongSparseArray
import desu.inugram.InuHooks
import org.telegram.messenger.AndroidUtilities
import org.telegram.messenger.ChatObject
import org.telegram.messenger.DialogObject
import org.telegram.messenger.MessageObject
import org.telegram.messenger.MessagesController
import org.telegram.messenger.MessagesStorage
import org.telegram.messenger.NotificationCenter
import org.telegram.messenger.SharedConfig
import org.telegram.messenger.UserConfig
import org.telegram.messenger.Utilities
import org.telegram.tgnet.ConnectionsManager
import org.telegram.tgnet.TLRPC
import org.telegram.ui.ChatActivity
import java.util.concurrent.CopyOnWriteArraySet
import org.telegram.tlgen.*

class FeedController private constructor(
    @JvmField val currentAccount: Int,
) : NotificationCenter.NotificationCenterDelegate {

    val store = FeedStore()
    private val unreadTracker = FeedUnreadTracker(currentAccount, store.getMessages())
    private val loader = FeedTimelineLoader(currentAccount)
    private val backfill = FeedBackfillCoordinator(currentAccount) { onBackfillRoundFinished(it) }
    private val needReloadListeners = CopyOnWriteArraySet<(Boolean) -> Unit>()
    private val channelsListener = FeedChannelRegistry.Listener { added, removed -> onFeedChannelsChanged(added, removed) }

    private val initialLoadWaiters = ArrayList<IntArray>()
    private val closedRefreshGuid = ConnectionsManager.generateClassGuid()
    private val closedRefreshRunnable = Runnable { runClosedRefresh() }
    private var closedRefreshScheduled = false

    private var staleOlderRetries = 0
    private var staleNewerRetries = 0
    private var attemptRounds = 0
    private var cachedIncludedChannelCount = 0
    private var configGeneration = 0
    private var activeSelectionKey = FeedConfig.getInstance(currentAccount).selectionKey
    private var sessionGeneration = 0
    private var heldGuid = 0
    private var heldLoadIndex = 0
    private var uiActiveClients = 0
    private var backgroundBackfillPending = false

    private var hasChannels = false
    private var hasIncludedChannels = false
    private var initialUnreadScrollPending = true
    private var loading = false
    private var loadingNewer = false
    private var hasMoreNewer = false
    private var newerPagingBoundsDirty = false
    private var olderPagingBoundsDirty = false

    val savedScrollPosition: SavedScrollPosition?
        get() = FeedUpdatesHelper.readScrollPosition(currentAccount)

    fun interface ChannelsCallback {
        fun onChannels(channels: ArrayList<TLGen_Chat>, includedCount: Int)
    }

    class SavedScrollPosition internal constructor(
        @JvmField val dialogId: Long,
        @JvmField val messageId: Int,
        @JvmField val offsetTop: Int,
    )

    init {
        if (Looper.myLooper() == Looper.getMainLooper()) {
            subscribe(currentAccount)
        } else {
            AndroidUtilities.runOnUIThread { subscribe(currentAccount) }
        }
    }

    private fun subscribe(account: Int) {
        val nc = NotificationCenter.getInstance(account)
        nc.addObserver(this, NotificationCenter.dialogFiltersUpdated)
        nc.addObserver(this, NotificationCenter.messagesDidLoad)
        nc.addObserver(this, NotificationCenter.loadingMessagesFailed)
        nc.addObserver(this, NotificationCenter.messagesDeleted)
        nc.addObserver(this, NotificationCenter.historyCleared)
        nc.addObserver(this, NotificationCenter.didReceiveNewMessages)
        FeedChannelRegistry.getInstance(account).addListener(channelsListener)
    }

    private fun unsubscribe() {
        val nc = NotificationCenter.getInstance(currentAccount)
        nc.removeObserver(this, NotificationCenter.dialogFiltersUpdated)
        nc.removeObserver(this, NotificationCenter.messagesDidLoad)
        nc.removeObserver(this, NotificationCenter.loadingMessagesFailed)
        nc.removeObserver(this, NotificationCenter.messagesDeleted)
        nc.removeObserver(this, NotificationCenter.historyCleared)
        nc.removeObserver(this, NotificationCenter.didReceiveNewMessages)
        FeedChannelRegistry.peekInstance(currentAccount)?.removeListener(channelsListener)
    }

    fun addNeedReloadListener(listener: (Boolean) -> Unit) {
        needReloadListeners.add(listener)
    }

    fun removeNeedReloadListener(listener: (Boolean) -> Unit) {
        needReloadListeners.remove(listener)
    }

    private fun isUiActive(): Boolean = uiActiveClients > 0

    private inline fun runOnStorage(crossinline block: (slotGen: Long, generation: Int) -> Unit) {
        val generation = sessionGeneration
        val slotGen = InuHooks.slotGeneration(currentAccount)
        MessagesStorage.getInstance(currentAccount).storageQueue.postRunnable {
            if (slotGen != InuHooks.slotGeneration(currentAccount)) return@postRunnable
            block(slotGen, generation)
        }
    }

    private inline fun runOnUiIfSlotCurrent(slotGen: Long, crossinline block: () -> Unit) {
        AndroidUtilities.runOnUIThread {
            if (slotGen == InuHooks.slotGeneration(currentAccount)) block()
        }
    }

    private inline fun runOnUiIfSessionCurrent(slotGen: Long, generation: Int, crossinline block: () -> Unit) {
        AndroidUtilities.runOnUIThread {
            if (slotGen == InuHooks.slotGeneration(currentAccount) && generation == sessionGeneration) block()
        }
    }

    private fun applyEnumeration(enumeration: FeedTimelineLoader.ChannelEnumeration) {
        if (enumeration.failed || !loader.isEnumerationCurrent(enumeration)) return
        hasChannels = enumeration.hasChannels
        hasIncludedChannels = enumeration.included.isNotEmpty()
        cachedIncludedChannelCount = enumeration.included.size
        for (snapshot in enumeration.included) {
            var readInboxMax = snapshot.readInboxMax
            if (readInboxMax <= 0 && snapshot.unreadCount <= 0) {
                readInboxMax = snapshot.topMessage
            }
            unreadTracker.applyReadInboxMax(snapshot.dialogId, readInboxMax)
        }
    }

    private fun createMessageObjects(
        messages: ArrayList<TLRPC.Message>,
        users: ArrayList<TLGen_User>,
        chats: ArrayList<TLGen_Chat>,
    ): ArrayList<MessageObject> =
        FeedUpdatesHelper.createMessageObjects(currentAccount, messages, users, chats, FEED_SEARCH_TYPE)

    private fun ensureCurrentConfig() {
        val config = FeedConfig.getInstance(currentAccount)
        if (activeSelectionKey != config.selectionKey) {
            clear()
            return
        }
        if (configGeneration != config.generation) {
            applyConfigChange { postNeedReload(it) }
        }
    }

    private fun postNeedReload(truncated: Boolean) {
        for (listener in needReloadListeners) {
            listener(truncated)
        }
    }

    private fun flushInitialLoadWaiters() {
        if (initialLoadWaiters.isEmpty()) return
        val waiters = ArrayList(initialLoadWaiters)
        initialLoadWaiters.clear()
        val visibleMessages = store.getVisibleMessages()
        for (waiter in waiters) {
            postFeedResults(waiter[0], waiter[1], visibleMessages, 0)
            postFeedCount(waiter[0])
        }
    }

    private fun onBackfillRoundFinished(success: Boolean) {
        if (backgroundBackfillPending) {
            backgroundBackfillPending = false
            if (success) {
                reconcileChannelSet { postNeedReload(it) }
            }
            return
        }
        if (!loading) return
        if (success) runAttempt() else failOlderLoad(heldGuid, heldLoadIndex)
    }

    private fun failInitialLoadWaiters() {
        if (initialLoadWaiters.isEmpty()) return
        val waiters = ArrayList(initialLoadWaiters)
        initialLoadWaiters.clear()
        for (waiter in waiters) {
            postFeedResults(waiter[0], waiter[1], ArrayList(), LOAD_TYPE_OLDER, failed = true)
        }
    }

    private fun failOlderLoad(classGuid: Int, loadIndex: Int) {
        loading = false
        postFeedResults(classGuid, loadIndex, ArrayList(), LOAD_TYPE_OLDER, failed = true)
        failInitialLoadWaiters()
    }

    private fun failNewerLoad(classGuid: Int, loadIndex: Int) {
        loadingNewer = false
        postFeedResults(classGuid, loadIndex, ArrayList(), LOAD_TYPE_NEWER, failed = true)
    }

    private fun acceptOlderEnumeration(enumeration: FeedTimelineLoader.ChannelEnumeration, classGuid: Int, loadIndex: Int): Boolean {
        if (loader.isEnumerationCurrent(enumeration)) return true
        if (staleOlderRetries++ < 2) runAttempt() else failOlderLoad(classGuid, loadIndex)
        return false
    }

    private fun acceptNewerEnumeration(enumeration: FeedTimelineLoader.ChannelEnumeration, classGuid: Int, loadIndex: Int): Boolean {
        if (loader.isEnumerationCurrent(enumeration)) return true
        if (staleNewerRetries++ < 2) runLoadNewer(classGuid, loadIndex) else failNewerLoad(classGuid, loadIndex)
        return false
    }

    private fun onFeedChannelsChanged(added: HashSet<Long>, removed: HashSet<Long>) {
        loader.invalidateChannelCache()
        for (dialogId in removed) {
            deleteHistory(dialogId, Int.MAX_VALUE)
        }
        if (added.isEmpty()) {
            postNeedReload(false)
        } else {
            reconcileChannelSet { postNeedReload(it) }
        }
    }

    private fun onFeedRowsRemoved() {
        if (loading) olderPagingBoundsDirty = true
        if (loadingNewer) newerPagingBoundsDirty = true
    }

    private fun postFeedCount(classGuid: Int) {
        NotificationCenter.getInstance(currentAccount).postNotificationName(
            NotificationCenter.hashtagSearchUpdated,
            classGuid, store.getCount(), store.isEndReached(), 0, 0, 0
        )
    }

    private fun postFeedResults(
        classGuid: Int,
        loadIndex: Int,
        messages: ArrayList<MessageObject>,
        loadType: Int,
        hasMore: Boolean = false,
        failed: Boolean = false,
    ) {
        NotificationCenter.getInstance(currentAccount).postNotificationName(
            NotificationCenter.messagesDidLoad,
            0L, messages.size, messages, false, 0, 0, 0, 0, loadType, true,
            classGuid, loadIndex, 0, 0, ChatActivity.MODE_SEARCH, hasMore, failed
        )
    }

    private fun postNewerMessagesLoaded(classGuid: Int, loadIndex: Int, messages: ArrayList<MessageObject>?, hasMore: Boolean) {
        val ordered = ArrayList<MessageObject>()
        var loadType = 0
        if (messages != null && messages.isNotEmpty()) {
            ordered.addAll(messages)
            ordered.reverse()
            loadType = LOAD_TYPE_NEWER
        }
        postFeedResults(classGuid, loadIndex, ordered, loadType, hasMore)
    }

    private fun pruneStaleExclusions(config: FeedConfig, messagesController: MessagesController) {
        var stale: HashSet<Long>? = null
        for (dialogId in config.excludedSnapshot) {
            val chat = messagesController.getChat(-dialogId)
            if (chat != null && !isEligibleChannel(chat)) {
                if (stale == null) stale = HashSet()
                stale.add(dialogId)
            }
        }
        if (stale != null) {
            config.removeExcluded(stale)
            markConfigApplied()
        }
    }

    private fun reconcileChannelSet(callback: Utilities.Callback<Boolean>?) {
        val config = FeedConfig.getInstance(currentAccount).snapshot(currentAccount)
        if (store.isEmpty()) {
            loadChannels { _, _ -> callback?.run(false) }
            return
        }
        val loadedDialogIds = store.getLoadedDialogIds()
        val hiddenDialogIds = store.getHiddenSnapshot()
        val newest = FeedTimelineLoader.Cursor()
        val oldest = FeedTimelineLoader.Cursor()
        newest.set(store.getNewestCursor().date, store.getNewestCursor().uid, store.getNewestCursor().mid)
        oldest.set(store.getOldestCursor().date, store.getOldestCursor().uid, store.getOldestCursor().mid)
        runOnStorage { slotGen, generation ->
            val enumeration = loader.enumerateChannels(config, generation, true)
            val freshDialogIds = ArrayList<Long>()
            for (snapshot in enumeration.included) {
                if (!loadedDialogIds.contains(snapshot.dialogId) || hiddenDialogIds.contains(snapshot.dialogId)) {
                    freshDialogIds.add(snapshot.dialogId)
                }
            }
            val page = if (freshDialogIds.isEmpty()) null else loader.loadChannelWindow(freshDialogIds, newest, oldest)
            val messageObjects = if (page != null) createMessageObjects(page.messages, page.users, page.chats) else null
            val hasFreshDialogs = freshDialogIds.isNotEmpty()
            runOnUiIfSlotCurrent(slotGen) {
                applyReconciledChannelSet(generation, callback, enumeration, page, messageObjects, hasFreshDialogs)
            }
        }
    }

    private fun applyReconciledChannelSet(
        generation: Int,
        callback: Utilities.Callback<Boolean>?,
        enumeration: FeedTimelineLoader.ChannelEnumeration,
        page: FeedTimelineLoader.WindowPage?,
        messageObjects: ArrayList<MessageObject>?,
        hasFreshDialogs: Boolean,
    ) {
        if (generation != sessionGeneration) {
            callback?.run(false)
            return
        }
        if (enumeration.failed || !loader.isEnumerationCurrent(enumeration) || page?.failed == true) {
            callback?.run(false)
            return
        }
        applyEnumeration(enumeration)
        val includedDialogIds = HashSet<Long>()
        for (snapshot in enumeration.included) includedDialogIds.add(snapshot.dialogId)
        store.applyIncludedDialogs(includedDialogIds)
        val truncated = page != null && page.truncated
        if (page != null && !truncated && messageObjects != null && messageObjects.isNotEmpty()) {
            val messagesController = MessagesController.getInstance(currentAccount)
            messagesController.putUsers(page.users, true)
            messagesController.putChats(page.chats, true)
            store.mergeRows(messageObjects)
        }
        if (hasFreshDialogs) {
            store.setEndReached(false)
            if (loading) olderPagingBoundsDirty = true
            if (loadingNewer) newerPagingBoundsDirty = true
        }
        callback?.run(truncated)
    }

    private fun runAttempt() {
        val classGuid = heldGuid
        val loadIndex = heldLoadIndex
        val firstPage = store.getOldestCursor().isEmpty()
        val savedPosition = if (firstPage && attemptRounds == 0) savedScrollPosition else null
        val oldest = FeedTimelineLoader.Cursor()
        oldest.set(store.getOldestCursor().date, store.getOldestCursor().uid, store.getOldestCursor().mid)
        val exhausted = backfill.getExhaustedSnapshot()
        val config = FeedConfig.getInstance(currentAccount).snapshot(currentAccount)
        runOnStorage { slotGen, generation ->
            val enumeration = loader.enumerateChannels(config, generation, false)
            if (enumeration.failed) {
                runOnUiIfSessionCurrent(slotGen, generation) { failOlderLoad(classGuid, loadIndex) }
                return@runOnStorage
            }
            if (enumeration.included.isEmpty()) {
                runOnUiIfSlotCurrent(slotGen) { applyEmptyOlderPage(generation, enumeration, classGuid, loadIndex) }
                return@runOnStorage
            }
            val page = savedPosition?.let { loader.loadSavedPositionPage(enumeration.included, it) }
                ?: loader.loadOlderPage(enumeration.included, oldest, exhausted)
            val messageObjects = createMessageObjects(page.messages, page.users, page.chats)
            runOnUiIfSlotCurrent(slotGen) {
                applyOlderPage(generation, enumeration, page, firstPage, messageObjects, classGuid, loadIndex)
            }
        }
    }

    private fun applyEmptyOlderPage(
        generation: Int,
        enumeration: FeedTimelineLoader.ChannelEnumeration,
        classGuid: Int,
        loadIndex: Int,
    ) {
        if (generation != sessionGeneration) return
        if (!acceptOlderEnumeration(enumeration, classGuid, loadIndex)) return
        applyEnumeration(enumeration)
        olderPagingBoundsDirty = false
        unreadTracker.clear(flushPending = false)
        loading = false
        store.setEndReached(true)
        postFeedResults(classGuid, loadIndex, ArrayList(), LOAD_TYPE_OLDER)
        postFeedCount(classGuid)
        flushInitialLoadWaiters()
    }

    private fun applyOlderPage(
        generation: Int,
        enumeration: FeedTimelineLoader.ChannelEnumeration,
        page: FeedTimelineLoader.OlderPage,
        firstPage: Boolean,
        messageObjects: ArrayList<MessageObject>,
        classGuid: Int,
        loadIndex: Int,
    ) {
        if (generation != sessionGeneration) return
        if (!acceptOlderEnumeration(enumeration, classGuid, loadIndex)) return
        if (page.failed) {
            failOlderLoad(classGuid, loadIndex)
            return
        }
        if (olderPagingBoundsDirty) {
            olderPagingBoundsDirty = false
            attemptRounds = 0
            runAttempt()
            return
        }
        applyEnumeration(enumeration)
        val messagesController = MessagesController.getInstance(currentAccount)
        pruneStaleExclusions(FeedConfig.getInstance(currentAccount), messagesController)
        store.getOldestCursor().set(page.last.date, page.last.uid, page.last.mid)
        if (firstPage && !page.first.isEmpty()) {
            store.getNewestCursor().set(page.first.date, page.first.uid, page.first.mid)
            hasMoreNewer = page.hasMoreNewer
        }
        messagesController.putUsers(page.users, true)
        messagesController.putChats(page.chats, true)
        val appended = store.appendMessages(messageObjects, false)
        if (appended.isEmpty() && page.lastChunkRowCount == FULL_CHUNK_ROW_COUNT) {
            runAttempt()
            return
        }
        val endReached = !page.hasIncomplete && page.lastChunkRowCount < FULL_CHUNK_ROW_COUNT
        if (appended.isEmpty() && !endReached && page.backfillCandidates.isNotEmpty() && attemptRounds < MAX_BACKFILL_ROUNDS) {
            attemptRounds++
            backgroundBackfillPending = false
            backfill.startRound(page.backfillCandidates)
            return
        }
        loading = false
        store.setEndReached(endReached)
        postFeedResults(classGuid, loadIndex, appended, LOAD_TYPE_OLDER)
        postFeedCount(classGuid)
        flushInitialLoadWaiters()
        if (appended.isNotEmpty() && !backgroundBackfillPending) {
            val uncached = ArrayList<LongArray>()
            for (candidate in page.backfillCandidates) {
                if (candidate[2] == Int.MAX_VALUE.toLong()) uncached.add(candidate)
            }
            if (uncached.isNotEmpty()) {
                backgroundBackfillPending = true
                backfill.startRound(uncached)
            }
        }
    }

    private fun runLoadNewer(classGuid: Int, loadIndex: Int) {
        val newest = FeedTimelineLoader.Cursor()
        newest.set(store.getNewestCursor().date, store.getNewestCursor().uid, store.getNewestCursor().mid)
        val config = FeedConfig.getInstance(currentAccount).snapshot(currentAccount)
        runOnStorage { slotGen, generation ->
            val enumeration = loader.enumerateChannels(config, generation, false)
            if (enumeration.failed) {
                runOnUiIfSessionCurrent(slotGen, generation) { failNewerLoad(classGuid, loadIndex) }
                return@runOnStorage
            }
            if (enumeration.included.isEmpty()) {
                runOnUiIfSessionCurrent(slotGen, generation) {
                    if (acceptNewerEnumeration(enumeration, classGuid, loadIndex)) {
                        applyEmptyNewerPage(generation, classGuid, loadIndex)
                    }
                }
                return@runOnStorage
            }
            val page = loader.loadNewerPage(enumeration.included, newest)
            val messageObjects = createMessageObjects(page.messages, page.users, page.chats)
            runOnUiIfSlotCurrent(slotGen) {
                applyNewerPage(generation, classGuid, loadIndex, enumeration, page, messageObjects)
            }
        }
    }

    private fun applyEmptyNewerPage(generation: Int, classGuid: Int, loadIndex: Int) {
        if (generation != sessionGeneration) return
        newerPagingBoundsDirty = false
        loadingNewer = false
        hasMoreNewer = false
        postNewerMessagesLoaded(classGuid, loadIndex, null, false)
        postFeedCount(classGuid)
    }

    private fun applyNewerPage(
        generation: Int,
        classGuid: Int,
        loadIndex: Int,
        enumeration: FeedTimelineLoader.ChannelEnumeration,
        page: FeedTimelineLoader.NewerPage,
        messageObjects: ArrayList<MessageObject>,
    ) {
        if (generation != sessionGeneration) return
        if (!acceptNewerEnumeration(enumeration, classGuid, loadIndex)) return
        if (page.failed) {
            failNewerLoad(classGuid, loadIndex)
            return
        }
        if (newerPagingBoundsDirty) {
            newerPagingBoundsDirty = false
            if (!store.getNewestCursor().isEmpty()) {
                runLoadNewer(classGuid, loadIndex)
                return
            }
            loadingNewer = false
            postNewerMessagesLoaded(classGuid, loadIndex, null, false)
            postFeedCount(classGuid)
            return
        }
        loadingNewer = false
        hasMoreNewer = page.hasMore
        applyEnumeration(enumeration)
        store.getNewestCursor().set(page.first.date, page.first.uid, page.first.mid)
        if (page.messages.isEmpty()) {
            postNewerMessagesLoaded(classGuid, loadIndex, null, page.hasMore)
            if (!page.hasMore) postFeedCount(classGuid)
            return
        }
        val messagesController = MessagesController.getInstance(currentAccount)
        messagesController.putUsers(page.users, true)
        messagesController.putChats(page.chats, true)
        postNewerMessagesLoaded(classGuid, loadIndex, store.appendMessages(messageObjects, true), page.hasMore)
        if (!page.hasMore) postFeedCount(classGuid)
        trimForInactiveCache()
    }

    private fun runClosedRefresh() {
        closedRefreshScheduled = false
        if (isUiActive() || loadingNewer || store.isEmpty() || store.getNewestCursor().isEmpty()) return
        loadNewer(closedRefreshGuid, 0)
    }

    private fun scheduleClosedRefresh() {
        if (closedRefreshScheduled) return
        closedRefreshScheduled = true
        AndroidUtilities.runOnUIThread(closedRefreshRunnable, CLOSED_REFRESH_DELAY)
    }

    fun applyConfigChange(callback: Utilities.Callback<Boolean>?) {
        if (activeSelectionKey != FeedConfig.getInstance(currentAccount).selectionKey) {
            clear()
            callback?.run(true)
            return
        }
        configGeneration = FeedConfig.getInstance(currentAccount).generation
        loader.invalidateChannelCache()
        backfill.clearExhausted()
        reconcileChannelSet(callback)
    }

    fun invalidateChannelCache() {
        loader.invalidateChannelCache()
    }

    fun cancelLoads() {
        sessionGeneration++
        resetLoadingFlags()
        failInitialLoadWaiters()
        backfill.cancel()
    }

    fun clear() {
        sessionGeneration++
        val config = FeedConfig.getInstance(currentAccount)
        activeSelectionKey = config.selectionKey
        configGeneration = config.generation
        unreadTracker.clear(flushPending = false)
        store.clear()
        resetLoadingFlags()
        hasMoreNewer = false
        initialLoadWaiters.clear()
        backfill.cancel()
        backfill.clearExhausted()
        if (closedRefreshScheduled) {
            AndroidUtilities.cancelRunOnUIThread(closedRefreshRunnable)
            closedRefreshScheduled = false
        }
    }

    private fun resetLoadingFlags() {
        loading = false
        loadingNewer = false
        backgroundBackfillPending = false
        olderPagingBoundsDirty = false
        newerPagingBoundsDirty = false
        attemptRounds = 0
    }

    fun consumeInitialUnreadScroll(): Boolean {
        val pending = initialUnreadScrollPending
        initialUnreadScrollPending = false
        return pending
    }

    fun countUnreadBelow(messages: ArrayList<MessageObject?>?, index: Int): Int =
        unreadTracker.countUnreadBelow(messages, index)

    fun deleteHistory(dialogId: Long, maxId: Int): ArrayList<Int> {
        val rowsRemoved = BooleanArray(1)
        val deleted = store.deleteHistory(dialogId, maxId, rowsRemoved)
        if (rowsRemoved[0]) onFeedRowsRemoved()
        return deleted
    }

    fun deleteMessages(dialogId: Long, messageIds: ArrayList<Int>?): ArrayList<Int> {
        val rowsRemoved = BooleanArray(1)
        val deleted = store.deleteMessages(dialogId, messageIds, rowsRemoved)
        if (rowsRemoved[0]) onFeedRowsRemoved()
        return deleted
    }

    @Suppress("UNCHECKED_CAST")
    override fun didReceivedNotification(id: Int, account: Int, vararg args: Any?) {
        when (id) {
            NotificationCenter.dialogFiltersUpdated -> {
                if (FeedConfig.getInstance(currentAccount).folderFilterId != 0) {
                    FeedChannelSet.invalidate(currentAccount)
                    applyConfigChange { postNeedReload(it) }
                }
            }
            NotificationCenter.messagesDidLoad -> backfill.onMessagesDidLoad(args)
            NotificationCenter.loadingMessagesFailed -> backfill.onLoadingMessagesFailed(args)
            NotificationCenter.messagesDeleted -> {
                if (isUiActive() || args[2] as Boolean) return
                var dialogId = args[1] as Long
                if (dialogId == 0L) return
                if (dialogId > 0) dialogId = -dialogId
                deleteMessages(dialogId, args[0] as ArrayList<Int>)
            }
            NotificationCenter.historyCleared -> {
                if (isUiActive()) return
                val dialogId = args[0] as Long
                if (DialogObject.isChatDialog(dialogId)) {
                    deleteHistory(dialogId, args[1] as Int)
                }
            }
            NotificationCenter.didReceiveNewMessages -> {
                if (isUiActive() || args[2] as Boolean || store.isEmpty() || store.getNewestCursor().isEmpty() ||
                    !isIncludedChannelPost(args[0] as Long)
                ) return
                scheduleClosedRefresh()
            }
        }
    }

    fun findFirstUnreadIndex(messages: ArrayList<MessageObject?>?): Int = unreadTracker.findFirstUnreadIndex(messages)

    val includedChannelCount: Int
        get() = cachedIncludedChannelCount

    fun getMessage(dialogId: Long, messageId: Int): MessageObject? = store.getMessage(dialogId, messageId)

    val messages: ArrayList<MessageObject>
        get() = store.getMessages()

    fun getUnreadCount(): Int = unreadTracker.getUnreadCount()

    fun hasChannels(): Boolean = hasChannels

    fun hasIncludedChannels(): Boolean = hasIncludedChannels

    fun hasMessagesForDialog(dialogId: Long): Boolean = store.hasMessagesForDialog(dialogId)

    fun hasNoSyntheticIds(): Boolean = store.hasNoSyntheticIds()

    fun isIncludedChannelPost(dialogId: Long): Boolean {
        val config = FeedConfig.getInstance(currentAccount)
        if (!DialogObject.isChatDialog(dialogId) || config.isHidden(currentAccount, dialogId)) return false
        val messagesController = MessagesController.getInstance(currentAccount)
        if (config.categories.selected == null && !config.includeArchived) {
            val dialog = messagesController.dialogs_dict.get(dialogId)
            if (dialog != null && dialog.folder_id == 1) return false
        }
        return isEligibleChannel(messagesController.getChat(-dialogId))
    }

    @JvmOverloads
    fun loadChannels(includeAll: Boolean = false, callback: ChannelsCallback?) {
        val config = FeedConfig.getInstance(currentAccount).snapshot(currentAccount, includeAllArchived = includeAll)
        runOnStorage { slotGen, generation ->
            val enumeration = loader.enumerateChannels(config, generation, false)
            runOnUiIfSessionCurrent(slotGen, generation) {
                if (enumeration.failed || !loader.isEnumerationCurrent(enumeration)) return@runOnUiIfSessionCurrent
                if (!includeAll) applyEnumeration(enumeration)
                MessagesController.getInstance(currentAccount).putChats(enumeration.channels, true)
                callback?.onChannels(enumeration.channels, enumeration.included.size)
            }
        }
    }

    fun loadInitial(classGuid: Int, loadIndex: Int): Boolean {
        ensureCurrentConfig()
        val position = savedScrollPosition
        if (!store.isEmpty() && !loading && uiActiveClients <= 1 && position != null &&
            !FeedConfig.getInstance(currentAccount).isHidden(currentAccount, position.dialogId) &&
            store.getMessage(position.dialogId, position.messageId) == null
        ) {
            clear()
        }
        if (store.isEmpty()) {
            if (!loadMore(classGuid, loadIndex)) {
                initialLoadWaiters.add(intArrayOf(classGuid, loadIndex))
            }
            return false
        }
        val visibleMessages = store.getVisibleMessages()
        for (message in visibleMessages) {
            message.viewsReloaded = false
        }
        if (visibleMessages.isEmpty() && !store.isEndReached()) {
            if (!loadMore(classGuid, loadIndex)) {
                initialLoadWaiters.add(intArrayOf(classGuid, loadIndex))
            }
            return false
        }
        val config = FeedConfig.getInstance(currentAccount).snapshot(currentAccount)
        runOnStorage { slotGen, generation ->
            val enumeration = loader.enumerateChannels(config, generation, true)
            runOnUiIfSessionCurrent(slotGen, generation) {
                if (enumeration.failed || !loader.isEnumerationCurrent(enumeration)) {
                    postFeedResults(classGuid, loadIndex, ArrayList(), LOAD_TYPE_OLDER, failed = true)
                    return@runOnUiIfSessionCurrent
                }
                applyEnumeration(enumeration)
                postFeedResults(classGuid, loadIndex, store.getVisibleMessages(), 0)
                postFeedCount(classGuid)
            }
        }
        return true
    }

    fun loadMore(classGuid: Int, loadIndex: Int): Boolean {
        ensureCurrentConfig()
        if (loading || (store.isEndReached() && !store.getOldestCursor().isEmpty())) return false
        loading = true
        staleOlderRetries = 0
        heldGuid = classGuid
        heldLoadIndex = loadIndex
        attemptRounds = 0
        runAttempt()
        return true
    }

    fun loadNewer(classGuid: Int, loadIndex: Int): Boolean {
        ensureCurrentConfig()
        if (loadingNewer || store.getNewestCursor().isEmpty()) return false
        loadingNewer = true
        staleNewerRetries = 0
        runLoadNewer(classGuid, loadIndex)
        return true
    }

    fun hasUnloadedNewer(): Boolean = hasMoreNewer

    fun canPageNewer(): Boolean = hasMoreNewer && !loadingNewer && !store.getNewestCursor().isEmpty()

    fun markAllRead() {
        unreadTracker.markAllRead()
    }

    fun markConfigApplied() {
        configGeneration = FeedConfig.getInstance(currentAccount).generation
    }

    fun onPostSeen(dialogId: Long, messageId: Int) {
        unreadTracker.onPostSeen(dialogId, messageId)
    }

    fun refreshReadState(callback: Runnable?) {
        val config = FeedConfig.getInstance(currentAccount).snapshot(currentAccount)
        runOnStorage { slotGen, generation ->
            val enumeration = loader.enumerateChannels(config, generation, true)
            runOnUiIfSessionCurrent(slotGen, generation) {
                applyEnumeration(enumeration)
                callback?.run()
            }
        }
    }

    fun replaceMessage(oldMessage: MessageObject?, newMessage: MessageObject?) {
        store.replaceMessage(oldMessage, newMessage)
    }

    fun resolveRealDialogId(syntheticMessageId: Int): Long = store.resolveRealDialogId(syntheticMessageId)

    fun resolveRealMessageId(dialogId: Long, syntheticMessageId: Int): Int =
        store.resolveRealMessageId(dialogId, syntheticMessageId)

    fun saveScrollPosition(dialogId: Long, messageId: Int, offsetTop: Int) =
        FeedUpdatesHelper.saveScrollPosition(currentAccount, dialogId, messageId, offsetTop)

    fun clearScrollPosition() = FeedUpdatesHelper.clearScrollPosition(currentAccount)

    fun setUiActive(active: Boolean) {
        if (!active) {
            if (uiActiveClients == 0) return
            uiActiveClients--
            if (uiActiveClients == 0) {
                cancelLoads()
                trimForInactiveCache()
            }
            return
        }
        uiActiveClients++
        if (uiActiveClients > 1) return
        if (closedRefreshScheduled) {
            AndroidUtilities.cancelRunOnUIThread(closedRefreshRunnable)
            closedRefreshScheduled = false
        }
        if (loadingNewer) cancelLoads()
    }

    fun trimForInactiveCache() {
        if (isUiActive() || store.isEmpty()) return
        store.trim(getInactiveCacheCap())
    }

    fun updateViews(
        views: LongSparseArray<SparseIntArray>?,
        forwards: LongSparseArray<SparseIntArray>?,
        replies: LongSparseArray<SparseArray<TLGen_MessageReplies>>?,
        addedReplies: Boolean,
    ): ArrayList<MessageObject> =
        FeedUpdatesHelper.updateViews(views, forwards, replies, addedReplies, ::getMessage)

    private fun disposeForSlotReset() {
        unsubscribe()
        needReloadListeners.clear()
        clear()
        loader.invalidateChannelCache()
    }

    companion object {
        private const val FULL_CHUNK_ROW_COUNT = 30
        private const val MAX_BACKFILL_ROUNDS = 3
        private const val CLOSED_REFRESH_DELAY = 1000L

        private const val INACTIVE_CACHE_CAP_LOW = 300
        private const val INACTIVE_CACHE_CAP_AVERAGE = 600
        private const val INACTIVE_CACHE_CAP_HIGH = 1000

        private const val LOAD_TYPE_NEWER = 1
        private const val LOAD_TYPE_OLDER = 2

        private const val FEED_SEARCH_TYPE = 4

        private val instances = arrayOfNulls<FeedController>(UserConfig.MAX_ACCOUNT_COUNT)
        private val lockObjects = Array(UserConfig.MAX_ACCOUNT_COUNT) { Any() }

        @JvmStatic
        fun getInstance(account: Int): FeedController {
            var localInstance = instances[account]
            if (localInstance != null) return localInstance
            synchronized(lockObjects[account]) {
                localInstance = instances[account]
                if (localInstance == null) {
                    localInstance = FeedController(account)
                    instances[account] = localInstance
                }
            }
            return localInstance!!
        }

        @JvmStatic
        fun peekInstance(account: Int): FeedController? = instances[account]

        @JvmStatic
        fun resolveRealMessageId(account: Int, dialogId: Long, messageId: Int): Int =
            peekInstance(account)?.resolveRealMessageId(dialogId, messageId) ?: messageId

        @JvmStatic
        fun resetSlot(account: Int) {
            if (account < 0 || account >= instances.size) return
            val existing = synchronized(lockObjects[account]) {
                instances[account].also { instances[account] = null }
            }
            existing?.disposeForSlotReset()
            FeedChannelRegistry.resetSlot(account)
            FeedConfig.resetSlot(account)
            FeedChannelSet.invalidate(account)
            FeedHelper.resetSlot(account)
        }

        @JvmStatic
        fun isEligibleChannel(chat: TLGen_Chat?): Boolean =
            chat != null &&
                ChatObject.isChannelAndNotMegaGroup(chat) &&
                !ChatObject.isCommunity(chat) &&
                !ChatObject.isNotInChat(chat)

        private fun getInactiveCacheCap(): Int = when (SharedConfig.getDevicePerformanceClass()) {
            SharedConfig.PERFORMANCE_CLASS_LOW -> INACTIVE_CACHE_CAP_LOW
            SharedConfig.PERFORMANCE_CLASS_HIGH -> INACTIVE_CACHE_CAP_HIGH
            else -> INACTIVE_CACHE_CAP_AVERAGE
        }
    }
}
