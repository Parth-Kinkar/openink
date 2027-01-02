package io.github.parthkinkar.openink.ui

import android.graphics.Bitmap
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.DashPathEffect
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import io.github.parthkinkar.openink.canvas.PagePainter
import io.github.parthkinkar.openink.canvas.PageResize
import io.github.parthkinkar.openink.canvas.PagedCanvasView
import io.github.parthkinkar.openink.model.PageStyle
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.withContext
import java.util.Locale

private enum class Edge(val title: String) {
    LEFT("Left"), TOP("Top"), RIGHT("Right"), BOTTOM("Bottom");
    fun step(style: PageStyle): Float =
        (when (this) {
            LEFT -> PageResize.patternStep(style, true)
            TOP -> PageResize.patternStep(style, false)
            else -> null
        }) ?: (5f * 72f / 25.4f)
}
private data class Edges(val left: Int = 0, val top: Int = 0, val right: Int = 0, val bottom: Int = 0) {
    fun count(edge: Edge) = when (edge) {
        Edge.LEFT -> left
        Edge.TOP -> top
        Edge.RIGHT -> right
        Edge.BOTTOM -> bottom
    }
    fun set(edge: Edge, n: Int) = when (edge) {
        Edge.LEFT -> copy(left = n)
        Edge.TOP -> copy(top = n)
        Edge.RIGHT -> copy(right = n)
        Edge.BOTTOM -> copy(bottom = n)
    }
    fun pt(edge: Edge, style: PageStyle) = count(edge) * edge.step(style)
}
private fun mm(pt: Float) = String.format(Locale.ROOT, "%.1f mm", pt * 25.4f / 72f)
private fun signedMm(pt: Float) = (if (pt > 0) "+" else "") + mm(pt)
private fun PageResize.Plan.delta(edge: Edge) = when (edge) {
    Edge.LEFT -> left
    Edge.TOP -> top
    Edge.RIGHT -> right
    Edge.BOTTOM -> bottom
}
private sealed interface ResizePreview {
    data object Loading : ResizePreview
    data object Failed : ResizePreview
    data class OriginalPage(val bitmap: Bitmap) : ResizePreview
}

/** Changes are draft-only until Apply. Original page is composited normally; added edge/ruling is approximate. */
@Composable
internal fun PageResizeDialog(
    canvas: PagedCanvasView,
    pageId: String,
    revision: Int,
    editable: Boolean,
    onApplied: () -> Unit,
    onDismiss: () -> Unit,
) {
    val original = remember(canvas, pageId) { canvas.pageList().firstOrNull { it.id == pageId }?.style }
    if (original == null) {
        OiDialog(onDismiss) {
            OiDialogTitle("Page unavailable")
            OiDialogActions { OiButton("Close", onDismiss) }
        }
        return
    }
    var requests by remember(pageId) { mutableStateOf(Edges()) }
    var dragging by remember(pageId) { mutableStateOf(false) }
    var applyError by remember(pageId) { mutableStateOf<String?>(null) }
    val current = remember(canvas, pageId, revision) { canvas.pageList().firstOrNull { it.id == pageId }?.style }
    val stable = editable && current == original && canvas.canResizePage(pageId)
    val plan = remember(canvas, pageId, revision, requests, stable) {
        if (!stable) null else canvas.planPageResize(pageId,
            requests.pt(Edge.LEFT, original), requests.pt(Edge.TOP, original),
            requests.pt(Edge.RIGHT, original), requests.pt(Edge.BOTTOM, original))
    }
    // Key the state itself, not only the producer. A hidden-layer or content revision must never
    // briefly display the old bitmap while the replacement job starts.
    val previewState = remember(canvas, pageId, revision, stable) { mutableStateOf<ResizePreview>(ResizePreview.Loading) }
    LaunchedEffect(canvas, pageId, revision, stable) {
        if (!stable) { previewState.value = ResizePreview.Failed; return@LaunchedEffect }
        val job = canvas.pageResizePreviewJob(pageId)
        if (job == null) { previewState.value = ResizePreview.Failed; return@LaunchedEffect }
        val width = (720f * original.width / maxOf(original.width, original.height)).toInt().coerceIn(1, 720)
        previewState.value = try {
            ResizePreview.OriginalPage(withContext(thumbnailThread) { job(thumbnailRenderer, width) })
        } catch (e: CancellationException) { throw e }
        catch (_: Exception) { ResizePreview.Failed }
    }
    val preview = previewState.value
    val error = applyError ?: if (!stable) "Page changed or is unavailable." else plan?.error
    val ready = preview is ResizePreview.OriginalPage
    val c = Oi.colors
    Dialog(onDismissRequest = onDismiss, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        BoxWithConstraints(Modifier.fillMaxSize().padding(12.dp), contentAlignment = Alignment.Center) {
            val panelShape = RoundedCornerShape(24.dp)
            val errorMaxHeight = maxOf(48.dp,minOf(100.dp,maxHeight/4))
            Column(
                Modifier.width(minOf(maxWidth, 560.dp)).heightIn(max = maxHeight)
                    .clip(panelShape).background(c.card).border(1.dp,c.outline,panelShape)
                    .padding(if (maxWidth < 360.dp) 12.dp else 20.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Column(Modifier.weight(1f,fill = false).verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text("Resize page ${canvas.indexOfPage(pageId)+1}", style = OiType.DialogTitle, color = c.text)
                    Text("Extend the paper without scaling your notes.", style = OiType.Body, color = c.textMuted)
                    val displayPlan = plan ?: PageResize.Plan(0f,0f,0f,0f,original.width,original.height)
                    ResizePaperPreview(original, displayPlan, (preview as? ResizePreview.OriginalPage)?.bitmap,
                        pageId = pageId, revision = revision, enabled = stable && ready,
                        requests = requests, onRequests = { requests = it; applyError = null },
                        onDragging = { dragging = it })
                    when (preview) {
                        ResizePreview.Loading -> Text("Loading page preview…", style = OiType.Body, color = c.textMuted)
                        ResizePreview.Failed -> Text("Could not load the page preview. Close and try again.", style = OiType.Body, color = c.textMuted)
                        else -> Text("Approximate preview · tinted = added paper · dashed = previous edge", style = OiType.Body, color = c.textMuted)
                    }
                    Text("Shows the original paper colors, not night mode. New edges can reveal marks outside the old page; ruling may change near its edges.",
                        style = OiType.Body, color = c.textMuted)
                    Text("${mm(original.width)} × ${mm(original.height)}  →  ${mm(displayPlan.width)} × ${mm(displayPlan.height)}",
                        style = OiType.Body, color = c.text)
                    Text("Drag an edge handle, or use − / +. Ruled and grid origin edges move in whole pattern steps.", style = OiType.Body, color = c.textMuted)
                    ResizeAction("Reset", { requests = Edges(); applyError = null }, Modifier.fillMaxWidth(),
                        enabled = !dragging && requests != Edges(), primary = false)
                    Edge.entries.forEach { edge ->
                        // Fixed-width numeric cells next to labels previously left only 10 dp of
                        // label room on a 320 dp phone. Give text and controls their own lines.
                        Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            Text("${edge.title} · Step ${mm(edge.step(original))}", style = OiType.Button, color = c.text)
                            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                val cap = ResizeDragMath.limit(edge.step(original), PageResize.MAX_SIDE)
                                OiIconButton(Sym.Remove, "Shrink ${edge.title.lowercase()} edge", {
                                    requests = requests.set(edge,(requests.count(edge)-1).coerceAtLeast(-cap)); applyError = null
                                }, size = 48.dp,enabled = stable && !dragging && requests.count(edge)>-cap)
                                Text(signedMm(displayPlan.delta(edge)), Modifier.weight(1f),
                                    style = OiType.Body, color = c.text, textAlign = TextAlign.Center)
                                OiIconButton(Sym.Add, "Expand ${edge.title.lowercase()} edge", {
                                    requests = requests.set(edge,(requests.count(edge)+1).coerceAtMost(cap)); applyError = null
                                }, size = 48.dp,enabled = stable && !dragging && requests.count(edge)<cap)
                            }
                        }
                    }
                }
                // Keep the error beside Apply, rather than hiding it below a scrolling preview.
                // Long accessibility-text error messages scroll instead of taking all action space.
                if (error != null) Text(error, Modifier.heightIn(max = errorMaxHeight).verticalScroll(rememberScrollState()),
                    style = OiType.Body, color = OiAccent.DeleteRed)
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    ResizeAction("Cancel", onDismiss, Modifier.weight(1f), primary = false)
                    ResizeAction("Apply", {
                        if (!dragging && editable && canvas.canResizePage(pageId) && canvas.pageList().firstOrNull { it.id == pageId }?.style == original &&
                            canvas.applyPageResize(pageId, requests.pt(Edge.LEFT, original), requests.pt(Edge.TOP, original),
                                requests.pt(Edge.RIGHT, original), requests.pt(Edge.BOTTOM, original))) onApplied()
                        else applyError = "The page cannot be resized now. Nothing was changed."
                    }, Modifier.weight(1f), enabled = !dragging && stable && ready && plan?.valid == true && plan.changed, primary = true)
                }
            }
        }
    }
}

/** Unlike fixed-height OiPill, this action grows with accessibility text size. */
@Composable
private fun ResizeAction(label: String, onClick: () -> Unit, modifier: Modifier, enabled: Boolean = true, primary: Boolean) {
    val c = Oi.colors
    Box(modifier.heightIn(min = 48.dp).clip(RoundedCornerShape(24.dp))
        .background(if (enabled && primary) c.primary else c.field)
        .clickable(enabled = enabled,role = Role.Button,onClick = onClick)
        .padding(horizontal = 8.dp,vertical = 8.dp), contentAlignment = Alignment.Center) {
        Text(label, style = OiType.Button, color = if (!enabled) c.textFaint else if (primary) c.onPrimary else c.text,
            textAlign = TextAlign.Center)
    }
}

private data class PreviewFrame(val scale: Float, val x: Float, val y: Float) {
    fun map(px: Float, py: Float) = Offset(x + px * scale, y + py * scale)
    fun center(edge: Edge, r: RectF) = when (edge) {
        Edge.LEFT -> map(r.left, r.centerY())
        Edge.TOP -> map(r.centerX(), r.top)
        Edge.RIGHT -> map(r.right, r.centerY())
        Edge.BOTTOM -> map(r.centerX(), r.bottom)
    }
}

private fun previewFrame(old: RectF, candidate: RectF, size: IntSize, inset: Float): PreviewFrame? {
    val union = RectF(old).apply { union(candidate) }
    val scale = minOf((size.width-2*inset)/union.width(), (size.height-2*inset)/union.height())
    if (!scale.isFinite() || scale <= 0f) return null
    return PreviewFrame(scale, (size.width-union.width()*scale)/2f-union.left*scale,
        (size.height-union.height()*scale)/2f-union.top*scale)
}

@Composable
private fun ResizePaperPreview(
    original: PageStyle, plan: PageResize.Plan, ink: Bitmap?,
    pageId: String, revision: Int, enabled: Boolean, requests: Edges,
    onRequests: (Edges) -> Unit, onDragging: (Boolean) -> Unit,
) {
    val c = Oi.colors
    val density = LocalDensity.current
    val orientation = LocalConfiguration.current.orientation
    val inset = with(density) { 32.dp.toPx() }
    var measured by remember { mutableStateOf(IntSize.Zero) }
    var lockedFrame by remember(pageId) { mutableStateOf<PreviewFrame?>(null) }
    var activeEdge by remember(pageId) { mutableStateOf<Edge?>(null) }
    // Never render unbounded/negative dimensions. Invalid domain/ink fits still show a red candidate.
    val bounded = plan.width in PageResize.MIN_SIDE..PageResize.MAX_SIDE && plan.height in PageResize.MIN_SIDE..PageResize.MAX_SIDE
    val old = remember(original) { RectF(0f,0f,original.width,original.height) }
    val candidate = remember(original,plan) {
        if (bounded) RectF(-plan.left,-plan.top,original.width+plan.right,original.height+plan.bottom)
        else RectF(old)
    }
    val fit = remember(old,candidate,measured,inset) { previewFrame(old,candidate,measured,inset) }
    val latestFit by rememberUpdatedState(fit)
    val latestCandidate by rememberUpdatedState(candidate)
    val latestRequests by rememberUpdatedState(requests)
    val updateRequests by rememberUpdatedState(onRequests)
    val setDragging by rememberUpdatedState(onDragging)
    Canvas(Modifier.fillMaxWidth().height(260.dp).clip(RoundedCornerShape(12.dp)).background(c.field)
        .onSizeChanged { measured = it }
        .pointerInput(pageId, revision, enabled, measured, density, orientation) {
            if (!enabled) return@pointerInput
            awaitEachGesture {
                val down = awaitFirstDown(requireUnconsumed = true)
                val frame = latestFit ?: return@awaitEachGesture
                val rect = latestCandidate
                val edge = Edge.entries.minByOrNull { (frame.center(it,rect) - down.position).getDistance() }
                    ?.takeIf { (frame.center(it,rect)-down.position).getDistance() <= 24.dp.toPx() }
                    ?: return@awaitEachGesture
                // Don't steal a second pointer gesture that was already in progress.
                if (currentEvent.changes.count { it.pressed } != 1) return@awaitEachGesture
                val start = latestRequests
                var draft = start
                var released = false
                down.consume()
                lockedFrame = frame
                activeEdge = edge
                setDragging(true)
                try {
                    while (true) {
                        val event = awaitPointerEvent()
                        val pointer = event.changes.firstOrNull { it.id == down.id } ?: break
                        if (pointer.isConsumed || event.changes.any { it.id != down.id && it.pressed }) break
                        val delta = pointer.position-down.position
                        val horizontal = edge == Edge.LEFT || edge == Edge.RIGHT
                        val count = ResizeDragMath.count(start.count(edge), if (horizontal) delta.x else delta.y,
                            frame.scale, edge.step(original), PageResize.MAX_SIDE,
                            towardNegative = edge == Edge.LEFT || edge == Edge.TOP)
                        val next = start.set(edge,count)
                        if (next != draft) {
                            draft = next
                            updateRequests(draft)
                        }
                        pointer.consume()
                        if (!pointer.pressed) { released = true; break }
                    }
                } finally {
                    // Only a single-pointer normally released grip keeps its draft delta.
                    val end = ResizeDragMath.finish(start,draft,released)
                    if (end != draft) updateRequests(end)
                    activeEdge = null
                    lockedFrame = null
                    setDragging(false)
                }
            }
        }
        .semantics { contentDescription = "Page preview. ${mm(plan.width)} wide, ${mm(plan.height)} high. " +
            if (plan.valid) "Approximate preview. Drag edge handles or use the buttons below." else "Resize blocked." }) {
        val frame = lockedFrame ?: fit ?: return@Canvas
        val scale = frame.scale
        val x = frame.x
        val y = frame.y
        val line = if (plan.valid) c.primary.toArgb() else OiAccent.DeleteRed.toArgb()
        drawIntoCanvas { cv ->
            val native = cv.nativeCanvas
            val p = Paint(Paint.ANTI_ALIAS_FLAG).apply { isFilterBitmap = true }
            fun paper(rect: RectF, style: PageStyle) {
                native.save()
                native.translate(rect.left,rect.top)
                native.clipRect(0f,0f,rect.width(),rect.height())
                PagePainter.drawPaper(native,style,scale)
                native.restore()
            }
            native.save()
            native.translate(x,y)
            native.scale(scale,scale)
            // Invalid shrink retains original paper and ink visibly beyond the red candidate.
            if (!plan.valid) paper(old, original)
            paper(candidate, if (bounded) plan.styleOf(original) else original)
            if (bounded) {
                val overlap = RectF(candidate)
                p.color = c.primary.copy(alpha = 0.16f).toArgb()
                if (overlap.intersect(old)) {
                    native.drawRect(candidate.left,candidate.top,candidate.right,overlap.top,p)
                    native.drawRect(candidate.left,overlap.bottom,candidate.right,candidate.bottom,p)
                    native.drawRect(candidate.left,overlap.top,overlap.left,overlap.bottom,p)
                    native.drawRect(overlap.right,overlap.top,candidate.right,overlap.bottom,p)
                }
            }
            native.save()
            if (plan.valid) native.clipRect(candidate)
            // The original page bitmap already contains correctly composited paper/highlights.
            // It is intentionally limited to the old boundary; the approximate label explains
            // that previously clipped marks and new edge ruling are not rendered here.
            p.color = android.graphics.Color.WHITE
            ink?.let { native.drawBitmap(it,null,old,p) }
            native.restore()
            p.style = Paint.Style.STROKE
            p.strokeWidth = 1.5f / scale
            p.color = c.textMuted.toArgb()
            p.pathEffect = DashPathEffect(floatArrayOf(5f/scale,4f/scale),0f)
            native.drawRect(old,p)
            p.pathEffect = null
            p.color = line
            native.drawRect(candidate,p)
            native.restore()
            if (enabled) {
                p.style = Paint.Style.FILL
                val short = 5.dp.toPx()
                val long = 13.dp.toPx()
                for (edge in Edge.entries) {
                    val center = frame.center(edge,candidate)
                    val horizontal = edge == Edge.TOP || edge == Edge.BOTTOM
                    val dx = if (horizontal) long else short
                    val dy = if (horizontal) short else long
                    p.color = if (edge == activeEdge) c.onPrimary.toArgb() else line
                    native.drawRoundRect(center.x-dx,center.y-dy,center.x+dx,center.y+dy,short,short,p)
                    p.style = Paint.Style.STROKE
                    p.strokeWidth = 1.dp.toPx()
                    p.color = if (edge == activeEdge) line else c.onPrimary.toArgb()
                    native.drawRoundRect(center.x-dx,center.y-dy,center.x+dx,center.y+dy,short,short,p)
                    p.style = Paint.Style.FILL
                }
            }
        }
    }
}
