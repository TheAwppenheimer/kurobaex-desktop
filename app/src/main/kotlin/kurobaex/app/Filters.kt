// The filter list and its editor. Wording from KurobaEx. GPLv3.
package kurobaex.app

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.Button
import androidx.compose.material.Checkbox
import androidx.compose.material.OutlinedTextField
import androidx.compose.material.RadioButton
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
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.google.gson.Gson
import kurobaex.core.KurobaTheme
import kurobaex.core.compilePattern
import kurobaex.sites.FilterAction
import kurobaex.sites.FilterPart
import kurobaex.sites.FilterSet
import kurobaex.sites.Post
import kurobaex.sites.PostFilter
import kurobaex.sites.Verdict
import kurobaex.sites.boardLabel
import java.util.WeakHashMap

/** Filters are kept as one saved setting. The first in the list goes first. */
class Filters(private val options: Options) {
    private var list by mutableStateOf(read(options.saved["filters"]))
    private var set by mutableStateOf(FilterSet(list))

    /** Judging takes a moment for long threads, so each post is judged only once per change of the filters. */
    private var known = WeakHashMap<Post, Verdict>()

    var all: List<PostFilter>
        get() = list
        set(value) {
            list = value
            known = WeakHashMap()
            set = FilterSet(value)
            options.save("filters", Gson().toJson(value))
        }

    fun set(): FilterSet = set

    fun judge(board: String, post: Post, isFirst: Boolean, isMine: Boolean): Verdict {
        val current = set
        if (list.isEmpty()) return Verdict()
        if (isMine) return current.judge(board, post, isFirst, isMine = true)
        return known.getOrPut(post) { current.judge(board, post, isFirst, isMine = false) }
    }

    companion object {
        /** Unknown words, from a newer version for example, leave holes that must not reach the rest of the app. */
        @Suppress("SENSELESS_COMPARISON", "UNNECESSARY_SAFE_CALL")
        fun read(json: String?): List<PostFilter> = runCatching { Gson().fromJson(json, Array<PostFilter?>::class.java) }.getOrNull().orEmpty()
            .filterNotNull().filter { it.pattern != null && it.action != null && it.parts != null && it.parts.none { part -> part == null } && it.boards != null && it.note != null }
    }
}

private val colors = listOf(0xE0A030, 0xD04040, 0xC050A0, 0x7060D0, 0x4080D0, 0x30A0A0, 0x40A050, 0x909090)

@Composable
fun FiltersDialog(theme: KurobaTheme, browser: Browser, onClose: () -> Unit) {
    val filters = browser.filters
    var editing by remember { mutableStateOf(browser.newFilter?.let { -1 to it }) }
    var message by remember { mutableStateOf<String?>(null) }
    editing?.let { (place, filter) ->
        FilterEditor(theme, browser, filter, { editing = null; browser.newFilter = null; if (it) onClose() }) { changed ->
            filters.all = if (place < 0) filters.all + changed else filters.all.toMutableList().also { it[place] = changed }
            editing = null
            browser.newFilter = null
        }
        return
    }
    val tint = Color(theme.textPrimary)
    DialogBox(theme, 640, onClose) {
        Column(Modifier.padding(20.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("Filters", Modifier.weight(1f), fontWeight = FontWeight.Bold)
                TextButton(onClick = {
                    saveFile("Save the filters", "kurobaex-filters.json")?.let { file ->
                        message = runCatching { file.writeText(Gson().toJson(filters.all)) }.fold({ "Saved to ${file.path}" }, { "Could not save: ${it.message}" })
                    }
                }) { Text("Export") }
                TextButton(onClick = {
                    openFile("Choose a file with filters")?.let { file ->
                        val found = runCatching { Filters.read(file.readText()) }.getOrDefault(emptyList()).filter { it !in filters.all }
                        filters.all += found
                        message = "Added ${found.size} filters."
                    }
                }) { Text("Import") }
                IconAction("add", "New filter", tint) { editing = -1 to PostFilter() }
            }
            message?.let { Text(it, color = Color(theme.textSecondary), fontSize = 13.sp) }
            if (filters.all.isEmpty()) {
                Text(
                    "No filters created yet.\n\nFilters hide, remove or colour posts by their text, name, files and more, or bookmark new threads. " +
                        "You can also right-click a post and choose \"Filter\".",
                    Modifier.padding(vertical = 16.dp), color = Color(theme.textHint),
                )
            }
            LazyColumn(Modifier.heightIn(max = 480.dp)) {
                itemsIndexed(filters.all) { index, filter ->
                    fun move(step: Int) {
                        filters.all = filters.all.toMutableList().apply { add(index + step, removeAt(index)) }
                    }
                    Row(Modifier.fillMaxWidth().clickable { editing = index to filter }.padding(vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                        Checkbox(filter.enabled, { on -> filters.all = filters.all.toMutableList().also { it[index] = filter.copy(enabled = on) } })
                        if (filter.action == FilterAction.HIGHLIGHT) Box(Modifier.size(14.dp).background(Color(0xFF000000 or filter.color.toLong())))
                        Column(Modifier.weight(1f).padding(horizontal = 8.dp)) {
                            Text(filter.pattern, maxLines = 1, overflow = TextOverflow.Ellipsis, fontSize = 14.sp)
                            val boards = if (filter.boards.isEmpty()) "all boards" else filter.boards.joinToString(" ") { boardLabel(it) }
                            Text(
                                listOfNotNull(filter.action.title, filter.parts.joinToString(", ") { it.title.lowercase() }, boards, filter.note.ifEmpty { null }).joinToString(" · "),
                                color = Color(theme.textHint), fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis,
                            )
                        }
                        IconAction("up", "Move up", tint, enabled = index > 0) { move(-1) }
                        IconAction("down", "Move down", tint, enabled = index < filters.all.lastIndex) { move(1) }
                        IconAction("clear", "Delete", tint) { filters.all = filters.all.toMutableList().also { it.removeAt(index) } }
                    }
                }
            }
            TextButton(onClick = onClose, Modifier.align(Alignment.End)) { Text("Done") }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun FilterEditor(theme: KurobaTheme, browser: Browser, start: PostFilter, onCancel: (Boolean) -> Unit, onSave: (PostFilter) -> Unit) {
    var filter by remember { mutableStateOf(start) }
    var boards by remember { mutableStateOf(start.boards.joinToString(" ")) }
    var sample by remember { mutableStateOf("") }
    val chosen = filter.copy(boards = boards.split(' ', ',').map { it.trim().trim('/') }.filter { it.isNotEmpty() }.toSet())
    val problem = chosen.problem()
    val head = Color(theme.accent)

    @Composable
    fun Check(title: String, on: Boolean, change: (Boolean) -> Unit) =
        Row(Modifier.clickable { change(!on) }.padding(end = 14.dp, top = 4.dp, bottom = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            Checkbox(on, onCheckedChange = null)
            Text(title, Modifier.padding(start = 6.dp), fontSize = 14.sp)
        }

    DialogBox(theme, 620, { onCancel(false) }) {
        Column(Modifier.padding(20.dp)) {
            Column(Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState()), Arrangement.spacedBy(4.dp)) {
                OutlinedTextField(
                    filter.pattern, { filter = filter.copy(pattern = it) }, Modifier.fillMaxWidth(), singleLine = true,
                    label = { Text("Pattern: words, \"exact text\" or /regex/i") },
                )
                Text("Filter type:", color = head)
                FlowRow {
                    FilterPart.entries.forEach { part ->
                        Check(part.title, part in filter.parts) { filter = filter.copy(parts = if (it) filter.parts + part else filter.parts - part) }
                    }
                }
                Text("Action:", color = head)
                FlowRow {
                    FilterAction.entries.forEach { action ->
                        Row(Modifier.clickable { filter = filter.copy(action = action) }.padding(end = 14.dp, top = 4.dp, bottom = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                            RadioButton(filter.action == action, onClick = null)
                            Text(action.title, Modifier.padding(start = 6.dp), fontSize = 14.sp)
                        }
                    }
                }
                if (filter.action == FilterAction.HIGHLIGHT) {
                    Text("Highlight color:", color = head)
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        colors.forEach { color ->
                            Box(
                                Modifier.size(28.dp).background(Color(0xFF000000 or color.toLong())).clickable { filter = filter.copy(color = color) }
                                    .then(if (filter.color == color) Modifier.border(3.dp, Color(theme.textPrimary)) else Modifier),
                            )
                        }
                    }
                }
                OutlinedTextField(
                    boards, { boards = it }, Modifier.fillMaxWidth(), singleLine = true,
                    label = { Text("Boards, for example: g v Endchan/ausneets (empty: all boards)") },
                )
                Text("Additional filter options", color = head)
                FlowRow {
                    if (filter.action == FilterAction.HIDE || filter.action == FilterAction.REMOVE) {
                        Check("Apply to replies", filter.withReplies) { filter = filter.copy(withReplies = it) }
                    }
                    if (!filter.action.isWatch) {
                        Check("Only apply to OP", filter.onlyFirst) { filter = filter.copy(onlyFirst = it) }
                        Check("Apply to my own posts only", filter.onlyMine) { filter = filter.copy(onlyMine = it) }
                    }
                    Check("Apply to posts with empty comment", filter.emptyComments) { filter = filter.copy(emptyComments = it) }
                    if (filter.action == FilterAction.WATCH) Check("Notify on new matched threads", filter.notify) { filter = filter.copy(notify = it) }
                }
                if (filter.action.isWatch && !browser.options.watchFilters.on) {
                    Text("The filter watcher is turned off in Settings, so nothing will be bookmarked.", color = Color(theme.error), fontSize = 13.sp)
                }
                OutlinedTextField(filter.note, { filter = filter.copy(note = it) }, Modifier.fillMaxWidth(), label = { Text("Note") }, singleLine = true)
                OutlinedTextField(sample, { sample = it }, Modifier.fillMaxWidth(), label = { Text("Enter any text to test the pattern") }, singleLine = true)
                val told = problem ?: if (sample.isEmpty()) "Everything seems to be OK" else {
                    val found = runCatching { compilePattern(filter.pattern).matcher(sample).find() }.getOrDefault(false)
                    if (found) "Pattern matches the test text!" else "Pattern does not match the test text"
                }
                Text(told, color = Color(if (problem != null) theme.error else theme.textSecondary), fontSize = 13.sp)
            }
            Row(Modifier.fillMaxWidth().padding(top = 12.dp), Arrangement.End) {
                TextButton(onClick = { onCancel(false) }) { Text("Cancel") }
                Button(enabled = problem == null, onClick = { onSave(chosen) }) { Text("Save") }
            }
        }
    }
}
