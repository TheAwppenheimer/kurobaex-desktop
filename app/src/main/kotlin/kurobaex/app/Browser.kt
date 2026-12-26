package kurobaex.app

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.toComposeImageBitmap
import com.google.gson.Gson
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import kurobaex.core.ProxyConfig
import kurobaex.sites.Board
import kurobaex.sites.BoardLink
import kurobaex.sites.Chan4
import kurobaex.sites.LinkTarget
import kurobaex.sites.Post
import kurobaex.sites.PostImage
import kurobaex.sites.PostLink
import kurobaex.sites.ThreadLink
import kurobaex.sites.WebLink
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.Request
import java.awt.Desktop
import java.io.File
import java.io.IOException
import java.io.Reader

/** A piece of the screen that loads something from the network. */
class Loadable<T>(
    val items: List<T> = emptyList(),
    val loading: Boolean = false,
    val error: String? = null,
    /** Set when the site wants a browser check at this address. */
    val checkUrl: String? = null,
)

private const val MAX_CACHED_THUMBNAILS = 400

class Browser(
    private val scope: CoroutineScope,
    private val dataFolder: File,
    private val onTabsChanged: (String) -> Unit,
    private val proxy: () -> ProxyConfig?,
) {
    val session = SiteSession()
    private val media = MediaCache(File(dataFolder, "media-cache"))

    private val sound = SoundState()
    var viewer by mutableStateOf<ViewerState?>(null)

    fun showMedia(items: List<PostImage>, start: Int) {
        viewer = ViewerState(items, start, sound)
    }

    var boards by mutableStateOf(Loadable<Board>())
        private set
    var board by mutableStateOf<Board?>(null)
        private set
    var catalog by mutableStateOf(Loadable<Post>())
        private set
    val tabs = mutableStateListOf<ThreadTab>()
    var activeTab by mutableStateOf<ThreadTab?>(null)
        private set

    private var boardsJob: Job? = null
    private var catalogJob: Job? = null

    private var clientProxy: ProxyConfig? = null
    private var client = httpClient(null, session)

    // 4chan asks programs to make no more than one API request per second.
    private val apiTurn = Mutex()
    private var lastApiRequest = 0L

    private val thumbnailSlots = Semaphore(4)
    private val thumbnails = object : LinkedHashMap<String, ImageBitmap>(64, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, ImageBitmap>) =
            size > MAX_CACHED_THUMBNAILS
    }

    fun client() = proxy().let { wanted ->
        if (wanted != clientProxy) {
            clientProxy = wanted
            client = httpClient(wanted, session)
        }
        client
    }

    private suspend fun <T> api(url: String, read: (Reader) -> T): T {
        val http = client()
        apiTurn.withLock {
            delay(lastApiRequest + 1_000 - System.currentTimeMillis())
            lastApiRequest = System.currentTimeMillis()
        }
        return withContext(Dispatchers.IO) {
            http.newCall(Request.Builder().url(url).build()).execute().use { response ->
                if (response.needsBrowserCheck()) throw BrowserCheckNeeded(url)
                if (response.code == 404) throw IOException("Not found. The thread may have been deleted.")
                if (!response.isSuccessful) throw IOException("Server answered ${response.code}")
                read(response.body.charStream())
            }
        }
    }

    private fun <T> load(previous: List<T>, publish: (Loadable<T>) -> Unit, block: suspend () -> List<T>): Job {
        publish(Loadable(previous, loading = true))
        return scope.launch {
            try {
                publish(Loadable(block()))
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                publish(
                    Loadable(
                        previous,
                        error = error.message ?: error.javaClass.simpleName,
                        checkUrl = (error as? BrowserCheckNeeded)?.url,
                    ),
                )
            }
        }
    }

    fun loadBoards() {
        boardsJob?.cancel()
        boardsJob = load(boards.items, { boards = it }) { api(Chan4.BOARDS_URL, Chan4::readBoards) }
    }

    fun openBoard(selected: Board) {
        catalogJob?.cancel()
        val previous = if (selected == board) catalog.items else emptyList()
        board = selected
        catalogJob = load(previous, { catalog = it }) {
            api(Chan4.catalogUrl(selected.code)) { Chan4.readCatalog(it, selected) }
        }
    }

    fun closeBoard() {
        catalogJob?.cancel()
        board = null
        catalog = Loadable()
    }

    private fun boardByCode(code: String) =
        boards.items.firstOrNull { it.code == code } ?: Board(code, code, workSafe = false, customSpoilers = -1)

    /** Opens a thread in its own tab, or switches to the tab that already has it. */
    fun openThread(owner: Board, number: Long, post: Long? = null) {
        val tab = tabs.firstOrNull { it.board.code == owner.code && it.number == number }
            ?: ThreadTab(owner, number, "No.$number").also { tabs.add(it) }
        tab.popups.clear()
        if (post != null) tab.goTo = post
        activate(tab)
    }

    fun activate(tab: ThreadTab) {
        activeTab = tab
        // Tabs from the last run are loaded only when they are looked at.
        if (tab.job == null) reloadThread(tab)
        saveTabs()
    }

    fun switchTab(step: Int) {
        if (tabs.isEmpty()) return
        activate(tabs[(tabs.indexOf(activeTab) + step).mod(tabs.size)])
    }

    fun closeTab(tab: ThreadTab) {
        val position = tabs.indexOf(tab)
        if (position < 0) return
        tab.job?.cancel()
        tabs.removeAt(position)
        if (activeTab == tab) {
            activeTab = null
            tabs.getOrNull(position.coerceAtMost(tabs.lastIndex))?.let(::activate)
        }
        saveTabs()
    }

    fun reloadThread(tab: ThreadTab) {
        tab.job?.cancel()
        tab.job = load(tab.posts.items, tab::show) {
            api(Chan4.threadUrl(tab.board.code, tab.number)) { Chan4.readThread(it, tab.board) }
                .also { posts -> posts.firstOrNull()?.let { tab.title = threadTitle(it) } }
        }.also { job -> job.invokeOnCompletion { problem -> if (problem == null) scope.launch { saveTabs() } } }
    }

    private fun saveTabs() = onTabsChanged(
        Gson().toJson(SavedTabs(tabs.indexOf(activeTab), tabs.map { SavedTab(it.board, it.number, it.title) })),
    )

    fun restoreTabs(text: String?) {
        val saved = runCatching { Gson().fromJson(text, SavedTabs::class.java) }.getOrNull() ?: return
        tabs.addAll(saved.tabs.map { ThreadTab(it.board, it.number, it.title) })
        tabs.getOrNull(saved.active)?.let(::activate)
    }

    /** Follows a link clicked in a post. */
    fun follow(tab: ThreadTab, target: LinkTarget) {
        when (target) {
            is PostLink -> tab.showPosts(listOf(target.post))
            is ThreadLink -> when {
                target.board != tab.board.code || target.thread != tab.number ->
                    openThread(boardByCode(target.board), target.thread, target.post)
                target.post != null -> tab.showPosts(listOf(target.post!!))
            }
            is BoardLink -> openBoard(boardByCode(target.board))
            is WebLink -> scope.launch(Dispatchers.IO) {
                // Only web addresses ever reach Windows, never files or programs.
                runCatching { target.url.toHttpUrlOrNull()?.let { Desktop.getDesktop().browse(it.toUri()) } }
            }
        }
    }

    /** F5: reload whatever is on screen. */
    fun refresh() {
        val current = board
        if (current == null) loadBoards() else openBoard(current)
        activeTab?.let(::reloadThread)
    }

    /** Fills the screen with sample posts. Used only by the build check. */
    fun showSamples(owner: Board, threads: List<Post>, posts: List<Post>) {
        board = owner
        catalog = Loadable(threads)
        for (thread in threads) {
            val tab = ThreadTab(owner, thread.number, threadTitle(thread))
            tab.job = Job().apply { complete() }
            tab.show(Loadable(posts))
            tabs.add(tab)
        }
        activate(tabs.first())
    }

    suspend fun mediaFile(url: String): File {
        val http = client()
        return withContext(Dispatchers.IO) { media.get(http, url) }
    }

    /** Opens the browser window. The person passes the check there, then the page is loaded again. */
    fun passCheck(url: String, retry: () -> Unit) {
        scope.launch {
            try {
                if (browserCheck(url, "cf_clearance") != null) retry()
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                checkMessage = error.message
            }
        }
    }

    /** Why the browser window failed, if it did. */
    var checkMessage by mutableStateOf<String?>(null)

    suspend fun browserCheck(url: String, waitForCookie: String?): Int? =
        runBrowserCheck(url, waitForCookie, proxy(), File(dataFolder, "browser-profile"), session)

    suspend fun thumbnail(url: String): ImageBitmap? {
        thumbnails[url]?.let { return it }
        val http = client()
        return thumbnailSlots.withPermit {
            try {
                val bitmap = withContext(Dispatchers.IO) {
                    http.newCall(Request.Builder().url(url).build()).execute().use { response ->
                        if (!response.isSuccessful) return@use null
                        org.jetbrains.skia.Image.makeFromEncoded(response.body.bytes()).toComposeImageBitmap()
                    }
                }
                if (bitmap != null) thumbnails[url] = bitmap
                bitmap
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                null
            }
        }
    }
}
