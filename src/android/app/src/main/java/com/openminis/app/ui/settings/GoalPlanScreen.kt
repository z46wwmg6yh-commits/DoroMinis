package com.openminis.app.ui.settings

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Switch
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
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.openminis.app.R
import com.openminis.app.goal.GoalPlanPolicy
import com.openminis.app.goal.GoalPlanStore
import com.openminis.app.tools.AgentToolSwitch
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * [Doro fusion / Ultra] Single page for the local goal note: the chat tool
 * switch plus the notes currently stored on this device.
 *
 * This page cannot run or verify anything. It shows exactly what the model or
 * the user saved, and can clear it; nothing else. A marked step is displayed
 * with the word "unverified" because no code path here ever proves one.
 */
@Composable
fun GoalPlanScreen(onBack: () -> Unit) {
    val context = LocalContext.current
    var toolEnabled by remember { mutableStateOf(AgentToolSwitch.GOAL.isEnabled(context)) }
    var plans by remember { mutableStateOf(GoalPlanStore.loadAll(context)) }
    var pendingClearAll by remember { mutableStateOf(false) }
    // [Doro fusion] Two-step delete of one plan.
    var pendingDeleteId by remember { mutableStateOf<String?>(null) }
    val fmt = remember { SimpleDateFormat("MM-dd HH:mm", Locale.getDefault()) }
    val clipboard = LocalClipboardManager.current

    SettingsScaffold(title = stringResource(R.string.goal_plan_title), onBack = onBack) {
        SettingsSection(
            header = stringResource(R.string.goal_plan_section_tool),
            footer = stringResource(R.string.goal_plan_footer),
        ) {
            Column(Modifier.fillMaxWidth().padding(16.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        stringResource(R.string.goal_plan_tool_switch),
                        modifier = Modifier.weight(1f),
                    )
                    Switch(
                        checked = toolEnabled,
                        onCheckedChange = {
                            toolEnabled = it
                            AgentToolSwitch.GOAL.setEnabled(context, it)
                        },
                    )
                }
                Text(
                    stringResource(R.string.goal_plan_tool_hint),
                    modifier = Modifier.padding(top = 4.dp),
                )
            }
        }

        SettingsSection(header = stringResource(R.string.goal_plan_section_plans)) {
            Column(Modifier.fillMaxWidth().padding(16.dp)) {
                Text(stringResource(R.string.goal_plan_count, plans.size))
                if (plans.isEmpty()) {
                    Text(
                        stringResource(R.string.goal_plan_empty),
                        modifier = Modifier.padding(top = 8.dp),
                    )
                }
                for (plan in plans.values.sortedByDescending { it.updatedAtMs }) {
                    Column(Modifier.fillMaxWidth().padding(top = 12.dp)) {
                        Text(plan.objective)
                        Text(
                            stringResource(
                                R.string.goal_plan_session,
                                plan.sessionId.take(8),
                                fmt.format(Date(plan.updatedAtMs)),
                            ),
                        )
                        Text(stringResource(R.string.goal_plan_progress, GoalPlanPolicy.progress(plan)))
                        for (step in plan.steps) {
                            Text((if (step.markedDone) "[x] " else "[ ] ") + step.text)
                        }
                        // [Doro fusion] Copy the plan as plain text.
                        TextButton(onClick = {
                            val sb = StringBuilder()
                            sb.append(plan.objective).append("\n")
                            plan.steps.forEachIndexed { i, st ->
                                sb.append(i + 1).append(". ").append(if (st.markedDone) "[x] " else "[ ] ")
                                    .append(st.text).append("\n")
                            }
                            clipboard.setText(AnnotatedString(sb.toString()))
                        }) { Text(stringResource(R.string.goal_plan_copy)) }
                        Row {
                            TextButton(onClick = {
                                if (pendingDeleteId == plan.sessionId) {
                                    GoalPlanStore.clear(context, plan.sessionId)
                                    plans = GoalPlanStore.loadAll(context)
                                    pendingDeleteId = null
                                } else {
                                    pendingDeleteId = plan.sessionId
                                }
                            }) {
                                Text(
                                    stringResource(
                                        if (pendingDeleteId == plan.sessionId) R.string.goal_plan_delete_confirm
                                        else R.string.goal_plan_delete,
                                    ),
                                )
                            }
                        }
                    }
                }
                if (plans.isNotEmpty()) {
                    OutlinedButton(
                        modifier = Modifier.padding(top = 12.dp),
                        onClick = {
                            if (pendingClearAll) {
                                GoalPlanStore.clearAll(context)
                                plans = GoalPlanStore.loadAll(context)
                                pendingClearAll = false
                            } else {
                                pendingClearAll = true
                            }
                        },
                    ) {
                        Text(
                            stringResource(
                                if (pendingClearAll) R.string.goal_plan_clear_all_confirm
                                else R.string.goal_plan_clear_all,
                            ),
                        )
                    }
                }
            }
        }
    }
}
