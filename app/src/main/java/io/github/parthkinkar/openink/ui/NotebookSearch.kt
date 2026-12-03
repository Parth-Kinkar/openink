package io.github.parthkinkar.openink.ui

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.KeyboardArrowDown
import androidx.compose.material.icons.outlined.KeyboardArrowUp
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import androidx.compose.runtime.collectAsState
import io.github.parthkinkar.openink.OpeninkApp
import io.github.parthkinkar.openink.ai.SearchHit
import io.github.parthkinkar.openink.canvas.InkSurfaceView
import io.github.parthkinkar.openink.storage.DiskDispatcher
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext

/** A search to carry from the library into the notebook it opens. */
object SearchJump {
    class Target(val query: String, val hit: SearchHit)
    var pending: Target? = null
    /** Takes the pending search if it's for this notebook. */
    fun take(notebookId: String): Target? = pending?.takeIf { it.hit.notebookId == notebookId }?.also { pending = null }
}

/**
 * Search inside the open notebook: a small floating bar with the matches highlighted on the page and
 * arrows to step through them. [save] writes unsaved changes, so they are searched too.
 */
@Composable
fun NotebookSearchBar(
    surface: InkSurfaceView,
    notebookId: String,
    /** The words to start with (empty = type them). */
    initialQuery: String,
    /** The match to start on (from the library's results). */
    initialHit: SearchHit?,
    save: () -> Unit,
    onClose: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val app = LocalContext.current.applicationContext as OpeninkApp
    val settings by app.settings.state.collectAsState()
    val ai by app.ai.state.collectAsState()
    var query by remember { mutableStateOf(initialQuery) }
    var reading by remember { mutableStateOf(true) }
    var hits by remember { mutableStateOf(emptyList<SearchHit>()) }
    var current by remember { mutableIntStateOf(0) }
    /** The match the library pointed at, until it has been shown. */
    var target by remember { mutableStateOf(initialHit) }
    val focus = remember { FocusRequester() }
    val keyboard = LocalSoftwareKeyboardController.current

    // Read the notebook as it is now (again if recognition becomes ready while the bar is open).
    LaunchedEffect(notebookId, ai.handwriting, ai.pdfText) {
        reading = true
        save()
        withContext(DiskDispatcher) {} // after the save, which runs on this thread
        runCatching { app.ai.indexNow(notebookId) }
        reading = false
    }
    LaunchedEffect(Unit) { if (initialQuery.isEmpty()) focus.requestFocus() }
    LaunchedEffect(query, ai.indexVersion, reading) {
        delay(150)
        val found = app.ai.search(query, listOf(notebookId))[notebookId].orEmpty()
        val wanted = target
        val keep = hits.getOrNull(current)
        fun same(a: SearchHit, b: SearchHit) = a.regionKey == b.regionKey && a.box == b.box
        val at = found.indexOfFirst { h -> (wanted ?: keep)?.let { same(h, it) } == true }.coerceAtLeast(0)
        val moved = found.getOrNull(at)?.let { n -> keep == null || !same(n, keep) } == true
        hits = found
        current = at
        if (found.isNotEmpty()) target = null
        surface.setSearchHighlights(found.map { it.regionKey to it.box }, at, scroll = moved)
    }

    fun step(by: Int) {
        if (hits.isEmpty()) return
        current = (current + by + hits.size) % hits.size
        keyboard?.hide()
        surface.setSearchHighlights(hits.map { it.regionKey to it.box }, current, scroll = true)
    }

    Surface(modifier, shape = RoundedCornerShape(22.dp), tonalElevation = 3.dp, shadowElevation = 8.dp) {
        Column(Modifier.width(380.dp)) {
            Row(Modifier.padding(start = 16.dp, end = 4.dp, top = 2.dp, bottom = 2.dp), verticalAlignment = Alignment.CenterVertically) {
                BasicTextField(
                    query, { query = it },
                    singleLine = true,
                    textStyle = MaterialTheme.typography.bodyLarge.copy(color = MaterialTheme.colorScheme.onSurface),
                    cursorBrush = SolidColor(MaterialTheme.colorScheme.primary),
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                    keyboardActions = KeyboardActions(onSearch = { step(if (hits.size > 1) 1 else 0) }),
                    decorationBox = { field ->
                        if (query.isEmpty()) Text("Search this notebook", color = MaterialTheme.colorScheme.onSurfaceVariant)
                        field()
                    },
                    modifier = Modifier.weight(1f).focusRequester(focus),
                )
                Text(
                    if (hits.isEmpty()) "" else "${current + 1}/${hits.size}",
                    style = MaterialTheme.typography.labelLarge,
                    modifier = Modifier.padding(horizontal = 6.dp),
                )
                BarButton(onClick = { step(-1) }, enabled = hits.size > 1) { Icon(Icons.Outlined.KeyboardArrowUp, contentDescription = "Previous match") }
                BarButton(onClick = { step(1) }, enabled = hits.size > 1) { Icon(Icons.Outlined.KeyboardArrowDown, contentDescription = "Next match") }
                BarButton(onClick = onClose) { Icon(Icons.Outlined.Close, contentDescription = "Close search") }
            }
            val note = when {
                reading -> "Reading this notebook…"
                query.trim().length >= 2 && hits.isEmpty() -> "No matches"
                !settings.handwritingOn -> "Typed text only. Switch on handwriting recognition in Settings to find writing."
                else -> null
            }
            note?.let {
                Text(
                    it,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, bottom = 8.dp),
                )
            }
        }
    }
}
