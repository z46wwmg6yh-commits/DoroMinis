package com.openminis.app.ui.settings

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.TextButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.foundation.rememberScrollState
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
import com.openminis.app.automation.AutomationActionType
import com.openminis.app.automation.AutomationEventSimulator
import com.openminis.app.automation.AutomationExecutionLogPolicy
import com.openminis.app.automation.AutomationExecutionStore
import com.openminis.app.automation.AutomationRule
import com.openminis.app.automation.AutomationRulePolicy
import com.openminis.app.automation.AutomationRuleStore
import com.openminis.app.automation.AutomationRuleTransfer
import com.openminis.app.automation.AutomationRuntime
import com.openminis.app.automation.AutomationSimHistoryPolicy
import com.openminis.app.automation.AutomationSimHistoryStore
import com.openminis.app.automation.AutomationTimePolicy
import com.openminis.app.automation.AutomationTrigger
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlinx.coroutines.launch

/**
 * [Doro fusion / Ultra conditional automation] Single-page rule editor.
 *
 * This page stores rules; with the runner switch ON (default OFF, confirmed
 * with a second tap) the in-process receiver in AutomationRuntime applies
 * matching enabled rules for charging / battery level / screen on/off: a
 * local run record or a local notification. No service, no alarm, no extra
 * permission; the footer states that in the app itself.
 */
@Composable
fun AutomationRulesScreen(onBack: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val clipboard = LocalClipboardManager.current
    var simHistory by remember { mutableStateOf(AutomationSimHistoryStore.load(context)) }
    fun simStamp(ms: Long): String = java.text.SimpleDateFormat("yyyy-MM-dd HH:mm:ss", java.util.Locale.US).format(java.util.Date(ms))
    var rules by remember { mutableStateOf(AutomationRuleStore.load(context)) }
    var name by remember { mutableStateOf("") }
    var trigger by remember { mutableStateOf(AutomationTrigger.TIME) }
    var param by remember { mutableStateOf("") }
    var actionNote by remember { mutableStateOf("") }
    // [Doro fusion] automation runner state (2026-12-24).
    var actionType by remember { mutableStateOf(AutomationActionType.LOG) }
    var runnerOn by remember { mutableStateOf(AutomationExecutionStore.isRunnerEnabled(context)) }
    var confirmRunner by remember { mutableStateOf(false) }
    var runLog by remember { mutableStateOf(AutomationExecutionStore.loadLog(context)) }
    var error by remember { mutableStateOf<String?>(null) }
    // [Doro fusion] Clipboard export/import result note.
    var transferNote by remember { mutableStateOf<String?>(null) }
    var saved by remember { mutableStateOf(false) }
    var editingId by remember { mutableStateOf<String?>(null) }
    var pendingDelete by remember { mutableStateOf<String?>(null) }
    // [Doro fusion / Ultra conditional automation] simulation preview state.
    // Nothing here is persisted; it lives only as long as this screen.
    var simTrigger by remember { mutableStateOf(AutomationTrigger.TIME) }
    var simValue by remember { mutableStateOf("") }
    var simError by remember { mutableStateOf<String?>(null) }
    var simRequested by remember { mutableStateOf(false) }

    fun errorText(e: AutomationRulePolicy.Error): String = when (e) {
        AutomationRulePolicy.Error.NAME_BLANK -> context.getString(R.string.automation_rules_err_name_blank)
        AutomationRulePolicy.Error.NAME_TOO_LONG -> context.getString(R.string.automation_rules_err_name_long)
        AutomationRulePolicy.Error.PARAM_REQUIRED -> context.getString(R.string.automation_rules_err_param_required)
        AutomationRulePolicy.Error.PARAM_UNEXPECTED -> context.getString(R.string.automation_rules_err_param_unexpected)
        AutomationRulePolicy.Error.PARAM_INVALID_TIME -> context.getString(R.string.automation_rules_err_param_time)
        AutomationRulePolicy.Error.PARAM_INVALID_BATTERY -> context.getString(R.string.automation_rules_err_param_battery)
        AutomationRulePolicy.Error.PARAM_INVALID_SCREEN -> context.getString(R.string.automation_rules_err_param_screen)
        AutomationRulePolicy.Error.PARAM_INVALID_PACKAGE -> context.getString(R.string.automation_rules_err_param_package)
        AutomationRulePolicy.Error.ACTION_TOO_LONG -> context.getString(R.string.automation_rules_err_action_long)
        AutomationRulePolicy.Error.LIMIT_REACHED -> context.getString(R.string.automation_rules_err_limit)
        AutomationRulePolicy.Error.DUPLICATE_NAME -> context.getString(R.string.automation_rules_err_duplicate)
        AutomationRulePolicy.Error.NOT_FOUND -> context.getString(R.string.automation_rules_err_not_found)
        else -> context.getString(R.string.automation_rules_err_generic)
    }

    fun triggerLabel(t: AutomationTrigger): String = context.getString(
        when (t) {
            AutomationTrigger.TIME -> R.string.automation_rules_trigger_time
            AutomationTrigger.WIFI -> R.string.automation_rules_trigger_wifi
            AutomationTrigger.CHARGING -> R.string.automation_rules_trigger_charging
            AutomationTrigger.BATTERY_LEVEL -> R.string.automation_rules_trigger_battery
            AutomationTrigger.SCREEN -> R.string.automation_rules_trigger_screen
            AutomationTrigger.FOREGROUND_APP -> R.string.automation_rules_trigger_app
            AutomationTrigger.NOTIFICATION -> R.string.automation_rules_trigger_notification
        },
    )

    fun paramLabel(t: AutomationTrigger): String = context.getString(
        when (t) {
            AutomationTrigger.TIME -> R.string.automation_rules_param_time
            AutomationTrigger.WIFI -> R.string.automation_rules_param_wifi
            AutomationTrigger.CHARGING -> R.string.automation_rules_param_none
            AutomationTrigger.BATTERY_LEVEL -> R.string.automation_rules_param_battery
            AutomationTrigger.SCREEN -> R.string.automation_rules_param_screen
            AutomationTrigger.FOREGROUND_APP -> R.string.automation_rules_param_package
            AutomationTrigger.NOTIFICATION -> R.string.automation_rules_param_notification
        },
    )

    fun clearForm() {
        name = ""
        param = ""
        actionNote = ""
        actionType = AutomationActionType.LOG
        editingId = null
    }

    // [Doro fusion] labels for the runner UI.
    fun actionLabel(a: AutomationActionType): String = context.getString(
        when (a) {
            AutomationActionType.LOG -> R.string.automation_exec_action_log
            AutomationActionType.NOTIFY -> R.string.automation_exec_action_notify
        },
    )

    fun outcomeLabel(o: AutomationExecutionLogPolicy.Outcome): String = context.getString(
        when (o) {
            AutomationExecutionLogPolicy.Outcome.LOGGED -> R.string.automation_exec_outcome_logged
            AutomationExecutionLogPolicy.Outcome.NOTIFIED -> R.string.automation_exec_outcome_notified
            AutomationExecutionLogPolicy.Outcome.NOTIFY_UNAVAILABLE -> R.string.automation_exec_outcome_notify_unavailable
            AutomationExecutionLogPolicy.Outcome.ERROR -> R.string.automation_exec_outcome_error
        },
    )

    fun stamp(ms: Long): String =
        java.text.SimpleDateFormat("yyyy-MM-dd HH:mm:ss", java.util.Locale.US).format(java.util.Date(ms))

    // [Doro fusion / Ultra conditional automation] label for a simulation verdict.
    fun simReasonLabel(r: AutomationEventSimulator.Reason): String = context.getString(
        when (r) {
            AutomationEventSimulator.Reason.MATCH -> R.string.automation_sim_reason_match
            AutomationEventSimulator.Reason.TRIGGER_DIFFERS -> R.string.automation_sim_reason_trigger
            AutomationEventSimulator.Reason.VALUE_DIFFERS -> R.string.automation_sim_reason_value
            AutomationEventSimulator.Reason.RULE_DISABLED -> R.string.automation_sim_reason_off
            AutomationEventSimulator.Reason.RULE_INVALID -> R.string.automation_sim_reason_invalid
        },
    )

    SettingsScaffold(title = stringResource(R.string.automation_rules_title), onBack = onBack) {
        // [Doro fusion] Runner master switch: OFF by default, two-step confirm
        // to enable, only registers a dynamic receiver inside this process.
        SettingsSection(
            header = stringResource(R.string.automation_exec_section),
            footer = stringResource(R.string.automation_exec_footer),
        ) {
            Column(Modifier.fillMaxWidth().padding(16.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text(stringResource(R.string.automation_exec_switch))
                        Text(stringResource(R.string.automation_exec_switch_hint))
                    }
                    Switch(
                        checked = runnerOn,
                        onCheckedChange = { want ->
                            if (want) {
                                confirmRunner = true
                            } else {
                                AutomationExecutionStore.setRunnerEnabled(context, false)
                                AutomationRuntime.syncRegistration()
                                runnerOn = false
                                confirmRunner = false
                            }
                        },
                    )
                }
                if (confirmRunner && !runnerOn) {
                    Text(
                        stringResource(R.string.automation_exec_confirm_text),
                        modifier = Modifier.padding(top = 8.dp),
                    )
                    Row(Modifier.padding(top = 8.dp)) {
                        Button(
                            onClick = {
                                AutomationExecutionStore.setRunnerEnabled(context, true)
                                AutomationRuntime.syncRegistration()
                                runnerOn = true
                                confirmRunner = false
                            },
                        ) { Text(stringResource(R.string.automation_exec_confirm_button)) }
                        OutlinedButton(
                            modifier = Modifier.padding(start = 8.dp),
                            onClick = { confirmRunner = false },
                        ) { Text(stringResource(R.string.automation_exec_cancel)) }
                    }
                }
            }
        }

        SettingsSection(
            header = stringResource(R.string.automation_rules_section_list),
            footer = stringResource(R.string.automation_rules_footer),
        ) {
            Column(Modifier.fillMaxWidth().padding(16.dp)) {
                Text(stringResource(R.string.automation_rules_count, AutomationRulePolicy.summary(rules)))
                if (rules.isEmpty()) {
                    Text(stringResource(R.string.automation_rules_empty), modifier = Modifier.padding(top = 8.dp))
                }
                // [Doro fusion] Export / import rules as JSON text via clipboard
                // (imported copies always arrive disabled and still validated).
                Row(Modifier.padding(bottom = 4.dp)) {
                    OutlinedButton(
                        modifier = Modifier.padding(end = 8.dp),
                        onClick = {
                            transferNote = if (rules.isEmpty()) {
                                context.getString(R.string.automation_rules_export_empty)
                            } else {
                                clipboard.setText(AnnotatedString(AutomationRuleTransfer.encode(rules)))
                                context.getString(R.string.automation_rules_exported, rules.size)
                            }
                        },
                    ) { Text(stringResource(R.string.automation_rules_export)) }
                    OutlinedButton(
                        onClick = {
                            val raw = clipboard.getText()?.text
                            val (drafts, skipped) = AutomationRuleTransfer.decode(raw)
                            var current = rules
                            var added = 0
                            var rejected = skipped
                            for (d in drafts) {
                                val out = AutomationRuleStore.add(
                                    context, d.name, d.trigger, d.param, d.actionNote,
                                    actionType = d.actionType,
                                )
                                if (out.ok) { current = out.rules; added++ } else rejected++
                            }
                            if (added > 0) {
                                rules = current
                                error = null
                                AutomationRuntime.onRulesChanged(context)
                            }
                            transferNote = context.getString(R.string.automation_rules_imported, added, rejected)
                        },
                    ) { Text(stringResource(R.string.automation_rules_import)) }
                }
                transferNote?.let {
                    Text(it, style = MaterialTheme.typography.bodySmall)
                }
                // [Doro fusion] One-tap: try to enable every disabled rule
                // (each still goes through the normal enable-time validation).
                if (rules.any { !it.enabled }) {
                    OutlinedButton(
                        modifier = Modifier.padding(top = 4.dp),
                        onClick = {
                            scope.launch {
                                var latest = rules
                                var rejected = 0
                                for (r in rules.filter { !it.enabled }) {
                                    val out = AutomationRuleStore.setEnabled(context, r.id, true)
                                    if (out.ok) latest = out.rules else rejected++
                                }
                                rules = latest
                                error = if (rejected > 0) {
                                    context.getString(R.string.automation_rules_enable_all_rejected, rejected)
                                } else null
                                AutomationRuntime.onRulesChanged(context)
                            }
                        },
                    ) { Text(stringResource(R.string.automation_rules_enable_all)) }
                }
                // [Doro fusion] One-tap: switch every enabled rule off.
                if (rules.any { it.enabled }) {
                    OutlinedButton(
                        modifier = Modifier.padding(top = 8.dp),
                        onClick = {
                            scope.launch {
                                var latest = rules
                                for (r in rules.filter { it.enabled }) {
                                    val out = AutomationRuleStore.setEnabled(context, r.id, false)
                                    if (out.ok) latest = out.rules
                                }
                                rules = latest
                                error = null
                                AutomationRuntime.onRulesChanged(context)
                            }
                        },
                    ) { Text(stringResource(R.string.automation_rules_disable_all)) }
                }
                for (rule in rules) {
                    Column(Modifier.fillMaxWidth().padding(top = 12.dp)) {
                        // [Doro fusion] Next alarm time for an enabled daily-time rule.
                        if (rule.enabled && rule.trigger == AutomationTrigger.TIME) {
                            val next = AutomationTimePolicy.nextOccurrence(System.currentTimeMillis(), rule.param)
                            if (next != null) {
                                Text(
                                    stringResource(R.string.automation_rules_next_fire, stamp(next)),
                                    style = MaterialTheme.typography.bodySmall,
                                )
                            }
                        }
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Column(Modifier.weight(1f)) {
                                Text(rule.name)
                                Text(
                                    triggerLabel(rule.trigger) +
                                        (if (rule.param.isBlank()) "" else " · " + rule.param) +
                                        " -> " + actionLabel(rule.actionType),
                                )
                                if (rule.actionNote.isNotBlank()) Text(rule.actionNote)
                            }
                            Switch(
                                checked = rule.enabled,
                                onCheckedChange = { want ->
                                    val out = AutomationRuleStore.setEnabled(context, rule.id, want)
                                    if (out.ok) {
                                        rules = out.rules
                                        error = null
                                        AutomationRuntime.onRulesChanged(context)
                                    } else {
                                        error = out.error?.let { errorText(it) }
                                    }
                                },
                            )
                        }
                        Row(Modifier.padding(top = 4.dp)) {
                            OutlinedButton(
                                onClick = {
                                    editingId = rule.id
                                    name = rule.name
                                    trigger = rule.trigger
                                    param = rule.param
                                    actionNote = rule.actionNote
                                    actionType = rule.actionType
                                    saved = false
                                    error = null
                                },
                            ) { Text(stringResource(R.string.automation_rules_edit)) }
                            // [Doro fusion] Duplicate this rule as a disabled copy.
                            OutlinedButton(
                                modifier = Modifier.padding(start = 8.dp),
                                onClick = {
                                    val copyName = (rule.name + " (2)").take(60)
                                    val out = AutomationRuleStore.add(
                                        context, copyName, rule.trigger, rule.param, rule.actionNote,
                                        actionType = rule.actionType,
                                    )
                                    if (out.ok) {
                                        rules = out.rules
                                        error = null
                                        AutomationRuntime.onRulesChanged(context)
                                    } else {
                                        error = out.error?.let { errorText(it) }
                                    }
                                },
                            ) { Text(stringResource(R.string.automation_rules_duplicate)) }
                            if (pendingDelete == rule.id) {
                                Button(
                                    modifier = Modifier.padding(start = 8.dp),
                                    onClick = {
                                        val out = AutomationRuleStore.remove(context, rule.id)
                                        rules = out.rules
                                        pendingDelete = null
                                        AutomationRuntime.onRulesChanged(context)
                                        error = if (out.ok) null else out.error?.let { errorText(it) }
                                        if (editingId == rule.id) clearForm()
                                    },
                                ) { Text(stringResource(R.string.automation_rules_delete_confirm)) }
                            } else {
                                OutlinedButton(
                                    modifier = Modifier.padding(start = 8.dp),
                                    onClick = { pendingDelete = rule.id },
                                ) { Text(stringResource(R.string.automation_rules_delete)) }
                            }
                        }
                    }
                }
            }
        }

        SettingsSection(header = stringResource(R.string.automation_rules_section_edit)) {
            Column(Modifier.fillMaxWidth().padding(16.dp)) {
                OutlinedTextField(
                    value = name,
                    onValueChange = { name = it; saved = false; error = null },
                    singleLine = true,
                    label = { Text(stringResource(R.string.automation_rules_name)) },
                    modifier = Modifier.fillMaxWidth(),
                )
                Text(
                    stringResource(R.string.automation_rules_trigger) + ": " + triggerLabel(trigger),
                    modifier = Modifier.padding(top = 8.dp),
                )
                Row(Modifier.padding(top = 4.dp).horizontalScroll(rememberScrollState())) {
                    for (t in AutomationTrigger.entries) {
                        OutlinedButton(
                            modifier = Modifier.padding(end = 6.dp, top = 4.dp),
                            onClick = { trigger = t; param = ""; saved = false; error = null },
                        ) { Text(if (t == trigger) "● " + triggerLabel(t) else triggerLabel(t)) }
                    }
                }
                OutlinedTextField(
                    value = param,
                    onValueChange = { param = it; saved = false; error = null },
                    singleLine = true,
                    label = { Text(paramLabel(trigger)) },
                    modifier = Modifier.fillMaxWidth().padding(top = 8.dp),
                )
                Text(
                    stringResource(R.string.automation_exec_action_section) + ": " + actionLabel(actionType),
                    modifier = Modifier.padding(top = 8.dp),
                )
                Row(Modifier.padding(top = 4.dp).horizontalScroll(rememberScrollState())) {
                    for (a in AutomationActionType.entries) {
                        OutlinedButton(
                            modifier = Modifier.padding(end = 6.dp, top = 4.dp),
                            onClick = { actionType = a; saved = false; error = null },
                        ) { Text(if (a == actionType) "● " + actionLabel(a) else actionLabel(a)) }
                    }
                }
                OutlinedTextField(
                    value = actionNote,
                    onValueChange = { actionNote = it; saved = false; error = null },
                    label = { Text(stringResource(R.string.automation_rules_action)) },
                    modifier = Modifier.fillMaxWidth().padding(top = 8.dp),
                )
                Text(
                    stringResource(R.string.automation_exec_action_note_hint),
                    modifier = Modifier.padding(top = 4.dp),
                )
                if (error != null) Text(error!!, modifier = Modifier.padding(top = 8.dp))
                if (saved) Text(stringResource(R.string.automation_rules_saved), modifier = Modifier.padding(top = 8.dp))
                Button(
                    modifier = Modifier.padding(top = 8.dp),
                    onClick = {
                        val id = editingId
                        val out = if (id == null) {
                            AutomationRuleStore.add(
                                context, name, trigger, param, actionNote,
                                actionType = actionType,
                            )
                        } else {
                            AutomationRuleStore.update(
                                context, id, name, trigger, param, actionNote,
                                actionType = actionType,
                            )
                        }
                        if (out.ok) {
                            rules = out.rules
                            clearForm()
                            error = null
                            saved = true
                            AutomationRuntime.onRulesChanged(context)
                        } else {
                            error = out.error?.let { errorText(it) }
                        }
                    },
                ) {
                    Text(
                        if (editingId == null) stringResource(R.string.automation_rules_add)
                        else stringResource(R.string.automation_rules_save),
                    )
                }
                if (editingId != null) {
                    OutlinedButton(
                        modifier = Modifier.padding(top = 8.dp),
                        onClick = { clearForm(); error = null; saved = false },
                    ) { Text(stringResource(R.string.automation_rules_cancel_edit)) }
                }
                Text(stringResource(R.string.automation_rules_note), modifier = Modifier.padding(top = 8.dp))
            }
        }

        // [Doro fusion / Ultra conditional automation] Local simulation PREVIEW.
        // Purely computed in memory from the already-saved rule list on an
        // explicit button tap. No listener, no scheduler, no execution, no
        // persistence, and the simulated event is discarded when the page closes.
        SettingsSection(
            header = stringResource(R.string.automation_sim_section),
            footer = stringResource(R.string.automation_sim_footer),
        ) {
            Column(Modifier.fillMaxWidth().padding(16.dp)) {
                Text(
                    stringResource(R.string.automation_sim_trigger) + ": " + triggerLabel(simTrigger),
                    modifier = Modifier.fillMaxWidth(),
                )
                Row(Modifier.padding(top = 4.dp).horizontalScroll(rememberScrollState())) {
                    for (t in AutomationTrigger.entries) {
                        OutlinedButton(
                            modifier = Modifier.padding(end = 6.dp, top = 4.dp),
                            onClick = {
                                simTrigger = t
                                simValue = ""
                                simError = null
                                simRequested = false
                            },
                        ) { Text(if (t == simTrigger) "● " + triggerLabel(t) else triggerLabel(t)) }
                    }
                }
                OutlinedTextField(
                    value = simValue,
                    onValueChange = { simValue = it; simError = null; simRequested = false },
                    singleLine = true,
                    label = { Text(paramLabel(simTrigger)) },
                    modifier = Modifier.fillMaxWidth().padding(top = 8.dp),
                )
                Button(
                    modifier = Modifier.padding(top = 8.dp),
                    onClick = {
                        val candidate = AutomationEventSimulator.SimulatedEvent(simTrigger, simValue)
                        val bad = AutomationEventSimulator.validateEvent(candidate)
                        if (bad != null) {
                            simError = errorText(bad)
                            simRequested = false
                        } else {
                            simError = null
                            simRequested = true
                        }
                    },
                ) { Text(stringResource(R.string.automation_sim_check)) }

                if (simError != null) {
                    Text(simError!!, modifier = Modifier.padding(top = 8.dp))
                }
                if (simRequested) {
                    if (rules.isEmpty()) {
                        Text(
                            stringResource(R.string.automation_sim_no_rules),
                            modifier = Modifier.padding(top = 8.dp),
                        )
                    } else {
                        // Recomputed from the CURRENT rule list, so editing or
                        // switching a rule off is reflected without re-tapping.
                        val preview = AutomationEventSimulator.preview(
                            rules,
                            AutomationEventSimulator.SimulatedEvent(simTrigger, simValue),
                        )
                        Text(
                            stringResource(
                                R.string.automation_sim_result,
                                preview.matched.size,
                                rules.size,
                            ),
                            modifier = Modifier.padding(top = 8.dp),
                        )
                        for (row in preview.rows) {
                            Text(
                                (if (row.matched) "✓ " else "✗ ") + row.rule.name +
                                    " — " + simReasonLabel(row.reason),
                                modifier = Modifier.padding(top = 4.dp),
                            )
                        }
                        Text(
                            stringResource(R.string.automation_sim_no_action),
                            modifier = Modifier.padding(top = 8.dp),
                        )
                        // [Doro fusion] Explicit save of THIS preview as a frozen
                        // snapshot. Never automatic: only this tap writes.
                        Button(
                            modifier = Modifier.padding(top = 8.dp),
                            onClick = {
                                val frozen = AutomationEventSimulator.preview(
                                    rules,
                                    AutomationEventSimulator.SimulatedEvent(simTrigger, simValue),
                                )
                                val record = AutomationSimHistoryPolicy.snapshot(
                                    frozen,
                                    System.currentTimeMillis(),
                                )
                                if (record != null) {
                                    simHistory = AutomationSimHistoryStore.save(context, record)
                                }
                            },
                        ) { Text(stringResource(R.string.automation_sim_save_result)) }
                        // [Doro fusion] Copy the preview lines as plain text.
                        TextButton(onClick = {
                            val sb = StringBuilder()
                            for (row in preview.rows) {
                                sb.append(if (row.matched) "✓ " else "✗ ").append(row.rule.name)
                                    .append(" — ").append(simReasonLabel(row.reason)).append("\n")
                            }
                            clipboard.setText(AnnotatedString(sb.toString().trimEnd()))
                        }) { Text(stringResource(R.string.automation_sim_copy_preview)) }
                    }
                }
            }
        }

        // [Doro fusion / Ultra conditional automation] Read-only review of the
        // snapshots the user chose to save above. Frozen text: nothing is
        // recomputed, executed or sent anywhere; no service or listener exists.
        SettingsSection(
            header = stringResource(R.string.automation_sim_history_section),
            footer = stringResource(R.string.automation_sim_history_footer),
        ) {
            Column(Modifier.fillMaxWidth().padding(16.dp)) {
                if (simHistory.isEmpty()) {
                    Text(stringResource(R.string.automation_sim_history_empty))
                }
                for (record in simHistory) {
                    Column(Modifier.fillMaxWidth().padding(top = 12.dp)) {
                        Text(simStamp(record.savedAtMs))
                        Text(
                            triggerLabel(record.trigger) +
                                (if (record.value.isBlank()) "" else " · " + record.value),
                        )
                        Text(
                            stringResource(
                                R.string.automation_sim_history_result,
                                record.matchedRules,
                                record.totalRules,
                            ),
                        )
                        for (row in record.rows) {
                            Text(
                                (if (row.reason == AutomationEventSimulator.Reason.MATCH) "✓ " else "✗ ") +
                                    row.name + " — " + simReasonLabel(row.reason),
                                modifier = Modifier.padding(top = 2.dp),
                            )
                        }
                        if (record.rows.size < record.totalRules) {
                            Text(
                                stringResource(
                                    R.string.automation_sim_history_truncated,
                                    record.rows.size,
                                ),
                                modifier = Modifier.padding(top = 2.dp),
                            )
                        }
                    }
                }
                if (simHistory.isNotEmpty()) {
                    OutlinedButton(
                        modifier = Modifier.padding(top = 12.dp),
                        onClick = {
                            AutomationSimHistoryStore.clear(context)
                            simHistory = emptyList()
                        },
                    ) { Text(stringResource(R.string.automation_sim_history_clear)) }
                }
            }
        }

        // [Doro fusion] Read-only run history written by the runner: one line
        // per fired rule. Local text only; clearing does not touch the rules.
        SettingsSection(
            header = stringResource(R.string.automation_exec_runs_section),
            footer = stringResource(R.string.automation_exec_runs_footer),
        ) {
            Column(Modifier.fillMaxWidth().padding(16.dp)) {
                if (runLog.isEmpty()) {
                    Text(stringResource(R.string.automation_exec_runs_empty))
                }
                for (rec in runLog) {
                    Column(Modifier.fillMaxWidth().padding(top = 12.dp)) {
                        Text(stamp(rec.atMs) + " · " + rec.ruleName)
                        Text(
                            triggerLabel(rec.trigger) +
                                (if (rec.eventValue.isBlank()) "" else " · " + rec.eventValue) +
                                " -> " + actionLabel(rec.action) + " · " + outcomeLabel(rec.outcome),
                        )
                        if (rec.note.isNotBlank()) Text(rec.note)
                    }
                }
                if (runLog.isNotEmpty()) {
                    // [Doro fusion] Copy the run log as plain text.
                    TextButton(onClick = {
                        val txt = runLog.joinToString("\n") { rec ->
                            stamp(rec.atMs) + " · " + rec.ruleName + " · " + rec.trigger.wire +
                                (if (rec.eventValue.isBlank()) "" else " · " + rec.eventValue) +
                                " -> " + rec.action.wire + " · " + rec.outcome
                        }
                        clipboard.setText(AnnotatedString(txt))
                    }) { Text(stringResource(R.string.automation_exec_runs_copy)) }
                    OutlinedButton(
                        modifier = Modifier.padding(top = 12.dp),
                        onClick = {
                            AutomationExecutionStore.clearLog(context)
                            runLog = emptyList()
                        },
                    ) { Text(stringResource(R.string.automation_exec_runs_clear)) }
                }
            }
        }
    }
}
