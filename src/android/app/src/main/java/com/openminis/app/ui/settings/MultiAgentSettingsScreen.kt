package com.openminis.app.ui.settings

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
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
import com.openminis.app.MinisApp
import com.openminis.app.agent.GroupChatPolicy
import com.openminis.app.data.GroupChatPrefs
import com.openminis.app.agent.MultiAgentPolicy
import com.openminis.app.agent.ModelSlotPolicy
import com.openminis.app.agent.jobs.SubAgentModelChoice
import com.openminis.app.data.MultiAgentPrefs
import com.openminis.app.agent.GroupChatRunner
import kotlinx.coroutines.launch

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
 *
 * [Doro fusion / Ultra AI group chat] A fifth, SEPARATE section stores the AI
 * group chat settings (off by default): real members picked from the sub agent
 * roster above, a turn order, a round cap and a shuffle seed. It also runs an
 * explicit initiation gate, renders the local speaker preview and offers an
 * explicit, confirmed trial run (GroupChatRunner): one new chat session, one
 * real model prompt per speaker slot, capped and cancellable. The group chat
 * section shares nothing with the four dispatch fields above and cannot change
 * them.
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

    // ---- [Doro fusion / Ultra AI group chat] local settings state ----
    // The member list is the REAL sub agent roster, read from the same
    // repository the Sub Agents page edits. Nothing here mutates it.
    val agentRepo = remember { (context.applicationContext as MinisApp).providerRepository }
    val roster = agentRepo.subAgents
    // [Doro fusion / Ultra model slots] ordered model-group ids, one per
    // running child job (round-robin). Empty = no slots (unchanged behaviour).
    var slots by remember { mutableStateOf(MultiAgentPrefs.modelSlots(context)) }
    val groupChoices = remember { agentRepo.config.value.modelGroups.toList() }

    val storedGroupChat = remember { GroupChatPrefs.load(context) }
    var gcEnabled by remember { mutableStateOf(storedGroupChat.enabled) }
    var gcMembers by remember { mutableStateOf(storedGroupChat.memberIds) }
    var gcStrategy by remember { mutableStateOf(storedGroupChat.strategy) }
    var gcRounds by remember { mutableStateOf(storedGroupChat.rounds.toString()) }
    var gcSeed by remember { mutableStateOf(storedGroupChat.seed.toString()) }
    var gcGate by remember { mutableStateOf<GroupChatPolicy.Gate?>(null) }
    var gcPlan by remember { mutableStateOf<List<GroupChatPolicy.SpeakerTurn>>(emptyList()) }
    // [Doro fusion] Real group chat trial run state.
    val gcScope = rememberCoroutineScope()
    var gcTopic by remember { mutableStateOf("") }
    var gcRunning by remember { mutableStateOf(false) }
    var gcConfirm by remember { mutableStateOf(false) }
    var gcSpeeches by remember { mutableStateOf<List<GroupChatRunner.Speech>>(emptyList()) }
    var gcHistory by remember { mutableStateOf(GroupChatPrefs.loadHistory(context)) }
    var gcRunJob by remember { mutableStateOf<kotlinx.coroutines.Job?>(null) }
    var gcMessage by remember { mutableStateOf<String?>(null) }

    fun gcStrategyLabel(s: GroupChatPolicy.TurnStrategy): Int = when (s) {
        GroupChatPolicy.TurnStrategy.SEQUENTIAL -> R.string.group_chat_strategy_sequential
        GroupChatPolicy.TurnStrategy.ROTATE -> R.string.group_chat_strategy_rotate
        GroupChatPolicy.TurnStrategy.RANDOM_ORDER -> R.string.group_chat_strategy_random
    }

    fun gcBlockerLabel(b: GroupChatPolicy.Blocker): Int = when (b) {
        GroupChatPolicy.Blocker.DISABLED -> R.string.group_chat_blocker_disabled
        GroupChatPolicy.Blocker.TOO_FEW_MEMBERS -> R.string.group_chat_blocker_too_few
        GroupChatPolicy.Blocker.TOO_MANY_MEMBERS -> R.string.group_chat_blocker_too_many
        GroupChatPolicy.Blocker.UNKNOWN_MEMBER -> R.string.group_chat_blocker_unknown
        GroupChatPolicy.Blocker.BAD_ROUNDS -> R.string.group_chat_blocker_bad_rounds
    }

    /** Current form values as a config, or null when rounds / seed do not parse. */
    fun gcConfig(): GroupChatPolicy.Config? {
        val r = GroupChatPolicy.parseRounds(gcRounds) ?: return null
        val s = GroupChatPolicy.parseSeed(gcSeed) ?: return null
        return GroupChatPolicy.Config(
            enabled = gcEnabled,
            memberIds = gcMembers,
            strategy = gcStrategy,
            rounds = r,
            seed = s,
        )
    }

    /** Drop a stale gate / preview whenever an input changes. */
    fun gcClearPreview() {
        gcGate = null
        gcPlan = emptyList()
        gcMessage = null
    }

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

        // [Doro fusion / Ultra model slots] A sub agent that does not pin its
        // own model group takes the next slot (round-robin over running child
        // jobs). Tapping a group appends it; a slot can be removed.
        SettingsSection(
            header = stringResource(R.string.multi_agent_slots_section),
            footer = stringResource(R.string.multi_agent_slots_footer),
        ) {
            Column(Modifier.fillMaxWidth().padding(16.dp)) {
                if (slots.isEmpty()) {
                    Text(stringResource(R.string.multi_agent_slots_empty))
                }
                slots.forEachIndexed { i, gid ->
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        val name = groupChoices.firstOrNull { it.id == gid }?.name ?: gid
                        Text(stringResource(R.string.multi_agent_slots_item, i + 1, name), modifier = Modifier.weight(1f))
                        TextButton(onClick = {
                            slots = ModelSlotPolicy.removeAt(slots, i)
                            MultiAgentPrefs.setModelSlots(context, slots)
                        }) { Text(stringResource(R.string.multi_agent_slots_remove)) }
                    }
                }
                Text(
                    stringResource(R.string.multi_agent_slots_add_label),
                    modifier = Modifier.padding(top = 8.dp),
                )
                Column(Modifier.padding(top = 4.dp)) {
                    groupChoices.forEach { g ->
                        OutlinedButton(
                            modifier = Modifier.padding(end = 6.dp, top = 4.dp),
                            enabled = slots.size < ModelSlotPolicy.MAX_SLOTS,
                            onClick = {
                                if (slots.size < ModelSlotPolicy.MAX_SLOTS) {
                                    slots = slots + g.id
                                    MultiAgentPrefs.setModelSlots(context, slots)
                                }
                            },
                        ) { Text(g.name) }
                    }
                }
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

        // ------------------------------------------------------------------
        // [Doro fusion / Ultra AI group chat] Local settings + start gate.
        // No execution: nothing below creates a session, sends a prompt or
        // calls a model. The gate and the plan are local read-only checks.
        // ------------------------------------------------------------------
        SettingsSection(
            header = stringResource(R.string.group_chat_section),
            footer = stringResource(R.string.group_chat_footer),
        ) {
            Column(Modifier.fillMaxWidth().padding(16.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(stringResource(R.string.group_chat_enable), modifier = Modifier.weight(1f))
                    Switch(
                        checked = gcEnabled,
                        onCheckedChange = { gcEnabled = it; gcClearPreview() },
                    )
                }
                Text(
                    stringResource(R.string.group_chat_enable_hint),
                    modifier = Modifier.padding(top = 4.dp),
                )

                Text(
                    stringResource(R.string.group_chat_members),
                    modifier = Modifier.padding(top = 12.dp),
                )
                Text(
                    stringResource(
                        R.string.group_chat_members_hint,
                        GroupChatPolicy.MIN_MEMBERS,
                        GroupChatPolicy.MAX_MEMBERS,
                    ),
                    modifier = Modifier.padding(top = 4.dp),
                )
                for (def in roster) {
                    val picked = def.id in gcMembers
                    Row(
                        modifier = Modifier.fillMaxWidth().padding(top = 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            (if (picked) "● " else "") + def.displayName(context),
                            modifier = Modifier.weight(1f),
                        )
                        OutlinedButton(
                            onClick = {
                                if (picked) {
                                    gcMembers = gcMembers.filter { it != def.id }
                                    gcClearPreview()
                                } else if (gcMembers.size >= GroupChatPolicy.MAX_MEMBERS) {
                                    gcGate = null
                                    gcPlan = emptyList()
                                    gcMessage = context.getString(
                                        R.string.group_chat_too_many,
                                        GroupChatPolicy.MAX_MEMBERS,
                                    )
                                } else {
                                    gcMembers = gcMembers + def.id
                                    gcClearPreview()
                                }
                            },
                        ) {
                            Text(
                                stringResource(
                                    if (picked) R.string.group_chat_member_remove
                                    else R.string.group_chat_member_add,
                                ),
                            )
                        }
                    }
                }

                Text(
                    stringResource(R.string.group_chat_strategy),
                    modifier = Modifier.padding(top = 12.dp),
                )
                Row(Modifier.padding(top = 4.dp)) {
                    val strategies = listOf(
                        GroupChatPolicy.TurnStrategy.SEQUENTIAL,
                        GroupChatPolicy.TurnStrategy.ROTATE,
                        GroupChatPolicy.TurnStrategy.RANDOM_ORDER,
                    )
                    for (s in strategies) {
                        OutlinedButton(
                            modifier = Modifier.padding(end = 6.dp, top = 4.dp),
                            onClick = { gcStrategy = s; gcClearPreview() },
                        ) {
                            Text(
                                (if (s == gcStrategy) "● " else "") +
                                    context.getString(gcStrategyLabel(s)),
                            )
                        }
                    }
                }
                Text(
                    stringResource(R.string.group_chat_strategy_hint),
                    modifier = Modifier.padding(top = 4.dp),
                )

                OutlinedTextField(
                    value = gcRounds,
                    onValueChange = { gcRounds = it; gcClearPreview() },
                    singleLine = true,
                    label = { Text(stringResource(R.string.group_chat_rounds)) },
                    modifier = Modifier.fillMaxWidth().padding(top = 8.dp),
                )
                Text(
                    stringResource(
                        R.string.group_chat_rounds_hint,
                        GroupChatPolicy.MIN_ROUNDS,
                        GroupChatPolicy.MAX_ROUNDS,
                    ),
                    modifier = Modifier.padding(top = 4.dp),
                )
                OutlinedTextField(
                    value = gcSeed,
                    onValueChange = { gcSeed = it; gcClearPreview() },
                    singleLine = true,
                    label = { Text(stringResource(R.string.group_chat_seed)) },
                    modifier = Modifier.fillMaxWidth().padding(top = 8.dp),
                )
                Text(
                    stringResource(R.string.group_chat_seed_hint),
                    modifier = Modifier.padding(top = 4.dp),
                )

                if (gcMessage != null) {
                    Text(gcMessage!!, modifier = Modifier.padding(top = 8.dp))
                }
                Row(Modifier.padding(top = 8.dp)) {
                    Button(
                        onClick = {
                            val cfg = gcConfig()
                            if (cfg == null) {
                                gcMessage = context.getString(R.string.group_chat_invalid)
                                return@Button
                            }
                            val ok = GroupChatPrefs.save(context, cfg)
                            gcMembers = GroupChatPolicy.sanitizeMembers(cfg.memberIds)
                            gcGate = null
                            gcPlan = emptyList()
                            gcMessage = context.getString(
                                if (ok) R.string.group_chat_saved else R.string.group_chat_save_failed,
                            )
                        },
                    ) { Text(stringResource(R.string.client_compat_save)) }
                    OutlinedButton(
                        modifier = Modifier.padding(start = 8.dp),
                        onClick = {
                            val cfg = gcConfig()
                            if (cfg == null) {
                                gcMessage = context.getString(R.string.group_chat_invalid)
                                return@OutlinedButton
                            }
                            val known = roster.map { it.id }
                            val gate = GroupChatPolicy.gate(cfg, known)
                            gcGate = gate
                            gcPlan = if (gate.ok) GroupChatPolicy.plan(cfg, known) else emptyList()
                            gcMessage = null
                        },
                    ) { Text(stringResource(R.string.group_chat_check)) }
                }

                val gate = gcGate
                if (gate != null) {
                    Text(
                        stringResource(
                            if (gate.ok) R.string.group_chat_gate_ok
                            else R.string.group_chat_gate_blocked,
                        ),
                        modifier = Modifier.padding(top = 8.dp),
                    )
                    for (b in gate.blockers) {
                        Text(
                            "• " + context.getString(gcBlockerLabel(b)),
                            modifier = Modifier.padding(top = 2.dp),
                        )
                    }
                    if (gate.ok) {
                        Text(
                            stringResource(
                                R.string.group_chat_plan_summary,
                                gate.members.size,
                                gcPlan.size,
                            ),
                            modifier = Modifier.padding(top = 8.dp),
                        )
                        val nameById = roster.associate { it.id to it.displayName(context) }
                        for (t in gcPlan.take(36)) {
                            Text(
                                stringResource(
                                    R.string.group_chat_turn_line,
                                    t.round,
                                    t.position,
                                    nameById[t.memberId] ?: t.memberId,
                                ),
                                modifier = Modifier.padding(top = 2.dp),
                            )
                        }
                        if (gcPlan.size > 36) {
                            Text(
                                stringResource(R.string.group_chat_plan_truncated, gcPlan.size),
                                modifier = Modifier.padding(top = 2.dp),
                            )
                        }
                        // [Doro fusion] REAL trial run: user picks a topic, confirms,
                        // and the plan turns become real model prompts in one new
                        // session. Cancellable; capped at 12 turns.
                        OutlinedTextField(
                            value = gcTopic,
                            onValueChange = { gcTopic = it.take(200) },
                            label = { Text(stringResource(R.string.group_chat_topic)) },
                            modifier = Modifier.fillMaxWidth().padding(top = 12.dp),
                            enabled = !gcRunning,
                        )
                        Row(Modifier.padding(top = 8.dp)) {
                            Button(
                                enabled = !gcRunning && gcTopic.isNotBlank() && gcPlan.isNotEmpty(),
                                onClick = { gcConfirm = true },
                            ) { Text(stringResource(R.string.group_chat_run_button)) }
                            if (gcRunning) {
                                TextButton(onClick = { gcRunJob?.cancel(); gcRunning = false }) {
                                    Text(stringResource(R.string.group_chat_stop))
                                }
                            }
                        }
                        if (gcRunning) Text(stringResource(R.string.group_chat_running), modifier = Modifier.padding(top = 4.dp))
                        for (sp in gcSpeeches) {
                            Text(
                                "第${sp.round}轮 · ${sp.name}：${sp.text}",
                                modifier = Modifier.padding(top = 4.dp),
                            )
                        }
                    }
                }
            }
        }
    }

    // ---- [Doro fusion] trial history (read-only, newest first) ----
    if (gcHistory.isNotEmpty()) {
        Spacer(modifier = Modifier.padding(top = 16.dp))
        SettingsSection(
            header = stringResource(R.string.group_chat_history_title),
            footer = stringResource(R.string.group_chat_history_footer),
        ) {
            Column(Modifier.fillMaxWidth().padding(16.dp)) {
                for (h in gcHistory.take(20)) {
                    Text("话题：${h.topic} · 第${h.round}轮 · ${h.name}：${h.text}", modifier = Modifier.padding(top = 4.dp))
                }
                TextButton(onClick = {
                    GroupChatPrefs.clearHistory(context)
                    gcHistory = emptyList()
                }) { Text(stringResource(R.string.group_chat_history_clear)) }
            }
        }
    }

    if (gcConfirm) {
        AlertDialog(
            onDismissRequest = { gcConfirm = false },
            title = { Text(stringResource(R.string.group_chat_run_confirm_title)) },
            text = { Text(stringResource(R.string.group_chat_run_confirm_body, gcPlan.size, gcPlan.take(GroupChatRunner.MAX_TURNS).size)) },
            confirmButton = {
                TextButton(onClick = {
                    gcConfirm = false
                    val cfg = gcConfig() ?: return@TextButton
                    val names = roster.associate { it.id to it.displayName(context) }
                    gcSpeeches = emptyList()
                    gcRunning = true
                    gcRunJob = gcScope.launch {
                        try {
                            val out = GroupChatRunner.run(
                                context = context,
                                config = cfg,
                                knownMemberIds = roster.map { it.id },
                                names = names,
                                topic = gcTopic,
                            )
                            gcSpeeches = out.speeches
                            gcMessage = if (out.ok) {
                                context.getString(R.string.group_chat_done, out.speeches.size, out.skippedTurns)
                            } else out.message
                        } catch (e: kotlinx.coroutines.CancellationException) {
                            gcMessage = context.getString(R.string.group_chat_stopped)
                        } finally {
                            gcRunning = false
                            gcHistory = GroupChatPrefs.loadHistory(context)
                        }
                    }
                }) { Text(stringResource(R.string.group_chat_run_confirm)) }
            },
            dismissButton = {
                TextButton(onClick = { gcConfirm = false }) { Text(stringResource(R.string.group_chat_cancel)) }
            },
        )
    }
}
