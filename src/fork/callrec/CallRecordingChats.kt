package desu.inugram.callrec

import desu.inugram.InuConfig

object CallRecordingChats {
    @JvmStatic
    fun contains(account: Int, dialogId: Long): Boolean = InuConfig.CALL_REC_CHATS.value.contains("$account:$dialogId")

    fun list(account: Int): List<Long> = InuConfig.CALL_REC_CHATS.value.mapNotNull {
        val parts = it.split(':')
        if (parts.size == 2 && parts[0].toIntOrNull() == account) parts[1].toLongOrNull() else null
    }.sorted()

    fun add(account: Int, dialogId: Long) {
        InuConfig.CALL_REC_CHATS.value = InuConfig.CALL_REC_CHATS.value + "$account:$dialogId"
    }

    fun remove(account: Int, dialogId: Long) {
        InuConfig.CALL_REC_CHATS.value = InuConfig.CALL_REC_CHATS.value - "$account:$dialogId"
    }
}
