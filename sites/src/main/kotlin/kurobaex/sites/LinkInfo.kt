// Titles and lengths of linked videos and music. Link patterns from KurobaEx's external_media_service. GPLv3.
// https://github.com/K1rakishou/Kuroba-Experimental - adapted 28 December 2026.
package kurobaex.sites

import com.google.gson.JsonObject
import com.google.gson.JsonParser

enum class LinkService(val title: String) { YOUTUBE("YouTube"), SOUNDCLOUD("SoundCloud"), STREAMABLE("Streamable") }

/** [address] is where the title can be read. */
data class LinkQuestion(val service: LinkService, val address: String)

data class LinkInfo(val service: LinkService, val title: String, val seconds: Int?) {
    val text get() = "[${service.title}] $title" + (seconds?.takeIf { it > 0 }?.let { " [${clock(it)}]" } ?: "")
}

private fun clock(seconds: Int) =
    if (seconds >= 3600) "%d:%02d:%02d".format(seconds / 3600, seconds / 60 % 60, seconds % 60) else "%d:%02d".format(seconds / 60, seconds % 60)

private val youtube = Regex("""\w+://(?:youtu\.be/|(?:[\w-]+\.)*youtube(?:-nocookie)?\.com/.*?(?:v=|\bembed/|\bv/|\bshorts/|\blive/))([\w\-]{5,11}).*""")
private val soundcloud = Regex("""https://(?:m\.|www\.)?soundcloud\.com/([\w\-]+/(?:sets/)?[\w\-]+)/?(?:\?.*)?""")
private val streamable = Regex("""https://(?:www\.)?streamable\.com/([a-zA-Z0-9]+)/?""")

fun linkQuestion(link: String): LinkQuestion? {
    youtube.matchEntire(link)?.let { return LinkQuestion(LinkService.YOUTUBE, "https://www.youtube.com/watch?v=${it.groupValues[1]}") }
    soundcloud.matchEntire(link)?.let { return LinkQuestion(LinkService.SOUNDCLOUD, "https://soundcloud.com/${it.groupValues[1]}") }
    streamable.matchEntire(link)?.let { return LinkQuestion(LinkService.STREAMABLE, "https://api.streamable.com/videos/${it.groupValues[1]}") }
    return null
}

private val pageTitle = Regex("""<meta[^>]+property="og:title"[^>]+content="([^"]*)"""")
private val youtubeLength = Regex(""""lengthSeconds":"(\d+)"""")
private val soundLength = Regex("""itemprop="duration" content="PT(\d+)H(\d+)M(\d+)S"""")

/** Null when the answer holds no title. */
fun readLinkInfo(service: LinkService, answer: String): LinkInfo? = when (service) {
    LinkService.STREAMABLE -> {
        val video = runCatching { JsonParser.parseString(answer).asJsonObject }.getOrNull()
        val seconds = runCatching { ((video?.get("files") as? JsonObject)?.get("mp4") as? JsonObject)?.get("duration")?.asDouble?.toInt() }.getOrNull()
        video?.text("title")?.let { LinkInfo(service, it, seconds) }
    }
    LinkService.YOUTUBE -> pageTitle.find(answer)?.let {
        LinkInfo(service, unescape(it.groupValues[1]), youtubeLength.find(answer)?.groupValues?.get(1)?.toIntOrNull())
    }
    LinkService.SOUNDCLOUD -> pageTitle.find(answer)?.let {
        val length = soundLength.find(answer)?.groupValues?.drop(1)?.mapNotNull { part -> part.toIntOrNull() }
        LinkInfo(service, unescape(it.groupValues[1]), length?.takeIf { parts -> parts.size == 3 }?.let { (h, m, s) -> h * 3600 + m * 60 + s })
    }
}?.takeIf { it.title.isNotBlank() }
