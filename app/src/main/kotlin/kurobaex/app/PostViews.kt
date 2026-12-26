package kurobaex.app

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.LinkAnnotation
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextLinkStyles
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withLink
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kurobaex.core.KurobaTheme
import kurobaex.sites.Board
import kurobaex.sites.LinkTarget
import kurobaex.sites.Post
import kurobaex.sites.PostLink
import kurobaex.sites.Span
import kurobaex.sites.SpanKind
import kurobaex.sites.ThreadLink
import kurobaex.sites.commentSpans
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

private val timeFormat = DateTimeFormatter.ofPattern("d MMM yyyy HH:mm").withZone(ZoneId.systemDefault())

/** A thread in the catalog's list view. */
@Composable
fun CatalogRow(theme: KurobaTheme, browser: Browser, board: Board, post: Post, all: List<Post>, onClick: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().clickable(onClick = onClick).padding(10.dp).seenThread(browser, board, post),
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        PostThumbnail(browser, board, null, post, all, thumbnailSize(browser, post))
        Column(Modifier.weight(1f)) {
            Subject(theme, post)
            Details(theme, post, inCatalog = true)
            CatalogComment(theme, post, 8)
        }
    }
}

/** A thread in the catalog's grid and staggered views. */
@Composable
fun CatalogCard(
    theme: KurobaTheme,
    browser: Browser,
    board: Board,
    post: Post,
    all: List<Post>,
    modifier: Modifier,
    onClick: () -> Unit,
) {
    Column(modifier.background(Color(theme.backSecondary)).clickable(onClick = onClick).padding(8.dp).seenThread(browser, board, post)) {
        PostThumbnail(browser, board, null, post, all, Modifier.fillMaxWidth().height((130 * browser.options.thumbnails.value / 100).dp))
        Text(
            "R: ${post.replies}  I: ${post.imageCount}" + flags(post),
            Modifier.padding(top = 4.dp), color = Color(theme.textHint), fontSize = 12.sp,
        )
        Subject(theme, post)
        CatalogComment(theme, post, 6)
    }
}

/** How long the mark beside a new post takes to fade once the post is on screen. */
private const val FADE_MS = 4_000

/** A post in a thread or a quote popup, with clickable quotes and links. */
@Composable
fun ThreadPost(theme: KurobaTheme, browser: Browser, tab: ThreadTab, post: Post, isFound: Boolean = false) {
    val marked = tab.highlighted == post.number || isFound
    Row(
        Modifier.fillMaxWidth().height(IntrinsicSize.Min)
            .background(if (marked) Color(theme.postHighlight) else Color.Transparent),
    ) {
        NewMark(theme, browser, tab, post)
        Row(
            Modifier.weight(1f).padding(10.dp).alpha(if (post.deleted) 0.55f else 1f),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            PostThumbnail(browser, tab.board, tab, post, tab.posts.items, thumbnailSize(browser, post))
            Column(Modifier.weight(1f)) {
                SelectionContainer {
                    Column {
                        Subject(theme, post, tab.search)
                        Details(theme, post, inCatalog = false)
                        var revealed by remember(post) { mutableStateOf(emptySet<Int>()) }
                        val text = remember(post, theme, revealed, tab.search) {
                            val spans = commentSpans(post.commentHtml)
                            commentText(
                                theme, spans, tab.number, revealed,
                                onReveal = { revealed = if (it in revealed) revealed - it else revealed + it },
                                onLink = { browser.follow(tab, it) },
                            ).withFound(theme, tab.search)
                        }
                        if (text.isNotEmpty()) Text(text)
                    }
                }
                val replies = tab.replies[post.number].orEmpty()
                if (replies.isNotEmpty()) {
                    Text(
                        if (replies.size == 1) "1 reply" else "${replies.size} replies",
                        Modifier.clickable { tab.showPosts(replies) }.padding(top = 6.dp, bottom = 2.dp),
                        color = Color(theme.textSecondary), fontSize = 13.sp,
                    )
                }
            }
        }
    }
}

/** KurobaEx's coloured line on the left of posts that were not seen before. */
@Composable
private fun NewMark(theme: KurobaTheme, browser: Browser, tab: ThreadTab, post: Post) {
    val strength = remember(post.number) { Animatable(1f) }
    val seen = tab.seenAt[post.number]
    val isNew = browser.options.markUnseen.on && post.number > tab.seenBefore
    LaunchedEffect(seen, isNew) {
        if (seen == null || !isNew) return@LaunchedEffect
        val left = (FADE_MS - (System.currentTimeMillis() - seen)).toInt().coerceIn(0, FADE_MS)
        strength.snapTo(left / FADE_MS.toFloat())
        strength.animateTo(0f, tween(left, easing = LinearEasing))
    }
    Box(Modifier.width(4.dp).fillMaxHeight().alpha(if (isNew) strength.value else 0f).background(Color(theme.postUnseen)))
}

/** Marks the searched text. */
private fun AnnotatedString.withFound(theme: KurobaTheme, search: String?): AnnotatedString {
    val wanted = search?.trim().orEmpty()
    if (wanted.isEmpty()) return this
    val source = this
    return buildAnnotatedString {
        append(source)
        var from = source.text.indexOf(wanted, 0, ignoreCase = true)
        while (from >= 0) {
            addStyle(SpanStyle(background = Color(theme.accent), color = Color.White), from, from + wanted.length)
            from = source.text.indexOf(wanted, from + wanted.length, ignoreCase = true)
        }
    }
}

@Composable
private fun Subject(theme: KurobaTheme, post: Post, search: String? = null) {
    post.subject?.let { Text(AnnotatedString(it).withFound(theme, search), color = Color(theme.postSubject), fontWeight = FontWeight.Bold) }
}

private fun flags(post: Post) = (if (post.sticky) "  Sticky" else "") + (if (post.closed) "  Closed" else "") +
    (if (post.deleted) "  Deleted" else "")

@Composable
private fun Details(theme: KurobaTheme, post: Post, inCatalog: Boolean) {
    val text = buildAnnotatedString {
        withStyle(SpanStyle(color = Color(theme.postName))) { append(post.name ?: "Anonymous") }
        append("  No.${post.number}  ")
        append(timeFormat.format(Instant.ofEpochSecond(post.unixSeconds)))
        if (inCatalog) append("  R: ${post.replies}  I: ${post.imageCount}")
        append(flags(post))
    }
    Text(text, color = Color(theme.textHint), fontSize = 12.sp)
}

@Composable
private fun CatalogComment(theme: KurobaTheme, post: Post, lines: Int) {
    val text = remember(post, theme) { commentText(theme, commentSpans(post.commentHtml), null, emptySet(), {}, null) }
    if (text.isNotEmpty()) Text(text, maxLines = lines, overflow = TextOverflow.Ellipsis)
}

/** With [onLink] left out, the text is coloured but not clickable, so a click opens the thread instead. */
private fun commentText(
    theme: KurobaTheme,
    spans: List<Span>,
    thread: Long?,
    revealed: Set<Int>,
    onReveal: (Int) -> Unit,
    onLink: ((LinkTarget) -> Unit)?,
): AnnotatedString = buildAnnotatedString {
    spans.forEachIndexed { index, span ->
        val target = span.target
        val style = when (span.kind) {
            SpanKind.PLAIN -> SpanStyle()
            SpanKind.GREENTEXT -> SpanStyle(color = Color(theme.postGreentext))
            SpanKind.QUOTE -> SpanStyle(color = Color(theme.postQuote), textDecoration = TextDecoration.Underline)
            SpanKind.DEAD_QUOTE -> SpanStyle(color = Color(theme.postQuote), textDecoration = TextDecoration.LineThrough)
            SpanKind.LINK -> SpanStyle(color = Color(theme.postLink), textDecoration = TextDecoration.Underline)
            SpanKind.SPOILER ->
                SpanStyle(color = if (index in revealed) Color.White else Color.Black, background = Color.Black)
        }
        val suffix = when {
            span.kind != SpanKind.QUOTE -> ""
            target is PostLink && target.post == thread -> " (OP)"
            target is ThreadLink && target.thread != thread -> " \u2192"
            else -> ""
        }
        val action: (() -> Unit)? = when {
            onLink == null -> null
            span.kind == SpanKind.SPOILER -> ({ onReveal(index) })
            target != null -> ({ onLink(target) })
            else -> null
        }
        if (action == null) {
            withStyle(style) { append(span.text + suffix) }
        } else {
            withLink(LinkAnnotation.Clickable("$index", TextLinkStyles(style)) { action() }) { append(span.text + suffix) }
        }
    }
}

/** Threads that were opened before are dimmed in the catalog, as in KurobaEx. */
private fun Modifier.seenThread(browser: Browser, board: Board, post: Post): Modifier {
    val seen = browser.options.markSeenThreads.on && browser.places.find(board.code, post.number) != null
    return if (seen) alpha(0.6f) else this
}

/** The chosen size for the longer side, and the picture's own shape. */
private fun thumbnailSize(browser: Browser, post: Post): Modifier {
    val longest = browser.options.thumbnails.value.toFloat()
    val image = post.image ?: return Modifier
    if (image.width <= 0 || image.height <= 0 || image.spoiler) return Modifier.size(longest.dp)
    val scale = longest / maxOf(image.width, image.height)
    // Very long pictures keep a side that can still be clicked.
    return Modifier.size((image.width * scale).coerceAtLeast(30f).dp, (image.height * scale).coerceAtLeast(30f).dp)
}

@Composable
private fun PostThumbnail(
    browser: Browser,
    board: Board,
    tab: ThreadTab?,
    post: Post,
    all: List<Post>,
    modifier: Modifier,
) {
    val image = post.image ?: return
    val bitmap by produceState<ImageBitmap?>(null, image.thumbnailUrl) {
        value = null
        value = browser.thumbnail(image.thumbnailUrl)
    }
    Box(
        modifier.clickable {
            val files = all.withIndex().mapNotNull { (place, other) ->
                other.image?.let { MediaItem(it, board, other.number, place) }
            }
            // Compared by identity, because two posts can hold the same file.
            browser.showMedia(files, files.indexOfFirst { it.image === image }.coerceAtLeast(0), tab)
        },
    ) {
        bitmap?.let { Image(it, contentDescription = "Thumbnail", modifier = Modifier.fillMaxSize()) }
    }
}
