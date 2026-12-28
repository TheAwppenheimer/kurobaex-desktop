package kurobaex.sites

/** Joins a fresh copy of a thread with the one on screen. Posts the site removed stay, marked as deleted. */
fun mergePosts(old: List<Post>, fresh: List<Post>): List<Post> {
    if (old.isEmpty() || fresh.isEmpty()) return fresh
    val numbers = fresh.mapTo(HashSet()) { it.number }
    val removed = old.filter { it.number !in numbers }.map { if (it.deleted) it else it.copy(deleted = true) }
    return if (removed.isEmpty()) fresh else (fresh + removed).sortedBy { it.number }
}

/** The person's choice about a post: only folded away ([onlyHide]) or gone, and whether replies follow it. */
data class PostHide(
    val onlyHide: Boolean,
    val withReplies: Boolean,
    /** Brought back by hand, so it stays even when the post it answers is hidden with its replies. */
    val restored: Boolean = false,
)

/**
 * Which posts of a thread to hide (true) or remove (false), with the reply chains, as in KurobaEx's
 * PostHideHelper.kt (GPLv3). The first post always stays: hiding it means hiding the thread in the catalog.
 */
fun hiddenPosts(thread: Long, replies: Map<Long, List<Long>>, hides: Map<Long, PostHide>): Map<Long, Boolean> {
    val result = HashMap<Long, Boolean>()
    val chains = ArrayDeque<Long>()
    for ((post, hide) in hides) {
        if (post == thread || hide.restored) continue
        result[post] = hide.onlyHide
        if (hide.withReplies) chains.add(post)
    }
    while (chains.isNotEmpty()) {
        val post = chains.removeFirst()
        for (reply in replies[post].orEmpty()) {
            if (reply == thread || reply in hides || reply in result) continue
            result[reply] = result.getValue(post)
            chains.add(reply)
        }
    }
    return result
}

/** The posts this one answers, up to the start of the talk, and everything that was said in answer to it. */
fun replyChain(post: Long, replies: Map<Long, List<Long>>): Set<Long> {
    val quotes = HashMap<Long, MutableList<Long>>()
    for ((quoted, answers) in replies) answers.forEach { quotes.getOrPut(it) { mutableListOf() }.add(quoted) }
    val chain = sortedSetOf(post)
    fun follow(links: Map<Long, List<Long>>) {
        val left = ArrayDeque(listOf(post))
        while (left.isNotEmpty()) links[left.removeFirst()].orEmpty().forEach { if (chain.add(it)) left.add(it) }
    }
    follow(quotes)
    follow(replies)
    return chain
}
