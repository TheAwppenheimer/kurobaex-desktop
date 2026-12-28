package kurobaex.app

import kotlinx.coroutines.flow.first
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.foundation.lazy.staggeredgrid.LazyStaggeredGridState
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import kotlinx.coroutines.Job
import kurobaex.sites.Board
import kurobaex.sites.Post
import kurobaex.sites.PostImage
import kurobaex.sites.Verdict
import kurobaex.sites.hiddenPosts
import kurobaex.sites.repliesByPost

data class SavedTab(val board: Board, val number: Long, val title: String)
data class SavedTabs(val active: Int, val tabs: List<SavedTab>)

data class SavedBoards(val active: Int, val boards: List<Board>)

/** One open board. Each catalog layout keeps its own place in the list. */
class BoardTab(val board: Board) {
    var catalog by mutableStateOf(Loadable<Post>())
    var job: Job? = null

    /** The search text, or null when the search box is closed. */
    var search by mutableStateOf<String?>(null)

    /** How much of the catalog is loaded, on sites that send it page by page. */
    var page by mutableStateOf(1)
    var pages by mutableStateOf(1)

    /** Shown instead of the catalog while they are not null. */
    var archive by mutableStateOf<BoardArchive?>(null)
    var archiveSearch by mutableStateOf<ArchiveSearch?>(null)
    var album by mutableStateOf<AlbumState?>(null)
    val listState = LazyListState()
    val gridState = LazyGridState()
    val staggeredState = LazyStaggeredGridState()

    suspend fun scrollTo(view: CatalogView, index: Int) = when (view) {
        CatalogView.LIST -> listState.scrollToItem(index)
        CatalogView.GRID -> gridState.scrollToItem(index)
        CatalogView.STAGGER -> staggeredState.scrollToItem(index)
    }
}

/** One open thread, with its own place in the list. */
class ThreadTab(
    val board: Board, val number: Long, title: String, place: PlaceEntity?, hides: Hides, filters: Filters,
    private val mine: (String, Long) -> Set<Long>,
) {
    var title by mutableStateOf(title)
    var posts by mutableStateOf(Loadable<Post>())
        private set
    var replies by mutableStateOf<Map<Long, List<Long>>>(emptyMap())
        private set
    /** Posts to fold away (true) or leave out (false). */
    val hidden by derivedStateOf {
        val filtered = verdicts.mapNotNull { (post, verdict) -> verdict.hide?.let { post to it } }.toMap()
        // The person's own choice about a post goes before what a filter says.
        hiddenPosts(number, replies, filtered + hides.of(board.key, number))
    }

    /** What the filters say about the posts they apply to. */
    val verdicts: Map<Long, Verdict> by derivedStateOf {
        if (filters.all.isEmpty()) return@derivedStateOf emptyMap()
        val own = mine(board.key, number)
        posts.items.associate { it.number to filters.judge(board.key, it, it.number == number, it.number in own) }.filterValues { it.hide != null || it.color != null }
    }

    /** A post that is about to be hidden (true) or removed (false), until the question about its replies is answered. */
    var hideQuestion by mutableStateOf<Pair<Long, Boolean>?>(null)

    /** Shown instead of the thread while it is not null. */
    var album by mutableStateOf<AlbumState?>(null)
    var job: Job? = null
    val listState = LazyListState()

    /** A post to scroll to as soon as it is loaded. */
    var goTo by mutableStateOf<Long?>(null)
    var highlighted by mutableStateOf<Long?>(null)

    /** Quote popups, the newest last. Each holds the numbers of the posts it shows. */
    val popups = mutableStateListOf<List<Long>>()

    /** Posts up to this number were read in an earlier visit. */
    val seenBefore = place?.lastSeen ?: 0L

    /** When each newer post came on screen, for the fading mark. */
    val seenAt = mutableStateMapOf<Long, Long>()
    var lastSeen = seenBefore
        private set
    var topPost = place?.topPost ?: 0L
        private set

    /** The place to go back to once, after the thread has loaded. */
    var returnTo: Long? = place?.topPost

    /** Posts that came in with a refresh and are not on screen yet: the first one, and how many. */
    var arrived by mutableStateOf<Pair<Long, Int>?>(null)

    /** Set when the site says the thread no longer exists. */
    var gone by mutableStateOf(false)
    var nextRefresh by mutableStateOf(0L)
    var quietChecks = 0

    /** The newest post its bookmark knew of when this tab was last loaded. */
    var caughtUp = 0L

    /** The site's own "last changed" time, sent along to save it work. */
    var lastChanged: String? = null

    /** The text searched for in this thread, or null when the search box is closed. */
    var search by mutableStateOf<String?>(null)
    var found by mutableStateOf<List<Int>>(emptyList())
    var foundPlace by mutableStateOf(0)

    /** KurobaEx's filter mode of the search: everything else is left out. */
    var onlyFound by mutableStateOf(false)
    val foundNumbers: Set<Long> by derivedStateOf { found.mapNotNullTo(HashSet()) { posts.items.getOrNull(it)?.number } }

    val canRefresh: Boolean
        get() = !gone && posts.items.firstOrNull().let { it == null || !(it.closed || it.archived || it.deleted) }

    fun show(loaded: Loadable<Post>) {
        if (loaded.items !== posts.items) {
            val before = posts.items.lastOrNull()?.number
            if (before != null) {
                val fresh = loaded.items.filter { it.number > before }
                if (fresh.isNotEmpty()) arrived = (arrived?.first ?: fresh.first().number) to (arrived?.second ?: 0) + fresh.size
            }
            replies = repliesByPost(loaded.items)
        }
        posts = loaded
    }

    /** A picture found elsewhere that belongs to a post. */
    fun addImage(post: Long, image: PostImage) {
        val items = posts.items.map { if (it.number == post && image.imageUrl !in it.images.map(PostImage::imageUrl)) it.copy(moreImages = it.moreImages + image) else it }
        posts = Loadable(items, posts.loading, posts.error, posts.checkUrl)
    }

    /** Called with the places of the posts that are on screen now. */
    fun onScreen(visible: List<Int>) {
        val now = System.currentTimeMillis()
        val shown = visible.mapNotNull { posts.items.getOrNull(it) }
        shown.firstOrNull()?.let { topPost = it.number }
        for (post in shown) {
            if (post.number > seenBefore && post.number !in seenAt) seenAt[post.number] = now
            if (post.number > lastSeen) lastSeen = post.number
        }
        arrived?.let { (first, _) -> if (lastSeen >= first) arrived = null }
    }

    fun moveFound(step: Int) {
        if (found.isNotEmpty()) foundPlace = (foundPlace + step).mod(found.size)
    }

    fun showPosts(numbers: List<Long>) {
        if (popups.lastOrNull() != numbers) popups.add(numbers)
    }
}

fun threadTitle(post: Post): String =
    post.subject ?: post.text.replace('\n', ' ').trim()
        .take(60).ifEmpty { "No.${post.number}" }
