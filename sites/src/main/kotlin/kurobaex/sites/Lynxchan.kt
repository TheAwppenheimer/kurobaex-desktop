// Adapted from KurobaEx: LynxchanApi.kt, LynxchanEndpoints.kt and LynxchanGetBoardsUseCase.kt (GPLv3).
package kurobaex.sites

import com.google.gson.JsonObject
import com.google.gson.JsonParser
import java.io.Reader
import java.time.Instant

/** Sites that run LynxChan. Catalogs come page by page, and so do board lists. */
class Lynxchan(
    name: String,
    address: String,
    otherHosts: List<String> = emptyList(),
    override val cookies: Map<String, String> = emptyMap(),
    override val sendsReferer: Boolean = false,
) : ChanSite(name, address, otherHosts) {
    override fun boardsUrl(page: Int) = "$address/boards.js?json=1&page=$page"
    override fun catalogUrl(board: String, page: Int) = "$address/$board/$page.json"
    override fun threadUrl(board: String, thread: Long) = "$address/$board/res/$thread.json"

    override fun readCatalog(source: Reader, board: Board): CatalogPage {
        val root = content(source)
        val threads = root.objects("threads").mapNotNull(::readPost)
        return CatalogPage(threads.map { it.copy(board = board.code, thread = it.number) }, root.number("pageCount").toInt().coerceAtLeast(1))
    }

    override fun readThread(source: Reader, board: Board): List<Post> {
        val root = content(source)
        return placed((listOf(root) + root.objects("posts")).mapNotNull(::readPost), board)
    }

    private fun content(source: Reader) = (JsonParser.parseReader(source) as JsonObject).let { it.get("data") as? JsonObject ?: it }

    private fun readPost(item: JsonObject): Post? {
        val number = (item.text("threadId") ?: item.text("postId"))?.toDoubleOrNull()?.toLong() ?: return null
        val files = item.objects("files").mapNotNull(::readFile)
        val seconds = item.text("creation")?.let { runCatching { Instant.parse(it).epochSecond }.getOrNull() } ?: 0L
        val omitted = maxOf(item.number("omittedPosts"), item.number("ommitedPosts"))
        // Some versions leave out the semicolon of "&gt;", which confuses HTML readers.
        val comment = strikes(item.text("markdown"))?.replace(Regex("&gt(?!;)"), "&gt;")
        return Post(
            number, item.text("subject")?.let(::unescape), item.text("name")?.let(::unescape), comment, seconds,
            replies = item.objects("posts").size + omitted.toInt(),
            imageCount = item.number("omittedFiles").toInt() + item.objects("posts").sumOf { it.objects("files").size },
            sticky = item.flag("pinned"), closed = item.flag("locked"), image = files.firstOrNull(),
            lastModified = seconds, archived = item.flag("archived"), bumpLimit = item.flag("autoSage"), moreImages = files.drop(1),
            poster = Poster(
                id = item.text("id"), capcode = item.text("signedRole"),
                icons = listOfNotNull(item.text("flag")?.let { path ->
                    item.text("flagName")?.let { PostIcon("$address/${path.removePrefix("/")}", unescape(it)) }
                }),
            ),
        )
    }

    private fun readFile(file: JsonObject): PostImage? {
        val path = file.text("path")?.removePrefix("/") ?: return null
        val thumbnail = file.text("thumb")?.removePrefix("/") ?: path
        val extension = extensions[file.text("mime")] ?: path.substringAfterLast('/').substringAfterLast('.', "").ifEmpty { return null }
        val name = unescape(file.text("originalName") ?: path.substringAfterLast('/')).removeSuffix(".$extension")
        return PostImage(
            name, extension, "$address/$thumbnail", "$address/$path", spoiler = false,
            file.number("size"), file.number("width").toInt(), file.number("height").toInt(),
        )
    }
}

private val extensions = mapOf(
    "image/jpeg" to "jpg", "image/png" to "png", "image/gif" to "gif", "image/webp" to "webp", "image/bmp" to "bmp",
    "image/avif" to "avif", "video/webm" to "webm", "video/mp4" to "mp4", "audio/mpeg" to "mp3", "audio/ogg" to "ogg",
    "application/pdf" to "pdf",
)
