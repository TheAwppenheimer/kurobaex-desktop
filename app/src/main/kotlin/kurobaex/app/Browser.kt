package kurobaex.app

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.toComposeImageBitmap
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
import kurobaex.sites.Chan4
import kurobaex.sites.Post
import okhttp3.Request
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
    private val proxy: () -> ProxyConfig?,
) {
    val session = SiteSession()
    private val media = MediaCache(File(dataFolder, "media-cache"))

    var viewer by mutableStateOf<ViewerState?>(null)

    var boards by mutableStateOf(Loadable<Board>())
        private set
    var board by mutableStateOf<Board?>(null)
        private set
    var catalog by mutableStateOf(Loadable<Post>())
        private set
    var thread by mutableStateOf<Long?>(null)
        private set
    var posts by mutableStateOf(Loadable<Post>())
        private set

    private var boardsJob: Job? = null
    private var catalogJob: Job? = null
    private var threadJob: Job? = null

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

    private var threadBoard: Board? = null

    fun openThread(number: Long) {
        val current = board ?: return
        loadThread(current, number)
    }

    fun reloadThread() {
        val current = threadBoard ?: return
        val number = thread ?: return
        loadThread(current, number)
    }

    private fun loadThread(owner: Board, number: Long) {
        threadJob?.cancel()
        val previous = if (number == thread && owner == threadBoard) posts.items else emptyList()
        threadBoard = owner
        thread = number
        threadJob = load(previous, { posts = it }) {
            api(Chan4.threadUrl(owner.code, number)) { Chan4.readThread(it, owner) }
        }
    }

    /** F5: reload whatever is on screen. */
    fun refresh() {
        val current = board
        if (current == null) loadBoards() else openBoard(current)
        reloadThread()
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
