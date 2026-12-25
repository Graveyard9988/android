package desu.inugram.helpers.dialogs

import androidx.core.content.edit
import desu.inugram.InuConfig
import org.telegram.messenger.AndroidUtilities
import org.telegram.messenger.ChatObject
import org.telegram.messenger.DialogObject
import org.telegram.messenger.MessagesController
import org.telegram.tgnet.TLRPC

object SuggestionFilter {
    private const val KEY_PROXY_SPONSOR = "inu_proxy_sponsor"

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
    fun filterPromoData(account: Int, res: TLRPC.TL_help_promoData) {
        res.pending_suggestions.removeAll { hiddenByFlag[it]?.value == true }
        if (InuConfig.HIDE_SUGGESTION_CUSTOM.value) {
            res.custom_pending_suggestion = null
        }
        // entiny: clearing peer prevents MessagesController from resolving promoDialogId into a pinned promo dialog
        if (res.proxy && InuConfig.HIDE_PROXY_SPONSOR_CHAT.value) {
            hideSponsorStories(account, res)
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
        if (MessagesController.getMainSettings(account).getLong(KEY_PROXY_SPONSOR, 0) != dialogId) return false
        return ChatObject.isNotInChat(MessagesController.getInstance(account).getChat(-dialogId))
    }

    private fun hideSponsorStories(account: Int, res: TLRPC.TL_help_promoData) {
        val dialogId = DialogObject.getPeerDialogId(res.peer)
        val chat = res.chats.firstOrNull { it.id == -dialogId } ?: return
        MessagesController.getMainSettings(account).edit { putLong(KEY_PROXY_SPONSOR, dialogId) }
        if (!ChatObject.isNotInChat(chat)) return
        AndroidUtilities.runOnUIThread {
            MessagesController.getInstance(account).getStoriesController().removeContact(dialogId)
        }
    }
}
