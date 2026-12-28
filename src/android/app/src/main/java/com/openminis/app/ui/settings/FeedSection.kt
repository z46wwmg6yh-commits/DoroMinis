package com.openminis.app.ui.settings

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.openminis.app.R
import com.openminis.app.feed.FeedPolicy
import com.openminis.app.feed.FeedStore
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * [Doro fusion / Feed] Read-only local activity feed: the newest records this
 * app wrote on its own (lessons noted, checkpoints saved, skills recorded).
 */
@Composable
fun FeedSection() {
    val context = LocalContext.current
    var events by remember { mutableStateOf(FeedStore.load(context)) }
    var note by remember { mutableStateOf<String?>(null) }
    val fmt = remember { SimpleDateFormat("MM-dd HH:mm", Locale.getDefault()) }
    val shown = remember(events) { events.sortedByDescending { it.at }.take(40) }

    SettingsSection(
        header = stringResource(R.string.feed_section),
        footer = stringResource(R.string.feed_footer, FeedPolicy.MAX_EVENTS),
    ) {
        Column(Modifier.fillMaxWidth().padding(12.dp)) {
            if (shown.isEmpty()) {
                Text(stringResource(R.string.feed_empty), style = MaterialTheme.typography.bodyMedium)
            }
            for (e in shown) {
                Text(
                    "${fmt.format(Date(e.at))} · ${e.kind} · ${e.text}",
                    style = MaterialTheme.typography.bodySmall,
                    modifier = Modifier.padding(top = 2.dp),
                )
            }
            if (events.isNotEmpty()) {
                Row(Modifier.padding(top = 8.dp)) {
                    Button(onClick = {
                        FeedStore.clear(context)
                        events = FeedStore.load(context)
                        note = context.getString(R.string.feed_cleared)
                    }) { Text(stringResource(R.string.feed_clear)) }
                }
            }
            if (note != null) Text(note!!, modifier = Modifier.padding(top = 6.dp))
        }
    }
}
