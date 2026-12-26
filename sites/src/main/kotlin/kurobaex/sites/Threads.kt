package kurobaex.sites

/** Joins a fresh copy of a thread with the one on screen. Posts the site removed stay, marked as deleted. */
fun mergePosts(old: List<Post>, fresh: List<Post>): List<Post> {
    if (old.isEmpty() || fresh.isEmpty()) return fresh
    val numbers = fresh.mapTo(HashSet()) { it.number }
    val removed = old.filter { it.number !in numbers }.map { if (it.deleted) it else it.copy(deleted = true) }
    return if (removed.isEmpty()) fresh else (fresh + removed).sortedBy { it.number }
}
