package kurobaex.app

import kotlinx.coroutines.flow.first
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.AlertDialog
import androidx.compose.material.Button
import androidx.compose.material.DropdownMenu
import androidx.compose.material.DropdownMenuItem
import androidx.compose.material.OutlinedTextField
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
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.Job
import kurobaex.core.KurobaTheme
import kurobaex.sites.Archive
import kurobaex.sites.Board
import kurobaex.sites.Chan4Search
import kurobaex.sites.Post
import kurobaex.sites.Sites

/** Something to open in an archive. Without [thread] only the post is known; [guess] is a thread it may be in. */
class ArchiveWish(val board: Board, val thread: Long?, val post: Long? = null, val guess: Long? = null)

/** A problem to tell. With [checkUrl] a browser check can solve it, after which [retry] runs. */
class Notice(val text: String, val checkUrl: String? = null, val retry: () -> Unit = {})

/** An open search in the archives of one board. */
class ArchiveSearch(code: String, start: String?) {
    val archives = searchableArchives(code)
    var archive by mutableStateOf(archives.firstOrNull { it.name == start } ?: archives.firstOrNull { it.active } ?: archives.first())
    var text by mutableStateOf("")
    var subject by mutableStateOf("")
    var results by mutableStateOf(Loadable<Post>())

    /** The board of the archive that the results came from, or null before the first search. */
    var board by mutableStateOf<Board?>(null)
    var page = 0

    /** Where the results on screen came from. */
    var used: Archive? = null
    var hasMore by mutableStateOf(false)
    var note by mutableStateOf<String?>(null)
    var job: Job? = null
    val listState = LazyListState()
}

/** 4chan's own search comes first; the archives also know what is gone. */
fun searchableArchives(code: String): List<Archive> = listOf(Chan4Search).filter { code in it.boardCodes } + Sites.all.filterIsInstance<Archive>().filter { code in it.searchable }

@Composable
fun ArchiveDialogs(theme: KurobaTheme, browser: Browser) {
    browser.archiveWish?.let { wish ->
        val archives = Sites.archivesOf(wish.board)
        AlertDialog(
            onDismissRequest = { browser.archiveWish = null },
            text = {
                Column(Modifier.width(360.dp)) {
                    Text("Open in which archive?")
                    Text("Not every archive has every thread. If one does not have it, try another.", color = Color(theme.textHint), fontSize = 13.sp)
                    archives.forEach { archive ->
                        Column(Modifier.fillMaxWidth().clickable { browser.openInArchive(archive, wish) }.padding(10.dp)) {
                            Text(archive.nickname)
                            Text(archive.host, color = Color(theme.textHint), fontSize = 12.sp)
                        }
                    }
                }
            },
            confirmButton = {},
            dismissButton = { TextButton(onClick = { browser.archiveWish = null }) { Text("Cancel") } },
        )
    }
    browser.notice?.let { notice ->
        AlertDialog(
            onDismissRequest = { browser.notice = null },
            text = { Text(notice.text) },
            confirmButton = {
                if (notice.checkUrl != null) {
                    TextButton(onClick = {
                        browser.notice = null
                        browser.passCheck(notice.checkUrl, retry = notice.retry)
                    }) { Text("Open browser check") }
                }
                TextButton(onClick = { browser.notice = null }) { Text("Close") }
            },
        )
    }
}

@Composable
fun ArchiveSearchPane(theme: KurobaTheme, browser: Browser, tab: BoardTab, search: ArchiveSearch) {
    var menu by remember { mutableStateOf(false) }
    val enter = KeyboardActions(onSearch = { browser.searchArchive(tab, more = false) })
    val options = KeyboardOptions(imeAction = ImeAction.Search)
    PaneBar(theme, "Search archives of /${tab.board.code}/", search.archive.nickname, onBack = { tab.archiveSearch = null }) {}
    Column(Modifier.padding(horizontal = 8.dp)) {
        OutlinedTextField(
            search.text, { search.text = it }, Modifier.fillMaxWidth(), label = { Text("Text") }, singleLine = true,
            keyboardOptions = options, keyboardActions = enter,
        )
        OutlinedTextField(
            search.subject, { search.subject = it }, Modifier.fillMaxWidth(), label = { Text("Subject") }, singleLine = true,
            keyboardOptions = options, keyboardActions = enter,
        )
        Row(Modifier.fillMaxWidth().padding(vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.weight(1f)) {
                TextButton(onClick = { menu = true }) { Text("In ${search.archive.nickname}") }
                DropdownMenu(menu, { menu = false }) {
                    search.archives.forEach { archive ->
                        DropdownMenuItem(onClick = {
                            search.archive = archive
                            menu = false
                        }) { Text(archive.nickname) }
                    }
                }
            }
            Button(
                enabled = !search.results.loading && (search.text.isNotBlank() || search.subject.isNotBlank()),
                onClick = { browser.searchArchive(tab, more = false) },
            ) { Text("Search") }
        }
    }
    val board = search.board
    Content(theme, browser, search.results, { browser.searchArchive(tab, more = search.page > 0) }) {
        if (board == null) return@Content
        val finished = !search.results.loading && search.results.error == null
        ScrollingList(search.results.items, search.listState, footer = if (!finished) null else ({
            Text(
                if (search.hasMore) "Load more" else search.note ?: if (search.results.items.isEmpty()) "Nothing found" else "End reached",
                Modifier.fillMaxWidth().clickable(enabled = search.hasMore) { browser.searchArchive(tab, more = true) }.padding(16.dp),
                color = Color(theme.textHint), textAlign = TextAlign.Center,
            )
        })) { post ->
            FoundPost(theme, browser, board, post, search.results.items) { browser.openThread(board, post.thread, post.number) }
        }
    }
}
