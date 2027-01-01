package io.github.parthkinkar.openink.ui

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInParent
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Popup
import androidx.compose.ui.zIndex
import kotlin.math.abs
import kotlin.math.roundToInt

/** [list] with the item at [from] moved to [to]. */
internal fun <T> moved(list: List<T>, from: Int, to: Int): List<T> =
    if (from == to || from !in list.indices || to !in list.indices) list else list.toMutableList().apply { add(to, removeAt(from)) }

/** Where an item dragged [way] pixels from place [from] belongs among [count] places, [step] pixels apart. */
internal fun placeAfter(from: Int, way: Float, step: Float, count: Int): Int =
    if (step <= 0f) from else (from + (way / step).roundToInt()).coerceIn(0, (count - 1).coerceAtLeast(0))

/**
 * Equally big items of a bar, one after the other in the caller's row (or column when [vertical]).
 * Held, an item comes loose and can be dragged to another place; the others make room. A tap is the
 * item's own, but lifting the finger after holding isn't a tap. A cancelled touch changes nothing.
 */
@Composable
internal fun <T> ReorderItems(items: List<T>, vertical: Boolean, onMove: (List<T>) -> Unit, item: @Composable (Int, T) -> Unit) {
    var held by remember { mutableIntStateOf(-1) }
    var way by remember { mutableFloatStateOf(0f) }
    var hint by remember { mutableStateOf(false) }
    // Where each item is in the bar, to know how far apart they are.
    val spots = remember(vertical) { mutableStateMapOf<Int, Float>() }
    val latest by rememberUpdatedState(items)
    val move by rememberUpdatedState(onMove)
    val touch = LocalHapticFeedback.current
    val slop = with(LocalDensity.current) { 6.dp.toPx() }
    fun step() = abs((spots[1] ?: 0f) - (spots[0] ?: 0f))
    val target = if (held >= 0) placeAfter(held, way, step(), items.size) else -1
    items.forEachIndexed { i, value ->
        val aside = when {
            held < 0 || i == held -> 0f
            i in (held + 1)..target -> -step()
            i in target until held -> step()
            else -> 0f
        }
        // They slide aside while something is dragged; once it's dropped everything is in place already.
        val shift by animateFloatAsState(aside, if (held < 0) snap() else tween(140), label = "aside")
        Box(
            Modifier
                .zIndex(if (i == held) 1f else 0f)
                .onGloballyPositioned { spots[i] = it.positionInParent().let { p -> if (vertical) p.y else p.x } }
                .pointerInput(i, items.size, vertical) {
                    fun along(o: Offset) = if (vertical) o.y else o.x
                    awaitEachGesture {
                        val down = awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
                        // Null = the finger stayed where it was for long enough.
                        val gaveUp = withTimeoutOrNull(viewConfiguration.longPressTimeoutMillis) {
                            while (true) {
                                val change = awaitPointerEvent(PointerEventPass.Initial).changes.firstOrNull { it.id == down.id } ?: break
                                if (!change.pressed || change.isConsumed || (change.position - down.position).getDistance() > viewConfiguration.touchSlop) break
                            }
                            true
                        }
                        if (gaveUp != null) return@awaitEachGesture
                        held = i; way = 0f; hint = true
                        touch.performHapticFeedback(HapticFeedbackType.LongPress)
                        var dropped = false
                        try {
                            // Taken before the button under it sees it: no tap, and the bar doesn't scroll.
                            while (true) {
                                val change = awaitPointerEvent(PointerEventPass.Initial).changes.firstOrNull { it.id == down.id } ?: break
                                if (!change.pressed) {
                                    // A cancelled touch arrives as a release whose change is already consumed.
                                    dropped = !change.isConsumed
                                    change.consume()
                                    break
                                }
                                if (change.isConsumed) break
                                change.consume()
                                way = along(change.position - down.position)
                                if (abs(way) > slop) hint = false
                            }
                        } finally {
                            val to = placeAfter(i, way, step(), latest.size)
                            held = -1; way = 0f; hint = false
                            if (dropped && to != i && i in latest.indices) move(moved(latest, i, to))
                        }
                    }
                }
                .graphicsLayer {
                    val by = if (held < 0) 0f else if (i == held) way else shift
                    if (vertical) translationY = by else translationX = by
                    if (i == held) { scaleX = 1.18f; scaleY = 1.18f }
                },
            contentAlignment = Alignment.Center,
        ) {
            item(i, value)
            if (hint && i == held) ReorderHint(vertical)
        }
    }
}

@Composable
private fun ReorderHint(vertical: Boolean) {
    val c = Oi.colors
    val gap = with(LocalDensity.current) { 14.dp.roundToPx() }
    val shape = RoundedCornerShape(14.dp)
    Popup(popupPositionProvider = remember(vertical, gap) { BesideBar(vertical, gap) }) {
        Box(Modifier.clip(shape).background(c.card).border(1.dp, c.outline, shape).padding(horizontal = 12.dp, vertical = 7.dp)) {
            Text("Hold & drag to reorder", style = SmallStrong, color = c.text)
        }
    }
}
