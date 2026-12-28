package desu.inugram.ui.settings

import android.view.View
import desu.inugram.InuConfig
import desu.inugram.SearchRegistry
import desu.inugram.helpers.InuUtils
import desu.inugram.helpers.translate.TranslateHelper
import desu.inugram.helpers.translate.engine.BingProvider
import desu.inugram.helpers.translate.engine.MyMemoryProvider
import desu.inugram.helpers.translate.engine.EntinyTranslate
import desu.inugram.helpers.translate.engine.GoogleWebProvider
import desu.inugram.helpers.translate.engine.TranslationQueue
import desu.inugram.ui.showInputDialog
import org.telegram.messenger.LocaleController
import org.telegram.messenger.MessagesController
import org.telegram.messenger.NotificationCenter
import org.telegram.messenger.R
import org.telegram.ui.Cells.TextCheckCell
import org.telegram.ui.Components.TranslateAlert2
import org.telegram.ui.Components.UItem
import org.telegram.ui.Components.UniversalAdapter
import org.telegram.ui.RestrictedLanguagesSelectActivity

class TranslatorSettingsActivity : SettingsPageActivity() {
    override fun getTitle(): CharSequence = LocaleController.getString(R.string.InuTranslator)

    private val translateController get() = MessagesController.getInstance(currentAccount).translateController

    override fun onResume() {
        super.onResume()
        listView?.adapter?.update(true)
    }

    override fun fillItems(items: ArrayList<UItem>, adapter: UniversalAdapter) {
        items.add(UItem.asHeader(LocaleController.getString(R.string.InuTranslateSectionEngine)))
        items.add(
            UItem.asButton(
                BUTTON_PROVIDER,
                R.drawable.entiny_translation_provider,
                LocaleController.getString(R.string.InuTranslateProvider),
                EntinyTranslate.currentProviderName(currentAccount)
            )
        )
        if (EntinyTranslate.provider(currentAccount, 0L) === GoogleWebProvider) {
            items.add(mkTwoLineCheckItem(TOGGLE_TRANSLATE_AUTO_FALLBACK, R.string.InuTranslateAutoFallback, R.string.InuTranslateAutoFallbackInfo, InuConfig.TRANSLATE_AUTO_FALLBACK.value))
            if (InuConfig.TRANSLATE_AUTO_FALLBACK.value) {
                for ((id, provider) in FALLBACKS) {
                    items.add(UItem.asCheck(id, LocaleController.getString(provider.nameRes))
                        .setChecked(provider.id.toString() !in InuConfig.TRANSLATE_FALLBACK_EXCLUDED.value))
                }
            }
            items.add(mkTwoLineCheckItem(TOGGLE_TRANSLATE_NEW_GOOGLE, R.string.InuTranslateNewGoogle, R.string.InuTranslateNewGoogleInfo, InuConfig.TRANSLATE_NEW_GOOGLE.value))
        }
        items.add(UItem.asShadow(LocaleController.getString(R.string.InuTranslateProviderInfo)))
        items.add(mkTwoLineCheckItem(CHAT_CONTROLS, R.string.InuTranslateChatControls, R.string.InuTranslateChatControlsInfo, InuConfig.TRANSLATE_CHAT_CONTROLS.value))
        items.add(UItem.asShadow(null))
        items.add(UItem.asHeader(LocaleController.getString(R.string.InuTranslation)))
        items.add(
            UItem.asCheck(
                TOGGLE_SHOW_TRANSLATE_BUTTON,
                LocaleController.getString(R.string.ShowTranslateButton),
            ).setChecked(translateController.isContextTranslateEnabled)
        )
        items.add(
            UItem.asCheck(
                TOGGLE_SHOW_TRANSLATE_CHAT_BUTTON,
                LocaleController.getString(R.string.ShowTranslateChatButton),
            ).setChecked(translateController.isChatTranslateEnabled)
        )
        items.add(mkTwoLineCheckItem(TOGGLE_SHEET_SWITCHER, R.string.InuTranslateSheetSwitcher, R.string.InuTranslateSheetSwitcherInfo, InuConfig.TRANSLATE_SHEET_SWITCHER.value))
        items.add(mkTwoLineCheckItem(TOGGLE_AUTO_TRANSLATE_ALL, R.string.InuAutoTranslateAll, R.string.InuAutoTranslateAllInfo, InuConfig.AUTO_TRANSLATE_ALL.value))
        items.add(mkTwoLineCheckItem(TOGGLE_TRANSLATE_OUTGOING, R.string.InuTranslateOutgoing, R.string.InuTranslateOutgoingInfo, InuConfig.TRANSLATE_OUTGOING.value))
        items.add(mkTwoLineCheckItem(TOGGLE_INSTANT_TRANSLATE_BANNER, R.string.InuInstantTranslateBanner, R.string.InuInstantTranslateBannerInfo, InuConfig.INSTANT_TRANSLATE_BANNER.value))
        items.add(UItem.asShadow(null))

        items.add(UItem.asHeader(LocaleController.getString(R.string.InuTranslateSectionSending)))
        items.add(mkTwoLineCheckItem(TOGGLE_INPUT_TRANSLATE, R.string.InuInputTranslate, R.string.InuInputTranslateInfo, InuConfig.INPUT_TRANSLATE.value))
        items.add(mkTwoLineCheckItem(TOGGLE_TRANSLATE_IN_SEND_PREVIEW, R.string.InuTranslateInSendPreview, R.string.InuTranslateInSendPreviewInfo, InuConfig.TRANSLATE_IN_SEND_PREVIEW.value))
        items.add(mkTwoLineCheckItem(TOGGLE_TRANSLATE_ON_SEND, R.string.InuTranslateOnSend, R.string.InuTranslateOnSendInfo, InuConfig.TRANSLATE_ON_SEND.value))
        items.add(UItem.asShadow(null))

        items.add(UItem.asHeader(LocaleController.getString(R.string.InuLanguages)))
        items.add(
            UItem.asButton(
                BUTTON_TARGET_LANG,
                R.drawable.entiny_translation_target,
                LocaleController.getString(R.string.InuTranslationTarget),
                targetLangLabel(),
            )
        )
        items.add(
            UItem.asButton(
                BUTTON_OUTGOING_LANG,
                R.drawable.entiny_translation_outgoing,
                LocaleController.getString(R.string.InuTranslationTargetOutgoing),
                outgoingLangLabel(),
            )
        )
        items.add(
            UItem.asButton(
                BUTTON_DO_NOT_TRANSLATE,
                R.drawable.entiny_translation_exclude,
                LocaleController.getString(R.string.DoNotTranslate),
                doNotTranslateLabel(),
            )
        )
        items.add(mkTwoLineCheckItem(TOGGLE_AUTO_DETECT_LANG, R.string.InuTranslateAutoDetectLang, R.string.InuTranslateAutoDetectLangInfo, InuConfig.TRANSLATE_AUTO_DETECT_LANG.value))
        items.add(mkTwoLineCheckItem(TOGGLE_FORCE_TRANSLATE, R.string.InuForceTranslate, R.string.InuForceTranslateInfo, InuConfig.FORCE_TRANSLATE.value))
        items.add(mkTwoLineCheckItem(TOGGLE_IGNORE_TRANSLATIONS_DISABLED, R.string.InuIgnoreTranslationsDisabled, R.string.InuIgnoreTranslationsDisabledInfo, InuConfig.IGNORE_TRANSLATIONS_DISABLED.value))
        items.add(UItem.asShadow(null))

        items.add(UItem.asHeader(LocaleController.getString(R.string.InuTranslateSectionDisplay)))
        items.add(check(TOGGLE_IN_PLACE_TRANSLATION, R.string.InuInPlaceTranslation, InuConfig.IN_PLACE_TRANSLATION))
        if (InuConfig.IN_PLACE_TRANSLATION.value) {
            items.add(check(TOGGLE_TRANSLATE_WEB_PREVIEWS, R.string.InuTranslateWebPreviews, InuConfig.TRANSLATE_WEB_PREVIEWS))
            items.add(check(TOGGLE_KEEP_ORIGINAL, R.string.InuKeepOriginalAfterTranslation, InuConfig.KEEP_ORIGINAL_AFTER_TRANSLATION))
        }
        items.add(UItem.asShadow(null))

        items.add(UItem.asButton(OFFLINE, LocaleController.getString(R.string.InuTranslateOffline)))
        items.add(UItem.asButton(GLOSSARY, LocaleController.getString(R.string.InuTranslateGlossary)))
        items.add(UItem.asButton(CACHE, LocaleController.getString(R.string.ClearCache), org.telegram.messenger.AndroidUtilities.formatFileSize(TranslationQueue.cacheSize().toLong())))
        items.add(UItem.asShadow(LocaleController.getString(R.string.InuTranslateGlossaryInfo)))
    }

    private fun check(id: Int, textRes: Int, item: InuConfig.BoolItem): UItem =
        UItem.asCheck(id, LocaleController.getString(textRes)).setChecked(item.value)

    override fun onClick(item: UItem, view: View, position: Int, x: Float, y: Float) {
        // entiny: rebuild list on click because UItem.itemEquals ignores checked state
        FALLBACKS[item.id]?.let { provider ->
            val key = provider.id.toString()
            val excluded = InuConfig.TRANSLATE_FALLBACK_EXCLUDED.value
            val enabled = key in excluded
            InuConfig.TRANSLATE_FALLBACK_EXCLUDED.value = if (enabled) excluded - key else excluded + key
            TranslationQueue.configurationChanged()
            (view as? TextCheckCell)?.isChecked = enabled
            view.updateSettingsCheck(enabled)
            listView.adapter.update(true)
            return
        }
        BOOL_TOGGLES[item.id]?.let { config ->
            val new = config.toggle()
            if (item.id == TOGGLE_TRANSLATE_AUTO_FALLBACK || item.id == TOGGLE_TRANSLATE_NEW_GOOGLE) {
                TranslationQueue.configurationChanged()
            }
            (view as? TextCheckCell)?.isChecked = new
            view.updateSettingsCheck(new)
            if (item.id == TOGGLE_KEEP_ORIGINAL) {
                // entiny: updateInterfaces forces drawn message bubbles to reload merged translated bodies
                NotificationCenter.getInstance(currentAccount)
                    .postNotificationName(NotificationCenter.updateInterfaces, 0)
            }
            listView?.adapter?.update(true)
            return
        }
        when (item.id) {
            CACHE -> {
                TranslationQueue.clearCache()
                listView.adapter.update(true)
            }
            GLOSSARY -> showInputDialog(this, LocaleController.getString(R.string.InuTranslateGlossary),
                initialText = InuConfig.TRANSLATE_GLOSSARY.value, multiline = true) {
                InuConfig.TRANSLATE_GLOSSARY.value = it.trim()
                TranslationQueue.clearCache()
                true
            }
            OFFLINE -> presentFragment(OfflineLanguagesActivity())
            BUTTON_PROVIDER -> presentFragment(TranslateProviderSettingsActivity())

            TOGGLE_SHEET_SWITCHER -> view.updateSettingsCheck(InuConfig.TRANSLATE_SHEET_SWITCHER.toggle())

            TOGGLE_SHOW_TRANSLATE_BUTTON -> {
                val new = !translateController.isContextTranslateEnabled
                translateController.isContextTranslateEnabled = new
                (view as? TextCheckCell)?.isChecked = new
                NotificationCenter.getInstance(currentAccount)
                    .postNotificationName(NotificationCenter.updateSearchSettings)
            }

            TOGGLE_SHOW_TRANSLATE_CHAT_BUTTON -> {
                val new = !translateController.isChatTranslateEnabled
                translateController.isChatTranslateEnabled = new
                (view as? TextCheckCell)?.isChecked = new
                NotificationCenter.getInstance(currentAccount)
                    .postNotificationName(NotificationCenter.updateSearchSettings)
            }

            BUTTON_DO_NOT_TRANSLATE -> presentFragment(RestrictedLanguagesSelectActivity())

            BUTTON_TARGET_LANG -> presentFragment(TranslationTargetActivity())

            BUTTON_OUTGOING_LANG -> presentFragment(TranslationTargetActivity(outgoing = true))
        }
    }

    private fun targetLangLabel(): String {
        val code = TranslateHelper.resolveTargetLanguage()
        if (code.isEmpty()) return LocaleController.getString(R.string.InuTranslationTargetFollowApp)
        return TranslateAlert2.languageName(code)?.let { TranslateAlert2.capitalFirst(it) } ?: code.uppercase()
    }

    private fun outgoingLangLabel(): String {
        val code = InuConfig.INPUT_TRANSLATE_LANGUAGE.value
        if (code.isEmpty()) return LocaleController.getString(R.string.InuTranslationTargetSameAsIncoming)
        return TranslateAlert2.languageName(code)?.let { TranslateAlert2.capitalFirst(it) } ?: code.uppercase()
    }

    private fun doNotTranslateLabel(): String {
        val langs = RestrictedLanguagesSelectActivity.getRestrictedLanguages()
        if (langs.isEmpty()) return LocaleController.getString(R.string.None)
        if (langs.size > 2) return LocaleController.formatPluralString("Languages", langs.size)
        return langs.joinToString(", ") {
            TranslateAlert2.languageName(it)?.let { name -> TranslateAlert2.capitalFirst(name) } ?: it.uppercase()
        }
    }

    companion object {
        private val CACHE = InuUtils.generateId()
        private val OFFLINE = InuUtils.generateId()
        private val GLOSSARY = InuUtils.generateId()
        private val CHAT_CONTROLS = InuUtils.generateId()
        private val BUTTON_PROVIDER = InuUtils.generateId()
        private val TOGGLE_AUTO_TRANSLATE_ALL = InuUtils.generateId()
        private val TOGGLE_FORCE_TRANSLATE = InuUtils.generateId()
        private val TOGGLE_TRANSLATE_OUTGOING = InuUtils.generateId()
        private val TOGGLE_INPUT_TRANSLATE = InuUtils.generateId()
        private val TOGGLE_TRANSLATE_ON_SEND = InuUtils.generateId()
        private val TOGGLE_TRANSLATE_IN_SEND_PREVIEW = InuUtils.generateId()
        private val TOGGLE_IN_PLACE_TRANSLATION = InuUtils.generateId()
        private val TOGGLE_TRANSLATE_WEB_PREVIEWS = InuUtils.generateId()
        private val TOGGLE_KEEP_ORIGINAL = InuUtils.generateId()
        private val TOGGLE_AUTO_DETECT_LANG = InuUtils.generateId()
        private val TOGGLE_INSTANT_TRANSLATE_BANNER = InuUtils.generateId()
        private val TOGGLE_IGNORE_TRANSLATIONS_DISABLED = InuUtils.generateId()
        private val FALLBACKS = mapOf(InuUtils.generateId() to BingProvider, InuUtils.generateId() to MyMemoryProvider)
        private val TOGGLE_TRANSLATE_AUTO_FALLBACK = InuUtils.generateId()
        private val TOGGLE_TRANSLATE_NEW_GOOGLE = InuUtils.generateId()
        private val TOGGLE_SHOW_TRANSLATE_BUTTON = InuUtils.generateId()
        private val TOGGLE_SHEET_SWITCHER = InuUtils.generateId()
        private val TOGGLE_SHOW_TRANSLATE_CHAT_BUTTON = InuUtils.generateId()
        private val BUTTON_DO_NOT_TRANSLATE = InuUtils.generateId()
        private val BUTTON_TARGET_LANG = InuUtils.generateId()
        private val BUTTON_OUTGOING_LANG = InuUtils.generateId()

        private val BOOL_TOGGLES: Map<Int, InuConfig.BoolItem> = mapOf(
            CHAT_CONTROLS to InuConfig.TRANSLATE_CHAT_CONTROLS,
            TOGGLE_AUTO_TRANSLATE_ALL to InuConfig.AUTO_TRANSLATE_ALL,
            TOGGLE_FORCE_TRANSLATE to InuConfig.FORCE_TRANSLATE,
            TOGGLE_TRANSLATE_OUTGOING to InuConfig.TRANSLATE_OUTGOING,
            TOGGLE_INPUT_TRANSLATE to InuConfig.INPUT_TRANSLATE,
            TOGGLE_TRANSLATE_ON_SEND to InuConfig.TRANSLATE_ON_SEND,
            TOGGLE_TRANSLATE_IN_SEND_PREVIEW to InuConfig.TRANSLATE_IN_SEND_PREVIEW,
            TOGGLE_IN_PLACE_TRANSLATION to InuConfig.IN_PLACE_TRANSLATION,
            TOGGLE_TRANSLATE_WEB_PREVIEWS to InuConfig.TRANSLATE_WEB_PREVIEWS,
            TOGGLE_KEEP_ORIGINAL to InuConfig.KEEP_ORIGINAL_AFTER_TRANSLATION,
            TOGGLE_AUTO_DETECT_LANG to InuConfig.TRANSLATE_AUTO_DETECT_LANG,
            TOGGLE_INSTANT_TRANSLATE_BANNER to InuConfig.INSTANT_TRANSLATE_BANNER,
            TOGGLE_IGNORE_TRANSLATIONS_DISABLED to InuConfig.IGNORE_TRANSLATIONS_DISABLED,
            TOGGLE_TRANSLATE_AUTO_FALLBACK to InuConfig.TRANSLATE_AUTO_FALLBACK,
            TOGGLE_TRANSLATE_NEW_GOOGLE to InuConfig.TRANSLATE_NEW_GOOGLE,
        )

        @JvmField val PAGE = SearchRegistry.Page(
            slug = "translator",
            titleRes = R.string.InuTranslator,
            iconRes = R.drawable.entiny_translator,
            factory = ::TranslatorSettingsActivity,
            parentTitleRes = R.string.InuAiAndTranslator,
            entries = listOf(
                SearchRegistry.Entry("translate-offline", R.string.InuTranslateOffline, OFFLINE),
                SearchRegistry.Entry("translate-glossary", R.string.InuTranslateGlossary, GLOSSARY),
                SearchRegistry.Entry("translate-chat-controls", R.string.InuTranslateChatControls, CHAT_CONTROLS),
                SearchRegistry.Entry("translate-provider", R.string.InuTranslateProvider, BUTTON_PROVIDER),
                SearchRegistry.Entry("auto-translate-all", R.string.InuAutoTranslateAll, TOGGLE_AUTO_TRANSLATE_ALL),
                SearchRegistry.Entry("force-translate", R.string.InuForceTranslate, TOGGLE_FORCE_TRANSLATE),
                SearchRegistry.Entry("translate-outgoing", R.string.InuTranslateOutgoing, TOGGLE_TRANSLATE_OUTGOING),
                SearchRegistry.Entry("input-translate", R.string.InuInputTranslate, TOGGLE_INPUT_TRANSLATE),
                SearchRegistry.Entry("translate-on-send", R.string.InuTranslateOnSend, TOGGLE_TRANSLATE_ON_SEND),
                SearchRegistry.Entry("translate-in-send-preview", R.string.InuTranslateInSendPreview, TOGGLE_TRANSLATE_IN_SEND_PREVIEW),
                SearchRegistry.Entry("show-translate-button", R.string.ShowTranslateButton, TOGGLE_SHOW_TRANSLATE_BUTTON),
                SearchRegistry.Entry("translate-sheet-switcher", R.string.InuTranslateSheetSwitcher, TOGGLE_SHEET_SWITCHER),
                SearchRegistry.Entry("show-translate-chat-button", R.string.ShowTranslateChatButton, TOGGLE_SHOW_TRANSLATE_CHAT_BUTTON),
                SearchRegistry.Entry("translation-target", R.string.InuTranslationTarget, BUTTON_TARGET_LANG),
                SearchRegistry.Entry("translation-target-outgoing", R.string.InuTranslationTargetOutgoing, BUTTON_OUTGOING_LANG),
                SearchRegistry.Entry("do-not-translate", R.string.DoNotTranslate, BUTTON_DO_NOT_TRANSLATE),
                SearchRegistry.Entry("in-place-translation", R.string.InuInPlaceTranslation, TOGGLE_IN_PLACE_TRANSLATION),
                SearchRegistry.Entry("translate-web-previews", R.string.InuTranslateWebPreviews, TOGGLE_TRANSLATE_WEB_PREVIEWS),
                SearchRegistry.Entry("keep-original-after-translation", R.string.InuKeepOriginalAfterTranslation, TOGGLE_KEEP_ORIGINAL),
                SearchRegistry.Entry("translate-auto-detect-lang", R.string.InuTranslateAutoDetectLang, TOGGLE_AUTO_DETECT_LANG),
                SearchRegistry.Entry("instant-translate-banner", R.string.InuInstantTranslateBanner, TOGGLE_INSTANT_TRANSLATE_BANNER),
                SearchRegistry.Entry("ignore-translations-disabled", R.string.InuIgnoreTranslationsDisabled, TOGGLE_IGNORE_TRANSLATIONS_DISABLED),
                SearchRegistry.Entry("translate-auto-fallback", R.string.InuTranslateAutoFallback, TOGGLE_TRANSLATE_AUTO_FALLBACK),
                SearchRegistry.Entry("translate-new-google", R.string.InuTranslateNewGoogle, TOGGLE_TRANSLATE_NEW_GOOGLE),
            ),
        )
    }
}
