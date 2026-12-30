package desu.inugram.helpers.profile

import desu.inugram.InuConfig
import org.telegram.messenger.ChatObject
import org.telegram.tlgen.*
import org.telegram.ui.ActionBar.BaseFragment
import org.telegram.ui.ChatActivity

object MemberMessages {
    @JvmStatic
    fun available(chat: TLGen_Chat?): Boolean =
        InuConfig.MEMBER_MESSAGES_MENU.value && chat != null &&
            !ChatObject.isChannelAndNotMegaGroup(chat) && !ChatObject.isForum(chat)

    @JvmStatic
    fun open(fragment: BaseFragment, chat: TLGen_Chat, user: TLGen_User) {
        val target = ChatActivity.of(-chat.id)
        target.inu_searchUserOnOpen = user
        fragment.presentFragment(target)
    }
}
