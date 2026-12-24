package com.openminis.app.ui.settings

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.openminis.app.R
import com.openminis.app.data.db.AppDatabase
import com.openminis.app.data.db.ChatSessionEntity
import com.openminis.app.data.db.ProjectEntity
import com.openminis.app.project.ProjectStore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.flow.first

/** [Fusion] Rikka-style project list; additive Room store, no deletion of files. */
@Composable
fun ProjectsScreen(onBack: () -> Unit) {
    val context = LocalContext.current
    val clipboard = LocalClipboardManager.current
    val scope = rememberCoroutineScope()
    val store = remember {
        ProjectStore(context, AppDatabase.getInstance(context).projectDao())
    }
    var projects by remember { mutableStateOf<List<ProjectEntity>>(emptyList()) }
    // [Doro fusion] Archived projects are listed separately so they can be restored.
    var archived by remember { mutableStateOf<List<ProjectEntity>>(emptyList()) }
    // [Doro fusion] Session count per project (loaded on reload; read-only).
    var counts by remember { mutableStateOf<Map<String, Int>>(emptyMap()) }
    // [Doro fusion] Edit dialog state (name / description / project-memory switch).
    var editing by remember { mutableStateOf<ProjectEntity?>(null) }
    var editName by remember { mutableStateOf("") }
    var editDesc by remember { mutableStateOf("") }
    var editMemory by remember { mutableStateOf(true) }
    // [Doro fusion] Preview the prompt fragment a project would contribute.
    var preview by remember { mutableStateOf<Pair<String, String>?>(null) }
    var creating by remember { mutableStateOf(false) }
    var name by remember { mutableStateOf("") }
    var error by remember { mutableStateOf<String?>(null) }
    var memberFor by remember { mutableStateOf<ProjectEntity?>(null) }
    var allSessions by remember { mutableStateOf<List<ChatSessionEntity>>(emptyList()) }
    val projectDao = remember { AppDatabase.getInstance(context).projectDao() }
    val chatDao = remember { AppDatabase.getInstance(context).chatDao() }

    suspend fun reload() {
        val (active, archivedList, countMap) = withContext(Dispatchers.IO) {
            val a = store.listActive()
            val ar = store.listArchived()
            Triple(a, ar, a.associate { it.id to store.sessionsInProject(it.id).size })
        }
        projects = active
        archived = archivedList
        counts = countMap
    }
    LaunchedEffect(Unit) { reload() }

    SettingsScaffold(title = stringResource(R.string.projects_title), onBack = onBack) {
        SettingsSection(footer = stringResource(R.string.projects_footer)) {
            Column(Modifier.fillMaxWidth().padding(16.dp)) {
                Button(onClick = { creating = true; name = ""; error = null }) {
                    Text(stringResource(R.string.projects_new))
                }
                if (error != null) Text(error!!, modifier = Modifier.padding(top = 8.dp))
            }
        }
        SettingsSection(header = stringResource(R.string.projects_list)) {
            Column(Modifier.fillMaxWidth().padding(16.dp)) {
                if (projects.isEmpty()) Text(stringResource(R.string.projects_empty))
                else TextButton(onClick = {
                    clipboard.setText(AnnotatedString(projects.joinToString("\n") { it.name }))
                }) { Text(stringResource(R.string.projects_copy_all)) }
                projects.forEach { p ->
                    Column(Modifier.fillMaxWidth().padding(vertical = 8.dp)) {
                        Text(p.name)
                        if (!p.description.isNullOrBlank()) Text(p.description ?: "")
                        Text(
                            text = stringResource(R.string.projects_session_count, counts[p.id] ?: 0),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        androidx.compose.foundation.layout.Row(Modifier.padding(top = 4.dp)) {
                            TextButton(onClick = {
                                val frag = store.promptFragment(p).orEmpty()
                                preview = p.name to frag
                            }) { Text(stringResource(R.string.projects_preview_prompt)) }
                            TextButton(onClick = {
                                editing = p
                                editName = p.name
                                editDesc = p.description.orEmpty()
                                editMemory = p.memoryOn
                                error = null
                            }) { Text(stringResource(R.string.projects_edit)) }
                            TextButton(onClick = {
                                scope.launch {
                                    withContext(Dispatchers.IO) { store.archive(p.id) }
                                    reload()
                                }
                            }) { Text(stringResource(R.string.projects_archive)) }
                            TextButton(onClick = {
                                scope.launch {
                                    val res = withContext(Dispatchers.IO) { store.delete(p.id) }
                                    if (res is ProjectStore.Result.Rejected) error = res.reason
                                    reload()
                                }
                            }) { Text(stringResource(R.string.projects_delete)) }
                            TextButton(onClick = {
                                scope.launch {
                                    allSessions = withContext(Dispatchers.IO) {
                                        chatDao.observeSessions().first().filter { it.parentSessionId == null }
                                    }
                                    memberFor = p
                                }
                            }) { Text(stringResource(R.string.projects_members)) }
                        }
                        // [Doro fusion] Show the project workspace folder and
                        // let the user copy its path (read-only; creating the
                        // folder still only happens when a session runs).
                        val workspacePath = remember(p.id) {
                            runCatching { store.projectRoot(p)?.absolutePath }.getOrNull()
                        }
                        if (!workspacePath.isNullOrBlank()) {
                            val exists = remember(workspacePath) { java.io.File(workspacePath).exists() }
                            val clipboard = LocalClipboardManager.current
                            Text(
                                text = stringResource(
                                    if (exists) R.string.projects_workdir_exists else R.string.projects_workdir_missing,
                                    workspacePath,
                                ),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                            TextButton(onClick = { clipboard.setText(AnnotatedString(workspacePath)) }) {
                                Text(stringResource(R.string.projects_copy_path))
                            }
                        }
                    }
                }
            }
        }
        // [Doro fusion] Archived projects: read-only list with explicit restore
        // and delete. Nothing happens until a button is tapped.
        SettingsSection(header = stringResource(R.string.projects_archived_section)) {
            Column(Modifier.fillMaxWidth().padding(16.dp)) {
                if (archived.isEmpty()) Text(stringResource(R.string.projects_archived_empty))
                archived.forEach { p ->
                    Column(Modifier.fillMaxWidth().padding(vertical = 8.dp)) {
                        Text(p.name)
                        if (!p.description.isNullOrBlank()) Text(p.description ?: "")
                        androidx.compose.foundation.layout.Row(Modifier.padding(top = 4.dp)) {
                            TextButton(onClick = {
                                scope.launch {
                                    withContext(Dispatchers.IO) { store.unarchive(p.id) }
                                    reload()
                                }
                            }) { Text(stringResource(R.string.projects_restore)) }
                            TextButton(onClick = {
                                scope.launch {
                                    val res = withContext(Dispatchers.IO) { store.delete(p.id) }
                                    if (res is ProjectStore.Result.Rejected) error = res.reason
                                    reload()
                                }
                            }) { Text(stringResource(R.string.projects_delete)) }
                        }
                    }
                }
            }
        }
    }

    preview?.let { (title, frag) ->
        AlertDialog(
            onDismissRequest = { preview = null },
            title = { Text(stringResource(R.string.projects_preview_prompt_title, title)) },
            text = {
                SelectionContainer {
                    Text(
                        frag.ifBlank { stringResource(R.string.projects_preview_prompt_empty) },
                        style = MaterialTheme.typography.bodySmall,
                    )
                }
            },
            confirmButton = {
                TextButton(onClick = { preview = null }) { Text(stringResource(R.string.projects_cancel)) }
            },
        )
    }

    editing?.let { proj ->
        AlertDialog(
            onDismissRequest = { editing = null },
            title = { Text(stringResource(R.string.projects_edit_title)) },
            text = {
                Column {
                    OutlinedTextField(
                        value = editName,
                        onValueChange = { editName = it; error = null },
                        label = { Text(stringResource(R.string.projects_name)) },
                        singleLine = true,
                    )
                    OutlinedTextField(
                        value = editDesc,
                        onValueChange = { editDesc = it },
                        label = { Text(stringResource(R.string.projects_field_desc)) },
                        modifier = Modifier.padding(top = 8.dp),
                    )
                    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(top = 8.dp)) {
                        Text(
                            stringResource(R.string.projects_memory_switch),
                            modifier = Modifier.weight(1f),
                        )
                        Switch(checked = editMemory, onCheckedChange = { editMemory = it })
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    val target = proj
                    val nm = editName
                    val ds = editDesc
                    val mem = editMemory
                    scope.launch {
                        val res = withContext(Dispatchers.IO) {
                            store.update(
                                target.id,
                                ProjectStore.Draft(
                                    name = nm,
                                    description = ds.ifBlank { null },
                                    defaultModelBinding = target.defaultModelBinding,
                                    memoryEnabled = mem,
                                    skillsAllowJson = target.skillsAllowJson,
                                ),
                            )
                        }
                        if (res is ProjectStore.Result.Rejected) error = res.reason
                        editing = null
                        reload()
                    }
                }) { Text(stringResource(R.string.projects_save)) }
            },
            dismissButton = {
                TextButton(onClick = { editing = null }) { Text(stringResource(R.string.projects_cancel)) }
            },
        )
    }

    memberFor?.let { project ->
        val boundIds = remember(project.id, allSessions) {
            allSessions.filter { it.projectId == project.id }.map { it.id }.toSet()
        }
        AlertDialog(
            onDismissRequest = { memberFor = null },
            title = { Text(stringResource(R.string.projects_members_title, project.name)) },
            text = {
                Column(Modifier.fillMaxWidth()) {
                    if (allSessions.isEmpty()) Text(stringResource(R.string.projects_no_sessions))
                    allSessions.take(40).forEach { sess ->
                        val bound = sess.id in boundIds
                        androidx.compose.foundation.layout.Row(Modifier.fillMaxWidth().padding(vertical = 4.dp)) {
                            Text(
                                text = (sess.title ?: sess.id).take(24),
                                modifier = Modifier.weight(1f),
                            )
                            TextButton(onClick = {
                                scope.launch {
                                    val res = withContext(Dispatchers.IO) {
                                        store.bindSession(sess.id, if (bound) null else project.id)
                                    }
                                    if (res is ProjectStore.Result.Rejected) error = res.reason
                                    allSessions = withContext(Dispatchers.IO) {
                                        chatDao.observeSessions().first().filter { it.parentSessionId == null }
                                    }
                                }
                            }) { Text(stringResource(if (bound) R.string.projects_unbind else R.string.projects_bind)) }
                        }
                    }
                }
            },
            confirmButton = { TextButton(onClick = { memberFor = null }) { Text(stringResource(R.string.free_lane_cancel)) } },
        )
    }

    if (creating) {
        AlertDialog(
            onDismissRequest = { creating = false },
            title = { Text(stringResource(R.string.projects_new)) },
            text = {
                OutlinedTextField(value = name, onValueChange = { name = it; error = null },
                    singleLine = true, label = { Text(stringResource(R.string.projects_name)) })
            },
            confirmButton = {
                TextButton(onClick = {
                    scope.launch {
                        val res = withContext(Dispatchers.IO) { store.create(ProjectStore.Draft(name)) }
                        if (res is ProjectStore.Result.Ok) {
                            creating = false
                            reload()
                        } else if (res is ProjectStore.Result.Rejected) {
                            error = res.reason
                        }
                    }
                }) { Text(stringResource(R.string.projects_create)) }
            },
            dismissButton = { TextButton(onClick = { creating = false }) { Text(stringResource(R.string.free_lane_cancel)) } },
        )
    }
}
