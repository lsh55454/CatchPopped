package com.mochigalbi.catchpopped.ui.detail

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.mochigalbi.catchpopped.compare.Grounding
import com.mochigalbi.catchpopped.compare.Grounding.Support
import com.mochigalbi.catchpopped.data.Idea

/**
 * Each document line next to the transcript sentence it came from, marked by how many of
 * its words the user actually said. Answers "did the model change what I meant?".
 */
@Composable
internal fun CompareBody(idea: Idea) {
    val document = idea.documentMd
    if (document == null || idea.transcript.isBlank()) {
        Hint("Needs both a transcript and a document.")
        return
    }
    val lines = remember(document, idea.transcript) { Grounding.check(document, idea.transcript) }
    if (lines.isEmpty()) {
        Hint("Nothing to compare.")
        return
    }

    val counts = lines.groupingBy { it.support }.eachCount()
    val checked = lines.count { it.support != Support.REVIEW }
    Text(
        text = "${counts[Support.FOUND] ?: 0} of $checked lines in your words · " +
            "${counts[Support.PARTLY] ?: 0} partly · ${counts[Support.NOT_FOUND] ?: 0} not found",
        style = MaterialTheme.typography.titleSmall,
    )
    Spacer(modifier = Modifier.height(4.dp))
    Text(
        text = "Matched by shared words, not by meaning. A rephrased line can show as not found.",
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
    )

    var section: String? = null
    for ((index, line) in lines.withIndex()) {
        if (index == 0 || line.section != section) {
            section = line.section
            Spacer(modifier = Modifier.height(16.dp))
            Text(
                text = line.section ?: "Title",
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.SemiBold,
                color = MaterialTheme.colorScheme.primary,
            )
        }
        Spacer(modifier = Modifier.height(8.dp))
        CompareLine(line)
    }
}

@Composable
private fun CompareLine(line: Grounding.Line) {
    val color = supportColor(line.support)
    Row(modifier = Modifier.fillMaxWidth().height(IntrinsicSize.Min)) {
        Box(
            modifier = Modifier
                .width(4.dp)
                .fillMaxHeight()
                .background(color),
        )
        Column(modifier = Modifier.padding(start = 10.dp)) {
            Text(text = line.text, style = MaterialTheme.typography.bodyLarge)
            Text(
                text = supportLabel(line),
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            val evidence = line.evidence
            if (evidence != null && line.support != Support.NOT_FOUND) {
                Text(
                    text = "“$evidence”",
                    style = MaterialTheme.typography.bodySmall,
                    fontStyle = FontStyle.Italic,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}

private fun supportLabel(line: Grounding.Line): String {
    val percent = (line.score * 100).toInt()
    return when (line.support) {
        Support.FOUND -> "In your words ($percent% of words)"
        Support.PARTLY -> "Partly in your words ($percent%)"
        Support.NOT_FOUND -> "Not in the transcript ($percent%): added by the model?"
        Support.REVIEW -> "The model's own review; it may add points you did not say"
    }
}

@Composable
private fun supportColor(support: Support): Color = when (support) {
    Support.FOUND -> Color(0xFF2E7D32)
    Support.PARTLY -> Color(0xFFF9A825)
    Support.NOT_FOUND -> MaterialTheme.colorScheme.error
    Support.REVIEW -> MaterialTheme.colorScheme.outline
}
