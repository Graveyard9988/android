package desu.inugram.helpers.chat

import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import android.text.SpannableString
import android.text.Spanned
import android.text.style.CharacterStyle
import android.text.style.ReplacementSpan
import org.telegram.ui.iv.Latex
import kotlin.math.ceil

object FormulaLayout {
    private val delimiters = Regex("""(?<!\\)(?:\$\$([^$\n]{1,192})\$\$|\\\(([^\n]{1,192}?)\\\)|\\\[([^\n]{1,192}?)\\\]|(?<!\$)\$(?![\s$])([^$\n]{1,192})(?<![\s\\])\$(?![\d$]))""")
    private val command = Regex("""\\([a-zA-Z]+|.)""")
    private val allowed = ("frac sqrt sum int prod lim sin cos tan log ln exp min max left right cdot times div pm mp " +
        "le ge leq geq ne neq approx equiv infty partial nabla in notin to rightarrow implies forall exists " +
        "alpha beta gamma delta epsilon theta lambda mu nu pi rho sigma tau phi chi psi omega Gamma Delta " +
        "Theta Lambda Sigma Phi Omega mathrm mathbf mathbb vec hat bar overline ldots cdots , ! ; : { }").split(' ').toSet()

    private fun inlineMath(source: String): Boolean {
        // Do not pair two price markers or consume prose between them.
        if (source.any { it in "^_=+*/-<>\\" }) return true
        return source.none { it.isWhitespace() } && source.any { it.isLetter() }
    }

    private fun safe(source: String): Boolean {
        var depth = 0
        if (source.isBlank() || source.any { it !in ' '..'~' || it in "%#&$~" }) return false
        for (c in source) {
            if (c == '{' && ++depth > 6) return false
            if (c == '}' && --depth < 0) return false
        }
        if (depth != 0 || source.endsWith('\\')) return false
        for ((i, match) in command.findAll(source).withIndex()) {
            if (i >= 16 || match.groupValues[1] !in allowed) return false
        }
        return true
    }

    @JvmStatic fun apply(text: CharSequence, size: Float, width: Int): CharSequence {
        if (text.length !in 3..8192 || size <= 0f || !size.isFinite() || width <= 0 || ('$' !in text && '\\' !in text)) return text
        var result: SpannableString? = null
        var remainingPixels = 512 * 1024
        for (match in delimiters.findAll(text).take(8)) {
            if (remainingPixels <= 0) break
            val start = match.range.first
            val end = match.range.last + 1
            val source = match.groupValues.drop(1).first { it.isNotEmpty() }
            if (match.groups[4] != null && !inlineMath(source)) continue
            if (text is Spanned && text.getSpans(start, end, CharacterStyle::class.java).isNotEmpty()) continue
            if (!safe(source)) continue
            val formula = Latex.inu_renderMessage(source, size) ?: continue
            val pixels = formula.width * formula.height
            if (pixels > remainingPixels) break
            remainingPixels -= pixels
            val scale = minOf(1f, width.toFloat() / formula.width)
            if (scale < 0.5f) continue
            if (result == null) result = SpannableString(text)
            result.setSpan(Formula(formula, scale), start, end, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
        }
        return result ?: text
    }

    private class Formula(val formula: Latex, scale: Float) : ReplacementSpan() {
        private val width = ceil(formula.width * scale).toInt()
        private val below = ceil(formula.depth * scale).toInt()
        private val above = ceil(formula.height * scale).toInt() - below

        override fun getSize(paint: Paint, text: CharSequence, start: Int, end: Int, fm: Paint.FontMetricsInt?): Int {
            if (fm != null) {
                paint.getFontMetricsInt(fm)
                fm.ascent = minOf(fm.ascent, -above)
                fm.descent = maxOf(fm.descent, below)
                fm.top = minOf(fm.top, fm.ascent)
                fm.bottom = maxOf(fm.bottom, fm.descent)
            }
            return width
        }

        override fun draw(canvas: Canvas, text: CharSequence, start: Int, end: Int, x: Float, top: Int, y: Int, bottom: Int, paint: Paint) {
            canvas.drawBitmap(formula.bitmap, null, RectF(x, (y - above).toFloat(), x + width, (y + below).toFloat()), paint)
        }
    }
}
