package com.mochigalbi.catchpopped.data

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
    /** Hashtags without the '#', set by the model or the user. Empty means not tagged yet. */
    val tags: List<String> = emptyList(),
) {
    val isMerged: Boolean get() = sourceIds.isNotEmpty()

    /** The title line the app puts first in a document, otherwise the start of the transcript. */
    val title: String
        get() {
            val heading = documentMd
                ?.lineSequence()
                ?.firstOrNull()
                ?.takeIf { it.startsWith("# ") }
                ?.removePrefix("# ")
                ?.trim()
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
