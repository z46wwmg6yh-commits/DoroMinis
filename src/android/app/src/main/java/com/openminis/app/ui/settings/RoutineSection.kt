package com.openminis.app.ui.settings

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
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
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.unit.dp
import com.openminis.app.R
import com.openminis.app.routine.RoutinePolicy
import com.openminis.app.routine.RoutineStore

/**
 * [Doro fusion / Routines] Settings section: local routine prompt templates
 * (name + prompt), copy to clipboard or delete. Nothing schedules or sends.
 */
@Composable
fun RoutineSection() {
    val context = LocalContext.current
    val clipboard = LocalClipboardManager.current
    var list by remember { mutableStateOf(RoutineStore.load(context)) }
    var note by remember { mutableStateOf<String?>(null) }
    var creating by remember { mutableStateOf(false) }
    var name by remember { mutableStateOf("") }
    var prompt by remember { mutableStateOf("") }
    var error by remember { mutableStateOf<String?>(null) }

    SettingsSection(
        header = stringResource(R.string.routine_section),
        footer = stringResource(R.string.routine_footer, RoutinePolicy.MAX_ROUTINES),
    ) {
        Column(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 8.dp)) {
            if (list.isEmpty()) {
                Text(stringResource(R.string.routine_empty), style = MaterialTheme.typography.bodyMedium)
            }
            for (r in list) {
                Row(
                    modifier = Modifier.fillMaxWidth().padding(top = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(Modifier.weight(1f)) {
                        Text(r.name, style = MaterialTheme.typography.titleSmall)
                        Text(
                            r.prompt.lines().firstOrNull().orEmpty().take(80),
                            style = MaterialTheme.typography.bodySmall,
                        )
                    }
                    OutlinedButton(
                        onClick = {
                            clipboard.setText(AnnotatedString(r.prompt))
                            note = context.getString(R.string.routine_copied)
                        },
                        modifier = Modifier.padding(start = 4.dp),
                    ) { Text(stringResource(R.string.routine_copy)) }
                    OutlinedButton(
                        onClick = {
                            RoutineStore.remove(context, r.id)
                            list = RoutineStore.load(context)
                            note = context.getString(R.string.routine_deleted)
                        },
                        modifier = Modifier.padding(start = 4.dp),
                    ) { Text(stringResource(R.string.routine_delete)) }
                }
            }
            Row(Modifier.padding(top = 8.dp)) {
                Button(onClick = {
                    name = ""; prompt = ""; error = null; creating = true
                }) { Text(stringResource(R.string.routine_add)) }
            }
            if (note != null) Text(note!!, modifier = Modifier.padding(top = 6.dp))
        }
    }

    if (creating) {
        AlertDialog(
            onDismissRequest = { creating = false },
            title = { Text(stringResource(R.string.routine_add)) },
            text = {
                Column(Modifier.fillMaxWidth().heightIn(max = 420.dp)) {
                    OutlinedTextField(
                        value = name,
                        onValueChange = { name = it.take(RoutinePolicy.MAX_NAME) },
                        singleLine = true,
                        label = { Text(stringResource(R.string.routine_name)) },
                        modifier = Modifier.fillMaxWidth(),
                    )
                    OutlinedTextField(
                        value = prompt,
                        onValueChange = { prompt = it.take(RoutinePolicy.MAX_PROMPT) },
                        label = { Text(stringResource(R.string.routine_prompt)) },
                        modifier = Modifier.fillMaxWidth().padding(top = 6.dp).heightIn(min = 120.dp),
                    )
                    if (error != null) {
                        Text(error!!, color = MaterialTheme.colorScheme.error, modifier = Modifier.padding(top = 6.dp))
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    if (RoutinePolicy.cleanPrompt(prompt).isEmpty()) {
                        error = context.getString(R.string.routine_invalid)
                        return@TextButton
                    }
                    RoutineStore.add(context, name, prompt)
                    list = RoutineStore.load(context)
                    creating = false
                    note = context.getString(R.string.routine_saved)
                }) { Text(stringResource(R.string.routine_save)) }
            },
            dismissButton = {
                TextButton(onClick = { creating = false }) { Text(stringResource(R.string.routine_cancel)) }
            },
        )
    }
}
