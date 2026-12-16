package com.mochigalbi.catchpopped.llm

/** Repairs common formatting slips in small-model answers before they are shown or stored. */
object ModelOutput {

    fun clean(answer: String): String {
        var text = answer.trim()

        // Small models write some or all line breaks as the two characters "\n". A document
        // never needs that literal text, so every occurrence becomes a real line break.
        if (text.contains("\\n")) {
            text = text
                .replace("\\r\\n", "\n")
                .replace("\\n", "\n")
                .replace("\\t", "  ")
                .replace("\\\"", "\"")
            if (text.length >= 2 && text.startsWith('"') && text.endsWith('"')) {
                text = text.substring(1, text.length - 1)
            }
        }

        // A ```markdown fence around the whole answer, closed or not.
        val lines = text.trim().lines()
        if (lines.firstOrNull()?.trim()?.startsWith("```") == true) {
            val body = lines.drop(1)
            text = (if (body.lastOrNull()?.trim() == "```") body.dropLast(1) else body)
                .joinToString("\n")
        }

        text = removeRepeatedLines(text)
        return text.trim()
    }

    /**
     * Small models fall into repetitive loops, producing the same line dozens of times.
     * Within each section (delimited by ## headings), keep only the first occurrence of
     * every non-empty line. If a line repeats 3+ times in a row, truncate the run to one.
     */
    private fun removeRepeatedLines(text: String): String {
        val result = StringBuilder()
        val seen = mutableSetOf<String>()
        var prevNormalized = ""
        var consecutiveCount = 0

        for (line in text.lines()) {
            val trimmed = line.trim()

            if (trimmed.startsWith("## ")) {
                seen.clear()
                prevNormalized = ""
                consecutiveCount = 0
                result.appendLine(line)
                continue
            }

            val normalized = trimmed.removePrefix("- ").removePrefix("* ").trim()
            if (normalized.isEmpty()) {
                result.appendLine(line)
                prevNormalized = ""
                consecutiveCount = 0
                continue
            }

            if (normalized == prevNormalized) {
                consecutiveCount++
                if (consecutiveCount >= MAX_CONSECUTIVE_DUPES) continue
            } else {
                consecutiveCount = 1
                prevNormalized = normalized
            }

            if (seen.add(normalized)) {
                result.appendLine(line)
            }
        }
        return result.toString().trimEnd()
    }

    private const val MAX_CONSECUTIVE_DUPES = 1

    /**
     * Turns a hashtag answer such as `Tags: #health #sleep-tracking, #App` into
     * `[health, sleep-tracking, app]`: at most [limit] tags, duplicates removed.
     * Also reads tags written without '#', separated by commas or line breaks.
     */
    fun tags(answer: String, limit: Int = MAX_TAGS): List<String> {
        var text = clean(answer)
        val firstLine = text.lineSequence().firstOrNull().orEmpty()
        if (firstLine.contains(':') && firstLine.substringBefore(':').length <= 12) {
            text = text.substringAfter(':')
        }
        val pieces = when {
            text.contains('#') -> Regex("#([^\\s#,;]+)").findAll(text).map { it.groupValues[1] }.toList()
            text.contains(Regex("[,;\\n]")) -> text.split(Regex("[,;\\n]"))
            else -> text.split(Regex("\\s+"))
        }
        return pieces.mapNotNull(::tagName).distinct().take(limit)
    }

    /**
     * One tag as stored: lowercase letters, digits and '-' (spaces become '-'), at most
     * [MAX_TAG_CHARS]. Returns null for an empty or placeholder answer such as "none".
     */
    fun tagName(raw: String): String? {
        val name = raw.lowercase()
            .replace(Regex("[\\s_]+"), "-")
            .replace(Regex("[^\\p{L}\\p{N}-]"), "")
            .replace(Regex("-{2,}"), "-")
            .trim('-')
            .take(MAX_TAG_CHARS)
            .trim('-')
        return name.takeIf { it.isNotEmpty() && it !in PLACEHOLDER_TAGS }
    }

    /** Turns a title answer such as `Title: "Noise tool".` into `Noise tool`, or null if empty. */
    fun titleText(answer: String): String? {
        var title = clean(answer).lineSequence().map { it.trim() }.firstOrNull { it.isNotEmpty() }
            ?: return null
        if (title.contains(':') && title.substringBefore(':').length <= 12) title = title.substringAfter(':')
        title = title.trim().trim('"', '\'', '*', '#', '.', '`', ' ')
            .replace(Regex("\\s+"), " ")
            .take(MAX_TITLE_CHARS)
            .trim()
        return title.ifEmpty { null }
    }

    private const val MAX_TITLE_CHARS = 60

    /** Hashtags the model writes for one note. */
    const val MAX_TAGS = 3

    private const val MAX_TAG_CHARS = 24

    /** Words a small model writes in place of a real tag. */
    private val PLACEHOLDER_TAGS = setOf("none", "tag", "tags", "hashtag", "hashtags", "word", "topic")
}
