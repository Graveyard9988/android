package desu.inugram.helpers.translate

import desu.inugram.InuConfig
import org.telegram.messenger.MessagesController
import org.telegram.messenger.UserConfig

object TranslationPreferences {
    private fun key(account: Int, dialog: Long, field: String) =
        "inu_translation_${UserConfig.getInstance(account).clientUserId}_${dialog}_$field"

    fun get(account: Int, dialog: Long, field: String): String {
        if (!InuConfig.TRANSLATE_CHAT_CONTROLS.value || dialog == 0L) return ""
        return MessagesController.getMainSettings(account).getString(key(account, dialog, field), null).orEmpty()
    }

    fun set(account: Int, dialog: Long, field: String, value: String) {
        MessagesController.getMainSettings(account).edit().putString(key(account, dialog, field), value.ifEmpty { null }).apply()
    }

    fun provider(account: Int, dialog: Long): Int =
        get(account, dialog, "provider").toIntOrNull() ?: InuConfig.TRANSLATE_PROVIDER.value

    fun outgoing(account: Int, dialog: Long) =
        get(account, dialog, "out").ifEmpty { TranslateHelper.outgoingTargetLanguage() }

    @JvmStatic fun translateOnSend(account: Int, dialog: Long): Boolean =
        when (get(account, dialog, "send")) {
            "on" -> true
            "off" -> false
            else -> InuConfig.TRANSLATE_ON_SEND.value
        }

    @JvmStatic fun syncIncoming(account: Int, dialog: Long, language: String?) {
        if (incoming(account, dialog) != null) set(account, dialog, "in", language.orEmpty())
    }

    @JvmStatic fun incoming(account: Int, dialog: Long) = get(account, dialog, "in").ifEmpty { null }
}
