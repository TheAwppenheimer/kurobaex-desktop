// The rules for sounds linked in file names, from KurobaEx's ViewableMediaParcelableHolder.kt. GPLv3.
// https://github.com/K1rakishou/Kuroba-Experimental - adapted 28 December 2026.
package kurobaex.sites

import java.net.URI
import java.net.URLDecoder

private val soundTag = Regex("""\[sound=(.*?)]""")
private val underscored = Regex("_([0-9A-Fa-f]{2})")
private val soundTypes = setOf(
    "mp3", "ogg", "oga", "opus", "wav", "flac", "m4a", "aac", "mka", "weba", "mp4", "m4v", "webm", "mkv", "mov", "ogv",
)

/** The address of the sound in a name like "cat [sound=files.example.com%2Fa.mp3]", or null. Always https, as in KurobaEx. */
fun soundLink(fileName: String): String? {
    val written = soundTag.find(fileName)?.groupValues?.get(1)?.let(::unescape) ?: return null
    // Some sites replace the percent signs of a name with underscores.
    val text = if ('/' in written || '%' in written) written else underscored.replace(written, "%$1")
    val address = runCatching { URLDecoder.decode(text, Charsets.UTF_8) }.getOrNull() ?: return null
    val plain = address.removePrefix("https://").removePrefix("http://").removePrefix("www.")
    val host = plain.substringBefore('/').lowercase()
    // The name was chosen by a stranger, so it may only lead to the internet, not to this computer or the home network.
    if (!Regex("""([a-z0-9-]+\.)+[a-z][a-z0-9-]*""").matches(host) || host.endsWith(".local") || host.endsWith(".localhost")) return null
    val type = plain.substringAfter('/', "").substringBefore('?').substringBefore('#').substringAfterLast('.', "").lowercase()
    if (type !in soundTypes) return null
    return runCatching { URI("https", host, "/" + plain.substringAfter('/').substringBefore('?').substringBefore('#'), plain.substringAfter('?', "").ifEmpty { null }, null).toASCIIString() }.getOrNull()
}
