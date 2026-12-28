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
import com.openminis.app.evolve.SelfEvolvePolicy
import com.openminis.app.evolve.SelfEvolveStore

/**
 * [Doro fusion / Ultra self-evolution] Settings section listing the notes the
 * assistant recorded through `self_evolve` (delete / clear).
 */
@Composable
fun SelfEvolveSection() {
    val context = LocalContext.current
    var notes by remember { mutableStateOf(SelfEvolveStore.load(context)) }
    var note by remember { mutableStateOf<String?>(null) }

    SettingsSection(
        header = stringResource(R.string.selfevolve_section),
        footer = stringResource(
            R.string.selfevolve_footer,
            SelfEvolvePolicy.MAX_NOTES,
            SelfEvolvePolicy.MAX_CHARS,
        ),
    ) {
        Column(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 8.dp)) {
            if (notes.isEmpty()) {
                Text(stringResource(R.string.selfevolve_empty), style = MaterialTheme.typography.bodyMedium)
            }
            for (n in notes) {
                Row(
                    modifier = Modifier.fillMaxWidth().padding(top = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(n.text, modifier = Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
                    OutlinedButton(
                        onClick = {
                            SelfEvolveStore.remove(context, n.id)
                            notes = SelfEvolveStore.load(context)
                            note = context.getString(R.string.selfevolve_deleted)
                        },
                        modifier = Modifier.padding(start = 4.dp),
                    ) { Text(stringResource(R.string.selfevolve_delete)) }
                }
            }
            if (notes.isNotEmpty()) {
                Row(Modifier.padding(top = 8.dp)) {
                    Button(onClick = {
                        SelfEvolveStore.clear(context)
                        notes = SelfEvolveStore.load(context)
                        note = context.getString(R.string.selfevolve_cleared)
                    }) { Text(stringResource(R.string.selfevolve_clear)) }
                }
            }
            if (note != null) {
                Text(note!!, modifier = Modifier.padding(top = 6.dp))
            }
        }
    }
}
