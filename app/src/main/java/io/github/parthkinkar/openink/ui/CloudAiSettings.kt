package io.github.parthkinkar.openink.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.CheckCircle
import androidx.compose.material.icons.outlined.ExpandMore
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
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
 */
@Composable
fun CloudAiSection(settings: AppSettings, repo: SettingsRepository) {
    val cloud = (LocalContext.current.applicationContext as OpeninkApp).cloud
    val state by cloud.state.collectAsState()
    // The models a key can use change now and then: fetched again when the page opens.
    LaunchedEffect(Unit) { state.keys.forEach { cloud.refreshModels(it) } }

    Section("Cloud AI with your own key")
    Hint(
        "Optional. With your own API key, summaries and explanations can be written by Claude or Gemini instead of the model " +
            "on this tablet: better results, no download, but it needs the internet, and the text you summarise or explain is sent " +
            "to that company and billed to your account. Pick it under \"Use\" in the AI panel; \"This tablet\" keeps everything here.",
    )
    CloudProvider.entries.forEach { provider ->
        ProviderCard(provider, provider in state.keys, state.models[provider].orEmpty(), settings, repo, cloud)
    }
    if (state.keys.isNotEmpty()) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text("Send a picture of the page too", style = MaterialTheme.typography.bodyLarge)
                Hint("The model then sees your handwriting, formulas and drawings, not only the recognised text. Only for one page or a selection.")
            }
            Switch(checked = settings.cloudSendPicture, onCheckedChange = repo::setCloudSendPicture)
        }
    }
    Hint(
        "Keys are stored encrypted on this tablet (Android Keystore): never synced to Google Drive and left out of Android's backup. " +
            "Nothing is sent unless you pick Claude or Gemini in the AI panel.",
    )
}

@Composable
private fun ProviderCard(
    provider: CloudProvider,
    hasKey: Boolean,
    models: List<CloudModel>,
    settings: AppSettings,
    repo: SettingsRepository,
    cloud: CloudAi,
) {
    val scope = rememberCoroutineScope()
    var key by remember { mutableStateOf("") }
    var checking by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    var confirmRemove by remember { mutableStateOf(false) }

    Surface(shape = RoundedCornerShape(16.dp), color = MaterialTheme.colorScheme.surfaceContainerHigh, modifier = Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("${provider.title} (${provider.company})", style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f))
                if (hasKey) {
                    Icon(Icons.Outlined.CheckCircle, null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(4.dp))
                    Text("Key saved", style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary)
                }
            }
            if (!hasKey) {
                Hint("Get an API key at ${provider.keyPage}, then paste it here. It's checked with ${provider.company} before it's saved.")
                OutlinedTextField(
                    value = key, onValueChange = { key = it; error = null },
                    label = { Text("${provider.title} API key") },
                    singleLine = true, enabled = !checking,
                    visualTransformation = PasswordVisualTransformation(),
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password, autoCorrectEnabled = false),
                    modifier = Modifier.fillMaxWidth(),
                )
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Button(
                        onClick = {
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
                        },
                        enabled = key.isNotBlank() && !checking,
                    ) { Text("Check and save") }
                    if (checking) {
                        Spacer(Modifier.width(12.dp))
                        CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp)
                    }
                }
                error?.let { Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodyMedium) }
            } else {
                Text("Model", style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
                // Read from [settings] (watched by Compose), so a new pick shows at once.
                CloudModelDropdown(models, settings.cloudModel(provider).ifEmpty { provider.defaultModel }) { repo.setCloudModel(provider, it) }
                Hint("Usage is billed to your ${provider.company} account. " + if (provider == CloudProvider.CLAUDE) "Haiku is the cheapest, Opus the best." else "Flash is fast and cheap, Pro the best.")
                OutlinedButton(onClick = { confirmRemove = true }) { Text("Remove key") }
            }
        }
    }

    if (confirmRemove) {
        AlertDialog(
            onDismissRequest = { confirmRemove = false },
            title = { Text("Remove the ${provider.title} key?") },
            text = { Text("It's deleted from this tablet. The key itself still works at ${provider.company}; delete it at ${provider.keyPage} if you no longer need it.") },
            confirmButton = {
                TextButton(onClick = { confirmRemove = false; scope.launch { cloud.removeKey(provider) } }) { Text("Remove") }
            },
            dismissButton = { TextButton(onClick = { confirmRemove = false }) { Text("Cancel") } },
        )
    }
}

@Composable
private fun CloudModelDropdown(models: List<CloudModel>, chosen: String, onPick: (String) -> Unit) {
    var open by remember { mutableStateOf(false) }
    val chosenName = models.firstOrNull { it.id == chosen }?.name ?: chosen
    Box {
        OutlinedButton(onClick = { open = true }, enabled = models.isNotEmpty(), modifier = Modifier.fillMaxWidth()) {
            Column(Modifier.weight(1f)) {
                Text(chosenName, fontWeight = FontWeight.SemiBold)
                if (chosenName != chosen) Text(chosen, style = MaterialTheme.typography.bodySmall)
            }
            Icon(Icons.Outlined.ExpandMore, contentDescription = "Choose a model")
        }
        DropdownMenu(expanded = open, onDismissRequest = { open = false }, modifier = Modifier.widthIn(min = 360.dp)) {
            models.forEach { m ->
                DropdownMenuItem(
                    text = {
                        Column {
                            Text(m.name, fontWeight = FontWeight.SemiBold, color = if (m.id == chosen) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface)
                            Text(m.id, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    },
                    onClick = { onPick(m.id); open = false },
                )
            }
        }
    }
    if (models.isEmpty()) Hint("The model list couldn't be loaded (offline?). The chosen model is used.")
}
