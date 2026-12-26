package kurobaex.core

import java.io.File

private val reserved = Regex("(?i)(con|prn|aux|nul|com\\d|lpt\\d)(\\..*)?")

/** Turns a name chosen by a stranger on the internet into one that is safe to save on Windows. */
fun safeFileName(name: String, extension: String): String {
    var clean = name.map { if (it < ' ' || it in "<>:\"/\\|?*") '_' else it }.joinToString("")
        .take(120).trim().trimEnd('.', ' ')
    if (clean.isEmpty() || reserved.matches(clean)) clean = "_$clean"
    return clean + "." + extension.filter { it.isLetterOrDigit() }.ifEmpty { "bin" }
}

/** A file in [folder] that does not exist yet: "cat.png", then "cat (2).png" and so on. */
fun freeFile(folder: File, name: String): File {
    val first = File(folder, name)
    if (!first.exists()) return first
    val stem = name.substringBeforeLast('.')
    val end = name.substringAfterLast('.')
    return generateSequence(2) { it + 1 }.map { File(folder, "$stem ($it).$end") }.first { !it.exists() }
}
