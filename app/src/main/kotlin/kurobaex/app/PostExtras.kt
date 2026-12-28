// Extras for posts: titles of links, "Third Eye", the thread map beside the scrollbar, and combined catalogs. From KurobaEx. GPLv3.
package kurobaex.app

import kotlinx.coroutines.flow.first
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.Button
import androidx.compose.material.Checkbox
import androidx.compose.material.OutlinedTextField
import androidx.compose.material.Text
import androidx.compose.material.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.google.gson.Gson
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.runInterruptible
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import kurobaex.core.KurobaTheme
import kurobaex.sites.LinkService
import kurobaex.sites.PictureSource
import kurobaex.sites.Post
import kurobaex.sites.PostImage
import kurobaex.sites.PostLink
import kurobaex.sites.ThreadLink
import kurobaex.sites.boardLabel
import kurobaex.sites.linkQuestion
import kurobaex.sites.readLinkInfo
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.io.IOException
import java.util.concurrent.ConcurrentHashMap

private const val MAX_TITLES = 2_000

/** Titles of linked videos and music. They are kept on disk, so each link is asked about only once. */
class LinkTitles(private val options: Options, private val file: File, private val scope: CoroutineScope, private val client: () -> OkHttpClient) {
    private val titles = mutableStateMapOf<String, String>()
    private val asked = HashSet<String>()
    private val slots = Semaphore(2)

    /** For the build check. */
    var addressFor: (String) -> String = { it }

    init {
        runCatching { Gson().fromJson(file.readText(), Map::class.java) }.getOrNull()?.forEach { (link, title) ->
            if (link is String && title is String) titles[link] = title
        }
    }

    private fun isOn(service: LinkService) = when (service) {
        LinkService.YOUTUBE -> options.youtubeTitles
        LinkService.SOUNDCLOUD -> options.soundcloudTitles
        LinkService.STREAMABLE -> options.streamableTitles
    }.on

    fun of(link: String): String? = titles[link]

    fun look(link: String) {
        val question = linkQuestion(link) ?: return
        if (!isOn(question.service) || link in titles || !asked.add(link)) return
        val http = client()
        scope.launch {
            slots.withPermit {
                val answer = try {
                    runInterruptible(Dispatchers.IO) {
                        val request = Request.Builder().url(addressFor(question.address)).header("Accept-Language", "en").header("User-Agent", "Mozilla/5.0").build()
                        http.newCall(request).execute().use { if (it.isSuccessful) it.peekBody(3L * 1024 * 1024).string() else "" }
                    }
                } catch (_: IOException) {
                    asked.remove(link) // Tried again when the post is shown the next time.
                    return@withPermit
                }
                titles[link] = readLinkInfo(question.service, answer)?.text ?: return@withPermit
                while (titles.size > MAX_TITLES) titles.remove(titles.keys.first())
                val all = Gson().toJson(titles.toMap())
                withContext(Dispatchers.IO) { runCatching { writeWhole(file) { it.writeText(all) } } }
            }
        }
    }
}

class ThirdEye(private val options: Options, private val client: () -> OkHttpClient) {
    private class Saved(val on: Boolean = false, val sources: List<PictureSource> = emptyList())

    private var state by mutableStateOf(runCatching { Gson().fromJson(options.saved["third-eye"], Saved::class.java) }.getOrNull() ?: Saved())
    private val found = ConcurrentHashMap<String, List<PostImage>>()
    private val slots = Semaphore(4)

    var on: Boolean
        get() = state.on
        set(value) = change(Saved(value, state.sources))
    var sources: List<PictureSource>
        get() = state.sources
        set(value) = change(Saved(state.on, value))

    private fun change(new: Saved) {
        state = new
        found.clear()
        options.save("third-eye", Gson().toJson(new))
    }

    /** The pictures found for the files of this post. Every file is looked up once. */
    suspend fun look(post: Post): List<PostImage> = post.images.flatMap { image ->
        found[image.imageUrl] ?: slots.withPermit { lookUp(image)?.also { found[image.imageUrl] = it }.orEmpty() }
    }

    /** Null when a site could not be asked, so the answer is not final. */
    private suspend fun lookUp(image: PostImage): List<PostImage>? {
        val http = client()
        var sure = true
        for (source in sources) {
            val hash = source.hashOf(image) ?: continue
            try {
                val answer = runInterruptible(Dispatchers.IO) {
                    http.newCall(Request.Builder().url(source.addressFor(hash)).header("User-Agent", "Mozilla/5.0 KurobaEx-Desktop").build()).execute().use {
                        if (it.isSuccessful) it.peekBody(2L * 1024 * 1024).string() else ""
                    }
                }
                source.readAnswer(answer, hash)?.let { return listOf(it) }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                sure = false
            }
        }
        return if (sure) emptyList() else null
    }
}

@Composable
fun ThirdEyeDialog(theme: KurobaTheme, eye: ThirdEye, onClose: () -> Unit) {
    var editing by remember { mutableStateOf<Pair<Int, PictureSource>?>(null) }
    editing?.let { (place, start) ->
        var source by remember { mutableStateOf(start) }

        @Composable
        fun Field(title: String, value: String, change: (String) -> Unit) = OutlinedTextField(value, change, Modifier.fillMaxWidth(), label = { Text(title) }, singleLine = true)
        return DialogBox(theme, 620, { editing = null }) {
            Column(Modifier.padding(20.dp)) {
                Column(Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState())) {
                    Field("Image file name regex pattern", source.nameRegex) { source = source.copy(nameRegex = it) }
                    Field("API endpoint url ({key} stands for the hash)", source.address) { source = source.copy(address = it.trim()) }
                    Field("Image full url json key", source.fullKey) { source = source.copy(fullKey = it.trim()) }
                    Field("Image preview url json key", source.previewKey) { source = source.copy(previewKey = it.trim()) }
                    Field("Image size json key (optional)", source.sizeKey) { source = source.copy(sizeKey = it.trim()) }
                    Field("Image width json key (optional)", source.widthKey) { source = source.copy(widthKey = it.trim()) }
                    Field("Image height json key (optional)", source.heightKey) { source = source.copy(heightKey = it.trim()) }
                    Field("Image tags json key (optional)", source.tagsKey) { source = source.copy(tagsKey = it.trim()) }
                    Field("Banned tags, separated by spaces (optional)", source.bannedTags) { source = source.copy(bannedTags = it) }
                }
                Row(Modifier.fillMaxWidth().padding(top = 8.dp), Arrangement.End) {
                    TextButton(onClick = { editing = null }) { Text("Cancel") }
                    Button(enabled = source.isComplete, onClick = {
                        eye.sources = if (place < 0) eye.sources + source else eye.sources.toMutableList().also { it[place] = source }
                        editing = null
                    }) { Text("Save") }
                }
            }
        }
    }
    DialogBox(theme, 560, onClose) {
        Column(Modifier.padding(20.dp)) {
            Text("Third eye settings", fontWeight = FontWeight.Bold)
            Text(
                "When a file is named after its MD5 hash, picture sites that you add here are asked for the original, which is then shown beside it.",
                Modifier.padding(vertical = 6.dp), color = Color(theme.textHint), fontSize = 13.sp,
            )
            Row(Modifier.fillMaxWidth().clickable { eye.on = !eye.on }.padding(vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                Checkbox(eye.on, onCheckedChange = null)
                Text("Enable ThirdEye", Modifier.padding(start = 10.dp))
            }
            if (eye.sources.isEmpty()) Text("No sites added yet", color = Color(theme.textHint))
            eye.sources.forEachIndexed { index, source ->
                Row(Modifier.fillMaxWidth().clickable { editing = index to source }, verticalAlignment = Alignment.CenterVertically) {
                    Text(source.address, Modifier.weight(1f), fontSize = 14.sp)
                    IconAction("clear", "Delete", Color(theme.textPrimary)) { eye.sources = eye.sources.toMutableList().also { it.removeAt(index) } }
                }
            }
            Row(Modifier.fillMaxWidth(), Arrangement.End) {
                TextButton(onClick = { editing = -1 to PictureSource() }) { Text("Add site") }
                TextButton(onClick = onClose) { Text("Done") }
            }
        }
    }
}

/** A post with at least this many replies counts as "hot". */
private const val HOT = 5
private val HOT_COLOR = Color(0xFFFF8C00)
private val DELETED_COLOR = Color(0xFF909090)

/** The places of posts to mark beside the scrollbar, with their colours. */
@Composable
fun threadMarks(theme: KurobaTheme, browser: Browser, tab: ThreadTab): List<Pair<Int, Color>> {
    val options = browser.options
    val mine = browser.bookmarks.myPosts(tab.board.key, tab.number)
    val posts = tab.posts.items
    val wanted = listOf(options.markMine.on, options.markReplies.on, options.markCrossThread.on, options.markDeleted.on, options.markHot.on)
    return remember(posts, mine, wanted, tab.verdicts, theme) {
        posts.mapIndexedNotNull { index, post ->
            val color = when {
                options.markMine.on && post.number in mine -> Color(theme.counterNormal)
                options.markReplies.on && mine.isNotEmpty() && post.spans.any { (it.target as? PostLink)?.post in mine } -> Color(theme.counterReplies)
                tab.verdicts[post.number]?.color != null -> Color(0xFF000000 or tab.verdicts[post.number]!!.color!!.toLong())
                options.markDeleted.on && post.deleted -> DELETED_COLOR
                options.markCrossThread.on && post.spans.any { it.target is ThreadLink } -> Color(theme.postQuote)
                options.markHot.on && tab.replies[post.number].orEmpty().size >= HOT -> HOT_COLOR
                else -> null
            }
            color?.let { index to it }
        }
    }
}

@Composable
fun MarksDialog(theme: KurobaTheme, options: Options, onClose: () -> Unit) {
    DialogBox(theme, 460, onClose) {
        Column(Modifier.padding(vertical = 16.dp)) {
            Text("Thread scrollbar post highlight options", Modifier.padding(horizontal = 20.dp), fontWeight = FontWeight.Bold)
            OptionItem("Highlight my posts", options.markMine)
            OptionItem("Highlight (You)s", options.markReplies)
            OptionItem("Highlight cross-thread replies", options.markCrossThread)
            OptionItem("Highlight deleted posts", options.markDeleted)
            OptionItem("Highlight \"hot\" posts ($HOT replies or more)", options.markHot)
            TextButton(onClick = onClose, Modifier.align(Alignment.End).padding(end = 12.dp)) { Text("Done") }
        }
    }
}

@Composable
fun CombinedDialog(theme: KurobaTheme, browser: Browser, onClose: () -> Unit) {
    var lists by remember { mutableStateOf(kurobaex.sites.Combined.lists) }
    var name by remember { mutableStateOf("") }
    var boards by remember { mutableStateOf("") }
    fun change(new: Map<String, List<String>>) {
        lists = new
        browser.saveCombined(new)
    }
    DialogBox(theme, 540, onClose) {
        Column(Modifier.padding(20.dp)) {
            Text("Combine multiple boards into a single composite catalog", fontWeight = FontWeight.Bold)
            if (lists.isEmpty()) Text("No composite catalogs created yet", Modifier.padding(vertical = 8.dp), color = Color(theme.textHint))
            lists.forEach { (title, codes) ->
                Row(
                    Modifier.fillMaxWidth().clickable {
                        browser.openBoard(browser.boardByCode("Combined/$title"))
                        onClose()
                    }.padding(vertical = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(Modifier.weight(1f)) {
                        Text(title)
                        Text(codes.joinToString(" ", transform = ::boardLabel), color = Color(theme.textHint), fontSize = 12.sp)
                    }
                    TextButton(onClick = {
                        name = title
                        boards = codes.joinToString(" ")
                    }) { Text("Edit") }
                    IconAction("clear", "Delete", Color(theme.textPrimary)) { change(lists - title) }
                }
            }
            OutlinedTextField(name, { name = it.filter { letter -> letter != '/' }.take(40) }, Modifier.fillMaxWidth(), label = { Text("Name") }, singleLine = true)
            OutlinedTextField(boards, { boards = it }, Modifier.fillMaxWidth(), label = { Text("Boards, for example: g v Endchan/ausneets") }, singleLine = true)
            val codes = boards.split(' ', ',').map { it.trim().trim('/') }.filter { it.isNotEmpty() && !it.startsWith("Combined/") }.distinct()
            Row(Modifier.fillMaxWidth().padding(top = 8.dp), Arrangement.End) {
                TextButton(onClick = onClose) { Text("Done") }
                Button(enabled = name.isNotBlank() && codes.size > 1, onClick = {
                    change(lists + (name.trim() to codes))
                    name = ""
                    boards = ""
                }) { Text("Save") }
            }
        }
    }
}
