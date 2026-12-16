package com.mochigalbi.catchpopped.ui.home

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExtendedFloatingActionButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import com.mochigalbi.catchpopped.data.Idea
import com.mochigalbi.catchpopped.data.IdeaRepository
import com.mochigalbi.catchpopped.data.IdeaStatus
import com.mochigalbi.catchpopped.pipeline.IdeaProcessor
import com.mochigalbi.catchpopped.settings.AppSettings
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@Composable
fun HomeScreen(onRecord: () -> Unit, onOpen: (Long) -> Unit, onSettings: () -> Unit) {
    val context = LocalContext.current
    val repository = remember { IdeaRepository.get(context) }
    val processor = remember { IdeaProcessor.get(context) }
    val llmModel by remember { AppSettings.get(context) }.llmModel.collectAsState()
    val ideas by repository.ideas.collectAsState()
    val tagging by processor.tagging.collectAsState()
    val audioPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) processor.importAudio(uri)
    }
    HomeContent(
        ideas = ideas,
        canUseModel = llmModel != null,
        tagging = tagging,
        onRecord = onRecord,
        onOpen = onOpen,
        onMerge = { tag -> processor.documentAll(tag)?.let(onOpen) },
        onTagAll = { processor.tagAll() },
        onImport = { audioPicker.launch(arrayOf("audio/*")) },
        onSettings = onSettings,
    )
}

/** Single recordings with a transcript: the material for merging and tagging. */
private fun Idea.isNote(): Boolean = !isMerged && transcript.isNotBlank()

@Composable
private fun HomeContent(
    ideas: List<Idea>,
    canUseModel: Boolean,
    tagging: Boolean,
    onRecord: () -> Unit,
    onOpen: (Long) -> Unit,
    /** Hashtag whose notes to merge, or null for all notes. */
    onMerge: (String?) -> Unit,
    onTagAll: () -> Unit,
    onImport: () -> Unit,
    onSettings: () -> Unit,
) {
    var menuOpen by remember { mutableStateOf(false) }
    var selectedTag by rememberSaveable { mutableStateOf<String?>(null) }
    val hasNotes = ideas.any { it.isNote() }
    val tagCounts = remember(ideas) { IdeaRepository.tagCounts(ideas) }
    // A tag can disappear (retagged, idea deleted); then the whole list shows again.
    val activeTag = selectedTag?.takeIf { tag -> tagCounts.any { it.first == tag } }
    Box(modifier = Modifier.fillMaxSize()) {
        Column(modifier = Modifier.fillMaxSize()) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(start = 20.dp, end = 8.dp, top = 16.dp, bottom = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = "Ideas",
                    style = MaterialTheme.typography.headlineLarge,
                    modifier = Modifier.weight(1f),
                )
                Box {
                    TextButton(onClick = { menuOpen = true }) {
                        Text("⋯", style = MaterialTheme.typography.titleLarge)
                    }
                    DropdownMenu(expanded = menuOpen, onDismissRequest = { menuOpen = false }) {
                        DropdownMenuItem(
                            text = { Text("Combine all into one document") },
                            enabled = canUseModel && hasNotes,
                            onClick = {
                                menuOpen = false
                                onMerge(null)
                            },
                        )
                        DropdownMenuItem(
                            text = { Text("Write hashtags for all ideas") },
                            enabled = canUseModel && hasNotes && !tagging,
                            onClick = {
                                menuOpen = false
                                onTagAll()
                            },
                        )
                        DropdownMenuItem(
                            text = { Text("Import audio file") },
                            onClick = {
                                menuOpen = false
                                onImport()
                            },
                        )
                        DropdownMenuItem(
                            text = { Text("Settings") },
                            onClick = {
                                menuOpen = false
                                onSettings()
                            },
                        )
                    }
                }
            }

            if (tagging) {
                Text(
                    text = "Writing hashtags…",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(horizontal = 20.dp),
                )
            }

            if (tagCounts.isNotEmpty()) {
                TagFilter(
                    tagCounts = tagCounts,
                    selected = activeTag,
                    onSelect = { selectedTag = it },
                )
            }

            if (ideas.isEmpty()) {
                Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    Text(
                        text = "Tap Record and speak.",
                        textAlign = TextAlign.Center,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            } else {
                // Newest first; with a tag chosen, only ideas carrying it.
                val shown = if (activeTag == null) ideas else ideas.filter { activeTag in it.tags }
                LazyColumn(contentPadding = PaddingValues(bottom = 96.dp)) {
                    if (activeTag != null) {
                        item(key = "tag-header") {
                            TagHeader(
                                tag = activeTag,
                                count = shown.size,
                                canCombine = canUseModel && shown.count { it.isNote() } >= 2,
                                onCombine = { onMerge(activeTag) },
                            )
                        }
                    }
                    items(shown, key = { it.id }) { idea ->
                        IdeaRow(idea = idea, onClick = { onOpen(idea.id) })
                    }
                }
            }
        }

        ExtendedFloatingActionButton(
            onClick = onRecord,
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .padding(24.dp),
        ) {
            Text("Record")
        }
    }
}

/** "All" and every hashtag with its count, most used first; tapping one filters the list. */
@Composable
private fun TagFilter(tagCounts: List<Pair<String, Int>>, selected: String?, onSelect: (String?) -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .horizontalScroll(rememberScrollState())
            .padding(horizontal = 16.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        FilterChip(
            selected = selected == null,
            onClick = { onSelect(null) },
            label = { Text("All") },
        )
        for ((tag, count) in tagCounts) {
            FilterChip(
                selected = tag == selected,
                onClick = { onSelect(if (tag == selected) null else tag) },
                label = { Text("#$tag $count") },
            )
        }
    }
}

@Composable
private fun TagHeader(tag: String, count: Int, canCombine: Boolean, onCombine: () -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(start = 20.dp, end = 8.dp, top = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = "#$tag · $count",
            style = MaterialTheme.typography.labelLarge,
            color = MaterialTheme.colorScheme.primary,
            modifier = Modifier.weight(1f),
        )
        if (canCombine) TextButton(onClick = onCombine) { Text("Combine") }
    }
}

@Composable
private fun IdeaRow(idea: Idea, onClick: () -> Unit) {
    val formatter = remember { SimpleDateFormat("MMM d, HH:mm", Locale.ENGLISH) }
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(horizontal = 20.dp, vertical = 14.dp),
    ) {
        Text(
            text = idea.title,
            style = MaterialTheme.typography.bodyLarge,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        Text(
            text = formatter.format(Date(idea.createdAt)) + when (idea.status) {
                IdeaStatus.PROCESSING -> " · processing"
                IdeaStatus.FAILED -> " · failed"
                IdeaStatus.DONE -> ""
            },
            style = MaterialTheme.typography.bodySmall,
            color = if (idea.status == IdeaStatus.FAILED) {
                MaterialTheme.colorScheme.error
            } else {
                MaterialTheme.colorScheme.onSurfaceVariant
            },
        )
        if (idea.tags.isNotEmpty()) {
            Text(
                text = idea.tags.joinToString(" ") { "#$it" },
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.primary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

@Preview(showBackground = true)
@Composable
private fun HomePreview() {
    MaterialTheme {
        HomeContent(
            ideas = listOf(
                Idea(id = 2, createdAt = 0, durationMs = 42_000, transcript = "An idea from the shower", documentMd = "# Shower memo app", tags = listOf("app", "voice-memo")),
                Idea(id = 1, createdAt = 0, durationMs = 15_000, transcript = "An idea recorded on a walk"),
            ),
            canUseModel = true,
            tagging = false,
            onRecord = {},
            onOpen = {},
            onMerge = {},
            onTagAll = {},
            onImport = {},
            onSettings = {},
        )
    }
}
