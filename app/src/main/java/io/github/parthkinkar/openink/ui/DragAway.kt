package io.github.parthkinkar.openink.ui

import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionOnScreen
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntRect
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.toSize
import androidx.compose.ui.window.Popup
import androidx.compose.ui.window.PopupPositionProvider
import kotlin.math.abs
import kotlin.math.roundToInt

/** Where something is on the screen: what the bar and the page have in common. */
internal fun LayoutCoordinates.onScreen(): Rect = Rect(positionOnScreen(), size.toSize())

/**
 * Lets something on a bar be dragged away with a pen or a finger: hold it first or, with [pull], just
 * pull it that way (across a bar that scrolls the other way). A tap stays its own. [onMove] gets the
 * place on the screen; [onEnd] is told whether it was dropped somewhere, not just cancelled.
 */
@Composable
internal fun Modifier.dragAway(key: Any?, pull: Orientation? = null, canStart: () -> Boolean = { true }, onMove: (Offset) -> Unit, onEnd: (dropped: Boolean) -> Unit): Modifier {
    val allowed by rememberUpdatedState(canStart)
    val move by rememberUpdatedState(onMove)
    val end by rememberUpdatedState(onEnd)
    val touch = LocalHapticFeedback.current
    var here by remember { mutableStateOf<LayoutCoordinates?>(null) }
    return onGloballyPositioned { here = it }.pointerInput(key, pull) {
        awaitEachGesture {
            val down = awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
            var ignored = !allowed()
            if (ignored) down.consume()
            val slop = viewConfiguration.touchSlop
            var pulled = false
            var at = down.position
            // Null = the finger stayed where it was for long enough.
            val gaveUp = if (ignored) true else withTimeoutOrNull(viewConfiguration.longPressTimeoutMillis) {
                while (true) {
                    val change = awaitPointerEvent(PointerEventPass.Initial).changes.firstOrNull { it.id == down.id } ?: break
                    if (!change.pressed) break
                    at = change.position
                    val way = at - down.position
                    if (way.getDistance() <= slop) continue
                    pulled = when (pull) {
                        null -> false
                        Orientation.Vertical -> abs(way.y) > abs(way.x)
                        Orientation.Horizontal -> abs(way.x) > abs(way.y)
                    }
                    if (pulled) change.consume()
                    break
                }
                true
            }
            if (!ignored) {
                if (gaveUp != null && !pulled) return@awaitEachGesture
                // Another item may have started dragging while this one waited.
                if (!allowed()) ignored = true
            }
            if (ignored) {
                while (true) {
                    val change = awaitPointerEvent(PointerEventPass.Initial).changes.firstOrNull { it.id == down.id } ?: break
                    change.consume()
                    if (!change.pressed) break
                }
                return@awaitEachGesture
            }
            fun place(at: Offset) = here?.takeIf { it.isAttached }?.let { it.positionOnScreen() + at }
            var moved = pulled
            var dropped = false
            touch.performHapticFeedback(HapticFeedbackType.LongPress)
            place(at)?.let(move)
            try {
                // Taken before the button under it sees it: no tap, and nothing scrolls.
                while (true) {
                    val change = awaitPointerEvent(PointerEventPass.Initial).changes.firstOrNull { it.id == down.id } ?: break
                    // Android took the touch away (a palm, another window): it comes as a release that's used up already.
                    val cancelled = change.isConsumed
                    change.consume()
                    if (!change.pressed) { dropped = moved && !cancelled; break }
                    // A finger that holds still trembles a little: that's no drag yet.
                    if ((change.position - down.position).getDistance() > slop * 1.5f) moved = true
                    if (moved) place(change.position)?.let(move)
                }
            } finally { end(dropped) }
        }
    }
}

/** [content] in the middle of [at], a place on the screen, over everything else. Belongs in a box that's at [origin] on the screen. */
@Composable
internal fun Dragged(at: Offset, origin: Offset, content: @Composable () -> Unit) {
    Popup(popupPositionProvider = remember(at, origin) { AtPlace(at - origin) }, content = content)
}

private class AtPlace(private val way: Offset) : PopupPositionProvider {
    override fun calculatePosition(anchorBounds: IntRect, windowSize: IntSize, layoutDirection: LayoutDirection, popupContentSize: IntSize) =
        anchorBounds.topLeft + IntOffset(way.x.roundToInt() - popupContentSize.width / 2, way.y.roundToInt() - popupContentSize.height / 2)
}
