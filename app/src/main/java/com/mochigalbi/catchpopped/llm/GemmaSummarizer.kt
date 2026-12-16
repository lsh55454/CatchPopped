package com.mochigalbi.catchpopped.llm

import android.content.Context
import android.os.SystemClock
import com.google.mediapipe.tasks.genai.llminference.LlmInference
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

/**
 * Runs a Gemma model on the phone with MediaPipe LLM Inference.
 *
 * The model is loaded for each document and released afterwards, so it does not hold
 * about a gigabyte of memory between uses.
 */
class GemmaSummarizer(
    context: Context,
    private val model: File,
    /** Prompt and answer together; must not exceed what the model file was built for (ekv). */
    private val maxTokens: Int = 2048,
) : Summarizer {

    private val appContext = context.applicationContext

    /** Tokens kept free for the answer. */
    private val answerTokens = 900

    override suspend fun summarize(transcript: String, folders: List<String>?): Summary {
        if (transcript.isBlank()) throw SummaryException("The transcript is empty.")
        return withModel { llm ->
            val prompt = Prompts.document(transcript)
            val size = tokens(llm, prompt)
            if (size + answerTokens > maxTokens) {
                throw SummaryException("The transcript is too long (prompt ${size} tokens, limit ${maxTokens - answerTokens}).")
            }
            // Same model load as the document, so title and folder cost two short answers.
            val folder = folders?.let { pickFolder(llm, transcript, it) }
            Summary(withTitle(llm, transcript, generate(llm, prompt)), folder)
        }
    }

    /**
     * The 1B model often skips or garbles the title line of the document template, so the
     * title is asked for separately and put in front by the app.
     */
    private fun withTitle(llm: LlmInference, text: String, document: String): String {
        val prompt = Prompts.title(text.take(FOLDER_INPUT_CHARS))
        val answer = runCatching { llm.generateResponse(gemmaTurn(prompt)) }.getOrNull()
        val title = answer?.let { ModelOutput.titleText(it) } ?: return document
        return "# $title\n" + document
    }

    override suspend fun classify(notes: List<Note>, folders: List<String>): Map<Long, String> =
        withModel { llm ->
            val known = folders.toMutableList()
            val result = mutableMapOf<Long, String>()
            for (note in notes.sortedBy { it.createdAt }) {
                val folder = pickFolder(llm, note.text, known) ?: continue
                result[note.id] = folder
                if (known.none { it.equals(folder, ignoreCase = true) }) known += folder
            }
            result
        }

    /** A failed or unusable answer leaves the note unsorted instead of failing the document. */
    private fun pickFolder(llm: LlmInference, text: String, folders: List<String>): String? {
        val prompt = Prompts.folder(text.take(FOLDER_INPUT_CHARS), folders)
        val answer = runCatching { llm.generateResponse(gemmaTurn(prompt)) }.getOrNull() ?: return null
        return ModelOutput.folderName(answer, folders)
    }

    override suspend fun merge(notes: List<Note>): MergeResult {
        if (notes.isEmpty()) throw SummaryException("There are no transcripts to combine.")
        return withModel { llm ->
            // Newest first, as many as fit; the prompt lists them oldest first.
            val used = mutableListOf<Note>()
            for (note in notes.sortedByDescending { it.createdAt }) {
                val candidate = used + note
                if (tokens(llm, Prompts.merge(candidate)) + answerTokens > maxTokens) break
                used += note
            }
            if (used.isEmpty()) throw SummaryException("Even the latest note alone is over the limit.")
            val ordered = used.sortedBy { it.createdAt }
            val document = generate(llm, Prompts.merge(ordered))
            MergeResult(withTitle(llm, Prompts.notesText(ordered), document), ordered)
        }
    }

    /** "GPU" or "CPU": where the last document ran. */
    var backendUsed: String? = null
        private set

    /** Model load time of the last run. For the run log. */
    var loadMs: Long? = null
        private set

    private suspend fun <T> withModel(block: (LlmInference) -> T): T = withContext(Dispatchers.Default) {
        if (!model.isFile) throw SummaryException("LLM model file not found: ${model.name}")
        // GPU only while testing, so failures are visible. Set BACKEND to CPU to undo.
        val loadStartedAt = SystemClock.elapsedRealtime()
        val llm = try {
            load(BACKEND).also {
                backendUsed = BACKEND.name
                loadMs = SystemClock.elapsedRealtime() - loadStartedAt
            }
        } catch (e: Exception) {
            throw SummaryException("Could not load the LLM on ${BACKEND.name}: ${e.message}")
        }
        try {
            block(llm)
        } catch (e: SummaryException) {
            throw e
        } catch (e: Exception) {
            throw SummaryException("Error while writing the document: ${e.message}")
        } finally {
            llm.close()
        }
    }

    private fun load(backend: LlmInference.Backend): LlmInference =
        LlmInference.createFromOptions(
            appContext,
            LlmInference.LlmInferenceOptions.builder()
                .setModelPath(model.absolutePath)
                .setMaxTokens(maxTokens)
                .setPreferredBackend(backend)
                .build(),
        )

    /** Counts with the chat template included; falls back to one token per character. */
    private fun tokens(llm: LlmInference, prompt: String): Int =
        runCatching { llm.sizeInTokens(gemmaTurn(prompt)) }.getOrElse { gemmaTurn(prompt).length }

    private fun generate(llm: LlmInference, prompt: String): String {
        // Not every .task file adds the chat template, so it is added here; an empty
        // answer suggests a doubled template, so the plain prompt is tried once.
        var answer = llm.generateResponse(gemmaTurn(prompt)).trim()
        if (answer.isEmpty()) answer = llm.generateResponse(prompt).trim()
        if (answer.isEmpty()) throw SummaryException("The model returned an empty answer.")
        return ModelOutput.clean(answer)
    }

    private companion object {
        val BACKEND = LlmInference.Backend.GPU

        /** The start of a note is enough to tell its topic or title. */
        const val FOLDER_INPUT_CHARS = 1500    }

    /** Gemma 2/3 chat template for a single user turn. */
    private fun gemmaTurn(prompt: String): String =
        "<start_of_turn>user\n$prompt<end_of_turn>\n<start_of_turn>model\n"
}
