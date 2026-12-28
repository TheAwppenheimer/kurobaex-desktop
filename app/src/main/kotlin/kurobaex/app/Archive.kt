package kurobaex.app

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.material.OutlinedTextField
import androidx.compose.material.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.Job
import kurobaex.core.KurobaTheme
import kurobaex.sites.ArchivedThread

/** The open list of a board's archived threads. */
class BoardArchive {
    var threads by mutableStateOf(Loadable<ArchivedThread>(loading = true))
    var search by mutableStateOf<String?>(null)
    var job: Job? = null
    val listState = LazyListState()
}

@Composable
fun ArchivePane(theme: KurobaTheme, browser: Browser, tab: BoardTab, archive: BoardArchive) {
    val tint = Color(theme.textPrimary)
    val code = tab.board.key
    PaneBar(theme, "${tab.board.label} archive", "${archive.threads.items.size} threads", onBack = { tab.archive = null }) {
        IconAction("search", "Search the archive", tint) { archive.search = if (archive.search == null) "" else null }
        IconAction("reload", "Refresh", tint) { browser.loadArchive(tab) }
    }
    archive.search?.let { text ->
        OutlinedTextField(
            text, { archive.search = it }, label = { Text("Search in the archive") }, singleLine = true,
            modifier = Modifier.fillMaxWidth().padding(8.dp),
        )
    }
    val wanted = archive.search.orEmpty().trim()
    // Numbered by the place in the whole archive.
    val shown = archive.threads.items.withIndex().filter { it.value.text.contains(wanted, true) }
    Content(theme, browser, archive.threads, { browser.loadArchive(tab) }) {
        val finished = !archive.threads.loading && archive.threads.error == null
        ScrollingList(shown, archive.listState, footer = if (!finished) null else ({
            val end = when {
                shown.isNotEmpty() -> "End reached"
                wanted.isEmpty() -> "Nothing found"
                else -> "Nothing found for \"$wanted\""
            }
            Text(end, Modifier.fillMaxWidth().padding(16.dp), color = Color(theme.textHint), textAlign = TextAlign.Center)
        })) { (place, thread) ->
            val open = browser.activeTab?.let { it.board.key == code && it.number == thread.number } == true
            val visited = browser.places.find(code, thread.number) != null
            Column(
                Modifier.fillMaxWidth().background(if (open) Color(theme.postHighlight) else Color.Transparent)
                    .clickable { browser.openThread(tab.board, thread.number) }.padding(horizontal = 12.dp, vertical = 6.dp)
                    .alpha(if (visited) 0.7f else 1f),
            ) {
                Text("#${place + 1} No. ${thread.number}", color = Color(theme.textHint), fontSize = 12.sp)
                Text(thread.text, fontSize = 14.sp)
            }
        }
    }
}
