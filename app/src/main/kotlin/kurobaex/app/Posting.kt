// Writing and sending posts. The order of things follows KurobaEx's PostingServiceDelegate.kt. GPLv3.
// https://github.com/K1rakishou/Kuroba-Experimental - written for the desktop 28 December 2026.
package kurobaex.app

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.toComposeImageBitmap
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.TextFieldValue
import com.google.gson.Gson
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.runInterruptible
import kotlinx.coroutines.withContext
import kurobaex.core.freeFile
import kurobaex.core.safeFileName
import kurobaex.sites.Board
import kurobaex.sites.CaptchaAnswer
import kurobaex.sites.CaptchaKind
import kurobaex.sites.Chan4Captcha
import kurobaex.sites.Chan4Posting
import kurobaex.sites.Draft
import kurobaex.sites.DraftFile
import kurobaex.sites.Dvach
import kurobaex.sites.EmojiCaptcha
import kurobaex.sites.PickTask
import kurobaex.sites.PostRequest
import kurobaex.sites.PostResult
import kurobaex.sites.hiddenFields
import kurobaex.sites.plainText
import kurobaex.sites.posting
import kurobaex.sites.readChan4Captcha
import kurobaex.sites.readEmojiCaptcha
import okhttp3.FormBody
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.MultipartBody
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.asRequestBody
import okhttp3.RequestBody.Companion.toRequestBody
import java.awt.image.BufferedImage
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.util.UUID
import javax.imageio.ImageIO
import kotlin.random.Random

fun decodeImage(bytes: ByteArray): ImageBitmap? = runCatching { org.jetbrains.skia.Image.makeFromEncoded(bytes).toComposeImageBitmap() }.getOrNull()

/** A file to post. It is a copy in the app's folder, so the original can be moved or changed meanwhile. */
class Attachment(val file: File, name: String, spoiler: Boolean = false) {
    var name by mutableStateOf(name)
    var spoiler by mutableStateOf(spoiler)
    val picture: ImageBitmap? by lazy { if (file.extension.lowercase() in imageTypes && file.length() < 30L * 1024 * 1024) decodeImage(file.readBytes()) else null }
}

/** A captcha on screen, waiting for the person. */
sealed interface Challenge {
    data object Loading : Challenge
    class Picks(val challenge: String, val tasks: List<PickTask>) : Challenge {
        val chosen = mutableStateListOf<Int>()
    }
    class Letters(val picture: ImageBitmap, val id: String, val forBypass: Boolean) : Challenge
    class Emoji(val captcha: EmojiCaptcha) : Challenge
    class Cooldown(val until: Long, val text: String) : Challenge

    /** [page] is what to open in the browser window when only a real browser can go on. */
    class Problem(val text: String, val page: String? = null, val cookie: String? = null) : Challenge
}

private class SavedForm(
    val name: String = "", val options: String = "", val subject: String = "", val comment: String = "",
    val files: List<List<String>> = emptyList(),
)

/** What is being written for one thread, or for a new thread when [thread] is null. */
class ReplyForm(val board: Board, val thread: Long?) {
    var name by mutableStateOf("")
    var options by mutableStateOf("")
    var subject by mutableStateOf("")
    var comment by mutableStateOf(TextFieldValue())
    var flag by mutableStateOf<String?>(null)
    val files = mutableStateListOf<Attachment>()
    var captcha by mutableStateOf<CaptchaAnswer?>(null)
    var captchaEnds by mutableStateOf(0L)
    var challenge by mutableStateOf<Challenge?>(null)
    var sending by mutableStateOf(false)

    /** The site asked for a pause; the post goes out by itself afterwards. */
    var waitUntil by mutableStateOf<Long?>(null)
    var message by mutableStateOf<String?>(null)
    var open by mutableStateOf(false)
    var job: Job? = null
    var challengeJob: Job? = null
    val isEmpty get() = comment.text.isBlank() && files.isEmpty() && subject.isBlank()

    /** Puts text where the cursor is, or around what is selected. */
    fun insert(before: String, after: String = "") {
        val (from, to) = comment.selection.min to comment.selection.max
        val text = comment.text
        val chosen = text.substring(from, to)
        comment = TextFieldValue(text.substring(0, from) + before + chosen + after + text.substring(to), TextRange(from + before.length + chosen.length))
    }
}

class Posting(
    private val scope: CoroutineScope,
    private val options: Options,
    private val folder: File,
    private val session: SiteSession,
    private val secrets: Secrets,
    private val client: () -> OkHttpClient,
    /** Called when a post is out: the form, the thread and the post. */
    private val onPosted: (ReplyForm, Long, Long) -> Unit,
) {
    private val forms = HashMap<Pair<String, Long?>, ReplyForm>()
    private val drafts: MutableMap<String, SavedForm> = runCatching {
        Gson().fromJson(options.saved["drafts"], Array<Array<String>>::class.java).associate { it[0] to Gson().fromJson(it[1], SavedForm::class.java) }.toMutableMap()
    }.getOrNull() ?: LinkedHashMap()

    /** For the build check: everything sent to this place instead of the real address. */
    var addressFor: (String) -> String = { it }

    init {
        // Files of posts that were sent or given up are no longer needed.
        val wanted = drafts.values.flatMap { it.files }.map { it[0] }.toSet()
        scope.launch(Dispatchers.IO) { folder.listFiles().orEmpty().filter { it.name !in wanted }.forEach { it.delete() } }
    }

    private fun defaultName() = options.defaultName.value

    fun form(board: Board, thread: Long?): ReplyForm = forms.getOrPut(board.key to thread) {
        ReplyForm(board, thread).apply {
            name = defaultName()
            drafts[draftKey(this)]?.let { saved ->
                name = saved.name
                options = saved.options
                subject = saved.subject
                comment = TextFieldValue(saved.comment, TextRange(saved.comment.length))
                saved.files.forEach { (file, title, spoiler) -> File(folder, file).takeIf { it.exists() }?.let { files.add(Attachment(it, title, spoiler == "true")) } }
            }
        }
    }

    private fun draftKey(form: ReplyForm) = "${form.board.key}#${form.thread ?: 0}"

    /** Unfinished posts survive a restart. */
    fun saveDraft(form: ReplyForm) {
        val key = draftKey(form)
        drafts.remove(key)
        if (!form.isEmpty) {
            drafts[key] = SavedForm(form.name, form.options, form.subject, form.comment.text, form.files.map { listOf(it.file.name, it.name, "${it.spoiler}") })
        }
        while (drafts.size > 50) drafts.remove(drafts.keys.first())
        options.save("drafts", Gson().toJson(drafts.map { (place, draft) -> arrayOf(place, Gson().toJson(draft)) }))
    }

    // ---- files

    suspend fun attach(form: ReplyForm, source: File, name: String = source.name) {
        val copy = withContext(Dispatchers.IO) {
            if (!source.isFile) throw IOException("This is not a file.")
            folder.mkdirs()
            File(folder, "${UUID.randomUUID()}.${source.extension.filter(Char::isLetterOrDigit)}").also { source.copyTo(it) }
        }
        // A name with a sound in it means something, so it stays.
        val title = if (options.randomNames.on && "[sound=" !in name) "${Random.nextLong(1_000_000_000_000, 9_999_999_999_999)}" else name.substringBeforeLast('.')
        form.files.add(Attachment(copy, safeFileName(title, name.substringAfterLast('.', ""))))
        saveDraft(form)
    }

    suspend fun attach(form: ReplyForm, picture: BufferedImage) {
        val bytes = withContext(Dispatchers.IO) { ByteArrayOutputStream().also { ImageIO.write(picture, "png", it) }.toByteArray() }
        attach(form, bytes, "clipboard.png")
    }

    suspend fun attach(form: ReplyForm, bytes: ByteArray, name: String) {
        val file = withContext(Dispatchers.IO) {
            folder.mkdirs()
            freeFile(folder, safeFileName("${UUID.randomUUID()}", name.substringAfterLast('.'))).also { it.writeBytes(bytes) }
        }
        form.files.add(Attachment(file, name))
        saveDraft(form)
    }

    fun detach(form: ReplyForm, attachment: Attachment) {
        form.files.remove(attachment)
        scope.launch(Dispatchers.IO) { attachment.file.delete() }
        saveDraft(form)
    }

    /** Puts a changed copy in the attachment's place. */
    suspend fun replace(form: ReplyForm, old: Attachment, bytes: ByteArray, extension: String) {
        val file = withContext(Dispatchers.IO) { File(folder, "${UUID.randomUUID()}.$extension").also { it.writeBytes(bytes) } }
        val place = form.files.indexOf(old)
        if (place < 0) return
        form.files[place] = Attachment(file, "${old.name.substringBeforeLast('.')}.$extension", old.spoiler)
        withContext(Dispatchers.IO) { old.file.delete() }
        saveDraft(form)
    }

    // ---- sending

    private class Answer(val code: Int, val address: String, val body: String)

    private suspend fun ask(request: Request): Answer {
        val http = client()
        return runInterruptible(Dispatchers.IO) {
            http.newCall(request).execute().use { response ->
                if (response.needsBrowserCheck()) throw BrowserCheckNeeded(request.url.toString())
                Answer(response.code, response.request.url.toString(), response.body.string())
            }
        }
    }

    private suspend fun ask(post: PostRequest): Answer {
        val body = post.json?.toRequestBody("application/json".toMediaType()) ?: MultipartBody.Builder().setType(MultipartBody.FORM).apply {
            post.fields.forEach { (name, value) -> addFormDataPart(name, value) }
            post.files.forEach { (name, file) -> addFormDataPart(name, file.name, file.file.asRequestBody("application/octet-stream".toMediaType())) }
        }.build()
        return ask(Request.Builder().url(addressFor(post.url)).post(body).apply { post.headers.forEach(::header) }.build())
    }

    /** With a pass or passcode there are no captchas. */
    fun signedIn(board: Board): Boolean = when (board.chan.posting?.captcha) {
        CaptchaKind.CHAN4 -> session.cookie("4chan.org", "pass_id").let { it != null && it != "0" }
        CaptchaKind.DVACH -> session.cookie(Dvach.host, "passcode_auth") != null
        else -> false
    }

    fun send(form: ReplyForm) {
        if (form.sending) return
        val rules = form.board.chan.posting ?: return
        if (form.captcha != null && form.captchaEnds > 0 && System.currentTimeMillis() > form.captchaEnds) form.captcha = null
        // The first try on LynxChan sites goes without a captcha: not every board wants one.
        val first = form.captcha == null && !signedIn(form.board) && rules.captcha in setOf(CaptchaKind.CHAN4, CaptchaKind.DVACH)
        if (first) return loadChallenge(form)
        form.message = null
        form.sending = true
        form.job = scope.launch {
            try {
                while (true) {
                    val result = trySend(form)
                    if (result !is PostResult.Wait) {
                        finish(form, result)
                        break
                    }
                    val until = System.currentTimeMillis() + (result.seconds + 1) * 1000L
                    form.waitUntil = until
                    delay(until - System.currentTimeMillis())
                    form.waitUntil = null
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (check: BrowserCheckNeeded) {
                form.challenge = Challenge.Problem("The site wants to see a real browser first.", check.url, "cf_clearance")
            } catch (error: Exception) {
                form.message = "Not sent: ${error.message ?: error.javaClass.simpleName}"
            } finally {
                form.sending = false
                form.waitUntil = null
            }
        }
    }

    fun cancel(form: ReplyForm) {
        form.job?.cancel()
    }

    private suspend fun trySend(form: ReplyForm): PostResult {
        val rules = form.board.chan.posting!!
        val password = String(CharArray(16) { "abcdefghijkmnpqrstuvwxyz23456789"[Random.nextInt(32)] })
        val draft = Draft(
            form.board, form.thread, form.name.trim(), form.options.trim(), form.subject.trim(), form.comment.text, password,
            form.files.map { DraftFile(it.file, it.name, it.spoiler) }, form.captcha, form.flag,
        )
        val hidden = rules.formPage(draft)?.let { hiddenFields(ask(Request.Builder().url(addressFor(it)).build()).body) }.orEmpty()
        val answer = ask(withContext(Dispatchers.IO) { rules.request(draft, hidden) })
        val result = rules.read(draft, answer.code, answer.address, answer.body)
        // Every captcha counts once, except when the site did not even look at it.
        if (result !is PostResult.Wait) form.captcha = null
        if (result is PostResult.Posted) secrets.rememberPassword(form.board.key, result.post, password)
        return result
    }

    private fun finish(form: ReplyForm, result: PostResult) {
        when (result) {
            is PostResult.Posted -> {
                form.comment = TextFieldValue()
                form.subject = ""
                val sent = form.files.toList()
                form.files.clear()
                scope.launch(Dispatchers.IO) { sent.forEach { it.file.delete() } }
                form.open = false
                form.challenge = null
                saveDraft(form)
                onPosted(form, result.thread, result.post)
            }
            is PostResult.CaptchaNeeded -> {
                form.message = result.text
                loadChallenge(form)
            }
            is PostResult.Refused -> form.message = result.text
            is PostResult.Wait -> Unit
        }
    }

    suspend fun delete(board: Board, thread: Long, post: Long, onlyFile: Boolean): String? {
        val rules = board.chan.posting ?: return "Posts on this site cannot be deleted from here."
        val password = secrets.password(board.key, post) ?: return "The password of this post is not known."
        val request = rules.deletion(board, thread, post, password, onlyFile) ?: return "Posts on this site cannot be deleted from here."
        return try {
            ask(request).let { rules.readDeletion(it.code, it.body) }
        } catch (error: IOException) {
            error.message
        }
    }

    fun canDelete(board: Board, post: Long) = secrets.password(board.key, post) != null && board.chan.posting?.deletion(board, post, post, "", false) != null

    // ---- captchas

    fun answered(form: ReplyForm, answer: CaptchaAnswer, seconds: Int = 0) {
        form.captcha = answer
        form.captchaEnds = if (seconds > 0) System.currentTimeMillis() + seconds * 1000L else 0
        form.challenge = null
        // The captcha comes up when the person wants to send, so it goes on from there.
        send(form)
    }

    private var ticket: String? = options.saved["chan4-ticket"]?.ifEmpty { null }

    fun loadChallenge(form: ReplyForm) {
        form.challengeJob?.cancel()
        form.challenge = Challenge.Loading
        form.challengeJob = scope.launch {
            form.challenge = try {
                when (form.board.chan.posting?.captcha) {
                    CaptchaKind.CHAN4 -> loadChan4(form)
                    CaptchaKind.DVACH -> loadDvach()
                    CaptchaKind.LYNXCHAN -> loadLynxchan(form)
                    else -> Challenge.Problem("This site wants a captcha that this app cannot show. Please post in your web browser.")
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (check: BrowserCheckNeeded) {
                Challenge.Problem("The site wants to see a real browser first.", check.url, "cf_clearance")
            } catch (error: Exception) {
                Challenge.Problem("The captcha could not be loaded: ${error.message ?: error.javaClass.simpleName}")
            } ?: return@launch
            val wait = form.challenge as? Challenge.Cooldown ?: return@launch
            delay(wait.until - System.currentTimeMillis())
            if (form.challenge === wait && form.open) loadChallenge(form)
        }
    }

    private suspend fun loadChan4(form: ReplyForm): Challenge? {
        val address = Chan4Posting.address + "/captcha?board=${form.board.code}" + form.thread?.let { "&thread_id=$it" }.orEmpty() + ticket?.let { "&ticket=$it" }.orEmpty()
        val answer = ask(Request.Builder().url(addressFor(address)).header("Referer", "https://boards.4chan.org/").build())
        val (captcha, told) = readChan4Captcha(answer.body)
        if (told.value != null || told.forget) {
            ticket = told.value
            options.save("chan4-ticket", told.value.orEmpty())
        }
        return when (captcha) {
            is Chan4Captcha.Cooldown -> Challenge.Cooldown(System.currentTimeMillis() + (captcha.seconds + 1) * 1000L, captcha.text)
            is Chan4Captcha.Failed -> Challenge.Problem(captcha.text)
            is Chan4Captcha.OtherCheck -> Challenge.Problem("4chan wants another check that only works on its website. Please post in your web browser this time.")
            is Chan4Captcha.Tasks -> {
                form.captchaEnds = System.currentTimeMillis() + captcha.seconds * 1000L
                if (captcha.tasks.isEmpty()) {
                    answered(form, CaptchaAnswer("4chan", captcha.challenge, ""), captcha.seconds)
                    null
                } else Challenge.Picks(captcha.challenge, captcha.tasks)
            }
        }
    }

    /** One picture is chosen for each task; after the last one the post is sent. */
    fun pick(form: ReplyForm, picks: Challenge.Picks, picture: Int) {
        picks.chosen.add(picture)
        if (picks.chosen.size < picks.tasks.size) return
        val left = ((form.captchaEnds - System.currentTimeMillis()) / 1000).toInt()
        if (left <= 0) {
            form.message = "The captcha ran out of time."
            loadChallenge(form)
        } else answered(form, CaptchaAnswer("4chan", picks.challenge, picks.chosen.joinToString("")), left)
    }

    private suspend fun loadDvach(): Challenge {
        val start = ask(Request.Builder().url(addressFor("${Dvach.address}/api/captcha/emoji/id")).build())
        val id = runCatching { JsonParser.parseString(start.body).asJsonObject.get("id").asString }.getOrNull() ?: throw IOException("The site sent no captcha (${start.code}).")
        val shown = ask(Request.Builder().url(addressFor("${Dvach.address}/api/captcha/emoji/show?id=$id")).build())
        return readEmojiCaptcha(id, shown.body).first?.let { Challenge.Emoji(it) } ?: throw IOException("The captcha could not be read.")
    }

    fun press(form: ReplyForm, emoji: Challenge.Emoji, key: Int) {
        form.challenge = Challenge.Loading
        form.challengeJob = scope.launch {
            try {
                val body = Gson().toJson(mapOf("captchaTokenID" to emoji.captcha.id, "emojiNumber" to key)).toRequestBody("application/json".toMediaType())
                val answer = ask(Request.Builder().url(addressFor("${Dvach.address}/api/captcha/emoji/click")).post(body).build())
                val (next, solved) = readEmojiCaptcha(emoji.captcha.id, answer.body)
                if (solved != null) answered(form, CaptchaAnswer("emoji_captcha", emoji.captcha.id, solved))
                else form.challenge = next?.let { Challenge.Emoji(it) } ?: Challenge.Problem("The captcha was not accepted.")
            } catch (error: IOException) {
                form.challenge = Challenge.Problem("The answer could not be sent: ${error.message}")
            }
        }
    }

    private suspend fun loadLynxchan(form: ReplyForm): Challenge {
        val chan = form.board.chan
        val state = runCatching { JsonParser.parseString(ask(Request.Builder().url(addressFor("${chan.address}/blockBypass.js?json=1")).build()).body).asJsonObject }.getOrNull()
        val forBypass = (state?.get("data") as? JsonObject)?.get("valid")?.asBoolean == false
        val http = client()
        val bytes = runInterruptible(Dispatchers.IO) {
            http.newCall(Request.Builder().url(addressFor("${chan.address}/captcha.js")).header("Referer", chan.boardPage(form.board.code)).build()).execute().use {
                if (it.needsBrowserCheck()) throw BrowserCheckNeeded(chan.address)
                if (!it.isSuccessful) throw IOException("Server answered ${it.code}")
                it.body.bytes()
            }
        }
        val picture = decodeImage(bytes) ?: throw IOException("The site sent no picture.")
        val id = session.cookie(addressFor(chan.address).substringAfter("://").substringBefore('/').substringBefore(':'), "captchaid") ?: throw IOException("The site did not name its captcha.")
        // The first 24 letters are the number of the captcha.
        return Challenge.Letters(picture, id.take(24), forBypass)
    }

    fun solve(form: ReplyForm, letters: Challenge.Letters, text: String) {
        val chan = form.board.chan
        form.challenge = Challenge.Loading
        form.challengeJob = scope.launch {
            try {
                val request = when {
                    letters.forBypass -> PostRequest("${chan.address}/renewBypass.js?json=1", listOf("captcha" to text))
                    chan.name == "Endchan" -> PostRequest(
                        "${chan.address}/.api/solveCaptcha",
                        json = Gson().toJson(mapOf("captchaId" to letters.id, "parameters" to mapOf("captchaId" to letters.id, "boardUri" to form.board.code, "answer" to text), "auth" to emptyMap<String, String>())),
                    )
                    else -> PostRequest("${chan.address}/solveCaptcha.js?json=1", listOf("captchaId" to letters.id, "answer" to text))
                }
                val answer = ask(request)
                val root = runCatching { JsonParser.parseString(answer.body).asJsonObject }.getOrNull()
                val status = root?.get("status")?.takeIf { it.isJsonPrimitive }?.asString
                form.challenge = null
                when {
                    status == "hashcash" -> form.challenge = Challenge.Problem(
                        "The site wants your computer to do a calculation, which its own page does. Close the browser window when it is done.", "${chan.address}/blockBypass.js", "bypass",
                    )
                    status == "error" || (root == null && "error" in answer.body.lowercase()) -> {
                        form.message = root?.get("data")?.takeIf { it.isJsonPrimitive }?.asString ?: "The answer was wrong."
                        loadChallenge(form)
                    }
                    letters.forBypass -> send(form) // The site now knows this visitor.
                    else -> answered(form, CaptchaAnswer("lynxchan", letters.id, text))
                }
            } catch (error: IOException) {
                form.challenge = Challenge.Problem("The answer could not be sent: ${error.message}")
            }
        }
    }

    // ---- signing in

    /** Returns what went wrong, or null. The token and the PIN are not kept, only what the site gives back for them. */
    suspend fun signInChan4(token: String, pin: String): String? = signIn("${Chan4Posting.address}/auth", listOf("act" to "do_login", "id" to token, "pin" to pin)) { body ->
        if ("Your device is now authorized" in body && session.cookie("4chan.org", "pass_id") != null) null
        else plainText(body).take(200).ifEmpty { "4chan did not accept this pass." }
    }

    suspend fun signInDvach(passcode: String): String? = signIn("${Dvach.address}/user/passlogin?json=1", listOf("passcode" to passcode)) { body ->
        if (session.cookie(Dvach.host, "passcode_auth") != null) null
        else runCatching { JsonParser.parseString(body).asJsonObject.getAsJsonObject("error").get("message").asString }.getOrNull() ?: "2ch did not accept this passcode."
    }

    private suspend fun signIn(address: String, fields: List<Pair<String, String>>, read: (String) -> String?): String? = try {
        val body = FormBody.Builder().apply { fields.forEach { (name, value) -> add(name, value) } }.build()
        read(ask(Request.Builder().url(addressFor(address)).post(body).build()).body)
    } catch (check: BrowserCheckNeeded) {
        "The site wants to see a real browser first. Try to post once, pass the check, and come back."
    } catch (error: IOException) {
        error.message
    }

    // ---- file host

    /** Puts a file on catbox.moe, where anyone with the link can get it, and returns the link. */
    suspend fun uploadToCatbox(file: File, name: String): String {
        val body = MultipartBody.Builder().setType(MultipartBody.FORM).addFormDataPart("reqtype", "fileupload")
            .addFormDataPart("fileToUpload", name, file.asRequestBody("application/octet-stream".toMediaType())).build()
        val answer = ask(Request.Builder().url(addressFor("https://catbox.moe/user/api.php")).post(body).build())
        return answer.body.trim().takeIf { it.startsWith("https://") } ?: throw IOException("catbox.moe refused the file: ${answer.body.take(100)}")
    }
}
