// Simplified from KurobaEx core-model (ChanBoard, ChanPostBuilder, ChanPostImage). GPLv3.
// https://github.com/K1rakishou/Kuroba-Experimental - adapted 26 December 2026.
package kurobaex.sites

data class Board(
    val code: String,
    val title: String,
    /** True also when the site does not say. */
    val workSafe: Boolean,
    val customSpoilers: Int,
    val site: String = FOURCHAN,
    /** In bytes and letters. 0 when the site does not say. */
    val maxFile: Long = 0,
    val maxVideo: Long = 0,
    val maxComment: Int = 0,
    /** Flags a poster can choose, by their code. */
    val flags: Map<String, String>? = null,
) {
    /** What everything about the board is stored under. */
    val key get() = boardKey(site, code)
    val label get() = boardLabel(key)
    val chan get() = Sites.byName(site)
}

data class PostImage(
    val fileName: String,
    val extension: String,
    val thumbnailUrl: String,
    val imageUrl: String,
    val spoiler: Boolean,
    val size: Long,
    val width: Int = 0,
    val height: Int = 0,
    /** In hexadecimal. Not every site tells it. */
    val md5: String? = null,
)

/** Sites send the hash either as base64 or already as hexadecimal. */
internal fun hexHash(text: String?): String? {
    if (text == null || Regex("[0-9a-fA-F]{32}").matches(text)) return text?.lowercase()
    val bytes = runCatching { java.util.Base64.getDecoder().decode(text) }.getOrNull() ?: return null
    return if (bytes.size == 16) bytes.joinToString("") { "%02x".format(it) } else null
}

/** A small picture beside the name: a country flag, a flag of the board, or a 4chan Pass leaf. */
data class PostIcon(val url: String, val name: String)

/** What a site tells about the writer of a post, besides the name. */
data class Poster(
    val trip: String? = null,
    /** Tells one writer from another within a thread. */
    val id: String? = null,
    /** The colour the site gave the ID, as 0xRRGGBB. */
    val idColor: Int? = null,
    /** "mod", "admin" and the like. */
    val capcode: String? = null,
    val sage: Boolean = false,
    val icons: List<PostIcon> = emptyList(),
)

data class Post(
    val number: Long,
    val subject: String?,
    val name: String?,
    val commentHtml: String?,
    val unixSeconds: Long,
    val replies: Int,
    val imageCount: Int,
    val sticky: Boolean,
    val closed: Boolean,
    val image: PostImage?,
    val lastModified: Long = 0,
    val archived: Boolean = false,
    val bumpLimit: Boolean = false,
    val imageLimit: Boolean = false,
    /** Known for the first post only, and not on every board. */
    val uniqueIps: Int = -1,
    /** Removed from the site while the thread was open here. */
    val deleted: Boolean = false,
    /** Most sites allow several files in one post. */
    val moreImages: List<PostImage> = emptyList(),
    val poster: Poster = Poster(),
    /** Where the post stands. Left out for posts that did not come from a site. */
    val board: String = "",
    val thread: Long = 0,
    /** Only in combined catalogs: the board the thread is really on. */
    val owner: Board? = null,
) {
    val images get() = listOfNotNull(image) + moreImages

    /** The comment in pieces. Many sites write quotes in the same thread as full links, so they are told apart here. */
    val spans: List<Span> by lazy {
        commentSpans(commentHtml).map { span ->
            val target = span.target
            if (target !is ThreadLink || target.site != null || target.board != board || target.thread != thread) span
            else span.copy(target = PostLink(target.post ?: thread))
        }
    }
    val text: String by lazy { spans.joinToString("") { it.text } }
}

/** One line of a board's archive. */
data class ArchivedThread(val number: Long, val text: String)
