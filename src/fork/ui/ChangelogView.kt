package desu.inugram.ui

import android.annotation.SuppressLint
import android.content.Context
import android.util.TypedValue
import android.widget.TextView
import desu.inugram.helpers.translate.TranslationProviderHelper
import org.telegram.messenger.AndroidUtilities
import org.telegram.messenger.TranslateController
import org.telegram.tgnet.ConnectionsManager
import org.telegram.tgnet.TLRPC
import org.telegram.ui.ActionBar.Theme
import org.telegram.ui.Components.TranslateAlert2
import org.telegram.ui.RestrictedLanguagesSelectActivity

@SuppressLint("ViewConstructor")
class ChangelogView(
    context: Context,
    private val account: Int,
    private val lines: List<String>,
    private val sourceLanguage: String,
    private val onFailed: Runnable,
) : TextView(context) {
    private var translated: List<String>? = null
    private var loading = false

    var showTranslation = false
        set(value) {
            field = value
            render()
            if (isAttachedToWindow) maybeTranslate()
        }

    init {
        setTextSize(TypedValue.COMPLEX_UNIT_DIP, 15f)
        setTextColor(Theme.getColor(Theme.key_windowBackgroundWhiteBlackText))
        setLineSpacing(AndroidUtilities.dp(3f).toFloat(), 1f)
        setPadding(
            AndroidUtilities.dp(23f),
            AndroidUtilities.dp(4f),
            AndroidUtilities.dp(23f),
            AndroidUtilities.dp(12f),
        )
        render()
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        maybeTranslate()
    }

    private fun render() {
        text = (translated?.takeIf { showTranslation } ?: lines).joinToString("\n") { "– $it" }
        alpha = if (loading && showTranslation) 0.5f else 1f
    }

    private fun maybeTranslate() {
        if (!showTranslation || loading || translated != null) return
        loading = true
        render()
        translate(account, lines, sourceLanguage) {
            loading = false
            translated = it
            render()
            if (it == null && showTranslation) onFailed.run()
        }
    }

    companion object {
        private const val MAX_TEXTS_PER_REQUEST = 20

        private val cache = HashMap<List<String>, List<String>>()

        private fun getTargetLanguage(): String = TranslateController.normalizeLanguage(TranslateAlert2.getToLanguage())

        fun canTranslate(sourceLanguage: String): Boolean =
            getTargetLanguage().substringBefore('-') != sourceLanguage &&
                sourceLanguage !in RestrictedLanguagesSelectActivity.getRestrictedLanguages()

        private fun translate(account: Int, lines: List<String>, sourceLanguage: String, callback: (List<String>?) -> Unit) {
            val language = getTargetLanguage()
            val key = lines + language + TranslationProviderHelper.getCacheSuffix()
            cache[key]?.let {
                callback(it)
                return
            }

            val chunks = lines.chunked(MAX_TEXTS_PER_REQUEST)
            val results = arrayOfNulls<List<String>>(chunks.size)
            var pending = chunks.size
            chunks.forEachIndexed { index, chunk ->
                val req = TLRPC.TL_messages_translateText().apply {
                    flags = flags or 2
                    to_lang = language
                }
                for (line in chunk) {
                    val source = TLRPC.TL_textWithEntities().apply { text = line }
                    TranslationProviderHelper.setSourceLanguage(source, sourceLanguage)
                    req.text.add(source)
                }
                ConnectionsManager.getInstance(account).sendRequest(req) { res, _ ->
                    AndroidUtilities.runOnUIThread {
                        results[index] = (res as? TLRPC.TL_messages_translateResult)?.result
                            ?.map { it.text.orEmpty() }
                            ?.takeIf { it.size == chunk.size && it.none(String::isEmpty) }
                        if (--pending > 0) return@runOnUIThread
                        val result = if (null in results) null else results.flatMap { it.orEmpty() }
                        if (result != null) cache[key] = result
                        callback(result)
                    }
                }
            }
        }
    }
}
