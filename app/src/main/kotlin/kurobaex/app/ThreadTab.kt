package kurobaex.app

import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.foundation.lazy.staggeredgrid.LazyStaggeredGridState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import kotlinx.coroutines.Job
import kurobaex.sites.Board
import kurobaex.sites.Post
import kurobaex.sites.commentSpans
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
class ThreadTab(val board: Board, val number: Long, title: String) {
    var title by mutableStateOf(title)
    var posts by mutableStateOf(Loadable<Post>())
        private set
    var replies by mutableStateOf<Map<Long, List<Long>>>(emptyMap())
        private set
    var job: Job? = null
    val listState = LazyListState()

    /** A post to scroll to as soon as it is loaded. */
    var goTo by mutableStateOf<Long?>(null)
    var highlighted by mutableStateOf<Long?>(null)

    /** Quote popups, the newest last. Each holds the numbers of the posts it shows. */
    val popups = mutableStateListOf<List<Long>>()

    fun show(loaded: Loadable<Post>) {
        if (loaded.items !== posts.items) replies = repliesByPost(loaded.items)
        posts = loaded
    }

    fun showPosts(numbers: List<Long>) {
        if (popups.lastOrNull() != numbers) popups.add(numbers)
    }
}

fun threadTitle(post: Post): String =
    post.subject ?: commentSpans(post.commentHtml).joinToString("") { it.text }.replace('\n', ' ').trim()
        .take(60).ifEmpty { "No.${post.number}" }
