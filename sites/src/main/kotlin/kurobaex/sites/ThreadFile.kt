// Storing and exporting whole threads. The export follows KurobaEx's ExportDownloadedThreadAsHtmlUseCase.kt. GPLv3.
// https://github.com/K1rakishou/Kuroba-Experimental - adapted 28 December 2026.
package kurobaex.sites

import com.google.gson.Gson
import java.io.Reader
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

/** A post as it is written to disk. Every field has a default, so files of older versions stay readable. */
private class StoredPost(
    val number: Long = 0,
    val subject: String? = null,
    val name: String? = null,
    val comment: String? = null,
    val time: Long = 0,
    val replies: Int = 0,
    val imageCount: Int = 0,
    val sticky: Boolean = false,
    val closed: Boolean = false,
    val archived: Boolean = false,
    val bumpLimit: Boolean = false,
    val imageLimit: Boolean = false,
    val uniqueIps: Int = -1,
    val deleted: Boolean = false,
    val images: List<PostImage> = emptyList(),
    val trip: String? = null,
    val id: String? = null,
    val idColor: Int? = null,
    val capcode: String? = null,
    val sage: Boolean = false,
    val icons: List<PostIcon> = emptyList(),
    val board: String = "",
    val thread: Long = 0,
)

private class StoredThread(val format: Int = 1, val posts: List<StoredPost> = emptyList())

fun writeThreadFile(posts: List<Post>): String = Gson().toJson(
    StoredThread(posts = posts.map {
        StoredPost(
            it.number, it.subject, it.name, it.commentHtml, it.unixSeconds, it.replies, it.imageCount, it.sticky, it.closed,
            it.archived, it.bumpLimit, it.imageLimit, it.uniqueIps, it.deleted, it.images,
            it.poster.trip, it.poster.id, it.poster.idColor, it.poster.capcode, it.poster.sage, it.poster.icons, it.board, it.thread,
        )
    }),
)

fun readThreadFile(json: Reader): List<Post> = Gson().fromJson(json, StoredThread::class.java)?.posts.orEmpty().map {
    Post(
        it.number, it.subject, it.name, it.comment, it.time, it.replies, it.imageCount, it.sticky, it.closed,
        it.images.firstOrNull(), archived = it.archived, bumpLimit = it.bumpLimit, imageLimit = it.imageLimit,
        uniqueIps = it.uniqueIps, deleted = it.deleted, moreImages = it.images.drop(1),
        poster = Poster(it.trip, it.id, it.idColor, it.capcode, it.sage, it.icons), board = it.board, thread = it.thread,
    )
}

const val EXPORT_STYLE = """body { background: #1d1f21; color: #c5c8c6; font: 14px Arial, sans-serif; }
a { color: #81a2be; }
.post { background: #282a2e; border: 1px solid #2d2f33; margin: 4px 0; padding: 6px 10px; overflow: hidden; }
.op { background: none; border: 0; }
.post:target { border-color: #81a2be; }
.subject { color: #b294bb; font-weight: bold; }
.name { color: #c5c8c6; font-weight: bold; }
.deleted { color: #cc6666; }
.file { float: left; margin: 4px 16px 4px 0; font-size: 12px; }
.file img { display: block; max-width: 250px; max-height: 250px; margin-top: 3px; }
.comment { margin: 8px 20px; white-space: pre-wrap; overflow-wrap: anywhere; }
.green { color: #b5bd68; }
.spoiler { background: #000; color: #000; }
.spoiler:hover { color: #fff; }
.heading { color: #cc6666; font-weight: bold; }
"""

/**
 * A web page of the thread. [fileOf] and [thumbnailOf] give the place of a saved file beside the page, or null when
 * it was not saved. Unlike KurobaEx, the site's own markup is not copied: a page from a stranger could hold scripts.
 */
fun threadAsHtml(posts: List<Post>, fileOf: (PostImage) -> String?, thumbnailOf: (PostImage) -> String?): String = buildString {
    val time = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss").withZone(ZoneId.systemDefault())
    val numbers = posts.mapTo(HashSet()) { it.number }
    val title = posts.firstOrNull()?.let { it.subject ?: "No.${it.number}" }.orEmpty()
    append("<!DOCTYPE html>\n<html><head><meta charset=\"utf-8\"><title>${escaped(title)}</title>")
    append("<link rel=\"stylesheet\" href=\"thread.css\"></head>\n<body>\n")
    posts.forEachIndexed { place, post ->
        append("<div class=\"post${if (place == 0) " op" else ""}\" id=\"p${post.number}\"><div>")
        post.subject?.let { append("<span class=\"subject\">${escaped(it)}</span> ") }
        append("<span class=\"name\">${escaped(listOfNotNull(post.name ?: "Anonymous", post.poster.trip).joinToString(" "))}</span> ")
        append("${time.format(Instant.ofEpochSecond(post.unixSeconds))} No. ${post.number}")
        if (post.deleted) append(" <span class=\"deleted\">deleted</span>")
        append("</div>\n")
        for (image in post.images) {
            val file = fileOf(image)
            val size = if (image.width > 0) ", ${image.width}x${image.height}" else ""
            val label = escaped("${image.fileName}.${image.extension}, ${readableSize(image.size)}$size")
            append("<div class=\"file\">")
            append(if (file == null) "$label (not saved)" else "<a href=\"${escaped(file)}\">$label</a>")
            thumbnailOf(image)?.let { small ->
                val picture = "<img src=\"${escaped(small)}\" alt=\"\" loading=\"lazy\">"
                append(if (file == null) picture else "<a href=\"${escaped(file)}\">$picture</a>")
            }
            append("</div>\n")
        }
        append("<div class=\"comment\">")
        for (span in post.spans) {
            val style = when (span.kind) {
                SpanKind.GREENTEXT -> "green"
                SpanKind.SPOILER -> "spoiler"
                SpanKind.HEADING -> "heading"
                SpanKind.DEAD_QUOTE -> "deleted"
                else -> null
            }
            val link = when (val target = span.target) {
                is PostLink -> "#p${target.post}".takeIf { target.post in numbers }
                is WebLink -> target.url.takeIf { it.startsWith("https://") || it.startsWith("http://") }
                else -> null
            }
            val text = escaped(span.text)
            val inner = if (style == null) text else "<span class=\"$style\">$text</span>"
            append(if (link == null) inner else "<a href=\"${escaped(link)}\">$inner</a>")
        }
        append("</div></div>\n")
    }
    append("</body></html>\n")
}

private fun escaped(text: String) =
    text.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;").replace("\"", "&quot;")

fun readableSize(bytes: Long): String = when {
    bytes < 1024 -> "$bytes B"
    bytes < 1024 * 1024 -> "${bytes / 1024} KB"
    else -> "%.2f MB".format(Locale.ENGLISH, bytes / 1024.0 / 1024.0)
}
