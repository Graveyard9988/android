package desu.inugram.helpers.plugins.telegram

import desu.inugram.InuHooks
import java.io.File
import org.telegram.messenger.FileLoader
import org.telegram.messenger.MessageObject
import org.telegram.messenger.NotificationCenter
import org.telegram.tgnet.TLRPC

/**
 * Stock moves a sent photo, video or document out of its media cache but leaves a gif where it was sent
 * from, so the bubble and viewer would download it again. Gifs are moved like the rest.
 * A failed send keeps its file and entry: stock retries from it. Not per plugin, since a send outlives
 * its plugin. ui thread only.
 */
internal object PluginSentFiles {
    private class Tracked(val file: File, val generation: Long)
    private val tracked = HashMap<Long, Tracked>()
    private val observers = HashMap<Int, NotificationCenter.NotificationCenterDelegate>()

    fun resetSlot(accountId: Int) {
        tracked.keys.removeAll { unpackAccountId(it) == accountId }
        stopObserving(accountId)
    }

    fun track(accountId: Int, localId: Int, file: File, generation: Long) {
        if (!InuHooks.isCurrentSlot(accountId, generation)) return
        tracked[packFileKey(accountId, localId)] = Tracked(file, generation)
        if (observers.containsKey(accountId)) return
        val observer = NotificationCenter.NotificationCenterDelegate { _, _, args -> onSent(accountId, args) }
        observers[accountId] = observer
        NotificationCenter.getInstance(accountId).addObserver(observer, NotificationCenter.messageReceivedByServer)
    }

    private fun onSent(accountId: Int, args: Array<Any?>) {
        val localId = args.getOrNull(0) as? Int ?: return
        val message = args.getOrNull(2) as? TLRPC.Message ?: return
        val entry = tracked.remove(packFileKey(accountId, localId)) ?: return
        if (InuHooks.isCurrentSlot(accountId, entry.generation)) relocate(accountId, entry.file, message)
        if (tracked.keys.none { unpackAccountId(it) == accountId }) stopObserving(accountId)
    }

    private fun stopObserving(accountId: Int) {
        observers.remove(accountId)?.let {
            NotificationCenter.getInstance(accountId).removeObserver(it, NotificationCenter.messageReceivedByServer)
        }
    }

    private fun relocate(accountId: Int, file: File, message: TLRPC.Message) {
        val document = message.media?.document ?: return
        if (!MessageObject.isGifDocument(document) || !file.exists()) return
        val target = FileLoader.getInstance(accountId).getPathToAttach(document, false) ?: return
        if (target.exists()) file.delete() else file.renameTo(target)
    }

    private fun packFileKey(accountId: Int, localId: Int): Long = (accountId.toLong() shl 32) or (localId.toLong() and 0xffffffffL)

    private fun unpackAccountId(key: Long): Int = (key ushr 32).toInt()
}
