package desu.inugram.helpers.proxy

internal object ProxyOwnership {
    fun retained(
        previous: Set<String>, incoming: Set<String>, otherOwners: Set<String>,
        merge: Boolean, selected: String?,
    ): Set<String> = previous.filterTo(linkedSetOf()) { merge || it == selected || it in incoming }.apply {
        // A matching manual entry must never become subscription-owned.
        incoming.filterTo(this) { it in otherOwners }
    }

    fun obsolete(previous: Set<String>, retained: Set<String>, otherOwners: Set<String>): Set<String> =
        previous - retained - otherOwners
}
