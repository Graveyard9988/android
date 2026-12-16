package desu.inugram.helpers.translate

import desu.inugram.InuConfig
import desu.inugram.helpers.translate.engine.EntinyTranslate
import desu.inugram.helpers.translate.engine.TranslationProvider
import desu.inugram.helpers.translate.engine.TranslationProviders
import desu.inugram.helpers.translate.engine.TranslationQueue
import desu.inugram.ui.settings.TranslationTargetActivity
import desu.inugram.ui.settings.TranslatorSettingsActivity
import org.telegram.messenger.LocaleController.getString
import org.telegram.messenger.MessageObject
import org.telegram.messenger.MessagesController
import org.telegram.messenger.NotificationCenter
import org.telegram.messenger.R
import org.telegram.tgnet.TLRPC
import org.telegram.ui.ActionBar.AlertDialog
import org.telegram.ui.ActionBar.BaseFragment
import org.telegram.ui.ChatActivity
import org.telegram.ui.Components.TranslateAlert2
import org.telegram.ui.Components.TranslateAlert3

object TranslationMenu {
    private fun menu(host: BaseFragment, title: String, labels: List<String>, action: (Int) -> Unit) {
        val context = host.parentActivity ?: return
        host.showDialog(AlertDialog.Builder(context, host.resourceProvider).setTitle(title)
            .setItems(labels.toTypedArray()) { _, index -> action(index) }.create())
    }

    fun choose(host: BaseFragment, selected: (TranslationProvider) -> Unit) {
        val providers = (TranslationProviders.all + TranslationProviders.plugins()).filter { it.isConfigured() }
        menu(host, getString(R.string.InuTranslateAnother), providers.map { it.displayName() }) { selected(providers[it]) }
    }

    fun alternative(chat: ChatActivity, message: MessageObject) {
        val account = chat.currentAccount
        val dialog = chat.dialogId
        val owner = message.messageOwner ?: return
        val original = TLRPC.TL_textWithEntities().apply { text = owner.message; entities = owner.entities }
        val body = MessageObject.formatTextWithEntities(original)
        choose(chat) { provider ->
            val context = chat.parentActivity ?: return@choose
            if (chat.dialogId != dialog || chat.currentAccount != account) return@choose
            TranslateAlert3(context, chat.resourceProvider)
                .setText(body)
                .setToLanguage(MessagesController.getInstance(account).translateController.getDialogTranslateTo(dialog))
                .setTranslationRequest { language, result ->
                    EntinyTranslate.handleDraft(body, language, account, dialog, provider) { value, error ->
                        result.run(value ?: error ?: getString(R.string.TranslationFailedAlert1))
                    }
                }.show()
        }
    }

    @JvmStatic fun open(chat: ChatActivity): Boolean {
        if (!InuConfig.TRANSLATE_CHAT_CONTROLS.value || chat.isSecretChat) return false
        val account = chat.currentAccount
        val dialog = chat.dialogId
        val controller = MessagesController.getInstance(account).translateController
        fun value(field: String) = TranslationPreferences.get(account, dialog, field)
        fun language(code: String) = TranslateAlert2.languageName(code) ?: code
        fun refresh() {
            if (chat.currentAccount != account || chat.dialogId != dialog) return
            controller.cancelTranslations(dialog)
            TranslationQueue.clearCache()
            TranslateHelper.resetForDialog(account, dialog)
            for (item in chat.messages) {
                if (item == null || item.dialogId != dialog) continue
                val owner = item.messageOwner ?: continue
                owner.translatedToLanguage = null
                owner.translatedText = null
                owner.translatedPoll = null
                owner.translatedVoiceTranscription = null
                item.updateTranslation()
            }
            NotificationCenter.getInstance(account).postNotificationName(NotificationCenter.dialogTranslate, dialog, controller.isTranslatingDialog(dialog))
        }
        fun selectLanguage(outgoing: Boolean) {
            val field = if (outgoing) "out" else "in"
            chat.presentFragment(TranslationTargetActivity(outgoing, value(field)) {
                TranslationPreferences.set(account, dialog, field, it)
                if (!outgoing) refresh()
            })
        }
        val providers = TranslationProviders.all.filter { it.isConfigured() }
        val send = when (value("send")) {
            "on" -> R.string.Enable
            "off" -> R.string.Disable
            else -> R.string.Default
        }
        val translating = controller.isTranslatingDialog(dialog)
        val labels = listOf(
            getString(R.string.InuTranslateProvider) + " · " + EntinyTranslate.currentProviderName(account, dialog),
            getString(R.string.InuTranslationTarget) + " · " + language(controller.getDialogTranslateTo(dialog)),
            getString(R.string.InuTranslationTargetOutgoing) + " · " + language(TranslationPreferences.outgoing(account, dialog)),
            getString(R.string.InuTranslateOnSend) + " · " + getString(send),
            getString(if (translating) R.string.ShowOriginalButton else R.string.ShowTranslateChatButton),
            getString(R.string.InuTranslateAgain),
            getString(R.string.Settings),
        )
        menu(chat, getString(R.string.InuTranslator), labels) { index ->
            when (index) {
                0 -> menu(chat, labels[0], listOf(getString(R.string.Default)) + providers.map { it.displayName() }) {
                    TranslationPreferences.set(account, dialog, "provider", providers.getOrNull(it - 1)?.id?.toString().orEmpty())
                    refresh()
                }
                1 -> selectLanguage(false)
                2 -> selectLanguage(true)
                3 -> menu(chat, labels[3], listOf(R.string.Default, R.string.Enable, R.string.Disable).map { getString(it) }) {
                    TranslationPreferences.set(account, dialog, "send", listOf("", "on", "off")[it])
                }
                4 -> controller.toggleTranslatingDialog(dialog, !translating)
                5 -> {
                    refresh()
                    if (!translating) controller.toggleTranslatingDialog(dialog, true)
                }
                6 -> chat.presentFragment(TranslatorSettingsActivity())
            }
        }
        return true
    }
}
