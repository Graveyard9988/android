package desu.inugram.helpers.archive

import android.net.Uri
import desu.inugram.InuHooks
import desu.inugram.helpers.archive.ChatBackupFile.Kind
import desu.inugram.helpers.archive.ChatBackupFile.Row
import desu.inugram.helpers.chat.ChatExportHelper
import desu.inugram.helpers.chat.export.ExportItem
import desu.inugram.helpers.chat.export.ExportOptions
import desu.inugram.helpers.chat.export.ExportPeers
import desu.inugram.helpers.chat.export.ExportSession
import java.io.File
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread
import org.telegram.SQLite.SQLiteDatabase
import org.telegram.messenger.AndroidUtilities
import org.telegram.messenger.ApplicationLoader
import org.telegram.messenger.DialogObject
import org.telegram.messenger.MessagesController
import org.telegram.messenger.UserConfig
import org.telegram.tgnet.ConnectionsManager
import org.telegram.tgnet.TLRPC
import org.telegram.ui.ActionBar.BaseFragment

internal class ChatBackupJob(
    private val host: BaseFragment, private val account: Int, private val owner: Long, private val generation: Long,
    private val chats: List<Long>, private val options: ExportOptions,
    private val progress: (String) -> Unit, private val finish: (Boolean, Int, ChatBackupSpace.Shortage?) -> Unit,
) {
    @Volatile var canceled = false
        private set
    @Volatile var publishing = false
        private set

    @Synchronized fun cancel() {
        if (!publishing) canceled = true
    }

    @Synchronized private fun beginPublish() {
        active()
        publishing = true
        AndroidUtilities.runOnUIThread { progress("…") }
    }

    private val controller = MessagesController.getInstance(account)
    private val network = ConnectionsManager.getInstance(account)
    private var missing = 0
    private var count = 0
    private var index = 0

    private fun active() {
        check(!canceled && InuHooks.isCurrentSlot(account, generation) &&
            UserConfig.getInstance(account).clientUserId == owner && owner > 0)
    }

    private val cache get() = ApplicationLoader.applicationContext.cacheDir
    private val estimateSize = ChatBackupSpace()
    @Volatile var checking = false
        private set

    private fun checkSpace(encrypted: Boolean) {
        estimateSize.verify(encrypted, cache.usableSpace)
    }

    fun preflight(encrypted: Boolean, done: (Throwable?) -> Unit) {
        checking = true
        thread(name = "ChatBackupEstimate") {
            val result = runCatching {
                active()
                checkSpace(encrypted)
                ChatBackupFile.write(estimateSize, owner, ::active) { collect() }
                checkSpace(encrypted)
            }
            AndroidUtilities.runOnUIThread {
                checking = false
                done(result.exceptionOrNull())
            }
        }
    }

    private fun ChatBackupFile.Writer.collect() {
        count = 0
        index = 0
        for (id in chats) {
            active()
            require(!DialogObject.isEncryptedDialog(id))
            index++
            report()
            chat(id, ExportPeers.dialogTitle(controller, id))
            history(id)
            archive(id)
        }
        active()
    }

    fun start(uri: Uri, password: CharArray, restore: Boolean) {
        thread(name = "ChatBackup") {
            val result = runCatching {
                active()
                require(password.isEmpty() || ChatBackupCipher.supported)
                val resolver = ApplicationLoader.applicationContext.contentResolver
                if (restore) {
                    checkNotNull(resolver.openInputStream(uri)).buffered().use { raw ->
                        raw.mark(64)
                        val cipher = ChatBackupCipher.prepare(password, raw)
                        try {
                            raw.reset()
                            ChatLibrary.restore(owner, cipher?.input(raw) ?: raw, ::active) {
                                AndroidUtilities.runOnUIThread { progress(it.toString()) }
                            }
                        } finally {
                            cipher?.clear()
                        }
                    }
                } else {
                    require(chats.isNotEmpty())
                    checkSpace(password.isNotEmpty())
                    val staged = File.createTempFile("chat-backup-", ".part", cache)
                    try {
                        val cipher = ChatBackupCipher.prepare(password, null)
                        try {
                            active()
                            staged.outputStream().use { raw ->
                                ChatBackupFile.write(cipher?.output(raw) ?: raw, owner, ::active) {
                                    collect()
                                }
                            }
                        } finally {
                            cipher?.clear()
                        }
                        staged.inputStream().use { input ->
                            beginPublish()
                            ChatBackupDocuments.openNew { resolver.openOutputStream(uri, it) }.use { output ->
                                check(input.copyTo(output, 65536) == staged.length())
                            }
                        }
                    } finally {
                        staged.delete()
                    }
                }
            }
            password.fill('\u0000')
            AndroidUtilities.runOnUIThread { finish(result.isSuccess, missing, result.exceptionOrNull() as? ChatBackupSpace.Shortage) }
        }
    }

    private fun await(latch: CountDownLatch, media: Boolean = false) {
        // entiny: the media queue times out each stalled file and tracks progress on slow transfers.
        var polls = 0
        while (media || polls++ < 1200) {
            active()
            if (latch.await(250, TimeUnit.MILLISECONDS)) {
                active()
                return
            }
        }
        error("Chat backup timeout")
    }

    private fun <T : Any> storage(read: (SQLiteDatabase) -> T): T {
        val latch = CountDownLatch(1)
        var value: T? = null
        AndroidUtilities.runOnUIThread {
            InuHooks.runSlotStorageAction(account, { ok ->
                if (!ok) value = null
                latch.countDown()
            }, generation) { _, db ->
                active()
                value = read(db)
            }
        }
        await(latch)
        return checkNotNull(value)
    }

    private fun report() {
        val status = "$index/${chats.size} · $count"
        AndroidUtilities.runOnUIThread { progress(status) }
    }

    private fun ChatBackupFile.Writer.history(id: Long) {
        var offset = 0
        while (true) {
            active()
            val request = TLRPC.TL_messages_getHistory().apply {
                peer = checkNotNull(controller.getInputPeer(id))
                offset_id = offset
                limit = 100
            }
            val latch = CountDownLatch(1)
            var page: TLRPC.messages_Messages? = null
            val token = network.sendRequest(request) { response, error ->
                if (error == null) page = response as? TLRPC.messages_Messages
                latch.countDown()
            }
            try {
                await(latch)
            } finally {
                if (latch.count != 0L) network.cancelRequest(token, true)
            }
            val data = checkNotNull(page)
            val batch = data.messages.filter { it.id > 0 && (offset == 0 || it.id < offset) }.distinctBy { it.id }
            if (batch.isEmpty()) break
            offset = batch.minOf { it.id }
            val rows = batch.filterNot { it is TLRPC.TL_messageEmpty }
            val media = attachments(id, rows, estimate != null)
            for (message in rows) {
                val item = media[message.id]
                val sender = message.from_id?.let { ExportPeers.peerId(it) } ?: if (message.out) owner else id
                val download = if (estimate != null && item != null && item.file == null) {
                    ChatExportHelper.mediaSizeBytes(message, item.kind).takeIf { it > 0 } ?: 1024L * 1024
                } else 0L
                row(Row(Kind.CURRENT, message.id, message.date.toLong(), sender.toString(), message.message.orEmpty(),
                    item?.entryName?.substringAfterLast('/').orEmpty()), item?.file, download)
                count++
            }
            report()
            if (offset == 1) break
            Thread.sleep(250)
        }
    }

    private fun attachments(id: Long, rows: List<TLRPC.Message>, estimate: Boolean): Map<Int, ExportItem> {
        if (rows.none { ChatExportHelper.kindOf(it)?.let(options::enabled) == true }) return emptyMap()
        val session = ExportSession(host, account, id)
        session.options = options
        session.collected.addAll(rows)
        val latch = CountDownLatch(1)
        var items: List<ExportItem>? = null
        AndroidUtilities.runOnUIThread {
            runCatching {
                active()
                ChatExportHelper.collectBackupMedia(session, estimate) {
                    items = it
                    latch.countDown()
                }
            }.onFailure { latch.countDown() }
        }
        try {
            await(latch, media = true)
            val result = checkNotNull(items)
            if (!estimate) missing += result.count { it.file == null }
            return result.associateBy { it.message.id }
        } finally {
            AndroidUtilities.runOnUIThread { ChatExportHelper.stopBackupMedia(session) }
        }
    }

    private fun ChatBackupFile.Writer.archive(id: Long) {
        for (kind in listOf(Kind.DELETED, Kind.REVISION)) {
            var key = ArchiveStore.PageKey()
            var after = 0L
            while (true) {
                active()
                val batch = storage { db ->
                    if (kind == Kind.DELETED) ArchiveStore.deletedMessagesInDialog(db, id, key, 100)
                    else ArchiveStore.backupRevisions(db, id, after)
                }
                if (batch.isEmpty()) break
                for (entry in batch) {
                    val message = entry.message ?: TLRPC.TL_message().apply { media = entry.media }
                    val selected = ChatExportHelper.kindOf(message)?.let(options::enabled) == true
                    val file = if (selected) entry.mediaPath?.let { File(it) }?.takeIf {
                        ArchiveMediaHelper.isUsable(it, message) &&
                            (ArchiveMediaHelper.isOwnedCopy(owner, it) || ArchiveMediaHelper.isTelegramMediaFile(it))
                    } else null
                    if (estimate == null && selected && file == null) missing++
                    row(Row(kind, entry.originalMessageId, entry.timestamp, entry.fromId.toString(),
                        entry.text, file?.name.orEmpty()), file)
                    count++
                }
                val last = batch.last()
                key = ArchiveStore.PageKey(last.timestamp, last.originalMessageId.toLong())
                after = last.rowId
                report()
            }
        }
    }
}
