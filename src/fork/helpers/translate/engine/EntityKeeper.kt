package desu.inugram.helpers.translate.engine

import desu.inugram.helpers.InuUtils
import desu.inugram.InuConfig
import org.telegram.tgnet.TLRPC

object EntityKeeper {

    // entiny: OPEN/CLOSE and VAULT_OPEN must not prefix each other or a mangled vault token reads as an entity marker
    private const val OPEN = "<inue"
    private const val CLOSE = "</inue"
    private const val TAG_END = '>'

    // entiny: <inuxN> placeholder protects machine-readable tokens (urls, mentions) from being translated
    private const val VAULT_OPEN = "<inux"
    private val VAULT_TOKEN = Regex("<inux(\\d+)>")

    // entiny: every marker emitted here, xml-escaping providers (DeepL) must skip exactly these spans
    val MARKER_PATTERN = Regex("</?inue\\d+>|<inux\\d+>")

    private val PROTECTED = listOf(
        Regex("""\b(?:https?|tg|ton)://[^\s<]+"""),
        Regex("""\bwww\.[^\s<]+"""),
        Regex("""\b(?:t|telegram)\.me/[^\s<]+"""),
        Regex("""\b[\w.+-]+@[\w-]+\.[\w.-]*\w"""),
        Regex("""(?<![\w@/])@[A-Za-z]\w{2,}"""),
        Regex("""(?<![\w#])#\w+"""),
    )

    private class Glossary(val source: String) {
        val rules = source.lineSequence().map { it.trim() }.filter { it.isNotEmpty() }
            .associate { line ->
                    val term = line.substringBefore('=').trim()
                    term to line.substringAfter('=', term).trim().ifEmpty { term }
                }.filterKeys { it.isNotEmpty() }
        private val terms = rules.keys.sortedByDescending { it.length }.joinToString("|") { Regex.escape(it) }
        val pattern = if (terms.isEmpty()) null else Regex(MARKER_PATTERN.pattern + "|(?<![\\p{L}\\p{N}_])(?:$terms)(?![\\p{L}\\p{N}_])")
    }

    @Volatile private var glossary = Glossary("")

    fun protect(marked: String, literal: List<Int>): Pair<String, List<String>> {
        if (marked.isEmpty()) return marked to emptyList()
        val vault = ArrayList<String>()
        var text = marked
        for (index in literal) {
            val tag = "$OPEN$index$TAG_END"
            val start = text.indexOf(tag)
            val end = text.indexOf("$CLOSE$index$TAG_END")
            if (start < 0 || end < start + tag.length) continue
            vault.add(text.substring(start + tag.length, end))
            text = text.replaceRange(start + tag.length, end, "$VAULT_OPEN${vault.lastIndex}$TAG_END")
        }
        for (pattern in PROTECTED) {
            if (vault.size > MAX_PROTECTED) break
            text = pattern.replace(text) { m ->
                if (vault.size > MAX_PROTECTED) {
                    m.value
                } else {
                    vault.add(m.value)
                    "$VAULT_OPEN${vault.size - 1}$TAG_END"
                }
            }
        }
        val source = InuConfig.TRANSLATE_GLOSSARY.value
        val current = glossary.takeIf { it.source == source } ?: Glossary(source).also { glossary = it }
        current.pattern?.let { pattern ->
            text = pattern.replace(text) { match ->
                val replacement = current.rules[match.value]
                if (replacement == null || MARKER_PATTERN.matches(match.value)) match.value
                else {
                    vault.add(replacement)
                    "$VAULT_OPEN${vault.lastIndex}$TAG_END"
                }
            }
        }
        return text to vault
    }

    internal fun translateSegments(source: String, translate: (String) -> String): String? {
        val parts = MARKER_PATTERN.split(source)
        val terms = parts.map { it.trim() }.filter { part -> part.any { it.isLetter() } }.distinct()
        if (terms.isEmpty() || terms.size > 16) return null
        val translations = terms.associateWith { term ->
            val result = translate(term).trim()
            if (result.isEmpty() || MARKER_PATTERN.containsMatchIn(result)) return null
            result
        }
        val markers = MARKER_PATTERN.findAll(source).iterator()
        return buildString {
            for (part in parts) {
                val term = part.trim()
                val replacement = translations[term]
                append(if (replacement == null) part else part.replaceFirst(term, replacement))
                if (markers.hasNext()) append(markers.next().value)
            }
        }
    }

    fun validMarkers(source: String, translated: String): Boolean {
        if ('<' !in source && '<' !in translated) return true
        return markerStructure(source)?.let { it == markerStructure(translated) } ?: false
    }

    private fun markerStructure(text: String): Map<Pair<String, String?>, Int>? {
        val markers = mutableMapOf<Pair<String, String?>, Int>()
        val open = ArrayList<String>()
        // Track visible content in one pass, including nested spans and protected tokens.
        val starts = ArrayList<Int>()
        var visible = 0
        var previous = 0
        for (token in MARKER_PATTERN.findAll(text)) {
            for (i in previous until token.range.first) {
                if (!text[i].isWhitespace()) visible++
            }
            previous = token.range.last + 1
            val tag = token.value
            if (tag.startsWith("</")) {
                if (open.isEmpty() || open.removeAt(open.lastIndex) != tag.substring(2)) return null
                if (starts.removeAt(starts.lastIndex) == visible) {
                    val empty = tag to open.lastOrNull()
                    markers[empty] = (markers[empty] ?: 0) + 1
                }
            } else {
                // entiny: whole spans may move in translation, but protected tokens must stay inside their entity.
                val key = tag to open.lastOrNull()
                markers[key] = (markers[key] ?: 0) + 1
                if (tag.startsWith(OPEN)) {
                    open.add(tag.substring(1))
                    starts.add(visible)
                } else {
                    visible++
                }
            }
        }
        return markers.takeIf { open.isEmpty() }
    }

    fun restore(translated: String, vault: List<String>): String {
        if (vault.isEmpty() || translated.indexOf(VAULT_OPEN) < 0) return translated
        // entiny: Regex.replace lambda appends result verbatim, so restored url needs no $/\ escaping
        return VAULT_TOKEN.replace(translated) { m ->
            val idx = m.groupValues[1].toIntOrNull()
            if (idx != null && idx in vault.indices) vault[idx] else ""
        }
    }

    private const val MAX_PROTECTED = 64

    // entiny: unmark() must get the returned list, never the raw entities, or marker indexes hit the wrong entity
    fun mark(text: String, entities: List<TLRPC.MessageEntity>?): Pair<String, List<TLRPC.MessageEntity>> {
        if (text.isEmpty() || entities.isNullOrEmpty()) return text to emptyList()

        // entiny: drop crossing entities and sort by start asc / length desc to process parents first
        val sorted = entities
            .filter { it.offset >= 0 && it.length > 0 && it.length <= text.length - it.offset }
            .sortedWith(compareBy({ it.offset }, { -it.length }))
        val kept = ArrayList<TLRPC.MessageEntity>(sorted.size)
        val ends = ArrayList<Int>()
        for (entity in sorted) {
            while (ends.isNotEmpty() && ends.last() <= entity.offset) ends.removeAt(ends.lastIndex)
            val end = entity.offset + entity.length
            if (ends.isNotEmpty() && end > ends.last()) continue
            kept.add(entity)
            ends.add(end)
        }
        if (kept.isEmpty()) return text to emptyList()

        val events = ArrayList<IntArray>(kept.size * 2)
        for ((i, e) in kept.withIndex()) {
            events.add(intArrayOf(e.offset, 0, i))
            events.add(intArrayOf(e.offset + e.length, 1, i))
        }
        events.sortWith { a, b ->
            val byPos = a[0].compareTo(b[0])
            if (byPos != 0) return@sortWith byPos
            // entiny: closes before opens so adjacent spans close before next one opens
            val byKind = b[1].compareTo(a[1])
            if (byKind != 0) return@sortWith byKind
            if (a[1] == 0) a[2].compareTo(b[2]) else b[2].compareTo(a[2])
        }

        val sb = StringBuilder(text.length + events.size * 12)
        var pos = 0
        for (ev in events) {
            val at = ev[0].coerceIn(pos, text.length)
            sb.append(text, pos, at)
            pos = at
            if (ev[1] == 0) sb.append(OPEN).append(ev[2]).append(TAG_END)
            else sb.append(CLOSE).append(ev[2]).append(TAG_END)
        }
        sb.append(text, pos, text.length)
        return sb.toString() to kept
    }

    fun unmark(marked: String, kept: List<TLRPC.MessageEntity>?): Pair<String, ArrayList<TLRPC.MessageEntity>> {
        if (marked.isEmpty() || kept.isNullOrEmpty()) return marked to ArrayList()
        if (marked.indexOf(OPEN) < 0) return marked to ArrayList()

        val out = StringBuilder(marked.length)
        val result = ArrayList<TLRPC.MessageEntity>(kept.size)
        val stack = ArrayList<Int>(4)  // original indices of currently open markers
        val starts = ArrayList<Int>(4) // translated offset where each open marker began
        var i = 0
        val n = marked.length
        while (i < n) {
            val openAt = marked.indexOf(OPEN, i)
            val closeAt = marked.indexOf(CLOSE, i)
            val nextTag: Int
            val isClose: Boolean
            when {
                openAt < 0 && closeAt < 0 -> {
                    out.append(marked, i, n)
                    break
                }
                closeAt < 0 || (openAt >= 0 && openAt < closeAt) -> {
                    nextTag = openAt
                    isClose = false
                }
                else -> {
                    nextTag = closeAt
                    isClose = true
                }
            }
            out.append(marked, i, nextTag)

            // entiny: malformed markers are dropped, a mangled tag in the visible text is worse than a few lost chars
            var j = nextTag + (if (isClose) CLOSE.length else OPEN.length)
            if (j >= n || !marked[j].isDigit()) {
                i = j
                continue
            }
            val idxStart = j
            while (j < n && marked[j].isDigit()) j++
            if (j >= n || marked[j] != TAG_END) {
                i = j
                continue
            }
            val idx = marked.substring(idxStart, j).toIntOrNull()
            if (idx == null || idx !in kept.indices) {
                i = j + 1
                continue
            }

            if (!isClose) {
                stack.add(idx)
                starts.add(out.length)
                i = j + 1
                continue
            }

            var match = -1
            for (k in stack.indices.reversed()) {
                if (stack[k] == idx) {
                    match = k
                    break
                }
            }
            if (match < 0) {
                i = j + 1
                continue
            }
            val start = starts.removeAt(match)
            stack.removeAt(match)
            val length = out.length - start
            if (length > 0) {
                cloneEntity(kept[idx], start, length)?.let { result.add(it) }
            }
            i = j + 1
        }

        result.sortWith(compareBy({ it.offset }, { -it.length }))
        return out.toString() to result
    }

    private fun cloneEntity(original: TLRPC.MessageEntity, offset: Int, length: Int): TLRPC.MessageEntity? {
        val clone = InuUtils.cloneTLObject(original, TLRPC.MessageEntity::TLdeserialize) as? TLRPC.MessageEntity ?: return null
        if (clone is TLRPC.TL_messageEntityCustomEmoji && original is TLRPC.TL_messageEntityCustomEmoji) {
            clone.document = original.document
        }
        clone.offset = offset
        clone.length = length
        return clone
    }
}
