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
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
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
import com.mochigalbi.catchpopped.models.ModelFiles
import com.mochigalbi.catchpopped.models.ModelKind
import com.mochigalbi.catchpopped.settings.AppSettings
import com.mochigalbi.catchpopped.settings.RecordMode
import com.mochigalbi.catchpopped.settings.SttEngine
import com.mochigalbi.catchpopped.stt.WhisperNative
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

@Composable
fun SettingsScreen(onBack: () -> Unit) {
    val context = LocalContext.current
    val settings = remember { AppSettings.get(context) }
    val mode by settings.recordMode.collectAsState()
    val denoise by settings.denoise.collectAsState()
    val engine by settings.sttEngine.collectAsState()
    val whisperModel by settings.whisperModel.collectAsState()
    val language by settings.whisperLanguage.collectAsState()
    val llmModel by settings.llmModel.collectAsState()
    val bixbyRecord by settings.bixbyRecord.collectAsState()
    val lastLaunchSource by settings.lastLaunchSource.collectAsState()

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 20.dp, vertical = 8.dp),
    ) {
        TextButton(onClick = onBack) { Text("뒤로") }
        Text(text = "설정", style = MaterialTheme.typography.headlineSmall)

        Section("녹음")
        Choice("실시간", mode == RecordMode.LIVE) { settings.setRecordMode(RecordMode.LIVE) }
        Choice("파일", mode == RecordMode.FILE) { settings.setRecordMode(RecordMode.FILE) }
        Toggle("빅스비로 열면 바로 녹음", bixbyRecord) { settings.setBixbyRecord(it) }

        // Denoising and the engine choice only apply to file recordings.
        if (mode == RecordMode.FILE) {
            Toggle("디노이즈", denoise) { settings.setDenoise(it) }

            Section("받아쓰기")
            Choice("시스템", engine == SttEngine.SYSTEM) { settings.setSttEngine(SttEngine.SYSTEM) }
            Choice("Whisper", engine == SttEngine.WHISPER) { settings.setSttEngine(SttEngine.WHISPER) }
            if (engine == SttEngine.WHISPER) {
                Column(modifier = Modifier.padding(start = 36.dp)) {
                    ModelPicker(ModelKind.WHISPER, whisperModel) { settings.setWhisperModel(it) }
                    Spacer(modifier = Modifier.height(8.dp))
                    Choice("한국어", language == "ko") { settings.setWhisperLanguage("ko") }
                    Choice("자동 감지", language == "auto") { settings.setWhisperLanguage("auto") }
                    if (!WhisperNative.loaded) Note("Whisper 엔진이 빌드에 없습니다.", error = true)
                }
            }
        }

        Section("문서 생성")
        Choice("사용 안 함", llmModel == null) { settings.setLlmModel(null) }
        ModelPicker(ModelKind.LLM, llmModel) { settings.setLlmModel(it) }

        Spacer(modifier = Modifier.height(24.dp))
        Note("마지막 실행 경로: ${lastLaunchSource ?: "-"}")
        Spacer(modifier = Modifier.height(24.dp))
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
                    status = "가져오는 중… ${copied / (1 shl 20)}MB"
                }
                models = ModelFiles.list(context, kind)
                if (selected == null) onSelect(file.name)
                null
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                "가져오지 못했습니다: ${e.message}"
            } finally {
                importing = false
            }
        }
    }

    for (model in models) {
        Choice(
            label = "${ModelFiles.label(model.name)} · ${model.length() / (1 shl 20)}MB",
            selected = model.name == selected,
        ) { onSelect(model.name) }
    }
    TextButton(enabled = !importing, onClick = { picker.launch(arrayOf("*/*")) }) {
        Text("+ ${kind.extension} 가져오기")
    }
    status?.let { Note(it, error = it.startsWith("가져오지")) }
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
private fun Toggle(label: String, checked: Boolean, onChange: (Boolean) -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(text = label, modifier = Modifier.weight(1f))
        Switch(checked = checked, onCheckedChange = onChange)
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
