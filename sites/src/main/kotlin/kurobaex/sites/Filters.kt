// Filters for posts. Rules from KurobaEx's FilterEngine.kt and ChanFilter.kt. GPLv3.
// https://github.com/K1rakishou/Kuroba-Experimental - adapted 28 December 2026.
package kurobaex.sites

import kurobaex.core.compilePattern
import kurobaex.core.serverName
import java.util.regex.Pattern

enum class FilterPart(val title: String) {
    COMMENT("Comment"), SUBJECT("Subject"), NAME("Name"), TRIPCODE("Tripcode"), ID("Poster ID"),
    FILENAME("File name"), COUNTRY("Country code"), IMAGE("Image hash"),
}

enum class FilterAction(val title: String) {
    HIDE("Hide"), HIGHLIGHT("Highlight"), REMOVE("Remove"), WATCH("Watch"), AVOID_WATCH("Avoid watch");

    val isWatch get() = this == WATCH || this == AVOID_WATCH
}

/** Every field has a default, so filters saved by an older version stay readable. */
data class PostFilter(
    val pattern: String = "",
    val parts: Set<FilterPart> = setOf(FilterPart.COMMENT, FilterPart.SUBJECT),
    val action: FilterAction = FilterAction.HIDE,
    val enabled: Boolean = true,
    /** Board keys. Empty means all boards. */
    val boards: Set<String> = emptySet(),
    /** 0xRRGGBB, for highlighting. */
    val color: Int = 0xE0A030,
    val note: String = "",
    val withReplies: Boolean = false,
    val onlyFirst: Boolean = false,
    val onlyMine: Boolean = false,
    val emptyComments: Boolean = false,
    val notify: Boolean = false,
) {
    /** What is wrong with it, or null. */
    fun problem(): String? = when {
        parts.isEmpty() -> "No filter type selected"
        action.isWatch && boards.isEmpty() -> "Watch filters need boards of their own."
        action.isWatch && !(parts - setOf(FilterPart.COMMENT, FilterPart.SUBJECT)).isEmpty() -> "Watch filters can only look at comments and subjects."
        action.isWatch && boards.any { Sites.byName(siteOf(it)) is Archive } -> "Archives cannot be watched."
        else -> runCatching { compilePattern(pattern) }.exceptionOrNull()?.message
    }
}

/** What the filters say about one post. Null fields: nothing. */
data class Verdict(val hide: PostHide? = null, val color: Int? = null)

/** Filters ready for use. Those that cannot be read are left out. */
class FilterSet(filters: List<PostFilter>) {
    private class Ready(val filter: PostFilter, val pattern: Pattern)

    private val ready = filters.filter { it.enabled && it.problem() == null }.map { Ready(it, patternOf(it)) }
    val watched: Set<String> = ready.filter { it.filter.action == FilterAction.WATCH }.flatMapTo(LinkedHashSet()) { it.filter.boards }

    fun judge(board: String, post: Post, isFirst: Boolean, isMine: Boolean): Verdict {
        // Staff posts and pinned threads are never touched, as in KurobaEx.
        if (post.poster.capcode != null || post.sticky) return NOTHING
        var hide: PostHide? = null
        var color: Int? = null
        for ((filter, pattern) in ready.map { it.filter to it.pattern }) {
            if (filter.action.isWatch || (filter.boards.isNotEmpty() && board !in filter.boards)) continue
            if ((filter.onlyFirst && !isFirst) || (filter.onlyMine && !isMine)) continue
            if (filter.action == FilterAction.HIGHLIGHT && color != null || filter.action != FilterAction.HIGHLIGHT && hide?.onlyHide == false) continue
            if (!matches(filter, pattern, post)) continue
            when (filter.action) {
                FilterAction.HIGHLIGHT -> color = filter.color
                FilterAction.REMOVE -> hide = PostHide(onlyHide = false, withReplies = filter.withReplies)
                else -> if (hide == null) hide = PostHide(onlyHide = true, withReplies = filter.withReplies)
            }
        }
        return if (hide == null && color == null) NOTHING else Verdict(hide, color)
    }

    /** The filter that wants this thread bookmarked, or null. */
    fun watches(board: String, thread: Post): PostFilter? {
        fun find(action: FilterAction) = ready.firstOrNull {
            it.filter.action == action && board in it.filter.boards && matches(it.filter, it.pattern, thread)
        }?.filter
        return if (find(FilterAction.AVOID_WATCH) != null) null else find(FilterAction.WATCH)
    }

    private companion object {
        val NOTHING = Verdict()

        fun patternOf(filter: PostFilter): Pattern {
            val pattern = compilePattern(filter.pattern)
            if (FilterPart.COUNTRY !in filter.parts) return pattern
            return Pattern.compile(pattern.pattern(), pattern.flags() or Pattern.CASE_INSENSITIVE)
        }
    }
}

private fun matches(filter: PostFilter, pattern: Pattern, post: Post): Boolean {
    if (filter.emptyComments && post.text.isBlank()) return true
    fun found(part: FilterPart, text: String?) = part in filter.parts && !text.isNullOrEmpty() && pattern.matcher(text).find()
    return found(FilterPart.COMMENT, post.text) || found(FilterPart.SUBJECT, post.subject) || found(FilterPart.NAME, post.name) ||
        found(FilterPart.TRIPCODE, post.poster.trip) || found(FilterPart.ID, post.poster.id) ||
        post.images.any { found(FilterPart.IMAGE, it.md5) } ||
        found(FilterPart.FILENAME, post.images.joinToString(" ") { "${it.fileName}.${it.extension}" }) ||
        post.poster.icons.any { found(FilterPart.COUNTRY, serverName(it.url).substringBeforeLast('.')) }
}
