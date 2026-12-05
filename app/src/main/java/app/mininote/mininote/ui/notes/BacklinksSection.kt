package app.mininote.mininote.ui.notes

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.mininote.mininote.R
import app.mininote.mininote.util.Backlink

/** Блок «Упоминания (N)»: заметки, ссылающиеся на текущую. Без упоминаний не рисуется вовсе. */
@Composable
fun BacklinksSection(backlinks: List<Backlink>, onOpen: (Long) -> Unit, modifier: Modifier = Modifier) {
    if (backlinks.isEmpty()) return
    Column(modifier = modifier.fillMaxWidth().testTag("backlinks"), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        HorizontalDivider(modifier = Modifier.padding(horizontal = 24.dp, vertical = 4.dp))
        Text(
            text = stringResource(R.string.note_backlinks_title, backlinks.size),
            style = MaterialTheme.typography.titleSmall,
            modifier = Modifier.padding(horizontal = 24.dp),
        )
        backlinks.forEach { link ->
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable { onOpen(link.localId) }
                    .padding(horizontal = 24.dp, vertical = 8.dp)
                    .testTag("backlink"),
            ) {
                Text(
                    text = link.title.ifBlank { stringResource(R.string.notes_untitled) },
                    style = MaterialTheme.typography.bodyLarge,
                    color = MaterialTheme.colorScheme.primary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                if (link.snippet.isNotBlank()) {
                    Text(
                        text = link.snippet,
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }
    }
}
