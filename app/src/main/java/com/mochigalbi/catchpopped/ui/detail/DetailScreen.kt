package com.mochigalbi.catchpopped.ui.detail

import android.content.ClipData
import android.content.ClipboardManager
import android.media.MediaPlayer
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.mochigalbi.catchpopped.data.Idea
import com.mochigalbi.catchpopped.data.IdeaRepository
import com.mochigalbi.catchpopped.data.IdeaStatus
import com.mochigalbi.catchpopped.export.PdfExporter
import com.mochigalbi.catchpopped.llm.Note
import com.mochigalbi.catchpopped.llm.Prompts
import com.mochigalbi.catchpopped.pipeline.IdeaProcessor
import com.mochigalbi.catchpopped.settings.AppSettings
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

private const val TAB_DOCUMENT = 0
private const val TAB_TRANSCRIPT = 1
private const val TAB_COMPARE = 2

/** [onOpen] opens another idea, from the related list under the document. */
@Composable
fun DetailScreen(id: Long, onBack: () -> Unit, onOpen: (Long) -> Unit) {
    val context = LocalContext.current
    val repository = remember { IdeaRepository.get(context) }
    val processor = remember { IdeaProcessor.get(context) }
    val settings = remember { AppSettings.get(context) }
    val ideas by repository.ideas.collectAsState()
    val llmModel by settings.llmModel.collectAsState()
    val idea = ideas.firstOrNull { it.id == id }

    if (idea == null) {
        Column(modifier = Modifier.padding(20.dp)) {
            TextButton(onClick = onBack) { Text("Back") }
            Text("Idea not found.")
        }
        return
    }

    val clipboard = remember { context.getSystemService(ClipboardManager::class.java) }
    val formatter = remember { SimpleDateFormat("MMM d, HH:mm", Locale.ENGLISH) }
    var tab by rememberSaveable { mutableIntStateOf(TAB_DOCUMENT) }
    var menuOpen by remember { mutableStateOf(false) }
    var editing by remember { mutableStateOf(false) }
    var draft by remember { mutableStateOf("") }
    var confirmDelete by remember { mutableStateOf(false) }
    var tagsOpen by remember { mutableStateOf(false) }

    // One player at a time; released when leaving the screen.
    val player = remember { arrayOfNulls<MediaPlayer>(1) }
    var playing by remember { mutableIntStateOf(0) } // 0 none, 1 original, 2 denoised
    val stopPlayback = {
        player[0]?.release()
        player[0] = null
        playing = 0
    }
    val play: (String, Int) -> Unit = { path, which ->
        stopPlayback()
        player[0] = runCatching {
            MediaPlayer().apply {
                setDataSource(path)
                setOnCompletionListener { stopPlayback() }
                prepare()
                start()
            }
        }.getOrNull()
        if (player[0] != null) playing = which
    }
    DisposableEffect(Unit) {
        onDispose { stopPlayback() }
    }

    val processing = idea.status == IdeaStatus.PROCESSING
    val canDocument = !processing && llmModel != null && (idea.transcript.isNotBlank() || idea.isMerged)
    val rawPath = idea.audioPath
    val cleanPath = idea.cleanAudioPath

    Column(modifier = Modifier.fillMaxSize()) {
    Column(
        modifier = Modifier
            .weight(1f)
            .fillMaxWidth()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 20.dp, vertical = 8.dp),
    ) {
        Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            TextButton(onClick = onBack) { Text("Back") }
            Spacer(modifier = Modifier.weight(1f))
            if (playing != 0) TextButton(onClick = stopPlayback) { Text("Stop playback") }
            Box {
                TextButton(onClick = { menuOpen = true }) {
                    Text("⋯", style = MaterialTheme.typography.titleLarge)
                }
                DropdownMenu(expanded = menuOpen, onDismissRequest = { menuOpen = false }) {
                    val act: (() -> Unit) -> () -> Unit = { action -> { menuOpen = false; action() } }
                    MenuEntry("Edit", enabled = !processing, onClick = act {
                        draft = idea.documentMd.orEmpty()
                        editing = true
                        tab = TAB_DOCUMENT
                    })
                    MenuEntry(
                        if (idea.documentMd == null) "Write document" else "Rewrite document",
                        enabled = canDocument,
                        onClick = act { processor.document(idea.id) },
                    )
                    if (rawPath != null) {
                        HorizontalDivider()
                        val length = clock(idea.durationMs)
                        MenuEntry("Play original ($length)", onClick = act { play(rawPath, 1) })
                        if (cleanPath != null) {
                            MenuEntry("Play denoised ($length)", onClick = act { play(cleanPath, 2) })
                        }
                        MenuEntry("Retranscribe original", enabled = !processing, onClick = act {
                            processor.process(idea.id, useClean = false)
                        })
                        MenuEntry("Retranscribe denoised", enabled = !processing, onClick = act {
                            processor.process(idea.id, useClean = true)
                        })
                    }
                    HorizontalDivider()
                    MenuEntry("Save PDF", enabled = idea.documentMd != null, onClick = act {
                        PdfExporter.saveToDownloads(context, idea)
                    })
                    MenuEntry("Share as PDF", enabled = idea.documentMd != null, onClick = act {
                        PdfExporter.shareAsPdf(context, idea)
                    })
                    MenuEntry("Copy prompt", enabled = idea.transcript.isNotBlank(), onClick = act {
                        val prompt = if (idea.isMerged) {
                            Prompts.merge(
                                idea.sourceIds
                                    .mapNotNull { sourceId -> ideas.firstOrNull { it.id == sourceId } }
                                    .filter { it.transcript.isNotBlank() }
                                    .map { Note(it.id, it.createdAt, it.transcript) }
                            )
                        } else {
                            Prompts.document(idea.transcript)
                        }
                        clipboard.setPrimaryClip(ClipData.newPlainText("CatchPopped prompt", prompt))
                    })
                    MenuEntry("Edit hashtags", onClick = act { tagsOpen = true })
                    MenuEntry("Delete", danger = true, onClick = act { confirmDelete = true })
                }
            }
        }

        Text(text = idea.title, style = MaterialTheme.typography.headlineSmall)
        Text(
            text = formatter.format(Date(idea.createdAt)),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        if (idea.tags.isNotEmpty()) {
            Text(
                text = idea.tags.joinToString(" ") { "#$it" },
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.primary,
            )
        }
        if (processing) {
            Spacer(modifier = Modifier.height(12.dp))
            LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
        }
        val failure = idea.error
        if (idea.status == IdeaStatus.FAILED && failure != null) {
            Spacer(modifier = Modifier.height(8.dp))
            Text(text = failure, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
        }

        Spacer(modifier = Modifier.height(20.dp))

        when {
            tab == TAB_TRANSCRIPT -> TranscriptBody(idea, processing)
            tab == TAB_COMPARE -> CompareBody(idea)
            editing -> {
                OutlinedTextField(
                    value = draft,
                    onValueChange = { draft = it },
                    modifier = Modifier.fillMaxWidth(),
                    minLines = 10,
                )
                Spacer(modifier = Modifier.height(8.dp))
                Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    TextButton(onClick = { editing = false }) { Text("Cancel") }
                    TextButton(onClick = {
                        val clip = clipboard.primaryClip
                        if (clip != null && clip.itemCount > 0) {
                            val pasted = clip.getItemAt(0).coerceToText(context)?.toString()
                            if (!pasted.isNullOrEmpty()) draft = pasted
                        }
                    }) { Text("Paste") }
                    Spacer(modifier = Modifier.weight(1f))
                    Button(onClick = {
                        // A hand-edited document no longer matches the model label.
                        repository.update(
                            idea.copy(documentMd = draft.ifBlank { null }, documentSource = null)
                        )
                        editing = false
                    }) { Text("Save") }
                }
            }
            else -> {
                val document = idea.documentMd
                when {
                    document != null -> {
                        MarkdownText(document)
                        Caption(idea.documentSource)
                        val related = remember(ideas, idea) { IdeaRepository.related(ideas, idea) }
                        RelatedList(related, formatter, onOpen)
                    }
                    processing -> Unit
                    canDocument -> Button(onClick = { processor.document(idea.id) }) { Text("Write document") }
                    else -> Hint(
                        if (llmModel == null) "Choose a document model in Settings." else "No transcript."
                    )
                }
            }
        }
        Spacer(modifier = Modifier.height(24.dp))
    }

    // Fixed at the bottom, within reach of the thumb.
    HorizontalDivider()
    Row(modifier = Modifier.fillMaxWidth()) {
        BottomTab("Document", selected = tab == TAB_DOCUMENT, modifier = Modifier.weight(1f)) {
            tab = TAB_DOCUMENT
        }
        BottomTab("Transcript", selected = tab == TAB_TRANSCRIPT, modifier = Modifier.weight(1f)) {
            tab = TAB_TRANSCRIPT
        }
        BottomTab("Compare", selected = tab == TAB_COMPARE, modifier = Modifier.weight(1f)) {
            tab = TAB_COMPARE
        }
    }
    }

    if (tagsOpen) {
        TagsDialog(
            current = idea.tags,
            onSave = { text ->
                processor.setTags(idea.id, text)
                tagsOpen = false
            },
            onDismiss = { tagsOpen = false },
        )
    }

    if (confirmDelete) {
        AlertDialog(
            onDismissRequest = { confirmDelete = false },
            title = { Text("Delete this idea?") },
            text = { Text("The transcript, document, and recording will be deleted.") },
            confirmButton = {
                TextButton(onClick = {
                    confirmDelete = false
                    stopPlayback()
                    onBack()
                    repository.delete(idea.id)
                }) { Text("Delete") }
            },
            dismissButton = {
                TextButton(onClick = { confirmDelete = false }) { Text("Cancel") }
            },
        )
    }
}

@Composable
private fun TranscriptBody(idea: Idea, processing: Boolean) {
    if (idea.transcript.isNotEmpty()) {
        SelectionContainer {
            Text(text = idea.transcript, style = MaterialTheme.typography.bodyLarge)
        }
        Caption(idea.transcriptSource)
    } else if (!processing) {
        Hint("No transcript.")
    }
}

/** Equal-width tab with a 56 dp touch area; the selected one is marked by a bar on top. */
@Composable
private fun BottomTab(label: String, selected: Boolean, modifier: Modifier, onClick: () -> Unit) {
    Box(
        modifier = modifier
            .height(56.dp)
            .clickable(onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        if (selected) {
            Box(
                modifier = Modifier
                    .align(Alignment.TopCenter)
                    .fillMaxWidth()
                    .height(3.dp)
                    .background(MaterialTheme.colorScheme.primary),
            )
        }
        Text(
            text = label,
            style = MaterialTheme.typography.titleSmall,
            fontWeight = if (selected) FontWeight.Bold else FontWeight.Normal,
            color = if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

@Composable
private fun MenuEntry(label: String, enabled: Boolean = true, danger: Boolean = false, onClick: () -> Unit) {
    DropdownMenuItem(
        text = {
            Text(text = label, color = if (danger) MaterialTheme.colorScheme.error else Color.Unspecified)
        },
        enabled = enabled,
        onClick = onClick,
    )
}

@Composable
private fun Caption(text: String?) {
    if (text == null) return
    Spacer(modifier = Modifier.height(12.dp))
    Text(
        text = text,
        style = MaterialTheme.typography.labelSmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
}

/** Edit the hashtags as one line of text; an empty line removes them. */
@Composable
private fun TagsDialog(
    current: List<String>,
    onSave: (String) -> Unit,
    onDismiss: () -> Unit,
) {
    var text by remember { mutableStateOf(current.joinToString(" ") { "#$it" }) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Edit hashtags") },
        text = {
            Column {
                OutlinedTextField(
                    value = text,
                    onValueChange = { text = it.take(160) },
                    singleLine = true,
                    placeholder = { Text("#topic #another-topic") },
                    modifier = Modifier.fillMaxWidth(),
                )
                Spacer(modifier = Modifier.height(8.dp))
                Text(
                    text = "Start each tag with #. Up to 5 tags.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        },
        confirmButton = {
            TextButton(onClick = { onSave(text) }) { Text("Save") }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("Cancel") }
        },
    )
}

/** 42_000 ms → "0:42". */
private fun clock(ms: Long): String {
    val seconds = (ms / 1000).coerceAtLeast(0)
    return "%d:%02d".format(seconds / 60, seconds % 60)
}

@Composable
internal fun Hint(text: String) {
    Text(text = text, color = MaterialTheme.colorScheme.onSurfaceVariant)
}
