package desu.inugram.ui.settings

import android.view.View
import desu.inugram.InuConfig
import desu.inugram.SearchRegistry
import desu.inugram.helpers.InuUtils
import desu.inugram.ui.showInputDialog
import org.telegram.messenger.LocaleController
import org.telegram.messenger.R
import org.telegram.ui.Components.UItem
import org.telegram.ui.Components.UniversalAdapter

class AiVoiceSettingsActivity : AiTaskSettingsActivity(
    true,
    InuConfig.AI_VOICE_PROVIDER_ID,
    InuConfig.AI_VOICE_MODEL,
    BUTTON_PROVIDER,
    BUTTON_MODEL,
) {

    override fun getTitle(): CharSequence = LocaleController.getString(R.string.InuAiTranscribe)

    override fun fillItems(items: ArrayList<UItem>, adapter: UniversalAdapter) {
        val provider = taskProvider()
        addTaskItems(
            items,
            mkTwoLineCheckItem(
                TOGGLE_ENABLED,
                R.string.InuAiTranscribe,
                R.string.InuAiTranscribeInfo,
                InuConfig.AI_TRANSCRIBE_ENABLED.value,
            ),
            provider,
        )

        items.add(UItem.asHeader(LocaleController.getString(R.string.InuAiSectionRecognition)))
        items.add(
            UItem.asButton(
                BUTTON_LANGUAGE,
                LocaleController.getString(R.string.InuAiTranscribeLanguage),
                InuConfig.AI_TRANSCRIBE_LANGUAGE.value.ifBlank { LocaleController.getString(R.string.InuAiTranscribeLanguageAuto) },
            )
        )
        items.add(
            UItem.asButton(
                BUTTON_PROMPT,
                LocaleController.getString(R.string.InuAiTranscribePrompt),
                InuConfig.AI_TRANSCRIBE_PROMPT.value.ifBlank { LocaleController.getString(R.string.PasswordOff) },
            )
        )
        items.add(UItem.asShadow(LocaleController.getString(R.string.InuAiTranscribePromptInfo)))

        items.add(
            mkTwoLineCheckItem(
                TOGGLE_LOCAL_STT,
                R.string.SpeechToTextOnDevice2,
                0,
                InuConfig.ENABLE_LOCAL_SPEECH_TO_TEXT.value,
            )
        )
        items.add(UItem.asShadow(null))
    }

    override fun onClick(item: UItem, view: View, position: Int, x: Float, y: Float) {
        if (onTaskClick(item.id)) return
        when (item.id) {
            TOGGLE_ENABLED -> view.updateSettingsCheck(InuConfig.AI_TRANSCRIBE_ENABLED.toggle())
            TOGGLE_LOCAL_STT -> view.updateSettingsCheck(InuConfig.ENABLE_LOCAL_SPEECH_TO_TEXT.toggle())
            BUTTON_LANGUAGE -> showInputDialog(
                this,
                LocaleController.getString(R.string.InuAiTranscribeLanguage),
                hint = "en, uk, ru",
                initialText = InuConfig.AI_TRANSCRIBE_LANGUAGE.value,
                selectAll = true,
            ) { text ->
                InuConfig.AI_TRANSCRIBE_LANGUAGE.value = text.trim()
                listView?.adapter?.update(true)
                true
            }
            BUTTON_PROMPT -> showInputDialog(
                this,
                LocaleController.getString(R.string.InuAiTranscribePrompt),
                initialText = InuConfig.AI_TRANSCRIBE_PROMPT.value,
                selectAll = true,
                multiline = true,
            ) { text ->
                InuConfig.AI_TRANSCRIBE_PROMPT.value = text.trim()
                listView?.adapter?.update(true)
                true
            }
        }
    }

    companion object {
        private val TOGGLE_ENABLED = InuUtils.generateId()
        private val BUTTON_PROVIDER = InuUtils.generateId()
        private val BUTTON_MODEL = InuUtils.generateId()
        private val BUTTON_LANGUAGE = InuUtils.generateId()
        private val BUTTON_PROMPT = InuUtils.generateId()
        private val TOGGLE_LOCAL_STT = InuUtils.generateId()

        @JvmField
        val PAGE = SearchRegistry.Page(
            slug = "ai-voice",
            titleRes = R.string.InuAiTranscribe,
            iconRes = R.drawable.entiny_voice_to_text,
            factory = ::AiVoiceSettingsActivity,
            parentTitleRes = R.string.InuAiAndTranslator,
            entries = listOf(
                SearchRegistry.Entry("ai-transcribe-enabled", R.string.InuAiTranscribe, TOGGLE_ENABLED),
                SearchRegistry.Entry("ai-voice-provider", R.string.InuAiFeatureProvider, BUTTON_PROVIDER),
                SearchRegistry.Entry("ai-voice-model", R.string.InuAiTranscribeModel, BUTTON_MODEL),
                SearchRegistry.Entry("ai-transcribe-language", R.string.InuAiTranscribeLanguage, BUTTON_LANGUAGE),
                SearchRegistry.Entry("ai-transcribe-prompt", R.string.InuAiTranscribePrompt, BUTTON_PROMPT),
                SearchRegistry.Entry("enable-local-speech-to-text", R.string.SpeechToTextOnDevice2, TOGGLE_LOCAL_STT),
            ),
        )
    }
}
