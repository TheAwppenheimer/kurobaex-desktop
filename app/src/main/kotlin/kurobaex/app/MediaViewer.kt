package kurobaex.app

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.foundation.ContextMenuArea
import androidx.compose.foundation.ContextMenuItem
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.CircularProgressIndicator
import androidx.compose.material.DropdownMenu
import androidx.compose.material.DropdownMenuItem
import androidx.compose.material.Slider
import androidx.compose.material.SliderDefaults
import androidx.compose.material.Text
import androidx.compose.material.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.toComposeImageBitmap
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEvent
import androidx.compose.ui.input.key.isShiftPressed
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.onPointerEvent
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.util.VelocityTracker
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.ClipboardManager
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kurobaex.core.KurobaTheme
import kurobaex.core.Playing
import kurobaex.core.SoundSync
import kurobaex.core.serverName
import kurobaex.sites.Board
import kurobaex.sites.PostImage
import kurobaex.sites.soundLink
import org.jetbrains.skia.FilterMipmap
import org.jetbrains.skia.FilterMode
import org.jetbrains.skia.MipmapMode
import org.jetbrains.skia.Rect
import java.io.File
import java.util.concurrent.atomic.AtomicReference
import javax.swing.SwingUtilities
import kotlin.math.abs
import kotlin.math.min
import kotlin.math.roundToInt
import org.jetbrains.skia.Image as SkiaImage

val videoTypes = setOf("webm", "mp4", "gif")
val imageTypes = setOf("jpg", "jpeg", "png", "webp")

/** The see-through black KurobaEx puts behind its buttons and controls. */
private val SHADE = Color(0x80000000)

/** The thread stays visible behind the viewer, dimmed. */
private val BACKDROP = Color(0xD9000000)

/** How far a file must be pulled to go to the next one. */
private val SWIPE_DISTANCE = 45.dp

/** How far a file must be pulled up or down before letting go does something. */
private val PULL_DISTANCE = 110.dp
private const val AUTO_SWIPE_MS = 4_000L

/** A flick faster than this, per second, goes to the next file whatever the distance. */
private val SWIPE_SPEED = 350.dp

/** One file, with the post it belongs to when that is known. */
class MediaItem(
    val image: PostImage,
    val board: Board?,
    val post: Long?,
    /** The post's place in the thread or catalog behind the viewer. */
    val place: Int? = null,
    val thread: Long? = null,
)

/** What the viewer is showing: a list of files and a place in it. */
class ViewerState(val items: List<MediaItem>, start: Int, val tab: ThreadTab?, private val sound: SoundState) {
    var index by mutableStateOf(start)
    var player by mutableStateOf<MpvPlayer?>(null)

    /** KurobaEx's "auto page swiper": goes to the next file by itself. */
    var autoSwipe by mutableStateOf(false)

    /** The sound linked in the name of the file on screen, once it is loaded. */
    var soundPlayer by mutableStateOf<MpvPlayer?>(null)
    var soundSync: SoundSync? = null

    /** What is told about that sound while it is not playing, and what a click on it does. */
    var soundNote by mutableStateOf<Pair<String, (() -> Unit)?>?>(null)
    val soundPositions = HashMap<Int, Double>()

    /** What the buttons steer: the video, or the sound that belongs to a picture. */
    val main get() = player ?: soundPlayer

    /** A click on the picture hides and shows everything around it. */
    var controlsVisible by mutableStateOf(true)

    /** How often each file was reloaded. A new number makes the viewer load it from the site again. */
    val reloads = mutableStateMapOf<Int, Int>()

    /** Files that are on screen, or waiting just beside it ready to be shown. */
    val ready = mutableStateMapOf<Int, Boolean>()

    /** What the video on screen is doing. */
    var playback by mutableStateOf<Playback?>(null)

    /** The file whose download button was pressed last. */
    var askedFor = -1

    /** Where each video was left, unless videos always start from the beginning. */
    val positions = HashMap<Int, String>()

    /** For the build check: what really reached the screen. */
    var shownImage: ImageBitmap? = null
    @Volatile var framesShown = 0

    val muted get() = sound.muted
    val volume get() = sound.volume

    fun move(step: Int) {
        index = (index + step).coerceIn(items.indices)
    }

    fun togglePause() {
        val now = playback
        // At the very end there is nothing left to go on with.
        if (now != null && now.paused && now.length > 1 && now.position > now.length - 0.1f) restart()
        else main?.command("cycle", "pause")
    }

    fun restart() {
        val both = soundSync
        if (both != null) return both.restart()
        main?.command("seek", "0", "absolute")
        main?.set("pause", "no")
    }

    fun skip(seconds: Int) {
        main?.command("seek", seconds.toString())
    }

    fun seek(position: Float) {
        main?.command("seek", position.toString(), "absolute")
    }

    fun toggleMute() {
        sound.muted = !sound.muted
        listOfNotNull(player, soundPlayer).forEach { it.set("mute", if (sound.muted) "yes" else "no") }
    }

    fun changeVolume(value: Int) {
        sound.volume = value.coerceIn(0, 100)
        listOfNotNull(player, soundPlayer).forEach { it.set("volume", sound.volume.toString()) }
    }

    /** Returns true when the key was used. */
    fun onKey(event: KeyEvent, close: () -> Unit): Boolean {
        val direction = if (event.key == Key.DirectionRight) 1 else -1
        when (event.key) {
            Key.DirectionLeft, Key.DirectionRight -> if (event.isShiftPressed) skip(5 * direction) else move(direction)
            Key.DirectionUp -> changeVolume(volume + 5)
            Key.DirectionDown -> changeVolume(volume - 5)
            Key.Spacebar -> togglePause()
            Key.M -> toggleMute()
            Key.Escape -> close()
            else -> return false
        }
        return true
    }
}

/** Kept while the app runs, so sound stays on for the next video. */
class SoundState(options: Options) {
    var muted by mutableStateOf(options.startMuted.on)
    var volume by mutableStateOf(100)
}

/** Opens over the app, laid out like KurobaEx on a tablet: title on top, buttons on the left, controls below. */
@Composable
fun MediaViewer(
    theme: KurobaTheme,
    browser: Browser,
    state: ViewerState,
    catalogView: CatalogView,
    inBackground: Boolean,
    onClose: () -> Unit,
) {
    val scope = rememberCoroutineScope()
    val drag = remember { Animatable(0f) }
    val speed = remember { VelocityTracker() }
    var width by remember { mutableStateOf(1) }
    var seeking by remember { mutableStateOf<Float?>(null) }
    val swipeDistance = with(LocalDensity.current) { SWIPE_DISTANCE.toPx() }
    val swipeSpeed = with(LocalDensity.current) { SWIPE_SPEED.toPx() }

    // The thread or catalog behind follows along, so closing the viewer lands on the right post.
    val opened = remember { state.index }
    var followed by remember { mutableStateOf(false) }
    LaunchedEffect(state.index) {
        if (state.index != opened) followed = true
        if (!followed) return@LaunchedEffect // Opening a file must not move the page.
        val place = state.items[state.index].place ?: return@LaunchedEffect
        val tab = state.tab
        if (tab != null) tab.listState.scrollToItem(place) else browser.activeBoard?.scrollTo(catalogView, place)
    }

    // The files beside this one are kept ready by their own pages. With this on, the next two are fetched too.
    LaunchedEffect(state.index, browser.options.preloadTwo.on) {
        if (!browser.options.preloadTwo.on) return@LaunchedEffect
        snapshotFlow { state.ready[state.index] }.first { it == true }
        for (index in listOf(state.index + 2, state.index - 2)) {
            val near = state.items.getOrNull(index)?.image ?: continue
            if (near.extension.lowercase() !in videoTypes + imageTypes) continue
            try {
                browser.mediaFile(near.imageUrl)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                // Shown as an error only if the person really opens it.
            }
        }
    }

    // A pull is either sideways or up and down, decided by its first movement.
    var pull by remember { mutableStateOf(0f) }
    var upright by remember { mutableStateOf<Boolean?>(null) }
    val pullDistance = with(LocalDensity.current) { PULL_DISTANCE.toPx() }
    fun pullAction() = (if (pull < 0) browser.options.pullUp else browser.options.pullDown).value.takeIf { abs(pull) > pullDistance && it != PullAction.NOTHING }

    fun onDrag(amount: Offset) {
        if (upright == null) upright = abs(amount.y) > abs(amount.x) * 1.5f
        if (upright == true) {
            pull += amount.y
            return
        }
        speed.addPosition(System.currentTimeMillis(), Offset(drag.value + amount.x, 0f))
        scope.launch { drag.snapTo(drag.value + amount.x) }
    }

    // A short pull is enough, and a quick flick needs even less.
    fun endDrag() {
        val action = pullAction()
        val wasUpright = upright == true
        upright = null
        pull = 0f
        if (wasUpright) {
            when (action) {
                PullAction.SAVE -> {
                    state.askedFor = state.index
                    browser.save(listOf(state.items[state.index]))
                }
                PullAction.CLOSE -> onClose()
                PullAction.ALBUM -> {
                    browser.openAlbum(state.tab)
                    onClose()
                }
                else -> Unit
            }
            return
        }
        val moved = drag.value
        val velocity = speed.calculateVelocity().x
        speed.resetTracking()
        val step = when {
            abs(velocity) > swipeSpeed && velocity * moved > 0 -> if (velocity < 0) 1 else -1
            abs(moved) > swipeDistance -> if (moved < 0) 1 else -1
            else -> 0
        }
        scope.launch {
            if (step != 0 && state.index + step in state.items.indices) {
                // The next file takes over at once; the slide only finishes the movement.
                state.move(step)
                drag.snapTo(moved + step * width)
            }
            drag.animateTo(0f, tween(160))
        }
    }

    LaunchedEffect(state.index, state.autoSwipe) {
        if (!state.autoSwipe) return@LaunchedEffect
        snapshotFlow { state.ready[state.index] }.first { it == true }
        delay(AUTO_SWIPE_MS)
        // A video is watched to its end first.
        while (state.playback?.let { !it.paused && it.position < it.length - 0.6f } == true) delay(200)
        if (state.index < state.items.lastIndex) state.move(1) else state.autoSwipe = false
    }

    val clipboard = LocalClipboardManager.current
    ContextMenuArea(items = { fileMenu(browser, state, clipboard) }) { Box(
        Modifier.fillMaxSize().background(BACKDROP).clipToBounds()
            .onSizeChanged { width = it.width.coerceAtLeast(1) }
            // Also keeps clicks from reaching the screen underneath.
            .pointerInput(state) { detectTapGestures { state.controlsVisible = !state.controlsVisible } },
    ) {
        // The files on both sides wait just outside the screen, already loaded.
        // Nothing may stand between this loop and key(): that would make Compose rebuild a page when its
        // place in the loop changes, and a waiting video would start loading again.
        for (index in (state.index - 1).coerceAtLeast(0)..(state.index + 1).coerceAtMost(state.items.lastIndex)) {
            // The position is part of the key: two posts can hold the same file.
            key(index, state.reloads[index] ?: 0) {
                MediaContent(
                    theme, browser, state, index, state.items[index].image, inBackground,
                    Modifier.fillMaxSize().offset { IntOffset(((index - state.index) * width + drag.value).roundToInt(), if (index == state.index) pull.roundToInt() else 0) },
                    ::onDrag, ::endDrag,
                )
            }
        }
        Column(Modifier.align(Alignment.BottomCenter), horizontalAlignment = Alignment.CenterHorizontally) {
            state.soundNote?.let { (text, action) ->
                Text(
                    text, Modifier.background(SHADE).clickable(enabled = action != null) { action?.invoke() }.padding(10.dp),
                    color = Color.White, fontSize = 14.sp,
                )
            }
            if (state.controlsVisible && state.main != null) {
                Controls(
                    theme, state, state.playback, seeking, Modifier,
                    onDrag = { seeking = it },
                    onDragEnd = {
                        seeking?.let(state::seek)
                        seeking = null
                    },
                )
            }
        }
        pullAction()?.let {
            Text(it.title, Modifier.align(Alignment.Center).background(SHADE, CircleShape).padding(horizontal = 20.dp, vertical = 12.dp), color = Color.White)
        }
        if (state.controlsVisible) {
            TopBar(theme, browser, state, onClose)
            ActionStrip(browser, state, Modifier.align(Alignment.CenterStart), onClose)
        }
        val tab = state.tab
        if (tab != null && tab.popups.isNotEmpty()) QuotePopup(theme, browser, tab, onShowInThread = onClose)
    } }
}

/** KurobaEx's menu for a long press on a file. */
private fun fileMenu(browser: Browser, state: ViewerState, clipboard: ClipboardManager): List<ContextMenuItem> {
    val image = state.items[state.index].image
    fun copy(title: String, text: String?) = if (text.isNullOrEmpty()) null else ContextMenuItem(title) { clipboard.setText(AnnotatedString(text)) }
    // Search engines cannot look at videos, but they can at the small picture.
    val searchable = if (image.extension.lowercase() in videoTypes) image.thumbnailUrl else image.imageUrl
    return listOfNotNull(
        copy("Copy file address", image.imageUrl),
        copy("Copy thumbnail address", image.thumbnailUrl),
        copy("Copy original file name", "${image.fileName}.${image.extension}"),
        copy("Copy server file name", serverName(image.imageUrl)),
        copy("Copy file hash (MD5)", image.md5),
        ContextMenuItem("Open in a browser") { browser.openWebsite(image.imageUrl) },
        ContextMenuItem("Image search") { browser.imageSearch = searchable }.takeIf { searchable.isNotEmpty() },
        ContextMenuItem("Download file") {
            state.askedFor = state.index
            browser.save(listOf(state.items[state.index]))
        },
        ContextMenuItem("Download file (show options)") { browser.saveDialog = listOf(state.items[state.index]) },
    )
}

@Composable
private fun BoxScope.TopBar(theme: KurobaTheme, browser: Browser, state: ViewerState, onClose: () -> Unit) {
    val image = state.items[state.index].image
    var menu by remember { mutableStateOf(false) }
    val options = browser.options
    Row(
        Modifier.align(Alignment.TopCenter).fillMaxWidth().background(SHADE).padding(horizontal = 6.dp, vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        IconAction("back", "Close", Color.White, onClick = onClose)
        Column(Modifier.weight(1f).padding(horizontal = 6.dp)) {
            Text(
                "${image.fileName}.${image.extension}", color = Color.White, fontSize = 17.sp,
                maxLines = 1, overflow = TextOverflow.Ellipsis,
            )
            val details = listOfNotNull(
                "${state.index + 1}/${state.items.size}",
                "${image.width}x${image.height}".takeIf { image.width > 0 },
                "${image.size / 1024} kB".takeIf { image.size > 0 },
            )
            Text(details.joinToString(", "), color = Color.White, fontSize = 12.sp)
        }
        Box {
            IconAction("more", "Viewer options", Color.White) { menu = true }
            DropdownMenu(menu, { menu = false }) {
                if (state.items[state.index].post != null) {
                    DropdownMenuItem(onClick = {
                        browser.openAlbum(state.tab)
                        onClose()
                    }) { Text("Open album", fontSize = 14.sp) }
                }
                DropdownMenuItem(onClick = {
                    menu = false
                    browser.saveDialog = listOf(state.items[state.index])
                }) { Text("Download file (show options)", fontSize = 14.sp) }
                OptionItem("Allow image transparency", options.transparency)
                OptionItem("Auto reveal image spoilers", options.revealSpoilers)
                OptionItem("Enable automatic video looping", options.loop)
                OptionItem("Start videos muted", options.startMuted)
                OptionItem("Always reset videos to beginning", options.resetToStart)
                OptionItem("Automatically swipe to the next media after downloading it", options.nextAfterDownload)
                OptionItem("Pause players when the app is minimized", options.pauseInBackground)
                OptionItem("Load two files ahead instead of one", options.preloadTwo)
                OptionItem("Enable sound posts (sounds come from other file hosts)", options.soundPosts)
                DropdownMenuItem(onClick = {
                    menu = false
                    state.autoSwipe = !state.autoSwipe
                }) { Text(if (state.autoSwipe) "Stop auto page swiper" else "Launch auto page swiper", fontSize = 14.sp) }
                DropdownMenuItem(onClick = {
                    menu = false
                    browser.gestureSettings = true
                }) { Text("Media viewer gesture settings", fontSize = 14.sp) }
                DropdownMenuItem(onClick = {
                    menu = false
                    browser.buttonSettings = true
                }) { Text("Reorder media viewer buttons", fontSize = 14.sp) }
            }
        }
    }
}

/** The round buttons: go to post, replies, reload, download. */
@Composable
private fun ActionStrip(browser: Browser, state: ViewerState, modifier: Modifier, onClose: () -> Unit) {
    val item = state.items[state.index]
    val round = Modifier.background(SHADE, CircleShape)
    val file = browser.downloads.byUrl[item.image.imageUrl]
    // What was already so when this file came on screen is not told again.
    var told by remember(state.index) { mutableStateOf(file?.state) }
    var message by remember { mutableStateOf<String?>(null) }

    LaunchedEffect(state.index, file?.state) {
        if (file == null || file.state == told) return@LaunchedEffect
        told = file.state
        message = when (file.state) {
            Saving.DONE -> "Saved to ${file.savedTo?.path}"
            Saving.SKIPPED -> "Already there, so it was not downloaded again."
            Saving.FAILED -> "Could not save: ${file.message}"
            Saving.DUPLICATE -> "A file with this name is already there."
            else -> null
        }
        if (file.state == Saving.DONE && state.askedFor == state.index && browser.options.nextAfterDownload.on) state.move(1)
    }

    Row(modifier.padding(start = 12.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(verticalArrangement = Arrangement.spacedBy(20.dp)) {
            val board = item.board
            val post = item.post
            for (button in browser.options.viewerButtons) {
                when (button) {
                    ViewerButton.GO_TO_POST -> {
                        if (board != null && post != null) {
                            IconAction("goto", "Go to post", Color.White, round, 26.dp) {
                                val tab = state.tab
                                if (tab != null) tab.goTo = post else browser.openThread(board, item.thread ?: post, post.takeIf { item.thread != null && item.thread != post })
                                onClose()
                            }
                        }
                    }
                    ViewerButton.REPLIES -> {
                        val replies = state.tab?.replies?.get(post).orEmpty()
                        if (replies.isNotEmpty()) {
                            Box {
                                IconAction("replies", "Replies to this post", Color.White, round, 26.dp) {
                                    state.tab?.showPosts(replies)
                                }
                                Text(
                                    if (replies.size > 99) "99+" else "${replies.size}",
                                    Modifier.align(Alignment.TopEnd).background(SHADE, CircleShape).padding(horizontal = 5.dp),
                                    color = Color.White, fontSize = 11.sp,
                                )
                            }
                        }
                    }
                    ViewerButton.RELOAD -> {
                        IconAction("reload", "Download the file again and show it", Color.White, round, 26.dp) {
                            browser.forgetMedia(item.image.imageUrl)
                            state.positions.remove(state.index)
                            state.reloads[state.index] = (state.reloads[state.index] ?: 0) + 1
                        }
                    }
                    ViewerButton.DOWNLOAD -> {
                        fun download() {
                            state.askedFor = state.index
                            browser.save(listOf(item))
                        }
                        ContextMenuArea(items = {
                            listOf(
                                ContextMenuItem("Download file", ::download),
                                ContextMenuItem("Download file (show options)") { browser.saveDialog = listOf(item) },
                            )
                        }) {
                            val done = file?.state == Saving.DONE || file?.state == Saving.SKIPPED
                            IconAction(
                                if (done) "done" else "download", "Download (right-click for options)", Color.White, round, 26.dp,
                                enabled = !done && file?.state?.isActive != true, onClick = ::download,
                            )
                        }
                    }
                }
            }
        }
        message?.let {
            Text(it, Modifier.padding(start = 16.dp).background(SHADE).padding(10.dp).widthIn(max = 500.dp), color = Color.White)
            LaunchedEffect(it) {
                delay(4_000)
                message = null
            }
        }
    }
}

@Composable
private fun MediaContent(
    theme: KurobaTheme,
    browser: Browser,
    state: ViewerState,
    index: Int,
    image: PostImage,
    inBackground: Boolean,
    modifier: Modifier,
    onDrag: (Offset) -> Unit,
    onDragEnd: () -> Unit,
) {
    val active = index == state.index
    val type = image.extension.lowercase()
    var file by remember { mutableStateOf<File?>(null) }
    var bitmap by remember { mutableStateOf<ImageBitmap?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    var hidden by remember { mutableStateOf(image.spoiler && !browser.options.revealSpoilers.on) }

    DisposableEffect(Unit) { onDispose { state.ready.remove(index) } }
    LaunchedEffect(error, hidden) { if (error != null || hidden) state.ready[index] = true }
    LaunchedEffect(hidden) {
        if (hidden) return@LaunchedEffect
        // The file being looked at always goes first.
        snapshotFlow { index == state.index || state.ready[state.index] == true }.first { it }
        if (type !in videoTypes && type !in imageTypes) {
            error = ".$type files cannot be shown yet. You can still download this one."
            return@LaunchedEffect
        }
        try {
            val loaded = browser.mediaFile(image.imageUrl)
            if (type in imageTypes) {
                bitmap = withContext(Dispatchers.IO) {
                    SkiaImage.makeFromEncoded(loaded.readBytes()).toComposeImageBitmap()
                }
                state.ready[index] = true
            } else {
                file = loaded
            }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (problem: Exception) {
            error = "Could not load: ${problem.message}"
        }
    }

    if (active) SideEffect { state.shownImage = bitmap }
    val sound = remember(browser.options.soundPosts.on) { if (browser.options.soundPosts.on) soundLink(image.fileName) else null }
    if (sound != null && !hidden && error == null) {
        LinkedSound(browser, state, index, sound, isVideo = type in videoTypes, loaded = bitmap != null || file != null, inBackground)
    }
    val pull by rememberUpdatedState(onDrag)
    val pullEnd by rememberUpdatedState(onDragEnd)
    val swipe = Modifier.pointerInput(Unit) {
        detectDragGestures(onDragEnd = { pullEnd() }, onDragCancel = { pullEnd() }) { change, amount ->
            change.consume()
            pull(amount)
        }
    }
    val picture = bitmap
    val video = file
    when {
        error != null -> Centred(modifier.then(swipe)) { Text(error!!, color = Color(theme.error)) }
        hidden -> Centred(modifier.then(swipe)) { TextButton(onClick = { hidden = false }) { Text("Spoiler. Click to show it.") } }
        picture != null -> {
            val paper = if (browser.options.transparency.on) null else Color(theme.back)
            ZoomableImage(picture, paper, modifier, onDrag, onDragEnd)
        }
        video != null -> VideoPlayer(browser.options, state, index, video, inBackground, modifier.then(swipe)) { error = it }
        else -> Centred(modifier.then(swipe)) { CircularProgressIndicator() }
    }
}

/** mpv as seen by [SoundSync]. */
private class MpvPlaying(private val player: MpvPlayer) : Playing {
    private fun number(name: String) = player.property(name)?.toDoubleOrNull() ?: 0.0
    override val length get() = number("duration")
    override val position get() = number("time-pos")
    override val running get() = player.property("pause") == "no" && !ended
    override val ended get() = player.property("eof-reached") == "yes"
    override fun play() = player.set("pause", "no")
    override fun pause() = player.set("pause", "yes")
    override fun seek(position: Double) = player.command("seek", position.toString(), "absolute+exact")
    override fun loop(on: Boolean) {
        val wanted = if (on) "inf" else "no"
        if (player.property("loop-file") != wanted) player.set("loop-file", wanted)
    }
}

/** The sound of a "sound post". It is loaded only for the file being looked at, because every load tells a stranger's host. */
@Composable
private fun LinkedSound(
    browser: Browser, state: ViewerState, index: Int, url: String, isVideo: Boolean, loaded: Boolean, inBackground: Boolean,
) {
    val active = index == state.index
    val options = browser.options
    var attempt by remember { mutableStateOf(0) }
    var file by remember { mutableStateOf<File?>(null) }
    var note by remember { mutableStateOf<Pair<String, (() -> Unit)?>?>(null) }
    fun failed(why: String?) {
        file = null
        note = "Failed to load sound ($why). Click to retry." to { attempt++ }
    }

    LaunchedEffect(active, attempt) {
        if (!active || file != null) return@LaunchedEffect
        note = "Loading sound..." to null
        try {
            file = browser.soundFile(url) { share -> note = "Loading sound... ${(share * 100).toInt()}%" to null }
            note = null
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (problem: Exception) {
            failed(problem.message)
        }
    }
    DisposableEffect(active, note) {
        if (active) state.soundNote = note
        onDispose { if (active) state.soundNote = null }
    }

    val sound = file ?: return
    val player = remember(sound) {
        val settings = mapOf(
            "vid" to "no", "pause" to "yes", "keep-open" to "yes", "mute" to if (state.muted) "yes" else "no",
            "volume" to state.volume.toString(),
        )
        MpvPlayer(sound, settings, onFrame = { it.close() }, onError = { problem -> SwingUtilities.invokeLater { failed(problem) } })
    }
    DisposableEffect(player) { onDispose { player.close() } }
    DisposableEffect(player, active) {
        if (active) {
            if (!isVideo) state.playback = null
            state.soundPlayer = player
            player.set("mute", if (state.muted) "yes" else "no")
            player.set("volume", state.volume.toString())
        }
        onDispose {
            if (active) {
                player.set("pause", "yes")
                player.property("time-pos")?.toDoubleOrNull()?.let { state.soundPositions[index] = it }
                if (state.soundPlayer === player) state.soundPlayer = null
                if (!isVideo) state.playback = null
            }
        }
    }
    val video = if (isVideo) state.player else null
    LaunchedEffect(player, active, loaded, video) {
        if (!active || !loaded || (isVideo && video == null)) return@LaunchedEffect
        val start = if (options.resetToStart.on) 0.0 else state.soundPositions[index] ?: 0.0
        val own = MpvPlaying(player)
        var tries = 0
        while (withContext(Dispatchers.IO) { own.length } <= 0) {
            if (++tries == 100) return@LaunchedEffect failed("it could not be played")
            delay(100)
        }
        if (video != null) {
            val sync = SoundSync(MpvPlaying(video), own, start)
            state.soundSync = sync
            try {
                while (true) {
                    withContext(Dispatchers.IO) { sync.tick(System.nanoTime() / 1e9, options.loop.on) }
                    delay(100)
                }
            } finally {
                player.set("pause", "yes")
                if (state.soundSync === sync) state.soundSync = null
            }
        }
        if (start > 0) own.seek(start)
        own.play()
        while (true) {
            state.playback = withContext(Dispatchers.IO) {
                own.loop(options.loop.on)
                Playback(own.position.toFloat(), own.length.toFloat(), !own.running, hasSound = true)
            }
            delay(200)
        }
    }
    if (!isVideo) LaunchedEffect(inBackground) { if (inBackground && options.pauseInBackground.on) player.set("pause", "yes") }
}

@Composable
private fun Centred(modifier: Modifier, content: @Composable () -> Unit) {
    Box(modifier, contentAlignment = Alignment.Center) { content() }
}

class Playback(val position: Float, val length: Float, val paused: Boolean, val hasSound: Boolean)

@Composable
private fun VideoPlayer(
    options: Options,
    state: ViewerState,
    index: Int,
    file: File,
    inBackground: Boolean,
    modifier: Modifier,
    onError: (String) -> Unit,
) {
    val active = index == state.index
    var frame by remember { mutableStateOf<SkiaImage?>(null) }
    val isActive by rememberUpdatedState(active)

    val player = remember {
        val waiting = AtomicReference<SkiaImage?>(null)
        val settings = buildMap {
            // A video beside the screen shows its first picture and waits.
            put("pause", if (active) "no" else "yes")
            put("mute", if (state.muted) "yes" else "no")
            put("volume", state.volume.toString())
            put("loop-file", if (options.loop.on) "inf" else "no")
            put("keep-open", "yes")
            if (!options.resetToStart.on) state.positions[index]?.let { put("start", it) }
        }
        MpvPlayer(
            file, settings,
            onFrame = { picture ->
                // Only the newest picture is shown; one the screen had no time for is dropped.
                val skipped = waiting.getAndSet(picture)
                if (skipped != null) {
                    skipped.close()
                } else {
                    SwingUtilities.invokeLater {
                        waiting.getAndSet(null)?.let { newest ->
                            frame?.close()
                            frame = newest
                            state.ready[index] = true
                            if (isActive) state.framesShown++
                        }
                    }
                }
            },
            onError = { problem -> SwingUtilities.invokeLater { onError(problem) } },
        )
    }

    DisposableEffect(player) { onDispose { player.close() } }
    DisposableEffect(player, active) {
        if (active) {
            state.playback = null
            state.player = player
            player.set("mute", if (state.muted) "yes" else "no")
            player.set("volume", state.volume.toString())
            player.set("pause", "no")
        }
        onDispose {
            if (active) {
                state.playback?.let { state.positions[index] = it.position.toString() }
                player.set("pause", "yes")
                if (options.resetToStart.on) player.command("seek", "0", "absolute")
                if (state.player === player) state.player = null
            }
        }
    }
    LaunchedEffect(options.loop.on) { player.set("loop-file", if (options.loop.on) "inf" else "no") }
    LaunchedEffect(inBackground) {
        if (inBackground && options.pauseInBackground.on) player.set("pause", "yes")
    }
    LaunchedEffect(player, active) {
        if (!active) return@LaunchedEffect
        var checks = 0
        while (true) {
            val now = withContext(Dispatchers.IO) {
                val length = player.property("duration")?.toFloatOrNull() ?: return@withContext null
                Playback(
                    position = player.property("time-pos")?.toFloatOrNull() ?: 0f,
                    length = length,
                    paused = player.property("pause") == "yes",
                    hasSound = player.property("aid").let { it != null && it != "no" },
                )
            }
            state.playback = now
            if (++checks == 15 && now == null && player.property("idle-active") == "yes") {
                onError("This video could not be played.")
            }
            delay(200)
        }
    }

    Box(modifier.onSizeChanged { player.resize(it.width, it.height) }) {
        Canvas(Modifier.fillMaxSize()) {
            val picture = frame ?: return@Canvas
            val area = fit(picture.width, picture.height)
            // mpv leaves the pictures' transparency byte empty, so without this the thread would shine through.
            drawRect(Color.Black, area.first, area.second)
            drawIntoCanvas { canvas ->
                canvas.nativeCanvas.drawImageRect(
                    picture,
                    Rect.makeWH(picture.width.toFloat(), picture.height.toFloat()),
                    Rect.makeXYWH(area.first.x, area.first.y, area.second.width, area.second.height),
                    FilterMipmap(FilterMode.LINEAR, MipmapMode.NONE), null, true,
                )
            }
        }
        if (frame == null) CircularProgressIndicator(Modifier.align(Alignment.Center))
    }
}

/** The largest place a picture fits in, centred. */
private fun DrawScope.fit(width: Int, height: Int): Pair<Offset, Size> {
    val scale = min(size.width / width, size.height / height)
    val fitted = Size(width * scale, height * scale)
    return Offset((size.width - fitted.width) / 2, (size.height - fitted.height) / 2) to fitted
}

@Composable
private fun Controls(
    theme: KurobaTheme,
    state: ViewerState,
    now: Playback?,
    dragging: Float?,
    modifier: Modifier,
    onDrag: (Float) -> Unit,
    onDragEnd: () -> Unit,
) {
    val length = (now?.length ?: 0f).coerceAtLeast(0.01f)
    val position = (dragging ?: now?.position ?: 0f).coerceIn(0f, length)
    val colors = SliderDefaults.colors(
        thumbColor = Color(theme.accent), activeTrackColor = Color(theme.accent), inactiveTrackColor = Color.Gray,
    )
    Column(
        modifier.fillMaxWidth().background(SHADE).pointerInput(Unit) { detectTapGestures { } }.padding(horizontal = 12.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(clock(position), color = Color.White, fontSize = 14.sp)
            Slider(
                position, onDrag, Modifier.weight(1f).padding(horizontal = 8.dp),
                valueRange = 0f..length, colors = colors, onValueChangeFinished = onDragEnd,
            )
            Text(clock(now?.length ?: 0f), color = Color.White, fontSize = 14.sp)
        }
        Row(
            Modifier.padding(bottom = 6.dp), verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(20.dp),
        ) {
            val hasSound = now?.hasSound != false || state.soundPlayer != null
            IconAction(
                if (state.muted || !hasSound) "muted" else "sound",
                if (hasSound) "Sound on or off" else "This file has no sound", Color.White,
                enabled = hasSound, onClick = state::toggleMute,
            )
            IconAction("restart", "Back to the start", Color.White, onClick = state::restart)
            IconAction(
                if (now?.paused == true) "play" else "pause", "Play or pause", Color.White, size = 32.dp,
                onClick = state::togglePause,
            )
            IconAction("skip", "Skip 5 seconds", Color.White) { state.skip(5) }
            Slider(
                state.volume.toFloat(), { state.changeVolume(it.roundToInt()) }, Modifier.width(110.dp),
                enabled = hasSound, valueRange = 0f..100f, colors = colors,
            )
        }
    }
}

private fun clock(seconds: Float): String = seconds.toInt().let { "%02d:%02d".format(it / 60, it % 60) }

/** Wheel to zoom towards the pointer. Dragging moves a zoomed image, and otherwise goes to the next file. */
@OptIn(ExperimentalComposeUiApi::class)
@Composable
private fun ZoomableImage(
    image: ImageBitmap,
    paper: Color?,
    modifier: Modifier,
    onDrag: (Offset) -> Unit,
    onDragEnd: () -> Unit,
) {
    var zoom by remember { mutableStateOf(1f) }
    var offset by remember { mutableStateOf(Offset.Zero) }
    val swipe by rememberUpdatedState(onDrag)
    val swipeEnd by rememberUpdatedState(onDragEnd)

    Canvas(
        modifier.clipToBounds()
            .onPointerEvent(PointerEventType.Scroll) { event ->
                val change = event.changes.first()
                val next = (zoom * if (change.scrollDelta.y < 0) 1.2f else 1 / 1.2f).coerceIn(1f, 20f)
                val fromCentre = change.position - Offset(size.width / 2f, size.height / 2f)
                offset = if (next == 1f) Offset.Zero else fromCentre - (fromCentre - offset) * (next / zoom)
                zoom = next
            }
            .pointerInput(Unit) {
                val end = { if (zoom == 1f) swipeEnd() }
                detectDragGestures(onDragEnd = end, onDragCancel = end) { change, amount ->
                    change.consume()
                    if (zoom > 1f) offset += amount else swipe(amount)
                }
            },
    ) {
        val (corner, fitted) = fit(image.width, image.height)
        val middle = Offset(size.width / 2, size.height / 2)
        val start = middle + (corner - middle) * zoom + offset
        val end = Size(fitted.width * zoom, fitted.height * zoom)
        if (paper != null) drawRect(paper, start, end)
        drawImage(
            image, dstOffset = IntOffset(start.x.roundToInt(), start.y.roundToInt()),
            dstSize = IntSize(end.width.roundToInt(), end.height.roundToInt()), filterQuality = FilterQuality.Medium,
        )
    }
}
