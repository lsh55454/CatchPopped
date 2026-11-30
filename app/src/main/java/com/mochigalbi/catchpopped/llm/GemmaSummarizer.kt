package com.mochigalbi.catchpopped.llm

import android.content.Context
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

    override suspend fun summarize(transcript: String): String {
        if (transcript.isBlank()) throw SummaryException("전사본이 비어 있습니다.")
        return withModel { llm ->
            val prompt = Prompts.document(transcript)
            val size = tokens(llm, prompt)
            if (size + answerTokens > maxTokens) {
                throw SummaryException("전사본이 너무 깁니다. (프롬프트 ${size}토큰, 한도 ${maxTokens - answerTokens})")
            }
            generate(llm, prompt)
        }
    }

    override suspend fun merge(notes: List<Note>): MergeResult {
        if (notes.isEmpty()) throw SummaryException("합칠 전사본이 없습니다.")
        return withModel { llm ->
            // Newest first, as many as fit; the prompt lists them oldest first.
            val used = mutableListOf<Note>()
            for (note in notes.sortedByDescending { it.createdAt }) {
                val candidate = used + note
                if (tokens(llm, Prompts.merge(candidate)) + answerTokens > maxTokens) break
                used += note
            }
            if (used.isEmpty()) throw SummaryException("가장 최근 메모 하나도 한도를 넘습니다.")
            val ordered = used.sortedBy { it.createdAt }
            MergeResult(generate(llm, Prompts.merge(ordered)), ordered)
        }
    }

    /** "GPU" or "CPU": where the last document ran. */
    var backendUsed: String? = null
        private set

    private suspend fun <T> withModel(block: (LlmInference) -> T): T = withContext(Dispatchers.Default) {
        if (!model.isFile) throw SummaryException("LLM 모델 파일이 없습니다: ${model.name}")
        // GPU only for now, so a test shows whether the GPU really works instead of
        // silently running on the CPU. If it does not, switch BACKEND to CPU.
        val llm = try {
            load(BACKEND).also { backendUsed = BACKEND.name }
        } catch (e: Exception) {
            throw SummaryException("LLM 모델을 ${BACKEND.name}로 불러오지 못했습니다: ${e.message}")
        }
        try {
            block(llm)
        } catch (e: SummaryException) {
            throw e
        } catch (e: Exception) {
            throw SummaryException("문서 생성 중 오류: ${e.message}")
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
        // Whether a .task file applies the Gemma chat template itself depends on the
        // file, so it is added here. An empty answer is the usual sign of a wrong
        // template; then the plain prompt is tried once.
        var answer = llm.generateResponse(gemmaTurn(prompt)).trim()
        if (answer.isEmpty()) answer = llm.generateResponse(prompt).trim()
        if (answer.isEmpty()) throw SummaryException("모델이 빈 답을 냈습니다.")
        return ModelOutput.clean(answer)
    }

    private companion object {
        val BACKEND = LlmInference.Backend.GPU
    }

    /** Gemma 2/3 chat template for a single user turn. */
    private fun gemmaTurn(prompt: String): String =
        "<start_of_turn>user\n$prompt<end_of_turn>\n<start_of_turn>model\n"
}
