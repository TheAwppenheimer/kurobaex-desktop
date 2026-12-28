package kurobaex.sites

/** KurobaEx's catalog orders, with its names. */
enum class CatalogOrder(val title: String) {
    BUMP("Bump order"), REPLY("Reply count"), IMAGE("Image count"), NEWEST("Newest"),
    OLDEST("Oldest"), MODIFIED("Latest reply"), ACTIVITY("Thread activity")
}

/** Threads come from the site in bump order. As in KurobaEx, pinned threads always stay on top. */
fun sortCatalog(threads: List<Post>, order: CatalogOrder, nowSeconds: Long): List<Post> {
    val sorted = when (order) {
        CatalogOrder.BUMP -> threads
        CatalogOrder.REPLY -> threads.sortedByDescending { it.replies }
        CatalogOrder.IMAGE -> threads.sortedByDescending { it.imageCount }
        CatalogOrder.NEWEST -> threads.sortedByDescending { it.unixSeconds }
        CatalogOrder.OLDEST -> threads.sortedBy { it.unixSeconds }
        CatalogOrder.MODIFIED -> threads.sortedByDescending { it.lastModified }
        CatalogOrder.ACTIVITY ->
            threads.sortedByDescending { it.replies / (nowSeconds - it.unixSeconds).coerceAtLeast(1).toDouble() }
    }
    return sorted.sortedByDescending { it.sticky }
}

fun matchesSearch(post: Post, text: String): Boolean {
    val wanted = text.trim()
    return wanted.isEmpty() || post.subject.orEmpty().contains(wanted, true) ||
        post.text.contains(wanted, true)
}

/** Understands a full address, "/g/", "g", "g/123", "/g/123", "123" and ">>123". */
fun parseIdentifier(text: String, currentBoard: String?): LinkTarget? {
    val clean = text.trim()
    val address = if (Regex("""[\w-]+(\.[\w-]+)+/.*""").matches(clean)) "https://$clean" else clean
    when (val link = linkTarget(address)) {
        is ThreadLink, is BoardLink -> return link
        else -> Unit
    }
    Regex("""(?:>>)?(\d+)""").matchEntire(clean)?.let { match ->
        // The board "3" is the only one that is a number.
        if (clean == "3") return BoardLink("3")
        return ThreadLink(currentBoard ?: return null, match.groupValues[1].toLongOrNull() ?: return null, null)
    }
    Regex("""/?([\p{L}\p{N}_-]{1,40})/(\d+)/?""").matchEntire(clean)?.let {
        return ThreadLink(it.groupValues[1], it.groupValues[2].toLongOrNull() ?: return null, null)
    }
    return Regex("""/?([\p{L}\p{N}_-]{1,40})/?""").matchEntire(clean)?.let { BoardLink(it.groupValues[1]) }
}
