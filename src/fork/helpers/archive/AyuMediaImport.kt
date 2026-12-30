package desu.inugram.helpers.archive

import android.database.Cursor
import android.graphics.BitmapFactory
import android.net.Uri
import android.os.Environment
import android.provider.DocumentsContract
import org.telegram.messenger.ApplicationLoader
import org.telegram.messenger.FileLog
import org.telegram.messenger.Utilities
import org.telegram.tgnet.NativeByteBuffer
import org.telegram.tgnet.TLRPC
import java.io.File
import java.io.InputStream

internal class ImportFile(val size: Long, val crc: Long? = null, val open: () -> InputStream)

// entiny: an AyuGram-family database only names its attachments, the files sit in that app's download folder
internal class AyuMediaImport(private val folder: Map<String, ImportFile>, private val bundled: Boolean = false) {
    class Result(val media: TLRPC.MessageMedia?, val key: String?, val file: ImportFile?, val missing: Boolean)

    fun read(row: Cursor, date: Int): Result {
        val path = row.string("mediaPath")
        val file = when {
            path.isEmpty() -> null
            bundled -> folder[File(path).name]
            else -> direct(path)?.let { found -> ImportFile(found.length()) { found.inputStream() } } ?: folder[File(path).name]
        }
        val stored = row.blob("documentSerialized")?.let { bytes -> readTl(bytes) { TLRPC.MessageMedia.TLdeserialize(it, it.readInt32(false), false) } }
        val name = File(path).name
        val media = stored ?: file?.let {
            when (row.getColumnIndex("documentType").let { column -> if (column < 0) 0 else row.getInt(column) }) {
                TYPE_PHOTO -> photo(name, date, it)
                TYPE_FILE, TYPE_STICKER -> document(row, name, date, it)
                else -> null
            }
        }
        val missing = path.isNotEmpty() && (file == null || file.size <= 0 || media == null)
        if (media == null || file == null || file.size <= 0) return Result(media, null, null, missing)
        val extension = name.substringAfterLast('.', "").take(10)
        val identity = identity(name, file)
        return Result(media, "ayu_${Utilities.MD5(identity)}" + if (extension.isEmpty()) "" else ".$extension", file, false)
    }

    private fun identity(name: String, file: ImportFile): String =
        if (bundled) "$name:${file.size}:${file.crc}" else name

    private fun idOf(name: String, file: ImportFile): Long = Utilities.MD5(identity(name, file)).take(15).toLong(16)

    private fun photo(name: String, date: Int, file: ImportFile): TLRPC.MessageMedia {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        // entiny: one unreadable file must not end the whole import
        runCatching { file.open().use { BitmapFactory.decodeStream(it, null, bounds) } }.onFailure { FileLog.e(it) }
        val id = idOf(name, file)
        val size = TLRPC.TL_photoSize().also {
            it.type = "y"
            it.w = bounds.outWidth.takeIf { width -> width > 0 } ?: 500
            it.h = bounds.outHeight.takeIf { height -> height > 0 } ?: 500
            it.size = file.size.toInt()
            // entiny: the same place stock rebuilds when it reads the photo back
            it.location = TLRPC.TL_fileLocationToBeDeprecated().also { location ->
                location.volume_id = -id
                location.local_id = 'y'.code
            }
        }
        return TLRPC.TL_messageMediaPhoto().also {
            it.flags = 1
            it.photo = TLRPC.TL_photo().also { photo ->
                photo.id = id
                photo.dc_id = 1
                photo.date = date
                photo.file_reference = ByteArray(0)
                photo.sizes.add(size)
            }
        }
    }

    private fun document(row: Cursor, name: String, date: Int, file: ImportFile): TLRPC.MessageMedia {
        val document = TLRPC.TL_document()
        document.id = idOf(name, file)
        document.dc_id = 1
        document.date = date
        document.size = file.size
        document.file_reference = ByteArray(0)
        document.mime_type = row.string("mimeType").ifEmpty { "application/octet-stream" }
        row.blob("documentAttributesSerialized")?.let { bytes ->
            readAll(bytes) { TLRPC.DocumentAttribute.TLdeserialize(it, it.readInt32(false), false) }.let(document.attributes::addAll)
        }
        if (document.attributes.none { it is TLRPC.TL_documentAttributeFilename }) {
            document.attributes.add(TLRPC.TL_documentAttributeFilename().also {
                // entiny: that family appends @ and a suffix to keep names apart
                val at = name.lastIndexOf('@')
                it.file_name = if (at < 0) name else name.substring(0, at) + name.substringAfterLast('.', "").let { e -> if (e.isEmpty()) "" else ".$e" }
            })
        }
        row.blob("thumbsSerialized")?.let { bytes ->
            // entiny: only thumbs that carry their own bytes survive the move to another app
            readAll(bytes) { TLRPC.PhotoSize.TLdeserialize(0L, 0L, 0L, it, it.readInt32(false), false) }
                .filterTo(document.thumbs) { (it.bytes?.size ?: 0) > 0 }
        }
        if (document.thumbs.isNotEmpty()) document.flags = document.flags or 1
        return TLRPC.TL_messageMediaDocument().also {
            it.flags = 1
            it.document = document
        }
    }

    companion object {
        private const val TYPE_PHOTO = 1
        private const val TYPE_STICKER = 2
        private const val TYPE_FILE = 3
        private const val ATTACHMENTS = "Saved Attachments"

        fun <T> readTl(bytes: ByteArray, reader: (NativeByteBuffer) -> T?): T? = withBuffer(bytes, reader)

        // entiny: that family stores lists back to back, with no vector header
        fun <T : Any> readAll(bytes: ByteArray, reader: (NativeByteBuffer) -> T?): ArrayList<T> {
            val out = ArrayList<T>()
            withBuffer(bytes) { data ->
                while (data.buffer.hasRemaining()) out.add(reader(data) ?: break)
            }
            return out
        }

        private fun <T> withBuffer(bytes: ByteArray, block: (NativeByteBuffer) -> T): T? {
            var data: NativeByteBuffer? = null
            return try {
                data = NativeByteBuffer(bytes.size)
                data.buffer.put(bytes)
                data.rewind()
                block(data)
            } catch (e: Exception) {
                FileLog.e(e)
                null
            } finally {
                data?.reuse()
            }
        }

        fun Cursor.string(column: String): String = getColumnIndex(column).let { if (it < 0) "" else getString(it).orEmpty() }

        fun Cursor.blob(column: String): ByteArray? = getColumnIndex(column).let { if (it < 0) null else getBlob(it) }?.takeIf { it.isNotEmpty() }

        // entiny: a path out of a foreign database must not reach into app folders, ours included
        fun direct(path: String): File? = runCatching {
            val file = File(path).canonicalFile
            val storage = Environment.getExternalStorageDirectory().canonicalPath
            file.takeIf { it.path.startsWith("$storage/") && !it.path.startsWith("$storage/Android/") && it.isFile && it.canRead() }
        }.getOrNull()

        // entiny: flat on purpose, a parent of the attachments folder is accepted too
        fun index(tree: Uri): Map<String, ImportFile> {
            val root = DocumentsContract.getTreeDocumentId(tree)
            val files = HashMap<String, ImportFile>()
            var attachments: String? = null
            list(tree, root) { id, name, size, type ->
                if (type == DocumentsContract.Document.MIME_TYPE_DIR) {
                    if (name == ATTACHMENTS) attachments = id
                } else files[name] = file(tree, id, size)
            }
            attachments?.let { folder -> list(tree, folder) { id, name, size, _ -> files[name] = file(tree, id, size) } }
            return files
        }

        private fun file(tree: Uri, id: String, size: Long) = ImportFile(size) {
            ApplicationLoader.applicationContext.contentResolver.openInputStream(DocumentsContract.buildDocumentUriUsingTree(tree, id))!!
        }

        private fun list(tree: Uri, parent: String, visit: (String, String, Long, String?) -> Unit) {
            val children = DocumentsContract.buildChildDocumentsUriUsingTree(tree, parent)
            val columns = arrayOf(
                DocumentsContract.Document.COLUMN_DOCUMENT_ID,
                DocumentsContract.Document.COLUMN_DISPLAY_NAME,
                DocumentsContract.Document.COLUMN_SIZE,
                DocumentsContract.Document.COLUMN_MIME_TYPE,
            )
            ApplicationLoader.applicationContext.contentResolver.query(children, columns, null, null, null)?.use { c ->
                while (c.moveToNext()) visit(c.getString(0), c.getString(1) ?: continue, c.getLong(2), c.getString(3))
            }
        }
    }
}
