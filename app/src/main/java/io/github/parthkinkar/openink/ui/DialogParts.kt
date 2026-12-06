package io.github.parthkinkar.openink.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp

// Shared pieces of the 2.0 dialogs (FigCraft page "Dialogs"): export, import, convert, rotate,
// screenshot, link and confirm. The dialog frame itself is [OiDialog].

internal enum class DlgKind { Primary, Secondary, Quiet, Danger }

/**
 * A 42 dp dialog button: Primary (filled `primary`), Secondary (`field`), Quiet (muted text only,
 * e.g. Cancel) or Danger (red). Disabled buttons turn `field` with faint text.
 */
@Composable
internal fun DlgButton(
    label: String,
    onClick: () -> Unit,
    kind: DlgKind,
    modifier: Modifier = Modifier,
    sym: String? = null,
    enabled: Boolean = true,
    height: Dp = 42.dp,
    fontSize: Float = 14f,
    iconSize: Dp = 18.dp,
    padding: PaddingValues? = null,
) {
    val c = Oi.colors
    val (bg, fg) = when {
        !enabled -> (if (kind == DlgKind.Quiet) Color.Transparent else c.field) to c.textFaint
        kind == DlgKind.Primary -> c.primary to c.onPrimary
        kind == DlgKind.Secondary -> c.field to c.text
        kind == DlgKind.Danger -> OiAccent.DeleteRed to Color.White
        else -> Color.Transparent to c.textMuted
    }
    val pad = padding ?: when {
        kind == DlgKind.Quiet -> PaddingValues(horizontal = 16.dp)
        sym != null -> PaddingValues(start = if (kind == DlgKind.Primary) 18.dp else 16.dp, end = if (kind == DlgKind.Primary) 22.dp else 20.dp)
        else -> PaddingValues(horizontal = if (kind == DlgKind.Secondary) 20.dp else 22.dp)
    }
    Row(
        modifier.height(height).clip(RoundedCornerShape(height / 2)).background(bg)
            .clickable(enabled = enabled, role = Role.Button, onClick = onClick).padding(pad),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp, Alignment.CenterHorizontally),
    ) {
        if (sym != null) SymIcon(sym, size = iconSize, tint = fg, filled = kind == DlgKind.Primary && sym == Sym.Share)
        Text(
            label,
            style = aiText(fontSize, if (kind == DlgKind.Quiet) FontWeight.Medium else FontWeight.SemiBold),
            color = fg, maxLines = 1,
        )
    }
}

/** The dialog's bottom row: an optional [start] button (Cancel / Close) on the left, the rest on the right. */
@Composable
internal fun DlgActions(start: (@Composable () -> Unit)? = null, content: @Composable RowScope.() -> Unit) {
    Row(Modifier.fillMaxWidth().padding(top = 4.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        start?.invoke()
        Spacer(Modifier.weight(1f))
        content()
    }
}

/** Dialog title (Inter Display Semi Bold), with an optional 36 dp `primarySoft` icon badge before it. */
@Composable
internal fun DlgTitle(title: String, sym: String? = null, size: Float = if (sym != null) 20f else 22f) {
    val c = Oi.colors
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        if (sym != null) {
            Box(Modifier.size(36.dp).clip(RoundedCornerShape(10.dp)).background(c.primarySoft), contentAlignment = Alignment.Center) {
                SymIcon(sym, size = 19.dp, tint = c.onPrimarySoft)
            }
        }
        Text(title, style = OiType.DialogTitle.copy(fontSize = size.sp), color = c.text)
    }
}

/** A dialog's explanation line(s) under the title (13.5, muted). */
@Composable
internal fun DlgText(text: String, size: Float = 13.5f, color: Color = Oi.colors.textMuted) {
    Text(text, style = aiText(size, lineHeight = size + 6f), color = color)
}

/** "PAGES", "CHECK THE TEXT": small caps label (muted, or `primary` above a field). */
@Composable
internal fun DlgCaps(text: String, color: Color = Oi.colors.textMuted) {
    Text(text.uppercase(), style = TextStyle(fontFamily = InterFamily, fontWeight = FontWeight.SemiBold, fontSize = 11.5.sp, letterSpacing = 0.08.em), color = color)
}

/** A 12 sp hint under a control. */
@Composable
internal fun DlgHint(text: String) {
    Text(text, style = aiText(12f, lineHeight = 16f), color = Oi.colors.textMuted)
}

/** A `field` row with a title, its explanation and the panel switch ("Include paper background"). */
@Composable
internal fun DlgSwitchRow(title: String, hint: String, checked: Boolean, onChange: (Boolean) -> Unit, enabled: Boolean = true) {
    val c = Oi.colors
    Row(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(c.field)
            .clickable(enabled = enabled, role = Role.Switch) { onChange(!checked) }
            .padding(start = 24.dp, end = 14.dp, top = 20.dp, bottom = 20.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(title, style = aiText(14.5f, FontWeight.Medium), color = c.text)
            Text(hint, style = aiText(12f, lineHeight = 16f), color = c.textMuted)
        }
        PanelSwitch(checked, onChange, enabled = enabled)
    }
}

/** "Creating PDF…": a `field` pill with a small spinner. */
@Composable
internal fun DlgProgress(text: String) {
    val c = Oi.colors
    Row(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(c.field).padding(horizontal = 14.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        DlgSpinner(18.dp, 2.5.dp)
        Text(text, style = aiText(13.5f, FontWeight.Medium), color = c.text)
    }
}

@Composable
internal fun DlgSpinner(size: Dp, stroke: Dp) {
    CircularProgressIndicator(Modifier.size(size), color = Oi.colors.primary, strokeWidth = stroke, trackColor = Color.Transparent)
}

/** A red callout for an error inside a dialog. */
@Composable
internal fun DlgError(text: String) {
    val c = Oi.colors
    val shape = RoundedCornerShape(14.dp)
    Row(
        Modifier.fillMaxWidth().clip(shape).background(c.danger.copy(alpha = 0.10f)).border(1.dp, c.danger.copy(alpha = 0.33f), shape)
            .padding(horizontal = 14.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        SymIcon(Sym.Error, size = 20.dp, tint = c.danger, filled = true)
        Text(text, style = aiText(13f, lineHeight = 18f), color = c.text)
    }
}

/**
 * A choice card with a radio ("Split across A4 pages"): picked = `primarySoft` with a `primary`
 * ring, otherwise `field` with an `outline` ring.
 */
@Composable
internal fun DlgRadioCard(title: String, hint: String, selected: Boolean, enabled: Boolean = true, onClick: () -> Unit) {
    val c = Oi.colors
    val shape = RoundedCornerShape(14.dp)
    Row(
        Modifier.fillMaxWidth().clip(shape).background(if (selected) c.primarySoft else c.field)
            .border(if (selected) 1.5.dp else 1.dp, if (selected) c.primary else c.outline, shape)
            .clickable(enabled = enabled, role = Role.RadioButton, onClick = onClick)
            .padding(horizontal = 16.dp, vertical = 14.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        Box(Modifier.size(22.dp), contentAlignment = Alignment.Center) {
            if (selected) {
                Box(Modifier.size(22.dp).border(2.dp, c.primary, CircleShape), contentAlignment = Alignment.Center) {
                    Box(Modifier.size(8.dp).clip(CircleShape).background(c.primary))
                }
            } else {
                Box(Modifier.size(18.dp).border(1.5.dp, c.textMuted, CircleShape))
            }
        }
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(title, style = aiText(14f, if (selected) FontWeight.SemiBold else FontWeight.Medium), color = if (selected) c.onPrimarySoft else c.text)
            Text(hint, style = aiText(12f, lineHeight = 16f), color = if (selected) c.onPrimarySoft else c.textMuted)
        }
    }
}

/** A blocking progress card with no buttons ("Importing PDF…"). */
@Composable
internal fun DlgBusyCard(text: String) {
    val c = Oi.colors
    val shape = RoundedCornerShape(20.dp)
    Row(
        Modifier.shadow(20.dp, shape).clip(shape).background(c.card).border(1.dp, c.outline, shape).padding(horizontal = 26.dp, vertical = 20.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        DlgSpinner(24.dp, 3.dp)
        Text(text, style = aiText(16f, FontWeight.SemiBold), color = c.text)
    }
}
