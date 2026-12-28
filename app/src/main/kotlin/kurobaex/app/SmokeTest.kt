package kurobaex.app

import kotlinx.coroutines.flow.first
import com.sun.net.httpserver.HttpServer
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import kurobaex.core.Duplicates
import kurobaex.core.GroupMatcher
import kurobaex.core.MatcherPart
import kurobaex.sites.Archive
import kurobaex.sites.Board
import kurobaex.sites.Sites
import kurobaex.sites.CatalogOrder
import kurobaex.sites.Chan4
import kurobaex.sites.Chan4Posting
import kurobaex.sites.FilterAction
import kurobaex.sites.FilterPart
import kurobaex.sites.PictureSource
import kurobaex.sites.PostFilter
import kurobaex.sites.replyChain
import kurobaex.sites.PostHide
import kurobaex.sites.PostImage
import kurobaex.sites.Poster
import kurobaex.sites.PostLink
import okhttp3.Request
import java.awt.Point
import java.awt.Rectangle
import java.awt.Robot
import java.awt.Toolkit
import java.awt.Window
import java.awt.event.InputEvent
import java.awt.event.KeyEvent
import java.awt.image.BufferedImage
import java.io.ByteArrayOutputStream
import java.io.File
import java.net.InetAddress
import java.net.InetSocketAddress
import java.nio.file.Files
import java.util.Base64
import java.util.concurrent.ConcurrentHashMap
import javax.imageio.ImageIO

/** What was sent to the small server with POST, and what it answers next. */
private val received = java.util.concurrent.CopyOnWriteArrayList<Pair<String, String>>()
private val answers = ConcurrentHashMap<String, java.util.concurrent.ConcurrentLinkedQueue<String>>()
private fun answer(path: String, vararg texts: String) = answers.put(path, java.util.concurrent.ConcurrentLinkedQueue(texts.toList()))

/**
 * Run by the build service with --smoke-test. It uses a small web server on the same machine, so it
 * checks the app's own parts (database, downloads, images, video, browser window) and uses only made-up posts.
 */
suspend fun runSmokeTest(
    dao: SettingDao,
    browser: Browser,
    samples: File,
    showView: (CatalogView) -> Unit,
    showDrawer: (Boolean) -> Unit,
    showSection: (Section) -> Unit,
    window: Window,
    screenshots: Boolean,
) {
    dao.put(SettingEntity("smoke-test", "ok"))
    check(dao.get("smoke-test") == "ok") { "Database round trip failed" }
    println("Smoke: database ok")

    var threadVersion = 1
    var unchangedAnswers = 0
    val pages = ConcurrentHashMap<String, String>()
    val server = HttpServer.create(InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0)
    server.createContext("/") { exchange ->
        val path = exchange.requestURI.path
        if (exchange.requestMethod == "POST") {
            received.add(path to exchange.requestBody.readBytes().toString(Charsets.ISO_8859_1))
            val answer = (answers[path]?.poll() ?: "").toByteArray()
            exchange.sendResponseHeaders(200, answer.size.toLong().let { if (it == 0L) -1 else it })
            exchange.responseBody.use { it.write(answer) }
            return@createContext
        }
        if (path == "/captcha.js") exchange.responseHeaders.add("Set-Cookie", "captchaid=0123456789abcdef01234567extra; path=/")
        val body = pages[path]?.toByteArray() ?: when (path) {
            "/check" -> "<h1>Test page</h1><script>setTimeout(()=>document.cookie='passed=yes;path=/',1500)</script>".toByteArray()
            "/cookies" -> (exchange.requestHeaders.getFirst("Cookie").orEmpty() + "|" +
                exchange.requestHeaders.getFirst("User-Agent").orEmpty()).toByteArray()
            "/api/test/thread/900.json" -> when (threadVersion) {
                1 -> """{"posts":[{"no":900,"sub":"Growing thread"},{"no":901,"com":"first"},{"no":902,"com":"second"}]}"""
                2 -> """{"posts":[{"no":900,"sub":"Growing thread"},{"no":902,"com":"second"},{"no":903,"com":"new"}]}"""
                else -> ""
            }.toByteArray()
            else -> File(samples, if (path.startsWith("/files/") || path == "/captcha.js") "sample.png" else path.substringAfterLast('/')).let { if (it.exists()) it.readBytes() else ByteArray(0) }
        }
        if (path == "/check") exchange.responseHeaders.add("Content-Type", "text/html")
        if (path == "/api/test/thread/900.json") {
            exchange.responseHeaders.add("Last-Modified", "version $threadVersion")
            if (exchange.requestHeaders.getFirst("If-Modified-Since") == "version $threadVersion") {
                unchangedAnswers++
                exchange.sendResponseHeaders(304, -1)
                exchange.close()
                return@createContext
            }
        }
        exchange.sendResponseHeaders(if (body.isEmpty()) 404 else 200, body.size.toLong())
        exchange.responseBody.use { it.write(body) }
    }
    server.executor = java.util.concurrent.Executors.newCachedThreadPool { Thread(it).apply { isDaemon = true } }
    server.start()
    val root = "http://127.0.0.1:${server.address.port}"

    try {
        val board = Board("test", "Build check", workSafe = true, customSpoilers = -1)
        val posts = File(samples, "thread.json").reader().use { Chan4.readThread(it, board) }.map { post ->
            post.copy(poster = post.poster.copy(icons = post.poster.icons.map { it.copy(url = "$root/sample.png") }), image = post.image?.copy(thumbnailUrl = "$root/sample.png", imageUrl = "$root/sample.png"))
        }.let { few -> few + (0L..30L).map { few[1].copy(number = 200 + it, poster = Poster(), commentHtml = "Post to fill the thread") } }
        browser.showSamples(listOf(board, Board("other", "Second board", true, -1)), (0L..6L).map { posts[0].copy(number = 100 + it, subject = "Sample thread ${it + 1}") }, posts)
        for (view in CatalogView.entries) {
            showView(view)
            delay(1_500)
            if (screenshots) screenshot("catalog${view.name.lowercase()}")
        }
        val tab = browser.activeTab!!
        check(tab.replies[100L] == listOf(101L, 102L)) { "Wrong replies: ${tab.replies}" }
        check(browser.history.entries.size == 9) { "History has ${browser.history.entries.size} entries" }
        val split = browser.options.split.value
        val bounds = window.bounds
        fun part(x: Double, y: Double) = Point((bounds.x + bounds.width * x).toInt(), (bounds.y + bounds.height * y).toInt())
        val divider = 8 + (bounds.width - 16) * split / 1000 + 5
        dragMouse(Point(bounds.x + divider, part(0.0, 0.5).y), part(0.5, 0.5))
        until("the divider to move") { browser.options.split.value > split + 80 }
        if (screenshots) screenshot("split")
        browser.options.split.value = split
        // The top bar moves the window, as a title bar does.
        dragMouse(part(0.6, 0.03), part(0.55, 0.08))
        until("the window to move") { window.x != bounds.x }
        println("Smoke: divider and title bar ok, window moved by ${window.x - bounds.x}, ${window.y - bounds.y}")
        window.location = bounds.location
        delay(500)
        browser.history.togglePin(listOf(browser.history.find("test", 0)!!))
        check(browser.history.entries.first().thread == 0L) { "The pinned entry is not first" }
        showDrawer(true)
        delay(1_500)
        if (screenshots) screenshot("drawer")
        press(KeyEvent.VK_ESCAPE)
        delay(500)
        browser.sortBy(CatalogOrder.NEWEST)
        check(browser.openIdentifier("/other/")) { "Could not open a board by name" }
        check(browser.boardTabs.size == 2 && browser.activeBoard?.board?.code == "other") { "Board tabs went wrong" }

        browser.follow(tab, PostLink(101))
        delay(1_000)
        if (screenshots) screenshot("popup")
        tab.popups.clear()
        browser.switchTab(-1)
        check(browser.activeTab == browser.tabs.last()) { "Switching tabs did not wrap around" }
        browser.closeTab(browser.activeTab!!)
        check(browser.tabs.size == 6 && browser.activeTab == browser.tabs.last()) { "Closing a tab went wrong" }
        withTimeout(5_000) { while (dao.get("tabs")?.contains("Sample thread 6") != true) delay(50) }
        println("Smoke: catalog, tabs and popup ok")

        checkListsAndAlbums(browser, tab, board, root, pages, window, screenshots, showView, showSection)

        checkOtherSites(browser, tab, root, pages, screenshots)
        checkArchives(browser, tab, root, pages, screenshots)
        checkDownloads(browser, tab, board, root, pages, screenshots, showSection)
        checkSavedThreads(browser, tab, board, root, pages, screenshots, showSection)
        checkFilters(browser, tab, root, pages, screenshots)
        checkExtras(browser, tab, board, root, pages, screenshots)
        checkPosting(browser, tab, board, root, pages, samples, screenshots)
        checkBackupAndNetwork(browser, root, screenshots)
        if (screenshots) {
            showSection(Section.SETTINGS)
            for (group in settingsGroups) {
                browser.settingsGroup = group
                delay(600)
                screenshot("set${group.lowercase()}")
            }
            browser.settingsGroup = settingsGroups[1]
            showSection(Section.BROWSE)
        }
        checkLastOptions(browser, tab, board, root, pages, window, screenshots)

        // A thread on the small server that changes between refreshes.
        browser.activate(tab)
        val realApi = Chan4.api
        Chan4.api = "$root/api"
        browser.openThread(board, 900)
        val growing = browser.activeTab!!
        fun numbers() = growing.posts.items.map { it.number }
        until("the thread to load") { numbers() == listOf(900L, 901L, 902L) }
        until("its posts to count as seen") { growing.lastSeen == 902L }
        growing.nextRefresh = 0
        until("an unchanged answer") { unchangedAnswers == 1 && !growing.posts.loading }
        check(growing.quietChecks == 1 && growing.nextRefresh > System.currentTimeMillis() + 25_000) { "Wrong waiting time" }
        threadVersion = 2
        growing.nextRefresh = 0
        until("the new post to come by itself") { numbers() == listOf(900L, 901L, 902L, 903L) }
        check(growing.posts.items[1].deleted && growing.quietChecks == 0) { "The removed post was not kept as deleted" }
        until("the place to be saved") { browser.places.find("test", 900)?.lastSeen == 903L }
        delay(300)
        if (screenshots) screenshot("refresh")
        threadVersion = 3
        growing.nextRefresh = 0
        until("the thread to be reported as deleted") { growing.gone }
        check(numbers().size == 4 && !growing.canRefresh) { "The posts of a deleted thread must stay" }
        browser.closeTab(growing)

        // Bookmarks, on the same small server.
        val bookmarks = browser.bookmarks
        val told = mutableListOf<String>()
        val realNotify = browser.notify
        browser.notify = { title, text, _ -> told.add("$title: $text") }
        val opening = """{"posts":[{"no":920,"sub":"Linux thread","tim":1,"ext":".png"},{"no":921,"com":"mine"}"""
        pages["/api/test/thread/920.json"] = "$opening]}"
        pages["/api/test/threads.json"] = """[{"page":1,"threads":[{"no":1}]},{"page":2,"threads":[{"no":920}]}]"""
        val group = bookmarks.createGroup("Penguins")!!
        check(bookmarks.createGroup("penguins") == null) { "Two groups with one name" }
        bookmarks.setRules(group, listOf(GroupMatcher(MatcherPart.BOARD, "test"), GroupMatcher(MatcherPart.SUBJECT, "/linux/i")))
        browser.openThread(board, 920)
        val linux = browser.activeTab!!
        until("the bookmarked thread to be read") { linux.lastSeen == 921L }
        browser.toggleBookmark(linux)
        bookmarks.toggleMine("test", 920, 921)
        fun entry() = bookmarks.find("test", 920)!!
        check(entry().groupId == group.id) { "The matcher did not choose the group" }
        until("the bookmark to know its thread") { entry().fetched && entry().unread == 0 }
        browser.toggleBookmark("test", 100, "Sample thread 1", "$root/sample.png", posts[0])
        pages["/api/test/thread/100.json"] = """{"posts":[{"no":100,"sub":"Sample thread 1"},{"no":101,"com":"a"},{"no":102,"com":"b"}]}"""
        browser.activate(tab)
        browser.checkBookmarksNow()
        until("the pages to be known") { entry().page == 2 && entry().pages == 2 }
        val quote = """<a href=\"#p921\" class=\"quotelink\">&gt;&gt;921</a>"""
        pages["/api/test/thread/920.json"] = """$opening,{"no":922,"com":"$quote hello"},{"no":923,"com":"other"}]}"""
        browser.checkBookmarksNow()
        until("the new posts to be counted") { entry().unread == 2 && entry().unreadReplies == 1 }
        until("the reply to be told") { told == listOf("Linux thread: You have 1 reply in 1 thread") }
        showSection(Section.BOOKMARKS)
        delay(1_500)
        if (screenshots) screenshot("bookmarks")
        browser.options.bookmarksGrid.on = true
        delay(1_000)
        if (screenshots) screenshot("bookmarksgrid")
        browser.openBookmark(entry())
        until("the open tab to fetch what its bookmark knew") { linux.posts.items.lastOrNull()?.number == 923L }
        until("reading to clear the counts") { entry().total == 3 && entry().unread == 0 && entry().unreadReplies == 0 }
        delay(500)
        if (screenshots) screenshot("mine")
        showSection(Section.SETTINGS)
        delay(1_000)
        if (screenshots) screenshot("settings")
        showSection(Section.BOOKMARKS)

        // While minimized the open thread is watched too.
        val frame = window as java.awt.Frame
        frame.extendedState = java.awt.Frame.ICONIFIED
        delay(2_000)
        pages["/api/test/thread/920.json"] = """$opening,{"no":922,"com":"hello"},{"no":923,"com":"other"},{"no":924,"com":"$quote again"}]}"""
        browser.checkBookmarksNow()
        until("a reply to be told while minimized") { told.size == 2 && entry().unreadReplies == 1 }
        check(linux.lastSeen == 923L) { "A post was marked as read while minimized" }
        frame.extendedState = java.awt.Frame.NORMAL
        until("the restored window to catch up") { linux.posts.items.last().number == 924L && entry().unread == 0 }

        pages.remove("/api/test/thread/920.json")
        browser.closeTab(linux)
        browser.activate(tab)
        browser.checkBookmarksNow()
        until("the deleted thread to be noticed") { entry().deleted && !entry().watching }
        bookmarks.deleteGroup(group)
        check(entry().groupId == DEFAULT_GROUP) { "Deleting a group lost its bookmark" }
        browser.deleteBookmarks(bookmarks.all)
        until("the bookmarks to be gone") { bookmarks.all.isEmpty() }
        browser.notify = realNotify
        browser.notify("Build check", "A message from the tray", null)
        showSection(Section.BROWSE)
        Chan4.api = realApi
        println("Smoke: bookmarks, groups, own posts and notifications ok")

        browser.activate(tab)
        tab.search = "thread too"
        until("the search to find a post") { tab.found == listOf(2) }
        delay(700)
        if (screenshots) screenshot("search")
        press(KeyEvent.VK_ESCAPE)
        until("Esc to close the search") { tab.search == null }
        println("Smoke: refresh, deleted posts and thread search ok")

        val items = listOf("png" to 0, "webm" to 15).map { (type, place) ->
            MediaItem(PostImage("sample", type, "", "$root/sample.$type", false, 39_000, 640, 480), board, 100L, place)
        }
        browser.showMedia(items, 0, browser.activeTab)
        val viewer = browser.viewer!!
        withTimeout(20_000) { while (viewer.shownImage == null) delay(100) }
        check(viewer.shownImage!!.width == 640) { "Wrong image size" }
        delay(1_000)
        println("Smoke: image ok")
        if (screenshots) screenshot("image")

        // Everything below goes through Windows as real key presses and mouse moves, as a person would do it.
        val area = window.bounds
        fun at(x: Double, y: Double) = Point((area.x + area.width * x).toInt(), (area.y + area.height * y).toInt())
        until("the next file to be ready beside this one") { viewer.ready[1] == true }
        check(viewer.index == 0 && viewer.player == null) { "The next video started too early" }
        dragMouse(at(0.6, 0.45), at(0.5, 0.45))
        until("a short drag to go to the next file") { viewer.index == 1 }
        val switched = System.nanoTime()
        check(viewer.ready[1] == true) { "The next file was loaded again" }
        val shownBefore = viewer.framesShown
        until("the video to start") { viewer.framesShown >= shownBefore + 2 }
        println("Smoke: next video running ${(System.nanoTime() - switched) / 1_000_000} ms after the swipe")
        until("the thread to follow the viewer") { browser.activeTab!!.listState.firstVisibleItemIndex == 15 }
        until("the video to play") { (viewer.player?.property("time-pos")?.toDoubleOrNull() ?: 0.0) > 0.5 }
        val player = viewer.player!!
        val before = viewer.framesShown
        delay(2_000)
        val shown = viewer.framesShown - before
        println("Smoke: $shown pictures shown in 2 seconds of a 15 per second video")
        check(shown >= 20) { "The video is not smooth: $shown pictures" }
        suspend fun expect(name: String, value: String) = until("$name to be $value") { player.property(name) == value }

        check(player.property("aid") == "1") { "The sound track was not found" }
        expect("mute", "yes")
        press(KeyEvent.VK_M)
        expect("mute", "no")
        press(KeyEvent.VK_SPACE)
        expect("pause", "yes")
        if (screenshots) screenshot("video")
        press(KeyEvent.VK_SPACE)
        expect("pause", "no")
        dragMouse(at(0.5, 0.45), at(0.5, 0.45))
        until("a click to hide the controls") { !viewer.controlsVisible }
        delay(500)
        if (screenshots) screenshot("videoonly")
        dragMouse(at(0.5, 0.45), at(0.5, 0.45))
        until("a click to show the controls") { viewer.controlsVisible }
        press(KeyEvent.VK_LEFT)
        until("the left arrow to go back") { viewer.index == 0 }

        press(KeyEvent.VK_ESCAPE)
        until("Esc to close the viewer") { browser.viewer == null }
        println("Smoke: viewer keys and mouse ok")
        delay(500)

        checkSoundPosts(browser, board, root, pages, screenshots)

        val profile = Files.createTempDirectory("kurobaex-check").toFile()
        val count = withTimeout(60_000) {
            runBrowserCheck("$root/check", "passed", null, profile, browser.session)
        }
        check(count == 1) { "Expected one cookie, got $count" }
        val seen = withContext(Dispatchers.IO) {
            browser.client().newCall(Request.Builder().url("$root/cookies").build()).execute().use { it.body.string() }
        }
        check("passed=yes" in seen && "|Mozilla/" in seen) { "The app did not send the cookie back: $seen" }
        println("Smoke: browser window ok")
    } finally {
        server.stop(0)
    }
}

private suspend fun until(what: String, done: () -> Boolean) = try {
    withTimeout(20_000) { while (!done()) delay(50) }
} catch (late: TimeoutCancellationException) {
    error("Waited too long for $what")
}

/** Presses, moves and releases the left button. With the same start and end it is a click. */
private suspend fun dragMouse(from: Point, to: Point, hold: Int = 0) = withContext(Dispatchers.IO) {
    Robot().apply {
        autoDelay = 20
        mouseMove(from.x, from.y)
        mousePress(InputEvent.BUTTON1_DOWN_MASK)
        if (hold > 0) delay(hold)
        if (from != to) for (step in 1..10) {
            mouseMove(from.x + (to.x - from.x) * step / 10, from.y + (to.y - from.y) * step / 10)
        }
        mouseRelease(InputEvent.BUTTON1_DOWN_MASK)
    }
}

private suspend fun pressWith(modifier: Int, key: Int) = withContext(Dispatchers.IO) {
    Robot().apply {
        keyPress(modifier)
        keyPress(key)
        keyRelease(key)
        keyRelease(modifier)
    }
}

private suspend fun press(key: Int) = withContext(Dispatchers.IO) {
    Robot().apply {
        keyPress(key)
        keyRelease(key)
    }
}

/** Writes a small screenshot into the build log as text. Only test pictures are ever on screen here. */
private suspend fun screenshot(name: String) = withContext(Dispatchers.IO) {
    runCatching {
        val full = Robot().createScreenCapture(Rectangle(Toolkit.getDefaultToolkit().screenSize))
        val small = BufferedImage(full.width * 3 / 4, full.height * 3 / 4, BufferedImage.TYPE_INT_RGB)
        small.createGraphics().apply {
            setRenderingHint(java.awt.RenderingHints.KEY_INTERPOLATION, java.awt.RenderingHints.VALUE_INTERPOLATION_BILINEAR)
            drawImage(full, 0, 0, small.width, small.height, null)
            dispose()
        }
        val bytes = ByteArrayOutputStream().also { ImageIO.write(small, "jpg", it) }.toByteArray()
        Base64.getEncoder().encodeToString(bytes).chunked(4_000).forEach { println("SHOT $name $it") }
    }.onFailure { println("Screenshot failed: $it") }
}

private suspend fun checkListsAndAlbums(
    browser: Browser,
    tab: ThreadTab,
    board: Board,
    root: String,
    pages: MutableMap<String, String>,
    window: Window,
    screenshots: Boolean,
    showView: (CatalogView) -> Unit,
    showSection: (Section) -> Unit,
) {
    val bounds = window.bounds
    fun part(x: Double, y: Double) = Point((bounds.x + bounds.width * x).toInt(), (bounds.y + bounds.height * y).toInt())
    // Dragging lists with the mouse, as real mouse moves.
    browser.activate(browser.boardTabs.first())
    browser.activate(tab)
    showView(CatalogView.LIST)
    delay(1_000)
    fun offset() = tab.listState.firstVisibleItemIndex to tab.listState.firstVisibleItemScrollOffset
    fun catalogOffset() = browser.activeBoard!!.listState.let { it.firstVisibleItemIndex to it.firstVisibleItemScrollOffset }
    check(offset() == (0 to 0)) { "The thread does not start at the top: ${offset()}" }
    dragMouse(part(0.75, 0.8), part(0.75, 0.4))
    delay(60)
    val released = offset()
    delay(1_500)
    println("Smoke: the thread was dragged to $released and came to rest at ${offset()}")
    if (screenshots) screenshot("dragged")
    check(released != (0 to 0)) { "The thread was not dragged" }
    // Posts are of very different heights, so the glide is measured in posts.
    check(offset().first > released.first) { "The thread did not glide on" }
    val rested = offset()
    dragMouse(part(0.75, 0.3), part(0.75, 0.9))
    until("the thread to be dragged back") { offset().first < rested.first }
    dragMouse(part(0.75, 0.3), part(0.75, 0.9))
    until("the top to be reached") { offset() == (0 to 0) }
    dragMouse(part(0.15, 0.8), part(0.15, 0.4))
    until("the catalog to be dragged") { catalogOffset() != (0 to 0) }
    delay(1_500)
    check(browser.activeTab == tab && browser.viewer == null) { "A drag was taken for a click" }
    val clipboard = Toolkit.getDefaultToolkit().systemClipboard
    clipboard.setContents(java.awt.datatransfer.StringSelection("nothing"), null)
    // Over text, holding first selects instead.
    val words = part(0.71, 0.335)
    dragMouse(words, Point(words.x + 150, words.y + 60), hold = 600)
    delay(300)
    if (screenshots) screenshot("selection")
    pressWith(KeyEvent.VK_CONTROL, KeyEvent.VK_C)
    delay(500)
    val copied = runCatching { clipboard.getData(java.awt.datatransfer.DataFlavor.stringFlavor) as String }.getOrNull()
    check(offset() == (0 to 0) && copied != "nothing" && !copied.isNullOrBlank()) { "Text was not selected: ${offset()}, $copied" }
    println("Smoke: dragging and selecting text ok, copied ${copied.length} letters")
    showSection(Section.SETTINGS)
    delay(700)
    dragMouse(part(0.7, 0.8), part(0.7, 0.3))
    delay(1_500)
    if (screenshots) screenshot("settingsdragged")
    showSection(Section.BROWSE)
    delay(500)
    checkHidingAndAlbums(browser, tab, board, root, pages, screenshots)
}

private suspend fun checkHidingAndAlbums(
    browser: Browser,
    tab: ThreadTab,
    board: Board,
    root: String,
    pages: MutableMap<String, String>,
    screenshots: Boolean,
) {
    // Hiding.
    val hides = browser.hides
    hides.put("test", 100, 101, PostHide(onlyHide = true, withReplies = false))
    hides.put("test", 100, 102, PostHide(onlyHide = false, withReplies = false))
    hides.put("test", 101, 101, PostHide(onlyHide = true, withReplies = false))
    hides.put("test", 102, 102, PostHide(onlyHide = false, withReplies = false))
    check(tab.hidden == mapOf(101L to true, 102L to false)) { "Wrong posts are hidden: ${tab.hidden}" }
    browser.activeBoard!!.scrollTo(CatalogView.LIST, 0)
    delay(700)
    if (screenshots) screenshot("hidden")
    tab.hideQuestion = 103L to true
    delay(700)
    if (screenshots) screenshot("hidequestion")
    tab.hideQuestion = null
    browser.restore(tab, 101)
    check(101L !in tab.hidden) { "A post did not come back" }
    hides.clear()
    check(tab.hidden.isEmpty()) { "Hidden posts are left" }

    // Albums.
    browser.openAlbum(null)
    browser.openAlbum(tab)
    delay(1_500)
    if (screenshots) screenshot("album")
    val album = tab.album!!
    val folder = Files.createTempDirectory("kurobaex-album").toFile()
    browser.saveOptions = browser.saveOptions.copy(root = folder.path)
    val pictures = mediaItems(browser, board, tab, tab.posts.items)
    album.selected = pictures.map { it.image.imageUrl }.toSet()
    delay(500)
    if (screenshots) screenshot("albumselect")
    browser.save(pictures)
    until("the album to be saved") { !browser.downloads.busy }
    check(pictures.all { browser.downloads.byUrl[it.image.imageUrl]?.state == Saving.DONE }) { "Not saved: ${browser.downloads.summary}" }
    check(folder.list()!!.isNotEmpty()) { "Files are missing" }
    browser.downloads.clearFinished()
    press(KeyEvent.VK_ESCAPE)
    until("Esc to end the selection") { album.selected == null }
    press(KeyEvent.VK_ESCAPE)
    until("Esc to close the album") { tab.album == null }
    browser.activeBoard!!.album = null

    // The archive page of a board.
    val realSite = Chan4.address
    Chan4.address = root
    pages["/test/archive"] = "<table id='arc-list'><tbody>" +
        (1..60).joinToString("") { "<tr><td>${5000 - it}</td><td><b>Old thread $it</b>: made-up text</td><td></td></tr>" } + "</tbody></table>"
    browser.openArchive(browser.activeBoard!!)
    until("the archive to load") { browser.activeBoard!!.archive!!.threads.items.size == 60 }
    delay(500)
    if (screenshots) screenshot("archive")
    pages.remove("/test/archive")
    browser.loadArchive(browser.activeBoard!!)
    until("a missing archive to be told") { browser.activeBoard!!.archive!!.threads.error?.contains("no archive") == true }
    press(KeyEvent.VK_ESCAPE)
    until("Esc to close the archive") { browser.activeBoard!!.archive == null }
    Chan4.address = realSite
    println("Smoke: hiding, albums and archive ok")
}

/** Adds two made-up sites of different kinds by their address, both on the small local server. */
private suspend fun checkOtherSites(browser: Browser, before: ThreadTab, root: String, pages: MutableMap<String, String>, screenshots: Boolean) {
    val homeBoard = browser.activeBoard!!
    val file = """{"originalName":"a cat.png","path":"/sample.png","thumb":"/sample.png","mime":"image/png","size":39000,"width":640,"height":480}"""
    fun op(number: Int) = """"threadId":$number,"subject":"Thread $number elsewhere","markdown":"Made-up text<br><strong>bold</strong>",""" +
        """"creation":"2026-12-06T16:52:00.000Z","files":[$file,$file,$file]"""
    pages["/boards.js"] = """{"status":"ok","data":{"pageCount":1,"boards":[{"boardUri":"lynx","boardName":"Made-up board","tags":["nsfw"]}]}}"""
    pages["/lynx/1.json"] = """{"pageCount":2,"threads":[{${op(100)}},{${op(20)}}]}"""
    pages["/lynx/2.json"] = """{"pageCount":2,"threads":[{${op(30)}}]}"""
    pages["/lynx/res/100.json"] = """{${op(100)},"posts":[{"postId":101,"creation":"2026-12-06T16:53:00.000Z",""" +
        """"markdown":"<a class=\"quoteLink\" href=\"/lynx/res/100.html#100\">&gt&gt100</a><br><span class=\"greenText\">&gt;green</span>"}]}"""

    check(browser.addSite("no such site") != null) { "Nonsense was taken for a site" }
    browser.addSite(root)?.let { error("The first site was not added: $it") }
    val name = root.substringAfter("://")
    check(browser.sites.current.name == name) { "The new site was not chosen" }
    until("the boards of the new site") { browser.boards.items.map { it.code } == listOf("lynx") }
    delay(500)
    if (screenshots) screenshot("boardlist")
    browser.openBoard(browser.boards.items[0])
    val catalog = browser.activeBoard!!
    until("both pages of the catalog") { catalog.catalog.items.map { it.number } == listOf(100L, 20L, 30L) }
    browser.openThread(catalog.board, 100)
    val thread = browser.activeTab!!
    check(thread != before) { "Two sites share a thread with the same number" }
    until("the thread of the new site") { thread.posts.items.size == 2 }
    check(thread.replies == mapOf(100L to listOf(101L))) { "The quote was not understood" }
    check(mediaItems(browser, thread.board, thread, thread.posts.items).size == 3) { "Files of the post are missing" }
    browser.toggleBookmark(thread)
    until("the bookmark elsewhere") { browser.bookmarks.find("$name/lynx", 100)?.fetched == true }
    check(browser.bookmarks.find("lynx", 100) == null) { "The bookmark has no site" }
    delay(1_000)
    if (screenshots) screenshot("othersite")

    // A site's own check page has to be told apart from data and from a missing page.
    pages["/lynx/res/100.json"] = "<html><title>Checking your browser</title></html>"
    browser.reloadThread(thread)
    until("the check page to be noticed") { thread.posts.checkUrl != null }
    check(thread.posts.items.size == 2) { "The check page wiped the thread" }

    pages.remove("/boards.js")
    pages["/"] = """<div class="boardlist"><a href="/vi/index.html" title="Another made-up board">vi</a></div>"""
    pages["/vi/catalog.json"] = """[{"page":1,"threads":[{"no":7,"sub":"Seven","com":"text","time":1700000000}]}]"""
    browser.addSite(root.replace("127.0.0.1", "localhost"))?.let { error("The second site was not added: $it") }
    until("the boards from its front page") { browser.boards.items.map { it.title } == listOf("Another made-up board") }
    browser.openBoard(browser.boards.items[0])
    until("the second catalog") { browser.activeBoard!!.catalog.items.map { it.subject } == listOf("Seven") }
    browser.showSites = true
    delay(1_000)
    if (screenshots) screenshot("sites")
    browser.showSites = false

    browser.deleteBookmarks(browser.bookmarks.all)
    browser.closeTab(thread)
    browser.boardTabs.filter { it.board.site != "4chan" }.forEach(browser::closeBoard)
    browser.sites.choose(browser.sites.all.first())
    browser.sites.all.filter(browser.sites::isCustom).forEach(browser.sites::remove)
    listOf("/", "/vi/catalog.json", "/lynx/1.json", "/lynx/2.json", "/lynx/res/100.json").forEach(pages::remove)
    browser.activate(homeBoard)
    browser.activate(before)
    println("Smoke: other sites ok")
}

/** A deleted thread and a deleted post are opened from a made-up archive, which is also browsed and searched. */
private suspend fun checkArchives(browser: Browser, before: ThreadTab, root: String, pages: MutableMap<String, String>, screenshots: Boolean) {
    val homeBoard = browser.activeBoard!!
    val archive = Sites.byName("desuarchive.org") as Archive
    val realAddress = archive.address
    val realApi = Chan4.api
    archive.address = root
    Chan4.api = "$root/api"
    val media = """{"spoiler":"0","media_orig":"1.png","media_filename_processed":"a cat.png","media_w":"640","media_h":"480",""" +
        """"media_size":"39000","banned":"0","media_link":"/sample.png","thumb_link":"/sample.png"}"""
    pages["/_/api/chan/thread/"] = """{"700":{"op":{"num":"700","op":"1","timestamp":1700000000,"title_processed":"A deleted thread",
        "comment_processed":"Made-up text from the archive","media":$media},"posts":{"701":{"num":"701","op":"0","timestamp":1700000100,"deleted":"1",
        "comment_processed":"<span class=\"greentext\"><a href=\"$root/g/thread/700/#700\">&gt;&gt;700</a></span><br />\nThis post was deleted","media":null}}}}"""
    pages["/_/api/chan/post/"] = """{"num":"701","thread_num":"700"}"""
    val board = Board("g", "Technology", true, -1)

    browser.openThread(board, 700)
    val gone = browser.activeTab!!
    until("the thread to be gone") { gone.gone && !gone.posts.loading }
    browser.askArchive(ArchiveWish(board, 700))
    delay(1_000)
    if (screenshots) screenshot("archivechoice")
    val wish = browser.archiveWish ?: error("No archive was offered")
    browser.openInArchive(archive, wish)
    val copy = browser.activeTab!!
    check(copy != gone && copy.board.key == "desuarchive.org/g") { "The archive was not opened" }
    until("the thread from the archive") { copy.posts.items.size == 2 }
    check(copy.replies == mapOf(700L to listOf(701L)) && !copy.canRefresh) { "The archived thread was not understood" }
    delay(1_000)
    if (screenshots) screenshot("archivethread")

    // A deleted post that is quoted somewhere: only its number is known.
    browser.activate(before)
    browser.openInArchive(archive, ArchiveWish(board, null, 701))
    until("the thread of the deleted post") { browser.activeTab == copy && copy.highlighted == 701L }
    pages["/_/api/chan/post/"] = """{"error":"Post not found."}"""
    browser.openInArchive(archive, ArchiveWish(board, null, 5))
    until("a missing post to be told") { browser.notice != null }
    browser.notice = null

    val box = """<div class="thread_image_box"><a href="/sample.png" class="thread_image_link"><img src="/sample.png"></a><div class="post_file">38KiB, 640x480</div></div>"""
    fun article(kind: String, number: Int) = """<article class="$kind doc_id_1" id="$number">$box<header><h2 class="post_title">Found $number</h2>
        <a data-function="quote" href="$root/g/thread/700/#q$number">No</a><time datetime="2026-01-01T00:00:10+00:00"></time></header><div class="text">Made-up text</div></article>"""
    pages["/g/"] = article("clearfix thread", 700) + article("clearfix thread", 650)
    pages["/g/page/2/"] = article("clearfix thread", 600)
    pages["/g/page/3/"] = "<p>No threads</p>"
    browser.openBoard(copy.board)
    val catalog = browser.activeBoard!!
    until("all pages of the archive") { catalog.catalog.items.map { it.number } == listOf(700L, 650L, 600L) && catalog.pages == 0 }
    pages["/g/search/text/a cat/page/1/"] = article("post", 701) + """<div class="paginate"><a href="/g/search/text/a%20cat/page/2/">2</a></div>"""
    pages["/g/search/text/a cat/page/2/"] = article("post", 702)
    browser.openArchiveSearch(catalog)
    val search = catalog.archiveSearch!!
    check(search.archive == archive) { "The search starts in another archive" }
    search.text = "a cat"
    browser.searchArchive(catalog, more = false)
    until("the search") { search.results.items.size == 1 && search.hasMore }
    browser.searchArchive(catalog, more = true)
    until("more results") { search.results.items.map { it.number to it.thread } == listOf(701L to 700L, 702L to 700L) }
    delay(1_000)
    if (screenshots) screenshot("archivesearch")

    pages.keys.filter { it.startsWith("/_/") || it.startsWith("/g/") }.forEach(pages::remove)
    browser.closeTab(copy)
    browser.closeTab(gone)
    browser.closeBoard(catalog)
    browser.sites.toggle(archive)
    archive.address = realAddress
    Chan4.api = realApi
    browser.activate(homeBoard)
    browser.activate(before)
    println("Smoke: archives ok")
}

/** The download queue: names, files that are already there, a failure and another try. */
private suspend fun checkDownloads(
    browser: Browser, before: ThreadTab, board: Board, root: String, pages: MutableMap<String, String>, screenshots: Boolean,
    showSection: (Section) -> Unit,
) {
    val downloads = browser.downloads
    val folder = Files.createTempDirectory("kurobaex-downloads").toFile()
    browser.saveOptions = browser.saveOptions.copy(root = folder.path, board = true)
    val place = File(folder, "test")
    fun item(name: String, address: String) =
        MediaItem(PostImage(name, "png", "$root/sample.png", "$root/files/$address", false, 1_000, 640, 480), board, 100, 0, 100)
    fun files() = place.list().orEmpty().sorted()

    browser.save(listOf(item("a cat", "1.png")))
    until("the first download") { !downloads.busy && files() == listOf("a cat.png") }
    // Another picture that only has the same name is numbered without a question.
    browser.save(listOf(item("a cat", "2.png")))
    until("the second download") { !downloads.busy && files() == listOf("a cat.png", "a cat_(1).png") }
    // The same picture once more is a question.
    val again = browser.save(listOf(item("a cat", "1.png"), item("a dog", "3.png")))
    until("the question about duplicates") { downloads.resolving }
    check(downloads.duplicates == listOf(again[0]) && again[1].state == Saving.DONE) { "Wrong duplicates" }
    delay(1_000)
    if (screenshots) screenshot("duplicates")
    press(KeyEvent.VK_ESCAPE)
    until("Esc to put the question off") { !downloads.resolving }
    downloads.resolve(mapOf(again[0] to Duplicates.SKIP))
    until("the local file to be kept") { again[0].state == Saving.SKIPPED && files().size == 3 }

    pages["/files/4.png"] = "" // Answered with "not found".
    val lost = browser.save(listOf(item("a bird", "4.png"), item("a fish", "5.png")))
    until("the failure to be told") { !downloads.busy && lost[0].state == Saving.FAILED && lost[1].state == Saving.DONE }
    check("a bird.png" !in files() && files().none { it.endsWith(".part") }) { "Half a file was left behind: ${files()}" }
    showSection(Section.DOWNLOADS)
    delay(1_000)
    if (screenshots) screenshot("downloads")
    pages.remove("/files/4.png")
    downloads.retry()
    until("the second try") { lost[0].state == Saving.DONE && "a bird.png" in files() }

    browser.saveDialog = listOf(item("a cat", "1.png"))
    delay(1_000)
    if (screenshots) screenshot("saveoptions")
    press(KeyEvent.VK_ESCAPE)
    until("Esc to close the options") { browser.saveDialog == null }
    downloads.clearFinished()
    check(downloads.all.isEmpty()) { "Finished downloads are left" }
    browser.saveOptions = browser.saveOptions.copy(board = false)
    showSection(Section.BROWSE)
    browser.activate(before)
    println("Smoke: downloads ok")
}

/** A thread is kept, outlives its deletion on the site, is read without the site and exported. */
private suspend fun checkSavedThreads(
    browser: Browser, before: ThreadTab, board: Board, root: String, pages: MutableMap<String, String>, screenshots: Boolean,
    showSection: (Section) -> Unit,
) {
    val realApi = Chan4.api
    val realFiles = Chan4.files
    Chan4.api = "$root/api"
    Chan4.files = "$root/files"
    val saved = browser.savedThreads
    fun entry() = saved.find("test", 950)
    val start = """{"posts":[{"no":950,"sub":"A thread to keep","com":"Made-up text","filename":"one","tim":1001,"ext":".png","w":640,"h":480,"fsize":39000},""" +
        """{"no":951,"com":"<a href=\"#p950\" class=\"quotelink\">&gt;&gt;950</a>","filename":"two","tim":1002,"ext":".png","w":640,"h":480,"fsize":39000}"""
    pages["/api/test/thread/950.json"] = "$start]}"
    browser.openThread(board, 950)
    val open = browser.activeTab!!
    until("the thread to load") { open.posts.items.size == 2 }
    browser.threadToSave = open
    delay(1_000)
    if (screenshots) screenshot("savethread")
    browser.threadToSave = null
    saved.start("test", 950, open.title, null, media = true)
    until("the thread to be kept") { entry()?.let { it.posts == 2 && it.files == 2 && it.error == null } == true && saved.progress.isEmpty() }
    check(entry()!!.state == ThreadStatus.RUNNING) { "The thread is not watched" }
    pages["/api/test/thread/950.json"] = "$start,{\"no\":952,\"com\":\"later\"}]}"
    check(saved.updateAll()) { "Nothing to update" }
    until("the new post to be kept") { entry()!!.posts == 3 && saved.progress.isEmpty() }
    browser.closeTab(open)
    pages.remove("/api/test/thread/950.json")
    pages["/files/test/1001.png"] = ""
    saved.updateAll()
    until("the end of the thread to be noticed") { entry()!!.state == ThreadStatus.COMPLETED && saved.progress.isEmpty() }

    // Neither the thread nor its picture is on the site any more.
    browser.openThread(board, 950)
    val offline = browser.activeTab!!
    until("the kept thread to open") { offline.posts.items.size == 3 && !offline.posts.loading }
    check(offline.gone && offline.posts.error == null) { "The kept thread shows ${offline.posts.error}" }
    val picture = offline.posts.items[0].image!!
    val file = browser.mediaFile(picture.imageUrl)
    check(file.startsWith(browser.savedThreadsFolder) && file.length() > 0) { "The picture came from $file" }
    showSection(Section.DOWNLOADS)
    browser.showSavedThreads = true
    delay(1_500)
    if (screenshots) screenshot("savedthreads")

    val target = Files.createTempDirectory("kurobaex-export").toFile()
    for (kind in ExportKind.entries) {
        saved.export(listOf(entry()!!), kind, target).join()
        check(saved.message == "Exported 1 / 1 to ${target.path}") { "$kind: ${saved.message}" }
    }
    fun names(zip: String) = java.util.zip.ZipFile(File(target, zip)).use { file -> file.entries().asSequence().map { it.name }.sorted().toList() }
    val media = listOf("1001.png", "1002.png", "thumbs/1001s.jpg", "thumbs/1002s.jpg")
    check(names("test_950.zip") == (media + listOf("thread.css", "thread_data.html")).sorted()) { "Wrong web page: ${names("test_950.zip")}" }
    check(names("test_950_json.zip") == (media + "thread_data.json").sorted()) { "Wrong JSON: ${names("test_950_json.zip")}" }
    check(File(target, "test_950").list()!!.sorted() == listOf("1001.png", "1002.png")) { "Wrong media" }

    browser.closeTab(offline)
    saved.delete(listOf(entry()!!))
    until("the thread to be deleted") { entry() == null && browser.savedThreadsFolder.list()!!.isEmpty() }
    browser.showSavedThreads = false
    saved.message = null
    pages.remove("/files/test/1001.png")
    Chan4.api = realApi
    Chan4.files = realFiles
    showSection(Section.BROWSE)
    browser.activate(before)
    println("Smoke: saved threads ok")
}

/** Sounds linked in file names: with a picture, with a video that is shorter than its sound, and a link that fails. */
private suspend fun checkSoundPosts(browser: Browser, board: Board, root: String, pages: MutableMap<String, String>, screenshots: Boolean) {
    fun link(sound: String) = "[sound=files.example.com%2F$sound]"
    val items = listOf(link("sound.ogg") to "png", link("long.ogg") to "webm", link("gone.ogg") to "png", link("sound.ogg") to "gif").map { (name, type) ->
        MediaItem(PostImage("a cat $name", type, "", "$root/sample.$type", false, 39_000, 640, 480), board, 100L, 0)
    }
    browser.soundAddress = { "$root/${it.substringAfterLast('/')}" }
    pages["/gone.ogg"] = ""
    browser.showMedia(items, 0, browser.activeTab)
    val viewer = browser.viewer!!
    delay(1_500)
    check(viewer.soundPlayer == null) { "Sounds are loaded although they are turned off" }
    browser.options.soundPosts.on = true
    fun time(player: MpvPlayer?) = player?.property("time-pos")?.toDoubleOrNull() ?: -1.0
    until("the picture's sound to play") { time(viewer.soundPlayer) > 0.5 && viewer.playback?.paused == false }
    delay(300)
    if (screenshots) screenshot("soundpost")
    press(KeyEvent.VK_SPACE)
    until("the sound to pause") { viewer.playback?.paused == true }

    viewer.move(1)
    until("the video's sound to play") { time(viewer.soundPlayer) > 5.0 }
    val video = viewer.player!!
    // The video lasts four seconds, so by now it runs for the second time.
    check(time(video) < 3.0) { "The video did not start over: ${time(video)}" }
    val sync = viewer.soundSync!!
    check(sync.corrections <= 2) { "Video and sound were pulled together ${sync.corrections} times" }
    press(KeyEvent.VK_SPACE)
    until("both to pause") { video.property("pause") == "yes" && viewer.soundPlayer!!.property("pause") == "yes" }
    val apart = kotlin.math.abs(time(viewer.soundPlayer) % 4.0 - time(video))
    println("Smoke: video and sound ${(apart * 1000).toInt()} ms apart, ${sync.corrections} corrections")

    viewer.move(1)
    until("the missing sound to be told") { viewer.soundNote?.first?.startsWith("Failed") == true }
    if (screenshots) screenshot("soundfailed")
    pages.remove("/gone.ogg")
    viewer.move(1)
    if (screenshots) {
        browser.gestureSettings = true
        delay(700)
        screenshot("gestures")
        browser.gestureSettings = false
        browser.buttonSettings = true
        delay(700)
        screenshot("buttons")
        browser.buttonSettings = false
        browser.imageSearch = "$root/sample.png"
        delay(700)
        screenshot("imagesearch")
        browser.imageSearch = null
    }
    until("the moving picture with sound") { time(viewer.player) >= 0 && time(viewer.soundPlayer) > 0.5 }
    browser.viewer = null
    browser.options.soundPosts.on = false
    browser.soundAddress = { it }
    println("Smoke: sound posts ok")
}

/** Filters hide, colour and remove posts; a watch filter bookmarks a thread of a catalog. */
private suspend fun checkFilters(browser: Browser, tab: ThreadTab, root: String, pages: MutableMap<String, String>, screenshots: Boolean) {
    val filters = browser.filters
    val normal = tab.hidden.size
    filters.all = listOf(
        PostFilter("\"First reply\"", action = FilterAction.HIGHLIGHT, color = 0x40A050),
        PostFilter("/^Second/m", action = FilterAction.HIDE), PostFilter("third", action = FilterAction.REMOVE),
    )
    check(tab.hidden == mapOf(102L to true) && // The third one is by a moderator, whom filters leave alone.
         tab.verdicts[101L]?.color == 0x40A050) { "Filters gave ${tab.hidden}, ${tab.verdicts}" }
    delay(700)
    if (screenshots) screenshot("filtered")
    browser.restore(tab, 102)
    check(102L !in tab.hidden) { "A filtered post did not come back" }
    browser.showFilters = true
    delay(700)
    if (screenshots) screenshot("filters")
    browser.showFilters = false
    delay(200)
    browser.filterBy(FilterPart.ID, "AbCd1234")
    delay(700)
    if (screenshots) screenshot("filteredit")
    press(KeyEvent.VK_ESCAPE)
    until("Esc to close the filter") { !browser.showFilters }

    val realApi = Chan4.api
    Chan4.api = "$root/api"
    pages["/api/test/catalog.json"] = """[{"page":1,"threads":[{"no":970,"sub":"About penguins"},{"no":971,"sub":"About cats"}]}]"""
    filters.all = listOf(PostFilter("penguin*", action = FilterAction.WATCH, boards = setOf("test"), notify = true))
    val told = mutableListOf<String>()
    val realNotify = browser.notify
    browser.notify = { title, text, _ -> told.add("$title: $text") }
    browser.checkWatchFilters()
    check(browser.bookmarks.all.map { it.thread } == listOf(970L)) { "Bookmarked: ${browser.bookmarks.all}" }
    check(told == listOf("About penguins: Bookmarked 1 new matched thread")) { "Told: $told" }
    browser.deleteBookmarks(browser.bookmarks.all)
    browser.checkWatchFilters()
    check(browser.bookmarks.all.isEmpty()) { "A deleted bookmark came back" }
    browser.notify = realNotify
    pages.remove("/api/test/catalog.json")
    Chan4.api = realApi
    filters.all = emptyList()
    browser.hides.clear()
    check(tab.hidden.size == normal) { "Filters left something behind" }
    println("Smoke: filters ok")
}

/** Combined catalogs, titles of links, Third Eye, reply chains, the thread map and themes. */
private suspend fun checkExtras(browser: Browser, before: ThreadTab, board: Board, root: String, pages: MutableMap<String, String>, screenshots: Boolean) {
    val home = browser.activeBoard!!
    val realApi = Chan4.api
    val realFiles = Chan4.files
    Chan4.api = "$root/api"
    Chan4.files = "$root/files"
    pages["/api/aa/catalog.json"] = """[{"page":1,"threads":[{"no":1,"sub":"First of aa"},{"no":2,"sub":"Second of aa"}]}]"""
    pages["/api/bb/catalog.json"] = """[{"page":1,"threads":[{"no":1,"sub":"First of bb"}]}]"""
    browser.saveCombined(mapOf("Both" to listOf("aa", "bb")))
    browser.openBoard(browser.boardByCode("Combined/Both"))
    val both = browser.activeBoard!!
    until("the combined catalog") { !both.catalog.loading && both.catalog.items.map { it.subject to it.owner?.code } == listOf("First of aa" to "aa", "First of bb" to "bb", "Second of aa" to "aa") }
    delay(500)
    if (screenshots) screenshot("combined")
    browser.showCombined = true
    delay(700)
    if (screenshots) screenshot("combinedlist")
    browser.showCombined = false
    browser.closeBoard(both)
    browser.saveCombined(emptyMap())

    val hash = "0123456789abcdef0123456789abcdef"
    val video = "https://youtu.be/abcdefghijk"
    pages["/youtube"] = """<meta property="og:title" content="A made-up video"> "lengthSeconds":"75""""
    pages["/hash/$hash"] = """[{"file_url":"$root/files/full.png","preview":"$root/files/small.png","width":640,"height":480}]"""
    pages["/api/test/thread/980.json"] = """{"posts":[{"no":980,"sub":"Links and pictures","com":"See $video","filename":"$hash","tim":5,"ext":".png","w":640,"h":480},""" +
        (981..990).joinToString(",") { """{"no":$it,"com":"<a href=\"#p${it - 1}\" class=\"quotelink\">&gt;&gt;${it - 1}</a>"}""" } + "]}"
    browser.linkTitles.addressFor = { "$root/youtube" }
    browser.thirdEye.sources = listOf(PictureSource(address = "$root/hash/", fullKey = "file_url", previewKey = "preview", widthKey = "width", heightKey = "height"))
    browser.thirdEye.on = true
    browser.bookmarks.toggleMine("test", 980, 984)
    browser.openThread(board, 980)
    val thread = browser.activeTab!!
    until("the picture from the other site") { thread.posts.items.firstOrNull()?.images?.map { it.imageUrl } == listOf("$root/files/test/5.png", "$root/files/full.png") }
    until("the title of the video") { browser.linkTitles.of(video) == "[YouTube] A made-up video [1:15]" }
    delay(1_000)
    if (screenshots) screenshot("extras")
    thread.showPosts(replyChain(985, thread.replies).toList())
    check(thread.popups.last().size == 11) { "The chain has ${thread.popups.last()}" }
    thread.popups.clear()
    browser.thirdEye.on = false
    browser.thirdEye.sources = emptyList()
    browser.bookmarks.toggleMine("test", 980, 984)
    browser.linkTitles.addressFor = { it }
    browser.closeTab(thread)

    browser.showThemes = true
    delay(700)
    if (screenshots) screenshot("themes")
    browser.showThemes = false
    pages.keys.filter { it.startsWith("/api/aa") || it.startsWith("/api/bb") || it.startsWith("/hash") || it == "/youtube" || it.endsWith("/980.json") }.forEach(pages::remove)
    Chan4.api = realApi
    Chan4.files = realFiles
    browser.activate(home)
    browser.activate(before)
    println("Smoke: combined catalog, link titles, Third Eye and themes ok")
}

/** Writes posts to the small server: with a captcha to pick pictures, a pause, a file, deleting, and a captcha with letters. */
private suspend fun checkPosting(browser: Browser, before: ThreadTab, board: Board, root: String, pages: MutableMap<String, String>, samples: File, screenshots: Boolean) {
    val home = browser.activeBoard!!
    val realApi = Chan4.api
    val realAddress = Chan4Posting.address
    Chan4.api = "$root/api"
    Chan4Posting.address = "$root/sys"
    val posting = browser.posting
    val picture = Base64.getEncoder().encodeToString(File(samples, "sample.png").readBytes())
    val task = """{"str":"Find the image that is <b>not like the others</b>","items":["$picture","$picture","$picture"]}"""
    pages["/sys/captcha"] = """<script>parent.postMessage({"twister":{"challenge":"made-up","ttl":100,"ticket":"t1","tasks":[$task,$task]}}, '*')</script>"""
    val start = """{"posts":[{"no":990,"sub":"Write here","com":"Made-up text"}"""
    pages["/api/test/thread/990.json"] = "$start]}"
    browser.openThread(board, 990)
    val thread = browser.activeTab!!
    until("the thread to load") { thread.posts.items.size == 1 }
    val form = posting.form(board, 990)
    browser.quote(thread, thread.posts.items[0], withText = true)
    check(form.open && form.comment.text == ">>990\n>Made-up text\n") { "The quote is ${form.comment.text}" }
    form.insert("Hello from the build check")
    posting.attach(form, File(samples, "sample.png"), "a picture.png")
    val smaller = reencode(form.files[0].file.readBytes(), "jpg", 80, 0.5f)!!
    check(decodeImage(smaller)!!.width == 320) { "Wrong size after re-encoding" }
    posting.replace(form, form.files[0], smaller, "jpg")

    answer("/sys/test/post", "<span id='errmsg'>Error: You must wait 2 seconds before posting.</span>", "<!-- thread:990,no:991 -->")
    pages["/api/test/thread/990.json"] = "$start,{\"no\":991,\"com\":\"Hello from the build check\"}]}"
    posting.send(form)
    until("the captcha") { form.challenge is Challenge.Picks }
    delay(1_000)
    if (screenshots) screenshot("reply")
    posting.pick(form, form.challenge as Challenge.Picks, 2)
    posting.pick(form, form.challenge as Challenge.Picks, 0)
    until("the pause the site asked for") { form.waitUntil != null }
    until("the post to be out") { !form.sending && !form.open }
    val sent = received.filter { it.first == "/sys/test/post" }
    check(sent.size == 2 && listOf("made-up", "20", "Hello from the build check", "a picture.jpg", "990").all { it in sent[1].second }) { "Sent: ${sent.map { it.second.take(1500) }}" }
    until("the post to appear as mine") { thread.posts.items.size == 2 && 991L in browser.bookmarks.myPosts("test", 990) }
    check(browser.bookmarks.find("test", 990) != null && form.isEmpty) { "The thread was not bookmarked or the form kept its text" }
    check(posting.canDelete(board, 991)) { "The password was forgotten" }
    answer("/sys/test/imgboard.php", "<span id='errmsg'>Error: You must wait longer before deleting this post.</span>", "Updating index...")
    check(posting.delete(board, 990, 991, false)?.contains("wait longer") == true) { "A refused deletion was not told" }
    check(posting.delete(board, 990, 991, false) == null) { "The post was not deleted" }

    // Unfinished posts and sign-ins survive a restart, and the latter cannot be read from the file.
    form.insert("Unfinished")
    posting.saveDraft(form)
    form.comment = androidx.compose.ui.text.input.TextFieldValue()
    posting.saveDraft(form)
    val saved = HashMap<String, String>()
    val one = Secrets(Options(emptyMap()) { key, value -> saved[key] = value })
    one.rememberPassword("test", 5, "very secret")
    check("secrets" in saved && "very secret" !in String(Base64.getDecoder().decode(saved["secrets"]), Charsets.ISO_8859_1)) { "The secret was written as it is" }
    check(Secrets(Options(saved) { _, _ -> }).password("test", 5) == "very secret") { "The secret could not be read again" }

    // A site of the LynxChan kind, which asks for its captcha only after the first try.
    val site = kurobaex.sites.Lynxchan("made-up lynx", root)
    val lynxRules = kurobaex.sites.LynxchanPosting(site, json = false)
    check(lynxRules.request(kurobaex.sites.Draft(board, 5)).url == "$root/replyThread.js?json=1") { "Wrong address" }

    browser.deleteBookmarks(browser.bookmarks.all)
    browser.bookmarks.toggleMine("test", 990, 991)
    browser.closeTab(thread)
    pages.keys.filter { it.startsWith("/sys") || it.endsWith("/990.json") }.forEach(pages::remove)
    Chan4.api = realApi
    Chan4Posting.address = realAddress
    browser.signIn = true
    delay(700)
    if (screenshots) screenshot("signin")
    browser.signIn = false
    val newThread = posting.form(home.board, null)
    newThread.open = true
    delay(700)
    if (screenshots) screenshot("newthread")
    newThread.open = false
    browser.activate(home)
    browser.activate(before)

    // The whole way on such a site, added by its address.
    val file = """{"originalName":"a cat.png","path":"/sample.png","thumb":"/sample.png","mime":"image/png"}"""
    pages["/boards.js"] = """{"status":"ok","data":{"pageCount":1,"boards":[{"boardUri":"lynx","boardName":"Made-up board"}]}}"""
    pages["/lynx/1.json"] = """{"pageCount":1,"threads":[{"threadId":100,"markdown":"Hi","files":[$file]}]}"""
    pages["/lynx/res/100.json"] = """{"threadId":100,"markdown":"Hi","posts":[]}"""
    pages["/blockBypass.js"] = """{"status":"ok","data":{"valid":true,"mode":1}}"""
    browser.addSite(root)?.let { error("The site was not added: $it") }
    until("its boards") { browser.boards.items.map { it.code } == listOf("lynx") }
    val lynx = browser.boards.items[0]
    browser.openThread(lynx, 100)
    val other = browser.activeTab!!
    until("its thread") { other.posts.items.size == 1 }
    val second = posting.form(lynx, 100)
    second.open = true
    second.insert("Hello")
    answer("/replyThread.js", """{"status":"error","data":"Expired captcha."}""", """{"status":"ok","data":101}""")
    answer("/solveCaptcha.js", """{"status":"ok"}""")
    posting.send(second)
    until("the letters") { second.challenge is Challenge.Letters }
    delay(500)
    if (screenshots) screenshot("letters")
    posting.solve(second, second.challenge as Challenge.Letters, "abcdef")
    until("the second post to be out") { !second.sending && !second.open }
    check(received.last { it.first == "/replyThread.js" }.second.contains("0123456789abcdef01234567")) { "The captcha was not sent along" }
    browser.deleteBookmarks(browser.bookmarks.all)
    browser.closeTab(other)
    browser.sites.choose(browser.sites.all.first())
    browser.sites.all.filter(browser.sites::isCustom).forEach(browser.sites::remove)
    listOf("/boards.js", "/lynx/1.json", "/lynx/res/100.json", "/blockBypass.js").forEach(pages::remove)
    browser.activate(home)
    browser.activate(before)
    println("Smoke: posting ok")
}

private suspend fun checkBackupAndNetwork(browser: Browser, root: String, screenshots: Boolean) {
    val folder = Files.createTempDirectory("kurobaex-backup").toFile()
    val backup = File(folder, "backup.zip")
    withContext(Dispatchers.IO) { writeBackup(browser.dataFolder, backup, media = false) }
    // Into another data folder, as if on a new computer that already has something.
    val other = File(folder, "data").apply { mkdirs() }
    File(other, "kurobaex.db").writeText("old")
    check(prepareRestore(other, File(folder, "nothing.zip")) != null) { "A missing backup was accepted" }
    check(prepareRestore(other, backup) == null) { "The backup was refused" }
    restoreIfAsked(other)
    check(File(other, "before-restore/kurobaex.db").readText() == "old") { "The old data is gone" }
    val database = AppDatabase.open(File(other, "kurobaex.db"))
    check(database.settings().get("smoke-test") == "ok") { "The restored database misses a setting" }
    database.close()

    // A proxy for one site only. Nothing listens there, so using it must fail, and not using it must work.
    fun reach() = runCatching { browser.client().newCall(Request.Builder().url("$root/sample.png").build()).execute().use { it.code } }.getOrNull()
    browser.proxies.all = listOf(kurobaex.core.ProxyConfig(kurobaex.core.ProxyType.HTTP, "127.0.0.1", 9, sites = setOf("4chan")))
    check(withContext(Dispatchers.IO) { reach() } == 200) { "The proxy of another site was used" }
    check(browser.proxies.forHost("i.4cdn.org")?.port == 9) { "The site's proxy is not used" }
    browser.proxies.all = browser.proxies.all.map { it.copy(sites = emptySet()) }
    check(withContext(Dispatchers.IO) { reach() } == null) { "The proxy was passed by" }
    delay(300)
    if (screenshots) {
        for (page in AboutPage.entries) {
            browser.about = page
            delay(900)
            screenshot("about${page.name.lowercase()}")
        }
        browser.about = null
    }
    browser.proxies.all = emptyList()
    browser.options.secureDns.on = true
    val secure = withContext(Dispatchers.IO) { runCatching { browser.client().newCall(Request.Builder().url("https://example.com/").build()).execute().use { it.code } } }
    check(secure.getOrNull() == 200) { "DNS-over-HTTPS does not work: $secure" }
    browser.options.secureDns.on = false
    println("Smoke: backup and proxies ok")
}

/** The viewer's pulls and paging, the search through living threads, and the options for how posts look. */
private suspend fun checkLastOptions(
    browser: Browser, tab: ThreadTab, board: Board, root: String, pages: MutableMap<String, String>, window: Window, screenshots: Boolean,
) {
    val area = window.bounds
    fun at(x: Double, y: Double) = Point((area.x + area.width * x).toInt(), (area.y + area.height * y).toInt())
    val folder = Files.createTempDirectory("kurobaex-pulls").toFile()
    browser.saveOptions = browser.saveOptions.copy(root = folder.path)
    val items = (1..3).map { MediaItem(PostImage("pull $it", "png", "", "$root/files/pull$it.png", false, 39_000, 640, 480), board, 100L, 0) }
    browser.showMedia(items, 0, tab)
    val viewer = browser.viewer!!
    until("the picture to pull") { viewer.ready[0] == true }
    delay(300)
    dragMouse(at(0.5, 0.35), at(0.5, 0.75))
    until("a pull down to save the file") { folder.list().orEmpty().toList() == listOf("pull 1.png") }
    check(viewer.index == 0 && browser.viewer == viewer) { "A pull down did more than saving" }
    viewer.autoSwipe = true
    until("the automatic paging") { viewer.index == 2 }
    viewer.autoSwipe = false
    delay(300)
    dragMouse(at(0.5, 0.7), at(0.5, 0.3))
    until("a pull up to close the viewer") { browser.viewer == null }
    browser.downloads.clearFinished()

    val options = browser.options
    options.picturesRight.on = true
    options.textSize.value = 130
    delay(700)
    if (screenshots) screenshot("picturesright")
    options.textSize.value = 100
    options.picturesRight.on = false
    options.textOnly.on = true
    delay(700)
    if (screenshots) screenshot("textonly")
    options.textOnly.on = false
    tab.search = "third"
    tab.onlyFound = true
    until("only what was found to be left") { tab.listState.layoutInfo.visibleItemsInfo.count { it.size > 2 } <= 2 && tab.foundNumbers == setOf(103L) }
    tab.onlyFound = false
    tab.search = null

    val realSearch = kurobaex.sites.Chan4Search.address
    kurobaex.sites.Chan4Search.address = "$root/find"
    pages["/find/"] = """<div class="thread"><div class="postContainer" id="pc105"><a href="//boards.4chan.org/g/thread/100#p105">No.</a><blockquote class="postMessage">A living cat</blockquote></div></div>"""
    val home = browser.activeBoard!!
    browser.openBoard(Board("g", "Technology", true, -1))
    val catalog = browser.activeBoard!!
    browser.openArchiveSearch(catalog)
    val search = catalog.archiveSearch!!
    search.archive = search.archives.first()
    search.text = "cat"
    browser.searchArchive(catalog, more = false)
    until("the living threads") { search.results.items.map { it.number to it.thread } == listOf(105L to 100L) && search.board?.key == "g" }
    delay(500)
    if (screenshots) screenshot("livingsearch")
    pages.remove("/find/")
    kurobaex.sites.Chan4Search.address = realSearch
    browser.closeBoard(catalog)
    browser.activate(home)
    println("Smoke: pulls, paging, look of posts and living search ok")
}
