package desu.inugram.helpers.security

import android.os.SystemClock
import desu.inugram.InuConfig
import desu.inugram.InuHooks
import org.telegram.messenger.AndroidUtilities
import org.telegram.messenger.DialogObject
import org.telegram.messenger.MessagesController
import org.telegram.messenger.Utilities
import org.telegram.tgnet.RequestDelegate
import org.telegram.tgnet.RequestDelegateTimestamp
import org.telegram.tgnet.TLObject
import org.telegram.tgnet.TLRPC
import org.telegram.tgnet.tl.TL_account
import org.telegram.tgnet.tl.TL_ephemeral
import org.telegram.tgnet.tl.TL_feed
import org.telegram.tgnet.tl.TL_phone
import org.telegram.tgnet.tl.TL_stories
import org.telegram.tgnet.tl.TL_update
import java.util.Collections
import java.util.IdentityHashMap
import java.util.WeakHashMap
import java.util.concurrent.atomic.AtomicInteger

internal object GhostInterceptor {

    private enum class RequestKind {
        TYPING,
        FEED_METRICS,
        FEED_EVENTS,
        READ_RECEIPT,
        READ_CONTENTS,
        STORY_READ,
        POST_VIEW,
        RECEIVED_CALL,
        UPDATE_STATUS,
        MESSAGE_SEND,
        ACTIVITY,
    }

    // entiny: O(1) class dispatch so high-volume requests like upload/download chunks exit without instanceof chains or locks
    private val REQUEST_KINDS: HashMap<Class<*>, RequestKind> = HashMap<Class<*>, RequestKind>(96).apply {
        put(TLRPC.TL_messages_setTyping::class.java, RequestKind.TYPING)
        put(TLRPC.TL_messages_setEncryptedTyping::class.java, RequestKind.TYPING)

        put(TLRPC.TL_messages_reportReadMetrics::class.java, RequestKind.FEED_METRICS)
        put(TLRPC.TL_messages_reportFeedEvents::class.java, RequestKind.FEED_EVENTS)

        put(TL_feed.TL_feed_readFeed::class.java, RequestKind.READ_RECEIPT)
        put(TLRPC.TL_channels_readHistory::class.java, RequestKind.READ_RECEIPT)
        put(TLRPC.TL_messages_readHistory::class.java, RequestKind.READ_RECEIPT)
        put(TLRPC.TL_messages_readEncryptedHistory::class.java, RequestKind.READ_RECEIPT)
        put(TLRPC.TL_messages_readDiscussion::class.java, RequestKind.READ_RECEIPT)
        put(TLRPC.TL_messages_readMentions::class.java, RequestKind.READ_RECEIPT)
        put(TLRPC.TL_messages_readSavedHistory::class.java, RequestKind.READ_RECEIPT)
        put(TLRPC.TL_messages_readReactions::class.java, RequestKind.READ_RECEIPT)
        put(TLRPC.TL_messages_readPollVotes::class.java, RequestKind.READ_RECEIPT)
        put(TLRPC.TL_messages_markDialogUnread::class.java, RequestKind.READ_RECEIPT)

        put(TLRPC.TL_messages_readMessageContents::class.java, RequestKind.READ_CONTENTS)
        put(TLRPC.TL_channels_readMessageContents::class.java, RequestKind.READ_CONTENTS)

        put(TL_stories.TL_stories_readStories::class.java, RequestKind.STORY_READ)
        put(TL_stories.TL_stories_incrementStoryViews::class.java, RequestKind.STORY_READ)

        put(TLRPC.TL_messages_getMessagesViews::class.java, RequestKind.POST_VIEW)

        put(TL_phone.receivedCall::class.java, RequestKind.RECEIVED_CALL)
        put(TL_account.updateStatus::class.java, RequestKind.UPDATE_STATUS)

        put(TLRPC.TL_messages_sendMessage::class.java, RequestKind.MESSAGE_SEND)
        put(TLRPC.TL_messages_sendMedia::class.java, RequestKind.MESSAGE_SEND)
        put(TLRPC.TL_messages_sendMultiMedia::class.java, RequestKind.MESSAGE_SEND)
        put(TLRPC.TL_messages_sendMultiMedia_layer199::class.java, RequestKind.MESSAGE_SEND)
        put(TLRPC.TL_messages_forwardMessages::class.java, RequestKind.MESSAGE_SEND)
        put(TLRPC.TL_messages_sendInlineBotResult::class.java, RequestKind.MESSAGE_SEND)
        put(TLRPC.TL_messages_sendInlineBotResult_layer199::class.java, RequestKind.MESSAGE_SEND)
        put(TLRPC.TL_messages_sendQuickReplyMessages::class.java, RequestKind.MESSAGE_SEND)
        put(TLRPC.TL_messages_sendScheduledMessages::class.java, RequestKind.MESSAGE_SEND)
        put(TL_ephemeral.TL_sendMessage::class.java, RequestKind.MESSAGE_SEND)
        put(TLRPC.TL_messages_sendEncrypted::class.java, RequestKind.MESSAGE_SEND)
        put(TLRPC.TL_messages_sendEncryptedFile::class.java, RequestKind.MESSAGE_SEND)

        put(TLRPC.TL_messages_sendReaction::class.java, RequestKind.ACTIVITY)
        put(TLRPC.TL_messages_sendPaidReaction::class.java, RequestKind.ACTIVITY)
        put(TLRPC.TL_messages_sendVote::class.java, RequestKind.ACTIVITY)
        put(TLRPC.TL_messages_addPollAnswer::class.java, RequestKind.ACTIVITY)
        put(TLRPC.TL_messages_deletePollAnswer::class.java, RequestKind.ACTIVITY)
        put(TLRPC.TL_messages_toggleTodoCompleted::class.java, RequestKind.ACTIVITY)
        put(TLRPC.TL_messages_sendScreenshotNotification::class.java, RequestKind.ACTIVITY)
        put(TLRPC.TL_messages_sendEncryptedService::class.java, RequestKind.ACTIVITY)
        put(TLRPC.TL_messages_editMessage::class.java, RequestKind.ACTIVITY)
        put(TLRPC.TL_messages_editMessage_layer226::class.java, RequestKind.ACTIVITY)
        put(TL_ephemeral.TL_editMessage::class.java, RequestKind.ACTIVITY)
        put(TLRPC.TL_messages_startBot::class.java, RequestKind.ACTIVITY)
        put(TLRPC.TL_messages_sendBotRequestedPeer::class.java, RequestKind.ACTIVITY)
        put(TLRPC.TL_messages_sendWebViewData::class.java, RequestKind.ACTIVITY)
        put(TLRPC.TL_messages_getBotCallbackAnswer::class.java, RequestKind.ACTIVITY)
        put(TLRPC.TL_messages_updatePinnedMessage::class.java, RequestKind.ACTIVITY)
        put(TLRPC.TL_messages_createChat::class.java, RequestKind.ACTIVITY)
        put(TLRPC.TL_channels_createChannel::class.java, RequestKind.ACTIVITY)
        put(TLRPC.TL_messages_deleteMessages::class.java, RequestKind.ACTIVITY)
        put(TLRPC.TL_channels_deleteMessages::class.java, RequestKind.ACTIVITY)
        put(TLRPC.TL_messages_deleteHistory::class.java, RequestKind.ACTIVITY)
        put(TLRPC.TL_channels_deleteHistory::class.java, RequestKind.ACTIVITY)
        put(TL_feed.TL_feed_likePost::class.java, RequestKind.ACTIVITY)
        put(TL_feed.TL_feed_dislikePost::class.java, RequestKind.ACTIVITY)
        put(TL_phone.requestCall::class.java, RequestKind.ACTIVITY)
        put(TL_phone.acceptCall::class.java, RequestKind.ACTIVITY)
        put(TL_phone.confirmCall::class.java, RequestKind.ACTIVITY)
        put(TL_phone.discardCall::class.java, RequestKind.ACTIVITY)
        put(TL_phone.createGroupCall::class.java, RequestKind.ACTIVITY)
        put(TL_phone.createConferenceCall::class.java, RequestKind.ACTIVITY)
        put(TL_phone.joinGroupCall::class.java, RequestKind.ACTIVITY)
        put(TL_phone.joinGroupCallPresentation::class.java, RequestKind.ACTIVITY)
        put(TL_phone.leaveGroupCall::class.java, RequestKind.ACTIVITY)
        put(TL_phone.discardGroupCall::class.java, RequestKind.ACTIVITY)
        put(TL_phone.declineConferenceCallInvite::class.java, RequestKind.ACTIVITY)
        put(TL_phone.sendGroupCallMessage::class.java, RequestKind.ACTIVITY)
        put(TL_phone.sendGroupCallEncryptedMessage::class.java, RequestKind.ACTIVITY)
        put(TL_phone.editGroupCallParticipant::class.java, RequestKind.ACTIVITY)
        put(TL_phone.inviteToGroupCall::class.java, RequestKind.ACTIVITY)
        put(TL_phone.inviteConferenceCallParticipant::class.java, RequestKind.ACTIVITY)
        put(TL_stories.TL_stories_sendStory::class.java, RequestKind.ACTIVITY)
        put(TL_stories.TL_stories_editStory::class.java, RequestKind.ACTIVITY)
        put(TL_stories.TL_stories_deleteStories::class.java, RequestKind.ACTIVITY)
        put(TL_stories.TL_stories_sendReaction::class.java, RequestKind.ACTIVITY)
    }

    private class PendingRead(val dialogId: Long, @Volatile var maxId: Int = 0)
    private class TrackedRequest(val generation: Long, val isMessageSend: Boolean, val pendingRead: PendingRead?)

    private val trackedRequests = Collections.synchronizedMap(WeakHashMap<TLObject, TrackedRequest>())
    private val allowedRequests: MutableSet<TLObject> = Collections.newSetFromMap(IdentityHashMap())
    private val allowedCount = AtomicInteger(0)
    private val readContentDialogs = Collections.synchronizedMap(WeakHashMap<TLObject, Long>())
    private val allowedReadContents = HashMap<Triple<Int, Long, Int>, Long>()

    private val suppressedError = TLRPC.TL_error().apply {
        code = 0
        text = "GHOST_SUPPRESSED"
    }

    fun resetSlot(account: Int) {
        synchronized(allowedReadContents) {
            allowedReadContents.keys.removeAll { it.first == account }
        }
    }

    fun allowRequest(request: TLObject) {
        synchronized(allowedRequests) {
            if (allowedRequests.add(request)) allowedCount.incrementAndGet()
        }
    }

    fun unallowRequest(request: TLObject) {
        synchronized(allowedRequests) {
            if (allowedRequests.remove(request)) allowedCount.decrementAndGet()
        }
    }

    private fun takeAllowed(request: TLObject): Boolean {
        if (allowedCount.get() == 0) return false
        synchronized(allowedRequests) {
            if (!allowedRequests.remove(request)) return false
            allowedCount.decrementAndGet()
            return true
        }
    }

    // entiny: one-time photo/video view reports are read receipts, not "played" voice markers
    fun allowReadContents(account: Int, dialogId: Long, mid: Int) {
        if (mid == 0 || dialogId == 0L) return
        synchronized(allowedReadContents) {
            val now = SystemClock.elapsedRealtime()
            if (allowedReadContents.size > 32) allowedReadContents.entries.removeAll { now - it.value >= 60_000L }
            allowedReadContents[Triple(account, dialogId, mid)] = now
        }
    }

    // entiny: a private or basic group content read carries no peer, so the sender names the chat
    fun tagReadContents(request: TLObject, dialogId: Long) {
        if (!GhostHelper.hasAnyRule()) return
        readContentDialogs[request] = dialogId
    }

    private fun filterContentReads(account: Int, dialogId: Long, ids: MutableList<Int>): Boolean {
        val media = synchronized(allowedReadContents) {
            val now = SystemClock.elapsedRealtime()
            ids.filterTo(HashSet()) { id ->
                allowedReadContents.remove(Triple(account, dialogId, id))?.let { now - it in 0L until 60_000L } == true
            }
        }
        val hideViews = media.isNotEmpty() && GhostHelper.shouldSuppress(dialogId, SuppressKind.READ, account)
        val hideVoice = GhostHelper.shouldSuppress(dialogId, SuppressKind.VOICE_READ, account)
        ids.removeAll { if (it in media) hideViews else hideVoice }
        return ids.isEmpty()
    }

    private fun applySilent(account: Int, request: TLObject, dialogId: Long) {
        if (InuConfig.GHOST_SILENT_SEND.value == InuConfig.GhostSilentModeItem.OFF) return
        // entiny: the retired "always" value counts as ghost-only; holding send already offers a one-off silent send
        if (!(if (dialogId != 0L) GhostHelper.isGhostActiveForDialog(account, dialogId) else GhostHelper.isGhostActive())) return
        when (request) {
            is TLRPC.TL_messages_sendMessage -> request.silent = true
            is TLRPC.TL_messages_sendMedia -> request.silent = true
            is TLRPC.TL_messages_sendMultiMedia -> request.silent = true
            is TLRPC.TL_messages_sendInlineBotResult -> request.silent = true
            is TLRPC.TL_messages_forwardMessages -> request.silent = true
            is TLRPC.TL_messages_sendEncrypted -> request.silent = true
            is TLRPC.TL_messages_sendEncryptedFile -> request.silent = true
        }
    }

    private fun isScheduled(request: TLObject): Boolean = when (request) {
        is TLRPC.TL_messages_sendMessage -> request.schedule_date != 0
        is TLRPC.TL_messages_sendMedia -> request.schedule_date != 0
        is TLRPC.TL_messages_sendMultiMedia -> request.schedule_date != 0
        is TLRPC.TL_messages_forwardMessages -> request.schedule_date != 0
        is TLRPC.TL_messages_sendInlineBotResult -> request.schedule_date != 0
        is TLRPC.TL_messages_editMessage -> request.schedule_date != 0
        else -> false
    }

    private fun completeEmpty(onComplete: RequestDelegate?, onCompleteTimestamp: RequestDelegateTimestamp?) {
        if (onComplete != null) onComplete.run(null, null)
        else onCompleteTimestamp?.run(null, null, 0L)
    }

    private fun completeAccepted(onComplete: RequestDelegate?, onCompleteTimestamp: RequestDelegateTimestamp?) {
        if (onComplete == null && onCompleteTimestamp == null) return
        Utilities.stageQueue.postRunnable {
            val accepted = TLRPC.TL_boolTrue()
            if (onComplete != null) onComplete.run(accepted, null)
            else onCompleteTimestamp?.run(accepted, null, 0L)
        }
    }

    // entiny: error completion drops MessagesStorage pending tasks and in-flight reaction read trackers without triggering affectedMessages casts
    private fun completeSuppressed(onComplete: RequestDelegate?, onCompleteTimestamp: RequestDelegateTimestamp?) {
        if (onComplete == null && onCompleteTimestamp == null) return
        Utilities.stageQueue.postRunnable {
            if (onComplete != null) onComplete.run(null, suppressedError)
            else onCompleteTimestamp?.run(null, suppressedError, 0L)
        }
    }

    private fun trackResponse(request: TLObject, account: Int, isMessageSend: Boolean, pendingRead: PendingRead?) {
        trackedRequests[request] = TrackedRequest(InuHooks.slotGeneration(account), isMessageSend, pendingRead)
    }

    fun processSendRequest(
        request: TLObject,
        account: Int,
        onComplete: RequestDelegate?,
        onCompleteTimestamp: RequestDelegateTimestamp?,
    ): Boolean {
        val anyRule = GhostHelper.hasAnyRule()
        val backgroundOffline = InuConfig.OFFLINE_AFTER_BACKGROUND_SEND.value
        if (!anyRule && !backgroundOffline && allowedCount.get() == 0) return false
        val kind = REQUEST_KINDS[request.javaClass] ?: return false

        if (kind == RequestKind.READ_RECEIPT && takeAllowed(request)) {
            if (GhostPresence.hidesPresence()) trackResponse(request, account, isMessageSend = false, pendingRead = null)
            return false
        }

        if (!anyRule) {
            if (kind == RequestKind.MESSAGE_SEND && backgroundOffline && !isScheduled(request)) {
                trackResponse(request, account, isMessageSend = true, pendingRead = null)
            }
            return false
        }

        return when (kind) {
            RequestKind.TYPING -> {
                val dialogId = extractDialogId(request)
                val speaking = request is TLRPC.TL_messages_setTyping && request.action is TLRPC.TL_speakingInGroupCallAction
                val suppress = if (speaking) {
                    GhostHelper.shouldHideLive(dialogId, account)
                } else {
                    GhostHelper.shouldSuppress(dialogId, SuppressKind.TYPING, account)
                }
                if (suppress) {
                    completeEmpty(onComplete, onCompleteTimestamp)
                } else if (GhostPresence.hidesPresence()) {
                    trackResponse(request, account, isMessageSend = false, pendingRead = null)
                }
                suppress
            }

            RequestKind.FEED_METRICS -> {
                val suppress = GhostHelper.shouldSuppress(extractDialogId(request), SuppressKind.READ, account)
                if (suppress) completeAccepted(onComplete, onCompleteTimestamp)
                suppress
            }

            RequestKind.FEED_EVENTS -> {
                val events = (request as TLRPC.TL_messages_reportFeedEvents).events
                if (events.isEmpty()) return false
                events.removeAll { GhostHelper.shouldSuppress(peerDialogId(it.peer), SuppressKind.READ, account) }
                if (events.isEmpty()) {
                    completeAccepted(onComplete, onCompleteTimestamp)
                    return true
                }
                false
            }

            RequestKind.READ_RECEIPT -> {
                val dialogId = extractDialogId(request)
                if (GhostHelper.shouldSuppress(dialogId, SuppressKind.READ, account)) {
                    if (request is TLRPC.TL_messages_markDialogUnread ||
                        request is TLRPC.TL_messages_readReactions ||
                        request is TLRPC.TL_messages_readPollVotes
                    ) {
                        completeSuppressed(onComplete, onCompleteTimestamp)
                    }
                    true
                } else {
                    if (GhostPresence.hidesPresence()) trackResponse(request, account, isMessageSend = false, pendingRead = null)
                    false
                }
            }

            RequestKind.READ_CONTENTS -> {
                val dialogId = extractDialogId(request)
                val ids = if (request is TLRPC.TL_messages_readMessageContents) {
                    request.id
                } else {
                    (request as TLRPC.TL_channels_readMessageContents).id
                }
                if (filterContentReads(account, dialogId, ids)) {
                    completeSuppressed(onComplete, onCompleteTimestamp)
                    true
                } else {
                    if (GhostPresence.hidesPresence()) trackResponse(request, account, isMessageSend = false, pendingRead = null)
                    false
                }
            }

            RequestKind.STORY_READ -> {
                val dialogId = extractDialogId(request)
                if (GhostHelper.shouldSuppress(dialogId, SuppressKind.STORY_READ, account)) {
                    true
                } else {
                    if (GhostPresence.hidesPresence()) trackResponse(request, account, isMessageSend = false, pendingRead = null)
                    false
                }
            }

            RequestKind.POST_VIEW -> {
                val req = request as TLRPC.TL_messages_getMessagesViews
                if (GhostHelper.shouldSuppress(peerDialogId(req.peer), SuppressKind.POST_VIEW, account)) {
                    req.increment = false
                }
                false
            }

            RequestKind.RECEIVED_CALL -> {
                // entiny: optional ack that flips the caller's screen from "Waiting" to "Ringing"
                val suppress = GhostHelper.shouldSuppress(0L, SuppressKind.ONLINE, account)
                if (suppress) {
                    completeEmpty(onComplete, onCompleteTimestamp)
                } else if (GhostPresence.hidesPresence()) {
                    trackResponse(request, account, isMessageSend = false, pendingRead = null)
                }
                suppress
            }

            RequestKind.UPDATE_STATUS -> {
                val req = request as TL_account.updateStatus
                if (GhostHelper.shouldSuppress(0L, SuppressKind.ONLINE, account)) {
                    req.offline = true
                } else if (!req.offline && GhostPresence.isDelayedMode()) {
                    trackResponse(request, account, isMessageSend = false, pendingRead = null)
                }
                false
            }

            RequestKind.MESSAGE_SEND -> {
                val dialogId = extractDialogId(request)
                applySilent(account, request, dialogId)
                // entiny: scheduled sends do not mark the account online; firing read-on-send here would leak presence and read early
                if (!isScheduled(request)) {
                    var pendingRead: PendingRead? = null
                    if (dialogId != 0L && !DialogObject.isEncryptedDialog(dialogId) &&
                        InuConfig.GHOST_READ_ON_SEND.value && GhostHelper.shouldSuppressRead(dialogId, account)) {
                        pendingRead = PendingRead(dialogId)
                        val generation = InuHooks.slotGeneration(account)
                        AndroidUtilities.runOnUIThread {
                            if (!InuHooks.isCurrentSlot(account, generation)) return@runOnUIThread
                            val controller = MessagesController.getInstance(account)
                            pendingRead.maxId = (controller.dialogs_dict.get(dialogId)?.top_message ?: 0).coerceAtLeast(0)
                        }
                    }
                    if (pendingRead != null || GhostPresence.hidesPresence() || backgroundOffline) {
                        trackResponse(request, account, isMessageSend = true, pendingRead = pendingRead)
                    }
                }
                false
            }

            RequestKind.ACTIVITY -> {
                if (!isScheduled(request) && GhostPresence.hidesPresence()) {
                    trackResponse(request, account, isMessageSend = false, pendingRead = null)
                }
                false
            }
        }
    }

    // entiny: server flips the account online after these; offline goes out once the server has confirmed them
    fun onResponse(request: TLObject, account: Int, error: TLRPC.TL_error?, response: TLObject?) {
        if (REQUEST_KINDS[request.javaClass] == null) return
        val tracked = trackedRequests.remove(request) ?: return
        if (error != null || response == null || response is TLRPC.TL_boolFalse ||
            !InuHooks.isCurrentSlot(account, tracked.generation)) return
        val pending = tracked.pendingRead
        if (pending != null) {
            val sentId = extractSentMessageId(response)
            AndroidUtilities.runOnUIThread {
                if (InuHooks.isCurrentSlot(account, tracked.generation) && InuConfig.GHOST_READ_ON_SEND.value &&
                    GhostHelper.shouldSuppressRead(pending.dialogId, account)) {
                    val limit = if (pending.maxId > 0) pending.maxId else sentId
                    // entiny: zero means read everything, including messages received after this send
                    if (limit > 0) GhostLocalReadHelper.markDialogAsRead(account, pending.dialogId, limit)
                }
            }
        }
        if (!GhostPresence.hidesPresence()) {
            if (tracked.isMessageSend && InuConfig.OFFLINE_AFTER_BACKGROUND_SEND.value) {
                GhostPresence.scheduleOffline(account, tracked.generation, backgroundOnly = true)
            }
            return
        }
        GhostPresence.scheduleOffline(account, tracked.generation)
    }

    private fun extractSentMessageId(response: TLObject): Int = when (response) {
        is TLRPC.TL_updateShortSentMessage -> response.id.coerceAtLeast(0)
        is TLRPC.Updates -> {
            var maxId = 0
            for (update in response.updates) {
                val id = when (update) {
                    is TL_update.TL_updateMessageID -> update.id
                    is TL_update.TL_updateNewMessage -> update.message?.id ?: 0
                    is TL_update.TL_updateNewChannelMessage -> update.message?.id ?: 0
                    else -> 0
                }
                if (id > maxId) maxId = id
            }
            maxId
        }
        else -> 0
    }

    private fun peerDialogId(peer: TLRPC.InputPeer?): Long = peer?.let(DialogObject::getPeerDialogId) ?: 0L
    private fun encryptedDialogId(peer: TLRPC.TL_inputEncryptedChat?): Long = peer?.let { DialogObject.makeEncryptedDialogId(it.chat_id.toLong()) } ?: 0L
    private fun channelDialogId(channel: TLRPC.InputChannel?): Long = (channel?.channel_id ?: 0L).let { if (it != 0L) -it else 0L }

    private fun extractDialogId(request: TLObject): Long = when (request) {
        is TLRPC.TL_messages_setTyping -> peerDialogId(request.peer)
        is TLRPC.TL_messages_reportReadMetrics -> peerDialogId(request.peer)
        is TLRPC.TL_messages_readHistory -> peerDialogId(request.peer)
        is TLRPC.TL_messages_readMentions -> peerDialogId(request.peer)
        is TLRPC.TL_messages_readDiscussion -> peerDialogId(request.peer)
        is TLRPC.TL_messages_readReactions -> peerDialogId(request.peer)
        is TLRPC.TL_messages_readPollVotes -> peerDialogId(request.peer)
        is TLRPC.TL_messages_sendMessage -> peerDialogId(request.peer)
        is TLRPC.TL_messages_sendMedia -> peerDialogId(request.peer)
        is TLRPC.TL_messages_sendMultiMedia -> peerDialogId(request.peer)
        is TLRPC.TL_messages_sendInlineBotResult -> peerDialogId(request.peer)
        is TLRPC.TL_messages_forwardMessages -> peerDialogId(request.to_peer)
        is TLRPC.TL_messages_sendQuickReplyMessages -> peerDialogId(request.peer)
        is TLRPC.TL_messages_sendScheduledMessages -> peerDialogId(request.peer)
        is TL_ephemeral.TL_sendMessage -> peerDialogId(request.peer)
        is TL_stories.TL_stories_readStories -> peerDialogId(request.peer)
        is TL_stories.TL_stories_incrementStoryViews -> peerDialogId(request.peer)
        is TLRPC.TL_messages_readSavedHistory -> peerDialogId(request.parent_peer).takeIf { it != 0L } ?: peerDialogId(request.peer)
        is TLRPC.TL_messages_markDialogUnread -> peerDialogId(request.parentPeer).takeIf { it != 0L }
            ?: peerDialogId((request.peer as? TLRPC.TL_inputDialogPeer)?.peer)
        is TLRPC.TL_channels_readHistory -> channelDialogId(request.channel)
        is TLRPC.TL_channels_readMessageContents -> channelDialogId(request.channel)
        is TLRPC.TL_messages_readMessageContents -> readContentDialogs.remove(request) ?: 0L
        is TLRPC.TL_messages_setEncryptedTyping -> encryptedDialogId(request.peer)
        is TLRPC.TL_messages_readEncryptedHistory -> encryptedDialogId(request.peer)
        is TLRPC.TL_messages_sendEncrypted -> encryptedDialogId(request.peer)
        is TLRPC.TL_messages_sendEncryptedFile -> encryptedDialogId(request.peer)
        else -> 0L
    }
}
