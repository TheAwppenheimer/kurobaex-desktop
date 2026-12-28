package kurobaex.app

import androidx.compose.foundation.gestures.ScrollableDefaults
import androidx.compose.foundation.gestures.ScrollableState
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.runtime.Composable
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerType
import androidx.compose.ui.input.pointer.isPrimaryPressed
import androidx.compose.ui.input.pointer.isShiftPressed
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.util.VelocityTracker
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlin.math.abs

val LocalDragToScroll = compositionLocalOf { true }

/** Moves shorter than this are a click. */
private val START_DISTANCE = 6.dp

/** Over text a drag is recognised sooner, before the text starts being selected. */
private val START_DISTANCE_TEXT = 4.dp
private const val HOLD_MS = 350L

/** Held still for longer than this before the release: the list stays where it is. */
private const val STILL_MS = 80L
private val LEAST_SPEED = 60.dp

private class Fling(var job: Job? = null)

/**
 * Lets the mouse pull a list along, as a finger does on Android: it keeps gliding after a quick release, and
 * a press stops it. Compose itself does this only for touch screens.
 *
 * With [overText], a sideways drag, or one that starts after holding still for a moment, selects text instead.
 */
@Composable
fun Modifier.dragToScroll(state: ScrollableState, horizontal: Boolean = false, overText: Boolean = false): Modifier {
    if (!LocalDragToScroll.current) return this
    val scope = rememberCoroutineScope()
    val behavior = ScrollableDefaults.flingBehavior()
    val fling = remember(state) { Fling() }
    return pointerInput(state, horizontal, overText) {
        awaitEachGesture {
            // The first pass comes before the rows see the event, so a drag never ends as a click on one.
            val down = awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
            val first = currentEvent
            if (down.type != PointerType.Mouse || !first.buttons.isPrimaryPressed || first.keyboardModifiers.isShiftPressed) {
                return@awaitEachGesture
            }
            if (fling.job?.isActive == true) {
                fling.job?.cancel()
                down.consume()
            }
            if (!state.canScrollForward && !state.canScrollBackward) return@awaitEachGesture

            val speed = VelocityTracker().apply { addPosition(down.uptimeMillis, down.position) }
            val distance = (if (overText) START_DISTANCE_TEXT else START_DISTANCE).toPx()
            var last = down.position
            var lastMove = down.uptimeMillis
            var startedAt: Long? = null
            var dragging = false
            while (true) {
                val event = awaitPointerEvent(PointerEventPass.Initial)
                val change = event.changes.firstOrNull { it.id == down.id } ?: break
                if (!change.pressed || !event.buttons.isPrimaryPressed) {
                    if (dragging) {
                        change.consume()
                        val velocity = speed.calculateVelocity().let { if (horizontal) it.x else it.y }
                        // The release itself has no speed, so it is not counted, only how long ago the last move was.
                        if (change.uptimeMillis - lastMove < STILL_MS && abs(velocity) > LEAST_SPEED.toPx()) {
                            fling.job = scope.launch { state.scroll { with(behavior) { performFling(-velocity) } } }
                        }
                    }
                    break
                }
                speed.addPosition(change.uptimeMillis, change.position)
                if (change.position != change.previousPosition) lastMove = change.uptimeMillis
                if (!dragging) {
                    val moved = change.position - down.position
                    if (startedAt == null && moved.getDistance() > 1f) startedAt = change.uptimeMillis
                    if (overText && startedAt != null && startedAt - down.uptimeMillis > HOLD_MS) break
                    if (moved.getDistance() < distance) continue
                    val along = if (horizontal) abs(moved.x) > abs(moved.y) else abs(moved.y) >= abs(moved.x)
                    if (!along) break
                    dragging = true
                }
                val step = change.position - last
                last = change.position
                change.consume()
                state.dispatchRawDelta(-(if (horizontal) step.x else step.y))
            }
        }
    }
}
