package com.mochigalbi.catchpopped.ui.detail

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.mochigalbi.catchpopped.data.Idea
import java.text.SimpleDateFormat
import java.util.Date

/**
 * Other ideas sharing this one's hashtags, shown under the document. Each row names the
 * shared tags; tapping it opens that idea.
 */
@Composable
internal fun RelatedList(
    related: List<Pair<Idea, List<String>>>,
    formatter: SimpleDateFormat,
    onOpen: (Long) -> Unit,
) {
    if (related.isEmpty()) return
    Spacer(modifier = Modifier.height(24.dp))
    HorizontalDivider()
    Spacer(modifier = Modifier.height(12.dp))
    Text(text = "Related by hashtag", style = MaterialTheme.typography.titleSmall)
    for ((other, shared) in related) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .clickable { onOpen(other.id) }
                .padding(vertical = 10.dp),
        ) {
            Text(
                text = other.title,
                style = MaterialTheme.typography.bodyLarge,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                text = shared.joinToString(" ") { "#$it" } + " · " + formatter.format(Date(other.createdAt)),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}
