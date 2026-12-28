package com.openminis.app.ui.settings

import com.openminis.app.agent.lifecycle.LifecycleRunHistoryPolicy
import com.openminis.app.agent.lifecycle.LifecycleRunHistoryStore
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.TextButton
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
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.AnnotatedString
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
 * There is no output log and no chat/response hook here: the read-only list at
 * the bottom only keeps the status head line of taps on that run button, and
 * automatic hook fires store nothing.
 */
@Composable
fun LifecycleHooksScreen(onBack: () -> Unit) {
    val context = LocalContext.current
    val clipboard = LocalClipboardManager.current
    val scope = rememberCoroutineScope()
    val initial = remember { LifecycleHooks.config(context) }
    var start by remember { mutableStateOf(initial.startCommand) }
    var end by remember { mutableStateOf(initial.endCommand) }
    var response by remember { mutableStateOf(initial.responseCommand) }
    var enabled by remember { mutableStateOf(initial.enabled) }
    var authorized by remember { mutableStateOf(initial.authorized) }
    var error by remember { mutableStateOf<String?>(null) }
    var saved by remember { mutableStateOf(false) }
    var testOutput by remember { mutableStateOf<String?>(null) }
    var testing by remember { mutableStateOf(false) }
    // [Doro fusion / Rikka] read-only list of EXPLICIT manual runs below.
    // Written only after the run-now tap; never by automatic hook fires.
    var runs by remember { mutableStateOf(LifecycleRunHistoryStore.load(context)) }

    // Local timestamp rendering for the manual-run list (display only).
    fun runStamp(ms: Long): String =
        SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US).format(Date(ms))

    fun runEventLabel(wire: String): String = when (wire) {
        LifecycleHookPolicy.Event.START.wire -> context.getString(R.string.lifecycle_run_history_event_start)
        LifecycleHookPolicy.Event.END.wire -> context.getString(R.string.lifecycle_run_history_event_end)
        LifecycleHookPolicy.Event.RESPONSE.wire -> context.getString(R.string.lifecycle_run_history_event_response)
        else -> wire
    }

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
                OutlinedTextField(
                    value = response,
                    onValueChange = { response = it; authorized = false; saved = false; error = null },
                    singleLine = true,
                    label = { Text(stringResource(R.string.lifecycle_hooks_response_field)) },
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
                // [Doro fusion] Copy both hook commands as a two-line text.
                TextButton(onClick = {
                    val txt = "START: " + start.trim() + "\nEND: " + end.trim() + "\nRESPONSE: " + response.trim()
                    clipboard.setText(AnnotatedString(txt))
                }) { Text(stringResource(R.string.lifecycle_hooks_copy_commands)) }
                if (error != null) Text(error!!, modifier = Modifier.padding(top = 8.dp))
                if (saved) Text(stringResource(R.string.lifecycle_hooks_saved), modifier = Modifier.padding(top = 8.dp))
                Button(
                    modifier = Modifier.padding(top = 8.dp),
                    onClick = {
                        val s = start.trim()
                        val e = end.trim()
                        val r = response.trim()
                        val sOk = s.isEmpty() || LifecycleHookPolicy.validateCommand(s) != null
                        val eOk = e.isEmpty() || LifecycleHookPolicy.validateCommand(e) != null
                        val rOk = r.isEmpty() || LifecycleHookPolicy.validateCommand(r) != null
                        if (!sOk || !eOk || !rOk) {
                            error = context.getString(R.string.lifecycle_hooks_invalid)
                            return@Button
                        }
                        LifecycleHooks.setCommands(context, s, e, enabled, r)
                        LifecycleHooks.setAuthorized(context, authorized)
                        start = s
                        end = e
                        response = r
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
                            // [Doro fusion] Explicit manual run only: keep a bounded
                            // status head for the read-only list below. Automatic
                            // hook fires never reach this code path.
                            runs = LifecycleRunHistoryStore.save(
                                context,
                                LifecycleRunHistoryPolicy.record(
                                    LifecycleHookPolicy.Event.START,
                                    System.currentTimeMillis(),
                                    testOutput.orEmpty(),
                                ),
                            )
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

        // [Doro fusion / Rikka lifecycle hooks] Read-only list of the manual
        // runs above. It shows only the status head line, never the script
        // output body and never the command text; nothing here executes.
        SettingsSection(
            header = stringResource(R.string.lifecycle_run_history_section),
            footer = stringResource(R.string.lifecycle_run_history_footer),
        ) {
            Column(Modifier.fillMaxWidth().padding(16.dp)) {
                if (runs.isEmpty()) {
                    Text(stringResource(R.string.lifecycle_run_history_empty))
                }
                for (run in runs) {
                    Text(
                        runStamp(run.atMs) + " · " + runEventLabel(run.eventWire),
                        modifier = Modifier.padding(top = 8.dp),
                    )
                    Text(
                        run.outcome.ifEmpty { stringResource(R.string.lifecycle_run_history_no_status) },
                        modifier = Modifier.padding(top = 2.dp),
                    )
                }
                if (runs.isNotEmpty()) {
                    TextButton(onClick = {
                        val txt = runs.joinToString("\n") { r ->
                            runStamp(r.atMs) + " · " + r.eventWire + " · " + r.outcome
                        }
                        clipboard.setText(AnnotatedString(txt))
                    }) { Text(stringResource(R.string.lifecycle_run_history_copy)) }
                    OutlinedButton(
                        modifier = Modifier.padding(top = 12.dp),
                        onClick = {
                            LifecycleRunHistoryStore.clear(context)
                            runs = emptyList()
                        },
                    ) { Text(stringResource(R.string.lifecycle_run_history_clear)) }
                }
            }
        }
    }
}
