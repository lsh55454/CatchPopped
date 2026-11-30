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
}
