package desu.inugram.helpers.plugins.tl

import desu.inugram.core.plugins.TlTables

/** telegram 13.5.0 moved part of `org.telegram.tgnet` into generated classes, plugins still name the old ones */
object TlAliases {
    private val OLD_NAME = Regex("org\\.telegram\\.tgnet\\.(?:TLRPC|tl\\.(TL_\\w+))\\$(\\w+)")

    fun resolve(name: String): Class<*>? {
        val (container, simple) = OLD_NAME.matchEntire(name)?.destructured ?: return null
        val table = TlTables.table
        val own = container.removePrefix("TL_")
        // stock's containers are not the schema namespaces: `TL_stars` holds `payments.*`
        val namespaces = listOf(own) + table.namespaces
        TlReflect.loadGenerated("TLGen_$simple")?.takeIf { container.isEmpty() }?.let { return it }
        for (ns in namespaces) {
            if (ns.isNotEmpty()) TlReflect.loadGenerated("TLGen_${ns}_$simple")?.let { return it }
        }
        TlReflect.loadGenerated("TLGen_$simple")?.let { return it }

        val member = simple.removePrefix("TL_").removePrefix("Tl_")
        val prefix = member.substringBefore('_', "")
        val direct = listOfNotNull(
            table.nameOverrides["${container.ifEmpty { "TLRPC" }}.$simple"],
            "$prefix.${member.substringAfter('_')}".takeIf { prefix in table.namespaces },
            "$own.$member".takeIf { own.isNotEmpty() },
            member,
        )
        direct.firstNotNullOfOrNull(TlReflect::findTlClass)?.let { return it }
        return table.namespaces.firstNotNullOfOrNull { TlReflect.findTlClass("$it.$member") }
    }
}
