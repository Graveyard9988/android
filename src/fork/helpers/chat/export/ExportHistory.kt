package desu.inugram.helpers.chat.export

import android.database.Cursor
import android.database.sqlite.SQLiteDatabase
import org.telegram.tgnet.SerializedData
import org.telegram.tgnet.TLRPC
import java.io.Closeable
import java.io.File
import java.io.RandomAccessFile

// Owned by the export queue. Keep only the index in SQLite so large messages
// never have to fit into an Android CursorWindow.
internal class ExportHistory(private val cache: File) : Closeable {
    private var index: File? = null
    private var database: SQLiteDatabase? = null
    private var rows: Cursor? = null
    private lateinit var data: RandomAccessFile
    var count = 0
        private set

    private fun open(): SQLiteDatabase {
        val file = File.createTempFile("export-", ".bin", cache)
        try {
            data = RandomAccessFile(file, "rw")
        } finally {
            // The open descriptor stays valid, even if the process dies mid-export
            // there is no named file containing message text to recover.
            check(file.delete())
        }
        val path = File.createTempFile("export-", ".db", cache)
        index = path
        val db = SQLiteDatabase.openOrCreateDatabase(path, null)
        database = db
        db.execSQL("CREATE TABLE history(seq INTEGER PRIMARY KEY, mid INTEGER UNIQUE, stamp INTEGER, pos INTEGER, size INTEGER)")
        db.execSQL("CREATE INDEX chronology ON history(stamp, seq)")
        return db
    }

    fun append(messages: List<TLRPC.Message>) {
        val db = database ?: open()
        db.beginTransaction()
        try {
            db.compileStatement("INSERT OR IGNORE INTO history(mid,stamp,pos,size) VALUES(?,?,?,?)").use { insert ->
                for (m in messages) {
                    if (m is TLRPC.TL_messageEmpty) continue
                    val stream = SerializedData()
                    val bytes = try {
                        m.serializeToStream(stream)
                        stream.toByteArray()
                    } finally {
                        stream.cleanup()
                    }
                    insert.bindLong(1, m.id.toLong())
                    insert.bindLong(2, m.date.toLong())
                    insert.bindLong(3, data.filePointer)
                    insert.bindLong(4, bytes.size.toLong())
                    if (insert.executeInsert() != -1L) {
                        data.write(bytes)
                        count++
                    }
                }
            }
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
    }

    fun nextPage(limit: Int): List<TLRPC.Message> {
        val db = database ?: return emptyList()
        val cursor = rows ?: db.rawQuery("SELECT pos,size,mid FROM history ORDER BY stamp,seq", null).also { rows = it }
        val page = ArrayList<TLRPC.Message>(limit)
        while (page.size < limit && cursor.moveToNext()) {
            data.seek(cursor.getLong(0))
            val bytes = ByteArray(cursor.getInt(1))
            data.readFully(bytes)
            val stream = SerializedData(bytes)
            try {
                val m = checkNotNull(TLRPC.Message.TLdeserialize(stream, stream.readInt32(true), true))
                check(m.id == cursor.getInt(2))
                page.add(m)
            } finally {
                stream.cleanup()
            }
        }
        return page
    }

    override fun close() {
        try {
            rows?.close()
        } finally {
            try {
                database?.close()
            } finally {
                if (::data.isInitialized) data.close()
                index?.let { SQLiteDatabase.deleteDatabase(it) }
            }
        }
    }
}
