package desu.inugram.helpers.font

import desu.inugram.helpers.font.SfntParser.Script

data class StyleCoverage(val regular: Boolean, val bold: Boolean, val upright: Boolean, val italic: Boolean) {
    infix fun or(o: StyleCoverage) =
        StyleCoverage(regular || o.regular, bold || o.bold, upright || o.upright, italic || o.italic)
}

internal class StackCoverage(primary: String, fallbacks: List<String>) {
    private val fonts = buildList(fallbacks.size + 1) {
        add(FontId.parse(primary))
        fallbacks.mapTo(this) { FontId.parse(it) }
    }

    fun style(): StyleCoverage {
        var result = StyleCoverage(false, false, false, false)
        for (font in fonts) FontLibrary.getStyleCoverageFor(font)?.let { result = result or it }
        return result
    }

    fun scripts(): Set<Script> {
        val out = HashSet<Script>()
        for (font in fonts) FontLibrary.getScriptCoverageFor(font)?.let { out.addAll(it) }
        return out
    }
}
