// Simplified from KurobaEx core-model (ChanBoard, ChanPostBuilder, ChanPostImage). GPLv3.
// https://github.com/K1rakishou/Kuroba-Experimental - adapted 26 December 2026.
package kurobaex.sites

data class Board(val code: String, val title: String, val workSafe: Boolean, val customSpoilers: Int)

data class PostImage(
    val fileName: String,
    val extension: String,
    val thumbnailUrl: String,
    val imageUrl: String,
    val spoiler: Boolean,
    val size: Long,
    val width: Int = 0,
    val height: Int = 0,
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
)

/** One line of a board's archive. */
data class ArchivedThread(val number: Long, val text: String)
