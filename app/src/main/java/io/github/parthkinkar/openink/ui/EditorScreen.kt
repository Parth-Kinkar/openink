package io.github.parthkinkar.openink.ui

import io.github.parthkinkar.openink.model.TapePattern
import io.github.parthkinkar.openink.model.TapeStyle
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
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.KeyboardArrowLeft
import androidx.compose.material.icons.automirrored.outlined.KeyboardArrowRight
import androidx.compose.material.icons.outlined.KeyboardArrowDown
import androidx.compose.material.icons.outlined.KeyboardArrowUp
import io.github.parthkinkar.openink.canvas.TextFont
import io.github.parthkinkar.openink.canvas.LaserMode
import io.github.parthkinkar.openink.canvas.FavouritePen
import io.github.parthkinkar.openink.canvas.NibAngle
import io.github.parthkinkar.openink.canvas.PenPressure
import io.github.parthkinkar.openink.canvas.PenSpec
import io.github.parthkinkar.openink.canvas.PenType
import io.github.parthkinkar.openink.canvas.LineStyle
import io.github.parthkinkar.openink.canvas.LaserSettings
import io.github.parthkinkar.openink.canvas.StickyMeasure
import io.github.parthkinkar.openink.canvas.RulerKind
import io.github.parthkinkar.openink.canvas.Tables
import io.github.parthkinkar.openink.canvas.RulerState
import io.github.parthkinkar.openink.canvas.TriangleAngles
import io.github.parthkinkar.openink.model.PassageLink
import io.github.parthkinkar.openink.model.StickyElement
import io.github.parthkinkar.openink.canvas.OwnFonts
import io.github.parthkinkar.openink.canvas.TextFit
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
import androidx.compose.ui.AbsoluteAlignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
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
import io.github.parthkinkar.openink.help.Feature
import io.github.parthkinkar.openink.help.Place
import io.github.parthkinkar.openink.help.Spot
import io.github.parthkinkar.openink.StylusButtons
import io.github.parthkinkar.openink.canvas.AssetCache
import io.github.parthkinkar.openink.canvas.Brushes
import io.github.parthkinkar.openink.canvas.EraserMode
import io.github.parthkinkar.openink.canvas.EraserSize
import io.github.parthkinkar.openink.canvas.InfiniteCanvasView
import io.github.parthkinkar.openink.canvas.InkClipboard
import io.github.parthkinkar.openink.canvas.FastScroll
import io.github.parthkinkar.openink.canvas.InkSurfaceView
import io.github.parthkinkar.openink.canvas.ShapeLook
import io.github.parthkinkar.openink.canvas.ShapeLooks
import io.github.parthkinkar.openink.canvas.recentAfterPins
import io.github.parthkinkar.openink.canvas.PagedCanvasView
import io.github.parthkinkar.openink.canvas.PictureGrid
import io.github.parthkinkar.openink.canvas.PdfPageRenderer
import io.github.parthkinkar.openink.canvas.NightMode
import io.github.parthkinkar.openink.canvas.WidthKind
import io.github.parthkinkar.openink.canvas.WidthPresets
import io.github.parthkinkar.openink.canvas.SelectMode
import io.github.parthkinkar.openink.canvas.Tool
import io.github.parthkinkar.openink.model.ImageElement
import io.github.parthkinkar.openink.model.LayerPolicy
import io.github.parthkinkar.openink.model.LayerScope
import io.github.parthkinkar.openink.model.LinkMarkElement
import io.github.parthkinkar.openink.model.LinkTarget
import io.github.parthkinkar.openink.model.NotebookKind
import io.github.parthkinkar.openink.model.Page
import io.github.parthkinkar.openink.model.TargetFilter
import io.github.parthkinkar.openink.model.leadingTo
import io.github.parthkinkar.openink.model.target
import io.github.parthkinkar.openink.model.newId
import io.github.parthkinkar.openink.settings.AppSettings
import io.github.parthkinkar.openink.settings.TapAction
import io.github.parthkinkar.openink.settings.ToolId
import io.github.parthkinkar.openink.settings.ToolbarPosition
import io.github.parthkinkar.openink.storage.DiskDispatcher
import io.github.parthkinkar.openink.storage.Stop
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
    /** The colour of every pen, the highlighter and the shapes tool, each its own. */
    var colors = WidthKind.entries.associateWith { if (it == WidthKind.HIGHLIGHTER) InkColors[4] else InkColors[0] }
    /** The width circles of the pen, highlighter and shapes tools. */
    var widths = WidthKind.entries.associateWith { WidthPresets(it.defaults) }
    var eraserMode = EraserMode.PARTIAL
    var eraserSize = EraserSize.MEDIUM
    var eraserFilter = TargetFilter.ERASER_START
    var lassoFilter = TargetFilter.LASSO_DEFAULT
    var lassoTouch = false
    /** Screenshots have the paper in them. */
    var shotBackground = true
    /** Resizing keeps the proportions: of a selection, and of a shape by its frame. */
    var keepAspect = true
    var shapeAspect = false
    internal var selectionBar: BarLayout? = null
    internal var shapeBar: BarLayout? = null
    /** The same for the toolbar and what's at its left and right. */
    internal var bars: Map<EditorBar, BarLayout> = emptyMap()
    var lassoLocked = false
    var stylusOnly = false
    /** A pen was used, or the user chose about fingers: "Stylus only" no longer switches itself on. */
    var penSeen = false
    var selectMode = SelectMode.FREEHAND
    var tape = TapeStyle()
    var shapeKind = ShapeKind.LINE
    var recentShape: ShapeKind? = null
    var lineStyle = LineStyle.SOLID
    /** Pinned shapes, their order, which shapes keep their own look, and those looks. */
    var shapeLooks = ShapeLooks()
    var penType = PenType.BALLPOINT
    var nibAngle = NibAngle.DEFAULT
    /** How much each pen follows pressure; the ballpoint's is what it goes back to when Pressure is switched on. */
    var penPressures = PenType.entries.associateWith { it.startPressure }
    var favouritePens = emptyList<FavouritePen>()
    var textStyle = TextStyleChoice()
    var textColor: Color? = null
    var laser = LaserSettings()
    var sticky = StickyStyle()
    var table = TableStyle()
    var ruler = RulerState()
    /** The tool-settings bar is open (opened with the arrow at the end of the toolbar). */
    var optionsOpen = true
    /** The elements panel: the chip it shows, where it is, and the pack something was saved in last. */
    var elementsTab = io.github.parthkinkar.openink.storage.LibraryIndex.BUILT_IN
    var elementsPlace = ElementsPlace()
    var elementsPack = ""
    private var loaded = -1

    /**
     * Reads the saved choices once per app start, and again when a saved set of settings replaced
     * them ([version] went up); unknown or missing values keep the defaults.
     */
    fun load(json: String, version: Int) {
        if (loaded == version) return
        loaded = version
        textColor = null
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
            WidthPresets(
                values, (saved?.optInt("selected", 1) ?: oldChoice ?: 1).coerceIn(0, values.lastIndex),
                custom = saved?.optDouble("custom")?.toFloat()?.takeIf { it.isFinite() }?.coerceIn(kind.min, kind.max),
            )
        }
        eraserMode = pick("eraserMode", EraserMode.entries.toTypedArray(), eraserMode)
        eraserSize = pick("eraserSize", EraserSize.entries.toTypedArray(), eraserSize)
        fun filter(key: String, default: TargetFilter) = o.optJSONObject(key)?.let { s -> TargetFilter.read(default) { if (s.has(it)) s.optBoolean(it) else null } }
        eraserFilter = TargetFilter.savedEraser(filter("eraserFilter", TargetFilter.ERASER_DEFAULT), inkOnlyKnown = o.optBoolean("eraserInkOnly"))
        lassoFilter = filter("lassoFilter", lassoFilter) ?: lassoFilter
        lassoTouch = o.optBoolean("lassoTouch", lassoTouch)
        shotBackground = o.optBoolean("shotBackground", shotBackground)
        keepAspect = o.optBoolean("keepAspect", keepAspect)
        shapeAspect = o.optBoolean("shapeAspect", shapeAspect)
        selectionBar = BarLayout.read(o.optJSONObject("selectionBar"))
        shapeBar = BarLayout.read(o.optJSONObject("shapeBar"))
        o.optJSONObject("bars")?.let { b -> bars = EditorBar.entries.mapNotNull { e -> BarLayout.read(b.optJSONObject(e.name))?.let { e to it } }.toMap() }
        lassoLocked = o.optBoolean("lassoLocked", lassoLocked)
        stylusOnly = o.optBoolean("stylusOnly", stylusOnly)
        penSeen = o.optBoolean("penSeen", penSeen)
        selectMode = pick("selectMode", SelectMode.entries.toTypedArray(), selectMode)
        tape = TapeStyle(
            o.optInt("tapeColor", tape.color),
            o.optDouble("tapeThickness", tape.thickness.toDouble()).toFloat().coerceIn(4f, 72f),
            pick("tapePattern", TapePattern.entries.toTypedArray(), tape.pattern),
        )
        shapeKind = pick("shapeKind", ShapeKind.entries.toTypedArray(), shapeKind)
        lineStyle = pick("lineStyle", LineStyle.entries.toTypedArray(), lineStyle)
        val legacyLineStyle = pick("shapeLineStyle", LineStyle.entries.toTypedArray(), LineStyle.SOLID)
        val legacyFill = if (o.has("shapeFill")) o.getInt("shapeFill") else null
        val legacyBorder = legacyFill == null || o.optBoolean("shapeBorder", true)
        val legacyShapeLook = ShapeLook(
            colors.getValue(WidthKind.SHAPE).toArgb(),
            widths.getValue(WidthKind.SHAPE).current,
            legacyLineStyle,
            legacyFill,
            legacyBorder,
        )
        shapeLooks = ShapeLooks.read(o.optJSONObject("shapeLooks"), legacyShapeLook)
        recentShape = recentAfterPins(shapeKind, ShapeKind.entries.firstOrNull { it.name == o.optString("recentShape") }, shapeLooks.pins)
        penType = pick("penType", PenType.entries.toTypedArray(), penType)
        nibAngle = NibAngle.normal(o.optInt("nibAngle", nibAngle))
        o.optJSONObject("penPressures")?.let { p ->
            penPressures = PenType.entries.associateWith { p.optInt(it.name, it.startPressure).coerceIn(0, PenPressure.MAX) }
        }
        favouritePens = FavouritePen.fromJson(o.optJSONArray("favouritePens"))
        o.optJSONObject("text")?.let { t ->
            textStyle = TextStyleChoice(
                font = t.optString("font", TextFont.SANS.name),
                size = t.optInt("size", DEFAULT_TEXT_SIZE),
                bold = t.optBoolean("bold"), italic = t.optBoolean("italic"),
                underline = t.optBoolean("underline"), strike = t.optBoolean("strike"),
                align = t.optString("align", "LEFT"),
                backgroundArgb = if (t.has("background")) t.getInt("background") else null,
                lineSpacing = t.optDouble("lineSpacing", 1.0).toFloat().coerceIn(0.8f, 3f), wordSpacing = t.optDouble("wordSpacing", 0.0).toFloat().coerceIn(0f, 1f),
                letterSpacing = t.optDouble("letterSpacing", 0.0).toFloat().coerceIn(-0.05f, 0.5f), snap = t.optBoolean("snap"),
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
        o.optJSONObject("elements")?.let { e ->
            elementsTab = e.optString("tab", elementsTab)
            elementsPack = e.optString("pack", elementsPack)
            elementsPlace = ElementsPlace(e.optBoolean("docked", true), e.optDouble("x", 1.0).toFloat().coerceIn(0f, 1f), e.optDouble("y", 0.3).toFloat().coerceIn(0f, 1f))
        }
    }

    fun toJson(): String = JSONObject()
        .put("colors", JSONObject().apply { (colors + (WidthKind.SHAPE to Color(shapeLooks.usual.colorArgb))).forEach { (kind, c) -> put(kind.name, c.toArgb()) } })
        .put("widths", JSONObject().apply {
            (widths + (WidthKind.SHAPE to widths.getValue(WidthKind.SHAPE).use(shapeLooks.usual.width))).forEach { (kind, p) ->
                put(kind.name, JSONObject().put("values", JSONArray(p.values.map { it.toDouble() })).put("selected", p.selected)
                    .apply { p.custom?.let { put("custom", it.toDouble()) } })
            }
        })
        .put("eraserMode", eraserMode.name).put("eraserSize", eraserSize.name)
        .put("eraserFilter", JSONObject(eraserFilter.toMap())).put("eraserInkOnly", true).put("lassoFilter", JSONObject(lassoFilter.toMap())).put("lassoTouch", lassoTouch).put("lassoLocked", lassoLocked).put("shotBackground", shotBackground).put("keepAspect", keepAspect).put("shapeAspect", shapeAspect)
        .apply { selectionBar?.let { put("selectionBar", it.toJson()) }; shapeBar?.let { put("shapeBar", it.toJson()) } }
        .put("bars", JSONObject().apply { bars.forEach { (e, l) -> put(e.name, l.toJson()) } })
        .put("stylusOnly", stylusOnly).put("penSeen", penSeen).put("selectMode", selectMode.name)
        .put("tapeColor", tape.color).put("tapeThickness", tape.thickness.toDouble()).put("tapePattern", tape.pattern.name)
        .put("shapeKind", shapeKind.name).put("recentShape", recentShape?.name).put("lineStyle", lineStyle.name).put("shapeLineStyle", shapeLooks.usual.lineStyle.name).put("optionsOpen", optionsOpen)
        .put("shapeBorder", shapeLooks.usual.border).apply { shapeLooks.usual.fillArgb?.let { put("shapeFill", it) } }
        .put("shapeLooks", shapeLooks.toJson())
        .put("penType", penType.name).put("nibAngle", nibAngle)
        .put("penPressures", JSONObject().apply { penPressures.forEach { (pen, level) -> put(pen.name, level) } })
        .put("favouritePens", FavouritePen.toJson(favouritePens))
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
        .put("elements", JSONObject()
            .put("tab", elementsTab).put("pack", elementsPack)
            .put("docked", elementsPlace.docked).put("x", elementsPlace.x.toDouble()).put("y", elementsPlace.y.toDouble()))
        .put("text", JSONObject()
            .put("font", textStyle.font).put("size", textStyle.size)
            .put("lineSpacing", textStyle.lineSpacing.toDouble()).put("wordSpacing", textStyle.wordSpacing.toDouble())
            .put("letterSpacing", textStyle.letterSpacing.toDouble()).put("snap", textStyle.snap)
            .put("bold", textStyle.bold).put("italic", textStyle.italic)
            .put("underline", textStyle.underline).put("strike", textStyle.strike)
            .put("align", textStyle.align)
            .apply { textStyle.backgroundArgb?.let { put("background", it) } }
            .apply { textColor?.let { put("color", it.toArgb()) } })
        .toString()
}

/** The editor's bars the user can arrange, each on its own. */
internal enum class EditorBar { TOOLS, LEFT, RIGHT }

/** The toolbar's choices, shared by the (at most two) notebooks on screen. Opens with the pen. */
class EditorTools(saved: String, version: Int) {
    init { ToolMemory.load(saved, version) }
    var tool by mutableStateOf(Tool.PEN)
    var colors by mutableStateOf(ToolMemory.colors)
    var widths by mutableStateOf(ToolMemory.widths)
    var eraserMode by mutableStateOf(ToolMemory.eraserMode)
    var eraserSize by mutableStateOf(ToolMemory.eraserSize)
    var stylusOnly by mutableStateOf(ToolMemory.stylusOnly)
    var selectMode by mutableStateOf(ToolMemory.selectMode)
    var eraserFilter by mutableStateOf(ToolMemory.eraserFilter)
    var lassoFilter by mutableStateOf(ToolMemory.lassoFilter)
    var lassoTouch by mutableStateOf(ToolMemory.lassoTouch)
    var shotBackground by mutableStateOf(ToolMemory.shotBackground)
    /** The lasso's next loop takes a picture. */
    var shotMode by mutableStateOf(false)
    var keepAspect by mutableStateOf(ToolMemory.keepAspect)
    var shapeAspect by mutableStateOf(ToolMemory.shapeAspect)
    internal var selectionBar by mutableStateOf(ToolMemory.selectionBar)
    internal var shapeBar by mutableStateOf(ToolMemory.shapeBar)
    internal var bars by mutableStateOf(ToolMemory.bars)
    internal fun bar(which: EditorBar) = BarSaved(bars[which]) { new -> bars = if (new == null) bars - which else bars + (which to new) }
    /** The order of the tools and which are hidden, just after a change, until the settings have it. */
    internal var toolsNow by mutableStateOf<Pair<List<ToolId>, Set<ToolId>>?>(null)
    var lassoLocked by mutableStateOf(ToolMemory.lassoLocked)
    /** A tool was tapped twice: its settings card opens as soon as its bar is there. */
    var settingsFor by mutableStateOf<ToolId?>(null)
    /** Where that tool was tapped, in the window. */
    var settingsAt by mutableStateOf<androidx.compose.ui.unit.IntRect?>(null)
    var tape by mutableStateOf(ToolMemory.tape)
    var shapeKind by mutableStateOf(ToolMemory.shapeKind)
    var recentShape by mutableStateOf(ToolMemory.recentShape)
    var lineStyle by mutableStateOf(ToolMemory.lineStyle)
    var shapeLooks by mutableStateOf(ToolMemory.shapeLooks)
    var penType by mutableStateOf(ToolMemory.penType)
    var nibAngle by mutableStateOf(ToolMemory.nibAngle)
    var penPressures by mutableStateOf(ToolMemory.penPressures)
    var favouritePens by mutableStateOf(ToolMemory.favouritePens)
    var textStyle by mutableStateOf(ToolMemory.textStyle)
    var textColor by mutableStateOf(ToolMemory.textColor ?: InkColors[0])
    var laser by mutableStateOf(ToolMemory.laser)
    var sticky by mutableStateOf(ToolMemory.sticky)
    var tableStyle by mutableStateOf(ToolMemory.table)
    /** The ruler (an add-on to every tool, kept between notebooks); [rulerBar]: the options bar shows its settings. */
    var ruler by mutableStateOf(ToolMemory.ruler)
    var rulerBar by mutableStateOf(true)
    var optionsOpen by mutableStateOf(ToolMemory.optionsOpen)
    var elementsTab by mutableStateOf(ToolMemory.elementsTab)
    var elementsPlace by mutableStateOf(ToolMemory.elementsPlace)
    var elementsPack by mutableStateOf(ToolMemory.elementsPack)
}

private fun Tool.toolId() = when (this) {
    Tool.PEN -> ToolId.PEN
    Tool.HIGHLIGHTER -> ToolId.HIGHLIGHTER
    Tool.ERASER -> ToolId.ERASER
    Tool.LASSO -> ToolId.LASSO
    Tool.TAPE -> ToolId.TAPE
    Tool.SHAPE -> ToolId.SHAPE
    Tool.TEXT -> ToolId.TEXT
    Tool.LASER -> ToolId.LASER
    Tool.STICKY -> ToolId.STICKY
    Tool.TABLE -> ToolId.TABLE
    Tool.SPACE -> ToolId.SPACE
}

/** A placed recording that is held, at a screen point. */
private class RecordingHold(val key: String, val mark: io.github.parthkinkar.openink.model.RecordingMarkElement, val x: Float, val y: Float)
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

    /** Its tab was left a moment ago: the canvas is still there, with its undo steps. */
    val kept = remember(notebookId) { if (sideNotesOf == null) pane.ready.take(notebookId) else null }
    val session = remember(notebookId) {
        kept?.session ?: EditorSession(notebookId, app.notebookStore, app.library, app.appScope, sideNotesOf, alone = { !split.split.open })
    }
    var loaded by remember(notebookId) { mutableStateOf(kept != null) }
    /** The first pages are on screen, the others still loading: look and scroll, but don't edit yet. */
    var firstPagesShown by remember(notebookId) { mutableStateOf(false) }
    var layerRevision by remember(notebookId) { mutableIntStateOf(0) }
    var showLayers by remember(notebookId) { mutableStateOf(false) }
    var moveLayers by remember(notebookId) { mutableStateOf<LayerMoveRequest?>(null) }

    // Every notebook (and canvas) opens with the pen; colours and sizes stay as they were.
    val tools = pane.tools
    var tool by tools::tool
    var colors by tools::colors
    var penType by tools::penType
    var nibAngle by tools::nibAngle
    var penPressures by tools::penPressures
    var favouritePens by tools::favouritePens
    fun colorKindOf(t: Tool) = when (t) {
        Tool.HIGHLIGHTER -> WidthKind.HIGHLIGHTER
        Tool.SHAPE -> WidthKind.SHAPE
        else -> penType.kind
    }
    val colorKind = colorKindOf(tool)
    val color = colors.getValue(colorKind)
    var widths by tools::widths
    var eraserMode by tools::eraserMode
    var eraserSize by tools::eraserSize
    var eraserFilter by tools::eraserFilter
    var lassoFilter by tools::lassoFilter
    var lassoTouch by tools::lassoTouch
    var stylusOnly by tools::stylusOnly
    var selectMode by tools::selectMode
    var tape by tools::tape
    var shapeKind by tools::shapeKind
    var recentShape by tools::recentShape
    var lineStyle by tools::lineStyle
    var shapeLooks by tools::shapeLooks
    val shapeLook = shapeLooks.of(shapeKind)
    /** Each pen as it's set now. "Pressure" in Settings switches the ballpoint's off and back on. */
    fun penSpec(type: PenType) = PenSpec(
        type, lineStyle, if (type == PenType.BALLPOINT && !settings.penPressure) 0 else penPressures.getValue(type), nibAngle,
    ).clean()
    fun setPenPressure(type: PenType, level: Int) {
        if (type == PenType.BALLPOINT && settings.penPressure != (level > 0)) app.settings.setPenPressure(level > 0)
        if (type != PenType.BALLPOINT || level > 0) penPressures = penPressures + (type to level)
    }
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
    var shapeTick by remember { mutableIntStateOf(0) }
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
    var shot by remember { mutableStateOf<io.github.parthkinkar.openink.canvas.Shot?>(null) }
    var showConvert by remember { mutableStateOf(false) }
    // To-do list: Make task (lasso), the Tasks panel, and a task's page to show once loaded.
    var makeTaskInk by remember { mutableStateOf<List<io.github.parthkinkar.openink.ai.PlacedStroke>?>(null) }
    var tasksPanel by remember(notebookId) { mutableStateOf(false) }
    var relatedPanel by remember(notebookId) { mutableStateOf(false) }
    var marksPanel by remember(notebookId) { mutableStateOf(false) }
    var featurePanel by remember(notebookId) { mutableStateOf(false) }
    /** Stickers and saved elements; and what the lasso picked to be saved there. */
    var elementsPanel by remember(notebookId) { mutableStateOf(false) }
    /** The library's recent things in the bar beside the toolbar, until a tool is picked there. */
    var elementsBar by remember(notebookId) { mutableStateOf(false) }
    var keeping by remember(notebookId) { mutableStateOf<io.github.parthkinkar.openink.storage.ClipContent?>(null) }
    /** Bumped with every change of the notebook's content or pages, for the list of highlights. */
    var marksTick by remember { mutableIntStateOf(0) }
    /** The focus timer card under its chip / button. */
    var focusCard by remember { mutableStateOf(false) }
    val taskJump = remember(notebookId) { TaskJump.take(notebookId) }
    // Links to other notes: the page to show when opened through one, what the next link starts
    // from, the badge being changed, and the badge tapped (with the tap's screen point).
    val noteJump = remember(notebookId) { NoteJump.take(notebookId) }
    var linkAnchor by remember { mutableStateOf<InkSurfaceView.LinkAnchor?>(null) }
    var linkChange by remember { mutableStateOf<Pair<String, io.github.parthkinkar.openink.model.LinkMarkElement>?>(null) }
    var linkTap by remember { mutableStateOf<LinkTap?>(null) }
    /** Set while the user goes to the place on this canvas a link should open: makes the link. */
    var linkPlacing by remember(notebookId) { mutableStateOf<((LinkTarget) -> Unit)?>(null) }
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
    var showOriginal by remember { mutableStateOf(false) }
    /** Pages picked in the page manager for "Export" (null = no dialog). */
    var exportPageIds by remember { mutableStateOf<Set<String>?>(null) }
    var showTemplateEditor by remember { mutableStateOf(false) }
    /** The page the template editor is for, picked in the Pages bar (null: the page on screen). */
    var templateFor by remember { mutableStateOf<String?>(null) }
    /** The page to delete from the Pages bar, once confirmed. */
    var deletingPage by remember { mutableStateOf<String?>(null) }
    /** The page being saved as a template of the user's own. */
    var templatePageId by remember { mutableStateOf<String?>(null) }
    var showPageManager by remember { mutableStateOf(false) }
    var resizeFor by remember(notebookId) { mutableStateOf<String?>(null) }
    // Importing a PDF into this notebook: the page it goes after while that's asked, and its first page once it's in.
    var importAfter by remember(notebookId) { mutableStateOf<String?>(null) }
    var importedPage by remember(notebookId) { mutableStateOf<String?>(null) }
    // The rail belongs to this notebook/pane. Remember the user's choice even when a
    // temporarily narrow pane cannot fit it; do not persist an automatic hide.
    // A tab kept in memory brings its bar with it, so nothing moves when it comes back.
    var pagesRailOpen by remember(notebookId) { mutableStateOf(kept?.pagesBarOpen ?: false) }
    var railPreferenceLoaded by remember(notebookId) { mutableStateOf(kept != null) }
    var railPages by remember(notebookId) { mutableStateOf((kept?.surface as? PagedCanvasView)?.takeIf { kept.pagesBarOpen }?.pageList().orEmpty()) }
    var railThumbnailVersions by remember(notebookId) { mutableStateOf<Map<String, Long>>(emptyMap()) }
    // Main-thread counters only. The rail owns bitmap jobs; the editor tracks only
    // stable page identities and completed edits, not ink or preview bitmaps.
    val railTracking = remember(notebookId) { booleanArrayOf(false) }
    val railVersion = remember(notebookId) { longArrayOf(0L) }
    val railDrafts = remember(notebookId) { mutableSetOf<String>() }
    fun refreshRailPages(canvas: PagedCanvasView) {
        if (!railTracking[0]) return
        val next = canvas.pageList()
        val before = railPages.associateBy { it.id }
        val versions = railThumbnailVersions.toMutableMap()
        versions.keys.retainAll(next.mapTo(HashSet()) { it.id })
        val drafts = next.mapNotNullTo(HashSet()) { page -> page.id.takeIf(canvas::isDraft) }
        for (page in next) {
            val old = before[page.id]
            // Bookmarks and reorder just change the card. Only changed backgrounds,
            // page appearance, fresh pages and draft promotion need a new image.
            if (old == null || old.style != page.style || old.pdf != page.pdf
                || (page.id in railDrafts) != (page.id in drafts)) {
                versions[page.id] = ++railVersion[0]
            }
        }
        railDrafts.clear()
        railDrafts += drafts
        railPages = next
        railThumbnailVersions = versions.toMap()
    }
    // Cropping a picture: the canvas shows the crop frame, the editor its buttons.
    var cropping by remember { mutableStateOf(false) }
    var zoomLocked by remember(notebookId) { mutableStateOf(kept?.zoomLocked ?: false) }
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
        val view = kept?.surface ?: when (kind) {
            NotebookKind.PAGES -> PagedCanvasView(context)
            NotebookKind.CANVAS -> InfiniteCanvasView(context)
        }
        view.apply {
            // Undo/redo can change the paper (template), so the pen palette re-checks it too.
            onHistoryChanged = { u, r -> canUndo = u; canRedo = r; viewportTick++ }
            onRegionModified = { id ->
                session.regionModified(id)
                Places.stayed(notebookId)
                marksTick++
                // A committed edit invalidates just its page. No scanning snapshots
                // or rendering on the ink path, and no work while the rail is hidden.
                if (railTracking[0] && this is PagedCanvasView) {
                    railThumbnailVersions = railThumbnailVersions + (id to ++railVersion[0])
                }
            }
            onStructureChanged = {
                session.structureChanged(); marksTick++
                if (this is PagedCanvasView) refreshRailPages(this)
                if (!pane.second) split.pagesChanged()
            }
            // Registry-only edits (hide/lock/reorder/rename as well as layer changes from undo)
            // save and invalidate previews for the whole notebook, not just the current page.
            onLayerRegistryChanged = {
                val visibilityChanged = session.layersChanged()
                if (loaded) {
                    if (visibilityChanged) app.ai.layerVisibilityChanged(notebookId, it)
                    marksTick++
                    textTick++
                    if (railTracking[0] && this is PagedCanvasView) {
                        railThumbnailVersions = railPages.associate { it.id to ++railVersion[0] }
                    }
                    searching = false
                    setSearchHighlights(emptyList(), 0, scroll = false)
                    marksPanel = false
                    relatedPanel = false
                    aiPanel = null
                    shot = null
                    keeping = null
                    showConvert = false
                    makeTaskInk = null
                    linkAnchor = null
                    linkChange = null
                    linkTap = null
                    linkPlacing = null
                }
            }
            onLayerStateChanged = { layerRevision++ }
            onLayerEditBlocked = { Toast.makeText(context, "There is no editable layer for this action", Toast.LENGTH_SHORT).show() }
            onLayerHistoryBlocked = { Toast.makeText(context, "Unlock the layer first", Toast.LENGTH_SHORT).show() }
            if (kept == null) this.viewOnly = true
            onViewportChanged = { viewportTick++; if (!pane.second) split.follow() }
            onTouched = { stylus -> split.touched(pane.second, stylus) }
            onSelectionChanged = { selectionTick++ }
            onUserScroll = { scrollTick++ }
            onPenErasing = { penErasing = it }
            onCropChanged = { cropping = it }
            // Pictures decode in the background; redraw when each one is ready.
            if (kept == null) assets = AssetCache(app.notebookStore.assetsDir(notebookId)) { refresh() }
            if (this is PagedCanvasView) {
                resizeContentError = session::pageResizeReadError
                onTransientPageListChanged = { refreshRailPages(this) }
                assetsDir = app.notebookStore.assetsDir(notebookId)
                val pageReady: () -> Unit = {
                    refresh()
                    viewportTick++ // a page may turn out dark: the pen's colours follow it
                }
                if (kept == null) pdfPages = PdfPageRenderer(app.notebookStore.assetsDir(notebookId), pageReady) else pdfPages?.onReady = pageReady
            }
            session.surface = this
        }
    }
    val layerPolicyNow = remember(surface, layerRevision) { LayerPolicy(surface.layerRegistry, surface.activeLayerId, surface.layerScope) }
    // The canvas sits in the editor's view group, in this pane's part of the screen.
    DisposableEffect(surface) {
        session.onLayerSaveFailed = { retry ->
            val message = if (retry) "Couldn't save layer changes. Retrying."
                else "Couldn't save layer changes. Your latest edits may not be saved."
            Toast.makeText(context.applicationContext, message, Toast.LENGTH_LONG).show()
        }
        session.onResizeSaveFailed = { retry ->
            val message = if (retry) "Couldn't save page resize. Retrying."
                else "Page resize not fully saved. Keep this notebook open and free storage, then retry."
            Toast.makeText(context.applicationContext,message,Toast.LENGTH_LONG).show()
        }
        session.attach()
        pane.host.addView(surface, android.widget.FrameLayout.LayoutParams(area.rect.width, area.rect.height).apply { leftMargin = area.rect.left; topMargin = area.rect.top })
        if (kept != null) surface.notifyHistory()
        onDispose {
            session.detach()
            railTracking[0] = false
            (surface as? PagedCanvasView)?.onTransientPageListChanged = {}
            pane.host.removeView(surface)
            split.closed(pane.second, surface)
        }
    }
    LaunchedEffect(surface, area.rect) {
        surface.layoutParams = (surface.layoutParams as android.widget.FrameLayout.LayoutParams).apply {
            width = area.rect.width; height = area.rect.height; leftMargin = area.rect.left; topMargin = area.rect.top
        }
    }

    // ---- Selecting text with a long press -------------------------------------------------------
    val textFinder = remember(notebookId) { TextFinder(app.ai, app.notebookStore) }
    val marks = remember(notebookId) { io.github.parthkinkar.openink.marks.MarksState(notebookId, textFinder) }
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
    // Recordings placed on the page: a tap plays, a hold shows the menu.
    LaunchedEffect(notebookId) { app.recordings.reload(notebookId) }
    val recordingList = app.recordings.lists.collectAsState().value[notebookId]
    LaunchedEffect(surface, loaded, recordingList) { if (loaded && recordingList != null) surface.setRecordings(recordingList.map { it.recording }) }
    var recordingHeld by remember(notebookId) { mutableStateOf<RecordingHold?>(null) }
    fun playPlaced(mark: io.github.parthkinkar.openink.model.RecordingMarkElement) {
        val audio = app.recordings
        val item = (audio.lists.value[notebookId] ?: return).firstOrNull { it.recording.id == mark.recordingId }
        val open = audio.player.value?.takeIf { it.notebookId == notebookId && it.recording.id == mark.recordingId }
        val problem = when {
            item == null -> if (io.github.parthkinkar.openink.canvas.RecordingMarks.isKnown(mark.recordingId)) "This recording is in another notebook" else "This recording was deleted"
            !item.here -> "The sound isn't on this tablet"
            audio.live.value != null -> "Stop recording first to play this"
            open != null -> { if (open.playing) audio.pause() else audio.play(); null }
            audio.open(notebookId, item.recording) -> null
            else -> "This recording can't be played"
        }
        if (problem != null) Toast.makeText(context, problem, Toast.LENGTH_SHORT).show()
    }
    DisposableEffect(surface, recordings.placing, viewOnly) {
        val rec = recordings.placing
        if (viewOnly) recordings.placing = null
        else if (rec != null) surface.onPlacePicked = { x, y ->
            recordings.placing = null
            if (!surface.placeRecording(rec, x, y)) surface.onLayerEditBlocked()
        }
        onDispose { surface.onPlacePicked = null }
    }
    // Set further down (paste needs the clipboard state); a long press with no words under it offers to paste.
    val offerPasteHook = remember { java.util.concurrent.atomic.AtomicReference<() -> Boolean> { false } }
    SideEffect {
        surface.onTextSelectionChanged = { textTick++ }
        surface.onLongPressText = { snapshot, x, y, slack ->
            val offerPasteNow = offerPasteHook.get()
            val atRevision = layerRevision
            scope.launch {
                val found = runCatching { textFinder.find(notebookId, snapshot, x, y, slack) }
                    .onFailure { if (it is CancellationException) throw it; Log.w("OpeninkAi", "Couldn't find text", it) }
                    .getOrNull()
                // OCR is asynchronous; an old result must not reopen content from a layer
                // which has been hidden, locked or otherwise changed while recognition ran.
                if (atRevision != layerRevision) return@launch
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

    /** A box in document coordinates, on the paper's lines if it snaps. */
    fun onLines(e: TextElement, tapped: Boolean = false) = TextFit.snapped(e, surface.textGuideAt(e.cx, e.cy - e.height / 2 + 1f), tapped = tapped)

    /** The box that was typed in when the app went to the background (to pick a font file, for example). */
    var typedBefore by remember { mutableStateOf<String?>(null) }

    // A finger tap on a text box borrows the text tool; the tool before it comes back after typing.
    var textReturn by remember { mutableStateOf<Tool?>(null) }
    LaunchedEffect(textEditing == null, typedBefore == null, tool) {
        if (tool != Tool.TEXT) textReturn = null
        else if (textEditing == null && typedBefore == null) textReturn?.let { tool = it }
    }

    /** The box as it is typed now, in document coordinates: its top edge stays, the height follows the text. */
    fun typedBox(ed: TextEditing, text: String): TextElement {
        val typed = ed.element.copy(text = text)
        val h = TextMeasure.height(typed)
        val shift = (h - typed.height) / 2
        val a = Math.toRadians(typed.rotation.toDouble())
        return typed.copy(height = h, cx = typed.cx - shift * kotlin.math.sin(a).toFloat(), cy = typed.cy + shift * kotlin.math.cos(a).toFloat())
    }

    /** Ends typing: saves the box (an emptied box is removed), as one undo step. */
    fun commitText() {
        val ed = textEditing ?: return
        textEditing = null
        surface.editingElementId = null
        keyboard?.hide()
        val text = textValue.text.trimEnd()
        val doc = typedBox(ed, text)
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
        val layer = surface.activeLayerId ?: return
        val w = width ?: TextMeasure.DEFAULT_WIDTH
        // A tapped box (default width) near the right edge moves left so it starts fully on screen.
        val (cx, _, visibleW) = surface.visibleCenterAndSize().toList()
        val visibleRight = cx + visibleW / 2 - 8f
        val left = if (width == null && tapLeft + w > visibleRight) maxOf(visibleRight - w, cx - visibleW / 2) else tapLeft
        val blank = textStyle.applyTo(TextElement(newId(), 0f, 0f, w, 0f, 0f, "", DEFAULT_TEXT_SIZE.toFloat(), textColor.toArgb(), layerId = layer))
        val h = TextMeasure.height(blank)
        textValue = TextFieldValue("")
        typedBefore = null
        textEditing = TextEditing(onLines(blank.copy(cx = left + w / 2, cy = top + h / 2, height = h), tapped = true), null, null)
    }

    fun editExistingText(key: String, e: TextElement) {
        if (!surface.canEditLayerOf(e) || surface.isHeld(e)) return
        val (ox, oy) = surface.regionOrigin(key) ?: return
        textValue = TextFieldValue(e.text, TextRange(e.text.length))
        textStyle = TextStyleChoice.of(e)
        textColor = Color(e.colorArgb)
        textEditing = TextEditing(e.copy(cx = e.cx + ox, cy = e.cy + oy), key, e)
        surface.editingElementId = e.id
        typedBefore = null
    }

    /** A change in the text bar or card: for new boxes, and the one being typed in. */
    fun changeTextStyle(s: TextStyleChoice) {
        // Picking a font file closed the box: the new font is still meant for it.
        val before = typedBefore
        if (textEditing == null && before != null && s.font != textStyle.font && OwnFonts.idOf(s.font) != null) {
            surface.visibleText(before)?.let { (key, e) ->
                editExistingText(key, e)
                textStyle = textStyle.copy(font = s.font)
                textEditing = textEditing?.let { it.copy(element = onLines(textStyle.applyTo(it.element))) }
                typedBefore = null
                return
            }
        }
        typedBefore = null
        textStyle = s
        textEditing = textEditing?.let { it.copy(element = onLines(s.applyTo(it.element))) }
    }

    LaunchedEffect(surface) { app.fonts.looks.collect { surface.fontsChanged() } }

    // ---- Sticky notes, typed right on the page ---------------------------------------------------

    /** Ends typing in a sticky note: saves it (an empty note stays: it's a coloured square to write on). One undo step. */
    fun commitSticky() {
        val ed = stickyEditing ?: return
        stickyEditing = null
        surface.editingElementId = null
        keyboard?.hide()
        // Its top edge stays where it is; the note grows (or shrinks back) with its text.
        val doc = StickyMeasure.fitted(ed.element.copy(text = stickyValue.text.trimEnd()))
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
        val layer = surface.activeLayerId ?: return
        val w = width ?: StickyMeasure.DEFAULT_SIZE
        val h = height ?: StickyMeasure.DEFAULT_SIZE
        // A tapped note near the right edge moves left so it starts fully on screen.
        val (cx, _, visibleW) = surface.visibleCenterAndSize().toList()
        val visibleRight = cx + visibleW / 2 - 8f
        val left = if (width == null && tapLeft + w > visibleRight) maxOf(visibleRight - w, cx - visibleW / 2) else tapLeft
        val blank = sticky.applyTo(StickyElement(newId(), left + w / 2, top + h / 2, w, h, 0f, "", 0f, 0, 0, baseHeight = h, createdAt = System.currentTimeMillis(), layerId = layer))
        stickyValue = TextFieldValue("")
        stickyEditing = StickyEditing(blank, null, null)
    }

    fun editExistingSticky(key: String, e: StickyElement) {
        if (!surface.canEditLayerOf(e) || surface.isHeld(e)) return
        val (ox, oy) = surface.regionOrigin(key) ?: return
        stickyValue = TextFieldValue(e.text, TextRange(e.text.length))
        sticky = sticky.from(e)
        stickyEditing = StickyEditing(e.copy(cx = e.cx + ox, cy = e.cy + oy, writeMode = false), key, e)
        surface.editingElementId = e.id
    }

    // A linked note borrows the sticky note tool to be typed in; the tool before it comes back after.
    var stickyReturn by remember { mutableStateOf<Tool?>(null) }
    LaunchedEffect(stickyEditing == null, tool) {
        if (tool != Tool.STICKY) stickyReturn = null
        else if (stickyEditing == null) stickyReturn?.let { tool = it }
    }
    /** An existing note that gets linked to the next passage selected (its id). */
    var linkingNote by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(viewOnly) { if (viewOnly) linkingNote = null }

    /** Puts a new note beside a passage, linked to it, and starts typing in it. */
    fun startLinkedNote(link: PassageLink, before: Tool) {
        val layer = surface.activeLayerId ?: return
        commitSticky()
        val side = StickyMeasure.DEFAULT_SIZE
        val (left, top) = surface.placeForNote(link, side, side)
        surface.clearTextSelection()
        surface.clearSelection()
        surface.clearPrintedArea()
        val blank = sticky.applyTo(StickyElement(newId(), left + side / 2, top + side / 2, side, side, 0f, "", 0f, 0, 0, baseHeight = side, createdAt = System.currentTimeMillis(), link = link, layerId = layer))
        stickyValue = TextFieldValue("")
        stickyEditing = StickyEditing(blank, null, null)
        stickyReturn = before.takeIf { it != Tool.STICKY }
        tool = Tool.STICKY
    }

    /** Links the note waiting for it to a passage. */
    fun linkWaiting(link: PassageLink) {
        val id = linkingNote ?: return
        linkingNote = null
        surface.clearTextSelection()
        surface.clearSelection()
        surface.clearPrintedArea()
        surface.linkNote(id, link)
        surface.showPassage(link)
    }

    SideEffect {
        surface.noteInTyping = { stickyEditing?.let { StickyMeasure.fitted(it.element.copy(text = stickyValue.text)) } }
        surface.onStickyWriteMode = {
            commitSticky()
            stickyReturn = null
            tool = Tool.PEN
        }
        surface.onStickyBox = { left, top, w, h, existing, key ->
            val current = stickyEditing
            if (current == null || existing?.id != current.element.id) { // tapping the note being typed in: keep typing
                val wasTyping = current != null
                commitSticky()
                when {
                    existing != null && key != null && existing.folded -> surface.toggleSticky(key, existing)
                    existing != null && key != null -> {
                        if (tool != Tool.STICKY) { stickyReturn = tool; tool = Tool.STICKY }
                        editExistingSticky(key, existing)
                    }
                    w != null -> if (!wasTyping || stickyReturn == null) startNewSticky(left, top, w, h) // borrowed tool cannot create another note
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
        surface.updateTableCellText(ed.regionKey, ed.tableId, ed.row, ed.col, text)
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
        surface.onShapeEditChanged = { shapeTick++ }
        surface.onTableCreate = { l, t, w, h -> createTable(l, t, w, h) }
        surface.onTableCellTap = { key, t, r, c ->
            commitTableTyping()
            if (surface.canEditLayerOf(t)) { // also a locked one: its cells can be typed in
                val text = t.cell(r, c).text
                tableValue = TextFieldValue(text, TextRange(text.length))
                tableTyping = TableTyping(key, t.id, r, c)
            }
        }
        surface.onTablePlus = { commitTableTyping(); tablePlusMenu = true }
        surface.onTableTypingDone = { commitTableTyping() }
        surface.typingInTable = tableTyping != null
    }
    // Typing ends when the table is put down or another one is picked.
    LaunchedEffect(tableTick) {
        val ed = tableTyping ?: return@LaunchedEffect
        if (surface.selectedTable()?.second?.id != ed.tableId || surface.tableCellRange() != null) commitTableTyping()
    }

    /** Finishes typing in a text box, a sticky note or a table cell. */
    fun commitTyping() { commitText(); commitSticky(); commitTableTyping() }
    // Never commit a typed draft to a newly chosen layer: finish typing and land the pen
    // before changing the active layer or the shared eraser/lasso scope.
    fun changeLayerScope(scope: LayerScope) {
        commitTyping()
        surface.landInk()
        surface.layerScope = scope
    }
    fun openLayers() {
        commitTyping()
        surface.landInk()
        showLayers = true
    }
    fun openMoveLayers() {
        if (surface.moveLayerDestinations().isNotEmpty()) {
            moveLayers = LayerMoveRequest(layerRevision, selectionTick, shapeTick, tableTick)
        }
    }
    LaunchedEffect(active, viewOnly) {
        if (!active || viewOnly) {
            showLayers = false
            moveLayers = null
        }
    }
    // A changed registry may also arrive through undo/redo. Don't leave a typed overlay
    // open for content that is no longer writable.
    LaunchedEffect(layerRevision) {
        val text = textEditing
        val sticky = stickyEditing
        if (text != null && (!surface.canEditLayerOf(text.element) || surface.isHeld(text.element) || text.original == null && text.element.layerId != surface.activeLayerId)) {
            textEditing = null
            typedBefore = null
            surface.editingElementId = null
            keyboard?.hide()
        }
        if (sticky != null && (!surface.canEditLayerOf(sticky.element) || surface.isHeld(sticky.element) || sticky.original == null && sticky.element.layerId != surface.activeLayerId)) {
            stickyEditing = null
            surface.editingElementId = null
            keyboard?.hide()
        }
        if (surface.selectedTable()?.second?.let { !surface.canEditLayerOf(it) } != false) {
            tableTyping = null
            tablePlusMenu = false
        }
    }
    fun hideNotes(hide: Boolean) { commitTyping(); notesHidden = hide }
    val hideNotesNow by rememberUpdatedState(::hideNotes)
    // Fingers that scroll: a tap on a note types in it (its tool is borrowed), a tap away finishes.
    SideEffect {
        surface.onNoteTypingDone = { commitSticky() }
        surface.onFingerOnNote = { key, note ->
            commitTyping()
            if (tool != Tool.STICKY) { stickyReturn = textReturn ?: tool; tool = Tool.STICKY }
            editExistingSticky(key, note)
        }
        surface.textInTyping = { textEditing?.let { typedBox(it, textValue.text) } }
        surface.onTextTypingDone = { commitText() }
        surface.onFingerOnText = { key, box ->
            commitTyping()
            if (tool != Tool.TEXT) { textReturn = stickyReturn ?: tool; tool = Tool.TEXT }
            editExistingText(key, box)
        }
    }

    // Eraser tool: the pen (or the highlighter, if that came before the eraser) returns when the
    // pen or finger lifts, if that's switched on in Settings.
    var toolBeforeEraser by remember { mutableStateOf(Tool.PEN) }
    LaunchedEffect(tool) { if (tool == Tool.PEN || tool == Tool.HIGHLIGHTER) toolBeforeEraser = tool }
    SideEffect {
        surface.onTapBesidePaper = { commitTyping() }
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
    // ---- Back and Forward: the places jumped from ----------------------------------------------

    fun stopHere(at: InkSurfaceView.Left) = Stop(notebookId, at.pageId, at.page, at.view)
    /** Still there: its page, or the notebook it's in. */
    fun exists(stop: Stop) = if (stop.notebookId != notebookId) app.library.state.value.notebook(stop.notebookId) != null
        else stop.pageId == null || surface.regionNumber(stop.pageId) != null
    /** Goes to the place before (or after) the last jump; a notebook left through a link reopens where it was left. */
    fun travel(back: Boolean) {
        if (!loaded) return
        commitTyping()
        val here = surface.placeNow() ?: return
        val to = Places.go(notebookId, stopHere(here), back, ::exists) ?: return
        if (to.notebookId != notebookId) onOpenNotebook(to.notebookId)
        else to.view?.let { surface.restoreView(it); scrollTick++ }
    }
    SideEffect {
        surface.onJumped = { from, always -> Places.jumped(notebookId, stopHere(from), from.at, always) { surface.isNear(it.pageId, it.view) && it.notebookId == notebookId } }
        surface.doubleTapZoom = settings.doubleTapZoom
        surface.fingerTapsOn = settings.fingerTaps && (settings.twoFingerTap != TapAction.NONE || settings.threeFingerTap != TapAction.NONE)
        surface.onFingersTapped = { fingers ->
            val action = if (fingers == 2) settings.twoFingerTap else settings.threeFingerTap
            // View-only: nothing that edits or picks a tool.
            if (!viewOnly || action in setOf(TapAction.NIGHT, TapAction.BACK, TapAction.FORWARD)) when (action) {
                TapAction.UNDO -> { commitTyping(); surface.undo() }
                TapAction.REDO -> { commitTyping(); surface.redo() }
                TapAction.LAST_TOOL -> { commitTyping(); if (lastTool.toolId() in settings.visibleTools) tool = lastTool }
                TapAction.ERASER -> { commitTyping(); flipEraser(settings.visibleTools) }
                TapAction.NIGHT -> { nightMode = !nightMode; app.library.setNightMode(notebookId, nightMode) }
                TapAction.BACK -> travel(back = true)
                TapAction.FORWARD -> travel(back = false)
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
    LaunchedEffect(tool, viewOnly) { if (tool != Tool.TEXT || viewOnly) { commitText(); typedBefore = null } }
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
        surface.endShapeEdit()
    }

    val viewOnlyNow by rememberUpdatedState(viewOnly)
    LaunchedEffect(notebookId) {
        if (meta != null) app.settings.noteOpened(notebookId)
        Places.opened(notebookId, withContext(DiskDispatcher) { app.placeTrails.get(notebookId) })
        // A kept tab still has its view, its zoom and its Pages bar.
        if (kept == null) {
            val saved = withContext(DiskDispatcher) { app.viewStates.get(notebookId) }
            // Reopen where the notebook was left, unless a search result says where to go.
            val jump = searchJump != null || taskJump != null || noteJump?.pageId != null || noteJump?.pageIndex != null || noteJump?.spot != null
            fun restore() { if (saved != null && !jump) surface.restoreView(saved) }
            if (saved != null) zoomLocked = saved.zoomLocked
            // Side by side, the pages wait for each other as before: writing on the other side comes first.
            if (jump || surface !is PagedCanvasView || split.split.open) { session.load(); restore() }
            else session.load(saved?.regionKey) { restore(); firstPagesShown = true }
            pagesRailOpen = surface is PagedCanvasView && saved?.pagesRailOpen == true
            railPreferenceLoaded = true
        }
        loaded = true
        split.loaded(pane.second, OpenPane(notebookId, surface, session::flush, { !viewOnlyNow }, { notesHidden }, { hideNotesNow(it) }))
        noteJump?.let { j -> if (j.pageId != null || j.pageIndex != null || j.spot != null) surface.post { showPlace(surface, j.pageId, j.pageIndex, j.spot) } }
        taskJump?.regionKey?.let { key -> surface.post { surface.showTaskPlace(key, taskJump.markId) } }
    }

    /** Remembers position, zoom, zoom lock and Pages rail (this tablet only). */
    fun saveView() {
        if (!loaded || !railPreferenceLoaded || app.library.state.value.notebook(notebookId) == null) return // still the opening view, not where the user left it (or empty side notes)
        val view = surface.currentView(zoomLocked)?.copy(pagesRailOpen = pagesRailOpen) ?: return
        val trail = Places.trail(notebookId)
        app.appScope.launch(DiskDispatcher) { app.viewStates.put(notebookId, view); app.placeTrails.put(notebookId, trail) }
    }
    val saveViewNow by rememberUpdatedState(::saveView)
    SideEffect {
        (surface as? PagedCanvasView)?.onPageResized = { pageId, dx, dy ->
            session.resizeChanged()
            Places.shiftPage(notebookId, pageId, dx, dy)
            saveViewNow()
        }
    }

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

    /** Opens a linked or related note, leaving a way back here. */
    fun followNote(id: String, pageId: String?, pageIndex: Int?, spot: LinkTarget.Spot? = null) {
        if (app.library.state.value.notebook(id) == null) return
        commitTyping()
        if (split.showElsewhere(pane.second, id, pageId, pageIndex, spot)) return // it's open beside this one
        if (id == notebookId) {
            val key = pageId ?: pageIndex?.let { (surface as? PagedCanvasView)?.pageList()?.getOrNull(it)?.id }
            if (key == null && spot == null) return
            surface.jumping(always = true) { showPlace(surface, key, null, spot) }
        } else {
            surface.placeNow()?.let { Places.followed(stopHere(it).copy(view = null), id) }
            NoteJump.open(NoteJump.Target(id, pageId, pageIndex, spot))
            onOpenNotebook(id)
        }
    }

    /** This notebook's pages as they are now; none on a canvas. */
    fun ownPages() = (surface as? PagedCanvasView)?.pageList()?.map { it.id }.orEmpty()

    /** Goes where a link leads. */
    fun openLink(mark: LinkMarkElement) {
        when (val to = mark.target(notebookId)) {
            is LinkTarget.ExternalUrl -> openLinkUrl(context, to.url)
            is LinkTarget.InternalPage -> followNote(notebookId, to.pageId, null, to.spot)
            is LinkTarget.Notebook -> followNote(to.notebookId, to.pageId, null, to.spot)
        }
    }

    /** Opens a link, or its card when what it leads to is gone. */
    fun tapLink(key: String, mark: LinkMarkElement, x: Float, y: Float) {
        val atRevision = layerRevision
        scope.launch {
            val missing = linkTarget(app, mark, notebookId, ownPages()).targetMissing
            if (atRevision != layerRevision) return@launch
            if (missing) linkTap = LinkTap(key, mark, x, y) else openLink(mark)
        }
    }

    SideEffect {
        // A tap opens the link; with that switched off (Settings), it only offers to while writing. Holding always shows the card.
        surface.linkTapsAnywhere = settings.tapOpensLinks
        surface.onRecordingTap = { _, mark -> commitTyping(); playPlaced(mark) }
        surface.onRecordingHold = { key, mark, x, y -> recordingHeld = RecordingHold(key, mark, x, y) }
        surface.onLinkMarkHold = { key, mark, x, y -> linkTap = LinkTap(key, mark, x, y) }
        surface.onLinkMarkTap = { key, mark, x, y -> if (viewOnly || tool == Tool.LASSO || settings.tapOpensLinks) tapLink(key, mark, x, y) else linkTap = LinkTap(key, mark, x, y) }
        surface.linkMarkName = { mark ->
            when (val to = mark.target(notebookId)) {
                is LinkTarget.ExternalUrl -> to.url.removePrefix("mailto:").removePrefix("https://").removePrefix("http://")
                is LinkTarget.InternalPage -> to.pageId?.let { surface.regionNumber(it) }?.let { "Page $it" } ?: if (surface is PagedCanvasView) "A deleted page" else "A place on this canvas"
                is LinkTarget.Notebook -> app.library.state.value.notebook(to.notebookId)?.title ?: "A deleted note"
            }
        }
    }

    /** Goes to a place in this notebook, with the pill that leads back to where the user was. */
    fun goWithWayBack(canvas: PagedCanvasView, page: Int, y: Float?) {
        commitTyping()
        canvas.jumping(always = true) { canvas.showPlaceOnPage(page, y) }
    }

    // Where the drag of the fast-scroll handle began.
    var flyFrom by remember(notebookId) { mutableStateOf<InkSurfaceView.Left?>(null) }
    fun flyStart(canvas: PagedCanvasView) {
        commitTyping()
        flyFrom = canvas.placeNow()
    }
    fun flyEnd(canvas: PagedCanvasView) {
        flyFrom?.let { canvas.onJumped(it, false) }
        flyFrom = null
    }

    SideEffect {
        surface.typedNote = stickyEditing?.element
        surface.onReferenceTap = { _, note ->
            commitTyping()
            val link = note.link
            if (link == null || !surface.hasPassage(link)) Toast.makeText(context, "The page of this passage isn't in this notebook", Toast.LENGTH_SHORT).show()
            else {
                if (surface.isInView(link.region, link.bounds)) surface.showPassage(link)
                else surface.jumping(always = true) { surface.showPassage(link) }
            }
        }
        surface.onPassageTap = { key, note ->
            commitTyping()
            val open = note.opened()
            if (note.folded) surface.toggleSticky(key, note)
            if (!surface.isNoteInView(key, open)) surface.jumping(always = true) { surface.showNote(key, open) }
            else if (!note.folded) surface.showNote(key, open)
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
                    goWithWayBack(canvas, to, l.y)
                }
            }
        }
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
        linkAnchor = InkSurfaceView.LinkAnchor(area, (typed.fontSize * 1.1f).coerceIn(13f, 20f), objects = setOf(typed.id))
    }

    // Save when the app goes to the background, and when this screen closes.
    val lifecycleOwner = LocalLifecycleOwner.current
    DisposableEffect(lifecycleOwner, session) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_STOP) { typedBefore = textEditing?.element?.id ?: typedBefore; commitTextNow(); surface.landInk(); session.flush(); saveViewNow(); app.recordings.pause() }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose {
            lifecycleOwner.lifecycle.removeObserver(observer)
            commitTextNow()
            surface.landInk()
            // It may be kept for its tab: nothing half done stays on it.
            surface.clearSelection()
            surface.clearPrintedArea()
            surface.clearTextSelection()
            surface.clearTableSelection()
            surface.endShapeEdit()
            surface.setSearchHighlights(emptyList(), 0, scroll = false)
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
    // Drive sync leaves a notebook alone while it's open here.
    DisposableEffect(notebookId) {
        OpenNotebooks.ids += notebookId
        pane.ready.opened(notebookId, surface)
        onDispose {
            // Kept for its tab, or closed: that closes the PDF files and frees their bitmaps.
            val leaving = ReadyNotebook.Kept(notebookId, surface, session, zoomLocked, pagesRailOpen)
            if (pane.second || !loaded || !pane.ready.keep(leaving)) leaving.close()
            OpenNotebooks.ids -= notebookId
            app.ai.requestIndex() // read what was written
            app.notesFolder.request(io.github.parthkinkar.openink.folder.NotesFolderManager.CLOSE_DELAY_MS)
            app.originals.request()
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
    LaunchedEffect(settings.toolOrder, settings.hiddenTools) { tools.toolsNow = null }
    LaunchedEffect(settings.toolbarReset) { if (settings.toolbarReset) { tools.bar(EditorBar.TOOLS).onLayout(null); app.settings.toolbarResetDone() } }
    val toolOrder = tools.toolsNow?.first ?: settings.toolOrder
    val hiddenTools = tools.toolsNow?.second ?: settings.hiddenTools
    val visibleTools = toolOrder.filter { it !in hiddenTools }
    fun BarLayout.asInSettings() = withTools(toolOrder.map { it.name }, hiddenTools.mapTo(HashSet()) { it.name })
    val dockStandard = remember(toolOrder, hiddenTools) { ToolBarStandard.asInSettings() }
    val dockLayout = remember(tools.bars, dockStandard) { tools.bars[EditorBar.TOOLS]?.completed(ToolBarStandard)?.asInSettings() ?: dockStandard }
    val dockBar = BarSaved(dockLayout) { new ->
        // Reset brings the places back; which tools are hidden, and their order, is reset in Settings.
        val l = new ?: ToolBarStandard
        fun tools(ids: List<String>) = ids.mapNotNull { id -> ToolId.entries.firstOrNull { it.name == id } }
        val hidden = if (new == null) hiddenTools else tools(l.hidden).toSet()
        val order = if (new == null) toolOrder else tools(l.bar + l.menu).let { shown -> val it = shown.iterator(); toolOrder.map { t -> if (t in hidden || !it.hasNext()) t else it.next() } }.distinct().let { o -> o + toolOrder.filter { it !in o } }
        when {
            ToolId.entries.all { it in hidden } -> Toast.makeText(context, "One tool has to stay", Toast.LENGTH_SHORT).show()
            else -> {
                if ((hidden - hiddenTools).isNotEmpty()) Toast.makeText(context, "Hidden. Bring it back in Settings → Toolbar", Toast.LENGTH_SHORT).show()
                tools.bar(EditorBar.TOOLS).onLayout(new)
                if (order != toolOrder || hidden != hiddenTools) { tools.toolsNow = order to hidden; app.settings.setTools(order, hidden) }
            }
        }
    }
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
        colors = colors.mapValues { (kind, c) -> if (kind == WidthKind.SHAPE) c else c.inPalette(light, dark, palette) }
        textColor = textColor.inPalette(light, dark, palette)
        shapeLooks = shapeLooks.mapColors { Color(it).inPalette(light, dark, palette).toArgb() }
    }
    val paneShapeLook = shapeLook.copy(colorArgb = Color(shapeLook.colorArgb).inPalette(light, dark, palette).toArgb())
    val paneColors = colors.mapValues { (_, c) -> c.inPalette(light, dark, palette) } + (WidthKind.SHAPE to Color(paneShapeLook.colorArgb))

    // The elements panel is moved with many small steps: saved when it rests.
    LaunchedEffect(active, tools.elementsTab, tools.elementsPlace, tools.elementsPack) {
        if (!active || (ToolMemory.elementsTab == tools.elementsTab && ToolMemory.elementsPlace == tools.elementsPlace && ToolMemory.elementsPack == tools.elementsPack)) return@LaunchedEffect
        delay(400)
        ToolMemory.elementsTab = tools.elementsTab
        ToolMemory.elementsPlace = tools.elementsPlace
        ToolMemory.elementsPack = tools.elementsPack
        app.settings.saveToolChoices(ToolMemory.toJson())
    }

    // Push toolbar choices into the canvas whenever any of them changes. (Keys make this re-run on
    // change; a plain SideEffect would miss changes made inside the toolbar's own composable scope.)
    LaunchedEffect(surface, loaded, active, tool, colors, paneColors, settings.penPressure, widths, eraserMode, eraserSize, eraserFilter, lassoFilter, lassoTouch, tools.lassoLocked, tools.shotMode, tools.shotBackground, tools.keepAspect, tools.shapeAspect, tools.selectionBar, tools.shapeBar, tools.bars, settings.eraserGrows, stylusOnly, selectMode, viewOnly, shapeKind, recentShape, lineStyle, shapeLooks, paneShapeLook, penType, nibAngle, penPressures, favouritePens, textStyle, textColor, optionsOpen, laser, sticky, ruler, tableStyle, tape) {
        if (active) {
            ToolMemory.colors = colors
            ToolMemory.widths = widths
            ToolMemory.eraserMode = eraserMode
            ToolMemory.eraserSize = eraserSize
            ToolMemory.eraserFilter = eraserFilter
            ToolMemory.lassoFilter = lassoFilter
            ToolMemory.lassoTouch = lassoTouch
            ToolMemory.shotBackground = tools.shotBackground
            ToolMemory.keepAspect = tools.keepAspect
            ToolMemory.shapeAspect = tools.shapeAspect
            ToolMemory.selectionBar = tools.selectionBar
            ToolMemory.shapeBar = tools.shapeBar
            ToolMemory.bars = tools.bars
            ToolMemory.lassoLocked = tools.lassoLocked
            ToolMemory.stylusOnly = stylusOnly
            ToolMemory.selectMode = selectMode
            ToolMemory.tape = tape
            ToolMemory.shapeKind = shapeKind
            ToolMemory.recentShape = recentShape
            ToolMemory.lineStyle = lineStyle
            ToolMemory.shapeLooks = shapeLooks
            ToolMemory.penType = penType
            ToolMemory.nibAngle = nibAngle
            ToolMemory.penPressures = penPressures
            ToolMemory.favouritePens = favouritePens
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
        surface.eraserFilter = eraserFilter
        surface.lassoFilter = lassoFilter
        surface.lassoTouch = lassoTouch
        if (tool != Tool.LASSO) tools.shotMode = false
        surface.shotMode = tools.shotMode
        surface.keepAspect = tools.keepAspect
        surface.keepShapeAspect = tools.shapeAspect
        surface.lassoLocked = tools.lassoLocked
        surface.eraserGrows = settings.eraserGrows
        surface.stylusOnly = stylusOnly
        surface.selectMode = selectMode
        surface.viewOnly = viewOnly || !loaded
        surface.tapeStyle = tape
        surface.shapeKind = shapeKind
        surface.shapeLineStyle = paneShapeLook.lineStyle
        surface.shapeFillArgb = paneShapeLook.fillArgb
        surface.shapeBorder = paneShapeLook.border
        surface.laser = laser
        surface.ruler = if (active) ruler else ruler.copy(on = false)
        rulerAngle = ruler.angle
        surface.shapeColorArgb = paneShapeLook.colorArgb
        surface.shapeWidthPt = paneShapeLook.width
        // A selection only lives while the lasso tool is active.
        if (tool != Tool.LASSO) surface.clearSelection()
        val widthKind = if (tool == Tool.HIGHLIGHTER) WidthKind.HIGHLIGHTER else penType.kind
        surface.brush = Brushes.create(tool, paneColors.getValue(colorKind).toArgb(), widths.getValue(widthKind).current, penSpec(penType))
    }
    SideEffect {
        surface.onPenAfterNote = {
            val back = if (tool == Tool.TEXT) textReturn else stickyReturn.takeIf { stickyEditing != null }
            if (back == null) false else {
                commitText()
                commitSticky()
                tool = back
                // The canvas needs them for this touch already; the effect above comes after it.
                val kind = if (back == Tool.HIGHLIGHTER) WidthKind.HIGHLIGHTER else penType.kind
                surface.tool = back
                surface.brush = Brushes.create(back, paneColors.getValue(colorKindOf(back)).toArgb(), widths.getValue(kind).current, penSpec(penType))
                true
            }
        }
    }

    // What opens under a hovering pen: a tool's settings bar, and the notebooks under Back.
    val hoverScope = rememberCoroutineScope()
    // A card or menu opened from the settings bar takes the window's focus: the bar waits for it.
    val windowInfo = androidx.compose.ui.platform.LocalWindowInfo.current
    val toolHover = remember(windowInfo) { HoverOpen<Tool>(hoverScope, busy = { !windowInfo.isWindowFocused }) { app.settings.state.value.hoverDelayMs.toLong() } }
    val backHover = remember { HoverOpen<Unit>(hoverScope) { app.settings.state.value.hoverDelayMs.toLong() } }
    LaunchedEffect(active, viewOnly, settings.hoverTools, settings.hoverNotebooks) {
        if (!active || viewOnly || !settings.hoverTools) toolHover.close()
        if (!active || !settings.hoverNotebooks) backHover.close()
    }

    // The first time a pen comes near the page, fingers stop drawing, so a resting hand leaves no marks.
    SideEffect {
        surface.hoverDot = settings.hoverDot
        surface.onShot = { shot = it; tools.shotMode = false }
        surface.onLassoFiltered = { Toast.makeText(context, "Nothing there that the lasso is set to pick up", Toast.LENGTH_SHORT).show() }
        surface.onPenDown = { toolHover.close(); backHover.close() }
        surface.onPenOverPage = { toolHover.pageSeen(); backHover.pageSeen() }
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
        surface.setNight(nightMode, settings.nightInvertPictures, settings.nightBlackPaper, InksOnDark)
        NightLook.changes++
        viewportTick++ // what's being typed changes its colours too
    }

    // Where the floating bars are, so pages are laid out next to them, not under them.
    val position = settings.toolbarPosition
    val stockChrome = when {
        viewOnly -> ChromeDp(top = BarSpan)
        position == ToolbarPosition.TOP -> ChromeDp(top = BarSpan)
        position == ToolbarPosition.BOTTOM -> ChromeDp(top = BarSpan, bottom = BarSpan)
        position == ToolbarPosition.LEFT -> ChromeDp(left = BarSpan, top = BarSpan)
        else -> ChromeDp(top = BarSpan, right = BarSpan)
    }.let { c ->
        // Only the bars along the screen edges this pane touches.
        ChromeDp(c.left.takeIf { area.atLeft } ?: 0.dp, c.top.takeIf { area.atTop } ?: 0.dp, c.right.takeIf { area.atRight } ?: 0.dp, c.bottom.takeIf { area.atBottom } ?: 0.dp)
    }
    // The rail is pane-local; global toolbars can reach over either pane. Reserve
    // both possible bar lanes while the rail is open (including transient hover
    // options), rather than shifting the paper every time an options popup appears.
    val editableBarsMayReachPane = !active || !viewOnly
    val twoBars = BarSpan * 2
    val railBarChrome = ChromeDp(
        left = if (area.atLeft && editableBarsMayReachPane && position == ToolbarPosition.LEFT) twoBars else 0.dp,
        top = if (area.atTop) BarSpan + (if (editableBarsMayReachPane && position == ToolbarPosition.TOP) BarSpan else 0.dp) else 0.dp,
        right = if (area.atRight && editableBarsMayReachPane && position == ToolbarPosition.RIGHT) twoBars else 0.dp,
        bottom = if (area.atBottom && editableBarsMayReachPane && position == ToolbarPosition.BOTTOM) twoBars else 0.dp,
    )
    val paneWidth = with(density) { area.rect.width.toDp() }
    val paneHeight = with(density) { area.rect.height.toDp() }
    val railGap = 6.dp
    val railLeft = railBarChrome.left + railGap
    // The canvas itself keeps two 20-dp desk margins. The fast-scroll handle shows beside
    // the rail while scrolling, over the paper's edge like it does without the rail.
    val railWidth = PagesBarSize.of(paneWidth.value, (paneWidth - railLeft - railGap - railBarChrome.right).value).dp
    // The existing viewport chip may be top-right (bottom toolbar) or along the
    // bottom. Back-link and split pills also occupy that bottom lane. Keep the rail
    // out of it without moving those stock controls or changing their actions.
    val railTop = maxOf(railBarChrome.top + railGap,
        if (!viewOnly && position == ToolbarPosition.BOTTOM) BarSpan + 50.dp else 0.dp)
    val railPlayerShown = if (pagesRailOpen) app.recordings.player.collectAsState().value?.notebookId == notebookId else false
    val railBottom = railBarChrome.bottom + when {
        railPlayerShown -> 150.dp
        !Places.trail(notebookId).isEmpty -> 104.dp
        else -> 60.dp
    }
    val railHeight = (paneHeight - railTop - railBottom).coerceAtLeast(0.dp)
    val railFits = railWidth > 0.dp && railHeight >= 100.dp
    val railInPane = loaded && railPreferenceLoaded && pagesRailOpen && surface is PagedCanvasView && railFits
    // A full manager overlays this pane. Leave its underlying rail preference and
    // viewport untouched; stop producing rail thumbnails until it closes again.
    val railDrawn = railInPane && !showPageManager
    val railEnd = railLeft + railWidth + railGap
    val chrome = if (railInPane) ChromeDp(
        left = railEnd,
        top = railBarChrome.top,
        right = railBarChrome.right,
        bottom = railBarChrome.bottom,
    ) else stockChrome
    LaunchedEffect(surface, chrome) {
        with(density) { surface.setChromeInsets(chrome.left.toPx(), chrome.top.toPx(), chrome.right.toPx(), chrome.bottom.toPx()) }
    }
    // The tool's own bar beside the toolbar (an open Pages bar has left room for it already).
    val toolBarSpan = if (!viewOnly && !railInPane && (optionsOpen || elementsBar)) BarSpan else 0.dp
    // Where the bar of something selected may go: clear of the tool's own bar too.
    val selectionRoom = when (position) {
        ToolbarPosition.TOP -> chrome.copy(top = chrome.top + toolBarSpan)
        ToolbarPosition.BOTTOM -> chrome.copy(bottom = chrome.bottom + toolBarSpan)
        ToolbarPosition.LEFT -> chrome.copy(left = chrome.left + toolBarSpan)
        ToolbarPosition.RIGHT -> chrome.copy(right = chrome.right + toolBarSpan)
    }
    LaunchedEffect(surface, toolBarSpan, position, area.atLeft, area.atTop, area.atRight, area.atBottom) {
        val px = with(density) { toolBarSpan.toPx() }
        fun on(side: ToolbarPosition, touches: Boolean) = if (position == side && touches) px else 0f
        surface.setToolBarInsets(on(ToolbarPosition.LEFT, area.atLeft), on(ToolbarPosition.TOP, area.atTop), on(ToolbarPosition.RIGHT, area.atRight), on(ToolbarPosition.BOTTOM, area.atBottom))
    }
    LaunchedEffect(surface, railDrawn) {
        railTracking[0] = railDrawn
        if (railDrawn) (surface as? PagedCanvasView)?.let(::refreshRailPages)
        else {
            railPages = emptyList()
            railThumbnailVersions = emptyMap()
            railDrafts.clear()
        }
    }
    fun setPagesRail(open: Boolean) {
        if (surface !is PagedCanvasView || !loaded || !railPreferenceLoaded || open == pagesRailOpen || !surface.canChangeRailLayout()) return
        commitTyping()
        pagesRailOpen = open
        // The preference changes only on the user's explicit action. View state
        // is saved using the same existing tablet-local serial disk dispatcher.
        saveView()
        if (open && !railFits) Toast.makeText(context, "Widen this pane to show the Pages bar.", Toast.LENGTH_SHORT).show()
    }
    // Around the pages: the same colour as the library's background.
    val deskColor = MaterialTheme.colorScheme.surfaceContainerLow.toArgb()
    LaunchedEffect(surface, darkUi, deskColor, nightMode, settings.nightBlackPaper) {
        (surface as? PagedCanvasView)?.apply {
            // A light desk around dark pages would glare, so night mode darkens it in light app mode too.
            darkDesk = darkUi || nightMode
            deskArgb = when {
                nightMode && settings.nightBlackPaper -> NightMode.BLACK_DESK
                nightMode && !darkUi -> NightMode.DESK
                else -> deskColor
            }
        }
    }
    LaunchedEffect(surface, notesHidden) { surface.notesHidden = notesHidden }

    // ---- Send to notes ---------------------------------------------------------------------------

    val hasPdf = viewportTick.let { (surface as? PagedCanvasView)?.hasPdf() == true }
    // To what's beside this notebook; with nothing there yet, PDFs open their side notes for it.
    val canSend = if (pane.second) !split.sideNotes else split.split.open || hasPdf
    LaunchedEffect(surface, canSend, hasPdf, tool, viewOnly) {
        surface.offersPrinted = (canSend || hasPdf) && tool == Tool.LASSO && !viewOnly
        if (!surface.offersPrinted) surface.clearPrintedArea()
    }
    fun sourceAt(regionKey: String?) =
        if (surface is PagedCanvasView && regionKey != null) io.github.parthkinkar.openink.model.PageSource(notebookId, regionKey, surface.regionNumber(regionKey) ?: 1)
        else io.github.parthkinkar.openink.model.PageSource(notebookId, "", 1)
    fun sendSelection() {
        val job = surface.sendJob() ?: return
        (surface as? PagedCanvasView)?.keepPage(job.regionKey)
        split.send(SplitState.Sending(pane.second, sourceAt(job.regionKey), job.y, (surface as? PagedCanvasView)?.pageTopOffset(job.regionKey) ?: 0f) { to -> job.toNote(app, notebookId, to) })
        surface.clearSelection()
        surface.clearPrintedArea()
    }
    fun sendText() {
        val text = surface.selectedText()?.takeIf { it.isNotBlank() } ?: return
        val key = surface.textSelectionRegionKey()
        val y = key?.let { k -> surface.textSelectionDocBounds()?.let { it.top - (surface.regionOrigin(k)?.second ?: 0f) } }
        split.send(SplitState.Sending(pane.second, sourceAt(key), y, key?.let { (surface as? PagedCanvasView)?.pageTopOffset(it) } ?: 0f) { io.github.parthkinkar.openink.canvas.SentNote.Text(text) })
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
    var pickedPictures by remember(notebookId) { mutableStateOf<List<android.net.Uri>>(emptyList()) }
    var picturesBusy by remember(notebookId) { mutableStateOf<String?>(null) }

    /** Copies the picked pictures into the notebook, then puts them on the page, or each on a new page after this one. */
    fun insertPictures(uris: List<android.net.Uri>, onePerPage: Boolean) {
        val destination = surface.activeLayerId ?: return
        val revision = layerRevision
        scope.launch {
            val imported = ArrayList<io.github.parthkinkar.openink.storage.NotebookStore.ImportedImage>()
            try {
                uris.forEachIndexed { i, uri ->
                    if (uris.size > 1) picturesBusy = "Inserting picture ${i + 1} of ${uris.size}…"
                    withContext(DiskDispatcher) {
                        runCatching { app.notebookStore.importImage(notebookId, ImageDecoder.createSource(context.contentResolver, uri)) }.getOrNull()
                    }?.let { imported += it }
                }
            } finally {
                picturesBusy = null
            }
            val failed = uris.size - imported.size
            if (failed > 0) {
                val text = if (uris.size == 1) "Couldn't open that picture" else "Couldn't open $failed of the ${uris.size} pictures"
                Toast.makeText(context, text, Toast.LENGTH_LONG).show()
            }
            if (imported.isEmpty() || revision != layerRevision || destination != surface.activeLayerId) return@launch
            val paged = surface as? PagedCanvasView
            val sized = imported.map { it.name to PictureGrid.Size(it.widthPx * 0.5f, it.heightPx * 0.5f) }
            if (onePerPage && paged != null) {
                paged.jumping { paged.addPicturePages(paged.currentPageIndex(), sized) }
                return@launch
            }
            tool = Tool.LASSO // so what's new is selected and can be moved/resized right away
            if (imported.size == 1) {
                val (cx, cy) = surface.visibleCenterAndSize().toList()
                surface.insertElement(pictureElement(imported[0]), cx, cy)
            } else surface.insertPictures(sized)
        }
    }
    val pickImage = rememberLauncherForActivityResult(remember { PickPictures() }) { picked ->
        if (picked.isEmpty() || surface.activeLayerId == null) return@rememberLauncherForActivityResult
        // Tablets without Android's photo picker open the file picker, which knows no limit.
        if (picked.size > MAX_PICTURES) Toast.makeText(context, "Only the first $MAX_PICTURES pictures are inserted", Toast.LENGTH_LONG).show()
        val uris = picked.take(MAX_PICTURES)
        if (uris.size > 1 && surface is PagedCanvasView) pickedPictures = uris else insertPictures(uris, onePerPage = false)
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
            // The panel is there in every notebook, so what's copied from a locked one stays out of it.
            if (!app.library.state.value.isLocked(notebookId)) app.appScope.launch(DiskDispatcher) { app.clipboard.add(strokes, elements, dir, w, h) }
        }
    }

    // Long press selects or pastes with the lasso just for that: the tool comes back when the
    // selection goes away. Null = not borrowed.
    var lassoReturn by remember { mutableStateOf<Tool?>(null) }
    LaunchedEffect(tool) { if (tool != Tool.LASSO) lassoReturn = null }
    LaunchedEffect(selectionTick, shapeTick) {
        val back = lassoReturn
        if (back != null && tool == Tool.LASSO && !surface.hasSelection() && surface.editedShape() == null) { lassoReturn = null; tool = back }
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
        val destination = surface.activeLayerId ?: return
        val revision = layerRevision
        scope.launch {
            val content = withContext(DiskDispatcher) { app.clipboard.read(entry.id) }
            if (content == null) { Toast.makeText(context, "Couldn't read that copy", Toast.LENGTH_SHORT).show(); return@launch }
            if (revision != layerRevision || destination != surface.activeLayerId || viewOnlyNow) return@launch
            InkClipboard.set(content.strokes, content.elements, content.assetDir, content.width, content.height, copiedAt = entry.time)
            withLasso { if (at != null) surface.pasteAt(at.first, at.second) else surface.paste() }
        }
    }

    /** Puts something from the elements library on the page, selected: where it was dropped ([at], pixels), or in the middle. */
    fun insertFromLibrary(item: io.github.parthkinkar.openink.storage.LibraryItem, at: androidx.compose.ui.geometry.Offset?) {
        if (viewOnlyNow) return
        if (item.copied) {
            clipEntries.firstOrNull { it.asItem().id == item.id }?.let { pasteEntry(it, at?.let { p -> surface.docPoint(p.x, p.y) }) }
            return
        }
        val destination = surface.activeLayerId ?: return
        val revision = layerRevision
        scope.launch {
            val content = withContext(DiskDispatcher) { app.elements.read(item.id) }
            if (content == null) { Toast.makeText(context, "Couldn't read that element", Toast.LENGTH_SHORT).show(); return@launch }
            // Loading a saved element is asynchronous, just like pasting a clipboard entry.
            // Never land it on a different layer or in a pane that has become read-only.
            if (revision != layerRevision || destination != surface.activeLayerId || viewOnlyNow || surface.viewOnly) return@launch
            val (cx, cy, vw, vh) = surface.visibleCenterAndSize().toList()
            val (x, y) = at?.let { surface.docPoint(it.x, it.y) } ?: (cx to cy)
            val size = io.github.parthkinkar.openink.storage.LibraryPlacing.scale(content.width, content.height, surface.zoomPercent() / 100f, vw, vh)
            withLasso { surface.insertCopy(content.strokes, content.elements, content.assetDir, content.width, content.height, x, y, size) }
            // Only for the order in Recent: with a full disk it's left out.
            app.appScope.launch(DiskDispatcher) { runCatching { app.elements.markUsed(item.id) } }
        }
    }

    // Where the library's panel is on the screen, while it's open.
    val panelAt = remember { arrayOf<androidx.compose.ui.geometry.Rect?>(null) }

    /** Something was dragged from the library bar and let go [at] this place on the screen: the page takes it, the panel over it doesn't. */
    fun dropFromLibrary(item: io.github.parthkinkar.openink.storage.LibraryItem, at: androidx.compose.ui.geometry.Offset) {
        if (panelAt[0]?.contains(at) == true) return
        val corner = IntArray(2).also(surface::getLocationOnScreen)
        val x = at.x - corner[0]
        val y = at.y - corner[1]
        if (x >= 0 && y >= 0 && x < surface.width && y < surface.height) insertFromLibrary(item, androidx.compose.ui.geometry.Offset(x, y))
    }

    // The "Paste" bubble after a long press on empty paper: where, and what it would paste.
    var pasteOffer by remember { mutableStateOf<Pair<FloatArray, PasteSource>?>(null) }
    LaunchedEffect(layerRevision) { pasteOffer = null }
    fun offerPaste(): Boolean {
        if (surface.activeLayerId == null) return false
        val source = findPasteSource(context, clipEntries) ?: return false
        pasteOffer = surface.lastLongPress.copyOf() to source
        return true
    }
    fun doPaste(where: FloatArray, source: PasteSource) {
        val destination = surface.activeLayerId ?: return
        val revision = layerRevision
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
                if (revision != layerRevision || destination != surface.activeLayerId) return@launch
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

    // A favourite saved on light paper is the same pen on dark paper, where its colour has a lighter twin.
    val penInUse = FavouritePen(penType, colors.getValue(penType.kind).toArgb(), widths.getValue(penType.kind).current, lineStyle, nibAngle, penSpec(penType).pressure).clean()
        .let { now -> favouritePens.firstOrNull { now == it.copy(colorArgb = Color(it.colorArgb).inPalette(light, dark, palette).toArgb()) } ?: now }
    fun showElements(on: Boolean) {
        commitTyping()
        elementsPanel = on
        if (on) { tasksPanel = false; relatedPanel = false; marksPanel = false; aiPanel = null }
    }

    /** The toolbar's state with [shown] as the tool: the one in use, or the one the pen hovers over. */
    fun toolbarStateFor(shown: Tool, rulerBar: Boolean, library: Boolean = false) = ToolbarState(
        tool = shown, onTool = { if (it == Tool.TEXT) textReturn = null; tool = it; elementsBar = false }, penErasing = penErasing,
        color = if (colorKindOf(shown) == WidthKind.SHAPE) Color(shapeLook.colorArgb) else colors.getValue(colorKindOf(shown)),
        onColor = {
            if (colorKindOf(shown) == WidthKind.SHAPE) {
                shapeLooks = shapeLooks.withLook(shapeKind) { look -> look.withColor(shapeKind, it.toArgb()) }
            } else {
                colors = colors + (colorKindOf(shown) to it)
            }
        }, palette = palette, paletteId = paletteId,
        widths = widths + (WidthKind.SHAPE to widths.getValue(WidthKind.SHAPE).use(shapeLook.width)),
        onWidths = { kind, p ->
            widths = widths + (kind to p)
            if (kind == WidthKind.SHAPE) shapeLooks = shapeLooks.withLook(shapeKind) { it.copy(width = p.current) }
        },
        penType = penType, onPenType = { penType = it }, penColor = { colors.getValue(it.kind) },
        nibAngle = nibAngle, onNibAngle = { nibAngle = it },
        favouritePens = favouritePens, onFavouritePens = { favouritePens = it },
        onFavouritePen = { pen ->
            penType = pen.type
            colors = colors + (pen.type.kind to Color(pen.colorArgb).inPalette(light, dark, palette))
            widths = widths + (pen.type.kind to widths.getValue(pen.type.kind).use(pen.width))
            if (pen.type == PenType.BALLPOINT) lineStyle = pen.lineStyle
            if (pen.type == PenType.CALLIGRAPHY) nibAngle = pen.nibAngle
            setPenPressure(pen.type, pen.pressure)
        },
        favouriteColor = { Color(it.colorArgb).inPalette(light, dark, palette) },
        penInUse = penInUse,
        lineStyle = lineStyle, onLineStyle = { lineStyle = it },
        night = nightShown,
        eraserMode = eraserMode, onEraserMode = { eraserMode = it },
        eraserSize = eraserSize, onEraserSize = { eraserSize = it },
        scribbleToErase = settings.scribbleToErase, onScribbleToErase = app.settings::setScribbleToErase,
        onPenPressure = { setPenPressure(penType, it) },
        pixelsPerPoint = { surface.pixelsPerPoint }, fingersDraw = !stylusOnly,
        straightHighlighter = settings.straightHighlighter, onStraightHighlighter = app.settings::setStraightHighlighter,
        holdToStraighten = settings.holdToStraighten, onHoldToStraighten = app.settings::setHoldToStraighten,
        penSmoothing = settings.penSmoothing, onPenSmoothing = app.settings::setPenSmoothing,
        eraserGrows = settings.eraserGrows, onEraserGrows = app.settings::setEraserGrows,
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
        eraserFilter = eraserFilter, onEraserFilter = { eraserFilter = it },
        lassoFilter = lassoFilter, onLassoFilter = { lassoFilter = it },
        lassoTouch = lassoTouch, onLassoTouch = { lassoTouch = it },
        layerScope = layerPolicyNow.scope.takeIf { !layerPolicyNow.notesOnly },
        onLayerScope = ::changeLayerScope,
        shotMode = tools.shotMode, onShotMode = { on ->
            tools.shotMode = on
            if (on) Toast.makeText(context, "Draw around what you want a picture of", Toast.LENGTH_SHORT).show()
        },
        lassoLocked = tools.lassoLocked, onLassoLocked = { tools.lassoLocked = it },
        settingsFor = tools.settingsFor, settingsAt = tools.settingsAt, onSettingsShown = { tools.settingsFor = null },
        onToolSettings = { id, at ->
            elementsBar = false
            if (id == ToolId.RULER) ruler = ruler.copy(on = true)
            tools.rulerBar = id == ToolId.RULER
            optionsOpen = true
            tools.settingsAt = at
            tools.settingsFor = id
        },
        shapeKind = shapeKind, onShapeKind = { shapeKind = it; recentShape = recentShape(it, recentShape, shapeLooks.pins) }, recentShape = recentShape,
        shapeLineStyle = shapeLook.lineStyle, onShapeLineStyle = { s -> shapeLooks = shapeLooks.withLook(shapeKind) { it.copy(lineStyle = s) } },
        shapeFill = shapeLook.fillArgb, shapeBorder = shapeLook.border,
        onShapeColours = { sc -> shapeLooks = shapeLooks.withLook(shapeKind) { it.withColours(sc) } },
        shapePins = shapeLooks.pins,
        onShapePins = { next ->
            shapeLooks = shapeLooks.withPins(next)
            recentShape = recentAfterPins(shapeKind, recentShape, shapeLooks.pins)
        },
        shapeMemory = shapeLooks.memory,
        onShapeMemory = { m -> shapeLooks = shapeLooks.withMemory(m) },
        textStyle = textStyle,
        onTextStyle = ::changeTextStyle,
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
        rulerBar = rulerBar, onRulerBar = { tools.rulerBar = it },
        clipEntries = clipEntries, clipThumb = { app.clipboard.thumbFile(it.id) },
        onClipPaste = { pasteEntry(it, null) },
        onClipDelete = { e -> app.appScope.launch(DiskDispatcher) { app.clipboard.delete(e.id) } },
        onClipClear = { app.appScope.launch(DiskDispatcher) { app.clipboard.clear() } },
        tape = tape, onTape = { tape = it },
        tableStyle = tableStyle, onTableStyle = { tableStyle = it },
        onInsertTable = {
            val (cx, cy) = surface.visibleCenterAndSize().toList()
            val t = tableStyle.make("size")
            createTable(cx - t.width / 2, cy - t.height / 2, null, null)
        },
        onSticky = { s -> sticky = s; stickyEditing = stickyEditing?.let { it.copy(element = s.applyTo(it.element)) } },
        onTextColor = { c -> textColor = c; textEditing = textEditing?.let { it.copy(element = it.element.copy(colorArgb = c.toArgb())) } },
        optionsOpen = optionsOpen || elementsBar,
        onToggleOptions = { optionsOpen = !(optionsOpen || elementsBar); elementsBar = false },
        canPaste = selectionTick.let { surface.activeLayerId != null && !InkClipboard.isEmpty() },
        onPaste = surface::paste,
        canUndo = canUndo, canRedo = canRedo,
        onUndo = { commitTyping(); surface.undo() }, onRedo = { commitTyping(); surface.redo() },
        elementsOpen = elementsBar || elementsPanel,
        onElements = { commitTyping(); elementsBar = !(elementsBar || elementsPanel); elementsPanel = false },
        onElementsPanel = { elementsBar = true; showElements(true) },
        elementsBar = if (!library) null else { vertical -> LibraryBar(vertical, elementsPanel, onInsert = { insertFromLibrary(it, null) }, onDrop = ::dropFromLibrary, onPanel = { showElements(!elementsPanel) }) },
        onInsertImage = { if (surface.activeLayerId != null) pickImage.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)) },
        canPasteImage = {
            val cm = context.getSystemService(android.content.ClipboardManager::class.java)
            val desc = runCatching { if (cm.hasPrimaryClip()) cm.primaryClipDescription else null }.getOrNull()
            surface.activeLayerId != null && desc != null && (0 until desc.mimeTypeCount).any { desc.getMimeType(it).startsWith("image/") }
        },
        onPasteImage = {
            val (cx, cy) = surface.visibleCenterAndSize().toList()
            doPaste(floatArrayOf(0f, 0f, cx, cy), PasteSource.Picture)
        },
        dockBar = dockBar, dockStandard = dockStandard,
    )
    val toolbarState = toolbarStateFor(tool, rulerBar, library = elementsBar)
    val optionsOut = optionsOpen || elementsBar
    val hoverTool = toolHover.takeIf { settings.hoverTools }
    val barShown = optionsOut || toolHover.shown != null
    val optionsBar: @Composable (Boolean) -> Unit = { vertical ->
        val peeked = toolHover.shown
        Box(
            Modifier.penHover(onOver = { toolHover.enter(HoverArea.OPENED) }, onLeft = { toolHover.leave(HoverArea.OPENED) }, fingers = true, onPress = {
                // A tap in a hovered tool's settings picks that tool too. The bar stays the same
                // one, so the tap goes on to what it was meant for.
                if (peeked != null) { tool = peeked; rulerBar = false; elementsBar = false }
            }),
        ) { ToolOptionsBar(if (peeked == null) toolbarState else toolbarStateFor(peeked, rulerBar = false), vertical) }
    }
    val layerMoveDestinations = remember(surface, layerRevision, selectionTick, shapeTick, tableTick) {
        if (layerPolicyNow.notesOnly) emptyList() else surface.moveLayerDestinations()
    }
    val layerMoveRequestNow = LayerMoveRequest(layerRevision, selectionTick, shapeTick, tableTick)
    val layerMoveValid = moveLayers == layerMoveRequestNow && layerMoveDestinations.isNotEmpty()
    LaunchedEffect(moveLayers, layerMoveValid) {
        if (moveLayers != null && !layerMoveValid) moveLayers = null
    }
    if (loaded && active && !viewOnly) {
        if (showLayers) LayersDialog(
            surface = surface,
            policy = layerPolicyNow,
            hasSelection = layerMoveDestinations.isNotEmpty(),
            onMoveSelection = { showLayers = false; openMoveLayers() },
            onDismiss = { showLayers = false },
        )
        if (layerMoveValid) MoveToLayerDialog(
            policy = layerPolicyNow,
            destinations = layerMoveDestinations,
            onMove = { destination ->
                if (moveLayers == LayerMoveRequest(layerRevision, selectionTick, shapeTick, tableTick) &&
                    destination in surface.moveLayerDestinations() && surface.moveSelectionToLayer(destination)) {
                    moveLayers = null
                } else Toast.makeText(context, "That selection or layer is no longer available", Toast.LENGTH_SHORT).show()
            },
            onDismiss = { moveLayers = null },
        )
    }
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
            layout = tools.bar(EditorBar.RIGHT),
            original = originalPdfHint(notebookId, onePdf = remember(loaded) { (surface as? PagedCanvasView)?.pdfCount() == 1 }), onOriginal = { showOriginal = true },
            pageActions = pageItems(surface, onTemplate = { templateFor = null; showTemplateEditor = true }, onSaveTemplate = { commitTyping(); templatePageId = it }, onResize = { id -> commitTyping(); (surface as? PagedCanvasView)?.editFromPagesBar { resizeFor = id } }, onConfirm = { commitTyping(); pageConfirm = it }),
            pageCaption = (surface as? PagedCanvasView)?.let { p -> viewportTick.let { "PAGE ${p.currentPageIndex() + 1} OF ${p.pageCount()}" } } ?: "CANVAS",
            compact = compactClusters,
            record = RecordButtonUi(recordingNow, recordings.open) { commitTyping(); recordings.open = !recordings.open },
            tasksOpen = tasksPanel,
            onTasks = { commitTyping(); tasksPanel = !tasksPanel; if (tasksPanel) { relatedPanel = false; marksPanel = false; aiPanel = null } },
            relatedOpen = relatedPanel,
            onRelated = { commitTyping(); relatedPanel = !relatedPanel; if (relatedPanel) { tasksPanel = false; marksPanel = false; aiPanel = null } },
            marksOpen = marksPanel,
            onMarks = { commitTyping(); marksPanel = !marksPanel; if (marksPanel) { tasksPanel = false; relatedPanel = false; aiPanel = null } },
            focus = focus,
            focusOpen = focusCard,
            splitOpen = split.split.open,
            onSplit = ::toggleSplit,
            // From the notes beside a PDF it hides what's written on the PDF.
            notesHidden = if (hasPdf) notesHidden else split.pdfSide?.notesHidden?.invoke() == true,
            onNotesHidden = if (hasPdf) ::hideNotes else split.pdfSide?.hideNotes,
            onFocus = { commitTyping(); focusCard = !focusCard },
            onFeatures = { commitTyping(); featurePanel = true },
            onLayers = if (loaded && !viewOnly) ::openLayers else null,
            layerSummary = layerSummary(layerPolicyNow),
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
            onPages = if (surface is PagedCanvasView) ({
                // The original manager remains reachable on a physically tiny pane
                // without changing the remembered rail preference.
                if (loaded && railPreferenceLoaded && !railFits && surface.canChangeRailLayout()) {
                    commitTyping()
                    showPageManager = true
                } else setPagesRail(!pagesRailOpen)
            }) else null,
            pagesOpen = railInPane,
            onSettings = onOpenSettings,
            onSearch = {
                commitTyping()
                searching = !searching
                if (searching) { searchStart = "" to null; searchRun++ } else surface.setSearchHighlights(emptyList(), 0, scroll = false)
            },
            onSummarize = {
                commitTyping()
                aiPanel = if (aiPanel == null) AiPanelSource.Notebook else null
                if (aiPanel != null) marksPanel = false
            },
            notebookId = notebookId,
            onOpenNotebook = { if (it != notebookId) { commitTyping(); onOpenNotebook(it) } },
            layout = tools.bar(EditorBar.LEFT),
            compact = compactClusters,
            backHover = backHover.takeIf { settings.hoverNotebooks },
            pagesLabel = (surface as? PagedCanvasView)?.let { p -> viewportTick.let { "${p.currentPageIndex() + 1} / ${p.pageCount()} pages" } },
        )
    }

    /** Shows a found feature: picks the tool, opens the panel, or lights up the button. */
    fun showFeature(feature: Feature) {
        commitTyping()
        fun say(text: String) = Toast.makeText(context, text, Toast.LENGTH_LONG).show()
        when (val place = feature.place) {
            is Place.InToolbar -> when {
                viewOnly -> { say("Turn off View only first"); Spotlight.light(Spot.VIEW_ONLY) }
                place.tool in hiddenTools -> { say("${place.tool.label} is hidden from the toolbar. Switch it on here"); FeatureJump.setting = "notebooks_tools" }
                else -> {
                    place.tool.canvasTool()?.let { tool = it; optionsOpen = true; rulerBar = false; elementsBar = false }
                    Spotlight.light(place.tool)
                }
            }
            is Place.InNotebook -> {
                val spot = place.spot
                val edits = spot in listOf(Spot.TEMPLATE, Spot.SAVE_TEMPLATE, Spot.EXPORT, Spot.FOLD, Spot.CLEAR, Spot.STYLUS_ONLY)
                val stickies = if (spot == Spot.FOLD) surface.stickyCounts() else 0 to 0
                when {
                    viewOnly && edits -> { say("Turn off View only first"); Spotlight.light(Spot.VIEW_ONLY) }
                    (spot == Spot.PAGES || spot == Spot.SLIM_PAGES || spot == Spot.SAVE_TEMPLATE) && surface !is PagedCanvasView -> say("Only in notebooks with pages")
                    spot == Spot.HIDE_NOTES && !hasPdf && split.pdfSide?.hideNotes == null -> say("Only in notebooks with a PDF")
                    spot == Spot.FOLD && stickies.first + stickies.second == 0 -> say("There are no sticky notes here yet")
                    spot == Spot.PAGES -> showPageManager = true
                    spot == Spot.SLIM_PAGES -> setPagesRail(true)
                    spot == Spot.TEMPLATE -> { templateFor = null; showTemplateEditor = true }
                    spot == Spot.EXPORT -> showExport = true
                    spot == Spot.MARKS -> { marksPanel = true; tasksPanel = false; relatedPanel = false; aiPanel = null }
                    spot == Spot.TASKS -> { tasksPanel = true; marksPanel = false; relatedPanel = false; aiPanel = null }
                    spot == Spot.RELATED -> { relatedPanel = true; marksPanel = false; tasksPanel = false; aiPanel = null }
                    spot == Spot.SUMMARIZE -> { aiPanel = AiPanelSource.Notebook; marksPanel = false; tasksPanel = false; relatedPanel = false }
                    spot == Spot.SEARCH -> { searchStart = "" to null; searchRun++; searching = true }
                    spot == Spot.FOCUS -> focusCard = true
                    // Switches are only shown: whether to turn them on is up to the person.
                    else -> Spotlight.light(spot)
                }
            }
            else -> FeatureJump.show(feature, null)
        }
    }
    // Asked for in the library or Settings.
    val askedFeature = FeatureJump.inNotebook
    LaunchedEffect(askedFeature, loaded, active, railPreferenceLoaded) {
        if (askedFeature != null && loaded && active && railPreferenceLoaded) {
            delay(350)
            FeatureJump.inNotebook = null
            showFeature(askedFeature)
        }
    }
    if (active) LaunchedEffect(Spotlight.names) { if (Spotlight.names.isNotEmpty()) { delay(4000); Spotlight.off() } }

    // The notebook in use is on top, so its bars can reach over the other one.
    Box(Modifier.fillMaxSize().zIndex(if (active) 1f else 0f)) {
      // Everything placed by the page: in this pane's part of the screen (the canvas is under it).
      StylusPreviewHost(
          modifier = Modifier.absoluteOffset { area.rect.topLeft }
              .size(with(density) { area.rect.width.toDp() }, with(density) { area.rect.height.toDp() })
              .clipToBounds()
              .then(if (active && !pane.single) Modifier.border(1.5.dp, Oi.colors.primary.copy(alpha = 0.55f)) else Modifier),
          railPreviewBounds = if (railDrawn) PreviewBounds(
              left = railEnd.value, top = railTop.value,
              right = (paneWidth - railBarChrome.right).value,
              bottom = (paneHeight - railBottom).value,
          ) else null,
          railHost = true,
      ) {
        if (!loaded) {
            if (!firstPagesShown) CircularProgressIndicator(Modifier.align(Alignment.Center))
            else LoadingPagesPill(Modifier.align(Alignment.BottomCenter).padding(bottom = 12.dp))
        }

        // The slim bar uses its own clipped, pane-local rectangle over the canvas.
        // setChromeInsets reserves exactly this space, keeping document and all
        // existing coordinate-based overlays in the same native pane coordinate space.
        if (railDrawn && surface is PagedCanvasView && railPages.isNotEmpty()) key(surface) {
            val currentId = remember(surface, viewportTick, railPages) { surface.currentPageId() }
            /** Only a deliberate tap on the side being used changes its pages, never a palm. */
            fun change(edit: () -> Unit) {
                split.touched(pane.second, stylus = false)
                if (!pane.active) return
                commitTyping()
                surface.editFromPagesBar(edit)
            }
            /** Adds a page and shows it, ready to write on. */
            fun insert(at: Int) = change { surface.insertPage(at); surface.goToPage(at) }
            SlimPagesRail(
                canvas = surface,
                pages = railPages,
                currentPageId = currentId,
                thumbnailVersions = railThumbnailVersions,
                onGoToPage = { id ->
                    // Keep the native cross-pane palm protection: only a deliberate
                    // accepted tap can navigate; browsing the rail never changes page.
                    split.touched(pane.second, stylus = false)
                    if (pane.active) {
                        commitTyping()
                        surface.jumping { surface.goToPagePreservingZoom(id) }
                    }
                },
                onOpenFullPages = {
                    split.touched(pane.second, stylus = false)
                    if (pane.active) { commitTyping(); showPageManager = true }
                },
                editable = !viewOnly,
                onAddPage = { insert(surface.pageCount()) },
                pageMenu = { page, number, size ->
                    PageActionsMenu(
                        number = number, canDelete = railPages.size > 1, size = size, editable = !viewOnly, bookmarked = page.bookmarked,
                        onInsertBefore = { surface.indexOfPage(page.id).takeIf { it >= 0 }?.let { insert(it) } },
                        onInsertAfter = { surface.indexOfPage(page.id).takeIf { it >= 0 }?.let { insert(it + 1) } },
                        onImportPdf = { change { importAfter = page.id } },
                        onDuplicate = { change { surface.indexOfPage(page.id).takeIf { it >= 0 }?.let { surface.duplicatePage(it); surface.goToPage(it + 1) } } },
                        onTemplate = { change { templateFor = page.id; showTemplateEditor = true } },
                        onBookmark = { change { surface.setBookmarked(surface.indexOfPage(page.id), !page.bookmarked) } },
                        onSaveTemplate = { change { templatePageId = page.id } },
                        onAllPages = { change { showPageManager = true } },
                        onDelete = { change { deletingPage = page.id } },
                        onResize = if (!viewOnly && loaded && surface.canResizePage(page.id)) ({ change { resizeFor = page.id } }) else null,
                    )
                },
                modifier = Modifier.align(AbsoluteAlignment.TopLeft)
                    .absoluteOffset { IntOffset(railLeft.roundToPx(), railTop.roundToPx()) }
                    .height(railHeight).clipToBounds(),
                railWidth = railWidth,
            )
        }

        // Actions for the selection, floating next to it.
        val selectionRect = (selectionTick + viewportTick).let { surface.selectionScreenRect() }
        if (!viewOnly && tool == Tool.LASSO && selectionRect != null) {
            val lone = surface.selectedSticky()
            SelectionBarPlacement(selectionRect, selectionRoom) {
                if (linkingNote != null) LinkHereBar { if (lone?.second?.id != linkingNote) surface.lassoPassage()?.let(::linkWaiting) }
                else SelectionActionBar(
                    surface = surface,
                    revision = selectionTick,
                    colors = palette,
                    penSpec = ::penSpec, night = nightShown,
                    onScreenshot = { shot = surface.selectionShot() },
                    aspect = tools.keepAspect, onAspect = { tools.keepAspect = it },
                    onKeep = { keeping = surface.selectionToKeep() },
                    onConvert = { showConvert = true },
                    onSummarize = { aiPanel = AiPanelSource.Lasso; tasksPanel = false; relatedPanel = false; marksPanel = false },
                    onMakeTask = { makeTaskInk = surface.selectedInk() },
                    onLink = { linkAnchor = surface.selectionLinkAnchor() },
                    link = remember(selectionTick) { surface.selectionLink() }?.let { (key, mark) ->
                        SelectedLink(
                            onOpen = { tapLink(key, mark, selectionRect.centerX(), selectionRect.bottom) },
                            onEdit = { linkChange = key to mark },
                            onRemove = { surface.replaceObject(key, mark, null) },
                        )
                    },
                    onSend = if (canSend) ::sendSelection else null,
                    onLinkedNote = if (lone != null) null else ({ surface.lassoPassage()?.let { startLinkedNote(it, lassoReturn ?: Tool.LASSO) } }),
                    onLinkPassage = lone?.takeIf { it.second.link == null }?.let { (_, note) -> { surface.clearSelection(); linkingNote = note.id } },
                    onUnlink = lone?.takeIf { it.second.link != null }?.let { (_, note) -> { surface.linkNote(note.id, null) } },
                    onTable = surface.selectionTable()?.let { (key, t) ->
                        {
                            // From the lasso to the table's own selection (rows, columns, cells).
                            surface.clearSelection()
                            surface.tool = Tool.TABLE
                            tool = Tool.TABLE
                            surface.selectTable(key, t.id)
                        }
                    },
                    onShape = surface.selectionShape()?.let { (key, e) -> { surface.editShape(key, e.id) } },
                    layout = BarSaved(tools.selectionBar) { tools.selectionBar = it },
                    onMoveToLayer = if (layerMoveDestinations.isNotEmpty()) (::openMoveLayers) else null,
                )
            }
        }
        val printed = (selectionTick + viewportTick).let { if (surface.offersPrinted) surface.printedAreaScreenRect() else null }
        if (printed != null) SelectionBarPlacement(printed, selectionRoom) {
            if (linkingNote != null) LinkHereBar { surface.lassoPassage()?.let(::linkWaiting) }
            else SendPrintedBar(if (canSend) ::sendSelection else null) { surface.lassoPassage()?.let { startLinkedNote(it, Tool.LASSO) } }
        }
        shot?.let { ScreenshotDialog(surface, it, tools.shotBackground, { on -> tools.shotBackground = on }, onDismiss = { shot = null }) }
        keeping?.let { content ->
            SaveToLibraryDialog(
                content, locked = app.library.state.value.isLocked(notebookId), lastPack = tools.elementsPack,
                onSaved = { keeping = null; tools.elementsPack = it.pack; tools.elementsTab = it.pack }, onDismiss = { keeping = null },
            )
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
        val panelTop = if (!area.atTop) 6.dp else BarSpan + if (position == ToolbarPosition.TOP && optionsOut && !viewOnly) BarSpan else 6.dp
        if (elementsPanel && loaded && !viewOnly && !searching && !tasksPanel && !relatedPanel && !marksPanel && aiPanel == null) {
            ElementsPanel(
                tab = tools.elementsTab, onTab = { tools.elementsTab = it },
                place = tools.elementsPlace, onPlace = { tools.elementsPlace = it },
                left = position == ToolbarPosition.RIGHT, top = panelTop, bottom = chrome.bottom + 6.dp,
                onInsert = ::insertFromLibrary, onPlaced = { panelAt[0] = it }, onClose = { elementsPanel = false },
            )
        }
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
        if (marksPanel && loaded && !tasksPanel && !relatedPanel && !searching) {
            val left = position == ToolbarPosition.RIGHT && !viewOnly
            MarksPanel(
                state = marks,
                surface = surface,
                title = title,
                tick = marksTick,
                viewOnly = viewOnly,
                night = nightShown,
                inkPalette = paletteId,
                onClose = { marksPanel = false },
                onLeft = left,
                modifier = Modifier
                    .align(if (left) Alignment.TopStart else Alignment.TopEnd)
                    .padding(
                        top = panelTop,
                        bottom = chrome.bottom + 6.dp,
                        start = 6.dp, end = 6.dp,
                    ),
            )
        }
        if (featurePanel) FeaturePanel(
            onShow = { featurePanel = false; showFeature(it) },
            onClose = { featurePanel = false },
            // Over the other side panels: they're still there when this one closes.
            modifier = Modifier.zIndex(1f)
                .align(if (position == ToolbarPosition.RIGHT && !viewOnly) Alignment.TopStart else Alignment.TopEnd)
                .padding(top = panelTop, bottom = chrome.bottom + 6.dp, start = 6.dp, end = 6.dp),
        )
        aiPanel?.takeIf { !tasksPanel && !relatedPanel && !marksPanel }?.let { source ->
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
                    .padding(top = if (!area.atTop) 12.dp else if (position == ToolbarPosition.TOP && optionsOut && !viewOnly) 124.dp else 72.dp, end = if (position == ToolbarPosition.RIGHT && !viewOnly) 110.dp else 12.dp),
            ) }
        }
        // Actions for text selected with a long press.
        val textRect = (textTick + viewportTick).let { surface.textSelectionScreenRect() }
        if (textRect != null) {
            BackHandler { surface.clearTextSelection() }
            SelectionBarPlacement(textRect, selectionRoom) {
                if (linkingNote != null && !viewOnly) LinkHereBar { surface.textPassage()?.let(::linkWaiting) }
                else TextSelectionBar(surface, canMark = !viewOnly, penArgb = paneColors.getValue(colorKindOf(Tool.PEN)).toArgb(), revision = textTick, onLinkedNote = if (viewOnly) null else ({ surface.textPassage()?.let { startLinkedNote(it, tool) } }), onSearch = { words ->
                    searchStart = words to null
                    searchRun++
                    searching = true
                }, onSend = if (canSend) ::sendText else null, onExplain = {
                    val text = surface.selectedText()
                    val region = surface.textSelectionRegionKey()
                    if (!text.isNullOrBlank() && region != null) {
                        aiPanel = AiPanelSource.Text(text, region, surface.textSelectionDocBounds())
                        marksPanel = false
                        surface.clearTextSelection()
                    }
                })
            }
        }
        OriginalPdfCheck(notebookId)
        if (showOriginal) {
            LaunchedEffect(Unit) { split.saveAll() } // "Save now" reads the notebook's files
            OriginalPdfDialog(notebookId, hasHiddenLayers = layerPolicyNow.registry.layers.any { !it.visible }, onDismiss = { showOriginal = false })
        }
        if (showExport) {
            // Save first; the export reads from disk on the same thread, after this save.
            LaunchedEffect(Unit) { split.saveAll() }
            // The page on screen, for PNG's "This page" choice (null on the canvas).
            val currentPageId = remember { (surface as? PagedCanvasView)?.let { p -> p.pageIdAt(p.currentPageIndex())?.takeIf { !p.isDraft(it) } } }
            ExportDialog(notebookId, title, kind, onDismiss = { showExport = false }, currentPageId = currentPageId,
                hasHiddenLayersNow = layerPolicyNow.registry.layers.any { !it.visible })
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
                (viewportTick + marksTick).let {
                    val page = paged?.currentPageIndex()
                    ViewportChip(
                        pageIndex = page,
                        pageCount = paged?.pageCount() ?: 0,
                        zoomPercent = surface.zoomPercent(),
                        zoomLocked = zoomLocked,
                        bookmarked = page != null && paged.isBookmarked(page),
                        onBookmark = { if (page != null) paged.setBookmarked(page, !paged.isBookmarked(page)); scrollTick++ },
                        onGoToPage = { paged?.run { jumping { goToPage(it) } } },
                        onZoom = surface::setZoomPercent,
                        onZoomToFitPage = surface::zoomToFitPage,
                        onZoomToFitContent = surface::zoomToFitContent,
                        onLockChange = { zoomLocked = it; scrollTick++ },
                        onMenuOpenChange = { chipMenuOpen = it },
                    )
                }
            }
        }

        // The fast-scroll handle, clear of the bars, the page/zoom chip and what sits above it.
        val paged = surface as? PagedCanvasView
        if (loaded && settings.fastScroll && paged != null && !cropping) {
            val left = settings.fastScrollOnLeft
            val chipLeft = viewOnly || position == ToolbarPosition.TOP || position == ToolbarPosition.RIGHT
            val chipTop = !viewOnly && position == ToolbarPosition.BOTTOM
            // The tool's settings bar is in the middle: in the way on narrow screens and beside the middle.
            // At the bottom the second notebook's pill is above it.
            val options = if (optionsOut && !viewOnly && (compactClusters || (pane.second && chipTop) || !(if (left) area.atLeft else area.atRight))) BarSpan else 0.dp
            // With the toolbar on the handle's own side, that bar stands next to it.
            val beside = if (optionsOut && !viewOnly && (if (left) position == ToolbarPosition.LEFT && area.atLeft else position == ToolbarPosition.RIGHT && area.atRight)) BarSpan + 6.dp else 0.dp
            FastScrollHandle(
                paged, scrollTick, { viewportTick }, left,
                onStart = { flyStart(paged) }, onEnd = { flyEnd(paged) },
                modifier = if (railInPane) {
                    // Outside padding first: the 360dp flyout lives strictly in
                    // the remaining pane, not a fixed-width box consumed by rail
                    // padding. Its 44dp handle stays immediately beside the rail
                    // (left) or before the right toolbar (right).
                    Modifier.align(if (left) Alignment.CenterStart else Alignment.CenterEnd)
                        .fillMaxHeight().padding(
                            start = railEnd + 4.dp,
                            end = railBarChrome.right + (if (area.atRight) 4.dp else 14.dp),
                            top = railBarChrome.top + 10.dp + (if (chipTop && !left) 46.dp else 0.dp),
                            bottom = railBarChrome.bottom + 10.dp + when {
                                left -> 100.dp
                                pane.second || (!chipTop && !chipLeft) -> 50.dp
                                else -> 0.dp
                            },
                        ).width(360.dp)
                } else Modifier.align(if (left) Alignment.CenterStart else Alignment.CenterEnd).fillMaxHeight().width(360.dp).padding(
                    top = chrome.top + 10.dp + (if (position == ToolbarPosition.TOP && area.atTop) options else 0.dp) + (if (chipTop && !left) 46.dp else 0.dp),
                    bottom = chrome.bottom + 10.dp + (if (chipTop && area.atBottom) options else 0.dp) + when {
                        left -> 100.dp // the way back's pill, and the chip under it
                        pane.second || (!chipTop && !chipLeft) -> 50.dp
                        else -> 0.dp
                    },
                    // Not on the bar between two notes, which is dragged itself.
                    start = if (left) chrome.left + beside + (if (area.atLeft) 4.dp else 14.dp) else 0.dp,
                    end = if (left) 0.dp else chrome.right + beside + (if (area.atRight) 4.dp else 14.dp),
                ),
            )
        }

        // The recording being played: at the bottom, above a toolbar there (and the zoom chip in portrait).
        if (loaded) RecordingPlayerBar(
            surface, notebookId, { recordings.renaming = Naming(notebookId, it) },
            Modifier.align(Alignment.BottomCenter).padding(
                start = 12.dp, end = 12.dp,
                bottom = when {
                    position == ToolbarPosition.BOTTOM && !viewOnly -> BarSpan * (if (optionsOut) 2 else 1) + 14.dp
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
            }, viewportTick) { side, width ->
                val e = ed.element.copy(text = textValue.text)
                textEditing = ed.copy(element = TextFit.widened(e, side, TextFit.onColumn(e, side, width, surface.textGuideAt(e.cx, e.cy - e.height / 2 + 1f))))
            }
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
            fun make(target: LinkTarget) {
                if (change != null) surface.replaceObject(change.first, change.second, change.second.leadingTo(target, notebookId))
                else if (anchor != null) surface.addLinkMark(anchor, target, notebookId)
            }
            LinkEditor(
                notebookId = notebookId,
                fromPageId = change?.first?.takeIf { surface is PagedCanvasView } ?: anchor?.let { surface.pageAt(it.area.centerX(), it.area.centerY()) },
                ownPages = ownPages(),
                now = change?.second?.target(notebookId),
                onChoosePlace = { linkAnchor = null; linkChange = null; linkPlacing = ::make },
                onDismiss = { linkAnchor = null; linkChange = null },
                onPick = { target -> linkAnchor = null; linkChange = null; make(target) },
            )
        }
        linkPlacing?.let { make ->
            BackHandler { linkPlacing = null }
            LinkPlacePill(
                onHere = {
                    linkPlacing = null
                    surface.currentView(zoomLocked)?.let { make(LinkTarget.InternalPage(null, LinkTarget.Spot(it.y, it.x, it.zoom))) }
                },
                onCancel = { linkPlacing = null },
                modifier = Modifier.align(Alignment.BottomCenter).padding(bottom = 12.dp + chrome.bottom),
            )
        }
        linkTap?.let { tap ->
            rememberLinkTarget(tap.mark, notebookId, ownPages())?.let { target ->
                LinkPopoverPlacement(tap.x, tap.y, onDismiss = { linkTap = null }) {
                    LinkBadgePopover(
                        state = target,
                        viewOnly = viewOnly,
                        actions = OnPageLinkPopoverActions(
                            onOpen = { openLink(tap.mark) },
                            onChange = { linkChange = tap.key to tap.mark },
                            onRemove = { surface.replaceObject(tap.key, tap.mark, null) },
                        ),
                        onDismiss = { linkTap = null },
                        thumbnail = app.library.state.value.notebook(tap.mark.targetNotebookId)?.let { notebookThumbnail(it) },
                    )
                }
            }
        }
        if (loaded) {
            val trail = Places.trail(notebookId)
            fun ui(stop: Stop?) = stop?.let {
                BackJumpUi(
                    page = (if (it.notebookId == notebookId) it.pageId?.let(surface::regionNumber) else it.page?.plus(1)),
                    notebook = if (it.notebookId == notebookId) null else app.library.state.value.notebook(it.notebookId)?.title?.ifEmpty { null } ?: "the last note",
                )
            }
            PlacesPill(
                trail,
                back = ui(trail.back.lastOrNull(::exists)), forward = ui(trail.forward.lastOrNull(::exists)),
                onBack = { travel(back = true) }, onForward = { travel(back = false) },
                onDismiss = { Places.clear(notebookId) },
                modifier = Modifier
                    .align(Alignment.BottomStart)
                    .padding(start = 12.dp, bottom = chrome.bottom + 58.dp),
            )
        }
        // What's beside: which notes, page link, add page, swap, close. Away from the page/zoom chip
        // and the tool's settings bar, which can reach the corner.
        if (pane.second && loaded) {
            val left = position == ToolbarPosition.LEFT && !viewOnly
            val bars = if (optionsOpen) railBarChrome else chrome
            // An upright settings bar is wider than BarSpan.
            val wider = if (bars.right > BarSpan) 16.dp else 0.dp
            SplitPill(
                split, title, surface, viewOnly, narrow = with(density) { area.rect.width.toDp() } < 520.dp, beside = area.atTop && area.atBottom,
                modifier = Modifier.align(if (left) Alignment.BottomStart else Alignment.BottomEnd).padding(start = 8.dp, end = 8.dp + bars.right + wider, bottom = 8.dp + bars.bottom),
            )
        }
        RecordingNameDialog(recordings)
        recordings.placing?.let { rec ->
            BackHandler { recordings.placing = null }
            LinkingPill({ recordings.placing = null }, Modifier.align(Alignment.BottomCenter).padding(bottom = 12.dp + chrome.bottom), "Tap where \"${rec.name}\" should go", Sym.TouchApp)
        }
        recordingHeld?.let { held ->
            val mark = held.mark
            LinkPopoverPlacement(held.x, held.y, onDismiss = { recordingHeld = null }) {
                RecordingMarkMenu(
                    io.github.parthkinkar.openink.canvas.RecordingMarks.nameOf(mark), io.github.parthkinkar.openink.canvas.RecordingMarks.isGone(mark),
                    onPlay = { recordingHeld = null; playPlaced(mark) },
                    onRename = {
                        recordingHeld = null
                        recordingList?.firstOrNull { it.recording.id == mark.recordingId }?.let { recordings.renaming = Naming(notebookId, it.recording) }
                    },
                    onRemove = { recordingHeld = null; surface.replaceObject(held.key, mark, null) },
                )
            }
        }
        if (linkingNote != null && loaded) {
            BackHandler { linkingNote = null }
            LinkingPill({ linkingNote = null }, Modifier.align(Alignment.BottomCenter).padding(bottom = 12.dp + chrome.bottom))
        }
        if (notesHidden && loaded) NotesHiddenPill({ notesHidden = false }, Modifier.align(Alignment.BottomCenter).padding(bottom = 12.dp))
        pasteOffer?.let { (where, source) ->
            val thumb = (source as? PasteSource.Ink)?.entry?.let { app.clipboard.thumbFile(it.id) }
            PasteBubble(where[0], where[1], source, thumb, onPaste = { pasteOffer = null; doPaste(where, source) }, onDismiss = { pasteOffer = null })
        }

        // A shape being changed: its bar.
        val shapeSel = (shapeTick + viewportTick).let { surface.editedShape() }
        if (!viewOnly && shapeSel != null) {
            val rect = (shapeTick + viewportTick).let { surface.editedShapeScreenRect() }
            if (rect != null) SelectionBarPlacement(rect, selectionRoom) {
                // Read here too, so the bar follows every change of the shape.
                val shapeLink = remember(shapeTick, selectionTick) { surface.linkOfEditedShape() }
                val more = MoreActions(
                    tools.shapeAspect, { tools.shapeAspect = it },
                    onLink = { if (shapeLink != null) linkChange = shapeLink else linkAnchor = surface.selectionLinkAnchor() }, linked = shapeLink != null,
                    onScreenshot = null, onCopy = { surface.copySelection(); Toast.makeText(context, "Copied", Toast.LENGTH_SHORT).show() },
                    onMoveToLayer = if (layerMoveDestinations.isNotEmpty()) (::openMoveLayers) else null,
                )
                key(shapeSel.second.id) { shapeTick.let { ShapeBar(surface, shapeSel.second, palette, nightShown, more, BarSaved(tools.shapeBar) { tools.shapeBar = it }, onLasso = { withLasso { surface.selectObject(shapeSel.first, shapeSel.second) } }) } }
            }
        }

        // A selected table: its bar (or the picked cells' bar), the + menu, the cell being typed in.
        val tableSel = (tableTick + selectionTick + viewportTick).let { if (tool == Tool.TABLE) surface.selectedTable() else null }
        if (!viewOnly && tableSel != null) {
            val (tKey, tSel) = tableSel
            val rect = (tableTick + viewportTick).let { surface.tableScreenRect() }
            if (rect != null && tableTyping == null) SelectionBarPlacement(rect, selectionRoom) {
                val range = surface.tableCellRange()
                if (range != null) CellBar(surface, tSel, range)
                else TableBar(surface, tSel, onLasso = { withLasso { surface.selectObject(tKey, tSel) } })
            }
            if (tablePlusMenu) {
                val p = surface.tablePlusScreen()
                if (p != null) TablePlusMenu(
                    p[0], p[1],
                    onRow = { tablePlusMenu = false; surface.updateSelectedTable { Tables.insertRow(it, Tables.endRow(it)) } },
                    onColumn = { tablePlusMenu = false; surface.updateSelectedTable { Tables.insertColumn(it, Tables.endColumn(it)) } },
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
            StickyEditOverlay(surface, ed, stickyValue, { stickyValue = it }, viewportTick, onWrite = {
                stickyEditing = stickyEditing?.let { it.copy(element = it.element.copy(writeMode = true)) }
                commitSticky()
                stickyReturn = null
                tool = Tool.PEN
            }, onFold = {
                commitSticky()
                surface.foldStickyById(ed.element.id)
            })
            val imeBottom = WindowInsets.ime.getBottom(density)
            LaunchedEffect(imeBottom, ed.element.id) {
                if (imeBottom <= 0) return@LaunchedEffect
                val boxBottom = surface.screenY(ed.element.cy + ed.element.height / 2) + 48 * density.density
                val visibleBottom = surface.height - (imeBottom - area.below).coerceAtLeast(0)
                if (boxBottom > visibleBottom) {
                    if (ed.element.link != null && ed.element.valign == "TOP") surface.makeRoomFor(ed.element, boxBottom - visibleBottom, visibleBottom.toFloat())
                    else surface.scrollByScreen(boxBottom - visibleBottom)
                }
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
                    toolbar = { Toolbar(toolbarState, visibleTools, false, Sym.ExpandMore, Sym.ExpandLess, hoverTool) },
                    options = { if (barShown) optionsBar(false) },
                    right = rightCluster,
                    sideLimit = tools.bars[EditorBar.LEFT]?.let { it.completed(LeftBarStandard) != LeftBarStandard } == true,
                    rightLimit = tools.bars[EditorBar.RIGHT]?.let { it.completed(RightBarStandard) != RightBarStandard } == true,
                )
                ToolbarPosition.BOTTOM -> Column(
                    Modifier.align(Alignment.BottomCenter).then(edge),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    if (barShown) { optionsBar(false); Spacer(Modifier.height(6.dp)) }
                    Toolbar(toolbarState, visibleTools, false, Sym.ExpandLess, Sym.ExpandMore, hoverTool)
                }
                ToolbarPosition.LEFT -> Box(
                    Modifier.fillMaxSize().padding(start = 6.dp, top = BarSpan + 6.dp, bottom = 6.dp),
                    contentAlignment = Alignment.CenterStart,
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Toolbar(toolbarState, visibleTools, true, Sym.ChevronRight, Sym.ChevronLeft, hoverTool)
                        if (barShown) { Spacer(Modifier.width(6.dp)); optionsBar(true) }
                    }
                }
                ToolbarPosition.RIGHT -> Box(
                    Modifier.fillMaxSize().padding(end = 6.dp, top = BarSpan + 6.dp, bottom = 6.dp),
                    contentAlignment = Alignment.CenterEnd,
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        if (barShown) { optionsBar(true); Spacer(Modifier.width(6.dp)) }
                        Toolbar(toolbarState, visibleTools, true, Sym.ChevronLeft, Sym.ChevronRight, hoverTool)
                    }
                }
            }
        }
      }

        if (showPageManager) {
            (surface as? PagedCanvasView)?.let {
                PageManagerPanel(it, onClose = { showPageManager = false }, onOpenPlace = { page, y -> goWithWayBack(it, page, y) }, onSaveTemplate = { id -> templatePageId = id }, onExportPages = { ids -> ids.forEach(it::keepPage); exportPageIds = ids },
                    onImportPdf = { id -> importAfter = id }, imported = importedPage,
                    resizeRevision = marksTick + layerRevision, resizeEditable = loaded && pane.active && !viewOnly,
                    onBeforeResize = { commitTyping() })
            }
            exportPageIds?.let { ids ->
                // Save first; the export reads from disk on the same thread, after this save.
                LaunchedEffect(ids) { session.flush() }
                ExportDialog(notebookId, title, kind, onDismiss = { exportPageIds = null }, pageIds = ids,
                    hasHiddenLayersNow = layerPolicyNow.registry.layers.any { !it.visible })
            }
        }

        val importInto = surface as? PagedCanvasView
        importAfter?.takeIf { importInto != null }?.let { after ->
            PdfInsertFlow(importInto!!, notebookId, after, insert = { at, pages ->
                if (!viewOnlyNow) {
                    importInto.insertPages(at, pages)
                    importInto.jumping { importInto.goToPage(at) }
                    importedPage = pages.first().id
                }
            }, onDone = { importAfter = null })
        }

        if (pickedPictures.isNotEmpty()) PicturesWhereDialog(
            pickedPictures.size,
            onInsert = { perPage -> val uris = pickedPictures; pickedPictures = emptyList(); insertPictures(uris, perPage) },
            onCancel = { pickedPictures = emptyList() },
        )
        picturesBusy?.let { PicturesBusy(it) }

        templatePageId?.let { id ->
            SavePageTemplateDialog(notebookId, id, save = { (surface as? PagedCanvasView)?.keepPage(id); session.flush() }, onDone = { templatePageId = null })
        }

        resizeFor?.let { id ->
            (surface as? PagedCanvasView)?.let { canvas ->
                PageResizeDialog(canvas, id, marksTick + layerRevision, loaded && pane.active && !viewOnly,
                    onApplied = { resizeFor = null; refreshRailPages(canvas); viewportTick++ },
                    onDismiss = { resizeFor = null })
            }
        }

        deletingPage?.let { id ->
            val pages = surface as? PagedCanvasView
            val number = (pages?.indexOfPage(id) ?: -1) + 1
            if (pages == null || number == 0) deletingPage = null
            else PagesDeleteDialog(
                title = "Delete page $number?",
                message = "Page $number and everything on it will be deleted. You can undo this.",
                onDelete = { pages.deletePage(pages.indexOfPage(id)); deletingPage = null },
                onDismiss = { deletingPage = null },
            )
        }

        if (showTemplateEditor) {
            /** The page picked in the Pages bar, or the one on screen. */
            fun PagedCanvasView.templatePage() = templateFor?.let(::indexOfPage)?.takeIf { it >= 0 } ?: currentPageIndex()
            when (surface) {
                is PagedCanvasView -> androidx.compose.runtime.CompositionLocalProvider(LocalPageBackground provides surface.currentOwnBackground(surface.templatePage())) { PageStyleEditor(
                    initial = surface.currentPageStyle(surface.templatePage()),
                    forCanvas = false,
                    pdfPage = surface.currentPageIsPdf(surface.templatePage()),
                    onApply = { style, all ->
                        if (style.own.isEmpty()) { surface.applyStyle(style, all, page = surface.templatePage()); viewportTick++ }
                        else scope.launch {
                            // The background goes into this notebook first.
                            val background = withContext(kotlinx.coroutines.Dispatchers.IO) { runCatching { app.templates.place(style, app.notebookStore.assetsDir(notebookId)) }.getOrNull() }
                            surface.applyStyle(style, all, background, surface.templatePage())
                            viewportTick++
                        }
                    },
                    onClose = { showTemplateEditor = false },
                ) }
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
    /** The tool's settings under the toolbar. Wider or narrower, it never moves the toolbar. */
    options: @Composable () -> Unit,
    right: @Composable () -> Unit,
    sideLimit: Boolean,
    rightLimit: Boolean,
) {
    Layout(contents = listOf(side, toolbar, options, right), modifier = modifier) { (sideM, barM, optionsM, rightM), constraints ->
        val loose = constraints.copy(minWidth = 0, minHeight = 0)
        // Limit a side only once the user has arranged it, so standard layouts match the original.
        val sideP = sideM.first().measure(if (sideLimit) loose.copy(maxWidth = constraints.maxWidth * 36 / 100) else loose)
        val rightP = rightM.first().measure(if (rightLimit) loose.copy(maxWidth = constraints.maxWidth * 44 / 100) else loose)
        val gap = 12.dp.roundToPx()
        val free = (constraints.maxWidth - sideP.width - rightP.width - 2 * gap).coerceAtLeast(0)
        val barP = barM.first().measure(loose.copy(maxWidth = free))
        val minX = sideP.width + gap
        val maxX = constraints.maxWidth - rightP.width - gap - barP.width
        val barX = ((constraints.maxWidth - barP.width) / 2).coerceAtMost(maxX).coerceAtLeast(minX)
        val optionsP = optionsM.firstOrNull()?.measure(loose.copy(maxWidth = free))
        val optionsY = barP.height + 6.dp.roundToPx()
        layout(constraints.maxWidth, maxOf(sideP.height, optionsP?.let { optionsY + it.height } ?: barP.height, rightP.height)) {
            sideP.place(0, 0)
            barP.place(barX, 0)
            optionsP?.let {
                val last = constraints.maxWidth - rightP.width - gap - it.width
                it.place((barX + (barP.width - it.width) / 2).coerceAtMost(last).coerceAtLeast(minX), optionsY)
            }
            rightP.place(constraints.maxWidth - rightP.width, 0)
        }
    }
}
