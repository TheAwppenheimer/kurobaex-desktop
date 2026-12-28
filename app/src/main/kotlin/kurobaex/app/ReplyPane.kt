// The form for replies and new threads, with its files and captchas. After KurobaEx's reply layout. GPLv3.
package kurobaex.app

import kurobaex.core.serverName
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.draganddrop.dragAndDropTarget
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.Button
import androidx.compose.material.Checkbox
import androidx.compose.material.DropdownMenu
import androidx.compose.material.DropdownMenuItem
import androidx.compose.material.OutlinedTextField
import androidx.compose.material.RadioButton
import androidx.compose.material.Slider
import androidx.compose.material.Text
import androidx.compose.material.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.draganddrop.DragAndDropEvent
import androidx.compose.ui.draganddrop.DragAndDropTarget
import androidx.compose.ui.draganddrop.awtTransferable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.isCtrlPressed
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kurobaex.core.KurobaTheme
import kurobaex.sites.posting
import kurobaex.sites.readableSize
import java.awt.Toolkit
import java.awt.datatransfer.DataFlavor
import java.awt.datatransfer.Transferable
import java.awt.image.BufferedImage
import java.io.File
import java.net.URLEncoder
import kotlin.math.roundToInt
import kotlin.random.Random

@Composable
private fun secondsUntil(time: Long): Long {
    val left by produceState((time - System.currentTimeMillis()) / 1000 + 1, time) {
        while (true) {
            value = ((time - System.currentTimeMillis()) / 1000 + 1).coerceAtLeast(0)
            delay(500)
        }
    }
    return left
}

@OptIn(ExperimentalFoundationApi::class, ExperimentalComposeUiApi::class, ExperimentalLayoutApi::class)
@Composable
fun ReplyPane(theme: KurobaTheme, browser: Browser, form: ReplyForm) {
    if (!form.open) return
    val posting = browser.posting
    val scope = rememberCoroutineScope()
    val tint = Color(theme.textPrimary)
    var adding by remember { mutableStateOf(false) }
    var asking by remember { mutableStateOf<String?>(null) }
    var changing by remember { mutableStateOf<Attachment?>(null) }

    fun tell(work: suspend () -> Unit) {
        scope.launch {
            try {
                work()
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                form.message = error.message ?: error.javaClass.simpleName
            }
        }
    }

    /** Files or a picture from the clipboard or from another window. Returns false when there are none. */
    fun take(content: Transferable): Boolean = runCatching {
        when {
            content.isDataFlavorSupported(DataFlavor.javaFileListFlavor) -> {
                val files = (content.getTransferData(DataFlavor.javaFileListFlavor) as List<*>).filterIsInstance<File>()
                tell { files.forEach { posting.attach(form, it) } }
                files.isNotEmpty()
            }
            content.isDataFlavorSupported(DataFlavor.stringFlavor) -> false
            content.isDataFlavorSupported(DataFlavor.imageFlavor) -> {
                val picture = content.getTransferData(DataFlavor.imageFlavor) as java.awt.Image
                val copy = BufferedImage(picture.getWidth(null), picture.getHeight(null), BufferedImage.TYPE_INT_ARGB)
                copy.createGraphics().apply { drawImage(picture, 0, 0, null) }.dispose()
                tell { posting.attach(form, copy) }
                true
            }
            else -> false
        }
    }.getOrDefault(false)

    val drop = remember(form) {
        object : DragAndDropTarget {
            override fun onDrop(event: DragAndDropEvent) = take(event.awtTransferable)
        }
    }
    val scroll = rememberScrollState()
    LaunchedEffect(form.challenge) { if (form.challenge != null) scroll.scrollTo(0) }
    LaunchedEffect(form, form.comment.text, form.name, form.options, form.subject) {
        delay(700) // Waits for a pause in typing.
        posting.saveDraft(form)
    }

    Column(
        Modifier.fillMaxWidth().heightIn(max = 460.dp).background(Color(theme.backSecondary))
            .dragAndDropTarget({ true }, drop).verticalScroll(scroll).padding(horizontal = 10.dp, vertical = 6.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                if (form.thread == null) "New thread on ${form.board.label}" else "Reply to No.${form.thread}",
                Modifier.weight(1f), color = Color(theme.accent), fontWeight = FontWeight.Bold,
            )
            if (posting.signedIn(form.board)) Text("signed in", color = Color(theme.textHint), fontSize = 12.sp)
            IconAction("clear", "Close. What you wrote is kept", tint) { form.open = false }
        }
        // On top, because it needs an answer now.
        form.challenge?.let { ChallengeBox(theme, browser, form, it) }
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            OutlinedTextField(form.name, { form.name = it }, Modifier.weight(1f), label = { Text("Name") }, singleLine = true)
            OutlinedTextField(form.options, { form.options = it }, Modifier.weight(1f), label = { Text("Options (sage)") }, singleLine = true)
            if (form.thread == null) OutlinedTextField(form.subject, { form.subject = it }, Modifier.weight(1f), label = { Text("Subject") }, singleLine = true)
        }
        OutlinedTextField(
            form.comment, { form.comment = it }, label = { Text("Comment (Ctrl+Enter sends)") },
            modifier = Modifier.fillMaxWidth().height(140.dp).onPreviewKeyEvent { event ->
                if (event.type != KeyEventType.KeyDown || !event.isCtrlPressed) return@onPreviewKeyEvent false
                when (event.key) {
                    Key.Enter, Key.NumPadEnter -> true.also { posting.send(form) }
                    Key.V -> runCatching { take(Toolkit.getDefaultToolkit().systemClipboard.getContents(null)) }.getOrDefault(false)
                    else -> false
                }
            },
        )
        FlowRow(verticalArrangement = Arrangement.Center) {
            TextButton(onClick = { form.insert(">") }) { Text(">quote") }
            TextButton(onClick = { form.insert("[spoiler]", "[/spoiler]") }) { Text("spoiler") }
            TextButton(onClick = { form.insert("[code]", "[/code]") }) { Text("code") }
            Box {
                TextButton(onClick = { adding = true }) { Text("Attach...") }
                DropdownMenu(adding, { adding = false }) {
                    @Composable
                    fun Entry(title: String, action: () -> Unit) = DropdownMenuItem(onClick = {
                        adding = false
                        action()
                    }) { Text(title, fontSize = 14.sp) }
                    Entry("A file from this computer") { openFile("Choose a file to post")?.let { tell { posting.attach(form, it) } } }
                    Entry("The picture on the clipboard") {
                        if (!runCatching { take(Toolkit.getDefaultToolkit().systemClipboard.getContents(null)) }.getOrDefault(false)) form.message = "There is no picture on the clipboard."
                    }
                    Entry("A file from an address") { asking = "" }
                    Entry("A picture with sound (sound post)") {
                        val picture = openFile("First choose the picture or silent video") ?: return@Entry
                        val sound = openFile("Now choose the sound") ?: return@Entry
                        form.message = "Uploading the sound to catbox.moe..."
                        tell {
                            val link = posting.uploadToCatbox(sound, "sound.${sound.extension}")
                            val tag = "[sound=${URLEncoder.encode(link.removePrefix("https://"), Charsets.UTF_8)}]"
                            posting.attach(form, picture, "${picture.nameWithoutExtension.take(40)}$tag.${picture.extension}")
                            form.message = "Successfully created sound post"
                        }
                    }
                    Entry("Upload a file to catbox.moe and add its link") {
                        val file = openFile("Choose a file to upload") ?: return@Entry
                        form.message = "Uploading to catbox.moe..."
                        tell {
                            form.insert(posting.uploadToCatbox(file, "file.${file.extension}") + "\n")
                            form.message = null
                        }
                    }
                }
            }
            form.board.flags?.let { FlagChoice(form, it) }
            val limit = form.board.maxComment
            val length = form.comment.text.toByteArray().size
            if (limit > 0) {
                Text("$length / $limit", Modifier.align(Alignment.CenterVertically).padding(horizontal = 8.dp), color = Color(if (length > limit) theme.error else theme.textHint), fontSize = 12.sp)
            }
            if (form.sending) TextButton(onClick = { posting.cancel(form) }) { Text("Cancel") }
            Button(enabled = !form.sending && !form.isEmpty, onClick = { posting.send(form) }) { Text(if (form.sending) "Sending..." else "Send") }
        }
        val maxFiles = form.board.chan.posting?.maxFiles ?: 1
        if (form.files.size > maxFiles) Text("This site takes ${if (maxFiles == 1) "one file" else "$maxFiles files"} per post; only the first will be sent.", color = Color(theme.error), fontSize = 13.sp)
        form.files.forEach { file ->
            Row(Modifier.fillMaxWidth().padding(vertical = 3.dp), Arrangement.spacedBy(8.dp), Alignment.CenterVertically) {
                Box(Modifier.size(48.dp)) { file.picture?.let { Image(it, null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop) } }
                OutlinedTextField(file.name, { file.name = it.filter { letter -> letter >= ' ' && letter !in "<>:\"/\\|?*" } }, Modifier.weight(1f), singleLine = true)
                val size = remember(file) { file.file.length() }
                val most = if (file.file.extension.lowercase() in setOf("webm", "mp4") && form.board.maxVideo > 0) form.board.maxVideo else form.board.maxFile
                Text(readableSize(size), color = Color(if (most in 1..<size) theme.error else theme.textHint), fontSize = 12.sp)
                Row(Modifier.clickable { file.spoiler = !file.spoiler }, verticalAlignment = Alignment.CenterVertically) {
                    Checkbox(file.spoiler, onCheckedChange = null)
                    Text("Spoiler", fontSize = 12.sp)
                }
                TextButton(onClick = { changing = file }) { Text("Change") }
                IconAction("clear", "Remove the file", tint) { posting.detach(form, file) }
            }
        }
        form.waitUntil?.let { Text("The site asks to wait. Sent by itself in ${secondsUntil(it)} s.", color = Color(theme.textSecondary)) }
        form.message?.let { Text(it, Modifier.fillMaxWidth().clickable { form.message = null }.padding(4.dp), color = Color(theme.error), fontSize = 14.sp) }
    }

    asking?.let { address ->
        DialogBox(theme, 520, { asking = null }) {
            Column(Modifier.padding(20.dp)) {
                OutlinedTextField(address, { asking = it }, Modifier.fillMaxWidth(), label = { Text("Address of the file") }, singleLine = true)
                Row(Modifier.fillMaxWidth(), Arrangement.End) {
                    TextButton(onClick = { asking = null }) { Text("Cancel") }
                    TextButton(enabled = address.startsWith("http"), onClick = {
                        asking = null
                        tell {
                            val file = browser.mediaFile(address.trim())
                            posting.attach(form, file, kurobaex.core.serverName(address.trim()))
                        }
                    }) { Text("Attach") }
                }
            }
        }
    }
    changing?.let { file -> ChangeFileDialog(theme, posting, form, file) { changing = null } }
}

@Composable
private fun FlagChoice(form: ReplyForm, flags: Map<String, String>) {
    var open by remember { mutableStateOf(false) }
    Box {
        TextButton(onClick = { open = true }) { Text("Flag: ${form.flag?.let { flags[it] } ?: "none"}") }
        DropdownMenu(open, { open = false }) {
            (listOf<Pair<String?, String>>(null to "No flag") + flags.map { it.key to it.value }).forEach { (code, title) ->
                DropdownMenuItem(onClick = {
                    form.flag = code
                    open = false
                }) { Text(title, fontSize = 14.sp) }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ChallengeBox(theme: KurobaTheme, browser: Browser, form: ReplyForm, challenge: Challenge) {
    val posting = browser.posting
    Column(Modifier.fillMaxWidth().border(1.dp, Color(theme.accent)).padding(10.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("Captcha", Modifier.weight(1f), color = Color(theme.accent))
            IconAction("reload", "Another captcha", Color(theme.textPrimary)) { posting.loadChallenge(form) }
            IconAction("clear", "Not now", Color(theme.textPrimary)) {
                form.challengeJob?.cancel()
                form.challenge = null
            }
        }
        when (challenge) {
            is Challenge.Loading -> Text("Loading...", color = Color(theme.textHint))
            is Challenge.Cooldown -> Text("${challenge.text} Goes on in ${secondsUntil(challenge.until)} s.")
            is Challenge.Problem -> {
                Text(challenge.text)
                Row {
                    challenge.page?.let { page ->
                        TextButton(onClick = { browser.passCheck(page, challenge.cookie ?: "cf_clearance") { posting.send(form) } }) { Text("Open the browser window") }
                    }
                    TextButton(onClick = {
                        val chan = form.board.chan
                        browser.openWebsite(form.thread?.let { chan.threadPage(form.board.code, it) } ?: chan.boardPage(form.board.code))
                    }) { Text("Post in your web browser instead") }
                }
                browser.checkMessage?.let { Text(it, color = Color(theme.error), fontSize = 13.sp) }
            }
            is Challenge.Picks -> {
                val place = challenge.chosen.size.coerceAtMost(challenge.tasks.lastIndex)
                val task = challenge.tasks[place]
                Text("${place + 1}/${challenge.tasks.size}  ${task.title}   (${secondsUntil(form.captchaEnds)} s left)")
                val titlePictures = remember(task) { task.titleImages.mapNotNull(::decodeImage) }
                Row { titlePictures.forEach { Image(it, null, Modifier.padding(4.dp).heightIn(max = 90.dp)) } }
                val pictures = remember(task) { task.images.map(::decodeImage) }
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    pictures.forEachIndexed { index, picture ->
                        if (picture != null) Image(picture, "Picture ${index + 1}", Modifier.height(110.dp).clickable { posting.pick(form, challenge, index) })
                    }
                }
            }
            is Challenge.Emoji -> {
                val picture = remember(challenge) { decodeImage(challenge.captcha.picture) }
                picture?.let { Image(it, null, Modifier.heightIn(max = 160.dp)) }
                Text("Click the pictures that appear above.", color = Color(theme.textHint), fontSize = 13.sp)
                val keys = remember(challenge) { challenge.captcha.keys.map(::decodeImage) }
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    keys.forEachIndexed { index, key -> if (key != null) Image(key, "Key ${index + 1}", Modifier.size(52.dp).clickable { posting.press(form, challenge, index) }) }
                }
            }
            is Challenge.Letters -> {
                var text by remember(challenge) { mutableStateOf("") }
                Image(challenge.picture, null, Modifier.heightIn(max = 160.dp))
                if (challenge.forBypass) Text("The site asks this of new visitors before they can post.", color = Color(theme.textHint), fontSize = 13.sp)
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(text, { text = it }, Modifier.width(200.dp), label = { Text("What it says") }, singleLine = true)
                    Button(enabled = text.isNotBlank(), onClick = { posting.solve(form, challenge, text.trim()) }) { Text("OK") }
                }
            }
        }
    }
}

/** KurobaEx's re-encoding: another format, quality or size. What the camera wrote into the file is left out. */
@Composable
private fun ChangeFileDialog(theme: KurobaTheme, posting: Posting, form: ReplyForm, file: Attachment, onClose: () -> Unit) {
    val scope = rememberCoroutineScope()
    val picture = file.picture
    var format by remember { mutableStateOf("jpg") }
    var quality by remember { mutableStateOf(90f) }
    var size by remember { mutableStateOf(100f) }
    var working by remember { mutableStateOf(false) }
    DialogBox(theme, 460, onClose) {
        Column(Modifier.padding(20.dp)) {
            Text(file.name, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
            TextButton(onClick = { file.name = "${Random.nextLong(1_000_000_000_000, 9_999_999_999_999)}.${file.name.substringAfterLast('.')}" }) { Text("Replace the name with a random number") }
            if (picture == null) {
                Text("Only jpg, png and webp pictures can be re-encoded.", color = Color(theme.textHint))
            } else {
                Text("Re-encode. This also removes hidden information such as the place where a photo was taken.", fontSize = 13.sp, color = Color(theme.textSecondary))
                Row {
                    listOf("jpg", "png", "webp").forEach { type ->
                        Row(Modifier.clickable { format = type }.padding(8.dp), verticalAlignment = Alignment.CenterVertically) {
                            RadioButton(format == type, onClick = null)
                            Text(type.uppercase(), Modifier.padding(start = 6.dp))
                        }
                    }
                }
                if (format != "png") {
                    Text("Quality: ${quality.roundToInt()}%", fontSize = 13.sp)
                    Slider(quality, { quality = it }, valueRange = 10f..100f)
                }
                Text("Size: ${size.roundToInt()}%, ${(picture.width * size / 100).roundToInt()}x${(picture.height * size / 100).roundToInt()}", fontSize = 13.sp)
                Slider(size, { size = it }, valueRange = 5f..100f)
            }
            Row(Modifier.fillMaxWidth(), Arrangement.End) {
                TextButton(onClick = onClose) { Text("Close") }
                if (picture != null) Button(enabled = !working, onClick = {
                    working = true
                    scope.launch {
                        val bytes = withContext(Dispatchers.Default) { reencode(file.file.readBytes(), format, quality.roundToInt(), size / 100) }
                        if (bytes != null) posting.replace(form, file, bytes, format)
                        onClose()
                    }
                }) { Text("Re-encode") }
            }
        }
    }
}

fun reencode(source: ByteArray, format: String, quality: Int, scale: Float): ByteArray? {
    // Codec, unlike Image, tells how a phone held its camera.
    val origin = runCatching { org.jetbrains.skia.Codec.makeFromData(org.jetbrains.skia.Data.makeFromBytes(source)).use { it.encodedOrigin } }.getOrNull()
    val picture = org.jetbrains.skia.Image.makeFromEncoded(source)
    val turned = origin != null && origin.swapsWidthHeight()
    val fullWidth = if (turned) picture.height else picture.width
    val fullHeight = if (turned) picture.width else picture.height
    val width = (fullWidth * scale).roundToInt().coerceAtLeast(1)
    val height = (fullHeight * scale).roundToInt().coerceAtLeast(1)
    val surface = org.jetbrains.skia.Surface.makeRasterN32Premul(width, height)
    if (format == "jpg") surface.canvas.clear(org.jetbrains.skia.Color.WHITE)
    surface.canvas.scale(width / fullWidth.toFloat(), height / fullHeight.toFloat())
    if (origin != null) surface.canvas.concat(origin.toMatrix(fullWidth, fullHeight))
    surface.canvas.drawImageRect(
        picture, org.jetbrains.skia.Rect.makeWH(picture.width.toFloat(), picture.height.toFloat()), org.jetbrains.skia.Rect.makeWH(picture.width.toFloat(), picture.height.toFloat()),
        org.jetbrains.skia.FilterMipmap(org.jetbrains.skia.FilterMode.LINEAR, org.jetbrains.skia.MipmapMode.LINEAR), null, true,
    )
    val kind = when (format) {
        "png" -> org.jetbrains.skia.EncodedImageFormat.PNG
        "webp" -> org.jetbrains.skia.EncodedImageFormat.WEBP
        else -> org.jetbrains.skia.EncodedImageFormat.JPEG
    }
    return surface.makeImageSnapshot().encodeToData(kind, quality)?.bytes
}

@Composable
fun SignInDialog(theme: KurobaTheme, browser: Browser, onClose: () -> Unit) {
    val scope = rememberCoroutineScope()
    val chan4 = remember { browser.boardByCode("g") }
    val dvach = remember { browser.boardByCode("2ch.hk/b") }
    var token by remember { mutableStateOf("") }
    var pin by remember { mutableStateOf("") }
    var code by remember { mutableStateOf("") }
    var message by remember { mutableStateOf<String?>(null) }
    var busy by remember { mutableStateOf(false) }

    // The state of the cookies is no Compose state, so this counts the changes.
    var changes by remember { mutableStateOf(0) }
    fun run(work: suspend () -> String?) {
        busy = true
        message = "Signing in..."
        scope.launch {
            message = work() ?: "Signed in."
            busy = false
            changes++
        }
    }
    DialogBox(theme, 480, onClose) {
        Column(Modifier.padding(20.dp)) {
            Text("4chan Pass", color = Color(theme.accent))
            if (remember(changes) { browser.posting.signedIn(chan4) }) {
                TextButton(onClick = {
                    browser.session.forget("4chan.org", setOf("pass_id", "pass_enabled"))
                    changes++
                }) { Text("Signed in. Sign out") }
            } else {
                OutlinedTextField(token, { token = it }, Modifier.fillMaxWidth(), label = { Text("Token") }, singleLine = true)
                OutlinedTextField(pin, { pin = it }, Modifier.fillMaxWidth(), label = { Text("PIN") }, singleLine = true, visualTransformation = PasswordVisualTransformation())
                Button(enabled = !busy && token.isNotBlank() && pin.isNotBlank(), onClick = { run { browser.posting.signInChan4(token.trim(), pin.trim()).also { pin = "" } } }) { Text("Sign in") }
            }
            Text("2ch passcode", Modifier.padding(top = 12.dp), color = Color(theme.accent))
            if (remember(changes) { browser.posting.signedIn(dvach) }) {
                TextButton(onClick = {
                    browser.session.forget(kurobaex.sites.Dvach.host, setOf("passcode_auth"))
                    changes++
                }) { Text("Signed in. Sign out") }
            } else {
                OutlinedTextField(code, { code = it }, Modifier.fillMaxWidth(), label = { Text("Passcode") }, singleLine = true, visualTransformation = PasswordVisualTransformation())
                Button(enabled = !busy && code.isNotBlank(), onClick = { run { browser.posting.signInDvach(code.trim()).also { code = "" } } }) { Text("Sign in") }
            }
            message?.let { Text(it, Modifier.padding(top = 8.dp), color = Color(theme.textSecondary)) }
            Text(
                "Your token, PIN and passcode are not kept. What the site gives back for them is encrypted by Windows for your user.",
                Modifier.padding(top = 8.dp), color = Color(theme.textHint), fontSize = 12.sp,
            )
            TextButton(onClick = onClose, Modifier.align(Alignment.End)) { Text("Done") }
        }
    }
}
