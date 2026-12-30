package desu.inugram.helpers.ai

import org.telegram.tgnet.SerializedData
import org.telegram.tgnet.TLObject
import org.telegram.tgnet.tl.TL_iv
import java.lang.reflect.Modifier
import org.telegram.tlgen.*

// entiny: <gN> wraps a formatted run and <xN/> stands for an object with no text of its own
class RichComposeSegments private constructor(val message: TLGen_RichMessage) {
    private class Segment(val source: String, val nodes: List<TL_iv.RichText>, val set: (TL_iv.RichText) -> Unit)

    private val segments = ArrayList<Segment>()

    val prompt: String
        get() = segments.withIndex().joinToString("\n") { (i, s) -> "<s id=$i>${s.source}</s>" }

    val isEmpty: Boolean get() = segments.isEmpty()

    fun fill(answer: String): Boolean {
        var applied = false
        for (match in SEGMENT.findAll(answer)) {
            val segment = match.groupValues[1].toIntOrNull()?.let(segments::getOrNull) ?: continue
            val answered = match.groupValues[2]
            // entiny: a dropped <xN/> would delete a formula or custom emoji, keep the original then
            if (OBJECT.findAll(segment.source).any { it.value !in answered }) continue
            segment.set(decode(answered, segment.nodes))
            applied = true
        }
        return applied
    }

    private fun collect(owner: Any) {
        // entiny: code blocks are not prose, rewriting them breaks them
        if (owner is TL_iv.pageBlockPreformatted) return
        for (field in owner.javaClass.fields) {
            if (Modifier.isStatic(field.modifiers)) continue
            when (val value = field.get(owner)) {
                is TL_iv.RichText -> add(value) { field.set(owner, it) }
                is TLObject -> collect(value)
                is ArrayList<*> -> {
                    @Suppress("UNCHECKED_CAST")
                    val list = value as ArrayList<Any>
                    for (i in list.indices) {
                        val item = list[i]
                        if (item is TL_iv.RichText) add(item) { list[i] = it }
                        else if (item is TLObject) collect(item)
                    }
                }
            }
        }
    }

    private fun add(root: TL_iv.RichText, set: (TL_iv.RichText) -> Unit) {
        val nodes = ArrayList<TL_iv.RichText>()
        val source = StringBuilder().also { encode(root, nodes, it) }.toString()
        if (source.replace(TAG, "").any(Char::isLetter)) segments.add(Segment(source, nodes, set))
    }

    private fun encode(node: TL_iv.RichText, nodes: MutableList<TL_iv.RichText>, out: StringBuilder) {
        when (node) {
            is TL_iv.textEmpty -> {}
            is TL_iv.textPlain -> out.append(escape(node.text.orEmpty()))
            is TL_iv.textConcat -> node.texts.forEach { encode(it, nodes, out) }
            else -> {
                val index = nodes.size
                nodes.add(node)
                val child = childOf(node)
                if (child == null) {
                    out.append("<x").append(index).append("/>")
                } else {
                    out.append("<g").append(index).append('>')
                    encode(child, nodes, out)
                    out.append("</g").append(index).append('>')
                }
            }
        }
    }

    // entiny: wrappers are reused from the copy, so links and custom emoji ids survive untouched
    private fun decode(tagged: String, nodes: List<TL_iv.RichText>): TL_iv.RichText {
        val stack = ArrayList<Pair<Int, ArrayList<TL_iv.RichText>>>()
        stack.add(-1 to ArrayList())
        // entiny: models repeat tags, reusing a wrapper twice would lose text or nest it in itself
        val used = HashSet<Int>()
        var last = 0
        fun text(end: Int) {
            if (end > last) stack.last().second.add(plain(unescape(tagged.substring(last, end))))
        }
        fun close() {
            val (index, children) = stack.removeAt(stack.lastIndex)
            val node = nodes[index]
            node.javaClass.getField("text").set(node, join(children))
            stack.last().second.add(node)
        }
        for (match in TAG.findAll(tagged)) {
            text(match.range.first)
            last = match.range.last + 1
            val (closing, kind, number) = match.destructured
            val index = number.toIntOrNull() ?: continue
            val node = nodes.getOrNull(index) ?: continue
            when {
                kind == "x" -> if (used.add(index)) stack.last().second.add(node)
                closing.isEmpty() && childOf(node) != null && used.add(index) -> stack.add(index to ArrayList())
                closing.isNotEmpty() && stack.last().first == index -> close()
            }
        }
        text(tagged.length)
        while (stack.size > 1) close()
        return join(stack.last().second)
    }

    private fun childOf(node: TL_iv.RichText): TL_iv.RichText? =
        runCatching { node.javaClass.getField("text").get(node) as? TL_iv.RichText }.getOrNull()

    private fun join(nodes: ArrayList<TL_iv.RichText>): TL_iv.RichText =
        nodes.singleOrNull() ?: TL_iv.textConcat().also { it.texts.addAll(nodes) }

    private fun plain(value: String) = TL_iv.textPlain().also { it.text = value }

    private fun escape(s: String) = s.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;")

    private fun unescape(s: String) = s.replace("&lt;", "<").replace("&gt;", ">").replace("&amp;", "&")

    companion object {
        private val SEGMENT = Regex("<s id=\"?(\\d+)\"?>(.*?)</s>", RegexOption.DOT_MATCHES_ALL)
        private val TAG = Regex("<(/?)([gx])(\\d+)\\s*/?>")
        private val OBJECT = Regex("<x\\d+/>")

        // entiny: works on a copy, the editor shows the original next to the result
        fun of(source: TLGen_RichMessage): RichComposeSegments? {
            val data = SerializedData(source.objectSize)
            source.serializeToStream(data)
            val input = SerializedData(data.toByteArray())
            val copy = TLGen_RichMessage.TLdeserialize(input, input.readInt32(false), false)
            data.cleanup()
            input.cleanup()
            if (copy == null) return null
            return RichComposeSegments(copy).apply { copy.blocks.forEach(::collect) }
        }
    }
}
