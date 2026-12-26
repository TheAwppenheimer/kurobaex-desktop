package kurobaex.app

import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.io.IOException
import java.util.concurrent.ConcurrentHashMap

private const val MAX_BYTES = 500L * 1024 * 1024

/** Full-size files on disk. The least recently used ones are deleted above 500 MB. */
class MediaCache(private val folder: File) {
    fun fileFor(url: String) = File(folder, url.substringAfter("://").replace(Regex("[^A-Za-z0-9._-]"), "_"))

    private val downloads = ConcurrentHashMap<String, Any>()

    /** Blocking: call on a background thread. Two callers wanting the same file share one download. */
    fun get(client: OkHttpClient, url: String): File =
        synchronized(downloads.computeIfAbsent(url) { Any() }) { find(client, url) }

    fun remove(url: String) {
        fileFor(url).delete()
    }

    private fun find(client: OkHttpClient, url: String): File {
        val file = fileFor(url)
        if (file.exists()) {
            file.setLastModified(System.currentTimeMillis())
            return file
        }
        folder.mkdirs()
        val partial = File.createTempFile("download", ".part", folder)
        try {
            client.newCall(Request.Builder().url(url).build()).execute().use { response ->
                if (response.needsBrowserCheck()) throw BrowserCheckNeeded(url)
                if (response.code == 404) throw IOException("The file is gone from the server.")
                if (!response.isSuccessful) throw IOException("Server answered ${response.code}")
                partial.outputStream().use { response.body.byteStream().copyTo(it) }
            }
            if (!partial.renameTo(file) && !file.exists()) throw IOException("Could not save the file.")
        } finally {
            partial.delete()
        }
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
