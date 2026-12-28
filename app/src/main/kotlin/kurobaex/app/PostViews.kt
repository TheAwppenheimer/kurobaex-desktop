package kurobaex.app

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.ContextMenuArea
import androidx.compose.foundation.ContextMenuDataProvider
import androidx.compose.foundation.ContextMenuItem
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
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
import androidx.compose.ui.Alignment
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.LinkAnnotation
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextLinkStyles
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withLink
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kurobaex.core.KurobaTheme
import kurobaex.sites.Archive
import kurobaex.sites.Board
import kurobaex.sites.Chan4
import kurobaex.sites.Chan4Posting
import kurobaex.sites.LinkTarget
import kurobaex.sites.Post
import kurobaex.sites.PostHide
import kurobaex.sites.PostImage
import kurobaex.sites.FilterPart
import kurobaex.sites.Poster
import kurobaex.sites.PostLink
import kurobaex.sites.Sites
import kurobaex.sites.Span
import kurobaex.sites.SpanKind
import kurobaex.sites.ThreadLink
import kurobaex.sites.WebLink
import kurobaex.sites.replyChain
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlin.math.abs

private val timeFormat = DateTimeFormatter.ofPattern("d MMM yyyy HH:mm").withZone(ZoneId.systemDefault())

/** The right-click menu of a thread in the catalog. */
@Composable
fun ThreadMenu(browser: Browser, place: Board, post: Post, content: @Composable () -> Unit) {
    val board = post.owner ?: place
    val clipboard = LocalClipboardManager.current
    val page = board.chan.threadPage(board.code, post.number)
    val key = board.key
    ContextMenuArea(
        items = {
            val marked = browser.bookmarks.find(key, post.number) != null
            listOfNotNull(
                ContextMenuItem(if (marked) "Remove the bookmark" else "Bookmark") {
                    browser.toggleBookmark(key, post.number, threadTitle(post), post.image?.thumbnailUrl, post)
                },
                if (browser.isHidden(board, null, post)) {
                    ContextMenuItem("Show again") { browser.restoreThread(board, post) }
                } else {
                    ContextMenuItem("Hide") {
                        browser.hides.put(key, post.number, post.number, PostHide(onlyHide = true, withReplies = false))
                    }
                },
                ContextMenuItem("Remove") {
                    browser.hides.put(key, post.number, post.number, PostHide(onlyHide = false, withReplies = false))
                },
                ContextMenuItem("Open in archive") { browser.askArchive(ArchiveWish(board, post.number)) }
                    .takeIf { Sites.archivesOf(board).isNotEmpty() },
                ContextMenuItem("Open in a browser") { browser.openWebsite(page) },
                ContextMenuItem("Copy the link") { clipboard.setText(AnnotatedString(page)) },
            )
        },
        content = content,
    )
}

/** The right-click menu of a post. Over selected text it also offers to copy that. */
@Composable
private fun PostMenu(browser: Browser, tab: ThreadTab, post: Post, isMine: Boolean, content: @Composable () -> Unit) {
    val clipboard = LocalClipboardManager.current
    ContextMenuDataProvider(
        items = {
            listOfNotNull(
                ContextMenuItem(if (isMine) "Unmark as my post" else "Mark as my post") {
                    browser.bookmarks.toggleMine(tab.board.key, tab.number, post.number)
                },
                // The first post is hidden from the catalog, together with its thread.
                ContextMenuItem("Quote") { browser.quote(tab, post, withText = false) }.takeIf { browser.canPost(tab.board) },
                ContextMenuItem("Quote text") { browser.quote(tab, post, withText = true) }.takeIf { browser.canPost(tab.board) },
                ContextMenuItem("Delete my post") { browser.deletePost(tab, post.number, onlyFile = false) }.takeIf { isMine && browser.posting.canDelete(tab.board, post.number) },
                ContextMenuItem("Delete only the file of my post") { browser.deletePost(tab, post.number, onlyFile = true) }
                    .takeIf { isMine && post.image != null && browser.posting.canDelete(tab.board, post.number) },
                ContextMenuItem("Report (opens in your web browser)") {
                    val chan = tab.board.chan
                    browser.openWebsite(
                        if (chan is Chan4) "${Chan4Posting.address}/${tab.board.code}/imgboard.php?mode=report&no=${post.number}" else chan.postPage(tab.board.code, tab.number, post.number),
                    )
                }.takeIf { tab.board.chan !is Archive },
                ContextMenuItem("Show the whole reply chain") { tab.showPosts(replyChain(post.number, tab.replies).toList()) }
                    .takeIf { tab.replies[post.number] != null || post.spans.any { it.target is PostLink } },
                ContextMenuItem("Hide") { tab.hideQuestion = post.number to true }.takeIf { post.number != tab.number },
                ContextMenuItem("Remove") { tab.hideQuestion = post.number to false }.takeIf { post.number != tab.number },
                post.poster.trip?.let { ContextMenuItem("Filter this tripcode") { browser.filterBy(FilterPart.TRIPCODE, it) } },
                post.poster.id?.let { ContextMenuItem("Filter this ID") { browser.filterBy(FilterPart.ID, it) } },
                post.name?.takeIf { it != "Anonymous" }?.let { ContextMenuItem("Filter this name") { browser.filterBy(FilterPart.NAME, it) } },
                ContextMenuItem("Open in archive") { browser.askArchive(ArchiveWish(tab.board, tab.number, post.number)) }
                    .takeIf { Sites.archivesOf(tab.board).isNotEmpty() },
                ContextMenuItem("Copy the post's text") {
                    clipboard.setText(AnnotatedString(post.text))
                },
                ContextMenuItem("Copy the post's link") {
                    clipboard.setText(AnnotatedString(tab.board.chan.postPage(tab.board.code, tab.number, post.number)))
                },
            )
        },
    ) {
        ContextMenuArea(items = { emptyList() }, content = content)
    }
}

/** A thread in the catalog's list view. */
@Composable
fun CatalogRow(theme: KurobaTheme, browser: Browser, board: Board, post: Post, all: List<Post>, onClick: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().clickable(onClick = onClick).padding(10.dp).seenThread(browser, board, post),
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        PostThumbnail(browser, board, null, post.image, all, thumbnailSize(browser, post.image))
        Column(Modifier.weight(1f)) {
            Subject(theme, post)
            post.owner?.let { Text(it.label, color = Color(theme.accent), fontSize = 12.sp) }
            Details(theme, browser, post, inCatalog = true)
            CatalogComment(theme, post, 8)
        }
    }
}

/** A post that a search of an archive found. */
@Composable
fun FoundPost(theme: KurobaTheme, browser: Browser, board: Board, post: Post, all: List<Post>, onClick: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().clickable(onClick = onClick).padding(10.dp),
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        PostThumbnail(browser, board, null, post.image, all, thumbnailSize(browser, post.image))
        Column(Modifier.weight(1f)) {
            Subject(theme, post)
            Details(theme, browser, post, inCatalog = false)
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
        PostThumbnail(browser, board, null, post.image, all, Modifier.fillMaxWidth().height((130 * browser.options.thumbnails.value / 100).dp))
        Text(
            listOfNotNull(post.owner?.label, "R: ${post.replies}", "I: ${post.imageCount}").joinToString("  ") + flags(post),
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
    tab.hidden[post.number]?.let { onlyHide ->
        return HiddenLine(theme, post, removed = !onlyHide) { browser.restore(tab, post.number) }
    }
    val mine = browser.bookmarks.myPosts(tab.board.key, tab.number)
    PostMenu(browser, tab, post, post.number in mine) { PostContent(theme, browser, tab, post, isFound, mine) }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun PostContent(theme: KurobaTheme, browser: Browser, tab: ThreadTab, post: Post, isFound: Boolean, mine: Set<Long>) {
    val marked = tab.highlighted == post.number || isFound
    if (browser.thirdEye.on && post.images.isNotEmpty()) LaunchedEffect(post.number, post.images.size) {
        browser.thirdEye.look(post).forEach { tab.addImage(post.number, it) }
    }
    Row(
        Modifier.fillMaxWidth().height(IntrinsicSize.Min)
            .background(if (marked) Color(theme.postHighlight) else Color.Transparent),
    ) {
        NewMark(theme, browser, tab, post)
        tab.verdicts[post.number]?.color?.let { Box(Modifier.width(6.dp).fillMaxHeight().background(Color(0xFF000000 or it.toLong()))) }
        Row(
            Modifier.weight(1f).padding(10.dp).alpha(if (post.deleted) 0.55f else 1f),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            val single = post.images.size < 2 || browser.options.firstFileOnly.on
            val picture = @Composable { if (single) PostThumbnail(browser, tab.board, tab, post.image, tab.posts.items, thumbnailSize(browser, post.image)) }
            if (!browser.options.picturesRight.on) picture()
            Column(Modifier.weight(1f)) {
                SelectionContainer {
                    Column {
                        Subject(theme, post, tab.search)
                        Details(theme, browser, post, inCatalog = false, tab, isMine = post.number in mine)
                        if (single && post.images.size > 1) Text("${post.images.size} files; the viewer shows them all", color = Color(theme.textHint), fontSize = 12.sp)
                        if (single && browser.options.fileInfo.on) post.image?.let { image ->
                            val info = buildAnnotatedString {
                                withStyle(SpanStyle(textDecoration = TextDecoration.Underline)) { append(image.fileName) }
                                append(" ${fileInfo(image)}")
                            }
                            Text(info, color = Color(theme.textHint), fontSize = 12.sp)
                        }
                    }
                }
                // Several files stand in rows above the text.
                if (!single) {
                    FlowRow(
                        Modifier.padding(vertical = 6.dp),
                        horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        post.images.forEach {
                            Column {
                                PostThumbnail(browser, tab.board, tab, it, tab.posts.items, thumbnailSize(browser, it, 0.75f))
                                if (browser.options.fileInfo.on) Text(fileInfo(it), color = Color(theme.textHint), fontSize = 11.sp)
                            }
                        }
                    }
                }
                SelectionContainer {
                    Column {
                        var revealed by remember(post) { mutableStateOf(emptySet<Int>()) }
                        val titles = post.spans.mapNotNull { span -> (span.target as? WebLink)?.url?.let { url -> browser.linkTitles.of(url)?.let { url to it } } }.toMap()
                        LaunchedEffect(post) { post.spans.forEach { span -> (span.target as? WebLink)?.let { browser.linkTitles.look(it.url) } } }
                        val text = remember(post, theme, revealed, tab.search, mine, titles, browser.options.linkWithTitle.on) {
                            commentText(
                                theme, post.spans.map { span -> titles[(span.target as? WebLink)?.url]?.let { span.copy(text = if (browser.options.linkWithTitle.on) "${span.text} $it" else it) } ?: span }, tab.number, revealed, mine,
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
            if (browser.options.picturesRight.on) picture()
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

/** The line under the subject: who wrote the post, its number and its time. In a [tab] the tripcode and the ID can be clicked. */
@Composable
private fun Details(theme: KurobaTheme, browser: Browser, post: Post, inCatalog: Boolean, tab: ThreadTab? = null, isMine: Boolean = false) {
    val options = browser.options
    val poster = post.poster
    val nameColor = SpanStyle(color = Color(theme.postName))

    // As in KurobaEx, a click shows everything the same person wrote in this thread.
    fun AnnotatedString.Builder.clickable(text: String, style: SpanStyle, same: (Post) -> Boolean) {
        if (tab == null) return withStyle(style) { append(text) }
        withLink(LinkAnnotation.Clickable("same", TextLinkStyles(style)) { tab.showPosts(tab.posts.items.filter(same).map { it.number }) }) {
            append(text)
        }
    }

    val text = buildAnnotatedString {
        if (poster.sage) withStyle(SpanStyle(color = Color(theme.accent))) { append("SAGE ") }
        val name = post.name?.takeIf { it != "Anonymous" && !options.hideNames.on }
            ?: "Anonymous".takeIf { options.showAnonymous.on || options.hideNames.on }
        if (name != null) withStyle(nameColor) { append("$name ") }
        if (isMine) withStyle(SpanStyle(color = Color(theme.accent), fontWeight = FontWeight.Bold)) { append("(You) ") }
        poster.trip?.takeIf { !options.hideNames.on }?.let { trip ->
            clickable(trip, nameColor) { it.poster.trip == trip }
            append(" ")
        }
        poster.id?.takeIf { !options.hideIds.on }?.let { id ->
            clickable(id, SpanStyle(color = idColor(poster, theme.isLight))) { it.poster.id == id }
            append(" ")
        }
        poster.capcode?.let { withStyle(SpanStyle(color = Color(theme.accent), fontWeight = FontWeight.Bold)) { append("$it ") } }
        val place = tab?.posts?.items?.indexOfFirst { it.number == post.number } ?: -1
        if (place >= 0) append("#${place + 1}, ")
        // As in KurobaEx, a click on the number quotes the post.
        if (tab == null || !browser.canPost(tab.board)) append("No.${post.number}")
        else withLink(LinkAnnotation.Clickable("quote", TextLinkStyles(SpanStyle(color = Color(theme.textHint)))) { browser.quote(tab, post, withText = false) }) { append("No.${post.number}") }
        append("  ")
        append(if (options.fullDate.on) timeFormat.format(Instant.ofEpochSecond(post.unixSeconds)) else timeAgo(post.unixSeconds))
        if (inCatalog) append("  R: ${post.replies}  I: ${post.imageCount}")
        append(flags(post))
    }
    Text(text, color = Color(theme.textHint), fontSize = 12.sp)
    poster.icons.forEach { icon ->
        val bitmap by produceState<ImageBitmap?>(null, icon.url) { value = browser.thumbnail(icon.url) }
        Row(verticalAlignment = Alignment.CenterVertically) {
            bitmap?.let {
                // Both sides are given: a post asks its parts for their size before anything is drawn.
                Image(it, icon.name, Modifier.padding(end = 6.dp).size((12f * it.width / it.height).coerceAtMost(40f).dp, 12.dp))
            }
            Text(icon.name, color = Color(theme.textHint), fontSize = 12.sp)
        }
    }
}

/** Every ID has a colour of its own, made lighter or darker where it would be hard to read. */
private fun idColor(poster: Poster, isLight: Boolean): Color {
    // Taken by KurobaEx from the 4chan extension.
    val color = Color(0xFF000000L or ((poster.idColor ?: (poster.id.hashCode() shr 8)).toLong() and 0xFFFFFF))
    val high = maxOf(color.red, color.green, color.blue)
    val low = minOf(color.red, color.green, color.blue)
    val lightness = (high + low) / 2
    val wanted = if (!isLight && lightness < 0.65f) 0.7f else if (isLight && lightness > 0.35f) 0.3f else return color
    val range = high - low
    if (range == 0f) return Color.hsl(0f, 0f, wanted)
    val saturation = range / (1 - abs(2 * lightness - 1))
    val hue = when (high) {
        color.red -> (color.green - color.blue) / range
        color.green -> (color.blue - color.red) / range + 2
        else -> (color.red - color.green) / range + 4
    }
    return Color.hsl(((hue * 60) + 360) % 360, saturation.coerceIn(0f, 1f), wanted)
}

private fun timeAgo(seconds: Long): String {
    val passed = (System.currentTimeMillis() / 1000 - seconds).coerceAtLeast(0)
    val (amount, unit) = when {
        passed < 60 -> passed to "second"
        passed < 3_600 -> passed / 60 to "minute"
        passed < 86_400 -> passed / 3_600 to "hour"
        passed < 7 * 86_400 -> passed / 86_400 to "day"
        else -> return timeFormat.format(Instant.ofEpochSecond(seconds))
    }
    return "$amount $unit${if (amount == 1L) "" else "s"} ago"
}

/** "PNG 640x480 38 KB" */
private fun fileInfo(image: PostImage) = listOfNotNull(
    image.extension.uppercase().ifEmpty { null },
    "${image.width}x${image.height}".takeIf { image.width > 0 || image.height > 0 },
    when {
        image.size <= 0 -> null
        image.size < 1024 -> "${image.size} B"
        image.size < 1024 * 1024 -> "${image.size / 1024} KB"
        else -> "%.2f MB".format(Locale.ENGLISH, image.size / 1024.0 / 1024.0)
    },
).joinToString(" ")

@Composable
private fun CatalogComment(theme: KurobaTheme, post: Post, lines: Int) {
    val text = remember(post, theme) { commentText(theme, post.spans, null, emptySet(), emptySet(), {}, null) }
    if (text.isNotEmpty()) Text(text, maxLines = lines, overflow = TextOverflow.Ellipsis)
}

/** With [onLink] left out, the text is coloured but not clickable, so a click opens the thread instead. */
private fun commentText(
    theme: KurobaTheme,
    spans: List<Span>,
    thread: Long?,
    revealed: Set<Int>,
    mine: Set<Long>,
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
            SpanKind.HEADING -> SpanStyle(color = Color(theme.accent))
        }.merge(
            SpanStyle(
                fontWeight = if (span.bold) FontWeight.Bold else null,
                fontStyle = if (span.italic) FontStyle.Italic else null,
                textDecoration = if (span.crossed) TextDecoration.LineThrough else null,
            ),
        )
        val suffix = when {
            span.kind != SpanKind.QUOTE -> ""
            target is PostLink && target.post in mine -> " (You)"
            target is PostLink && target.post == thread && !span.text.endsWith("(OP)") -> " (OP)"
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
    val seen = browser.options.markSeenThreads.on && browser.places.find((post.owner ?: board).key, post.number) != null
    return if (seen) alpha(0.6f) else this
}

/** The chosen size for the longer side, and the picture's own shape. */
private fun thumbnailSize(browser: Browser, image: PostImage?, share: Float = 1f): Modifier {
    val longest = browser.options.thumbnails.value * share
    if (image == null) return Modifier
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
    image: PostImage?,
    all: List<Post>,
    modifier: Modifier,
) {
    if (image == null || browser.options.textOnly.on) return
    val bitmap by produceState<ImageBitmap?>(null, image.thumbnailUrl) {
        value = null
        value = browser.thumbnail(image.thumbnailUrl)
    }
    val picture = @Composable {
        Box(
            modifier.clickable {
                val files = mediaItems(browser, board, tab, all)
                // Compared by identity, because two posts can hold the same file.
                browser.showMedia(files, files.indexOfFirst { it.image === image }.coerceAtLeast(0), tab)
            },
        ) {
            bitmap?.let { Image(it, contentDescription = "Thumbnail", modifier = Modifier.fillMaxSize()) }
        }
    }
    if (tab == null) return picture()
    if (browser.options.prefetch.on) LaunchedEffect(image.imageUrl) { browser.prefetch(image) }
    // Right-clicking a picture offers to save it, above what the post itself offers.
    ContextMenuArea(items = {
        val item = MediaItem(image, board, all.firstOrNull { post -> post.images.any { it === image } }?.number, null, tab.number)
        listOfNotNull(
            image.md5?.let { ContextMenuItem("Filter posts with this image's hash") { browser.filterBy(FilterPart.IMAGE, it) } },
            ContextMenuItem("Download file") { browser.save(listOf(item)) },
            ContextMenuItem("Download file (show options)") { browser.saveDialog = listOf(item) },
        )
    }, content = picture)
}
