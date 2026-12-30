package desu.inugram.helpers.chat

import android.widget.Toast
import desu.inugram.InuConfig
import org.telegram.messenger.AndroidUtilities
import org.telegram.messenger.ApplicationLoader
import org.telegram.messenger.LocaleController
import org.telegram.messenger.MessageObject
import org.telegram.messenger.MessagesController
import org.telegram.messenger.R
import org.telegram.messenger.SendMessagesHelper
import org.telegram.tgnet.ConnectionsManager
import org.telegram.tgnet.TLRPC
import org.telegram.ui.ActionBar.AlertDialog
import org.telegram.ui.ChatActivity
import java.lang.ref.WeakReference
import org.telegram.tlgen.*

object PollPreview {
    private val pending = mutableSetOf<Pair<Int, Long>>()

    @JvmStatic
    fun isBusy(message: MessageObject): Boolean =
        pending.isNotEmpty() && (message.currentAccount to message.pollId) in pending

    private fun eligible(poll: TLGen_Poll, account: Int): Boolean =
        !poll.closed && !poll.quiz && !poll.revoting_disabled &&
            !poll.hide_results_until_close && poll.answers.isNotEmpty() &&
            (poll.close_date == 0 || poll.close_date.toLong() - ConnectionsManager.getInstance(account).currentTime > 60)

    fun available(message: MessageObject): Boolean {
        if (!InuConfig.POLL_PREVIEW.value || message.id <= 0 || !message.isPoll) return false
        val media = MessageObject.getMedia(message.messageOwner) as? TLRPC.TL_messageMediaPoll ?: return false
        val poll = media.poll ?: return false
        return eligible(poll, message.currentAccount) && media.results != null && !message.isVoted &&
            !isBusy(message) &&
            SendMessagesHelper.getInstance(message.currentAccount).isSendingVote(message) == null
    }

    private fun TLGen_Updates.pollUpdate(id: Long) =
        (updates.asSequence() + sequenceOf(update)).filterIsInstance<TLGen_Update_updateMessagePoll>()
            .lastOrNull { it.poll_id == id }

    private fun summary(poll: TLGen_Poll, data: TLGen_PollResults, temporary: ByteArray? = null): String? {
        if (data.results.size != poll.answers.size) return null
        if (data.total_voters > 0 && data.results.none { it.voters > 0 }) return null
        val lines = poll.answers.mapIndexed { index, answer ->
            val result = data.results.singleOrNull { it.option.contentEquals(answer.option) } ?: return null
            val subtract = temporary != null && temporary.contentEquals(answer.option)
            if (result.chosen != subtract || result.voters < 0 || (subtract && result.voters == 0)) return null
            val count = if (subtract) result.voters - 1 else result.voters
            val label = answer.text.text.orEmpty().ifBlank { "#${index + 1}" }
            "$label — $count"
        }
        return lines.joinToString("\n\n")
    }

    private fun notifyError(id: Int = R.string.ErrorOccurred) {
        Toast.makeText(ApplicationLoader.applicationContext, LocaleController.getString(id), Toast.LENGTH_LONG).show()
    }

    fun open(activity: ChatActivity, message: MessageObject) {
        if (!available(message) || activity.currentAccount != message.currentAccount) return
        val owner = WeakReference(activity)
        val account = message.currentAccount
        val pollId = message.pollId
        val key = account to pollId
        val controller = MessagesController.getInstance(account)
        val network = ConnectionsManager.getInstance(account)
        val request = TLMethod_messages_getPollResults().apply {
            peer = controller.getInputPeer(message.dialogId)
            msg_id = message.id
            poll_hash = 0L
        }
        pending.add(key)
        network.sendRequest(request, { response, _ ->
            val fresh = (response as? TLGen_Updates)?.pollUpdate(pollId)
            AndroidUtilities.runOnUIThread {
                pending.remove(key)
                val chat = owner.get() ?: return@runOnUIThread
                val context = chat.parentActivity ?: return@runOnUIThread
                if (!available(message) || message.pollId != pollId || chat.dialogId != message.dialogId) return@runOnUIThread
                val poll = fresh?.poll ?: (MessageObject.getMedia(message.messageOwner) as? TLRPC.TL_messageMediaPoll)?.poll
                val results = fresh?.results
                if (poll == null || poll.id != pollId || !eligible(poll, account) || results == null ||
                    results.results.any { it.chosen }) return@runOnUIThread notifyError()
                val counts = summary(poll, results)
                val dialog = AlertDialog.Builder(context).setTitle(poll.question.text)
                if (counts != null) {
                    dialog.setMessage(counts).setPositiveButton(LocaleController.getString(R.string.OK), null)
                } else {
                    val answer = poll.answers.firstOrNull { it.option != null && it.option.isNotEmpty() && !it.text.text.isNullOrBlank() }
                        ?: return@runOnUIThread notifyError()
                    val warning = buildString {
                        if (poll.public_voters) {
                            append(LocaleController.getString(R.string.InuPollPreviewPublic))
                            append("\n\n")
                        }
                        append(LocaleController.getString(R.string.InuPollPreviewConfirm))
                        append("\n\n")
                        append(answer.text.text)
                    }
                    dialog.setMessage(warning)
                        .setNegativeButton(LocaleController.getString(R.string.Cancel), null)
                        .setPositiveButton(LocaleController.getString(R.string.InuPollPreviewVote)) { _, _ ->
                            if (available(message) && message.pollId == pollId && eligible(poll, account) &&
                                chat.currentAccount == account && chat.dialogId == message.dialogId) {
                                temporaryVote(owner, message, poll, answer.option)
                            } else notifyError()
                        }
                }
                chat.showDialog(dialog.create())
            }
        })
    }

    private fun temporaryVote(owner: WeakReference<ChatActivity>, message: MessageObject, poll: TLGen_Poll, option: ByteArray) {
        val account = message.currentAccount
        val key = account to poll.id
        val parent = owner.get()?.parentActivity ?: return
        if (!pending.add(key)) return
        val progress = AlertDialog(parent, AlertDialog.ALERT_TYPE_SPINNER).apply {
            setCanCancel(false)
            show()
        }
        val timeout = Runnable {
            progress.dismiss()
            notifyError(R.string.InuPollPreviewFailed)
        }
        AndroidUtilities.runOnUIThread(timeout, 15000L)
        fun finish() {
            AndroidUtilities.cancelRunOnUIThread(timeout)
            progress.dismiss()
            pending.remove(key)
        }
        val network = ConnectionsManager.getInstance(account)
        val controller = MessagesController.getInstance(account)
        val peerInput = controller.getInputPeer(message.dialogId)
        val messageId = message.id
        fun request() = TLMethod_messages_sendVote().apply {
            peer = peerInput
            msg_id = messageId
        }
        network.sendRequest(request().apply { options.add(option) }, { response, _ ->
            val vote = response as? TLGen_Updates
            if (vote == null) {
                AndroidUtilities.runOnUIThread {
                    finish()
                    notifyError(R.string.InuPollPreviewFailed)
                }
                return@sendRequest
            }
            network.sendRequest(request(), { reply, _ ->
                val withdrawal = reply as? TLGen_Updates
                val finalResults = withdrawal?.pollUpdate(poll.id)?.results
                val counts = vote.pollUpdate(poll.id)?.results?.let { summary(poll, it, option) }
                if (withdrawal != null) controller.processUpdates(withdrawal, false)
                AndroidUtilities.runOnUIThread {
                    finish()
                    if (finalResults == null || finalResults.min || finalResults.results.any { it.chosen }) {
                        return@runOnUIThread notifyError(R.string.InuPollPreviewFailed)
                    }
                    val chat = owner.get() ?: return@runOnUIThread
                    val context = chat.parentActivity ?: return@runOnUIThread
                    if (chat.currentAccount != account || chat.dialogId != message.dialogId) return@runOnUIThread
                    if (counts == null) return@runOnUIThread notifyError()
                    chat.showDialog(AlertDialog.Builder(context).setTitle(poll.question.text)
                        .setMessage(counts).setPositiveButton(LocaleController.getString(R.string.OK), null).create())
                }
            })
            controller.processUpdates(vote, false)
        })
    }
}
