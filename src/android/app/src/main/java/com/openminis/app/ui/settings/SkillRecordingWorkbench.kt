package com.openminis.app.ui.settings

import androidx.compose.foundation.layout.Arrangement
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
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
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
import com.openminis.app.skillrecord.SkillRecorder
import com.openminis.app.skillrecord.SkillRecordingPolicy
import com.openminis.app.skillrecord.SkillRecordingPrefs
import com.openminis.app.skillrecord.SkillRecordingStore
import com.openminis.app.skillrecord.SkillReplay
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * [Doro fusion / Ultra skill recording] Live recording + library + replay UI.
 * Sits under the policy-only section in SystemPermissionsScreen. Everything
 * here is local; nothing runs unless the user starts a recording or confirms
 * a replay.
 */
@Composable
fun SkillRecordingWorkbench() {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    var rec by remember { mutableStateOf(SkillRecorder.state()) }
    LaunchedEffect(Unit) {
        while (true) {
            rec = SkillRecorder.state()
            delay(500)
        }
    }
    var skills by remember { mutableStateOf(SkillRecordingStore.load(context)) }
    var message by remember { mutableStateOf<String?>(null) }
    var showLibrary by remember { mutableStateOf(false) }
    var replayBusy by remember { mutableStateOf(false) }
    var replayReport by remember { mutableStateOf<String?>(null) }
    var pendingReplay by remember { mutableStateOf<SkillRecordingStore.Skill?>(null) }
    var pendingDelete by remember { mutableStateOf<SkillRecordingStore.Skill?>(null) }

    val policy = SkillRecordingPrefs.load(context)

    SettingsSection(
        header = stringResource(R.string.skill_wb_section),
        footer = stringResource(R.string.skill_wb_footer),
    ) {
        Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp)) {
            Text(
                text = when {
                    !rec.active -> stringResource(R.string.skill_wb_status_idle)
                    rec.limitReached -> stringResource(
                        R.string.skill_wb_status_limit, rec.maxSteps,
                    )
                    else -> stringResource(
                        R.string.skill_wb_status_recording,
                        rec.packageName.orEmpty(),
                        rec.steps.size,
                        rec.maxSteps,
                    )
                },
                style = MaterialTheme.typography.bodyMedium,
            )
            if (rec.active) {
                val shown = rec.steps.takeLast(8)
                if (shown.isNotEmpty()) {
                    Text(
                        text = stringResource(R.string.skill_wb_steps_preview, shown.size),
                        modifier = Modifier.padding(top = 8.dp),
                        style = MaterialTheme.typography.labelMedium,
                    )
                    for ((i, s) in shown.withIndex()) {
                        Text(
                            text = "${rec.steps.size - shown.size + i + 1}. ${SkillRecordingStore.stepSummary(s)}",
                            style = MaterialTheme.typography.bodySmall,
                            modifier = Modifier.padding(top = 2.dp),
                        )
                    }
                }
                Row(Modifier.padding(top = 8.dp)) {
                    Button(
                        onClick = {
                            val saved = SkillRecorder.stopAndSave(context, "")
                            if (saved == null) {
                                message = context.getString(R.string.skill_wb_nothing_to_save)
                            } else {
                                skills = SkillRecordingStore.load(context)
                                message = context.getString(
                                    R.string.skill_wb_saved, saved.name, saved.steps.size,
                                )
                            }
                            rec = SkillRecorder.state()
                        },
                    ) { Text(stringResource(R.string.skill_wb_stop_save)) }
                    OutlinedButton(
                        onClick = {
                            SkillRecorder.cancel()
                            message = null
                            rec = SkillRecorder.state()
                        },
                        modifier = Modifier.padding(start = 8.dp),
                    ) { Text(stringResource(R.string.skill_wb_cancel)) }
                }
            } else {
                if (policy.packages.isEmpty()) {
                    Text(
                        stringResource(R.string.skill_wb_no_target),
                        modifier = Modifier.padding(top = 6.dp),
                    )
                } else {
                    Text(
                        stringResource(R.string.skill_wb_choose_target),
                        modifier = Modifier.padding(top = 6.dp),
                        style = MaterialTheme.typography.labelMedium,
                    )
                    for (pkg in policy.packages.sorted()) {
                        Row(
                            modifier = Modifier.fillMaxWidth().padding(top = 4.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Button(
                                onClick = {
                                    when (val r = SkillRecorder.start(context, pkg)) {
                                        is SkillRecorder.StartResult.Started -> {
                                            message = null
                                        }
                                        is SkillRecorder.StartResult.Blocked -> {
                                            message = context.getString(
                                                R.string.skill_wb_start_blocked,
                                                r.blockers.joinToString("; ") {
                                                    context.getString(skillBlockName(it))
                                                },
                                            )
                                        }
                                    }
                                    rec = SkillRecorder.state()
                                },
                            ) { Text(stringResource(R.string.skill_wb_start, pkg)) }
                        }
                    }
                }
            }
            Row(Modifier.padding(top = 10.dp), horizontalArrangement = Arrangement.Start) {
                OutlinedButton(onClick = {
                    skills = SkillRecordingStore.load(context)
                    replayReport = null
                    showLibrary = true
                }) { Text(stringResource(R.string.skill_wb_library_button, skills.size)) }
            }
            if (replayBusy) {
                Text(
                    stringResource(R.string.skill_wb_replay_running),
                    modifier = Modifier.padding(top = 8.dp),
                )
            }
            if (message != null) {
                Text(message!!, modifier = Modifier.padding(top = 8.dp))
            }
            if (replayReport != null) {
                Text(replayReport!!, modifier = Modifier.padding(top = 8.dp))
            }
        }
    }

    if (showLibrary) {
        AlertDialog(
            onDismissRequest = { if (!replayBusy) showLibrary = false },
            title = { Text(stringResource(R.string.skill_wb_library_title)) },
            text = {
                Column(
                    Modifier.fillMaxWidth().heightIn(max = 420.dp)
                        .verticalScroll(rememberScrollState()),
                ) {
                    if (skills.isEmpty()) {
                        Text(stringResource(R.string.skill_wb_library_empty))
                    }
                    for (sk in skills) {
                        Text(
                            text = sk.name,
                            style = MaterialTheme.typography.titleSmall,
                            modifier = Modifier.padding(top = 6.dp),
                        )
                        Text(
                            text = context.getString(
                                R.string.skill_wb_skill_meta,
                                sk.packageName,
                                sk.steps.size,
                                SimpleDateFormat("MM-dd HH:mm", Locale.getDefault())
                                    .format(Date(sk.createdAt)),
                            ),
                            style = MaterialTheme.typography.bodySmall,
                        )
                        for ((i, st) in sk.steps.withIndex()) {
                            Text(
                                text = "  ${i + 1}. ${SkillRecordingStore.stepSummary(st)}",
                                style = MaterialTheme.typography.bodySmall,
                            )
                        }
                        Row(Modifier.padding(top = 4.dp)) {
                            Button(
                                onClick = { pendingReplay = sk },
                                enabled = !replayBusy,
                            ) { Text(stringResource(R.string.skill_wb_replay)) }
                            OutlinedButton(
                                onClick = { pendingDelete = sk },
                                enabled = !replayBusy,
                                modifier = Modifier.padding(start = 8.dp),
                            ) { Text(stringResource(R.string.skill_wb_delete)) }
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { showLibrary = false }, enabled = !replayBusy) {
                    Text(stringResource(R.string.skill_wb_close))
                }
            },
        )
    }

    val toReplay = pendingReplay
    if (toReplay != null) {
        AlertDialog(
            onDismissRequest = { pendingReplay = null },
            title = { Text(stringResource(R.string.skill_wb_replay_confirm_title)) },
            text = {
                Text(
                    stringResource(
                        R.string.skill_wb_replay_confirm_body,
                        toReplay.packageName,
                        toReplay.steps.size,
                    ),
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    pendingReplay = null
                    replayBusy = true
                    replayReport = null
                    scope.launch {
                        val (res, fail) = withContext(Dispatchers.IO) {
                            SkillReplay.runAll(context, toReplay) { false }
                        }
                        // [Doro fusion / hand back] after a replay, bring DoroMinis
                        // itself back to the foreground so the user sees the report.
                        runCatching {
                            val launch = context.packageManager.getLaunchIntentForPackage(context.packageName)
                            if (launch != null) {
                                launch.addFlags(
                                    android.content.Intent.FLAG_ACTIVITY_NEW_TASK or
                                        android.content.Intent.FLAG_ACTIVITY_SINGLE_TOP or
                                        android.content.Intent.FLAG_ACTIVITY_REORDER_TO_FRONT,
                                )
                                context.startActivity(launch)
                            }
                        }
                        replayBusy = false
                        replayReport = when {
                            fail != null -> when (fail) {
                                SkillReplay.Fail.POLICY_BLOCKED -> {
                                    val d = SkillRecordingPolicy.canReplay(
                                        SkillRecordingPrefs.load(context),
                                        toReplay.packageName,
                                        toReplay.steps.size,
                                    )
                                    context.getString(
                                        R.string.skill_wb_replay_blocked,
                                        d.blockers.joinToString("; ") {
                                            context.getString(skillBlockName(it))
                                        },
                                    )
                                }
                                SkillReplay.Fail.NO_SERVICE ->
                                    context.getString(R.string.skill_wb_replay_no_service)
                                SkillReplay.Fail.NOT_FOREGROUND ->
                                    context.getString(R.string.skill_wb_replay_not_fg)
                                SkillReplay.Fail.NO_LAUNCH_INTENT ->
                                    context.getString(R.string.skill_wb_replay_no_intent)
                                SkillReplay.Fail.STEP_FAILED ->
                                    context.getString(R.string.skill_wb_replay_running)
                            }
                            res != null -> {
                                val ok = res.outcomes.count { it.ok }
                                val head = context.getString(
                                    R.string.skill_wb_replay_report_title,
                                    ok,
                                    toReplay.steps.size,
                                )
                                val lines = res.outcomes.map { o ->
                                    "${o.index + 1}. ${replayOutcomeLabel(context, o)}"
                                }
                                val stop = res.stopCode?.let {
                                    context.getString(R.string.skill_wb_replay_stopped, it)
                                }
                                (listOfNotNull(head, stop) + lines).joinToString("\n")
                            }
                            else -> context.getString(R.string.skill_wb_replay_running)
                        }
                    }
                }) { Text(stringResource(R.string.skill_wb_replay_ok)) }
            },
            dismissButton = {
                TextButton(onClick = { pendingReplay = null }) {
                    Text(stringResource(R.string.skill_wb_replay_cancel))
                }
            },
        )
    }

    val toDelete = pendingDelete
    if (toDelete != null) {
        AlertDialog(
            onDismissRequest = { pendingDelete = null },
            title = { Text(stringResource(R.string.skill_wb_delete_confirm_title)) },
            text = { Text(stringResource(R.string.skill_wb_delete_confirm_body, toDelete.name)) },
            confirmButton = {
                TextButton(onClick = {
                    SkillRecordingStore.delete(context, toDelete.id)
                    skills = SkillRecordingStore.load(context)
                    pendingDelete = null
                }) { Text(stringResource(R.string.skill_wb_delete)) }
            },
            dismissButton = {
                TextButton(onClick = { pendingDelete = null }) {
                    Text(stringResource(R.string.skill_wb_replay_cancel))
                }
            },
        )
    }
}

private fun skillBlockName(b: SkillRecordingPolicy.Blocker): Int = when (b) {
    SkillRecordingPolicy.Blocker.DISABLED -> R.string.skill_record_blocker_disabled
    SkillRecordingPolicy.Blocker.EMPTY_ALLOWLIST -> R.string.skill_record_blocker_empty_allowlist
    SkillRecordingPolicy.Blocker.NO_FOREGROUND_PACKAGE -> R.string.skill_record_blocker_no_foreground
    SkillRecordingPolicy.Blocker.PACKAGE_NOT_ALLOWED ->
        R.string.skill_record_blocker_package_not_allowed
    SkillRecordingPolicy.Blocker.NO_STEPS -> R.string.skill_record_blocker_no_steps
    SkillRecordingPolicy.Blocker.STEP_LIMIT -> R.string.skill_record_blocker_step_limit
}

private fun replayOutcomeLabel(context: android.content.Context, o: SkillReplay.Outcome): String {
    if (!o.ok) return context.getString(R.string.skill_wb_outcome_fail, o.code.removePrefix("fail:"))
    val viaBack = o.code.endsWith(":after-back")
    val base = o.code.removeSuffix(":after-back")
    val label = when (base) {
        "tap:node" -> context.getString(R.string.skill_wb_outcome_tap_node)
        "tap:node-coord" -> context.getString(R.string.skill_wb_outcome_tap_node_coord)
        "tap:coord" -> context.getString(R.string.skill_wb_outcome_tap_coord)
        "input:set" -> context.getString(R.string.skill_wb_outcome_input_set)
        "scroll:ok" -> context.getString(R.string.skill_wb_outcome_scroll)
        "back:ok" -> context.getString(R.string.skill_wb_outcome_back)
        "wait:ok" -> context.getString(R.string.skill_wb_outcome_wait)
        else -> context.getString(R.string.skill_wb_outcome_ok, base)
    }
    return if (viaBack) context.getString(R.string.skill_wb_outcome_via_back, label) else label
}
