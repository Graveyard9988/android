package desu.inugram.helpers.dialogs

import desu.inugram.InuConfig
import org.telegram.messenger.ChatObject
import org.telegram.messenger.DialogObject
import org.telegram.messenger.MessagesController
import org.telegram.tlgen.*

object SuggestionFilter {
    private val hiddenByFlag: Map<String, InuConfig.BoolItem> = mapOf(
        "BIRTHDAY_SETUP" to InuConfig.HIDE_SUGGESTION_BIRTHDAY_SETUP,
        "BIRTHDAY_CONTACTS_TODAY" to InuConfig.HIDE_SUGGESTION_BIRTHDAY_CONTACTS,
        "VALIDATE_PASSWORD" to InuConfig.HIDE_SUGGESTION_PASSWORD,
        "SETUP_PASSWORD" to InuConfig.HIDE_SUGGESTION_PASSWORD,
        "VALIDATE_PHONE_NUMBER" to InuConfig.HIDE_SUGGESTION_PHONE,
        "PREMIUM_ANNUAL" to InuConfig.HIDE_SUGGESTION_PREMIUM,
        "PREMIUM_UPGRADE" to InuConfig.HIDE_SUGGESTION_PREMIUM,
        "PREMIUM_RESTORE" to InuConfig.HIDE_SUGGESTION_PREMIUM,
        "PREMIUM_CHRISTMAS" to InuConfig.HIDE_SUGGESTION_PREMIUM,
        "PREMIUM_GRACE" to InuConfig.HIDE_SUGGESTION_PREMIUM,
    )

    @JvmStatic
    fun filterPromoData(res: TLGen_help_PromoData_promoData) {
        res.pending_suggestions.removeAll { hiddenByFlag[it]?.value == true }
        if (InuConfig.HIDE_SUGGESTION_CUSTOM.value) {
            res.custom_pending_suggestion = null
        }
        // entiny: clearing peer prevents MessagesController from resolving promoDialogId into a pinned promo dialog
        if (res.proxy && InuConfig.HIDE_PROXY_SPONSOR_CHAT.value) {
            res.proxy = false
            res.peer = null
        }
        if (!res.proxy && InuConfig.HIDE_PSA_PROMO_CHAT.value) {
            res.peer = null
            res.psa_type = null
            res.psa_message = null
        }
    }

    @JvmStatic
    fun hidesStoriesOf(account: Int, dialogId: Long): Boolean {
        if (dialogId >= 0 || !InuConfig.HIDE_PROXY_SPONSOR_CHAT.value) return false
        val chat = MessagesController.getInstance(account).getChat(-dialogId) ?: return false
        return ChatObject.isChannelAndNotMegaGroup(chat) && (chat.left || chat.kicked)
    }

    // entiny: the insert filter misses entries added before the channel was known as unjoined
    @JvmStatic
    fun pruneStories(account: Int, list: ArrayList<TLGen_PeerStories>) {
        if (!InuConfig.HIDE_PROXY_SPONSOR_CHAT.value) return
        list.removeAll { hidesStoriesOf(account, DialogObject.getPeerDialogId(it.peer)) }
    }
}
