package kurobaex.sites

import org.jsoup.Jsoup
import org.jsoup.nodes.Element
import org.jsoup.nodes.Node
import org.jsoup.nodes.TextNode

enum class SpanKind { PLAIN, QUOTE, LINK, SPOILER }

data class Span(val text: String, val kind: SpanKind)

/** Turns a 4chan comment into pieces of text the screen can colour. */
fun commentSpans(html: String?): List<Span> {
    if (html.isNullOrEmpty()) return emptyList()
    val spans = mutableListOf<Span>()

    fun walk(node: Node, kind: SpanKind) {
        if (node is TextNode) {
            if (node.wholeText.isNotEmpty()) spans.add(Span(node.wholeText, kind))
            return
        }
        if (node !is Element) return
        if (node.tagName() == "br") {
            spans.add(Span("\n", kind))
            return
        }
        val inner = when {
            node.tagName() == "s" -> SpanKind.SPOILER
            kind == SpanKind.SPOILER -> kind
            node.hasClass("quote") -> SpanKind.QUOTE
            node.tagName() == "a" -> SpanKind.LINK
            else -> kind
        }
        node.childNodes().forEach { walk(it, inner) }
    }

    Jsoup.parseBodyFragment(html).body().childNodes().forEach { walk(it, SpanKind.PLAIN) }
    return spans
}
