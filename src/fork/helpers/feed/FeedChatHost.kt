package desu.inugram.helpers.feed

import android.graphics.RectF
import android.util.SparseArray
import android.util.SparseIntArray
import android.view.View
import androidx.collection.LongSparseArray
import androidx.recyclerview.widget.RecyclerView
import org.telegram.messenger.AndroidUtilities
import org.telegram.messenger.DialogObject
import org.telegram.messenger.LocaleController
import org.telegram.messenger.MediaController
import org.telegram.messenger.MessageObject
import org.telegram.messenger.MessagesController
import org.telegram.messenger.R
import org.telegram.tgnet.TLRPC
import org.telegram.ui.ActionBar.ActionBar
import org.telegram.ui.ActionBar.BaseFragment
import org.telegram.ui.Cells.ChatActionCell
import org.telegram.ui.Cells.ChatMessageCell
import org.telegram.ui.ChatActivity
import org.telegram.ui.Components.RecyclerListView
import org.telegram.utils.glass.source.GlassSourceRenderNode

class FeedChatHost(
    private val chat: ChatActivity,
    private val hasMainTabs: Boolean,
) : FeedChatIntegration.Host {

    val integration = FeedChatIntegration(chat.getCurrentAccount(), this)

    private var parentGlassCaptured: Runnable? = null

    private val loadNextNewerFeedPage = Runnable {
        if (!chat.isFinished) loadNewerFeed(true)
    }

    override fun canScrollToNewer(): Boolean =
        chat.chatListView != null && chat.chatListView.canScrollVertically(if (chat.reversed) -1 else 1)

    override fun captureScrollAnchor(): FeedChatIntegration.ScrollAnchor? {
        val list = chat.chatListView ?: return null
        if (chat.chatAdapter == null) return null
        for (i in 0 until list.childCount) {
            val child = list.getChildAt(i)
            val message = when (child) {
                is ChatMessageCell -> child.messageObject
                is ChatActionCell -> child.messageObject
                else -> null
            }
            if (FeedMessageUtils.isPostRow(message)) {
                val offset = if (chat.reversed) child.top - list.paddingTop else chat.getScrollingOffsetForView(child)
                return FeedChatIntegration.ScrollAnchor(message, offset)
            }
        }
        return null
    }

    override fun deleteRows(ids: ArrayList<Int>) {
        processFeedDeletedMessages(ids, 0L, sent = false, thanos = false)
    }

    override fun getDistanceToNewerPx(): Int {
        val list = chat.chatListView ?: return Int.MAX_VALUE
        if (!list.canScrollVertically(if (chat.reversed) -1 else 1)) return 0
        if (chat.reversed) return list.computeVerticalScrollOffset()
        return list.computeVerticalScrollRange() - list.computeVerticalScrollExtent() - list.computeVerticalScrollOffset()
    }

    override fun getFragment(): BaseFragment = chat

    override fun getFirstVisibleMessageIndex(): Int {
        val lm = chat.chatLayoutManager ?: return Int.MIN_VALUE
        val adapter = chat.chatAdapter ?: return Int.MIN_VALUE
        val first = lm.findFirstVisibleItemPosition()
        if (first == RecyclerListView.NO_POSITION) return Int.MIN_VALUE
        return first - adapter.messagesStartRow
    }

    override fun getLastVisibleMessageIndex(): Int {
        val lm = chat.chatLayoutManager ?: return Int.MIN_VALUE
        val adapter = chat.chatAdapter ?: return Int.MIN_VALUE
        val last = lm.findLastVisibleItemPosition()
        if (last == RecyclerListView.NO_POSITION) return Int.MIN_VALUE
        return last - adapter.messagesStartRow
    }

    override fun getMessages(): ArrayList<MessageObject?> = chat.messages

    override fun getNewestVisibleMessageIndex(): Int {
        val lm = chat.chatLayoutManager ?: return Int.MIN_VALUE
        val adapter = chat.chatAdapter ?: return Int.MIN_VALUE
        val first = lm.findFirstVisibleItemPosition()
        val last = lm.findLastVisibleItemPosition()
        if (first == RecyclerListView.NO_POSITION || last == RecyclerListView.NO_POSITION) return Int.MIN_VALUE
        return minOf(first, last) - adapter.messagesStartRow
    }

    override fun invalidateVisiblePart() {
        chat.invalidateMessagesVisiblePart()
    }

    override fun isFirstLoadComplete(): Boolean = chat.firstMessagesLoaded

    override fun isListReady(): Boolean = chat.isFeedSearch() && chat.chatAdapter != null

    override fun isListScrollIdle(): Boolean =
        chat.chatListView != null && chat.chatListView.scrollState == RecyclerView.SCROLL_STATE_IDLE

    override fun isScrollAnimationRunning(): Boolean =
        chat.chatListView != null && chat.chatListView.isFastScrollAnimationRunning

    override fun materializeRow(message: MessageObject) {
        if (chat.messagesDict[0].indexOfKey(message.id) >= 0) return
        if (message.stableId == 0) {
            message.stableId = ChatActivity.lastStableId++
        }
        chat.messagesDict[0].put(message.id, message)
        var dayArray = chat.messagesByDays[message.dateKey]
        if (dayArray == null) {
            dayArray = ArrayList()
            chat.messagesByDays[message.dateKey] = dayArray
            chat.messagesByDaysSorted.put(message.dateKeyInt, dayArray)
        }
        dayArray.add(message)
        if (message.hasValidGroupId()) {
            var grouped = chat.groupedMessagesMap.get(message.groupId)
            if (grouped == null) {
                grouped = MessageObject.GroupedMessages()
                grouped.reversed = chat.reversed
                grouped.groupId = message.groupId
                chat.groupedMessagesMap.put(grouped.groupId, grouped)
            }
            if (!grouped.messages.contains(message)) {
                grouped.messages.add(0, message)
                grouped.calculate()
            }
        }
        chat.getMessagesController().getTranslateController().checkTranslation(message, false)
    }

    override fun nextStableId(): Int = ChatActivity.lastStableId++

    override fun notifyAllMessagesChanged() {
        chat.chatAdapter?.notifyDataSetChanged()
    }

    override fun notifyMessageInserted(index: Int) {
        chat.chatAdapter?.let { it.notifyItemInserted(it.messagesStartRow + index) }
    }

    override fun notifyMessageRemoved(index: Int) {
        chat.chatAdapter?.let { it.notifyItemRemoved(it.messagesStartRow + index) }
    }

    override fun onFeedListChanged() {
        chat.chatAdapter?.updateRowsSafe()
        chat.messagesSearchAdapter?.notifyDataSetChanged()
        chat.updateSearchListEmptyView()
    }

    override fun reloadFeed() {
        if (!chat.isFeedSearch()) return
        integration.resetUiState()
        if (chat.messagesSearchAdapter == null) {
            FeedController.getInstance(chat.getCurrentAccount()).clear()
            chat.firstMessagesLoaded = false
            return
        }
        chat.showMessagesSearchListView(false)
        chat.clearChatData(true)
        chat.startMessageAppearTransitionMs = 0
        chat.firstMessagesLoaded = false
        FeedController.getInstance(chat.getCurrentAccount()).clear()
        chat.messagesSearchAdapter.notifyDataSetChanged()
        chat.messagesSearchListView.requestLayout()
        chat.messagesSearchListView.layoutManager?.scrollToPosition(0)
        chat.updateSearchListEmptyView()
        chat.hashtagSearchEmptyView?.showProgress(true)
        chat.firstLoadMessages()
    }

    override fun requestOlderFeedPage() {
        val controller = FeedController.getInstance(chat.getCurrentAccount())
        if (chat.loading || controller.store.isEndReached()) return
        val loadIndex = chat.lastLoadIndex
        chat.loading = true
        chat.waitingForLoad.add(loadIndex)
        if (controller.loadMore(chat.getClassGuid(), loadIndex)) {
            chat.lastLoadIndex++
        } else {
            chat.waitingForLoad.remove(Integer.valueOf(loadIndex))
            chat.loading = false
        }
    }

    override fun requestNewerFeedPage() {
        loadNewerFeed(true)
    }

    override fun restoreScrollAnchor(anchor: FeedChatIntegration.ScrollAnchor?) {
        if (anchor == null) return
        val lm = chat.chatLayoutManager ?: return
        val adapter = chat.chatAdapter ?: return
        val index = chat.messages.indexOf(anchor.row)
        if (index < 0) return
        lm.scrollToPositionWithOffset(adapter.messagesStartRow + index, anchor.offsetTop)
    }

    override fun scrollToMessage(index: Int, offset: Int) {
        val lm = chat.chatLayoutManager ?: return
        val adapter = chat.chatAdapter ?: return
        lm.scrollToPositionWithOffset(adapter.messagesStartRow + index, offset, false)
    }

    override fun scrollToMessageAnimated(index: Int, offset: Int) {
        chat.inu_scrollToMessageAnimated(index, offset)
    }

    override fun setPagedownButtonVisible(visible: Boolean) {
        if (visible != chat.canShowPagedownButton) {
            chat.canShowPagedownButton = visible
            chat.updatePagedownButtonVisibility(true)
        }
    }

    override fun setPagedownCount(count: Int) {
        chat.sideControlsButtonsLayout?.inu_setPageDownCount(count, true)
    }

    override fun showEmptyFeedProgress() {
        chat.hashtagSearchEmptyView?.showProgress(true)
    }

    override fun showEmptyFeedState() {
        chat.showMessagesSearchListView(true)
    }

    override fun stableIdForDateHeader(dateKey: Int): Int = chat.getStableIdForDateObject(dateKey)

    fun destroy() {
        AndroidUtilities.cancelRunOnUIThread(loadNextNewerFeedPage)
        parentGlassCaptured = null
        integration.destroy()
    }

    fun attachGlassRoot() {
        if (chat.parentChatActivity == null && chat.contentView != null) {
            chat.getGlassEngine().setRoot(chat.contentView)
        }
    }

    fun detachGlassRoot() {
        if (chat.parentChatActivity == null) {
            chat.getGlassEngine().setRoot(null)
        }
        parentGlassCaptured = null
    }

    fun setParentGlass(position: RectF?, onCaptured: Runnable?) {
        chat.getGlassEngine().setExternalCapturePosition(position)
        parentGlassCaptured = onCaptured
    }

    fun onBlurCaptured() {
        parentGlassCaptured?.run()
    }

    fun getGlassSource(): GlassSourceRenderNode? =
        chat.glassBackgroundSourceRenderNode ?: chat.glassBackgroundSourceFrostedRenderNode

    fun getFrostedGlassSource(): GlassSourceRenderNode? =
        chat.glassBackgroundSourceFrostedRenderNode

    fun onScrolled(dy: Int) {
        integration.onScrolled(dy)
    }

    fun onVisiblePartInvalidated() {
        integration.onVisiblePartInvalidated()
    }

    fun onHostResumed() {
        integration.onHostResumed()
    }

    fun onScrollAnimationFinished() {
        integration.onScrollAnimationFinished()
    }

    fun onPageDownClicked(inCaseLoading: Runnable?) {
        if (integration.jumpToUnloadedNewest()) return
        if (integration.scrollToUnreadDividerIfAbove()) return
        integration.settleUnreadDivider()
        chat.scrollToLastMessage(true, false, inCaseLoading)
        integration.onScrollAnimationFinished()
    }

    fun onRowVisible(
        message: MessageObject?,
        top: Int,
        bottom: Int,
        clipTop: Float,
        clipBottom: Float,
        measuredHeight: Int,
    ) {
        if (!FeedMessageUtils.isPostRow(message)) return
        integration.onPostCellVisible(
            message,
            top >= clipTop && bottom <= clipBottom,
            measuredHeight > clipBottom - clipTop,
        )
    }

    fun handleLoadFailure(queryLoadIndex: Int, args: Array<Any?>): Boolean {
        if (args.size <= 16 || args[16] != true) return false
        if (!chat.waitingForLoad.remove(Integer.valueOf(queryLoadIndex))) return true
        val newer = (args[8] as? Int) == MessagesController.LOAD_FORWARD
        if (newer) chat.loadingForward = false else chat.loading = false
        integration.onLoadFailed(queryLoadIndex, newer)
        return true
    }

    fun beforeMessagesLoaded(waitingIndex: Int, queryLoadIndex: Int): Boolean {
        if (waitingIndex < 0 || !integration.consumePreserveScrollLoad(queryLoadIndex)) return false
        integration.beforePreservedNewerMessagesInserted()
        return true
    }

    fun onMessagesLoaded(rows: ArrayList<MessageObject?>?, chatMode: Int, classGuid: Int) {
        reconcileFeedList()
        integration.onMessagesLoaded()
        integration.loadReplyMessages(rows, chatMode, classGuid)
    }

    fun afterPreservedNewerMessagesInserted() {
        integration.afterPreservedNewerMessagesInserted()
    }

    fun onHistoryCleared(dialogId: Long, clearedMaxId: Int) {
        if (!DialogObject.isChatDialog(dialogId)) return
        val localRowIds = FeedController.getInstance(chat.getCurrentAccount()).deleteHistory(dialogId, clearedMaxId)
        FeedChatIntegration.mergeDeletedIds(localRowIds, integration.collectLocalRowIds(dialogId, null, clearedMaxId))
        processFeedDeletedMessages(localRowIds, 0L, sent = false, thanos = false)
    }

    fun onMessagesDeleted(channelId: Long, deletedIds: ArrayList<Int>?, args: Array<Any?>) {
        if (channelId == 0L || deletedIds == null) return
        val feedDialogId = if (channelId > 0L) -channelId else channelId
        val localRowIds = FeedController.getInstance(chat.getCurrentAccount()).deleteMessages(feedDialogId, deletedIds)
        FeedChatIntegration.mergeDeletedIds(localRowIds, integration.collectLocalRowIds(feedDialogId, deletedIds, 0))
        if (localRowIds.isEmpty()) return
        val sent = args.size > 3 && args[3] == true
        val sentMessages = if (args.size > 6) args[6] as? ArrayList<*> else null
        val movedToScheduled = (args.size > 4 && args[4] == true) || !sentMessages.isNullOrEmpty()
        processFeedDeletedMessages(localRowIds, 0L, sent, !movedToScheduled)
    }

    fun onEditedMessages(dialogId: Long, incoming: ArrayList<MessageObject>?) {
        val remapped = remapEditedMessages(dialogId, incoming)
        if (remapped.isNotEmpty()) {
            chat.doOnIdle { chat.replaceMessageObjects(remapped, 0, false) }
        }
    }

    fun onViewsUpdated(
        channelViews: LongSparseArray<SparseIntArray>?,
        channelForwards: LongSparseArray<SparseIntArray>?,
        channelReplies: LongSparseArray<SparseArray<TLRPC.MessageReplies>>?,
        addingReplies: Boolean,
    ) {
        val updated = FeedController.getInstance(chat.getCurrentAccount())
            .updateViews(channelViews, channelForwards, channelReplies, addingReplies)
        updateFeedRows(updated, false)
    }

    fun hasMessagesForDialog(dialogId: Long): Boolean =
        FeedController.getInstance(chat.getCurrentAccount()).hasMessagesForDialog(dialogId)

    fun getMessage(dialogId: Long, messageId: Int): MessageObject? =
        FeedController.getInstance(chat.getCurrentAccount()).getMessage(dialogId, messageId)

    fun hideBottomViews() {
        chat.bottomViewsVisibilityController.setViewVisible(ChatActivity.MESSAGE_SEARCH_CONTAINER, false, false)
        chat.bottomViewsVisibilityController.setViewVisible(ChatActivity.MESSAGE_INPUT_CONTAINER, false, false)
        chat.bottomViewsVisibilityController.setViewVisible(ChatActivity.BOTTOM_OVERLAY_TEXT_CONTAINER, false, false)
        chat.bottomViewsVisibilityController.setViewVisible(ChatActivity.BOTTOM_OVERLAY_CHAT_CONTAINER, false, false)
        chat.bottomViewsVisibilityController.setViewVisible(ChatActivity.MESSAGE_ACTION_CONTAINER, false, false)
        chat.bottomChannelButtonsLayout.visibility = View.GONE
        chat.chatActivityEnterView.setFieldFocused(false)
        chat.chatActivityEnterView.visibility = View.GONE
        chat.invalidateChatListViewTopPadding()
    }

    fun updateSearchListEmptyView() {
        val feedController = FeedController.getInstance(chat.getCurrentAccount())
        chat.hashtagSearchEmptyView.title.text = LocaleController.getString(
            if (!feedController.hasChannels() || feedController.hasIncludedChannels()) R.string.InuFeedEmpty
            else R.string.InuFeedAllExcluded
        )
        chat.hashtagSearchEmptyView.subtitle.visibility = View.GONE
        chat.messagesSearchListView.setEmptyView(chat.hashtagSearchEmptyView)
    }

    fun linkedChatId(message: MessageObject?): Long =
        feedPostReplies(message, chat.getValidGroupedMessage(message))?.channel_id ?: 0L

    fun bindDiscussion(cell: ChatMessageCell, message: MessageObject?, group: MessageObject.GroupedMessages?) {
        val replies = feedPostReplies(message, group)
        cell.hasDiscussion = replies != null && replies.channel_id != 0L
        cell.linkedChatId = replies?.channel_id ?: 0L
    }

    fun openComments(message: MessageObject, group: MessageObject.GroupedMessages?) {
        val replies = feedPostReplies(message, group)
        val maxReadId = replies?.read_max_id ?: -1
        val linkedChatId = replies?.channel_id ?: 0L
        val original = FeedMessageUtils.getForwardingMessageObject(chat.getCurrentAccount(), true, message)
        chat.openDiscussionMessageChat(-message.dialogId, original, message.realId, linkedChatId, maxReadId, 0, message)
    }

    fun loadMoreSearchResults() {
        val controller = FeedController.getInstance(chat.getCurrentAccount())
        if (chat.messages.isNotEmpty()) {
            val loadIndex = chat.lastLoadIndex
            if (controller.loadMore(chat.getClassGuid(), loadIndex)) {
                chat.lastLoadIndex++
            } else {
                chat.waitingForLoad.remove(Integer.valueOf(loadIndex))
                chat.loading = false
            }
            return
        }
        if (controller.loadInitial(chat.getClassGuid(), chat.lastLoadIndex++)) {
            AndroidUtilities.cancelRunOnUIThread(loadNextNewerFeedPage)
            AndroidUtilities.runOnUIThread(loadNextNewerFeedPage)
        }
    }

    fun loadNewerFeed(preserveScroll: Boolean) {
        if (!chat.isFeedSearch()) return
        val controller = FeedController.getInstance(chat.getCurrentAccount())
        if (controller.messages.isEmpty()) {
            if (chat.waitingForLoad.isEmpty()) reloadFeed()
            return
        }
        val loadIndex = chat.lastLoadIndex
        chat.waitingForLoad.add(loadIndex)
        if (!controller.loadNewer(chat.getClassGuid(), loadIndex)) {
            chat.waitingForLoad.remove(Integer.valueOf(loadIndex))
            return
        }
        if (preserveScroll) {
            integration.onPreserveScrollLoadStarted(loadIndex)
        }
        chat.lastLoadIndex++
    }

    fun applyConfigChange() {
        if (!chat.isFeedSearch()) return
        FeedController.getInstance(chat.getCurrentAccount()).applyConfigChange { reload ->
            if (chat.isFinished || !chat.isFeedSearch()) return@applyConfigChange
            if (reload) {
                reloadFeed()
            } else {
                reconcileFeedList()
                loadNextNewerFeedPage.run()
            }
            integration.notifyChannelsChanged()
        }
    }

    fun hideChannelWithUndo(dialogId: Long, title: CharSequence?) {
        integration.hideChannelWithUndo(dialogId, title)
    }

    fun markAllRead() {
        if (chat.isFeedSearch()) integration.markAllRead()
    }

    fun onFeedChannelsChanged(truncated: Boolean) {
        if (!chat.isFeedSearch()) return
        if (truncated) reloadFeed() else reconcileFeedList()
    }

    fun reconcileFeedList() {
        if (!chat.isFeedSearch() || chat.chatAdapter == null) return
        integration.reconcileWithStore()
    }

    fun refreshUnreadDivider() {
        if (!chat.isFeedSearch()) return
        FeedController.getInstance(chat.getCurrentAccount()).refreshReadState {
            if (!chat.isFinished && chat.isFeedSearch()) {
                integration.onReadStateRefreshed()
            }
        }
    }

    fun saveScrollPosition() {
        if (!chat.isFeedSearch()) return
        integration.saveScrollPosition()
    }

    fun setChannelsChangedCallback(callback: Runnable?) {
        integration.setChannelsChangedCallback(callback)
    }

    fun setViewportActive(active: Boolean) {
        integration.setViewportActive(active)
    }

    fun reattachCurrentVideoTexture() {
        if (!chat.isFeedSearch() || chat.fragmentView == null || chat.fragmentView.parent == null || chat.chatListView == null) {
            return
        }
        val playing = MediaController.getInstance().playingMessageObject ?: return
        if ((!playing.isRoundVideo && !playing.isVideo) || playing.eventId != 0L) return
        if (FeedController.getInstance(chat.getCurrentAccount()).getMessage(playing.dialogId, playing.realId) == null) return
        val textureView = chat.createTextureView(false) ?: return
        MediaController.getInstance().setTextureView(textureView, chat.aspectRatioFrameLayout, chat.videoPlayerContainer, true)
        chat.updateTextureViewPosition(true, false)
    }

    fun getBulletinBottomOffset(): Int = chat.bulletinDelegate?.getBottomOffset(0) ?: 0

    fun getBulletinTopOffset(): Int =
        chat.bulletinDelegate?.getTopOffset(0) ?: (AndroidUtilities.statusBarHeight + ActionBar.getCurrentActionBarHeight())

    fun updateTabBackButton() {
        if (!hasMainTabs || !chat.isFeedSearch()) return
        val bar = chat.getActionBar() ?: return
        val back = bar.backButtonImageView ?: return
        back.visibility = if (bar.isActionModeShowed) View.VISIBLE else View.GONE
    }

    fun processFeedDeletedMessages(ids: ArrayList<Int>, channelId: Long, sent: Boolean, thanos: Boolean) {
        if (ids.isEmpty()) return
        chat.processDeletedMessages(ids, channelId, sent, thanos)
        cleanupInvisibleDeletedMessages(ids)
        integration.onMessagesDeleted()
        chat.messagesSearchAdapter?.notifyDataSetChanged()
    }

    private fun cleanupInvisibleDeletedMessages(ids: ArrayList<Int>) {
        for (id in ids) {
            val message = chat.messagesDict[0].get(id)
            if (message == null || chat.messages.indexOf(message) >= 0) continue
            chat.messagesDict[0].remove(id)
            chat.repliesMessagesDict.remove(id)
            chat.updateReplyMessageOwners(id, null)
            val dayArray = chat.messagesByDays[message.dateKey]
            if (dayArray != null) {
                dayArray.remove(message)
                if (dayArray.isEmpty()) {
                    chat.messagesByDays.remove(message.dateKey)
                    chat.messagesByDaysSorted.remove(message.dateKeyInt)
                }
            }
            if (message.hasValidGroupId()) {
                val grouped = chat.groupedMessagesMap.get(message.groupId)
                if (grouped != null) {
                    grouped.messages.remove(message)
                    if (grouped.messages.isEmpty()) {
                        chat.groupedMessagesMap.remove(grouped.groupId)
                    } else {
                        grouped.calculate()
                    }
                }
            }
        }
    }

    fun updateFeedRow(message: MessageObject?, updateReactions: Boolean) {
        if (message == null) return
        message.forceUpdate = true
        if (updateReactions) message.reactionsChanged = true
        chat.chatAdapter?.updateRowWithMessageObject(message, false, false)
    }

    fun updateFeedRows(rows: ArrayList<MessageObject>?, updateReactions: Boolean) {
        if (rows == null || rows.isEmpty()) return
        for (row in rows) updateFeedRow(row, updateReactions)
        chat.messagesSearchAdapter?.notifyDataSetChanged()
    }

    fun updateChangedMessageObject(message: MessageObject?, updateReactions: Boolean) {
        if (message == null) return
        updateFeedRow(message, updateReactions)
        chat.messagesSearchAdapter?.notifyDataSetChanged()
    }

    fun remapEditedMessages(dialogId: Long, incoming: ArrayList<MessageObject>?): ArrayList<MessageObject> {
        val result = ArrayList<MessageObject>()
        if (incoming == null || incoming.isEmpty()) return result
        val controller = FeedController.getInstance(chat.getCurrentAccount())
        if (!controller.hasMessagesForDialog(dialogId)) return result
        for (item in incoming) {
            val owner = item?.messageOwner ?: continue
            val old = controller.getMessage(dialogId, item.id) ?: continue
            val copyOwner = FeedMessageUtils.copyMessage(owner)
            copyOwner.realId = old.realId
            copyOwner.id = old.id
            copyOwner.dialog_id = old.dialogId
            val replacement = MessageObject(
                chat.getCurrentAccount(), copyOwner, old.replyMessageObject,
                null, null, null, null, true, true, 0L, false, false, false,
                FeedMessageUtils.SEARCH_TYPE_FEED
            )
            replacement.localGroupId = old.localGroupId
            replacement.isPrimaryGroupMessage = old.isPrimaryGroupMessage
            replacement.copyStableParams(old)
            FeedMessageUtils.copyTranslationState(old, replacement)
            controller.replaceMessage(old, replacement)
            result.add(replacement)
        }
        return result
    }

    companion object {
        @JvmStatic
        fun feedPostReplies(message: MessageObject?, group: MessageObject.GroupedMessages?): TLRPC.MessageReplies? {
            if (message?.messageOwner?.replies != null) return message.messageOwner.replies
            if (group != null) {
                for (m in group.messages) {
                    val replies = m.messageOwner?.replies
                    if (replies != null) return replies
                }
            }
            return null
        }
    }
}
