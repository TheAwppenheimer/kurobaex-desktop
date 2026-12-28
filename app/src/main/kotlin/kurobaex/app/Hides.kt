package kurobaex.app

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.AlertDialog
import androidx.compose.material.Checkbox
import androidx.compose.material.Text
import androidx.compose.material.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kurobaex.core.KurobaTheme
import kurobaex.sites.Post
import kurobaex.sites.PostHide
import kurobaex.sites.commentSpans

/** Threads and posts the person has hidden or removed. A hidden thread is kept as its first post. */
class Hides(private val dao: HideDao, private val scope: CoroutineScope, saved: List<HideEntity>) {
    private var all by mutableStateOf(
        saved.groupBy { it.board to it.thread }.mapValues { (_, list) ->
            list.associate { it.post to PostHide(it.onlyHide, it.withReplies, it.restored) }
        },
    )

    // Keeps changes to the database in the order they were made.
    private val writing = Mutex()

    val count get() = all.values.sumOf { it.size }

    fun of(board: String, thread: Long): Map<Long, PostHide> = all[board to thread].orEmpty()

    fun ofThread(board: String, thread: Long): PostHide? = of(board, thread)[thread]

    fun put(board: String, thread: Long, post: Long, hide: PostHide) {
        all = all + ((board to thread) to (of(board, thread) + (post to hide)))
        write { dao.put(HideEntity(board, thread, post, hide.onlyHide, hide.withReplies, hide.restored)) }
    }

    fun remove(board: String, thread: Long, post: Long) {
        val left = of(board, thread) - post
        all = if (left.isEmpty()) all - (board to thread) else all + ((board to thread) to left)
        write { dao.remove(board, thread, post) }
    }

    fun clear() {
        all = emptyMap()
        write { dao.clear() }
    }

    private fun write(action: suspend () -> Unit) {
        scope.launch { writing.withLock { action() } }
    }
}

/** What is left of a hidden thread or post: one line. A click brings it back, as in KurobaEx. */
@Composable
fun HiddenLine(theme: KurobaTheme, post: Post, removed: Boolean, onShow: () -> Unit) {
    Text(
        (if (removed) "Removed: " else "Hidden: ") + hiddenTitle(post),
        Modifier.fillMaxWidth().clickable(onClickLabel = "Show again", onClick = onShow).padding(horizontal = 14.dp, vertical = 8.dp),
        color = Color(theme.textHint), fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis,
    )
}

private fun hiddenTitle(post: Post): String {
    val text = commentSpans(post.commentHtml).joinToString("") { it.text }.replace('\n', ' ').trim()
    return listOfNotNull("No.${post.number}", post.subject, text.take(120).ifEmpty { null }).joinToString("  ")
}

/** Asked before hiding a post, because its replies can go with it. */
@Composable
fun HideQuestion(tab: ThreadTab, browser: Browser) {
    val (post, onlyHide) = tab.hideQuestion ?: return
    val action = if (onlyHide) "hide" else "remove"
    val hasReplies = tab.replies[post].orEmpty().isNotEmpty()
    fun act(withReplies: Boolean) {
        browser.hides.put(tab.board.code, tab.number, post, PostHide(onlyHide, withReplies))
        tab.hideQuestion = null
    }
    AlertDialog(
        onDismissRequest = { tab.hideQuestion = null },
        text = {
            Text(
                if (hasReplies) "Would you like to $action the whole reply chain with future replies as well?"
                else "Would you like to $action future replies to this post as well?",
            )
        },
        confirmButton = {
            val title = action.replaceFirstChar { it.uppercase() }
            TextButton(onClick = { act(false) }) { Text("$title post") }
            TextButton(onClick = { act(true) }) { Text(if (hasReplies) "$title whole chain" else "$title future replies") }
        },
        dismissButton = { TextButton(onClick = { tab.hideQuestion = null }) { Text("Cancel") } },
    )
}

/** The list of what is hidden (true) or removed (false), to bring some of it back. */
@Composable
fun HiddenList(theme: KurobaTheme, what: String, posts: List<Pair<Post, Boolean>>, onRestore: (List<Post>) -> Unit, onClose: () -> Unit) {
    var chosen by remember { mutableStateOf(emptySet<Long>()) }
    AlertDialog(
        onDismissRequest = onClose,
        text = {
            if (posts.isEmpty()) return@AlertDialog Text("No hidden/removed $what found")
            val scroll = rememberScrollState()
            Column(Modifier.width(560.dp).heightIn(max = 480.dp).dragToScroll(scroll).verticalScroll(scroll)) {
                posts.forEach { (post, onlyHide) ->
                    val number = post.number
                    Row(
                        Modifier.fillMaxWidth().clickable { chosen = if (number in chosen) chosen - number else chosen + number }.padding(6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Checkbox(number in chosen, onCheckedChange = null)
                        Column(Modifier.padding(start = 10.dp)) {
                            Text(hiddenTitle(post), maxLines = 2, overflow = TextOverflow.Ellipsis, fontSize = 14.sp)
                            Text(if (onlyHide) "Hidden" else "Removed", color = Color(theme.textHint), fontSize = 12.sp)
                        }
                    }
                }
            }
        },
        confirmButton = {
            if (posts.isNotEmpty()) {
                TextButton(onClick = { chosen = posts.map { it.first.number }.toSet() }) { Text("Select all") }
                TextButton(enabled = chosen.isNotEmpty(), onClick = {
                    onRestore(posts.map { it.first }.filter { it.number in chosen })
                    onClose()
                }) { Text("Restore") }
            }
        },
        dismissButton = { TextButton(onClick = onClose) { Text("Close") } },
    )
}
