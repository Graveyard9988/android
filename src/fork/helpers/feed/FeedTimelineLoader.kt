package desu.inugram.helpers.feed

import android.text.TextUtils
import androidx.collection.LongSparseArray
import org.telegram.SQLite.SQLiteCursor
import org.telegram.SQLite.SQLiteDatabase
import org.telegram.messenger.FileLog
import org.telegram.messenger.MessagesStorage
import org.telegram.messenger.UserConfig
import org.telegram.tgnet.TLRPC

internal class FeedTimelineLoader(private val currentAccount: Int) {

    @Volatile
    private var channelCacheEpoch = 0
    @Volatile
    private var channelSetCache: ChannelSet? = null

    private enum class Direction(val operator: String) {
        OLDER("<"),
        NEWER(">"),
    }

    class ChannelEnumeration(val configGeneration: Int, val cacheEpoch: Int) {
        var failed = false
        var hasChannels = false
        val included = ArrayList<ChannelSnapshot>()
        val channels = ArrayList<TLRPC.Chat>()
    }

    class ChannelSet(val sessionGen: Int, val configGen: Int, val includeArchived: Boolean) {
        var failed = false
        var hasChannels = false
        val includedRows = ArrayList<LongArray>()
        val channels = ArrayList<TLRPC.Chat>()
    }

    class ChannelSnapshot(val dialogId: Long, val readInboxMax: Int, val unreadCount: Int, val topMessage: Int) {
        var depthDate = 0
        var depthMid = 0
        var hasCached = false
        var hasHole = false
        var holeEnd = 0
        var incomplete = false
        var localStartReached = false
    }

    class Cursor {
        var date = 0
        var mid = 0
        var uid = 0L

        fun isEmpty(): Boolean = date == 0

        fun set(date: Int, uid: Long, mid: Int) {
            this.date = date
            this.uid = uid
            this.mid = mid
        }
    }

    class NewerPage {
        var failed = false
        var hasMore = false
        val messages = ArrayList<TLRPC.Message>()
        val users = ArrayList<TLRPC.User>()
        val chats = ArrayList<TLRPC.Chat>()
        val first = Cursor()
    }

    class OlderPage {
        var failed = false
        var hasIncomplete = false
        var hasMoreNewer = false
        var lastChunkRowCount = 0
        val messages = ArrayList<TLRPC.Message>()
        val users = ArrayList<TLRPC.User>()
        val chats = ArrayList<TLRPC.Chat>()
        val backfillCandidates = ArrayList<LongArray>()
        val last = Cursor()
        val first = Cursor()
    }

    class WindowPage {
        var failed = false
        var truncated = false
        val messages = ArrayList<TLRPC.Message>()
        val users = ArrayList<TLRPC.User>()
        val chats = ArrayList<TLRPC.Chat>()
    }

    private class RawMessageRow(
        val date: Int,
        val uid: Long,
        val mid: Int,
        val message: TLRPC.Message?,
    )

    private fun buildChannelSet(feedConfig: FeedConfig.Snapshot, sessionGen: Int, configGen: Int): ChannelSet {
        val channelSet = ChannelSet(sessionGen, configGen, feedConfig.includeArchived)
        try {
            val messagesStorage = MessagesStorage.getInstance(currentAccount)
            val db = messagesStorage.database ?: run {
                channelSet.failed = true
                return channelSet
            }
            val sql = StringBuilder("SELECT did, inbox_max, unread_count, last_mid FROM dialogs WHERE did < 0")
            if (!feedConfig.includeArchived) {
                sql.append(" AND folder_id != 1")
            }
            sql.append(" ORDER BY date DESC")

            val rows = ArrayList<LongArray>()
            val chatIds = ArrayList<Long>()
            val sqlCursor = db.queryFinalized(sql.toString())
            try {
                while (sqlCursor.next()) {
                    val dialogId = sqlCursor.longValue(0)
                    rows.add(longArrayOf(dialogId, sqlCursor.intValue(1).toLong(), sqlCursor.intValue(2).toLong(), sqlCursor.intValue(3).toLong()))
                    chatIds.add(-dialogId)
                }
            } finally {
                sqlCursor.dispose()
            }
            if (chatIds.isEmpty()) return channelSet

            val chats = ArrayList<TLRPC.Chat?>()
            messagesStorage.getChatsInternal(TextUtils.join(",", chatIds), chats)
            val chatsById = LongSparseArray<TLRPC.Chat>(chats.size)
            for (chat in chats) {
                if (chat != null) chatsById.put(chat.id, chat)
            }
            for (row in rows) {
                val chat = chatsById.get(-row[0])
                if (!FeedController.isEligibleChannel(chat)) continue
                channelSet.hasChannels = true
                channelSet.channels.add(chat!!)
                channelSet.includedRows.add(row)
            }
        } catch (e: Exception) {
            FileLog.e(e)
            channelSet.failed = true
        }
        return channelSet
    }

    private fun completeTrailingAlbum(
        db: SQLiteDatabase,
        page: OlderPage,
        usersToLoad: ArrayList<Long>,
        chatsToLoad: ArrayList<Long>,
    ) {
        if (page.messages.isEmpty()) return
        val tail = page.messages[page.messages.size - 1]
        if (tail.grouped_id == 0L) return
        val sqlCursor = db.queryFinalized(
            "SELECT data, mid, date, uid FROM messages_v2 WHERE uid = ${tail.dialog_id} AND mid > 0 AND mid < ${tail.id}" +
                " ORDER BY date DESC, mid DESC LIMIT $ALBUM_TAIL_LOOKUP"
        )
        try {
            while (sqlCursor.next()) {
                val message = readMessage(sqlCursor)
                if (message == null || message.grouped_id != tail.grouped_id) break
                page.messages.add(message)
                MessagesStorage.addUsersAndChatsFromMessage(message, usersToLoad, chatsToLoad, null)
                if (page.last.isEmpty() || FeedStore.compareTimeline(
                        message.date, message.dialog_id, message.id,
                        page.last.date, page.last.uid, page.last.mid
                    ) < 0
                ) {
                    page.last.set(message.date, message.dialog_id, message.id)
                }
            }
        } finally {
            sqlCursor.dispose()
        }
    }

    private fun completeLeadingAlbum(
        db: SQLiteDatabase,
        page: NewerPage,
        usersToLoad: ArrayList<Long>,
        chatsToLoad: ArrayList<Long>,
    ) {
        if (page.messages.isEmpty()) return
        val head = page.messages[page.messages.size - 1]
        if (head.grouped_id == 0L) return
        val sqlCursor = db.queryFinalized(
            "SELECT data, mid, date, uid FROM messages_v2 WHERE uid = ${head.dialog_id} AND mid > ${head.id}" +
                " ORDER BY date ASC, mid ASC LIMIT $ALBUM_TAIL_LOOKUP"
        )
        try {
            while (sqlCursor.next()) {
                val message = readMessage(sqlCursor)
                if (message == null || message.grouped_id != head.grouped_id) break
                page.messages.add(message)
                MessagesStorage.addUsersAndChatsFromMessage(message, usersToLoad, chatsToLoad, null)
                if (page.first.isEmpty() || FeedStore.compareTimeline(
                        message.date, message.dialog_id, message.id,
                        page.first.date, page.first.uid, page.first.mid
                    ) > 0
                ) {
                    page.first.set(message.date, message.dialog_id, message.id)
                }
            }
        } finally {
            sqlCursor.dispose()
        }
    }

    private fun findUnreadBoundary(db: SQLiteDatabase, channels: ArrayList<ChannelSnapshot>, minDate: Int): Cursor? {
        var boundary: Cursor? = null
        val active = ArrayList<ChannelSnapshot>()
        for (channel in channels) {
            if (channel.topMessage > channel.readInboxMax || channel.unreadCount > 0) {
                active.add(channel)
            }
        }
        var from = 0
        while (from < active.size) {
            val to = minOf(from + QUERY_BATCH_SIZE, active.size)
            val sql = StringBuilder()
            for (i in from until to) {
                if (sql.isNotEmpty()) sql.append(" UNION ALL ")
                val channel = active[i]
                sql.append("SELECT date, uid, mid FROM (SELECT date, uid, mid FROM messages_v2 WHERE uid = ")
                sql.append(channel.dialogId)
                sql.append(" AND mid > ")
                sql.append(maxOf(channel.readInboxMax, 0))
                if (minDate > 0) {
                    sql.append(" AND date >= ")
                    sql.append(minDate)
                }
                sql.append(" ORDER BY date ASC, mid ASC LIMIT 1)")
            }
            try {
                val sqlCursor = db.queryFinalized(sql.toString())
                try {
                    while (sqlCursor.next()) {
                        val candidate = Cursor().apply {
                            set(sqlCursor.intValue(0), sqlCursor.longValue(1), sqlCursor.intValue(2))
                        }
                        if (boundary == null || compareDesc(candidate, boundary) > 0) {
                            boundary = candidate
                        }
                    }
                } finally {
                    sqlCursor.dispose()
                }
            } catch (e: Exception) {
                FileLog.e(e)
            }
            from = to
        }
        return boundary
    }

    // entiny: per-channel UNION ALL subqueries hit uid_date_mid_idx_messages_v2 instead of full-table sorting messages_v2
    private fun queryBatchedRows(
        db: SQLiteDatabase,
        dialogIds: List<Long>,
        minDate: Int,
        cursor: Cursor?,
        direction: Direction,
        includeCursor: Boolean,
        perChannelLimit: Int,
        resultLimit: Int,
    ): ArrayList<RawMessageRow> {
        val candidates = ArrayList<RawMessageRow>()
        val orderSql = if (direction == Direction.OLDER) "DESC" else "ASC"
        var from = 0
        while (from < dialogIds.size) {
            val to = minOf(from + QUERY_BATCH_SIZE, dialogIds.size)
            val sql = StringBuilder()
            for (i in from until to) {
                if (sql.isNotEmpty()) sql.append(" UNION ALL ")
                val uid = dialogIds[i]
                sql.append("SELECT data, mid, date, uid FROM (SELECT data, mid, date, uid FROM messages_v2 WHERE uid = ")
                sql.append(uid)
                sql.append(" AND mid > 0")
                if (minDate > 0) {
                    sql.append(" AND date >= ")
                    sql.append(minDate)
                }
                if (cursor != null && !cursor.isEmpty()) {
                    appendSingleChannelCursorBound(sql, uid, cursor, direction, includeCursor)
                }
                sql.append(" ORDER BY date ")
                sql.append(orderSql)
                sql.append(", mid ")
                sql.append(orderSql)
                sql.append(" LIMIT ")
                sql.append(perChannelLimit)
                sql.append(')')
            }
            val sqlCursor = db.queryFinalized(sql.toString())
            try {
                while (sqlCursor.next()) {
                    val mid = sqlCursor.intValue(1)
                    val date = sqlCursor.intValue(2)
                    val uid = sqlCursor.longValue(3)
                    candidates.add(RawMessageRow(date, uid, mid, readMessage(sqlCursor)))
                }
            } finally {
                sqlCursor.dispose()
            }
            from = to
        }
        if (direction == Direction.OLDER) {
            candidates.sortWith { a, b -> FeedStore.compareTimeline(b.date, b.uid, b.mid, a.date, a.uid, a.mid) }
        } else {
            candidates.sortWith { a, b -> FeedStore.compareTimeline(a.date, a.uid, a.mid, b.date, b.uid, b.mid) }
        }
        if (candidates.size > resultLimit) {
            return ArrayList(candidates.subList(0, resultLimit))
        }
        return candidates
    }

    private fun loadChunk(
        db: SQLiteDatabase,
        dialogIds: List<Long>,
        minDate: Int,
        page: OlderPage,
        usersToLoad: ArrayList<Long>,
        chatsToLoad: ArrayList<Long>,
        includeCursor: Boolean = false,
    ): Int {
        val rows = queryBatchedRows(
            db = db,
            dialogIds = dialogIds,
            minDate = minDate,
            cursor = page.last.takeIf { !it.isEmpty() },
            direction = Direction.OLDER,
            includeCursor = includeCursor,
            perChannelLimit = CHUNK_SIZE,
            resultLimit = CHUNK_SIZE,
        )
        for (row in rows) {
            page.last.set(row.date, row.uid, row.mid)
            if (page.first.isEmpty()) {
                page.first.set(row.date, row.uid, row.mid)
            }
            val message = row.message
            if (message != null) {
                page.messages.add(message)
                MessagesStorage.addUsersAndChatsFromMessage(message, usersToLoad, chatsToLoad, null)
            }
        }
        return rows.size
    }

    private fun readMessage(sqlCursor: SQLiteCursor): TLRPC.Message? {
        val data = sqlCursor.byteBufferValue(0) ?: return null
        val message = try {
            TLRPC.Message.TLdeserialize(data, data.readInt32(false), false)?.also {
                it.readAttachPath(data, UserConfig.getInstance(currentAccount).clientUserId)
            }
        } finally {
            data.reuse()
        } ?: return null
        if (message is TLRPC.TL_messageEmpty || message.action != null) {
            return null
        }
        message.id = sqlCursor.intValue(1)
        message.date = sqlCursor.intValue(2)
        message.dialog_id = sqlCursor.longValue(3)
        return message
    }

    fun enumerateChannels(feedConfig: FeedConfig.Snapshot, sessionGen: Int, forceRefresh: Boolean): ChannelEnumeration {
        val epoch = channelCacheEpoch
        val cached = channelSetCache
        val configGen = feedConfig.generation
        val channelSet = if (
            forceRefresh || cached == null ||
            cached.sessionGen != sessionGen ||
            cached.configGen != configGen ||
            cached.includeArchived != feedConfig.includeArchived
        ) {
            buildChannelSet(feedConfig, sessionGen, configGen).also { built ->
                synchronized(this) {
                    if (!built.failed && epoch == channelCacheEpoch) channelSetCache = built
                }
            }
        } else cached
        val enumeration = ChannelEnumeration(configGen, epoch)
        enumeration.failed = channelSet.failed
        enumeration.hasChannels = channelSet.hasChannels
        enumeration.channels.addAll(channelSet.channels)
        for (row in channelSet.includedRows) {
            if (!feedConfig.isHidden(row[0])) {
                enumeration.included.add(ChannelSnapshot(row[0], row[1].toInt(), row[2].toInt(), row[3].toInt()))
            }
        }
        return enumeration
    }

    fun isEnumerationCurrent(enumeration: ChannelEnumeration): Boolean =
        enumeration.cacheEpoch == channelCacheEpoch &&
            enumeration.configGeneration == FeedConfig.getInstance(currentAccount).generation

    @Synchronized
    fun invalidateChannelCache() {
        channelCacheEpoch++
        channelSetCache = null
    }

    fun loadChannelWindow(dialogIds: ArrayList<Long>, newest: Cursor, oldest: Cursor): WindowPage {
        val page = WindowPage()
        if (dialogIds.isEmpty() || newest.isEmpty() || oldest.isEmpty()) return page
        try {
            val messagesStorage = MessagesStorage.getInstance(currentAccount)
            val db = messagesStorage.database ?: run {
                page.failed = true
                return page
            }
            val usersToLoad = ArrayList<Long>()
            val chatsToLoad = ArrayList<Long>()
            val sql = StringBuilder("SELECT data, mid, date, uid FROM messages_v2 WHERE uid IN (")
            sql.append(TextUtils.join(",", dialogIds))
            sql.append(") AND mid > 0")
            appendCursorBound(sql, newest, Direction.OLDER, true)
            appendCursorBound(sql, oldest, Direction.NEWER, true)
            sql.append(" ORDER BY date DESC, uid DESC, mid DESC LIMIT ")
            sql.append(WINDOW_SIZE + 1)

            val sqlCursor = db.queryFinalized(sql.toString())
            try {
                var rowCount = 0
                while (sqlCursor.next()) {
                    rowCount++
                    if (rowCount > WINDOW_SIZE) {
                        page.truncated = true
                        break
                    }
                    val message = readMessage(sqlCursor)
                    if (message != null) {
                        page.messages.add(message)
                        MessagesStorage.addUsersAndChatsFromMessage(message, usersToLoad, chatsToLoad, null)
                    }
                }
            } finally {
                sqlCursor.dispose()
            }
            for (uid in dialogIds) {
                val chatId = -uid
                if (!chatsToLoad.contains(chatId)) chatsToLoad.add(chatId)
            }
            if (usersToLoad.isNotEmpty()) {
                messagesStorage.getUsersInternal(usersToLoad, page.users)
            }
            if (chatsToLoad.isNotEmpty()) {
                messagesStorage.getChatsInternal(TextUtils.join(",", chatsToLoad), page.chats)
            }
        } catch (e: Exception) {
            FileLog.e(e)
            page.failed = true
        }
        clusterGroupedMessages(page.messages)
        return page
    }

    fun loadNewerPage(channels: ArrayList<ChannelSnapshot>, newest: Cursor): NewerPage {
        val page = NewerPage()
        page.first.set(newest.date, newest.uid, newest.mid)
        try {
            val dialogIds = ArrayList<Long>(channels.size)
            for (channel in channels) dialogIds.add(channel.dialogId)
            val messagesStorage = MessagesStorage.getInstance(currentAccount)
            val db = messagesStorage.database ?: run {
                page.failed = true
                return page
            }
            val usersToLoad = ArrayList<Long>()
            val chatsToLoad = ArrayList<Long>()
            val rows = queryBatchedRows(
                db = db,
                dialogIds = dialogIds,
                minDate = 0,
                cursor = newest,
                direction = Direction.NEWER,
                includeCursor = false,
                perChannelLimit = NEWER_PAGE_SIZE,
                resultLimit = NEWER_PAGE_SIZE,
            )
            for (row in rows) {
                page.first.set(row.date, row.uid, row.mid)
                val message = row.message
                if (message != null) {
                    page.messages.add(message)
                    MessagesStorage.addUsersAndChatsFromMessage(message, usersToLoad, chatsToLoad, null)
                }
            }
            page.hasMore = rows.size == NEWER_PAGE_SIZE
            completeLeadingAlbum(db, page, usersToLoad, chatsToLoad)
            for (uid in dialogIds) {
                val chatId = -uid
                if (!chatsToLoad.contains(chatId)) chatsToLoad.add(chatId)
            }
            if (usersToLoad.isNotEmpty()) {
                messagesStorage.getUsersInternal(usersToLoad, page.users)
            }
            if (chatsToLoad.isNotEmpty()) {
                messagesStorage.getChatsInternal(TextUtils.join(",", chatsToLoad), page.chats)
            }
        } catch (e: Exception) {
            FileLog.e(e)
            page.failed = true
        }
        clusterGroupedMessages(page.messages)
        return page
    }

    fun loadSavedPositionPage(channels: ArrayList<ChannelSnapshot>, position: FeedController.SavedScrollPosition): OlderPage? {
        if (channels.none { it.dialogId == position.dialogId }) return null
        val storage = MessagesStorage.getInstance(currentAccount)
        val db = storage.database ?: return null
        val anchor = Cursor()
        return try {
            val cursor = db.queryFinalized(
                "SELECT date FROM messages_v2 WHERE uid = ${position.dialogId} AND mid = ${position.messageId}"
            )
            try {
                if (!cursor.next()) return null
                anchor.set(cursor.intValue(0), position.dialogId, position.messageId)
            } finally {
                cursor.dispose()
            }
            if (anchor.isEmpty()) return null
            val page = OlderPage()
            page.last.set(anchor.date, anchor.uid, anchor.mid)
            val users = ArrayList<Long>()
            val chats = ArrayList<Long>()
            val dialogIds = channels.map { it.dialogId }
            page.lastChunkRowCount = loadChunk(db, dialogIds, 0, page, users, chats, includeCursor = true)
            if (page.messages.none { it.dialog_id == anchor.uid && it.id == anchor.mid }) return null
            completeTrailingAlbum(db, page, users, chats)
            for (uid in dialogIds) {
                val chatId = -uid
                if (!chats.contains(chatId)) chats.add(chatId)
            }
            if (users.isNotEmpty()) storage.getUsersInternal(users, page.users)
            if (chats.isNotEmpty()) storage.getChatsInternal(chats.joinToString(","), page.chats)

            val newer = loadNewerPage(channels, anchor)
            if (newer.failed) return null
            page.messages.addAll(0, newer.messages.asReversed())
            page.users.addAll(newer.users)
            page.chats.addAll(newer.chats)
            page.first.set(newer.first.date, newer.first.uid, newer.first.mid)
            page.hasMoreNewer = newer.hasMore
            page.hasIncomplete = true
            clusterGroupedMessages(page.messages)
            page
        } catch (e: Exception) {
            FileLog.e(e)
            null
        }
    }

    fun loadOlderPage(channels: ArrayList<ChannelSnapshot>, from: Cursor, completeDialogIds: HashSet<Long>): OlderPage {
        val page = OlderPage()
        val fromTimelineStart = from.isEmpty()
        page.last.set(from.date, from.uid, from.mid)
        try {
            val dialogIds = ArrayList<Long>(channels.size)
            for (channel in channels) dialogIds.add(channel.dialogId)
            val dialogIdsSql = TextUtils.join(",", dialogIds)
            val messagesStorage = MessagesStorage.getInstance(currentAccount)
            val db = messagesStorage.database ?: run {
                page.failed = true
                return page
            }

            val holeEnds = HashMap<Long, Int>()
            val sqlCursor = db.queryFinalized(
                "SELECT uid, max(end) FROM messages_holes WHERE uid IN ($dialogIdsSql) AND NOT (start = 1 AND end = 1) GROUP BY uid"
            )
            try {
                while (sqlCursor.next()) {
                    holeEnds[sqlCursor.longValue(0)] = sqlCursor.intValue(1)
                }
            } finally {
                sqlCursor.dispose()
            }
            for (channel in channels) {
                val holeEnd = holeEnds[channel.dialogId]
                channel.hasHole = holeEnd != null
                channel.holeEnd = holeEnd ?: 0
            }
            loadChannelDepths(db, channels)

            var minDate = 0
            var anyCached = false
            for (channel in channels) {
                if (channel.hasCached) anyCached = true
                channel.incomplete = !channel.localStartReached && !completeDialogIds.contains(channel.dialogId)
                if (!channel.incomplete) continue
                page.hasIncomplete = true
                if (channel.hasCached) {
                    minDate = maxOf(minDate, channel.depthDate)
                }
                val backfillFromMessageId = if (channel.hasCached) {
                    channel.depthMid.toLong()
                } else {
                    val knownTop = maxOf(channel.holeEnd, channel.topMessage)
                    if (knownTop > 0) (knownTop + 1).toLong() else 0L
                }
                page.backfillCandidates.add(longArrayOf(channel.dialogId, backfillFromMessageId, channel.depthDate.toLong()))
            }
            page.backfillCandidates.sortWith { first, second -> second[2].compareTo(first[2]) }
            if (!anyCached) {
                return page
            }

            val unreadBoundary = if (fromTimelineStart) findUnreadBoundary(db, channels, minDate) else null
            val usersToLoad = ArrayList<Long>()
            val chatsToLoad = ArrayList<Long>()
            var loadedRows = 0
            do {
                val chunkRows = loadChunk(db, dialogIds, minDate, page, usersToLoad, chatsToLoad)
                page.lastChunkRowCount = chunkRows
                loadedRows += chunkRows
                if (chunkRows < CHUNK_SIZE || unreadBoundary == null || loadedRows >= MAX_ROWS_SCANNED_FOR_UNREAD) {
                    break
                }
            } while (compareDesc(page.last, unreadBoundary) < 0)
            completeTrailingAlbum(db, page, usersToLoad, chatsToLoad)

            for (uid in dialogIds) {
                val chatId = -uid
                if (!chatsToLoad.contains(chatId)) chatsToLoad.add(chatId)
            }
            if (usersToLoad.isNotEmpty()) {
                messagesStorage.getUsersInternal(usersToLoad, page.users)
            }
            if (chatsToLoad.isNotEmpty()) {
                messagesStorage.getChatsInternal(TextUtils.join(",", chatsToLoad), page.chats)
            }
        } catch (e: Exception) {
            FileLog.e(e)
            page.failed = true
        }
        clusterGroupedMessages(page.messages)
        return page
    }

    companion object {
        private const val CHUNK_SIZE = 30
        private const val NEWER_PAGE_SIZE = 50
        private const val MAX_ROWS_SCANNED_FOR_UNREAD = 200
        private const val WINDOW_SIZE = 500
        private const val DIALOG_BATCH_SIZE = 64
        private const val QUERY_BATCH_SIZE = 32
        private const val ALBUM_TAIL_LOOKUP = 9

        private fun appendSingleChannelCursorBound(
            sql: StringBuilder,
            uid: Long,
            cursor: Cursor,
            direction: Direction,
            inclusive: Boolean,
        ) {
            val op = direction.operator
            val sameDateAllowed = when {
                uid == cursor.uid -> {
                    val midOp = if (inclusive) "$op=" else op
                    sql.append(" AND (date $op ${cursor.date} OR (date = ${cursor.date} AND mid $midOp ${cursor.mid}))")
                    return
                }
                direction == Direction.OLDER -> uid < cursor.uid
                else -> uid > cursor.uid
            }
            if (sameDateAllowed) {
                sql.append(" AND date $op= ${cursor.date}")
            } else {
                sql.append(" AND date $op ${cursor.date}")
            }
        }

        private fun appendCursorBound(sql: StringBuilder, cursor: Cursor, direction: Direction, inclusive: Boolean) {
            val operator = direction.operator
            val midOperator = if (inclusive) "$operator= " else "$operator "
            sql.append(" AND (date ")
            sql.append(operator)
            sql.append(' ')
            sql.append(cursor.date)
            sql.append(" OR date = ")
            sql.append(cursor.date)
            sql.append(" AND (uid ")
            sql.append(operator)
            sql.append(' ')
            sql.append(cursor.uid)
            sql.append(" OR uid = ")
            sql.append(cursor.uid)
            sql.append(" AND mid ")
            sql.append(midOperator)
            sql.append(cursor.mid)
            sql.append("))")
        }

        private fun clusterGroupedMessages(messages: ArrayList<TLRPC.Message>) {
            if (messages.size < 3) return
            val albums = HashMap<Pair<Long, Long>, ArrayList<TLRPC.Message>>()
            var hasAlbums = false
            for (message in messages) {
                val groupedId = message.grouped_id
                if (groupedId != 0L) {
                    val albumKey = message.dialog_id to groupedId
                    var album = albums[albumKey]
                    if (album == null) {
                        album = ArrayList()
                        albums[albumKey] = album
                    } else {
                        hasAlbums = true
                    }
                    album.add(message)
                }
            }
            if (!hasAlbums) return
            val clustered = ArrayList<TLRPC.Message>(messages.size)
            val appended = HashSet<Pair<Long, Long>>()
            for (message in messages) {
                val groupedId = message.grouped_id
                if (groupedId == 0L) {
                    clustered.add(message)
                } else {
                    val albumKey = message.dialog_id to groupedId
                    if (appended.add(albumKey)) {
                        clustered.addAll(albums[albumKey]!!)
                    }
                }
            }
            messages.clear()
            messages.addAll(clustered)
        }

        private fun compareDesc(first: Cursor, second: Cursor): Int {
            if (first.date != second.date) return if (first.date > second.date) -1 else 1
            if (first.uid != second.uid) return if (first.uid > second.uid) -1 else 1
            return -first.mid.compareTo(second.mid)
        }

        private fun loadChannelDepths(db: SQLiteDatabase, channels: ArrayList<ChannelSnapshot>) {
            val byDialogId = LongSparseArray<ChannelSnapshot>(channels.size)
            for (channel in channels) {
                channel.depthMid = 0
                channel.depthDate = Int.MAX_VALUE
                channel.hasCached = false
                channel.localStartReached = false
                byDialogId.put(channel.dialogId, channel)
            }
            var from = 0
            while (from < channels.size) {
                val to = minOf(from + DIALOG_BATCH_SIZE, channels.size)
                val sql = StringBuilder()
                for (i in from until to) {
                    if (sql.isNotEmpty()) sql.append(" UNION ALL ")
                    val channel = channels[i]
                    sql.append("SELECT uid, mid, date FROM (SELECT uid, mid, date FROM messages_v2 WHERE uid = ")
                    sql.append(channel.dialogId)
                    sql.append(" AND mid >= ")
                    sql.append(maxOf(channel.holeEnd, 1))
                    sql.append(" ORDER BY date ASC, mid ASC LIMIT 1)")
                }
                val sqlCursor = db.queryFinalized(sql.toString())
                try {
                    while (sqlCursor.next()) {
                        val channel = byDialogId.get(sqlCursor.longValue(0))
                        if (channel != null) {
                            channel.depthMid = sqlCursor.intValue(1)
                            channel.depthDate = sqlCursor.intValue(2)
                            channel.hasCached = true
                        }
                    }
                } finally {
                    sqlCursor.dispose()
                }
                from = to
            }
            for (channel in channels) {
                channel.localStartReached = !channel.hasHole && channel.hasCached
            }
        }
    }
}
