package io.github.parthkinkar.openink.ui

import android.os.SystemClock
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.delay

/**
 * The editor's Related notes panel (same 400-dp frame as Tasks and AI summary): Links from here,
 * Linked from, Related (shared key terms / tags with "Link to this"), optional AI suggested
 * topics, empty and recognition-off states, and "Show in graph".
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun RelatedNotesPanel(
    notebookTitle: String,
    state: RelatedNotesUiState,
    actions: RelatedNotesActions,
    onOpenSettingsHandwriting: () -> Unit,
    onClose: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val c = Oi.colors
    BackHandler(onBack = onClose)

    Box(modifier) {
        Column(
            Modifier
                .width(400.dp)
                .fillMaxHeight()
                .shadow(20.dp, RoundedCornerShape(26.dp))
                .blockTouches()
                .clip(RoundedCornerShape(26.dp))
                .background(c.card)
                .border(1.dp, c.outline, RoundedCornerShape(26.dp)),
        ) {
            // Header
            Row(
                Modifier.fillMaxWidth().padding(start = 18.dp, end = 12.dp, top = 14.dp, bottom = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Box(
                    Modifier.size(38.dp).clip(RoundedCornerShape(11.dp)).background(c.primarySoft),
                    contentAlignment = Alignment.Center,
                ) {
                    SymIcon(Sym.Hub, size = 20.dp, tint = c.onPrimarySoft, filled = true)
                }
                Column(Modifier.weight(1f)) {
                    Text("Related notes", style = OiType.Section.copy(fontSize = 18.sp), color = c.text, maxLines = 1)
                    if (notebookTitle.isNotEmpty()) {
                        Text(notebookTitle, style = OiType.Meta, color = c.textMuted, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                }
                Row(
                    Modifier
                        .height(32.dp)
                        .clip(RoundedCornerShape(16.dp))
                        .background(c.primarySoft)
                        .clickable(onClick = actions.onShowInGraph)
                        .padding(horizontal = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(5.dp),
                ) {
                    SymIcon(Sym.Hub, size = 15.dp, tint = c.onPrimarySoft)
                    Text("Show in graph", style = OiType.Button.copy(fontSize = 12.sp), color = c.onPrimarySoft)
                }
                OiIconButton(Sym.Close, "Close", onClose, size = 36.dp, iconSize = 18.dp)
            }
            Box(Modifier.fillMaxWidth().height(1.dp).background(c.outline))

            Column(
                Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                if (state.recognitionOff) {
                    RecognitionOffInlineBanner(onOpenSettingsHandwriting)
                }

                val hasAny = state.linksFromHere.isNotEmpty() ||
                    state.linkedFrom.isNotEmpty() ||
                    state.related.isNotEmpty() ||
                    state.suggestedTopics.isNotEmpty()

                if (!hasAny) {
                    Column(
                        Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(16.dp))
                            .background(c.field)
                            .border(1.dp, c.outline, RoundedCornerShape(16.dp))
                            .padding(20.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        SymIcon(Sym.Hub, size = 28.dp, tint = c.textMuted)
                        Text("No related notes yet", style = OiType.CardTitle, color = c.text)
                        Text(
                            "Select writing with the lasso or open a text box to link notes, add tags, or share key terms.",
                            style = OiType.Meta.copy(fontSize = 12.5.sp),
                            color = c.textMuted,
                            textAlign = androidx.compose.ui.text.style.TextAlign.Center,
                        )
                    }
                } else {
                    if (state.linksFromHere.isNotEmpty()) {
                        PanelSectionTitle("LINKS FROM HERE (${state.linksFromHere.size})")
                        state.linksFromHere.forEach { item ->
                            RelatedLinkRow(item, Sym.ArrowForward) { actions.onOpenNote(item.notebookId, item.pageNumber) }
                        }
                    }

                    if (state.linkedFrom.isNotEmpty()) {
                        PanelSectionTitle("LINKED FROM (${state.linkedFrom.size})")
                        state.linkedFrom.forEach { item ->
                            RelatedLinkRow(item, Sym.ArrowBack) { actions.onOpenNote(item.notebookId, item.pageNumber) }
                        }
                    }

                    if (state.related.isNotEmpty()) {
                        PanelSectionTitle("RELATED (${state.related.size})")
                        state.related.forEach { item ->
                            RelatedSuggestionRow(
                                item = item,
                                canLink = state.canLinkCurrentPage,
                                onOpen = { actions.onOpenNote(item.notebookId, item.pageNumber) },
                                onLink = { actions.onLinkToNote(item) },
                            )
                        }
                    }

                    if (state.suggestedTopics.isNotEmpty()) {
                        SuggestedTopicsDashedCard(
                            topics = state.suggestedTopics,
                            onAccept = actions.onAcceptTopic,
                            onReject = actions.onRejectTopic,
                            onAcceptAll = actions.onAcceptAllTopics,
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun PanelSectionTitle(text: String) {
    Text(text, style = OiType.Caps.copy(fontSize = 11.sp), color = Oi.colors.textMuted)
}

@Composable
private fun RelatedLinkRow(item: RelatedNoteItemUi, sym: String, onClick: () -> Unit) {
    val c = Oi.colors
    val pageLabel = item.pageNumber?.let { "${item.title} · p. ${it + 1}" } ?: item.title
    Row(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .background(c.field)
            .border(1.dp, c.outline, RoundedCornerShape(12.dp))
            .clickable(onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        SymIcon(sym, size = 18.dp, tint = c.primary)
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(pageLabel, style = OiType.LabelStrong.copy(fontSize = 13.5.sp), color = c.text, maxLines = 1, overflow = TextOverflow.Ellipsis)
            if (item.reason.isNotEmpty() || item.folderName.isNotEmpty()) {
                val sub = listOfNotNull(item.reason.takeIf { it.isNotEmpty() }, item.folderName.takeIf { it.isNotEmpty() }).joinToString(" · ")
                Text(sub, style = OiType.Meta, color = c.textMuted, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
        SymIcon(Sym.OpenInNew, size = 17.dp, tint = c.primary)
    }
}

@Composable
private fun RelatedSuggestionRow(item: RelatedNoteItemUi, canLink: Boolean, onOpen: () -> Unit, onLink: () -> Unit) {
    val c = Oi.colors
    val pageLabel = item.pageNumber?.let { "${item.title} · p. ${it + 1}" } ?: item.title
    Row(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .background(c.field)
            .border(1.dp, c.outline, RoundedCornerShape(12.dp))
            .clickable(onClick = onOpen)
            .padding(horizontal = 12.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(pageLabel, style = OiType.LabelStrong.copy(fontSize = 13.5.sp), color = c.text, maxLines = 1, overflow = TextOverflow.Ellipsis)
            if (item.reason.isNotEmpty()) {
                Text(item.reason, style = OiType.Meta, color = c.textMuted, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
        if (canLink) Row(
            Modifier
                .height(30.dp)
                .clip(RoundedCornerShape(15.dp))
                .background(c.primarySoft)
                .clickable(onClick = onLink)
                .padding(horizontal = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(5.dp),
        ) {
            SymIcon(Sym.AddLink, size = 15.dp, tint = c.onPrimarySoft)
            Text("Link to this", style = OiType.Button.copy(fontSize = 12.sp), color = c.onPrimarySoft)
        }
    }
}

@Composable
internal fun RecognitionOffInlineBanner(onOpenSettingsHandwriting: () -> Unit) {
    val c = Oi.colors
    Column(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(14.dp))
            .background(c.field)
            .border(1.dp, c.outline, RoundedCornerShape(14.dp))
            .padding(14.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            SymIcon(Sym.Info, size = 18.dp, tint = aiOrange())
            Text("Handwriting recognition is off", style = OiType.LabelStrong.copy(fontSize = 13.5.sp), color = c.text)
        }
        Text(
            "Typed text, tags and manual links still work. Turn on handwriting recognition to detect key terms in writing and PDFs.",
            style = OiType.Meta.copy(fontSize = 12.sp),
            color = c.textMuted,
        )
        OiPill(
            onClick = onOpenSettingsHandwriting,
            background = c.primarySoft,
            height = 34.dp,
            padding = PaddingValues(horizontal = 12.dp),
        ) {
            Text("Settings → Handwriting", style = OiType.Button.copy(fontSize = 12.5.sp), color = c.onPrimarySoft)
        }
    }
}

@Composable
internal fun SuggestedTopicsDashedCard(
    topics: List<SuggestedTopicUi>,
    onAccept: (String) -> Unit,
    onReject: (String) -> Unit,
    onAcceptAll: () -> Unit,
) {
    val c = Oi.colors
    val green = aiGreen()
    Column(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(14.dp))
            .background(c.field)
            .drawDashedBorder(c.outline, 14f)
            .padding(12.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            SymIcon(Sym.AutoAwesome, size = 15.dp, tint = green)
            Text("AI TOPICS · SUGGESTED", style = OiType.Caps.copy(fontSize = 11.sp), color = c.textMuted, modifier = Modifier.weight(1f))
            Text(
                "Accept all",
                style = OiType.Button.copy(fontSize = 12.sp),
                color = c.primary,
                modifier = Modifier.clip(RoundedCornerShape(8.dp)).clickable(onClick = onAcceptAll).padding(horizontal = 6.dp, vertical = 2.dp),
            )
        }
        topics.forEach { t ->
            val borderColor = if (t.isExistingTag) c.primary else green
            Row(
                Modifier
                    .fillMaxWidth()
                    .height(34.dp)
                    .clip(RoundedCornerShape(17.dp))
                    .background(c.card)
                    .drawDashedBorder(borderColor, 17f)
                    .padding(start = 12.dp, end = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                if (t.isExistingTag) {
                    Box(Modifier.size(8.dp).clip(CircleShape).background(t.existingColorArgb?.let(::Color) ?: c.primary))
                }
                Text(t.name, style = OiType.Meta.copy(fontSize = 12.5.sp), color = c.text, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(
                    if (t.isExistingTag) "Existing tag" else "New tag",
                    style = OiType.Meta.copy(fontSize = 11.sp),
                    color = c.textMuted,
                    modifier = Modifier.weight(1f),
                    maxLines = 1,
                )
                SymIcon(Sym.Check, size = 17.dp, tint = green, contentDescription = "Accept ${t.name}", modifier = Modifier.clip(CircleShape).clickable { onAccept(t.id) }.padding(2.dp))
                SymIcon(Sym.Close, size = 17.dp, tint = c.textMuted, contentDescription = "Dismiss ${t.name}", modifier = Modifier.clip(CircleShape).clickable { onReject(t.id) }.padding(2.dp))
            }
        }
    }
}

/** Popover when tapping an on-page link badge (supports normal, deleted-target and view-only states). */
@Composable
internal fun LinkBadgePopover(
    state: OnPageLinkPopoverUi,
    viewOnly: Boolean,
    actions: OnPageLinkPopoverActions,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
    thumbnail: androidx.compose.ui.graphics.ImageBitmap? = null,
) {
    val c = Oi.colors
    val shape = RoundedCornerShape(18.dp)
    Column(
        modifier
            .width(284.dp)
            .shadow(14.dp, shape, ambientColor = Color.Black, spotColor = Color.Black)
            .clip(shape)
            .background(c.card)
            .border(1.dp, if (state.targetMissing) c.danger else c.outline, shape)
            .padding(14.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        if (state.targetMissing) {
            Text("This note no longer exists", style = OiType.CardTitle.copy(fontSize = 14.5.sp), color = c.danger)
            Text("The linked notebook or page was deleted. Choose another target or remove this badge.", style = OiType.Meta, color = c.textMuted)
            if (!viewOnly) {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OiPill(onClick = { actions.onChange(); onDismiss() }, background = c.field, height = 34.dp, padding = PaddingValues(horizontal = 12.dp), modifier = Modifier.weight(1f)) {
                        Text("Change", style = OiType.Button.copy(fontSize = 12.5.sp), color = c.text)
                    }
                    OiPill(onClick = { actions.onRemove(); onDismiss() }, background = c.field, height = 34.dp, padding = PaddingValues(horizontal = 12.dp), modifier = Modifier.weight(1f)) {
                        Text("Remove", style = OiType.Button.copy(fontSize = 12.5.sp), color = c.danger)
                    }
                }
            }
        } else {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Box(Modifier.size(38.dp, 48.dp).clip(RoundedCornerShape(8.dp)).background(c.desk).border(1.dp, c.outline, RoundedCornerShape(8.dp)), contentAlignment = Alignment.Center) {
                    if (thumbnail != null) androidx.compose.foundation.Image(thumbnail, null, contentScale = androidx.compose.ui.layout.ContentScale.Crop, alignment = Alignment.TopCenter, modifier = Modifier.size(38.dp, 48.dp))
                    else SymIcon(if (state.web) Sym.Link else Sym.Description, size = 18.dp, tint = c.primary)
                }
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text(state.targetTitle, style = OiType.CardTitle.copy(fontSize = 14.5.sp), color = c.text, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text(state.targetSubtitle, style = OiType.Meta, color = c.textMuted, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
                OiIconButton(Sym.Close, "Dismiss", onDismiss, size = 28.dp, iconSize = 16.dp)
            }
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                OiPill(onClick = { actions.onOpen(); onDismiss() }, background = c.primary, height = 34.dp, padding = PaddingValues(horizontal = 14.dp), modifier = Modifier.weight(1f)) {
                    Text("Open", modifier = Modifier.weight(1f), textAlign = androidx.compose.ui.text.style.TextAlign.Center, style = OiType.Button.copy(fontSize = 12.5.sp), color = c.onPrimary)
                }
                if (!viewOnly) {
                    OiPill(onClick = { actions.onChange(); onDismiss() }, background = c.field, height = 34.dp, padding = PaddingValues(horizontal = 12.dp)) {
                        Text("Change", style = OiType.Button.copy(fontSize = 12.5.sp), color = c.text)
                    }
                    OiPill(onClick = { actions.onRemove(); onDismiss() }, background = c.field, height = 34.dp, padding = PaddingValues(horizontal = 12.dp)) {
                        Text("Remove", style = OiType.Button.copy(fontSize = 12.5.sp), color = c.danger)
                    }
                }
            }
        }
    }
}

/**
 * "‹ Back to p. 3", "Forward to p. 9 ›", or both, after a jump. Shown in full for a while when [trail]
 * changes, then only its arrows, until it's closed.
 */
@Composable
internal fun PlacesPill(
    trail: Any,
    back: BackJumpUi?,
    forward: BackJumpUi?,
    onBack: () -> Unit,
    onForward: () -> Unit,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val first = remember { trail }
    // Left from an earlier time: only the arrows. A link just followed here says where it came from.
    var full by remember { mutableStateOf(back?.notebook != null || forward?.notebook != null) }
    // The × lands where the text was: a tap meant for the text mustn't close the pill.
    var shrunkAt by remember { mutableStateOf(0L) }
    LaunchedEffect(trail) {
        if (trail != first) full = true
        delay(PILL_FULL_MS)
        if (full) shrunkAt = SystemClock.uptimeMillis()
        full = false
    }
    if (back == null && forward == null) return
    val c = Oi.colors
    val shape = RoundedCornerShape(18.dp)
    val both = back != null && forward != null
    fun place(to: BackJumpUi) = listOfNotNull(to.notebook, to.page?.let { "p. $it" }).joinToString(" · ").ifEmpty { null }
    @Composable
    fun Side(to: BackJumpUi, isBack: Boolean, onClick: () -> Unit) {
        val long = if (isBack) "Back to ${place(to) ?: "where you were"}" else place(to)?.let { "Forward to $it" } ?: "Forward again"
        Row(
            Modifier.fillMaxHeight().clickable(onClickLabel = long, onClick = onClick).semantics { if (!full) contentDescription = long }.padding(horizontal = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            val text: @Composable () -> Unit = {
                if (full) Text(
                    if (both) place(to) ?: if (isBack) "Back" else "Forward" else long,
                    Modifier.widthIn(max = if (both) 200.dp else 360.dp), style = OiType.Button.copy(fontSize = 12.5.sp), color = c.text, maxLines = 1, overflow = TextOverflow.Ellipsis,
                )
            }
            if (!isBack) text()
            SymIcon(if (isBack) Sym.ArrowBack else Sym.ArrowForward, size = 16.dp, tint = c.primary)
            if (isBack) text()
        }
    }
    Row(
        modifier
            .height(36.dp)
            .shadow(10.dp, shape, ambientColor = Color.Black, spotColor = Color.Black)
            .clip(shape)
            .background(c.card)
            .border(1.2.dp, if (full) c.primary else c.outline, shape)
            .padding(end = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (back != null) Side(back, isBack = true, onBack)
        if (both) Box(Modifier.width(1.dp).height(18.dp).background(c.outline))
        if (forward != null) Side(forward, isBack = false, onForward)
        OiIconButton(Sym.Close, "Forget these places", { if (SystemClock.uptimeMillis() - shrunkAt > 600) onDismiss() }, size = 26.dp, iconSize = 15.dp, background = Color.Transparent, tint = c.textMuted)
    }
}

private const val PILL_FULL_MS = 8000L

internal fun Modifier.drawDashedBorder(color: Color, radiusDp: Float): Modifier = drawBehind {
    val strokePx = 1.2.dp.toPx()
    val r = radiusDp.dp.toPx()
    drawRoundRect(
        color = color,
        cornerRadius = CornerRadius(r, r),
        style = Stroke(width = strokePx, pathEffect = PathEffect.dashPathEffect(floatArrayOf(5.dp.toPx(), 4.dp.toPx()))),
    )
}

/** Places the link popover under a tapped badge ([x], [y] in the surrounding box; above it near the bottom edge); a tap outside closes it. */
@Composable
internal fun LinkPopoverPlacement(x: Float, y: Float, onDismiss: () -> Unit, content: @Composable () -> Unit) {
    val gap = with(androidx.compose.ui.platform.LocalDensity.current) { 14.dp.roundToPx() }
    val position = androidx.compose.runtime.remember(x, y, gap) {
        object : androidx.compose.ui.window.PopupPositionProvider {
            override fun calculatePosition(
                anchorBounds: androidx.compose.ui.unit.IntRect, windowSize: androidx.compose.ui.unit.IntSize,
                layoutDirection: androidx.compose.ui.unit.LayoutDirection, popupContentSize: androidx.compose.ui.unit.IntSize,
            ): androidx.compose.ui.unit.IntOffset {
                val left = (anchorBounds.left + x.toInt() - popupContentSize.width / 2).coerceIn(0, maxOf(0, windowSize.width - popupContentSize.width))
                val at = anchorBounds.top + y.toInt()
                val below = at + gap
                val top = if (below + popupContentSize.height <= windowSize.height) below else at - gap - popupContentSize.height
                return androidx.compose.ui.unit.IntOffset(left, maxOf(0, top))
            }
        }
    }
    androidx.compose.ui.window.Popup(position, onDismissRequest = onDismiss, properties = androidx.compose.ui.window.PopupProperties(focusable = true)) {
        // Room for the shadow, which the popup's window would cut off.
        Box(Modifier.padding(14.dp)) { content() }
    }
}

/** Keeps touches on a floating card from reaching the page or graph under it. */
@Composable
internal fun Modifier.blockTouches(): Modifier =
    clickable(interactionSource = androidx.compose.runtime.remember { androidx.compose.foundation.interaction.MutableInteractionSource() }, indication = null) {}
