package io.github.parthkinkar.openink.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import io.github.parthkinkar.openink.OpeninkApp
import io.github.parthkinkar.openink.ai.cloud.CloudAi
import io.github.parthkinkar.openink.ai.cloud.CloudModel
import io.github.parthkinkar.openink.ai.cloud.CloudProvider
import io.github.parthkinkar.openink.settings.AppSettings
import io.github.parthkinkar.openink.settings.SettingsRepository
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

/**
 * Settings → AI models → "Cloud AI with your own key": a key and a model for Claude and for Gemini,
 * and whether a picture of the page is sent along. Optional: everything works without it.
 * Emits its blocks straight into the caller's column ([AiModelsPage], blocks 20 dp apart): the
 * header with the first provider's card, the other provider's card, then the picture switch and
 * the keystore note (12 dp apart).
 */
@Composable
fun CloudAiSection(settings: AppSettings, repo: SettingsRepository, wide: Boolean) {
    val cloud = (LocalContext.current.applicationContext as OpeninkApp).cloud
    val state by cloud.state.collectAsState()
    // The models a key can use change now and then: fetched again when the page opens.
    LaunchedEffect(Unit) { state.keys.forEach { cloud.refreshModels(it) } }

    val providers = CloudProvider.entries
    SettingsBlock(
        "Cloud AI with your own key",
        if (wide) "Optional. With your own API key, summaries and explanations can be written by Claude or Gemini instead of the model " +
            "on this tablet: better results, no download, but it needs the internet, and the text you summarise or explain is sent " +
            "to that company and billed to your account. Pick it under \"Use\" in the AI panel; \"This tablet\" keeps everything here."
        else "Optional. With your own API key, summaries and explanations can be written by Claude or Gemini instead of the model " +
            "on this tablet: better results, no download, needs internet, and billed to your account.",
    ) {
        val first = providers.first()
        ProviderCard(first, first in state.keys, state.models[first].orEmpty(), settings, repo, cloud, wide)
    }
    providers.drop(1).forEach { provider ->
        ProviderCard(provider, provider in state.keys, state.models[provider].orEmpty(), settings, repo, cloud, wide)
    }
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        if (state.keys.isNotEmpty()) {
            AiSwitchCard(
                "Send a picture of the page too",
                "The model then sees your handwriting, formulas and drawings, not only the recognised text. Only for one page or a selection.",
                settings.cloudSendPicture,
                repo::setCloudSendPicture,
            )
        }
        Text(
            "Keys are stored encrypted on this tablet (Android Keystore): never synced to Google Drive and left out of Android's backup. " +
                "Nothing is sent unless you pick Claude or Gemini in the AI panel.",
            style = aiText(11.5f, lineHeight = 15f), color = Oi.colors.textMuted,
        )
    }
}

@Composable
private fun ProviderCard(
    provider: CloudProvider,
    hasKey: Boolean,
    models: List<CloudModel>,
    settings: AppSettings,
    repo: SettingsRepository,
    cloud: CloudAi,
    wide: Boolean,
) {
    val c = Oi.colors
    val scope = rememberCoroutineScope()
    var key by remember { mutableStateOf("") }
    var checking by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    var confirmRemove by remember { mutableStateOf(false) }
    fun save() {
        checking = true
        error = null
        scope.launch {
            try {
                cloud.saveKey(provider, key)
                key = ""
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                error = (e.message ?: "The key couldn't be checked.").removeSuffix(" Check it in Settings → AI models.")
            } finally {
                checking = false
            }
        }
    }

    AiCard {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("${provider.title} (${provider.company})", style = aiText(16f, FontWeight.SemiBold), color = c.text, modifier = Modifier.weight(1f))
            if (hasKey) {
                Row(
                    Modifier.height(26.dp).clip(RoundedCornerShape(13.dp)).background(AiGreenBase.copy(alpha = 0.14f)).padding(start = 8.dp, end = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(5.dp),
                ) {
                    SymIcon(Sym.CheckCircle, size = 15.dp, tint = aiGreen(), filled = true)
                    Text("Key saved", style = aiText(12f, FontWeight.SemiBold), color = aiGreen())
                }
            }
        }
        if (!hasKey) {
            Text(
                "Get an API key at ${provider.keyPage}, then paste it here. It's checked with ${provider.company} before it's saved.",
                style = aiText(12f, lineHeight = 16f), color = c.textMuted,
            )
            val field: @Composable (Modifier) -> Unit = { m ->
                AiTextField(
                    key, { key = it; error = null }, "${provider.title} API key", modifier = m, height = if (wide) 46.dp else 44.dp,
                    enabled = !checking, error = error != null, password = true,
                )
            }
            val button = AiPill(
                "Check and save", ::save, AiPillKind.Primary, height = if (wide) 38.dp else 44.dp, fontSize = 13.5f, padH = 18.dp,
                enabled = key.isNotBlank() && !checking, render = false,
            )
            if (wide) {
                field(Modifier.fillMaxWidth())
                error?.let { Text(it, style = aiText(12f, FontWeight.Medium, 16f), color = c.danger) }
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    button()
                    if (checking) Checking(provider)
                }
            } else {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    field(Modifier.weight(1f))
                    button()
                }
                error?.let { Text(it, style = aiText(12f, FontWeight.Medium, 16f), color = c.danger) }
                if (checking) Checking(provider)
            }
        } else {
            Text("MODEL", style = aiText(11.5f, FontWeight.SemiBold).copy(letterSpacing = 0.06.em), color = c.textFaint)
            // Read from [settings] (watched by Compose), so a new pick shows at once.
            CloudModelPicker(provider, models, settings.cloudModel(provider).ifEmpty { provider.defaultModel }) { repo.setCloudModel(provider, it) }
            val billing = "Usage is billed to your ${provider.company} account. " +
                if (provider == CloudProvider.CLAUDE) "Haiku is the cheapest, Opus the best." else "Flash is fast and cheap, Pro the best."
            if (wide) {
                Text(billing, style = aiText(12f, lineHeight = 16f), color = c.textMuted)
                AiPill("Remove key", { confirmRemove = true }, AiPillKind.DangerText, height = 34.dp, fontSize = 13f)
            } else {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    Text(billing, style = aiText(12f, lineHeight = 16f), color = c.textMuted, modifier = Modifier.weight(1f))
                    AiPill("Remove key", { confirmRemove = true }, AiPillKind.DangerText, height = 34.dp, fontSize = 13f)
                }
            }
        }
    }

    if (confirmRemove) {
        AiConfirmDialog(
            title = "Remove the ${provider.title} key?",
            text = "It's deleted from this tablet. The key itself still works at ${provider.company}; delete it at ${provider.keyPage} if you no longer need it.",
            confirm = "Remove",
            onConfirm = { confirmRemove = false; scope.launch { cloud.removeKey(provider) } },
            onDismiss = { confirmRemove = false },
        )
    }
}

@Composable
private fun Checking(provider: CloudProvider) {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        CircularProgressIndicator(Modifier.size(14.dp), color = Oi.colors.primary, strokeWidth = 1.5.dp)
        Text("Checking with ${provider.company}…", style = aiText(12f), color = Oi.colors.textMuted)
    }
}

@Composable
private fun CloudModelPicker(provider: CloudProvider, models: List<CloudModel>, chosen: String, onPick: (String) -> Unit) {
    val c = Oi.colors
    var open by remember { mutableStateOf(false) }
    val chosenName = models.firstOrNull { it.id == chosen }?.name
    val enabled = models.isNotEmpty()
    Box {
        Row(
            Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(c.field).border(1.dp, c.outline, RoundedCornerShape(14.dp))
                .clickable(enabled = enabled) { open = true }
                .padding(start = 16.dp, end = 14.dp, top = 10.dp, bottom = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                if (chosenName != null) {
                    Text(chosenName, style = aiText(14.5f, FontWeight.SemiBold), color = c.text, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text(chosen, style = aiText(12f), color = c.textMuted, maxLines = 1)
                } else {
                    // The list couldn't be loaded: only the saved model's id is known.
                    Text(chosen, style = aiText(13.5f, FontWeight.SemiBold), color = c.textMuted, maxLines = 1, modifier = Modifier.padding(vertical = 2.dp))
                }
            }
            SymIcon(Sym.ExpandMore, size = 20.dp, tint = if (enabled) c.textMuted else c.textFaint, contentDescription = "Choose a model")
        }
        OiMenu(expanded = open, onDismiss = { open = false }, width = 340.dp) {
            Text(
                "${provider.title} model".uppercase(), style = aiText(11.5f, FontWeight.SemiBold).copy(letterSpacing = 0.08.em), color = c.textFaint,
                modifier = Modifier.padding(start = 12.dp, top = 4.dp, bottom = 4.dp),
            )
            models.forEach { m ->
                val selected = m.id == chosen
                Row(
                    Modifier.fillMaxWidth().padding(vertical = 2.dp).clip(RoundedCornerShape(12.dp))
                        .background(if (selected) c.primarySoft else Color.Transparent)
                        .clickable { onPick(m.id); open = false }
                        .padding(horizontal = 12.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Text(m.name, style = aiText(14f, FontWeight.SemiBold), color = if (selected) c.onPrimarySoft else c.text, maxLines = 1)
                        Text(m.id, style = aiText(11.5f), color = if (selected) c.onPrimarySoft else c.textMuted, maxLines = 1)
                    }
                    if (selected) SymIcon(Sym.Check, size = 18.dp, tint = c.onPrimarySoft)
                }
            }
        }
    }
    if (!enabled) Text("The model list couldn't be loaded (offline?). The chosen model is used.", style = aiText(11.5f, lineHeight = 15f), color = c.textMuted)
}
