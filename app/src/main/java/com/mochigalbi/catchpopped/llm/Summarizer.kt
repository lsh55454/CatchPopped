package com.mochigalbi.catchpopped.llm

class SummaryException(message: String) : Exception(message)

/** One short transcript to be merged with others. */
data class Note(val id: Long, val createdAt: Long, val text: String)

/** [used] are the notes that fit into the model's context, oldest first. */
class MergeResult(val document: String, val used: List<Note>)

/** Turns transcripts into the one-page Markdown document. Throws [SummaryException]. */
interface Summarizer {
    suspend fun summarize(transcript: String): String

    /** Merges as many of the newest [notes] as fit into one document. */
    suspend fun merge(notes: List<Note>): MergeResult
}
