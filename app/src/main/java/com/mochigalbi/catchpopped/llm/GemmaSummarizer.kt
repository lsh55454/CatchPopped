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

    override suspend fun summarize(transcript: String, tagsInUse: List<String>?): Summary {
        if (transcript.isBlank()) throw SummaryException("The transcript is empty.")
        return withModel { llm ->
            val prompt = Prompts.document(transcript)
            val size = tokens(llm, prompt)
            if (size + answerTokens > maxTokens) {
                throw SummaryException("The transcript is too long (prompt ${size} tokens, limit ${maxTokens - answerTokens}).")
            }
            // Same model load as the document, so title and hashtags cost two short answers.
            val document = withTitle(llm, transcript, generate(llm, prompt))
            val tags = tagsInUse?.let { pickTags(llm, transcript, it) }.orEmpty()
            Summary(document, tags)
        }
    }

    /**
     * The 1B model often skips or garbles the title line of the document template, so the
     * title is asked for separately and put in front by the app.
     */
    private fun withTitle(llm: LlmInference, text: String, document: String): String {
        val prompt = Prompts.title(text.take(NOTE_INPUT_CHARS))
        val answer = runCatching { llm.generateResponse(gemmaTurn(prompt)) }.getOrNull()
        val title = answer?.let { ModelOutput.titleText(it) } ?: return document
        return "# $title\n" + document
    }

    override suspend fun tagAll(
        notes: List<Note>,
        tagsInUse: List<String>,
        onProgress: (done: Int, total: Int) -> Unit,
    ): Map<Long, List<String>> =
        withModel { llm ->
            val known = tagsInUse.toMutableList()
            val result = mutableMapOf<Long, List<String>>()
            onProgress(0, notes.size)
            for ((index, note) in notes.sortedBy { it.createdAt }.withIndex()) {
                val tags = pickTags(llm, note.text, known)
                onProgress(index + 1, notes.size)
                if (tags.isEmpty()) continue
                result[note.id] = tags
                known += tags.filter { it !in known }
            }
            result
        }

    /** A failed or unusable answer leaves the note untagged instead of failing the document. */
    private fun pickTags(llm: LlmInference, text: String, tagsInUse: List<String>): List<String> {
        val prompt = Prompts.tags(text.take(NOTE_INPUT_CHARS), tagsInUse.take(MAX_TAGS_IN_PROMPT))
        val answer = runCatching { llm.generateResponse(gemmaTurn(prompt)) }.getOrNull() ?: return emptyList()
        return ModelOutput.tags(answer)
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

        /** The start of a note is enough to tell its topics or title. */
        const val NOTE_INPUT_CHARS = 1500

        /** Tags in use listed in the prompt, most used first; keeps the prompt short. */
        const val MAX_TAGS_IN_PROMPT = 30
    }

    /** Gemma 2/3 chat template for a single user turn. */
    private fun gemmaTurn(prompt: String): String =
        "<start_of_turn>user\n$prompt<end_of_turn>\n<start_of_turn>model\n"
}
