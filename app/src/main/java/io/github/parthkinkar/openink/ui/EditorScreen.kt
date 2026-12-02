package io.github.parthkinkar.openink.ui

import android.graphics.ImageDecoder
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import io.github.parthkinkar.openink.OpeninkApp
import io.github.parthkinkar.openink.canvas.AssetCache
import io.github.parthkinkar.openink.canvas.Brushes
import io.github.parthkinkar.openink.canvas.EraserMode
import io.github.parthkinkar.openink.canvas.EraserSize
import io.github.parthkinkar.openink.canvas.InfiniteCanvasView
import io.github.parthkinkar.openink.canvas.InkClipboard
import io.github.parthkinkar.openink.canvas.InkSurfaceView
import io.github.parthkinkar.openink.canvas.PagedCanvasView
import io.github.parthkinkar.openink.canvas.PdfPageRenderer
import io.github.parthkinkar.openink.canvas.PenSize
import io.github.parthkinkar.openink.canvas.SelectMode
import io.github.parthkinkar.openink.canvas.Tool
import io.github.parthkinkar.openink.model.ImageElement
import io.github.parthkinkar.openink.model.NotebookKind
import io.github.parthkinkar.openink.model.newId
import io.github.parthkinkar.openink.settings.AppSettings
import io.github.parthkinkar.openink.settings.ToolId
import io.github.parthkinkar.openink.settings.ToolbarPosition
import io.github.parthkinkar.openink.storage.DiskDispatcher
import io.github.parthkinkar.openink.sync.OpenNotebooks
import kotlinx.coroutines.delay
import org.json.JSONObject
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.math.min

/** Screen space (dp) covered by floating bars on each side; the canvas lays pages out around it. */
data class ChromeDp(val left: Dp = 0.dp, val top: Dp = 0.dp, val right: Dp = 0.dp, val bottom: Dp = 0.dp)

/** Space one floating bar takes from its edge: 6 dp gap + 44 dp bar + 2 dp. */
private val BarSpan = 52.dp

/**
 * Toolbar choices: shared by all notebooks, and saved (in DataStore, via [SettingsRepository]) so
 * they survive an app restart.
 */
private object ToolMemory {
    var tool = Tool.PEN
    var color = InkColors[0]
    var penSize = PenSize.MEDIUM
    var eraserMode = EraserMode.PARTIAL
    var eraserSize = EraserSize.MEDIUM
    var stylusOnly = false
    var selectMode = SelectMode.FREEHAND
    private var loaded = false

    /** Reads the saved choices once per app start; unknown or missing values keep the defaults. */
    fun load(json: String) {
        if (loaded) return
        loaded = true
        val o = runCatching { JSONObject(json) }.getOrNull() ?: return
        fun <E : Enum<E>> pick(key: String, values: Array<E>, default: E) = values.firstOrNull { it.name == o.optString(key) } ?: default
        tool = pick("tool", Tool.entries.toTypedArray(), tool)
        if (o.has("color")) color = Color(o.getInt("color"))
        penSize = pick("penSize", PenSize.entries.toTypedArray(), penSize)
        eraserMode = pick("eraserMode", EraserMode.entries.toTypedArray(), eraserMode)
        eraserSize = pick("eraserSize", EraserSize.entries.toTypedArray(), eraserSize)
        stylusOnly = o.optBoolean("stylusOnly", stylusOnly)
        selectMode = pick("selectMode", SelectMode.entries.toTypedArray(), selectMode)
    }

    fun toJson(): String = JSONObject()
        .put("tool", tool.name).put("color", color.toArgb()).put("penSize", penSize.name)
        .put("eraserMode", eraserMode.name).put("eraserSize", eraserSize.name)
        .put("stylusOnly", stylusOnly).put("selectMode", selectMode.name)
        .toString()
}

private fun Tool.toolId() = when (this) {
    Tool.PEN -> ToolId.PEN
    Tool.HIGHLIGHTER -> ToolId.HIGHLIGHTER
    Tool.ERASER -> ToolId.ERASER
    Tool.LASSO -> ToolId.LASSO
}

@Composable
fun EditorScreen(
    notebookId: String,
    settings: AppSettings,
    onClose: () -> Unit,
    onOpenSettings: () -> Unit,
    /** Switch to another notebook (note picker). */
    onOpenNotebook: (String) -> Unit,
) {
    val context = LocalContext.current
    val app = context.applicationContext as OpeninkApp
    val meta = app.library.state.value.notebook(notebookId)
    val title = meta?.title.orEmpty()
    val kind = meta?.kind ?: NotebookKind.PAGES
    val scope = rememberCoroutineScope()
    val density = LocalDensity.current
    val darkUi = LocalDarkUi.current

    val session = remember(notebookId) {
        EditorSession(notebookId, app.notebookStore, app.library, app.appScope)
    }
    var loaded by remember(notebookId) { mutableStateOf(false) }

    remember { ToolMemory.load(app.settings.toolChoices) }
    var tool by remember { mutableStateOf(ToolMemory.tool) }
    var color by remember { mutableStateOf(ToolMemory.color) }
    var penSize by remember { mutableStateOf(ToolMemory.penSize) }
    var eraserMode by remember { mutableStateOf(ToolMemory.eraserMode) }
    var eraserSize by remember { mutableStateOf(ToolMemory.eraserSize) }
    var stylusOnly by remember { mutableStateOf(ToolMemory.stylusOnly) }
    var selectMode by remember { mutableStateOf(ToolMemory.selectMode) }
    var viewOnly by remember(notebookId) { mutableStateOf(meta?.viewOnly ?: false) }
    // Bumped whenever the selection (or the ink clipboard) changes.
    var selectionTick by remember { mutableIntStateOf(0) }
    var showRotate by remember { mutableStateOf(false) }
    var showScreenshot by remember { mutableStateOf(false) }
    var showExport by remember { mutableStateOf(false) }
    var showTemplateEditor by remember { mutableStateOf(false) }
    var showPageManager by remember { mutableStateOf(false) }
    var zoomLocked by remember(notebookId) { mutableStateOf(false) }
    // The page/zoom chip appears when the user scrolls or zooms, and hides 5 s later.
    var scrollTick by remember { mutableIntStateOf(0) }
    var chipVisible by remember { mutableStateOf(false) }
    var chipMenuOpen by remember { mutableStateOf(false) }
    var canUndo by remember { mutableStateOf(false) }
    var canRedo by remember { mutableStateOf(false) }
    // Bumped on every pan/zoom/layout change, so the status chip re-reads page number and zoom.
    var viewportTick by remember { mutableIntStateOf(0) }

    val surface: InkSurfaceView = remember(notebookId) {
        val view = when (kind) {
            NotebookKind.PAGES -> PagedCanvasView(context)
            NotebookKind.CANVAS -> InfiniteCanvasView(context)
        }
        view.apply {
            // Undo/redo can change the paper (template), so the pen palette re-checks it too.
            onHistoryChanged = { u, r -> canUndo = u; canRedo = r; viewportTick++ }
            onRegionModified = session::regionModified
            onStructureChanged = session::structureChanged
            onViewportChanged = { viewportTick++ }
            onSelectionChanged = { selectionTick++ }
            onUserScroll = { scrollTick++ }
            // Pictures decode in the background; redraw when each one is ready.
            assets = AssetCache(app.notebookStore.assetsDir(notebookId)) { refresh() }
            if (this is PagedCanvasView) {
                assetsDir = app.notebookStore.assetsDir(notebookId)
                pdfPages = PdfPageRenderer(app.notebookStore.assetsDir(notebookId)) { refresh() }
            }
            session.surface = this
        }
    }

    LaunchedEffect(notebookId) {
        app.settings.noteOpened(notebookId)
        session.load()
        loaded = true
    }

    // Save when the app goes to the background, and when this screen closes.
    val lifecycleOwner = LocalLifecycleOwner.current
    DisposableEffect(lifecycleOwner, session) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_STOP) session.flush()
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose {
            lifecycleOwner.lifecycle.removeObserver(observer)
            session.flush()
        }
    }

    BackHandler(onBack = onClose)
    // Close the PDF files and free their bitmaps when the notebook closes.
    DisposableEffect(surface) {
        onDispose { (surface as? PagedCanvasView)?.pdfPages?.close() }
    }
    // Drive sync leaves a notebook alone while it's open here.
    DisposableEffect(notebookId) {
        OpenNotebooks.ids += notebookId
        onDispose { OpenNotebooks.ids -= notebookId }
    }

    // If the current tool was hidden in Settings, switch to the first visible drawing tool.
    val visibleTools = settings.visibleTools
    LaunchedEffect(visibleTools) {
        if (tool.toolId() !in visibleTools) {
            visibleTools.firstNotNullOfOrNull { it.canvasTool() }?.let { tool = it }
        }
    }

    // Push toolbar choices into the canvas whenever any of them changes. (Keys make this re-run on
    // change; a plain SideEffect would miss changes made inside the toolbar's own composable scope.)
    LaunchedEffect(surface, tool, color, penSize, eraserMode, eraserSize, stylusOnly, selectMode, viewOnly) {
        ToolMemory.tool = tool
        ToolMemory.color = color
        ToolMemory.penSize = penSize
        ToolMemory.eraserMode = eraserMode
        ToolMemory.eraserSize = eraserSize
        ToolMemory.stylusOnly = stylusOnly
        ToolMemory.selectMode = selectMode
        app.settings.saveToolChoices(ToolMemory.toJson())
        surface.tool = tool
        surface.eraserMode = eraserMode
        surface.eraserSize = eraserSize
        surface.stylusOnly = stylusOnly
        surface.selectMode = selectMode
        surface.viewOnly = viewOnly
        // A selection only lives while the lasso tool is active.
        if (tool != Tool.LASSO) surface.clearSelection()
        surface.brush = Brushes.create(tool, color.toArgb(), penSize)
    }

    // Pen colours follow the paper under the middle of the screen: light inks on dark paper.
    val palette = viewportTick.let { inkPaletteFor(surface.currentPaperArgb()) }
    LaunchedEffect(palette) { color = color.inPalette(palette) }

    // Where the floating bars are, so pages are laid out next to them, not under them.
    val position = settings.toolbarPosition
    val chrome = when {
        viewOnly -> ChromeDp(top = BarSpan)
        position == ToolbarPosition.TOP -> ChromeDp(top = BarSpan)
        position == ToolbarPosition.BOTTOM -> ChromeDp(top = BarSpan, bottom = BarSpan)
        position == ToolbarPosition.LEFT -> ChromeDp(left = BarSpan, top = BarSpan)
        else -> ChromeDp(top = BarSpan, right = BarSpan)
    }
    LaunchedEffect(surface, chrome) {
        with(density) { surface.setChromeInsets(chrome.left.toPx(), chrome.top.toPx(), chrome.right.toPx(), chrome.bottom.toPx()) }
    }
    LaunchedEffect(surface, darkUi) { (surface as? PagedCanvasView)?.darkDesk = darkUi }
    LaunchedEffect(surface, zoomLocked) { surface.zoomLocked = zoomLocked }
    LaunchedEffect(scrollTick, chipMenuOpen) {
        if (scrollTick == 0) return@LaunchedEffect
        chipVisible = true
        if (!chipMenuOpen) {
            delay(CHIP_VISIBLE_MS)
            chipVisible = false
        }
    }

    // Insert image: Android's photo picker (no storage permission needed).
    val pickImage = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        scope.launch {
            val imported = withContext(DiskDispatcher) {
                runCatching {
                    app.notebookStore.importImage(notebookId, ImageDecoder.createSource(context.contentResolver, uri))
                }.getOrNull()
            }
            if (imported == null) {
                Toast.makeText(context, "Couldn't open that picture", Toast.LENGTH_SHORT).show()
                return@launch
            }
            // Fit into 60% of the visible area, at most its natural size (1 px ≈ 0.5 pt).
            val (cx, cy, vw, vh) = surface.visibleCenterAndSize().toList()
            val natural = imported.widthPx * 0.5f
            val aspect = imported.heightPx.toFloat() / imported.widthPx
            var w = min(natural, vw * 0.6f)
            if (w * aspect > vh * 0.6f) w = vh * 0.6f / aspect
            tool = Tool.LASSO // so the new picture is selected and can be moved/resized right away
            surface.insertElement(ImageElement(newId(), 0f, 0f, w, w * aspect, 0f, imported.name), cx, cy)
        }
    }

    val toolbarState = ToolbarState(
        tool = tool, onTool = { tool = it },
        color = color, onColor = { color = it }, palette = palette,
        penSize = penSize, onPenSize = { penSize = it },
        eraserMode = eraserMode, onEraserMode = { eraserMode = it },
        eraserSize = eraserSize, onEraserSize = { eraserSize = it },
        selectMode = selectMode, onSelectMode = { selectMode = it },
        canPaste = selectionTick.let { !InkClipboard.isEmpty() },
        onPaste = surface::paste,
        canUndo = canUndo, canRedo = canRedo,
        onUndo = surface::undo, onRedo = surface::redo,
        onInsertImage = { pickImage.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)) },
    )
    val layoutMenu: @Composable () -> Unit = {
        when (surface) {
            is PagedCanvasView -> PageMenu(surface, viewportTick, onExportPdf = { showExport = true }, onEditTemplate = { showTemplateEditor = true })
            is InfiniteCanvasView -> CanvasMenu(surface, onExportPdf = { showExport = true }, onEditTemplate = { showTemplateEditor = true })
        }
    }
    val rightCluster: @Composable () -> Unit = {
        RightCluster(
            viewOnly = viewOnly,
            onViewOnly = {
                viewOnly = it
                app.library.setViewOnly(notebookId, it)
            },
            layoutMenu = layoutMenu,
        )
    }
    val sideCluster: @Composable () -> Unit = {
        SideCluster(
            onBack = onClose,
            viewOnly = viewOnly,
            stylusOnly = stylusOnly, onStylusOnly = { stylusOnly = it },
            onPages = if (surface is PagedCanvasView) ({ showPageManager = true }) else null,
            onSettings = onOpenSettings,
            notebookId = notebookId,
            onOpenNotebook = { if (it != notebookId) onOpenNotebook(it) },
        )
    }

    Box(Modifier.fillMaxSize()) {
        AndroidView(factory = { surface }, modifier = Modifier.fillMaxSize())

        if (!loaded) {
            CircularProgressIndicator(Modifier.align(Alignment.Center))
        }

        val edge = Modifier.padding(6.dp)
        if (viewOnly || position != ToolbarPosition.TOP) {
            Box(Modifier.align(Alignment.TopStart).then(edge)) { sideCluster() }
            Box(Modifier.align(Alignment.TopEnd).then(edge)) { rightCluster() }
        }
        if (!viewOnly) {
            when (position) {
                ToolbarPosition.TOP -> TopBars(
                    modifier = Modifier.fillMaxWidth().then(edge),
                    side = sideCluster,
                    toolbar = { Toolbar(toolbarState, visibleTools, vertical = false) },
                    right = rightCluster,
                )
                ToolbarPosition.BOTTOM -> Box(Modifier.align(Alignment.BottomCenter).then(edge)) {
                    Toolbar(toolbarState, visibleTools, vertical = false)
                }
                ToolbarPosition.LEFT -> Box(
                    Modifier.fillMaxSize().padding(start = 6.dp, top = BarSpan + 6.dp, bottom = 6.dp),
                    contentAlignment = Alignment.CenterStart,
                ) { Toolbar(toolbarState, visibleTools, vertical = true) }
                ToolbarPosition.RIGHT -> Box(
                    Modifier.fillMaxSize().padding(end = 6.dp, top = BarSpan + 6.dp, bottom = 6.dp),
                    contentAlignment = Alignment.CenterEnd,
                ) { Toolbar(toolbarState, visibleTools, vertical = true) }
            }
        }

        // Actions for the selection, floating next to it.
        val selectionRect = (selectionTick + viewportTick).let { surface.selectionScreenRect() }
        if (!viewOnly && tool == Tool.LASSO && selectionRect != null) {
            SelectionBarPlacement(selectionRect, chrome) {
                SelectionActionBar(
                    surface = surface,
                    colors = palette,
                    onRotate = { showRotate = true },
                    onScreenshot = { showScreenshot = true },
                )
            }
        }
        if (showRotate) {
            RotateDialog(onRotate = surface::rotateSelection, onDismiss = { showRotate = false })
        }
        if (showScreenshot) {
            ScreenshotDialog(surface, onDismiss = { showScreenshot = false })
        }
        if (showExport) {
            // Save first; the export reads from disk on the same thread, after this save.
            LaunchedEffect(Unit) { session.flush() }
            ExportPdfDialog(notebookId, title, kind, onDismiss = { showExport = false })
        }

        // "3 / 12 | 248%" in a corner the toolbar doesn't use; shown for 5 s after scrolling.
        if (loaded) {
            val corner = when {
                viewOnly -> Alignment.BottomStart
                position == ToolbarPosition.BOTTOM -> Alignment.TopEnd
                position == ToolbarPosition.LEFT -> Alignment.BottomEnd
                else -> Alignment.BottomStart
            }
            // At the top-right it sits below the right-hand cluster.
            val chipPadding = if (corner == Alignment.TopEnd) Modifier.padding(top = BarSpan + 6.dp, end = 12.dp) else Modifier.padding(12.dp)
            AnimatedVisibility(
                visible = chipVisible || chipMenuOpen,
                enter = fadeIn(),
                exit = fadeOut(),
                modifier = Modifier.align(corner).then(chipPadding),
            ) {
                val paged = surface as? PagedCanvasView
                viewportTick.let {
                    ViewportChip(
                        pageIndex = paged?.currentPageIndex(),
                        pageCount = paged?.pageCount() ?: 0,
                        zoomPercent = surface.zoomPercent(),
                        zoomLocked = zoomLocked,
                        onGoToPage = { paged?.goToPage(it) },
                        onZoom = surface::setZoomPercent,
                        onZoomToFitPage = surface::zoomToFitPage,
                        onZoomToFitContent = surface::zoomToFitContent,
                        onLockChange = { zoomLocked = it; scrollTick++ },
                        onMenuOpenChange = { chipMenuOpen = it },
                    )
                }
            }
        }

        if (showPageManager) {
            (surface as? PagedCanvasView)?.let { PageManagerPanel(it, onClose = { showPageManager = false }) }
        }

        if (showTemplateEditor) {
            when (surface) {
                is PagedCanvasView -> PageStyleEditor(
                    initial = surface.currentPageStyle(),
                    forCanvas = false,
                    pdfPage = surface.currentPageIsPdf(),
                    onApply = { style, all -> surface.applyStyle(style, all); viewportTick++ },
                    onClose = { showTemplateEditor = false },
                )
                is InfiniteCanvasView -> PageStyleEditor(
                    initial = surface.style,
                    forCanvas = true,
                    onApply = { style, _ -> surface.applyStyle(style); viewportTick++ },
                    onClose = { showTemplateEditor = false },
                )
            }
        }
    }
}

private const val CHIP_VISIBLE_MS = 5000L

/**
 * Places the side cluster at the far left, the right cluster at the far right and the toolbar
 * centred on the screen. When the screen is too narrow for that, the toolbar slides sideways so
 * nothing overlaps.
 */
@Composable
private fun TopBars(
    modifier: Modifier,
    side: @Composable () -> Unit,
    toolbar: @Composable () -> Unit,
    right: @Composable () -> Unit,
) {
    Layout(contents = listOf(side, toolbar, right), modifier = modifier) { (sideM, barM, rightM), constraints ->
        val loose = constraints.copy(minWidth = 0, minHeight = 0)
        val sideP = sideM.first().measure(loose)
        val rightP = rightM.first().measure(loose)
        val gap = 12.dp.roundToPx()
        val free = (constraints.maxWidth - sideP.width - rightP.width - 2 * gap).coerceAtLeast(0)
        val barP = barM.first().measure(loose.copy(maxWidth = free))
        val minX = sideP.width + gap
        val maxX = constraints.maxWidth - rightP.width - gap - barP.width
        val barX = ((constraints.maxWidth - barP.width) / 2).coerceAtMost(maxX).coerceAtLeast(minX)
        layout(constraints.maxWidth, maxOf(sideP.height, barP.height, rightP.height)) {
            sideP.place(0, 0)
            barP.place(barX, 0)
            rightP.place(constraints.maxWidth - rightP.width, 0)
        }
    }
}
