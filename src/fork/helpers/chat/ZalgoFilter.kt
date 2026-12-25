package desu.inugram.helpers.chat

import android.text.NoCopySpan
import android.text.SpannableString
import android.text.Spanned
import desu.inugram.InuConfig

object ZalgoFilter {
    @JvmStatic
    fun plain(text: String?): String? {
        if (text == null || text.length < 3 || !InuConfig.ZALGO_FILTER.value) return text
        var output: StringBuilder? = null
        var last = 0
        ranges(text) { start, end ->
            if (output == null) output = StringBuilder(text.length)
            output!!.append(text, last, start)
            last = end
        }
        return output?.append(text, last, text.length)?.toString() ?: text
    }

    @JvmStatic
    fun display(text: CharSequence?): CharSequence? {
        if (text == null || text.length < 3 || !InuConfig.ZALGO_FILTER.value) return text
        // entiny: keep UTF-16 positions for links, highlights and emoji spans applied after layout.
        var chars: CharArray? = null
        ranges(text) { start, end ->
            if (chars == null) chars = CharArray(text.length) { text[it] }
            chars!!.fill('\u200C', start, end)
        }
        val cleaned = String(chars ?: return text)
        if (text !is Spanned) return cleaned
        val result = SpannableString(cleaned)
        for (span in text.getSpans(0, text.length, Any::class.java)) {
            if (span !is NoCopySpan) result.setSpan(span, text.getSpanStart(span), text.getSpanEnd(span), text.getSpanFlags(span))
        }
        return result
    }

    // entiny: only the combining diacritics blocks, past two in a row, so real accents, emoji selectors and keycaps stay
    internal inline fun ranges(text: CharSequence, cut: (Int, Int) -> Unit) {
        var run = 0
        var start = -1
        for (i in text.indices) {
            if (isCombining(text[i])) {
                run++
                if (run == ZALGO_KEEP + 1) start = i
            } else {
                if (start >= 0) cut(start, i)
                run = 0
                start = -1
            }
        }
        if (start >= 0) cut(start, text.length)
    }

    internal fun isCombining(c: Char): Boolean =
        c in '̀'..'ͯ' || c in '᪰'..'᫿' || c in '᷀'..'᷿' || (c in '⃐'..'⃿' && c != '⃣') || c in '︠'..'︯'

    private const val ZALGO_KEEP = 2
}
