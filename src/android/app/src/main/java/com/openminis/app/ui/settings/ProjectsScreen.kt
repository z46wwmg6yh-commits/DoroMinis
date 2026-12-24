package com.openminis.app.ui.settings

import androidx.compose.foundation.layout.Column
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
    val scope = rememberCoroutineScope()
    val store = remember {
        ProjectStore(context, AppDatabase.getInstance(context).projectDao())
    }
    var projects by remember { mutableStateOf<List<ProjectEntity>>(emptyList()) }
    // [Doro fusion] Archived projects are listed separately so they can be restored.
    var archived by remember { mutableStateOf<List<ProjectEntity>>(emptyList()) }
    var creating by remember { mutableStateOf(false) }
    var name by remember { mutableStateOf("") }
    var error by remember { mutableStateOf<String?>(null) }
    var memberFor by remember { mutableStateOf<ProjectEntity?>(null) }
    var allSessions by remember { mutableStateOf<List<ChatSessionEntity>>(emptyList()) }
    val projectDao = remember { AppDatabase.getInstance(context).projectDao() }
    val chatDao = remember { AppDatabase.getInstance(context).chatDao() }

    suspend fun reload() {
        val (active, archivedList) = withContext(Dispatchers.IO) {
            store.listActive() to store.listArchived()
        }
        projects = active
        archived = archivedList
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
                projects.forEach { p ->
                    Column(Modifier.fillMaxWidth().padding(vertical = 8.dp)) {
                        Text(p.name)
                        if (!p.description.isNullOrBlank()) Text(p.description ?: "")
                        androidx.compose.foundation.layout.Row(Modifier.padding(top = 4.dp)) {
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
