package com.mochigalbi.catchpopped.llm

/** Repairs common formatting slips in small-model answers before they are shown or stored. */
object ModelOutput {

    fun clean(answer: String): String {
        var text = answer.trim()

        // Some answers come out as an escaped string: "\n" written as two characters.
        val escaped = Regex("""\\n""").findAll(text).count()
        if (escaped > 0 && escaped >= text.count { it == '\n' }) {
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

    /** Document title without a copied placeholder: `# (title) Noise tool` → `Noise tool`. */
    fun title(heading: String): String =
        heading.replace(Regex("^\\s*(\\(title\\)|title\\s*:)\\s*", RegexOption.IGNORE_CASE), "").trim()

    private const val MAX_FOLDER_WORDS = 4
    private const val MAX_FOLDER_CHARS = 24
}
