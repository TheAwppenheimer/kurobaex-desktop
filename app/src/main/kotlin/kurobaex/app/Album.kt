package kurobaex.app

import androidx.compose.foundation.ContextMenuArea
import androidx.compose.foundation.ContextMenuItem
import androidx.compose.foundation.Image
import androidx.compose.foundation.VerticalScrollbar
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.itemsIndexed
import androidx.compose.foundation.lazy.staggeredgrid.LazyStaggeredGridState
import androidx.compose.foundation.lazy.staggeredgrid.LazyVerticalStaggeredGrid
import androidx.compose.foundation.lazy.staggeredgrid.StaggeredGridCells
import androidx.compose.foundation.lazy.staggeredgrid.itemsIndexed
import androidx.compose.foundation.rememberScrollbarAdapter
import androidx.compose.material.DropdownMenu
import androidx.compose.material.DropdownMenuItem
import androidx.compose.material.RadioButton
import androidx.compose.material.Text
import androidx.compose.material.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kurobaex.core.KurobaTheme
import kurobaex.sites.Board
import kurobaex.sites.Post

/** An open album. Files are known by their address, so new posts do not move the selection. */
class AlbumState {
    val gridState = LazyGridState()
    val staggeredState = LazyStaggeredGridState()

    /** The files chosen for download, or null when nothing is being chosen. */
    var selected by mutableStateOf<Set<String>?>(null)

    /** True once something was downloaded from here, until the line about it is clicked away. */
    var showProgress by mutableStateOf(false)
}

/** All files of these posts, without those of hidden posts. */
fun mediaItems(browser: Browser, board: Board, tab: ThreadTab?, posts: List<Post>): List<MediaItem> =
    posts.withIndex().flatMap { (place, post) ->
        if (browser.isHidden(post.owner ?: board, tab, post)) emptyList() else post.images.map { MediaItem(it, post.owner ?: board, post.number, place, post.thread.takeIf { thread -> thread > 0 }) }
    }

/** Every picture and video of a thread or a catalog. [tab] is null for a catalog. */
@Composable
fun Album(theme: KurobaTheme, browser: Browser, state: AlbumState, board: Board, tab: ThreadTab?, posts: List<Post>, title: String, onClose: () -> Unit) {
    val options = browser.options
    val tint = Color(theme.textPrimary)
    val files = mediaItems(browser, board, tab, posts)
    val selected = state.selected
    var menu by remember { mutableStateOf(false) }
    var columnsMenu by remember { mutableStateOf(false) }

    fun download(chosen: List<MediaItem>) {
        browser.save(chosen)
        state.showProgress = true
        state.selected = null
    }

    if (selected != null) {
        PaneBar(theme, "Select images (${selected.size} / ${files.size})", onBack = { state.selected = null }) {
            TextButton(onClick = {
                state.selected = if (selected.size < files.size) files.map { it.image.imageUrl }.toSet() else emptySet()
            }) { Text(if (selected.size < files.size) "Select all" else "Select none") }
            val chosen = files.filter { it.image.imageUrl in selected }
            IconAction("settings", "Download the selected files (show options)", tint, enabled = chosen.isNotEmpty()) {
                browser.saveDialog = chosen
                state.showProgress = true
                state.selected = null
            }
            IconAction("download", "Download the selected files", tint, enabled = chosen.isNotEmpty()) { download(chosen) }
        }
    } else {
        PaneBar(theme, title, if (files.size == 1) "1 file" else "${files.size} files", onBack = onClose) {
            IconAction("download", "Choose files to download", tint) {
                state.selected = files.map { it.image.imageUrl }.filter { browser.downloads.byUrl[it] == null }.toSet()
            }
            Box {
                IconAction("more", "More", tint) { menu = true }
                DropdownMenu(menu, { menu = false }) {
                    OptionItem("Grid mode", options.albumGrid)
                    OptionItem("Show image details", options.albumDetails)
                    DropdownMenuItem(onClick = {
                        menu = false
                        columnsMenu = true
                    }) { Text("Album columns count", fontSize = 14.sp) }
                }
                DropdownMenu(columnsMenu, { columnsMenu = false }) {
                    options.albumColumns.range.filter { it != 1 }.forEach { count ->
                        DropdownMenuItem(onClick = {
                            options.albumColumns.value = count
                            columnsMenu = false
                        }) {
                            RadioButton(count == options.albumColumns.value, onClick = null)
                            Text(if (count == 0) "Auto" else "$count", Modifier.padding(start = 10.dp), fontSize = 14.sp)
                        }
                    }
                }
            }
        }
    }
    browser.downloads.summary?.takeIf { state.showProgress }?.let {
        Text(it, Modifier.fillMaxWidth().clickable { state.showProgress = false }.padding(8.dp), color = Color(theme.textSecondary), fontSize = 13.sp)
    }
    if (files.isEmpty()) Text("No images here.", Modifier.padding(16.dp), color = Color(theme.textHint))

    // The album follows the viewer, so closing it lands on the right picture.
    val viewer = browser.viewer
    val opened = remember(viewer) { viewer?.index }
    LaunchedEffect(viewer, viewer?.index) {
        if (viewer == null || viewer.tab != tab || viewer.index == opened) return@LaunchedEffect
        val shown = viewer.items[viewer.index]
        val place = files.indexOfFirst { it.post == shown.post && it.image.imageUrl == shown.image.imageUrl }
        if (place >= 0) if (options.albumGrid.on) state.gridState.scrollToItem(place) else state.staggeredState.scrollToItem(place)
    }

    val tile: @Composable (Int, MediaItem) -> Unit = { index, item ->
        val number = item.post ?: 0L
        fun toggle() {
            val now = state.selected.orEmpty()
            val file = item.image.imageUrl
            state.selected = if (file in now) now - file else now + file
        }
        ContextMenuArea(items = {
            listOf(
                ContextMenuItem(if (tab != null) "Go to post" else "Open the thread") {
                    if (tab != null) tab.goTo = number else browser.openThread(item.board ?: board, number)
                },
                ContextMenuItem("Select", ::toggle),
                ContextMenuItem("Download file") { download(listOf(item)) },
                ContextMenuItem("Download file (show options)") { browser.saveDialog = listOf(item) },
            )
        }) {
            AlbumTile(theme, browser, item, posts[item.place!!].subject, state, selected) {
                if (state.selected != null) toggle() else browser.showMedia(files, index, tab)
            }
        }
    }
    val columns = options.albumColumns.value
    val cell = (options.thumbnails.value * 0.9f).dp
    val gap = Arrangement.spacedBy(4.dp)
    Box(Modifier.fillMaxSize()) {
        if (options.albumGrid.on) {
            LazyVerticalGrid(
                if (columns == 0) GridCells.Adaptive(cell) else GridCells.Fixed(columns),
                Modifier.fillMaxSize().padding(end = 10.dp).dragToScroll(state.gridState), state.gridState,
                PaddingValues(4.dp), verticalArrangement = gap, horizontalArrangement = gap,
            ) { itemsIndexed(files) { index, item -> tile(index, item) } }
            VerticalScrollbar(rememberScrollbarAdapter(state.gridState), Modifier.align(Alignment.CenterEnd).fillMaxHeight())
        } else {
            LazyVerticalStaggeredGrid(
                if (columns == 0) StaggeredGridCells.Adaptive(cell) else StaggeredGridCells.Fixed(columns),
                Modifier.fillMaxSize().dragToScroll(state.staggeredState), state.staggeredState,
                contentPadding = PaddingValues(4.dp), verticalItemSpacing = 4.dp, horizontalArrangement = gap,
            ) { itemsIndexed(files) { index, item -> tile(index, item) } }
        }
    }
}

@Composable
private fun AlbumTile(
    theme: KurobaTheme,
    browser: Browser,
    item: MediaItem,
    subject: String?,
    state: AlbumState,
    selected: Set<String>?,
    onClick: () -> Unit,
) {
    val image = item.image
    val isSelected = selected != null && image.imageUrl in selected
    val grid = browser.options.albumGrid.on
    // Very long or wide pictures are kept to a shape that still fits.
    val shape = if (grid || image.width <= 0 || image.height <= 0) 1f else (image.width.toFloat() / image.height).coerceIn(0.4f, 2.5f)
    val bitmap by produceState<ImageBitmap?>(null, image.thumbnailUrl) { value = browser.thumbnail(image.thumbnailUrl) }
    Box(
        Modifier.fillMaxWidth().aspectRatio(shape).background(Color(theme.backSecondary))
            .then(if (isSelected) Modifier.border(3.dp, Color(theme.accent)).padding(6.dp) else Modifier)
            .clickable(onClick = onClick),
    ) {
        bitmap?.let {
            Image(it, "Thumbnail", Modifier.fillMaxSize().alpha(if (selected != null && !isSelected) 0.4f else 1f), contentScale = ContentScale.Crop)
        }
        browser.downloads.byUrl[image.imageUrl]?.let {
            Text(it.state.title, Modifier.background(Color(0x99000000)).padding(horizontal = 6.dp, vertical = 2.dp), color = Color.White, fontSize = 12.sp)
        }
        if (browser.options.albumDetails.on) {
            Column(Modifier.align(Alignment.BottomCenter).fillMaxWidth().background(Color(0x66000000)).padding(4.dp)) {
                if (subject != null) Text(subject, color = Color.White, fontSize = 11.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                val details = listOfNotNull(
                    image.extension.uppercase(), "${image.width}x${image.height}".takeIf { image.width > 0 },
                    "${image.size / 1024} kB".takeIf { image.size > 0 },
                )
                Text(details.joinToString(" "), color = Color.White, fontSize = 11.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
    }
}
