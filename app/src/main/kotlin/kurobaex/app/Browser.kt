package kurobaex.app

import kotlinx.coroutines.flow.first
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.toComposeImageBitmap
import com.google.gson.Gson
import com.google.gson.JsonArray
import com.google.gson.JsonParseException
import com.google.gson.JsonParser
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.runInterruptible
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kurobaex.core.Duplicates
import kurobaex.core.SaveOptions
import kurobaex.core.refreshWait
import kurobaex.core.safeFileName
import kurobaex.sites.Board
import kurobaex.sites.BoardLink
import kurobaex.sites.CatalogOrder
import kurobaex.sites.Chan4
import kurobaex.sites.Chan4Search
import kurobaex.sites.FilterPart
import kurobaex.sites.LinkTarget
import kurobaex.sites.PostFilter
import kurobaex.sites.Post
import kurobaex.sites.PostHide
import kurobaex.sites.PostImage
import kurobaex.sites.PostLink
import kurobaex.sites.ThreadLink
import kurobaex.sites.Archive
import kurobaex.sites.ChanSite
import kurobaex.sites.Combined
import kurobaex.sites.mixCatalogs
import kurobaex.sites.DeadLink
import kurobaex.sites.FOURCHAN
import kurobaex.sites.Lynxchan
import kurobaex.sites.PageGone
import kurobaex.sites.Sites
import kurobaex.sites.boardKey
import kurobaex.sites.boardsOnPage
import kurobaex.sites.codeOf
import kurobaex.sites.readBoardList
import kurobaex.sites.siteOf
import kurobaex.sites.WebLink
import kurobaex.sites.mergePosts
import kurobaex.sites.posting
import kurobaex.sites.parseIdentifier
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.Request
import java.awt.Desktop
import java.io.File
import java.io.IOException
import java.io.Reader
import java.net.ConnectException
import java.net.UnknownHostException
import javax.net.ssl.SSLException

/** A piece of the screen that loads something from the network. */
class Loadable<T>(
    val items: List<T> = emptyList(),
    val loading: Boolean = false,
    val error: String? = null,
    /** Set when the site wants a browser check at this address. */
    val checkUrl: String? = null,
)

private const val MAX_CACHED_THUMBNAILS = 400

/** Board lists change rarely, so they are kept on disk this long. */
private const val BOARDS_KEPT_MS = 7L * 24 * 60 * 60 * 1000

private class SavedBoardList(val time: Long, val boards: List<Board>)

/** Boards saved by versions before 0.10 have no site. */
@Suppress("USELESS_ELVIS")
private fun Board.repaired() = copy(site = site ?: FOURCHAN)

/** What the last run left in the download tables. */
class DownloadStore(val dao: DownloadDao, val files: List<DownloadEntity>, val threads: List<SavedThreadEntity>)

class Browser(
    private val scope: CoroutineScope,
    val dataFolder: File,
    val options: Options,
    val history: History,
    val places: Places,
    val bookmarks: Bookmarks,
    val hides: Hides,
    store: DownloadStore,
    private val save: (String, String) -> Unit,
) {
    private val secrets = Secrets(options)
    val session = SiteSession().apply {
        restore(secrets.cookies)
        onLasting = { secrets.cookies = it }
    }
    private val media = MediaCache(File(dataFolder, "media-cache")) { options.cacheMegabytes.value * 1024L * 1024 }

    private val sound = SoundState(options)
    var viewer by mutableStateOf<ViewerState?>(null)

    /** [tab] is the thread the files belong to, or null when they come from a catalog. */
    fun showMedia(items: List<MediaItem>, start: Int, tab: ThreadTab?) {
        viewer = ViewerState(items, start, tab, sound)
    }

    val filters = Filters(options)
    var showFilters by mutableStateOf(false)

    /** A filter to start editing with, made from a post. */
    var newFilter by mutableStateOf<PostFilter?>(null)

    fun filterBy(part: FilterPart, text: String) {
        newFilter = PostFilter("\"$text\"", setOf(part))
        showFilters = true
    }

    val sites = SiteList(options, save)
    var showSites by mutableStateOf(false)
    private val boardLists = mutableStateMapOf<String, Loadable<Board>>()

    /** The boards of the site that is chosen in the board list. */
    val boards: Loadable<Board> get() = boardLists[sites.current.name] ?: Loadable()
    val boardTabs = mutableStateListOf<BoardTab>()
    var activeBoard by mutableStateOf<BoardTab?>(null)
        private set

    /** True while the list of all boards is shown instead of a catalog. */
    var choosingBoard by mutableStateOf(true)
    var order by mutableStateOf(CatalogOrder.entries.firstOrNull { it.name == options.saved["catalog-order"] } ?: CatalogOrder.BUMP)
        private set

    fun sortBy(chosen: CatalogOrder) {
        order = chosen
        save("catalog-order", chosen.name)
    }

    val tabs = mutableStateListOf<ThreadTab>()
    var activeTab by mutableStateOf<ThreadTab?>(null)
        private set

    private val boardJobs = HashMap<String, Job>()

    val proxies = Proxies(options, secrets)

    /** What the present connections were made for. The proxies are asked anew for every connection. */
    private var clientFor: Any? = null
    private var client = httpClient(proxies, options, session)

    private class Turn {
        val mutex = Mutex()
        var last = 0L
    }

    private val turns = HashMap<String, Turn>()

    private val thumbnailSlots = Semaphore(4)
    private val thumbnails = object : LinkedHashMap<String, ImageBitmap>(64, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, ImageBitmap>) =
            size > MAX_CACHED_THUMBNAILS
    }

    fun client() = listOf(proxies.all, options.userAgent.value, options.secureDns.on).let { wanted ->
        if (wanted != clientFor) {
            clientFor = wanted
            client = httpClient(proxies, options, session)
        }
        client
    }

    private suspend fun <T> api(url: String, isPage: Boolean = false, read: (Reader) -> T): T =
        checkNotNull(changed(url, null, {}, isPage, read))

    /** Null when nothing changed on the site since the time given in [since]. */
    private suspend fun <T> changed(url: String, since: String?, onTime: (String?) -> Unit, isPage: Boolean = false, read: (Reader) -> T): T? {
        val http = client()
        val host = url.substringAfter("://").substringBefore('/')
        // 4chan asks programs to make no more than one API request per second. Other sites name no limit.
        val pause = if (host.endsWith("4cdn.org") || host.endsWith("4chan.org")) 1_000 else 500
        val turn = turns.getOrPut(host) { Turn() }
        turn.mutex.withLock {
            delay(turn.last + pause - System.currentTimeMillis())
            turn.last = System.currentTimeMillis()
        }
        return withContext(Dispatchers.IO) {
            val request = Request.Builder().url(url)
            if (since != null) request.header("If-Modified-Since", since)
            http.newCall(request.build()).execute().use { response ->
                if (response.code == 304 && since != null) return@use null
                if (response.needsBrowserCheck()) throw BrowserCheckNeeded(url)
                if (response.code == 404) throw PageGone("Not found. It may have been deleted.")
                if (!response.isSuccessful) throw IOException("Server answered ${response.code}")
                val body = response.body.charStream().buffered()
                // Data was asked for. A web page instead is nearly always a check for robots.
                body.mark(64)
                val start = CharArray(32).let { String(it, 0, body.read(it).coerceAtLeast(0)) }.trimStart('\uFEFF', ' ', '\r', '\n')
                body.reset()
                if (!isPage && start.startsWith("<")) throw BrowserCheckNeeded(url, certain = false)
                try {
                    read(body)
                } catch (wrong: JsonParseException) {
                    throw IOException("The site sent something this app cannot read.", wrong)
                } catch (wrong: IllegalStateException) {
                    throw IOException("The site sent something this app cannot read.", wrong)
                } catch (wrong: ClassCastException) {
                    throw IOException("The site sent something this app cannot read.", wrong)
                }.also { onTime(response.header("Last-Modified")) }
            }
        }
    }

    /** [known] is what stays on screen when loading fails. */
    private fun <T> load(previous: List<T>, publish: (Loadable<T>) -> Unit, known: () -> List<T> = { previous }, block: suspend () -> List<T>): Job {
        publish(Loadable(previous, loading = true))
        return scope.launch {
            try {
                publish(Loadable(block()))
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                publish(failed(known(), error))
            }
        }
    }

    private fun <T> failed(previous: List<T>, error: Exception) = Loadable(
        previous,
        error = error.message ?: error.javaClass.simpleName,
        checkUrl = (error as? BrowserCheckNeeded)?.url,
    )

    private fun boardFile(site: String) = File(dataFolder, "boards/${site.replace(Regex("[^A-Za-z0-9._-]"), "_")}.json")

    /** Shows the boards of a site. They come from the disk when they were loaded not long ago. */
    fun chooseSite(site: ChanSite) {
        sites.choose(site)
        choosingBoard = true
        showBoards(site)
    }

    fun showBoards(site: ChanSite = sites.current) {
        if (boardJobs[site.name]?.isActive == true) return
        val kept = keptBoards(site)
        if (kept == null || System.currentTimeMillis() - kept.time > BOARDS_KEPT_MS) loadBoards(site)
    }

    private fun keptBoards(site: ChanSite): SavedBoardList? {
        val kept = runCatching { Gson().fromJson(boardFile(site.name).readText(), SavedBoardList::class.java) }.getOrNull() ?: return null
        if (boardLists[site.name]?.items.isNullOrEmpty()) boardLists[site.name] = Loadable(kept.boards.map { it.repaired() })
        return kept
    }

    fun loadBoards(site: ChanSite = sites.current) {
        val name = site.name
        boardJobs[name]?.cancel()
        val old = boardLists[name]?.items.orEmpty()
        if (site.boardsUrl(1) == null) {
            // The archives keep boards of 4chan, so its list knows their names.
            if (site is Archive && boardLists[FOURCHAN] == null) keptBoards(Sites.byName(FOURCHAN))
            val names = if (site is Archive) boardLists[FOURCHAN]?.items.orEmpty().associateBy { it.code } else emptyMap()
            boardLists[name] = Loadable(site.builtInBoards.map { it.copy(title = it.title.ifEmpty { names[it.code]?.title.orEmpty() }) })
            return
        }
        boardLists[name] = Loadable(old, loading = true)
        boardJobs[name] = scope.launch {
            val found = LinkedHashMap<String, Board>()
            try {
                var page = 1
                var pages = 1
                // Some sites have thousands of boards, sent in many pieces. Each piece is shown at once.
                while (page <= pages) {
                    val part = api(site.boardsUrl(page)!!, read = site::readBoards)
                    pages = part.pages
                    part.boards.forEach { found.putIfAbsent(it.code, it) }
                    if (found.size > old.size) boardLists[name] = Loadable(found.values.toList(), loading = page < pages)
                    page++
                }
                val boards = found.values.toList()
                boardLists[name] = Loadable(boards)
                withContext(Dispatchers.IO) {
                    val file = boardFile(name)
                    file.parentFile.mkdirs()
                    file.writeText(Gson().toJson(SavedBoardList(System.currentTimeMillis(), boards)))
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                boardLists[name] = failed(if (found.size > old.size) found.values.toList() else old, error)
            }
        }
    }

    /**
     * Opens what the person typed: the name or address of a site, or a link to a board or thread.
     * An unknown site is tried as one of the two most common kinds. Returns what went wrong, or null.
     */
    suspend fun addSite(text: String): String? {
        val clean = text.trim()
        val wanted = clean.lowercase()
        val address = webAddress(clean)
        val known = Sites.all.firstOrNull { it.name.lowercase() == wanted || it.nickname?.lowercase() == wanted }
            ?: address?.let { Sites.byHost(it.host) }?.takeIf { '.' in clean && (address.port == 443 || address.port == 80) }
            ?: Sites.all.filter { it.name.lowercase().startsWith(wanted) }.singleOrNull()
        if (known != null) {
            chooseSite(known)
            if (address != null && address.encodedPath.length > 1) openIdentifier(clean)
            return null
        }
        if (address == null) return "That is not a site this app knows. Type its web address."
        val root = rootOf(address)
        try {
            val site = lookAt(root, address) ?: return "This site is of a kind the app cannot read. It understands sites made with vichan or LynxChan."
            chooseSite(site)
            return null
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: BrowserCheckNeeded) {
            // Tried again only after the person has passed the check.
            return try {
                if (browserCheck(error.url, "cf_clearance") != null) addSite(text) else "The browser check was closed before it was done."
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: Exception) {
                "The site asks for a browser check, but the browser window failed: ${failure.message}"
            }
        } catch (error: Exception) {
            return "The site did not answer: ${error.message}"
        }
    }

    private suspend fun lookAt(root: String, address: HttpUrl): ChanSite? {
        /** Null when the site has no such page or it holds something else. */
        suspend fun <T> attempt(url: String, isPage: Boolean = false, read: (Reader) -> T): T? = try {
            api(url, isPage, read)
        } catch (error: IOException) {
            // No answer at all is a different problem, which the person should hear about.
            if (error is BrowserCheckNeeded && error.certain) throw error
            if (error is UnknownHostException || error is ConnectException || error is SSLException) throw error
            null
        }
        val lynx = Lynxchan("?", root)
        if (attempt(lynx.boardsUrl(1)) { lynx.readBoards(it).boards }?.isNotEmpty() == true) return sites.add(address, "lynxchan", null)
        if (attempt("$root/boards.json") { readBoardList(JsonParser.parseReader(it), "?").boards }?.isNotEmpty() == true) {
            return sites.add(address, "vichan", null)
        }
        val page = attempt("$root/", isPage = true) { it.readText() }.orEmpty()
        val typed = address.pathSegments.firstOrNull { it.isNotBlank() }?.let { it to it }
        val boards = (listOfNotNull(typed) + boardsOnPage(page, address.host)).distinctBy { it.first }
        // One real catalog proves that the rest can be read too.
        val works = boards.take(3).any { (code, _) ->
            attempt("$root/$code/catalog.json") { JsonParser.parseReader(it) is JsonArray } == true
        }
        return if (works) sites.add(address, "vichan", boards) else null
    }

    /** Opens a board in its own tab, or switches to the tab that already has it. */
    fun openBoard(selected: Board) {
        val tab = boardTabs.firstOrNull { it.board.key == selected.key } ?: BoardTab(selected).also { boardTabs.add(it) }
        history.visited(selected.key, 0, "${selected.label} ${selected.title}")
        activate(tab)
    }

    fun activate(tab: BoardTab) {
        activeBoard = tab
        choosingBoard = false
        if (tab.job == null) reloadCatalog(tab)
        saveBoards()
    }

    fun reloadCatalog(tab: BoardTab) {
        tab.job?.cancel()
        val chan = tab.board.chan
        tab.job = load(tab.catalog.items, { tab.catalog = it }) {
            if (chan === Combined) return@load readCombined(tab)
            val page = api(chan.catalogUrl(tab.board.code, 1), chan.catalogIsPage) { chan.readCatalog(it, tab.board) }
            tab.page = 1
            tab.pages = page.pages
            page.threads
        }
    }

    private suspend fun readCombined(tab: BoardTab): List<Post> {
        val parts = Combined.lists[tab.board.code].orEmpty().map(::boardByCode)
        val found = mutableListOf<List<Post>>()
        val problems = mutableListOf<String>()
        for (part in parts) {
            try {
                found += api(part.chan.catalogUrl(part.code, 1), part.chan.catalogIsPage) { part.chan.readCatalog(it, part) }.threads.map { it.copy(owner = part) }
                // Each board is shown as soon as it is here.
                if (part != parts.last()) tab.catalog = Loadable(mixCatalogs(found), loading = true)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                problems += "${part.label}: ${error.message}"
            }
        }
        if (found.isEmpty()) throw IOException(problems.joinToString("\n").ifEmpty { "This combined catalog no longer exists." })
        if (problems.isNotEmpty()) notice = Notice("Some boards could not be loaded:\n${problems.joinToString("\n")}", null)
        return mixCatalogs(found)
    }

    var showCombined by mutableStateOf(false)

    fun saveCombined(lists: Map<String, List<String>>) {
        Combined.lists = lists
        save("combined-boards", Gson().toJson(lists))
    }

    init {
        @Suppress("UNCHECKED_CAST")
        val saved = runCatching { Gson().fromJson(options.saved["combined-boards"], Map::class.java) as? Map<String, List<String>> }.getOrNull()
        Combined.lists = saved.orEmpty().filterValues { list -> list.all { it is String } }
    }

    val linkTitles = LinkTitles(options, File(dataFolder, "link-titles.json"), scope) { client() }
    val thirdEye = ThirdEye(options) { client() }

    /** Adds the next page of a catalog, on sites that do not send all of it at once. */
    fun loadMore(tab: BoardTab) {
        if (tab.catalog.loading || tab.page >= tab.pages) return
        val chan = tab.board.chan
        val before = tab.catalog.items
        tab.job = load(before, { tab.catalog = it }) {
            val next = tab.page + 1
            val page = api(chan.catalogUrl(tab.board.code, next), chan.catalogIsPage) { chan.readCatalog(it, tab.board) }
            tab.page = next
            tab.pages = page.pages
            // Threads move between pages while someone reads.
            (before + page.threads).distinctBy { it.number }
        }
    }

    fun openArchive(tab: BoardTab) {
        tab.archive = BoardArchive()
        loadArchive(tab)
    }

    fun loadArchive(tab: BoardTab) {
        val archive = tab.archive ?: return
        archive.job?.cancel()
        archive.job = load(archive.threads.items, { archive.threads = it }) {
            try {
                api(tab.board.chan.archiveUrl(tab.board.code) ?: throw PageGone("none"), isPage = true, read = Chan4::readArchive)
            } catch (_: PageGone) {
                throw IOException("Board ${tab.board.label} has no archive.")
            }
        }
    }

    /** Opens the album of a thread, or of the catalog when [tab] is null. */
    fun openAlbum(tab: ThreadTab?) {
        if (tab != null) tab.album = AlbumState() else activeBoard?.album = AlbumState()
    }

    /** Esc: closes an open album or archive. Returns false when there is none. */
    fun closeSidePage(): Boolean {
        val thread = activeTab
        val board = activeBoard.takeIf { !choosingBoard }
        when {
            thread?.album != null -> if (thread.album?.selected != null) thread.album?.selected = null else thread.album = null
            board?.album != null -> if (board.album?.selected != null) board.album?.selected = null else board.album = null
            board?.archive != null -> board.archive = null
            board?.archiveSearch != null -> board.archiveSearch = null
            else -> return false
        }
        return true
    }

    // ---- hidden threads and posts

    /** [tab] is null for a thread in the catalog. */
    fun isHidden(board: Board, tab: ThreadTab?, post: Post): Boolean =
        if (tab != null) post.number in tab.hidden else threadHide(board, post) != null

    /** Whether a thread of the catalog is hidden, by hand or by a filter. */
    fun threadHide(board: Board, post: Post): PostHide? =
        (hides.ofThread(board.key, post.number) ?: filters.judge(board.key, post, isFirst = true, isMine = false).hide)?.takeIf { !it.restored }

    fun restoreThread(board: Board, post: Post) {
        hides.remove(board.key, post.number, post.number)
        if (threadHide(board, post) != null) hides.put(board.key, post.number, post.number, PostHide(true, false, restored = true))
    }

    fun restore(tab: ThreadTab, post: Long) {
        val chain = hides.of(tab.board.key, tab.number)[post]?.withReplies ?: false
        hides.remove(tab.board.key, tab.number, post)
        // Still hidden as an answer to a hidden post: then it needs a note of its own.
        if (post in tab.hidden) hides.put(tab.board.key, tab.number, post, PostHide(true, chain, restored = true))
    }

    fun closeBoard(tab: BoardTab) {
        val position = boardTabs.indexOf(tab)
        if (position < 0) return
        tab.job?.cancel()
        boardTabs.removeAt(position)
        if (activeBoard == tab) {
            activeBoard = null
            val next = boardTabs.getOrNull(position.coerceAtMost(boardTabs.lastIndex))
            if (next == null) choosingBoard = true else activate(next)
        }
        saveBoards()
    }

    private fun saveBoards() =
        save("board-tabs", Gson().toJson(SavedBoards(boardTabs.indexOf(activeBoard), boardTabs.map { it.board })))

    fun openHistory(entry: HistoryEntity) {
        val board = boardByCode(entry.board)
        if (entry.thread == 0L) openBoard(board) else openThread(board, entry.thread)
    }

    /** Returns false when the text could not be understood. */
    fun openIdentifier(text: String): Boolean {
        val here = activeBoard?.board?.site ?: sites.current.name
        when (val target = parseIdentifier(text, activeBoard?.board?.code)) {
            is BoardLink -> openBoard(boardByCode(boardKey(target.site ?: here, target.board)))
            is ThreadLink -> openLinked(boardByCode(boardKey(target.site ?: here, target.board)), target.thread, target.post)
            else -> return false
        }
        return true
    }

    /** Returns false when the address is not one of an image or video. */
    fun openMediaAddress(text: String): Boolean {
        val url = text.trim().toHttpUrlOrNull() ?: return false
        val name = url.pathSegments.last()
        val extension = name.substringAfterLast('.', "").lowercase()
        if (extension !in videoTypes && extension !in imageTypes) return false
        val image = PostImage(name.substringBeforeLast('.'), extension, "", url.toString(), false, 0)
        showMedia(listOf(MediaItem(image, null, null)), 0, null)
        return true
    }

    /** Only web addresses ever reach Windows, never files or programs. */
    fun openWebsite(url: String) {
        scope.launch(Dispatchers.IO) {
            runCatching { url.toHttpUrlOrNull()?.let { Desktop.getDesktop().browse(it.toUri()) } }
        }
    }

    fun boardByCode(key: String): Board {
        val site = siteOf(key)
        if (boardLists[site] == null) keptBoards(Sites.byName(site))
        return boardLists[site]?.items?.firstOrNull { it.key == key }
            ?: Sites.byName(site).builtInBoards.firstOrNull { it.key == key }
            ?: Board(codeOf(key), "", workSafe = true, customSpoilers = -1, site = site)
    }

    /** Opens a thread in its own tab, or switches to the tab that already has it. */
    fun openThread(owner: Board, number: Long, post: Long? = null) {
        val tab = tabs.firstOrNull { it.board.key == owner.key && it.number == number }
            ?: ThreadTab(owner, number, "No.$number", places.find(owner.key, number), hides, filters, bookmarks::myPosts).also { tabs.add(it) }
        history.visited(owner.key, number, tab.title)
        tab.popups.clear()
        if (post != null) tab.goTo = post
        activate(tab)
    }

    fun activate(tab: ThreadTab) {
        activeTab = tab
        // Tabs from the last run are loaded only when they are looked at.
        // A bookmark may know of newer posts than the tab has.
        if (tab.job == null || isBehind(tab)) reloadThread(tab)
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
        places.store(tab)
        tabs.removeAt(position)
        if (activeTab == tab) {
            activeTab = null
            tabs.getOrNull(position.coerceAtMost(tabs.lastIndex))?.let(::activate)
        }
        saveTabs()
    }

    /** Asked for by the person, so the waiting times start over. */
    fun reloadThread(tab: ThreadTab) {
        tab.quietChecks = 0
        checkThread(tab)
    }

    private fun checkThread(tab: ThreadTab) {
        tab.job?.cancel()
        var previous = tab.posts.items
        val known = bookmarks.find(tab.board.key, tab.number)?.lastPost ?: 0L
        tab.job = load(previous, tab::show, { previous }) {
            try {
                if (previous.isEmpty()) {
                    previous = savedThreads.posts(tab.board.key, tab.number)
                    val kept = savedThreads.find(tab.board.key, tab.number)
                    if (previous.isNotEmpty() && kept?.state == ThreadStatus.COMPLETED) {
                        // Nothing new can come. The reload button still asks the site.
                        tab.title = threadTitle(previous[0])
                        tab.gone = !previous[0].archived && !previous[0].closed
                        return@load previous
                    }
                    if (previous.isNotEmpty()) tab.show(Loadable(previous, loading = true))
                }
                val fresh = changed(
                    tab.board.chan.threadUrl(tab.board.code, tab.number), tab.lastChanged.takeIf { previous.isNotEmpty() },
                    onTime = { tab.lastChanged = it }, isPage = tab.board.chan.threadIsPage,
                ) { tab.board.chan.readThread(it, tab.board) }
                val posts = if (fresh == null) previous else mergePosts(previous, fresh)
                posts.firstOrNull()?.let {
                    tab.title = threadTitle(it)
                    history.describe(tab.board.key, tab.number, tab.title, it.image?.thumbnailUrl)
                }
                tab.gone = false
                tab.caughtUp = maxOf(tab.caughtUp, known)
                val quiet = posts.lastOrNull()?.number == previous.lastOrNull()?.number
                tab.quietChecks = if (quiet) tab.quietChecks + 1 else 0
                posts
            } catch (error: PageGone) {
                tab.gone = true
                throw error
            } finally {
                tab.nextRefresh =
                    System.currentTimeMillis() + refreshWait(tab.quietChecks, tab.posts.items.size) * 1_000L
            }
        }.also { job -> job.invokeOnCompletion { problem -> if (problem == null) scope.launch { saveTabs() } } }
    }

    /** Runs for as long as the app does. Only the thread being looked at is refreshed, as in KurobaEx. */
    suspend fun keepFresh(lookingAtThread: () -> Boolean) {
        while (true) {
            delay(500)
            val tab = activeTab ?: continue
            places.store(tab)
            looking = lookingAtThread()
            if (!looking) continue
            updateOpenBookmark(tab)
            if (!options.autoRefresh.on || !tab.canRefresh) continue
            if (tab.posts.loading || tab.posts.checkUrl != null || tab.posts.items.isEmpty()) continue
            if (System.currentTimeMillis() >= tab.nextRefresh) checkThread(tab)
        }
    }

    // ---- bookmarks

    private var toldOpenThread: Any? = null

    /** False while the window is minimized, in the tray, or showing the settings. */
    private var looking = false

    private fun isBehind(tab: ThreadTab): Boolean {
        val newest = bookmarks.find(tab.board.key, tab.number)?.lastPost ?: return false
        return newest > tab.caughtUp && newest > (tab.posts.items.lastOrNull()?.number ?: return false)
    }

    /** The thread on screen tells its bookmark what was read; it needs no check of its own. */
    private fun updateOpenBookmark(tab: ThreadTab) {
        val entry = bookmarks.find(tab.board.key, tab.number) ?: return
        val posts = tab.posts.items
        if (posts.isEmpty() || isBehind(tab)) return // Old posts would wipe the counts of the new ones.
        val state = listOf(tab, System.identityHashCode(posts), tab.lastSeen, tab.gone, entry, bookmarks.myPosts(entry.board, entry.thread))
        if (state == toldOpenThread) return
        val seen = maxOf(tab.lastSeen, places.find(entry.board, entry.thread)?.lastSeen ?: 0L)
        val current = bookmarks.digest(entry, posts, seen).let {
            if (tab.gone) it.copy(deleted = true, watching = false) else it.copy(notified = it.lastPost)
        }
        bookmarks.update(current)
        toldOpenThread = state.toMutableList().also { it[4] = current }
    }

    fun toggleBookmark(tab: ThreadTab) {
        val first = tab.posts.items.firstOrNull()
        toggleBookmark(tab.board.key, tab.number, tab.title, first?.image?.thumbnailUrl, first)
    }

    fun toggleBookmark(board: String, thread: Long, title: String, thumbnail: String?, first: Post?) {
        val entry = bookmarks.find(board, thread)
        if (entry != null) {
            deleteBookmarks(listOf(entry))
        } else {
            bookmarks.toggle(board, thread, title, thumbnail, first)
            checkBookmarksNow(onlyNew = true)
        }
    }

    fun deleteBookmarks(entries: Collection<BookmarkEntity>) {
        bookmarks.delete(entries)
        if (options.historyGoesWithBookmark.on) history.delete(entries.mapNotNull { history.find(it.board, it.thread) })
    }

    fun deleteHistory(entries: Collection<HistoryEntity>) {
        history.delete(entries.filter { history.find(it.board, it.thread) != null })
        val matching = entries.mapNotNull { bookmarks.find(it.board, it.thread) }
        if (options.bookmarkGoesWithHistory.on) bookmarks.delete(matching)
    }

    fun openBookmark(entry: BookmarkEntity) = openThread(boardByCode(entry.board), entry.thread)

    fun markRead(entries: Collection<BookmarkEntity>) {
        for (entry in entries) {
            places.markRead(entry.board, entry.thread, entry.lastPost)
            bookmarks.update(entry.copy(unread = 0, unreadReplies = 0, notified = entry.lastPost))
        }
    }

    /** Shows a message from Windows. The last part is what a click on it opens. */
    var notify: (title: String, text: String, open: BookmarkEntity?) -> Unit = { _, _, _ -> }

    private var lastRound = 0L
    private var onlyNew = false
    private val pageTimes = HashMap<String, Long>()

    fun checkBookmarksNow(onlyNew: Boolean = false) {
        this.onlyNew = onlyNew && lastRound != 0L
        if (!onlyNew) pageTimes.clear()
        wakeWatcher.trySend(Unit)
    }

    private val wakeWatcher = Channel<Unit>(Channel.CONFLATED)

    /**
     * Runs for as long as the app does. As in KurobaEx, every minute, and five seconds more for each ten
     * bookmarks. Less often while the window is minimized or closed to the tray.
     */
    suspend fun watchBookmarks(inBackground: () -> Boolean) {
        while (true) {
            val asked = withTimeoutOrNull(500) { wakeWatcher.receive() } != null
            if (!asked) {
                if (!options.watchBookmarks.on) continue
                val active = bookmarks.all.count { it.watching }
                val seconds = if (inBackground()) options.backgroundMinutes.value * 60 else 60 + active / 10 * 5
                if (System.currentTimeMillis() < lastRound + seconds * 1_000L) continue
            }
            val justNew = asked && onlyNew
            onlyNew = false
            checkBookmarks(justNew)
            if (!justNew) lastRound = System.currentTimeMillis()
        }
    }

    /** Threads the filter watcher has dealt with, so a bookmark that was deleted does not come back. */
    private val handled = LinkedHashSet(options.saved["filter-watch-handled"].orEmpty().split(' ').filter { it.isNotEmpty() })
    private var lastFilterRound = 0L

    /** Looks through the catalogs of the boards that watch filters name. Runs for as long as the app does. */
    suspend fun watchFilters() {
        while (true) {
            delay(5_000)
            val boards = filters.set().watched
            if (!options.watchFilters.on || boards.isEmpty()) continue
            if (System.currentTimeMillis() < lastFilterRound + options.filterMinutes.value * 60_000L) continue
            lastFilterRound = System.currentTimeMillis()
            checkWatchFilters()
        }
    }

    /** Looks at the catalogs right away. */
    fun restartFilterWatcher() {
        lastFilterRound = 0
        if (!options.watchFilters.on) notice = Notice("The filter watcher is turned off in Settings.")
        else if (filters.set().watched.isEmpty()) notice = Notice("There are no watch filters.")
    }

    suspend fun checkWatchFilters() {
        val told = mutableListOf<BookmarkEntity>()
        for (key in filters.set().watched) {
            val board = boardByCode(key)
            val threads = try {
                api(board.chan.catalogUrl(board.code, 1), board.chan.catalogIsPage) { board.chan.readCatalog(it, board) }.threads
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                continue // The next round tries again.
            }
            for (thread in threads) {
                val filter = filters.set().watches(key, thread) ?: continue
                if (!handled.add("$key/${thread.number}") || bookmarks.find(key, thread.number) != null) continue
                bookmarks.toggle(key, thread.number, threadTitle(thread), thread.image?.thumbnailUrl, thread)
                if (options.groupWatched.on) {
                    // A group for each filter, named after its note or pattern.
                    val name = filter.note.ifBlank { filter.pattern }.take(40).trim()
                    val group = bookmarks.groups.firstOrNull { it.name.equals(name, true) } ?: bookmarks.createGroup(name)
                    val entry = bookmarks.find(key, thread.number)
                    if (group != null && entry != null) bookmarks.moveTo(listOf(entry), group.id)
                }
                if (filter.notify) bookmarks.find(key, thread.number)?.let(told::add)
            }
        }
        while (handled.size > 2_000) handled.remove(handled.first())
        save("filter-watch-handled", handled.joinToString(" "))
        checkBookmarksNow(onlyNew = true)
        if (told.isNotEmpty()) notify(told.singleOrNull()?.title ?: "Filters", "Bookmarked ${count(told.size, "new matched thread")}", told.singleOrNull())
    }

    private suspend fun checkBookmarks(justNew: Boolean) {
        val before = bookmarks.all
        for (entry in before) {
            if (!entry.watching || (justNew && entry.fetched)) continue
            val open = activeTab?.takeIf { it.board.key == entry.board && it.number == entry.thread }
            // The thread on screen refreshes itself and passes on what it finds.
            if (open != null && looking && options.autoRefresh.on && open.canRefresh && entry.fetched) continue
            checkBookmark(entry)
            if (open != null && isBehind(open)) open.nextRefresh = 0L
        }
        if (justNew) return
        for (board in before.filter { it.watching }.map { it.board }.distinct()) checkPages(board)
        tellNews(before)
    }

    private suspend fun checkBookmark(old: BookmarkEntity) {
        var changedAt = old.lastChanged
        val board = boardByCode(old.board)
        val result = runCatching {
            changed(board.chan.threadUrl(board.code, old.thread), old.lastChanged.takeIf { old.fetched }, { changedAt = it }, board.chan.threadIsPage) {
                board.chan.readThread(it, board)
            }
        }
        // The bookmark may have been changed or deleted while the site was answering.
        val entry = bookmarks.find(old.board, old.thread) ?: return
        val posts = result.getOrNull()
        when (val problem = result.exceptionOrNull()) {
            null -> if (posts != null) {
                val seen = places.find(entry.board, entry.thread)?.lastSeen ?: 0L
                bookmarks.update(bookmarks.digest(entry, posts, seen).copy(lastChanged = changedAt))
            } else if (entry.failed) {
                bookmarks.update(entry.copy(failed = false))
            }
            is CancellationException -> throw problem
            is PageGone -> bookmarks.update(entry.copy(deleted = true, watching = false, fetched = true))
            else -> bookmarks.update(entry.copy(failed = true))
        }
    }

    /** Which page each thread is on; the last one is where threads fall off the board. */
    private suspend fun checkPages(board: String) {
        val now = System.currentTimeMillis()
        if (now - (pageTimes[board] ?: 0L) < 5 * 60_000L) return
        val address = Sites.byName(siteOf(board)).pagesUrl(codeOf(board)) ?: return
        val pages = try {
            api(address, read = Chan4::readPages)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            return // Only extra information; the next round tries again.
        }
        pageTimes[board] = now
        for (entry in bookmarks.all.filter { it.board == board && it.watching }) {
            bookmarks.update(entry.copy(page = pages.indexOfFirst { entry.thread in it } + 1, pages = pages.size))
        }
    }

    private fun count(number: Int, one: String, many: String = one + "s") = "$number ${if (number == 1) one else many}"

    private fun tellNews(before: List<BookmarkEntity>) {
        val old = before.associateBy { it.board to it.thread }
        // Nothing is told about a thread's first check: everything in it is new then.
        val now = bookmarks.all.filter { old[it.board to it.thread]?.fetched == true }
        val fresh = now.filter { it.lastPost > maxOf(it.notified, old[it.board to it.thread]!!.lastPost) && it.unread > 0 }
        val replied = fresh.filter { it.unreadReplies > old[it.board to it.thread]!!.unreadReplies }
        fun one(entries: List<BookmarkEntity>) = entries.singleOrNull()
        if (options.notifyReplies.on && replied.isNotEmpty()) {
            val text = "You have ${count(replied.sumOf { it.unreadReplies }, "reply", "replies")} in ${count(replied.size, "thread")}"
            notify(one(replied)?.title ?: "Bookmarks", text, one(replied))
        } else if (options.notifyPosts.on && fresh.isNotEmpty()) {
            val text = "${count(fresh.sumOf { it.unread }, "new post")} in ${count(fresh.size, "thread")}"
            notify(one(fresh)?.title ?: "Bookmarks", text, one(fresh))
        }
        val falling = now.filter { it.onLastPage && !old[it.board to it.thread]!!.onLastPage }
        if (options.notifyLastPage.on && falling.isNotEmpty()) {
            notify(one(falling)?.title ?: "Bookmarks", "${count(falling.size, "thread")} hit the last page", one(falling))
        }
        fresh.forEach { bookmarks.update(it.copy(notified = it.lastPost)) }
    }

    private fun saveTabs() = save(
        "tabs",
        Gson().toJson(SavedTabs(tabs.indexOf(activeTab), tabs.map { SavedTab(it.board, it.number, it.title) })),
    )

    fun restoreBoards() {
        val saved = runCatching { Gson().fromJson(options.saved["board-tabs"], SavedBoards::class.java) }.getOrNull() ?: return
        boardTabs.addAll(saved.boards.map { BoardTab(it.repaired()) })
        boardTabs.getOrNull(saved.active)?.let(::activate)
    }

    fun restoreTabs() {
        val saved = runCatching { Gson().fromJson(options.saved["tabs"], SavedTabs::class.java) }.getOrNull() ?: return
        tabs.addAll(saved.tabs.map {
            val board = it.board.repaired()
            ThreadTab(board, it.number, it.title, places.find(board.key, it.number), hides, filters, bookmarks::myPosts)
        })
        tabs.getOrNull(saved.active)?.let(::activate)
    }

    /** Follows a link clicked in a post. */
    fun follow(tab: ThreadTab, target: LinkTarget) {
        when (target) {
            is PostLink -> tab.showPosts(listOf(target.post))
            is ThreadLink -> {
                val key = boardKey(target.site ?: tab.board.site, target.board)
                val post = target.post
                if (key != tab.board.key || target.thread != tab.number) openLinked(boardByCode(key), target.thread, post)
                else tab.showPosts(listOf(post ?: target.thread))
            }
            is DeadLink -> {
                val board = target.board?.let { boardByCode(boardKey(tab.board.site, it)) } ?: tab.board
                askArchive(ArchiveWish(board, null, target.post, guess = tab.number.takeIf { board.key == tab.board.key }))
            }
            is BoardLink -> openBoard(boardByCode(boardKey(target.site ?: tab.board.site, target.board)))
            is WebLink -> if (options.askLinks.on) linkToOpen = target.url else openWebsite(target.url)
        }
    }

    // ---- archives of deleted threads

    /** Set while the person chooses an archive. */
    var archiveWish by mutableStateOf<ArchiveWish?>(null)
    var notice by mutableStateOf<Notice?>(null)

    fun askArchive(wish: ArchiveWish) {
        val archives = Sites.archivesOf(wish.board)
        when (archives.size) {
            0 -> notice = Notice("No archive keeps ${wish.board.label}")
            1 -> openInArchive(archives[0], wish)
            else -> archiveWish = wish
        }
    }

    fun openInArchive(archive: Archive, wish: ArchiveWish) {
        archiveWish = null
        sites.turnOn(archive)
        openLinked(boardByCode(boardKey(archive.name, wish.board.code)), wish.thread ?: 0, wish.post, wish.guess)
    }

    /** Opens a thread. When [thread] is 0 the archive is asked first which thread the post is in. */
    private fun openLinked(board: Board, thread: Long, post: Long?, guess: Long? = null) {
        if (thread != 0L) return openThread(board, thread, post)
        val archive = board.chan as? Archive ?: return
        val address = archive.postUrl(board.code, post ?: return)
        if (address == null) {
            if (guess != null) openThread(board, guess, post)
            else notice = Notice("${archive.nickname} cannot look up a single post. Try another archive.")
            return
        }
        scope.launch {
            try {
                val found = api(address, read = archive::readThreadOfPost)
                if (found != null) openThread(board, found, post) else notice = Notice("${archive.nickname} does not have post No.$post.")
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: PageGone) {
                notice = Notice("${archive.nickname} does not have post No.$post. Another archive may have it.")
            } catch (error: Exception) {
                val check = (error as? BrowserCheckNeeded)?.url
                notice = Notice("${archive.nickname}: ${error.message}", check) { openLinked(board, 0, post, guess) }
            }
        }
    }

    fun openArchiveSearch(tab: BoardTab) {
        tab.archiveSearch = ArchiveSearch(tab.board.code, start = tab.board.site)
    }

    fun searchArchive(tab: BoardTab, more: Boolean) {
        val search = tab.archiveSearch ?: return
        if (search.text.isBlank() && search.subject.isBlank()) return
        val archive = if (more) search.used ?: return else search.archive
        val living = archive === Chan4Search
        if (!living) sites.turnOn(archive)
        val board = boardByCode(boardKey(if (living) FOURCHAN else archive.name, tab.board.code))
        search.used = archive
        if (!more) {
            search.page = 0
            search.board = board
            search.hasMore = false
            search.note = null
        }
        val before = if (more) search.results.items else emptyList()
        search.job?.cancel()
        search.job = load(before, { search.results = it }) {
            val next = search.page + 1
            val page = api(archive.searchUrl(board.code, search.text, search.subject, next), isPage = true) { archive.readSearch(it, board, next) }
            search.page = next
            search.hasMore = page.hasMore && page.posts.isNotEmpty()
            search.note = page.note
            (before + page.posts).distinctBy { it.number }
        }
    }

    /** F5: reload whatever is on screen. */
    fun refresh() {
        val catalog = activeBoard
        when {
            choosingBoard || catalog == null -> loadBoards()
            catalog.archive != null -> loadArchive(catalog)
            catalog.archiveSearch != null -> searchArchive(catalog, more = false)
            else -> reloadCatalog(catalog)
        }
        activeTab?.let(::reloadThread)
    }

    /** Fills the screen with sample posts. Used only by the build check. */
    fun showSamples(boards: List<Board>, threads: List<Post>, posts: List<Post>) {
        for (board in boards) {
            val tab = BoardTab(board)
            tab.job = Job().apply { complete() }
            tab.catalog = Loadable(threads)
            boardTabs.add(tab)
            history.visited(board.key, 0, "${board.label} ${board.title}")
        }
        for (thread in threads) {
            val tab = ThreadTab(boards[0], thread.number, threadTitle(thread), null, hides, filters, bookmarks::myPosts)
            tab.job = Job().apply { complete() }
            tab.show(Loadable(posts))
            tab.nextRefresh = Long.MAX_VALUE
            tabs.add(tab)
            history.visited(boards[0].key, thread.number, tab.title)
            history.describe(boards[0].key, thread.number, tab.title, thread.image?.thumbnailUrl)
        }
        activate(boardTabs.first())
        activate(tabs.first())
    }

    suspend fun mediaFile(url: String): File {
        withContext(Dispatchers.IO) { savedThreads.file(url) }?.let { return it }
        val http = client()
        return withContext(Dispatchers.IO) { media.get(http, url) }
    }

    /** For the build check, which has its own server for sounds. */
    var soundAddress: (String) -> String = { it }

    /**
     * A sound linked in a file name. Unlike KurobaEx it goes through the proxy too, so there is nothing to warn about.
     * The file host gets no cookies.
     */
    suspend fun soundFile(url: String, onShare: (Float) -> Unit): File {
        val http = httpClient(proxies, options)
        return runInterruptible(Dispatchers.IO) { media.getSound(http, soundAddress(url), onShare) }
    }

    private val prefetching = Semaphore(2)

    /** Gets a file ready before it is asked for. Stops when the post leaves the screen. */
    suspend fun prefetch(image: PostImage) {
        if (image.extension.lowercase() !in videoTypes + imageTypes || image.size > options.prefetchMegabytes.value * 1024L * 1024) return
        prefetching.withPermit {
            try {
                mediaFile(image.imageUrl)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                // Told only when the person opens the file.
            }
        }
    }

    suspend fun cacheSize(): Long = withContext(Dispatchers.IO) { media.size() }
    suspend fun clearCache() = withContext(Dispatchers.IO) { media.clear() }

    fun forgetMedia(url: String) = media.remove(url)

    // ---- posting

    val posting = Posting(scope, options, File(dataFolder, "attachments"), session, secrets, { client() }) { form, thread, post ->
        bookmarks.toggleMine(form.board.key, thread, post)
        if (form.thread == null) openThread(form.board, thread)
        val tab = tabs.firstOrNull { it.board.key == form.board.key && it.number == thread }
        if (tab != null && form.thread != null) reloadThread(tab)
        if (options.bookmarkOwn.on && bookmarks.find(form.board.key, thread) == null) {
            val first = tab?.posts?.items?.firstOrNull()
            toggleBookmark(form.board.key, thread, first?.let(::threadTitle) ?: tab?.title ?: "No.$thread", first?.image?.thumbnailUrl, first)
        }
    }

    /** The form for a new thread is open on this board. */
    var signIn by mutableStateOf(false)
    var settingsGroup by mutableStateOf(settingsGroups[1])

    /** A web address waiting for a yes before it is opened. */
    var linkToOpen by mutableStateOf<String?>(null)
    var about by mutableStateOf<AboutPage?>(null)

    fun canPost(board: Board) = board.chan.posting != null

    /** Opens the form of a thread and quotes a post in it. */
    fun quote(tab: ThreadTab, post: Post, withText: Boolean) {
        val form = posting.form(tab.board, tab.number)
        form.open = true
        val start = form.comment.selection.min.let { if (it > 0 && form.comment.text[it - 1] != '\n') "\n" else "" }
        val text = if (withText) post.text.trim().lines().filter { it.isNotBlank() }.joinToString("") { ">$it\n" } else ""
        form.insert("$start>>${post.number}\n$text")
    }

    /** What the person should be told after asking to delete a post. */
    fun deletePost(tab: ThreadTab, post: Long, onlyFile: Boolean) {
        scope.launch {
            val problem = posting.delete(tab.board, tab.number, post, onlyFile)
            notice = Notice(problem?.let { "The post was not deleted: $it" } ?: if (onlyFile) "The file was deleted." else "The post was deleted.")
            if (problem == null) reloadThread(tab)
        }
    }

    // ---- downloads

    private var storedSaveOptions by mutableStateOf(
        runCatching { Gson().fromJson(options.saved["save-options"], SaveOptions::class.java) }.getOrNull().let { saved ->
            // An unknown word in the saved text would leave a hole here.
            val root = saved?.root.orEmpty().ifBlank { File(System.getProperty("user.home"), "Downloads/KurobaEx").path }
            @Suppress("USELESS_ELVIS")
            (saved ?: SaveOptions()).let { it.copy(root = root, duplicates = it.duplicates ?: Duplicates.ASK) }
        },
    )
    var saveOptions: SaveOptions
        get() = storedSaveOptions
        set(value) {
            storedSaveOptions = value
            save("save-options", Gson().toJson(value))
        }

    /** Files waiting for the person to choose how to save them. Empty: only the settings are shown. */
    var saveDialog by mutableStateOf<List<MediaItem>?>(null)

    /** The picture to look up in a search engine, until one is chosen. */
    var imageSearch by mutableStateOf<String?>(null)
    var gestureSettings by mutableStateOf(false)
    var buttonSettings by mutableStateOf(false)

    /** The thread that is about to be kept, until the question about it is answered. */
    var threadToSave by mutableStateOf<ThreadTab?>(null)
    var showSavedThreads by mutableStateOf(false)
    var exportFolder: File? = null

    /** Esc: closes the newest download dialog. Null when none is open. */
    fun closeDownloadDialog(): Boolean = when {
        linkToOpen != null -> true.also { linkToOpen = null }
        about != null -> true.also { about = null }
        signIn -> true.also { signIn = false }
        showCombined || showThirdEye || showThemes -> true.also {
            showCombined = false
            showThirdEye = false
            showThemes = false
        }
        showFilters -> true.also {
            showFilters = false
            newFilter = null
        }
        saveDialog != null -> true.also { saveDialog = null }
        imageSearch != null -> true.also { imageSearch = null }
        gestureSettings || buttonSettings -> true.also {
            gestureSettings = false
            buttonSettings = false
        }
        downloads.resolving -> true.also { downloads.resolving = false }
        threadToSave != null -> true.also { threadToSave = null }
        else -> false
    }
    var showThirdEye by mutableStateOf(false)
    var showThemes by mutableStateOf(false)
    val downloadDialogOpen get() = linkToOpen != null || about != null || signIn || showCombined || showThirdEye || showThemes || showFilters || imageSearch != null || gestureSettings || buttonSettings || saveDialog != null || downloads.resolving || threadToSave != null

    val downloads = Downloads(store.dao, scope, store.files) { url, target, onBytes ->
        val http = client()
        runInterruptible(Dispatchers.IO) {
            val here = savedThreads.file(url) ?: media.find(url)
            if (here == null) fetchFile(http, url, target, onBytes) else writeWhole(target) { here.copyTo(it, overwrite = true) }
        }
    }

    val savedThreadsFolder = File(dataFolder, "saved-threads")
    val savedThreads: SavedThreads = SavedThreads(
        savedThreadsFolder, store.dao, scope, options, store.threads,
        object : ThreadSource {
            override fun board(key: String) = boardByCode(key)
            override suspend fun thread(board: Board, number: Long, since: String?, onTime: (String?) -> Unit) = changed(
                board.chan.threadUrl(board.code, number), since, onTime, board.chan.threadIsPage,
            ) { board.chan.readThread(it, board) }

            override suspend fun file(url: String, target: File) {
                val http = client()
                runInterruptible(Dispatchers.IO) {
                    val here = media.find(url)
                    if (here == null) fetchFile(http, url, target) else writeWhole(target) { here.copyTo(it, overwrite = true) }
                }
            }

            override suspend fun thumbnail(url: String, target: File) {
                val http = client()
                runInterruptible(Dispatchers.IO) {
                    val addresses = thumbnailAddresses(url)
                    addresses.forEachIndexed { index, address ->
                        try {
                            fetchFile(http, address, target)
                            return@runInterruptible
                        } catch (gone: FileGone) {
                            if (index == addresses.lastIndex) throw gone
                        }
                    }
                }
            }
        },
    )

    /** The folder and the name a file would get, or null when the extra folders cannot be used. */
    fun placeFor(item: MediaItem, how: SaveOptions = saveOptions, name: String = ""): Pair<File, String>? {
        val key = item.board?.key
        val thread = item.thread ?: viewer?.tab?.number ?: item.post ?: 0L
        val subject = if (item.board == null) null else
            tabs.firstOrNull { it.board.key == key && it.number == thread }?.posts?.items?.firstOrNull()?.subject
                ?: boardTabs.firstOrNull { it.board.key == key }?.catalog?.items?.firstOrNull { it.number == thread }?.subject
        val folder = how.folder(item.board?.site.orEmpty(), item.board?.code.orEmpty(), thread, subject.orEmpty()) ?: return null
        val image = item.image
        return folder to if (name.isBlank()) how.fileName(image.fileName, image.imageUrl, image.extension) else safeFileName(name, image.extension)
    }

    /** Puts the files in the queue. [name] replaces the name of a single file. */
    fun save(items: List<MediaItem>, name: String = ""): List<Download> {
        val files = items.mapNotNull { item -> placeFor(item, name = name)?.let { (folder, file) -> Triple(item.image, folder, file) } }
        return downloads.add(files, saveOptions.duplicates)
    }

    fun openFolder(folder: File) {
        scope.launch(Dispatchers.IO) { runCatching { if (folder.isDirectory) Desktop.getDesktop().open(folder) } }
    }

    /** Opens the browser window. The person passes the check there, then the page is loaded again. */
    fun passCheck(url: String, cookie: String = "cf_clearance", retry: () -> Unit) {
        scope.launch {
            try {
                if (browserCheck(url, cookie) != null) retry()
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
        runBrowserCheck(url, waitForCookie, url.toHttpUrlOrNull()?.let { proxies.forHost(it.host) }, File(dataFolder, "browser-profile"), session)

    suspend fun thumbnail(url: String): ImageBitmap? {
        thumbnails[url]?.let { return it }
        val http = client()
        return thumbnailSlots.withPermit {
            try {
                val bitmap = withContext(Dispatchers.IO) {
                    val kept = savedThreads.file(url)?.let { runCatching { org.jetbrains.skia.Image.makeFromEncoded(it.readBytes()).toComposeImageBitmap() }.getOrNull() }
                    kept ?: thumbnailAddresses(url).firstNotNullOfOrNull { address ->
                        http.newCall(Request.Builder().url(address).build()).execute().use { response ->
                            if (!response.isSuccessful) return@use null
                            org.jetbrains.skia.Image.makeFromEncoded(response.body.bytes()).toComposeImageBitmap()
                        }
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

    /** Added vichan sites do not say which kind of picture their thumbnails are, so the usual kinds are tried. */
    private fun thumbnailAddresses(url: String): List<String> {
        if (!url.endsWith(".png") || "/thumb/" !in url) return listOf(url)
        val base = url.removeSuffix(".png")
        return listOf(url, "$base.jpg", "$base.webp", "$base.gif")
    }
}
