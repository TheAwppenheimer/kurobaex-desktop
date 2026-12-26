package kurobaex.app

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material.CircularProgressIndicator
import androidx.compose.material.Text
import androidx.compose.material.TextButton
import androidx.compose.runtime.Composable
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
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.onPointerEvent
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Window
import androidx.compose.ui.window.rememberWindowState
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import kurobaex.core.KurobaTheme
import kurobaex.sites.PostImage
import java.io.File

/** What the viewer window is showing: a list of files and a place in it. */
class ViewerState(val items: List<PostImage>, start: Int) {
    var index by mutableStateOf(start)

    /** The running video, so the build check can ask whether it really plays. */
    var video: MpvCanvas? = null

    /** The size of the image on screen, for the same reason. */
    var shownImage: ImageBitmap? = null

    fun move(step: Int) {
        index = (index + step).coerceIn(items.indices)
    }
}

private val videoTypes = setOf("webm", "mp4", "gif")
private val imageTypes = setOf("jpg", "jpeg", "png", "webp")

@Composable
fun MediaViewerWindow(theme: KurobaTheme, browser: Browser, state: ViewerState, onClose: () -> Unit) {
    val item = state.items[state.index]
    Window(
        onCloseRequest = onClose,
        title = "${item.fileName}.${item.extension}",
        state = rememberWindowState(size = DpSize(1000.dp, 760.dp)),
        onPreviewKeyEvent = { event ->
            if (event.type != KeyEventType.KeyDown) return@Window false
            when (event.key) {
                Key.DirectionLeft -> state.move(-1)
                Key.DirectionRight -> state.move(1)
                Key.Escape -> onClose()
                else -> return@Window false
            }
            true
        },
    ) {
        KurobaMaterial(theme) {
            Column(Modifier.fillMaxSize().background(Color.Black)) {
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
                }
                // The position is part of the key: two posts can hold the same file.
                key(state.index) { MediaContent(theme, browser, state, item) }
            }
        }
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

    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        val image = bitmap
        val video = file
        when {
            error != null -> Text(error!!, color = Color(theme.error))
            image != null -> ZoomableImage(image)
            video != null -> {
                val canvas = remember(video) {
                    MpvCanvas(video) { error = it }.also { state.video = it }
                }
                SwingPanel(background = Color.Black, modifier = Modifier.fillMaxSize(), factory = { canvas })
                LaunchedEffect(canvas) {
                    delay(3_000)
                    if (canvas.property("idle-active") == "yes") error = "This video could not be played."
                }
            }
            else -> CircularProgressIndicator()
        }
    }
}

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
