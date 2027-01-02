package io.github.parthkinkar.openink.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.wrapContentSize
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.PlatformTextStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.style.LineHeightStyle
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.DpOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties

// The 2.0 building blocks (design file: page Components and the Library frames). Sizes and
// colours follow CLAUDE.md → "UI redesign 2.0: how we work".

/** A Material Symbols icon ([Sym]) drawn from the bundled font. */
@Composable
fun SymIcon(
    sym: String,
    modifier: Modifier = Modifier,
    size: Dp = 22.dp,
    tint: Color = Oi.colors.textMuted,
    filled: Boolean = false,
    contentDescription: String? = null,
) {
    val sp = with(LocalDensity.current) { size.toSp() }
    Box(
        modifier
            .size(size)
            .then(if (contentDescription != null) Modifier.semantics { this.contentDescription = contentDescription } else Modifier),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            sym,
            // The font's line is taller than the icon: without this it starts at the top and sits too low.
            Modifier.wrapContentSize(unbounded = true),
            color = tint,
            style = TextStyle(
                fontFamily = if (filled) SymbolsFilled else SymbolsOutline,
                fontSize = sp,
                lineHeight = sp,
                platformStyle = PlatformTextStyle(includeFontPadding = false),
                lineHeightStyle = LineHeightStyle(LineHeightStyle.Alignment.Center, LineHeightStyle.Trim.Both),
            ),
        )
    }
}

/** Round icon button: 46 dp, `field` background (or none). */
@Composable
fun OiIconButton(
    sym: String,
    contentDescription: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    size: Dp = 46.dp,
    iconSize: Dp = 22.dp,
    background: Color = Oi.colors.field,
    tint: Color = Oi.colors.textMuted,
    filled: Boolean = false,
    enabled: Boolean = true,
) {
    Box(
        modifier
            .hoverName(contentDescription)
            .size(size)
            .clip(CircleShape)
            .background(background)
            .clickable(enabled = enabled, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        SymIcon(sym, size = iconSize, tint = if (enabled) tint else tint.copy(alpha = 0.4f), filled = filled, contentDescription = contentDescription)
    }
}

/** A pill-shaped button; content is laid out in a row. */
@Composable
fun OiPill(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    background: Color = Oi.colors.field,
    height: Dp = 46.dp,
    padding: PaddingValues = PaddingValues(start = 14.dp, end = 16.dp),
    enabled: Boolean = true,
    content: @Composable RowScope.() -> Unit,
) {
    Row(
        modifier
            .height(height)
            .clip(RoundedCornerShape(height / 2))
            .background(background)
            .clickable(enabled = enabled, onClick = onClick)
            .padding(padding),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        content = content,
    )
}

enum class OiButtonKind { Primary, Secondary, Text, Danger }

/** Dialog and screen buttons: filled primary, `field` secondary, text in `primary`, red danger. */
@Composable
fun OiButton(
    label: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    kind: OiButtonKind = OiButtonKind.Primary,
    sym: String? = null,
    enabled: Boolean = true,
) {
    val c = Oi.colors
    val (bg, fg) = when (kind) {
        OiButtonKind.Primary -> c.primary to c.onPrimary
        OiButtonKind.Secondary -> c.field to c.text
        OiButtonKind.Text -> Color.Transparent to c.primary
        OiButtonKind.Danger -> OiAccent.DeleteRed to Color.White
    }
    OiPill(
        onClick = onClick,
        modifier = modifier,
        background = if (enabled) bg else if (kind == OiButtonKind.Text) bg else c.field,
        padding = PaddingValues(start = if (sym != null) 16.dp else 22.dp, end = 22.dp),
        enabled = enabled,
    ) {
        val tint = if (enabled) fg else c.textFaint
        if (sym != null) SymIcon(sym, size = 20.dp, tint = tint)
        Text(label, style = OiType.Button, color = tint, maxLines = 1)
    }
}

/** Grid | list style toggle: one pill, the picked option tinted. */
@Composable
fun OiSegmented(options: List<Pair<String, String>>, selected: Int, onSelect: (Int) -> Unit, modifier: Modifier = Modifier) {
    val c = Oi.colors
    Row(
        modifier.height(46.dp).clip(RoundedCornerShape(23.dp)).background(c.field).padding(4.dp),
        horizontalArrangement = Arrangement.spacedBy(2.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        options.forEachIndexed { i, (sym, label) ->
            val on = i == selected
            Box(
                Modifier.size(38.dp).clip(CircleShape).background(if (on) c.primarySoft else Color.Transparent).clickable { onSelect(i) },
                contentAlignment = Alignment.Center,
            ) {
                SymIcon(sym, size = 20.dp, tint = if (on) c.onPrimarySoft else c.textMuted, filled = on, contentDescription = label)
            }
        }
    }
}

/**
 * Search pill. With [active] it shows the `primary` ring (the search screen); [onFocus] is told
 * when the field gains focus, so a page can switch to its search results.
 */
@Composable
fun OiSearchField(
    query: String,
    onQuery: (String) -> Unit,
    placeholder: String,
    modifier: Modifier = Modifier,
    height: Dp = 46.dp,
    focusRequester: FocusRequester = remember { FocusRequester() },
    onFocus: (Boolean) -> Unit = {},
) {
    val c = Oi.colors
    val interaction = remember { MutableInteractionSource() }
    val focused by interaction.collectIsFocusedAsState()
    androidx.compose.runtime.LaunchedEffect(focused) { onFocus(focused) }
    val active = focused || query.isNotEmpty()
    Row(
        modifier
            .height(height)
            .clip(RoundedCornerShape(height / 2))
            .background(c.field)
            .then(if (focused) Modifier.border(2.dp, c.primary, RoundedCornerShape(height / 2)) else Modifier)
            .clickable { focusRequester.requestFocus() }
            .padding(start = 14.dp, end = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        SymIcon(Sym.Search, tint = if (active) c.primary else c.textMuted)
        Spacer(Modifier.width(10.dp))
        Box(Modifier.weight(1f), contentAlignment = Alignment.CenterStart) {
            if (query.isEmpty()) Text(placeholder, style = OiType.Body, color = c.textFaint, maxLines = 1, overflow = TextOverflow.Ellipsis)
            BasicTextField(
                value = query,
                onValueChange = onQuery,
                singleLine = true,
                textStyle = OiType.Label.copy(color = c.text),
                cursorBrush = SolidColor(c.primary),
                interactionSource = interaction,
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                keyboardActions = KeyboardActions(onSearch = { }),
                modifier = Modifier.fillMaxWidth().focusRequester(focusRequester),
            )
        }
        if (query.isNotEmpty()) {
            OiIconButton(Sym.Cancel, "Clear search", { onQuery("") }, size = 32.dp, iconSize = 22.dp, background = Color.Transparent, tint = c.textFaint, filled = true)
        }
    }
}

/** A text field in a dialog: `field` background, `primary` ring while focused. */
@Composable
fun OiTextField(
    value: TextFieldValue,
    onValueChange: (TextFieldValue) -> Unit,
    modifier: Modifier = Modifier,
    leading: (@Composable () -> Unit)? = null,
    placeholder: String = "",
    focusRequester: FocusRequester = remember { FocusRequester() },
    onDone: () -> Unit = {},
    /** Red outline (e.g. a name that's taken); the message goes under the field. */
    error: Boolean = false,
    keyboardType: androidx.compose.ui.text.input.KeyboardType = androidx.compose.ui.text.input.KeyboardType.Text,
    visualTransformation: androidx.compose.ui.text.input.VisualTransformation = androidx.compose.ui.text.input.VisualTransformation.None,
    trailing: (@Composable RowScope.() -> Unit)? = null,
) {
    val c = Oi.colors
    val interaction = remember { MutableInteractionSource() }
    val focused by interaction.collectIsFocusedAsState()
    Row(
        modifier
            .fillMaxWidth()
            .height(52.dp)
            .clip(RoundedCornerShape(14.dp))
            .background(c.field)
            .border(2.dp, if (error) c.danger else if (focused) c.primary else Color.Transparent, RoundedCornerShape(14.dp))
            .padding(start = 14.dp, end = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (leading != null) {
            leading()
            Spacer(Modifier.width(12.dp))
        }
        Box(Modifier.weight(1f), contentAlignment = Alignment.CenterStart) {
            if (value.text.isEmpty() && placeholder.isNotEmpty()) Text(placeholder, style = OiType.Label, color = c.textFaint)
            BasicTextField(
                value = value,
                onValueChange = onValueChange,
                singleLine = true,
                textStyle = OiType.Label.copy(color = c.text, fontSize = OiType.Label.fontSize * 1.07f),
                cursorBrush = SolidColor(c.primary),
                interactionSource = interaction,
                visualTransformation = visualTransformation,
                keyboardOptions = KeyboardOptions(keyboardType = keyboardType, imeAction = ImeAction.Done),
                keyboardActions = KeyboardActions(onDone = { onDone() }),
                modifier = Modifier.fillMaxWidth().focusRequester(focusRequester),
            )
        }
        if (value.text.isNotEmpty()) {
            OiIconButton(Sym.Cancel, "Clear", { onValueChange(TextFieldValue("")) }, size = 34.dp, background = Color.Transparent, tint = c.textFaint, filled = true)
        }
        trailing?.invoke(this)
    }
}

/** A dialog in the 2.0 style: `card` surface, 26 dp corners, 24 dp padding. */
@Composable
fun OiDialog(onDismiss: () -> Unit, width: Dp = 460.dp, gap: Dp = 18.dp, content: @Composable ColumnScope.() -> Unit) {
    val c = Oi.colors
    Dialog(onDismissRequest = onDismiss, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Column(
            Modifier
                .padding(24.dp)
                .width(width)
                .shadow(24.dp, RoundedCornerShape(26.dp))
                .clip(RoundedCornerShape(26.dp))
                .background(c.card)
                .border(1.dp, c.outline, RoundedCornerShape(26.dp))
                .padding(24.dp),
            verticalArrangement = Arrangement.spacedBy(gap),
            content = content,
        )
    }
}

/** Title (and optional subtitle) at the top of an [OiDialog]. */
@Composable
fun OiDialogTitle(title: String, subtitle: String? = null) {
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text(title, style = OiType.DialogTitle, color = Oi.colors.text)
        if (subtitle != null) Text(subtitle, style = OiType.Body, color = Oi.colors.textMuted, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

/** The buttons along the bottom of a dialog, right-aligned (an optional [start] item on the left). */
@Composable
fun OiDialogActions(start: (@Composable () -> Unit)? = null, content: @Composable RowScope.() -> Unit) {
    Row(Modifier.fillMaxWidth().padding(top = 4.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        start?.invoke()
        Spacer(Modifier.weight(1f))
        content()
    }
}

/** A popup menu in the 2.0 style (260 dp wide card, 20 dp corners). */
@Composable
fun OiMenu(expanded: Boolean, onDismiss: () -> Unit, offset: DpOffset = DpOffset(0.dp, 6.dp), width: Dp = 260.dp, content: @Composable ColumnScope.() -> Unit) {
    val c = Oi.colors
    val card = if (expanded) cardOrigin() else DpOffset.Zero
    DropdownMenu(
        expanded = expanded,
        onDismissRequest = onDismiss,
        offset = offset + card,
        shape = RoundedCornerShape(20.dp),
        containerColor = c.card,
        tonalElevation = 0.dp,
        shadowElevation = 16.dp,
        border = BorderStroke(1.dp, c.outline),
    ) {
        Column(Modifier.width(width).padding(horizontal = 8.dp), content = content)
    }
}

/**
 * Inside a floating card (a popup) Compose places a menu as if the card began at the window's corner:
 * how far from there the card really is. Zero anywhere else.
 */
@Composable
private fun cardOrigin(): DpOffset {
    val root = androidx.compose.ui.platform.LocalView.current.rootView
    val context = androidx.compose.ui.platform.LocalContext.current
    val kind = (root.layoutParams as? android.view.WindowManager.LayoutParams)?.type
    // Compose has used both kinds of window for its popups.
    if (kind != android.view.WindowManager.LayoutParams.TYPE_APPLICATION_PANEL && kind != android.view.WindowManager.LayoutParams.TYPE_APPLICATION_SUB_PANEL) return DpOffset.Zero
    val window = generateSequence(context) { (it as? android.content.ContextWrapper)?.baseContext }
        .filterIsInstance<android.app.Activity>().firstOrNull()?.window?.decorView ?: return DpOffset.Zero
    val at = IntArray(2).also(root::getLocationOnScreen)
    val from = IntArray(2).also(window::getLocationOnScreen)
    return with(androidx.compose.ui.platform.LocalDensity.current) { DpOffset((at[0] - from[0]).toDp(), (at[1] - from[1]).toDp()) }
}

/** One menu row: icon, label, optional description or trailing check. */
@Composable
fun OiMenuItem(
    label: String,
    sym: String?,
    onClick: () -> Unit,
    description: String? = null,
    danger: Boolean = false,
    iconTint: Color? = null,
    iconBox: Color? = null,
    selected: Boolean = false,
    enabled: Boolean = true,
    minHeight: Dp = Dp.Unspecified,
) {
    val c = Oi.colors
    val fg = when {
        !enabled -> c.textFaint
        danger -> c.danger
        selected -> c.onPrimarySoft
        else -> c.text
    }
    Row(
        Modifier
            .fillMaxWidth()
            .heightIn(min = minHeight)
            .clip(RoundedCornerShape(12.dp))
            .background(if (selected) c.primarySoft else Color.Transparent)
            .clickable(enabled = enabled, onClick = onClick)
            .padding(horizontal = 12.dp, vertical = if (iconBox != null) 10.dp else 11.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (sym != null) {
            if (iconBox != null) {
                Box(Modifier.size(40.dp).clip(RoundedCornerShape(12.dp)).background(iconBox), contentAlignment = Alignment.Center) {
                    SymIcon(sym, tint = iconTint ?: fg)
                }
            } else {
                SymIcon(sym, size = 20.dp, tint = iconTint ?: if (danger || selected) fg else c.textMuted)
            }
            Spacer(Modifier.width(12.dp))
        }
        Column(Modifier.weight(1f)) {
            Text(label, style = if (selected || description != null) OiType.Button else OiType.Label.copy(fontSize = OiType.Button.fontSize), color = fg, maxLines = 1)
            if (description != null) Text(description, style = OiType.Meta, color = c.textMuted, maxLines = 1)
        }
        if (selected) SymIcon(Sym.Check, size = 20.dp, tint = fg)
    }
}

@Composable
fun OiMenuDivider() {
    Box(Modifier.fillMaxWidth().padding(vertical = 3.dp).height(1.dp).background(Oi.colors.outline))
}

/** Small caps label inside a menu ("SORT"). */
@Composable
fun OiMenuLabel(text: String) {
    Text(text.uppercase(), style = OiType.Caps, color = Oi.colors.textFaint, modifier = Modifier.padding(start = 12.dp, top = 6.dp, bottom = 4.dp))
}

/** Filter chip: outlined, or tinted when on. An optional colour dot in front. */
@Composable
fun OiChip(label: String, selected: Boolean, onClick: () -> Unit, dot: Color? = null, sym: String? = null, closable: Boolean = false) {
    val c = Oi.colors
    Row(
        Modifier
            .height(34.dp)
            .clip(RoundedCornerShape(17.dp))
            .background(if (selected) c.primarySoft else Color.Transparent)
            .then(if (selected) Modifier else Modifier.border(1.dp, c.outline, RoundedCornerShape(17.dp)))
            .clickable(onClick = onClick)
            .padding(start = if (dot != null || sym != null) 12.dp else 14.dp, end = 14.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(7.dp),
    ) {
        if (selected && dot == null) SymIcon(Sym.Check, size = 16.dp, tint = c.onPrimarySoft)
        if (dot != null) Box(Modifier.size(9.dp).clip(CircleShape).background(dot))
        if (sym != null) SymIcon(sym, size = 16.dp, tint = if (selected) c.onPrimarySoft else c.primary)
        Text(label, style = if (selected) OiType.Button.copy(fontSize = OiType.Count.fontSize) else OiType.Count, color = if (selected) c.onPrimarySoft else c.text)
        // A picked filter chip shows × (tapping the chip removes it).
        if (closable && selected) SymIcon(Sym.Close, size = 16.dp, tint = c.onPrimarySoft)
    }
}

/** Section header: title, count, and an optional link on the right ("All 124 folders ›"). */
@Composable
fun OiSectionHeader(
    title: String,
    count: Int? = null,
    modifier: Modifier = Modifier,
    leading: (@Composable () -> Unit)? = null,
    linkLabel: String? = null,
    onLink: () -> Unit = {},
    titleColor: Color = Oi.colors.text,
    prefix: String? = null,
) {
    val c = Oi.colors
    Row(modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        leading?.invoke()
        if (prefix != null) Text(prefix, style = OiType.Section.copy(fontWeight = androidx.compose.ui.text.font.FontWeight.Medium), color = c.textMuted, maxLines = 1)
        // Title + count take the free width (the title shortens with … first), so the link sits at the right edge.
        Row(Modifier.weight(1f), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(title, style = OiType.Section, color = titleColor, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f, fill = false))
            if (count != null) Text("$count", style = OiType.Count.copy(fontSize = OiType.Count.fontSize * 1.07f), color = c.textFaint)
        }
        if (linkLabel != null) {
            Row(
                Modifier.clip(RoundedCornerShape(8.dp)).clickable(onClick = onLink).padding(horizontal = 4.dp, vertical = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(linkLabel, style = OiType.Button.copy(fontSize = OiType.Count.fontSize * 1.04f), color = c.primary)
                SymIcon(Sym.ChevronRight, size = 18.dp, tint = c.primary)
            }
        }
    }
}

/** The tick circle on a card in select mode. */
@Composable
fun OiTick(picked: Boolean, modifier: Modifier = Modifier) {
    val c = Oi.colors
    if (picked) {
        Box(modifier.size(26.dp).clip(CircleShape).background(c.primary), contentAlignment = Alignment.Center) {
            SymIcon(Sym.Check, size = 18.dp, tint = c.onPrimary, contentDescription = "Selected")
        }
    } else {
        Box(
            modifier.size(26.dp).clip(CircleShape).background(Color(0x8014151A)).border(2.dp, Color.White, CircleShape)
                .semantics { contentDescription = "Not selected" },
        )
    }
}

/** Square checkbox (22 dp): filled `primary` with a tick, or an outline; [partial] shows a dash. */
@Composable
fun OiCheckbox(checked: Boolean, partial: Boolean = false) {
    val c = Oi.colors
    if (checked || partial) {
        Box(Modifier.size(22.dp).clip(RoundedCornerShape(6.dp)).background(c.primary), contentAlignment = Alignment.Center) {
            if (checked) SymIcon(Sym.Check, size = 18.dp, tint = c.onPrimary)
            else Box(Modifier.size(width = 10.dp, height = 2.dp).background(c.onPrimary))
        }
    } else {
        Box(Modifier.size(22.dp).clip(RoundedCornerShape(6.dp)).border(2.dp, c.textFaint, RoundedCornerShape(6.dp)))
    }
}
