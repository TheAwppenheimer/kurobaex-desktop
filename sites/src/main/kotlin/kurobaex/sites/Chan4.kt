// Adapted from KurobaEx: FutabaSiteApi.kt, Chan4Endpoints.kt and Chan4BoardsRequest.kt (GPLv3).
// https://github.com/K1rakishou/Kuroba-Experimental - adapted 26 December 2026.
package kurobaex.sites

import com.google.gson.stream.JsonReader
import org.jsoup.Jsoup
import org.jsoup.parser.Parser
import java.io.Reader

object Chan4 : ChanSite(FOURCHAN, "https://boards.4chan.org", listOf("4chan.org", "4channel.org")) {
    /** Changed only by the build check, which must not depend on the real site. */
    var api = "https://a.4cdn.org"
    var files = "https://i.4cdn.org"

    init {
        active = true
    }

    override fun boardsUrl(page: Int) = "$api/boards.json"

    override fun catalogUrl(board: String, page: Int) = "$api/$board/catalog.json"

    override fun threadUrl(board: String, thread: Long) = "$api/$board/thread/$thread.json"

    override fun pagesUrl(board: String) = "$api/$board/threads.json"

    /** A web page: 4chan has no program interface with the text of archived threads. */
    override fun archiveUrl(board: String) = "$address/$board/archive"

    override fun threadPage(board: String, thread: Long) = "$address/$board/thread/$thread"

    override fun postPage(board: String, thread: Long, post: Long) = "${threadPage(board, thread)}#p$post"

    override fun readBoards(source: Reader): BoardsPage {
        val boards = mutableListOf<Board>()
        JsonReader(source).use { reader ->
            reader.readFields { key ->
                if (key != "boards") return@readFields reader.skipValue()
                reader.readArray {
                    var code: String? = null
                    var title = ""
                    var workSafe = false
                    var customSpoilers = -1
                    var maxFile = 0L
                    var maxVideo = 0L
                    var maxComment = 0
                    val flags = LinkedHashMap<String, String>()
                    reader.readFields { field ->
                        when (field) {
                            "board" -> code = reader.nextString()
                            "title" -> title = reader.nextString()
                            "ws_board" -> workSafe = reader.nextInt() == 1
                            "custom_spoilers" -> customSpoilers = reader.nextInt()
                            "max_filesize" -> maxFile = reader.nextLong()
                            "max_webm_filesize" -> maxVideo = reader.nextLong()
                            "max_comment_chars" -> maxComment = reader.nextInt()
                            "board_flags" -> reader.readFields { flags[it] = reader.nextString() }
                            else -> reader.skipValue()
                        }
                    }
                    code?.let { boards.add(Board(it, title, workSafe, customSpoilers, FOURCHAN, maxFile, maxVideo, maxComment, flags.ifEmpty { null })) }
                }
            }
        }
        return BoardsPage(boards)
    }

    /** The catalog is a list of pages, each with a list of threads. */
    override fun readCatalog(source: Reader, board: Board): CatalogPage {
        val threads = mutableListOf<Post>()
        JsonReader(source).use { reader ->
            reader.readArray {
                reader.readFields { key ->
                    if (key == "threads") reader.readArray { readPost(reader, board)?.let(threads::add) }
                    else reader.skipValue()
                }
            }
        }
        return CatalogPage(threads.map { it.copy(board = board.code, thread = it.number) })
    }

    fun countryFlag(code: String) = "https://s.4cdn.org/image/country/${code.lowercase()}.gif"

    fun readArchive(source: Reader): List<ArchivedThread> {
        val rows = Jsoup.parse(source.readText()).getElementById("arc-list")?.select("tbody tr").orEmpty()
        return rows.mapNotNull { row ->
            val cells = row.select("td")
            val number = cells.getOrNull(0)?.text()?.toLongOrNull() ?: return@mapNotNull null
            ArchivedThread(number, cells.getOrNull(1)?.text() ?: return@mapNotNull null)
        }
    }

    /** For each page of a board, the numbers of its threads. */
    fun readPages(source: Reader): List<List<Long>> {
        val pages = mutableListOf<List<Long>>()
        JsonReader(source).use { reader ->
            reader.readArray {
                val threads = mutableListOf<Long>()
                reader.readFields { key ->
                    if (key != "threads") return@readFields reader.skipValue()
                    reader.readArray {
                        reader.readFields { field -> if (field == "no") threads.add(reader.nextLong()) else reader.skipValue() }
                    }
                }
                pages.add(threads)
            }
        }
        return pages
    }

    override fun readThread(source: Reader, board: Board): List<Post> {
        val posts = mutableListOf<Post>()
        JsonReader(source).use { reader ->
            reader.readFields { key ->
                if (key == "posts") reader.readArray { readPost(reader, board)?.let(posts::add) }
                else reader.skipValue()
            }
        }
        return placed(posts, board)
    }

    private fun readPost(reader: JsonReader, board: Board): Post? {
        var number: Long? = null
        var subject: String? = null
        var name: String? = null
        var comment: String? = null
        var time = 0L
        var replies = 0
        var lastModified = 0L
        var archived = false
        var bumpLimit = false
        var imageLimit = false
        var uniqueIps = -1
        var images = 0
        var sticky = false
        var closed = false
        var fileId: String? = null
        var fileName: String? = null
        var extension: String? = null
        var spoiler = false
        var size = 0L
        var width = 0
        var height = 0
        var deleted = false
        var md5: String? = null
        var trip: String? = null
        var id: String? = null
        var capcode: String? = null
        var country: String? = null
        var countryName: String? = null
        var boardFlag: String? = null
        var flagName: String? = null
        var passSince = 0

        reader.readFields { key ->
            when (key) {
                "no" -> number = reader.nextLong()
                "sub" -> subject = Parser.unescapeEntities(reader.nextString(), false)
                "name" -> name = Parser.unescapeEntities(reader.nextString(), false)
                "com" -> comment = reader.nextString()
                "time" -> time = reader.nextLong()
                "archived" -> archived = reader.nextInt() == 1
                "bumplimit" -> bumpLimit = reader.nextInt() == 1
                "imagelimit" -> imageLimit = reader.nextInt() == 1
                "unique_ips" -> uniqueIps = reader.nextInt()
                "last_modified" -> lastModified = reader.nextLong()
                "replies" -> replies = reader.nextInt()
                "images" -> images = reader.nextInt()
                "sticky" -> sticky = reader.nextInt() == 1
                "closed" -> closed = reader.nextInt() == 1
                "tim" -> fileId = reader.nextString()
                "filename" -> fileName = Parser.unescapeEntities(reader.nextString(), false)
                "ext" -> extension = reader.nextString().replace(".", "")
                "spoiler" -> spoiler = reader.nextInt() == 1
                "w" -> width = reader.nextInt()
                "h" -> height = reader.nextInt()
                "fsize" -> size = reader.nextLong()
                "md5" -> md5 = reader.nextString()
                "filedeleted" -> deleted = reader.nextInt() == 1
                "trip" -> trip = reader.nextString()
                "id" -> id = reader.nextString()
                "capcode" -> capcode = reader.nextString()
                "country" -> country = reader.nextString()
                "country_name" -> countryName = Parser.unescapeEntities(reader.nextString(), false)
                "board_flag" -> boardFlag = reader.nextString()
                "flag_name" -> flagName = Parser.unescapeEntities(reader.nextString(), false)
                "since4pass" -> passSince = reader.nextInt()
                else -> reader.skipValue()
            }
        }

        val pictures = "https://s.4cdn.org/image"
        val icons = listOfNotNull(
            country?.let { PostIcon(countryFlag(it), countryName ?: it) },
            boardFlag?.let { PostIcon("$pictures/flags/${board.code}/${it.lowercase()}.gif", flagName ?: it) },
            if (passSince > 0) PostIcon("$pictures/minileaf.gif", "Pass user since $passSince") else null,
        )
        val poster = Poster(trip, id, null, capcode, icons = icons)
        val postNumber = number ?: return null
        val file = fileId
        val ext = extension
        val image = if (file != null && ext != null && !deleted) {
            val thumbnail = when {
                spoiler && board.customSpoilers > 0 -> "https://s.4cdn.org/image/spoiler-${board.code}1.png"
                spoiler -> "https://s.4cdn.org/image/spoiler.png"
                else -> "$files/${board.code}/${file}s.jpg"
            }
            PostImage(fileName ?: file, ext, thumbnail, "$files/${board.code}/$file.$ext", spoiler, size, width, height, hexHash(md5))
        } else {
            null
        }
        return Post(postNumber, subject, name, comment, time, replies, images, sticky, closed, image, lastModified, archived, bumpLimit, imageLimit, uniqueIps, poster = poster)
    }

    private inline fun JsonReader.readFields(field: (String) -> Unit) {
        beginObject()
        while (hasNext()) field(nextName())
        endObject()
    }

    private inline fun JsonReader.readArray(item: () -> Unit) {
        beginArray()
        while (hasNext()) item()
        endArray()
    }
}
