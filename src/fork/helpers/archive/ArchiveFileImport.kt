package desu.inugram.helpers.archive

import android.database.Cursor
import android.content.Intent
import android.database.sqlite.SQLiteDatabase
import android.net.Uri
import android.util.Base64
import android.util.JsonReader
import android.util.JsonToken
import android.util.MalformedJsonException
import desu.inugram.helpers.archive.AyuMediaImport.Companion.blob
import desu.inugram.helpers.archive.AyuMediaImport.Companion.string
import desu.inugram.helpers.archive.EditHistoryHelper.EditEntry
import org.telegram.messenger.AndroidUtilities
import org.telegram.messenger.ApplicationLoader
import org.telegram.messenger.DialogObject
import org.telegram.messenger.FileLog
import org.telegram.messenger.LocaleController
import org.telegram.messenger.MessagesController
import org.telegram.messenger.R
import org.telegram.messenger.Utilities
import org.telegram.tgnet.NativeByteBuffer
import org.telegram.tgnet.TLRPC
import org.telegram.ui.ActionBar.AlertDialog
import org.telegram.ui.ActionBar.BaseFragment
import org.telegram.ui.Components.BulletinFactory
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.util.zip.ZipException
import java.util.zip.ZipFile

// entiny: a plain JSON restores text only
object ArchiveFileImport {
    private const val BATCH = 500
    const val REQUEST_FOLDER = 31004
    private data class Pending(val file: File, val account: Int, val userId: Long) {
        fun matches(fragment: BaseFragment) = fragment.currentAccount == account &&
            userId != 0L && ArchiveDatabase.signedInUser(account) == userId
    }

    private val waiting = java.util.IdentityHashMap<BaseFragment, Pending>()

    fun cancelFolder(fragment: BaseFragment) {
        waiting.remove(fragment)?.let { discard(it.file) }
    }
    private const val SQLITE_HEADER = "SQLite format 3"
    private const val ZIP_HEADER = "PK"
    private val TABLES = listOf("DeletedMessage" to false, "EditedMessage" to true)

    private data class Row(
        val edit: Boolean, val dialogId: Long, val msgId: Int, val fromId: Long, val date: Int,
        val text: String, val entities: ArrayList<TLRPC.MessageEntity>?,
        val message: TLRPC.Message? = null, val media: TLRPC.MessageMedia? = null,
        val key: String? = null, val entry: String? = null,
        val source: ImportFile? = null,
    )

    private class OtherAccount : Exception()

    private class Importer(private val account: Int, val ownUserId: Long) {
        private val pending = ArrayList<Row>(BATCH)
        var deleted = 0
        var edits = 0
        var foreign = 0
        var own = 0
        var skippedFiles = false
        var missingFiles = 0
        var zip: ZipFile? = null
        var bundled = false

        fun add(row: Row) {
            // entiny: an empty bubble tells nothing, and secret chat ids mean nothing on another install
            // entiny: our zip keeps revisions that had neither text nor media
            val empty = row.text.isEmpty() && row.message == null && row.media == null && !(row.edit && (zip != null || bundled))
            if (empty || row.msgId == 0 || row.dialogId == 0L || DialogObject.isEncryptedDialog(row.dialogId)) return
            own++
            pending.add(row)
            if (pending.size >= BATCH) flush()
        }

        fun flush() {
            if (pending.isEmpty()) return
            // entiny: the deletion time is now, or the age cleanup would drop old messages right away
            val now = (System.currentTimeMillis() / 1000L).toInt()
            // entiny: files are copied outside the database lock, stock storage waits on it
            check(ArchiveDatabase.signedInUser(account) == ownUserId)
            val files = pending.map { row -> stage(row) }
            val added = ArrayList<Pair<Row, String?>>()
            ArchiveDatabase.write(account) { archive ->
                check(archive.userId == ownUserId) { "Account changed during import" }
                pending.forEachIndexed { index, row ->
                    // entiny: a file that ends up unused has a row, so the next sweep removes it
                    val key = files[index]?.let { file -> row.key!!.also { ArchiveFiles.keepImported(archive.db, it, file) } }
                    if (row.edit) {
                        val entry = EditEntry(row.date.toLong(), row.text, entities = row.entities, media = row.media, fromId = row.fromId)
                        if (ArchiveStore.saveEditHistory(archive, row.dialogId, row.msgId, entry, key)) {
                            edits++
                            added.add(row to key)
                        } else if (key != null && ArchiveStore.attachImportedEdit(archive, row.dialogId, row.msgId, row.date, row.text, row.media, key)) {
                            edits++
                            added.add(row to key)
                        }
                    } else if (!ArchiveStore.isDeletedMessageArchived(archive, row.dialogId, row.msgId)) {
                        ArchiveStore.saveDeletedMessage(
                            archive, row.dialogId, row.msgId, row.fromId, row.text, row.date, now, key, row.message ?: message(row),
                        )
                        deleted++
                        added.add(row to key)
                    } else if (key != null && ArchiveStore.attachImported(archive, row.dialogId, row.msgId, row.message ?: message(row), key)) {
                        deleted++
                        added.add(row to key)
                    }
                }
            }
            // entiny: the chat marks come from an in-memory index, not from the table
            for ((row, key) in added) {
                if (row.edit) {
                    ArchiveCache.rememberEdit(account, row.dialogId, row.msgId)
                    continue
                }
                ArchiveCache.rememberKept(account, row.dialogId, row.msgId, now.toLong())
                if (key != null) ArchiveCache.rememberFile(account, row.dialogId, row.msgId, key)
            }
            pending.clear()
        }

        private fun stage(row: Row): File? {
            val key = row.key ?: return null
            val source = row.source ?: zip?.let { zip ->
                row.entry?.let { zip.getEntry(it) }?.let { entry -> ImportFile(entry.size) { zip.getInputStream(entry) } }
            } ?: return null
            return ArchiveFiles.stageImport(key, source.size, source.open).also { if (it == null) skippedFiles = true }
        }

        fun message(row: Row): TLRPC.Message = TLRPC.TL_message().also {
            val controller = MessagesController.getInstance(account)
            it.id = row.msgId
            it.dialog_id = row.dialogId
            it.peer_id = controller.getPeer(row.dialogId)
            if (row.fromId != 0L) {
                it.from_id = controller.getPeer(row.fromId)
                it.flags = it.flags or 256
            }
            it.out = row.fromId == ownUserId
            it.date = row.date
            it.message = row.text
            if (!row.entities.isNullOrEmpty()) {
                it.entities = row.entities
                it.flags = it.flags or 128
            }
        }
    }

    fun import(fragment: BaseFragment, uri: Uri, done: () -> Unit) {
        if (fragment.parentActivity == null) return
        val account = fragment.currentAccount
        val userId = ArchiveDatabase.signedInUser(account)
        if (userId == 0L) return
        val progress = spinner(fragment) ?: return
        Utilities.globalQueue.postRunnable {
            val file = File(ApplicationLoader.applicationContext.cacheDir, "archive-import-${java.util.UUID.randomUUID()}")
            val pending = Pending(file, account, userId)
            val result = runCatching {
                ApplicationLoader.applicationContext.contentResolver.openInputStream(uri)!!.use { input ->
                    file.outputStream().use { AyuBundle.copyInput(input, it, file.parentFile!!) }
                }
                hasHeader(file, SQLITE_HEADER) && needsFolder(file)
            }.onFailure { FileLog.e(it) }
            AndroidUtilities.runOnUIThread {
                runCatching { progress.dismiss() }
                when {
                    result.isFailure || !pending.matches(fragment) -> {
                        discard(file)
                        if (fragment.parentActivity != null) BulletinFactory.of(fragment)
                            .createErrorBulletin(LocaleController.getString(R.string.ErrorOccurred)).show()
                    }
                    result.getOrThrow() -> askFolder(fragment, pending, done)
                    else -> run(fragment, pending, null, done)
                }
            }
        }
    }

    fun onFolder(fragment: BaseFragment, tree: Uri?, done: () -> Unit) {
        val pending = waiting.remove(fragment) ?: return
        if (tree == null) discard(pending.file) else run(fragment, pending, tree, done)
    }

    private fun discard(file: File) {
        SQLiteDatabase.deleteDatabase(file)
    }

    private fun spinner(fragment: BaseFragment): AlertDialog? {
        val activity = fragment.parentActivity ?: return null
        val progress = AlertDialog(activity, AlertDialog.ALERT_TYPE_SPINNER, fragment.resourceProvider)
        progress.setCanCancel(false)
        progress.show()
        return progress
    }

    private fun askFolder(fragment: BaseFragment, pending: Pending, done: () -> Unit) {
        val file = pending.file
        val activity = fragment.parentActivity ?: return discard(file)
        val builder = AlertDialog.Builder(activity, fragment.resourceProvider)
            .setTitle(LocaleController.getString(R.string.InuImportArchive))
            .setMessage(LocaleController.getString(R.string.InuImportArchiveMedia))
            .setPositiveButton(LocaleController.getString(R.string.InuImportArchiveChooseFolder)) { _, _ ->
                waiting.put(fragment, pending)?.let { discard(it.file) }
                runCatching { fragment.startActivityForResult(Intent(Intent.ACTION_OPEN_DOCUMENT_TREE), REQUEST_FOLDER) }.onFailure {
                    FileLog.e(it)
                    cancelFolder(fragment)
                    BulletinFactory.of(fragment).createErrorBulletin(LocaleController.getString(R.string.ErrorOccurred)).show()
                }
            }
            .setNegativeButton(LocaleController.getString(R.string.InuImportArchiveTextOnly)) { _, _ -> run(fragment, pending, null, done) }
        val dialog = builder.create()
        dialog.setOnCancelListener { discard(file) }
        if (fragment.showDialog(dialog) == null) discard(file)
    }

    private fun needsFolder(file: File): Boolean = SQLiteDatabase.openDatabase(file.path, null, SQLiteDatabase.OPEN_READONLY).use { db ->
        TABLES.any { (table, _) ->
            runCatching {
                db.rawQuery("SELECT mediaPath FROM $table WHERE mediaPath != ''", null).use { row ->
                    generateSequence { if (row.moveToNext()) row.getString(0) else null }.any { AyuMediaImport.direct(it) == null }
                }
            }.getOrDefault(false)
        }
    }

    private fun run(fragment: BaseFragment, pending: Pending, tree: Uri?, done: () -> Unit) {
        val (file, account, userId) = pending
        if (!pending.matches(fragment)) return discard(file)
        val progress = spinner(fragment) ?: return discard(file)
        // entiny: the media queue, no sweep or eviction runs beside an import
        ArchiveFiles.post {
            val importer = Importer(account, userId)
            val result = runCatching {
                when {
                    hasHeader(file, SQLITE_HEADER) -> readDatabase(file, importer, AyuMediaImport(tree?.let { AyuMediaImport.index(it) }.orEmpty()), tree != null)
                    hasHeader(file, ZIP_HEADER) -> readZip(file, importer)
                    else -> readJson(file.inputStream(), importer)
                }
                importer.flush()
            }.onFailure { FileLog.e(it) }
            ArchiveFiles.sweepSoon()
            discard(file)
            AndroidUtilities.runOnUIThread {
                runCatching { progress.dismiss() }
                if (pending.matches(fragment)) {
                    report(fragment, importer, result.exceptionOrNull())
                    done()
                }
            }
        }
    }

    private fun report(fragment: BaseFragment, importer: Importer, error: Throwable?) {
        if (fragment.parentActivity == null) return
        val factory = BulletinFactory.of(fragment)
        val added = importer.deleted + importer.edits
        when {
            error is OtherAccount || (error == null && importer.own == 0 && importer.foreign > 0) ->
                factory.createErrorBulletin(LocaleController.getString(R.string.InuImportArchiveOtherAccount))
            error is ArchiveException -> factory.createErrorBulletin(LocaleController.getString(R.string.ErrorOccurred))
            error is IOException && error !is ZipException && error !is MalformedJsonException ->
                factory.createErrorBulletin(LocaleController.getString(R.string.ErrorOccurred))
            error != null -> factory.createErrorBulletin(LocaleController.getString(R.string.InuImportArchiveFailed))
            added == 0 && importer.missingFiles > 0 -> factory.createErrorBulletin(
                LocaleController.formatString(R.string.InuImportArchiveMissing, importer.missingFiles),
            )
            added == 0 -> factory.createErrorBulletin(LocaleController.getString(
                if (importer.skippedFiles) R.string.InuArchiveMediaRefused else R.string.InuImportArchiveNothing,
            ))
            importer.skippedFiles -> factory.createSimpleBulletin(
                R.raw.info, LocaleController.formatString(R.string.InuImportArchiveDone, importer.deleted, importer.edits),
                LocaleController.getString(R.string.InuArchiveMediaRefused),
            )
            importer.missingFiles > 0 -> factory.createSimpleBulletin(
                R.raw.info, LocaleController.formatString(R.string.InuImportArchiveDone, importer.deleted, importer.edits),
                LocaleController.formatString(R.string.InuImportArchiveMissing, importer.missingFiles),
            )
            else -> factory.createSimpleBulletin(
                R.raw.done, LocaleController.formatString(R.string.InuImportArchiveDone, importer.deleted, importer.edits),
            )
        }.show()
    }

    private fun hasHeader(file: File, expected: String): Boolean = file.inputStream().use { input ->
        val header = ByteArray(expected.length)
        input.read(header) == header.size && String(header, Charsets.US_ASCII) == expected
    }

    private fun readZip(file: File, importer: Importer) = ZipFile(file).use { zip ->
        val index = zip.getEntry(ArchiveFiles.EXPORT_INDEX)
        if (index != null) {
            importer.zip = zip
            readJson(zip.getInputStream(index), importer)
            importer.flush()
        } else {
            AyuBundle.read(zip, file.parentFile!!) { db, entries ->
                require(hasHeader(db, SQLITE_HEADER))
                val files = entries.mapValues { (_, entry) ->
                    ImportFile(entry.size, entry.crc) { AyuBundle.openMedia(zip, entry) }
                }
                importer.bundled = true
                readDatabase(db, importer, AyuMediaImport(files, bundled = true), true)
                importer.flush()
            }
        }
    }

    private fun readJson(input: InputStream, importer: Importer) {
        var recognised = false
        JsonReader(input.bufferedReader()).use { json ->
            json.beginObject()
            while (json.hasNext()) {
                when (val name = json.nextName()) {
                    "user_id" -> if (json.nextLong() != importer.ownUserId) throw OtherAccount()
                    "deleted", "edits" -> {
                        recognised = true
                        json.beginArray()
                        while (json.hasNext()) importer.add(readRow(json, name == "edits"))
                        json.endArray()
                    }
                    else -> json.skipValue()
                }
            }
            json.endObject()
        }
        require(recognised) { "Not a message archive" }
    }

    private fun readRow(json: JsonReader, edit: Boolean): Row {
        var dialogId = 0L
        var msgId = 0
        var fromId = 0L
        var date = 0
        var text = ""
        var key: String? = null
        var entry: String? = null
        var message: TLRPC.Message? = null
        var media: TLRPC.MessageMedia? = null
        var entities: ArrayList<TLRPC.MessageEntity>? = null
        json.beginObject()
        while (json.hasNext()) {
            val name = json.nextName()
            if (json.peek() == JsonToken.NULL) {
                json.nextNull()
                continue
            }
            when (name) {
                "dialog_id" -> dialogId = json.nextLong()
                "msg_id" -> msgId = json.nextInt()
                "from_id" -> fromId = json.nextLong()
                "date" -> date = json.nextInt()
                "text" -> text = json.nextString()
                "key" -> key = json.nextString()
                "file" -> entry = json.nextString()
                "message" -> message = readTl(json.nextString()) { TLRPC.Message.TLdeserialize(it, it.readInt32(false), false) }
                "entities" -> entities = readTl(json.nextString()) { TLRPC.TL_textWithEntities.TLdeserialize(it, it.readInt32(false), false)?.entities }
                "media" -> media = readTl(json.nextString()) { TLRPC.MessageMedia.TLdeserialize(it, it.readInt32(false), false) }
                else -> json.skipValue()
            }
        }
        json.endObject()
        message?.let {
            it.id = msgId
            it.dialog_id = dialogId
            // entiny: a local path out of a foreign file must never be opened or shared
            it.attachPath = ""
        }
        return Row(edit, dialogId, msgId, fromId, date, text, entities, message, media, key, entry)
    }

    private fun <T> readTl(base64: String, reader: (NativeByteBuffer) -> T?): T? =
        runCatching { Base64.decode(base64, Base64.DEFAULT) }.onFailure { FileLog.e(it) }.getOrNull()?.let { AyuMediaImport.readTl(it, reader) }

    private fun readDatabase(file: File, importer: Importer, media: AyuMediaImport, countMissing: Boolean) {
        SQLiteDatabase.openDatabase(file.path, null, SQLiteDatabase.OPEN_READONLY).use { db ->
            val tables = TABLES.filter { (table, _) ->
                db.rawQuery("SELECT 1 FROM sqlite_master WHERE type = 'table' AND name = ?", arrayOf(table)).use { it.moveToFirst() }
            }
            require(tables.isNotEmpty()) { "Not a message database" }
            db.rawQuery("PRAGMA quick_check(1)", null).use { check(it.moveToFirst() && it.getString(0) == "ok") }
            for ((table, _) in tables) {
                db.rawQuery("SELECT userId, dialogId, messageId FROM $table LIMIT 0", null).use { it.moveToFirst() }
            }
            for ((table, edit) in tables) {
                db.rawQuery("SELECT * FROM $table", null).use { row ->
                    while (row.moveToNext()) {
                        if (row.long("userId") != importer.ownUserId) {
                            importer.foreign++
                            continue
                        }
                        val messageId = row.long("messageId")
                        if (messageId == 0L || messageId.toInt().toLong() != messageId) continue
                        val editDate = if (edit) row.long("editDate").toInt() else 0
                        val date = if (editDate > 0) editDate else row.long("date").toInt()
                        val found = media.read(row, date)
                        if (countMissing && found.missing) importer.missingFiles++
                        val parsed = Row(
                            edit, row.long("dialogId"), messageId.toInt(), row.long("fromId"), date,
                            row.string("text"), readEntities(row.blob("textEntities")),
                            media = found.media, key = found.key, source = found.file,
                        )
                        val message = if (edit || (found.media == null && parsed.text.isEmpty())) null else importer.message(parsed).also {
                            if (found.media != null) {
                                it.media = found.media
                                it.flags = it.flags or 512
                            }
                            it.grouped_id = row.long("groupedId")
                            if (it.grouped_id != 0L) it.flags = it.flags or 131072
                            it.views = row.long("views").toInt()
                            if (it.views > 0) it.flags = it.flags or 1024
                        }
                        importer.add(if (message == null) parsed else parsed.copy(message = message))
                    }
                }
            }
        }
    }

    private fun Cursor.long(column: String): Long = getColumnIndex(column).let { if (it < 0) 0L else getLong(it) }

    private fun readEntities(bytes: ByteArray?): ArrayList<TLRPC.MessageEntity>? =
        bytes?.let { AyuMediaImport.readAll(it) { data -> TLRPC.MessageEntity.TLdeserialize(data, data.readInt32(false), false) } }
}
