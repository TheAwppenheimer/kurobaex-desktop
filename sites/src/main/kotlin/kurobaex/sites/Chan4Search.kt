// 4chan's own search through living threads. Page structure from KurobaEx's Chan4SearchRequest.kt. GPLv3.
// https://github.com/K1rakishou/Kuroba-Experimental - adapted 28 December 2026.
package kurobaex.sites

import java.io.Reader
import java.net.URLEncoder

private const val ALL_BOARDS = "a b c d e f g gif h hr k m o p r s t u v vg vm vmg vr vrpg vst w wg i ic r9k s4s vip qa cm hm lgbt y 3 aco adv an bant biz cgl ck co diy fa fit gd hc his int jp lit mlp mu n news out po pol pw qst sci soc sp tg toy trv tv vp vt wsg wsr x xs"

/** Behaves like the search of an archive, but its results are on 4chan itself. */
object Chan4Search : Archive("https://find.4chan.org", "4chan (living threads)", ALL_BOARDS, null) {
    override fun catalogUrl(board: String, page: Int) = Chan4.boardPage(board)
    override fun readCatalog(source: Reader, board: Board) = CatalogPage(emptyList())
    override fun threadUrl(board: String, thread: Long) = Chan4.threadUrl(board, thread)
    override fun readThread(source: Reader, board: Board): List<Post> = Chan4.readThread(source, board)

    override fun searchUrl(board: String, text: String, subject: String, page: Int): String {
        val words = listOf(text, subject).filter { it.isNotBlank() }.joinToString(" ")
        return "$address/?q=${URLEncoder.encode(words, Charsets.UTF_8)}&b=$board&o=${(page - 1) * 10}"
    }

    private val place = Regex("""/(\w+)/thread/(\d+)(?:#p(\d+))?""")

    override fun readSearch(source: Reader, board: Board, page: Int): SearchPage {
        val document = page(source)
        val posts = document.select("div.thread").flatMap { thread ->
            var number = 0L
            thread.select("div.postContainer").mapNotNull { container ->
                val link = container.select("a[href*=/thread/]").firstNotNullOfOrNull { place.find(it.attr("href")) } ?: return@mapNotNull null
                val own = container.id().removePrefix("pc").toLongOrNull() ?: link.groupValues[3].toLongOrNull() ?: link.groupValues[2].toLong()
                number = link.groupValues[2].toLong()
                val picture = container.selectFirst(".file a.fileThumb")
                val file = full(picture?.attr("href"))
                val shown = picture?.selectFirst("img")
                Post(
                    own, container.selectFirst(".desktop .subject, .subject")?.text()?.ifEmpty { null }, container.selectFirst(".nameBlock .name, .name")?.text(),
                    container.selectFirst("blockquote.postMessage")?.html(), container.selectFirst("[data-utc]")?.attr("data-utc")?.toLongOrNull() ?: 0,
                    0, 0, sticky = false, closed = false,
                    image = file?.let {
                        val name = it.substringAfterLast('/')
                        val title = container.selectFirst(".fileText a")?.let { a -> a.attr("title").ifEmpty { a.text() } }.orEmpty().ifEmpty { name }
                        PostImage(title.substringBeforeLast('.'), name.substringAfterLast('.'), full(shown?.attr("src")) ?: it, it, spoiler = false, 0)
                    },
                    poster = Poster(container.selectFirst(".postertrip")?.text()), board = board.code, thread = number,
                )
            }
        }.distinctBy { it.number }
        val pages = Regex("""[?&]o=(\d+)""").let { number -> document.select(".pages a, .pagelist a").mapNotNull { number.find(it.attr("href"))?.groupValues?.get(1)?.toInt() } }
        return SearchPage(posts, pages.any { it >= page * 10 })
    }
}
