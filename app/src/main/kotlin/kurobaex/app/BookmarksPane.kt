package kurobaex.app

import androidx.compose.foundation.ContextMenuArea
import androidx.compose.foundation.ContextMenuItem
import androidx.compose.foundation.Image
import androidx.compose.foundation.VerticalScrollbar
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.rememberScrollbarAdapter
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.AlertDialog
import androidx.compose.material.DropdownMenu
import androidx.compose.material.DropdownMenuItem
import androidx.compose.material.OutlinedTextField
import androidx.compose.material.RadioButton
import androidx.compose.material.Text
import androidx.compose.material.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kurobaex.core.GroupMatcher
import kurobaex.core.KurobaTheme
import kurobaex.core.MAX_MATCHERS
import kurobaex.core.MatcherPart
import kurobaex.core.compilePattern
import kurobaex.sites.boardLabel

/** "120 / 3 (1)": all replies, unread ones, and unread replies to you. The style tells the thread's state, as in KurobaEx. */
fun bookmarkCount(theme: KurobaTheme, entry: BookmarkEntity): AnnotatedString = buildAnnotatedString {
    if (!entry.fetched) {
        append(if (entry.failed) "Err" else "Loading...")
        return@buildAnnotatedString
    }
    val color = when {
        entry.unreadReplies > 0 -> theme.counterReplies
        !entry.watching -> theme.counterNotWatching
        else -> theme.counterNormal
    }
    withStyle(
        SpanStyle(
            color = Color(color),
            fontStyle = if (entry.bumpLimit) FontStyle.Italic else FontStyle.Normal,
            fontWeight = if (entry.imageLimit) FontWeight.Bold else FontWeight.Normal,
            textDecoration = if (entry.onLastPage) TextDecoration.Underline else TextDecoration.None,
        ),
    ) {
        append("${entry.total} / ${entry.unread}")
        if (entry.unreadReplies > 0) append(" (${entry.unreadReplies})")
    }
}

private fun moreInfo(entry: BookmarkEntity) = listOfNotNull(
    "Deleted".takeIf { entry.deleted }, "Archived".takeIf { entry.archived }, "Closed".takeIf { entry.closed && !entry.archived },
    "Pg: ${entry.page}/${entry.pages}".takeIf { entry.page > 0 && entry.watching },
    "BL".takeIf { entry.bumpLimit }, "IL".takeIf { entry.imageLimit }, "Err".takeIf { entry.failed },
).joinToString(", ")

/** The bookmarks screen. It takes the catalog's place, so threads open beside it. */
@Composable
fun BookmarksPane(theme: KurobaTheme, browser: Browser, onBack: () -> Unit, modifier: Modifier) {
    val bookmarks = browser.bookmarks
    val options = browser.options
    var search by remember { mutableStateOf<String?>(null) }
    var selected by remember { mutableStateOf(emptySet<Pair<String, Long>>()) }
    var moving by remember { mutableStateOf<List<BookmarkEntity>?>(null) }
    var groupSettings by remember { mutableStateOf(false) }
    var question by remember { mutableStateOf<Pair<String, () -> Unit>?>(null) }
    val chosen = bookmarks.all.filter { (it.board to it.thread) in selected }
    val tint = Color(theme.textPrimary)

    Column(modifier.fillMaxHeight()) {
        if (chosen.isNotEmpty()) {
            PaneBar(theme, "${chosen.size} selected") {
                TextButton(onClick = { moving = chosen }) { Text("Move") }
                TextButton(onClick = {
                    question = "Are you sure you want to delete ${chosen.size} bookmarks?" to {
                        browser.deleteBookmarks(chosen)
                        selected = emptySet()
                    }
                }) { Text("Delete") }
                IconAction("clear", "Done", tint) { selected = emptySet() }
            }
        } else {
            val active = bookmarks.all.count { it.watching }
            PaneBar(theme, "Bookmarks", "$active watched of ${bookmarks.all.size}", onBack) {
                IconAction("search", "Search bookmarks", tint) { search = if (search == null) "" else null }
                IconAction("reload", "Check all bookmarks now", tint) { browser.checkBookmarksNow() }
                BookmarksMenu(browser, tint, { question = it }) { groupSettings = true }
            }
        }
        search?.let {
            OutlinedTextField(
                it, { text -> search = text }, label = { Text("Search bookmarks") }, singleLine = true,
                modifier = Modifier.fillMaxWidth().padding(8.dp),
            )
        }
        if (!options.watchBookmarks.on) {
            Text("The bookmark watcher is turned off in Settings.", Modifier.padding(12.dp), color = Color(theme.textHint))
        }
        if (bookmarks.all.isEmpty()) {
            Text(
                "You haven't bookmarked any threads yet.\n\nUse the bookmark button above a thread, or right-click a thread in the catalog.",
                Modifier.padding(16.dp), color = Color(theme.textHint),
            )
        }
        val state = rememberLazyGridState()
        Box(Modifier.fillMaxSize()) {
            val grid = options.bookmarksGrid.on
            LazyVerticalGrid(
                if (grid) GridCells.Adaptive(130.dp) else GridCells.Fixed(1),
                Modifier.fillMaxSize().padding(end = 10.dp).dragToScroll(state), state,
                horizontalArrangement = Arrangement.spacedBy(4.dp), verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                for (group in bookmarks.groups) {
                    val entries = bookmarks.sorted(group.id, search.orEmpty())
                    if (entries.isEmpty()) continue // An empty group shows up once something is in it.
                    item(key = "group ${group.id}", span = { GridItemSpan(maxLineSpan) }) {
                        GroupHeader(theme, group, entries) { bookmarks.toggleExpanded(group) }
                    }
                    if (!group.expanded && search.isNullOrBlank()) continue
                    items(entries, key = { "${it.board}/${it.thread}" }) { entry ->
                        val id = entry.board to entry.thread
                        fun select() {
                            selected = if (id in selected) selected - id else selected + id
                        }
                        ContextMenuArea(items = {
                            listOfNotNull(
                                ContextMenuItem("Select", ::select),
                                ContextMenuItem(if (entry.watching) "Stop watching" else "Watch") { bookmarks.toggleWatching(entry) },
                                ContextMenuItem("Mark as read") { browser.markRead(listOf(entry)) },
                                ContextMenuItem("Move to group") { moving = listOf(entry) },
                                ContextMenuItem("Move up") { bookmarks.shift(entry, -1) }.takeIf { options.canShift },
                                ContextMenuItem("Move down") { bookmarks.shift(entry, 1) }.takeIf { options.canShift },
                                ContextMenuItem("Delete bookmark") { browser.deleteBookmarks(listOf(entry)) },
                            )
                        }) {
                            val open = { if (selected.isEmpty()) browser.openBookmark(entry) else select() }
                            val frame = if (id in selected) Modifier.border(2.dp, Color(theme.accent)) else Modifier
                            if (grid) BookmarkCard(theme, browser, entry, frame, open) else BookmarkRow(theme, browser, entry, frame, open)
                        }
                    }
                }
            }
            VerticalScrollbar(rememberScrollbarAdapter(state), Modifier.align(Alignment.CenterEnd).fillMaxHeight())
        }
    }

    moving?.let { entries ->
        ChooseGroup(browser, { moving = null }) { group ->
            bookmarks.moveTo(entries, group)
            moving = null
            selected = emptySet()
        }
    }
    if (groupSettings) GroupSettings(theme, bookmarks) { groupSettings = false }
    question?.let { (text, action) ->
        AlertDialog(
            onDismissRequest = { question = null },
            text = { Text(text) },
            confirmButton = {
                TextButton(onClick = {
                    action()
                    question = null
                }) { Text("Yes") }
            },
            dismissButton = { TextButton(onClick = { question = null }) { Text("Do not") } },
        )
    }
}

@Composable
private fun BookmarksMenu(browser: Browser, tint: Color, onAsk: (Pair<String, () -> Unit>) -> Unit, onGroups: () -> Unit) {
    val options = browser.options
    val bookmarks = browser.bookmarks
    var menu by remember { mutableStateOf(false) }
    var sorting by remember { mutableStateOf(false) }

    @Composable
    fun Entry(title: String, action: () -> Unit) = DropdownMenuItem(onClick = {
        menu = false
        action()
    }) { Text(title, fontSize = 14.sp) }

    Box {
        IconAction("more", "More", tint) { menu = true }
        DropdownMenu(menu, { menu = false }) {
            OptionItem("Grid mode", options.bookmarksGrid)
            Entry("Sort") { sorting = true }
            Entry("Mark all bookmarks as seen") { browser.markRead(bookmarks.all) }
            Entry("Bookmark groups settings", onGroups)
            Entry("Prune inactive bookmarks") {
                onAsk("Are you sure you want to prune all inactive bookmarks?" to {
                    browser.deleteBookmarks(bookmarks.all.filter { !it.watching })
                })
            }
            Entry("Clear all bookmarks") {
                onAsk("Are you sure you want to clear ALL bookmarks?" to { browser.deleteBookmarks(bookmarks.all) })
            }
            Entry("Restart filter watcher") { browser.restartFilterWatcher() }
        }
        DropdownMenu(sorting, { sorting = false }) {
            BookmarkOrder.entries.forEach { order ->
                DropdownMenuItem(onClick = { options.bookmarkOrder = order }) {
                    RadioButton(order == options.bookmarkOrder, onClick = null)
                    Text(order.title, Modifier.padding(start = 10.dp), fontSize = 14.sp)
                }
            }
            OptionItem("The other way round", options.bookmarksReversed)
            OptionItem("Move not active bookmarks to bottom", options.inactiveToBottom)
            OptionItem("Move bookmarks with unread replies to top", options.repliesToTop)
        }
    }
}

@Composable
private fun GroupHeader(theme: KurobaTheme, group: BookmarkGroupEntity, entries: List<BookmarkEntity>, onClick: () -> Unit) {
    val unread = entries.filter { it.watching }.sumOf { it.unread }
    Row(
        Modifier.fillMaxWidth().background(Color(theme.backSecondary)).clickable(onClick = onClick).padding(10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        androidx.compose.material.Icon(icon(if (group.expanded) "down" else "up"), null, Modifier.size(18.dp), tint = Color(theme.textHint))
        Text(group.name, Modifier.weight(1f).padding(horizontal = 8.dp), color = Color(theme.textSecondary))
        Text("${entries.size}" + if (unread > 0) ", $unread unread" else "", color = Color(theme.textHint), fontSize = 13.sp)
    }
}

@Composable
private fun BookmarkRow(theme: KurobaTheme, browser: Browser, entry: BookmarkEntity, frame: Modifier, onClick: () -> Unit) {
    Row(
        frame.fillMaxWidth().clickable(onClick = onClick).padding(6.dp).alpha(if (entry.watching) 1f else 0.6f),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Picture(theme, browser, entry, Modifier.size(64.dp))
        Column(Modifier.weight(1f)) {
            Text(entry.title, maxLines = 2, overflow = TextOverflow.Ellipsis)
            // A click on the numbers switches watching on or off, as in KurobaEx.
            Row(Modifier.clickable { browser.bookmarks.toggleWatching(entry) }) {
                Text(bookmarkCount(theme, entry), fontSize = 14.sp)
                Text("   ${boardLabel(entry.board)}  ${moreInfo(entry)}", color = Color(theme.textHint), fontSize = 13.sp)
            }
        }
    }
}

@Composable
private fun BookmarkCard(theme: KurobaTheme, browser: Browser, entry: BookmarkEntity, frame: Modifier, onClick: () -> Unit) {
    Column(
        frame.background(Color(theme.backSecondary)).clickable(onClick = onClick).padding(4.dp).height(196.dp)
            .alpha(if (entry.watching) 1f else 0.6f),
    ) {
        Picture(theme, browser, entry, Modifier.fillMaxWidth().height(110.dp))
        Text(
            bookmarkCount(theme, entry), Modifier.clickable { browser.bookmarks.toggleWatching(entry) }.padding(top = 2.dp),
            fontSize = 13.sp,
        )
        Text(moreInfo(entry), color = Color(theme.textHint), fontSize = 11.sp, maxLines = 1)
        Text(entry.title, maxLines = 2, fontSize = 13.sp, lineHeight = 16.sp, overflow = TextOverflow.Ellipsis)
    }
}

@Composable
private fun Picture(theme: KurobaTheme, browser: Browser, entry: BookmarkEntity, modifier: Modifier) {
    val bitmap by produceState<ImageBitmap?>(null, entry.thumbnail) { value = entry.thumbnail?.let { browser.thumbnail(it) } }
    Box(modifier.background(Color(theme.backSecondary)), contentAlignment = Alignment.Center) {
        val image = bitmap
        if (image != null) Image(image, null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
        else Text(boardLabel(entry.board), color = Color(theme.accent))
    }
}

@Composable
private fun ChooseGroup(browser: Browser, onClose: () -> Unit, onChoose: (Long) -> Unit) {
    val bookmarks = browser.bookmarks
    AlertDialog(
        onDismissRequest = onClose,
        text = {
            val scroll = rememberScrollState()
            Column(Modifier.width(360.dp).heightIn(max = 420.dp).dragToScroll(scroll).verticalScroll(scroll)) {
                Text("Select existing group")
                bookmarks.groups.forEach { group ->
                    Text(group.name, Modifier.fillMaxWidth().clickable { onChoose(group.id) }.padding(10.dp))
                }
                NewGroup(bookmarks) { onChoose(it.id) }
            }
        },
        confirmButton = {},
        dismissButton = { TextButton(onClick = onClose) { Text("Cancel") } },
    )
}

@Composable
private fun NewGroup(bookmarks: Bookmarks, onCreated: (BookmarkGroupEntity) -> Unit) {
    var name by remember { mutableStateOf("") }
    var failed by remember { mutableStateOf(false) }
    Row(verticalAlignment = Alignment.CenterVertically) {
        OutlinedTextField(
            name,
            {
                name = it
                failed = false
            },
            Modifier.weight(1f), singleLine = true, isError = failed,
            label = { Text(if (failed) "This name is empty or already used" else "New group name") },
        )
        TextButton(onClick = {
            val group = bookmarks.createGroup(name)
            if (group == null) {
                failed = true
            } else {
                name = ""
                onCreated(group)
            }
        }) { Text("Create") }
    }
}

/** Groups in the order in which their rules are tried on a new bookmark. */
@Composable
private fun GroupSettings(theme: KurobaTheme, bookmarks: Bookmarks, onClose: () -> Unit) {
    var editing by remember { mutableStateOf<Long?>(null) }
    val group = bookmarks.groups.firstOrNull { it.id == editing }
    AlertDialog(
        onDismissRequest = onClose,
        text = {
            val scroll = rememberScrollState()
            Column(Modifier.width(560.dp).heightIn(max = 480.dp).dragToScroll(scroll).verticalScroll(scroll)) {
                if (group == null) {
                    Text("New bookmarks go to the first group whose matchers fit, otherwise to the default group.", color = Color(theme.textHint))
                    bookmarks.groups.forEach { item ->
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Column(Modifier.weight(1f).padding(vertical = 6.dp)) {
                                Text(item.name)
                                val rules = item.rules()
                                val info = when {
                                    item.id == DEFAULT_GROUP -> "Takes everything the others do not"
                                    rules.isEmpty() -> "No matcher; bookmarks are moved here by hand"
                                    else -> rules.withIndex().joinToString(" ") { (place, rule) ->
                                        "${rule.part.title}: ${rule.pattern}" +
                                            if (place == rules.lastIndex) "" else if (rule.orNext) " OR" else " AND"
                                    }
                                }
                                Text(info, color = Color(theme.textHint), fontSize = 13.sp)
                            }
                            val tint = Color(theme.textPrimary)
                            IconAction("up", "Move up", tint) { bookmarks.shiftGroup(item, -1) }
                            IconAction("down", "Move down", tint) { bookmarks.shiftGroup(item, 1) }
                            if (item.id != DEFAULT_GROUP) {
                                TextButton(onClick = { editing = item.id }) { Text("Matchers") }
                                IconAction("clear", "Delete the group; its bookmarks go to the default group", tint) {
                                    bookmarks.deleteGroup(item)
                                }
                            }
                        }
                    }
                    NewGroup(bookmarks) { editing = it.id }
                } else {
                    Matchers(theme, bookmarks, group) { editing = null }
                }
            }
        },
        confirmButton = { if (group == null) TextButton(onClick = onClose) { Text("Close") } },
    )
}

@Composable
private fun Matchers(theme: KurobaTheme, bookmarks: Bookmarks, group: BookmarkGroupEntity, onBack: () -> Unit) {
    var rules by remember(group.id) { mutableStateOf(group.rules().ifEmpty { listOf(GroupMatcher(MatcherPart.SUBJECT, "")) }) }
    var problem by remember { mutableStateOf<String?>(null) }
    fun change(place: Int, rule: GroupMatcher) {
        rules = rules.toMutableList().also { it[place] = rule }
        problem = null
    }
    Text("Matchers of \"${group.name}\"")
    Text(
        "Write /regex/i, \"an exact sentence\", or plain words, where * stands for any letters.",
        color = Color(theme.textHint), fontSize = 13.sp,
    )
    rules.forEachIndexed { place, rule ->
        var choosing by remember { mutableStateOf(false) }
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box {
                TextButton(onClick = { choosing = true }, Modifier.width(140.dp)) { Text(rule.part.title) }
                DropdownMenu(choosing, { choosing = false }) {
                    MatcherPart.entries.forEach { part ->
                        DropdownMenuItem(onClick = {
                            change(place, rule.copy(part = part))
                            choosing = false
                        }) { Text(part.title) }
                    }
                }
            }
            OutlinedTextField(rule.pattern, { change(place, rule.copy(pattern = it)) }, Modifier.weight(1f), singleLine = true)
            IconAction("clear", "Remove this matcher", Color(theme.textPrimary)) {
                rules = rules.filterIndexed { index, _ -> index != place }
            }
        }
        if (place != rules.lastIndex) {
            TextButton(onClick = { change(place, rule.copy(orNext = !rule.orNext)) }) { Text(if (rule.orNext) "OR" else "AND") }
        }
    }
    problem?.let { Text(it, color = Color(theme.error)) }
    Row {
        if (rules.size < MAX_MATCHERS) {
            TextButton(onClick = { rules = rules + GroupMatcher(MatcherPart.COMMENT, "") }) { Text("Add matcher") }
        }
        TextButton(onClick = {
            val wrong = rules.firstNotNullOfOrNull { rule ->
                runCatching { compilePattern(rule.pattern) }.exceptionOrNull()?.let { "\"${rule.pattern}\": ${it.message}" }
            }
            if (wrong != null) {
                problem = wrong
            } else {
                bookmarks.setRules(group, rules)
                onBack()
            }
        }) { Text("Save") }
        TextButton(onClick = onBack) { Text("Back") }
    }
}
