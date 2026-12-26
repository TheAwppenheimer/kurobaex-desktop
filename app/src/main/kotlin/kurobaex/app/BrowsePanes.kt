package kurobaex.app

import androidx.compose.foundation.Image
import androidx.compose.foundation.VerticalScrollbar
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollbarAdapter
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material.CircularProgressIndicator
import androidx.compose.material.Divider
import androidx.compose.material.OutlinedTextField
import androidx.compose.material.Text
import androidx.compose.material.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kurobaex.core.KurobaTheme
import kurobaex.sites.Post
import kurobaex.sites.SpanKind
import kurobaex.sites.commentSpans
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

private val timeFormat = DateTimeFormatter.ofPattern("d MMM yyyy HH:mm").withZone(ZoneId.systemDefault())

/** Left pane: the board list, or the catalog of the chosen board. */
@Composable
fun CatalogPane(theme: KurobaTheme, browser: Browser, modifier: Modifier) {
    Column(modifier.fillMaxHeight()) {
        val board = browser.board
        if (board == null) {
            var search by remember { mutableStateOf("") }
            PaneBar(theme, "4chan boards", "Reload", browser::loadBoards)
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
            PaneBar(theme, "/${board.code}/  ${board.title}", "Back to boards", browser::closeBoard)
            Content(theme, browser, browser.catalog, { browser.openBoard(board) }) {
                key(board.code) {
                    ScrollingList(browser.catalog.items) { post ->
                        PostRow(theme, browser, post, browser.catalog.items, inCatalog = true) { browser.openThread(post.number) }
                    }
                }
            }
        }
    }
}

/** Right pane: the open thread. */
@Composable
fun ThreadPane(theme: KurobaTheme, browser: Browser, modifier: Modifier) {
    Column(modifier.fillMaxHeight()) {
        val number = browser.thread
        if (number == null) {
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                Text("Choose a thread from the catalog", color = Color(theme.textHint))
            }
        } else {
            PaneBar(theme, "Thread No.$number", null) {}
            Content(theme, browser, browser.posts, browser::reloadThread) {
                key(number) {
                    ScrollingList(browser.posts.items) { post ->
                        SelectionContainer { PostRow(theme, browser, post, browser.posts.items, inCatalog = false, onClick = null) }
                    }
                }
            }
        }
    }
}

@Composable
private fun PaneBar(theme: KurobaTheme, title: String, action: String?, onAction: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().background(Color(theme.primary)).padding(horizontal = 12.dp, vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(title, Modifier.weight(1f).padding(vertical = 10.dp), maxLines = 1, overflow = TextOverflow.Ellipsis)
        if (action != null) TextButton(onClick = onAction) { Text(action) }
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
private fun <T> ScrollingList(items: List<T>, row: @Composable (T) -> Unit) {
    val state = rememberLazyListState()
    Box(Modifier.fillMaxSize()) {
        LazyColumn(Modifier.fillMaxSize().padding(end = 10.dp), state) {
            items(items) { item ->
                row(item)
                Divider()
            }
        }
        VerticalScrollbar(
            rememberScrollbarAdapter(state),
            Modifier.align(Alignment.CenterEnd).fillMaxHeight(),
        )
    }
}

@Composable
private fun PostRow(
    theme: KurobaTheme,
    browser: Browser,
    post: Post,
    all: List<Post>,
    inCatalog: Boolean,
    onClick: (() -> Unit)?,
) {
    val base = Modifier.fillMaxWidth()
    Row(
        (if (onClick != null) base.clickable(onClick = onClick) else base).padding(10.dp),
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        post.image?.let { image ->
            Thumbnail(browser, image.thumbnailUrl) {
                val images = all.mapNotNull { it.image }
                // Compared by identity, because two posts can hold the same file.
                browser.viewer = ViewerState(images, images.indexOfFirst { it === image }.coerceAtLeast(0))
            }
        }
        Column(Modifier.weight(1f)) {
            post.subject?.let { Text(it, color = Color(theme.accent), fontWeight = FontWeight.Bold) }
            val details = buildString {
                append(post.name ?: "Anonymous")
                append("  No.${post.number}  ")
                append(timeFormat.format(Instant.ofEpochSecond(post.unixSeconds)))
                if (inCatalog) append("  R: ${post.replies}  I: ${post.imageCount}")
                if (post.sticky) append("  Sticky")
                if (post.closed) append("  Closed")
            }
            Text(details, color = Color(theme.textHint), fontSize = 12.sp)
            val comment = remember(post, theme) { styled(theme, post.commentHtml) }
            Text(comment, maxLines = if (inCatalog) 5 else Int.MAX_VALUE, overflow = TextOverflow.Ellipsis)
        }
    }
}

@Composable
private fun Thumbnail(browser: Browser, url: String, onClick: () -> Unit) {
    val bitmap by produceState<ImageBitmap?>(null, url) {
        value = null
        value = browser.thumbnail(url)
    }
    Box(Modifier.size(100.dp).clickable(onClick = onClick)) {
        bitmap?.let { Image(it, contentDescription = "Thumbnail", modifier = Modifier.fillMaxSize()) }
    }
}

private fun styled(theme: KurobaTheme, html: String?): AnnotatedString = buildAnnotatedString {
    commentSpans(html).forEach { span ->
        val style = when (span.kind) {
            SpanKind.PLAIN -> SpanStyle()
            SpanKind.QUOTE -> SpanStyle(color = Color(0xFFAB4D63))
            SpanKind.LINK -> SpanStyle(color = Color(0xFFAB4D7E), textDecoration = TextDecoration.Underline)
            // Black on black until the text is selected with the mouse.
            SpanKind.SPOILER -> SpanStyle(color = Color.Black, background = Color.Black)
        }
        withStyle(style) { append(span.text) }
    }
}
