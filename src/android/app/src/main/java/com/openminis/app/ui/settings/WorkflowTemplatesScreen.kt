package com.openminis.app.ui.settings

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.openminis.app.R
import com.openminis.app.data.db.AppDatabase
import com.openminis.app.data.db.WorkflowTemplateEntity
import com.openminis.app.workflow.WorkflowModel
import com.openminis.app.workflow.WorkflowTemplateStore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** [Fusion] Rikka-style workflow template manager (definitions only; no auto-run). */
@Composable
fun WorkflowTemplatesScreen(onBack: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val store = remember {
        WorkflowTemplateStore(context, AppDatabase.getInstance(context).workflowDao())
    }
    var templates by remember { mutableStateOf<List<WorkflowTemplateEntity>>(emptyList()) }
    var creating by remember { mutableStateOf(false) }
    var name by remember { mutableStateOf("") }
    var description by remember { mutableStateOf("") }
    var query by remember { mutableStateOf("") }
    var error by remember { mutableStateOf<String?>(null) }

    suspend fun reload() {
        templates = withContext(Dispatchers.IO) { store.list() }
    }
    LaunchedEffect(Unit) { reload() }

    SettingsScaffold(title = stringResource(R.string.workflows_title), onBack = onBack) {
        SettingsSection(footer = stringResource(R.string.workflows_footer)) {
            Column(Modifier.fillMaxWidth().padding(16.dp)) {
                Button(onClick = { creating = true; name = ""; description = ""; query = ""; error = null }) {
                    Text(stringResource(R.string.workflows_new))
                }
                if (error != null) Text(error!!, modifier = Modifier.padding(top = 8.dp))
            }
        }
        SettingsSection(header = stringResource(R.string.workflows_list)) {
            Column(Modifier.fillMaxWidth().padding(16.dp)) {
                if (templates.isEmpty()) Text(stringResource(R.string.workflows_empty))
                templates.forEach { t ->
                    Column(Modifier.fillMaxWidth().padding(vertical = 8.dp)) {
                        Text(t.name)
                        if (!t.description.isNullOrBlank()) Text(t.description ?: "")
                        Text(stringResource(R.string.workflows_version, t.currentVersion))
                        Row(Modifier.padding(top = 4.dp)) {
                            TextButton(onClick = {
                                scope.launch {
                                    val res = withContext(Dispatchers.IO) { store.delete(t.id) }
                                    if (res is WorkflowTemplateStore.Result.Rejected) error = res.reason
                                    reload()
                                }
                            }) { Text(stringResource(R.string.projects_delete)) }
                        }
                    }
                }
            }
        }
    }

    if (creating) {
        AlertDialog(
            onDismissRequest = { creating = false },
            title = { Text(stringResource(R.string.workflows_new)) },
            text = {
                Column {
                    OutlinedTextField(value = name, onValueChange = { name = it; error = null },
                        singleLine = true, label = { Text(stringResource(R.string.projects_name)) },
                        modifier = Modifier.fillMaxWidth())
                    OutlinedTextField(value = description, onValueChange = { description = it },
                        singleLine = true, label = { Text(stringResource(R.string.workflows_description)) },
                        modifier = Modifier.fillMaxWidth().padding(top = 8.dp))
                    OutlinedTextField(value = query, onValueChange = { query = it; error = null },
                        label = { Text(stringResource(R.string.workflows_step_query)) },
                        modifier = Modifier.fillMaxWidth().padding(top = 8.dp))
                    if (error != null) Text(error!!, modifier = Modifier.padding(top = 8.dp))
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    val definition = WorkflowModel.Definition(
                        steps = listOf(
                            WorkflowModel.Step(
                                id = "step-1",
                                title = context.getString(R.string.workflows_step_title),
                                queryTemplate = query.trim(),
                            ),
                        ),
                    )
                    scope.launch {
                        val res = withContext(Dispatchers.IO) {
                            store.create(name.trim(), description.trim().ifBlank { null }, definition)
                        }
                        when (res) {
                            is WorkflowTemplateStore.Result.Ok -> { creating = false; reload() }
                            is WorkflowTemplateStore.Result.Rejected -> error = res.reason
                        }
                    }
                }) { Text(stringResource(R.string.projects_create)) }
            },
            dismissButton = { TextButton(onClick = { creating = false }) { Text(stringResource(R.string.free_lane_cancel)) } },
        )
    }
}
