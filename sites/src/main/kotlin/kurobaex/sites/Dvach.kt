// Adapted from KurobaEx: DvachApi.kt, DvachEndpoints.kt and DvachBoardsRequest.kt (GPLv3).
package kurobaex.sites

import com.google.gson.JsonObject
import com.google.gson.JsonParser
import java.io.IOException
import java.io.Reader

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
        return Post(
            number, item.text("subject")?.let(::unescape), item.text("name")?.let(::unescape)?.takeIf { it != "Аноним" },
            item.text("comment"), item.number("timestamp"),
            // The site counts the first post too.
            replies = (item.number("posts_count") - 1).coerceAtLeast(0).toInt(), imageCount = item.number("files_count").toInt(),
            sticky = item.flag("sticky"), closed = item.flag("closed"), image = files.firstOrNull(),
            lastModified = item.number("lasthit"), moreImages = files.drop(1),
        )
    }

    private fun readFile(file: JsonObject): PostImage? {
        val path = file.text("path")?.removePrefix("/") ?: return null
        val stored = file.text("name") ?: return null
        val name = file.text("fullname")?.let(::unescape) ?: stored
        return PostImage(
            name.substringBeforeLast('.'), stored.substringAfterLast('.', ""),
            "$address/${file.text("thumbnail")?.removePrefix("/") ?: path}", "$address/$path", spoiler = false,
            file.number("size") * 1024, file.number("width").toInt(), file.number("height").toInt(),
        )
    }
}
