// The downloads screen, KurobaEx's "Local thread archive", its download options and its question about duplicates. GPLv3.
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
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.rememberScrollbarAdapter
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.AlertDialog
import androidx.compose.material.Button
import androidx.compose.material.Checkbox
import androidx.compose.material.DropdownMenu
import androidx.compose.material.DropdownMenuItem
import androidx.compose.material.LinearProgressIndicator
import androidx.compose.material.OutlinedTextField
import androidx.compose.material.RadioButton
import androidx.compose.material.Surface
import androidx.compose.material.Text
import androidx.compose.material.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.toComposeImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kurobaex.core.Duplicates
import kurobaex.core.KurobaTheme
import kurobaex.core.freeFile
import kurobaex.sites.boardLabel
import kurobaex.sites.readableSize
import java.io.File
import javax.swing.JFileChooser
import javax.swing.UIManager

/** Windows' own question for a folder, or null when it was closed without choosing. */
fun chooseFolder(title: String, start: File?): File? {
    runCatching { UIManager.setLookAndFeel(UIManager.getSystemLookAndFeelClassName()) }
    val chooser = JFileChooser(start?.takeIf { it.isDirectory })
    chooser.dialogTitle = title
    chooser.fileSelectionMode = JFileChooser.DIRECTORIES_ONLY
    return if (chooser.showDialog(null, "Choose this folder") == JFileChooser.APPROVE_OPTION) chooser.selectedFile else null
}

private fun pickFile(title: String, save: Boolean, name: String?): File? {
    runCatching { UIManager.setLookAndFeel(UIManager.getSystemLookAndFeelClassName()) }
    val chooser = JFileChooser()
    chooser.dialogTitle = title
    name?.let { chooser.selectedFile = File(chooser.currentDirectory, it) }
    val answer = if (save) chooser.showSaveDialog(null) else chooser.showOpenDialog(null)
    return if (answer == JFileChooser.APPROVE_OPTION) chooser.selectedFile else null
}

fun openFile(title: String): File? = pickFile(title, save = false, null)

/** Never replaces a file: a number is added to the name instead. */
fun saveFile(title: String, name: String): File? = pickFile(title, save = true, name)?.let { freeFile(it.parentFile, it.name.let { n -> if ('.' in n) n else "$n.${name.substringAfterLast('.')}" }) }

/** Takes the catalog's place, so threads open beside it. */
@Composable
fun DownloadsPane(theme: KurobaTheme, browser: Browser, onBack: () -> Unit, modifier: Modifier) {
    Column(modifier.fillMaxHeight()) {
        PaneBar(theme, "Downloads", browser.downloads.summary, onBack) {
            IconAction("settings", "Download settings", Color(theme.textPrimary)) { browser.saveDialog = emptyList() }
        }
        Row(Modifier.fillMaxWidth().background(Color(theme.backSecondary))) {
            listOf("Files", "Local thread archive").forEachIndexed { index, title ->
                val active = (index == 1) == browser.showSavedThreads
                Text(
                    title,
                    Modifier.weight(1f).clickable { browser.showSavedThreads = index == 1 }.padding(12.dp),
                    color = Color(if (active) theme.accent else theme.textSecondary),
                    fontWeight = if (active) FontWeight.Bold else FontWeight.Normal,
                )
            }
        }
        if (browser.showSavedThreads) SavedThreadList(theme, browser) else FileList(theme, browser)
    }
}

@Composable
private fun FileList(theme: KurobaTheme, browser: Browser) {
    val downloads = browser.downloads
    val hint = Color(theme.textHint)
    if (downloads.all.isEmpty()) {
        Text(
            "No downloads yet.\n\nUse the download button of the viewer or of an album, or right-click a picture in a thread.",
            Modifier.padding(16.dp), color = hint,
        )
        return
    }
    Row(Modifier.padding(horizontal = 8.dp)) {
        if (downloads.busy) TextButton(onClick = downloads::cancelAll) { Text("Cancel all") }
        if (downloads.failed.isNotEmpty()) TextButton(onClick = { downloads.retry() }) { Text("Retry ${downloads.failed.size} failed") }
        if (downloads.duplicates.isNotEmpty()) {
            TextButton(onClick = { downloads.resolving = true }) { Text("Resolve ${downloads.duplicates.size} duplicates") }
        }
        if (downloads.all.any { it.state == Saving.DONE || it.state == Saving.SKIPPED }) {
            TextButton(onClick = downloads::clearFinished) { Text("Clear finished") }
        }
    }
    val state = rememberLazyListState()
    Box(Modifier.fillMaxSize()) {
        LazyColumn(Modifier.fillMaxSize().padding(end = 10.dp).dragToScroll(state), state) {
            items(downloads.all.asReversed(), key = { it.id }) { file ->
                Row(Modifier.fillMaxWidth().padding(8.dp), Arrangement.spacedBy(10.dp), Alignment.CenterVertically) {
                    Thumbnail(browser, file.image.thumbnailUrl, 56)
                    Column(Modifier.weight(1f)) {
                        Text(file.savedTo?.name ?: file.fileName, maxLines = 1, overflow = TextOverflow.Ellipsis, fontSize = 14.sp)
                        val size = file.image.size
                        val amount = when {
                            file.state == Saving.RUNNING && size > 0 -> "${readableSize(file.received)} of ${readableSize(size)}"
                            file.state == Saving.RUNNING -> readableSize(file.received)
                            size > 0 -> readableSize(size)
                            else -> null
                        }
                        Text(
                            listOfNotNull(file.state.title, amount, file.message).joinToString(", "), fontSize = 12.sp,
                            color = if (file.state == Saving.FAILED) Color(theme.error) else hint,
                        )
                        if (file.state == Saving.RUNNING && size > 0) {
                            LinearProgressIndicator((file.received.toFloat() / size).coerceIn(0f, 1f), Modifier.fillMaxWidth().padding(top = 4.dp))
                        } else {
                            Text(file.folder.path, color = hint, fontSize = 11.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                    }
                    val tint = Color(theme.textPrimary)
                    when (file.state) {
                        Saving.FAILED -> IconAction("reload", "Try again", tint) { downloads.retry(listOf(file)) }
                        Saving.DONE, Saving.SKIPPED -> TextButton(onClick = { browser.openFolder(file.folder) }) { Text("Folder") }
                        else -> Unit
                    }
                    IconAction("clear", if (file.state.isActive) "Cancel" else "Remove from this list", tint) { downloads.remove(file) }
                }
            }
        }
        VerticalScrollbar(rememberScrollbarAdapter(state), Modifier.align(Alignment.CenterEnd).fillMaxHeight())
    }
}

@Composable
private fun Thumbnail(browser: Browser, url: String?, size: Int) {
    val bitmap by produceState<ImageBitmap?>(null, url) { value = url?.ifEmpty { null }?.let { browser.thumbnail(it) } }
    Box(Modifier.size(size.dp)) { bitmap?.let { Image(it, null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop) } }
}

@Composable
private fun SavedThreadList(theme: KurobaTheme, browser: Browser) {
    val threads = browser.savedThreads
    val hint = Color(theme.textHint)
    val tint = Color(theme.textPrimary)
    var search by remember { mutableStateOf("") }
    var filter by remember { mutableStateOf<ThreadStatus?>(null) }
    var menu by remember { mutableStateOf(false) }
    var exportMenu by remember { mutableStateOf(false) }
    var selected by remember { mutableStateOf(emptySet<Pair<String, Long>>()) }
    var deleting by remember { mutableStateOf<List<SavedThreadEntity>?>(null) }
    val chosen = threads.all.filter { (it.board to it.thread) in selected }
    val shown = threads.all.filter {
        (filter == null || (filter == ThreadStatus.RUNNING) == (it.state == ThreadStatus.RUNNING)) &&
            (it.title.contains(search.trim(), true) || boardLabel(it.board).contains(search.trim(), true))
    }

    fun export(entries: List<SavedThreadEntity>, kind: ExportKind) {
        val folder = chooseFolder("Where should the export go?", browser.exportFolder ?: File(browser.saveOptions.root)) ?: return
        browser.exportFolder = folder
        threads.export(entries, kind, folder)
        selected = emptySet()
    }

    Row(Modifier.fillMaxWidth().padding(horizontal = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        if (chosen.isEmpty()) {
            OutlinedTextField(search, { search = it }, Modifier.weight(1f), label = { Text("Search saved threads") }, singleLine = true)
            Box {
                TextButton(onClick = { menu = true }) {
                    Text(if (filter == null) "Show all" else if (filter == ThreadStatus.RUNNING) "Downloading" else "Completed")
                }
                DropdownMenu(menu, { menu = false }) {
                    for ((title, status) in listOf("Show all" to null, "Show downloading" to ThreadStatus.RUNNING, "Show completed" to ThreadStatus.COMPLETED)) {
                        DropdownMenuItem(onClick = {
                            filter = status
                            menu = false
                        }) { Text(title, fontSize = 14.sp) }
                    }
                }
            }
            IconAction("reload", "Update all threads now", tint) { if (!threads.updateAll()) threads.message = "Nothing to update" }
        } else {
            Text("${chosen.size} selected", Modifier.weight(1f))
            Box {
                TextButton(onClick = { exportMenu = true }) { Text("Export") }
                DropdownMenu(exportMenu, { exportMenu = false }) {
                    ExportKind.entries.forEach { kind ->
                        DropdownMenuItem(onClick = {
                            exportMenu = false
                            export(chosen, kind)
                        }) { Text(kind.title, fontSize = 14.sp) }
                    }
                }
            }
            TextButton(onClick = { deleting = chosen }) { Text("Delete") }
            IconAction("clear", "Done", tint) { selected = emptySet() }
        }
    }
    threads.message?.let {
        Text(it, Modifier.fillMaxWidth().clickable { threads.message = null }.padding(12.dp), color = Color(theme.textSecondary), fontSize = 13.sp)
    }
    if (shown.isEmpty()) {
        Text(
            if (threads.all.isEmpty()) "No threads are saved yet.\n\nOpen a thread and choose \"Start thread download\" in its menu." else "Nothing found.",
            Modifier.padding(16.dp), color = hint,
        )
    }
    val state = rememberLazyListState()
    Box(Modifier.fillMaxSize()) {
        LazyColumn(Modifier.fillMaxSize().padding(end = 10.dp).dragToScroll(state), state) {
            items(shown, key = { "${it.board}/${it.thread}" }) { entry ->
                val id = entry.board to entry.thread
                fun select() {
                    selected = if (id in selected) selected - id else selected + id
                }
                val running = entry.state == ThreadStatus.RUNNING
                fun toggle() = if (running) threads.stop(entry) else threads.start(entry.board, entry.thread, entry.title, entry.thumbnail, entry.media)
                ContextMenuArea(items = {
                    listOf(
                        ContextMenuItem("Select", ::select),
                        ContextMenuItem(if (running) "Stop thread download" else "Start thread download", ::toggle),
                    ) + ExportKind.entries.map { kind -> ContextMenuItem(kind.title) { export(listOf(entry), kind) } } +
                        ContextMenuItem("Delete") { deleting = listOf(entry) }
                }) {
                    Row(
                        Modifier.fillMaxWidth()
                            .then(if (id in selected) Modifier.border(2.dp, Color(theme.accent)) else Modifier)
                            .clickable { if (selected.isEmpty()) browser.openThread(browser.boardByCode(entry.board), entry.thread) else select() }
                            .padding(8.dp),
                        Arrangement.spacedBy(10.dp), Alignment.CenterVertically,
                    ) {
                        Thumbnail(browser, entry.thumbnail, 72)
                        Column(Modifier.weight(1f)) {
                            Text("${boardLabel(entry.board)}  No.${entry.thread}", color = hint, fontSize = 12.sp)
                            Text(entry.title, maxLines = 2, overflow = TextOverflow.Ellipsis, fontSize = 14.sp)
                            Text(
                                "Posts: ${entry.posts}, Media: ${entry.files}, Media on disk: ${readableSize(entry.bytes)}" +
                                    if (entry.media) "" else " (posts only)",
                                color = hint, fontSize = 12.sp,
                            )
                            val status = when (entry.state) {
                                ThreadStatus.RUNNING -> "Downloading"
                                ThreadStatus.STOPPED -> "Stopped"
                                ThreadStatus.COMPLETED -> "Completed"
                            }
                            val update = when {
                                entry.error != null -> "Last thread update error: ${entry.error}"
                                entry.updated == 0L -> "not updated yet"
                                else -> "Last thread update: OK"
                            }
                            Text("$status. $update", color = Color(if (entry.error != null) theme.error else theme.textHint), fontSize = 12.sp)
                            threads.progress[id]?.let { LinearProgressIndicator(it, Modifier.fillMaxWidth().padding(top = 4.dp)) }
                        }
                        TextButton(onClick = { toggle() }) { Text(if (running) "Stop" else "Start") }
                    }
                }
            }
        }
        VerticalScrollbar(rememberScrollbarAdapter(state), Modifier.align(Alignment.CenterEnd).fillMaxHeight())
    }
    deleting?.let { entries ->
        AlertDialog(
            onDismissRequest = { deleting = null },
            title = { Text(if (entries.size == 1) "Delete \"${entries[0].title}\"?" else "Delete ${entries.size} archived threads?") },
            text = { Text("This action will delete thread(s) with all downloaded posts and files. Are you sure you want to do that?") },
            confirmButton = {
                TextButton(onClick = {
                    threads.delete(entries)
                    deleting = null
                    selected = emptySet()
                }) { Text("Delete") }
            },
            dismissButton = { TextButton(onClick = { deleting = null }) { Text("Cancel") } },
        )
    }
}

/** The dialogs of this part. They can open over any screen, also over the viewer. */
@Composable
fun DownloadDialogs(theme: KurobaTheme, browser: Browser, themes: ThemeStore) {
    browser.saveDialog?.let { SaveOptionsDialog(theme, browser, it) { browser.saveDialog = null } }
    if (browser.downloads.resolving && browser.saveDialog == null) {
        val duplicates = browser.downloads.duplicates
        if (duplicates.isEmpty()) browser.downloads.resolving = false else ResolveDuplicates(theme, browser, duplicates)
    }
    if (browser.showFilters) FiltersDialog(theme, browser) { browser.showFilters = false }
    browser.linkToOpen?.let { link ->
        AlertDialog(
            onDismissRequest = { browser.linkToOpen = null },
            title = { Text("Open this link in your web browser?") }, text = { Text(link) },
            confirmButton = {
                TextButton(onClick = {
                    browser.linkToOpen = null
                    browser.openWebsite(link)
                }) { Text("Open") }
            },
            dismissButton = { TextButton(onClick = { browser.linkToOpen = null }) { Text("Do not") } },
        )
    }
    browser.about?.let { AboutDialog(theme, browser, it) { browser.about = null } }
    if (browser.signIn) SignInDialog(theme, browser) { browser.signIn = false }
    if (browser.showCombined) CombinedDialog(theme, browser) { browser.showCombined = false }
    if (browser.showThirdEye) ThirdEyeDialog(theme, browser.thirdEye) { browser.showThirdEye = false }
    if (browser.showThemes) ThemesDialog(theme, browser, themes) { browser.showThemes = false }
    browser.imageSearch?.let { ImageSearchDialog(theme, browser, it) { browser.imageSearch = null } }
    if (browser.gestureSettings) GestureDialog(theme, browser.options) { browser.gestureSettings = false }
    if (browser.buttonSettings) {
        val options = browser.options
        ReorderDialog(theme, "Reorder media viewer buttons", options.viewerButtons, { it.title }, { browser.buttonSettings = false }) { options.viewerButtons = it }
    }
    browser.threadToSave?.let { tab -> SaveThreadDialog(browser, tab) { browser.threadToSave = null } }
}

@Composable
fun DialogBox(theme: KurobaTheme, width: Int, onClose: () -> Unit, content: @Composable () -> Unit) {
    Dialog(onDismissRequest = onClose) {
        Surface(Modifier.width(width.dp), elevation = 24.dp, color = Color(theme.back)) { content() }
    }
}

/** [items] are the files to save with these options, or empty when only the settings are changed. */
@Composable
private fun SaveOptionsDialog(theme: KurobaTheme, browser: Browser, items: List<MediaItem>, onClose: () -> Unit) {
    var options by remember { mutableStateOf(browser.saveOptions) }
    val single = items.singleOrNull()
    var name by remember { mutableStateOf("") }
    val sample = single ?: items.firstOrNull()

    @Composable
    fun Check(title: String, on: Boolean, change: (Boolean) -> Unit) =
        Row(Modifier.fillMaxWidth().clickable { change(!on) }.padding(vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            Checkbox(on, onCheckedChange = null)
            Text(title, Modifier.padding(start = 10.dp), fontSize = 14.sp)
        }

    @Composable
    fun Choice(title: String, on: Boolean, choose: () -> Unit) =
        Row(Modifier.fillMaxWidth().clickable(onClick = choose).padding(vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            RadioButton(on, onClick = null)
            Text(title, Modifier.padding(start = 10.dp), fontSize = 14.sp)
        }

    DialogBox(theme, 560, onClose) {
        val scroll = rememberScrollState()
        Column(Modifier.padding(20.dp)) {
            Column(Modifier.weight(1f, fill = false).verticalScroll(scroll), Arrangement.spacedBy(2.dp)) {
                val head = Color(theme.accent)
                Text("Root directory:", color = head)
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(options.root, Modifier.weight(1f), fontSize = 14.sp)
                    Button(onClick = { chooseFolder("Where should downloads go?", File(options.root))?.let { options = options.copy(root = it.path) } }) { Text("Change") }
                }
                Text("Image name options", Modifier.padding(top = 8.dp), color = head)
                Choice("Use server file name", !options.originalNames) { options = options.copy(originalNames = false) }
                Choice("Use original file name", options.originalNames) { options = options.copy(originalNames = true) }
                Text("Duplicate resolution options", Modifier.padding(top = 8.dp), color = head)
                Duplicates.entries.forEach { Choice(it.title, options.duplicates == it) { options = options.copy(duplicates = it) } }
                Text("Folders", Modifier.padding(top = 8.dp), color = head)
                Check("Append site name", options.site) { options = options.copy(site = it) }
                Check("Append board code", options.board) { options = options.copy(board = it) }
                Check("Append thread id", options.thread) { options = options.copy(thread = it) }
                Check("Append thread subject", options.subject) { options = options.copy(subject = it) }
                OutlinedTextField(
                    options.folders, { options = options.copy(folders = it) }, Modifier.fillMaxWidth(),
                    label = { Text("Additional directories ('\\' separated)") }, singleLine = true,
                )
                if (single != null) {
                    OutlinedTextField(
                        name, { name = it }, Modifier.fillMaxWidth(),
                        label = { Text("Override file name (without extension)") }, singleLine = true,
                    )
                }
                val place = if (sample != null) browser.placeFor(sample, options, name) else options.folder("4chan", "g", 12345678, "Thread subject")?.let { it to "" }
                Text(if (sample != null) "Result path" else "Result path (example)", Modifier.padding(top = 8.dp), color = head)
                Text(
                    place?.let { (folder, file) -> if (file.isEmpty()) folder.path else File(folder, file).path } ?: "Sub directories are not valid!",
                    color = Color(if (place == null) theme.error else theme.textSecondary), fontSize = 13.sp,
                )
            }
            Row(Modifier.fillMaxWidth().padding(top = 12.dp), Arrangement.End) {
                TextButton(onClick = onClose) { Text("Cancel") }
                val valid = options.folder("s", "b", 1, "t") != null
                Button(enabled = valid, onClick = {
                    browser.saveOptions = options
                    onClose()
                    if (items.isNotEmpty()) browser.save(items, name)
                }) { Text(if (items.isEmpty()) "Save settings" else if (items.size == 1) "Download" else "Download ${items.size} files") }
            }
        }
    }
}

private val answers = listOf(Duplicates.OVERWRITE to "Server images", Duplicates.SKIP to "Local images", Duplicates.NUMBER to "Duplicate images")

/** KurobaEx's screen with three columns: take the site's file, keep the one on disk, or keep both. */
@Composable
private fun ResolveDuplicates(theme: KurobaTheme, browser: Browser, files: List<Download>) {
    val chosen = remember { mutableStateMapOf<Long, Duplicates>() }
    DialogBox(theme, 720, { browser.downloads.resolving = false }) {
        Column(Modifier.padding(20.dp)) {
            Text("Resolve duplicate images", fontWeight = FontWeight.Bold)
            Text(
                "These files are already in the folder. Take the server's file to replace the one on your disk, keep the local one, " +
                    "or keep both: then \"_(1)\" is added to the new name.",
                Modifier.padding(vertical = 8.dp), color = Color(theme.textSecondary), fontSize = 13.sp,
            )
            Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(8.dp)) {
                answers.forEach { (answer, title) ->
                    Row(
                        Modifier.weight(1f).clickable { files.forEach { chosen[it.id] = answer } }.padding(vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        RadioButton(files.all { chosen[it.id] == answer }, onClick = null)
                        Text(title, Modifier.padding(start = 8.dp), fontSize = 14.sp)
                    }
                }
            }
            val state = rememberLazyListState()
            LazyColumn(Modifier.weight(1f, fill = false).heightIn(max = 460.dp), state, verticalArrangement = Arrangement.spacedBy(8.dp)) {
                items(files, key = { it.id }) { file ->
                    val bytes by produceState(0L, file.id) { value = withContext(Dispatchers.IO) { file.existing.length() } }
                    val local by produceState<ImageBitmap?>(null, file.id) { value = withContext(Dispatchers.IO) { localThumbnail(file.existing) } }
                    Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(8.dp)) {
                        answers.forEach { (answer, _) ->
                            Column(
                                Modifier.weight(1f).background(Color(theme.backSecondary))
                                    .then(if (chosen[file.id] == answer) Modifier.border(2.dp, Color(theme.accent)) else Modifier)
                                    .clickable { chosen[file.id] = answer }.padding(8.dp),
                            ) {
                                if (answer == Duplicates.SKIP) Box(Modifier.size(90.dp)) { local?.let { Image(it, null, Modifier.fillMaxSize()) } }
                                else Thumbnail(browser, file.image.thumbnailUrl, 90)
                                Text(
                                    if (answer == Duplicates.NUMBER) "${file.existing.nameWithoutExtension}_(1).${file.existing.extension}" else file.fileName,
                                    fontSize = 12.sp, maxLines = 2, overflow = TextOverflow.Ellipsis,
                                )
                                val size = if (answer == Duplicates.SKIP) bytes else file.image.size
                                if (size > 0) Text(readableSize(size), color = Color(theme.textHint), fontSize = 12.sp)
                            }
                        }
                    }
                }
            }
            Row(Modifier.fillMaxWidth().padding(top = 12.dp), Arrangement.End) {
                TextButton(onClick = { browser.downloads.resolving = false }) { Text("Decide later") }
                Button(enabled = files.all { it.id in chosen }, onClick = {
                    browser.downloads.resolve(files.associateWith { chosen.getValue(it.id) })
                }) { Text("Resolve") }
            }
        }
    }
}

/** Videos and files that are no pictures show nothing. */
private fun localThumbnail(file: File): ImageBitmap? {
    if (file.extension.lowercase() !in imageTypes || file.length() > 30L * 1024 * 1024) return null
    return runCatching { org.jetbrains.skia.Image.makeFromEncoded(file.readBytes()).toComposeImageBitmap() }.getOrNull()
}

@Composable
private fun SaveThreadDialog(browser: Browser, tab: ThreadTab, onClose: () -> Unit) {
    var media by remember { mutableStateOf(true) }
    AlertDialog(
        onDismissRequest = onClose,
        title = { Text("Start thread download") },
        text = {
            Column {
                Text("The thread is kept on this computer and updated every ${browser.options.threadMinutes.value} minutes while the app runs, until it is closed or deleted.")
                Row(Modifier.fillMaxWidth().clickable { media = !media }.padding(vertical = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                    Checkbox(media, onCheckedChange = null)
                    Text("Download thread media", Modifier.padding(start = 10.dp))
                }
                Text("Directory: ${browser.savedThreadsFolder.path}", fontSize = 12.sp)
            }
        },
        confirmButton = {
            TextButton(onClick = {
                browser.savedThreads.start(tab.board.key, tab.number, tab.title, tab.posts.items.firstOrNull()?.image?.thumbnailUrl, media)
                onClose()
            }) { Text("Download") }
        },
        dismissButton = { TextButton(onClick = onClose) { Text("Cancel") } },
    )
}
