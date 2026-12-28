package com.openminis.app.ui.settings

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.openminis.app.R
import com.openminis.app.checkpoint.CheckpointPolicy
import com.openminis.app.checkpoint.CheckpointStore
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * [Doro fusion / codemode checkpoint + undo ledger] Lists the pre-write
 * snapshots taken by file_write / file_edit / multi_edit and restores one on
 * an explicit tap.
 */
@Composable
fun CheckpointSection() {
    val context = LocalContext.current
    var items by remember { mutableStateOf(CheckpointStore.list(context)) }
    var note by remember { mutableStateOf<String?>(null) }
    val fmt = remember { SimpleDateFormat("MM-dd HH:mm:ss", Locale.getDefault()) }

    SettingsSection(
        header = stringResource(R.string.checkpoint_section),
        footer = stringResource(R.string.checkpoint_footer, CheckpointPolicy.MAX_SNAPSHOTS),
    ) {
        Column(Modifier.fillMaxWidth().padding(12.dp)) {
            if (items.isEmpty()) {
                Text(stringResource(R.string.checkpoint_empty), style = MaterialTheme.typography.bodyMedium)
            }
            for (s in items) {
                Row(
                    modifier = Modifier.fillMaxWidth().padding(top = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(Modifier.weight(1f)) {
                        Text(s.path, style = MaterialTheme.typography.bodyMedium, maxLines = 2)
                        Text(
                            "${CheckpointPolicy.sizeLabel(s.size)} · ${fmt.format(Date(s.at))}",
                            style = MaterialTheme.typography.bodySmall,
                        )
                    }
                    OutlinedButton(
                        onClick = {
                            val ok = CheckpointStore.restore(context, s.id)
                            note = context.getString(
                                if (ok) R.string.checkpoint_restored else R.string.checkpoint_restore_failed,
                                s.path,
                            )
                        },
                        modifier = Modifier.padding(start = 4.dp),
                    ) { Text(stringResource(R.string.checkpoint_restore)) }
                    OutlinedButton(
                        onClick = {
                            CheckpointStore.delete(context, s.id)
                            items = CheckpointStore.list(context)
                            note = context.getString(R.string.checkpoint_deleted)
                        },
                        modifier = Modifier.padding(start = 4.dp),
                    ) { Text(stringResource(R.string.checkpoint_delete)) }
                }
            }
            if (items.isNotEmpty()) {
                Row(Modifier.padding(top = 8.dp)) {
                    Button(onClick = {
                        CheckpointStore.clear(context)
                        items = CheckpointStore.list(context)
                        note = context.getString(R.string.checkpoint_cleared)
                    }) { Text(stringResource(R.string.checkpoint_clear)) }
                }
            }
            if (note != null) Text(note!!, modifier = Modifier.padding(top = 6.dp))
        }
    }
}
