package desu.inugram.helpers.translate

import android.view.Gravity
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import desu.inugram.InuConfig
import desu.inugram.helpers.translate.engine.TranslationProvider
import desu.inugram.helpers.translate.engine.TranslationProviders
import kotlin.concurrent.thread
import org.telegram.messenger.AndroidUtilities
import org.telegram.messenger.FileLog
import org.telegram.messenger.LocaleController
import org.telegram.messenger.R
import org.telegram.ui.ActionBar.Theme
import org.telegram.ui.ActionBar.ThemeBind
import org.telegram.ui.Components.ItemOptions
import org.telegram.ui.Components.LayoutHelper
import org.telegram.ui.Components.TranslateAlert2

object SheetTranslatorHelper {
    private const val TELEGRAM_NAME = "Telegram"

    @JvmStatic
    fun attach(alert: TranslateAlert2, bar: FrameLayout, close: TextView) {
        if (!InuConfig.TRANSLATE_SHEET_SWITCHER.value) return
        addCopyButton(alert, bar, close)
        val title = alert.inu_title() ?: return
        setTitle(title, null)
        title.setOnClickListener {
            val options = ItemOptions.makeOptions(alert.container, title)
            fun add(name: CharSequence, provider: TranslationProvider?) {
                options.addChecked(alert.inu_sheetProvider === provider, name) {
                    if (alert.inu_sheetProvider === provider) return@addChecked
                    alert.inu_sheetProvider = provider
                    alert.inu_sheetTicket++
                    setTitle(title, provider)
                    alert.translate()
                }
            }
            add(TELEGRAM_NAME, null)
            TranslationProviders.all.filter { it.isConfigured() }.forEach { add(it.displayName(), it) }
            options.show()
        }
    }

    @JvmStatic
    fun intercept(alert: TranslateAlert2): Boolean {
        val provider = alert.inu_sheetProvider ?: return false
        val text = alert.inu_sourceText()
        if (text.isEmpty()) return false
        val language = alert.inu_targetLanguage().orEmpty().substringBefore('_').let { if (it == "nb") "no" else it }
        val ticket = ++alert.inu_sheetTicket
        alert.inu_showLoading()
        thread(name = "inu-sheet-translate") {
            val result = runCatching { provider.translate(text, language) }
            AndroidUtilities.runOnUIThread {
                if (ticket != alert.inu_sheetTicket || alert.isDismissed()) return@runOnUIThread
                alert.inu_showResult(result.getOrElse {
                    FileLog.e(it)
                    "${provider.displayName()}: ${it.message}"
                })
            }
        }
        return true
    }

    private fun setTitle(title: TextView, provider: TranslationProvider?) {
        title.text = "${provider?.displayName() ?: TELEGRAM_NAME} ▾"
    }

    private fun addCopyButton(alert: TranslateAlert2, bar: FrameLayout, close: TextView) {
        val context = close.context
        val copy = TextView(context).apply {
            gravity = Gravity.CENTER
            isSingleLine = true
            typeface = AndroidUtilities.bold()
            textSize = 14f
            text = LocaleController.getString(R.string.Copy)
            ThemeBind.textColor(this, Theme.key_featuredStickers_buttonText)
            background = Theme.AdaptiveRipple.filledRect(Theme.getColor(Theme.key_featuredStickers_addButton), 24f)
            setOnClickListener {
                AndroidUtilities.addToClipboard(alert.inu_resultText())
                text = "✓"
                AndroidUtilities.runOnUIThread({ text = LocaleController.getString(R.string.Copy) }, 1200)
            }
        }
        val place = close.layoutParams
        (close.parent as ViewGroup).removeView(close)
        val row = LinearLayout(context)
        row.addView(close, LayoutHelper.createLinear(0, 48, 1f))
        row.addView(copy, LayoutHelper.createLinear(0, 48, 1f, 8, 0, 0, 0))
        bar.addView(row, place)
    }
}
