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
        return text.trim()
    }

    /**
     * Turns a folder answer such as `Folder: "Health apps".` into `Health apps`, reusing the
     * spelling of an existing folder. Returns null for an empty or "none" answer.
     */
    fun folderName(answer: String, folders: List<String>): String? {
        var name = clean(answer).lineSequence().map { it.trim() }.firstOrNull { it.isNotEmpty() }
            ?: return null
        if (name.contains(':') && name.substringBefore(':').length <= 12) name = name.substringAfter(':')
        // Letters, digits, spaces, "&" and "-" only; at most a few words.
        name = name.replace(Regex("[^\\p{L}\\p{N} &-]"), " ")
            .trim()
            .split(Regex("\\s+"))
            .take(MAX_FOLDER_WORDS)
            .joinToString(" ")
            .take(MAX_FOLDER_CHARS)
            .trim()
        if (name.isEmpty() || name.equals("none", ignoreCase = true)) return null
        return folders.firstOrNull { it.equals(name, ignoreCase = true) } ?: name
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

    private const val MAX_FOLDER_WORDS = 4
    private const val MAX_FOLDER_CHARS = 24
}
