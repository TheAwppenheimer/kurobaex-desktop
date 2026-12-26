package kurobaex.app

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material.CircularProgressIndicator
import androidx.compose.material.Slider
import androidx.compose.material.SliderDefaults
import androidx.compose.material.Text
import androidx.compose.material.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.awt.SwingPanel
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.toComposeImageBitmap
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEvent
import androidx.compose.ui.input.key.isShiftPressed
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.onPointerEvent
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import kurobaex.core.KurobaTheme
import kurobaex.sites.PostImage
import java.awt.event.MouseAdapter
import java.awt.event.MouseEvent
import java.io.File
import kotlin.math.roundToInt

/** What the viewer is showing: a list of files and a place in it. */
class ViewerState(val items: List<PostImage>, start: Int, private val sound: SoundState) {
    var index by mutableStateOf(start)

    /** The video on screen, if there is one. */
    var video by mutableStateOf<MpvCanvas?>(null)

    /** The image on screen, so the build check can ask for its size. */
    var shownImage: ImageBitmap? = null

    val muted get() = sound.muted
    val volume get() = sound.volume

    fun move(step: Int) {
        index = (index + step).coerceIn(items.indices)
    }

    fun togglePause() {
        video?.command("cycle", "pause")
    }

    fun toggleMute() {
        sound.muted = !sound.muted
        video?.set("mute", if (sound.muted) "yes" else "no")
    }

    fun changeVolume(value: Int) {
        sound.volume = value.coerceIn(0, 100)
        video?.set("volume", sound.volume.toString())
    }

    /** Returns true when the key was used. */
    fun onKey(event: KeyEvent, close: () -> Unit): Boolean {
        val forward = event.key == Key.DirectionRight
        when (event.key) {
            Key.DirectionLeft, Key.DirectionRight -> when {
                event.isShiftPressed -> video?.command("seek", if (forward) "5" else "-5")
                else -> move(if (forward) 1 else -1)
            }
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

/** Kept while the app runs, so sound stays on for the next video. Videos start muted, as in KurobaEx. */
class SoundState {
    var muted by mutableStateOf(true)
    var volume by mutableStateOf(100)
}

private val videoTypes = setOf("webm", "mp4", "gif")
private val imageTypes = setOf("jpg", "jpeg", "png", "webp")

/** Covers the whole app, like KurobaEx's viewer. */
@Composable
fun MediaViewer(theme: KurobaTheme, browser: Browser, state: ViewerState, onClose: () -> Unit) {
    val item = state.items[state.index]
    Column(
        Modifier.fillMaxSize().background(Color.Black)
            // Keeps clicks from reaching the screen underneath.
            .clickable(remember { MutableInteractionSource() }, indication = null) {},
    ) {
        Row(
            Modifier.fillMaxWidth().background(Color(theme.primary)).padding(horizontal = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            TextButton(enabled = state.index > 0, onClick = { state.move(-1) }) { Text("Previous") }
            TextButton(enabled = state.index < state.items.lastIndex, onClick = { state.move(1) }) { Text("Next") }
            Text(
                "${state.index + 1} of ${state.items.size}   ${item.fileName}.${item.extension}   ${item.size / 1024} KB",
                Modifier.weight(1f).padding(horizontal = 8.dp), maxLines = 1, overflow = TextOverflow.Ellipsis,
                color = Color(theme.textPrimary),
            )
            TextButton(onClick = onClose) { Text("Close") }
        }
        // The position is part of the key: two posts can hold the same file.
        key(state.index) { MediaContent(theme, browser, state, item) }
    }
}

@Composable
private fun MediaContent(theme: KurobaTheme, browser: Browser, state: ViewerState, item: PostImage) {
    var file by remember { mutableStateOf<File?>(null) }
    var bitmap by remember { mutableStateOf<ImageBitmap?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    val type = item.extension.lowercase()

    LaunchedEffect(Unit) {
        if (type !in videoTypes && type !in imageTypes) {
            error = ".$type files cannot be shown yet."
            return@LaunchedEffect
        }
        try {
            val loaded = browser.mediaFile(item.imageUrl)
            if (type in imageTypes) {
                bitmap = withContext(Dispatchers.IO) {
                    org.jetbrains.skia.Image.makeFromEncoded(loaded.readBytes()).toComposeImageBitmap()
                }
                state.shownImage = bitmap
            } else {
                file = loaded
            }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (problem: Exception) {
            error = "Could not load: ${problem.message}"
        }
    }

    val image = bitmap
    val video = file
    when {
        error != null -> Centred { Text(error!!, color = Color(theme.error)) }
        image != null -> ZoomableImage(image)
        video != null -> VideoPlayer(theme, state, video) { error = it }
        else -> Centred { CircularProgressIndicator() }
    }
}

@Composable
private fun Centred(content: @Composable () -> Unit) {
    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { content() }
}

private class Playback(val position: Float, val length: Float, val paused: Boolean, val hasSound: Boolean)

@Composable
private fun VideoPlayer(theme: KurobaTheme, state: ViewerState, file: File, onError: (String) -> Unit) {
    val canvas = remember(file) {
        MpvCanvas(file, state.muted, state.volume, onError).apply {
            addMouseListener(object : MouseAdapter() {
                override fun mousePressed(event: MouseEvent) = state.togglePause()
            })
        }
    }
    var playback by remember { mutableStateOf<Playback?>(null) }
    var dragging by remember { mutableStateOf<Float?>(null) }

    DisposableEffect(canvas) {
        state.video = canvas
        onDispose { if (state.video === canvas) state.video = null }
    }
    LaunchedEffect(canvas) {
        var checks = 0
        while (true) {
            playback = withContext(Dispatchers.IO) {
                val length = canvas.property("duration")?.toFloatOrNull() ?: return@withContext null
                Playback(
                    position = canvas.property("time-pos")?.toFloatOrNull() ?: 0f,
                    length = length,
                    paused = canvas.property("pause") == "yes",
                    hasSound = canvas.property("aid").let { it != null && it != "no" },
                )
            }
            if (++checks == 15 && playback == null && canvas.property("idle-active") == "yes") {
                onError("This video could not be played.")
            }
            delay(200)
        }
    }

    Column(Modifier.fillMaxSize()) {
        SwingPanel(background = Color.Black, modifier = Modifier.fillMaxWidth().weight(1f), factory = { canvas })
        // Below the picture, not over it: nothing can be drawn on top of the video surface.
        val now = playback
        val length = (now?.length ?: 0f).coerceAtLeast(0.01f)
        val position = dragging ?: now?.position ?: 0f
        val slider = SliderDefaults.colors(thumbColor = Color(theme.accent), activeTrackColor = Color(theme.accent))
        Row(
            Modifier.fillMaxWidth().background(Color(theme.primary)).padding(horizontal = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            TextButton(onClick = state::togglePause, modifier = Modifier.width(80.dp)) {
                Text(if (now?.paused == true) "Play" else "Pause")
            }
            Text("${clock(position)} / ${clock(now?.length ?: 0f)}", color = Color(theme.textPrimary))
            Slider(
                position.coerceIn(0f, length), { dragging = it }, Modifier.weight(1f).padding(horizontal = 8.dp),
                valueRange = 0f..length, colors = slider,
                onValueChangeFinished = {
                    dragging?.let { canvas.command("seek", it.toString(), "absolute") }
                    dragging = null
                },
            )
            if (now?.hasSound == false) {
                Text("No sound in this file", Modifier.padding(horizontal = 12.dp), color = Color(theme.textHint))
            } else {
                TextButton(onClick = state::toggleMute, modifier = Modifier.width(110.dp)) {
                    Text(if (state.muted) "Sound: off" else "Sound: on")
                }
                Slider(
                    state.volume.toFloat(), { state.changeVolume(it.roundToInt()) }, Modifier.width(120.dp),
                    valueRange = 0f..100f, colors = slider,
                )
            }
        }
    }
}

private fun clock(seconds: Float): String = seconds.toInt().let { "%d:%02d".format(it / 60, it % 60) }

/** Wheel to zoom towards the pointer, drag to move, double-click to reset. */
@OptIn(ExperimentalComposeUiApi::class)
@Composable
private fun ZoomableImage(image: ImageBitmap) {
    var zoom by remember { mutableStateOf(1f) }
    var offset by remember { mutableStateOf(Offset.Zero) }

    Box(
        Modifier.fillMaxSize().clipToBounds()
            .onPointerEvent(PointerEventType.Scroll) { event ->
                val change = event.changes.first()
                val next = (zoom * if (change.scrollDelta.y < 0) 1.2f else 1 / 1.2f).coerceIn(1f, 20f)
                val fromCentre = change.position - Offset(size.width / 2f, size.height / 2f)
                offset = if (next == 1f) Offset.Zero else fromCentre - (fromCentre - offset) * (next / zoom)
                zoom = next
            }
            .pointerInput(Unit) {
                detectDragGestures { change, amount ->
                    change.consume()
                    if (zoom > 1f) offset += amount
                }
            }
            .pointerInput(Unit) {
                detectTapGestures(onDoubleTap = {
                    zoom = 1f
                    offset = Offset.Zero
                })
            },
    ) {
        Image(
            image, contentDescription = "Full image", filterQuality = FilterQuality.Medium,
            modifier = Modifier.fillMaxSize().graphicsLayer {
                scaleX = zoom
                scaleY = zoom
                translationX = offset.x
                translationY = offset.y
            },
        )
    }
}
