package desu.inugram.helpers.profile

import desu.inugram.InuConfig
import org.telegram.messenger.ChatObject
import org.telegram.tgnet.TLRPC
import org.telegram.ui.ActionBar.BaseFragment
import org.telegram.ui.ChatActivity

object MemberMessages {
    @JvmStatic
    fun available(chat: TLRPC.Chat?): Boolean =
        InuConfig.MEMBER_MESSAGES_MENU.value && chat != null &&
            !ChatObject.isChannelAndNotMegaGroup(chat) && !ChatObject.isForum(chat)

    @JvmStatic
    fun open(fragment: BaseFragment, chat: TLRPC.Chat, user: TLRPC.User) {
        val target = ChatActivity.of(-chat.id)
        target.inu_searchUserOnOpen = user
        fragment.presentFragment(target)
    }
}
