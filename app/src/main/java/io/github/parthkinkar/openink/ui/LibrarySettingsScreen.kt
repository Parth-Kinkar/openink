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
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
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
 * AI models, Handwriting | Google Drive, About); portrait one column in that order.
 */
@Composable
private fun SettingsMainPage(settings: AppSettings, repo: SettingsRepository, onBack: () -> Unit, onAiModels: () -> Unit) {
    val c = Oi.colors
    BoxWithConstraints(Modifier.fillMaxSize().background(c.bg)) {
        val wide = maxWidth >= 1000.dp
        Column(
            Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(if (wide) PaddingValues(32.dp, 22.dp, 32.dp, 20.dp) else PaddingValues(26.dp, 24.dp, 26.dp, 24.dp)),
            verticalArrangement = Arrangement.spacedBy(if (wide) 14.dp else 12.dp),
        ) {
            SettingsTopBar("Settings", "Theme, handwriting search, Google Drive backup and app updates", onBack)
            if (wide) {
                Row(horizontalArrangement = Arrangement.spacedBy(24.dp)) {
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        LeftBlocks(settings, repo, onAiModels)
                    }
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        RightBlocks(settings, repo)
                    }
                }
            } else {
                LeftBlocks(settings, repo, onAiModels)
                RightBlocks(settings, repo)
            }
        }
    }
}

@Composable
private fun LeftBlocks(settings: AppSettings, repo: SettingsRepository, onAiModels: () -> Unit) {
    val c = Oi.colors
    SettingsBlock("Appearance") {
        val shape = RoundedCornerShape(18.dp)
        Column(
            Modifier.fillMaxWidth().clip(shape).background(c.card).border(1.dp, c.outline, shape).padding(horizontal = 16.dp, vertical = 14.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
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
    SettingsBlock("Screen") {
        AiSwitchCard(
            "Keep the screen awake",
            "While a notebook or canvas is open (view-only too), the tablet doesn't dim or lock by itself. The library behaves as usual. Uses more battery.",
            settings.keepScreenOn, repo::setKeepScreenOn,
        )
    }
    SettingsBlock("AI models") { AiModelsRow(onAiModels) }
    SettingsBlock("Handwriting") { HandwritingSettingsCard(settings) }
}

@Composable
private fun RightBlocks(settings: AppSettings, repo: SettingsRepository) {
    SettingsBlock("Google Drive") { DriveSyncCard() }
    SettingsBlock("About") { AboutCard(settings, repo) }
}

/** A caps section label in `primary` with its card 6 dp under it. */
@Composable
private fun SettingsBlock(title: String, content: @Composable ColumnScope.() -> Unit) {
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text(title.uppercase(), style = OiType.Caps, color = Oi.colors.primary)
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
            .clickable(onClick = onClick).padding(horizontal = 16.dp, vertical = 13.dp),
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

/** A switch row inside a settings card (12 / 16 dp padding): title, explanation, the panel switch. */
@Composable
internal fun SettingsSwitchRow(title: String, hint: String, checked: Boolean, onChange: (Boolean) -> Unit) {
    val c = Oi.colors
    Row(
        Modifier.fillMaxWidth().clickable(role = Role.Switch) { onChange(!checked) }.padding(horizontal = 16.dp, vertical = 12.dp),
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
