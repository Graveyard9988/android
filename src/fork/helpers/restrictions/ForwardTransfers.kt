package desu.inugram.helpers.restrictions

import desu.inugram.InuHooks
import desu.inugram.helpers.security.GhostScheduleHelper
import java.util.UUID
import org.telegram.messenger.AndroidUtilities
import org.telegram.messenger.MessageObject
import org.telegram.messenger.NotificationCenter
import org.telegram.messenger.SendMessagesHelper
import org.telegram.tgnet.TLRPC

internal class ForwardTransfers private constructor(
    private val account: Int, private val generation: Long, private val queue: Queue,
) {
    constructor(account: Int, generation: Long) : this(account, generation, Queue())

    companion object {
        private const val TOKEN = "inuForwardTransfer"
        private val waiting = HashSet<Receipt>()

        fun resetSlot(account: Int) {
            waiting.filter { it.owner == account }.forEach { it.cancel() }
        }

        private val active = ThreadLocal<ForwardTransfers>()

        fun current(account: Int, generation: Long) =
            active.get()?.takeIf { it.account == account && it.generation == generation }
    }

    private class Queue {
        val jobs = ArrayDeque<Runnable>()
        val uploaded = HashMap<MessageObject, TLRPC.Message>()
        val comments = HashSet<SendMessagesHelper.SendMessageParams>()
        var cancelled = false
    }

    private val jobs get() = queue.jobs
    private val uploaded get() = queue.uploaded
    private var timing: ((Int, SendMessagesHelper.SendMessageParams?) -> Int)? = null
    @Volatile private var failed = false

    fun destination(peer: Long): ForwardTransfers {
        val child = ForwardTransfers(account, generation, queue)
        child.timing = GhostScheduleHelper.orderForward(account, peer, child::comment)
        return child
    }

    fun date(original: Int, params: SendMessagesHelper.SendMessageParams? = null) =
        timing?.invoke(original, params) ?: original

    fun markFailed() {
        failed = true
    }

    private fun comment(params: SendMessagesHelper.SendMessageParams) {
        if (!InuHooks.isCurrentSlot(account, generation)) return
        if (queue.cancelled) return GhostScheduleHelper.recoverComment(account, generation, params)
        queue.comments.add(params)
        enqueue {
            queue.comments.remove(params)
            if (failed) {
                GhostScheduleHelper.recoverComment(account, generation, params)
            } else {
                params.scheduleDate = date(params.scheduleDate, params)
                SendMessagesHelper.getInstance(account).sendMessage(params)
            }
            next()
        }
    }

    // entiny: the stock restricted hook enqueues during sendMessage, so only ordinary runs need a queue slot here.
    fun inOrder(
        messages: List<MessageObject>, restricted: Set<MessageObject>, scheduleDate: Int,
        send: (ArrayList<MessageObject>, Int) -> Int,
    ): Int {
        var start = 0
        while (start < messages.size) {
            val restrictedRun = messages[start] in restricted
            var end = start + 1
            while (end < messages.size && (messages[end] in restricted) == restrictedRun) end++
            val run = ArrayList(messages.subList(start, end))
            if (restrictedRun) {
                val result = dispatch { send(run, scheduleDate) }
                if (result != 0) return result
            } else {
                ordinary { send(run, date(scheduleDate)) }
            }
            start = end
        }
        return 0
    }

    private fun ordinary(send: () -> Int) {
        enqueue {
            if (send() != 0) reportFailure()
            next()
        }
    }

    fun dispatch(send: () -> Int): Int {
        val previous = active.get()
        active.set(this)
        return try {
            send()
        } finally {
            active.set(previous)
        }
    }

    fun enqueue(job: Runnable) {
        if (queue.cancelled || !InuHooks.isCurrentSlot(account, generation)) return
        jobs.addLast(job)
        if (jobs.size == 1) job.run()
    }

    fun cancel() {
        queue.cancelled = true
        jobs.clear()
        uploaded.clear()
        queue.comments.distinctBy { it.message }.forEach { GhostScheduleHelper.recoverComment(account, generation, it) }
        queue.comments.clear()
    }

    fun next() {
        if (!InuHooks.isCurrentSlot(account, generation)) {
            jobs.clear()
            return
        }
        jobs.removeFirstOrNull()
        val following = jobs.firstOrNull() ?: return
        AndroidUtilities.runOnUIThread {
            if (!queue.cancelled && InuHooks.isCurrentSlot(account, generation) && jobs.firstOrNull() === following) following.run()
        }
    }

    fun reportFailure() {
        markFailed()
        RestrictedFeaturesHelper.reportTransferFailure(account, generation)
    }

    fun media(message: MessageObject) = uploaded[message]

    inner class Receipt : NotificationCenter.NotificationCenterDelegate, Runnable {
        val owner = account
        private val tokens = HashMap<String, MessageObject>()
        private val local = HashMap<Int, String>()
        private val events = intArrayOf(NotificationCenter.didReceiveNewMessages, NotificationCenter.messageReceivedByServer, NotificationCenter.messageSendError)
        private var finished = false

        fun markMissing() = markFailed()

        fun schedule(original: Int) = date(original)

        fun track(source: MessageObject, params: SendMessagesHelper.SendMessageParams) {
            params.scheduleDate = date(params.scheduleDate, params)
            // entiny: stock treats a null params map specially for standalone MP4 documents.
            if (params.params == null && params.document != null && params.path?.endsWith("mp4", ignoreCase = true) == true &&
                !MessageObject.isVideoDocument(params.document)) return
            val token = UUID.randomUUID().toString()
            tokens[token] = source
            params.params = (params.params ?: HashMap<String, String>()).apply { put(TOKEN, token) }
        }

        fun start(actions: List<Runnable>) {
            if (tokens.isNotEmpty()) {
                val center = NotificationCenter.getInstance(account)
                waiting.add(this)
                events.forEach { center.addObserver(this, it) }
                AndroidUtilities.runOnUIThread(this, 10 * 60 * 1000L)
            }
            actions.forEach { it.run() }
            if (tokens.isEmpty()) run()
        }

        override fun didReceivedNotification(id: Int, account: Int, vararg args: Any?) {
            if (finished || account != this@ForwardTransfers.account) return
            if (!InuHooks.isCurrentSlot(account, generation)) return run()
            when (id) {
                NotificationCenter.didReceiveNewMessages -> {
                    val messages = args.getOrNull(1) as? List<*> ?: return
                    for (item in messages) {
                        val msg = item as? MessageObject ?: continue
                        val token = msg.messageOwner?.params?.get(TOKEN) ?: continue
                        if (token in tokens) local[msg.id] = token
                    }
                }
                NotificationCenter.messageReceivedByServer -> {
                    val sent = args.getOrNull(2) as? TLRPC.Message ?: return
                    val token = sent.params?.get(TOKEN) ?: local[args.getOrNull(0) as? Int ?: return] ?: return
                    val source = tokens.remove(token) ?: return
                    val media = sent.media
                    val original = source.messageOwner?.media
                    if ((original?.photo is TLRPC.TL_photo && media?.photo is TLRPC.TL_photo) ||
                        (original?.document is TLRPC.TL_document && media?.document is TLRPC.TL_document)) uploaded[source] = sent
                }
                NotificationCenter.messageSendError -> {
                    val oldId = args.getOrNull(0) as? Int ?: return
                    if (tokens.remove(local.remove(oldId) ?: return) != null) markFailed()
                }
            }
            if (tokens.isEmpty()) run()
        }

        fun cancel() {
            this@ForwardTransfers.cancel()
            finish()
        }

        override fun run() {
            if (!finished) {
                finish()
                if (!InuHooks.isCurrentSlot(account, generation)) {
                    jobs.clear()
                    uploaded.clear()
                    queue.comments.clear()
                } else if (tokens.isNotEmpty()) {
                    reportFailure()
                    this@ForwardTransfers.cancel()
                } else next()
            }
        }

        private fun finish() {
            if (finished) return
            finished = true
            waiting.remove(this)
            AndroidUtilities.cancelRunOnUIThread(this)
            val center = NotificationCenter.getInstance(account)
            events.forEach { center.removeObserver(this, it) }
        }
    }
}
