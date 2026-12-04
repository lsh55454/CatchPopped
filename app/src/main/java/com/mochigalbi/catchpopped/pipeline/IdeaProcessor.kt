package com.mochigalbi.catchpopped.pipeline

import android.content.Context
import android.net.Uri
import android.os.SystemClock
import com.mochigalbi.catchpopped.audio.AudioImporter
import com.mochigalbi.catchpopped.audio.Denoiser
import com.mochigalbi.catchpopped.data.Idea
import com.mochigalbi.catchpopped.data.IdeaRepository
import com.mochigalbi.catchpopped.data.IdeaStatus
import com.mochigalbi.catchpopped.llm.GemmaSummarizer
import com.mochigalbi.catchpopped.llm.Note
import com.mochigalbi.catchpopped.llm.Prompts
import com.mochigalbi.catchpopped.models.ModelFiles
import com.mochigalbi.catchpopped.settings.AppSettings
import com.mochigalbi.catchpopped.stt.Transcriber
import com.mochigalbi.catchpopped.stt.TranscriptionException
import com.mochigalbi.catchpopped.stt.WhisperTranscriber
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

/**
 * Recording → (denoise) → transcript → document. Runs in an app-wide scope kept alive by
 * [ProcessingService]; work cut off by a killed process shows as failed on next launch.
 */
class IdeaProcessor private constructor(context: Context) {

    private val appContext = context.applicationContext
    private val repository = IdeaRepository.get(appContext)
    private val settings = AppSettings.get(appContext)
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val inProgress = mutableSetOf<Long>()

    private val _active = MutableStateFlow(false)

    /** True while any idea is being processed. [ProcessingService] stops when it turns false. */
    val active: StateFlow<Boolean> = _active.asStateFlow()

    /**
     * Transcribes the recording with Whisper, then writes the document if an LLM is selected.
     * [useClean] chooses the denoised copy (the default) over the original.
     */
    fun process(id: Long, useClean: Boolean = true) = launchFor(id) {
        if (transcribe(id, useClean) && settings.llmModel.value != null) writeDocument(id)
        repository.find(id)?.takeIf { it.status == IdeaStatus.DONE }
            ?.let { CompletionNotifier.notify(appContext, it) }
    }

    /** Writes the document from the current transcript (or, for a merged idea, its sources). */
    fun document(id: Long) = launchFor(id) {
        writeDocument(id)
        repository.find(id)?.takeIf { it.status == IdeaStatus.DONE }
            ?.let { CompletionNotifier.notify(appContext, it) }
    }

    /** Imports an audio file picked by the user; it is then processed like a recording. */
    fun importAudio(uri: Uri) {
        scope.launch { import { target -> AudioImporter.convert(appContext, uri, target) } }
    }

    private var inboxBusy = false

    /**
     * Imports files dropped into `files/inbox` (e.g. with Device Explorer), each like a new
     * recording. Imported files are removed; unreadable ones are renamed to `*.failed`.
     */
    fun importInbox() {
        if (inboxBusy) return
        val files = AudioImporter.inbox(appContext).listFiles()
            ?.filter { it.isFile && !it.name.endsWith(FAILED_SUFFIX) }
            ?.sortedBy { it.lastModified() }
            .orEmpty()
        if (files.isEmpty()) return
        inboxBusy = true
        scope.launch {
            try {
                for (file in files) {
                    if (import { target -> AudioImporter.convert(file, target) }) {
                        file.delete()
                    } else {
                        file.renameTo(File(file.parentFile, file.name + FAILED_SUFFIX))
                    }
                }
            } finally {
                inboxBusy = false
            }
        }
    }

    /**
     * Adds an idea for an outside audio file, converts the file with [convert] into the
     * idea's WAV, then processes it. A file that cannot be read leaves a failed idea.
     */
    private suspend fun import(convert: (File) -> Long): Boolean {
        val id = nextId()
        val target = File(File(appContext.filesDir, "audio"), "$id.raw.wav")
        repository.add(
            Idea(id = id, createdAt = id, durationMs = 0, transcript = "", status = IdeaStatus.PROCESSING)
        )
        return try {
            target.parentFile?.mkdirs()
            val duration = withContext(Dispatchers.IO) { convert(target) }
            repository.find(id)?.let {
                repository.update(it.copy(durationMs = duration, audioPath = target.absolutePath))
            }
            process(id)
            true
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            target.delete()
            repository.find(id)?.let {
                repository.update(
                    it.copy(status = IdeaStatus.FAILED, error = "Could not read this audio file: ${e.message}")
                )
            }
            false
        }
    }

    private var lastId = 0L

    /** Ideas are keyed by creation time; imports of several files must not share one. */
    private fun nextId(): Long {
        lastId = maxOf(System.currentTimeMillis(), lastId + 1)
        return lastId
    }

    /**
     * Creates a new idea that merges the single-recording transcripts of one [folder]
     * (all of them if [folder] is [ALL]; unsorted ones if null) into one document.
     * Returns its id, or null if there is nothing to merge or no LLM is selected.
     */
    fun documentAll(folder: String? = ALL): Long? {
        if (settings.llmModel.value == null) return null
        val sources = repository.ideas.value.filter {
            !it.isMerged && it.transcript.isNotBlank() && (folder == ALL || it.folder == folder)
        }
        if (sources.isEmpty()) return null
        val now = System.currentTimeMillis()
        repository.add(
            Idea(
                id = now,
                createdAt = now,
                durationMs = sources.sumOf { it.durationMs },
                transcript = "",
                status = IdeaStatus.PROCESSING,
                sourceIds = sources.map { it.id },
                folder = if (folder == ALL) null else folder,
            )
        )
        document(now)
        return now
    }

    /** Lets the model pick a folder for every single-recording idea, replacing current ones. */
    fun sortAll() = launchFor(SORT_JOB_ID) {
        val name = settings.llmModel.value ?: return@launchFor
        val notes = repository.ideas.value
            .filter { !it.isMerged && it.transcript.isNotBlank() }
            .map { Note(it.id, it.createdAt, it.transcript) }
        if (notes.isEmpty()) return@launchFor
        _sorting.value = true
        try {
            val folders = GemmaSummarizer(appContext, File(ModelFiles.dir(appContext), name))
                .classify(notes, emptyList())
            for ((ideaId, folder) in folders) {
                repository.find(ideaId)?.let { repository.update(it.copy(folder = folder)) }
            }
        } finally {
            _sorting.value = false
        }
    }

    private val _sorting = MutableStateFlow(false)

    /** True while [sortAll] runs. */
    val sorting: StateFlow<Boolean> = _sorting.asStateFlow()

    /** Moves an idea to [folder]; null makes it unsorted. */
    fun moveToFolder(id: Long, folder: String?) {
        val name = folder?.trim()?.takeIf { it.isNotEmpty() }
        repository.find(id)?.let { repository.update(it.copy(folder = name)) }
    }

    /** Runs [work] for one idea at a time; any failure is stored on the idea. */
    private fun launchFor(id: Long, work: suspend () -> Unit) {
        if (!inProgress.add(id)) return
        _active.value = true
        ProcessingService.start(appContext)
        scope.launch {
            try {
                work()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                repository.find(id)?.let { current ->
                    repository.update(
                        current.copy(
                            status = IdeaStatus.FAILED,
                            error = e.message ?: e.javaClass.simpleName,
                        )
                    )
                }
            } finally {
                inProgress.remove(id)
                _active.value = inProgress.isNotEmpty()
            }
        }
    }

    /** Returns true if a non-empty transcript was stored. */
    private suspend fun transcribe(id: Long, useClean: Boolean): Boolean {
        val idea = repository.find(id) ?: return false
        val rawPath = idea.audioPath ?: return false
        repository.update(idea.copy(status = IdeaStatus.PROCESSING, error = null))
        val raw = File(rawPath)
        var source = raw
        var cleanPath = idea.cleanAudioPath
        if (useClean) {
            val clean = File(raw.parentFile, "$id.clean.wav")
            withContext(Dispatchers.Default) { Denoiser.file(raw, clean) }
            source = clean
            cleanPath = clean.absolutePath
        }

        val (transcriber, engineLabel) = whisper()
        val startedAt = SystemClock.elapsedRealtime()
        val text = transcriber.transcribe(source).trim()
        val seconds = (SystemClock.elapsedRealtime() - startedAt) / 1000

        val latest = repository.find(id) ?: return false
        repository.update(
            latest.copy(
                transcript = text,
                cleanAudioPath = cleanPath,
                status = if (text.isEmpty()) IdeaStatus.FAILED else IdeaStatus.DONE,
                error = if (text.isEmpty()) "No speech was recognized." else null,
                transcriptSource = engineLabel +
                    (if (useClean) " · denoised" else " · original") + " · ${seconds}s",
            )
        )
        return text.isNotEmpty()
    }

    private suspend fun writeDocument(id: Long) {
        val idea = repository.find(id) ?: return
        val name = settings.llmModel.value
            ?: throw IllegalStateException("Choose a document model in Settings.")
        repository.update(idea.copy(status = IdeaStatus.PROCESSING, error = null))
        val summarizer = GemmaSummarizer(appContext, File(ModelFiles.dir(appContext), name))
        val startedAt = SystemClock.elapsedRealtime()
        try {
            if (idea.isMerged) {
                // Sources deleted since the merge are left out.
                val notes = idea.sourceIds
                    .mapNotNull { repository.find(it) }
                    .filter { it.transcript.isNotBlank() }
                    .map { Note(it.id, it.createdAt, it.transcript) }
                val result = summarizer.merge(notes)
                val seconds = (SystemClock.elapsedRealtime() - startedAt) / 1000
                val latest = repository.find(id) ?: return
                repository.update(
                    latest.copy(
                        transcript = Prompts.notesText(result.used),
                        transcriptSource = "${result.used.size}/${notes.size} notes",
                        documentMd = result.document,
                        documentSource = "${ModelFiles.shortLabel(name)} · ${summarizer.backendUsed} · ${seconds}s",
                        status = IdeaStatus.DONE,
                        error = null,
                    )
                )
            } else {
                // Only unsorted notes are sorted, so a folder the user chose is kept.
                val folders = if (idea.folder == null) repository.folders() else null
                val summary = summarizer.summarize(idea.transcript, folders)
                val seconds = (SystemClock.elapsedRealtime() - startedAt) / 1000
                val latest = repository.find(id) ?: return
                repository.update(
                    latest.copy(
                        folder = latest.folder ?: summary.folder,
                        documentMd = summary.document,
                        documentSource = "${ModelFiles.shortLabel(name)} · ${summarizer.backendUsed} · ${seconds}s",
                        status = IdeaStatus.DONE,
                        error = null,
                    )
                )
            }
        } catch (e: Exception) {
            if (e is CancellationException) throw e
            // Keep the transcript; only the document step failed.
            throw IllegalStateException("Document failed: ${e.message}")
        }
    }

    private fun whisper(): Pair<Transcriber, String> {
        val name = settings.whisperModel.value
            ?: throw TranscriptionException("Choose a Whisper model in Settings.")
        return WhisperTranscriber(
            model = File(ModelFiles.dir(appContext), name),
            // Fixed to English: recordings for the final demo are in English, and a
            // fixed language is more accurate than auto-detection.
            language = "en",
        ) to "Whisper ${ModelFiles.label(name)}"
    }

    companion object {
        /** Folder argument of [documentAll] meaning "every folder". */
        const val ALL = "\u0000all"

        /** [launchFor] key of [sortAll]; never a real idea id (those are timestamps). */
        private const val SORT_JOB_ID = -1L

        private const val FAILED_SUFFIX = ".failed"

        @Volatile
        private var instance: IdeaProcessor? = null

        fun get(context: Context): IdeaProcessor =
            instance ?: synchronized(this) {
                instance ?: IdeaProcessor(context).also { instance = it }
            }
    }
}
