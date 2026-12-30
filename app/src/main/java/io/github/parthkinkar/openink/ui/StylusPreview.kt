package io.github.parthkinkar.openink.ui

import android.graphics.BitmapFactory
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.BoxWithConstraintsScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.absoluteOffset
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.PointerType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import io.github.parthkinkar.openink.OpeninkApp
import io.github.parthkinkar.openink.canvas.AssetCache
import io.github.parthkinkar.openink.canvas.Brushes
import io.github.parthkinkar.openink.canvas.PagePainter
import io.github.parthkinkar.openink.model.NotebookKind
import io.github.parthkinkar.openink.model.NotebookMeta
import io.github.parthkinkar.openink.storage.DiskDispatcher
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi

private class PreviewRequest(
    val owner: Any,
    val title: String,
    val point: Offset,
    val load: suspend () -> ImageBitmap?,
    val fingerHold: Boolean = false,
    val rail: Boolean = false,
)

private class PreviewState {
    var current by mutableStateOf<PreviewRequest?>(null)
        private set

    fun enter(request: PreviewRequest) {
        if (current?.owner !== request.owner || current?.fingerHold != request.fingerHold) current = request
    }

    fun leave(owner: Any) {
        if (current?.owner === owner) current = null
    }

    fun leaveHover(owner: Any) {
        if (current?.owner === owner && current?.fingerHold == false) current = null
    }

    fun leaveRail() {
        if (current?.rail == true) current = null
    }
}

private val LocalPreview = staticCompositionLocalOf<PreviewState?> { null }
private val LocalRailPreview = staticCompositionLocalOf<PreviewState?> { null }
private val LocalHoverEnabled = staticCompositionLocalOf { false }

/**
 * Non-interactive overlay in the existing Compose tree (not a focusable Popup).
 * Its contents have no pointer handlers, so clicks, drags and hover hit-testing
 * continue to reach the original controls beneath it.
 * With the switch in Settings off, the cards don't listen to the pen at all.
 */
@Composable
internal fun StylusPreviewHost(
    modifier: Modifier = Modifier,
    railPreviewBounds: PreviewBounds? = null,
    railHost: Boolean = false,
    content: @Composable BoxWithConstraintsScope.() -> Unit,
) {
    val app = LocalContext.current.applicationContext as OpeninkApp
    val settings by app.settings.state.collectAsState()
    val state = remember { PreviewState() }
    var origin by remember { mutableStateOf(Offset.Zero) }
    DisposableEffect(railPreviewBounds) { onDispose { state.leaveRail() } }
    BoxWithConstraints(modifier.fillMaxSize().onGloballyPositioned { origin = it.positionInRoot() }) {
        if (railHost) {
            CompositionLocalProvider(LocalRailPreview provides state, LocalHoverEnabled provides settings.hoverPreviews) {
                content(this@BoxWithConstraints)
            }
        } else {
            CompositionLocalProvider(LocalPreview provides state, LocalHoverEnabled provides settings.hoverPreviews) {
                content(this@BoxWithConstraints)
            }
        }
        val request = state.current
        val railPlacement = if (request?.rail == true) railPreviewPlacement(maxWidth.value, maxHeight.value, railPreviewBounds) else null
        if (request != null && (request.fingerHold || settings.hoverPreviews) &&
            (!request.rail || railPlacement != null)) key(request) {
            val bitmap by produceState<ImageBitmap?>(null, request) {
                if (!request.fingerHold) delay(settings.hoverDelayMs.toLong()) // the same as for button names
                value = try {
                    request.load()
                } catch (e: CancellationException) {
                    throw e
                } catch (_: Exception) {
                    null // Unreadable or deleted notebook: no misleading/stale preview.
                }
            }
            bitmap?.let { image ->
                val localPoint = request.point - origin
                val density = LocalDensity.current.density
                val p = railPlacement ?: previewPlacement(maxWidth.value, maxHeight.value, localPoint.x / density, localPoint.y / density)
                val c = Oi.colors
                val shape = RoundedCornerShape(14.dp)
                Column(
                    Modifier.absoluteOffset(p.x.dp, p.y.dp).size(p.width.dp, p.height.dp)
                        .shadow(12.dp, shape).clip(shape).background(c.card)
                        .border(1.dp, c.outline, shape).padding(10.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    Text(request.title, color = c.text, style = OiType.LabelStrong,
                        maxLines = 1, overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.fillMaxWidth().padding(bottom = 8.dp))
                    Box(Modifier.weight(1f).fillMaxWidth().background(c.desk), contentAlignment = Alignment.Center) {
                        Image(image, contentDescription = null, contentScale = ContentScale.Fit,
                            modifier = Modifier.fillMaxSize().padding(3.dp))
                    }
                }
            }
        }
    }
}

/**
 * Non-contact stylus hover consumes no pointer changes. Rail cards may opt in to a
 * finger hold, leaving normal taps and pre-timeout scrolling to their existing handlers.
 * Press, exit, disposal, or disabling the target clear the preview; ordinary taps
 * and drag-to-reorder continue to use the existing handlers.
 */
@Composable
internal fun Modifier.stylusPreview(
    title: String,
    enabled: Boolean = true,
    railFingerHold: Boolean = false,
    contentKey: Any? = Unit,
    load: suspend () -> ImageBitmap?,
): Modifier {
    val host = (if (railFingerHold) LocalRailPreview.current else LocalPreview.current) ?: return this
    val hoverEnabled = LocalHoverEnabled.current
    val owner = remember { Any() }
    val currentTitle by rememberUpdatedState(title)
    val currentLoad by rememberUpdatedState(load)
    val currentEnabled by rememberUpdatedState(enabled)
    val currentHover by rememberUpdatedState(hoverEnabled)
    val currentKey by rememberUpdatedState(contentKey)
    var anchor by remember { mutableStateOf(Offset.Zero) }
    DisposableEffect(host, owner, enabled, contentKey) {
        onDispose { host.leave(owner) }
    }
    DisposableEffect(host, owner, hoverEnabled) {
        onDispose { host.leaveHover(owner) }
    }
    // The existing callers still listen to non-contact stylus hover only.
    if (!railFingerHold && (!enabled || !hoverEnabled)) return this
    val positioned = this.onGloballyPositioned { anchor = it.positionInRoot() }
        .pointerInput(host, owner) {
            try {
                awaitPointerEventScope {
                    while (true) {
                        val event = awaitPointerEvent()
                        val stylus = event.changes.firstOrNull { it.type == PointerType.Stylus && !it.pressed }
                        when {
                            !currentEnabled || !currentHover || event.type == PointerEventType.Exit || event.changes.any { it.pressed } ->
                                host.leaveHover(owner)
                            stylus != null && host.current?.fingerHold != true && host.current?.owner !== owner &&
                                (event.type == PointerEventType.Enter || event.type == PointerEventType.Move) ->
                                host.enter(PreviewRequest(owner, currentTitle, anchor + stylus.position, currentLoad, rail = railFingerHold))
                        }
                    }
                }
            } finally {
                host.leaveHover(owner)
            }
        }
    if (!railFingerHold) return positioned
    // Own only a completed finger hold. Until its timeout, do not consume the
    // down/move/up: the card's clickable and LazyColumn still own tap and scroll.
    return positioned.pointerInput(host, owner) {
        awaitEachGesture {
            val down = awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Main)
            if (down.type != PointerType.Touch || !currentEnabled || currentEvent.changes.count { it.pressed } != 1) return@awaitEachGesture
            val keyAtDown = currentKey
            val cancelledBeforeHold = withTimeoutOrNull(viewConfiguration.longPressTimeoutMillis) {
                while (true) {
                    val event = awaitPointerEvent(PointerEventPass.Main)
                    val finger = event.changes.firstOrNull { it.id == down.id }
                    if (!currentEnabled || currentKey != keyAtDown || finger == null || !finger.pressed ||
                        event.changes.count { it.pressed } != 1 ||
                        finger.isConsumed || (finger.position - down.position).getDistance() > viewConfiguration.touchSlop) break
                    val final = awaitPointerEvent(PointerEventPass.Final)
                    if (final.changes.any { it.isConsumed }) break
                }
                true
            }
            if (cancelledBeforeHold == true || !currentEnabled || currentKey != keyAtDown) return@awaitEachGesture
            host.enter(PreviewRequest(owner, currentTitle, anchor + down.position, currentLoad, fingerHold = true, rail = true))
            // From this point the gesture is a preview, never a page jump, even
            // when an edit, resize or failed render clears the image before lift.
            try {
                do {
                    val event = awaitPointerEvent(PointerEventPass.Initial)
                    val finger = event.changes.firstOrNull { it.id == down.id }
                    event.changes.forEach { it.consume() }
                    if (!currentEnabled || currentKey != keyAtDown || finger == null || !finger.pressed ||
                        event.changes.count { it.pressed } != 1 ||
                        (finger.position - down.position).getDistance() > viewConfiguration.touchSlop) host.leave(owner)
                } while (event.changes.any { it.pressed })
            } finally {
                host.leave(owner)
            }
        }
    }
}

// One bounded rendering queue for notebook hover previews. Never hold the shared disk
// dispatcher while opening a PDF page, decoding a bitmap, or rendering annotations.
@OptIn(ExperimentalCoroutinesApi::class)
private val notebookPreviewThread = Dispatchers.Default.limitedParallelism(1)

/** Render the notebook's actual first page, including PDF and saved annotations, off the main thread. */
@Composable
internal fun Modifier.notebookStylusPreview(notebook: NotebookMeta, enabled: Boolean = true): Modifier {
    val app = LocalContext.current.applicationContext as OpeninkApp
    return stylusPreview(notebook.title, enabled) {
        if (app.library.state.value.isLocked(notebook.id)) return@stylusPreview null
        val store = app.notebookStore
        renderPreviewOffDisk<ImageBitmap>(DiskDispatcher, notebookPreviewThread) read@{
            if (notebook.kind == NotebookKind.CANVAS) {
                // Infinite canvases already have a bounded overview, not a fixed first page.
                val thumbnail = store.thumbnailFile(notebook.id)
                val render = { BitmapFactory.decodeFile(thumbnail.path)?.asImageBitmap() }
                render
            } else {
                val page = store.readInfo(notebook.id).pages.firstOrNull() ?: return@read null
                val assets = store.assetsDir(notebook.id)
                val width = hoverPreviewWidth(page.style.width, page.style.height)
                if (width == 0) return@read null
                val strokes = store.readStrokes(notebook.id, page.id)
                val elements = store.readPageElements(notebook.id, page.id)
                val render = {
                    PagePainter.renderThumbnail(
                        page.style,
                        strokes,
                        elements,
                        AssetCache(assets).blocking,
                        Brushes.createOffscreenRenderer(),
                        width,
                        page.pdf?.let { assets to it },
                    ).asImageBitmap()
                }
                render
            }
        }
    }
}
