package com.mochigalbi.catchpopped.data

import com.mochigalbi.catchpopped.llm.ModelOutput

enum class IdeaStatus { DONE, PROCESSING, FAILED }

data class Idea(
    val id: Long,
    val createdAt: Long,
    val durationMs: Long,
    val transcript: String,
    val documentMd: String? = null,
    /** Recording as captured. Null for ideas made with live dictation. */
    val audioPath: String? = null,
    /** Denoised copy of the recording, if one was made. */
    val cleanAudioPath: String? = null,
    val status: IdeaStatus = IdeaStatus.DONE,
    val error: String? = null,
    /** How the current transcript was made: engine · input audio · time taken. */
    val transcriptSource: String? = null,
    /** How the current document was made: model · time taken. Null if pasted or edited. */
    val documentSource: String? = null,
    /** For a document merged from other ideas: their ids. Empty for a single recording. */
    val sourceIds: List<Long> = emptyList(),
    /** Topic folder, set by the model or the user. Null means unsorted. */
    val folder: String? = null,
) {
    val isMerged: Boolean get() = sourceIds.isNotEmpty()

    /** Document heading if there is one, otherwise the start of the transcript. */
    val title: String
        get() {
            val heading = documentMd
                ?.let { ModelOutput.clean(it) }
                ?.lineSequence()
                ?.firstOrNull { it.startsWith("# ") }
                ?.removePrefix("# ")
                ?.let { ModelOutput.title(it) }
            if (!heading.isNullOrEmpty()) return heading
            if (isMerged) return "${sourceIds.size} ideas combined"

            val firstLine = transcript.trim().lineSequence().firstOrNull().orEmpty()
            return when {
                firstLine.isEmpty() && status == IdeaStatus.PROCESSING -> "Transcribing…"
                firstLine.isEmpty() && status == IdeaStatus.FAILED -> "Transcription failed"
                firstLine.isEmpty() -> "(empty recording)"
                firstLine.length > 30 -> firstLine.take(30) + "…"
                else -> firstLine
            }
        }
}
