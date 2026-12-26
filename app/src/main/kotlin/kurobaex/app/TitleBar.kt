package kurobaex.app

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.hoverable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material.Icon
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.unit.dp
import com.sun.jna.Memory
import com.sun.jna.Native
import com.sun.jna.Pointer
import com.sun.jna.win32.StdCallLibrary
import java.awt.Window

/** What the app's own title bar can do with the window. */
class WindowActions(
    val maximized: Boolean,
    val onDrag: () -> Unit,
    val onMinimize: () -> Unit,
    val onMaximize: () -> Unit,
    val onClose: () -> Unit,
)

/** Drag to move the window. A double-click on an empty place makes it large or normal. */
fun Modifier.windowHandle(actions: WindowActions): Modifier = this
    .pointerInput(actions) { detectDragGestures(onDragStart = { actions.onDrag() }) { change, _ -> change.consume() } }
    .pointerInput(actions) { detectTapGestures(onDoubleTap = { actions.onMaximize() }) }

@Composable
fun WindowButtons(actions: WindowActions, tint: Color) {
    WindowButton("minimize", "Minimize", tint, Color(0x33808080), actions.onMinimize)
    WindowButton(
        if (actions.maximized) "restore" else "maximize", "Maximize or restore", tint, Color(0x33808080), actions.onMaximize,
    )
    WindowButton("clear", "Close", tint, Color(0xFFC42B1C), actions.onClose)
}

@Composable
private fun WindowButton(name: String, description: String, tint: Color, hoverColor: Color, onClick: () -> Unit) {
    val source = remember { MutableInteractionSource() }
    val hovered by source.collectIsHoveredAsState()
    Box(
        Modifier.width(46.dp).fillMaxHeight().hoverable(source)
            .background(if (hovered) hoverColor else Color.Transparent)
            .clickable(source, indication = null, onClickLabel = description, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Icon(icon(name), description, Modifier.size(18.dp), tint = if (hovered && name == "clear") Color.White else tint)
    }
}

private fun interface WindowProcedure : StdCallLibrary.StdCallCallback {
    fun invoke(window: Pointer?, message: Int, first: Long, second: Long): Long
}

private interface User32 : StdCallLibrary {
    fun SetWindowLongPtrW(window: Pointer, index: Int, procedure: WindowProcedure): Pointer?
    fun CallWindowProcW(previous: Pointer, window: Pointer?, message: Int, first: Long, second: Long): Long
    fun SetWindowPos(window: Pointer, after: Pointer?, x: Int, y: Int, width: Int, height: Int, flags: Int): Boolean
    fun PostMessageW(window: Pointer, message: Int, first: Long, second: Long): Boolean
    fun SendMessageW(window: Pointer, message: Int, first: Long, second: Long): Long
    fun IsZoomed(window: Pointer): Boolean
    fun GetSystemMetricsForDpi(index: Int, dpi: Int): Int
    fun GetDpiForWindow(window: Pointer): Int
    fun GetCapture(): Pointer?
    fun ReleaseCapture(): Boolean
    fun GetCursorPos(point: Pointer): Boolean
}

private const val WM_NCCALCSIZE = 0x0083
private const val WM_NCLBUTTONDOWN = 0x00A1
private const val WM_LBUTTONUP = 0x0202
private const val WM_START_DRAG = 0x8000 + 77
private const val HTCAPTION = 2L

/**
 * Removes the title bar Windows draws, but leaves the window a normal one. So its edges can still be
 * dragged, and snapping to a side, Win+arrow keys, the shadow and the animations keep working.
 */
class FramelessWindow private constructor(window: Window) {
    private val user32 = Native.load("user32", User32::class.java)
    private val handle = Native.getWindowPointer(window)

    // Kept in a field, because Windows calls it for as long as the window exists.
    private val procedure = WindowProcedure { target, message, first, second -> answer(target, message, first, second) }
    private val previous: Pointer

    init {
        previous = checkNotNull(user32.SetWindowLongPtrW(handle, -4, procedure)) { "Could not change the window" }
        // No move, size or order change; only "the frame changed".
        user32.SetWindowPos(handle, null, 0, 0, 0, 0, 0x0001 or 0x0002 or 0x0004 or 0x0010 or 0x0020)
    }

    private fun answer(target: Pointer?, message: Int, first: Long, second: Long): Long = when {
        message == WM_NCCALCSIZE && first != 0L -> {
            // The first rectangle's second number is the top. Putting it back removes only the title bar.
            val area = Pointer(second)
            val top = area.getInt(4)
            val result = user32.CallWindowProcW(previous, target, message, first, second)
            area.setInt(4, top + if (user32.IsZoomed(handle)) frameThickness() else 0)
            result
        }
        message == WM_START_DRAG -> {
            // From here Windows moves the window itself, until the button is released.
            val pressed = user32.GetCapture()
            user32.ReleaseCapture()
            val point = Memory(8)
            user32.GetCursorPos(point)
            val place = (point.getInt(4).toLong() and 0xFFFF shl 16) or (point.getInt(0).toLong() and 0xFFFF)
            user32.SendMessageW(handle, WM_NCLBUTTONDOWN, HTCAPTION, place)
            // The app never saw that release, so it is told now.
            user32.PostMessageW(pressed ?: handle, WM_LBUTTONUP, 0, 0)
            0
        }
        else -> user32.CallWindowProcW(previous, target, message, first, second)
    }

    /** A maximized window reaches this far past the edge of the screen. */
    private fun frameThickness(): Int {
        val dpi = user32.GetDpiForWindow(handle)
        return user32.GetSystemMetricsForDpi(33, dpi) + user32.GetSystemMetricsForDpi(92, dpi)
    }

    fun startDrag() {
        user32.PostMessageW(handle, WM_START_DRAG, 0, 0)
    }

    companion object {
        /** Null when it does not work; the normal title bar then stays. */
        fun of(window: Window): FramelessWindow? =
            if (System.getProperty("os.name").startsWith("Windows")) runCatching { FramelessWindow(window) }.getOrNull() else null
    }
}
