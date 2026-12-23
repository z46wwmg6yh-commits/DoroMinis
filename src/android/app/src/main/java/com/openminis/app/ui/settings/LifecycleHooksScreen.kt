package com.openminis.app.ui.settings

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.openminis.app.R
import com.openminis.app.agent.lifecycle.LifecycleHookPolicy
import com.openminis.app.agent.lifecycle.LifecycleHooks
import kotlinx.coroutines.launch

/**
 * [Doro fusion / Rikka lifecycle hooks] Settings page (Rikka-style single page
 * with sections).
 *
 * What this page really controls — nothing more:
 *  - one optional shell command for the two session events (new top-level
 *    session / session delete), each single-line, max 512 chars;
 *  - an off-by-default master switch;
 *  - an explicit authorization checkbox: a command never runs without it, and
 *    editing a command clears it again;
 *  - a "run now" button that executes the chosen event's command once, on
 *    purpose, and shows the bounded output.
 *
 * There is no list of past runs, no output log and no chat/response hook here.
 */
@Composable
fun LifecycleHooksScreen(onBack: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val initial = remember { LifecycleHooks.config(context) }
    var start by remember { mutableStateOf(initial.startCommand) }
    var end by remember { mutableStateOf(initial.endCommand) }
    var enabled by remember { mutableStateOf(initial.enabled) }
    var authorized by remember { mutableStateOf(initial.authorized) }
    var error by remember { mutableStateOf<String?>(null) }
    var saved by remember { mutableStateOf(false) }
    var testOutput by remember { mutableStateOf<String?>(null) }
    var testing by remember { mutableStateOf(false) }

    SettingsScaffold(title = stringResource(R.string.lifecycle_hooks_title), onBack = onBack) {
        SettingsSection(
            header = stringResource(R.string.lifecycle_hooks_section_commands),
            footer = stringResource(R.string.lifecycle_hooks_footer),
        ) {
            Column(Modifier.fillMaxWidth().padding(16.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        stringResource(R.string.lifecycle_hooks_enable),
                        modifier = Modifier.weight(1f),
                    )
                    Switch(
                        checked = enabled,
                        onCheckedChange = { enabled = it; saved = false; error = null },
                    )
                }
                OutlinedTextField(
                    value = start,
                    onValueChange = { start = it; authorized = false; saved = false; error = null },
                    singleLine = true,
                    label = { Text(stringResource(R.string.lifecycle_hooks_start_field)) },
                    modifier = Modifier.fillMaxWidth().padding(top = 8.dp),
                )
                OutlinedTextField(
                    value = end,
                    onValueChange = { end = it; authorized = false; saved = false; error = null },
                    singleLine = true,
                    label = { Text(stringResource(R.string.lifecycle_hooks_end_field)) },
                    modifier = Modifier.fillMaxWidth().padding(top = 8.dp),
                )
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Checkbox(
                        checked = authorized,
                        onCheckedChange = { authorized = it; saved = false },
                    )
                    Text(stringResource(R.string.lifecycle_hooks_authorize))
                }
                Text(
                    stringResource(R.string.lifecycle_hooks_authorize_hint),
                    modifier = Modifier.padding(top = 4.dp),
                )
                if (error != null) Text(error!!, modifier = Modifier.padding(top = 8.dp))
                if (saved) Text(stringResource(R.string.lifecycle_hooks_saved), modifier = Modifier.padding(top = 8.dp))
                Button(
                    modifier = Modifier.padding(top = 8.dp),
                    onClick = {
                        val s = start.trim()
                        val e = end.trim()
                        val sOk = s.isEmpty() || LifecycleHookPolicy.validateCommand(s) != null
                        val eOk = e.isEmpty() || LifecycleHookPolicy.validateCommand(e) != null
                        if (!sOk || !eOk) {
                            error = context.getString(R.string.lifecycle_hooks_invalid)
                            return@Button
                        }
                        LifecycleHooks.setCommands(context, s, e, enabled)
                        LifecycleHooks.setAuthorized(context, authorized)
                        start = s
                        end = e
                        error = null
                        saved = true
                    },
                ) { Text(stringResource(R.string.lifecycle_hooks_save)) }
            }
        }

        SettingsSection(
            header = stringResource(R.string.lifecycle_hooks_section_run),
            footer = stringResource(R.string.lifecycle_hooks_run_footer),
        ) {
            Column(Modifier.fillMaxWidth().padding(16.dp)) {
                OutlinedButton(
                    enabled = !testing,
                    onClick = {
                        testing = true
                        testOutput = null
                        scope.launch {
                            val cfg = LifecycleHooks.config(context)
                            testOutput = if (!LifecycleHookPolicy.shouldFire(cfg, LifecycleHookPolicy.Event.START)) {
                                context.getString(R.string.lifecycle_hooks_not_run)
                            } else {
                                LifecycleHooks.runNow(context, LifecycleHookPolicy.Event.START)
                            }
                            testing = false
                        }
                    },
                ) {
                    Text(
                        if (testing) stringResource(R.string.lifecycle_hooks_running)
                        else stringResource(R.string.lifecycle_hooks_run_now),
                    )
                }
                testOutput?.let {
                    Text(it, modifier = Modifier.padding(top = 8.dp))
                }
            }
        }
    }
}
