package io.github.parthkinkar.openink.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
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
 * Search inside the open notebook: a 380-dp floating bar (2.0 look) with the matches highlighted on the
 * page, arrows to step through them and a status line (reading, no matches, handwriting search off + Turn on). [save] writes unsaved changes, so they are searched too.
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
        surface.setSearchHighlights(found.map { it.regionKey to it.box }, at, scroll = moved, wayBack = wanted == null)
    }

    fun step(by: Int) {
        if (hits.isEmpty()) return
        current = (current + by + hits.size) % hits.size
        keyboard?.hide()
        surface.setSearchHighlights(hits.map { it.regionKey to it.box }, current, scroll = true, wayBack = true)
    }

    val c = Oi.colors
    val note: String? = when {
        reading -> "Reading this notebook…"
        !settings.handwritingOn -> if (query.trim().length >= 2 && hits.isEmpty()) "No matches in typed text. Handwriting search is off."
            else "Typed text only. Handwriting search is off."
        query.trim().length >= 2 && hits.isEmpty() -> "No matches"
        else -> null
    }
    val shape = RoundedCornerShape(if (note == null) 24.dp else 20.dp)
    Column(
        modifier
            .width(380.dp)
            .shadow(10.dp, shape, ambientColor = Color.Black, spotColor = Color.Black)
            .clip(shape)
            .background(c.card)
            .border(1.dp, c.outline, shape),
    ) {
        Row(
            Modifier.fillMaxWidth().height(48.dp).padding(start = 14.dp, end = 7.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            SymIcon(Sym.Search, size = 20.dp, tint = c.primary)
            Row(Modifier.weight(1f), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                BasicTextField(
                    query, { query = it },
                    singleLine = true,
                    textStyle = OiType.Label.copy(fontSize = 14.5.sp, color = c.text),
                    cursorBrush = SolidColor(c.primary),
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                    keyboardActions = KeyboardActions(onSearch = { step(if (hits.size > 1) 1 else 0) }),
                    decorationBox = { field ->
                        Box(contentAlignment = Alignment.CenterStart) {
                            if (query.isEmpty()) Text("Search this notebook", style = OiType.Label.copy(fontSize = 14.5.sp), color = c.textFaint)
                            field()
                        }
                    },
                    modifier = Modifier.weight(1f).focusRequester(focus),
                )
                if (query.isNotEmpty()) {
                    Box(
                        Modifier.size(28.dp).clip(CircleShape).clickable {
                            query = ""
                            focus.requestFocus()
                            keyboard?.show()
                        },
                        contentAlignment = Alignment.Center,
                    ) { SymIcon(Sym.Cancel, size = 18.dp, tint = c.textFaint, filled = true, contentDescription = "Clear") }
                }
            }
            Box(Modifier.width(1.dp).height(20.dp).background(c.outline))
            if (hits.isNotEmpty() && !reading) {
                Text("${current + 1} / ${hits.size}", style = OiType.Count.copy(fontWeight = FontWeight.SemiBold), color = c.textMuted)
            }
            val canStep = hits.size > 1
            SearchRoundButton(Sym.ExpandLess, "Previous match", canStep) { step(-1) }
            SearchRoundButton(Sym.ExpandMore, "Next match", canStep) { step(1) }
            Box(
                Modifier.size(34.dp).clip(CircleShape).background(c.field).clickable(onClick = onClose),
                contentAlignment = Alignment.Center,
            ) { SymIcon(Sym.Close, size = 18.dp, tint = c.textMuted, contentDescription = "Close search") }
        }
        if (note != null) {
            Box(Modifier.fillMaxWidth().height(1.dp).background(c.outline))
            val offer = !reading && !settings.handwritingOn
            Row(
                Modifier.fillMaxWidth().padding(start = 14.dp, end = if (offer) 12.dp else 14.dp, top = 8.dp, bottom = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                if (reading) Box(Modifier.size(8.dp).background(c.primary, CircleShape))
                Text(note, style = OiType.Meta.copy(fontSize = 12.sp), color = c.textMuted, modifier = Modifier.weight(1f))
                if (offer) {
                    Box(
                        Modifier.height(26.dp).clip(RoundedCornerShape(13.dp)).background(c.primarySoft)
                            .clickable { app.ai.setHandwriting(true) }
                            .padding(horizontal = 10.dp),
                        contentAlignment = Alignment.Center,
                    ) { Text("Turn on", style = OiType.Meta.copy(fontSize = 12.sp, fontWeight = FontWeight.SemiBold), color = c.onPrimarySoft) }
                }
            }
        }
    }
}

/** Previous / next match: a 34-dp round button, faint while there's nothing to step to. */
@Composable
private fun SearchRoundButton(sym: String, label: String, enabled: Boolean, onClick: () -> Unit) {
    val c = Oi.colors
    Box(
        Modifier.size(34.dp).clip(CircleShape).clickable(enabled = enabled, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        SymIcon(sym, size = 20.dp, tint = if (enabled) c.text else c.textFaint.copy(alpha = 0.45f), contentDescription = label)
    }
}
