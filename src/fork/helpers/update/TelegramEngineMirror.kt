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
import org.telegram.tgnet.TLMethod
import org.telegram.tlgen.*

private val CATALOG_TAG = Regex("#eg[0-9a-f]{40}")

internal class TelegramEngineMirror {
    private val account = UserConfig.selectedAccount
    private val user = UserConfig.getInstance(account).clientUserId
    private val controller = MessagesController.getInstance(account)
    private var peerId = 0L
    private lateinit var documents: Map<String, Int>

    private fun active() = user != 0L && UserConfig.getInstance(account).clientUserId == user &&
        UserConfig.selectedAccount == account

    private fun messages(request: () -> TLMethod<*>): List<TLRPC.Message> {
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
                    if (error == null && response is TLGen_messages_Messages) result.complete(response.messages)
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

    private fun resolveChannel() {
        check(active())
        val resolved = CompletableFuture<Long>()
        AndroidUtilities.runOnUIThread {
            controller.userNameResolver.resolve("entinyGramStorage") { id ->
                resolved.complete(id ?: 0L)
            }
        }
        peerId = resolved.get(20, TimeUnit.SECONDS)
        if (peerId >= 0) throw EnginePackRepository.Unavailable()
    }

    private fun lookup(query: String): TLRPC.Message {
        resolveChannel()
        return messages {
            TLMethod_messages_search().apply {
                peer = controller.getInputPeer(peerId)
                q = query
                filter = TLGen_MessagesFilter_inputMessagesFilterEmpty()
                limit = 10
            }
        }.filter { it.message?.substringBefore('\n') == query }.maxByOrNull { it.id }
            ?: throw EnginePackRepository.Unavailable()
    }

    fun scanner(digest: String): File {
        val message = lookup("#scanner" + digest.take(32))
        val doc = (message.media as? TLRPC.TL_messageMediaDocument)?.document
            ?: throw EnginePackRepository.Unavailable()
        require(doc.size in 1L..8L * 1024 * 1024 && message.message.lines().last() == "SHA-256 $digest")
        require(FileLoader.getDocumentFileName(doc).endsWith(".bin"))
        return downloadFile(message, doc) {}
    }

    fun scannerIndex(): String = lookup("#scannerindex").message.substringAfter('\n')

    fun <T> catalog(abi: String, verify: (ByteArray, ByteArray) -> T): T {
        resolveChannel()
        val posts = messages {
            TLMethod_messages_getHistory().apply {
                peer = controller.getInputPeer(peerId)
                limit = 50
            }
        }
        for (post in posts.sortedByDescending { it.id }) {
            val lines = post.message?.lines() ?: continue
            if ((lines.size != 5 && lines.size != 7) || !lines[0].matches(CATALOG_TAG)) continue
            val offset = when (abi) {
                "arm64-v8a" -> 3
                "armeabi-v7a" -> if (lines.size == 7) 5 else continue
                else -> continue
            }
            val js = lines[offset].toIntOrNull() ?: continue
            val python = lines[offset + 1].toIntOrNull() ?: continue
            if (js !in 1 until post.id || python !in 1 until post.id || js == python) continue
            val verified = try {
                verify(Base64.decode(lines[1], Base64.DEFAULT), lines[2].toByteArray())
            } catch (_: EnginePackRepository.Unavailable) {
                continue
            }
            documents = mapOf("inugram" to js, "extera" to python)
            return verified
        }
        throw EnginePackRepository.Unavailable()
    }

    fun download(entry: EnginePackRepository.Entry, progress: EnginePackIntegrity.Progress): File {
        val messageId = documents.getValue(entry.engine.id)
        val message = messages {
            TLMethod_channels_getMessages().apply {
                channel = controller.getInputChannel(-peerId)
                id.add(MessagesController.getInputMessage(messageId))
            }
        }.single { it.id == messageId }
        val doc = (message.media as? TLRPC.TL_messageMediaDocument)?.document
            ?: throw EnginePackRepository.Unavailable()
        require(doc.size == entry.size && FileLoader.getDocumentFileName(doc) == entry.asset)
        return downloadFile(message, doc, progress)
    }

    private fun downloadFile(message: TLRPC.Message, doc: TLRPC.Document, progress: EnginePackIntegrity.Progress): File {
        val loader = FileLoader.getInstance(account)
        val cached = loader.getPathToAttach(doc, true)
        if (cached.isFile && cached.length() == doc.size) return cached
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
                    progress.onPercent((loaded * 100 / doc.size).coerceIn(0L, 99L).toInt())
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
