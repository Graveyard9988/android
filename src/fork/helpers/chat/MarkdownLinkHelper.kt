package desu.inugram.helpers.chat

import android.text.SpannableStringBuilder
import android.text.Spanned
import desu.inugram.InuConfig
import org.telegram.ui.Components.URLSpanReplacement

object MarkdownLinkHelper {
    // one level of parentheses inside the address, as in Wikipedia links
    private val LINK = Regex("""\[([^\[\]\n]+)]\(((?:https?|tg)://(?:[^\s()]|\([^\s()]*\))+)\)""")

    @JvmStatic
    fun apply(text: CharSequence): CharSequence {
        if (!InuConfig.MARKDOWN_LINKS.value) return text
        val matches = LINK.findAll(text).toList()
        if (matches.isEmpty()) return text
        val out = SpannableStringBuilder(text)
        for (match in matches.asReversed()) {
            val start = match.range.first
            if (insideCode(text, start)) continue
            val label = match.groups[1]!!.range
            out.delete(label.last + 1, match.range.last + 1)
            out.delete(start, label.first)
            out.setSpan(
                URLSpanReplacement(match.groupValues[2]),
                start,
                start + (label.last - label.first + 1),
                Spanned.SPAN_EXCLUSIVE_EXCLUSIVE,
            )
        }
        return out
    }

    private fun insideCode(text: CharSequence, index: Int): Boolean {
        var ticks = 0
        var i = 0
        while (i < index) {
            if (text[i] == '`') {
                ticks++
                while (i + 1 < index && text[i + 1] == '`') i++
            }
            i++
        }
        return ticks % 2 == 1
    }
}
