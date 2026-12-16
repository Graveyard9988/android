package desu.inugram.helpers.chat

import java.util.regex.Matcher
import java.util.regex.Pattern

internal object ForwardReplacement {
    data class Rule(val find: String, val replacement: String = "", val regex: Boolean = false)
    data class Change(val start: Int, val end: Int, val value: String)
    data class Result(val text: String, val steps: List<List<Change>>)

    val presets = listOf(
        """(?iu)(?:https?://|tg://|www\.)[^\s<>]+""",
        """(?<![\p{L}\p{N}_.+%-])@[a-zA-Z0-9_]+""",
        """#[\p{L}\p{M}\p{N}_\u200C]+""",
        """(?<!\p{Nd})(?:[0۰٠]|\+[9۹٩][8۸٨])[9۹٩]\p{Nd}{9}(?!\p{Nd})""",
        """[ \t]{2,}""",
    )

    private class Timed(val source: String, val deadline: Long) : CharSequence {
        override val length get() = source.length
        override fun get(index: Int): Char {
            if (System.nanoTime() > deadline) throw IllegalArgumentException()
            return source[index]
        }
        override fun subSequence(startIndex: Int, endIndex: Int) = Timed(source.substring(startIndex, endIndex), deadline)
        override fun toString() = source
    }

    private fun expand(m: Matcher, replacement: String, limit: Int): String = buildString {
        var i = 0
        while (i < replacement.length) {
            val c = replacement[i++]
            val next = replacement.getOrNull(i)
            if (c == '$' && next != null && next in '0'..'9') {
                val group = next - '0'
                require(group <= m.groupCount())
                append(m.group(group).orEmpty())
                i++
            } else if (c == '$' && next == '$') {
                append('$')
                i++
            } else append(c)
            require(length <= limit)
        }
    }

    fun compile(rules: List<Rule>): (String, Int) -> Result {
        require(rules.isNotEmpty())
        val compiled = rules.map {
            require(it.find.isNotEmpty())
            Pattern.compile(if (it.regex) it.find else Pattern.quote(it.find)) to it
        }
        return { input, limit ->
            var text = input
            val steps = mutableListOf<List<Change>>()
            for ((pattern, rule) in compiled) {
                val deadline = System.nanoTime() + 150_000_000L
                val matcher = pattern.matcher(Timed(text, deadline))
                val edits = mutableListOf<Change>()
                val out = StringBuilder()
                var last = 0
                val budget = maxOf(text.length, limit * 2) + 8192
                while (matcher.find()) {
                    require(System.nanoTime() <= deadline)
                    val start = matcher.start()
                    val end = matcher.end()
                    if (start in 1 until text.length && text[start].isLowSurrogate() ||
                        end in 1 until text.length && text[end].isLowSurrogate()) continue
                    val value = if (rule.regex) expand(matcher, rule.replacement, budget) else rule.replacement
                    out.append(text, last, start).append(value)
                    require(out.length <= budget)
                    if (value != text.substring(start, end)) edits.add(Change(start, end, value))
                    last = end
                }
                if (edits.isNotEmpty()) {
                    text = out.append(text, last, text.length).toString()
                    steps.add(edits)
                }
            }
            if (text == input) Result(input, emptyList()) else {
                require(text.codePointCount(0, text.length) <= limit)
                Result(text, steps)
            }
        }
    }
}
