package com.openminis.app.ui.settings

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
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
import com.openminis.app.automation.AutomationEventSimulator
import com.openminis.app.automation.AutomationRule
import com.openminis.app.automation.AutomationRulePolicy
import com.openminis.app.automation.AutomationRuleStore
import com.openminis.app.automation.AutomationSimHistoryPolicy
import com.openminis.app.automation.AutomationSimHistoryStore
import com.openminis.app.automation.AutomationTrigger
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * [Doro fusion / Ultra conditional automation] Single-page rule editor.
 *
 * This page stores rules and nothing else. It does NOT register a service or a
 * listener, needs no permission, and does not run anything: a rule is a saved
 * note until a future batch wires a real event source. The footer states that
 * in the app itself rather than only in the code.
 */
@Composable
fun AutomationRulesScreen(onBack: () -> Unit) {
    val context = LocalContext.current
    var simHistory by remember { mutableStateOf(AutomationSimHistoryStore.load(context)) }
    fun simStamp(ms: Long): String = java.text.SimpleDateFormat("yyyy-MM-dd HH:mm:ss", java.util.Locale.US).format(java.util.Date(ms))
    var rules by remember { mutableStateOf(AutomationRuleStore.load(context)) }
    var name by remember { mutableStateOf("") }
    var trigger by remember { mutableStateOf(AutomationTrigger.TIME) }
    var param by remember { mutableStateOf("") }
    var actionNote by remember { mutableStateOf("") }
    var error by remember { mutableStateOf<String?>(null) }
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
        editingId = null
    }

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
        SettingsSection(
            header = stringResource(R.string.automation_rules_section_list),
            footer = stringResource(R.string.automation_rules_footer),
        ) {
            Column(Modifier.fillMaxWidth().padding(16.dp)) {
                Text(stringResource(R.string.automation_rules_count, AutomationRulePolicy.summary(rules)))
                if (rules.isEmpty()) {
                    Text(stringResource(R.string.automation_rules_empty), modifier = Modifier.padding(top = 8.dp))
                }
                for (rule in rules) {
                    Column(Modifier.fillMaxWidth().padding(top = 12.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Column(Modifier.weight(1f)) {
                                Text(rule.name)
                                Text(
                                    triggerLabel(rule.trigger) +
                                        (if (rule.param.isBlank()) "" else " · " + rule.param),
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
                                    saved = false
                                    error = null
                                },
                            ) { Text(stringResource(R.string.automation_rules_edit)) }
                            if (pendingDelete == rule.id) {
                                Button(
                                    modifier = Modifier.padding(start = 8.dp),
                                    onClick = {
                                        val out = AutomationRuleStore.remove(context, rule.id)
                                        rules = out.rules
                                        pendingDelete = null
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
                Row(Modifier.padding(top = 4.dp)) {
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
                OutlinedTextField(
                    value = actionNote,
                    onValueChange = { actionNote = it; saved = false; error = null },
                    label = { Text(stringResource(R.string.automation_rules_action)) },
                    modifier = Modifier.fillMaxWidth().padding(top = 8.dp),
                )
                if (error != null) Text(error!!, modifier = Modifier.padding(top = 8.dp))
                if (saved) Text(stringResource(R.string.automation_rules_saved), modifier = Modifier.padding(top = 8.dp))
                Button(
                    modifier = Modifier.padding(top = 8.dp),
                    onClick = {
                        val id = editingId
                        val out = if (id == null) {
                            AutomationRuleStore.add(context, name, trigger, param, actionNote)
                        } else {
                            AutomationRuleStore.update(context, id, name, trigger, param, actionNote)
                        }
                        if (out.ok) {
                            rules = out.rules
                            clearForm()
                            error = null
                            saved = true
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
                Row(Modifier.padding(top = 4.dp)) {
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
    }
}
