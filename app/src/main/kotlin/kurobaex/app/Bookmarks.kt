package kurobaex.app

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.google.gson.Gson
import com.google.gson.reflect.TypeToken
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kurobaex.core.GroupMatcher
import kurobaex.core.matchesGroup
import kurobaex.sites.Post
import kurobaex.sites.PostLink
import kurobaex.sites.commentSpans

const val DEFAULT_GROUP = 0L

/** KurobaEx's five orders. Each can also be turned round. */
enum class BookmarkOrder(val title: String) {
    CUSTOM("Custom sort order"), CREATED("Sort by bookmark creation time"), THREAD("Sort by thread id"),
    REPLIES("Sort by unread replies"), POSTS("Sort by unread posts")
}

fun BookmarkGroupEntity.rules(): List<GroupMatcher> =
    runCatching { Gson().fromJson(matchers, object : TypeToken<List<GroupMatcher>>() {}) }.getOrNull().orEmpty()

/** Bookmarked threads, their groups, and the posts marked as the person's own. */
class Bookmarks(
    private val dao: BookmarkDao,
    private val scope: CoroutineScope,
    private val options: Options,
    saved: List<BookmarkEntity>,
    savedGroups: List<BookmarkGroupEntity>,
    savedPosts: List<SavedPostEntity>,
) {
    var all by mutableStateOf(saved)
        private set
    var groups by mutableStateOf(withDefault(savedGroups))
        private set
    private var myPosts by mutableStateOf(savedPosts.toSet())

    // Keeps changes to the database in the order they were made.
    private val writing = Mutex()

    private fun write(action: suspend () -> Unit) {
        scope.launch { writing.withLock { action() } }
    }

    private fun withDefault(list: List<BookmarkGroupEntity>): List<BookmarkGroupEntity> {
        val complete = if (list.any { it.id == DEFAULT_GROUP }) list
        else list + BookmarkGroupEntity(DEFAULT_GROUP, "Default group", expanded = true, position = 0, matchers = "[]")
        return complete.sortedBy { it.position }
    }

    fun find(board: String, thread: Long) = all.firstOrNull { it.board == board && it.thread == thread }

    val unread get() = all.filter { it.watching }.sumOf { it.unread }
    val unreadReplies get() = all.sumOf { it.unreadReplies }

    /** Adds a bookmark in the first group whose rules fit, or removes it. */
    fun toggle(board: String, thread: Long, title: String, thumbnail: String?, first: Post?) {
        find(board, thread)?.let { return delete(listOf(it)) }
        val subject = first?.subject ?: title
        val comment = commentSpans(first?.commentHtml).joinToString("") { it.text }
        // As in KurobaEx, the default group comes last wherever it stands in the list.
        val group = groups.firstOrNull { it.id != DEFAULT_GROUP && matchesGroup(it.rules(), "4chan", board, subject, comment) }
        val entry = BookmarkEntity(
            board = board, thread = thread, title = title, thumbnail = thumbnail, groupId = group?.id ?: DEFAULT_GROUP,
            created = System.currentTimeMillis(), position = (all.maxOfOrNull { it.position } ?: 0) + 1,
        )
        all = all + entry
        write { dao.put(listOf(entry)) }
    }

    fun update(entry: BookmarkEntity) = updateAll(listOf(entry))

    private fun updateAll(entries: List<BookmarkEntity>) {
        val changed = entries.filter { new -> find(new.board, new.thread).let { it != null && it != new } }
        if (changed.isEmpty()) return
        val byThread = changed.associateBy { it.board to it.thread }
        all = all.map { byThread[it.board to it.thread] ?: it }
        write { dao.put(changed) }
    }

    fun delete(chosen: Collection<BookmarkEntity>) {
        val gone = chosen.map { it.board to it.thread }.toSet()
        all = all.filterNot { (it.board to it.thread) in gone }
        write { chosen.forEach { dao.remove(it.board, it.thread) } }
    }

    fun toggleWatching(entry: BookmarkEntity) {
        if (!entry.watching && (entry.deleted || entry.archived)) return // Nothing can ever change there.
        update(entry.copy(watching = !entry.watching))
    }

    fun moveTo(chosen: Collection<BookmarkEntity>, group: Long) = updateAll(chosen.map { it.copy(groupId = group) })

    /** Swaps a bookmark with its neighbour in the custom order. */
    fun shift(entry: BookmarkEntity, step: Int) {
        val siblings = all.filter { it.groupId == entry.groupId }.sortedBy { it.position }
        val other = siblings.getOrNull(siblings.indexOfFirst { it.thread == entry.thread && it.board == entry.board } + step) ?: return
        updateAll(listOf(entry.copy(position = other.position), other.copy(position = entry.position)))
    }

    fun sorted(group: Long, search: String): List<BookmarkEntity> {
        val base: Comparator<BookmarkEntity> = when (options.bookmarkOrder) {
            BookmarkOrder.CUSTOM -> compareBy { it.position }
            BookmarkOrder.CREATED -> compareBy { it.created }
            BookmarkOrder.THREAD -> compareBy { it.thread }
            BookmarkOrder.REPLIES -> compareBy({ it.unreadReplies }, { it.unread })
            BookmarkOrder.POSTS -> compareBy { it.unread }
        }
        var order = if (options.bookmarksReversed.on) base.reversed() else base
        if (options.inactiveToBottom.on) order = compareBy<BookmarkEntity> { !it.watching }.then(order)
        if (options.repliesToTop.on) order = compareByDescending<BookmarkEntity> { it.unreadReplies > 0 }.then(order)
        return all.filter { it.groupId == group && it.title.contains(search.trim(), true) }.sortedWith(order)
    }

    // ---- groups

    private fun putGroups(changed: List<BookmarkGroupEntity>) {
        val ids = changed.map { it.id }.toSet()
        groups = withDefault(groups.filterNot { it.id in ids } + changed)
        write { dao.putGroups(changed) }
    }

    /** Null when the name is empty or already used. */
    fun createGroup(name: String): BookmarkGroupEntity? {
        val clean = name.trim()
        if (clean.isEmpty() || groups.any { it.name.equals(clean, true) }) return null
        val group = BookmarkGroupEntity(
            id = maxOf(System.currentTimeMillis(), groups.maxOf { it.id } + 1), name = clean, expanded = true,
            position = groups.maxOf { it.position } + 1, matchers = "[]",
        )
        putGroups(listOf(group))
        return group
    }

    fun toggleExpanded(group: BookmarkGroupEntity) = putGroups(listOf(group.copy(expanded = !group.expanded)))

    fun setRules(group: BookmarkGroupEntity, rules: List<GroupMatcher>) =
        putGroups(listOf(group.copy(matchers = Gson().toJson(rules))))

    fun shiftGroup(group: BookmarkGroupEntity, step: Int) {
        val list = groups.toMutableList()
        val from = list.indexOfFirst { it.id == group.id }
        val to = from + step
        if (from < 0 || to !in list.indices) return
        list.add(to, list.removeAt(from))
        putGroups(list.mapIndexed { place, it -> it.copy(position = place) })
    }

    /** Its bookmarks go to the default group. */
    fun deleteGroup(group: BookmarkGroupEntity) {
        if (group.id == DEFAULT_GROUP) return
        moveTo(all.filter { it.groupId == group.id }, DEFAULT_GROUP)
        groups = groups.filterNot { it.id == group.id }
        write { dao.removeGroup(group.id) }
    }

    // ---- the person's own posts

    fun myPosts(board: String, thread: Long): Set<Long> =
        myPosts.filter { it.board == board && it.thread == thread }.mapTo(HashSet()) { it.post }

    fun toggleMine(board: String, thread: Long, post: Long) {
        val entry = SavedPostEntity(board, thread, post)
        if (entry in myPosts) {
            myPosts = myPosts - entry
            write { dao.removePost(board, thread, post) }
        } else {
            myPosts = myPosts + entry
            write { dao.putPost(entry) }
        }
    }

    // ---- what a check of the thread found

    /** The bookmark brought up to date with the posts of its thread, read up to [lastSeen]. */
    fun digest(entry: BookmarkEntity, posts: List<Post>, lastSeen: Long): BookmarkEntity {
        val first = posts.firstOrNull() ?: return entry
        val mine = myPosts(entry.board, entry.thread)
        val unread = posts.filter { it.number > lastSeen && it.number !in mine }
        val replies = if (mine.isEmpty()) 0 else unread.count { post ->
            commentSpans(post.commentHtml).any { (it.target as? PostLink)?.post in mine }
        }
        // A pinned closed thread can stay for years without a change, so it is not watched either.
        val finished = first.archived || first.deleted || (first.sticky && first.closed)
        return entry.copy(
            title = threadTitle(first), thumbnail = first.image?.thumbnailUrl ?: entry.thumbnail,
            watching = entry.watching && !finished, total = posts.size - 1, unread = unread.size, unreadReplies = replies,
            lastPost = posts.last().number, archived = first.archived, closed = first.closed, failed = false,
            bumpLimit = first.bumpLimit, imageLimit = first.imageLimit, fetched = true,
        )
    }
}
