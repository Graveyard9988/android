package desu.inugram.helpers.search

import android.os.SystemClock
import android.util.LruCache
import desu.inugram.InuConfig
import desu.inugram.helpers.InuUtils
import org.telegram.messenger.AndroidUtilities
import org.telegram.messenger.MediaDataController
import org.telegram.messenger.MessageObject
import org.telegram.messenger.MessagesController
import org.telegram.messenger.MessagesStorage
import org.telegram.messenger.UserConfig
import org.telegram.tgnet.ConnectionsManager
import org.telegram.tgnet.TLRPC
import org.telegram.ui.Components.Reactions.ReactionsLayoutInBubble

private const val MAX_LOCAL_PAGES_PER_ROUND = 30

class SearchMediaScan internal constructor(
    private val account: Int,
    @JvmField val guid: Int,
    private val query: String,
    @JvmField val dialogId: Long,
    private val mergeDialogId: Long,
    private val threadId: Long,
    private val sender: org.telegram.tlgen.TLGen_InputPeer?,
    private val senderId: Long,
    private val filter: org.telegram.tlgen.TLGen_MessagesFilter,
    private val types: Set<SearchFilterHelper.FilterItem>,
    private val reaction: ReactionsLayoutInBubble.VisibleReaction?,
    private val jumpToMessage: Boolean,
    private val cache: PageCache,
    private val advanced: AdvancedSearchQuery? = null,
) {
    // entiny: no media type asked for, only text rules, so messages without media are kept
    private val textMode: Boolean get() = types.isEmpty() && advanced != null
    private val localNarrowing: Boolean
        get() = advanced != null || SearchFilterHelper.FilterItem.STICKERS in types || SearchFilterHelper.FilterItem.FORWARDED in types

    internal class PageCache {
        data class Key(
            val peerId: Long,
            val offsetId: Int,
            val filter: Class<out org.telegram.tlgen.TLGen_MessagesFilter>,
            val serverQuery: String,
            val fromId: Long,
            val minDate: Int,
            val maxDate: Int,
        )

        // Each page contains at most 100 raw messages; eviction only causes a refetch.
        val pages = LruCache<Key, org.telegram.tlgen.TLGen_messages_Messages>(20)
        var nextRequestAt = 0L
    }

    var loading = true
        private set
    private var finished = false

    val hasMore: Boolean
        get() = !finished && !cancelled

    private val controller = MediaDataController.getInstance(account)
    private val connections = ConnectionsManager.getInstance(account)
    private var peerId = dialogId
    private var offsetId = 0
    private var filterBySender = false
    private var optimized = false
    private var combinedSender: org.telegram.tlgen.TLGen_InputPeer? = null
    private val minDate = advanced?.afterSec?.takeIf { it > 0 }?.minus(1) ?: 0
    private val maxDate = advanced?.beforeSec?.coerceAtLeast(0) ?: 0
    private var requestId = 0
    private var pending: Runnable? = null
    private var cancelled = false
    private var jumped = false
    private var nextMatchIndex = -1
    private var targetMatches = 20
    private var pagesThisRound = 0

    fun start() {
        pagesThisRound = 0
        controller.inu_publishSearchScan(this, arrayListOf(), false)
        startPeer()
    }

    fun cancel() {
        cancelled = true
        loading = false
        pending?.let(AndroidUtilities::cancelRunOnUIThread)
        pending = null
        if (requestId != 0) {
            connections.cancelRequest(requestId, true)
            requestId = 0
        }
    }

    fun loadMore() {
        if (loading || !hasMore) return
        targetMatches = controller.foundMessageObjects.size + 20
        pagesThisRound = 0
        loading = true
        controller.inu_publishSearchScan(this, arrayListOf(), false)
        schedule { send(filterBySender, ::acceptPage) }
    }

    fun navigate(direction: Int) {
        if (direction != 1 && direction != 2) return
        val index = controller.searchPosition + if (direction == 1) 1 else -1
        if (index in controller.foundMessageObjects.indices) {
            nextMatchIndex = -1
            controller.jumpToSearchedMessage(guid, index)
        } else if (direction == 1 && hasMore) {
            nextMatchIndex = controller.foundMessageObjects.size
            loadMore()
        }
    }

    private fun schedule(delay: Long = 0, action: () -> Unit) {
        val runnable = Runnable {
            pending = null
            if (!cancelled) action()
        }
        pending = runnable
        AndroidUtilities.runOnUIThread(runnable, delay)
    }

    private fun startPeer() {
        offsetId = 0
        if (InuConfig.SEARCH_SERVER_FILTERS.value) {
            combinedSender = when {
                peerId >= 0 -> null
                sender != null && senderId != 0L -> sender
                else -> advanced?.fromId?.takeIf { it > 0 }?.let { id ->
                    val controller = MessagesController.getInstance(account)
                    controller.getUser(id)?.takeIf { it.access_hash != 0L }?.let { controller.getInputPeer(id) }
                }
            }
            optimized = combinedSender != null || minDate > 0 || maxDate > 0
            if (optimized) {
                filterBySender = combinedSender != null
                send(filterBySender, ::acceptPage)
                return
            }
        }
        startSeparateFilters()
    }

    private fun startSeparateFilters() {
        optimized = false
        combinedSender = null
        filterBySender = false
        // No sender, or regex/text mode: a single media-filter axis, nothing to compare against.
        if (sender == null || senderId == 0L || peerId > 0) {
            // Sender search in private chats is handled locally.
            send(false, ::acceptPage)
            return
        }
        send(true) { bySender ->
            schedule {
                send(false) { byMedia ->
                    val senderCount = if (bySender is org.telegram.tlgen.TLGen_messages_Messages_messages) bySender.messages.size else bySender.count
                    val mediaCount = if (byMedia is org.telegram.tlgen.TLGen_messages_Messages_messages) byMedia.messages.size else byMedia.count
                    filterBySender = senderCount < mediaCount
                    if (filterBySender) {
                        acceptPage(bySender)
                    } else {
                        acceptPage(byMedia)
                    }
                }
            }
        }
    }

    private fun send(bySender: Boolean, onResult: (org.telegram.tlgen.TLGen_messages_Messages) -> Unit) {
        val serverQuery = advanced?.serverQuery ?: query
        val requestSender = if (optimized) combinedSender else if (bySender) sender else null
        val requestFilter = if (bySender && !optimized) org.telegram.tlgen.TLGen_MessagesFilter_inputMessagesFilterEmpty() else filter
        val key = PageCache.Key(
            peerId,
            offsetId,
            requestFilter.javaClass,
            serverQuery,
            if (requestSender == null) 0L else if (senderId != 0L) senderId else advanced?.fromId ?: 0L,
            if (optimized) minDate else 0,
            if (optimized) maxDate else 0,
        )
        val cached = cache.pages.get(key)
        if (cached != null) {
            schedule { onResult(cached) }
            return
        }
        val delay = cache.nextRequestAt - SystemClock.elapsedRealtime()
        if (delay > 0) {
            schedule(delay) { send(bySender, onResult) }
            return
        }
        val req = org.telegram.tlgen.TLMethod_messages_search().apply {
            peer = MessagesController.getInstance(account).getInputPeer(peerId)
            q = serverQuery
            limit = 100
            offset_id = offsetId
            filter = requestFilter
            min_date = key.minDate
            max_date = key.maxDate
            if (requestSender != null) {
                from_id = requestSender
                flags = flags or 1
            }
            if (threadId != 0L) {
                if (peerId == UserConfig.getInstance(account).clientUserId || MessagesStorage.getInstance(account).isMonoForum(peerId)) {
                    saved_peer_id = MessagesController.getInstance(account).getInputPeer(threadId)
                    flags = flags or 4
                } else {
                    top_msg_id = threadId.toInt()
                    flags = flags or 2
                }
            }
            if (reaction != null) {
                saved_reaction.add(reaction.toTLReaction())
                flags = flags or 8
            }
        }
        cache.nextRequestAt = SystemClock.elapsedRealtime() + 500
        requestId = connections.sendRequest(req, { response, error ->
            AndroidUtilities.runOnUIThread {
                if (cancelled) return@runOnUIThread
                requestId = 0
                cache.nextRequestAt = SystemClock.elapsedRealtime() + 500
                if (error != null) {
                    val waitSeconds = InuUtils.parseFloodWaitSeconds(error.text.orEmpty())
                    if (waitSeconds != null) {
                        val waitMillis = waitSeconds * 1000L
                        cache.nextRequestAt = SystemClock.elapsedRealtime() + waitMillis
                        schedule(waitMillis) {
                            send(bySender, onResult)
                        }
                    } else if (optimized && error.code == 400) {
                        // entiny: a rejected sender can also fail the sender-only probe. Filter it locally instead.
                        optimized = false
                        combinedSender = null
                        filterBySender = false
                        schedule { send(false, ::acceptPage) }
                    } else {
                        loading = false
                        finished = true
                        controller.inu_publishSearchScan(this, arrayListOf(), false)
                    }
                    return@runOnUIThread
                }
                val page = response as org.telegram.tlgen.TLGen_messages_Messages
                cache.pages.put(key, page)
                onResult(page)
            }
        }, ConnectionsManager.RequestFlagFailOnServerErrors)
    }

    private fun acceptPage(response: org.telegram.tlgen.TLGen_messages_Messages) {
        val messages = response.messages
        if (messages.isEmpty()) {
            if (peerId == dialogId && mergeDialogId != 0L) {
                peerId = mergeDialogId
                schedule { startPeer() }
            } else {
                loading = false
                finished = true
            }
            controller.inu_publishSearchScan(this, arrayListOf(), false)
            return
        }
        val nextOffset = messages.last().id
        if (offsetId != 0 && nextOffset >= offsetId) {
            loading = false
            finished = true
            controller.inu_publishSearchScan(this, arrayListOf(), false)
            return
        }
        MessagesStorage.getInstance(account).putUsersAndChats(response.users, response.chats, true, true)
        MessagesController.getInstance(account).putUsers(response.users, false)
        MessagesController.getInstance(account).putChats(response.chats, false)
        val matches = ArrayList<MessageObject>()
        val trimmedQuery = query.trim()
        val highlightWords = !trimmedQuery.startsWith("#") && !trimmedQuery.startsWith("$")
        for (message in messages) {
            if (offsetId != 0 && message.id >= offsetId) continue
            if (message is TLRPC.TL_messageEmpty || message.action is org.telegram.tlgen.TLGen_MessageAction_messageActionHistoryClear) continue
            if (message is TLRPC.TL_messageService) continue
            if (senderId != 0L && MessageObject.getFromChatId(message) != senderId) continue
            if (advanced != null && !advanced.matchesSender(account, message)) continue
            if (advanced != null && !advanced.matchesDate(message.date)) continue
            val media = MessageObject.getMedia(message)
            // Links and forwards are text messages, so only those searches (and text-only ones) keep messages without media.
            val keepsTextOnly = textMode || SearchFilterHelper.FilterItem.LINKS in types ||
                SearchFilterHelper.FilterItem.FORWARDED in types
            if (!keepsTextOnly) {
                if (media is TLRPC.TL_messageMediaWebPage) continue
                // Rich messages can contain photos or videos without ordinary media.
                if (message.rich_message == null && (media == null || media is TLRPC.TL_messageMediaEmpty)) continue
            }
            val obj = MessageObject(account, message, false, true)
            val type = when {
                obj.isSticker || obj.isAnimatedSticker -> SearchFilterHelper.FilterItem.STICKERS
                obj.isGif -> SearchFilterHelper.FilterItem.GIFS
                obj.isRoundVideo -> SearchFilterHelper.FilterItem.ROUND
                obj.isVoice -> SearchFilterHelper.FilterItem.VOICE
                obj.isMusic -> SearchFilterHelper.FilterItem.MUSIC
                obj.isVideo -> SearchFilterHelper.FilterItem.VIDEOS
                obj.isPhoto -> SearchFilterHelper.FilterItem.PHOTOS
                obj.isPoll -> SearchFilterHelper.FilterItem.POLL
                obj.isDocument -> SearchFilterHelper.FilterItem.FILES
                else -> null
            }
            if (types.isNotEmpty()) {
                val wantForwarded = SearchFilterHelper.FilterItem.FORWARDED in types
                val wantLinks = SearchFilterHelper.FilterItem.LINKS in types
                val wantStickers = SearchFilterHelper.FilterItem.STICKERS in types
                val passesType = when {
                    wantForwarded && message.fwd_from != null -> true
                    wantLinks && hasLink(message) -> true
                    wantStickers && type == SearchFilterHelper.FilterItem.STICKERS -> true
                    type != null && type in types -> true
                    else -> false
                }
                if (!passesType) continue
            }
            if (advanced != null) {
                val fileName = documentFileName(message)
                if (!advanced.matchesExtension(fileName)) continue
                if (!advanced.matchesText(advanced.haystackFor(message, fileName))) continue
            }
            if (obj.hasValidGroupId()) obj.isPrimaryGroupMessage = true
            // Do not highlight a regex pattern or operators like from:bob: spans would land on noise.
            if (advanced == null) {
                obj.setQuery(query, highlightWords)
            } else if (advanced.regex == null && advanced.serverQuery.isNotEmpty()) {
                obj.setQuery(advanced.serverQuery, highlightWords)
            }
            matches.add(obj)
        }
        offsetId = nextOffset
        if (matches.isNotEmpty() && (peerId == UserConfig.getInstance(account).clientUserId || SearchFilterHelper.isOnlyMatchesForGuid(guid))) {
            SearchFilterHelper.loadRepliesForGuid(account, matches, peerId, threadId, {
                publishPage(matches)
            }, guid)
            return
        }
        publishPage(matches)
    }

    private fun publishPage(matches: ArrayList<MessageObject>) {
        if (cancelled) return
        val wasLoading = loading
        loading = controller.foundMessageObjects.size + matches.size < targetMatches
        // entiny: stickers, forwarded and text rules have no server filter, so a rare match would read the whole history; stop a round after a bounded number of pages and let scrolling or next continue
        if (loading && localNarrowing && ++pagesThisRound >= MAX_LOCAL_PAGES_PER_ROUND) loading = false
        val jump = jumpToMessage && !jumped && nextMatchIndex < 0 && matches.isNotEmpty()
        if (matches.isNotEmpty()) jumped = true
        if (matches.isNotEmpty() || loading != wasLoading) {
            controller.inu_publishSearchScan(this, matches, jump)
        }
        if (nextMatchIndex in controller.foundMessageObjects.indices) {
            val index = nextMatchIndex
            nextMatchIndex = -1
            controller.jumpToSearchedMessage(guid, index)
        }
        if (loading) schedule { send(filterBySender, ::acceptPage) }
    }

    private fun documentFileName(message: TLRPC.Message): String? {
        val media = MessageObject.getMedia(message)
        val document = (media as? TLRPC.TL_messageMediaDocument)?.document ?: return null
        for (attribute in document.attributes) {
            if (attribute is TLRPC.TL_documentAttributeFilename) return attribute.file_name
        }
        return null
    }

    private fun hasLink(message: TLRPC.Message): Boolean {
        if (MessageObject.getMedia(message) is TLRPC.TL_messageMediaWebPage) return true
        val entities = message.entities ?: return false
        return entities.any {
            it is TLRPC.TL_messageEntityUrl || it is TLRPC.TL_messageEntityTextUrl
        }
    }
}
