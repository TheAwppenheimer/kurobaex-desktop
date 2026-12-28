package kurobaex.app

import androidx.compose.foundation.layout.width
import kotlinx.coroutines.flow.first
import androidx.compose.foundation.border
import androidx.compose.foundation.VerticalScrollbar
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.Canvas
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.lazy.staggeredgrid.LazyVerticalStaggeredGrid
import androidx.compose.foundation.lazy.staggeredgrid.StaggeredGridCells
import androidx.compose.foundation.lazy.staggeredgrid.StaggeredGridItemSpan
import androidx.compose.foundation.lazy.staggeredgrid.items
import androidx.compose.foundation.rememberScrollbarAdapter
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.AlertDialog
import androidx.compose.material.Button
import androidx.compose.material.CircularProgressIndicator
import androidx.compose.material.Divider
import androidx.compose.material.DropdownMenu
import androidx.compose.material.DropdownMenuItem
import androidx.compose.material.MaterialTheme
import androidx.compose.material.OutlinedTextField
import androidx.compose.material.RadioButton
import androidx.compose.material.Text
import androidx.compose.material.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.isShiftPressed
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.isTertiaryPressed
import androidx.compose.ui.input.pointer.onPointerEvent
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kurobaex.core.KurobaTheme
import kurobaex.sites.Archive
import kurobaex.sites.Board
import kurobaex.sites.Combined
import kurobaex.sites.FOURCHAN
import kurobaex.sites.Sites
import kurobaex.sites.CatalogOrder
import kurobaex.sites.Post
import kurobaex.sites.matchesSearch
import kurobaex.sites.sortCatalog

/** The three catalog layouts KurobaEx has. */
enum class CatalogView(val title: String) {
    LIST("Board mode"), GRID("Catalog (grid) mode"), STAGGER("Catalog (stagger) mode")
}

/** The bar across the top: the history button, a tab for each open board, and the other screens. */
@Composable
fun BoardBar(
    theme: KurobaTheme,
    browser: Browser,
    section: Section,
    window: WindowActions?,
    onSection: (Section) -> Unit,
    onDrawer: () -> Unit,
) {
    val tint = Color(theme.textPrimary)
    Row(
        Modifier.fillMaxWidth().height(42.dp).background(Color(theme.backSecondary))
            .then(if (window != null) Modifier.windowHandle(window) else Modifier),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        IconAction("menu", "History and menu", tint, onClick = onDrawer)
        Text("KurobaEx", Modifier.padding(start = 2.dp, end = 12.dp), color = Color(theme.textHint), fontSize = 13.sp)
        Row(Modifier.weight(1f), verticalAlignment = Alignment.CenterVertically) {
            val strip = rememberLazyListState()
            LazyRow(Modifier.weight(1f, fill = false).dragToScroll(strip, horizontal = true), strip) {
                items(browser.boardTabs) { tab ->
                    TabHandle(
                        theme, tab.board.label,
                        active = tab == browser.activeBoard && !browser.choosingBoard && section == Section.BROWSE,
                        onClick = {
                            browser.viewer = null
                            onSection(Section.BROWSE)
                            browser.activate(tab)
                        },
                        onClose = { browser.closeBoard(tab) },
                    )
                }
            }
            IconAction("add", "Open another board", tint) {
                browser.viewer = null
                onSection(Section.BROWSE)
                browser.choosingBoard = true
            }
        }
        listOf(Section.BOOKMARKS, Section.DOWNLOADS, Section.SETTINGS).forEach { other ->
            Box {
                IconAction(other.icon, other.title, if (section == other) Color(theme.accent) else tint) {
                    browser.viewer = null
                    onSection(if (section == other) Section.BROWSE else other)
                }
                val unread = when (other) {
                    Section.BOOKMARKS -> browser.bookmarks.unread
                    Section.DOWNLOADS -> browser.downloads.all.count { it.state != Saving.DONE && it.state != Saving.SKIPPED }
                    else -> 0
                }
                if (unread > 0) {
                    val color = if (other == Section.BOOKMARKS && browser.bookmarks.unreadReplies > 0) theme.counterReplies else theme.counterNormal
                    Text(
                        if (unread > 99) "99+" else "$unread",
                        Modifier.align(Alignment.TopEnd).background(Color(color), CircleShape).padding(horizontal = 4.dp),
                        color = Color.White, fontSize = 10.sp, lineHeight = 13.sp,
                    )
                }
            }
        }
        if (window != null) WindowButtons(window, tint)
    }
}

/** Left pane: the board list, or the catalog of the chosen board. */
@Composable
fun CatalogPane(
    theme: KurobaTheme,
    browser: Browser,
    view: CatalogView,
    onView: (CatalogView) -> Unit,
    modifier: Modifier,
) {
    Column(modifier.fillMaxHeight()) {
        val tab = browser.activeBoard
        if (browser.choosingBoard || tab == null) {
            BoardList(theme, browser)
            return@Column
        }
        val board = tab.board
        tab.archive?.let {
            ArchivePane(theme, browser, tab, it)
            return@Column
        }
        tab.archiveSearch?.let {
            ArchiveSearchPane(theme, browser, tab, it)
            return@Column
        }
        val hides = browser.hides
        val removed = tab.catalog.items.filter { browser.threadHide(it.owner ?: board, it)?.onlyHide == false }
        val threads = remember(tab.catalog.items, browser.order, tab.search, removed) {
            sortCatalog(tab.catalog.items - removed.toSet(), browser.order, System.currentTimeMillis() / 1000)
                .filter { matchesSearch(it, tab.search.orEmpty()) }
        }
        tab.album?.let {
            Album(theme, browser, it, board, null, threads, "${board.label} album") { tab.album = null }
            return@Column
        }
        CatalogBar(theme, browser, tab, view, onView)
        tab.search?.let { text ->
            OutlinedTextField(
                text, { tab.search = it }, label = { Text("Search in ${board.label}") }, singleLine = true,
                modifier = Modifier.fillMaxWidth().padding(8.dp),
            )
        }
        Column(Modifier.weight(1f)) { Content(theme, browser, tab.catalog, { browser.reloadCatalog(tab) }) {
            if (threads.isEmpty() && !tab.search.isNullOrBlank()) {
                Text("Nothing found for \"${tab.search}\"", Modifier.padding(16.dp), color = Color(theme.textHint))
            }
            key(tab) { Catalog(theme, browser, tab, threads, view) { browser.openThread(it.owner ?: board, it.number) } }
        } }
        if (browser.canPost(board)) ReplyPane(theme, browser, browser.posting.form(board, null))
    }
}

@Composable
private fun BoardList(theme: KurobaTheme, browser: Browser) {
    var search by remember { mutableStateOf("") }
    val site = browser.sites.current
    val tint = Color(theme.textPrimary)
    LaunchedEffect(site) { browser.showBoards(site) }
    PaneBar(theme, "${site.name} boards", site.host) {
        IconAction("reload", "Reload the board list", tint) { browser.loadBoards(site) }
        if (browser.activeBoard != null) IconAction("clear", "Back to the catalog", tint) { browser.choosingBoard = false }
    }
    val strip = rememberLazyListState()
    LazyRow(Modifier.fillMaxWidth().background(Color(theme.backSecondary)).dragToScroll(strip, horizontal = true), strip) {
        items(browser.sites.active) { other ->
            Text(
                other.name, Modifier.clickable { browser.chooseSite(other) }.padding(horizontal = 12.dp, vertical = 9.dp),
                color = if (other === site) Color(theme.accent) else tint, fontSize = 14.sp,
            )
        }
        item {
            Text(
                "Combined", Modifier.clickable { browser.showCombined = true }.padding(horizontal = 12.dp, vertical = 9.dp),
                color = tint, fontSize = 14.sp,
            )
        }
        item {
            Text(
                "+ Add a site", Modifier.clickable { browser.showSites = true }.padding(horizontal = 12.dp, vertical = 9.dp),
                color = Color(theme.textHint), fontSize = 14.sp,
            )
        }
    }
    OutlinedTextField(
        search, { search = it }, label = { Text("Find a board") }, singleLine = true,
        modifier = Modifier.fillMaxWidth().padding(8.dp),
    )
    val text = search.trim()
    val wanted = browser.boards.items.filter { it.code.contains(text, true) || it.title.contains(text, true) }
    // Lists are not always complete, so any board can be opened by its code.
    val typed = text.trim('/')
    if (typed.isNotEmpty() && typed.none { it == '/' || it.isWhitespace() } && wanted.none { it.code.equals(typed, true) }) {
        Text(
            "Open /$typed/ although it is not in the list",
            Modifier.fillMaxWidth().clickable { browser.openBoard(Board(typed, "", true, -1, site.name)) }.padding(12.dp),
            color = Color(theme.textHint),
        )
    }
    Content(theme, browser, browser.boards, { browser.loadBoards(site) }) {
        ScrollingList(wanted) { item ->
            Text(
                "/${item.code}/  ${item.title}" + if (item.workSafe) "" else "  (NSFW)",
                Modifier.fillMaxWidth().clickable { browser.openBoard(item) }.padding(12.dp),
            )
        }
    }
}

/** The end of a catalog that comes page by page. Reaching it loads the next page. */
@Composable
private fun CatalogEnd(theme: KurobaTheme, browser: Browser, tab: BoardTab) {
    val waits = tab.search.isNullOrBlank() && tab.catalog.error == null
    LaunchedEffect(tab.page, tab.catalog.loading, waits) { if (waits) browser.loadMore(tab) }
    // Archives have no last page.
    val which = "page ${tab.page + 1}" + if (tab.pages == Int.MAX_VALUE) "" else " of ${tab.pages}"
    Text(
        if (tab.catalog.loading) "Loading $which..." else "Load $which",
        Modifier.fillMaxWidth().clickable { browser.loadMore(tab) }.padding(16.dp),
        color = Color(theme.textHint), textAlign = TextAlign.Center,
    )
}

private enum class Ask(val title: String, val hint: String, val problem: String) {
    IDENTIFIER("Open catalog/thread", "Address, /g/, g/123 or 123", "That is not a board or thread."),
    POST("Go to post", "Post number", "That post is not in this thread."),
    MEDIA("Open media by url", "https://...", "That is not the address of an image or video."),
}

@Composable
private fun CatalogBar(
    theme: KurobaTheme,
    browser: Browser,
    tab: BoardTab,
    view: CatalogView,
    onView: (CatalogView) -> Unit,
) {
    val tint = Color(theme.textPrimary)
    val scope = rememberCoroutineScope()
    val clipboard = LocalClipboardManager.current
    var menu by remember { mutableStateOf(false) }
    var sorting by remember { mutableStateOf(false) }
    var showHidden by remember { mutableStateOf(false) }
    var asking by remember { mutableStateOf<Ask?>(null) }
    val page = tab.board.chan.boardPage(tab.board.code)

    PaneBar(
        theme, "${tab.board.label}  ${tab.board.title}", browser.order.title,
        onBack = { browser.choosingBoard = true },
    ) {
        IconAction("search", "Search this board", tint) { tab.search = if (tab.search == null) "" else null }
        if (browser.canPost(tab.board)) {
            val form = browser.posting.form(tab.board, null)
            IconAction("reply", "New thread", if (form.isEmpty) tint else Color(theme.accent)) { form.open = !form.open }
        }
        IconAction("reload", "Refresh", tint) { browser.reloadCatalog(tab) }
        Box {
            IconAction("more", "More", tint) { menu = true }
            DropdownMenu(menu, { menu = false }) {
                @Composable
                fun Entry(title: String, action: () -> Unit) = DropdownMenuItem(onClick = {
                    menu = false
                    action()
                }) { Text(title, fontSize = 14.sp) }

                CatalogView.entries.filter { it != view }.forEach { other -> Entry(other.title) { onView(other) } }
                Entry("Sort") { sorting = true }
                Entry("Catalog album") { browser.openAlbum(null) }
                if (tab.board.chan !== Combined) Entry("Open in a browser") { browser.openWebsite(page) }
                Entry("Open catalog/thread by any identifier") { asking = Ask.IDENTIFIER }
                Entry("Open media (image/video) by url") { asking = Ask.MEDIA }
                if (tab.board.chan !== Combined) Entry("Share (copy the link)") { clipboard.setText(AnnotatedString(page)) }
                if (tab.board.chan.archiveUrl(tab.board.code) != null) Entry("View board archive") { browser.openArchive(tab) }
                else if (tab.board.chan !is Archive && tab.board.chan !== Combined) MissingItem("View board archive", "only for 4chan so far")
                if (tab.board.site == FOURCHAN || tab.board.chan is Archive) {
                    if (searchableArchives(tab.board.code).isNotEmpty()) Entry("Search in archives") { browser.openArchiveSearch(tab) }
                    else MissingItem("Search in archives", "no archive has this board")
                }
                Entry("View manually hidden/removed threads") { showHidden = true }
                Entry("Top") { scope.launch { tab.scrollTo(view, 0) } }
                Entry("Bottom") { scope.launch { tab.scrollTo(view, tab.catalog.items.lastIndex.coerceAtLeast(0)) } }
            }
            DropdownMenu(sorting, { sorting = false }) {
                CatalogOrder.entries.forEach { order ->
                    DropdownMenuItem(onClick = {
                        sorting = false
                        browser.sortBy(order)
                        scope.launch { tab.scrollTo(view, 0) }
                    }) {
                        RadioButton(order == browser.order, onClick = null)
                        Text(order.title, Modifier.padding(start = 10.dp), fontSize = 14.sp)
                    }
                }
            }
        }
    }
    if (showHidden) {
        val code = tab.board.key
        val hidden = tab.catalog.items.mapNotNull { post -> browser.threadHide(post.owner ?: tab.board, post)?.let { post to it.onlyHide } }
        HiddenList(theme, "threads", hidden, { chosen -> chosen.forEach { browser.restoreThread(it.owner ?: tab.board, it) } }) {
            showHidden = false
        }
    }
    asking?.let { ask ->
        AskDialog(ask, { asking = null }) { text ->
            if (ask == Ask.IDENTIFIER) browser.openIdentifier(text) else browser.openMediaAddress(text)
        }
    }
}

@Composable
private fun AskDialog(ask: Ask, onClose: () -> Unit, onOpen: (String) -> Boolean) {
    var text by remember { mutableStateOf("") }
    var failed by remember { mutableStateOf(false) }
    AlertDialog(
        onDismissRequest = onClose,
        title = { Text(ask.title) },
        text = {
            Column {
                OutlinedTextField(
                    text,
                    {
                        text = it
                        failed = false
                    },
                    label = { Text(ask.hint) }, singleLine = true, isError = failed,
                )
                if (failed) Text(ask.problem, color = MaterialTheme.colors.error, fontSize = 13.sp)
            }
        },
        confirmButton = { TextButton(onClick = { if (onOpen(text)) onClose() else failed = true }) { Text("Open") } },
        dismissButton = { TextButton(onClick = onClose) { Text("Cancel") } },
    )
}

@Composable
private fun Catalog(
    theme: KurobaTheme,
    browser: Browser,
    tab: BoardTab,
    threads: List<Post>,
    view: CatalogView,
    onOpen: (Post) -> Unit,
) {
    val board = tab.board
    val gap = Arrangement.spacedBy(6.dp)
    val size = browser.options.thumbnails.value
    val cell = (160 * size / 175).coerceAtLeast(130).dp
    val more = tab.page < tab.pages
    val columns = browser.options.catalogColumns.value
    val cardHeight = (170 + 130 * size / 100).dp
    when (view) {
        CatalogView.LIST ->
            ScrollingList(threads, tab.listState, footer = if (more) ({ CatalogEnd(theme, browser, tab) }) else null) {
                CatalogEntry(theme, browser, board, it) { CatalogRow(theme, browser, board, it, threads) { onOpen(it) } }
            }
        CatalogView.GRID -> Box(Modifier.fillMaxSize()) {
            LazyVerticalGrid(
                if (columns == 0) GridCells.Adaptive(cell) else GridCells.Fixed(columns), Modifier.fillMaxSize().padding(end = 10.dp).dragToScroll(tab.gridState), tab.gridState,
                PaddingValues(6.dp), verticalArrangement = gap, horizontalArrangement = gap,
            ) {
                items(threads) {
                    CatalogEntry(theme, browser, board, it) {
                        CatalogCard(theme, browser, board, it, threads, Modifier.height(cardHeight)) { onOpen(it) }
                    }
                }
                if (more) item(span = { GridItemSpan(maxLineSpan) }) { CatalogEnd(theme, browser, tab) }
            }
            VerticalScrollbar(
                rememberScrollbarAdapter(tab.gridState), Modifier.align(Alignment.CenterEnd).fillMaxHeight(),
            )
        }
        // Compose has no scrollbar for this layout; the mouse wheel works.
        CatalogView.STAGGER -> LazyVerticalStaggeredGrid(
            if (columns == 0) StaggeredGridCells.Adaptive(cell) else StaggeredGridCells.Fixed(columns), Modifier.fillMaxSize().dragToScroll(tab.staggeredState), tab.staggeredState,
            contentPadding = PaddingValues(6.dp), verticalItemSpacing = 6.dp, horizontalArrangement = gap,
        ) {
            items(threads) {
                CatalogEntry(theme, browser, board, it) { CatalogCard(theme, browser, board, it, threads, Modifier) { onOpen(it) } }
            }
            if (more) item(span = StaggeredGridItemSpan.FullLine) { CatalogEnd(theme, browser, tab) }
        }
    }
}

/** A thread in the catalog, or the line that is left of it when it is hidden. */
@Composable
private fun CatalogEntry(theme: KurobaTheme, browser: Browser, place: Board, post: Post, content: @Composable () -> Unit) {
    val board = post.owner ?: place
    ThreadMenu(browser, board, post) {
        if (browser.isHidden(board, null, post)) {
            HiddenLine(theme, post, removed = false) { browser.restoreThread(board, post) }
        } else {
            val color = browser.filters.judge(board.key, post, isFirst = true, isMine = false).color
            if (color == null) content() else Box(Modifier.border(3.dp, Color(0xFF000000 or color.toLong()))) { content() }
        }
    }
}

/** Right pane: tabs, and the thread of the chosen one. */
@Composable
fun ThreadPane(theme: KurobaTheme, browser: Browser, visible: Boolean, modifier: Modifier) {
    Column(modifier.fillMaxHeight()) {
        val tab = browser.activeTab
        if (tab == null) {
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                Text("Choose a thread from the catalog", color = Color(theme.textHint))
            }
            return@Column
        }
        TabStrip(theme, browser, tab)
        HideQuestion(tab, browser)
        LaunchedEffect(tab, tab.goTo) { if (tab.goTo != null) tab.album = null }
        tab.album?.let {
            Album(theme, browser, it, tab.board, tab, tab.posts.items, tab.title) { tab.album = null }
            return@Column
        }
        ThreadBar(theme, browser, tab)
        if (tab.search != null) ThreadSearch(theme, tab)
        key(tab) {
            val posts = tab.posts.items
            Box(Modifier.weight(1f).fillMaxWidth()) {
                Column {
                    // Once posts are on screen, loading and problems are told at the end of the list instead.
                    if (posts.isEmpty() || tab.posts.checkUrl != null) {
                        Content(theme, browser, tab.posts, { browser.reloadThread(tab) }) {}
                        if (tab.gone) OpenInArchive(browser, tab)
                    }
                    val found = tab.found.getOrNull(tab.foundPlace)
                    ScrollingList(
                        posts, tab.listState,
                        footer = if (posts.isEmpty()) null else ({ ThreadStatus(theme, browser, tab) }),
                        overText = true,
                        // A removed post takes no room but keeps its place, which others count on.
                        leaveOut = { tab.hidden[it.number] == false || (tab.onlyFound && !tab.search.isNullOrBlank() && it.number !in tab.foundNumbers) },
                        marks = threadMarks(theme, browser, tab),
                    ) { ThreadPost(theme, browser, tab, it, isFound = found != null && posts.getOrNull(found) === it) }
                }
                NewPosts(theme, tab, Modifier.align(Alignment.BottomCenter))
                if (tab.popups.isNotEmpty()) QuotePopup(theme, browser, tab)
            }
            LaunchedEffect(tab.goTo, posts) {
                if (posts.isEmpty()) return@LaunchedEffect
                val wanted = tab.goTo
                val place = tab.returnTo
                tab.returnTo = null
                val position = posts.indexOfFirst { it.number == (wanted ?: place) }
                if (position < 0) return@LaunchedEffect
                tab.listState.scrollToItem(position)
                if (wanted != null) {
                    tab.highlighted = wanted
                    tab.goTo = null
                }
            }
            LaunchedEffect(visible, posts) {
                if (!visible) return@LaunchedEffect
                snapshotFlow { tab.listState.layoutInfo.visibleItemsInfo.map { it.index } }.collect {
                    // Until the saved place is restored, the top of the thread is not really being read.
                    if (tab.returnTo == null) tab.onScreen(it)
                }
            }
        }
        if (browser.canPost(tab.board)) ReplyPane(theme, browser, browser.posting.form(tab.board, tab.number))
    }
}

@Composable
private fun ThreadBar(theme: KurobaTheme, browser: Browser, tab: ThreadTab) {
    val tint = Color(theme.textPrimary)
    val scope = rememberCoroutineScope()
    val clipboard = LocalClipboardManager.current
    var menu by remember { mutableStateOf(false) }
    var asking by remember { mutableStateOf(false) }
    var showHidden by remember { mutableStateOf(false) }
    var showMarks by remember { mutableStateOf(false) }
    val page = tab.board.chan.threadPage(tab.board.code, tab.number)
    PaneBar(theme, "${tab.board.label}  ${tab.title}", "${tab.posts.items.size} posts") {
        val marked = browser.bookmarks.find(tab.board.key, tab.number) != null
        IconAction(
            if (marked) "bookmark" else "bookmark-off", if (marked) "Remove the bookmark" else "Bookmark this thread",
            if (marked) Color(theme.accent) else tint,
        ) { browser.toggleBookmark(tab) }
        IconAction("album", "All pictures and videos of this thread", tint) { browser.openAlbum(tab) }
        IconAction("search", "Search this thread (Ctrl+F)", tint) { tab.search = if (tab.search == null) "" else null }
        if (browser.canPost(tab.board)) {
            val form = browser.posting.form(tab.board, tab.number)
            IconAction("reply", "Reply", if (form.isEmpty) tint else Color(theme.accent)) { form.open = !form.open }
        }
        IconAction("reload", "Refresh this thread", tint) { browser.reloadThread(tab) }
        Box {
            IconAction("more", "More", tint) { menu = true }
            DropdownMenu(menu, { menu = false }) {
                @Composable
                fun Entry(title: String, action: () -> Unit) = DropdownMenuItem(onClick = {
                    menu = false
                    action()
                }) { Text(title, fontSize = 14.sp) }

                if (browser.canPost(tab.board)) Entry("Reply") { browser.posting.form(tab.board, tab.number).open = true }
                else MissingItem("Reply", "not possible on this site from here")
                Entry("Thread scrollbar highlights") { showMarks = true }
                val kept = browser.savedThreads.find(tab.board.key, tab.number)
                if (kept?.state == ThreadStatus.RUNNING) Entry("Stop thread download") { browser.savedThreads.stop(kept) }
                else Entry("Start thread download") { browser.threadToSave = tab }
                Entry("View manually hidden/removed posts") { showHidden = true }
                if (Sites.archivesOf(tab.board).isEmpty()) MissingItem("Open in archive", "no archive has this board")
                else Entry("Open in archive") { browser.askArchive(ArchiveWish(tab.board, tab.number)) }
                Entry("Open in a browser") { browser.openWebsite(page) }
                Entry("Share (copy the link)") { clipboard.setText(AnnotatedString(page)) }
                Entry("Go to post") { asking = true }
                Entry("Top") { scope.launch { tab.listState.scrollToItem(0) } }
                Entry("Bottom") { scope.launch { tab.listState.scrollToItem(tab.posts.items.size) } }
            }
        }
    }
    if (showHidden) {
        val hidden = tab.posts.items.mapNotNull { post -> tab.hidden[post.number]?.let { post to it } }
        HiddenList(theme, "posts", hidden, { chosen -> chosen.forEach { browser.restore(tab, it.number) } }) { showHidden = false }
    }
    if (showMarks) MarksDialog(theme, browser.options) { showMarks = false }
    if (asking) {
        AskDialog(Ask.POST, { asking = false }) { text ->
            val number = text.trim().removePrefix(">>").toLongOrNull()
            val exists = tab.posts.items.any { it.number == number }
            if (exists) tab.goTo = number
            exists
        }
    }
}

/** KurobaEx's search inside a thread: it marks what it finds and steps through it. */
@Composable
private fun ThreadSearch(theme: KurobaTheme, tab: ThreadTab) {
    val focus = remember { FocusRequester() }
    val text = tab.search.orEmpty()
    LaunchedEffect(tab) { focus.requestFocus() }
    LaunchedEffect(tab, text, tab.posts.items, tab.hidden) {
        val hidden = tab.hidden
        delay(150) // Waits for a pause in typing.
        val posts = tab.posts.items
        val wasAt = tab.found.getOrNull(tab.foundPlace)
        val found = withContext(Dispatchers.Default) {
            if (text.isBlank()) emptyList() else posts.indices.filter { posts[it].number !in hidden && matchesSearch(posts[it], text) }
        }
        tab.found = found
        tab.foundPlace = found.indexOf(wasAt).coerceAtLeast(0)
    }
    LaunchedEffect(tab, tab.found, tab.foundPlace) {
        tab.found.getOrNull(tab.foundPlace)?.let { tab.listState.scrollToItem(it) }
    }
    Row(
        Modifier.fillMaxWidth().background(Color(theme.primary)).padding(horizontal = 8.dp, vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        OutlinedTextField(
            text, { tab.search = it }, singleLine = true, label = { Text("Search in this thread") },
            modifier = Modifier.weight(1f).focusRequester(focus).onPreviewKeyEvent { event ->
                val enter = event.key == Key.Enter || event.key == Key.NumPadEnter
                if (enter && event.type == KeyEventType.KeyDown) tab.moveFound(if (event.isShiftPressed) -1 else 1)
                enter
            },
        )
        Text(
            if (text.isBlank()) "" else "${if (tab.found.isEmpty()) 0 else tab.foundPlace + 1}/${tab.found.size}",
            Modifier.padding(horizontal = 10.dp), color = Color(theme.textSecondary),
        )
        TextButton(onClick = { tab.onlyFound = !tab.onlyFound }) { Text(if (tab.onlyFound) "All posts" else "Only these") }
        IconAction("up", "Previous (Shift+Enter)", Color(theme.textPrimary)) { tab.moveFound(-1) }
        IconAction("down", "Next (Enter)", Color(theme.textPrimary)) { tab.moveFound(1) }
        IconAction("clear", "Close the search", Color(theme.textPrimary)) { tab.search = null }
    }
    DisposableEffect(tab) {
        onDispose {
            if (tab.search == null) {
                tab.found = emptyList()
                tab.foundPlace = 0
            }
        }
    }
}

/** The last line of a thread: its state, the countdown and the totals. A click refreshes. */
@Composable
private fun ThreadStatus(theme: KurobaTheme, browser: Browser, tab: ThreadTab) {
    val now by produceState(System.currentTimeMillis()) {
        while (true) {
            delay(500)
            value = System.currentTimeMillis()
        }
    }
    val first = tab.posts.items.firstOrNull()
    val seconds = (tab.nextRefresh - now + 999) / 1000
    val lines = buildList {
        when {
            tab.gone -> add("Deleted")
            first?.archived == true -> add("Archived")
            first?.closed == true -> add("Closed")
        }
        when {
            tab.posts.loading -> add("Loading...")
            tab.posts.error != null && !tab.gone -> {
                add("Error while trying to update thread: ${tab.posts.error}")
                add("Click to refresh")
            }
            !tab.canRefresh -> Unit
            !browser.options.autoRefresh.on -> add("Click to refresh")
            else -> add("Loading in ${seconds.coerceAtLeast(0)}s")
        }
        if (first != null) {
            val people = if (first.uniqueIps >= 0) " / ${first.uniqueIps}P" else ""
            add("${tab.posts.items.size - 1}R / ${tab.posts.items.drop(1).sumOf { it.images.size }}I$people")
        }
    }
    Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
        Text(
            lines.joinToString("\n"),
            Modifier.fillMaxWidth().clickable { browser.reloadThread(tab) }.padding(24.dp),
            color = Color(theme.textSecondary), textAlign = TextAlign.Center,
        )
        if (tab.gone) OpenInArchive(browser, tab)
    }
}

/** For a thread that is gone. */
@Composable
private fun OpenInArchive(browser: Browser, tab: ThreadTab) {
    if (Sites.archivesOf(tab.board).isEmpty()) return
    Button(onClick = { browser.askArchive(ArchiveWish(tab.board, tab.number)) }, Modifier.padding(12.dp)) { Text("Open in archive") }
}

/** "3 new posts - View", after a refresh brought posts that are further down. */
@Composable
private fun NewPosts(theme: KurobaTheme, tab: ThreadTab, modifier: Modifier) {
    val (first, count) = tab.arrived ?: return
    val scope = rememberCoroutineScope()
    Row(
        modifier.padding(16.dp).background(Color(theme.primary), RoundedCornerShape(6.dp)).padding(start = 16.dp, end = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(if (count == 1) "1 new post" else "$count new posts")
        TextButton(onClick = {
            val place = tab.posts.items.indexOfFirst { it.number == first }
            tab.arrived = null
            scope.launch { if (place >= 0) tab.listState.scrollToItem(place) }
        }) { Text("View") }
        IconAction("clear", "Dismiss", Color(theme.textHint), size = 16.dp) { tab.arrived = null }
    }
}

@Composable
private fun TabStrip(theme: KurobaTheme, browser: Browser, active: ThreadTab) {
    val state = rememberLazyListState()
    LaunchedEffect(active) { state.animateScrollToItem(browser.tabs.indexOf(active).coerceAtLeast(0)) }
    LazyRow(Modifier.fillMaxWidth().background(Color(theme.backSecondary)).dragToScroll(state, horizontal = true), state) {
        items(browser.tabs) { tab ->
            TabHandle(theme, tab.title, tab == active, { browser.activate(tab) }, { browser.closeTab(tab) })
        }
    }
}

/** A tab with a close button. The middle mouse button closes it too. */
@OptIn(ExperimentalComposeUiApi::class)
@Composable
private fun TabHandle(theme: KurobaTheme, title: String, active: Boolean, onClick: () -> Unit, onClose: () -> Unit) {
    Row(
        Modifier.background(Color(if (active) theme.primary else theme.backSecondary))
            .clickable(onClick = onClick)
            .onPointerEvent(PointerEventType.Press) { if (it.buttons.isTertiaryPressed) onClose() },
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            title, Modifier.widthIn(max = 170.dp).padding(start = 12.dp),
            color = Color(if (active) theme.accent else theme.textSecondary),
            maxLines = 1, overflow = TextOverflow.Ellipsis,
        )
        Text(
            "\u00D7", Modifier.clickable(onClick = onClose).padding(horizontal = 10.dp, vertical = 8.dp),
            color = Color(theme.textHint),
        )
    }
}

/** Shows quoted posts or replies over the thread. Quotes inside it open further popups. */
@Composable
fun QuotePopup(theme: KurobaTheme, browser: Browser, tab: ThreadTab, onShowInThread: () -> Unit = {}) {
    val numbers = tab.popups.last()
    val shown = tab.posts.items.filter { it.number in numbers }
    Box(
        Modifier.fillMaxSize().background(Color(0x99000000)).clickable { tab.popups.clear() },
        contentAlignment = Alignment.Center,
    ) {
        Column(
            Modifier.fillMaxWidth(0.92f).background(Color(theme.back))
                // Keeps clicks inside the popup from closing it.
                .clickable(remember { MutableInteractionSource() }, indication = null) {},
        ) {
            PaneBar(theme, if (numbers.size == 1) "Post No.${numbers.single()}" else "${numbers.size} posts") {
                if (shown.isNotEmpty()) {
                    TextButton(onClick = {
                        tab.popups.clear()
                        tab.goTo = shown.first().number
                        onShowInThread()
                    }) { Text("Show in thread") }
                }
                TextButton(onClick = { tab.popups.removeAt(tab.popups.lastIndex) }) {
                    Text(if (tab.popups.size > 1) "Back" else "Close")
                }
            }
            if (shown.isEmpty()) Text("This post is not in the thread. It may have been deleted.", Modifier.padding(16.dp))
            val list = rememberLazyListState()
            LazyColumn(Modifier.weight(1f, fill = false).dragToScroll(list, overText = true), list) {
                items(shown) {
                    ThreadPost(theme, browser, tab, it)
                    Divider()
                }
            }
        }
    }
}

@Composable
fun PaneBar(
    theme: KurobaTheme,
    title: String,
    subtitle: String? = null,
    onBack: (() -> Unit)? = null,
    actions: @Composable () -> Unit,
) {
    Row(
        Modifier.fillMaxWidth().background(Color(theme.primary)).padding(horizontal = 12.dp, vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (onBack != null) IconAction("back", "Back", Color(theme.textPrimary), onClick = onBack)
        Column(Modifier.weight(1f).heightIn(min = 40.dp), verticalArrangement = Arrangement.Center) {
            Text(title, maxLines = 1, overflow = TextOverflow.Ellipsis)
            if (subtitle != null) Text(subtitle, color = Color(theme.textHint), fontSize = 12.sp)
        }
        actions()
    }
}

@Composable
fun <T> Content(
    theme: KurobaTheme,
    browser: Browser,
    state: Loadable<T>,
    retry: () -> Unit,
    list: @Composable () -> Unit,
) {
    state.error?.let {
        Row(Modifier.fillMaxWidth().padding(8.dp), verticalAlignment = Alignment.CenterVertically) {
            Text("Could not load: $it", Modifier.weight(1f), color = Color(theme.error))
            state.checkUrl?.let { url ->
                TextButton(onClick = { browser.passCheck(url, retry = retry) }) { Text("Open browser check") }
            }
            TextButton(onClick = retry) { Text("Retry") }
        }
        browser.checkMessage?.let { message ->
            Text(message, Modifier.padding(8.dp), color = Color(theme.error))
        }
    }
    if (state.loading) {
        Row(Modifier.padding(8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp)
            Text("Loading...", color = Color(theme.textHint))
        }
    }
    list()
}

@Composable
fun <T> ScrollingList(
    items: List<T>,
    state: LazyListState = rememberLazyListState(),
    footer: (@Composable () -> Unit)? = null,
    overText: Boolean = false,
    leaveOut: (T) -> Boolean = { false },
    marks: List<Pair<Int, Color>> = emptyList(),
    row: @Composable (T) -> Unit,
) {
    Box(Modifier.fillMaxSize()) {
        LazyColumn(Modifier.fillMaxSize().padding(end = 10.dp).dragToScroll(state, overText = overText), state) {
            items(items) { item ->
                if (leaveOut(item)) return@items
                row(item)
                Divider()
            }
            if (footer != null) item { footer() }
        }
        val bar = Modifier.align(Alignment.CenterEnd).fillMaxHeight()
        // KurobaEx's map of the thread: a coloured line for each post worth finding, beside the scrollbar.
        if (marks.isNotEmpty()) Canvas(bar.width(10.dp)) {
            val line = 3.dp.toPx()
            for ((index, color) in marks) {
                drawRect(color, Offset(0f, (size.height - line) * index / items.size.coerceAtLeast(1)), Size(size.width, line))
            }
        }
        VerticalScrollbar(rememberScrollbarAdapter(state), bar)
    }
}
