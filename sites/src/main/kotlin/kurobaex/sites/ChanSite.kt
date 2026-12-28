// Site list, names and addresses from KurobaEx's SiteRegistry.kt and core/site/sites (GPLv3).
package kurobaex.sites

import com.google.gson.JsonArray
import com.google.gson.JsonElement
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import java.io.IOException
import java.io.Reader

const val FOURCHAN = "4chan"

/** The site says the page does not exist. */
class PageGone(message: String) : IOException(message)

class BoardsPage(val boards: List<Board>, val pages: Int = 1)
class CatalogPage(val threads: List<Post>, val pages: Int = 1)

/** One imageboard: where its pages are and how to read them. [name] is stored with bookmarks and must never change. */
abstract class ChanSite(val name: String, val defaultAddress: String, private val otherHosts: List<String> = emptyList()) {
    /** Without a slash at the end. Can be changed by the person, because such sites move often. */
    var address = defaultAddress

    /** Sites the person has not turned on are left alone: links to them open in a web browser. */
    var active = false

    /** Another name people know the site by. */
    open val nickname: String? get() = null

    val host get() = address.substringAfter("://")

    /** Null when the board list is built in. */
    abstract fun boardsUrl(page: Int): String?
    open val builtInBoards: List<Board> get() = emptyList()
    open fun readBoards(source: Reader): BoardsPage = readBoardList(JsonParser.parseReader(source), name)

    abstract fun catalogUrl(board: String, page: Int): String
    abstract fun readCatalog(source: Reader, board: Board): CatalogPage
    abstract fun threadUrl(board: String, thread: Long): String
    abstract fun readThread(source: Reader, board: Board): List<Post>

    /** The list of threads for each page of a board, or null when the site has none. */
    open fun pagesUrl(board: String): String? = null

    /** The list of archived threads, or null when this app cannot read one. */
    open fun archiveUrl(board: String): String? = null

    /** True when the address leads to a web page made for people, not to data. */
    open val catalogIsPage get() = false
    open val threadIsPage get() = false

    open fun boardPage(board: String) = "$address/$board/"
    open fun threadPage(board: String, thread: Long) = "$address/$board/res/$thread.html"
    open fun postPage(board: String, thread: Long, post: Long) = "${threadPage(board, thread)}#$post"

    /** Sent along with every request to the site. */
    open val cookies: Map<String, String> get() = emptyMap()
    open val sendsReferer get() = false

    fun hasHost(asked: String): Boolean {
        val clean = asked.lowercase().removePrefix("www.")
        val own = listOf(host, defaultAddress.substringAfter("://")).map { it.removePrefix("www.") }
        return (own + otherHosts).any { clean == it || clean.endsWith(".$it") }
    }
}

object Sites {
    val known: List<ChanSite> = listOf(
        Chan4, Dvach,
        Lynxchan("Endchan", "https://endchan.net", listOf("endchan.org", "endchan.gg")),
        Lynxchan("Kohlchan", "https://kohlchan.net"),
        Lynxchan("Krautchan", "https://krautchan.org"),
        Lynxchan("8chan.moe", "https://8chan.moe", listOf("8chan.st", "8chan.se"), mapOf("TOS20250418" to "1"), sendsReferer = true),
        Kun8,
        Vichan("Lainchan", "https://lainchan.org", LAINCHAN),
        Vichan("Leftypol", "https://leftypol.org", null, "status.php"),
        Vichan("Sushichan", "https://sushigirl.cafe", SUSHICHAN),
        Vichan("Wired-7", "https://wired-7.org", WIRED7),
        Vichan("370chan", "https://370ch.lt", CHAN370),
        Vichan("Diochan", "https://diochan.com", DIOCHAN),
    ) + ARCHIVES

    /** Sites the person added by address. */
    var custom: List<ChanSite> = emptyList()

    val all get() = known + custom

    fun byName(name: String): ChanSite =
        // A removed site of the person's own: its name is its address.
        all.firstOrNull { it.name == name } ?: Combined.takeIf { it.name == name } ?: Vichan(name, "https://$name", emptyList())

    /** Archives that keep a board of 4chan. The board may also be one of an archive, whose own archive is left out. */
    fun archivesOf(board: Board): List<Archive> =
        if (board.site != FOURCHAN && board.chan !is Archive) emptyList()
        else all.filterIsInstance<Archive>().filter { board.code in it.boardCodes && it.name != board.site }

    fun byHost(host: String): ChanSite? = all.firstOrNull { it.hasHost(host) }
}

/** What a board is stored under. 4chan's have only their code, as before other sites were added. */
fun boardKey(site: String, code: String) = if (site == FOURCHAN) code else "$site/$code"

fun siteOf(key: String) = if ('/' in key) key.substringBeforeLast('/') else FOURCHAN
fun codeOf(key: String) = key.substringAfterLast('/')

/** "/g/" for 4chan, "Endchan /ausneets/" for others. */
fun boardLabel(key: String) = if ('/' in key) "${siteOf(key)} /${codeOf(key)}/" else "/$key/"

// ---- reading JSON

internal fun JsonObject.value(key: String): JsonElement? = get(key)?.takeIf { it.isJsonPrimitive }
internal fun JsonObject.text(key: String): String? = value(key)?.asString?.takeIf { it.isNotEmpty() }
internal fun JsonObject.number(key: String): Long = value(key)?.asString?.toDoubleOrNull()?.toLong() ?: 0L
internal fun JsonObject.flag(key: String): Boolean = value(key)?.asString.let { it == "true" || (it?.toDoubleOrNull() ?: 0.0) != 0.0 }
internal fun JsonObject.objects(key: String): List<JsonObject> =
    (get(key) as? JsonArray)?.mapNotNull { it as? JsonObject }.orEmpty()

/** Understands the board lists of all these sites: they differ mostly in what they call things. */
fun readBoardList(source: JsonElement, site: String): BoardsPage {
    val root = (source as? JsonObject)?.let { it.get("data") as? JsonObject ?: it }
    val list = if (root != null) root.objects("boards") else (source as? JsonArray)?.mapNotNull { it as? JsonObject }.orEmpty()
    val boards = list.mapNotNull { item ->
        val code = listOf("board", "uri", "code", "id", "boardUri").firstNotNullOfOrNull(item::text) ?: return@mapNotNull null
        val title = listOf("title", "name", "boardName").firstNotNullOfOrNull(item::text) ?: code
        val tags = (listOf("tags", "specialSettings").flatMap { (item.get(it) as? JsonArray)?.toList().orEmpty() })
            .filter { it.isJsonPrimitive }.map { it.asString.lowercase() }
        val adult = "nsfw" in tags || item.text("category") == "Взрослым" || (item.has("sfw") && !item.flag("sfw"))
        Board(code, unescape(title), workSafe = !adult, customSpoilers = -1, site = site)
    }
    return BoardsPage(boards, root?.number("pageCount")?.toInt()?.coerceAtLeast(1) ?: 1)
}

internal fun unescape(text: String): String = org.jsoup.parser.Parser.unescapeEntities(text, false)

/** Tells each post where it stands, so quotes of the same thread are known as such. */
internal fun placed(posts: List<Post>, board: Board): List<Post> {
    val thread = posts.firstOrNull()?.number ?: return posts
    return posts.map { it.copy(board = board.code, thread = thread) }
}
