package io.github.parthkinkar.openink.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import io.github.parthkinkar.openink.OpeninkApp
import io.github.parthkinkar.openink.ai.models.ModelTask
import io.github.parthkinkar.openink.settings.AppSettings
import io.github.parthkinkar.openink.settings.SettingsRepository
import io.github.parthkinkar.openink.settings.ThemeMode

/** Which full-screen settings page is showing (from the library's gear). */
enum class SettingsPage { MAIN, AI_MODELS }

/**
 * The library's Settings: a full-screen page for app-wide things (theme, Drive, AI models,
 * updates). Writing-related settings are in the notebook's own panel ([SettingsPanel]).
 */
@Composable
fun LibrarySettingsScreen(
    settings: AppSettings,
    repo: SettingsRepository,
    page: SettingsPage,
    onPage: (SettingsPage) -> Unit,
    onClose: () -> Unit,
) {
    when (page) {
        SettingsPage.MAIN -> {
            BackHandler(onBack = onClose)
            SettingsMainPage(settings, repo, onBack = onClose, onAiModels = { onPage(SettingsPage.AI_MODELS) })
        }
        SettingsPage.AI_MODELS -> {
            BackHandler { onPage(SettingsPage.MAIN) }
            AiModelsPage(settings, repo, onBack = { onPage(SettingsPage.MAIN) })
        }
    }
}

/**
 * 2.0 Settings (FigCraft "Settings · Main"): landscape has two columns (Appearance, Screen,
 * Handwriting | AI models, Google Drive, About); portrait one column (Appearance, Screen,
 * AI models, Handwriting, Google Drive, About).
 */
@Composable
private fun SettingsMainPage(settings: AppSettings, repo: SettingsRepository, onBack: () -> Unit, onAiModels: () -> Unit) {
    SettingsPageFrame("Settings", "Theme, handwriting search, Google Drive backup and app updates", onBack) { wide ->
        if (wide) {
            SettingsColumns(
                left = {
                    AppearanceBlock(settings, repo)
                    ScreenBlock(settings, repo)
                    SettingsBlock("Handwriting") { HandwritingSettingsCard(settings) }
                },
                right = {
                    SettingsBlock("AI models") { AiModelsRow(onAiModels) }
                    SettingsBlock("Google Drive") { DriveSyncCard() }
                    SettingsBlock("To-do") { TodoSyncSettings() }
                    FocusSettingsWired()
                    SettingsBlock("About") { AboutCard(settings, repo) }
                },
            )
        } else {
            AppearanceBlock(settings, repo)
            ScreenBlock(settings, repo)
            SettingsBlock("AI models") { AiModelsRow(onAiModels) }
            SettingsBlock("Handwriting") { HandwritingSettingsCard(settings) }
            SettingsBlock("Google Drive") { DriveSyncCard() }
            SettingsBlock("To-do") { TodoSyncSettings() }
            FocusSettingsWired()
            SettingsBlock("About") { AboutCard(settings, repo) }
        }
    }
}

/**
 * The frame of both settings pages: `bg`, scrolling, 32 dp padding (28 dp at the sides in
 * portrait), the top bar, then 24 dp to the content, whose blocks are 20 dp apart.
 * [content] gets whether the page is wide (two columns).
 */
@Composable
internal fun SettingsPageFrame(
    title: String,
    subtitle: String,
    onBack: () -> Unit,
    trailing: (@Composable () -> Unit)? = null,
    content: @Composable ColumnScope.(wide: Boolean) -> Unit,
) {
    BoxWithConstraints(Modifier.fillMaxSize().background(Oi.colors.bg)) {
        val wide = maxWidth >= 1000.dp
        Column(
            Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = if (wide) 32.dp else 28.dp, vertical = 32.dp),
        ) {
            SettingsTopBar(title, subtitle, onBack, trailing)
            Spacer(Modifier.height(24.dp))
            Column(verticalArrangement = Arrangement.spacedBy(20.dp)) { content(wide) }
        }
    }
}

/** Two equal columns 28 dp apart, each with its blocks 20 dp apart. */
@Composable
internal fun SettingsColumns(left: @Composable ColumnScope.() -> Unit, right: @Composable ColumnScope.() -> Unit) {
    Row(horizontalArrangement = Arrangement.spacedBy(28.dp)) {
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(20.dp), content = left)
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(20.dp), content = right)
    }
}

@Composable
private fun AppearanceBlock(settings: AppSettings, repo: SettingsRepository) {
    val c = Oi.colors
    SettingsBlock("Appearance") {
        AiCard(gap = 12.dp) {
            Text("Theme", style = aiText(14.5f, FontWeight.Medium), color = c.text)
            SettingsSegmented(ThemeMode.entries.map { it.label }, ThemeMode.entries.indexOf(settings.theme), fontSize = 13.5f) {
                repo.setTheme(ThemeMode.entries[it])
            }
            Text(
                "System follows your tablet's dark-mode setting. Paper keeps its colour; to read and write on dark paper, use the moon button inside a notebook.",
                style = aiText(12f, lineHeight = 16f), color = c.textMuted,
            )
        }
    }
}

@Composable
private fun ScreenBlock(settings: AppSettings, repo: SettingsRepository) {
    SettingsBlock("Screen") {
        AiSwitchCard(
            "Keep the screen awake",
            "While a notebook or canvas is open (view-only too), the tablet doesn't dim or lock by itself. The library behaves as usual. Uses more battery.",
            settings.keepScreenOn, repo::setKeepScreenOn, vertical = 16.dp,
        )
    }
}

/**
 * A section: the caps label in `primary` (with an optional muted explanation 4 dp under it),
 * then its content 10 dp below.
 */
@Composable
internal fun SettingsBlock(title: String, hint: String? = null, content: @Composable ColumnScope.() -> Unit) {
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(title.uppercase(), style = OiType.Caps, color = Oi.colors.primary)
            if (hint != null) Text(hint, style = aiText(12f, lineHeight = 16f), color = Oi.colors.textMuted)
        }
        content()
    }
}

/** "AI models" entry: what's on this tablet and which cloud keys are saved; opens the AI models page. */
@Composable
private fun AiModelsRow(onClick: () -> Unit) {
    val app = LocalContext.current.applicationContext as OpeninkApp
    val models = app.models
    val state by models.state.collectAsState()
    val cloud by app.cloud.state.collectAsState()
    val ready = ModelTask.entries.flatMap { models.entries(it, state) }.filter { models.isReady(it, state) }
    val parts = buildList {
        if (ready.isNotEmpty()) add("On this tablet: " + ready.joinToString(", ") { it.name })
        if (cloud.keys.isNotEmpty()) add("Cloud: " + cloud.keys.sortedBy { it.ordinal }.joinToString(", ") { it.title })
    }
    val c = Oi.colors
    val shape = RoundedCornerShape(18.dp)
    Row(
        Modifier.fillMaxWidth().clip(shape).background(c.card).border(1.dp, c.outline, shape)
            .clickable(onClick = onClick).padding(horizontal = 20.dp, vertical = 16.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        Box(Modifier.size(40.dp).clip(RoundedCornerShape(12.dp)).background(c.primarySoft), contentAlignment = Alignment.Center) {
            SymIcon(Sym.AutoAwesome, size = 20.dp, tint = c.onPrimarySoft, filled = true)
        }
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text("AI models", style = aiText(15f, FontWeight.SemiBold), color = c.text)
            if (parts.isEmpty()) {
                Text(
                    "Download a model for summaries and explanations (it runs on this tablet, offline), or add your own Claude or Gemini key.",
                    style = aiText(12.5f, lineHeight = 16f), color = c.textMuted,
                )
            } else {
                Text(parts.joinToString(" · "), style = aiText(12.5f), color = c.textMuted)
            }
        }
        SymIcon(Sym.ChevronRight, size = 20.dp, tint = c.textMuted)
    }
}

/**
 * The settings segmented pill: `field` track (42 dp, 4 dp inset), equal segments 34 dp tall; the
 * selected one `primarySoft` with Semi Bold `onPrimarySoft` text, the rest Medium `textMuted`.
 */
@Composable
internal fun SettingsSegmented(options: List<String>, selected: Int, fontSize: Float, enabled: Boolean = true, onSelect: (Int) -> Unit) {
    val c = Oi.colors
    Row(
        Modifier.fillMaxWidth().height(42.dp).clip(RoundedCornerShape(21.dp)).background(c.field).padding(4.dp),
        horizontalArrangement = Arrangement.spacedBy(4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        options.forEachIndexed { i, label ->
            val on = i == selected
            Box(
                Modifier.weight(1f).height(34.dp).clip(RoundedCornerShape(17.dp))
                    .background(if (on) c.primarySoft else androidx.compose.ui.graphics.Color.Transparent)
                    .clickable(enabled = enabled, role = Role.RadioButton) { onSelect(i) },
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    label,
                    style = aiText(fontSize, if (on) FontWeight.SemiBold else FontWeight.Medium),
                    color = if (on) c.onPrimarySoft else c.textMuted,
                    maxLines = 1,
                )
            }
        }
    }
}

/** A switch row inside a settings card (20 dp at the sides): title, explanation, the panel switch. */
@Composable
internal fun SettingsSwitchRow(title: String, hint: String, checked: Boolean, onChange: (Boolean) -> Unit, vertical: Dp = 14.dp) {
    val c = Oi.colors
    Row(
        Modifier.fillMaxWidth().clickable(role = Role.Switch) { onChange(!checked) }.padding(horizontal = 20.dp, vertical = vertical),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(title, style = aiText(14.5f, FontWeight.Medium), color = c.text)
            Text(hint, style = aiText(12f, lineHeight = 16f), color = c.textMuted)
        }
        PanelSwitch(checked, onChange)
    }
}

/** The 1 dp `outline` rule between rows of a card. */
@Composable
internal fun SettingsRule() {
    Box(Modifier.fillMaxWidth().height(1.dp).background(Oi.colors.outline))
}
