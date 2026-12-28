package kurobaex.app

import androidx.compose.material.Checkbox
import androidx.compose.material.DropdownMenuItem
import androidx.compose.material.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.foundation.layout.padding
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/** A yes/no setting that is saved as soon as it changes. */
class Option(private val key: String, default: Boolean, private val options: Options) {
    private var current by mutableStateOf(options.saved[key]?.toBooleanStrictOrNull() ?: default)
    var on: Boolean
        get() = current
        set(value) {
            current = value
            options.save(key, value.toString())
        }
}

/** A number that is saved as soon as it changes. */
class Amount(private val key: String, default: Int, val range: IntRange, private val options: Options) {
    private var current by mutableStateOf(options.saved[key]?.toIntOrNull()?.coerceIn(range) ?: default)
    var value: Int
        get() = current
        set(new) {
            current = new.coerceIn(range)
            options.save(key, current.toString())
        }
}

/** A short text, saved as soon as it changes. */
class Words(private val key: String, default: String, private val options: Options) {
    private var current by mutableStateOf(options.saved[key] ?: default)
    var value: String
        get() = current
        set(new) {
            current = new
            options.save(key, new)
        }
}

/** One of a few values, saved as soon as it changes. */
class Choice<T : Enum<T>>(private val key: String, default: T, val values: List<T>, private val options: Options) {
    private var current by mutableStateOf(values.firstOrNull { it.name == options.saved[key] } ?: default)
    var value: T
        get() = current
        set(new) {
            current = new
            options.save(key, new.name)
        }
}

enum class PullAction(val title: String) {
    SAVE("Download the file"), CLOSE("Close the viewer"), ALBUM("Open the album"), NOTHING("Nothing")
}

enum class ViewerButton(val title: String) {
    GO_TO_POST("Go to post"), REPLIES("Replies"), RELOAD("Reload"), DOWNLOAD("Download")
}

/** Settings of the side panel and the viewer. The defaults are KurobaEx's. */
class Options(val saved: Map<String, String>, val save: (String, String) -> Unit) {
    private fun option(key: String, default: Boolean) = Option(key, default, this)

    val drawerGrid = option("drawer-grid", true)
    val drawerMoveToTop = option("drawer-move-to-top", true)
    val drawerHistory = option("drawer-history", true)
    val drawerDeleteButton = option("drawer-delete-button", true)
    val restoreCatalog = option("restore-catalog", true)
    val restoreThread = option("restore-thread", true)

    val autoRefresh = option("auto-refresh", true)
    val markUnseen = option("mark-unseen-posts", true)
    val markSeenThreads = option("mark-seen-threads", true)

    /** On by default here; KurobaEx leaves it off to save a phone's battery. */
    val watchBookmarks = option("watch-bookmarks", true)
    val notifyReplies = option("notify-replies", true)
    val notifyPosts = option("notify-new-posts", false)
    val notifyLastPage = option("notify-last-page", false)
    val stayInTray = option("stay-in-tray", false)
    val backgroundMinutes = Amount("background-minutes", 5, 1..60, this)

    val secureDns = option("dns-over-https", false)
    val userAgent = Words("user-agent", "", this)

    val defaultName = Words("post-default-name", "", this)
    val bookmarkOwn = option("post-bookmark-thread", true)

    val textSize = Amount("text-percent", 100, 60..200, this)
    val catalogColumns = Amount("catalog-columns", 0, 0..12, this)
    val textOnly = option("text-only", false)
    val picturesRight = option("pictures-right", false)
    val firstFileOnly = option("first-file-only", false)
    val askLinks = option("ask-links", false)
    val linkWithTitle = option("titles-with-link", false)
    val randomNames = option("post-random-names", false)
    val groupWatched = option("watch-filter-groups", false)

    val markMine = option("scrollbar-mine", true)
    val markReplies = option("scrollbar-replies", true)
    val markCrossThread = option("scrollbar-cross-thread", false)
    val markDeleted = option("scrollbar-deleted", false)
    val markHot = option("scrollbar-hot", false)

    val youtubeTitles = option("titles-youtube", true)
    val soundcloudTitles = option("titles-soundcloud", true)
    val streamableTitles = option("titles-streamable", true)

    /** Off as in KurobaEx. */
    val watchFilters = option("watch-filters", false)
    val filterMinutes = Amount("filter-watch-minutes", 60, 5..720, this)

    val bookmarksGrid = option("bookmarks-grid", false)
    val bookmarksReversed = option("bookmarks-reversed", false)
    val inactiveToBottom = option("bookmarks-inactive-bottom", true)
    val repliesToTop = option("bookmarks-replies-top", true)
    private var order by mutableStateOf(BookmarkOrder.entries.firstOrNull { it.name == saved["bookmark-order"] } ?: BookmarkOrder.CUSTOM)
    var bookmarkOrder: BookmarkOrder
        get() = order
        set(value) {
            order = value
            save("bookmark-order", value.name)
        }

    /** Moving by hand makes sense only in the plain custom order. */
    val canShift get() = order == BookmarkOrder.CUSTOM && !bookmarksReversed.on

    val drawerBookmarks = option("drawer-bookmarks", true)
    val bookmarkGoesWithHistory = option("delete-bookmark-with-history", false)
    val historyGoesWithBookmark = option("delete-history-with-bookmark", false)

    val showAnonymous = option("show-anonymous", false)
    val hideNames = option("hide-names", false)
    val hideIds = option("hide-ids", false)
    val fileInfo = option("post-file-info", true)

    /** KurobaEx shows "5 minutes ago" unless told otherwise. There is more room here. */
    val fullDate = option("post-full-date", true)

    /** Between two updates of a thread that is being kept. */
    val threadMinutes = Amount("thread-download-minutes", 60, 10..240, this)

    val dragToScroll = option("drag-to-scroll", true)
    val albumGrid = option("album-grid", false)
    val albumDetails = option("album-details", true)

    /** 0 means as many as fit. */
    val albumColumns = Amount("album-columns", 0, 0..10, this)

    /** Everything on screen, in percent. */
    val zoom = Amount("zoom", 100, 50..200, this)

    /** Thumbnails in catalogs and threads. 100 is KurobaEx's largest size on a phone. */
    val thumbnails = Amount("thumbnail-percent", 175, 75..250, this)

    /** The catalog's share of the window, in tenths of a percent. */
    val split = Amount("split", 333, 150..800, this)

    val transparency = option("viewer-transparency", false)
    val revealSpoilers = option("viewer-reveal-spoilers", true)

    /** How much disk space viewed files may take. */
    val cacheMegabytes = Amount("cache-megabytes", 500, 100..5000, this)
    val prefetch = option("prefetch-media", false)
    val prefetchMegabytes = Amount("prefetch-megabytes", 5, 1..50, this)

    /** What pulling a file up or down does. The defaults are KurobaEx's. */
    val pullUp = Choice("viewer-pull-up", PullAction.CLOSE, PullAction.entries, this)
    val pullDown = Choice("viewer-pull-down", PullAction.SAVE, PullAction.entries, this)

    private var buttons by mutableStateOf(
        saved["viewer-buttons"].orEmpty().split(',').mapNotNull { name -> ViewerButton.entries.firstOrNull { it.name == name } }
            .takeIf { it.toSet() == ViewerButton.entries.toSet() } ?: ViewerButton.entries,
    )
    var viewerButtons: List<ViewerButton>
        get() = buttons
        set(value) {
            buttons = value
            save("viewer-buttons", value.joinToString(",") { it.name })
        }

    /** Off as in KurobaEx, because the sounds come from other file hosts, which then see the person's address. */
    val soundPosts = option("viewer-sound-posts", false)
    val loop = option("video-loop", true)
    val startMuted = option("video-start-muted", true)
    val resetToStart = option("video-reset-to-start", false)
    val nextAfterDownload = option("viewer-next-after-download", false)
    val pauseInBackground = option("viewer-pause-in-background", true)
    /** Off: one file ahead and behind. On: two. */
    val preloadTwo = option("viewer-preload-two", false)
}

@Composable
fun OptionItem(title: String, option: Option) {
    DropdownMenuItem(onClick = { option.on = !option.on }) {
        Checkbox(option.on, onCheckedChange = null)
        Text(title, Modifier.padding(start = 10.dp), fontSize = 14.sp)
    }
}

/** An entry of KurobaEx's menu that this app does not have yet. */
@Composable
fun MissingItem(title: String, reason: String = "not built yet") {
    DropdownMenuItem(enabled = false, onClick = {}) { Text("$title ($reason)", fontSize = 14.sp) }
}
