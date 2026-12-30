package io.github.parthkinkar.openink.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import io.github.parthkinkar.openink.settings.SettingsRepository

/**
 * The colour palettes the user can edit (pencil button beside the swatches). The ink palette is
 * shared by the pen, highlighter, shapes and text colour, one for light paper and one for dark
 * paper; the others belong to one tool. [max] counts the swatches only (Table fill also has "None").
 */
internal enum class PaletteId(val max: Int) {
    INK_LIGHT(8), INK_DARK(8), LASER(8), STICKY(8), TABLE_BORDER(8), TABLE_FILL(7);

    val defaults: List<Color>
        get() = when (this) {
            INK_LIGHT -> InkColors
            INK_DARK -> InkColorsOnDark
            LASER -> LaserColors
            STICKY -> StickyFills
            TABLE_BORDER -> TableBorderColors
            TABLE_FILL -> TableFills
        }
}

/**
 * Every palette as edited, saved in the app settings (this tablet only). Changes show at once;
 * the settings file is written in the background.
 */
@Stable
internal class Palettes(private val repo: SettingsRepository?) {
    private val edited = mutableStateMapOf<String, List<Int>>().apply { repo?.let { putAll(it.state.value.palettes) } }

    fun colors(id: PaletteId): List<Color> = edited[id.name]?.map { Color(it) } ?: id.defaults

    fun isDefault(id: PaletteId) = colors(id) == id.defaults

    /** Saves [colors] as the palette (at least one, at most [PaletteId.max]). */
    fun set(id: PaletteId, colors: List<Color>) {
        if (colors.isEmpty()) return
        val list = colors.take(id.max)
        if (list == id.defaults) {
            edited.remove(id.name)
            repo?.setPalette(id.name, null)
        } else {
            val argb = list.map { it.toArgb() }
            edited[id.name] = argb
            repo?.setPalette(id.name, argb)
        }
    }

    fun reset(id: PaletteId) = set(id, id.defaults)

    /** The last colours chosen in the colour picker, newest first, solid. */
    var recents: List<Int> by mutableStateOf(repo?.state?.value?.recentColors.orEmpty())
        private set

    /** [argb] was chosen in the colour picker. */
    fun used(argb: Int) {
        recents = ColorValues.used(recents, argb)
        repo?.setRecentColors(recents)
    }
}

internal val LocalPalettes = compositionLocalOf { Palettes(null) }

/** Edit mode of one palette where it shows (a bar, a card, a popover), and the open picker. */
@Stable
internal class PaletteEdit(val id: PaletteId) {
    var editing by mutableStateOf(false)
    /** The swatch being replaced, or [ADD] for a new colour; null when the picker is closed. */
    var picking by mutableStateOf<Int?>(null)

    companion object { const val ADD = -1 }
}

@Composable
internal fun rememberPaletteEdit(id: PaletteId) = remember(id) { PaletteEdit(id) }

/**
 * An editable palette's items, placed straight into the caller's row or column: normally the
 * swatches ([limit] of them), [wheel] and the pencil; in edit mode every swatch with a × (hidden
 * when only one is left; tap the swatch to replace it), then +, reset and done.
 * The colour picker opens from here unless [dialog] is false (then call [PaletteEditDialog]).
 */
@Composable
internal fun PaletteItems(
    edit: PaletteEdit,
    current: Color?,
    onPick: (Color) -> Unit,
    size: Dp,
    dot: Dp,
    /** The colours are ink shown in night mode: swatches and the picker show what the page shows. */
    night: Boolean = false,
    limit: Int = Int.MAX_VALUE,
    dialog: Boolean = true,
    swatch: @Composable (Color, Boolean, () -> Unit) -> Unit = { col, on, click -> ColorDot(col.inkAt(night), on, size, dot, click) },
    wheel: @Composable () -> Unit,
) {
    val palettes = LocalPalettes.current
    val colors = palettes.colors(edit.id)
    if (!edit.editing) {
        colors.take(limit).forEach { col -> swatch(col, col == current) { onPick(col) } }
        wheel()
        PaletteButton(Sym.Edit, "Edit colours", PaletteButtonKind.Edit) { edit.editing = true }
    } else {
        colors.forEachIndexed { i, col ->
            EditSwatch(
                col.inkAt(night), size, dot, removable = colors.size > 1,
                onReplace = { edit.picking = i },
                onRemove = { palettes.colors(edit.id).let { now -> if (i < now.size) palettes.set(edit.id, now.filterIndexed { j, _ -> j != i }) } },
            )
        }
        if (colors.size < edit.id.max) PaletteButton(Sym.Add, "Add a colour", PaletteButtonKind.Add) { edit.picking = PaletteEdit.ADD }
        PaletteButton(Sym.RestartAlt, "Back to the default colours", PaletteButtonKind.Quiet, enabled = !palettes.isDefault(edit.id)) { palettes.reset(edit.id) }
        PaletteButton(Sym.Check, "Done editing colours", PaletteButtonKind.Done) { edit.editing = false }
    }
    if (dialog) PaletteEditDialog(edit, current, night, onPick)
}

/** The colour picker of [edit]: "Replace colour" for a swatch, "Add colour" for +. */
@Composable
internal fun PaletteEditDialog(edit: PaletteEdit, current: Color?, night: Boolean = false, onPick: (Color) -> Unit) {
    val i = edit.picking ?: return
    val palettes = LocalPalettes.current
    val colors = palettes.colors(edit.id)
    val replacing = i in colors.indices
    ColorPickerDialog(
        initial = (if (replacing) colors[i] else current?.takeIf { it.isSpecified() } ?: colors.last()).inkAt(night),
        title = if (replacing) "Replace colour" else "Add colour",
        confirm = if (replacing) "Replace" else "Add",
        onPick = { picked ->
            val new = picked.pickedAt(night)
            val now = palettes.colors(edit.id)
            if (replacing && i < now.size) {
                // The colour in use was replaced: use the new one instead.
                if (now[i] == current) onPick(new)
                palettes.set(edit.id, now.toMutableList().also { it[i] = new })
            } else if (now.size < edit.id.max) {
                palettes.set(edit.id, now + new)
            }
        },
        onDismiss = { edit.picking = null },
    )
}

private fun Color.isSpecified() = this != Color.Unspecified

internal enum class PaletteButtonKind { Edit, Add, Quiet, Done }

/** The palette's round 28-dp buttons: pencil, +, reset, done. */
@Composable
internal fun PaletteButton(sym: String, label: String, kind: PaletteButtonKind, enabled: Boolean = true, onClick: () -> Unit) {
    val c = Oi.colors
    val background = if (kind == PaletteButtonKind.Done) c.primarySoft else c.field
    val tint = when (kind) {
        PaletteButtonKind.Add -> c.primary
        PaletteButtonKind.Done -> c.onPrimarySoft
        else -> c.textMuted
    }
    Box(
        Modifier
            .hoverName(label)
            .size(28.dp)
            .clip(CircleShape)
            .background(background)
            .then(
                when (kind) {
                    PaletteButtonKind.Add -> Modifier.border(1.dp, c.outline, CircleShape)
                    PaletteButtonKind.Done -> Modifier.border(1.5.dp, c.primary, CircleShape)
                    else -> Modifier
                },
            )
            .clickable(enabled = enabled, onClick = onClick)
            .semantics { contentDescription = label },
        contentAlignment = Alignment.Center,
    ) {
        SymIcon(sym, size = if (kind == PaletteButtonKind.Add || kind == PaletteButtonKind.Done) 16.dp else 15.dp, tint = if (enabled) tint else tint.copy(alpha = 0.38f))
    }
}

/** A swatch in edit mode: the colour (tap to replace it) with a small × at its top right. */
@Composable
private fun EditSwatch(color: Color, size: Dp, dot: Dp, removable: Boolean, onReplace: () -> Unit, onRemove: () -> Unit) {
    val c = Oi.colors
    Box(Modifier.size(size)) {
        Box(
            Modifier.align(Alignment.Center).size(dot).clip(CircleShape).background(color)
                .then(if (color.luminance() < 0.1f || color.luminance() > 0.9f) Modifier.border(1.dp, c.textFaint, CircleShape) else Modifier)
                .clickable(onClick = onReplace)
                .semantics { contentDescription = "Replace this colour" },
        )
        if (removable) {
            // The visible × is 13 dp at the corner; the whole top-right quarter of the swatch takes the tap.
            Box(
                Modifier.align(Alignment.TopEnd).size(size / 2 + 3.dp)
                    .clickable(onClick = onRemove).semantics { contentDescription = "Remove this colour" },
                contentAlignment = Alignment.TopEnd,
            ) {
                Box(
                    Modifier.offset(x = 1.dp, y = (-1).dp).size(13.dp).clip(RoundedCornerShape(6.5.dp)).background(c.card).border(1.dp, c.outline, RoundedCornerShape(6.5.dp)),
                    contentAlignment = Alignment.Center,
                ) { SymIcon(Sym.Close, size = 9.dp, tint = c.text) }
            }
        }
    }
}
