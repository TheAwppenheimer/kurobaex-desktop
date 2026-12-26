package kurobaex.app

import androidx.compose.foundation.VerticalScrollbar
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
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
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.lazy.staggeredgrid.LazyVerticalStaggeredGrid
import androidx.compose.foundation.lazy.staggeredgrid.StaggeredGridCells
import androidx.compose.foundation.lazy.staggeredgrid.items
import androidx.compose.foundation.rememberScrollbarAdapter
import androidx.compose.material.AlertDialog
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
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.isTertiaryPressed
import androidx.compose.ui.input.pointer.onPointerEvent
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.launch
import kurobaex.core.KurobaTheme
import kurobaex.sites.CatalogOrder
import kurobaex.sites.Chan4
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
            LazyRow(Modifier.weight(1f, fill = false)) {
                items(browser.boardTabs) { tab ->
                    TabHandle(
                        theme, "/${tab.board.code}/",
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
        listOf(Section.BOOKMARKS, Section.SETTINGS).forEach { other ->
            IconAction(other.icon, other.title, if (section == other) Color(theme.accent) else tint) {
                browser.viewer = null
                onSection(if (section == other) Section.BROWSE else other)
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
        CatalogBar(theme, browser, tab, view, onView)
        tab.search?.let { text ->
            OutlinedTextField(
                text, { tab.search = it }, label = { Text("Search in /${board.code}/") }, singleLine = true,
                modifier = Modifier.fillMaxWidth().padding(8.dp),
            )
        }
        val threads = remember(tab.catalog.items, browser.order, tab.search) {
            sortCatalog(tab.catalog.items, browser.order, System.currentTimeMillis() / 1000)
                .filter { matchesSearch(it, tab.search.orEmpty()) }
        }
        Content(theme, browser, tab.catalog, { browser.reloadCatalog(tab) }) {
            if (threads.isEmpty() && !tab.search.isNullOrBlank()) {
                Text("Nothing found for \"${tab.search}\"", Modifier.padding(16.dp), color = Color(theme.textHint))
            }
            key(tab) { Catalog(theme, browser, tab, threads, view) { browser.openThread(board, it.number) } }
        }
    }
}

@Composable
private fun BoardList(theme: KurobaTheme, browser: Browser) {
    var search by remember { mutableStateOf("") }
    PaneBar(theme, "4chan boards") {
        IconAction("reload", "Reload the board list", Color(theme.textPrimary), onClick = browser::loadBoards)
        if (browser.activeBoard != null) {
            IconAction("clear", "Back to the catalog", Color(theme.textPrimary)) { browser.choosingBoard = false }
        }
    }
    OutlinedTextField(
        search, { search = it }, label = { Text("Find a board") }, singleLine = true,
        modifier = Modifier.fillMaxWidth().padding(8.dp),
    )
    val wanted = browser.boards.items.filter {
        it.code.contains(search.trim(), true) || it.title.contains(search.trim(), true)
    }
    Content(theme, browser, browser.boards, browser::loadBoards) {
        ScrollingList(wanted) { item ->
            Text(
                "/${item.code}/  ${item.title}" + if (item.workSafe) "" else "  (NSFW)",
                Modifier.fillMaxWidth().clickable { browser.openBoard(item) }.padding(12.dp),
            )
        }
    }
}

private enum class Ask(val title: String, val hint: String, val problem: String) {
    IDENTIFIER("Open catalog/thread", "Address, /g/, g/123 or 123", "That is not a board or thread."),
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
    var asking by remember { mutableStateOf<Ask?>(null) }
    val page = Chan4.boardPage(tab.board.code)

    PaneBar(
        theme, "/${tab.board.code}/  ${tab.board.title}", browser.order.title,
        onBack = { browser.choosingBoard = true },
    ) {
        IconAction("search", "Search this board", tint) { tab.search = if (tab.search == null) "" else null }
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
                MissingItem("Catalog album")
                Entry("Open in a browser") { browser.openWebsite(page) }
                Entry("Open catalog/thread by any identifier") { asking = Ask.IDENTIFIER }
                Entry("Open media (image/video) by url") { asking = Ask.MEDIA }
                Entry("Share (copy the link)") { clipboard.setText(AnnotatedString(page)) }
                MissingItem("View board archive")
                MissingItem("View manually hidden/removed threads")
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
    val cardHeight = (170 + 130 * size / 100).dp
    when (view) {
        CatalogView.LIST ->
            ScrollingList(threads, tab.listState) { CatalogRow(theme, browser, board, it, threads) { onOpen(it) } }
        CatalogView.GRID -> Box(Modifier.fillMaxSize()) {
            LazyVerticalGrid(
                GridCells.Adaptive(cell), Modifier.fillMaxSize().padding(end = 10.dp), tab.gridState,
                PaddingValues(6.dp), verticalArrangement = gap, horizontalArrangement = gap,
            ) {
                items(threads) { CatalogCard(theme, browser, board, it, threads, Modifier.height(cardHeight)) { onOpen(it) } }
            }
            VerticalScrollbar(
                rememberScrollbarAdapter(tab.gridState), Modifier.align(Alignment.CenterEnd).fillMaxHeight(),
            )
        }
        // Compose has no scrollbar for this layout; the mouse wheel works.
        CatalogView.STAGGER -> LazyVerticalStaggeredGrid(
            StaggeredGridCells.Adaptive(cell), Modifier.fillMaxSize(), tab.staggeredState,
            contentPadding = PaddingValues(6.dp), verticalItemSpacing = 6.dp, horizontalArrangement = gap,
        ) {
            items(threads) { CatalogCard(theme, browser, board, it, threads, Modifier) { onOpen(it) } }
        }
    }
}

/** Right pane: tabs, and the thread of the chosen one. */
@Composable
fun ThreadPane(theme: KurobaTheme, browser: Browser, modifier: Modifier) {
    Column(modifier.fillMaxHeight()) {
        val tab = browser.activeTab
        if (tab == null) {
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                Text("Choose a thread from the catalog", color = Color(theme.textHint))
            }
            return@Column
        }
        TabStrip(theme, browser, tab)
        PaneBar(theme, "/${tab.board.code}/  ${tab.title}", "${tab.posts.items.size} posts") {
            IconAction("reload", "Refresh this thread", Color(theme.textPrimary)) { browser.reloadThread(tab) }
        }
        key(tab) {
            Box(Modifier.fillMaxSize()) {
                Column {
                    Content(theme, browser, tab.posts, { browser.reloadThread(tab) }) {
                        ScrollingList(tab.posts.items, tab.listState) { ThreadPost(theme, browser, tab, it) }
                    }
                }
                if (tab.popups.isNotEmpty()) QuotePopup(theme, browser, tab)
            }
            LaunchedEffect(tab.goTo, tab.posts.items) {
                val wanted = tab.goTo ?: return@LaunchedEffect
                val position = tab.posts.items.indexOfFirst { it.number == wanted }
                if (position >= 0) {
                    tab.listState.scrollToItem(position)
                    tab.highlighted = wanted
                    tab.goTo = null
                }
            }
        }
    }
}

@Composable
private fun TabStrip(theme: KurobaTheme, browser: Browser, active: ThreadTab) {
    val state = rememberLazyListState()
    LaunchedEffect(active) { state.animateScrollToItem(browser.tabs.indexOf(active).coerceAtLeast(0)) }
    LazyRow(Modifier.fillMaxWidth().background(Color(theme.backSecondary)), state) {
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
            LazyColumn(Modifier.weight(1f, fill = false)) {
                items(shown) {
                    ThreadPost(theme, browser, tab, it)
                    Divider()
                }
            }
        }
    }
}

@Composable
private fun PaneBar(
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
        if (onBack != null) IconAction("back", "Back to the list of boards", Color(theme.textPrimary), onClick = onBack)
        Column(Modifier.weight(1f).heightIn(min = 40.dp), verticalArrangement = Arrangement.Center) {
            Text(title, maxLines = 1, overflow = TextOverflow.Ellipsis)
            if (subtitle != null) Text(subtitle, color = Color(theme.textHint), fontSize = 12.sp)
        }
        actions()
    }
}

@Composable
private fun <T> Content(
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
                TextButton(onClick = { browser.passCheck(url, retry) }) { Text("Open browser check") }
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
private fun <T> ScrollingList(
    items: List<T>,
    state: LazyListState = rememberLazyListState(),
    row: @Composable (T) -> Unit,
) {
    Box(Modifier.fillMaxSize()) {
        LazyColumn(Modifier.fillMaxSize().padding(end = 10.dp), state) {
            items(items) { item ->
                row(item)
                Divider()
            }
        }
        VerticalScrollbar(rememberScrollbarAdapter(state), Modifier.align(Alignment.CenterEnd).fillMaxHeight())
    }
}
