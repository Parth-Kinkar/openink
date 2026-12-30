package io.github.parthkinkar.openink.ui

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlin.math.roundToInt

// Unified Settings 2.0 card grammar (FigCraft "Components" -> Settings/* and "Settings rebuild").

/** Category sections in the sidebar and portrait list. */
enum class SettingsCategoryGroup(val label: String) {
    APP_WRITING("APP & WRITING"),
    SYNC_TOOLS("SYNC & TOOLS"),
    SYSTEM("SYSTEM"),
}

/** All destinations inside the rebuilt library Settings. */
enum class SettingsCategory(
    val title: String,
    val subtitle: String,
    val group: SettingsCategoryGroup,
    val sym: String,
) {
    APPEARANCE("Appearance", "Theme, screen and night mode", SettingsCategoryGroup.APP_WRITING, Sym.Palette),
    TOOLBAR("Toolbar", "Where it sits and which tools it shows", SettingsCategoryGroup.APP_WRITING, Sym.Widgets),
    PEN_ERASER("Pen and eraser", "What the pen and the eraser do on the page", SettingsCategoryGroup.APP_WRITING, Sym.InkPen),
    HOVER_TAPS("Hover and taps", "A pen held above the screen, and taps with several fingers", SettingsCategoryGroup.APP_WRITING, Sym.TouchApp),
    TABS_SCROLLING("Tabs and scrolling", "Moving between notebooks and through long ones", SettingsCategoryGroup.APP_WRITING, Sym.SwapVert),
    FONTS("Fonts", "Fonts for text boxes and tables", SettingsCategoryGroup.APP_WRITING, Sym.TextFields),
    HANDWRITING("Handwriting & search", "On-device handwriting index and PDF text search", SettingsCategoryGroup.APP_WRITING, Sym.Draw),
    AI("AI", "On-device summaries and bring-your-own-key cloud AI", SettingsCategoryGroup.APP_WRITING, Sym.AutoAwesome),
    DRIVE("Google Drive", "Optional backup and PDF copies in your Drive", SettingsCategoryGroup.SYNC_TOOLS, Sym.CloudDone),
    TODO("To-do", "Sync tasks with an external to-do list", SettingsCategoryGroup.SYNC_TOOLS, Sym.Checklist),
    FOCUS("Focus", "Timer durations, breaks and task links", SettingsCategoryGroup.SYNC_TOOLS, Sym.Timer),
    STORAGE_PRIVACY("Storage & privacy", "Space used on this tablet and what leaves it", SettingsCategoryGroup.SYSTEM, Sym.Storage),
    ABOUT("About", "App version, updates and credits", SettingsCategoryGroup.SYSTEM, Sym.Info),
}

/** The sections that are also in the Settings panel inside a notebook, drawn by [WritingSettings] in both places. */
internal val InNotebookCategories = listOf(
    SettingsCategory.APPEARANCE, SettingsCategory.TOOLBAR, SettingsCategory.PEN_ERASER, SettingsCategory.HOVER_TAPS,
    SettingsCategory.TABS_SCROLLING, SettingsCategory.FONTS, SettingsCategory.HANDWRITING,
)

/** Sidebar / list item display metadata. */
@Immutable
data class SettingsCategoryMeta(
    val category: SettingsCategory,
    val status: String? = null,
    val showDot: Boolean = false,
    val statusPrimary: Boolean = false,
    val statusGreen: Boolean = false,
)

/** One searchable setting entry inside [LibrarySettingsScreen]. */
@Immutable
data class SettingsSearchEntry(
    val id: String,
    val title: String,
    val path: String,
    val category: SettingsCategory,
    val keywords: String = "",
)

@Immutable
data class StorageSegmentUi(
    val id: String,
    val label: String,
    val hint: String? = null,
    val sizeBytes: Long,
    val sizeLabel: String,
    val color: Color,
    val targetCategory: SettingsCategory? = null,
    val isFocusSounds: Boolean = false,
    val isCache: Boolean = false,
)

enum class PrivacyStatusKind { ON, OFF, ON_DEMAND }

@Immutable
data class PrivacyServiceUi(
    val id: String,
    val name: String,
    val summary: String,
    val statusLabel: String,
    val statusKind: PrivacyStatusKind,
    val targetCategory: SettingsCategory,
)

@Immutable
data class SettingsStorageUi(
    val totalLabel: String = "0 MB used on this tablet",
    val freeLabel: String = "— free",
    val cacheLabel: String = "0 MB",
    val cacheEmpty: Boolean = true,
    val clearingCache: Boolean = false,
    val cacheClearedNote: String? = null,
    val segments: List<StorageSegmentUi> = emptyList(),
)

@Immutable
data class SettingsCreditsUi(
    val soundCredits: List<String> = defaultSoundCredits(),
    val libraries: List<String> = defaultLibraryCredits(),
)

internal fun defaultSoundCredits(): List<String> = listOf(
    "Rain · timothyd4y (freesound.org #527500 · CC0)",
    "Thunder · fran_marenco (freesound.org #796529 · CC0)",
    "Forest birds · vhio (freesound.org #798395 · CC0)",
    "Stream · Petrosilia (freesound.org #592995 · CC0)",
    "Fireplace · yfjesse (freesound.org #734248 · CC0)",
    "Café · bittermelonheart (freesound.org #732984 · CC0)",
    "Night crickets · ES335-001 (freesound.org #440574 · CC0)",
    "Train · nicotep (freesound.org #559337 · CC0)",
)

internal fun defaultLibraryCredits(): List<String> = listOf(
    "Jetpack Compose, AndroidX Ink, DataStore & WorkManager (Apache-2.0)",
    "LiteRT-LM (Apache-2.0)",
    "Google ML Kit and Google Play services (Google APIs Terms of Service)",
    "Anthropic Java SDK (MIT)",
    "Inter font (SIL OFL 1.1)",
    "Google Fonts: each font you download has its own open-source licence (mostly SIL OFL 1.1)",
    "Material Symbols Rounded icons (Apache-2.0)",
)

@Composable
internal fun settingsHighlightBackground(highlighted: Boolean): Color {
    val target = if (highlighted) Oi.colors.primarySoft.copy(alpha = 0.72f) else Color.Transparent
    val animated by animateColorAsState(targetValue = target, animationSpec = tween(durationMillis = 1000), label = "settingsRowFlash")
    return animated
}

/** Uppercase section label in `primary` with optional right item or 2-line muted hint. */
@Composable
fun SettingsSectionLabel(
    title: String,
    hint: String? = null,
    trailing: (@Composable () -> Unit)? = null,
) {
    val c = Oi.colors
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text(title.uppercase(), style = OiType.Caps, color = c.primary, modifier = Modifier.weight(1f))
            trailing?.invoke()
        }
        if (hint != null) {
            Text(hint, style = aiText(12.5f, lineHeight = 17f), color = c.textMuted)
        }
    }
}

/** Landscape left-sidebar category item (`42 dp` plain, `50 dp` when showing muted status). */
@Composable
fun SettingsCategoryItem(
    meta: SettingsCategoryMeta,
    selected: Boolean,
    onClick: () -> Unit,
) {
    val c = Oi.colors
    val shape = RoundedCornerShape(12.dp)
    val hasStatus = !meta.status.isNullOrBlank()
    Row(
        Modifier
            .fillMaxWidth()
            .height(if (hasStatus) 50.dp else 42.dp)
            .clip(shape)
            .background(if (selected) c.primarySoft else Color.Transparent)
            .clickable(onClick = onClick)
            .padding(horizontal = 12.dp, vertical = if (hasStatus) 6.dp else 0.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        SymIcon(
            meta.category.sym,
            size = 20.dp,
            tint = if (selected) c.onPrimarySoft else c.textMuted,
            filled = selected,
        )
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(1.dp)) {
            Text(
                meta.category.title,
                style = aiText(14f, if (selected) FontWeight.SemiBold else FontWeight.Medium),
                color = if (selected) c.onPrimarySoft else c.text,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            if (hasStatus) {
                Text(
                    meta.status,
                    style = aiText(11.5f),
                    color = when {
                        selected -> c.onPrimarySoft
                        meta.statusPrimary -> c.primary
                        else -> c.textMuted
                    },
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
        if (meta.showDot) {
            Box(Modifier.size(8.dp).clip(CircleShape).background(c.primary))
        }
    }
}

/** Portrait category list row inside a grouped card (`>= 60 dp`, soft icon badge + chevron). */
@Composable
fun SettingsPortraitCategoryRow(
    meta: SettingsCategoryMeta,
    onClick: () -> Unit,
) {
    val c = Oi.colors
    val iconBg = if (meta.statusGreen) AiGreenBase.copy(alpha = 0.14f) else c.primarySoft
    val iconTint = if (meta.statusGreen) aiGreen() else c.onPrimarySoft
    Row(
        Modifier
            .fillMaxWidth()
            .heightIn(min = 60.dp)
            .clickable(onClick = onClick)
            .padding(start = 16.dp, end = 20.dp, top = 12.dp, bottom = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        Box(
            Modifier.size(36.dp).clip(RoundedCornerShape(10.dp)).background(iconBg),
            contentAlignment = Alignment.Center,
        ) {
            SymIcon(meta.category.sym, size = 20.dp, tint = iconTint, filled = true)
        }
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(meta.category.title, style = aiText(15f, FontWeight.SemiBold), color = c.text, maxLines = 1, overflow = TextOverflow.Ellipsis)
            if (!meta.status.isNullOrBlank()) {
                Text(
                    meta.status,
                    style = aiText(12.5f, if (meta.statusPrimary) FontWeight.Medium else FontWeight.Normal),
                    color = if (meta.statusPrimary) c.primary else c.textMuted,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
        if (meta.showDot) {
            Box(Modifier.size(8.dp).clip(CircleShape).background(c.primary))
        }
        SymIcon(Sym.ChevronRight, size = 20.dp, tint = c.textMuted)
    }
}

/** Unified card container (`card`, `1 dp outline`, `20 dp` corners). */
@Composable
fun SettingsGroup(
    modifier: Modifier = Modifier,
    content: @Composable ColumnScope.() -> Unit,
) {
    val c = Oi.colors
    val shape = RoundedCornerShape(20.dp)
    Column(
        modifier
            .fillMaxWidth()
            .clip(shape)
            .background(c.card)
            .border(1.dp, c.outline, shape),
        content = content,
    )
}

/** Inset `1 dp outline` divider between rows inside a [SettingsGroup]. */
@Composable
fun SettingsInsetRule() {
    Box(Modifier.fillMaxWidth().padding(horizontal = 20.dp).height(1.dp).background(Oi.colors.outline))
}

/** `Settings/Row` — Switch variant (`>= 56 dp`). */
@Composable
fun SettingsSwitchRow(
    title: String,
    hint: String?,
    checked: Boolean,
    onChange: (Boolean) -> Unit,
    vertical: Dp = 14.dp,
    enabled: Boolean = true,
    highlighted: Boolean = false,
) {
    val c = Oi.colors
    Row(
        Modifier
            .fillMaxWidth()
            .heightIn(min = 56.dp)
            .background(settingsHighlightBackground(highlighted))
            .clickable(enabled = enabled, role = Role.Switch) { onChange(!checked) }
            .padding(horizontal = 20.dp, vertical = vertical),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(title, style = aiText(14.5f, FontWeight.Medium), color = if (enabled) c.text else c.textMuted)
            if (!hint.isNullOrBlank()) {
                Text(hint, style = aiText(12.5f, lineHeight = 17f), color = c.textMuted)
            }
        }
        PanelSwitch(checked, onChange, enabled = enabled)
    }
}

/** `Settings/Row` — Value + chevron variant (`>= 56 dp`). */
@Composable
fun SettingsValueChevronRow(
    title: String,
    hint: String? = null,
    value: String? = null,
    valueColor: Color = Oi.colors.textMuted,
    trailingSym: String = Sym.ChevronRight,
    highlighted: Boolean = false,
    onClick: () -> Unit,
) {
    val c = Oi.colors
    Row(
        Modifier
            .fillMaxWidth()
            .heightIn(min = 56.dp)
            .background(settingsHighlightBackground(highlighted))
            .clickable(onClick = onClick)
            .padding(horizontal = 20.dp, vertical = 14.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(title, style = aiText(14.5f, FontWeight.Medium), color = c.text)
            if (!hint.isNullOrBlank()) {
                Text(hint, style = aiText(12.5f, lineHeight = 17f), color = c.textMuted)
            }
        }
        if (!value.isNullOrBlank()) {
            Text(value, style = aiText(13f, FontWeight.Medium), color = valueColor, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        SymIcon(trailingSym, size = 20.dp, tint = c.textMuted)
    }
}

/** `Settings/Row` — Segmented variant (`>= 56 dp`). */
@Composable
fun SettingsSegmentedRow(
    title: String,
    options: List<String>,
    selected: Int,
    hint: String? = null,
    fontSize: Float = 13f,
    enabled: Boolean = true,
    highlighted: Boolean = false,
    onSelect: (Int) -> Unit,
) {
    val c = Oi.colors
    Column(
        Modifier
            .fillMaxWidth()
            .background(settingsHighlightBackground(highlighted))
            .padding(horizontal = 20.dp, vertical = 14.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Text(title, style = aiText(14.5f, FontWeight.Medium), color = c.text)
        SettingsSegmented(options = options, selected = selected, fontSize = fontSize, enabled = enabled, onSelect = onSelect)
        if (!hint.isNullOrBlank()) {
            Text(hint, style = aiText(12.5f, lineHeight = 17f), color = c.textMuted)
        }
    }
}

/** `Settings/Row` — Action pill variant (`>= 56 dp`). */
@Composable
internal fun SettingsActionPillRow(
    title: String,
    hint: String? = null,
    actionLabel: String,
    actionSym: String? = null,
    kind: AiPillKind = AiPillKind.Secondary,
    enabled: Boolean = true,
    highlighted: Boolean = false,
    onClick: () -> Unit,
) {
    val c = Oi.colors
    Row(
        Modifier
            .fillMaxWidth()
            .heightIn(min = 56.dp)
            .background(settingsHighlightBackground(highlighted))
            .padding(horizontal = 20.dp, vertical = 14.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(title, style = aiText(14.5f, FontWeight.Medium), color = c.text)
            if (!hint.isNullOrBlank()) {
                Text(hint, style = aiText(12.5f, lineHeight = 17f), color = c.textMuted)
            }
        }
        if (actionSym != null && kind == AiPillKind.Secondary) {
            val shape = RoundedCornerShape(18.dp)
            Row(
                Modifier
                    .height(36.dp)
                    .clip(shape)
                    .background(c.field)
                    .then(if (enabled) Modifier.border(1.dp, c.outline, shape) else Modifier)
                    .clickable(enabled = enabled, onClick = onClick)
                    .padding(start = 12.dp, end = 14.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                SymIcon(actionSym, size = 16.dp, tint = if (enabled) c.textMuted else c.textFaint)
                Text(actionLabel, style = aiText(13f, FontWeight.SemiBold), color = if (enabled) c.text else c.textFaint, maxLines = 1)
            }
        } else {
            AiPill(label = actionLabel, onClick = onClick, kind = kind, height = 36.dp, fontSize = 13f, enabled = enabled)
        }
    }
}

/** `Settings/Row` — Status line variant (`>= 50 dp`). */
@Composable
fun SettingsStatusLineRow(
    text: String,
    failed: Boolean,
    ready: Boolean,
    highlighted: Boolean = false,
    onRetry: (() -> Unit)? = null,
) {
    val c = Oi.colors
    Row(
        Modifier
            .fillMaxWidth()
            .heightIn(min = 50.dp)
            .background(settingsHighlightBackground(highlighted))
            .padding(start = 20.dp, end = if (failed && onRetry != null) 14.dp else 20.dp, top = 12.dp, bottom = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        if (failed) {
            SymIcon(Sym.Error, size = 18.dp, tint = c.danger)
            Text(text, style = aiText(12.5f, FontWeight.Medium, 17f), color = c.danger, modifier = Modifier.weight(1f), maxLines = 2, overflow = TextOverflow.Ellipsis)
            if (onRetry != null) {
                AiPill("Try again", onRetry, AiPillKind.Link, height = 30.dp, fontSize = 12.5f, padH = 10.dp)
            }
        } else {
            Box(Modifier.size(8.dp).clip(CircleShape).background(if (ready) aiGreen() else c.primary))
            Text(text, style = aiText(12.5f, FontWeight.Medium, 17f), color = c.primary, modifier = Modifier.weight(1f), maxLines = 2, overflow = TextOverflow.Ellipsis)
        }
    }
}

/** `Settings/Slider row` — Title + value pill above, `StepSlider` below (`>= 56 dp`). */
@Composable
fun SettingsSliderRow(
    title: String,
    valueLabel: String,
    value: Int,
    range: IntRange,
    step: Int,
    highlighted: Boolean = false,
    onChange: (Int) -> Unit,
) {
    val c = Oi.colors
    val span = (range.last - range.first).coerceAtLeast(1)
    val clamped = value.coerceIn(range.first, range.last)
    val fraction = (clamped - range.first).toFloat() / span.toFloat()
    val stepsCount = (span / step).let { if (it > 1) it - 1 else 0 }
    Column(
        Modifier
            .fillMaxWidth()
            .background(settingsHighlightBackground(highlighted))
            .padding(horizontal = 20.dp, vertical = 14.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text(title, style = aiText(14.5f, FontWeight.Medium), color = c.text, modifier = Modifier.weight(1f))
            Box(
                Modifier.height(24.dp).clip(RoundedCornerShape(12.dp)).background(c.field).padding(horizontal = 10.dp),
                contentAlignment = Alignment.Center,
            ) {
                Text(valueLabel, style = aiText(12f, FontWeight.SemiBold), color = c.text)
            }
        }
        StepSlider(
            fraction = fraction,
            onChange = { f ->
                val raw = range.first + f * span
                val snapped = (range.first + ((raw - range.first) / step).roundToInt() * step).coerceIn(range.first, range.last)
                onChange(snapped)
            },
            onMinus = { onChange((clamped - step).coerceAtLeast(range.first)) },
            onPlus = { onChange((clamped + step).coerceAtMost(range.last)) },
            minusEnabled = clamped > range.first,
            plusEnabled = clamped < range.last,
            steps = stepsCount,
        )
    }
}

/** Search result row with bolded matched substring and muted category path. */
@Composable
fun SettingsSearchResultRow(
    entry: SettingsSearchEntry,
    query: String,
    selected: Boolean = false,
    compact: Boolean = true,
    onClick: () -> Unit,
) {
    val c = Oi.colors
    val titleColor = if (selected) c.onPrimarySoft else c.text
    val subColor = if (selected) c.onPrimarySoft else c.textMuted
    val trimmed = query.trim()
    val annotated = buildAnnotatedString {
        if (trimmed.isEmpty()) {
            append(entry.title)
        } else {
            val lowerTitle = entry.title.lowercase()
            val lowerQ = trimmed.lowercase()
            var start = 0
            while (start < entry.title.length) {
                val idx = lowerTitle.indexOf(lowerQ, start)
                if (idx < 0) {
                    append(entry.title.substring(start))
                    break
                }
                if (idx > start) append(entry.title.substring(start, idx))
                withStyle(SpanStyle(fontWeight = FontWeight.Bold, color = if (selected) c.onPrimarySoft else c.primary)) {
                    append(entry.title.substring(idx, idx + trimmed.length))
                }
                start = idx + trimmed.length
            }
        }
    }
    Row(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(if (compact) 12.dp else 0.dp))
            .background(if (selected && compact) c.primarySoft else Color.Transparent)
            .clickable(onClick = onClick)
            .padding(horizontal = if (compact) 12.dp else 20.dp, vertical = if (compact) 10.dp else 14.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(if (compact) 10.dp else 14.dp),
    ) {
        if (compact) {
            SymIcon(entry.category.sym, size = 20.dp, tint = if (selected) c.onPrimarySoft else c.textMuted)
        } else {
            Box(Modifier.size(36.dp).clip(RoundedCornerShape(10.dp)).background(c.primarySoft), contentAlignment = Alignment.Center) {
                SymIcon(entry.category.sym, size = 20.dp, tint = c.onPrimarySoft, filled = true)
            }
        }
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(annotated, style = aiText(if (compact) 14f else 15f, FontWeight.Medium), color = titleColor, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(entry.path, style = aiText(if (compact) 12f else 12.5f), color = subColor, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        if (!compact) SymIcon(Sym.ChevronRight, size = 20.dp, tint = c.textMuted)
    }
}

/** Empty search state ("No settings match \"xyz\""). */
@Composable
fun SettingsNoSearchResults(query: String, modifier: Modifier = Modifier) {
    val c = Oi.colors
    Column(
        modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 40.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Box(
            Modifier.size(48.dp).clip(CircleShape).background(c.field).border(1.dp, c.outline, CircleShape),
            contentAlignment = Alignment.Center,
        ) {
            SymIcon(Sym.SearchOff, size = 22.dp, tint = c.textMuted)
        }
        Text(
            "No settings match \"${query.trim()}\"",
            style = aiText(14.5f, FontWeight.SemiBold),
            color = c.text,
            textAlign = TextAlign.Center,
        )
        Text(
            "Try theme, Drive, Todoist, focus or cache.",
            style = aiText(12.5f, lineHeight = 17f),
            color = c.textMuted,
            textAlign = TextAlign.Center,
        )
    }
}

/** Stacked bar + breakdown card for Storage & privacy. */
@Composable
fun StorageUsageSummaryRow(
    storage: SettingsStorageUi,
    onClearCache: () -> Unit,
) {
    val c = Oi.colors
    val total = storage.segments.sumOf { it.sizeBytes.coerceAtLeast(0L) }.coerceAtLeast(1L)
    Column(
        Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 16.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(storage.totalLabel, style = aiText(15f, FontWeight.SemiBold), color = c.text)
                Text(
                    storage.cacheClearedNote ?: storage.freeLabel,
                    style = aiText(12.5f, if (storage.cacheClearedNote != null) FontWeight.Medium else FontWeight.Normal),
                    color = if (storage.cacheClearedNote != null) aiGreen() else c.textMuted,
                )
            }
            AiPill(
                label = when {
                    storage.clearingCache -> "Clearing…"
                    storage.cacheEmpty -> "Cleared"
                    else -> "Clear cache"
                },
                onClick = onClearCache,
                kind = AiPillKind.Secondary,
                height = 34.dp,
                fontSize = 13f,
                enabled = !storage.cacheEmpty && !storage.clearingCache,
            )
        }
        if (storage.segments.isNotEmpty()) {
            Row(
                Modifier.fillMaxWidth().height(12.dp).clip(RoundedCornerShape(6.dp)).background(c.field),
                horizontalArrangement = Arrangement.spacedBy(2.dp),
            ) {
                storage.segments.filter { it.sizeBytes >= 1_000L }.forEach { seg ->
                    val w = (seg.sizeBytes.toFloat() / total.toFloat()).coerceAtLeast(0.025f)
                    Box(Modifier.weight(w).height(12.dp).clip(RoundedCornerShape(4.dp)).background(seg.color))
                }
            }
            Text(
                storage.segments.joinToString(" · ") { "${it.label} ${it.sizeLabel}" },
                style = aiText(12f, lineHeight = 16f),
                color = c.textMuted,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

/** One category/item storage row inside `Storage & privacy`. */
@Composable
fun StorageBreakdownRow(
    segment: StorageSegmentUi,
    highlighted: Boolean = false,
    onAction: (() -> Unit)? = null,
) {
    val c = Oi.colors
    val clickableMod = if (onAction != null) Modifier.clickable(onClick = onAction) else Modifier
    Row(
        Modifier
            .fillMaxWidth()
            .heightIn(min = 56.dp)
            .background(settingsHighlightBackground(highlighted))
            .then(clickableMod)
            .padding(horizontal = 20.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Box(Modifier.size(10.dp).clip(CircleShape).background(segment.color))
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(segment.label, style = aiText(14.5f, FontWeight.Medium), color = c.text)
            if (!segment.hint.isNullOrBlank()) {
                Text(segment.hint, style = aiText(12.5f), color = c.textMuted, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
        Text(segment.sizeLabel, style = aiText(13f, FontWeight.Medium), color = c.textMuted)
        if (onAction != null) SymIcon(Sym.ChevronRight, size = 20.dp, tint = c.textMuted)
    }
}

/** Read-only service disclosure row under "What leaves this tablet". */
@Composable
fun PrivacyServiceRow(
    service: PrivacyServiceUi,
    highlighted: Boolean = false,
    onOpenCategory: () -> Unit,
) {
    val c = Oi.colors
    val (bg, fg) = when (service.statusKind) {
        PrivacyStatusKind.ON -> AiGreenBase.copy(alpha = 0.14f) to aiGreen()
        PrivacyStatusKind.OFF -> c.field to c.textMuted
        PrivacyStatusKind.ON_DEMAND -> c.primarySoft to c.onPrimarySoft
    }
    Row(
        Modifier
            .fillMaxWidth()
            .heightIn(min = 56.dp)
            .background(settingsHighlightBackground(highlighted))
            .clickable(onClick = onOpenCategory)
            .padding(horizontal = 20.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(service.name, style = aiText(14.5f, FontWeight.Medium), color = c.text)
            Text(service.summary, style = aiText(12.5f, lineHeight = 17f), color = c.textMuted, maxLines = 2, overflow = TextOverflow.Ellipsis)
        }
        Box(
            Modifier.height(24.dp).clip(RoundedCornerShape(12.dp)).background(bg).padding(horizontal = 10.dp),
            contentAlignment = Alignment.Center,
        ) {
            Text(service.statusLabel, style = aiText(12f, FontWeight.SemiBold), color = fg, maxLines = 1)
        }
        SymIcon(Sym.ChevronRight, size = 20.dp, tint = c.textMuted)
    }
}

/** Footer link row opening Openink's privacy policy in the browser. */
@Composable
fun SettingsPrivacyPolicyRow(
    highlighted: Boolean = false,
    onClick: () -> Unit,
) {
    val c = Oi.colors
    Row(
        Modifier
            .fillMaxWidth()
            .heightIn(min = 56.dp)
            .background(settingsHighlightBackground(highlighted))
            .clickable(onClick = onClick)
            .padding(horizontal = 20.dp, vertical = 14.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text("Privacy policy", style = aiText(14.5f, FontWeight.Medium), color = c.primary)
            Text("Opens Openink's privacy policy in your browser", style = aiText(12.5f), color = c.textMuted, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        SymIcon(Sym.OpenInNew, size = 18.dp, tint = c.primary)
    }
}

/** Dialog listing CC0 focus sound attributions and open-source libraries (Settings → About → Credits). */
@Composable
fun SettingsCreditsDialog(
    credits: SettingsCreditsUi,
    onDismiss: () -> Unit,
) {
    val c = Oi.colors
    OiDialog(onDismiss = onDismiss, width = 460.dp) {
        Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Text("Credits", style = OiType.DialogTitle, color = c.text, modifier = Modifier.weight(1f))
                OiIconButton(Sym.Close, "Close", onDismiss, size = 36.dp, iconSize = 18.dp)
            }
            Text("FOCUS SOUND RECORDINGS (FREESOUND · CC0)", style = OiType.Caps.copy(fontSize = 11.5.sp), color = c.primary)
            Column(
                Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(c.bg).border(1.dp, c.outline, RoundedCornerShape(14.dp)).padding(14.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                credits.soundCredits.forEach { line ->
                    Text(line, style = aiText(12f, lineHeight = 17f), color = c.textMuted)
                }
            }
            Text("OPEN-SOURCE LIBRARIES", style = OiType.Caps.copy(fontSize = 11.5.sp), color = c.primary)
            Column(
                Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(c.bg).border(1.dp, c.outline, RoundedCornerShape(14.dp)).padding(14.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                credits.libraries.forEach { line ->
                    Text(line, style = aiText(12f, lineHeight = 17f), color = c.textMuted)
                }
            }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                OiButton("Done", onDismiss, kind = OiButtonKind.Primary)
            }
        }
    }
}
