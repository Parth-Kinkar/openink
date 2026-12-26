package io.github.parthkinkar.openink.ui

import android.app.Activity
import android.graphics.ImageDecoder
import android.view.WindowManager
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.ime
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.KeyboardArrowLeft
import androidx.compose.material.icons.automirrored.outlined.KeyboardArrowRight
import androidx.compose.material.icons.outlined.KeyboardArrowDown
import androidx.compose.material.icons.outlined.KeyboardArrowUp
import io.github.parthkinkar.openink.canvas.TextFont
import io.github.parthkinkar.openink.canvas.LaserMode
import io.github.parthkinkar.openink.canvas.LineStyle
import io.github.parthkinkar.openink.canvas.LaserSettings
import io.github.parthkinkar.openink.canvas.StickyMeasure
import io.github.parthkinkar.openink.canvas.RulerKind
import io.github.parthkinkar.openink.canvas.Tables
import io.github.parthkinkar.openink.canvas.CellRange
import io.github.parthkinkar.openink.canvas.RulerState
import io.github.parthkinkar.openink.canvas.TriangleAngles
import io.github.parthkinkar.openink.model.StickyElement
import io.github.parthkinkar.openink.canvas.TextMeasure
import io.github.parthkinkar.openink.model.ShapeKind
import io.github.parthkinkar.openink.model.TextElement
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.TextButton
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.zIndex
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.absoluteOffset
import androidx.compose.foundation.layout.size
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import io.github.parthkinkar.openink.OpeninkApp
import io.github.parthkinkar.openink.StylusButtons
import io.github.parthkinkar.openink.canvas.AssetCache
import io.github.parthkinkar.openink.canvas.Brushes
import io.github.parthkinkar.openink.canvas.EraserMode
import io.github.parthkinkar.openink.canvas.EraserSize
import io.github.parthkinkar.openink.canvas.InfiniteCanvasView
import io.github.parthkinkar.openink.canvas.InkClipboard
import io.github.parthkinkar.openink.canvas.InkSurfaceView
import io.github.parthkinkar.openink.canvas.PagedCanvasView
import io.github.parthkinkar.openink.canvas.PdfPageRenderer
import io.github.parthkinkar.openink.canvas.NightMode
import io.github.parthkinkar.openink.canvas.WidthKind
import io.github.parthkinkar.openink.canvas.WidthPresets
import io.github.parthkinkar.openink.canvas.SelectMode
import io.github.parthkinkar.openink.canvas.Tool
import io.github.parthkinkar.openink.model.ImageElement
import io.github.parthkinkar.openink.model.NotebookKind
import io.github.parthkinkar.openink.model.newId
import io.github.parthkinkar.openink.settings.AppSettings
import io.github.parthkinkar.openink.settings.TapAction
import io.github.parthkinkar.openink.settings.ToolId
import io.github.parthkinkar.openink.settings.ToolbarPosition
import io.github.parthkinkar.openink.storage.DiskDispatcher
import io.github.parthkinkar.openink.storage.ClipEntry
import io.github.parthkinkar.openink.sync.OpenNotebooks
import android.util.Log
import io.github.parthkinkar.openink.ai.TextFinder
import kotlin.coroutines.cancellation.CancellationException
import androidx.compose.runtime.key
import kotlinx.coroutines.delay
import org.json.JSONArray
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
 * they survive an app restart. The tool itself isn't kept: every notebook opens with the pen.
 */
private object ToolMemory {
    /** The colour of the pen, highlighter and shapes tools, each its own. */
    var colors = mapOf(WidthKind.PEN to InkColors[0], WidthKind.HIGHLIGHTER to InkColors[4], WidthKind.SHAPE to InkColors[0])
    /** The width circles of the pen, highlighter and shapes tools. */
    var widths = WidthKind.entries.associateWith { WidthPresets(it.defaults) }
    var eraserMode = EraserMode.PARTIAL
    var eraserSize = EraserSize.MEDIUM
    var stylusOnly = false
    /** A pen was used, or the user chose about fingers: "Stylus only" no longer switches itself on. */
    var penSeen = false
    var selectMode = SelectMode.FREEHAND
    var shapeKind = ShapeKind.LINE
    var lineStyle = LineStyle.SOLID
    var textStyle = TextStyleChoice()
    var textColor: Color? = null
    var laser = LaserSettings()
    var sticky = StickyStyle()
    var table = TableStyle()
    var ruler = RulerState()
    /** The tool-settings bar is open (opened with the arrow at the end of the toolbar). */
    var optionsOpen = true
    private var loaded = false

    /** Reads the saved choices once per app start; unknown or missing values keep the defaults. */
    fun load(json: String) {
        if (loaded) return
        loaded = true
        val o = runCatching { JSONObject(json) }.getOrNull() ?: return
        fun <E : Enum<E>> pick(key: String, values: Array<E>, default: E) = values.firstOrNull { it.name == o.optString(key) } ?: default
        // Before 2.9.0 one colour covered all three tools.
        val oldColor = if (o.has("color")) Color(o.getInt("color")) else null
        val savedColors = o.optJSONObject("colors")
        colors = colors.mapValues { (kind, d) ->
            if (savedColors?.has(kind.name) == true) Color(savedColors.getInt(kind.name)) else oldColor ?: d
        }
        // Before widths were numbers, one choice of fine/medium/bold covered all three tools.
        val oldChoice = listOf("FINE", "MEDIUM", "BOLD").indexOf(o.optString("penSize")).takeIf { it >= 0 }
        widths = WidthKind.entries.associateWith { kind ->
            val saved = o.optJSONObject("widths")?.optJSONObject(kind.name)
            val list = saved?.optJSONArray("values")
            val values = kind.defaults.mapIndexed { i, d -> (list?.optDouble(i, d.toDouble())?.toFloat() ?: d).coerceIn(kind.min, kind.max) }
            WidthPresets(values, (saved?.optInt("selected", 1) ?: oldChoice ?: 1).coerceIn(0, values.lastIndex))
        }
        eraserMode = pick("eraserMode", EraserMode.entries.toTypedArray(), eraserMode)
        eraserSize = pick("eraserSize", EraserSize.entries.toTypedArray(), eraserSize)
        stylusOnly = o.optBoolean("stylusOnly", stylusOnly)
        penSeen = o.optBoolean("penSeen", penSeen)
        selectMode = pick("selectMode", SelectMode.entries.toTypedArray(), selectMode)
        shapeKind = pick("shapeKind", ShapeKind.entries.toTypedArray(), shapeKind)
        lineStyle = pick("lineStyle", LineStyle.entries.toTypedArray(), lineStyle)
        o.optJSONObject("text")?.let { t ->
            textStyle = TextStyleChoice(
                font = TextFont.of(t.optString("font")),
                size = t.optInt("size", DEFAULT_TEXT_SIZE),
                bold = t.optBoolean("bold"), italic = t.optBoolean("italic"),
                underline = t.optBoolean("underline"), strike = t.optBoolean("strike"),
                align = t.optString("align", "LEFT"),
                backgroundArgb = if (t.has("background")) t.getInt("background") else null,
            )
            if (t.has("color")) textColor = Color(t.getInt("color"))
        }
        o.optJSONObject("laser")?.let { l ->
            val d = LaserSettings()
            laser = LaserSettings(
                mode = LaserMode.entries.firstOrNull { it.name == l.optString("mode") } ?: d.mode,
                size = l.optInt("size", d.size).coerceIn(1, 5),
                colorArgb = l.optInt("color", d.colorArgb),
                trailSeconds = l.optDouble("trail", d.trailSeconds.toDouble()).toFloat().coerceIn(LaserSettings.TRAIL_MIN, LaserSettings.TRAIL_MAX),
                fadeDelaySeconds = l.optDouble("delay", d.fadeDelaySeconds.toDouble()).toFloat().coerceIn(LaserSettings.DELAY_MIN, LaserSettings.DELAY_MAX),
            )
        }
        o.optJSONObject("sticky")?.let { t ->
            val d = StickyStyle()
            val recent = t.optJSONArray("recent")?.let { a -> (0 until a.length()).map { a.getInt(it) } }?.takeIf { it.size == 3 }
            sticky = StickyStyle(
                fontSize = t.optInt("size", d.fontSize).coerceIn(8, 72),
                textArgb = t.optInt("text", d.textArgb), fillArgb = t.optInt("fill", d.fillArgb),
                bold = t.optBoolean("bold"), italic = t.optBoolean("italic"),
                underline = t.optBoolean("underline"), strike = t.optBoolean("strike"),
                align = t.optString("align", d.align), valign = t.optString("valign", d.valign),
                recentFills = recent ?: d.recentFills,
            )
        }
        o.optJSONObject("table")?.let { t ->
            val d = TableStyle()
            table = TableStyle(
                rows = t.optInt("rows", d.rows).coerceIn(1, TableStyle.MAX_COUNT), cols = t.optInt("cols", d.cols).coerceIn(1, TableStyle.MAX_COUNT),
                headerRow = t.optBoolean("headerRow", d.headerRow), headerColumn = t.optBoolean("headerColumn", d.headerColumn),
                borderWidth = t.optDouble("border", d.borderWidth.toDouble()).toFloat().coerceIn(0f, 6f),
                borderArgb = t.optInt("borderColor", d.borderArgb),
                fillArgb = if (t.has("fill")) t.getInt("fill") else null,
                textArgb = t.optInt("text", d.textArgb),
                fontSize = t.optDouble("size", d.fontSize.toDouble()).toFloat().coerceIn(6f, 72f),
                font = t.optString("font", d.font), bold = t.optBoolean("bold"), italic = t.optBoolean("italic"),
                underline = t.optBoolean("underline"), strike = t.optBoolean("strike"), align = t.optString("align", d.align),
            )
        }
        o.optJSONObject("ruler")?.let { r ->
            val d = RulerState()
            ruler = RulerState(
                on = r.optBoolean("on"),
                kind = RulerKind.entries.firstOrNull { it.name == r.optString("kind") } ?: d.kind,
                imperial = r.optBoolean("imperial"), fullCircle = r.optBoolean("fullCircle"),
                triangle = TriangleAngles.entries.firstOrNull { it.name == r.optString("triangle") } ?: d.triangle,
                fixedSize = r.optBoolean("fixedSize"),
                fx = r.optDouble("fx", d.fx.toDouble()).toFloat().coerceIn(0f, 1f),
                fy = r.optDouble("fy", d.fy.toDouble()).toFloat().coerceIn(0f, 1f),
                angle = r.optDouble("angle", 0.0).toFloat(),
                protractorDp = r.optDouble("protractor", d.protractorDp.toDouble()).toFloat(),
                triangleDp = r.optDouble("triangleSize", d.triangleDp.toDouble()).toFloat(),
            )
        }
        optionsOpen = o.optBoolean("optionsOpen", optionsOpen)
    }

    fun toJson(): String = JSONObject()
        .put("colors", JSONObject().apply { colors.forEach { (kind, c) -> put(kind.name, c.toArgb()) } })
        .put("widths", JSONObject().apply {
            widths.forEach { (kind, p) ->
                put(kind.name, JSONObject().put("values", JSONArray(p.values.map { it.toDouble() })).put("selected", p.selected))
            }
        })
        .put("eraserMode", eraserMode.name).put("eraserSize", eraserSize.name)
        .put("stylusOnly", stylusOnly).put("penSeen", penSeen).put("selectMode", selectMode.name)
        .put("shapeKind", shapeKind.name).put("lineStyle", lineStyle.name).put("optionsOpen", optionsOpen)
        .put("laser", JSONObject()
            .put("mode", laser.mode.name).put("size", laser.size).put("color", laser.colorArgb)
            .put("trail", laser.trailSeconds.toDouble()).put("delay", laser.fadeDelaySeconds.toDouble()))
        .put("sticky", JSONObject()
            .put("size", sticky.fontSize).put("text", sticky.textArgb).put("fill", sticky.fillArgb)
            .put("bold", sticky.bold).put("italic", sticky.italic).put("underline", sticky.underline).put("strike", sticky.strike)
            .put("align", sticky.align).put("valign", sticky.valign).put("recent", JSONArray(sticky.recentFills)))
        .put("table", JSONObject()
            .put("rows", table.rows).put("cols", table.cols).put("headerRow", table.headerRow).put("headerColumn", table.headerColumn)
            .put("border", table.borderWidth.toDouble()).put("borderColor", table.borderArgb).put("text", table.textArgb)
            .put("size", table.fontSize.toDouble()).put("font", table.font).put("bold", table.bold).put("italic", table.italic)
            .put("underline", table.underline).put("strike", table.strike).put("align", table.align)
            .apply { table.fillArgb?.let { put("fill", it) } })
        .put("ruler", JSONObject()
            .put("on", ruler.on).put("kind", ruler.kind.name).put("imperial", ruler.imperial)
            .put("fullCircle", ruler.fullCircle).put("triangle", ruler.triangle.name).put("fixedSize", ruler.fixedSize)
            .put("fx", ruler.fx.toDouble()).put("fy", ruler.fy.toDouble()).put("angle", ruler.angle.toDouble())
            .put("protractor", ruler.protractorDp.toDouble()).put("triangleSize", ruler.triangleDp.toDouble()))
        .put("text", JSONObject()
            .put("font", textStyle.font.name).put("size", textStyle.size)
            .put("bold", textStyle.bold).put("italic", textStyle.italic)
            .put("underline", textStyle.underline).put("strike", textStyle.strike)
            .put("align", textStyle.align)
            .apply { textStyle.backgroundArgb?.let { put("background", it) } }
            .apply { textColor?.let { put("color", it.toArgb()) } })
        .toString()
}

/** The toolbar's choices, shared by the (at most two) notebooks on screen. Opens with the pen. */
class EditorTools(saved: String) {
    init { ToolMemory.load(saved) }
    var tool by mutableStateOf(Tool.PEN)
    var colors by mutableStateOf(ToolMemory.colors)
    var widths by mutableStateOf(ToolMemory.widths)
    var eraserMode by mutableStateOf(ToolMemory.eraserMode)
    var eraserSize by mutableStateOf(ToolMemory.eraserSize)
    var stylusOnly by mutableStateOf(ToolMemory.stylusOnly)
    var selectMode by mutableStateOf(ToolMemory.selectMode)
    var shapeKind by mutableStateOf(ToolMemory.shapeKind)
    var lineStyle by mutableStateOf(ToolMemory.lineStyle)
    var textStyle by mutableStateOf(ToolMemory.textStyle)
    var textColor by mutableStateOf(ToolMemory.textColor ?: InkColors[0])
    var laser by mutableStateOf(ToolMemory.laser)
    var sticky by mutableStateOf(ToolMemory.sticky)
    var tableStyle by mutableStateOf(ToolMemory.table)
    /** The ruler (an add-on to every tool, kept between notebooks); [rulerBar]: the options bar shows its settings. */
    var ruler by mutableStateOf(ToolMemory.ruler)
    var rulerBar by mutableStateOf(true)
    var optionsOpen by mutableStateOf(ToolMemory.optionsOpen)
}

private fun Tool.toolId() = when (this) {
    Tool.PEN -> ToolId.PEN
    Tool.HIGHLIGHTER -> ToolId.HIGHLIGHTER
    Tool.ERASER -> ToolId.ERASER
    Tool.LASSO -> ToolId.LASSO
    Tool.SHAPE -> ToolId.SHAPE
    Tool.TEXT -> ToolId.TEXT
    Tool.LASER -> ToolId.LASER
    Tool.STICKY -> ToolId.STICKY
    Tool.TABLE -> ToolId.TABLE
    Tool.SPACE -> ToolId.SPACE
}

/** A tapped link badge: its page or tile, and where on the screen it was tapped. */
private class LinkTap(val key: String, val mark: io.github.parthkinkar.openink.model.LinkMarkElement, val x: Float, val y: Float)

@Composable
fun EditorScreen(
    notebookId: String,
    settings: AppSettings,
    /** Which side of a side-by-side view this is (or the only one), where it is, and the tools. */
    pane: EditorPane,
    onClose: () -> Unit,
    onOpenSettings: () -> Unit,
    /** Switch to another notebook (note picker). */
    onOpenNotebook: (String) -> Unit,
    /** Settings → AI models, over the notebook (to download a summary model). */
    onOpenAiModels: () -> Unit,
    onOpenHandwritingSettings: () -> Unit = onOpenSettings,
) {
    val context = LocalContext.current
    val app = context.applicationContext as OpeninkApp
    val meta = app.library.state.value.notebook(notebookId)
    val split = pane.state
    /** This is the notebook in use: it shows the bars. */
    val active = pane.active
    val area = pane.area
    val sideNotesOf = split.firstId.takeIf { pane.second && notebookId == split.notesId }
    // Side notes aren't in the library until something is written.
    val title = meta?.title ?: sideNotesOf?.let { app.library.state.value.notebook(it)?.title?.ifBlank { "Untitled" } + " - Notes" }.orEmpty()
    val kind = meta?.kind ?: NotebookKind.PAGES
    val scope = rememberCoroutineScope()
    val density = LocalDensity.current
    val darkUi = LocalDarkUi.current

    val session = remember(notebookId) {
        EditorSession(notebookId, app.notebookStore, app.library, app.appScope, sideNotesOf)
    }
    var loaded by remember(notebookId) { mutableStateOf(false) }

    // Every notebook (and canvas) opens with the pen; colours and sizes stay as they were.
    val tools = pane.tools
    var tool by tools::tool
    var colors by tools::colors
    val colorKind = when (tool) {
        Tool.HIGHLIGHTER -> WidthKind.HIGHLIGHTER
        Tool.SHAPE -> WidthKind.SHAPE
        else -> WidthKind.PEN
    }
    val color = colors.getValue(colorKind)
    var widths by tools::widths
    var eraserMode by tools::eraserMode
    var eraserSize by tools::eraserSize
    var stylusOnly by tools::stylusOnly
    var selectMode by tools::selectMode
    var shapeKind by tools::shapeKind
    var lineStyle by tools::lineStyle
    var textStyle by tools::textStyle
    var textColor by tools::textColor
    var laser by tools::laser
    var sticky by tools::sticky
    // Tables: new-table style, the cell being typed in, the selection's revision, the + menu.
    var tableStyle by tools::tableStyle
    var tableTyping by remember { mutableStateOf<TableTyping?>(null) }
    var tableValue by remember { mutableStateOf(TextFieldValue("")) }
    var tableTick by remember { mutableIntStateOf(0) }
    var tablePlusMenu by remember { mutableStateOf(false) }
    // The ruler (an add-on to every tool, kept between notebooks), its live angle while turning,
    // and whether the options bar shows the ruler's settings or the tool's.
    var ruler by tools::ruler
    var rulerAngle by remember { mutableFloatStateOf(ToolMemory.ruler.angle) }
    var rulerBar by tools::rulerBar
    // The sticky note being typed in on the page (null = none), and its text.
    var stickyEditing by remember { mutableStateOf<StickyEditing?>(null) }
    var stickyValue by remember { mutableStateOf(TextFieldValue("")) }
    var optionsOpen by tools::optionsOpen
    // The text box being typed into on the page (null = none), and its text.
    var textEditing by remember { mutableStateOf<TextEditing?>(null) }
    var textValue by remember { mutableStateOf(TextFieldValue("")) }
    var viewOnlyOn by remember(notebookId) { mutableStateOf(meta?.viewOnly ?: false) }
    // "Hide my notes": only the PDF shows, and nothing can be written meanwhile.
    var notesHidden by remember(notebookId) { mutableStateOf(false) }
    val viewOnly = viewOnlyOn || notesHidden
    var nightMode by remember(notebookId) { mutableStateOf(meta?.nightMode ?: sideNotesOf?.let { app.library.state.value.notebook(it)?.nightMode } ?: false) }
    // Bumped whenever the selection (or the ink clipboard) changes.
    var selectionTick by remember { mutableIntStateOf(0) }
    var showScreenshot by remember { mutableStateOf(false) }
    var showConvert by remember { mutableStateOf(false) }
    // To-do list: Make task (lasso), the Tasks panel, and a task's page to show once loaded.
    var makeTaskInk by remember { mutableStateOf<List<io.github.parthkinkar.openink.ai.PlacedStroke>?>(null) }
    var tasksPanel by remember(notebookId) { mutableStateOf(false) }
    var relatedPanel by remember(notebookId) { mutableStateOf(false) }
    /** The focus timer card under its chip / button. */
    var focusCard by remember { mutableStateOf(false) }
    val taskJump = remember(notebookId) { TaskJump.take(notebookId) }
    // Links to other notes: the page to show when opened through one, what the next link starts
    // from, the badge being changed, and the badge tapped (with the tap's screen point).
    val noteJump = remember(notebookId) { NoteJump.take(notebookId) }
    var linkAnchor by remember { mutableStateOf<InkSurfaceView.LinkAnchor?>(null) }
    var linkChange by remember { mutableStateOf<Pair<String, io.github.parthkinkar.openink.model.LinkMarkElement>?>(null) }
    var linkTap by remember { mutableStateOf<LinkTap?>(null) }
    /** AI panel (summarize / explain): null = closed, else where it was opened from. */
    var aiPanel by remember(notebookId) { mutableStateOf<AiPanelSource?>(null) }
    // Search inside the notebook; opened from the library's results, it starts on that match.
    val searchJump = remember(notebookId) { SearchJump.take(notebookId) }
    var searching by remember(notebookId) { mutableStateOf(searchJump != null) }
    // What the search bar starts with; a new number starts the bar afresh.
    var searchStart by remember(notebookId) { mutableStateOf(searchJump?.query.orEmpty() to searchJump?.hit) }
    var searchRun by remember(notebookId) { mutableIntStateOf(0) }
    var textTick by remember { mutableIntStateOf(0) }
    var showExport by remember { mutableStateOf(false) }
    /** Pages picked in the page manager for "Export" (null = no dialog). */
    var exportPageIds by remember { mutableStateOf<Set<String>?>(null) }
    var showTemplateEditor by remember { mutableStateOf(false) }
    var showPageManager by remember { mutableStateOf(false) }
    // Cropping a picture: the canvas shows the crop frame, the editor its buttons.
    var cropping by remember { mutableStateOf(false) }
    var zoomLocked by remember(notebookId) { mutableStateOf(false) }
    // The page/zoom chip appears when the user scrolls or zooms, and hides 5 s later.
    var scrollTick by remember { mutableIntStateOf(0) }
    var chipVisible by remember { mutableStateOf(false) }
    var chipMenuOpen by remember { mutableStateOf(false) }
    var canUndo by remember { mutableStateOf(false) }
    var canRedo by remember { mutableStateOf(false) }
    // Bumped on every pan/zoom/layout change, so the status chip re-reads page number and zoom.
    var viewportTick by remember { mutableIntStateOf(0) }
    // The pen's button or eraser end is erasing: the toolbar lights up the eraser meanwhile.
    var penErasing by remember { mutableStateOf(false) }

    val surface: InkSurfaceView = remember(notebookId) {
        val view = when (kind) {
            NotebookKind.PAGES -> PagedCanvasView(context)
            NotebookKind.CANVAS -> InfiniteCanvasView(context)
        }
        view.apply {
            // Undo/redo can change the paper (template), so the pen palette re-checks it too.
            onHistoryChanged = { u, r -> canUndo = u; canRedo = r; viewportTick++ }
            onRegionModified = session::regionModified
            onStructureChanged = { session.structureChanged(); if (!pane.second) split.pagesChanged() }
            onViewportChanged = { viewportTick++; if (!pane.second) split.follow() }
            onTouched = { stylus -> split.touched(pane.second, stylus) }
            onSelectionChanged = { selectionTick++ }
            onUserScroll = { scrollTick++ }
            onPenErasing = { penErasing = it }
            onCropChanged = { cropping = it }
            // Pictures decode in the background; redraw when each one is ready.
            assets = AssetCache(app.notebookStore.assetsDir(notebookId)) { refresh() }
            if (this is PagedCanvasView) {
                assetsDir = app.notebookStore.assetsDir(notebookId)
                pdfPages = PdfPageRenderer(app.notebookStore.assetsDir(notebookId)) {
                    refresh()
                    viewportTick++ // a page may turn out dark: the pen's colours follow it
                }
            }
            session.surface = this
        }
    }
    // The canvas sits in the editor's view group, in this pane's part of the screen.
    DisposableEffect(surface) {
        pane.host.addView(surface, android.widget.FrameLayout.LayoutParams(area.rect.width, area.rect.height).apply { leftMargin = area.rect.left; topMargin = area.rect.top })
        onDispose { pane.host.removeView(surface); split.closed(pane.second, surface) }
    }
    LaunchedEffect(surface, area.rect) {
        surface.layoutParams = (surface.layoutParams as android.widget.FrameLayout.LayoutParams).apply {
            width = area.rect.width; height = area.rect.height; leftMargin = area.rect.left; topMargin = area.rect.top
        }
    }

    // ---- Selecting text with a long press -------------------------------------------------------
    val textFinder = remember(notebookId) { TextFinder(app.ai, app.notebookStore) }
    // A web or mail link of an imported PDF was tapped: asks before opening it.
    var pdfLink by remember { mutableStateOf<String?>(null) }

    // Audio recordings: strokes written while this notebook records note when; a tap on a word of the
    // recording being played goes to its moment.
    val recordings = remember(notebookId) { RecordingsState() }
    val recordingNow by app.recordings.live.collectAsState()
    SideEffect {
        surface.recordClock = { app.recordings.live.value?.takeIf { it.notebookId == notebookId }?.mark() }
        surface.onPlayedTap = { ms -> app.recordings.seek(io.github.parthkinkar.openink.audio.InkPlayback.startFor(ms)); app.recordings.play() }
    }
    DisposableEffect(notebookId) {
        onDispose { if (app.recordings.player.value?.notebookId == notebookId) app.recordings.closePlayer() }
    }
    // Set further down (paste needs the clipboard state); a long press with no words under it offers to paste.
    val offerPasteHook = remember { java.util.concurrent.atomic.AtomicReference<() -> Boolean> { false } }
    SideEffect {
        surface.onTextSelectionChanged = { textTick++ }
        surface.onLongPressText = { snapshot, x, y, slack ->
            val offerPasteNow = offerPasteHook.get()
            scope.launch {
                val found = runCatching { textFinder.find(notebookId, snapshot, x, y, slack) }
                    .onFailure { if (it is CancellationException) throw it; Log.w("OpeninkAi", "Couldn't find text", it) }
                    .getOrNull()
                if (found != null) {
                    surface.showTextSelection(found.first, found.second)
                } else if (!viewOnly && offerPasteNow()) {
                    // No words there: offer to paste instead.
                } else if (!app.settings.state.value.handwritingOn && snapshot.strokes.isNotEmpty()) {
                    Toast.makeText(context, "To select handwriting, switch on recognition in Settings", Toast.LENGTH_SHORT).show()
                }
            }
        }
    }

    // ---- Text boxes typed right on the page ----------------------------------------------------
    val keyboard = LocalSoftwareKeyboardController.current

    /** Ends typing: saves the box (an emptied box is removed), as one undo step. */
    fun commitText() {
        val ed = textEditing ?: return
        textEditing = null
        surface.editingElementId = null
        keyboard?.hide()
        val text = textValue.text.trimEnd()
        val typed = ed.element.copy(text = text)
        // Keep the top edge where it is; the height follows the text.
        val h = TextMeasure.height(typed)
        val shift = (h - typed.height) / 2
        val a = Math.toRadians(typed.rotation.toDouble())
        val doc = typed.copy(height = h, cx = typed.cx - shift * kotlin.math.sin(a).toFloat(), cy = typed.cy + shift * kotlin.math.cos(a).toFloat())
        val key = ed.regionKey
        if (ed.original != null && key != null) {
            val (ox, oy) = surface.regionOrigin(key) ?: return
            val updated = if (text.isBlank()) null else doc.copy(cx = doc.cx - ox, cy = doc.cy - oy)
            if (updated != ed.original) surface.replaceObject(key, ed.original, updated)
        } else if (text.isNotBlank()) {
            surface.addObject(doc)
        }
    }

    fun startNewText(tapLeft: Float, top: Float, width: Float?) {
        val w = width ?: TextMeasure.DEFAULT_WIDTH
        // A tapped box (default width) near the right edge moves left so it starts fully on screen.
        val (cx, _, visibleW) = surface.visibleCenterAndSize().toList()
        val visibleRight = cx + visibleW / 2 - 8f
        val left = if (width == null && tapLeft + w > visibleRight) maxOf(visibleRight - w, cx - visibleW / 2) else tapLeft
        val blank = textStyle.applyTo(TextElement(newId(), 0f, 0f, w, 0f, 0f, "", DEFAULT_TEXT_SIZE.toFloat(), textColor.toArgb()))
        val h = TextMeasure.height(blank)
        textValue = TextFieldValue("")
        textEditing = TextEditing(blank.copy(cx = left + w / 2, cy = top + h / 2, height = h), null, null)
    }

    fun editExistingText(key: String, e: TextElement) {
        val (ox, oy) = surface.regionOrigin(key) ?: return
        textValue = TextFieldValue(e.text, TextRange(e.text.length))
        textStyle = TextStyleChoice.of(e)
        textColor = Color(e.colorArgb)
        textEditing = TextEditing(e.copy(cx = e.cx + ox, cy = e.cy + oy), key, e)
        surface.editingElementId = e.id
    }

    // ---- Sticky notes, typed right on the page ---------------------------------------------------

    /** Ends typing in a sticky note: saves it (an empty note stays: it's a coloured square to write on). One undo step. */
    fun commitSticky() {
        val ed = stickyEditing ?: return
        stickyEditing = null
        surface.editingElementId = null
        keyboard?.hide()
        val typed = ed.element.copy(text = stickyValue.text.trimEnd())
        // Keep the top edge where it is; the note grows (or shrinks back) with its text.
        val h = StickyMeasure.height(typed)
        val shift = (h - typed.height) / 2
        val a = Math.toRadians(typed.rotation.toDouble())
        val doc = typed.copy(height = h, cx = typed.cx - shift * kotlin.math.sin(a).toFloat(), cy = typed.cy + shift * kotlin.math.cos(a).toFloat())
        val key = ed.regionKey
        if (ed.original != null && key != null) {
            val (ox, oy) = surface.regionOrigin(key) ?: return
            val updated = doc.copy(cx = doc.cx - ox, cy = doc.cy - oy)
            if (updated != ed.original) surface.replaceObject(key, ed.original, updated)
        } else {
            surface.addObject(doc)
        }
    }

    fun startNewSticky(tapLeft: Float, top: Float, width: Float?, height: Float?) {
        val w = width ?: StickyMeasure.DEFAULT_SIZE
        val h = height ?: StickyMeasure.DEFAULT_SIZE
        // A tapped note near the right edge moves left so it starts fully on screen.
        val (cx, _, visibleW) = surface.visibleCenterAndSize().toList()
        val visibleRight = cx + visibleW / 2 - 8f
        val left = if (width == null && tapLeft + w > visibleRight) maxOf(visibleRight - w, cx - visibleW / 2) else tapLeft
        val blank = sticky.applyTo(StickyElement(newId(), left + w / 2, top + h / 2, w, h, 0f, "", 0f, 0, 0, baseHeight = h))
        stickyValue = TextFieldValue("")
        stickyEditing = StickyEditing(blank, null, null)
    }

    fun editExistingSticky(key: String, e: StickyElement) {
        val (ox, oy) = surface.regionOrigin(key) ?: return
        stickyValue = TextFieldValue(e.text, TextRange(e.text.length))
        sticky = sticky.from(e)
        stickyEditing = StickyEditing(e.copy(cx = e.cx + ox, cy = e.cy + oy), key, e)
        surface.editingElementId = e.id
    }

    SideEffect {
        surface.onStickyBox = { left, top, w, h, existing, key ->
            val current = stickyEditing
            if (current == null || existing?.id != current.element.id) { // tapping the note being typed in: keep typing
                val wasTyping = current != null
                commitSticky()
                when {
                    existing != null && key != null && existing.folded -> surface.toggleSticky(key, existing)
                    existing != null && key != null -> editExistingSticky(key, existing)
                    w != null -> startNewSticky(left, top, w, h)
                    !wasTyping -> startNewSticky(left, top, null, null) // a tap away from the note only finishes typing
                }
            }
        }
    }

    // Fingers move, turn, resize or put away the ruler on the canvas.
    SideEffect {
        surface.onRulerChanged = { ruler = it }
        surface.onRulerTurning = { rulerAngle = it }
        surface.rulerDark = darkUi
    }

    // ---- Tables ------------------------------------------------------------------------------------

    /** Saves the cell being typed in (the row grows if the text needs it). One undo step. */
    fun commitTableTyping() {
        val ed = tableTyping ?: return
        tableTyping = null
        keyboard?.hide()
        val text = tableValue.text.trimEnd()
        surface.updateTable(ed.regionKey, ed.tableId) { t ->
            if (ed.row >= t.rows || ed.col >= t.cols || t.cell(ed.row, ed.col).text == text) t
            else Tables.fitRows(Tables.updateCells(t, CellRange(ed.row, ed.col, ed.row, ed.col)) { it.copy(text = text) })
        }
    }

    /** Puts a new table (the tool's style) with its top-left at a point, or filling a dragged box. */
    fun createTable(left: Float, top: Float, width: Float?, height: Float?) {
        commitTableTyping()
        val base = tableStyle.make(newId())
        val w = width?.coerceAtLeast(Tables.MIN_SIZE * tableStyle.cols) ?: base.width
        val h = height?.coerceAtLeast(Tables.MIN_SIZE * tableStyle.rows) ?: base.height
        // A tapped table near the right edge moves left so it starts on screen.
        val (cx, _, visibleW) = surface.visibleCenterAndSize().toList()
        val visibleRight = cx + visibleW / 2 - 8f
        val x = if (width == null && left + w > visibleRight) maxOf(visibleRight - w, cx - visibleW / 2) else left
        surface.addTable(base.copy(cx = x + w / 2, cy = top + h / 2, width = w, height = h))
    }

    SideEffect {
        surface.onTableSelectionChanged = { tableTick++ }
        surface.onTableCreate = { l, t, w, h -> createTable(l, t, w, h) }
        surface.onTableCellTap = { key, t, r, c ->
            commitTableTyping()
            val text = t.cell(r, c).text
            tableValue = TextFieldValue(text, TextRange(text.length))
            tableTyping = TableTyping(key, t.id, r, c)
        }
        surface.onTablePlus = { commitTableTyping(); tablePlusMenu = true }
    }
    // Typing ends when the table is put down or another one is picked.
    LaunchedEffect(tableTick) {
        val ed = tableTyping ?: return@LaunchedEffect
        if (surface.selectedTable()?.second?.id != ed.tableId || surface.tableCellRange() != null) commitTableTyping()
    }

    /** Finishes typing in a text box, a sticky note or a table cell. */
    fun commitTyping() { commitText(); commitSticky(); commitTableTyping() }
    fun hideNotes(hide: Boolean) { commitTyping(); notesHidden = hide }
    val hideNotesNow by rememberUpdatedState(::hideNotes)

    // Eraser tool: the pen (or the highlighter, if that came before the eraser) returns when the
    // pen or finger lifts, if that's switched on in Settings.
    var toolBeforeEraser by remember { mutableStateOf(Tool.PEN) }
    LaunchedEffect(tool) { if (tool == Tool.PEN || tool == Tool.HIGHLIGHTER) toolBeforeEraser = tool }
    SideEffect {
        surface.onEraserLifted = {
            val back = toolBeforeEraser.takeIf { it.toolId() in settings.visibleTools }
                ?: Tool.PEN.takeIf { it.toolId() in settings.visibleTools }
            if (settings.eraserBackToPen && tool == Tool.ERASER && back != null) tool = back
        }
    }

    // The tool used before the current one (for the "Last tool" tap).
    var currentTool by remember { mutableStateOf(tool) }
    var lastTool by remember { mutableStateOf(tool) }
    LaunchedEffect(tool) { if (tool != currentTool) { lastTool = currentTool; currentTool = tool } }
    /** Eraser ⇄ the pen (or highlighter) used before it. */
    fun flipEraser(visible: List<ToolId>) {
        if (tool == Tool.ERASER) {
            val back = toolBeforeEraser.takeIf { it.toolId() in visible }
                ?: Tool.PEN.takeIf { it.toolId() in visible }
            if (back != null) tool = back
        } else if (ToolId.ERASER in visible) {
            tool = Tool.ERASER
        }
    }
    SideEffect {
        surface.fingerTapsOn = settings.fingerTaps && (settings.twoFingerTap != TapAction.NONE || settings.threeFingerTap != TapAction.NONE)
        surface.onFingersTapped = { fingers ->
            val action = if (fingers == 2) settings.twoFingerTap else settings.threeFingerTap
            // View-only: nothing that edits or picks a tool.
            if (!viewOnly || action == TapAction.NIGHT) when (action) {
                TapAction.UNDO -> { commitTyping(); surface.undo() }
                TapAction.REDO -> { commitTyping(); surface.redo() }
                TapAction.LAST_TOOL -> { commitTyping(); if (lastTool.toolId() in settings.visibleTools) tool = lastTool }
                TapAction.ERASER -> { commitTyping(); flipEraser(settings.visibleTools) }
                TapAction.NIGHT -> { nightMode = !nightMode; app.library.setNightMode(notebookId, nightMode) }
                TapAction.NONE -> {}
            }
        }
    }

    // Double click on the pen's side button: eraser ⇄ the pen (or highlighter) used before it.
    if (!pane.second) DisposableEffect(Unit) {
        StylusButtons.listening = true
        onDispose { StylusButtons.listening = false }
    }
    val currentSettings by rememberUpdatedState(settings)
    val listening by rememberUpdatedState(active && !viewOnly)
    LaunchedEffect(Unit) {
        StylusButtons.doubleClicks.collect {
            if (listening) flipEraser(currentSettings.visibleTools)
        }
    }

    // The canvas reports taps and drags of the text tool.
    SideEffect {
        surface.onTextBox = { left, top, width, existing, key ->
            val current = textEditing
            if (current == null || existing?.id != current.element.id) { // tapping the box being typed in: keep typing
                val wasTyping = current != null
                commitText()
                when {
                    existing != null && key != null -> editExistingText(key, existing)
                    width != null -> startNewText(left, top, width)
                    !wasTyping -> startNewText(left, top, null) // a tap away from a box only finishes typing
                }
            }
        }
    }
    val commitTextNow by rememberUpdatedState(::commitTyping)
    // Finish typing when switching tools, going view-only, or leaving.
    LaunchedEffect(tool, viewOnly) { if (tool != Tool.TEXT || viewOnly) commitText() }
    LaunchedEffect(tool, viewOnly) { if (tool != Tool.STICKY || viewOnly) commitSticky() }
    LaunchedEffect(tool, viewOnly) { surface.clearTextSelection() }
    // The other notebook is in use now: what was going on here is finished.
    LaunchedEffect(active) {
        if (active) return@LaunchedEffect
        commitTyping()
        tablePlusMenu = false
        surface.clearSelection()
        surface.clearPrintedArea()
        surface.clearTextSelection()
        surface.clearTableSelection()
    }

    val viewOnlyNow by rememberUpdatedState(viewOnly)
    LaunchedEffect(notebookId) {
        if (meta != null) app.settings.noteOpened(notebookId)
        val saved = withContext(DiskDispatcher) { app.viewStates.get(notebookId) }
        session.load()
        if (saved != null) {
            zoomLocked = saved.zoomLocked
            // Reopen where the notebook was left, unless a search result says where to go.
            if (searchJump == null && taskJump == null && noteJump?.pageId == null && noteJump?.pageIndex == null) surface.restoreView(saved)
        }
        loaded = true
        split.loaded(pane.second, OpenPane(notebookId, surface, session::flush, { !viewOnlyNow }, { notesHidden }, { hideNotesNow(it) }))
        noteJump?.let { j -> if (j.pageId != null || j.pageIndex != null) surface.post { showPlace(surface, j.pageId, j.pageIndex, j.y) } }
        taskJump?.regionKey?.let { key -> surface.post { surface.showTaskPlace(key, taskJump.markId) } }
    }

    /** Remembers the position, zoom and zoom lock (this tablet only), for reopening the notebook. */
    fun saveView() {
        if (!loaded || app.library.state.value.notebook(notebookId) == null) return // still the opening view, not where the user left it (or empty side notes)
        val view = surface.currentView(zoomLocked) ?: return
        app.appScope.launch(DiskDispatcher) { app.viewStates.put(notebookId, view) }
    }
    val saveViewNow by rememberUpdatedState(::saveView)

    /**
     * After editing: page numbers of this notebook's tasks, and ticks that were deleted (the task
     * stays, unlinked from the tick) or moved to another page. Read from the saved files.
     */
    fun checkTaskLinks() {
        app.tasks.refreshPageNumbers(notebookId) { surface.regionNumber(it) }
        val marks = app.tasks.state.value.ofNotebook(notebookId).mapNotNull { it.link?.markId }.toSet()
        if (marks.isEmpty()) return
        app.appScope.launch(DiskDispatcher) {
            val where = app.notebookStore.findElements(notebookId, marks)
            withContext(kotlinx.coroutines.Dispatchers.Main) { app.tasks.checkMarks(notebookId, where) }
        }
    }
    val checkTaskLinksNow by rememberUpdatedState(::checkTaskLinks)

    // Ticks on the page follow the to-do list (ticked here, in the Tasks panel or on another device).
    LaunchedEffect(surface) {
        app.tasks.state.collect { surface.refreshMarks() }
    }
    SideEffect {
        surface.onTaskMarkTap = { _, mark ->
            val t = app.tasks.state.value.task(mark.taskId)
            if (t == null) Toast.makeText(context, "This task was deleted", Toast.LENGTH_SHORT).show()
            else {
                app.tasks.setDone(t.id, !t.done)
                if (!t.done && t.repeat != io.github.parthkinkar.openink.model.TaskRepeat.NONE) {
                    app.tasks.state.value.task(t.id)?.dueDate?.let { Toast.makeText(context, "Next: " + io.github.parthkinkar.openink.tasks.TaskFormat.day(it), Toast.LENGTH_SHORT).show() }
                }
            }
        }
    }

    // ---- Links to other notes --------------------------------------------------------------------

    SideEffect { surface.onLinkMarkTap = { key, mark, x, y -> linkTap = LinkTap(key, mark, x, y) } }

    /** Opens a linked or related note, leaving a way back here. */
    fun followNote(id: String, pageId: String?, pageIndex: Int?, y: Float? = null) {
        if (app.library.state.value.notebook(id) == null) return
        commitTyping()
        if (split.showElsewhere(pane.second, id, pageId, pageIndex, y)) return // it's open beside this one
        val here = (surface as? PagedCanvasView)?.currentPageIndex()
        val label = "Back to ${title.ifEmpty { "the last note" }}" + if (here != null) " · p. ${here + 1}" else ""
        if (id == notebookId) {
            val key = pageId ?: pageIndex?.let { (surface as? PagedCanvasView)?.pageList()?.getOrNull(it)?.id } ?: return
            NoteJump.push(NoteJump.Back(notebookId, label, here, surface.currentView(zoomLocked), notebookId))
            showPlace(surface, key, null, y)
        } else {
            NoteJump.push(NoteJump.Back(notebookId, label, here, null, id))
            NoteJump.open(NoteJump.Target(id, pageId, pageIndex, y))
            onOpenNotebook(id)
        }
    }

    /** The page of this notebook a link inside its PDF leads to, or -1. */
    fun pageOfLink(link: io.github.parthkinkar.openink.canvas.PdfLink) = (surface as? PagedCanvasView)?.pageOfPdf(link.asset, link.page) ?: -1

    SideEffect {
        surface.penOpensLinks = settings.penOpensLinks
        surface.isLinkAllowed = { l -> l.uri == null || io.github.parthkinkar.openink.ai.Links.key(l.uri) !in app.settings.state.value.ignoredLinks }
        surface.pdfLinkName = { l ->
            when {
                l.uri != null -> l.uri.removePrefix("mailto:").removePrefix("https://").removePrefix("http://")
                else -> pageOfLink(l).takeIf { it >= 0 }?.let { "Page ${it + 1}" }
            }
        }
        surface.onPdfLinkTap = { l ->
            val canvas = surface as? PagedCanvasView
            if (l.uri != null) pdfLink = l.uri
            else if (canvas != null) {
                val to = pageOfLink(l)
                if (to < 0) Toast.makeText(context, "That page isn't in this notebook any more", Toast.LENGTH_SHORT).show()
                else {
                    commitTyping()
                    val here = canvas.currentPageIndex()
                    NoteJump.push(NoteJump.Back(notebookId, "Back to p. ${here + 1}", here, canvas.currentView(zoomLocked), notebookId))
                    canvas.showPlaceOnPage(to, l.y)
                }
            }
        }
    }

    /** Back to where a link was followed from: that notebook reopens where it was left. */
    fun jumpBack(back: NoteJump.Back) {
        commitTyping()
        NoteJump.pop()
        if (back.notebookId == notebookId) back.view?.let(surface::restoreView) else onOpenNotebook(back.notebookId)
    }

    /** Finishes the text box being typed in and picks a note to link it to. */
    fun linkTextBox() {
        val ed = textEditing ?: return
        if (textValue.text.isBlank()) { Toast.makeText(context, "Type something to link first", Toast.LENGTH_SHORT).show(); return }
        val typed = ed.element.copy(text = textValue.text.trimEnd())
        val top = typed.cy - typed.height / 2
        val left = typed.cx - typed.width / 2
        val area = android.graphics.RectF(left, top, left + TextMeasure.textRight(typed), top + TextMeasure.height(typed))
        commitText()
        linkAnchor = InkSurfaceView.LinkAnchor(area, (typed.fontSize * 1.1f).coerceIn(13f, 20f))
    }

    // Save when the app goes to the background, and when this screen closes.
    val lifecycleOwner = LocalLifecycleOwner.current
    DisposableEffect(lifecycleOwner, session) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_STOP) { commitTextNow(); session.flush(); saveViewNow(); app.recordings.pause() }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose {
            lifecycleOwner.lifecycle.removeObserver(observer)
            commitTextNow()
            session.flush()
            saveViewNow()
            checkTaskLinksNow()
        }
    }

    if (!pane.second) BackHandler(onBack = onClose)
    // Registered after the one above, so while typing, Back finishes the text box instead of leaving.
    BackHandler(enabled = textEditing != null) { commitText() }
    BackHandler(enabled = stickyEditing != null) { commitSticky() }
    BackHandler(enabled = tableTyping != null) { commitTableTyping() }
    LaunchedEffect(tool, viewOnly) { if (tool != Tool.TABLE || viewOnly) { commitTableTyping(); tablePlusMenu = false } }
    BackHandler(enabled = cropping) { surface.endCrop(commit = false) }
    // Close the PDF files and free their bitmaps when the notebook closes.
    DisposableEffect(surface) {
        onDispose { (surface as? PagedCanvasView)?.pdfPages?.close() }
    }
    // Drive sync leaves a notebook alone while it's open here.
    DisposableEffect(notebookId) {
        OpenNotebooks.ids += notebookId
        onDispose {
            OpenNotebooks.ids -= notebookId
            app.ai.requestIndex() // read what was written
            app.notesFolder.request(io.github.parthkinkar.openink.folder.NotesFolderManager.CLOSE_DELAY_MS)
        }
    }

    // "Keep the screen awake" (Settings): the tablet doesn't dim or lock while a notebook is open.
    // FLAG_KEEP_SCREEN_ON is a window flag, needs no permission, and only counts while we're visible.
    if (!pane.second) DisposableEffect(settings.keepScreenOn) {
        val window = (context as? Activity)?.window
        if (settings.keepScreenOn) window?.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        onDispose { window?.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON) }
    }

    // If the current tool was hidden in Settings, switch to the first visible drawing tool.
    val visibleTools = settings.visibleTools
    LaunchedEffect(visibleTools) {
        if (tool.toolId() !in visibleTools) {
            visibleTools.firstNotNullOfOrNull { it.canvasTool() }?.let { tool = it }
        }
    }

    // Pen colours follow the paper under the middle of the screen: light inks on dark paper.
    // Both palettes are the user's (they can be edited with the pencil beside the swatches).
    val palettes = LocalPalettes.current
    val paletteId = viewportTick.let { inkPaletteIdFor(surface.currentPaperDark()) }
    val palette = palettes.colors(paletteId)
    val light = palettes.colors(PaletteId.INK_LIGHT)
    val dark = palettes.colors(PaletteId.INK_DARK)
    // Two notebooks can have different paper: the toolbar's colours follow the one in use, and each
    // canvas gets the colours that suit its own.
    LaunchedEffect(paletteId, active) {
        if (!active) return@LaunchedEffect
        colors = colors.mapValues { (_, c) -> c.inPalette(light, dark, palette) }
        textColor = textColor.inPalette(light, dark, palette)
    }
    val paneColors = colors.mapValues { (_, c) -> c.inPalette(light, dark, palette) }

    // Push toolbar choices into the canvas whenever any of them changes. (Keys make this re-run on
    // change; a plain SideEffect would miss changes made inside the toolbar's own composable scope.)
    LaunchedEffect(surface, active, tool, colors, paneColors, settings.penPressure, widths, eraserMode, eraserSize, stylusOnly, selectMode, viewOnly, shapeKind, lineStyle, textStyle, textColor, optionsOpen, laser, sticky, ruler, tableStyle) {
        if (active) {
            ToolMemory.colors = colors
            ToolMemory.widths = widths
            ToolMemory.eraserMode = eraserMode
            ToolMemory.eraserSize = eraserSize
            ToolMemory.stylusOnly = stylusOnly
            ToolMemory.selectMode = selectMode
            ToolMemory.shapeKind = shapeKind
            ToolMemory.lineStyle = lineStyle
            ToolMemory.textStyle = textStyle
            ToolMemory.textColor = textColor
            ToolMemory.optionsOpen = optionsOpen
            ToolMemory.laser = laser
            ToolMemory.sticky = sticky
            ToolMemory.ruler = ruler
            ToolMemory.table = tableStyle
            app.settings.saveToolChoices(ToolMemory.toJson())
        }
        surface.tool = tool
        surface.eraserMode = eraserMode
        surface.eraserSize = eraserSize
        surface.stylusOnly = stylusOnly
        surface.selectMode = selectMode
        surface.viewOnly = viewOnly
        surface.shapeKind = shapeKind
        surface.laser = laser
        surface.ruler = if (active) ruler else ruler.copy(on = false)
        rulerAngle = ruler.angle
        surface.shapeColorArgb = paneColors.getValue(WidthKind.SHAPE).toArgb()
        surface.shapeWidthPt = widths.getValue(WidthKind.SHAPE).current
        // A selection only lives while the lasso tool is active.
        if (tool != Tool.LASSO) surface.clearSelection()
        val widthKind = if (tool == Tool.HIGHLIGHTER) WidthKind.HIGHLIGHTER else WidthKind.PEN
        surface.brush = Brushes.create(tool, paneColors.getValue(colorKind).toArgb(), widths.getValue(widthKind).current, lineStyle, settings.penPressure)
    }

    // The first time a pen comes near the page, fingers stop drawing, so a resting hand leaves no marks.
    SideEffect {
        surface.onPenSeen = {
            if (!ToolMemory.penSeen && !viewOnly) {
                ToolMemory.penSeen = true
                if (!stylusOnly) {
                    stylusOnly = true
                    surface.stylusOnly = true
                    Toast.makeText(context, "Stylus only is on: fingers scroll, only the pen draws. Change it with the hand button.", Toast.LENGTH_LONG).show()
                }
                app.settings.saveToolChoices(ToolMemory.also { it.stylusOnly = stylusOnly }.toJson())
            }
        }
    }

    // Night mode darkens light paper only, so colour swatches follow the paper on screen too.
    val nightShown = viewportTick.let { nightMode && !surface.currentPaperDark() }
    LaunchedEffect(surface, nightMode, settings.nightInvertPictures, settings.nightBlackPaper) {
        session.nightMode = nightMode
        surface.setNight(nightMode, settings.nightInvertPictures, settings.nightBlackPaper)
        viewportTick++ // what's being typed changes its colours too
    }

    // Where the floating bars are, so pages are laid out next to them, not under them.
    val position = settings.toolbarPosition
    val chrome = when {
        viewOnly -> ChromeDp(top = BarSpan)
        position == ToolbarPosition.TOP -> ChromeDp(top = BarSpan)
        position == ToolbarPosition.BOTTOM -> ChromeDp(top = BarSpan, bottom = BarSpan)
        position == ToolbarPosition.LEFT -> ChromeDp(left = BarSpan, top = BarSpan)
        else -> ChromeDp(top = BarSpan, right = BarSpan)
    }.let { c ->
        // Only the bars along the screen edges this pane touches.
        ChromeDp(c.left.takeIf { area.atLeft } ?: 0.dp, c.top.takeIf { area.atTop } ?: 0.dp, c.right.takeIf { area.atRight } ?: 0.dp, c.bottom.takeIf { area.atBottom } ?: 0.dp)
    }
    LaunchedEffect(surface, chrome) {
        with(density) { surface.setChromeInsets(chrome.left.toPx(), chrome.top.toPx(), chrome.right.toPx(), chrome.bottom.toPx()) }
    }
    // Around the pages: the same colour as the library's background.
    val deskColor = MaterialTheme.colorScheme.surfaceContainerLow.toArgb()
    LaunchedEffect(surface, darkUi, deskColor, nightMode) {
        (surface as? PagedCanvasView)?.apply {
            // A light desk around dark pages would glare, so night mode darkens it in light app mode too.
            darkDesk = darkUi || nightMode
            deskArgb = if (nightMode && !darkUi) NightMode.DESK else deskColor
        }
    }
    LaunchedEffect(surface, notesHidden) { surface.notesHidden = notesHidden }

    // ---- Send to notes ---------------------------------------------------------------------------

    val hasPdf = viewportTick.let { (surface as? PagedCanvasView)?.hasPdf() == true }
    // To what's beside this notebook; with nothing there yet, PDFs open their side notes for it.
    val canSend = if (pane.second) !split.sideNotes else split.split.open || hasPdf
    LaunchedEffect(surface, canSend, tool, viewOnly) {
        surface.offersPrinted = canSend && tool == Tool.LASSO && !viewOnly
        if (!surface.offersPrinted) surface.clearPrintedArea()
    }
    fun sourceAt(regionKey: String?) =
        if (surface is PagedCanvasView && regionKey != null) io.github.parthkinkar.openink.model.PageSource(notebookId, regionKey, surface.regionNumber(regionKey) ?: 1)
        else io.github.parthkinkar.openink.model.PageSource(notebookId, "", 1)
    fun sendSelection() {
        val job = surface.sendJob() ?: return
        (surface as? PagedCanvasView)?.keepPage(job.regionKey)
        split.send(SplitState.Sending(pane.second, sourceAt(job.regionKey), job.y) { to -> job.toNote(app, notebookId, to) })
        surface.clearSelection()
        surface.clearPrintedArea()
    }
    fun sendText() {
        val text = surface.selectedText()?.takeIf { it.isNotBlank() } ?: return
        val key = surface.textSelectionRegionKey()
        val y = key?.let { k -> surface.textSelectionDocBounds()?.let { it.top - (surface.regionOrigin(k)?.second ?: 0f) } }
        split.send(SplitState.Sending(pane.second, sourceAt(key), y) { io.github.parthkinkar.openink.canvas.SentNote.Text(text) })
        surface.clearTextSelection()
    }
    /** The split-screen button: side notes open the PDF they belong to, with the notes beside it. */
    fun toggleSplit() {
        commitTyping()
        val of = meta?.notesOf?.takeIf { !pane.second && app.library.state.value.notebook(it) != null }
        when {
            split.split.open -> split.close()
            of != null -> {
                val other = notebookId.takeIf { app.library.state.value.notesOf(of)?.id != it }
                app.splitStates.put(of, app.splitStates.get(of).copy(open = true, other = other))
                app.appScope.launch(DiskDispatcher) { app.splitStates.save() }
                onOpenNotebook(of)
            }
            else -> split.showBeside(split.split.other)
        }
    }

    LaunchedEffect(surface, zoomLocked) { surface.zoomLocked = zoomLocked }
    LaunchedEffect(surface, settings.scribbleToErase) { surface.scribbleToErase = settings.scribbleToErase }
    LaunchedEffect(surface, settings.straightHighlighter, settings.holdToStraighten, settings.penSmoothing) {
        surface.straightHighlighter = settings.straightHighlighter
        surface.holdToStraighten = settings.holdToStraighten
        surface.penSmoothing = settings.penSmoothing
    }
    LaunchedEffect(scrollTick, chipMenuOpen) {
        if (scrollTick == 0) return@LaunchedEffect
        chipVisible = true
        if (!chipMenuOpen) {
            delay(CHIP_VISIBLE_MS)
            chipVisible = false
        }
    }

    /** A picture object for an imported image: within 60% of the visible area, at most its natural size (1 px ≈ 0.5 pt). */
    fun pictureElement(imported: io.github.parthkinkar.openink.storage.NotebookStore.ImportedImage): ImageElement {
        val (_, _, vw, vh) = surface.visibleCenterAndSize().toList()
        val natural = imported.widthPx * 0.5f
        val aspect = imported.heightPx.toFloat() / imported.widthPx
        var w = min(natural, vw * 0.6f)
        if (w * aspect > vh * 0.6f) w = vh * 0.6f / aspect
        return ImageElement(newId(), 0f, 0f, w, w * aspect, 0f, imported.name)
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
            val (cx, cy) = surface.visibleCenterAndSize().toList()
            tool = Tool.LASSO // so the new picture is selected and can be moved/resized right away
            surface.insertElement(pictureElement(imported), cx, cy)
        }
    }

    // ---- Clipboard: the panel, and long press to paste or select ----------------------------------

    val clipEntries by app.clipboard.entries.collectAsState()
    // What the canvas copies goes into the clipboard panel too (with copies of its pictures).
    SideEffect {
        surface.onCopied = {
            val strokes = InkClipboard.strokes
            val elements = InkClipboard.elements
            val dir = InkClipboard.assetDir
            val w = InkClipboard.width
            val h = InkClipboard.height
            app.appScope.launch(DiskDispatcher) { app.clipboard.add(strokes, elements, dir, w, h) }
        }
    }

    // Long press selects or pastes with the lasso just for that: the tool comes back when the
    // selection goes away. Null = not borrowed.
    var lassoReturn by remember { mutableStateOf<Tool?>(null) }
    LaunchedEffect(tool) { if (tool != Tool.LASSO) lassoReturn = null }
    LaunchedEffect(selectionTick) {
        val back = lassoReturn
        if (back != null && tool == Tool.LASSO && !surface.hasSelection()) { lassoReturn = null; tool = back }
    }
    /** Runs [select] (which selects something) with the lasso, borrowed if another tool is in use. */
    fun withLasso(select: () -> Unit) {
        commitTyping()
        if (tool != Tool.LASSO && lassoReturn == null) lassoReturn = tool
        surface.tool = Tool.LASSO
        select()
        tool = Tool.LASSO
    }

    /** Pastes a clipboard-panel entry in the middle of the screen, selected. */
    fun pasteEntry(entry: ClipEntry, at: Pair<Float, Float>?) {
        scope.launch {
            val content = withContext(DiskDispatcher) { app.clipboard.read(entry.id) }
            if (content == null) { Toast.makeText(context, "Couldn't read that copy", Toast.LENGTH_SHORT).show(); return@launch }
            InkClipboard.set(content.strokes, content.elements, content.assetDir, content.width, content.height, copiedAt = entry.time)
            withLasso { if (at != null) surface.pasteAt(at.first, at.second) else surface.paste() }
        }
    }

    // The "Paste" bubble after a long press on empty paper: where, and what it would paste.
    var pasteOffer by remember { mutableStateOf<Pair<FloatArray, PasteSource>?>(null) }
    fun offerPaste(): Boolean {
        val source = findPasteSource(context, clipEntries) ?: return false
        pasteOffer = surface.lastLongPress.copyOf() to source
        return true
    }
    fun doPaste(where: FloatArray, source: PasteSource) {
        val docX = where[2]
        val docY = where[3]
        when (source) {
            is PasteSource.Ink -> if (!InkClipboard.isEmpty()) withLasso { surface.pasteAt(docX, docY) } else source.entry?.let { pasteEntry(it, docX to docY) }
            PasteSource.Picture -> scope.launch {
                val cm = context.getSystemService(android.content.ClipboardManager::class.java)
                val uri = runCatching { cm.primaryClip?.getItemAt(0)?.uri }.getOrNull()
                val imported = uri?.let {
                    withContext(DiskDispatcher) {
                        runCatching { app.notebookStore.importImage(notebookId, ImageDecoder.createSource(context.contentResolver, it)) }.getOrNull()
                    }
                }
                if (imported == null) { Toast.makeText(context, "Couldn't paste that picture", Toast.LENGTH_SHORT).show(); return@launch }
                withLasso { surface.insertElement(pictureElement(imported), docX, docY) }
            }
            PasteSource.Text -> {
                val cm = context.getSystemService(android.content.ClipboardManager::class.java)
                val text = runCatching { cm.primaryClip?.getItemAt(0)?.coerceToText(context)?.toString() }.getOrNull()?.trim()
                if (text.isNullOrEmpty()) { Toast.makeText(context, "Nothing to paste", Toast.LENGTH_SHORT).show(); return }
                val w = TextMeasure.DEFAULT_WIDTH
                withLasso { surface.insertTextBox(text, docX - w / 2, docY, w, DEFAULT_TEXT_SIZE.toFloat()) }
            }
        }
    }
    SideEffect {
        offerPasteHook.set(::offerPaste)
        surface.onLongPressObject = { key, e -> withLasso { surface.selectObject(key, e) } }
        surface.onLongPressEmpty = { if (!offerPaste()) Toast.makeText(context, "Nothing to paste", Toast.LENGTH_SHORT).show() }
    }

    val toolbarState = ToolbarState(
        tool = tool, onTool = { tool = it }, penErasing = penErasing,
        color = color, onColor = { colors = colors + (colorKind to it) }, palette = palette, paletteId = paletteId,
        widths = widths, onWidths = { kind, p -> widths = widths + (kind to p) },
        lineStyle = lineStyle, onLineStyle = { lineStyle = it },
        night = nightShown,
        eraserMode = eraserMode, onEraserMode = { eraserMode = it },
        eraserSize = eraserSize, onEraserSize = { eraserSize = it },
        scribbleToErase = settings.scribbleToErase, onScribbleToErase = app.settings::setScribbleToErase,
        penPressure = settings.penPressure, onPenPressure = app.settings::setPenPressure,
        straightHighlighter = settings.straightHighlighter, onStraightHighlighter = app.settings::setStraightHighlighter,
        holdToStraighten = settings.holdToStraighten, onHoldToStraighten = app.settings::setHoldToStraighten,
        penSmoothing = settings.penSmoothing, onPenSmoothing = app.settings::setPenSmoothing,
        eraserBackToPen = settings.eraserBackToPen, onEraserBackToPen = app.settings::setEraserBackToPen,
        clearLabel = if (surface is InfiniteCanvasView) "Clear canvas" else "Clear current page",
        onClear = {
            commitTyping()
            when (surface) {
                is PagedCanvasView -> surface.clearCurrentPage()
                is InfiniteCanvasView -> surface.clearAll()
            }
        },
        selectMode = selectMode, onSelectMode = { selectMode = it },
        shapeKind = shapeKind, onShapeKind = { shapeKind = it },
        textStyle = textStyle,
        onTextStyle = { s -> textStyle = s; textEditing = textEditing?.let { it.copy(element = s.applyTo(it.element)) } },
        onTextChecklist = if (textEditing == null) null else ({
            val t = io.github.parthkinkar.openink.tasks.Checklist.toggle(textValue.text)
            textValue = TextFieldValue(t, androidx.compose.ui.text.TextRange(t.length))
        }),
        textChecklist = textValue.text.lines().filter { it.isNotBlank() }.let { it.isNotEmpty() && it.all(io.github.parthkinkar.openink.tasks.Checklist::isItem) } && textEditing != null,
        onTextLink = if (textEditing == null) null else ::linkTextBox,
        textColor = textColor,
        laser = laser, onLaser = { laser = it },
        sticky = sticky,
        ruler = ruler, onRuler = { ruler = it }, rulerAngle = rulerAngle,
        rulerBar = rulerBar, onRulerBar = { rulerBar = it },
        clipEntries = clipEntries, clipThumb = { app.clipboard.thumbFile(it.id) },
        onClipPaste = { pasteEntry(it, null) },
        onClipDelete = { e -> app.appScope.launch(DiskDispatcher) { app.clipboard.delete(e.id) } },
        onClipClear = { app.appScope.launch(DiskDispatcher) { app.clipboard.clear() } },
        tableStyle = tableStyle, onTableStyle = { tableStyle = it },
        onInsertTable = {
            val (cx, cy) = surface.visibleCenterAndSize().toList()
            val t = tableStyle.make("size")
            createTable(cx - t.width / 2, cy - t.height / 2, null, null)
        },
        onSticky = { s -> sticky = s; stickyEditing = stickyEditing?.let { it.copy(element = s.applyTo(it.element)) } },
        onTextColor = { c -> textColor = c; textEditing = textEditing?.let { it.copy(element = it.element.copy(colorArgb = c.toArgb())) } },
        optionsOpen = optionsOpen, onToggleOptions = { optionsOpen = !optionsOpen },
        canPaste = selectionTick.let { !InkClipboard.isEmpty() },
        onPaste = surface::paste,
        canUndo = canUndo, canRedo = canRedo,
        onUndo = { commitTyping(); surface.undo() }, onRedo = { commitTyping(); surface.redo() },
        onInsertImage = { pickImage.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)) },
        canPasteImage = {
            val cm = context.getSystemService(android.content.ClipboardManager::class.java)
            val desc = runCatching { if (cm.hasPrimaryClip()) cm.primaryClipDescription else null }.getOrNull()
            desc != null && (0 until desc.mimeTypeCount).any { desc.getMimeType(it).startsWith("image/") }
        },
        onPasteImage = {
            val (cx, cy) = surface.visibleCenterAndSize().toList()
            doPaste(floatArrayOf(0f, 0f, cx, cy), PasteSource.Picture)
        },
    )
    var pageConfirm by remember(notebookId) { mutableStateOf<PageConfirm?>(null) }
    pageConfirm?.let { PageConfirmDialog(surface, it) { pageConfirm = null } }
    // Narrow screens (portrait): the clusters fold into a panel button each, so they and the
    // toolbar fit in one row.
    val compactClusters = LocalConfiguration.current.screenWidthDp < 1100
    val rightCluster: @Composable () -> Unit = {
      FocusScope { focus ->
       Box {
        RightCluster(
            viewOnly = viewOnly,
            onViewOnly = {
                viewOnlyOn = it
                notesHidden = false
                app.library.setViewOnly(notebookId, it)
            },
            night = nightMode,
            onNight = {
                nightMode = it
                app.library.setNightMode(notebookId, it)
            },
            onExport = { showExport = true },
            pageActions = { close -> PageActions(surface, viewportTick, close, onTemplate = { showTemplateEditor = true }, onConfirm = { commitTyping(); pageConfirm = it }) },
            compact = compactClusters,
            record = RecordButtonUi(recordingNow, recordings.open) { commitTyping(); recordings.open = !recordings.open },
            tasksOpen = tasksPanel,
            onTasks = { commitTyping(); tasksPanel = !tasksPanel; if (tasksPanel) { relatedPanel = false; aiPanel = null } },
            relatedOpen = relatedPanel,
            onRelated = { commitTyping(); relatedPanel = !relatedPanel; if (relatedPanel) { tasksPanel = false; aiPanel = null } },
            focus = focus,
            focusOpen = focusCard,
            splitOpen = split.split.open,
            onSplit = ::toggleSplit,
            // From the notes beside a PDF it hides what's written on the PDF.
            notesHidden = if (hasPdf) notesHidden else split.pdfSide?.notesHidden?.invoke() == true,
            onNotesHidden = if (hasPdf) ::hideNotes else split.pdfSide?.hideNotes,
            onFocus = { commitTyping(); focusCard = !focusCard },
        )
        FocusCardPopup(focusCard, { focusCard = false }, focus)
        RecordingsCard(recordings, notebookId, viewOnly)
       }
      }
    }
    val sideCluster: @Composable () -> Unit = {
        SideCluster(
            onBack = onClose,
            viewOnly = viewOnly,
            stylusOnly = stylusOnly, onStylusOnly = { ToolMemory.penSeen = true; stylusOnly = it },
            onPages = if (surface is PagedCanvasView) ({ showPageManager = true }) else null,
            onSettings = onOpenSettings,
            onSearch = {
                commitTyping()
                searching = !searching
                if (searching) { searchStart = "" to null; searchRun++ } else surface.setSearchHighlights(emptyList(), 0, scroll = false)
            },
            onSummarize = {
                commitTyping()
                aiPanel = if (aiPanel == null) AiPanelSource.Notebook else null
            },
            notebookId = notebookId,
            onOpenNotebook = { if (it != notebookId) { commitTyping(); onOpenNotebook(it) } },
            compact = compactClusters,
            pagesLabel = (surface as? PagedCanvasView)?.let { p -> viewportTick.let { "${p.currentPageIndex() + 1} / ${p.pageCount()} pages" } },
        )
    }

    // The notebook in use is on top, so its bars can reach over the other one.
    Box(Modifier.fillMaxSize().zIndex(if (active) 1f else 0f)) {
      // Everything placed by the page: in this pane's part of the screen (the canvas is under it).
      Box(
          Modifier.absoluteOffset { area.rect.topLeft }
              .size(with(density) { area.rect.width.toDp() }, with(density) { area.rect.height.toDp() })
              .clipToBounds()
              .then(if (active && !pane.single) Modifier.border(1.5.dp, Oi.colors.primary.copy(alpha = 0.55f)) else Modifier),
      ) {
        if (!loaded) {
            CircularProgressIndicator(Modifier.align(Alignment.Center))
        }

        // Actions for the selection, floating next to it.
        val selectionRect = (selectionTick + viewportTick).let { surface.selectionScreenRect() }
        if (!viewOnly && tool == Tool.LASSO && selectionRect != null) {
            SelectionBarPlacement(selectionRect, chrome) {
                SelectionActionBar(
                    surface = surface,
                    revision = selectionTick,
                    colors = palette,
                    night = nightShown,
                    onScreenshot = { showScreenshot = true },
                    onConvert = { showConvert = true },
                    onSummarize = { aiPanel = AiPanelSource.Lasso; tasksPanel = false; relatedPanel = false },
                    onMakeTask = { makeTaskInk = surface.selectedInk() },
                    onLinkToNote = { linkAnchor = surface.selectionLinkAnchor() },
                    onSend = if (canSend) ::sendSelection else null,
                    onTable = surface.selectionTable()?.let { (key, t) ->
                        {
                            // From the lasso to the table's own selection (rows, columns, cells).
                            surface.clearSelection()
                            surface.tool = Tool.TABLE
                            tool = Tool.TABLE
                            surface.selectTable(key, t.id)
                        }
                    },
                )
            }
        }
        val printed = (selectionTick + viewportTick).let { if (surface.offersPrinted) surface.printedAreaScreenRect() else null }
        if (printed != null) SelectionBarPlacement(printed, chrome) { SendPrintedBar(::sendSelection) }
        if (showScreenshot) {
            ScreenshotDialog(surface, onDismiss = { showScreenshot = false })
        }
        if (showConvert) {
            ConvertDialog(surface, onDismiss = { showConvert = false })
        }
        makeTaskInk?.let { ink ->
            MakeTaskDialog(ink, onDismiss = { makeTaskInk = null }, onAdd = { title, listId, due ->
                makeTaskInk = null
                val task = app.tasks.add(title, due?.toEpochDay(), null, listId)
                val placed = surface.addTaskMarkForSelection(task.id)
                if (placed != null) app.tasks.update(task.id) {
                    it.copy(link = io.github.parthkinkar.openink.model.TaskLink(notebookId, placed.first, placed.second, surface.regionNumber(placed.first) ?: 0))
                }
                Toast.makeText(context, "Task added", Toast.LENGTH_SHORT).show()
            })
        }
        // Side panels start under the clusters (and the settings bar), where those reach over this pane.
        val panelTop = if (!area.atTop) 6.dp else BarSpan + if (position == ToolbarPosition.TOP && optionsOpen && !viewOnly) BarSpan else 6.dp
        if (tasksPanel && !searching) {
            EditorTasksPanel(
                notebookId = notebookId,
                notebookTitle = title,
                currentRegion = { surface.centerRegionKey() },
                regionNumber = { surface.regionNumber(it) },
                onJump = { l -> l.regionKey?.let { surface.showTaskPlace(it, l.markId) } },
                onOpenOther = { l ->
                    if (app.library.state.value.notebook(l.notebookId) != null) {
                        commitTyping()
                        TaskJump.pending = l
                        onOpenNotebook(l.notebookId)
                    }
                },
                onClose = { tasksPanel = false },
                modifier = Modifier
                    .align(if (position == ToolbarPosition.RIGHT && !viewOnly) Alignment.TopStart else Alignment.TopEnd)
                    .padding(
                        top = panelTop,
                        bottom = chrome.bottom + 6.dp,
                        start = 6.dp, end = 6.dp,
                    ),
            )
        }
        if (relatedPanel && !tasksPanel && !searching) {
            RelatedNotesPanelWired(
                notebookId = notebookId,
                title = title,
                viewOnly = viewOnly,
                save = { session.flush() },
                onOpenNote = { id, page -> followNote(id, null, page) },
                onLink = { id, page ->
                    surface.addLinkMarkToPage(id, page)
                    Toast.makeText(context, "Link added at the top of this page", Toast.LENGTH_SHORT).show()
                },
                onOpenSettingsHandwriting = { relatedPanel = false; onOpenHandwritingSettings() },
                onShowInGraph = { commitTyping(); GraphMemory.focusNext = notebookId; onClose() },
                onClose = { relatedPanel = false },
                modifier = Modifier
                    .align(if (position == ToolbarPosition.RIGHT && !viewOnly) Alignment.TopStart else Alignment.TopEnd)
                    .padding(
                        top = panelTop,
                        bottom = chrome.bottom + 6.dp,
                        start = 6.dp, end = 6.dp,
                    ),
            )
        }
        aiPanel?.takeIf { !tasksPanel && !relatedPanel }?.let { source ->
            // A side panel under the top clusters, on the side away from a toolbar on the right.
            key(source) {
                SummaryPanel(
                    surface = surface,
                    notebookId = notebookId,
                    notebookTitle = title,
                    source = source,
                    viewOnly = viewOnly,
                    save = session::flush,
                    onOpenAiModels = onOpenAiModels,
                    onTextBoxAdded = { tool = Tool.LASSO },
                    onClose = { aiPanel = null },
                    modifier = Modifier
                        .align(if (position == ToolbarPosition.RIGHT && !viewOnly) Alignment.TopStart else Alignment.TopEnd)
                        .padding(
                            top = panelTop,
                            bottom = chrome.bottom + 6.dp,
                            start = 6.dp, end = 6.dp,
                        ),
                )
            }
        }
        if (searching && loaded) {
            fun close() {
                searching = false
                surface.setSearchHighlights(emptyList(), 0, scroll = false)
            }
            BackHandler { close() }
            key(searchRun) { NotebookSearchBar(
                surface, notebookId, searchStart.first, searchStart.second,
                save = session::flush,
                onClose = ::close,
                // Under the top-right cluster (below the settings bar when that is open); left of a toolbar on the right edge.
                modifier = Modifier.align(Alignment.TopEnd)
                    .padding(top = if (!area.atTop) 12.dp else if (position == ToolbarPosition.TOP && optionsOpen && !viewOnly) 124.dp else 72.dp, end = if (position == ToolbarPosition.RIGHT && !viewOnly) 110.dp else 12.dp),
            ) }
        }
        // Actions for text selected with a long press.
        val textRect = (textTick + viewportTick).let { surface.textSelectionScreenRect() }
        if (textRect != null) {
            BackHandler { surface.clearTextSelection() }
            SelectionBarPlacement(textRect, chrome) {
                TextSelectionBar(surface, canHighlight = !viewOnly, revision = textTick, onSearch = { words ->
                    searchStart = words to null
                    searchRun++
                    searching = true
                }, onSend = if (canSend) ::sendText else null, onExplain = {
                    val text = surface.selectedText()
                    val region = surface.textSelectionRegionKey()
                    if (!text.isNullOrBlank() && region != null) {
                        aiPanel = AiPanelSource.Text(text, region, surface.textSelectionDocBounds())
                        surface.clearTextSelection()
                    }
                })
            }
        }
        if (showExport) {
            // Save first; the export reads from disk on the same thread, after this save.
            LaunchedEffect(Unit) { split.saveAll() }
            // The page on screen, for PNG's "This page" choice (null on the canvas).
            val currentPageId = remember { (surface as? PagedCanvasView)?.let { p -> p.pageIdAt(p.currentPageIndex())?.takeIf { !p.isDraft(it) } } }
            ExportDialog(notebookId, title, kind, onDismiss = { showExport = false }, currentPageId = currentPageId)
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

        // The recording being played: at the bottom, above a toolbar there (and the zoom chip in portrait).
        if (loaded) RecordingPlayerBar(
            surface, notebookId,
            Modifier.align(Alignment.BottomCenter).padding(
                start = 12.dp, end = 12.dp,
                bottom = when {
                    position == ToolbarPosition.BOTTOM && !viewOnly -> BarSpan * (if (optionsOpen) 2 else 1) + 14.dp
                    compactClusters -> 60.dp
                    else -> 12.dp
                },
            ),
        )

        // The text box being typed into, right on the page (above the canvas, below the bars).
        textEditing?.let { ed ->
            TextEditOverlay(surface, ed, textValue, { v ->
                // Enter in a checklist starts the next checkbox line.
                textValue = io.github.parthkinkar.openink.tasks.Checklist.continueOnEnter(textValue.text, v.text, v.selection.start)
                    ?.let { (t, cur) -> TextFieldValue(t, androidx.compose.ui.text.TextRange(cur)) } ?: v
            }, viewportTick)
            // Keep it above the on-screen keyboard.
            val imeBottom = WindowInsets.ime.getBottom(density)
            LaunchedEffect(imeBottom, ed.element.id) {
                if (imeBottom <= 0) return@LaunchedEffect
                val boxBottom = surface.screenY(ed.element.cy + ed.element.height / 2) + 48 * density.density
                val visibleBottom = surface.height - (imeBottom - area.below).coerceAtLeast(0)
                if (boxBottom > visibleBottom) surface.scrollByScreen(boxBottom - visibleBottom)
            }
        }

        pdfLink?.let { LinkDialog(it, onDismiss = { pdfLink = null }, onOpened = { pdfLink = null }) }
        if (linkAnchor != null || linkChange != null) {
            val change = linkChange
            val anchor = linkAnchor
            LinkPicker(
                fromNotebookId = notebookId,
                fromPageId = change?.first?.takeIf { surface is PagedCanvasView } ?: anchor?.let { surface.pageAt(it.area.centerX(), it.area.centerY()) },
                onDismiss = { linkAnchor = null; linkChange = null },
                onPick = { id, page ->
                    linkAnchor = null; linkChange = null
                    if (change != null) surface.replaceObject(change.first, change.second, change.second.copy(targetNotebookId = id, targetPageId = page, targetY = null))
                    else if (anchor != null) surface.addLinkMark(anchor, id, page)
                },
            )
        }
        linkTap?.let { tap ->
            rememberLinkTarget(tap.mark.id, tap.mark.targetNotebookId, tap.mark.targetPageId)?.let { target ->
                LinkPopoverPlacement(tap.x, tap.y, onDismiss = { linkTap = null }) {
                    LinkBadgePopover(
                        state = target,
                        viewOnly = viewOnly,
                        actions = OnPageLinkPopoverActions(
                            onOpen = { followNote(tap.mark.targetNotebookId, tap.mark.targetPageId, null, tap.mark.targetY) },
                            onChange = { linkChange = tap.key to tap.mark },
                            onRemove = { surface.replaceObject(tap.key, tap.mark, null) },
                        ),
                        onDismiss = { linkTap = null },
                        thumbnail = app.library.state.value.notebook(tap.mark.targetNotebookId)?.let { notebookThumbnail(it) },
                    )
                }
            }
        }
        NoteJump.back(notebookId)?.let { back ->
            if (loaded) BackJumpPill(
                jump = BackJumpUi(back.notebookId, back.label, back.page),
                onJumpBack = { jumpBack(back) },
                onDismiss = { NoteJump.dismiss(notebookId) },
                modifier = Modifier
                    .align(Alignment.BottomStart)
                    .padding(start = 12.dp, bottom = chrome.bottom + 58.dp),
            )
        }
        // What's beside: which notes, page link, add page, swap, close. Away from the page/zoom chip.
        if (pane.second && loaded) {
            val left = position == ToolbarPosition.LEFT && !viewOnly
            SplitPill(
                split, title, surface, viewOnly, narrow = with(density) { area.rect.width.toDp() } < 520.dp, beside = area.atTop && area.atBottom,
                modifier = Modifier.align(if (left) Alignment.BottomStart else Alignment.BottomEnd).padding(start = 8.dp, end = 8.dp + chrome.right, bottom = 8.dp + chrome.bottom),
            )
        }
        if (notesHidden && loaded) NotesHiddenPill({ notesHidden = false }, Modifier.align(Alignment.BottomCenter).padding(bottom = 12.dp))
        pasteOffer?.let { (where, source) ->
            val thumb = (source as? PasteSource.Ink)?.entry?.let { app.clipboard.thumbFile(it.id) }
            PasteBubble(where[0], where[1], source, thumb, onPaste = { pasteOffer = null; doPaste(where, source) }, onDismiss = { pasteOffer = null })
        }

        // A selected table: its bar (or the picked cells' bar), the + menu, the cell being typed in.
        val tableSel = (tableTick + selectionTick + viewportTick).let { if (tool == Tool.TABLE) surface.selectedTable() else null }
        if (!viewOnly && tableSel != null) {
            val (tKey, tSel) = tableSel
            val rect = (tableTick + viewportTick).let { surface.tableScreenRect() }
            if (rect != null && tableTyping == null) SelectionBarPlacement(rect, chrome) {
                val range = surface.tableCellRange()
                if (range != null) CellBar(surface, tSel, range)
                else TableBar(surface, tSel, onLasso = { withLasso { surface.selectObject(tKey, tSel) } })
            }
            if (tablePlusMenu) {
                val p = surface.tablePlusScreen()
                if (p != null) TablePlusMenu(
                    p[0], p[1],
                    onRow = { tablePlusMenu = false; surface.updateSelectedTable { Tables.insertRow(it, it.rows) } },
                    onColumn = { tablePlusMenu = false; surface.updateSelectedTable { Tables.insertColumn(it, it.cols) } },
                    onDismiss = { tablePlusMenu = false },
                )
            }
            tableTyping?.let { ed ->
                TableCellEditOverlay(surface, ed, tableValue, { tableValue = it }, tableTick + viewportTick)
                val imeBottom = WindowInsets.ime.getBottom(density)
                LaunchedEffect(imeBottom, ed) {
                    if (imeBottom <= 0) return@LaunchedEffect
                    val geo = surface.tableCellScreen(ed.row, ed.col) ?: return@LaunchedEffect
                    val bottom = geo[1] + geo[3] + 48 * density.density
                    val visibleBottom = surface.height - (imeBottom - area.below).coerceAtLeast(0)
                    if (bottom > visibleBottom) surface.scrollByScreen(bottom - visibleBottom)
                }
            }
        }

        // The sticky note being typed in, the same way.
        stickyEditing?.let { ed ->
            StickyEditOverlay(surface, ed, stickyValue, { stickyValue = it }, viewportTick)
            val imeBottom = WindowInsets.ime.getBottom(density)
            LaunchedEffect(imeBottom, ed.element.id) {
                if (imeBottom <= 0) return@LaunchedEffect
                val boxBottom = surface.screenY(ed.element.cy + ed.element.height / 2) + 48 * density.density
                val visibleBottom = surface.height - (imeBottom - area.below).coerceAtLeast(0)
                if (boxBottom > visibleBottom) surface.scrollByScreen(boxBottom - visibleBottom)
            }
        }

        if (cropping) {
            Surface(
                modifier = Modifier.align(Alignment.BottomCenter).padding(bottom = 24.dp),
                shape = RoundedCornerShape(24.dp),
                tonalElevation = 3.dp,
                shadowElevation = 8.dp,
            ) {
                Row(Modifier.padding(start = 20.dp, end = 8.dp, top = 6.dp, bottom = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text("Drag the corners or edges to crop", style = MaterialTheme.typography.bodyMedium)
                    Spacer(Modifier.width(12.dp))
                    TextButton(onClick = surface::resetCrop) { Text("Reset") }
                    TextButton(onClick = { surface.endCrop(commit = false) }) { Text("Cancel") }
                    Button(onClick = { surface.endCrop(commit = true) }) { Text("Done") }
                }
            }
        }

      }

      // The bars: over the whole screen, from the notebook in use.
      if (active) {
        val edge = Modifier.padding(6.dp)
        if (viewOnly || position != ToolbarPosition.TOP) {
            Box(Modifier.align(Alignment.TopStart).then(edge)) { sideCluster() }
            Box(Modifier.align(Alignment.TopEnd).then(edge)) { rightCluster() }
        }
        if (!viewOnly) {
            when (position) {
                // The tool-settings bar opens next to the toolbar, on the side facing the page.
                ToolbarPosition.TOP -> TopBars(
                    modifier = Modifier.fillMaxWidth().then(edge),
                    side = sideCluster,
                    toolbar = {
                        Column(horizontalAlignment = Alignment.CenterHorizontally) {
                            Toolbar(toolbarState, visibleTools, false, Sym.ExpandMore, Sym.ExpandLess)
                            if (optionsOpen) { Spacer(Modifier.height(6.dp)); ToolOptionsBar(toolbarState, vertical = false) }
                        }
                    },
                    right = rightCluster,
                )
                ToolbarPosition.BOTTOM -> Column(
                    Modifier.align(Alignment.BottomCenter).then(edge),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    if (optionsOpen) { ToolOptionsBar(toolbarState, vertical = false); Spacer(Modifier.height(6.dp)) }
                    Toolbar(toolbarState, visibleTools, false, Sym.ExpandLess, Sym.ExpandMore)
                }
                ToolbarPosition.LEFT -> Box(
                    Modifier.fillMaxSize().padding(start = 6.dp, top = BarSpan + 6.dp, bottom = 6.dp),
                    contentAlignment = Alignment.CenterStart,
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Toolbar(toolbarState, visibleTools, true, Sym.ChevronRight, Sym.ChevronLeft)
                        if (optionsOpen) { Spacer(Modifier.width(6.dp)); ToolOptionsBar(toolbarState, vertical = true) }
                    }
                }
                ToolbarPosition.RIGHT -> Box(
                    Modifier.fillMaxSize().padding(end = 6.dp, top = BarSpan + 6.dp, bottom = 6.dp),
                    contentAlignment = Alignment.CenterEnd,
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        if (optionsOpen) { ToolOptionsBar(toolbarState, vertical = true); Spacer(Modifier.width(6.dp)) }
                        Toolbar(toolbarState, visibleTools, true, Sym.ChevronLeft, Sym.ChevronRight)
                    }
                }
            }
        }
      }

        if (showPageManager) {
            (surface as? PagedCanvasView)?.let {
                PageManagerPanel(it, onClose = { showPageManager = false }, onExportPages = { ids -> ids.forEach(it::keepPage); exportPageIds = ids })
            }
            exportPageIds?.let { ids ->
                // Save first; the export reads from disk on the same thread, after this save.
                LaunchedEffect(ids) { session.flush() }
                ExportDialog(notebookId, title, kind, onDismiss = { exportPageIds = null }, pageIds = ids)
            }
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
