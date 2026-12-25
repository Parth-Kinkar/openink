package io.github.parthkinkar.openink.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.pointer.PointerEvent
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.PointerType
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionOnScreen
import androidx.compose.ui.node.LayoutAwareModifierNode
import androidx.compose.ui.node.ModifierNodeElement
import androidx.compose.ui.node.PointerInputModifierNode
import androidx.compose.ui.platform.InspectorInfo
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntRect
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Popup
import androidx.compose.ui.window.PopupPositionProvider
import androidx.compose.ui.window.PopupProperties
import kotlin.math.min
import kotlin.math.roundToInt
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * The name of the button under a hovering pen. Buttons report themselves with [hoverName]; the one
 * [HoverNameHost] at the top of the app shows the label, so it's never cut off by a bar.
 */
internal object HoverNames {
    /** [bounds]: the button on the screen, in pixels. */
    data class Shown(val owner: Any, val name: String, val bounds: IntRect)

    var shown by mutableStateOf<Shown?>(null)
        private set
    private var hiddenAt = 0L

    /** Moving on to the next button shows its name sooner than the first one. */
    fun delayMs(): Long = if (shown != null || System.currentTimeMillis() - hiddenAt < 400) 120 else 500

    fun show(s: Shown) { shown = s }

    fun hide(owner: Any) {
        if (shown?.owner !== owner) return
        shown = null
        hiddenAt = System.currentTimeMillis()
    }
}

/** Holding the pen (or a mouse) over this button shows [name] next to it. Touching it hides the name. */
internal fun Modifier.hoverName(name: String?): Modifier =
    if (name.isNullOrEmpty()) this else this then HoverNameElement(name)

private data class HoverNameElement(val name: String) : ModifierNodeElement<HoverNameNode>() {
    override fun create() = HoverNameNode(name)
    override fun update(node: HoverNameNode) { node.rename(name) }
    override fun InspectorInfo.inspectableProperties() { this.name = "hoverName" }
}

private class HoverNameNode(private var name: String) : Modifier.Node(), PointerInputModifierNode, LayoutAwareModifierNode {
    private var coordinates: LayoutCoordinates? = null
    private var waiting: Job? = null

    fun rename(new: String) {
        if (new == name) return
        name = new
        HoverNames.shown?.takeIf { it.owner === this }?.let { HoverNames.show(it.copy(name = new)) }
    }

    override fun onPlaced(coordinates: LayoutCoordinates) { this.coordinates = coordinates }

    override fun onPointerEvent(pointerEvent: PointerEvent, pass: PointerEventPass, bounds: IntSize) {
        if (pass != PointerEventPass.Initial) return
        when (pointerEvent.type) {
            PointerEventType.Enter -> {
                val type = pointerEvent.changes.firstOrNull()?.type
                if (type == PointerType.Touch || pointerEvent.changes.any { it.pressed }) return
                waiting?.cancel()
                waiting = coroutineScope.launch {
                    delay(HoverNames.delayMs())
                    val at = coordinates?.takeIf { it.isAttached } ?: return@launch
                    val p = at.positionOnScreen()
                    HoverNames.show(
                        HoverNames.Shown(
                            this@HoverNameNode, name,
                            IntRect(IntOffset(p.x.roundToInt(), p.y.roundToInt()), at.size),
                        ),
                    )
                }
            }
            PointerEventType.Exit, PointerEventType.Press -> stop()
        }
    }

    override fun onCancelPointerInput() = stop()
    override fun onDetach() { stop(); coordinates = null }

    private fun stop() {
        waiting?.cancel()
        waiting = null
        HoverNames.hide(this)
    }
}

/** Shows the hovered button's name. Placed once, over the whole app. */
@Composable
internal fun HoverNameHost() {
    var origin by remember { mutableStateOf(Offset.Zero) }
    Box(Modifier.onGloballyPositioned { origin = it.positionOnScreen() })
    val shown = HoverNames.shown ?: return
    val density = LocalDensity.current
    val place = remember(shown.bounds, origin, density) {
        val o = IntOffset(origin.x.roundToInt(), origin.y.roundToInt())
        HoverNamePlacement(shown.bounds.translate(-o), density)
    }
    Popup(place, properties = PopupProperties(focusable = false, dismissOnBackPress = false, dismissOnClickOutside = false)) {
        val c = Oi.colors
        val shape = RoundedCornerShape(10.dp)
        Box(
            // The button already has this name for screen readers.
            Modifier.clearAndSetSemantics { }.background(c.card, shape).border(1.dp, c.outline, shape)
                .padding(horizontal = 10.dp, vertical = 6.dp),
        ) {
            Text(shown.name, style = aiText(12.5f, FontWeight.Medium), color = c.text, maxLines = 1)
        }
    }
}

/**
 * Beside the button, on the side facing the middle of the screen: below it, above it in the lower
 * half, or to the side for bars along the left and right edges (so the bar's next button isn't covered).
 */
internal class HoverNamePlacement(private val button: IntRect, private val density: Density) : PopupPositionProvider {
    override fun calculatePosition(anchorBounds: IntRect, windowSize: IntSize, layoutDirection: LayoutDirection, popupContentSize: IntSize): IntOffset =
        with(density) { position(button, windowSize, popupContentSize, 8.dp.roundToPx(), 110.dp.roundToPx()) }

    companion object {
        fun position(button: IntRect, window: IntSize, label: IntSize, gap: Int, edge: Int): IntOffset {
            val c = button.center
            val left = c.x
            val right = window.width - c.x
            // In a corner the bars run sideways, so the name goes above or below there.
            val nearestY = min(c.y, window.height - c.y) * 2 / 3
            val (x, y) = when {
                left < edge && left < nearestY -> button.right + gap to c.y - label.height / 2
                right < edge && right < nearestY -> button.left - gap - label.width to c.y - label.height / 2
                c.y > window.height / 2 -> c.x - label.width / 2 to button.top - gap - label.height
                else -> c.x - label.width / 2 to button.bottom + gap
            }
            return IntOffset(
                x.coerceIn(gap, (window.width - label.width - gap).coerceAtLeast(gap)),
                y.coerceIn(gap, (window.height - label.height - gap).coerceAtLeast(gap)),
            )
        }
    }
}
