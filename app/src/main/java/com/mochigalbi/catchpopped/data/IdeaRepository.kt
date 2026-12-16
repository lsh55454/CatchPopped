package com.mochigalbi.catchpopped.data

import android.content.Context
import com.mochigalbi.catchpopped.llm.ModelOutput
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/**
 * Stores ideas in a single JSON file inside the app's private storage.
 * Simple on purpose; to be replaced by Room once the data model settles.
 */
class IdeaRepository private constructor(private val file: File) {

    private val _ideas = MutableStateFlow(load())
    val ideas: StateFlow<List<Idea>> = _ideas.asStateFlow()

    fun find(id: Long): Idea? = _ideas.value.firstOrNull { it.id == id }

    /** Hashtags in use, most used first. */
    fun tags(): List<String> = tagCounts(_ideas.value).map { it.first }

    @Synchronized
    fun add(idea: Idea): Idea {
        commit(listOf(idea) + _ideas.value)
        return idea
    }

    @Synchronized
    fun update(idea: Idea) {
        commit(_ideas.value.map { if (it.id == idea.id) idea else it })
    }

    /** Removes the idea and its audio files. */
    @Synchronized
    fun delete(id: Long) {
        val idea = find(id)
        commit(_ideas.value.filterNot { it.id == id })
        idea?.audioPath?.let { File(it).delete() }
        idea?.cleanAudioPath?.let { File(it).delete() }
    }

    /** Removes every idea and its audio files. Model files are not touched. */
    @Synchronized
    fun deleteAll() {
        val all = _ideas.value
        commit(emptyList())
        for (idea in all) {
            idea.audioPath?.let { File(it).delete() }
            idea.cleanAudioPath?.let { File(it).delete() }
        }
    }

    private fun commit(list: List<Idea>) {
        _ideas.value = list
        save(list)
    }

    private fun load(): List<Idea> {
        if (!file.exists()) return emptyList()
        return try {
            val array = JSONArray(file.readText())
            List(array.length()) { index ->
                val item = array.getJSONObject(index)
                val status = runCatching { IdeaStatus.valueOf(item.optString("status", "DONE")) }
                    .getOrDefault(IdeaStatus.DONE)
                // Processing does not survive an app restart, so anything still marked
                // as in progress was interrupted.
                val interrupted = status == IdeaStatus.PROCESSING
                Idea(
                    id = item.getLong("id"),
                    createdAt = item.getLong("createdAt"),
                    durationMs = item.optLong("durationMs"),
                    transcript = item.optString("transcript"),
                    documentMd = item.stringOrNull("documentMd"),
                    audioPath = item.stringOrNull("audioPath"),
                    cleanAudioPath = item.stringOrNull("cleanAudioPath"),
                    status = if (interrupted) IdeaStatus.FAILED else status,
                    error = if (interrupted) "Processing was interrupted. Retry from the ⋯ menu." else item.stringOrNull("error"),
                    transcriptSource = item.stringOrNull("transcriptSource"),
                    documentSource = item.stringOrNull("documentSource"),
                    sourceIds = item.optJSONArray("sourceIds")
                        ?.let { ids -> List(ids.length()) { ids.getLong(it) } }
                        ?: emptyList(),
                    tags = loadTags(item),
                )
            }
        } catch (e: Exception) {
            // Keep the unreadable file so nothing is lost when the next save overwrites it.
            runCatching { file.copyTo(File(file.parentFile, "ideas.broken.json"), overwrite = true) }
            emptyList()
        }
    }

    private fun save(list: List<Idea>) {
        val array = JSONArray()
        for (idea in list) {
            array.put(
                JSONObject()
                    .put("id", idea.id)
                    .put("createdAt", idea.createdAt)
                    .put("durationMs", idea.durationMs)
                    .put("transcript", idea.transcript)
                    .put("documentMd", idea.documentMd ?: JSONObject.NULL)
                    .put("audioPath", idea.audioPath ?: JSONObject.NULL)
                    .put("cleanAudioPath", idea.cleanAudioPath ?: JSONObject.NULL)
                    .put("status", idea.status.name)
                    .put("error", idea.error ?: JSONObject.NULL)
                    .put("transcriptSource", idea.transcriptSource ?: JSONObject.NULL)
                    .put("documentSource", idea.documentSource ?: JSONObject.NULL)
                    .put("sourceIds", JSONArray(idea.sourceIds))
                    .put("tags", JSONArray(idea.tags))
            )
        }
        // Write to a temp file first so a crash mid-write cannot corrupt the real file.
        val temp = File(file.parentFile, file.name + ".tmp")
        temp.writeText(array.toString())
        if (!temp.renameTo(file)) {
            file.writeText(array.toString())
            temp.delete()
        }
    }

    private fun JSONObject.stringOrNull(key: String): String? =
        if (isNull(key)) null else getString(key)

    /**
     * Tags are cleaned again on load, as model output. Ideas saved before tags existed had
     * one topic folder; it becomes their tag.
     */
    private fun loadTags(item: JSONObject): List<String> {
        val saved = item.optJSONArray("tags")
            ?.let { array -> List(array.length()) { array.optString(it) } }
            ?: listOfNotNull(item.stringOrNull("folder"))
        return saved.mapNotNull { ModelOutput.tagName(it) }.distinct()
    }

    companion object {
        /** Each hashtag with the number of ideas carrying it, most used first. */
        fun tagCounts(ideas: List<Idea>): List<Pair<String, Int>> =
            ideas.flatMap { it.tags }
                .groupingBy { it }
                .eachCount()
                .entries
                .sortedWith(compareByDescending<Map.Entry<String, Int>> { it.value }.thenBy { it.key })
                .map { it.key to it.value }

        /**
         * Other ideas sharing a hashtag with [idea], each with the tags they share: most
         * shared tags first, then newest. Ideas still being processed are left out.
         */
        fun related(ideas: List<Idea>, idea: Idea, limit: Int = MAX_RELATED): List<Pair<Idea, List<String>>> =
            ideas
                .filter { it.id != idea.id && it.status != IdeaStatus.PROCESSING }
                .map { other -> other to other.tags.filter { it in idea.tags } }
                .filter { (_, shared) -> shared.isNotEmpty() }
                .sortedWith(
                    compareByDescending<Pair<Idea, List<String>>> { it.second.size }
                        .thenByDescending { it.first.createdAt }
                )
                .take(limit)

        /** Enough to browse on one screen under the document. */
        private const val MAX_RELATED = 5

        @Volatile
        private var instance: IdeaRepository? = null

        fun get(context: Context): IdeaRepository =
            instance ?: synchronized(this) {
                instance ?: IdeaRepository(
                    File(context.applicationContext.filesDir, "ideas.json")
                ).also { instance = it }
            }
    }
}
