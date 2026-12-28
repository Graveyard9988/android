package desu.inugram.ui.settings

import desu.inugram.SearchRegistry
import desu.inugram.helpers.translate.engine.GoogleWebProvider
import android.text.InputType
import android.view.View
import desu.inugram.InuConfig
import desu.inugram.helpers.InuUtils
import desu.inugram.helpers.ai.AiComposeHelper
import desu.inugram.helpers.ai.AiModelsHelper
import desu.inugram.helpers.translate.engine.EntinyTranslate
import desu.inugram.helpers.translate.engine.TranslationProviders
import desu.inugram.ui.showInputDialog
import org.telegram.messenger.LocaleController
import org.telegram.messenger.MessagesController
import org.telegram.messenger.R
import org.telegram.messenger.AndroidUtilities
import org.telegram.messenger.LocaleController.getString
import org.telegram.ui.ActionBar.AlertDialog
import desu.inugram.helpers.translate.TranslateHelper
import desu.inugram.helpers.translate.engine.DeepLProvider
import desu.inugram.helpers.translate.engine.LibreProvider
import desu.inugram.helpers.translate.engine.LlmProvider
import org.telegram.ui.Components.BulletinFactory
import org.telegram.ui.Components.UItem
import org.telegram.ui.Components.UniversalAdapter

class TranslateProviderSettingsActivity : SettingsPageActivity() {

    override fun getTitle(): CharSequence = LocaleController.getString(R.string.InuTranslateProvider)

    override fun fillItems(items: ArrayList<UItem>, adapter: UniversalAdapter) {
        val provider = InuConfig.TRANSLATE_PROVIDER.value
        items.add(UItem.asHeader(LocaleController.getString(R.string.InuTranslateProviderSection)))
        items.add(UItem.asRadio(PROVIDER_BASE + TranslationProviders.PROVIDER_TELEGRAM, LocaleController.getString(R.string.InuTranslateProviderTelegram)).also { it.checked = provider == TranslationProviders.PROVIDER_TELEGRAM })
        for (p in TranslationProviders.all) {
            val name = if (p.isConfigured() || p.id == TranslationProviders.PROVIDER_LOCAL) p.displayName() else TranslationProviders.missingConfiguration(p)
            items.add(UItem.asRadio(PROVIDER_BASE + p.id, name).also { it.checked = provider == p.id })
        }
        // entiny: providers that plugins registered, picked the same way
        TranslationProviders.plugins().forEachIndexed { index, p ->
            val key = p.pluginKey
            items.add(UItem.asRadio(PLUGIN_BASE + index, p.displayName()).also {
                it.checked = provider == TranslationProviders.PROVIDER_PLUGIN && InuConfig.TRANSLATION_PROVIDER.value == key
            })
        }
        items.add(UItem.asShadow(LocaleController.getString(R.string.InuTranslateProviderInfo)))

        val active = EntinyTranslate.provider(currentAccount, 0L)
        if (active != null) {
            items.add(UItem.asButton(TEST, getString(if (testing) R.string.Loading else R.string.InuTranslateTest), active.displayName()))
            items.add(UItem.asShadow(null))
        }
        when (provider) {
            TranslationProviders.PROVIDER_GOOGLE -> fieldRow(items, googleWebKey)
            TranslationProviders.PROVIDER_CLOUD -> fieldRow(items, cloudKey)
            TranslationProviders.PROVIDER_LIBRE -> {
                fieldRow(items, libreUrl)
                fieldRow(items, libreKey)
            }
            TranslationProviders.PROVIDER_LOCAL -> items.add(UItem.asButton(OFFLINE, getString(R.string.InuTranslateOffline)))
            TranslationProviders.PROVIDER_DEEPL -> {
                fieldRow(items, deeplKey)
                items.add(UItem.asShadow(null))
            }

            TranslationProviders.PROVIDER_LLM -> {
                val profile = LlmProvider.profile()
                val custom = InuConfig.TRANSLATE_AI_ID.value.isEmpty()
                items.add(UItem.asButton(PROFILE, getString(R.string.InuAiFeatureProvider),
                    if (custom) getString(R.string.Default) else profile?.name ?: getString(R.string.InuAiProviderNotSet)))
                if (custom) {
                    fieldRow(items, llmUrl)
                    items.add(UItem.asButton(BUTTON_DETECT_LLM, getString(R.string.InuAiProviderDetect)))
                    fieldRow(items, llmKey)
                    fieldRow(items, llmModel)
                } else {
                    items.add(UItem.asButton(PROFILE_MODEL, getString(R.string.InuTranslateLlmModel),
                        AiFeatureSupport.modelLabel(InuConfig.TRANSLATE_AI_MODEL.value, profile, false)))
                }
                items.add(UItem.asButton(BUTTON_PICK_MODEL, getString(R.string.InuAiModelPickerTitle)))
                val style = InuConfig.TRANSLATE_STYLE.value.coerceIn(styles.indices)
                items.add(UItem.asButton(STYLE, getString(R.string.InuTranslateStyle), getString(styles[style])))
                if (style == 6 || style == 0) fieldRow(items, llmPrompt)
                items.add(UItem.asShadow(null))

                // entiny: keep slider instances as fields so rebuilding items does not reset thumb mid-drag
                if (contextSlider == null) contextSlider = SliderCell(
                    context,
                    min = 0f,
                    max = 20f,
                    defaultValue = InuConfig.TRANSLATE_LLM_CONTEXT.default.toFloat(),
                    initialValue = InuConfig.TRANSLATE_LLM_CONTEXT.value.toFloat(),
                    step = 1f,
                    title = LocaleController.getString(R.string.InuTranslateLlmContext),
                    format = { if (it <= 0f) LocaleController.getString(R.string.NotificationsOff) else it.toInt().toString() },
                    onChanged = { InuConfig.TRANSLATE_LLM_CONTEXT.value = it.toInt() },
                )
                items.add(UItem.asCustom(contextSlider))
                items.add(UItem.asShadow(LocaleController.getString(R.string.InuTranslateLlmContextInfo)))

                if (temperatureSlider == null) temperatureSlider = SliderCell(
                    context,
                    min = 0f,
                    max = 1f,
                    defaultValue = InuConfig.TRANSLATE_LLM_TEMPERATURE.default,
                    initialValue = InuConfig.TRANSLATE_LLM_TEMPERATURE.value,
                    step = 0.05f,
                    title = LocaleController.getString(R.string.InuTranslateLlmTemperature),
                    format = { String.format(java.util.Locale.US, "%.2f", it) },
                    onChanged = {
                        InuConfig.TRANSLATE_LLM_TEMPERATURE.value = it
                        EntinyTranslate.onProviderChanged()
                    },
                )
                items.add(UItem.asCustom(temperatureSlider))
                items.add(UItem.asShadow(LocaleController.getString(R.string.InuTranslateLlmTemperatureInfo)))
            }

            TranslationProviders.PROVIDER_MICROSOFT -> {
                fieldRow(items, microsoftKey)
                fieldRow(items, microsoftRegion)
                items.add(UItem.asShadow(null))
            }
        }
    }

    private var contextSlider: SliderCell? = null
    private var temperatureSlider: SliderCell? = null

    private var testing = false
    private val styles = intArrayOf(R.string.Default, R.string.InuTranslateNatural, R.string.InuTranslateLiteral,
        R.string.InuTranslateBusiness, R.string.InuTranslateCasual, R.string.InuTranslateTechnical, R.string.InuTranslateCustom)

    // entiny: a value is edited in a dialog, not inline, so the keyboard never covers a field in the middle of the list
    private class Field(
        val titleRes: Int,
        val config: InuConfig.StringItem,
        val icon: Int,
        val secret: Boolean = false,
        val inputType: Int = InputType.TYPE_CLASS_TEXT,
        val multiline: Boolean = false,
    ) {
        val id: Int = InuUtils.generateId()
    }

    private val deeplKey = Field(R.string.InuTranslateDeepLApiKey, InuConfig.TRANSLATE_DEEPL_KEY, R.drawable.msg_secret, secret = true, inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD)
    private val llmUrl = Field(R.string.InuTranslateLlmEndpointUrl, InuConfig.TRANSLATE_LLM_URL, R.drawable.entiny_globe, inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_URI)
    private val llmKey = Field(R.string.InuTranslateLlmApiKey, InuConfig.TRANSLATE_LLM_KEY, R.drawable.msg_secret, secret = true, inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD)
    private val llmModel = Field(R.string.InuTranslateLlmModel, InuConfig.TRANSLATE_LLM_MODEL, R.drawable.entiny_sparkles)
    private val llmPrompt = Field(R.string.InuTranslateLlmPrompt, InuConfig.TRANSLATE_LLM_PROMPT, R.drawable.entiny_message_design, multiline = true)
    private val microsoftKey = Field(R.string.InuTranslateMicrosoftApiKey, InuConfig.TRANSLATE_MICROSOFT_KEY, R.drawable.msg_secret, secret = true, inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD)
    private val microsoftRegion = Field(R.string.InuTranslateMicrosoftRegion, InuConfig.TRANSLATE_MICROSOFT_REGION, R.drawable.entiny_globe)
    private val googleWebKey = deeplKey.copyFor(InuConfig.TRANSLATE_GOOGLE_WEB_KEY)
    private val cloudKey = deeplKey.copyFor(InuConfig.TRANSLATE_CLOUD_KEY)
    private val libreKey = deeplKey.copyFor(InuConfig.TRANSLATE_LIBRE_KEY)
    private val libreUrl = Field(R.string.InuAiEndpointUrl, InuConfig.TRANSLATE_LIBRE_URL, R.drawable.entiny_globe, inputType = llmUrl.inputType)
    private fun Field.copyFor(item: InuConfig.StringItem) = Field(R.string.InuAiApiKeyHint, item, icon, true, inputType)
    private val fields = listOf(googleWebKey, cloudKey, libreKey, libreUrl, deeplKey, llmUrl, llmKey, llmModel, llmPrompt, microsoftKey, microsoftRegion)

    private fun fieldRow(items: ArrayList<UItem>, field: Field) {
        val value = field.config.value
        val shown = when {
            value.isEmpty() -> LocaleController.getString(R.string.None)
            field.secret -> "••••••••"
            else -> value
        }
        items.add(mkTwoLineEntry(field.id, field.icon, LocaleController.getString(field.titleRes), shown))
    }

    private fun editField(field: Field) {
        showInputDialog(
            this,
            LocaleController.getString(field.titleRes),
            initialText = field.config.value,
            selectAll = true,
            inputType = field.inputType,
            multiline = field.multiline,
        ) { input ->
            field.config.value = input.trim()
            EntinyTranslate.onProviderChanged()
            listView?.adapter?.update(true)
            true
        }
    }

    override fun onClick(item: UItem, view: View, position: Int, x: Float, y: Float) {
        when (item.id) {
            TEST -> return checkConnection()
            OFFLINE -> {
                presentFragment(OfflineLanguagesActivity())
                return
            }
            PROFILE -> return AiFeatureSupport.pickProvider(this, false, InuConfig.TRANSLATE_AI_ID.value) {
                if (it != InuConfig.TRANSLATE_AI_ID.value) InuConfig.TRANSLATE_AI_MODEL.value = ""
                InuConfig.TRANSLATE_AI_ID.value = it
                EntinyTranslate.onProviderChanged()
                listView.adapter.update(true)
            }
            PROFILE_MODEL -> {
                editField(Field(R.string.InuTranslateLlmModel, InuConfig.TRANSLATE_AI_MODEL, R.drawable.entiny_sparkles))
                return
            }
            STYLE -> {
                showDialog(RadioDialogBuilder(view.context, resourceProvider)
                    .setTitle(getString(R.string.InuTranslateStyle))
                    .setItems(Array<CharSequence>(styles.size) { getString(styles[it]) }, InuConfig.TRANSLATE_STYLE.value.coerceIn(styles.indices)) { dialog, which ->
                        dialog.dismiss()
                        InuConfig.TRANSLATE_STYLE.value = which
                        EntinyTranslate.onProviderChanged()
                        listView.adapter.update(true)
                    }.create())
                return
            }
        }
        fields.firstOrNull { it.id == item.id }?.let {
            editField(it)
            return
        }
        if (item.id == BUTTON_DETECT_LLM) {
            detectLlmEndpoint()
            return
        }
        if (item.id == BUTTON_PICK_MODEL) {
            if (InuConfig.TRANSLATE_AI_ID.value.isEmpty()) pickLlmModel()
            else AiFeatureSupport.pickModel(this, LlmProvider.profile(), false, InuConfig.TRANSLATE_AI_MODEL.value) {
                InuConfig.TRANSLATE_AI_MODEL.value = it
                EntinyTranslate.onProviderChanged()
                listView.adapter.update(true)
            }
            return
        }
        if (item.id == PROVIDER_BASE || TranslationProviders.all.any { item.id == PROVIDER_BASE + it.id }) {
            val newProvider = item.id - PROVIDER_BASE
            // entiny: a built-in provider hands Telegram's own translation requests back to the app's engine
            InuConfig.TRANSLATION_PROVIDER.value = ""
            if (newProvider != InuConfig.TRANSLATE_PROVIDER.value) {
                InuConfig.TRANSLATE_PROVIDER.value = newProvider
                EntinyTranslate.onProviderChanged()
                org.telegram.messenger.NotificationCenter.getInstance(currentAccount).postNotificationName(org.telegram.messenger.NotificationCenter.newsSettingsUpdated)
                unlockStockTranslateButton()
            }
            listView.adapter.update(true)
        } else if (item.id in PLUGIN_BASE..(PLUGIN_BASE + 99)) {
            val key = TranslationProviders.plugins().getOrNull(item.id - PLUGIN_BASE)?.pluginKey
            if (key != null) {
                InuConfig.TRANSLATION_PROVIDER.value = key
                InuConfig.TRANSLATE_PROVIDER.value = TranslationProviders.PROVIDER_PLUGIN
                EntinyTranslate.onProviderChanged()
                org.telegram.messenger.NotificationCenter.getInstance(currentAccount).postNotificationName(org.telegram.messenger.NotificationCenter.newsSettingsUpdated)
                unlockStockTranslateButton()
            }
            listView.adapter.update(true)
        }
    }

    private fun checkConnection() {
        if (testing) return
        val provider = EntinyTranslate.provider(currentAccount, 0L) ?: return
        val target = TranslateHelper.currentTargetLanguage().ifBlank { "en" }
        val sample = if (target.startsWith("en")) "Bonjour tout le monde" else "Hello, world!"
        testing = true
        listView.adapter.update(true)
        desu.inugram.helpers.ai.AiProtocol.worker.execute {
            val start = android.os.SystemClock.elapsedRealtime()
            val result = runCatching {
                if (!provider.isConfigured()) error(getString(R.string.InuTranslateProviderNotConfigured))
                val text = if (provider === GoogleWebProvider) GoogleWebProvider.probe(sample, target) else provider.translate(sample, target)
                if (text.isBlank()) error(getString(R.string.TranslationFailedAlert1))
                val elapsed = android.os.SystemClock.elapsedRealtime() - start
                buildString {
                    append(text).append(" · ").append(elapsed).append(" ms")
                    if (provider === DeepLProvider) runCatching { DeepLProvider.remaining() }.getOrNull()?.let {
                        append("\n").append(LocaleController.formatString(R.string.InuTranslateRemaining, it.toString()))
                    }
                    if (provider === LibreProvider) runCatching { LibreProvider.languages() }.getOrNull()?.let {
                        append("\n").append(it.joinToString(", "))
                    }
                }
            }
            AndroidUtilities.runOnUIThread {
                testing = false
                val host = parentActivity ?: return@runOnUIThread
                listView?.adapter?.update(true)
                if (EntinyTranslate.provider(currentAccount, 0L)?.id != provider.id) return@runOnUIThread
                showDialog(AlertDialog.Builder(host, resourceProvider).setTitle(provider.displayName())
                    .setMessage(result.getOrElse { it.localizedMessage ?: getString(R.string.UnknownError) })
                    .setPositiveButton(getString(R.string.OK), null).create())
            }
        }
    }

    private fun detectLlmEndpoint() {
        val url = InuConfig.TRANSLATE_LLM_URL.value.trim()
        val key = InuConfig.TRANSLATE_LLM_KEY.value.trim()
        if (url.isBlank()) {
            BulletinFactory.of(this).createErrorBulletin(LocaleController.getString(R.string.InuTranslateLlmEndpointUrl)).show()
            return
        }
        AiModelsHelper.detectEndpoint(url, key) { result ->
            if (parentActivity == null || InuConfig.TRANSLATE_LLM_URL.value.trim() != url ||
                InuConfig.TRANSLATE_LLM_KEY.value.trim() != key) return@detectEndpoint
            result.onSuccess { base ->
                InuConfig.TRANSLATE_LLM_URL.value = base
                EntinyTranslate.onProviderChanged()
                listView?.adapter?.update(true)
                BulletinFactory.of(this).createSimpleBulletin(R.raw.info, LocaleController.formatString(R.string.InuAiProviderDetected, base)).show()
            }.onFailure {
                val message = (it as? AiModelsHelper.InsecureEndpointException)?.message
                    ?: LocaleController.getString(R.string.InuAiProviderDetectFailed)
                BulletinFactory.of(this).createErrorBulletin(message).show()
            }
        }
    }

    private fun pickLlmModel() {
        val url = AiComposeHelper.normalizeBase(InuConfig.TRANSLATE_LLM_URL.value.trim())
        val key = InuConfig.TRANSLATE_LLM_KEY.value.trim()
        if (url.isBlank()) {
            BulletinFactory.of(this).createErrorBulletin(LocaleController.getString(R.string.InuTranslateLlmEndpointUrl)).show()
            return
        }
        AiModelsHelper.fetchOpenAiCompatModels(url, key) { result ->
            if (parentActivity == null || AiComposeHelper.normalizeBase(InuConfig.TRANSLATE_LLM_URL.value) != url ||
                InuConfig.TRANSLATE_LLM_KEY.value.trim() != key) return@fetchOpenAiCompatModels
            val models = result.getOrNull().orEmpty()
            if (models.isEmpty()) {
                BulletinFactory.of(this).createErrorBulletin(result.exceptionOrNull()?.message ?: LocaleController.getString(R.string.InuAiTranscribeFetchModelsFailed)).show()
                return@fetchOpenAiCompatModels
            }
            val builder = android.app.AlertDialog.Builder(parentActivity)
            builder.setTitle(LocaleController.getString(R.string.InuAiModelPickerTitle))
            builder.setItems(models.toTypedArray()) { _, which ->
                InuConfig.TRANSLATE_LLM_MODEL.value = models[which]
                EntinyTranslate.onProviderChanged()
                listView?.adapter?.update(true)
            }
            builder.show()
        }
    }

    // entiny: enable stock translate buttons automatically so configured provider is immediately accessible
    private fun unlockStockTranslateButton() {
        val controller = MessagesController.getInstance(currentAccount).translateController
        if (!controller.isContextTranslateEnabled) controller.setContextTranslateEnabled(true)
        if (!controller.isChatTranslateEnabled) controller.setChatTranslateEnabled(true)
    }

    companion object {
        private const val PROVIDER_BASE = 24000
        private const val PLUGIN_BASE = 24100
        private val TEST = InuUtils.generateId()
        private val PROFILE = InuUtils.generateId()
        private val PROFILE_MODEL = InuUtils.generateId()
        private val STYLE = InuUtils.generateId()
        private val OFFLINE = InuUtils.generateId()
        private val BUTTON_DETECT_LLM = InuUtils.generateId()
        private val BUTTON_PICK_MODEL = InuUtils.generateId()

        @JvmField
        val PAGE = SearchRegistry.Page(
            slug = "translate-provider-page",
            titleRes = R.string.InuTranslateProvider,
            iconRes = R.drawable.entiny_globe,
            factory = ::TranslateProviderSettingsActivity,
            parentTitleRes = R.string.InuAiAndTranslator,
            autoCollect = false,
            entries = listOf(
                SearchRegistry.Entry("translate-test", R.string.InuTranslateTest, TEST),
                SearchRegistry.Entry("translate-provider-offline", R.string.InuTranslateOffline, OFFLINE),
                SearchRegistry.Entry("translate-llm-profile", R.string.InuAiFeatureProvider, PROFILE),
                SearchRegistry.Entry("translate-llm-model", R.string.InuTranslateLlmModel, PROFILE_MODEL),
                SearchRegistry.Entry("translate-llm-detect", R.string.InuAiProviderDetect, BUTTON_DETECT_LLM),
                SearchRegistry.Entry("translate-llm-pick-model", R.string.InuAiModelPickerTitle, BUTTON_PICK_MODEL),
                SearchRegistry.Entry("translate-llm-style", R.string.InuTranslateStyle, STYLE),
            ),
        )
    }
}
