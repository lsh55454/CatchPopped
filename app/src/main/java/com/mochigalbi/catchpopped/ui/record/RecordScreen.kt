package com.mochigalbi.catchpopped.ui.record

import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
import android.os.SystemClock
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import com.mochigalbi.catchpopped.data.Idea
import com.mochigalbi.catchpopped.data.IdeaRepository
import com.mochigalbi.catchpopped.data.IdeaStatus
import com.mochigalbi.catchpopped.pipeline.IdeaProcessor
import com.mochigalbi.catchpopped.recording.RecordingService
import kotlinx.coroutines.delay
import java.io.File

@Composable
fun RecordScreen(onDone: () -> Unit) {
    KeepScreenOn()
    MicPermissionGate(onCancel = onDone) {
        FileRecording(onDone = onDone)
    }
}

/** File recording: saves a WAV file, which is denoised and transcribed after saving. */
@Composable
private fun FileRecording(onDone: () -> Unit) {
    val context = LocalContext.current
    val repository = remember { IdeaRepository.get(context) }
    val processor = remember { IdeaProcessor.get(context) }

    val level by RecordingService.level.collectAsState()
    val started by RecordingService.started.collectAsState()

    val id = remember { System.currentTimeMillis() }
    val file = remember { File(File(context.filesDir, "audio"), "$id.raw.wav") }
    // Set when the recording is saved, so leaving the screen does not delete it.
    val kept = remember { booleanArrayOf(false) }

    var elapsedMs by remember { mutableLongStateOf(0L) }

    // Lets the background transcription show its notification. Refusing is fine:
    // transcription still runs, only the notification is hidden.
    val notificationPermission = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { }
    LaunchedEffect(Unit) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) !=
            PackageManager.PERMISSION_GRANTED
        ) {
            notificationPermission.launch(Manifest.permission.POST_NOTIFICATIONS)
        }
    }

    DisposableEffect(Unit) {
        onDispose {
            if (!kept[0]) {
                RecordingService.stopRecording(context)
                file.delete()
            }
        }
    }
    LaunchedEffect(Unit) {
        RecordingService.startRecording(context, file)
    }
    LaunchedEffect(started) {
        if (started == true) runTimer { elapsedMs = it }
    }

    RecordLayout(
        status = when (started) {
            null -> "Getting ready"
            true -> "Recording"
            else -> "Recording failed"
        },
        elapsedMs = elapsedMs,
        level = level,
        canSave = started == true && elapsedMs > 500,
        onCancel = onDone,
        onSave = {
            RecordingService.stopRecording(context)
            kept[0] = true
            repository.add(
                Idea(
                    id = id,
                    createdAt = id,
                    durationMs = elapsedMs,
                    transcript = "",
                    audioPath = file.absolutePath,
                    status = IdeaStatus.PROCESSING,
                )
            )
            processor.process(id)
            onDone()
        },
    ) {
        if (started == false) {
            Text(
                text = "Could not open the microphone. Check whether another app is using it.",
                color = MaterialTheme.colorScheme.error,
            )
        }
    }
}

@Composable
private fun RecordLayout(
    status: String,
    elapsedMs: Long,
    level: Float,
    canSave: Boolean,
    onCancel: () -> Unit,
    onSave: () -> Unit,
    body: @Composable ColumnScope.() -> Unit,
) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(24.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Text(
            text = status,
            style = MaterialTheme.typography.titleMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Text(text = formatElapsed(elapsedMs), style = MaterialTheme.typography.displayLarge)

        Spacer(modifier = Modifier.height(12.dp))
        LevelBar(level = level)
        Spacer(modifier = Modifier.height(16.dp))

        Column(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
                .verticalScroll(rememberScrollState()),
            content = body,
        )

        Spacer(modifier = Modifier.height(16.dp))
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            TextButton(onClick = onCancel) { Text("Cancel") }
            Spacer(modifier = Modifier.weight(1f))
            Button(enabled = canSave, onClick = onSave) { Text("Save") }
        }
    }
}

/** Shows [content] once the microphone permission is granted, asking for it if needed. */
@Composable
private fun MicPermissionGate(onCancel: () -> Unit, content: @Composable () -> Unit) {
    val context = LocalContext.current
    var granted by remember {
        mutableStateOf(
            ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) ==
                PackageManager.PERMISSION_GRANTED
        )
    }
    val launcher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { result -> granted = result }

    LaunchedEffect(Unit) {
        if (!granted) launcher.launch(Manifest.permission.RECORD_AUDIO)
    }

    if (granted) {
        content()
    } else {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(24.dp),
            verticalArrangement = Arrangement.Center,
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Text("Recording needs microphone permission.")
            Spacer(modifier = Modifier.height(16.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                OutlinedButton(onClick = onCancel) { Text("Cancel") }
                Button(onClick = { launcher.launch(Manifest.permission.RECORD_AUDIO) }) {
                    Text("Allow")
                }
            }
        }
    }
}

@Composable
private fun KeepScreenOn() {
    val view = LocalView.current
    DisposableEffect(view) {
        view.keepScreenOn = true
        onDispose { view.keepScreenOn = false }
    }
}

@Composable
private fun LevelBar(level: Float) {
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .height(6.dp)
            .background(MaterialTheme.colorScheme.surfaceVariant),
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth(level.coerceIn(0f, 1f))
                .fillMaxHeight()
                .background(MaterialTheme.colorScheme.primary),
        )
    }
}

private suspend fun runTimer(onTick: (Long) -> Unit) {
    val startedAt = SystemClock.elapsedRealtime()
    while (true) {
        onTick(SystemClock.elapsedRealtime() - startedAt)
        delay(200)
    }
}

private fun formatElapsed(ms: Long): String {
    val totalSeconds = ms / 1000
    val minutes = totalSeconds / 60
    val seconds = totalSeconds % 60
    return "%02d:%02d".format(minutes, seconds)
}
