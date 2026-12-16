package desu.inugram.ui.settings

import android.view.View
import desu.inugram.InuConfig
import desu.inugram.SearchRegistry
import desu.inugram.helpers.InuUtils
import desu.inugram.helpers.ai.AiComposeHelper
import desu.inugram.helpers.ai.AiComposeHelper.Feature
import desu.inugram.helpers.ai.AiProviderStore
import desu.inugram.helpers.ai.AiRolesHelper
import org.telegram.messenger.LocaleController
import org.telegram.messenger.R
import org.telegram.ui.Components.UItem
import org.telegram.ui.Components.UniversalAdapter

class AiSettingsActivity : SettingsPageActivity() {

    override fun getTitle(): CharSequence = LocaleController.getString(R.string.InuAiChatTitle)

    override fun onResume() {
        super.onResume()
        listView?.adapter?.update(true)
    }

    override fun fillItems(items: ArrayList<UItem>, adapter: UniversalAdapter) {
        items.add(
            UItem.asButton(
                BUTTON_PROVIDERS,
                R.drawable.entiny_ai_providers,
                LocaleController.getString(R.string.InuAiProvidersTitle),
                providersSummary(),
            )
        )
        items.add(UItem.asShadow(LocaleController.getString(R.string.InuAiProvidersSubtitle)))

        items.add(UItem.asHeader(LocaleController.getString(R.string.InuAiFeatures)))
        items.add(mkTwoLineEntry(ENTRY_VOICE, R.drawable.entiny_voice_to_text, LocaleController.getString(R.string.InuAiTranscribe), voiceSummary()))
        items.add(mkTwoLineEntry(ENTRY_EDITOR, R.drawable.entiny_ai_editor, LocaleController.getString(R.string.InuAiEditorTitle), composeSummary(Feature.EDITOR, !InuConfig.HIDE_AI_EDITOR.value)))
        items.add(UItem.asButton(ENTRY_TRANSLATION, R.drawable.entiny_translator, LocaleController.getString(R.string.InuTranslator)))
        items.add(mkTwoLineEntry(ENTRY_SUMMARY, R.drawable.entiny_ai_summary, LocaleController.getString(R.string.InuAiSummary), composeSummary(Feature.SUMMARY, InuConfig.AI_SUMMARY_ENABLED.value)))
        items.add(mkTwoLineCheckItem(TOGGLE_INSECURE, R.string.InuAiAllowInsecure, R.string.InuAiAllowInsecureInfo, InuConfig.AI_ALLOW_INSECURE.value))
        items.add(UItem.asShadow(null))

        items.add(UItem.asButton(BUTTON_ROLE, LocaleController.getString(R.string.InuAiRoles), roleSummary()))
        items.add(UItem.asShadow(LocaleController.getString(R.string.InuAiRolesSubtitle)))
    }

    override fun onClick(item: UItem, view: View, position: Int, x: Float, y: Float) {
        when (item.id) {
            BUTTON_PROVIDERS -> presentFragment(AiProvidersSettingsActivity())
            ENTRY_VOICE -> presentFragment(AiVoiceSettingsActivity())
            ENTRY_EDITOR -> presentFragment(AiEditorSettingsActivity())
            ENTRY_TRANSLATION -> presentFragment(TranslatorSettingsActivity())
            ENTRY_SUMMARY -> presentFragment(AiSummarySettingsActivity())
            TOGGLE_INSECURE -> view.updateSettingsCheck(InuConfig.AI_ALLOW_INSECURE.toggle())
            BUTTON_ROLE -> presentFragment(AiRolesSettingsActivity())
        }
    }

    private fun off() = LocaleController.getString(R.string.PasswordOff)

    private fun status(provider: AiProviderStore.Provider?, model: String): String {
        if (provider == null) return LocaleController.getString(R.string.InuAiProviderNotSet)
        return listOf(AiFeatureSupport.providerName(provider), model).filter { it.isNotBlank() }.joinToString(" • ")
    }

    private fun voiceSummary(): String {
        if (!InuConfig.AI_TRANSCRIBE_ENABLED.value) return off()
        val p = AiFeatureSupport.effectiveProvider(InuConfig.AI_VOICE_PROVIDER_ID.value, true)
        return status(p, p?.voiceModel.orEmpty())
    }

    private fun composeSummary(feature: Feature, enabled: Boolean): String {
        if (!enabled) return off()
        val provider = AiComposeHelper.providerFor(feature)
        return status(provider, provider?.chatModel.orEmpty())
    }

    private fun providersSummary(): String {
        val chat = AiProviderStore.chatProvider()?.let(AiFeatureSupport::providerName)
        val voice = AiProviderStore.voiceProvider()?.let(AiFeatureSupport::providerName)
        return when {
            chat == null && voice == null -> LocaleController.getString(R.string.InuAiProviderNotSet)
            chat == voice -> chat.orEmpty()
            else -> listOfNotNull(chat, voice).joinToString(" • ")
        }
    }

    private fun roleSummary(): String =
        AiRolesHelper.activeRoleText().trim().ifEmpty { LocaleController.getString(R.string.InuAiRolesAssistant) }

    companion object {
        private val BUTTON_PROVIDERS = InuUtils.generateId()
        private val ENTRY_VOICE = InuUtils.generateId()
        private val ENTRY_EDITOR = InuUtils.generateId()
        private val ENTRY_TRANSLATION = InuUtils.generateId()
        private val ENTRY_SUMMARY = InuUtils.generateId()
        private val TOGGLE_INSECURE = InuUtils.generateId()
        private val BUTTON_ROLE = InuUtils.generateId()

        @JvmField
        val PAGE = SearchRegistry.Page(
            slug = "ai-compose",
            titleRes = R.string.InuAiChatTitle,
            iconRes = R.drawable.entiny_ai_translation,
            factory = ::AiSettingsActivity,
            parentTitleRes = R.string.InuAiAndTranslator,
            entries = listOf(
                SearchRegistry.Entry("ai-roles-open", R.string.InuAiRoles, BUTTON_ROLE),
                SearchRegistry.Entry("ai-providers", R.string.InuAiProvidersTitle, BUTTON_PROVIDERS),
                SearchRegistry.Entry("ai-feature-voice", R.string.InuAiTranscribe, ENTRY_VOICE),
                SearchRegistry.Entry("ai-feature-editor", R.string.InuAiEditorTitle, ENTRY_EDITOR),
                SearchRegistry.Entry("ai-feature-summary", R.string.InuAiSummary, ENTRY_SUMMARY),
                SearchRegistry.Entry("ai-allow-insecure", R.string.InuAiAllowInsecure, TOGGLE_INSECURE),
            ),
        )
    }
}
