// Adapted from KurobaEx: FoolFuukaApi.kt, FoolFuukaReadCatalogThreadsHelper.kt, FoolFuukaSearchRequest.kt, FuukaApi.kt,
// FuukaActions.kt and assets/archives.json (GPLv3).
package kurobaex.sites

import com.google.gson.JsonArray
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import org.jsoup.Jsoup
import org.jsoup.nodes.Document
import org.jsoup.nodes.Element
import java.io.IOException
import java.io.Reader
import java.net.URLEncoder
import java.time.OffsetDateTime

/** What a search of an archive found. Each post knows its thread. */
class SearchPage(val posts: List<Post>, val hasMore: Boolean, val note: String? = null)

/** Sites that keep copies of 4chan threads, also of deleted ones. They have an endless list of threads for each board. */
abstract class Archive(address: String, final override val nickname: String, boards: String, search: String?, otherHosts: List<String> = emptyList()) :
    ChanSite(address.substringAfter("://"), address, otherHosts) {
    val boardCodes = boards.split(' ')

    /** Boards whose posts can be searched. KurobaEx's list leaves it out where it makes no difference. */
    val searchable = search?.split(' ') ?: boardCodes

    override fun boardsUrl(page: Int): String? = null
    override val builtInBoards get() = boardCodes.map { Board(it, "", workSafe = true, customSpoilers = -1, site = name) }
    override val catalogIsPage get() = true
    override fun threadPage(board: String, thread: Long) = "$address/$board/thread/$thread"

    abstract fun searchUrl(board: String, text: String, subject: String, page: Int): String
    abstract fun readSearch(source: Reader, board: Board, page: Int): SearchPage

    /** Tells which thread a post belongs to, or null when the archive has no such page. */
    open fun postUrl(board: String, post: Long): String? = null
    open fun readThreadOfPost(source: Reader): Long? = null

    /** Links of the archive to itself become short ones, which are known to stay on this site. */
    protected fun comment(html: String?): String? = html
        ?.replace(Regex("""href=(["'])(?:https?:)?//(?:www\.)?${Regex.escape(host)}/"""), "href=$1/")
        ?.replace(Regex("""<br\s*/?>\s*\n\s*"""), "<br>")?.trim()?.takeIf { it.isNotEmpty() }

    protected fun full(address: String?): String? = when {
        address.isNullOrBlank() -> null
        address.startsWith("//") -> "https:$address"
        address.startsWith("/") -> this.address + address
        else -> address
    }

    protected fun page(source: Reader): Document = Jsoup.parse(source.readText()).also { it.outputSettings().prettyPrint(false) }

    /** An archived thread does not change any more, so nothing should wait for new posts in it. */
    protected fun finished(posts: List<Post>, board: Board) =
        placed(posts, board).mapIndexed { place, post -> if (place == 0) post.copy(archived = true) else post }
}

private const val SPOILER_PICTURE = "https://s.4cdn.org/image/spoiler.png"
/** FoolFuuka marks the staff with one letter, and everybody else with N. */
private val staff = mapOf("M" to "Mod", "A" to "Admin", "D" to "Developer", "V" to "Verified", "F" to "Founder", "G" to "Manager")
private val threadInLink = Regex("""/thread/S?(\d+)""")
private val fileInfo = Regex("""([\d.]+)\s*([KMG]?)i?B,\s*(\d+)\s*x\s*(\d+)""", RegexOption.IGNORE_CASE)

/** "92KiB, 640x480" in numbers: bytes, width, height. */
private fun readFileInfo(text: String): Triple<Long, Int, Int> {
    val match = fileInfo.find(text) ?: return Triple(0, 0, 0)
    val (amount, unit, width, height) = match.destructured
    val scale = when (unit.uppercase()) { "K" -> 1L shl 10; "M" -> 1L shl 20; "G" -> 1L shl 30; else -> 1L }
    return Triple(((amount.toDoubleOrNull() ?: 0.0) * scale).toLong(), width.toIntOrNull() ?: 0, height.toIntOrNull() ?: 0)
}

private fun encoded(text: String) = URLEncoder.encode(text, "UTF-8").replace("+", "%20")
private fun extensionOf(address: String) = address.substringBefore('?').substringAfterLast('/').substringAfterLast('.', "")

class FoolFuuka(address: String, nickname: String, boards: String, search: String? = null, otherHosts: List<String> = emptyList()) :
    Archive(address, nickname, boards, search, otherHosts) {
    override fun catalogUrl(board: String, page: Int) = if (page == 1) "$address/$board/" else "$address/$board/page/$page/"
    override fun threadUrl(board: String, thread: Long) = "$address/_/api/chan/thread/?board=$board&num=$thread"
    override fun postUrl(board: String, post: Long) = "$address/_/api/chan/post/?board=$board&num=$post"

    override fun searchUrl(board: String, text: String, subject: String, page: Int) = buildString {
        append("$address/$board/search/")
        if (text.isNotBlank()) append("text/${encoded(text.trim())}/")
        if (subject.isNotBlank()) append("subject/${encoded(subject.trim())}/")
        append("page/$page/")
    }

    override fun readThread(source: Reader, board: Board): List<Post> {
        val root = JsonParser.parseReader(source) as JsonObject
        root.text("error")?.let { throw PageGone(it) }
        val thread = root.entrySet().firstNotNullOfOrNull { it.value as? JsonObject } ?: throw PageGone("The archive has no such thread.")
        val replies = when (val posts = thread.get("posts")) {
            is JsonObject -> posts.entrySet().map { it.value }
            is JsonArray -> posts.toList()
            else -> emptyList()
        }
        val items = listOfNotNull(thread.get("op")) + replies
        return finished(items.mapNotNull { it as? JsonObject }.mapNotNull(::readPost).sortedBy { it.number }, board)
    }

    override fun readThreadOfPost(source: Reader): Long? {
        val root = JsonParser.parseReader(source) as? JsonObject ?: return null
        root.text("error")?.let { throw PageGone(it) }
        return root.number("thread_num").takeIf { it > 0 }
    }

    private fun readPost(item: JsonObject): Post? {
        val number = item.number("num").takeIf { it > 0 } ?: return null
        // Posts written on the archive itself share the number of a real one.
        if (item.number("subnum") > 0) return null
        return Post(
            number, item.text("title_processed")?.let(::unescape), item.text("name_processed")?.let(::unescape),
            comment(item.text("comment_processed")), item.number("timestamp"), replies = 0, imageCount = 0,
            sticky = item.flag("sticky"), closed = item.flag("locked"), image = (item.get("media") as? JsonObject)?.let(::readFile),
            deleted = item.flag("deleted") && !item.flag("op"),
            poster = Poster(
                item.text("trip_processed"), item.text("poster_hash"), null, staff[item.text("capcode")],
                icons = listOfNotNull(item.text("poster_country")?.let { PostIcon(Chan4.countryFlag(it), item.text("poster_country_name") ?: it) }),
            ),
        )
    }

    private fun readFile(media: JsonObject): PostImage? {
        if (media.flag("banned")) return null
        val thumbnail = full(media.text("thumb_link"))
        // Some archives keep only small pictures, and archived.moe points to the files of others.
        val file = full(media.text("media_link")) ?: full(media.text("remote_media_link")) ?: thumbnail ?: return null
        val stored = media.text("media_orig") ?: file
        val name = unescape(media.text("media_filename_processed") ?: media.text("media_filename") ?: stored)
        val spoiler = media.flag("spoiler")
        return PostImage(
            name.substringBeforeLast('.'), extensionOf(if (file == thumbnail) file else stored),
            if (spoiler) SPOILER_PICTURE else thumbnail ?: file, file, spoiler,
            media.number("media_size"), media.number("media_w").toInt(), media.number("media_h").toInt(), hexHash(media.text("media_hash")),
        )
    }

    override fun readCatalog(source: Reader, board: Board): CatalogPage {
        val threads = page(source).select("article.thread[id]").mapNotNull { thread ->
            val number = thread.id().toLongOrNull() ?: return@mapNotNull null
            val shown = thread.select("aside.posts article.post")
            fun left(name: String) = thread.selectFirst(".$name")?.ownText()?.filter(Char::isDigit)?.toIntOrNull() ?: 0
            readElement(thread, number).copy(
                replies = left("omitted_posts") + shown.size,
                imageCount = left("omitted_images") + shown.count { it.selectFirst(".thread_image_box") != null },
                board = board.code, thread = number,
            )
        }
        // There is always one more page, until one comes back empty.
        return CatalogPage(threads, if (threads.isEmpty()) 0 else Int.MAX_VALUE)
    }

    override fun readSearch(source: Reader, board: Board, page: Int): SearchPage {
        val document = page(source)
        val note = document.selectFirst(".alert")?.text()?.removePrefix("×")?.trim()?.takeIf { it.isNotEmpty() }
        val posts = document.select("article.post[id]").mapNotNull { post ->
            val number = post.id().toLongOrNull() ?: return@mapNotNull null
            val thread = post.select("a[href]").firstNotNullOfOrNull { threadInLink.find(it.attr("href")) } ?: return@mapNotNull null
            readElement(post, number).copy(board = post.attr("data-board").ifEmpty { board.code }, thread = thread.groupValues[1].toLong())
        }
        val more = document.select(".paginate a[href]").any { link ->
            (Regex("""/page/(\d+)""").find(link.attr("href"))?.groupValues?.get(1)?.toIntOrNull() ?: 0) > page
        }
        return SearchPage(posts, more, note)
    }

    /** A post on a web page of the archive. */
    private fun readElement(post: Element, number: Long): Post {
        fun text(name: String) = post.selectFirst(".$name")?.text()?.trim()?.takeIf { it.isNotEmpty() }
        val seconds = post.selectFirst("time[datetime]")?.attr("datetime")
            ?.let { runCatching { OffsetDateTime.parse(it).toEpochSecond() }.getOrNull() } ?: 0L
        return Post(
            number, text("post_title"), text("post_author"), comment(post.selectFirst(".text")?.html()), seconds, 0, 0,
            sticky = post.selectFirst(".icon-pushpin") != null, closed = post.selectFirst(".icon-lock") != null,
            image = post.selectFirst(".thread_image_box")?.let(::readPicture),
            poster = Poster(text("post_tripcode"), text("poster_hash")?.removePrefix("ID:")),
        )
    }

    private fun readPicture(box: Element): PostImage? {
        val spoiler = box.selectFirst(".spoiler_box") != null
        val picture = box.selectFirst("img")
        val thumbnail = full(picture?.attr("data-src")?.ifEmpty { null } ?: picture?.attr("src"))
        val file = full(box.selectFirst("a.thread_image_link")?.attr("href")) ?: thumbnail ?: return null
        val (size, width, height) = readFileInfo(box.selectFirst(".post_file")?.text().orEmpty())
        val name = box.selectFirst(".post_file_filename")?.let { it.attr("title").ifEmpty { it.text() } }.orEmpty()
        return PostImage(
            name.substringBeforeLast('.').ifEmpty { file.substringAfterLast('/').substringBeforeLast('.') }, extensionOf(file),
            if (spoiler) SPOILER_PICTURE else thumbnail ?: file, file, spoiler, size, width, height,
        )
    }
}

/** The older program, today only used by Warosu. It has web pages and nothing for programs. */
class Fuuka(address: String, nickname: String, boards: String, search: String) : Archive(address, nickname, boards, search) {
    override fun catalogUrl(board: String, page: Int) = if (page == 1) "$address/$board/" else "$address/$board/?task=page&page=$page"
    override fun threadUrl(board: String, thread: Long) = threadPage(board, thread)
    override val threadIsPage get() = true
    override fun postPage(board: String, thread: Long, post: Long) = "${threadPage(board, thread)}#p$post"

    override fun searchUrl(board: String, text: String, subject: String, page: Int) =
        "$address/$board/?task=search&ghost=yes&offset=${(page - 1) * PER_PAGE}" +
            (if (text.isNotBlank()) "&search_text=${encoded(text.trim())}" else "") +
            (if (subject.isNotBlank()) "&search_subject=${encoded(subject.trim())}" else "")

    override fun readThread(source: Reader, board: Board): List<Post> {
        val form = postForm(source)
        val posts = (form.select("div.comment").take(1) + form.select("td.comment.reply")).mapNotNull(::readPost)
        if (posts.isEmpty()) throw PageGone("The archive has no such thread.")
        return finished(posts, board)
    }

    override fun readCatalog(source: Reader, board: Board): CatalogPage {
        val threads = postForm(source).select("div.comment").mapNotNull(::readPost)
        return CatalogPage(threads.map { it.copy(board = board.code, thread = it.number) }, if (threads.isEmpty()) 0 else Int.MAX_VALUE)
    }

    override fun readSearch(source: Reader, board: Board, page: Int): SearchPage {
        val posts = postForm(source).select("td.reply").mapNotNull { cell ->
            val thread = cell.select("a[href]").firstNotNullOfOrNull { threadInLink.find(it.attr("href")) } ?: return@mapNotNull null
            readPost(cell)?.copy(board = board.code, thread = thread.groupValues[1].toLong())
        }
        return SearchPage(posts, posts.size >= PER_PAGE)
    }

    private fun postForm(source: Reader) = page(source).selectFirst("form[id~=(?i)^postform$]")
        ?: throw IOException("The archive sent a page this app cannot read.")

    private fun readPost(element: Element): Post? {
        val id = element.selectFirst("[id~=^p\\d+]")?.id()?.removePrefix("p")
            ?: element.select("a[href]").firstNotNullOfOrNull { Regex("""#p(\d+(?:_\d+)?)$""").find(it.attr("href"))?.groupValues?.get(1) }
            ?: return null
        // "123_1" is a post written on the archive itself.
        val number = id.toLongOrNull() ?: return null
        fun text(name: String) = element.selectFirst("span.$name")?.text()?.trim()?.takeIf { it.isNotEmpty() }
        return Post(
            number, text("filetitle"), text("postername"), comment(element.selectFirst("blockquote")?.html()),
            (element.selectFirst("span.posttime")?.attr("title")?.toLongOrNull() ?: 0L) / 1000, 0, 0,
            sticky = false, closed = false, image = readFile(element), poster = Poster(text("postertrip")),
        )
    }

    private fun readFile(element: Element): PostImage? {
        val info = element.selectFirst("span.fileinfo")?.text() ?: return null
        val (size, width, height) = readFileInfo(info)
        val link = element.select("a[href]").firstOrNull { "/data/" in it.attr("href") && it.selectFirst("img") != null } ?: return null
        val file = full(link.attr("href")) ?: return null
        // "File: 694 KB, 2894x4093, name.jpg": the name can hold commas too.
        val name = info.split(',', limit = 3).getOrNull(2)?.trim().orEmpty()
        return PostImage(
            name.substringBeforeLast('.').ifEmpty { file.substringAfterLast('/').substringBeforeLast('.') }, extensionOf(file),
            full(link.selectFirst("img")?.attr("src")) ?: file, file, spoiler = false, size, width, height,
        )
    }

    private companion object {
        const val PER_PAGE = 24
    }
}

/** The archives KurobaEx has turned on. Those it marks as dead are left out. */
internal val ARCHIVES: List<Archive> = listOf(
    FoolFuuka(
        "https://desuarchive.org", "Desuarchive",
        "a aco an c cgl co d fit g gif his int k m mlp mu q qa r9k tg trash vr wsg",
    ),
    FoolFuuka("https://archive.4plebs.org", "4plebs", "adv f hr mlpol mo o pol s4s sp tg trv tv x", otherHosts = listOf("4plebs.org")),
    FoolFuuka("https://arch.b4k.dev", "b4k", "g mlp qb v vg vm vmg vp vrpg vst", "qb v vg vm vmg vrpg vst", listOf("arch.b4k.co")),
    Fuuka(
        "https://warosu.org", "Warosu", "3 biz cgl ck diy fa g ic jp lit sci tg vr vt",
        "biz cgl ck diy fa g ic jp lit sci tg vr vt",
    ),
    FoolFuuka("https://boards.fireden.net", "Fireden", "cm co ic sci tg vip y", "cm co ic sci tg y"),
    FoolFuuka("https://archiveofsins.com", "Archive of Sins", "h hc hm i lgbt r s soc t u"),
    FoolFuuka(
        "https://archived.moe", "Archived.Moe",
        "3 a aco adv an asp b bant biz c can cgl ck cm co cock con d diy e f fa fap fit fitlit g gd gif h hc his hm hr i ic int jp k " +
            "lgbt lit m mlp mlpol mo mtv mu n news o out outsoc p po pol pw q qa qb qst r r9k s s4s sci soc sp spa t tg toy trash " +
            "trv tv u v vg vint vip vmg vp vr vrpg vt w wg wsg wsr x xs y",
        "aco adv an asp b bant c can cgl ck cm cock con d diy e f fap fitlit gd gif h hc his hm hr i ic lgbt lit mlpol mo mtv n news " +
            "o out outsoc p po q qa qst r s soc spa trv u vint vip vrpg w wg wsg wsr x y",
    ),
)
