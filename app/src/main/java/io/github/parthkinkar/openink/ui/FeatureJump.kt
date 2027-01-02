package io.github.parthkinkar.openink.ui

import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.border
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.unit.dp
import io.github.parthkinkar.openink.help.Feature
import io.github.parthkinkar.openink.help.Place
import io.github.parthkinkar.openink.help.Spot

/** From a found feature to its place, across screens. `MainActivity` opens the right screen, which then takes the rest. */
internal object FeatureJump {
    /** Settings opens at this row (its id in the settings search). */
    var setting by mutableStateOf<String?>(null)
    /** The library opens at this page (a [LibraryPage] name). */
    var libraryPage by mutableStateOf<String?>(null)
    /** This notebook opens ... */
    var notebook by mutableStateOf<String?>(null)
    /** ... and shows this feature. */
    var inNotebook by mutableStateOf<Feature?>(null)

    fun show(feature: Feature, notebookId: String?) {
        when (val p = feature.place) {
            is Place.InSettings -> setting = p.entry
            is Place.InLibrary -> libraryPage = p.page
            is Place.InToolbar, is Place.InNotebook -> if (notebookId != null) { inNotebook = feature; notebook = notebookId }
            null -> {}
        }
    }

    /** The row Settings should light up, once. */
    fun takeSetting(): String? = setting.also { setting = null }
}

/** Which button is lit up, because someone looked for what it does. Buttons join in with [spotlight]. */
internal object Spotlight {
    enum class Cluster { LEFT, RIGHT, MORE }

    /** What the lit button may be called (its name depends on the layout and on whether it's on). */
    var names by mutableStateOf(emptyList<String>())
        private set
    /** Which cluster it's in: one that is folded into a panel opens it. */
    var cluster by mutableStateOf<Cluster?>(null)
        private set

    fun light(spot: Spot) {
        val (where, called) = when (spot) {
            Spot.STYLUS_ONLY -> Cluster.LEFT to listOf("Stylus only", "Fingers draw")
            Spot.PAGES, Spot.SLIM_PAGES -> Cluster.LEFT to listOf("Pages")
            Spot.SEARCH -> Cluster.LEFT to listOf("Search")
            Spot.SUMMARIZE -> Cluster.LEFT to listOf("Summarize")
            Spot.SWITCH -> Cluster.LEFT to listOf("Switch notebook", "Notes")
            Spot.NIGHT -> Cluster.RIGHT to listOf("Night mode")
            Spot.VIEW_ONLY -> Cluster.RIGHT to listOf("View only")
            Spot.RECORD -> Cluster.RIGHT to listOf("Audio recording")
            Spot.FOCUS -> Cluster.RIGHT to listOf("Focus timer")
            Spot.SIDE_BY_SIDE -> Cluster.MORE to listOf("Side by side")
            Spot.HIDE_NOTES -> Cluster.MORE to listOf("Hide my notes")
            Spot.MARKS -> Cluster.MORE to listOf("Highlights & notes")
            Spot.TASKS -> Cluster.MORE to listOf("Tasks")
            Spot.RELATED -> Cluster.MORE to listOf("Related notes")
            Spot.EXPORT -> Cluster.MORE to listOf("Export")
            Spot.TEMPLATE -> Cluster.MORE to listOf("Page template", "Canvas template")
            Spot.RESIZE_PAGE -> Cluster.MORE to listOf("Resize page")
            Spot.SAVE_TEMPLATE -> Cluster.MORE to listOf("Save page as template")
            Spot.FOLD -> Cluster.MORE to listOf("Fold all sticky notes", "Open all sticky notes")
            Spot.CLEAR -> Cluster.MORE to listOf("Clear page", "Clear canvas")
        }
        cluster = where
        names = called
    }

    fun light(tool: io.github.parthkinkar.openink.settings.ToolId) { cluster = null; names = listOf(tool.label) }

    fun off() { cluster = null; names = emptyList() }

    /** Whether [name] is lit. "Night mode is on" is the button "Night mode" too. */
    fun lights(name: String) = names.any { name == it || name.startsWith("$it ") || name.startsWith("$it:") }
}

/** A pulsing ring around the button called [name] while it's lit up; in a scrolling panel it also scrolls into view. */
@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun Modifier.spotlight(name: String, shape: Shape): Modifier {
    if (!Spotlight.lights(name)) return this
    val requester = remember { BringIntoViewRequester() }
    LaunchedEffect(requester) { requester.bringIntoView() }
    val pulse by rememberInfiniteTransition(label = "spotlight").animateFloat(1f, 0.25f, infiniteRepeatable(tween(520), RepeatMode.Reverse), label = "pulse")
    return this.bringIntoViewRequester(requester).border(3.dp, Oi.colors.primary.copy(alpha = pulse), shape)
}
