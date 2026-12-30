package desu.inugram.helpers.plugins.tl

import desu.inugram.core.plugins.TlTables

/** telegram 13.5.0 moved part of `org.telegram.tgnet` into generated classes, plugins still name the old ones */
object TlAliases {
    private val OLD_NAME = Regex("org\\.telegram\\.tgnet\\.(?:TLRPC|tl\\.(TL_\\w+))\\$(\\w+)")

    // old classes that were both the root and a constructor, or a root named like one
    private val ROOTS = mapOf(
        "GroupCallMessage" to "TLGen_GroupCallMessage_groupCallMessage",
        "BotVerification" to "TLGen_BotVerification_botVerification",
        "savedDialog" to "TLGen_SavedDialog",
        "help_timezonesList" to "TLGen_help_TimezonesList",
        "messages_quickReplies" to "TLGen_messages_QuickReplies",
    )

    fun resolve(name: String): Class<*>? {
        val (container, simple) = OLD_NAME.matchEntire(name)?.destructured ?: return null
        val table = TlTables.table
        val own = container.removePrefix("TL_")
        // stock's containers are not the schema namespaces (`TL_stars` holds `payments.*`), so an unknown one is searched
        fun <T : Any> unique(find: (String) -> T?): T? = table.namespaces.mapNotNull(find).singleOrNull()

        ROOTS[simple]?.let { return TlReflect.loadGenerated(it) }
        // the bare type goes first: `TL_phone.PhoneCall` is `PhoneCall`, not the `phone.PhoneCall` response
        if (simple.substringAfterLast('_').first().isUpperCase() && !simple.startsWith("TL_")) {
            TlReflect.loadGenerated("TLGen_$simple")?.let { return it }
            if (own.isNotEmpty()) TlReflect.loadGenerated("TLGen_${own}_$simple")?.let { return it }
            unique { TlReflect.loadGenerated("TLGen_${it}_$simple") }?.let { return it }
        }

        val member = simple.removePrefix("TL_").removePrefix("Tl_")
        val prefix = member.substringBefore('_', "")
        val contained = "$own.$member".takeIf { own.isNotEmpty() }
        // a `TL_` name never carried its container, a bare one in a container usually belongs to it
        val old = simple.startsWith("TL_")
        return listOfNotNull(
            table.nameOverrides["${container.ifEmpty { "TLRPC" }}.$simple"],
            "$prefix.${member.substringAfter('_')}".takeIf { prefix in table.namespaces },
            contained.takeUnless { old },
            member,
            contained.takeIf { old },
        ).firstNotNullOfOrNull(TlReflect::findTlClass)
            ?: unique { TlReflect.findTlClass("$it.$member") }
    }
}
