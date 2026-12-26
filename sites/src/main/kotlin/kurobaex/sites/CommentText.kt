package kurobaex.sites

import org.jsoup.Jsoup
import org.jsoup.nodes.Element
import org.jsoup.nodes.Node
import org.jsoup.nodes.TextNode

enum class SpanKind { PLAIN, GREENTEXT, QUOTE, DEAD_QUOTE, LINK, SPOILER }

/** Where a click leads. */
sealed interface LinkTarget
data class PostLink(val post: Long) : LinkTarget
data class ThreadLink(val board: String, val thread: Long, val post: Long?) : LinkTarget
data class BoardLink(val board: String) : LinkTarget
data class WebLink(val url: String) : LinkTarget

data class Span(val text: String, val kind: SpanKind, val target: LinkTarget? = null)

private const val HOST = """(?:(?:https?:)?//boards\.4chan(?:nel)?\.org)?"""
private val postHref = Regex("""#p(\d+)""")
private val threadHref = Regex("""$HOST/(\w+)/thread/(\d+)(?:/[^#]*)?(?:#[pq](\d+))?""")
private val boardHref = Regex("""$HOST/(\w+)/(?:catalog)?(?:#.*)?""")
private val webAddress = Regex("""https?://[^\s<>"]+""")

fun linkTarget(href: String): LinkTarget? {
    postHref.matchEntire(href)?.let { return PostLink(it.groupValues[1].toLong()) }
    threadHref.matchEntire(href)?.let { match ->
        val (board, thread, post) = match.destructured
        return ThreadLink(board, thread.toLongOrNull() ?: return null, post.toLongOrNull())
    }
    boardHref.matchEntire(href)?.let { return BoardLink(it.groupValues[1]) }
    return when {
        href.startsWith("//") -> WebLink("https:$href")
        href.startsWith("https://") || href.startsWith("http://") -> WebLink(href)
        else -> null
    }
}

/** Turns a 4chan comment into pieces of text the screen can colour and make clickable. */
fun commentSpans(html: String?): List<Span> {
    if (html.isNullOrEmpty()) return emptyList()
    val pieces = mutableListOf<Span>()

    // Neighbouring pieces are joined, because 4chan splits long web addresses with <wbr>.
    fun add(text: String, kind: SpanKind, target: LinkTarget?) {
        val last = pieces.lastOrNull()
        if (last != null && last.kind == kind && last.target == target) {
            pieces[pieces.lastIndex] = last.copy(text = last.text + text)
        } else if (text.isNotEmpty()) {
            pieces.add(Span(text, kind, target))
        }
    }

    fun walk(node: Node, kind: SpanKind, target: LinkTarget?) {
        if (node is TextNode) return add(node.wholeText, kind, target)
        if (node !is Element) return
        if (node.tagName() == "br") return add("\n", kind, target)
        val spoiler = kind == SpanKind.SPOILER || node.tagName() == "s"
        val ownTarget = if (node.tagName() == "a") linkTarget(node.attr("href")) else null
        val inner = when {
            spoiler -> SpanKind.SPOILER
            node.hasClass("deadlink") -> SpanKind.DEAD_QUOTE
            node.hasClass("quote") -> SpanKind.GREENTEXT
            node.hasClass("quotelink") -> SpanKind.QUOTE
            node.tagName() == "a" -> SpanKind.LINK
            else -> kind
        }
        node.childNodes().forEach { walk(it, inner, if (spoiler) null else ownTarget ?: target) }
    }

    Jsoup.parseBodyFragment(html).body().childNodes().forEach { walk(it, SpanKind.PLAIN, null) }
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
        commentSpans(post.commentHtml).mapNotNull { (it.target as? PostLink)?.post }.distinct()
            .forEach { quoted -> replies.getOrPut(quoted) { mutableListOf() }.add(post.number) }
    }
    return replies
}
