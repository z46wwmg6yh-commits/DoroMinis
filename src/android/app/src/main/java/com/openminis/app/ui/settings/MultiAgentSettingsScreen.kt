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
import com.openminis.app.agent.MultiAgentPolicy
import com.openminis.app.agent.jobs.SubAgentModelChoice
import com.openminis.app.data.MultiAgentPrefs

/**
 * [Doro fusion / Ultra multi-agent] Settings for the four fields that are
 * actually read on the real dispatch path. No new database, no new orchestrator:
 *
 *  - 子代理并发上限 : RuntimeLimitsPrefs -> AgentJobRegistry.maxConcurrentChildJobsPerParent
 *    (the same key the Runtime limits page edits; applied immediately);
 *  - 子代理最大轮数 : MultiAgentPrefs.maxTurns -> HelperConfig.maxTurns, which both
 *    the child loop and the child brief read;
 *  - 默认模型档     : MultiAgentPrefs.defaultModelChoice -> forced model_choice for an
 *    Auto sub agent (a definition that pins a Model Group still wins);
 *  - 派发确认       : MultiAgentPrefs.spawnConfirm -> a real UserAsk confirm card
 *    before a child starts; refuse / timeout / dismissed means not dispatched.
 *
 * Defaults are the host defaults (concurrency 3, 500 turns, AUTO, confirmation
 * off), so opening this page and saving nothing changes nothing.
 */
@Composable
fun MultiAgentSettingsScreen(onBack: () -> Unit) {
    val context = LocalContext.current
    var childJobs by remember { mutableStateOf(MultiAgentPrefs.maxChildJobs(context).toString()) }
    var turns by remember { mutableStateOf(MultiAgentPrefs.maxTurns(context).toString()) }
    var choice by remember {
        mutableStateOf(MultiAgentPolicy.choiceFromPref(MultiAgentPrefs.defaultModelChoice(context)))
    }
    var confirm by remember { mutableStateOf(MultiAgentPrefs.spawnConfirm(context)) }
    var error by remember { mutableStateOf<String?>(null) }
    var saved by remember { mutableStateOf(false) }

    fun choiceLabel(c: SubAgentModelChoice?): String = context.getString(
        when (c) {
            null -> R.string.multi_agent_choice_auto
            SubAgentModelChoice.SAME_AS_PARENT -> R.string.multi_agent_choice_same
            SubAgentModelChoice.DEFAULT_MODEL -> R.string.multi_agent_choice_default
            SubAgentModelChoice.SUB_MODEL -> R.string.multi_agent_choice_sub
        },
    )

    SettingsScaffold(title = stringResource(R.string.multi_agent_title), onBack = onBack) {
        SettingsSection(
            header = stringResource(R.string.multi_agent_section_limits),
            footer = stringResource(R.string.multi_agent_footer),
        ) {
            Column(Modifier.fillMaxWidth().padding(16.dp)) {
                OutlinedTextField(
                    value = childJobs,
                    onValueChange = { childJobs = it; error = null; saved = false },
                    singleLine = true,
                    label = { Text(stringResource(R.string.multi_agent_child_jobs)) },
                    modifier = Modifier.fillMaxWidth(),
                )
                Text(
                    stringResource(R.string.multi_agent_child_jobs_hint),
                    modifier = Modifier.padding(top = 4.dp),
                )
                OutlinedTextField(
                    value = turns,
                    onValueChange = { turns = it; error = null; saved = false },
                    singleLine = true,
                    label = { Text(stringResource(R.string.multi_agent_turns)) },
                    modifier = Modifier.fillMaxWidth().padding(top = 8.dp),
                )
                Text(
                    stringResource(R.string.multi_agent_turns_hint),
                    modifier = Modifier.padding(top = 4.dp),
                )
            }
        }

        SettingsSection(header = stringResource(R.string.multi_agent_section_model)) {
            Column(Modifier.fillMaxWidth().padding(16.dp)) {
                Text(stringResource(R.string.multi_agent_choice))
                Row(Modifier.padding(top = 4.dp)) {
                    val choices: List<SubAgentModelChoice?> = listOf(
                        null,
                        SubAgentModelChoice.SAME_AS_PARENT,
                        SubAgentModelChoice.DEFAULT_MODEL,
                        SubAgentModelChoice.SUB_MODEL,
                    )
                    for (c in choices) {
                        OutlinedButton(
                            modifier = Modifier.padding(end = 6.dp, top = 4.dp),
                            onClick = { choice = c; saved = false; error = null },
                        ) { Text(if (c == choice) "● " + choiceLabel(c) else choiceLabel(c)) }
                    }
                }
                Text(
                    stringResource(R.string.multi_agent_choice_hint),
                    modifier = Modifier.padding(top = 4.dp),
                )
            }
        }

        SettingsSection(header = stringResource(R.string.multi_agent_section_confirm)) {
            Column(Modifier.fillMaxWidth().padding(16.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        stringResource(R.string.multi_agent_confirm_switch),
                        modifier = Modifier.weight(1f),
                    )
                    Switch(
                        checked = confirm,
                        onCheckedChange = { confirm = it; saved = false; error = null },
                    )
                }
                Text(
                    stringResource(R.string.multi_agent_confirm_hint),
                    modifier = Modifier.padding(top = 4.dp),
                )
                if (error != null) Text(error!!, modifier = Modifier.padding(top = 8.dp))
                if (saved) Text(stringResource(R.string.client_compat_saved), modifier = Modifier.padding(top = 8.dp))
                Button(
                    modifier = Modifier.padding(top = 8.dp),
                    onClick = {
                        val jobs = MultiAgentPolicy.parseChildJobs(childJobs)
                        val t = MultiAgentPolicy.parseTurns(turns)
                        if (jobs == null || t == null) {
                            error = context.getString(R.string.multi_agent_invalid)
                            return@Button
                        }
                        MultiAgentPrefs.setMaxChildJobs(context, jobs)
                        MultiAgentPrefs.setMaxTurns(context, t)
                        MultiAgentPrefs.setDefaultModelChoice(context, choice)
                        MultiAgentPrefs.setSpawnConfirm(context, confirm)
                        childJobs = jobs.toString()
                        turns = t.toString()
                        error = null
                        saved = true
                    },
                ) { Text(stringResource(R.string.client_compat_save)) }
            }
        }
    }
}
