package com.mochigalbi.catchpopped.llm

class SummaryException(message: String) : Exception(message)

/** One short transcript to be merged with others. */
data class Note(val id: Long, val createdAt: Long, val text: String)

/** [used] are the notes that fit into the model's context, oldest first. */
class MergeResult(val document: String, val used: List<Note>)

/** [folder] is null when no folder was asked for or the model gave no usable name. */
class Summary(val document: String, val folder: String?)

/** Turns transcripts into the one-page Markdown document. Throws [SummaryException]. */
interface Summarizer {
    /** Also picks a folder from [folders] (or a new one) unless [folders] is null. */
    suspend fun summarize(transcript: String, folders: List<String>?): Summary

    /** Merges as many of the newest [notes] as fit into one document. */
    suspend fun merge(notes: List<Note>): MergeResult

    /** Picks a folder for each note, reusing [folders] and names made along the way. */
    suspend fun classify(notes: List<Note>, folders: List<String>): Map<Long, String>
}
