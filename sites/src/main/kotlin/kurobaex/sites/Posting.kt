// What each kind of site wants for a new post and how it answers. From KurobaEx's Chan4ReplyCall.kt, DvachReplyCall.kt,
// BaseLynxchanReplyHttpCall.kt, EndchanReplyHttpCall.kt and VichanActions.kt. GPLv3.
// https://github.com/K1rakishou/Kuroba-Experimental - adapted 28 December 2026.
package kurobaex.sites

import com.google.gson.GsonBuilder
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import org.jsoup.Jsoup
import java.io.File
import java.util.Base64

class DraftFile(val file: File, val name: String, val spoiler: Boolean)

/** The answer to a captcha. [id] is empty where the site needs only the answer. */
data class CaptchaAnswer(val kind: String, val id: String, val answer: String)

/** [thread] is null for a new thread. */
class Draft(
    val board: Board,
    val thread: Long?,
    val name: String = "",
    val options: String = "",
    val subject: String = "",
    val comment: String = "",
    val password: String = "",
    val files: List<DraftFile> = emptyList(),
    val captcha: CaptchaAnswer? = null,
    val flag: String? = null,
)

/** Either form fields with files, or a JSON body. */
class PostRequest(
    val url: String,
    val fields: List<Pair<String, String>> = emptyList(),
    val files: List<Pair<String, DraftFile>> = emptyList(),
    val json: String? = null,
    val headers: Map<String, String> = emptyMap(),
)

sealed interface PostResult {
    data class Posted(val thread: Long, val post: Long) : PostResult
    data class CaptchaNeeded(val text: String) : PostResult
    data class Wait(val seconds: Int) : PostResult
    data class Refused(val text: String, val banned: Boolean = false) : PostResult
}

enum class CaptchaKind { NONE, CHAN4, DVACH, LYNXCHAN }

/** How to post on one kind of site. */
abstract class Posting {
    abstract val captcha: CaptchaKind
    open val maxFiles get() = 1

    /** A web page whose form holds fields that must be sent back, or null. */
    open fun formPage(draft: Draft): String? = null
    abstract fun request(draft: Draft, hidden: Map<String, String> = emptyMap()): PostRequest

    /** [address] is where the answer came from in the end, after all redirects. */
    abstract fun read(draft: Draft, code: Int, address: String, body: String): PostResult

    /** Null when posts cannot be deleted from here. */
    open fun deletion(board: Board, thread: Long, post: Long, password: String, onlyFile: Boolean): PostRequest? = null

    /** What is wrong, or null when the post was deleted. */
    open fun readDeletion(code: Int, body: String): String? = null
}

private fun refused(text: String, banned: Boolean = false) = PostResult.Refused(text.trim().ifEmpty { "The site refused the post without a reason." }, banned)

object Chan4Posting : Posting() {
    var address = "https://sys.4chan.org"
    override val captcha get() = CaptchaKind.CHAN4

    override fun request(draft: Draft, hidden: Map<String, String>) = PostRequest(
        "$address/${draft.board.code}/post",
        fields = buildList {
            add("mode" to "regist")
            add("pwd" to draft.password)
            draft.thread?.let { add("resto" to "$it") }
            add("name" to draft.name)
            add("email" to draft.options)
            if (draft.thread == null && draft.subject.isNotEmpty()) add("sub" to draft.subject)
            add("com" to draft.comment)
            draft.captcha?.let {
                add("t-challenge" to it.id)
                add("t-response" to it.answer)
            }
            draft.flag?.let { add("flag" to it) }
            if (draft.files.firstOrNull()?.spoiler == true) add("spoiler" to "on")
        },
        files = draft.files.take(1).map { "upfile" to it },
        headers = mapOf("Origin" to "https://boards.4chan.org", "Referer" to Chan4.boardPage(draft.board.code)),
    )

    private val posted = Regex("<!-- thread:([0-9]+),no:([0-9]+) -->")
    private val wait = Regex("""must wait (?:(\d+)\s+minutes?)?.*?(?:(\d+)\s+seconds?)""")

    override fun read(draft: Draft, code: Int, address: String, body: String): PostResult {
        if (body.contains("You forgot to solve the CAPTCHA", true)) return PostResult.CaptchaNeeded("You forgot to solve the CAPTCHA.")
        if (body.contains("You seem to have mistyped the CAPTCHA", true)) return PostResult.CaptchaNeeded("The answer to the CAPTCHA was wrong.")
        val error = Jsoup.parse(body).selectFirst("span#errmsg")
        if (error != null) {
            val text = error.wholeText()
            wait.find(text)?.let { match ->
                val (minutes, seconds) = match.destructured
                return PostResult.Wait(((minutes.toIntOrNull() ?: 0) * 60 + (seconds.toIntOrNull() ?: 0)).coerceIn(1, 3600))
            }
            return refused(text, banned = "banned" in text || "warned" in text || "IP range has been blocked" in text)
        }
        if (code !in 200..299) return refused("The site answered $code.")
        val (thread, post) = posted.find(body)?.destructured ?: return refused("The site's answer could not be understood.")
        if (thread == "0" && post == "0") return refused("4chan took the post but gave it no number. This can happen when it takes someone for a spammer.")
        // For a new thread the first number is 0.
        return if (thread == "0") PostResult.Posted(post.toLong(), post.toLong()) else PostResult.Posted(thread.toLong(), post.toLong())
    }

    override fun deletion(board: Board, thread: Long, post: Long, password: String, onlyFile: Boolean) = PostRequest(
        "$address/${board.code}/imgboard.php",
        fields = listOfNotNull("$post" to "delete", ("onlyimgdel" to "on").takeIf { onlyFile }, "mode" to "usrdel", "pwd" to password),
        headers = mapOf("Origin" to "https://boards.4chan.org", "Referer" to Chan4.threadPage(board.code, thread)),
    )

    override fun readDeletion(code: Int, body: String) =
        Jsoup.parse(body).selectFirst("#errmsg")?.text() ?: if (code in 200..299) null else "The site answered $code."
}

object DvachPosting : Posting() {
    override val captcha get() = CaptchaKind.DVACH
    override val maxFiles get() = 8

    override fun request(draft: Draft, hidden: Map<String, String>) = PostRequest(
        "${Dvach.address}/user/posting",
        fields = buildList {
            add("board" to draft.board.code)
            add("thread" to "${draft.thread ?: 0}")
            add("name" to draft.name)
            add("email" to draft.options)
            add("comment" to draft.comment)
            if (draft.thread == null && draft.subject.isNotEmpty()) add("subject" to draft.subject)
            draft.captcha?.let {
                add("captcha_type" to it.kind)
                if (it.kind == "emoji_captcha") {
                    add("emoji_captcha_id" to it.answer)
                } else {
                    add("2chcaptcha_value" to it.answer)
                    add("2chcaptcha_id" to it.id)
                }
            }
        },
        files = draft.files.map { "file[]" to it },
        headers = mapOf("Referer" to Dvach.boardPage(draft.board.code)),
    )

    override fun read(draft: Draft, code: Int, address: String, body: String): PostResult {
        val answer = runCatching { JsonParser.parseString(body).asJsonObject }.getOrNull() ?: return refused("The site answered $code.")
        (answer.get("error") as? JsonObject)?.let { error ->
            val text = error.text("message").orEmpty()
            return when {
                error.number("code") == -5L || text.equals("Капча невалидна", true) -> PostResult.CaptchaNeeded(text)
                error.number("code") == -8L || text.contains("Вы постите слишком быстро", true) -> PostResult.Wait(35)
                else -> refused(text, banned = text.contains("Постинг запрещён", true))
            }
        }
        val post = answer.number("num").takeIf { it > 0 }
        val thread = answer.number("thread").takeIf { it > 0 }
        return when {
            post != null -> PostResult.Posted(draft.thread ?: post, post)
            thread != null -> PostResult.Posted(thread, thread)
            else -> refused("The site's answer could not be understood.")
        }
    }
}

/** [json]: Endchan takes everything as one JSON text, the others as a form. */
class LynxchanPosting(private val site: ChanSite, private val json: Boolean) : Posting() {
    override val captcha get() = CaptchaKind.LYNXCHAN
    override val maxFiles get() = 5

    override fun request(draft: Draft, hidden: Map<String, String>): PostRequest {
        val action = if (draft.thread == null) "newThread" else "replyThread"
        val page = draft.thread?.let { site.threadPage(draft.board.code, it) } ?: site.boardPage(draft.board.code)
        val headers = mapOf("Referer" to page, "Origin" to site.address)
        if (!json) {
            return PostRequest(
                "${site.address}/$action.js?json=1",
                fields = buildList {
                    draft.thread?.let { add("threadId" to "$it") }
                    add("boardUri" to draft.board.code)
                    add("message" to draft.comment)
                    add("name" to draft.name)
                    add("email" to draft.options)
                    add("password" to draft.password)
                    draft.captcha?.let { add("captcha" to it.id) }
                    if (draft.thread == null && draft.subject.isNotEmpty()) add("subject" to draft.subject)
                    if (draft.files.any { it.spoiler }) add("spoiler" to "spoiler")
                },
                files = draft.files.map { "files" to it }, headers = headers,
            )
        }
        val parameters = mapOf(
            "name" to draft.name.ifEmpty { null }, "flag" to null, "captcha" to draft.captcha?.id, "roleSignatureRequested" to false,
            "subject" to if (draft.thread == null) draft.subject else "", "spoiler" to draft.files.any { it.spoiler }, "password" to draft.password,
            "message" to draft.comment, "email" to draft.options,
            "files" to draft.files.map {
                val content = Base64.getEncoder().encodeToString(it.file.readBytes())
                mapOf("name" to it.name, "spoiler" to it.spoiler, "content" to "data:${mimeType(it.name)};base64,$content")
            },
            "boardUri" to draft.board.code, "threadId" to draft.thread?.toString(),
        )
        val body = mapOf("captchaId" to draft.captcha?.id, "parameters" to parameters, "auth" to emptyMap<String, String>())
        return PostRequest("${site.address}/.api/$action", json = GsonBuilder().serializeNulls().create().toJson(body), headers = headers)
    }

    override fun read(draft: Draft, code: Int, address: String, body: String): PostResult {
        val answer = runCatching { JsonParser.parseString(body).asJsonObject }.getOrNull() ?: return refused("The site answered $code.")
        val status = answer.text("status")
        val data = answer.get("data")
        if (status == "ok") {
            val number = runCatching { data.asLong }.getOrNull() ?: return refused("The site did not name the new post.")
            return PostResult.Posted(draft.thread ?: number, number)
        }
        val text = (if (data?.isJsonPrimitive == true) data.asString else null) ?: "Status: $status"
        return if (status == "bypassable" || text.contains("captcha", true)) PostResult.CaptchaNeeded(text)
        else refused(text, banned = status == "banned" || text.contains("banned", true))
    }
}

fun mimeType(name: String) = when (name.substringAfterLast('.').lowercase()) {
    "jpg", "jpeg" -> "image/jpeg"
    "png" -> "image/png"
    "gif" -> "image/gif"
    "webp" -> "image/webp"
    "webm" -> "video/webm"
    "mp4" -> "video/mp4"
    "mp3" -> "audio/mpeg"
    "ogg" -> "audio/ogg"
    "pdf" -> "application/pdf"
    else -> "application/octet-stream"
}

class VichanPosting(private val site: ChanSite) : Posting() {
    override val captcha get() = CaptchaKind.NONE

    override fun formPage(draft: Draft) = draft.thread?.let { site.threadPage(draft.board.code, it) } ?: site.boardPage(draft.board.code)

    override fun request(draft: Draft, hidden: Map<String, String>) = PostRequest(
        "${site.address}/post.php",
        fields = buildList {
            add("board" to draft.board.code)
            draft.thread?.let { add("thread" to "$it") }
            add("password" to draft.password)
            add("name" to draft.name)
            add("email" to draft.options)
            if (draft.subject.isNotEmpty()) add("subject" to draft.subject)
            add("body" to draft.comment)
            if (draft.files.firstOrNull()?.spoiler == true) add("spoiler" to "on")
            val own = map { it.first }.toSet()
            hidden.filterKeys { it !in own }.forEach { (name, value) -> add(name to value) }
        },
        files = draft.files.take(1).map { "file" to it },
        headers = mapOf("Referer" to formPage(draft), "Origin" to site.address),
    )

    private val place = Regex("""/(\d+)\.html(?:#q?(\d+))?""")

    override fun read(draft: Draft, code: Int, address: String, body: String): PostResult {
        if ("\"captcha\"" in body && "error" in body) return PostResult.CaptchaNeeded("This board wants a captcha that this app cannot show.")
        // Vichan's error page has a heading and the reason below it.
        val page = Jsoup.parse(body)
        val error = page.selectFirst("body > header + div h2, .ban, h1:contains(Error) ~ h2") ?: page.selectFirst("h2").takeIf { page.title().contains("error", true) }
        if (error != null) return refused(error.text(), banned = error.text().contains("banned", true))
        val (thread, post) = place.find(address)?.destructured ?: return refused(if (code in 200..299) "The site's answer could not be understood." else "The site answered $code.")
        return PostResult.Posted(thread.toLong(), post.toLongOrNull() ?: thread.toLong())
    }

    override fun deletion(board: Board, thread: Long, post: Long, password: String, onlyFile: Boolean) = PostRequest(
        "${site.address}/post.php",
        fields = listOfNotNull("board" to board.code, "delete" to "Delete", "delete_$post" to "on", "password" to password, ("file" to "on").takeIf { onlyFile }),
        headers = mapOf("Referer" to site.threadPage(board.code, thread), "Origin" to site.address),
    )

    override fun readDeletion(code: Int, body: String): String? {
        val page = Jsoup.parse(body)
        return page.selectFirst("h2").takeIf { page.title().contains("error", true) }?.text() ?: if (code in 200..299) null else "The site answered $code."
    }
}

/** Fields of the posting form that a web browser would send without showing them. */
fun hiddenFields(page: String): Map<String, String> {
    val form = Jsoup.parse(page).selectFirst("form[name=post]") ?: return emptyMap()
    val own = setOf("board", "thread", "name", "email", "subject", "body", "password", "file", "spoiler", "json_response", "file_url1", "file_url2", "file_url3")
    return form.select("input[name], textarea[name]").filter { it.attr("name") !in own }.associate { it.attr("name") to it.`val`() }
}

/** Null when this app cannot post there: archives, combined catalogs, and 8kun, whose captcha needs a web page of its own. */
val ChanSite.posting: Posting? get() = when (this) {
    is Chan4 -> Chan4Posting
    is Dvach -> DvachPosting
    is Lynxchan -> LynxchanPosting(this, json = name == "Endchan")
    is Kun8 -> null
    is Vichan -> VichanPosting(this)
    else -> null
}

/** A web page without its markup. */
fun plainText(page: String): String = Jsoup.parse(page).text()
