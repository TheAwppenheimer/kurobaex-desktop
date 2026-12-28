package kurobaex.app

import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.io.IOException
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.util.concurrent.ConcurrentHashMap

private const val MAX_BYTES = 500L * 1024 * 1024

/** Full-size files on disk. The least recently used ones are deleted above 500 MB. */
class MediaCache(private val folder: File) {
    fun fileFor(url: String) = File(folder, url.substringAfter("://").replace(Regex("[^A-Za-z0-9._-]"), "_"))

    private val downloads = ConcurrentHashMap<String, Any>()

    /** Blocking: call on a background thread. Two callers wanting the same file share one download. */
    fun get(client: OkHttpClient, url: String): File =
        synchronized(downloads.computeIfAbsent(url) { Any() }) { find(client, url) }

    /** The file if it is here already. */
    fun find(url: String): File? = fileFor(url).takeIf { it.exists() }

    fun remove(url: String) {
        fileFor(url).delete()
    }

    private fun find(client: OkHttpClient, url: String): File {
        val file = fileFor(url)
        if (file.exists()) {
            file.setLastModified(System.currentTimeMillis())
            return file
        }
        fetchFile(client, url, file)
        trim(keep = file)
        return file
    }

    private fun trim(keep: File) {
        val files = folder.listFiles { it: File -> it.isFile && it.extension != "part" }.orEmpty()
        var total = files.sumOf { it.length() }
        for (file in files.sortedBy { it.lastModified() }) {
            if (total <= MAX_BYTES) break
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
