// Adapted from KurobaEx: DvachApi.kt, DvachEndpoints.kt and DvachBoardsRequest.kt (GPLv3).
package kurobaex.sites

import com.google.gson.JsonObject
import com.google.gson.JsonParser
import org.jsoup.Jsoup
import java.io.IOException
import java.io.Reader

private val colorStyle = Regex("""color:rgb\((\d{1,3}),(\d{1,3}),(\d{1,3})\)""")

object Dvach : ChanSite("2ch.hk", "https://2ch.life", listOf("2ch.hk", "2ch.su", "2ch.pm")) {
    override val nickname get() = "Dvach"

    override fun boardsUrl(page: Int) = "$address/api/mobile/v2/boards"
    override fun catalogUrl(board: String, page: Int) = "$address/$board/catalog.json"
    override fun threadUrl(board: String, thread: Long) = "$address/$board/res/$thread.json"

    override fun readCatalog(source: Reader, board: Board): CatalogPage {
        val threads = content(source).objects("threads").mapNotNull { readPost(it) }
        return CatalogPage(threads.map { it.copy(board = board.code, thread = it.number) })
    }

    override fun readThread(source: Reader, board: Board): List<Post> {
        val root = content(source)
        val posts = root.objects("threads").firstOrNull()?.objects("posts").orEmpty().mapNotNull { readPost(it) }
        val limit = (root.get("board") as? JsonObject)?.number("bump_limit") ?: 0L
        val people = if (root.has("unique_posters")) root.number("unique_posters").toInt() else -1
        return placed(posts, board).mapIndexed { place, post ->
            if (place > 0) post
            else post.copy(uniqueIps = people, bumpLimit = limit > 0 && posts.size > limit && !post.sticky)
        }
    }

    private fun content(source: Reader): JsonObject {
        val root = JsonParser.parseReader(source) as JsonObject
        val error = root.get("error") as? JsonObject
        when (val code = error?.number("code")?.toInt() ?: 0) {
            0 -> return root
            -2 -> throw PageGone("Board does not exist")
            -3 -> throw PageGone("Thread does not exist")
            -4 -> throw IOException("No access")
            -7 -> throw IOException("Thread is closed")
            -41 -> throw IOException("Board is closed")
            -42 -> throw IOException("Board is VIP (passcode) only")
            else -> throw IOException(error?.text("message") ?: "The site answered with error $code")
        }
    }

    private fun readPost(item: JsonObject): Post? {
        val number = item.number("num").takeIf { it > 0 } ?: return null
        val files = item.objects("files").mapNotNull(::readFile)
        // On boards with IDs the name reads: Аноним ID: <span style="color:rgb(1,2,3);">Some Animal</span>
        val label = Jsoup.parseBodyFragment(item.text("name")?.let(::unescape).orEmpty()).body()
        val id = label.selectFirst("span")
        val name = (if (id != null) label.ownText().trim().removeSuffix("ID:").trim() else label.text()).takeIf { it.isNotEmpty() && it != "Аноним" }
        val color = id?.attr("style")?.replace(" ", "")?.let { colorStyle.find(it) }?.destructured?.let { (red, green, blue) ->
            (red.toInt() and 255 shl 16) or (green.toInt() and 255 shl 8) or (blue.toInt() and 255)
        }
        val trip = item.text("trip")
        // Marks of the staff look like "!!%adm%!!".
        val staff = trip?.takeIf { it.startsWith("!!%") }?.removePrefix("!!%")?.removeSuffix("%!!")
        val icons = Jsoup.parseBodyFragment(item.text("icon").orEmpty()).select("img[src]").map { picture ->
            val path = picture.attr("src").removePrefix("/")
            PostIcon("$address/$path", picture.attr("title").ifEmpty { path.substringAfterLast('/').substringBeforeLast('.') })
        }
        return Post(
            number, item.text("subject")?.let(::unescape), name,
            item.text("comment"), item.number("timestamp"),
            // The site counts the first post too.
            replies = (item.number("posts_count") - 1).coerceAtLeast(0).toInt(), imageCount = item.number("files_count").toInt(),
            sticky = item.flag("sticky"), closed = item.flag("closed"), image = files.firstOrNull(),
            lastModified = item.number("lasthit"), moreImages = files.drop(1),
            poster = Poster(
                if (staff == null) trip else null, id?.text()?.takeIf { it.isNotEmpty() }, color, staff,
                sage = item.text("email").orEmpty().contains("sage", true), icons = icons,
            ),
        )
    }

    private fun readFile(file: JsonObject): PostImage? {
        val path = file.text("path")?.removePrefix("/") ?: return null
        val stored = file.text("name") ?: return null
        val name = file.text("fullname")?.let(::unescape) ?: stored
        return PostImage(
            name.substringBeforeLast('.'), stored.substringAfterLast('.', ""),
            "$address/${file.text("thumbnail")?.removePrefix("/") ?: path}", "$address/$path", spoiler = false,
            file.number("size") * 1024, file.number("width").toInt(), file.number("height").toInt(), hexHash(file.text("md5")),
        )
    }
}
