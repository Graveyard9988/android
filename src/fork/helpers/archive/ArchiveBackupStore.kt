package desu.inugram.helpers.archive

import desu.inugram.helpers.savepoint
import desu.inugram.helpers.useCursor
import java.io.File
import java.nio.ByteBuffer
import org.telegram.SQLite.SQLiteDatabase
import org.telegram.SQLite.SQLitePreparedStatement

internal object ArchiveBackupStore {
    fun export(db: SQLiteDatabase, file: File, owner: Long, cipher: ArchiveCipher? = null, progress: (Int, Int) -> Unit) {
        val total = checkNotNull(db.executeInt(
            "SELECT (SELECT count(*) FROM inu_deleted_messages) + (SELECT count(*) FROM inu_edit_history)"
        ))
        var count = 0
        file.outputStream().use { raw ->
            ArchiveBackupFile.write(cipher?.output(raw) ?: raw, owner, total) { emit ->
                for (edited in listOf(false, true)) {
                    val columns = if (edited) "archived_at, entities, media FROM inu_edit_history ORDER BY id"
                        else "deleted_at, message, NULL FROM inu_deleted_messages"
                    db.queryFinalized("SELECT dialog_id, msg_id, from_id, date, text, $columns").useCursor { c ->
                        while (c.next()) {
                            progress(count++, total)
                            emit(ArchiveBackupFile.Row(edited, c.longValue(0), c.intValue(1), c.longValue(2),
                                c.intValue(3), if (c.isNull(5)) c.longValue(3) else c.longValue(5),
                                c.stringValue(4).orEmpty(), if (c.isNull(6)) null else c.byteArrayValue(6),
                                if (c.isNull(7)) null else c.byteArrayValue(7)))
                        }
                    }
                }
            }
        }
        progress(count, total)
    }

    private class Buffers {
        // entiny: SQLite binds direct buffers with SQLITE_STATIC, so keep them alive through step and reuse them.
        private val buffers = arrayOfNulls<ByteBuffer>(2)

        fun bind(statement: SQLitePreparedStatement, index: Int, bytes: ByteArray?) {
            if (bytes == null) return statement.bindNull(index)
            val slot = index - 7
            val buffer = buffers[slot]?.takeIf { it.capacity() >= bytes.size }
                ?: ByteBuffer.allocateDirect(bytes.size.coerceAtLeast(1)).also { buffers[slot] = it }
            buffer.clear()
            buffer.put(bytes)
            buffer.flip()
            statement.bindByteBuffer(index, buffer)
        }
    }

    fun restore(db: SQLiteDatabase, file: File, owner: Long, cipher: ArchiveCipher? = null, progress: (Int, Int) -> Unit, commit: () -> Unit) {
        db.savepoint {
            val deletedBuffers = Buffers()
            val editBuffers = Buffers()
            val deleted = db.executeFast("INSERT OR IGNORE INTO inu_deleted_messages " +
                "(dialog_id,msg_id,from_id,date,deleted_at,text,message) VALUES (?,?,?,?,?,?,?)")
            try {
                val edits = db.executeFast("INSERT INTO inu_edit_history " +
                    "(dialog_id,msg_id,from_id,date,archived_at,text,entities,media) " +
                    "SELECT ?1,?2,?3,?4,?5,?6,?7,?8 WHERE NOT EXISTS " +
                    "(SELECT 1 FROM inu_edit_history WHERE dialog_id=?1 AND msg_id=?2 AND date=?4)")
                try {
                    file.inputStream().use { raw ->
                        ArchiveBackupFile.read(cipher?.input(raw) ?: raw, owner) { row, count, total ->
                            progress(count, total)
                            val buffers = if (row.edited) editBuffers else deletedBuffers
                            with(if (row.edited) edits else deleted) {
                                requery()
                                bindNull(7)
                                if (row.edited) bindNull(8)
                                bindLong(1, row.dialog)
                                bindInteger(2, row.messageId)
                                bindLong(3, row.author)
                                bindInteger(4, row.date)
                                bindLong(5, row.saved)
                                bindString(6, row.text)
                                buffers.bind(this, 7, row.data)
                                if (row.edited) buffers.bind(this, 8, row.media)
                                check(step() == 1)
                            }
                        }
                    }
                    commit()
                } finally {
                    edits.dispose()
                }
            } finally {
                deleted.dispose()
            }
        }
    }
}
