package com.mochigalbi.catchpopped.pipeline

import android.content.Context
import android.net.Uri
import com.mochigalbi.catchpopped.audio.AudioImporter
import com.mochigalbi.catchpopped.audio.Denoiser
import com.mochigalbi.catchpopped.data.Idea
import com.mochigalbi.catchpopped.data.IdeaRepository
import com.mochigalbi.catchpopped.data.IdeaStatus
import com.mochigalbi.catchpopped.llm.GemmaSummarizer
import com.mochigalbi.catchpopped.llm.ModelOutput
import com.mochigalbi.catchpopped.llm.Note
import com.mochigalbi.catchpopped.llm.Prompts
import com.mochigalbi.catchpopped.metrics.Run
import com.mochigalbi.catchpopped.metrics.RunLog
import com.mochigalbi.catchpopped.metrics.Step
import com.mochigalbi.catchpopped.metrics.StepMeter
import com.mochigalbi.catchpopped.models.ModelFiles
import com.mochigalbi.catchpopped.settings.AppSettings
import com.mochigalbi.catchpopped.stt.TranscriptionException
import com.mochigalbi.catchpopped.stt.WhisperTranscriber
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException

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

    /** The step one piece of work is on. [total] is 0 when the step cannot be counted. */
    data class Progress(val step: String, val done: Int = 0, val total: Int = 0)

    private val _progress = MutableStateFlow<Map<Long, Progress>>(emptyMap())

    /** Steps of the running work by [launchFor] key, oldest first. For the notification. */
    val progress: StateFlow<Map<Long, Progress>> = _progress.asStateFlow()

    /** Called from any thread. */
    private fun report(key: Long, step: String, done: Int = 0, total: Int = 0) {
        _progress.update { it + (key to Progress(step, done, total)) }
    }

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
     * Creates a new idea that merges the single-recording transcripts carrying [tag] (all of
     * them if [tag] is null) into one document.
     * Returns its id, or null if there is nothing to merge or no LLM is selected.
     */
    fun documentAll(tag: String? = null): Long? {
        if (settings.llmModel.value == null) return null
        val sources = repository.ideas.value.filter {
            !it.isMerged && it.transcript.isNotBlank() && (tag == null || tag in it.tags)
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
                tags = listOfNotNull(tag),
            )
        )
        document(now)
        return now
    }

    /** Lets the model write hashtags for every single-recording idea, replacing current ones. */
    fun tagAll() = launchFor(TAG_JOB_ID) {
        val name = settings.llmModel.value ?: return@launchFor
        val notes = repository.ideas.value
            .filter { !it.isMerged && it.transcript.isNotBlank() }
            .map { Note(it.id, it.createdAt, it.transcript) }
        if (notes.isEmpty()) return@launchFor
        _tagging.value = true
        report(TAG_JOB_ID, "Writing hashtags")
        try {
            val tags = GemmaSummarizer(appContext, File(ModelFiles.dir(appContext), name))
                .tagAll(notes, emptyList()) { done, total ->
                    report(TAG_JOB_ID, "Writing hashtags", done, total)
                }
            for ((ideaId, ideaTags) in tags) {
                repository.find(ideaId)?.let { repository.update(it.copy(tags = ideaTags)) }
            }
        } finally {
            _tagging.value = false
        }
    }

    private val _tagging = MutableStateFlow(false)

    /** True while [tagAll] runs. */
    val tagging: StateFlow<Boolean> = _tagging.asStateFlow()

    /** Replaces an idea's hashtags with those in [text] ("#a #b", "a, b"); blank removes them. */
    fun setTags(id: Long, text: String) {
        val tags = ModelOutput.tags(text, limit = MAX_USER_TAGS)
        repository.find(id)?.let { repository.update(it.copy(tags = tags)) }
    }

    /** Runs [work] for one idea at a time; any failure is stored on the idea. */
    private fun launchFor(id: Long, work: suspend () -> Unit) {
        if (!inProgress.add(id)) return
        _active.value = true
        report(id, "Starting")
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
                _progress.update { it - id }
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
            report(id, "Removing noise")
            val clean = File(raw.parentFile, "$id.clean.wav")
            withContext(Dispatchers.Default) { Denoiser.file(raw, clean) }
            source = clean
            cleanPath = clean.absolutePath
        }

        report(id, "Transcribing")
        val (transcriber, engineLabel) = whisper { done, total -> report(id, "Transcribing", done, total) }
        val (output, elapsedMs) = measured(
            row = { result ->
                Run(
                    ideaId = id,
                    step = Step.TRANSCRIBE,
                    model = engineLabel,
                    backend = "CPU ${transcriber.threads} threads",
                    input = if (useClean) "denoised" else "original",
                    audioMs = idea.durationMs,
                    speechMs = transcriber.speechMs,
                    loadMs = transcriber.loadMs,
                    outputChars = result?.trim()?.length,
                )
            },
        ) { transcriber.transcribe(source) }
        val text = output.trim()
        val seconds = elapsedMs / 1000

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
        report(id, if (idea.isMerged) "Combining notes" else "Writing document")
        val summarizer = GemmaSummarizer(appContext, File(ModelFiles.dir(appContext), name))
        val modelLabel = ModelFiles.shortLabel(name)
        try {
            if (idea.isMerged) {
                // Sources deleted since the merge are left out.
                val notes = idea.sourceIds
                    .mapNotNull { repository.find(it) }
                    .filter { it.transcript.isNotBlank() }
                    .map { Note(it.id, it.createdAt, it.transcript) }
                val (result, elapsedMs) = measured(
                    row = { merged ->
                        Run(
                            ideaId = id,
                            step = Step.MERGE,
                            model = modelLabel,
                            backend = summarizer.backendUsed.orEmpty(),
                            input = "${merged?.used?.size ?: notes.size}/${notes.size} notes",
                            audioMs = idea.durationMs,
                            loadMs = summarizer.loadMs,
                            inputChars = (merged?.used ?: notes).sumOf { it.text.length },
                            outputChars = merged?.document?.length,
                        )
                    },
                ) { summarizer.merge(notes) }
                val seconds = elapsedMs / 1000
                val latest = repository.find(id) ?: return
                repository.update(
                    latest.copy(
                        transcript = Prompts.notesText(result.used),
                        transcriptSource = "${result.used.size}/${notes.size} notes",
                        documentMd = result.document,
                        documentSource = "$modelLabel · ${summarizer.backendUsed} · ${seconds}s",
                        status = IdeaStatus.DONE,
                        error = null,
                    )
                )
            } else {
                // Only untagged notes are tagged, so tags the user set are kept.
                val tagsInUse = if (idea.tags.isEmpty()) repository.tags() else null
                val (summary, elapsedMs) = measured(
                    row = { result ->
                        Run(
                            ideaId = id,
                            step = Step.DOCUMENT,
                            model = modelLabel,
                            backend = summarizer.backendUsed.orEmpty(),
                            input = "transcript",
                            audioMs = idea.durationMs,
                            loadMs = summarizer.loadMs,
                            inputChars = idea.transcript.length,
                            outputChars = result?.document?.length,
                        )
                    },
                ) { summarizer.summarize(idea.transcript, tagsInUse) }
                val seconds = elapsedMs / 1000
                val latest = repository.find(id) ?: return
                repository.update(
                    latest.copy(
                        tags = latest.tags.ifEmpty { summary.tags },
                        documentMd = summary.document,
                        documentSource = "$modelLabel · ${summarizer.backendUsed} · ${seconds}s",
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

    /**
     * Runs one step under a [StepMeter] and appends it to the [RunLog], failed steps included.
     * [row] gets the step's result (null if it failed). Returns the result and its time in ms.
     */
    private suspend fun <T> measured(row: (T?) -> Run, block: suspend () -> T): Pair<T, Long> {
        val meter = StepMeter(appContext)
        val startedAt = System.currentTimeMillis()
        val result = try {
            meter.measure(block)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            log(meter.fill(row(null), startedAt).copy(error = e.message ?: e.javaClass.simpleName))
            throw e
        }
        log(meter.fill(row(result), startedAt))
        return result to meter.totalMs
    }

    /** A log that cannot be written must not fail the idea. */
    private suspend fun log(run: Run) {
        try {
            RunLog.append(appContext, run)
        } catch (e: IOException) {
            // Measurements are optional.
        }
    }

    private fun whisper(onProgress: (done: Int, total: Int) -> Unit): Pair<WhisperTranscriber, String> {
        val name = settings.whisperModel.value
            ?: throw TranscriptionException("Choose a Whisper model in Settings.")
        return WhisperTranscriber(
            model = File(ModelFiles.dir(appContext), name),
            // Fixed to English: recordings for the final demo are in English, and a
            // fixed language is more accurate than auto-detection.
            language = "en",
            onProgress = onProgress,
        ) to "Whisper ${ModelFiles.label(name)}"
    }

    companion object {
        /** [launchFor] key of [tagAll]; never a real idea id (those are timestamps). */
        private const val TAG_JOB_ID = -1L

        /** A user may set a few more tags than the model writes. */
        private const val MAX_USER_TAGS = 5

        private const val FAILED_SUFFIX = ".failed"

        @Volatile
        private var instance: IdeaProcessor? = null

        fun get(context: Context): IdeaProcessor =
            instance ?: synchronized(this) {
                instance ?: IdeaProcessor(context).also { instance = it }
            }
    }
}
