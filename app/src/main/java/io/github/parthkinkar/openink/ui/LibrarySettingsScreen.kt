package io.github.parthkinkar.openink.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.outlined.AutoAwesome
import androidx.compose.material.icons.outlined.ChevronRight
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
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
            SettingsScaffold("Settings", onBack = onClose) {
                Section("Appearance")
                Text("Theme", style = MaterialTheme.typography.bodyLarge)
                SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
                    ThemeMode.entries.forEachIndexed { i, mode ->
                        SegmentedButton(
                            selected = settings.theme == mode,
                            onClick = { repo.setTheme(mode) },
                            shape = SegmentedButtonDefaults.itemShape(i, ThemeMode.entries.size),
                        ) { Text(mode.label) }
                    }
                }
                Hint("System follows your tablet's dark-mode setting. Paper keeps its colour; to read and write on dark paper, use the moon button inside a notebook.")

                Spacer(Modifier.height(12.dp))
                Section("Screen")
                KeepAwakeSetting(settings, repo)

                Spacer(Modifier.height(12.dp))
                Section("AI models")
                AiModelsRow(onClick = { onPage(SettingsPage.AI_MODELS) })

                Spacer(Modifier.height(12.dp))
                Section("Handwriting")
                AiSettings(settings)

                Spacer(Modifier.height(12.dp))
                Section("Google Drive")
                DriveSyncSettings()

                Spacer(Modifier.height(12.dp))
                Section("About")
                val context = LocalContext.current
                val version = remember { context.packageManager.getPackageInfo(context.packageName, 0).versionName }
                Hint("Openink $version. Free and open source (GPL-3.0). Your notes are stored on this tablet, and in your Google Drive only if you connect it.")
                UpdateSettings(settings, repo)
                Spacer(Modifier.height(16.dp))
            }
        }
        SettingsPage.AI_MODELS -> {
            BackHandler { onPage(SettingsPage.MAIN) }
            SettingsScaffold("AI models", onBack = { onPage(SettingsPage.MAIN) }) {
                AiModelsPage(settings, repo)
            }
        }
    }
}

/** "AI models" entry with what's downloaded, opening the AI models page. */
@Composable
private fun AiModelsRow(onClick: () -> Unit) {
    val models = (LocalContext.current.applicationContext as OpeninkApp).models
    val state by models.state.collectAsState()
    val ready = ModelTask.entries.flatMap { models.entries(it, state) }.filter { models.isReady(it, state) }
    Surface(shape = RoundedCornerShape(16.dp), color = MaterialTheme.colorScheme.surfaceContainerHigh, modifier = Modifier.fillMaxWidth()) {
        Row(
            Modifier.clickable(onClick = onClick).padding(horizontal = 16.dp, vertical = 14.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(Icons.Outlined.AutoAwesome, null, tint = MaterialTheme.colorScheme.primary)
            Column(Modifier.weight(1f).padding(horizontal = 16.dp)) {
                Text("AI models", style = MaterialTheme.typography.bodyLarge)
                Hint(
                    if (ready.isEmpty()) "Download models for summaries and speech to text (they run on this tablet, offline), or add your own Claude or Gemini key."
                    else "On this tablet: " + ready.joinToString(", ") { it.name },
                )
            }
            Icon(Icons.Outlined.ChevronRight, null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

/** Full-screen page: top bar with a back arrow and a title, scrolling content centred on wide screens. */
@Composable
internal fun SettingsScaffold(title: String, onBack: () -> Unit, content: @Composable () -> Unit) {
    Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.surfaceContainerLow) {
        Column(Modifier.fillMaxSize()) {
            Surface(shadowElevation = 1.dp) {
                Row(
                    Modifier.fillMaxWidth().statusBarsPadding().padding(horizontal = 12.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Outlined.ArrowBack, contentDescription = "Back") }
                    Text(title, style = MaterialTheme.typography.headlineSmall, modifier = Modifier.padding(start = 8.dp))
                }
            }
            Box(Modifier.fillMaxSize().verticalScroll(rememberScrollState()), contentAlignment = Alignment.TopCenter) {
                Column(
                    Modifier.widthIn(max = 760.dp).fillMaxWidth().padding(horizontal = 24.dp, vertical = 16.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) { content() }
            }
        }
    }
}
