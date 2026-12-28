package kurobaex.app

import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.io.IOException
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.util.concurrent.ConcurrentHashMap

/** Full-size files on disk. The least recently used ones are deleted when there are more than [limit] bytes. */
class MediaCache(private val folder: File, private val limit: () -> Long) {
    fun fileFor(url: String) = File(folder, url.substringAfter("://").replace(Regex("[^A-Za-z0-9._-]"), "_"))

    private val downloads = ConcurrentHashMap<String, Any>()

    /** Blocking: call on a background thread. Two callers wanting the same file share one download. */
    fun get(client: OkHttpClient, url: String): File =
        synchronized(downloads.computeIfAbsent(url) { Any() }) { find(url) { fetchFile(client, url, it) } }

    /** The same for a sound that a file name links to. */
    fun getSound(client: OkHttpClient, url: String, onShare: (Float) -> Unit): File =
        synchronized(downloads.computeIfAbsent(url) { Any() }) { find(url) { fetchSound(client, url, it, onShare) } }

    /** The file if it is here already. */
    fun find(url: String): File? = fileFor(url).takeIf { it.exists() }

    fun remove(url: String) {
        fileFor(url).delete()
    }

    private fun find(url: String, fetch: (File) -> Unit): File {
        val file = fileFor(url)
        if (file.exists()) {
            file.setLastModified(System.currentTimeMillis())
            return file
        }
        fetch(file)
        trim(keep = file)
        return file
    }

    fun size(): Long = folder.listFiles().orEmpty().sumOf { it.length() }

    /** Files that are being shown right now cannot be deleted and stay. */
    fun clear() = folder.listFiles().orEmpty().forEach { it.delete() }

    private fun trim(keep: File) {
        val files = folder.listFiles { it: File -> it.isFile && it.extension != "part" }.orEmpty()
        var total = files.sumOf { it.length() }
        for (file in files.sortedBy { it.lastModified() }) {
            if (total <= limit()) break
            val size = file.length()
            if (file != keep && file.delete()) total -= size
        }
    }
}

/** The site no longer has the file, so trying again is of no use. */
class FileGone : IOException("The file is gone from the server.")

class TooManyRequests : IOException("The site asks to slow down.")

/**
 * Blocking. The file gets its real name only when it is complete, replacing what was there.
 * Can be stopped by interrupting the thread.
 */
fun fetchFile(client: OkHttpClient, url: String, target: File, onBytes: (Long) -> Unit = {}) = writeWhole(target) { partial ->
    client.newCall(Request.Builder().url(url).build()).execute().use { response ->
        if (response.needsBrowserCheck()) throw BrowserCheckNeeded(url)
        if (response.code == 404) throw FileGone()
        if (response.code == 429) throw TooManyRequests()
        if (!response.isSuccessful) throw IOException("Server answered ${response.code}")
        partial.outputStream().use { output ->
            val input = response.body.byteStream()
            val buffer = ByteArray(64 * 1024)
            var total = 0L
            while (true) {
                val count = input.read(buffer)
                if (count < 0) break
                output.write(buffer, 0, count)
                total += count
                onBytes(total)
            }
        }
    }
}

private const val MAX_SOUND = 100L * 1024 * 1024

/** Sounds come from file hosts that strangers chose, so what arrives is looked at more closely. The limits are KurobaEx's. */
fun fetchSound(client: OkHttpClient, url: String, target: File, onShare: (Float) -> Unit) = writeWhole(target) { partial ->
    client.newCall(Request.Builder().url(url).header("User-Agent", "Mozilla/5.0 KurobaEx-Desktop").build()).execute().use { response ->
        if (response.code == 404) throw FileGone()
        if (!response.isSuccessful) throw IOException("Server answered ${response.code}")
        if (response.body.contentType()?.type == "text") throw IOException("The link does not lead to a sound.")
        val length = response.body.contentLength()
        if (length > MAX_SOUND) throw IOException("The sound is too big.")
        partial.outputStream().use { output ->
            val input = response.body.byteStream()
            val buffer = ByteArray(64 * 1024)
            var total = 0L
            while (true) {
                val count = input.read(buffer)
                if (count < 0) break
                total += count
                if (total > MAX_SOUND) throw IOException("The sound is too big.")
                output.write(buffer, 0, count)
                if (length > 0) onShare(total.toFloat() / length)
            }
        }
    }
    // A playlist would make the player open further addresses. Those are plain text, and sounds never are.
    val start = partial.inputStream().use { it.readNBytes(64) }
    if (start.all { it in 32..126 || it.toInt() == 10 || it.toInt() == 13 || it.toInt() == 9 }) throw IOException("The link does not lead to a sound.")
}

/** Lets [write] fill a file beside [target] and then gives it the right name, so nobody ever sees half a file. */
fun writeWhole(target: File, write: (File) -> Unit) {
    val folder = target.absoluteFile.parentFile
    if (!folder.isDirectory && !folder.mkdirs() && !folder.isDirectory) throw IOException("Could not open the folder $folder")
    val partial = File.createTempFile("download", ".part", folder)
    try {
        write(partial)
        Files.move(partial.toPath(), target.toPath(), StandardCopyOption.REPLACE_EXISTING)
    } finally {
        partial.delete()
    }
}
