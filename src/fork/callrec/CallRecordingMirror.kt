package desu.inugram.callrec

import android.content.Intent
import android.net.Uri
import android.provider.DocumentsContract
import desu.inugram.InuConfig
import org.telegram.messenger.ApplicationLoader
import org.telegram.messenger.FileLog
import java.io.File
import java.io.FileInputStream

object CallRecordingMirror {
    private const val FLAGS = Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION
    private val ours = Regex(" \\d{4}-\\d{2}-\\d{2} \\d{2}\\.\\d{2}( \\d+)?( \\(\\d+\\))?\\.(m4a|mp4|ogg)$")

    private val resolver get() = ApplicationLoader.applicationContext.contentResolver

    private fun tree(): Uri? = InuConfig.CALL_REC_COPY_FOLDER.value.takeIf { it.isNotEmpty() }?.let { Uri.parse(it) }

    fun isSet(): Boolean = tree() != null

    fun label(): String {
        val uri = tree() ?: return ""
        return try {
            val id = DocumentsContract.getTreeDocumentId(uri)
            id.substringAfter(':', id).ifEmpty { id }
        } catch (e: Exception) {
            uri.lastPathSegment ?: uri.toString()
        }
    }

    fun choose(uri: Uri): Boolean {
        try {
            resolver.takePersistableUriPermission(uri, FLAGS)
        } catch (e: Exception) {
            FileLog.e(e)
            return false
        }
        val old = tree()
        if (old != null && old != uri) release(old)
        InuConfig.CALL_REC_COPY_FOLDER.value = uri.toString()
        return true
    }

    fun clear() {
        tree()?.let { release(it) }
        InuConfig.CALL_REC_COPY_FOLDER.value = ""
    }

    private fun release(uri: Uri) {
        try {
            resolver.releasePersistableUriPermission(uri, FLAGS)
        } catch (ignored: Exception) {
        }
    }

    fun copy(file: File): Boolean {
        val tree = tree() ?: return true
        var doc: Uri? = null
        try {
            val parent = DocumentsContract.buildDocumentUriUsingTree(tree, DocumentsContract.getTreeDocumentId(tree))
            doc = DocumentsContract.createDocument(resolver, parent, CallRecordingStorage.mimeOf(file), file.name) ?: return false
            val out = resolver.openOutputStream(doc)
            if (out == null) {
                discard(doc)
                return false
            }
            out.use { sink -> FileInputStream(file).use { it.copyTo(sink) } }
            return true
        } catch (e: Exception) {
            FileLog.e(e)
            // entiny: a failed copy would otherwise leave a truncated recording in the user's folder
            doc?.let { discard(it) }
            return false
        }
    }

    private fun discard(doc: Uri) {
        try {
            DocumentsContract.deleteDocument(resolver, doc)
        } catch (ignored: Exception) {
        }
    }

    fun prune(cutoffMs: Long) {
        val tree = tree() ?: return
        try {
            val children = DocumentsContract.buildChildDocumentsUriUsingTree(tree, DocumentsContract.getTreeDocumentId(tree))
            val projection = arrayOf(
                DocumentsContract.Document.COLUMN_DOCUMENT_ID,
                DocumentsContract.Document.COLUMN_DISPLAY_NAME,
                DocumentsContract.Document.COLUMN_LAST_MODIFIED,
            )
            val stale = ArrayList<String>()
            resolver.query(children, projection, null, null, null)?.use { cursor ->
                while (cursor.moveToNext()) {
                    val name = cursor.getString(1) ?: continue
                    val modified = cursor.getLong(2)
                    if (modified in 1 until cutoffMs && ours.containsMatchIn(name)) stale.add(cursor.getString(0))
                }
            }
            for (id in stale) {
                DocumentsContract.deleteDocument(resolver, DocumentsContract.buildDocumentUriUsingTree(tree, id))
            }
            if (stale.isNotEmpty()) FileLog.d("CallRecording: pruned ${stale.size} copies in the picked folder")
        } catch (e: Exception) {
            FileLog.e(e)
        }
    }
}
