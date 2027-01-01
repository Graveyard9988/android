package desu.inugram.core.plugins

/** exteraGram plugin metadata, read without running anything: constants of a `.plugin`, or the metainfo of an Elyx archive */
object ExteraManifestParser {
    private val ID = Regex("""^[A-Za-z][A-Za-z0-9_-]{1,31}$""")
    private val ELYX_ID = Regex("""[A-Za-z0-9_]{2,32}""")
    private val ASSIGN = Regex("""([A-Za-z_]\w*)[ \t]*(?::[ \t]*str[ \t]*)?=[ \t]*""").toPattern()
    private val DEFINITION = Regex("""(?m)^(?:class |def |async def |@)""")
    private val YAML_KEY = Regex("""^([A-Za-z_]\w*)[ \t]*:(?:[ \t]+(.*))?$""")
    private val PLACEHOLDER = Regex("""^\{(\w+)\}$""")

    private class Literal(val value: String, val end: Int)

    fun parsePlugin(source: String): PluginManifest? = manifest(constants(source, dunderOnly = true), emptyMap(), ID, "1.0")

    /** true once a partially read `.plugin` has its metadata block behind it */
    fun headerComplete(source: String): Boolean {
        val at = source.indexOf("__id__")
        if (at < 0 || DEFINITION.find(source, at) == null) return false
        return "name" in constants(source, dunderOnly = true)
    }

    fun pythonValues(source: String): Map<String, String> = constants(source, dunderOnly = false)

    /** the top-level scalars of a YAML mapping, which is all metainfo and string catalogs need */
    fun yamlValues(source: String): Map<String, String> {
        val values = HashMap<String, String>()
        val lines = source.removePrefix("\uFEFF").lines()
        var i = 0
        while (i < lines.size) {
            val match = YAML_KEY.matchEntire(lines[i++].trimEnd()) ?: continue
            val block = ArrayList<String>()
            while (i < lines.size && (lines[i].isBlank() || lines[i].first().isWhitespace())) block.add(lines[i++].trim())
            val head = match.groupValues[2].trim()
            val value = when {
                head.startsWith("|") -> block.joinToString("\n").trim()
                head.startsWith(">") -> block.joinToString(" ").trim()
                head.startsWith("\"") -> readLiteral(head, 0)?.value
                head.length > 1 && head.startsWith("'") && head.endsWith("'") -> head.substring(1, head.length - 1).replace("''", "'")
                else -> (listOf(head.substringBefore(" #")) + block).joinToString(" ").trim()
            }
            if (!value.isNullOrEmpty()) values.putIfAbsent(match.groupValues[1], value)
        }
        return values
    }

    fun elyxValues(values: Map<String, String>): Map<String, String> = buildMap {
        for ((key, value) in values) {
            val plain = plainKey(key)
            if (plain == key || plain !in values) put(plain, value)
        }
    }

    /** [strings] is a catalog by language, for a description written as `{key}` */
    fun elyxManifest(values: Map<String, String>, strings: Map<String, Map<String, String>>): PluginManifest? =
        manifest(values, strings, ELYX_ID, "1.0.0")

    private fun manifest(
        values: Map<String, String>, strings: Map<String, Map<String, String>>, pattern: Regex, defaultVersion: String,
    ): PluginManifest? {
        val id = values["id"]?.takeIf { pattern.matches(it) } ?: return null
        val name = values["name"]?.trim()?.takeIf { it.isNotEmpty() } ?: return null
        fun text(key: String) = values[key]?.trim()?.takeIf { it.isNotEmpty() }
        val key = text("description")?.let { PLACEHOLDER.matchEntire(it)?.groupValues?.get(1) }
        val localized = if (key == null) emptyMap() else strings.entries
            .mapNotNull { (lang, catalog) -> catalog[key]?.let { lang to it } }.toMap()
        return PluginManifest(
            name = name,
            author = text("author"),
            declaredId = id,
            version = text("version") ?: defaultVersion,
            description = if (key == null) text("description") else localized["en"] ?: localized.values.firstOrNull(),
            localizedDescriptions = localized,
            icon = icon(text("icon")),
            grants = emptyList(),
            pluginApi = null,
            platform = null,
            raw = text("category")?.let { mapOf("entiny-tags" to listOf(it)) }.orEmpty(),
        )
    }

    /** `Pack/index` is a sticker of a set */
    private fun icon(raw: String?): String? {
        if (raw == null || raw.startsWith("tg://")) return raw
        val slash = raw.lastIndexOf('/')
        if (slash <= 0) return null
        val index = raw.substring(slash + 1).toIntOrNull()?.takeIf { it >= 0 } ?: return null
        val set = raw.substring(0, slash)
        if (!set.all { it.isLetterOrDigit() || it == '_' }) return null
        return "tg://addstickers?set=$set&idx=$index"
    }

    private fun plainKey(key: String): String =
        if (key.length > 4 && key.startsWith("__") && key.endsWith("__")) key.substring(2, key.length - 2) else key

    /** string literals assigned at the top level; the first assignment of a name wins */
    private fun constants(source: String, dunderOnly: Boolean): Map<String, String> {
        val text = source.removePrefix("\uFEFF")
        val matcher = ASSIGN.matcher(text)
        val result = HashMap<String, String>()
        var i = 0
        while (i < text.length) {
            matcher.region(i, text.length)
            if (matcher.lookingAt()) {
                val name = matcher.group(1)!!
                i = matcher.end()
                val key = plainKey(name)
                if (!dunderOnly || key != name) readValue(text, i)?.let {
                    result.putIfAbsent(if (dunderOnly) key else name, it.value)
                    i = it.end
                }
            }
            i = nextLine(text, i)
        }
        return result
    }

    /** one literal, adjacent literals, or a parenthesized run of them */
    private fun readValue(text: String, start: Int): Literal? {
        val wrapped = text.getOrNull(start) == '('
        var i = if (wrapped) start + 1 else start
        val out = StringBuilder()
        var found = false
        while (true) {
            i = skipBlank(text, i, wrapped)
            val literal = readLiteral(text, i) ?: break
            out.append(literal.value)
            found = true
            i = literal.end
        }
        if (!found || (wrapped && text.getOrNull(i) != ')')) return null
        return Literal(out.toString(), if (wrapped) i + 1 else i)
    }

    private fun skipBlank(text: String, start: Int, lines: Boolean): Int {
        var i = start
        while (i < text.length) {
            val c = text[i]
            if (c == ' ' || c == '\t' || (lines && (c == '\n' || c == '\r'))) i++
            else if (lines && c == '#') i = text.indexOf('\n', i).let { if (it < 0) text.length else it }
            else break
        }
        return i
    }

    private fun readLiteral(text: String, start: Int): Literal? {
        var i = start
        var raw = false
        while (i < text.length && text[i] in "rRuUbB" && i - start < 2) {
            if (text[i] == 'r' || text[i] == 'R') raw = true
            i++
        }
        val quote = text.getOrNull(i)?.takeIf { it == '"' || it == '\'' } ?: return null
        val triple = "$quote$quote$quote"
        val end = if (text.startsWith(triple, i)) triple else quote.toString()
        i += end.length
        val out = StringBuilder()
        while (i < text.length) {
            if (text.startsWith(end, i)) return Literal(out.toString(), i + end.length)
            val c = text[i]
            if (end.length == 1 && c == '\n') return null
            if (c != '\\' || i + 1 >= text.length) {
                if (c != '\r') out.append(c)
                i++
                continue
            }
            val next = text[i + 1]
            i += 2
            if (raw) {
                out.append(c).append(next)
                continue
            }
            val digits = when (next) {
                'x' -> 2
                'u' -> 4
                'U' -> 8
                else -> 0
            }
            if (digits > 0) {
                val code = if (i + digits <= text.length) text.substring(i, i + digits).toIntOrNull(16) else null
                if (code == null || !Character.isValidCodePoint(code)) return null
                out.appendCodePoint(code)
                i += digits
                continue
            }
            when (next) {
                'n' -> out.append('\n')
                't' -> out.append('\t')
                'r', '\n' -> Unit
                '\r' -> if (text.getOrNull(i) == '\n') i++
                '\\', '\'', '"' -> out.append(next)
                else -> out.append(c).append(next)
            }
        }
        return null
    }

    /** past the rest of this statement, so strings and brackets that span lines are never taken for assignments */
    private fun nextLine(text: String, start: Int): Int {
        var i = start
        var depth = 0
        while (i < text.length) {
            when (text[i]) {
                '#' -> {
                    i = text.indexOf('\n', i).let { if (it < 0) text.length else it }
                    continue
                }
                '"', '\'' -> {
                    val literal = readLiteral(text, i)
                    if (literal != null) {
                        i = literal.end
                        continue
                    }
                    if (text.startsWith("\"\"\"", i) || text.startsWith("'''", i)) return text.length
                }
                '(', '[', '{' -> depth++
                ')', ']', '}' -> if (depth > 0) depth--
                '\\' -> i++
                '\n' -> if (depth == 0) return i + 1
            }
            i++
        }
        return text.length
    }
}
