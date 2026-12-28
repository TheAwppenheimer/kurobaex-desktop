// The download queue. Rules and wording follow KurobaEx's ImageSaverV2ServiceDelegate.kt. GPLv3.
// https://github.com/K1rakishou/Kuroba-Experimental - written for the desktop 28 December 2026.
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
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kurobaex.core.Duplicates
import kurobaex.core.freeFile
import kurobaex.sites.PostImage
import java.io.File
import java.io.IOException

enum class Saving(val title: String) {
    WAITING("Waiting"), RUNNING("Saving..."), DONE("Saved"), FAILED("Failed"),
    DUPLICATE("Already there"), SKIPPED("Skipped");

    val isActive get() = this == WAITING || this == RUNNING
}

/** One file to save. */
class Download(val id: Long, val image: PostImage, val folder: File, val fileName: String, duplicates: Duplicates) {
    var duplicates by mutableStateOf(duplicates)
    var state by mutableStateOf(Saving.WAITING)
    var message by mutableStateOf<String?>(null)

    /** Bytes that have arrived so far. */
    var received by mutableStateOf(0L)

    /** Where the file went, once it is saved. */
    var savedTo by mutableStateOf<File?>(null)
    var job: Job? = null

    /** The file that is in the way. */
    val existing get() = File(folder, fileName)

    fun entity() = DownloadEntity(
        id, image.imageUrl, image.thumbnailUrl, image.fileName, image.extension, image.size,
        folder.path, fileName, duplicates.name, state.name, message,
    )
}

private fun DownloadEntity.restored() = Download(
    id, PostImage(name, extension, thumbnail, url, false, size), File(folder), fileName,
    Duplicates.entries.firstOrNull { it.name == duplicates } ?: Duplicates.ASK,
).also {
    val before = Saving.entries.firstOrNull { entry -> entry.name == state }
    // A download that was cut off by closing the app starts again.
    it.state = if (before == null || before.isActive) Saving.WAITING else before
    it.message = message
}

private const val AT_ONCE = 3
private const val ATTEMPTS = 3

/** Everything here runs on the user interface thread, except the work in withContext(IO) and [fetch]. */
class Downloads(
    private val dao: DownloadDao,
    private val scope: CoroutineScope,
    saved: List<DownloadEntity>,
    /** Gets a file into the given place, reporting the bytes that have arrived. */
    private val fetch: suspend (String, File, (Long) -> Unit) -> Unit,
) {
    /** The newest last. Finished ones stay until they are cleared or the app is closed. */
    val all = mutableStateListOf<Download>()

    /** The newest download of each address, for the marks on thumbnails. */
    val byUrl = mutableStateMapOf<String, Download>()

    /** True while the question about files that are already there is on screen. */
    var resolving by mutableStateOf(false)
    val duplicates get() = all.filter { it.state == Saving.DUPLICATE }
    val failed get() = all.filter { it.state == Saving.FAILED }

    /** Files that were asked for since the queue was last empty. */
    private var round by mutableStateOf(emptyList<Download>())
    val busy get() = round.any { it.state.isActive }

    /** One line about the current or last round, or null when there was none. */
    val summary: String?
        get() {
            val total = round.size
            val done = round.count { it.state == Saving.DONE || it.state == Saving.SKIPPED }
            val problems = round.count { it.state == Saving.FAILED }
            val open = round.count { it.state == Saving.DUPLICATE }
            return when {
                total == 0 -> null
                busy -> "Downloading ${round.count { !it.state.isActive }}/$total files"
                problems > 0 -> "Finished downloading with errors: $done saved, $problems failed"
                open > 0 -> "$done saved, $open already there"
                else -> "Successfully finished downloading ${if (total == 1) "1 file" else "$total files"}"
            }
        }

    /** Places that are being written to, and which address each file of this session came from. Names on Windows ignore case. */
    private val reserved = HashSet<String>()
    private val origin = HashMap<String, String>()
    private fun File.key() = absolutePath.lowercase()

    /** Writes to the database one after another, in the order they were asked for. */
    private val writes = Mutex()
    private fun store(write: suspend DownloadDao.() -> Unit) {
        scope.launch { writes.withLock { dao.write() } }
    }

    private var nextId = (saved.maxOfOrNull { it.id } ?: 0L) + 1

    init {
        saved.map { it.restored() }.forEach(::register)
        round = all.filter { it.state.isActive }
        next()
    }

    private fun register(download: Download) {
        all.add(download)
        byUrl[download.image.imageUrl] = download
    }

    /** Each entry is a file with the folder and name it should get. */
    fun add(files: List<Triple<PostImage, File, String>>, duplicates: Duplicates): List<Download> {
        val added = files.map { (image, folder, name) ->
            // A second click on the same button does not ask for a second copy.
            byUrl[image.imageUrl]?.takeIf { it.state.isActive && it.folder == folder && it.fileName == name }
                ?: Download(nextId++, image, folder, name, duplicates).also(::register)
        }.distinct()
        enqueue(added)
        return added
    }

    private fun enqueue(downloads: List<Download>) {
        val ids = downloads.mapTo(HashSet()) { it.id }
        round = (if (busy) round.filter { it.id !in ids } else emptyList()) + downloads
        for (download in downloads) {
            if (download.state == Saving.RUNNING) continue
            download.state = Saving.WAITING
            download.message = null
            download.received = 0
        }
        downloads.map { it.entity() }.let { store { put(it) } }
        next()
    }

    fun retry(downloads: List<Download> = failed) = enqueue(downloads)

    /** Stops a download or takes a finished one off the list. The file itself stays. */
    fun remove(download: Download) {
        download.job?.cancel()
        all.remove(download)
        round = round - download
        if (byUrl[download.image.imageUrl] == download) byUrl.remove(download.image.imageUrl)
        store { remove(download.id) }
        next()
    }

    fun cancelAll() = all.filter { it.state.isActive }.forEach(::remove)

    fun clearFinished() {
        round = round.filter { it.state.isActive }
        all.filter { it.state == Saving.DONE || it.state == Saving.SKIPPED }.forEach(::remove)
    }

    /** The answers to "this file is already there". */
    fun resolve(answers: Map<Download, Duplicates>) {
        resolving = false
        val again = answers.filterValues { it != Duplicates.ASK }.mapNotNull { (download, answer) ->
            download.duplicates = answer
            download.takeIf { it.state == Saving.DUPLICATE }
        }
        if (again.isNotEmpty()) enqueue(again)
    }

    private fun next() {
        while (all.count { it.state == Saving.RUNNING } < AT_ONCE) {
            val download = all.firstOrNull { it.state == Saving.WAITING } ?: return
            download.state = Saving.RUNNING
            download.job = scope.launch {
                try {
                    save(download)
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (error: Exception) {
                    download.state = Saving.FAILED
                    download.message = if (isDiskFull(error)) "Out of disk space!" else error.message ?: error.javaClass.simpleName
                }
                if (download !in all) return@launch
                if (download.state == Saving.DONE || download.state == Saving.SKIPPED) store { remove(download.id) }
                else download.entity().let { store { put(listOf(it)) } }
                next()
                if (!busy && round.any { it.state == Saving.DUPLICATE }) resolving = true
            }
        }
    }

    private suspend fun save(download: Download) {
        val url = download.image.imageUrl
        val target = choosePlace(download) ?: return
        try {
            val free = withContext(Dispatchers.IO) { generateSequence(download.folder.absoluteFile) { it.parentFile }.firstOrNull { it.exists() }?.usableSpace }
            if (free != null && free < download.image.size) throw IOException("Out of disk space!")
            for (attempt in 1..ATTEMPTS) {
                try {
                    fetch(url, target) { download.received = it }
                    break
                } catch (error: IOException) {
                    if (attempt == ATTEMPTS || error is FileGone || error is BrowserCheckNeeded || isDiskFull(error)) throw error
                    delay(if (error is TooManyRequests) 10_000 else attempt * 1_000L)
                }
            }
            origin[target.key()] = url
            download.savedTo = target
            download.state = Saving.DONE
        } finally {
            reserved.remove(target.key())
        }
    }

    /** Null when nothing has to be fetched, because the person must be asked or wants to keep what is there. */
    private fun choosePlace(download: Download): File? {
        val wanted = download.existing
        // Nothing here waits, so two files can never choose the same place. An empty file does not count.
        fun taken(file: File) = file.key() in reserved || file.isDirectory || file.length() > 0
        val from = origin[wanted.key()] ?: all.firstOrNull { it.state == Saving.RUNNING && it !== download && it.existing.key() == wanted.key() }?.image?.imageUrl
        val rule = when {
            !taken(wanted) -> Duplicates.OVERWRITE
            // Another file of this session that only has the same name, like the many called "image.png".
            from != null && from != download.image.imageUrl -> Duplicates.NUMBER
            else -> download.duplicates
        }
        val place = when (rule) {
            Duplicates.ASK -> {
                download.state = Saving.DUPLICATE
                return null
            }
            Duplicates.SKIP -> {
                download.state = Saving.SKIPPED
                download.savedTo = wanted
                return null
            }
            Duplicates.NUMBER -> freeFile(download.folder, download.fileName, ::taken)
            Duplicates.OVERWRITE -> wanted
        }
        reserved.add(place.key())
        return place
    }
}

fun isDiskFull(error: Throwable): Boolean {
    val text = error.message.orEmpty()
    return "disk space" in text || "not enough space" in text || "No space left" in text
}
