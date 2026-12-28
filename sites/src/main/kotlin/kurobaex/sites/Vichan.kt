// Adapted from KurobaEx: VichanApi.kt, VichanEndpoints.kt, Kun8.kt, Chan370.kt, LeftypolApi.kt, Wired7Api.kt (GPLv3).
package kurobaex.sites

import com.google.gson.JsonArray
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import org.jsoup.Jsoup
import java.io.Reader
import java.net.URLDecoder

/** Sites that run vichan or one of its many descendants. */
open class Vichan(
    name: String,
    address: String,
    private val boards: List<Pair<String, String>>?,
    private val boardsPath: String? = null,
) : ChanSite(name, address) {
    override fun boardsUrl(page: Int) = boardsPath?.let { "$address/$it" }
    override val builtInBoards
        get() = boards.orEmpty().map { (code, title) -> Board(code, title, workSafe = true, customSpoilers = -1, site = name) }

    override fun catalogUrl(board: String, page: Int) = "$address/$board/catalog.json"
    override fun threadUrl(board: String, thread: Long) = "$address/$board/res/$thread.json"
    override fun pagesUrl(board: String): String? = "$address/$board/threads.json"

    override fun readCatalog(source: Reader, board: Board): CatalogPage {
        val pages = JsonParser.parseReader(source) as? JsonArray ?: return CatalogPage(emptyList())
        val threads = pages.mapNotNull { it as? JsonObject }.flatMap { it.objects("threads") }.mapNotNull { readPost(it, board) }
        return CatalogPage(threads.map { it.copy(board = board.code, thread = it.number) })
    }

    override fun readThread(source: Reader, board: Board): List<Post> =
        placed((JsonParser.parseReader(source) as JsonObject).objects("posts").mapNotNull { readPost(it, board) }, board)

    private fun readPost(item: JsonObject, board: Board): Post? {
        val number = item.number("no").takeIf { it > 0 } ?: return null
        val files = (listOf(item) + item.objects("extra_files") + item.objects("files")).mapNotNull { readFile(it, board.code) }
        return Post(
            number, item.text("sub")?.let(::unescape), item.text("name")?.let(::unescape), strikes(item.text("com")),
            item.number("time"), item.number("replies").toInt(), item.number("images").toInt(),
            item.flag("sticky"), item.flag("closed") || item.flag("locked"), files.firstOrNull(),
            item.number("last_modified"), item.flag("archived"), item.flag("bumplimit"), item.flag("imagelimit"),
            if (item.has("unique_ips")) item.number("unique_ips").toInt() else -1, moreImages = files.drop(1),
            poster = Poster(
                item.text("trip"), item.text("id"), null, item.text("capcode"),
                icons = listOfNotNull(item.text("country")?.let { code ->
                    item.text("country_name")?.let { PostIcon("$address/static/flags/${code.lowercase()}.png", unescape(it)) }
                }),
            ),
        )
    }

    private fun readFile(file: JsonObject, board: String): PostImage? {
        val id = file.text("tim") ?: return null
        val extension = file.text("ext")?.removePrefix(".")?.takeIf { it != "deleted" } ?: return null
        val path = file.text("file_path")
        val thumbnail = file.text("thumb_path")
        val (small, full) = if (path != null && thumbnail != null) {
            "$address/${thumbnail.removePrefix("/")}" to "$address/${path.removePrefix("/")}"
        } else {
            addresses(file, board, id, extension)
        }
        return PostImage(
            unescape(file.text("filename") ?: id), extension, small, full, file.flag("spoiler"),
            file.number("fsize"), file.number("w").toInt(), file.number("h").toInt(), hexHash(file.text("md5")),
        )
    }

    /** Where the thumbnail and the file are. */
    protected open fun addresses(file: JsonObject, board: String, id: String, extension: String): Pair<String, String> {
        val thumbnail = file.text("tn") ?: when {
            // 370chan keeps the kind of the file.
            name != "370chan" -> "$id.png"
            extension == "jpg" || extension == "jpeg" -> "$id.$extension"
            extension == "webm" || extension == "mp4" || extension == "gif" -> "$id.gif"
            else -> "$id.png"
        }
        return "$address/$board/thumb/$thumbnail" to "$address/$board/src/$id.$extension"
    }
}

object Kun8 : Vichan("8kun", "https://8kun.top", null, "boards.json") {
    override fun addresses(file: JsonObject, board: String, id: String, extension: String): Pair<String, String> {
        val media = "https://nerv.$host"
        val small = if (extension in setOf("jpeg", "jpg", "png", "gif")) extension else "jpg"
        // Only files from before 2016 say 0 here.
        return if (!file.has("fpath") || file.number("fpath") == 1L) {
            "$media/file_store/thumb/$id.$small" to "$media/file_store/$id.$extension"
        } else {
            "$media/$board/thumb/$id.$small" to "$media/$board/src/$id.$extension"
        }
    }
}

/** Outside 4chan the tag s means crossed out, not a spoiler. */
internal fun strikes(html: String?) = html?.replace("<s>", "<del>")?.replace("</s>", "</del>")

/** The boards linked at the top of every vichan page, for sites that have no list for programs. */
fun boardsOnPage(html: String, host: String): List<Pair<String, String>> {
    val address = Regex("""(?:(?:https?:)?//${Regex.escape(host)})?/([^/?#.]+)/(?:index\.html)?""")
    return Jsoup.parse(html).select(".boardlist a[href], .boardList a[href], .boards a[href], #boards a[href]").mapNotNull { link ->
        val code = address.matchEntire(link.attr("href"))?.groupValues?.get(1) ?: return@mapNotNull null
        val decoded = runCatching { URLDecoder.decode(code, "UTF-8") }.getOrDefault(code)
        decoded to link.attr("title").ifEmpty { link.text() }.ifEmpty { decoded }
    }.distinctBy { it.first }
}

private fun boards(text: String) = text.trim().lines().map { it.trim().substringBefore(' ') to it.trim().substringAfter(' ') }

internal val LAINCHAN = boards(
    """
    λ Programming
    Δ Do It Yourself
    sec Security
    Ω Technology
    inter Games and Interactive Media
    lit Literature
    music Musical and Audible Media
    vis Visual Media
    hum Humanity
    drug Drugs 3.0
    zzz Consciousness and Dreams
    layer layer
    q Questions and Complaints
    r Random
    lain Lain
    culture Culture 15 freshly bumped threads
    psy Psychopharmacology 15 freshly bumped threads
    mega 15 freshly bumped threads
    """,
)

internal val SUSHICHAN = boards(
    """
    kaitensushi Fresh Posts Bento
    faq FAQs Cocktail
    chat Chat Sake
    lounge Lounge Roll
    yakuza Yakuza Roll
    arcade Arcade Shimeji
    kawaii Kawaii Onigiri
    kitchen Kitchen Miso
    tunes Tunes Udon
    culture Culture Yakisoba
    silicon Silicon Sashimi
    otaku Otaku Mochi
    hell Hell Dango [nsfw]
    """,
)

internal val WIRED7 = boards(
    """
    a Anime
    b Random
    jp Japón
    h Hentai
    hum Humanidad
    meta Wired-7 Metaboard
    mu Música
    lain Lain
    tech Tecnología
    v Videojuegos
    vis Audiovisuales
    x Paranormal
    all Nexo
    """,
)

internal val CHAN370 = boards(
    """
    a anime ir manga
    b apie viską
    g technologijos ir žaidimai
    fo fotografija
    mu muzika
    int internacionalus
    t teptukas
    meta svetainės aptarimas
    """,
)

internal val DIOCHAN = boards(
    """
    b Random
    s ( ͡° ͜ʖ ͡°)
    x Ics
    hd Help Desk
    aco Anime, Fumetti & Cartoni
    v Videogiochi da tavolo
    cul Cultura
    yt YouTube, TikTok, etc
    ck Cucina
    mu Musica
    pol Politica & Affari
    sug Suggerimenti & Lamentele
    p Prova
    """,
)
