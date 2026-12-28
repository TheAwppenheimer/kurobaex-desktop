package kurobaex.app

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.Image
import androidx.compose.foundation.VerticalScrollbar
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollbarAdapter
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material.AlertDialog
import androidx.compose.material.DropdownMenu
import androidx.compose.material.DropdownMenuItem
import androidx.compose.material.Icon
import androidx.compose.material.Text
import androidx.compose.material.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.isSecondaryPressed
import androidx.compose.ui.input.pointer.onPointerEvent
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kurobaex.core.KurobaTheme
import kurobaex.sites.boardLabel

private val WIDTH = 380.dp
private val DELETE_SIZE = 24.dp

/** KurobaEx's side panel: search, visited threads and catalogs, and the way to other screens. */
@Composable
fun Drawer(
    theme: KurobaTheme,
    browser: Browser,
    onBrowse: () -> Unit,
    onToggleTheme: () -> Unit,
    onClose: () -> Unit,
) {
    val history = browser.history
    var search by remember { mutableStateOf("") }
    var selected by remember { mutableStateOf(emptySet<Pair<String, Long>>()) }
    val chosen = history.entries.filter { (it.board to it.thread) in selected }

    fun open(entry: HistoryEntity) {
        search = ""
        onBrowse()
        browser.openHistory(entry)
        onClose()
    }

    Box(Modifier.fillMaxSize().background(Color(0x80000000)).combinedClick(onClick = onClose))
    Column(
        Modifier.width(WIDTH).fillMaxHeight().background(Color(theme.back))
            // Keeps clicks inside the panel from reaching the screen underneath.
            .clickable(remember { MutableInteractionSource() }, indication = null) {},
    ) {
        if (chosen.isEmpty()) {
            Header(theme, browser, search, { search = it }, onToggleTheme)
        } else {
            Row(
                Modifier.fillMaxWidth().background(Color(theme.primary)).height(52.dp).padding(horizontal = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text("${chosen.size} selected", Modifier.weight(1f))
                IconAction("pin", "Pin or unpin selected", Color(theme.textPrimary)) {
                    history.togglePin(chosen)
                    selected = emptySet()
                }
                IconAction("clear", "Delete selected", Color(theme.textPrimary)) {
                    browser.deleteHistory(chosen)
                    selected = emptySet()
                }
                TextButton(onClick = { selected = emptySet() }) { Text("Done") }
            }
        }

        val options = browser.options
        val visible = drawerEntries(browser)
        val shown = visible.filter {
            it.title.contains(search.trim(), true) || boardLabel(it.board).contains(search.trim(), true)
        }
        when {
            visible.isEmpty() && !options.drawerHistory.on -> Message(theme, "Navigation history is turned off in the menu above.")
            visible.isEmpty() ->
                Message(theme, "Navigation history is empty.\n\nOpen a board or a thread to add it here.")
            shown.isEmpty() -> Message(theme, "Nothing found for \"${search.trim()}\"")
            else -> HistoryItems(theme, browser, shown, selected, ::open) { entry ->
                val id = entry.board to entry.thread
                selected = if (id in selected) selected - id else selected + id
            }
        }
    }
}

/** Bookmarked threads can be shown without tracking history, and the other way round. */
private fun drawerEntries(browser: Browser): List<HistoryEntity> {
    val history = browser.history.entries
    val bookmarked = browser.bookmarks.all.map { it.board to it.thread }.toSet()
    fun HistoryEntity.isBookmark() = (board to thread) in bookmarked
    if (!browser.options.drawerBookmarks.on) {
        return if (browser.options.drawerHistory.on) history.filterNot { it.isBookmark() } else emptyList()
    }
    val visited = if (browser.options.drawerHistory.on) history else history.filter { it.isBookmark() }
    val known = visited.map { it.board to it.thread }.toSet()
    return visited + browser.bookmarks.all.filter { (it.board to it.thread) !in known }
        .map { HistoryEntity(it.board, it.thread, it.title, it.thumbnail, pinned = false, position = 0) }
}

@OptIn(ExperimentalFoundationApi::class)
private fun Modifier.combinedClick(onLong: (() -> Unit)? = null, onClick: () -> Unit) =
    combinedClickable(onLongClick = onLong, onClick = onClick)

@Composable
private fun Header(
    theme: KurobaTheme,
    browser: Browser,
    search: String,
    onSearch: (String) -> Unit,
    onToggleTheme: () -> Unit,
) {
    val tint = if (theme.isLight) Color.Black else Color.White
    var menu by remember { mutableStateOf(false) }
    var askClear by remember { mutableStateOf(false) }
    val options = browser.options

    Row(
        Modifier.fillMaxWidth().background(Color(theme.primary)).height(52.dp).padding(horizontal = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(icon("search"), null, Modifier.padding(horizontal = 6.dp).size(20.dp), tint = tint.copy(alpha = 0.7f))
        Box(Modifier.weight(1f)) {
            if (search.isEmpty()) Text("Search", color = tint.copy(alpha = 0.5f))
            BasicTextField(
                search, onSearch, Modifier.fillMaxWidth(), singleLine = true,
                textStyle = TextStyle(tint, 16.sp), cursorBrush = SolidColor(Color(theme.accent)),
            )
        }
        if (search.isNotEmpty()) IconAction("clear", "Clear the search", tint) { onSearch("") }
        IconAction(if (theme.isLight) "light" else "dark", "Switch light or dark theme", tint, onClick = onToggleTheme)
        Box {
            IconAction("more", "Options", tint) { menu = true }
            DropdownMenu(menu, { menu = false }) {
                OptionItem("Grid mode", options.drawerGrid)
                OptionItem("Move last accessed thread/catalog to top", options.drawerMoveToTop)
                OptionItem("Display bookmarked threads", options.drawerBookmarks)
                OptionItem("Track and display navigation history", options.drawerHistory)
                OptionItem("Show delete navigation history button", options.drawerDeleteButton)
                OptionItem("Delete bookmark(s) when navigation history deleted", options.bookmarkGoesWithHistory)
                OptionItem("Delete navigation history when bookmark(s) deleted", options.historyGoesWithBookmark)
                OptionItem("Restore last visited catalog upon app start", options.restoreCatalog)
                OptionItem("Restore last visited thread upon app start", options.restoreThread)
                DropdownMenuItem(onClick = {
                    menu = false
                    askClear = true
                }) { Text("Clear navigation history", fontSize = 14.sp) }
            }
        }
    }
    if (askClear) {
        AlertDialog(
            onDismissRequest = { askClear = false },
            text = { Text("Clear navigation history?") },
            confirmButton = {
                TextButton(onClick = {
                    browser.history.clear()
                    askClear = false
                }) { Text("Clear") }
            },
            dismissButton = { TextButton(onClick = { askClear = false }) { Text("Do not") } },
        )
    }
}

@Composable
private fun ColumnScope.Message(theme: KurobaTheme, text: String) {
    Text(
        text, Modifier.fillMaxWidth().weight(1f).padding(16.dp),
        color = Color(theme.textSecondary), textAlign = TextAlign.Center,
    )
}

@Composable
private fun ColumnScope.HistoryItems(
    theme: KurobaTheme,
    browser: Browser,
    entries: List<HistoryEntity>,
    selected: Set<Pair<String, Long>>,
    onOpen: (HistoryEntity) -> Unit,
    onSelect: (HistoryEntity) -> Unit,
) {
    Box(Modifier.weight(1f).fillMaxWidth()) {
        val end = Modifier.align(Alignment.CenterEnd).fillMaxHeight()
        if (browser.options.drawerGrid.on) {
            val state = rememberLazyGridState()
            LazyVerticalGrid(GridCells.Fixed(3), Modifier.fillMaxSize().padding(end = 8.dp).dragToScroll(state), state) {
                items(entries, key = { "${it.board}/${it.thread}" }) { entry ->
                    HistoryEntry(theme, browser, entry, selected, onOpen, onSelect) {
                        Column(Modifier.fillMaxWidth().padding(2.dp)) {
                            Picture(theme, browser, entry, Modifier.fillMaxWidth().height(104.dp))
                            browser.bookmarks.find(entry.board, entry.thread)?.let {
                                Text(bookmarkCount(theme, it), Modifier.fillMaxWidth(), fontSize = 12.sp, textAlign = TextAlign.Center)
                            }
                            Text(
                                entry.title, Modifier.fillMaxWidth(), maxLines = 4, fontSize = 12.sp, lineHeight = 15.sp,
                                overflow = TextOverflow.Ellipsis, textAlign = TextAlign.Center,
                            )
                        }
                    }
                }
            }
            VerticalScrollbar(rememberScrollbarAdapter(state), end)
        } else {
            val state = rememberLazyListState()
            LazyColumn(Modifier.fillMaxSize().padding(end = 8.dp).dragToScroll(state), state) {
                items(entries, key = { "${it.board}/${it.thread}" }) { entry ->
                    HistoryEntry(theme, browser, entry, selected, onOpen, onSelect) {
                        Row(Modifier.fillMaxWidth().padding(2.dp), verticalAlignment = Alignment.CenterVertically) {
                            Picture(theme, browser, entry, Modifier.size(72.dp).clip(CircleShape))
                            Text(
                                entry.title, Modifier.weight(1f).padding(horizontal = 8.dp), maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                            browser.bookmarks.find(entry.board, entry.thread)?.let { Text(bookmarkCount(theme, it), fontSize = 13.sp) }
                        }
                    }
                }
            }
            VerticalScrollbar(rememberScrollbarAdapter(state), end)
        }
    }
}

/** Click opens, a right-click or long press shows the menu, as a long press does in KurobaEx. */
@OptIn(ExperimentalComposeUiApi::class)
@Composable
private fun HistoryEntry(
    theme: KurobaTheme,
    browser: Browser,
    entry: HistoryEntity,
    selected: Set<Pair<String, Long>>,
    onOpen: (HistoryEntity) -> Unit,
    onSelect: (HistoryEntity) -> Unit,
    content: @Composable () -> Unit,
) {
    var menu by remember { mutableStateOf(false) }
    val isSelected = (entry.board to entry.thread) in selected
    Box(
        Modifier
            .onPointerEvent(PointerEventType.Press) { if (it.buttons.isSecondaryPressed) menu = true }
            .combinedClick(onLong = { menu = true }) { if (selected.isEmpty()) onOpen(entry) else onSelect(entry) }
            .then(if (isSelected) Modifier.border(2.dp, Color(theme.accent)) else Modifier),
    ) {
        content()
        if (selected.isEmpty() && browser.options.drawerDeleteButton.on) {
            IconAction(
                "clear", "Delete ${entry.title}", Color.White,
                Modifier.size(DELETE_SIZE).background(Color(0x50000000), CircleShape), size = DELETE_SIZE,
            ) { browser.deleteHistory(listOf(entry)) }
        }
        if (entry.pinned) {
            Icon(icon("pin"), "Pinned", Modifier.align(Alignment.TopEnd).size(18.dp), tint = Color(theme.accent))
        }
        DropdownMenu(menu, { menu = false }) {
            fun act(action: () -> Unit) = {
                menu = false
                action()
            }
            DropdownMenuItem(onClick = act { onSelect(entry) }) { Text("Select") }
            DropdownMenuItem(onClick = act { browser.history.togglePin(listOf(entry)) }) { Text("Pin/unpin") }
            if (entry.thread != 0L) {
                DropdownMenuItem(onClick = act {
                    browser.toggleBookmark(entry.board, entry.thread, entry.title, entry.thumbnail, null)
                }) { Text("Bookmark/unbookmark") }
            }
            DropdownMenuItem(onClick = act { browser.deleteHistory(listOf(entry)) }) { Text("Delete") }
        }
    }
}

@Composable
private fun Picture(theme: KurobaTheme, browser: Browser, entry: HistoryEntity, modifier: Modifier) {
    val url = entry.thumbnail
    val bitmap by produceState<ImageBitmap?>(null, url) { value = url?.let { browser.thumbnail(it) } }
    Box(modifier.background(Color(theme.backSecondary)), contentAlignment = Alignment.Center) {
        val image = bitmap
        if (image != null) {
            Image(image, null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
        } else {
            Text(boardLabel(entry.board), color = Color(theme.accent), maxLines = 1)
        }
    }
}
