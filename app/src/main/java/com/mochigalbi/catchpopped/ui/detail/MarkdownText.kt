package com.mochigalbi.catchpopped.ui.detail

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import com.mochigalbi.catchpopped.llm.ModelOutput

/**
 * Renders the small Markdown subset the document prompt asks for: `##` headings,
 * `-`/`*` bullets (indented ones nested), paragraphs and **bold**. The first `#` line is
 * the title and is skipped because the screen already shows it.
 */
@Composable
fun MarkdownText(markdown: String, modifier: Modifier = Modifier) {
    // Also repairs documents stored before the cleanup existed.
    val lines = remember(markdown) { ModelOutput.clean(markdown).lines() }
    Column(modifier = modifier) {
        var first = true
        var titleSkipped = false
        for (raw in lines) {
            val line = raw.trimEnd()
            val trimmed = line.trimStart()
            when {
                trimmed.isEmpty() -> continue
                // Only the first "# " line is the title (shown above); later ones are headings.
                trimmed.startsWith("# ") && !titleSkipped -> {
                    titleSkipped = true
                    continue
                }
                trimmed.startsWith("#") -> {
                    if (!first) Spacer(modifier = Modifier.height(16.dp))
                    Text(
                        text = inline(trimmed.trimStart('#').trim()),
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.primary,
                    )
                    Spacer(modifier = Modifier.height(4.dp))
                }
                trimmed.startsWith("- ") || trimmed.startsWith("* ") -> {
                    val depth = (line.length - trimmed.length) / 2
                    Row(modifier = Modifier.padding(start = (depth * 16).dp, bottom = 2.dp)) {
                        Text(text = "•", modifier = Modifier.width(16.dp))
                        Text(text = inline(trimmed.drop(2).trim()), style = MaterialTheme.typography.bodyLarge)
                    }
                }
                else -> Text(
                    text = inline(trimmed),
                    style = MaterialTheme.typography.bodyLarge,
                    modifier = Modifier.padding(bottom = 2.dp),
                )
            }
            first = false
        }
    }
}

/** Applies **bold**; leaves the text as is when the markers are unbalanced. */
private fun inline(text: String): AnnotatedString {
    val parts = text.split("**")
    if (parts.size % 2 == 0) return AnnotatedString(text)
    return buildAnnotatedString {
        parts.forEachIndexed { index, part ->
            if (index % 2 == 1) {
                withStyle(SpanStyle(fontWeight = FontWeight.Bold)) { append(part) }
            } else {
                append(part)
            }
        }
    }
}
