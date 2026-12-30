package desu.inugram.helpers.security

import desu.inugram.InuConfig
import desu.inugram.InuHooks
import org.telegram.messenger.AndroidUtilities
import org.telegram.messenger.ChatObject
import org.telegram.messenger.DialogObject
import org.telegram.messenger.MessagesController
import org.telegram.messenger.MessagesStorage
import org.telegram.messenger.NotificationCenter
import org.telegram.messenger.UserConfig
import org.telegram.tgnet.TLMethod
import org.telegram.tgnet.ConnectionsManager
import org.telegram.tgnet.TLObject
import org.telegram.tgnet.TLRPC
import org.telegram.tlgen.*

internal object GhostLocalReadHelper {

    // entiny: only the synchronous local update bypasses the read gate; network requests never inherit it
    private val localReadBypass = ThreadLocal<Pair<Int, Long>>()

    // entiny: hidden = unread the server still counts at or below localMax, valid while its read max equals serverMax
    private class LocalRead(val localMax: Int, val serverMax: Int, val hidden: Int)

    private fun localReadKey(dialogId: Long, topicId: Long): String =
        if (topicId == 0L) "inu_ghost_read_$dialogId" else "inu_ghost_read_${dialogId}_$topicId"

    private fun parseLocalRead(raw: String): LocalRead? {
        val c1 = raw.indexOf(',')
        if (c1 <= 0) return null
        val c2 = raw.indexOf(',', c1 + 1)
        if (c2 <= c1 + 1 || raw.indexOf(',', c2 + 1) >= 0) return null
        val localMax = raw.substring(0, c1).toIntOrNull() ?: return null
        val serverMax = raw.substring(c1 + 1, c2).toIntOrNull() ?: return null
        val hidden = raw.substring(c2 + 1).toIntOrNull() ?: return null
        if (localMax <= 0 || serverMax !in 0..localMax || hidden !in 0..localMax) return null
        return LocalRead(localMax, serverMax, hidden)
    }

    private fun loadLocalRead(account: Int, dialogId: Long, topicId: Long): LocalRead? {
        val prefs = UserConfig.getInstance(account).preferences
        prefs.getString(localReadKey(dialogId, topicId), null)?.let(::parseLocalRead)?.let { return it }
        if (topicId == 0L) return null
        val legacy = prefs.getInt("inu_ghost_topic_read_${dialogId}_$topicId", 0)
        return if (legacy > 0) LocalRead(legacy, 0, 0) else null
    }

    private fun clearLocalRead(account: Int, dialogId: Long, topicId: Long, maxId: Int) {
        val r = loadLocalRead(account, dialogId, topicId) ?: return
        if (maxId < r.localMax) return
        val edit = UserConfig.getInstance(account).preferences.edit().remove(localReadKey(dialogId, topicId))
        if (topicId != 0L) edit.remove("inu_ghost_topic_read_${dialogId}_$topicId")
        edit.apply()
    }

    private fun storeLocalRead(
        account: Int,
        dialogId: Long,
        topicId: Long,
        maxId: Int,
        topMessage: Int,
        serverReadMax: Int,
        unreadBefore: Int,
        countDiff: Int,
    ) {
        val prev = loadLocalRead(account, dialogId, topicId)?.takeIf { serverReadMax <= it.localMax }
        if (prev != null && maxId <= prev.localMax) return
        val floor = prev?.localMax ?: serverReadMax
        val cleared = (if (countDiff == 0 || maxId >= topMessage) unreadBefore else minOf(unreadBefore, countDiff))
            .coerceIn(0, (maxId - floor).coerceAtLeast(0))
        val hidden = (prev?.hidden ?: 0) + cleared
        UserConfig.getInstance(account).preferences.edit()
            .putString(localReadKey(dialogId, topicId), "$maxId,${prev?.serverMax?.takeIf { it > 0 } ?: serverReadMax},$hidden")
            .apply()
    }

    private fun localUnread(r: LocalRead, topMessage: Int, readMax: Int, unread: Int, isChannel: Boolean): Int {
        if (topMessage <= r.localMax) return 0
        var count = if (readMax == r.serverMax) unread - r.hidden else unread
        if (isChannel) count = minOf(count, topMessage - r.localMax)
        return count.coerceAtLeast(0)
    }

    fun rememberLocalRead(account: Int, dialogId: Long, topicId: Long, maxId: Int, countDiff: Int) {
        if (maxId <= 0 || maxId == Int.MAX_VALUE || DialogObject.isEncryptedDialog(dialogId)) return
        if (localReadBypass.get() == (account to dialogId) || !GhostHelper.shouldSuppressRead(dialogId, account)) {
            clearLocalRead(account, dialogId, topicId, maxId)
            return
        }
        if (!InuConfig.GHOST_MARK_READ_LOCALLY.value) return
        val controller = MessagesController.getInstance(account)
        if (topicId == 0L) {
            val dialog = controller.dialogs_dict.get(dialogId) ?: return
            val knownMax = maxOf(controller.dialogs_read_inbox_max[dialogId] ?: 0, dialog.read_inbox_max_id)
            storeLocalRead(account, dialogId, 0L, maxId, dialog.top_message, knownMax, dialog.unread_count, countDiff)
            dialog.read_inbox_max_id = maxOf(dialog.read_inbox_max_id, maxId)
            return
        }
        if (topicId < 0 || !ChatObject.isForum(account, dialogId) || ChatObject.isMonoForum(account, dialogId)) return
        val topics = controller.topicsController
        val topic = topics.findTopic(-dialogId, topicId) ?: return
        storeLocalRead(account, dialogId, topicId, maxId, topic.top_message, topic.read_inbox_max_id, topic.unread_count, countDiff)
        MessagesStorage.getInstance(account).updateRepliesMaxReadId(-dialogId, topicId, maxId, -1, true)
        if (topic.top_message in 1..maxId) {
            topics.updateMaxReadId(-dialogId, topicId, maxId, 0, 0)
        } else {
            topic.read_inbox_max_id = maxOf(topic.read_inbox_max_id, maxId)
        }
    }

    fun preserveDialogRead(account: Int, dialog: TLGen_Dialog?) {
        if (dialog == null || dialog.id == 0L || dialog is TLGen_Dialog_dialogFolder || DialogObject.isEncryptedDialog(dialog.id) ||
            !InuConfig.GHOST_MARK_READ_LOCALLY.value) return
        val r = loadLocalRead(account, dialog.id, 0L) ?: return
        if (dialog.read_inbox_max_id >= r.localMax) return
        dialog.unread_count = localUnread(r, dialog.top_message, dialog.read_inbox_max_id, dialog.unread_count, DialogObject.isChannel(dialog))
        dialog.read_inbox_max_id = r.localMax
        if (dialog.unread_count == 0) {
            dialog.unread_mentions_count = 0
            if (dialog.top_message <= r.localMax) dialog.unread_mark = false
        } else {
            dialog.unread_mentions_count = minOf(dialog.unread_mentions_count, dialog.unread_count)
        }
    }

    fun preserveTopicRead(account: Int, dialogId: Long, topic: TLRPC.TL_forumTopic) {
        if (!InuConfig.GHOST_MARK_READ_LOCALLY.value) return
        val r = loadLocalRead(account, dialogId, topic.id.toLong()) ?: return
        if (topic.read_inbox_max_id >= r.localMax) return
        topic.unread_count = localUnread(r, topic.top_message, topic.read_inbox_max_id, topic.unread_count, true)
        topic.read_inbox_max_id = r.localMax
        topic.unread_mentions_count = minOf(topic.unread_mentions_count, topic.unread_count)
    }

    fun shouldSuppressLocalRead(account: Int, dialogId: Long): Boolean {
        if (InuConfig.GHOST_MARK_READ_LOCALLY.value || !GhostHelper.hasAnyRule()) return false
        return localReadBypass.get() != (account to dialogId) && GhostHelper.shouldSuppressRead(dialogId, account)
    }

    fun effectiveMentions(unread: Int, mentions: Int): Int {
        if (mentions <= 0 || !InuConfig.GHOST_HIDE_SEEN_MENTIONS.value ||
            (!GhostHelper.isGhostActive() && !GhostHelper.hides(InuConfig.GHOST_HIDE_READ))) return mentions
        return if (unread <= 0) 0 else minOf(mentions, unread)
    }

    fun effectiveMentions(dialog: TLGen_Dialog?, account: Int): Int {
        if (dialog == null) return 0
        val mentions = dialog.unread_mentions_count
        if (mentions <= 0 || !InuConfig.GHOST_HIDE_SEEN_MENTIONS.value || !GhostHelper.shouldSuppressRead(dialog.id, account)) return mentions
        return minOf(mentions, dialog.unread_count.coerceAtLeast(0))
    }

    fun effectiveMentions(topic: TLRPC.TL_forumTopic?): Int =
        if (topic == null) 0 else effectiveMentions(topic.unread_count, topic.unread_mentions_count)

    fun onLocalRead(account: Int, dialog: TLGen_Dialog) {
        if (dialog.unread_mentions_count > 0 && effectiveMentions(dialog, account) == 0) {
            dialog.unread_mentions_count = 0
            NotificationCenter.getInstance(account).postNotificationName(NotificationCenter.updateMentionsCount, dialog.id, 0L, 0)
        }
    }

    fun areMentionsSeen(account: Int, dialogId: Long, topicId: Long): Boolean {
        if (!InuConfig.GHOST_HIDE_SEEN_MENTIONS.value || !GhostHelper.shouldSuppressRead(dialogId, account)) return false
        val controller = MessagesController.getInstance(account)
        val unread = if (topicId != 0L) {
            controller.topicsController.findTopic(-dialogId, topicId)?.unread_count
        } else {
            controller.dialogs_dict.get(dialogId)?.unread_count
        } ?: return false
        return unread <= 0
    }

    // entiny: false when no read could be built or queued, so the menu can say so instead of reporting success
    fun markDialogAsRead(account: Int, dialogId: Long, maxId: Int = 0): Boolean {
        if (DialogObject.isEncryptedDialog(dialogId)) return false
        val generation = InuHooks.slotGeneration(account)
        val controller = MessagesController.getInstance(account) ?: return false
        val effectiveMaxId = if (maxId > 0) maxId else {
            // entiny: right after a send the top message is our own local one (negative id); 0 makes the server read everything
            (controller.dialogs_dict.get(dialogId)?.top_message ?: 0).coerceAtLeast(0)
        }

        val chat = if (DialogObject.isChatDialog(dialogId)) controller.getChat(-dialogId) else null
        val req: TLMethod<*> = if (chat != null && ChatObject.isChannel(chat)) {
            val inputChannel = controller.getInputChannel(-dialogId) ?: return false
            TLMethod_channels_readHistory().apply {
                channel = inputChannel
                max_id = effectiveMaxId
            }
        } else {
            val inputPeer = controller.getInputPeer(dialogId) ?: return false
            TLMethod_messages_readHistory().apply {
                peer = inputPeer
                max_id = effectiveMaxId
            }
        }

        GhostInterceptor.allowRequest(req)
        try {
            ConnectionsManager.getInstance(account).sendRequest(req) { response, error ->
                if (error == null && response != null && !TLGen_Bool.boolFalse.`is`(response)) {
                    AndroidUtilities.runOnUIThread {
                        if (!InuHooks.isCurrentSlot(account, generation)) return@runOnUIThread
                        val previous = localReadBypass.get()
                        localReadBypass.set(account to dialogId)
                        try {
                            if (effectiveMaxId == 0) clearLocalRead(account, dialogId, 0L, Int.MAX_VALUE)
                            val localMaxId = if (effectiveMaxId > 0) effectiveMaxId else (controller.dialogs_dict.get(dialogId)?.top_message ?: 0).takeIf { it > 0 } ?: 1
                            controller.markDialogAsRead(dialogId, localMaxId, 0, 0, false, 0, 0, true, 0)
                        } finally {
                            if (previous == null) localReadBypass.remove() else localReadBypass.set(previous)
                        }
                    }
                }
            }
            return true
        } catch (_: Exception) {
            GhostInterceptor.unallowRequest(req)
            return false
        }
    }
}
