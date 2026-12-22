package com.openminis.app.ui.settings

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.OutlinedTextField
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
import com.openminis.app.data.RuntimeLimitsPrefs

/** [Fusion] Persistent limits for concurrent sessions and child subagents. */
@Composable
fun RuntimeLimitsScreen(onBack: () -> Unit) {
    val context = LocalContext.current
    var sessions by remember { mutableStateOf(RuntimeLimitsPrefs.maxSessions(context).toString()) }
    var children by remember { mutableStateOf(RuntimeLimitsPrefs.maxChildJobs(context).toString()) }
    var error by remember { mutableStateOf<String?>(null) }
    var saved by remember { mutableStateOf(false) }

    SettingsScaffold(title = stringResource(R.string.runtime_limits_title), onBack = onBack) {
        SettingsSection(footer = stringResource(R.string.runtime_limits_footer)) {
            Column(Modifier.fillMaxWidth().padding(16.dp)) {
                OutlinedTextField(
                    value = sessions,
                    onValueChange = { sessions = it; error = null; saved = false },
                    singleLine = true,
                    label = { Text(stringResource(R.string.runtime_limits_sessions)) },
                    modifier = Modifier.fillMaxWidth(),
                )
                OutlinedTextField(
                    value = children,
                    onValueChange = { children = it; error = null; saved = false },
                    singleLine = true,
                    label = { Text(stringResource(R.string.runtime_limits_children)) },
                    modifier = Modifier.fillMaxWidth().padding(top = 8.dp),
                )
                if (error != null) Text(error!!, modifier = Modifier.padding(top = 8.dp))
                if (saved) Text(stringResource(R.string.client_compat_saved), modifier = Modifier.padding(top = 8.dp))
                Button(
                    modifier = Modifier.padding(top = 8.dp),
                    onClick = {
                        val s = sessions.trim().toIntOrNull()
                        val c = children.trim().toIntOrNull()
                        if (s == null || s !in 1..16 || c == null || c !in 1..6) {
                            error = context.getString(R.string.runtime_limits_invalid)
                            return@Button
                        }
                        RuntimeLimitsPrefs.setMaxSessions(context, s)
                        RuntimeLimitsPrefs.setMaxChildJobs(context, c)
                        RuntimeLimitsPrefs.apply(context)
                        saved = true
                        error = null
                    },
                ) { Text(stringResource(R.string.client_compat_save)) }
                Text(stringResource(R.string.runtime_limits_note), modifier = Modifier.padding(top = 8.dp))
            }
        }
    }
}
