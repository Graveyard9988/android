package desu.inugram.helpers.restrictions

import desu.inugram.InuHooks
import java.util.UUID
import org.telegram.messenger.AndroidUtilities
import org.telegram.messenger.MessageObject
import org.telegram.messenger.NotificationCenter
import org.telegram.messenger.SendMessagesHelper
import org.telegram.tgnet.TLRPC

internal class ForwardTransfers(private val account: Int, private val generation: Long) {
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

    private val jobs = ArrayDeque<Runnable>()
    private val uploaded = HashMap<MessageObject, TLRPC.MessageMedia>()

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
        jobs.addLast(job)
        if (jobs.size == 1) job.run()
    }

    fun cancel() {
        jobs.clear()
        uploaded.clear()
    }

    fun next() {
        if (!InuHooks.isCurrentSlot(account, generation)) {
            jobs.clear()
            return
        }
        jobs.removeFirstOrNull()
        jobs.firstOrNull()?.run()
    }

    fun reportFailure() {
        RestrictedFeaturesHelper.reportTransferFailure(account, generation)
    }

    fun media(message: MessageObject) = uploaded[message]

    inner class Receipt : NotificationCenter.NotificationCenterDelegate, Runnable {
        val owner = account
        private val tokens = HashMap<String, MessageObject>()
        private val local = HashMap<Int, String>()
        private val events = intArrayOf(NotificationCenter.didReceiveNewMessages, NotificationCenter.messageReceivedByServer, NotificationCenter.messageSendError)
        private var finished = false

        fun track(source: MessageObject, params: SendMessagesHelper.SendMessageParams) {
            if (params.document == null && params.photo == null) return
            val token = UUID.randomUUID().toString()
            tokens[token] = source
            if (params.params == null) params.params = HashMap()
            params.params[TOKEN] = token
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
                    val token = sent.params?.get(TOKEN) ?: return
                    val source = tokens.remove(token) ?: return
                    sent.media?.let { uploaded[source] = it }
                }
                NotificationCenter.messageSendError -> {
                    val oldId = args.getOrNull(0) as? Int ?: return
                    tokens.remove(local.remove(oldId) ?: return)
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
                next()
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
