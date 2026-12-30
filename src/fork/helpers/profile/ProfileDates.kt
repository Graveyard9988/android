package desu.inugram.helpers.profile

import desu.inugram.InuConfig
import desu.inugram.helpers.chat.ChatCalendar
import org.telegram.messenger.AndroidUtilities
import org.telegram.messenger.ChatObject
import org.telegram.messenger.LocaleController
import org.telegram.messenger.MessagesController
import org.telegram.messenger.R
import org.telegram.tgnet.TLObject
import org.telegram.tgnet.TLRPC
import org.telegram.ui.ActionBar.AlertDialog
import org.telegram.ui.ActionBar.BaseFragment
import org.telegram.ui.ChatActivity
import org.telegram.ui.ChatUsersActivity
import org.telegram.ui.ProfileActivity
import java.util.Date
import org.telegram.tgnet.TLMethod
import org.telegram.tlgen.*

internal object ProfileDates {
    private data class Event(val label: Int, val seconds: Int)
    private data class Key(val account: Int, val self: Long, val chat: Long)
    private val origins = LinkedHashMap<Key, Event>()

    fun valid(seconds: Int, now: Long = System.currentTimeMillis() / 1000): Boolean =
        seconds.toLong() in 1376438400L..(now + 300)

    fun format(seconds: Int): String {
        val locale = LocaleController.getInstance()
        val instant = Date(seconds * 1000L)
        val day = ChatCalendar.format(seconds.toLong()) ?: return locale.formatterStats.format(instant)
        return "$day ${locale.formatterDay.format(instant)}"
    }

    fun summary(fragment: BaseFragment, chat: TLGen_Chat): String? {
        val event = when {
            !ChatObject.isChannel(chat) && valid(chat.date) -> Event(R.string.InuCreatedDate, chat.date)
            ChatObject.isChannel(chat) && !ChatObject.isNotInChat(chat) && !chat.creator && valid(chat.date) ->
                Event(R.string.InuJoinDate, chat.date)
            else -> origins[Key(fragment.currentAccount, fragment.userConfig.clientUserId, chat.id)]
        } ?: return null
        return LocaleController.formatString(event.label, format(event.seconds))
    }

    fun context(fragment: BaseFragment, userId: Long, chatId: Long): TLGen_Chat? {
        if (!InuConfig.SHOW_PROFILE_REG_DATE.value) return null
        val controller = fragment.messagesController
        val chat = if (userId == 0L) controller.getChat(chatId) else {
            val stack = fragment.parentLayout?.fragmentStack ?: return null
            val previous = stack.getOrNull(stack.indexOf(fragment) - 1) ?: return null
            if (previous.currentAccount != fragment.currentAccount) return null
            val group = when (previous) {
                is ProfileActivity -> previous.currentChat
                is ChatActivity -> previous.currentChat
                is ChatUsersActivity -> controller.getChat(previous.arguments?.getLong("chat_id") ?: return null)
                else -> null
            } ?: return null
            group.takeUnless { ChatObject.isChannelAndNotMegaGroup(it) }
        }
        return chat?.takeUnless {
            it is TLGen_Chat_chatEmpty || it is TLGen_Chat_chatForbidden || it is TLGen_Chat_channelForbidden ||
                it.deactivated || it.kicked
        }
    }

    private fun join(p: TLRPC.ChannelParticipant?, id: Long): Int? = when (p) {
        null, is TLRPC.TL_channelParticipantCreator, is TLRPC.TL_channelParticipantLeft,
        is TLRPC.TL_channelParticipantBanned, is TLRPC.TL_channelParticipantKicked_layer67 -> null
        else -> p.date.takeIf { id > 0 && (p.peer?.user_id ?: p.user_id) == id && !p.left && valid(it) }
    }

    private fun member(full: TLGen_ChatFull?, id: Long): Int? {
        val p = full?.participants?.participants?.firstOrNull { it.user_id == id } ?: return null
        return when (p) {
            is TLRPC.TL_chatParticipantCreator -> null
            is TLRPC.TL_chatChannelParticipant -> join(p.channelParticipant, id)
            else -> p.date.takeIf { valid(it) }
        }
    }

    private fun origin(messages: TLGen_messages_Messages?): Event? {
        val first = messages?.messages?.filter { it !is TLRPC.TL_messageEmpty && it.id > 0 && valid(it.date) }
            ?.minByOrNull { it.id } ?: return null
        val label = when (first.action) {
            is TLGen_MessageAction_messageActionChannelCreate, is TLGen_MessageAction_messageActionChatCreate -> R.string.InuCreatedDate
            is TLGen_MessageAction_messageActionChannelMigrateFrom -> R.string.InuProfileUpgraded
            else -> R.string.InuProfileEarliest
        }
        return Event(label, first.date)
    }

    fun show(fragment: BaseFragment, chat: TLGen_Chat, userId: Long, registration: String) {
        val activity = fragment.parentActivity ?: return
        if (!InuConfig.SHOW_PROFILE_REG_DATE.value) return
        val self = fragment.userConfig.clientUserId
        val key = Key(fragment.currentAccount, self, chat.id)
        val controller = fragment.messagesController
        val network = fragment.connectionsManager
        val channel = ChatObject.isChannel(chat)
        val target = if (userId == 0L) self else userId
        val dialog = AlertDialog.Builder(activity, fragment.resourceProvider)
            .setTitle(chat.title)
            .setMessage(LocaleController.getString(R.string.Loading))
            .setPositiveButton(LocaleController.getString(R.string.OK), null)
            .create()
        val requests = mutableListOf<Int>()
        fragment.showDialog(dialog) { requests.forEach { network.cancelRequest(it, true) } }
        if (!dialog.isShowing) return
        var failed = false
        var created = if (userId != 0L) null else if (channel) origins[key]
            else chat.date.takeIf { valid(it) }?.let { Event(R.string.InuCreatedDate, it) }
        var joined = when {
            ChatObject.isNotInChat(chat) || target == self && chat.creator -> null
            channel && target == self -> chat.date.takeIf { valid(it) }
            else -> member(controller.getChatFull(chat.id), target)
        }
        fun render() {
            val lines = mutableListOf<String>()
            if (userId != 0L && registration.isNotEmpty()) {
                lines.add(LocaleController.getString(R.string.InuProfileRegDateApprox) + " " + registration.removePrefix("~ "))
            }
            created?.let { lines.add(LocaleController.formatString(it.label, format(it.seconds))) }
            joined?.let { lines.add(LocaleController.formatString(R.string.InuJoinDate, format(it))) }
            if (requests.isNotEmpty()) lines.add(LocaleController.getString(R.string.Loading))
            else if (failed) lines.add(LocaleController.getString(R.string.UnknownError))
            else if (created == null && joined == null) lines.add(LocaleController.getString(R.string.NoResult))
            dialog.setMessage(lines.joinToString("\n\n"))
        }
        fun request(query: TLMethod<*>, receive: (TLObject) -> Unit) {
            var token = 0
            token = network.sendRequest(query) { response, error ->
                AndroidUtilities.runOnUIThread {
                    requests.remove(token)
                    if (dialog.isShowing && !fragment.isFinished && fragment.currentAccount == key.account &&
                        fragment.userConfig.clientUserId == self) {
                        when {
                            query is TLMethod_channels_getMessages && error?.text == "MSG_ID_INVALID" ->
                                receive(TLGen_messages_Messages_messages())
                            error != null || response == null -> failed = true
                            else -> receive(response)
                        }
                        render()
                    }
                }
            }
            requests.add(token)
        }
        if (channel && userId == 0L && created == null) {
            request(TLMethod_channels_getMessages().apply {
                this.channel = MessagesController.getInputChannel(chat)
                id.add(MessagesController.getInputMessage(1))
            }) { result ->
                fun accept(event: Event?) {
                    created = event
                    if (event != null && event.label != R.string.InuProfileEarliest) {
                        if (origins.size >= 256) origins.remove(origins.keys.first())
                        origins[key] = event
                    }
                }
                if (result !is TLGen_messages_Messages) return@request
                val event = origin(result)
                if (event != null) accept(event)
                else request(TLMethod_messages_getHistory().apply {
                    peer = controller.getInputPeer(-chat.id)
                    offset_id = 1
                    add_offset = -1
                    limit = 1
                }) { accept(origin(it as? TLGen_messages_Messages)) }
            }
        }
        if (joined == null && !ChatObject.isNotInChat(chat) && !(target == self && chat.creator)) {
            if (channel) {
                request(TLMethod_channels_getParticipant().apply {
                    this.channel = MessagesController.getInputChannel(chat)
                    participant = controller.getInputPeer(target)
                }) { joined = join((it as? TLGen_channels_ChannelParticipant)?.participant, target) }
            } else {
                request(TLMethod_messages_getFullChat().apply { chat_id = chat.id }) {
                    joined = member((it as? TLGen_messages_ChatFull)?.full_chat, target)
                }
            }
        }
        render()
    }
}
