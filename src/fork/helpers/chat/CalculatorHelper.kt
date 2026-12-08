package desu.inugram.helpers.chat

import desu.inugram.InuConfig
import org.telegram.messenger.SendMessagesHelper
import java.math.BigDecimal
import java.math.MathContext
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.ln
import kotlin.math.log10
import kotlin.math.pow
import kotlin.math.sign
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.math.tan

object CalculatorHelper {
    private const val MAX_LENGTH = 200

    @JvmStatic
    fun apply(params: SendMessagesHelper.SendMessageParams) {
        if (!InuConfig.CALCULATOR.value || params.retryMessageObject != null) return
        if (!params.entities.isNullOrEmpty()) return
        params.message?.let { text -> compute(text)?.let { params.message = it } }
        params.caption?.let { text -> compute(text)?.let { params.caption = it } }
    }

    private fun compute(text: String): String? {
        val trimmed = text.trim()
        if (trimmed.length > MAX_LENGTH || !trimmed.startsWith("=")) return null
        val expression = trimmed.substring(1).trim()
        if (expression.isEmpty()) return null
        val value = Parser(expression).evaluate() ?: return null
        return "$expression = ${format(value)}"
    }

    private fun format(value: Double): String {
        if (value == 0.0) return "0"
        val rounded = BigDecimal(value).round(MathContext(12)).stripTrailingZeros()
        return if (abs(value) >= 1e15 || abs(value) < 1e-9) rounded.toString() else rounded.toPlainString()
    }

    private class Invalid : Exception()

    private class Operand(val value: Double, val percent: Boolean = false)

    private class Parser(private val source: String) {
        private var position = 0
        private var operations = 0
        private var depth = 0

        // entiny: a bare number or any leftover text is not a calculation, the message goes as typed
        fun evaluate(): Double? = try {
            val result = sum()
            skipSpaces()
            if (position == source.length && operations > 0 && !result.isNaN() && !result.isInfinite()) result else null
        } catch (_: Invalid) {
            null
        }

        private fun sum(): Double {
            var result = product().value
            while (true) {
                val operator = take("+-−") ?: return result
                val next = product()
                val amount = if (next.percent) result * next.value else next.value
                result = if (operator == '+') result + amount else result - amount
                operations++
            }
        }

        private fun product(): Operand {
            var result = signed()
            while (true) {
                val operator = take("*×·/÷") ?: return result
                val next = signed().value
                result = Operand(if (operator == '/' || operator == '÷') result.value / next else result.value * next)
                operations++
            }
        }

        private fun signed(): Operand {
            if (++depth > 64) throw Invalid()
            val sign = take("+-−")
            val result = if (sign == null) power() else {
                val inner = signed()
                Operand(if (sign == '+') inner.value else -inner.value, inner.percent)
            }
            depth--
            return result
        }

        private fun power(): Operand {
            var value = primary()
            if (take("%") != null) {
                operations++
                return Operand(value / 100, true)
            }
            if (take("^") != null) {
                value = value.pow(signed().value)
                operations++
            }
            return Operand(value)
        }

        private fun primary(): Double {
            skipSpaces()
            if (take("(") != null) return closing(sum())
            if (take("√") != null) {
                operations++
                return sqrt(signed().value)
            }
            if (take("π") != null) return Math.PI
            val start = position
            while (position < source.length && source[position] in 'a'..'z') position++
            if (position > start) return named(source.substring(start, position))
            return number()
        }

        private fun named(name: String): Double {
            if (name == "pi") return Math.PI
            if (name == "e") return Math.E
            val function: (Double) -> Double = when (name) {
                "sqrt" -> ::sqrt
                "abs" -> ::abs
                "ln" -> ::ln
                "log" -> ::log10
                "sin" -> ::sin
                "cos" -> ::cos
                "tan" -> ::tan
                "round" -> { x -> sign(x) * floor(abs(x) + 0.5) }
                "floor" -> ::floor
                "ceil" -> ::ceil
                else -> throw Invalid()
            }
            if (take("(") == null) throw Invalid()
            operations++
            return function(closing(sum()))
        }

        private fun closing(value: Double): Double {
            if (take(")") == null) throw Invalid()
            return value
        }

        private fun number(): Double {
            val start = position
            while (position < source.length && (source[position] in '0'..'9' || source[position] == '.' || source[position] == ',')) position++
            return source.substring(start, position).replace(',', '.').toDoubleOrNull() ?: throw Invalid()
        }

        private fun take(options: String): Char? {
            skipSpaces()
            val char = source.getOrNull(position) ?: return null
            if (char !in options) return null
            position++
            return char
        }

        private fun skipSpaces() {
            while (position < source.length && source[position].isWhitespace()) position++
        }
    }
}
