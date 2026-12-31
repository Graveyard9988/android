package desu.inugram.helpers.archive

import android.content.ContentValues
import android.database.sqlite.SQLiteDatabase
import org.telegram.tgnet.SerializedData
import org.telegram.tgnet.TLObject
import org.telegram.tgnet.TLRPC
import java.io.File

internal class AyuExport(private val db: SQLiteDatabase, private val owner: Long) {
    init {
        for (table in listOf("DeletedMessage", "EditedMessage")) {
            db.execSQL("""
                CREATE TABLE IF NOT EXISTS $table (fakeId INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, userId INTEGER NOT
                NULL, dialogId INTEGER NOT NULL, groupedId INTEGER NOT NULL, peerId INTEGER NOT NULL, fromId INTEGER NOT
                NULL, topicId INTEGER NOT NULL, messageId INTEGER NOT NULL, date INTEGER NOT NULL, flags INTEGER NOT
                NULL, editDate INTEGER NOT NULL, views INTEGER NOT NULL, fwdFlags INTEGER NOT NULL, fwdFromId INTEGER
                NOT NULL, fwdName TEXT, fwdDate INTEGER NOT NULL, fwdPostAuthor TEXT, replyFlags INTEGER NOT NULL,
                replyMessageId INTEGER NOT NULL, replyPeerId INTEGER NOT NULL, replyTopId INTEGER NOT NULL,
                replyForumTopic INTEGER NOT NULL, entityCreateDate INTEGER NOT NULL, text TEXT, textEntities BLOB,
                mediaPath TEXT, hqThumbPath TEXT, documentType INTEGER NOT NULL, documentSerialized BLOB,
                thumbsSerialized BLOB, documentAttributesSerialized BLOB, mimeType TEXT)
            """)
        }
        db.execSQL("""
                CREATE TABLE IF NOT EXISTS DeletedMessageReaction (fakeReactionId INTEGER PRIMARY KEY AUTOINCREMENT NOT
                NULL, deletedMessageId INTEGER NOT NULL, emoticon TEXT, documentId INTEGER NOT NULL, isCustom INTEGER
                NOT NULL, count INTEGER NOT NULL, selfSelected INTEGER NOT NULL)
            """)
        db.version = 21
    }

    fun insert(
        edit: Boolean, dialog: Long, id: Int, date: Int, text: String, sender: Long, path: String?,
        message: TLRPC.Message?, entities: List<TLRPC.MessageEntity>?, media: TLRPC.MessageMedia?,
    ) {
        val doc = media?.document
        val kind = when {
            media == null || media is TLRPC.TL_messageMediaEmpty -> 0
            media is TLRPC.TL_messageMediaPhoto -> 1
            media is TLRPC.TL_messageMediaWebPage -> 4
            media is TLRPC.TL_messageMediaStory -> 5
            doc?.attributes?.any { it is TLRPC.TL_documentAttributeSticker } == true -> 2
            else -> 3
        }
        val values = ContentValues().apply {
            for (column in ZERO_COLUMNS) put(column, 0L)
            put("userId", owner)
            put("dialogId", dialog)
            put("peerId", dialog)
            put("messageId", id)
            put("fromId", sender)
            put("date", date)
            put("entityCreateDate", date)
            put("editDate", if (edit) date else message?.edit_date ?: 0)
            put("groupedId", message?.grouped_id ?: 0L)
            put("views", message?.views ?: 0)
            put("text", text)
            put("textEntities", encode(entities))
            put("mediaPath", path)
            put("documentType", kind)
            put("mimeType", doc?.mime_type)
            put("documentSerialized", encode(listOfNotNull(media)))
            put("documentAttributesSerialized", encode(doc?.attributes))
            put("thumbsSerialized", encode(doc?.thumbs))
        }
        db.insertOrThrow(if (edit) "EditedMessage" else "DeletedMessage", null, values)
    }

    private fun encode(items: List<TLObject>?): ByteArray? {
        if (items.isNullOrEmpty()) return null
        val data = SerializedData(items.sumOf { it.objectSize })
        return try {
            items.forEach { it.serializeToStream(data) }
            data.toByteArray()
        } finally {
            data.cleanup()
        }
    }

    companion object {
        private val ZERO_COLUMNS = "topicId flags fwdFlags fwdFromId fwdDate replyFlags replyMessageId replyPeerId replyTopId replyForumTopic".split(' ')

        fun attachment(index: Int, path: String): String {
            val ext = File(path).extension.takeIf { s ->
                s.length in 1..10 && s.all { it in 'a'..'z' || it in 'A'..'Z' || it in '0'..'9' }
            }
            return "media/attachment@$index" + if (ext == null) "" else ".$ext"
        }
    }
}
