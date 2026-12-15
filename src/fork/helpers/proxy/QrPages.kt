package desu.inugram.helpers.proxy

internal fun qrPages(links: List<String>): List<String> {
    val pages = mutableListOf<String>()
    var page = ""
    for (link in links) {
        require(link.isNotBlank() && '\n' !in link && '\r' !in link)
        val next = if (page.isEmpty()) link else "$page\n$link"
        if (page.isNotEmpty() && next.toByteArray().size > 850) {
            pages.add(page)
            page = link
        } else page = next
    }
    if (page.isNotEmpty()) pages.add(page)
    return pages
}
