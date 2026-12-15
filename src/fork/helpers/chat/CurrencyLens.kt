package desu.inugram.helpers.chat

import android.graphics.RectF
import android.text.Spannable
import android.text.Spanned
import android.text.TextPaint
import android.text.style.CharacterStyle
import android.text.style.ClickableSpan
import android.text.style.URLSpan
import android.view.Gravity
import android.view.View
import androidx.core.graphics.ColorUtils
import desu.inugram.InuConfig
import desu.inugram.helpers.pillstack.ExchangeRates
import desu.inugram.helpers.pillstack.PillCurrencies
import org.telegram.messenger.AndroidUtilities
import org.telegram.messenger.LocaleController.getString
import org.telegram.messenger.MessageObject
import org.telegram.messenger.R
import org.telegram.ui.ActionBar.AlertDialog
import org.telegram.ui.ActionBar.BaseFragment
import org.telegram.ui.Cells.ChatMessageCell
import org.telegram.ui.ChatActivity
import org.telegram.ui.Components.BulletinFactory
import org.telegram.ui.Components.ItemOptions
import org.telegram.ui.Components.TextStyleSpan
import java.lang.ref.WeakReference

object CurrencyLens {
    private class PriceSpan(val amount: CurrencyAmounts.Amount) : URLSpan("") {
        override fun onClick(widget: View) = Unit

        override fun updateDrawState(paint: TextPaint) {
            if (!InuConfig.CURRENCY_LENS.value) return
            paint.bgColor = ColorUtils.setAlphaComponent(paint.linkColor, 35)
        }
    }

    @JvmStatic
    fun apply(message: MessageObject, text: CharSequence?, hasLinks: Boolean): Boolean {
        if (!InuConfig.CURRENCY_LENS.value || message.isRestrictedMessage || text !is Spannable) return hasLinks
        for (span in text.getSpans(0, text.length, PriceSpan::class.java)) text.removeSpan(span)
        val target = target(message.currentAccount)
        var found = false
        for (amount in CurrencyAmounts.find(text)) {
            if (amount.code == target || isOccupied(text, amount, message.isSpoilersRevealed)) continue
            text.setSpan(PriceSpan(amount), amount.start, amount.end, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
            found = true
        }
        return hasLinks || found
    }

    @JvmStatic
    fun isPrice(span: CharacterStyle): Boolean = span is PriceSpan

    @JvmStatic
    fun press(fragment: BaseFragment, span: CharacterStyle, cell: ChatMessageCell?) {
        if (!InuConfig.CURRENCY_LENS.value || span !is PriceSpan || span.amount.code == target(fragment.currentAccount)) return
        val anchor = cell?.let(::WeakReference)
        val message = cell?.messageObject
        val tapX = cell?.lastTouchX ?: 0f
        val tapY = cell?.lastTouchY ?: 0f
        ExchangeRates.fetch { rates ->
            if (fragment.parentActivity == null || !InuConfig.CURRENCY_LENS.value) return@fetch
            val view = anchor?.get()
            if (anchor != null && (view == null || !view.isAttachedToWindow || view.messageObject !== message)) return@fetch
            val result = rates?.let { format(span.amount, target(fragment.currentAccount), it) }
            when {
                result == null ->
                    BulletinFactory.of(fragment).createSimpleBulletin(R.raw.info, getString(R.string.InuCurrencyLensUnavailable)).show()
                view == null ->
                    BulletinFactory.of(fragment).createSimpleBulletin(R.raw.info, result, span.amount.original).show()
                else -> showConversion(fragment, view, tapX, tapY + view.paddingTop, "${span.amount.original} $result")
            }
        }
    }

    private fun showConversion(fragment: BaseFragment, cell: ChatMessageCell, x: Float, y: Float, text: String) {
        val menu = ItemOptions.makeOptions(fragment, cell)
            .setDrawScrim(false)
            .setDimAlpha(0)
            .setGravity(Gravity.CENTER_HORIZONTAL)
            .addText(text, 16, cell.width - AndroidUtilities.dp(32f))
        val layout = menu.layout
        layout.measure(
            View.MeasureSpec.makeMeasureSpec(cell.width, View.MeasureSpec.AT_MOST),
            View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED),
        )
        val bounds = RectF().also { cell.getBounds(it) }
        val inset = (layout.measuredWidth / 2f + AndroidUtilities.dp(8f)).coerceAtMost(cell.width / 2f)
        val center = x.coerceIn(inset, cell.width - inset)
        val location = IntArray(2)
        cell.getLocationInWindow(location)
        val gap = AndroidUtilities.dp(20f)
        val header = fragment.actionBar
        val top = if (header != null && header.isShown) {
            val position = IntArray(2)
            header.getLocationInWindow(position)
            position[1] + header.height
        } else AndroidUtilities.statusBarHeight
        val above = location[1] + y - gap - layout.measuredHeight >= top
        menu.forceTop(above).forceBelow(!above)
            .translate(center - bounds.centerX(), if (above) y - gap - bounds.top else y + gap - bounds.bottom)
            .show()
    }

    fun hasPrices(message: MessageObject): Boolean = amounts(message).isNotEmpty()

    fun showPrices(fragment: ChatActivity, message: MessageObject, canCopy: Boolean) {
        val amounts = amounts(message)
        if (amounts.isEmpty()) return
        ExchangeRates.fetch { rates ->
            val activity = fragment.parentActivity ?: return@fetch
            if (!InuConfig.CURRENCY_LENS.value) return@fetch
            val target = target(fragment.currentAccount)
            val converted = amounts.map { it to rates?.let { rates -> format(it, target, rates) } }
            val unavailable = getString(R.string.InuCurrencyLensUnavailable)
            val rows = converted.map { (amount, value) -> "${amount.original}  →  ${value ?: unavailable}" }
            AlertDialog.Builder(activity, fragment.resourceProvider)
                .setTitle(getString(R.string.InuCurrencyLensPrices))
                .setItems(rows.toTypedArray()) { _, index ->
                    if (canCopy) converted.getOrNull(index)?.second?.let { AndroidUtilities.addToClipboard(it) }
                }
                .setNegativeButton(getString(R.string.Close), null)
                .show()
        }
    }

    private fun amounts(message: MessageObject): List<CurrencyAmounts.Amount> {
        if (!InuConfig.CURRENCY_LENS.value || message.isRestrictedMessage) return emptyList()
        val target = target(message.currentAccount)
        return listOfNotNull(message.caption ?: message.messageText, message.linkDescription)
            .flatMap { text -> CurrencyAmounts.find(text).filter { it.code != target && !isOccupied(text, it, message.isSpoilersRevealed) } }
            .distinctBy { it.original }
    }

    private fun isOccupied(text: CharSequence, amount: CurrencyAmounts.Amount, spoilersRevealed: Boolean): Boolean {
        if (text !is Spanned) return false
        if (text.getSpans(amount.start, amount.end, ClickableSpan::class.java).any { it !is PriceSpan }) return true
        val codeFlags = TextStyleSpan.FLAG_STYLE_MONO or TextStyleSpan.FLAG_STYLE_CODE
        return text.getSpans(amount.start, amount.end, TextStyleSpan::class.java).any {
            (!spoilersRevealed && it.isSpoiler) || (it.styleFlags and codeFlags != 0)
        }
    }

    private fun target(account: Int): String =
        ExchangeRates.resolveTargetCurrency(InuConfig.CURRENCY_LENS_TARGET.value, account)

    private fun format(amount: CurrencyAmounts.Amount, target: String, rates: ExchangeRates.State): String? {
        if (amount.code == target) return null
        val rate = rates.getRate(amount.code, target) ?: return null
        return PillCurrencies.formatFiatPrice(amount.value.multiply(rate), target)?.let { "≈ $it" }
    }
}
