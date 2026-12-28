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
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kurobaex.core.ProxyConfig
import kurobaex.core.freeFile
import kurobaex.core.refreshWait
import kurobaex.core.safeFileName
import kurobaex.sites.Board
import kurobaex.sites.BoardLink
import kurobaex.sites.CatalogOrder
import kurobaex.sites.Chan4
import kurobaex.sites.LinkTarget
import kurobaex.sites.Post
import kurobaex.sites.PostHide
import kurobaex.sites.PostImage
import kurobaex.sites.PostLink
import kurobaex.sites.ThreadLink
import kurobaex.sites.WebLink
import kurobaex.sites.mergePosts
import kurobaex.sites.parseIdentifier
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.Request
import java.awt.Desktop
import java.io.File
import java.io.IOException
import java.io.Reader

/** The site says the page does not exist. */
class PageGone(message: String) : IOException(message)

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
    val options: Options,
    val history: History,
    val places: Places,
    val bookmarks: Bookmarks,
    val hides: Hides,
    private val save: (String, String) -> Unit,
    private val proxy: () -> ProxyConfig?,
) {
    val session = SiteSession()
    private val media = MediaCache(File(dataFolder, "media-cache"))

    private val sound = SoundState(options)
    var viewer by mutableStateOf<ViewerState?>(null)

    /** [tab] is the thread the files belong to, or null when they come from a catalog. */
    fun showMedia(items: List<MediaItem>, start: Int, tab: ThreadTab?) {
        viewer = ViewerState(items, start, tab, sound)
    }

    var boards by mutableStateOf(Loadable<Board>())
        private set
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

    private var boardsJob: Job? = null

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

    private suspend fun <T> api(url: String, read: (Reader) -> T): T = checkNotNull(changed(url, null, {}, read))

    /** Null when nothing changed on the site since the time given in [since]. */
    private suspend fun <T> changed(url: String, since: String?, onTime: (String?) -> Unit, read: (Reader) -> T): T? {
        val http = client()
        apiTurn.withLock {
            delay(lastApiRequest + 1_000 - System.currentTimeMillis())
            lastApiRequest = System.currentTimeMillis()
        }
        return withContext(Dispatchers.IO) {
            val request = Request.Builder().url(url)
            if (since != null) request.header("If-Modified-Since", since)
            http.newCall(request.build()).execute().use { response ->
                if (response.code == 304 && since != null) return@use null
                if (response.needsBrowserCheck()) throw BrowserCheckNeeded(url)
                if (response.code == 404) throw PageGone("Not found. It may have been deleted.")
                if (!response.isSuccessful) throw IOException("Server answered ${response.code}")
                read(response.body.charStream()).also { onTime(response.header("Last-Modified")) }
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
        boardsJob = load(boards.items, { boards = it }) { api(Chan4.boardsUrl, Chan4::readBoards) }
    }

    /** Opens a board in its own tab, or switches to the tab that already has it. */
    fun openBoard(selected: Board) {
        val tab = boardTabs.firstOrNull { it.board.code == selected.code } ?: BoardTab(selected).also { boardTabs.add(it) }
        history.visited(selected.code, 0, "/${selected.code}/ ${selected.title}")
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
        tab.job = load(tab.catalog.items, { tab.catalog = it }) {
            api(Chan4.catalogUrl(tab.board.code)) { Chan4.readCatalog(it, tab.board) }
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
                api(Chan4.archiveUrl(tab.board.code), Chan4::readArchive)
            } catch (_: PageGone) {
                throw IOException("Board /${tab.board.code}/ has no archive.")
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
            else -> return false
        }
        return true
    }

    // ---- hidden threads and posts

    /** [tab] is null for a thread in the catalog. */
    fun isHidden(board: Board, tab: ThreadTab?, post: Post): Boolean =
        if (tab != null) post.number in tab.hidden else hides.ofThread(board.code, post.number) != null

    fun restore(tab: ThreadTab, post: Long) {
        val chain = hides.of(tab.board.code, tab.number)[post]?.withReplies ?: false
        hides.remove(tab.board.code, tab.number, post)
        // Still hidden as an answer to a hidden post: then it needs a note of its own.
        if (post in tab.hidden) hides.put(tab.board.code, tab.number, post, PostHide(true, chain, restored = true))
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
        when (val target = parseIdentifier(text, activeBoard?.board?.code)) {
            is BoardLink -> openBoard(boardByCode(target.board))
            is ThreadLink -> openThread(boardByCode(target.board), target.thread, target.post)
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

    private fun boardByCode(code: String) =
        boards.items.firstOrNull { it.code == code } ?: Board(code, code, workSafe = false, customSpoilers = -1)

    /** Opens a thread in its own tab, or switches to the tab that already has it. */
    fun openThread(owner: Board, number: Long, post: Long? = null) {
        val tab = tabs.firstOrNull { it.board.code == owner.code && it.number == number }
            ?: ThreadTab(owner, number, "No.$number", places.find(owner.code, number), hides).also { tabs.add(it) }
        history.visited(owner.code, number, tab.title)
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
        val previous = tab.posts.items
        val known = bookmarks.find(tab.board.code, tab.number)?.lastPost ?: 0L
        tab.job = load(previous, tab::show) {
            try {
                val fresh = changed(
                    Chan4.threadUrl(tab.board.code, tab.number), tab.lastChanged.takeIf { previous.isNotEmpty() },
                    onTime = { tab.lastChanged = it },
                ) { Chan4.readThread(it, tab.board) }
                val posts = if (fresh == null) previous else mergePosts(previous, fresh)
                posts.firstOrNull()?.let {
                    tab.title = threadTitle(it)
                    history.describe(tab.board.code, tab.number, tab.title, it.image?.thumbnailUrl)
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
        val newest = bookmarks.find(tab.board.code, tab.number)?.lastPost ?: return false
        return newest > tab.caughtUp && newest > (tab.posts.items.lastOrNull()?.number ?: return false)
    }

    /** The thread on screen tells its bookmark what was read; it needs no check of its own. */
    private fun updateOpenBookmark(tab: ThreadTab) {
        val entry = bookmarks.find(tab.board.code, tab.number) ?: return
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
        toggleBookmark(tab.board.code, tab.number, tab.title, first?.image?.thumbnailUrl, first)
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

    private suspend fun checkBookmarks(justNew: Boolean) {
        val before = bookmarks.all
        for (entry in before) {
            if (!entry.watching || (justNew && entry.fetched)) continue
            val open = activeTab?.takeIf { it.board.code == entry.board && it.number == entry.thread }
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
        val result = runCatching {
            changed(Chan4.threadUrl(old.board, old.thread), old.lastChanged.takeIf { old.fetched }, { changedAt = it }) {
                Chan4.readThread(it, boardByCode(old.board))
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
        val pages = try {
            api(Chan4.pagesUrl(board), Chan4::readPages)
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
        boardTabs.addAll(saved.boards.map(::BoardTab))
        boardTabs.getOrNull(saved.active)?.let(::activate)
    }

    fun restoreTabs() {
        val saved = runCatching { Gson().fromJson(options.saved["tabs"], SavedTabs::class.java) }.getOrNull() ?: return
        tabs.addAll(saved.tabs.map { ThreadTab(it.board, it.number, it.title, places.find(it.board.code, it.number), hides) })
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
            is WebLink -> openWebsite(target.url)
        }
    }

    /** F5: reload whatever is on screen. */
    fun refresh() {
        val catalog = activeBoard
        when {
            choosingBoard || catalog == null -> loadBoards()
            catalog.archive != null -> loadArchive(catalog)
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
            history.visited(board.code, 0, "/${board.code}/ ${board.title}")
        }
        for (thread in threads) {
            val tab = ThreadTab(boards[0], thread.number, threadTitle(thread), null, hides)
            tab.job = Job().apply { complete() }
            tab.show(Loadable(posts))
            tab.nextRefresh = Long.MAX_VALUE
            tabs.add(tab)
            history.visited(boards[0].code, thread.number, tab.title)
            history.describe(boards[0].code, thread.number, tab.title, thread.image?.thumbnailUrl)
        }
        activate(boardTabs.first())
        activate(tabs.first())
    }

    suspend fun mediaFile(url: String): File {
        val http = client()
        return withContext(Dispatchers.IO) { media.get(http, url) }
    }

    fun forgetMedia(url: String) = media.remove(url)

    /** Saves a file to Downloads/KurobaEx under its original name and returns where it went. */
    suspend fun download(image: PostImage): File {
        val source = mediaFile(image.imageUrl)
        return withContext(Dispatchers.IO) {
            downloadFolder.mkdirs()
            freeFile(downloadFolder, safeFileName(image.fileName, image.extension)).also { source.copyTo(it) }
        }
    }

    /** One after another. Goes on when the album is closed. */
    fun downloadAll(album: AlbumState, items: List<MediaItem>) {
        val waiting = items.filter { item -> album.saving[item.post].let { it == null || it == Saving.FAILED } }
        if (waiting.isEmpty()) return
        waiting.forEach { album.saving[it.post!!] = Saving.WAITING }
        album.message = "Saving ${waiting.size} files..."
        scope.launch {
            var failed = 0
            for (item in waiting) {
                album.saving[item.post!!] = Saving.RUNNING
                album.saving[item.post] = try {
                    download(item.image)
                    Saving.DONE
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (_: Exception) {
                    failed++
                    Saving.FAILED
                }
            }
            album.message = "Saved ${waiting.size - failed} files to ${downloadFolder.path}" +
                if (failed > 0) ". $failed failed; download them again to retry." else ""
        }
    }

    var downloadFolder = File(System.getProperty("user.home"), "Downloads/KurobaEx")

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
