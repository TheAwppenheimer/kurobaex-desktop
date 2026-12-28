// Threads kept on this computer. Follows KurobaEx's ThreadDownloadManager.kt, ThreadDownloadingDelegate.kt and the
// export use cases. GPLv3. https://github.com/K1rakishou/Kuroba-Experimental - written for the desktop 28 December 2026.
package kurobaex.app

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kurobaex.core.safeFileName
import kurobaex.core.safeName
import kurobaex.core.serverName
import kurobaex.sites.Archive
import kurobaex.sites.Board
import kurobaex.sites.EXPORT_STYLE
import kurobaex.sites.PageGone
import kurobaex.sites.Post
import kurobaex.sites.PostImage
import kurobaex.sites.mergePosts
import kurobaex.sites.readThreadFile
import kurobaex.sites.threadAsHtml
import kurobaex.sites.writeThreadFile
import java.io.File
import java.io.IOException
import java.util.concurrent.ConcurrentHashMap
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

enum class ThreadStatus { RUNNING, STOPPED, COMPLETED }

val SavedThreadEntity.state get() = ThreadStatus.entries.firstOrNull { it.name == status } ?: ThreadStatus.STOPPED

enum class ExportKind(val title: String) {
    HTML("Export thread html zip"), JSON("Export thread json zip"), MEDIA("Export thread media")
}

private const val POSTS = "thread.json"
private const val THUMBNAILS = "thumbs"

/** After a problem the next try comes sooner than the usual time between two updates. */
private const val AFTER_ERROR_MS = 10L * 60 * 1000

/** What a saved thread needs from the network. Null means that nothing changed since the given time. */
interface ThreadSource {
    fun board(key: String): Board
    suspend fun thread(board: Board, number: Long, since: String?, onTime: (String?) -> Unit): List<Post>?
    suspend fun file(url: String, target: File)
    suspend fun thumbnail(url: String, target: File)
}

class SavedThreads(
    private val root: File,
    private val dao: DownloadDao,
    private val scope: CoroutineScope,
    private val options: Options,
    saved: List<SavedThreadEntity>,
    private val source: ThreadSource,
) {
    val all = mutableStateListOf<SavedThreadEntity>().apply { addAll(saved.sortedByDescending { it.created }) }

    /** How far the threads being updated are, from 0 to 1. */
    val progress = mutableStateMapOf<Pair<String, Long>, Float>()

    /** The state of an export: what is said about it. */
    var message by mutableStateOf<String?>(null)
    private val jobs = HashMap<Pair<String, Long>, Job>()

    /** One thread at a time, as in KurobaEx. */
    private val turn = Mutex()
    private val writes = Mutex()

    /** Where the files of known addresses are. Read from several threads. */
    private val known = ConcurrentHashMap<String, File>()

    init {
        for (entry in saved) entry.thumbnail?.let { known[it] = thumbnailFile(folder(entry.board, entry.thread), it) }
    }

    fun find(board: String, thread: Long) = all.firstOrNull { it.board == board && it.thread == thread }

    /** The saved copy of a file, if there is one. */
    fun file(url: String): File? = known[url]?.takeIf { it.length() > 0 }

    private fun folder(board: String, thread: Long) = File(root, safeName("${board.replace('/', '_')}_$thread"))

    /** The site's own name for the file, but never one that this app uses itself. */
    private fun localName(url: String): String {
        val name = serverName(url)
        val safe = safeFileName(name.substringBeforeLast('.'), name.substringAfterLast('.', ""))
        return if (safe.startsWith("thread", ignoreCase = true) || safe.endsWith(".part", ignoreCase = true)) "_${safe}_" else safe
    }
    private fun mediaFile(folder: File, image: PostImage) = File(folder, localName(image.imageUrl))
    private fun thumbnailFile(folder: File, url: String) = File(File(folder, THUMBNAILS), localName(url))

    private fun put(entry: SavedThreadEntity) {
        val place = all.indexOfFirst { it.board == entry.board && it.thread == entry.thread }
        if (place >= 0) all[place] = entry else all.add(0, entry)
        scope.launch { writes.withLock { dao.put(entry) } }
    }

    fun start(board: String, thread: Long, title: String, thumbnail: String?, media: Boolean) {
        val before = find(board, thread)
        put(
            before?.copy(status = ThreadStatus.RUNNING.name, media = media, error = null, lastChanged = null)
                ?: SavedThreadEntity(board, thread, title, thumbnail, media, ThreadStatus.RUNNING.name, System.currentTimeMillis()),
        )
        updateNow(board, thread)
    }

    fun stop(entry: SavedThreadEntity) {
        jobs.remove(entry.board to entry.thread)?.cancel()
        find(entry.board, entry.thread)?.takeIf { it.state == ThreadStatus.RUNNING }?.let { put(it.copy(status = ThreadStatus.STOPPED.name)) }
    }

    fun delete(entries: List<SavedThreadEntity>) {
        for (entry in entries) {
            val key = entry.board to entry.thread
            val running = jobs.remove(key)
            running?.cancel()
            all.removeAll { it.board == entry.board && it.thread == entry.thread }
            scope.launch {
                running?.join() // It may still be writing a file.
                writes.withLock { dao.remove(entry.board, entry.thread) }
                val folder = folder(entry.board, entry.thread)
                known.values.removeIf { it.startsWith(folder) }
                withContext(Dispatchers.IO) { folder.deleteRecursively() }
            }
        }
    }

    /** Deletes the pictures and videos of all saved threads, but not their posts. */
    fun clearMedia() {
        for (entry in all.toList()) {
            if (jobs[entry.board to entry.thread]?.isActive == true) continue
            put(entry.copy(files = 0, bytes = 0))
            scope.launch(Dispatchers.IO) {
                folder(entry.board, entry.thread).listFiles().orEmpty().filter { it.name != POSTS }.forEach { it.deleteRecursively() }
            }
        }
    }

    /** Runs for as long as the app does. */
    suspend fun keepUpdated() {
        while (true) {
            val now = System.currentTimeMillis()
            for (entry in all.filter { it.state == ThreadStatus.RUNNING }) {
                val usual = options.threadMinutes.value * 60_000L
                val wait = if (entry.error != null) minOf(AFTER_ERROR_MS, usual) else usual
                if (now - entry.updated >= wait) updateNow(entry.board, entry.thread)
            }
            delay(20_000)
        }
    }

    /** Returns false when there is nothing to update. */
    fun updateAll(): Boolean {
        val running = all.filter { it.state == ThreadStatus.RUNNING }
        running.forEach { updateNow(it.board, it.thread) }
        return running.isNotEmpty()
    }

    fun updateNow(board: String, thread: Long) {
        val key = board to thread
        if (jobs[key]?.isActive == true) return
        progress[key] = 0f
        val job = scope.launch { turn.withLock { update(board, thread) } }
        jobs[key] = job
        // A newer update of the same thread may have started meanwhile.
        job.invokeOnCompletion { scope.launch { if (jobs[key] == null || jobs[key] == job) progress.remove(key) } }
    }

    private suspend fun update(board: String, thread: Long) {
        val key = board to thread
        val entry = find(board, thread) ?: return
        val owner = source.board(board)
        val folder = folder(board, thread)
        var changed = entry.lastChanged
        // A thread in an archive never changes, so once is enough. KurobaEx keeps asking for it until it is stopped.
        var ended = owner.chan is Archive
        val old = posts(board, thread)
        val posts = try {
            val fresh = source.thread(owner, thread, changed.takeIf { old.isNotEmpty() }) { changed = it }
            if (fresh == null) old else mergePosts(old, fresh)
        } catch (_: PageGone) {
            if (old.isEmpty()) {
                find(board, thread)?.let {
                    put(it.copy(status = ThreadStatus.COMPLETED.name, updated = System.currentTimeMillis(), error = "The thread no longer exists."))
                }
                return
            }
            ended = true
            old
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Exception) {
            find(board, thread)?.let { put(it.copy(updated = System.currentTimeMillis(), error = error.message ?: error.javaClass.simpleName)) }
            return
        }
        val first = posts.firstOrNull()
        if (first == null) {
            find(board, thread)?.let { put(it.copy(updated = System.currentTimeMillis(), error = "The site sent no posts.")) }
            return
        }
        if (first.archived || first.closed) ended = true

        var problem: String? = null
        try {
            withContext(Dispatchers.IO) { writeWhole(File(folder, POSTS)) { it.writeText(writeThreadFile(posts)) } }
            remember(folder, posts)
            progress[key] = 0.2f
            if (entry.media) problem = fetchMedia(key, folder, posts)
        } catch (error: IOException) {
            problem = if (isDiskFull(error)) "Out of disk space!" else error.message ?: error.javaClass.simpleName
        }
        val (files, bytes) = withContext(Dispatchers.IO) {
            posts.flatMap { it.images }.distinctBy { it.imageUrl }.count { mediaFile(folder, it).length() > 0 } to
                folder.walk().filter { it.isFile && it.name != POSTS }.sumOf { it.length() }
        }
        val now = find(board, thread) ?: return
        put(
            now.copy(
                title = threadTitle(first), thumbnail = first.image?.thumbnailUrl ?: now.thumbnail,
                // Files that could not be fetched are tried once more before the thread counts as finished.
                status = if (ended && (problem == null || problem == entry.error)) ThreadStatus.COMPLETED.name else now.status,
                updated = System.currentTimeMillis(), error = problem, posts = posts.size, files = files, bytes = bytes,
                lastChanged = changed,
            ),
        )
    }

    /** Returns what went wrong, or null. A file the site no longer has is not a problem that trying again could solve. */
    private suspend fun fetchMedia(key: Pair<String, Long>, folder: File, posts: List<Post>): String? {
        val images = posts.flatMap { it.images }
        val small = (images.map { it.thumbnailUrl } + posts.flatMap { post -> post.poster.icons.map { it.url } }).filter { it.isNotEmpty() }.distinct()
        val work = small.map { it to true } + images.map { it.imageUrl }.filter { it.isNotEmpty() }.distinct().map { it to false }
        var failed = 0
        var problem: String? = null
        work.forEachIndexed { index, (url, isSmall) ->
            val target = if (isSmall) thumbnailFile(folder, url) else File(folder, localName(url))
            if (withContext(Dispatchers.IO) { target.length() } == 0L) {
                try {
                    if (isSmall) source.thumbnail(url, target) else source.file(url, target)
                } catch (_: FileGone) {
                    // Nothing can be done about it.
                } catch (error: IOException) {
                    if (isDiskFull(error)) throw error
                    failed++
                    problem = error.message ?: error.javaClass.simpleName
                    if (error is TooManyRequests) delay(10_000)
                }
            }
            progress[key] = 0.2f + 0.8f * (index + 1) / work.size
        }
        return problem?.let { "$failed files could not be saved: $it" }
    }

    /** The posts as they were last saved. Also makes their saved files known. */
    suspend fun posts(board: String, thread: Long): List<Post> {
        if (find(board, thread) == null) return emptyList()
        val folder = folder(board, thread)
        return withContext(Dispatchers.IO) {
            val file = File(folder, POSTS)
            if (!file.exists()) return@withContext emptyList()
            // A damaged file must not stop the thread from being loaded again.
            runCatching { file.reader().use(::readThreadFile) }.getOrDefault(emptyList()).also { remember(folder, it) }
        }
    }

    private fun remember(folder: File, posts: List<Post>) {
        for (post in posts) {
            for (image in post.images) {
                known[image.imageUrl] = mediaFile(folder, image)
                if (image.thumbnailUrl.isNotEmpty()) known[image.thumbnailUrl] = thumbnailFile(folder, image.thumbnailUrl)
            }
            for (icon in post.poster.icons) known[icon.url] = thumbnailFile(folder, icon.url)
        }
    }

    /** Writes each thread to [target]. An older export of the same thread is replaced. */
    fun export(entries: List<SavedThreadEntity>, kind: ExportKind, target: File): Job = scope.launch {
        message = "Exported 0 / ${entries.size}"
        try {
            entries.forEachIndexed { index, entry ->
                val posts = posts(entry.board, entry.thread)
                if (posts.isEmpty()) throw IOException("No posts of \"${entry.title}\" have been saved yet.")
                val folder = folder(entry.board, entry.thread)
                withContext(Dispatchers.IO) {
                    if (kind == ExportKind.MEDIA) {
                        val place = File(target, folder.name)
                        for (file in folder.listFiles().orEmpty().filter { it.isFile && it.name != POSTS && it.extension != "part" }) {
                            if (!isActive) return@withContext
                            writeWhole(File(place, file.name)) { file.copyTo(it, overwrite = true) }
                        }
                    } else {
                        val name = if (kind == ExportKind.HTML) "${folder.name}.zip" else "${folder.name}_json.zip"
                        writeWhole(File(target, name)) { zip(it, folder, posts, kind) }
                    }
                }
                message = "Exported ${index + 1} / ${entries.size}"
            }
            message = "Exported ${entries.size} / ${entries.size} to ${target.path}"
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Exception) {
            message = "Could not export: ${if (isDiskFull(error)) "Out of disk space!" else error.message}"
        }
    }

    private fun zip(target: File, folder: File, posts: List<Post>, kind: ExportKind) {
        ZipOutputStream(target.outputStream().buffered()).use { zip ->
            fun entry(name: String, write: () -> Unit) {
                zip.putNextEntry(ZipEntry(name))
                write()
                zip.closeEntry()
            }
            if (kind == ExportKind.HTML) {
                val html = threadAsHtml(
                    posts, { image -> mediaFile(folder, image).takeIf { it.length() > 0 }?.name },
                    { image -> thumbnailFile(folder, image.thumbnailUrl).takeIf { image.thumbnailUrl.isNotEmpty() && it.length() > 0 }?.let { "$THUMBNAILS/${it.name}" } },
                )
                entry("thread_data.html") { zip.write(html.toByteArray()) }
                entry("thread.css") { zip.write(EXPORT_STYLE.toByteArray()) }
            } else {
                entry("thread_data.json") { zip.write(writeThreadFile(posts).toByteArray()) }
            }
            for (file in folder.walk().filter { it.isFile && it.name != POSTS && it.extension != "part" }) {
                entry(file.relativeTo(folder).invariantSeparatorsPath) { file.inputStream().use { it.copyTo(zip) } }
            }
        }
    }
}
