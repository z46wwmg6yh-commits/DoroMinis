package com.openminis.app.ui.settings

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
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
import com.openminis.app.lore.LorebookPolicy
import com.openminis.app.lore.LorebookStore

/**
 * [Doro fusion / Ultra world book] Settings section: local lorebook entries.
 * Everything is local; the only thing that ever leaves the device is the
 * matched entry text as part of the normal system prompt.
 */
@Composable
fun LorebookSection() {
    val context = LocalContext.current
    var entries by remember { mutableStateOf(LorebookStore.load(context)) }
    var note by remember { mutableStateOf<String?>(null) }
    var showEditor by remember { mutableStateOf(false) }
    var editingId by remember { mutableStateOf<String?>(null) }
    var name by remember { mutableStateOf("") }
    var keysRaw by remember { mutableStateOf("") }
    var content by remember { mutableStateOf("") }
    var constant by remember { mutableStateOf(false) }
    var caseSensitive by remember { mutableStateOf(false) }
    var editorError by remember { mutableStateOf<String?>(null) }

    fun openEditor(e: LorebookPolicy.Entry?) {
        editingId = e?.id
        name = e?.name.orEmpty()
        keysRaw = e?.keys?.joinToString("，").orEmpty()
        content = e?.content.orEmpty()
        constant = e?.constant ?: false
        caseSensitive = e?.caseSensitive ?: false
        editorError = null
        showEditor = true
    }

    fun reload() {
        entries = LorebookStore.load(context)
    }

    SettingsSection(
        header = stringResource(R.string.lore_section),
        footer = stringResource(R.string.lore_footer),
    ) {
        Column(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 8.dp)) {
            if (entries.isEmpty()) {
                Text(
                    text = stringResource(R.string.lore_empty),
                    style = MaterialTheme.typography.bodyMedium,
                )
            }
            for (e in entries) {
                Row(
                    modifier = Modifier.fillMaxWidth().padding(top = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(Modifier.weight(1f)) {
                        Text(e.name, style = MaterialTheme.typography.titleSmall)
                        val bits = ArrayList<String>()
                        if (e.constant) bits.add(stringResource(R.string.lore_meta_constant))
                        if (e.keys.isNotEmpty()) {
                            bits.add(stringResource(R.string.lore_meta_keys, e.keys.joinToString("，")))
                        }
                        bits.add(
                            stringResource(
                                if (e.enabled) R.string.lore_meta_on else R.string.lore_meta_off,
                            ),
                        )
                        Text(bits.joinToString(" · "), style = MaterialTheme.typography.bodySmall)
                    }
                    OutlinedButton(
                        onClick = {
                            LorebookStore.setEnabled(context, e.id, !e.enabled)
                            reload()
                        },
                        modifier = Modifier.padding(start = 4.dp),
                    ) {
                        Text(
                            stringResource(
                                if (e.enabled) R.string.lore_disable else R.string.lore_enable,
                            ),
                        )
                    }
                    OutlinedButton(
                        onClick = { openEditor(e) },
                        modifier = Modifier.padding(start = 4.dp),
                    ) { Text(stringResource(R.string.lore_edit)) }
                    OutlinedButton(
                        onClick = {
                            LorebookStore.delete(context, e.id)
                            reload()
                            note = context.getString(R.string.lore_deleted)
                        },
                        modifier = Modifier.padding(start = 4.dp),
                    ) { Text(stringResource(R.string.lore_delete)) }
                }
            }
            Row(Modifier.padding(top = 8.dp)) {
                Button(onClick = { openEditor(null) }) {
                    Text(stringResource(R.string.lore_add))
                }
            }
            if (note != null) {
                Text(note!!, modifier = Modifier.padding(top = 6.dp))
            }
        }
    }

    if (showEditor) {
        AlertDialog(
            onDismissRequest = { showEditor = false },
            title = {
                Text(
                    stringResource(
                        if (editingId == null) R.string.lore_add else R.string.lore_edit,
                    ),
                )
            },
            text = {
                Column(
                    Modifier.fillMaxWidth().heightIn(max = 420.dp)
                        .verticalScroll(rememberScrollState()),
                ) {
                    OutlinedTextField(
                        value = name,
                        onValueChange = { name = it },
                        singleLine = true,
                        label = { Text(stringResource(R.string.lore_name_label)) },
                        modifier = Modifier.fillMaxWidth(),
                    )
                    OutlinedTextField(
                        value = keysRaw,
                        onValueChange = { keysRaw = it },
                        label = { Text(stringResource(R.string.lore_keys_label)) },
                        modifier = Modifier.fillMaxWidth().padding(top = 6.dp),
                    )
                    OutlinedTextField(
                        value = content,
                        onValueChange = { content = it },
                        label = { Text(stringResource(R.string.lore_content_label)) },
                        modifier = Modifier.fillMaxWidth().padding(top = 6.dp),
                    )
                    Row(
                        modifier = Modifier.fillMaxWidth().padding(top = 6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        OutlinedButton(
                            onClick = { constant = !constant },
                            modifier = Modifier.weight(1f),
                        ) {
                            Text(
                                (if (constant) "✔ " else "") +
                                    stringResource(R.string.lore_constant),
                            )
                        }
                    }
                    Row(
                        modifier = Modifier.fillMaxWidth().padding(top = 6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        OutlinedButton(
                            onClick = { caseSensitive = !caseSensitive },
                            modifier = Modifier.weight(1f),
                        ) {
                            Text(
                                (if (caseSensitive) "✔ " else "") +
                                    stringResource(R.string.lore_case),
                            )
                        }
                    }
                    if (editorError != null) {
                        Text(
                            editorError!!,
                            color = MaterialTheme.colorScheme.error,
                            modifier = Modifier.padding(top = 6.dp),
                        )
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    val entry = LorebookPolicy.Entry(
                        id = editingId ?: LorebookStore.newId(),
                        name = name,
                        keys = LorebookPolicy.parseKeys(keysRaw),
                        content = content,
                        enabled = true,
                        constant = constant,
                        caseSensitive = caseSensitive,
                    )
                    if (LorebookPolicy.sanitizeEntry(entry) == null) {
                        editorError = context.getString(R.string.lore_invalid)
                        return@TextButton
                    }
                    LorebookStore.upsert(context, entry)
                    reload()
                    note = context.getString(R.string.lore_saved)
                    showEditor = false
                }) { Text(stringResource(R.string.lore_save)) }
            },
            dismissButton = {
                TextButton(onClick = { showEditor = false }) {
                    Text(stringResource(R.string.lore_cancel))
                }
            },
        )
    }
}
