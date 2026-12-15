package desu.inugram.helpers.dialogs

import desu.inugram.InuHooks
import desu.inugram.helpers.useCursor
import org.telegram.messenger.AndroidUtilities
import org.telegram.messenger.MessagesController
import org.telegram.messenger.MessagesStorage
import org.telegram.messenger.UserConfig
import org.telegram.tgnet.TLRPC

object JoinedChannelRepair {
    private val retryGeneration = LongArray(UserConfig.MAX_ACCOUNT_COUNT) { -1L }

    fun onConnected(account: Int) {
        if (retryGeneration[account] != InuHooks.slotGeneration(account)) return
        retryGeneration[account] = -1L
        run(account, false)
    }

    fun run(account: Int, retryOnConnect: Boolean = true) {
        val generation = InuHooks.slotGeneration(account)
        if (!UserConfig.getInstance(account).isClientActivated) return
        val storage = MessagesStorage.getInstance(account) ?: return
        storage.storageQueue.postRunnable {
            if (!InuHooks.isCurrentSlot(account, generation)) return@postRunnable
            val db = storage.database ?: return@postRunnable
            val ids = HashSet<Long>()
            val chats = ArrayList<TLRPC.Chat>()
            try {
                db.queryFinalized("SELECT did FROM dialogs WHERE folder_id = -1 AND did < 0").useCursor { cursor ->
                    while (cursor.next()) ids.add(-cursor.longValue(0))
                }
                if (ids.isEmpty()) return@postRunnable
                storage.getChatsInternal(ids.joinToString(","), chats)
            } catch (e: Exception) {
                storage.checkSQLException(e)
                return@postRunnable
            }
            AndroidUtilities.runOnUIThread {
                if (!InuHooks.isCurrentSlot(account, generation)) return@runOnUIThread
                val controller = MessagesController.getInstance(account)
                controller.putChats(chats, true)
                for (chat in chats) {
                    if (chat.id !in ids || !controller.inu_loadMissingJoinedChannelDialog(chat.id)) continue
                    if (retryOnConnect) retryGeneration[account] = generation
                }
            }
        }
    }
}
