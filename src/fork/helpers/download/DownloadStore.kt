package desu.inugram.helpers.download

import android.util.Log
import desu.inugram.helpers.exec
import org.telegram.SQLite.SQLiteCursor
import org.telegram.messenger.AndroidUtilities
import org.telegram.messenger.MessagesStorage
import org.telegram.tgnet.NativeByteBuffer
import org.telegram.tgnet.TLRPC

// entiny: rows live in the per-account MessagesStorage database (see EntinyDatabase), so every call runs on its storage queue
object DownloadStore {
    private const val TAG = "DownloadStore"

    fun loadAll(account: Int, onLoaded: (List<DownloadRecord>) -> Unit) {
        val storage = MessagesStorage.getInstance(account)
        storage.storageQueue.postRunnable {
            val result = ArrayList<DownloadRecord>()
            try {
                val cursor = storage.database.queryFinalized(
                    "SELECT dialog_id, msg_id, status, attempts, created_at, name, size, category, message FROM inu_download_queue ORDER BY created_at, rowid"
                )
                try {
                    while (cursor.next()) {
                        val dialogId = cursor.longValue(0)
                        val message = readMessage(cursor, 8)?.also { it.dialog_id = dialogId }
                        result.add(
                            DownloadRecord(
                                dialogId = dialogId,
                                messageId = cursor.intValue(1),
                                createdAt = cursor.longValue(4),
                                category = DownloadCategory.fromId(cursor.intValue(7)),
                                name = if (cursor.isNull(5)) "" else cursor.stringValue(5),
                                size = cursor.longValue(6),
                                status = DownloadQueueLogic.statusAfterRestart(cursor.intValue(2)),
                                attempts = cursor.intValue(3),
                                message = message,
                            )
                        )
                    }
                } finally {
                    cursor.dispose()
                }
            } catch (e: Throwable) {
                Log.e(TAG, "loadAll failed", e)
            }
            AndroidUtilities.runOnUIThread { onLoaded(result) }
        }
    }

    fun upsert(account: Int, record: DownloadRecord) {
        // entiny: snapshot on the caller thread, the record keeps changing while the storage queue is busy
        val dialogId = record.dialogId
        val messageId = record.messageId
        val status = record.status
        val attempts = record.attempts
        val createdAt = record.createdAt
        val name = record.name
        val size = record.size
        val category = record.category.id
        val message = record.message
        val storage = MessagesStorage.getInstance(account)
        storage.storageQueue.postRunnable {
            try {
                val query = storage.database.executeFast(
                    "INSERT OR REPLACE INTO inu_download_queue(dialog_id, msg_id, status, attempts, created_at, name, size, category, message) VALUES(?, ?, ?, ?, ?, ?, ?, ?, ?)"
                )
                try {
                    query.bindLong(1, dialogId)
                    query.bindInteger(2, messageId)
                    query.bindInteger(3, status)
                    query.bindInteger(4, attempts)
                    query.bindLong(5, createdAt)
                    query.bindString(6, name)
                    query.bindLong(7, size)
                    query.bindInteger(8, category)
                    if (message != null) query.bindTlObject(9, message) else query.bindNull(9)
                    query.step()
                } finally {
                    query.dispose()
                }
            } catch (e: Throwable) {
                Log.e(TAG, "upsert failed", e)
            }
        }
    }

    fun delete(account: Int, keys: Collection<DownloadKey>) {
        if (keys.isEmpty()) return
        val snapshot = ArrayList(keys)
        val storage = MessagesStorage.getInstance(account)
        storage.storageQueue.postRunnable {
            try {
                for (key in snapshot) {
                    storage.database.exec("DELETE FROM inu_download_queue WHERE dialog_id = ${key.dialogId} AND msg_id = ${key.messageId}")
                }
            } catch (e: Throwable) {
                Log.e(TAG, "delete failed", e)
            }
        }
    }

    private fun readMessage(cursor: SQLiteCursor, column: Int): TLRPC.Message? {
        if (cursor.isNull(column)) return null
        val data: NativeByteBuffer = try {
            cursor.byteBufferValue(column)
        } catch (e: Throwable) {
            null
        } ?: return null
        return try {
            TLRPC.Message.TLdeserialize(data, data.readInt32(false), false)
        } catch (e: Throwable) {
            Log.e(TAG, "message blob unreadable", e)
            null
        } finally {
            data.reuse()
        }
    }
}
