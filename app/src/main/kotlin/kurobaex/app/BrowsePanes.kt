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
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.lazy.staggeredgrid.LazyVerticalStaggeredGrid
import androidx.compose.foundation.lazy.staggeredgrid.StaggeredGridCells
import androidx.compose.foundation.lazy.staggeredgrid.items
import androidx.compose.foundation.rememberScrollbarAdapter
import androidx.compose.material.CircularProgressIndicator
import androidx.compose.material.Divider
import androidx.compose.material.OutlinedTextField
import androidx.compose.material.Text
import androidx.compose.material.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.isTertiaryPressed
import androidx.compose.ui.input.pointer.onPointerEvent
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import kurobaex.core.KurobaTheme
import kurobaex.sites.Post

/** The three catalog layouts KurobaEx has. */
enum class CatalogView(val title: String) { LIST("List"), GRID("Grid"), STAGGER("Staggered") }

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
        val board = browser.board
        if (board == null) {
            var search by remember { mutableStateOf("") }
            PaneBar(theme, "4chan boards") { TextButton(onClick = browser::loadBoards) { Text("Reload") } }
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
        } else {
            PaneBar(theme, "/${board.code}/  ${board.title}") {
                val next = CatalogView.entries[(view.ordinal + 1) % CatalogView.entries.size]
                TextButton(onClick = { onView(next) }) { Text("View: ${view.title}") }
                TextButton(onClick = browser::closeBoard) { Text("Boards") }
            }
            Content(theme, browser, browser.catalog, { browser.openBoard(board) }) {
                key(board.code) {
                    Catalog(theme, browser, view) { browser.openThread(board, it.number) }
                }
            }
        }
    }
}

@Composable
private fun Catalog(theme: KurobaTheme, browser: Browser, view: CatalogView, onOpen: (Post) -> Unit) {
    val threads = browser.catalog.items
    val gap = Arrangement.spacedBy(6.dp)
    when (view) {
        CatalogView.LIST -> ScrollingList(threads) { CatalogRow(theme, browser, it, threads) { onOpen(it) } }
        CatalogView.GRID -> Box(Modifier.fillMaxSize()) {
            val state = rememberLazyGridState()
            LazyVerticalGrid(
                GridCells.Adaptive(160.dp), Modifier.fillMaxSize().padding(end = 10.dp), state,
                PaddingValues(6.dp), verticalArrangement = gap, horizontalArrangement = gap,
            ) {
                items(threads) { CatalogCard(theme, browser, it, threads, Modifier.height(300.dp)) { onOpen(it) } }
            }
            VerticalScrollbar(rememberScrollbarAdapter(state), Modifier.align(Alignment.CenterEnd).fillMaxHeight())
        }
        // Compose has no scrollbar for this layout; the mouse wheel works.
        CatalogView.STAGGER -> LazyVerticalStaggeredGrid(
            StaggeredGridCells.Adaptive(160.dp), Modifier.fillMaxSize(),
            contentPadding = PaddingValues(6.dp), verticalItemSpacing = 6.dp, horizontalArrangement = gap,
        ) {
            items(threads) { CatalogCard(theme, browser, it, threads, Modifier) { onOpen(it) } }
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
        PaneBar(theme, "/${tab.board.code}/  ${tab.title}") {
            Text("${tab.posts.items.size} posts", Modifier.padding(horizontal = 8.dp), color = Color(theme.textHint))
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

@OptIn(ExperimentalComposeUiApi::class)
@Composable
private fun TabStrip(theme: KurobaTheme, browser: Browser, active: ThreadTab) {
    val state = rememberLazyListState()
    LaunchedEffect(active) { state.animateScrollToItem(browser.tabs.indexOf(active).coerceAtLeast(0)) }
    LazyRow(Modifier.fillMaxWidth().background(Color(theme.backSecondary)), state) {
        items(browser.tabs) { tab ->
            Row(
                Modifier.background(Color(if (tab == active) theme.primary else theme.backSecondary))
                    .clickable { browser.activate(tab) }
                    .onPointerEvent(PointerEventType.Press) { if (it.buttons.isTertiaryPressed) browser.closeTab(tab) },
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    tab.title, Modifier.widthIn(max = 170.dp).padding(start = 12.dp),
                    color = Color(if (tab == active) theme.accent else theme.textSecondary),
                    maxLines = 1, overflow = TextOverflow.Ellipsis,
                )
                Text(
                    "\u00D7", Modifier.clickable { browser.closeTab(tab) }.padding(horizontal = 10.dp, vertical = 8.dp),
                    color = Color(theme.textHint),
                )
            }
        }
    }
}

/** Shows quoted posts or replies over the thread. Quotes inside it open further popups. */
@Composable
private fun QuotePopup(theme: KurobaTheme, browser: Browser, tab: ThreadTab) {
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
private fun PaneBar(theme: KurobaTheme, title: String, actions: @Composable () -> Unit) {
    Row(
        Modifier.fillMaxWidth().background(Color(theme.primary)).padding(horizontal = 12.dp, vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(title, Modifier.weight(1f).padding(vertical = 10.dp), maxLines = 1, overflow = TextOverflow.Ellipsis)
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
