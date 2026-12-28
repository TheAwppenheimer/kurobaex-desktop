package kurobaex.sites

import org.jsoup.Jsoup
import org.jsoup.nodes.Element
import org.jsoup.nodes.Node
import org.jsoup.nodes.TextNode
import java.net.URLDecoder

enum class SpanKind { PLAIN, GREENTEXT, QUOTE, DEAD_QUOTE, LINK, SPOILER, HEADING }

/** Where a click leads. */
sealed interface LinkTarget
data class PostLink(val post: Long) : LinkTarget
/** [site] is null for a link within the same site. [thread] is 0 when only the post is known. */
data class ThreadLink(val board: String, val thread: Long, val post: Long?, val site: String? = null) : LinkTarget
/** A quote of a post that 4chan has deleted. Only an archive may still have it. */
data class DeadLink(val board: String?, val post: Long) : LinkTarget
data class BoardLink(val board: String, val site: String? = null) : LinkTarget
data class WebLink(val url: String) : LinkTarget

data class Span(
    val text: String,
    val kind: SpanKind,
    val target: LinkTarget? = null,
    val bold: Boolean = false,
    val italic: Boolean = false,
    val crossed: Boolean = false,
)

private val postHref = Regex("""#[pq]?(\d+)""")
private val fullHref = Regex("""(?:https?:)?//([^/?#]+)(/.*)?""")
private val threadPath = Regex("""/([^/]+)/(?:arch/)?(?:[\d-]+/)?(?:thread|res)/S?(\d+)(?:\.html|/[^#]*)?(?:#[pq]?(\d+)(?:_\d+)?)?""")

/** Archives link to posts without naming the thread. */
private val postPath = Regex("""/([^/]+)/post/(\d+)(?:_\d+)?/?""")
private val deadText = Regex(""">>(?:>/(\w+)/)?(\d+)""")
private val boardPath = Regex("""/([^/?#.]+)/(?:catalog(?:\.html)?|index\.html)?(?:#.*)?""")
private val webAddress = Regex("""https?://[^\s<>"]+""")

/** Links to boards and threads of the sites that are turned on open here, all others in a web browser. */
fun linkTarget(href: String): LinkTarget? {
    postHref.matchEntire(href)?.let { return PostLink(it.groupValues[1].toLongOrNull() ?: return null) }
    val full = fullHref.matchEntire(href)
    val site = full?.let { Sites.byHost(it.groupValues[1])?.takeIf { found -> found.active } }
    if (full == null || site != null) {
        val path = if (full == null) href else full.groupValues[2]
        threadPath.matchEntire(path)?.let { match ->
            val (board, thread, post) = match.destructured
            return ThreadLink(decoded(board), thread.toLongOrNull() ?: return null, post.toLongOrNull(), site?.name)
        }
        postPath.matchEntire(path)?.let { match ->
            return ThreadLink(decoded(match.groupValues[1]), 0, match.groupValues[2].toLongOrNull() ?: return null, site?.name)
        }
        boardPath.matchEntire(path)?.let { return BoardLink(decoded(it.groupValues[1]), site?.name) }
    }
    return when {
        href.startsWith("//") -> WebLink("https:$href")
        full != null -> WebLink(href)
        else -> null
    }
}

private fun decoded(board: String) = if ('%' in board) runCatching { URLDecoder.decode(board, "UTF-8") }.getOrDefault(board) else board

private val greentext = setOf("quote", "greentext", "unkfunc")
private val headings = setOf("heading", "redtext")

/** Turns the comment of any of these sites into pieces of text the screen can colour and make clickable. */
fun commentSpans(html: String?): List<Span> {
    if (html.isNullOrEmpty()) return emptyList()
    val pieces = mutableListOf<Span>()

    // Neighbouring pieces are joined, because 4chan splits long web addresses with <wbr>.
    fun add(piece: Span) {
        val last = pieces.lastOrNull()
        if (last != null && last.copy(text = "") == piece.copy(text = "")) {
            pieces[pieces.lastIndex] = last.copy(text = last.text + piece.text)
        } else if (piece.text.isNotEmpty()) {
            pieces.add(piece)
        }
    }

    fun startLine() {
        if (pieces.isNotEmpty() && !pieces.last().text.endsWith("\n")) add(Span("\n", SpanKind.PLAIN))
    }

    fun walk(node: Node, outer: Span) {
        if (node is TextNode) return add(outer.copy(text = node.wholeText))
        if (node !is Element) return
        val tag = node.tagName()
        if (tag == "br") return add(outer.copy(text = "\n"))
        if (tag == "script" || tag == "style") return
        val classes = node.classNames().map { it.lowercase() }
        val spoiler = outer.kind == SpanKind.SPOILER || tag == "s" || "spoiler" in classes
        val target = when {
            tag == "a" -> linkTarget(node.attr("href"))
            "deadlink" in classes -> deadText.matchEntire(node.text().trim())?.let { match ->
                match.groupValues[2].toLongOrNull()?.let { DeadLink(match.groupValues[1].ifEmpty { null }, it) }
            }
            else -> null
        }
        val heading = classes.any { it in headings }
        val kind = when {
            spoiler -> SpanKind.SPOILER
            "deadlink" in classes -> SpanKind.DEAD_QUOTE
            tag == "a" && (target is WebLink || (target == null && "quotelink" !in classes)) -> SpanKind.LINK
            tag == "a" -> SpanKind.QUOTE
            heading -> SpanKind.HEADING
            classes.any { it in greentext } -> SpanKind.GREENTEXT
            else -> outer.kind
        }
        val inner = outer.copy(
            kind = kind,
            target = if (spoiler) null else target ?: outer.target,
            bold = outer.bold || heading || tag == "b" || tag == "strong" || "bold" in classes,
            italic = outer.italic || tag == "i" || tag == "em" || "italic" in classes,
            crossed = outer.crossed || tag == "del" || tag == "strike" || (tag == "span" && "s" in classes) || "strikethrough" in classes,
        )
        // 8kun puts every line in a paragraph of its own, empty lines too.
        val line = "body-line" in classes
        val block = !line && (tag == "p" || tag == "div" || tag == "li" || tag == "pre" || tag == "blockquote")
        if (block) startLine()
        node.childNodes().forEach { walk(it, inner) }
        if (line) add(Span("\n", SpanKind.PLAIN)) else if (block) startLine()
    }

    Jsoup.parseBodyFragment(html).body().childNodes().forEach { walk(it, Span("", SpanKind.PLAIN)) }
    while (pieces.isNotEmpty() && pieces.last().text.isNotEmpty() && pieces.last().text.last() == '\n') {
        val last = pieces.removeAt(pieces.lastIndex)
        last.text.trimEnd('\n').takeIf { it.isNotEmpty() }?.let { pieces.add(last.copy(text = it)) }
    }
    return pieces.flatMap(::findWebAddresses)
}

/** 4chan sends web addresses as plain text, so they are found here. */
private fun findWebAddresses(span: Span): List<Span> {
    if (span.target != null || (span.kind != SpanKind.PLAIN && span.kind != SpanKind.GREENTEXT)) return listOf(span)
    val result = mutableListOf<Span>()
    var position = 0
    for (match in webAddress.findAll(span.text)) {
        var address = match.value.trimEnd('.', ',', '!', '?', ':', ';', '\'')
        if (address.endsWith(')') && '(' !in address) address = address.dropLast(1)
        if (match.range.first > position) result.add(span.copy(text = span.text.substring(position, match.range.first)))
        result.add(Span(address, SpanKind.LINK, linkTarget(address)))
        position = match.range.first + address.length
    }
    if (position < span.text.length) result.add(span.copy(text = span.text.substring(position)))
    return result
}

/** For every post, the later posts that quote it, in order. */
fun repliesByPost(posts: List<Post>): Map<Long, List<Long>> {
    val replies = LinkedHashMap<Long, MutableList<Long>>()
    for (post in posts) {
        post.spans.mapNotNull { (it.target as? PostLink)?.post }.distinct()
            .forEach { quoted -> replies.getOrPut(quoted) { mutableListOf() }.add(post.number) }
    }
    return replies
}
