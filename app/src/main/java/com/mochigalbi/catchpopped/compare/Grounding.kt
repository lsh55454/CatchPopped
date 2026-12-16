package com.mochigalbi.catchpopped.compare

import com.mochigalbi.catchpopped.llm.ModelOutput

/**
 * Checks each line of a generated document against the transcript it was written from, so
 * the user can see what came from their own words and what the model added.
 *
 * It compares words, not meaning: a faithful paraphrase can score low, and a line that reuses
 * the words but changes the meaning can score high. The screen says so.
 */
object Grounding {

    enum class Support {
        /** Most of the line's words are in the transcript. */
        FOUND,

        /** Some of them are. */
        PARTLY,

        /** Few or none are: likely added by the model. */
        NOT_FOUND,

        /** Under "Tackle points", where the prompt lets the model add its own view. */
        REVIEW,
    }

    /**
     * One line of the document. [section] is its `##` heading (null for the title).
     * [evidence] is the transcript sentence sharing the most words, if it shares any.
     */
    class Line(
        val section: String?,
        val text: String,
        val support: Support,
        val score: Float,
        val evidence: String?,
    )

    fun check(document: String, transcript: String): List<Line> {
        val sentences = sentences(transcript).map { it to words(it) }
        val known = sentences.flatMapTo(mutableSetOf()) { it.second }

        val lines = mutableListOf<Line>()
        var section: String? = null
        for (raw in ModelOutput.clean(document).lines()) {
            val trimmed = raw.trim()
            when {
                trimmed.isEmpty() -> continue
                trimmed.startsWith("## ") || trimmed.startsWith("### ") -> {
                    section = trimmed.trimStart('#').trim()
                    continue
                }
            }
            val isTitle = trimmed.startsWith("# ")
            val text = plain(trimmed)
            val lineWords = words(text)
            // A line with no content words ("- None") says nothing to check.
            if (lineWords.isEmpty()) continue

            val score = lineWords.count { it in known }.toFloat() / lineWords.size
            val review = !isTitle && section?.contains("tackle", ignoreCase = true) == true
            val support = when {
                review -> Support.REVIEW
                score >= FOUND_AT -> Support.FOUND
                score >= PARTLY_AT -> Support.PARTLY
                else -> Support.NOT_FOUND
            }
            val evidence = sentences
                .map { (sentence, sentenceWords) -> sentence to lineWords.count { it in sentenceWords } }
                .filter { it.second > 0 }
                .maxByOrNull { it.second }
                ?.first
                ?.let(::shorten)
            lines += Line(if (isTitle) null else section, text, support, score, evidence)
        }
        return lines
    }

    /** Line without its Markdown marks: "# ", "- ", "1. ", "**". */
    private fun plain(line: String): String =
        line.trimStart('#', ' ')
            .replace(Regex("^([-*+]|\\d+[.)])\\s+"), "")
            .replace("**", "")
            .trim()

    /**
     * Transcript sentences. Line breaks fall between Whisper windows, often mid-sentence, so
     * lines are joined first. A merged idea's transcript has a "[Dec 3, 10:00]" line before
     * each note; those end a note and are not speech.
     */
    private fun sentences(transcript: String): List<String> =
        transcript.lines()
            .map { it.trim() }
            .joinToString(" ") { if (it.startsWith("[") && it.endsWith("]")) "\n" else it }
            .split('\n')
            .flatMap { it.split(Regex("(?<=[.!?])\\s+")) }
            .map { it.trim() }
            .filter { it.isNotEmpty() }

    /** Content words, lowercased and roughly stemmed, so "apps" matches "app". */
    internal fun words(text: String): Set<String> =
        Regex("[\\p{L}\\p{N}]+(?:'[\\p{L}]+)?")
            .findAll(text.lowercase())
            .map { it.value.substringBefore('\'') }
            .filter { it !in STOP_WORDS && (it.length > 1 || it.first().isDigit()) }
            .map(::stem)
            .toSet()

    /** Crude suffix stripping; applied to both sides, so it only has to be consistent. */
    private fun stem(word: String): String = when {
        word.length > 4 && word.endsWith("ies") -> word.dropLast(3) + "y"
        word.length > 5 && word.endsWith("ing") -> word.dropLast(3)
        word.length > 4 && word.endsWith("ed") -> word.dropLast(2)
        word.length > 3 && word.endsWith("s") && !word.endsWith("ss") -> word.dropLast(1)
        else -> word
    }

    private fun shorten(sentence: String): String =
        if (sentence.length <= MAX_EVIDENCE_CHARS) sentence
        else sentence.take(MAX_EVIDENCE_CHARS).substringBeforeLast(' ') + "…"

    private const val FOUND_AT = 0.7f
    private const val PARTLY_AT = 0.4f
    private const val MAX_EVIDENCE_CHARS = 160

    private val STOP_WORDS = setOf(
        "a", "an", "the", "and", "or", "but", "if", "then", "so", "than", "that", "this", "these",
        "those", "there", "here", "it", "its", "is", "are", "was", "were", "be", "been", "being",
        "am", "do", "does", "did", "have", "has", "had", "will", "would", "can", "could", "should",
        "may", "might", "must", "shall", "to", "of", "in", "on", "at", "by", "for", "with", "from",
        "as", "into", "about", "over", "under", "up", "down", "out", "off", "not", "no", "none", "yes",
        "i", "me", "my", "we", "us", "our", "you", "your", "he", "she", "him", "her", "they",
        "them", "their", "what", "which", "who", "whom", "when", "where", "why", "how", "all",
        "any", "each", "more", "most", "some", "such", "only", "own", "same", "too", "very",
        "just", "also", "like", "um", "uh", "okay", "ok", "really", "maybe", "thing", "things",
        "something", "get", "got", "make", "use", "using", "new", "one",
    )
}
