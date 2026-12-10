package desu.inugram.helpers.download

import org.telegram.messenger.MessageObject
import org.telegram.tgnet.TLRPC

data class DownloadKey(val dialogId: Long, val messageId: Int)

class DownloadRecord(
    val dialogId: Long,
    val messageId: Int,
    val createdAt: Long,
    val category: DownloadCategory,
    var name: String,
    var size: Long,
    var status: Int = DownloadStatus.QUEUED,
    var attempts: Int = 0,
    var message: TLRPC.Message? = null,
) {
    // entiny: progress is runtime only, FileLoader owns the partial file and resumes it on its own
    @Volatile
    var downloaded: Long = 0L

    // entiny: runtime only, rebuilt from [message] after a restart
    var messageObject: MessageObject? = null
    var retryAt: Long = 0L

    val key: DownloadKey get() = DownloadKey(dialogId, messageId)
}
