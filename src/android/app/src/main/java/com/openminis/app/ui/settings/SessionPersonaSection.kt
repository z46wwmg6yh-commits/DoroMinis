package com.openminis.app.ui.settings

import androidx.compose.foundation.clickable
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
import androidx.compose.runtime.LaunchedEffect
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
import com.openminis.app.persona.SessionPersonaPolicy
import com.openminis.app.persona.SessionPersonaStore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * [Doro fusion / session persona override] Settings section: per-session
 * persona text. Local prefs only; the text is appended to that session's
 * system prompt and never touches SOUL.md.
 */
@Composable
fun SessionPersonaSection() {
    val context = LocalContext.current
    var overrides by remember { mutableStateOf(SessionPersonaStore.all(context)) }
    var sessions by remember { mutableStateOf<List<Pair<String, String>>>(emptyList()) }
    var note by remember { mutableStateOf<String?>(null) }
    var picking by remember { mutableStateOf(false) }
    var editingId by remember { mutableStateOf<String?>(null) }
    var draft by remember { mutableStateOf("") }

    LaunchedEffect(Unit) {
        val list = runCatching {
            withContext(Dispatchers.IO) {
                com.openminis.app.data.db.AppDatabase.getInstance(context).chatDao()
                    .listRecentMovableSessions("", 60)
            }
        }.getOrDefault(emptyList())
        sessions = list.map { s ->
            val t = s.title?.trim().orEmpty()
            s.id to t.ifEmpty { context.getString(R.string.session_persona_untitled) }
        }
    }

    fun titleOf(id: String): String =
        sessions.firstOrNull { it.first == id }?.second
            ?: context.getString(R.string.session_persona_other_session)

    fun reload() {
        overrides = SessionPersonaStore.all(context)
    }

    SettingsSection(
        header = stringResource(R.string.session_persona_section),
        footer = stringResource(R.string.session_persona_footer),
    ) {
        Column(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 8.dp)) {
            if (overrides.isEmpty()) {
                Text(
                    stringResource(R.string.session_persona_empty),
                    style = MaterialTheme.typography.bodyMedium,
                )
            }
            for ((sid, text) in overrides) {
                Row(
                    modifier = Modifier.fillMaxWidth().padding(top = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(Modifier.weight(1f)) {
                        Text(titleOf(sid), style = MaterialTheme.typography.titleSmall)
                        Text(
                            text.lines().firstOrNull().orEmpty().take(60),
                            style = MaterialTheme.typography.bodySmall,
                        )
                    }
                    OutlinedButton(
                        onClick = {
                            editingId = sid
                            draft = text
                        },
                        modifier = Modifier.padding(start = 4.dp),
                    ) { Text(stringResource(R.string.session_persona_edit)) }
                    OutlinedButton(
                        onClick = {
                            SessionPersonaStore.remove(context, sid)
                            reload()
                            note = context.getString(R.string.session_persona_cleared)
                        },
                        modifier = Modifier.padding(start = 4.dp),
                    ) { Text(stringResource(R.string.session_persona_clear)) }
                }
            }
            Row(Modifier.padding(top = 8.dp)) {
                Button(onClick = { picking = true }) {
                    Text(stringResource(R.string.session_persona_pick))
                }
            }
            if (note != null) {
                Text(note!!, modifier = Modifier.padding(top = 6.dp))
            }
        }
    }

    if (picking) {
        AlertDialog(
            onDismissRequest = { picking = false },
            title = { Text(stringResource(R.string.session_persona_pick_title)) },
            text = {
                Column(
                    Modifier.fillMaxWidth().heightIn(max = 420.dp)
                        .verticalScroll(rememberScrollState()),
                ) {
                    if (sessions.isEmpty()) {
                        Text(stringResource(R.string.session_persona_no_sessions))
                    }
                    for ((sid, title) in sessions) {
                        Text(
                            text = title,
                            style = MaterialTheme.typography.bodyMedium,
                            modifier = Modifier.fillMaxWidth()
                                .clickable {
                                    picking = false
                                    editingId = sid
                                    draft = overrides[sid].orEmpty()
                                }
                                .padding(vertical = 10.dp),
                        )
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { picking = false }) {
                    Text(stringResource(R.string.session_persona_cancel))
                }
            },
        )
    }

    val currentId = editingId
    if (currentId != null) {
        AlertDialog(
            onDismissRequest = { editingId = null },
            title = { Text(stringResource(R.string.session_persona_edit_title, titleOf(currentId))) },
            text = {
                Column(Modifier.fillMaxWidth()) {
                    OutlinedTextField(
                        value = draft,
                        onValueChange = { if (it.length <= SessionPersonaPolicy.MAX_CHARS) draft = it },
                        label = { Text(stringResource(R.string.session_persona_field)) },
                        modifier = Modifier.fillMaxWidth().heightIn(min = 140.dp),
                    )
                    Text(
                        stringResource(
                            R.string.session_persona_counter,
                            draft.length,
                            SessionPersonaPolicy.MAX_CHARS,
                        ),
                        style = MaterialTheme.typography.bodySmall,
                        modifier = Modifier.padding(top = 4.dp),
                    )
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    val ok = SessionPersonaStore.set(context, currentId, draft)
                    reload()
                    note = context.getString(
                        if (ok) R.string.session_persona_saved else R.string.session_persona_save_failed,
                    )
                    editingId = null
                }) { Text(stringResource(R.string.session_persona_save)) }
            },
            dismissButton = {
                TextButton(onClick = {
                    SessionPersonaStore.remove(context, currentId)
                    reload()
                    note = context.getString(R.string.session_persona_cleared)
                    editingId = null
                }) { Text(stringResource(R.string.session_persona_clear)) }
            },
        )
    }
}
