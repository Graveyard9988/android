package desu.inugram.helpers.update

import android.util.Base64
import desu.inugram.core.engines.EnginePackIntegrity
import org.telegram.messenger.AndroidUtilities
import org.telegram.messenger.FileLoader
import org.telegram.messenger.MessagesController
import org.telegram.messenger.NotificationCenter
import org.telegram.messenger.UserConfig
import org.telegram.tgnet.ConnectionsManager
import org.telegram.tgnet.TLObject
import org.telegram.tgnet.TLRPC
import java.io.File
import java.io.IOException
import java.util.concurrent.CompletableFuture
import java.util.concurrent.TimeUnit

internal class TelegramEngineMirror(host: String) {
    private val tag = "#eg$host"
    private val account = UserConfig.selectedAccount
    private val user = UserConfig.getInstance(account).clientUserId
    private val controller = MessagesController.getInstance(account)
    private var peerId = 0L
    private lateinit var documents: Map<String, Int>

    private fun active() = user != 0L && UserConfig.getInstance(account).clientUserId == user &&
        UserConfig.selectedAccount == account

    private fun messages(request: () -> TLObject): List<TLRPC.Message> {
        val result = CompletableFuture<List<TLRPC.Message>>()
        val manager = ConnectionsManager.getInstance(account)
        var token = 0
        AndroidUtilities.runOnUIThread {
            if (!active() || result.isDone) {
                result.cancel(false)
                return@runOnUIThread
            }
            try {
                token = manager.sendRequest(request()) { response, error ->
                    if (error == null && response is TLRPC.messages_Messages) result.complete(response.messages)
                    else result.completeExceptionally(IOException("Telegram engine lookup failed"))
                }
            } catch (error: Exception) {
                result.completeExceptionally(error)
            }
        }
        try {
            return result.get(30, TimeUnit.SECONDS).also { check(active()) }
        } finally {
            if (result.cancel(false)) AndroidUtilities.runOnUIThread { if (token != 0) manager.cancelRequest(token, true) }
        }
    }

    fun catalog(): Pair<ByteArray, ByteArray> {
        check(active())
        val resolved = CompletableFuture<Long>()
        AndroidUtilities.runOnUIThread {
            controller.userNameResolver.resolve("entinyGramStorage") { id ->
                resolved.complete(id ?: 0L)
            }
        }
        peerId = resolved.get(20, TimeUnit.SECONDS)
        if (peerId >= 0) throw EnginePackRepository.Unavailable()
        val post = messages {
            TLRPC.TL_messages_search().apply {
                peer = controller.getInputPeer(peerId)
                q = tag
                filter = TLRPC.TL_inputMessagesFilterEmpty()
                limit = 10
            }
        }.filter { it.message?.startsWith("$tag\n") == true }.maxByOrNull { it.id }
            ?: throw EnginePackRepository.Unavailable()
        val lines = post.message.lines()
        require(lines.size == 5)
        documents = mapOf("inugram" to lines[3].toInt(), "extera" to lines[4].toInt())
        require(documents.values.all { it in 1 until post.id })
        return Base64.decode(lines[1], Base64.DEFAULT) to lines[2].toByteArray()
    }

    fun download(entry: EnginePackRepository.Entry, progress: EnginePackIntegrity.Progress): File {
        val messageId = documents.getValue(entry.engine.id)
        val message = messages {
            TLRPC.TL_channels_getMessages().apply {
                channel = controller.getInputChannel(-peerId)
                id.add(messageId)
            }
        }.single { it.id == messageId }
        val doc = (message.media as? TLRPC.TL_messageMediaDocument)?.document
            ?: throw EnginePackRepository.Unavailable()
        require(doc.size == entry.size && FileLoader.getDocumentFileName(doc) == entry.asset)
        val loader = FileLoader.getInstance(account)
        val cached = loader.getPathToAttach(doc, true)
        if (cached.isFile && cached.length() == entry.size) return cached
        val name = FileLoader.getAttachFileName(doc)
        val center = NotificationCenter.getInstance(account)
        val result = CompletableFuture<File>()
        val listener = NotificationCenter.NotificationCenterDelegate { event, _, args ->
            if (args.firstOrNull() != name || result.isDone) return@NotificationCenterDelegate
            when (event) {
                NotificationCenter.fileLoaded -> result.complete(args.getOrNull(1) as? File ?: cached)
                NotificationCenter.fileLoadFailed -> result.completeExceptionally(IOException("Telegram engine download failed"))
                NotificationCenter.fileLoadProgressChanged -> {
                    val loaded = args.getOrNull(1) as? Long ?: return@NotificationCenterDelegate
                    progress.onPercent((loaded * 100 / entry.size).coerceIn(0L, 99L).toInt())
                }
            }
        }
        val events = intArrayOf(NotificationCenter.fileLoaded, NotificationCenter.fileLoadFailed, NotificationCenter.fileLoadProgressChanged)
        AndroidUtilities.runOnUIThread {
            if (!active() || result.isDone) {
                result.cancel(false)
                return@runOnUIThread
            }
            try {
                events.forEach { center.addObserver(listener, it) }
                loader.loadFile(doc, message, FileLoader.PRIORITY_NORMAL, 1)
            } catch (error: Exception) {
                result.completeExceptionally(error)
            }
        }
        try {
            return result.get(5, TimeUnit.MINUTES).also { check(active()) }
        } finally {
            val timedOut = result.cancel(false)
            AndroidUtilities.runOnUIThread {
                events.forEach { center.removeObserver(listener, it) }
                if (timedOut && active()) loader.cancelLoadFile(doc)
            }
        }
    }
}
