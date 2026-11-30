package com.mochigalbi.catchpopped.ui.settings

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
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
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import com.mochigalbi.catchpopped.data.IdeaRepository
import com.mochigalbi.catchpopped.models.ModelFiles
import com.mochigalbi.catchpopped.models.ModelKind
import com.mochigalbi.catchpopped.settings.AppSettings
import com.mochigalbi.catchpopped.stt.WhisperNative
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

@Composable
fun SettingsScreen(onBack: () -> Unit) {
    val context = LocalContext.current
    val settings = remember { AppSettings.get(context) }
    val whisperModel by settings.whisperModel.collectAsState()
    val llmModel by settings.llmModel.collectAsState()
    val lastLaunchSource by settings.lastLaunchSource.collectAsState()
    var confirmDeleteAll by remember { mutableStateOf(false) }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 20.dp, vertical = 8.dp),
    ) {
        TextButton(onClick = onBack) { Text("Back") }
        Text(text = "Settings", style = MaterialTheme.typography.headlineSmall)

        Section("Transcription (Whisper, English)")
        ModelPicker(ModelKind.WHISPER, whisperModel) { settings.setWhisperModel(it) }
        if (!WhisperNative.loaded) Note("This build has no Whisper engine.", error = true)

        Section("Document")
        ModelPicker(ModelKind.LLM, llmModel) { settings.setLlmModel(it) }

        Spacer(modifier = Modifier.height(24.dp))
        Note("Last opened by: ${lastLaunchSource ?: "-"}")

        Spacer(modifier = Modifier.height(24.dp))
        TextButton(onClick = { confirmDeleteAll = true }) {
            Text("Delete all ideas", color = MaterialTheme.colorScheme.error)
        }
        Spacer(modifier = Modifier.height(24.dp))
    }

    if (confirmDeleteAll) {
        AlertDialog(
            onDismissRequest = { confirmDeleteAll = false },
            title = { Text("Delete all ideas?") },
            text = { Text("All transcripts, documents, and recordings will be deleted. Models stay.") },
            confirmButton = {
                TextButton(onClick = {
                    IdeaRepository.get(context).deleteAll()
                    confirmDeleteAll = false
                }) { Text("Delete all", color = MaterialTheme.colorScheme.error) }
            },
            dismissButton = {
                TextButton(onClick = { confirmDeleteAll = false }) { Text("Cancel") }
            },
        )
    }
}

/** Imported model files of one [kind] as choices, plus an import button. */
@Composable
private fun ModelPicker(kind: ModelKind, selected: String?, onSelect: (String) -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var models by remember { mutableStateOf(ModelFiles.list(context, kind)) }
    var status by remember { mutableStateOf<String?>(null) }
    var importing by remember { mutableStateOf(false) }

    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        importing = true
        scope.launch {
            status = try {
                val file = ModelFiles.import(context, uri, kind) { copied ->
                    status = "Importing… ${copied / (1 shl 20)}MB"
                }
                models = ModelFiles.list(context, kind)
                if (selected == null) onSelect(file.name)
                null
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                "Import failed: ${e.message}"
            } finally {
                importing = false
            }
        }
    }

    // There is no "off": with no choice made yet, the first available model is used.
    LaunchedEffect(models, selected) {
        if (models.none { it.name == selected }) models.firstOrNull()?.let { onSelect(it.name) }
    }

    for (model in models) {
        Choice(
            label = "${ModelFiles.label(model.name)} · ${model.length() / (1 shl 20)}MB",
            selected = model.name == selected,
        ) { onSelect(model.name) }
    }
    TextButton(enabled = !importing, onClick = { picker.launch(arrayOf("*/*")) }) {
        Text("+ Import ${kind.extension}")
    }
    status?.let { Note(it, error = it.startsWith("Import failed")) }
}

@Composable
private fun Section(title: String) {
    Spacer(modifier = Modifier.height(24.dp))
    Text(
        text = title,
        style = MaterialTheme.typography.labelLarge,
        color = MaterialTheme.colorScheme.primary,
    )
    Spacer(modifier = Modifier.height(4.dp))
}

@Composable
private fun Choice(label: String, selected: Boolean, onClick: () -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .selectable(selected = selected, onClick = onClick, role = Role.RadioButton)
            .padding(vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        RadioButton(selected = selected, onClick = null)
        Spacer(modifier = Modifier.width(12.dp))
        Text(text = label)
    }
}


@Composable
private fun Note(text: String, error: Boolean = false) {
    Text(
        text = text,
        style = MaterialTheme.typography.bodySmall,
        color = if (error) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
    )
}
