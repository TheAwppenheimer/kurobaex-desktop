// Reading captchas so that a person can answer them. From KurobaEx's LoadChan4CaptchaUseCase.kt, Chan4CaptchaTitleFormatter.kt
// and DvachCaptchaLayoutViewModel.kt. GPLv3. https://github.com/K1rakishou/Kuroba-Experimental - adapted 28 December 2026.
package kurobaex.sites

import com.google.gson.JsonObject
import com.google.gson.JsonParser
import org.jsoup.Jsoup
import org.jsoup.nodes.Element
import org.jsoup.nodes.TextNode
import java.util.Base64

/** Pictures are kept as the bytes of an image file. */
class PickTask(val title: String, val titleImages: List<ByteArray>, val images: List<ByteArray>)

sealed interface Chan4Captcha {
    /** One picture must be picked in each task. Without tasks nothing has to be done. */
    class Tasks(val challenge: String, val seconds: Int, val tasks: List<PickTask>) : Chan4Captcha
    class Cooldown(val seconds: Int, val text: String) : Chan4Captcha
    class Failed(val text: String) : Chan4Captcha

    /** Another company's check of the visitor. It only works in a real web browser. */
    data object OtherCheck : Chan4Captcha
}

/** 4chan asks that this be sent along with the next request. [forget] tells to drop the old one. */
class Chan4Ticket(val value: String?, val forget: Boolean)

fun readChan4Captcha(page: String): Pair<Chan4Captcha, Chan4Ticket> {
    val keep = Chan4Ticket(null, false)
    if ("mcl.spur.us" in page) return Chan4Captcha.OtherCheck to keep
    val start = page.indexOf(".postMessage(").takeIf { it >= 0 }?.plus(".postMessage(".length)
    val json = if (start == null) page else jsonAt(page, start)
    val root = runCatching { JsonParser.parseString(json).asJsonObject }.getOrNull()
        ?: return Chan4Captcha.Failed("The captcha could not be read. 4chan may have changed it.") to keep
    val data = root.get("twister") as? JsonObject ?: root
    val ticket = data.get("ticket")?.takeIf { it.isJsonPrimitive }?.asJsonPrimitive
    val told = Chan4Ticket(ticket?.takeIf { it.isString }?.asString, ticket?.isBoolean == true && !ticket.asBoolean)
    val wait = maxOf(data.number("pcd"), data.number("cd")).toInt()
    data.text("pcd_msg")?.let { return (if (data.number("pcd") > 0) Chan4Captcha.Cooldown(data.number("pcd").toInt(), it) else Chan4Captcha.Failed(it)) to told }
    data.text("error")?.let { return (if (wait > 0) Chan4Captcha.Cooldown(wait, it) else Chan4Captcha.Failed(it)) to told }
    val challenge = data.text("challenge") ?: return Chan4Captcha.Failed("4chan sent no captcha.") to told
    val seconds = data.number("ttl").toInt().takeIf { it > 0 } ?: 120
    val tasks = data.getAsJsonArray("tasks")?.map { it.asJsonObject }.orEmpty().map { task ->
        val (title, pictures) = readTitle(task.text("str").orEmpty())
        val titlePicture = task.text("img")?.let(::decode)
        PickTask(title, pictures + listOfNotNull(titlePicture), task.getAsJsonArray("items").mapNotNull { decode(it.asString) })
    }
    return Chan4Captcha.Tasks(challenge, seconds, tasks) to told
}

private fun jsonAt(text: String, start: Int): String {
    var depth = 0
    var quoted = false
    var index = start
    while (index < text.length) {
        val letter = text[index]
        when {
            quoted && letter == '\\' -> index++
            letter == '"' -> quoted = !quoted
            !quoted && letter == '{' -> depth++
            !quoted && letter == '}' -> if (--depth == 0) return text.substring(start, index + 1)
        }
        index++
    }
    return ""
}

private fun decode(text: String): ByteArray? = runCatching { Base64.getMimeDecoder().decode(text.substringAfter("base64,")) }.getOrNull()?.takeIf { it.isNotEmpty() }

/** A web browser does not show some pieces of the title, so they are left out here too. */
private fun readTitle(html: String): Pair<String, List<ByteArray>> {
    val pictures = mutableListOf<ByteArray>()
    val text = StringBuilder()
    fun isHidden(element: Element) = element.attr("style").lowercase().split(';').map { it.split(':').map(String::trim) }.filter { it.size == 2 }.any { (name, value) ->
        name == "display" && value == "none" || name == "visibility" && value == "hidden" || name == "opacity" && value.toFloatOrNull() == 0f ||
            name == "width" && value.endsWith("px") && (value.removeSuffix("px").toFloatOrNull() ?: 9f) < 3f
    }
    fun walk(element: Element) {
        for (node in element.childNodes()) {
            if (node is TextNode) text.append(node.text())
            if (node !is Element || isHidden(node)) continue
            if (node.tagName() == "img") decode(node.attr("src"))?.let(pictures::add) else walk(node)
        }
    }
    walk(Jsoup.parseBodyFragment(html).body())
    // The words about the scroll bar and the button describe the web page, not this app.
    val clean = text.toString().replace("Use the scroll bar below to ", "").replace(", then click Next.", "").replace(Regex("\\s+"), " ").trim()
    return clean.replaceFirstChar { it.uppercase() } to pictures
}

/** 2ch's captcha: a picture and a keyboard of small pictures. Every click brings the next picture, until the site is content. */
class EmojiCaptcha(val id: String, val picture: ByteArray, val keys: List<ByteArray>)

/** The [EmojiCaptcha] of this answer, or the word that proves it was solved. */
fun readEmojiCaptcha(id: String, json: String): Pair<EmojiCaptcha?, String?> {
    val root = runCatching { JsonParser.parseString(json).asJsonObject }.getOrNull() ?: return null to null
    root.text("success")?.let { return null to it }
    val picture = root.text("image")?.let(::decode) ?: return null to null
    return EmojiCaptcha(id, picture, root.getAsJsonArray("keyboard")?.mapNotNull { decode(it.asString) }.orEmpty()) to null
}
