package kurobaex.core

import java.io.File

private val reserved = Regex("(?i)(con|prn|aux|nul|com\\d|lpt\\d)(\\..*)?")

/** Turns a name chosen by a stranger on the internet into one that is safe to save on Windows. */
fun safeName(name: String): String {
    val clean = name.map { if (it < ' ' || it in "<>:\"/\\|?*") '_' else it }.joinToString("")
        .take(120).trim().trimEnd('.', ' ')
    return if (clean.isEmpty() || reserved.matches(clean)) "_$clean" else clean
}

fun safeFileName(name: String, extension: String): String =
    safeName(name) + "." + extension.filter { it.isLetterOrDigit() }.ifEmpty { "bin" }

/** "cat.png", then "cat_(1).png" and so on, until one is not [taken]. The numbering is KurobaEx's. */
fun freeFile(folder: File, name: String, taken: (File) -> Boolean = File::exists): File {
    val stem = name.substringBeforeLast('.')
    val end = name.substringAfterLast('.')
    return (sequenceOf(File(folder, name)) + generateSequence(1) { it + 1 }.map { File(folder, "${stem}_($it).$end") })
        .first { !taken(it) }
}

/** What to do when a file with the same name is already there. */
enum class Duplicates(val title: String) {
    ASK("Ask what to do"), OVERWRITE("Overwrite"), SKIP("Skip"), NUMBER("Save as duplicate")
}

/** Where downloads go and how they are called. Everything has a default, so older saved options can still be read. */
data class SaveOptions(
    val root: String = "",
    val site: Boolean = false,
    val board: Boolean = false,
    val thread: Boolean = false,
    val subject: Boolean = false,
    /** More folders, separated by a backslash. */
    val folders: String = "",
    /** The name the file had on the poster's computer, instead of the number the site gave it. */
    val originalNames: Boolean = true,
    val duplicates: Duplicates = Duplicates.ASK,
) {
    /** Null when the extra folders cannot be used. */
    fun folder(siteName: String, boardCode: String, threadNumber: Long, threadSubject: String): File? {
        val extra = folders.split('\\', '/').map { it.trim() }.filter { it.isNotEmpty() }
        if (extra.any { safeName(it) != it }) return null
        val title = threadSubject.trim().take(60)
        val parts = listOfNotNull(
            siteName.takeIf { site },
            boardCode.takeIf { board },
            listOfNotNull(threadNumber.takeIf { thread && it > 0 }, title.takeIf { subject && it.isNotEmpty() })
                .joinToString("-").ifEmpty { null },
        ).map(::safeName)
        return (parts + extra).fold(File(root)) { folder, part -> File(folder, part) }
    }

    fun fileName(original: String, url: String, extension: String): String =
        safeFileName(if (originalNames && original.isNotBlank()) original else serverName(url).substringBeforeLast('.'), extension)
}

/** The last part of an address: the name a file has on the site. */
fun serverName(url: String): String = url.substringBefore('?').substringBefore('#').trimEnd('/').substringAfterLast('/')
