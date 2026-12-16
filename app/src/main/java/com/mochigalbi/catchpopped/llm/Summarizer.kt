package com.mochigalbi.catchpopped.llm

class SummaryException(message: String) : Exception(message)

/** One short transcript to be merged with others. */
data class Note(val id: Long, val createdAt: Long, val text: String)

/** [used] are the notes that fit into the model's context, oldest first. */
class MergeResult(val document: String, val used: List<Note>)

/** [tags] is empty when no tags were asked for or the model gave no usable ones. */
class Summary(val document: String, val tags: List<String>)

/** Turns transcripts into the one-page Markdown document. Throws [SummaryException]. */
interface Summarizer {
    /** Also writes hashtags, reusing [tagsInUse] where they fit, unless [tagsInUse] is null. */
    suspend fun summarize(transcript: String, tagsInUse: List<String>?): Summary

    /** Merges as many of the newest [notes] as fit into one document. */
    suspend fun merge(notes: List<Note>): MergeResult

    /**
     * Writes hashtags for each note, reusing [tagsInUse] and tags made along the way.
     * [onProgress] gets the notes done and the total, before the first and after each one.
     */
    suspend fun tagAll(
        notes: List<Note>,
        tagsInUse: List<String>,
        onProgress: (done: Int, total: Int) -> Unit = { _, _ -> },
    ): Map<Long, List<String>>
}
