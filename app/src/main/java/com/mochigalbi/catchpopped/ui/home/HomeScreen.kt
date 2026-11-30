package com.mochigalbi.catchpopped.ui.home

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExtendedFloatingActionButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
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
    val sorting by processor.sorting.collectAsState()
    val audioPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) processor.importAudio(uri)
    }
    HomeContent(
        ideas = ideas,
        canUseModel = llmModel != null,
        sorting = sorting,
        onRecord = onRecord,
        onOpen = onOpen,
        onMerge = { folder -> processor.documentAll(folder)?.let(onOpen) },
        onSortAll = { processor.sortAll() },
        onImport = { audioPicker.launch(arrayOf("audio/*")) },
        onSettings = onSettings,
    )
}

/** Single recordings with a transcript: the material for merging and sorting. */
private fun Idea.isNote(): Boolean = !isMerged && transcript.isNotBlank()

@Composable
private fun HomeContent(
    ideas: List<Idea>,
    canUseModel: Boolean,
    sorting: Boolean,
    onRecord: () -> Unit,
    onOpen: (Long) -> Unit,
    /** Folder to merge, null for unsorted, or [IdeaProcessor.ALL]. */
    onMerge: (String?) -> Unit,
    onSortAll: () -> Unit,
    onImport: () -> Unit,
    onSettings: () -> Unit,
) {
    var menuOpen by remember { mutableStateOf(false) }
    val hasNotes = ideas.any { it.isNote() }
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
                                onMerge(IdeaProcessor.ALL)
                            },
                        )
                        DropdownMenuItem(
                            text = { Text("Sort into folders") },
                            enabled = canUseModel && hasNotes && !sorting,
                            onClick = {
                                menuOpen = false
                                onSortAll()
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

            if (sorting) {
                Text(
                    text = "Sorting into folders…",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(horizontal = 20.dp),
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
                // Folders in order of their newest idea; unsorted last. Without any folder
                // yet, a plain list.
                val groups = ideas.groupBy { it.folder }.entries.sortedBy { it.key == null }
                val showFolders = groups.any { it.key != null }
                LazyColumn(contentPadding = PaddingValues(bottom = 96.dp)) {
                    for ((folder, members) in groups) {
                        if (showFolders) {
                            item(key = "folder:" + (folder ?: "")) {
                                FolderHeader(
                                    name = folder ?: "Unsorted",
                                    count = members.size,
                                    canCombine = canUseModel && members.count { it.isNote() } >= 2,
                                    onCombine = { onMerge(folder) },
                                )
                            }
                        }
                        items(members, key = { it.id }) { idea ->
                            IdeaRow(idea = idea, onClick = { onOpen(idea.id) })
                        }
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

@Composable
private fun FolderHeader(name: String, count: Int, canCombine: Boolean, onCombine: () -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(start = 20.dp, end = 8.dp, top = 16.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = "$name · $count",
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
    }
}

@Preview(showBackground = true)
@Composable
private fun HomePreview() {
    MaterialTheme {
        HomeContent(
            ideas = listOf(
                Idea(id = 2, createdAt = 0, durationMs = 42_000, transcript = "An idea from the shower", documentMd = "# Shower memo app", folder = "Apps"),
                Idea(id = 1, createdAt = 0, durationMs = 15_000, transcript = "An idea recorded on a walk"),
            ),
            canUseModel = true,
            sorting = false,
            onRecord = {},
            onOpen = {},
            onMerge = {},
            onSortAll = {},
            onImport = {},
            onSettings = {},
        )
    }
}
