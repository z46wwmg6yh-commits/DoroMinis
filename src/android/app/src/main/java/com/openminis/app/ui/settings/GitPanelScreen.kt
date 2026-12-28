package com.openminis.app.ui.settings

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.openminis.app.R
import com.openminis.app.git.GitPanelPolicy
import com.openminis.app.git.GitPanelService
import kotlinx.coroutines.launch

/**
 * [Doro fusion / Ultra git panel] READ-ONLY slice.
 *
 * Lists per-session workspaces that contain a `.git` entry and shows branch +
 * status, diff stat, diff and recent commits through the sandbox `git` binary.
 * There are no stage/commit/push/pull controls: those write paths are not
 * implemented at all, and the page footer says so instead of offering buttons
 * that silently do nothing.
 */
@Composable
fun GitPanelScreen(onBack: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var repos by remember {
        mutableStateOf(GitPanelService.discoverRepos(context.applicationContext.filesDir))
    }
    var selected by remember { mutableStateOf<String?>(null) }
    var summary by remember { mutableStateOf<String?>(null) }
    var output by remember { mutableStateOf<String?>(null) }
    var busy by remember { mutableStateOf(false) }
    // [Doro fusion] Local commit (confirm dialog first; nothing is pushed).
    var commitMsg by remember { mutableStateOf("") }
    var commitConfirm by remember { mutableStateOf(false) }
    var commitNote by remember { mutableStateOf<String?>(null) }
    // [Doro fusion] Push / pull against an already-configured remote.
    var remote by remember { mutableStateOf("origin") }
    var syncPush by remember { mutableStateOf(true) }
    var syncConfirm by remember { mutableStateOf(false) }
    var syncNote by remember { mutableStateOf<String?>(null) }
    val clipboard = LocalClipboardManager.current

    fun run(command: GitPanelPolicy.ReadOnlyCommand) {
        val repo = selected ?: return
        busy = true
        scope.launch {
            val result = GitPanelService.run(context.applicationContext, repo, command)
            output = result.text
            if (command == GitPanelPolicy.ReadOnlyCommand.STATUS) {
                summary = if (result.ok) GitPanelPolicy.summarizeStatus(result.text) else null
            }
            busy = false
        }
    }

    SettingsScaffold(title = stringResource(R.string.git_panel_title), onBack = onBack) {
        SettingsSection(
            header = stringResource(R.string.git_panel_section_repos),
            footer = stringResource(R.string.git_panel_repos_footer),
        ) {
            Column(Modifier.fillMaxWidth().padding(16.dp)) {
                Row {
                    TextButton(onClick = {
                        repos = GitPanelService.discoverRepos(context.applicationContext.filesDir)
                        selected = null
                        summary = null
                        output = null
                    }) { Text(stringResource(R.string.git_panel_rescan)) }
                }
                if (repos.isEmpty()) {
                    Text(stringResource(R.string.git_panel_no_repos))
                } else {
                    for (repo in repos) {
                        val active = repo.name == selected
                        Row(verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
                            TextButton(
                                enabled = !busy,
                                onClick = {
                                    selected = repo.name
                                    summary = null
                                    output = null
                                    run(GitPanelPolicy.ReadOnlyCommand.STATUS)
                                },
                            ) {
                                Text((if (active) "● " else "○ ") + repo.name.take(8))
                            }
                            // [Doro fusion] Copy this repo's workspace path.
                            TextButton(onClick = { clipboard.setText(AnnotatedString(repo.path)) }) {
                                Text(stringResource(R.string.git_panel_copy_path))
                            }
                        }
                    }
                }
            }
        }

        SettingsSection(
            header = stringResource(R.string.git_panel_section_read),
            footer = stringResource(R.string.git_panel_read_footer),
        ) {
            Column(Modifier.fillMaxWidth().padding(16.dp)) {
                if (selected == null) {
                    Text(stringResource(R.string.git_panel_pick_repo))
                } else {
                    summary?.let { sum ->
                        Row(verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
                            Text(sum, modifier = Modifier.weight(1f).padding(bottom = 8.dp))
                            // [Doro fusion] Copy the parsed status summary.
                            TextButton(onClick = { clipboard.setText(AnnotatedString(sum)) }) {
                                Text(stringResource(R.string.git_panel_copy_summary))
                            }
                        }
                    }
                    Row {
                        Button(enabled = !busy, onClick = { run(GitPanelPolicy.ReadOnlyCommand.STATUS) }) {
                            Text(stringResource(R.string.git_panel_status))
                        }
                        TextButton(enabled = !busy, onClick = { run(GitPanelPolicy.ReadOnlyCommand.DIFF_STAT) }) {
                            Text(stringResource(R.string.git_panel_diff_stat))
                        }
                    }
                    Row {
                        TextButton(enabled = !busy, onClick = { run(GitPanelPolicy.ReadOnlyCommand.DIFF) }) {
                            Text(stringResource(R.string.git_panel_diff))
                        }
                        TextButton(enabled = !busy, onClick = { run(GitPanelPolicy.ReadOnlyCommand.LOG) }) {
                            Text(stringResource(R.string.git_panel_log))
                        }
                    }
                }
                if (busy) Text(stringResource(R.string.git_panel_loading))
                // [Doro fusion] Local commit of all changes in the selected repo.
                if (selected != null) {
                    OutlinedTextField(
                        value = commitMsg,
                        onValueChange = { commitMsg = it.take(500) },
                        singleLine = true,
                        label = { Text(stringResource(R.string.git_panel_commit_msg)) },
                        modifier = Modifier.fillMaxWidth().padding(top = 8.dp),
                        enabled = !busy,
                    )
                    Button(
                        enabled = !busy && commitMsg.isNotBlank(),
                        modifier = Modifier.padding(top = 6.dp),
                        onClick = { commitConfirm = true },
                    ) { Text(stringResource(R.string.git_panel_commit)) }
                    commitNote?.let { Text(it, modifier = Modifier.padding(top = 6.dp)) }
                    OutlinedTextField(
                        value = remote,
                        onValueChange = { remote = it.take(40); syncNote = null },
                        singleLine = true,
                        label = { Text(stringResource(R.string.git_panel_remote)) },
                        modifier = Modifier.fillMaxWidth().padding(top = 8.dp),
                        enabled = !busy,
                    )
                    Row(Modifier.padding(top = 6.dp)) {
                        Button(
                            enabled = !busy && GitPanelPolicy.isSafeRemoteName(remote),
                            onClick = { syncPush = true; syncConfirm = true },
                        ) { Text(stringResource(R.string.git_panel_push)) }
                        OutlinedButton(
                            enabled = !busy && GitPanelPolicy.isSafeRemoteName(remote),
                            modifier = Modifier.padding(start = 8.dp),
                            onClick = { syncPush = false; syncConfirm = true },
                        ) { Text(stringResource(R.string.git_panel_pull)) }
                        TextButton(
                            enabled = !busy,
                            onClick = {
                                if (selected != null) {
                                    busy = true
                                    syncNote = null
                                    scope.launch {
                                        val res = GitPanelService.remotes(context.applicationContext, selected!!)
                                        syncNote = res.text
                                        busy = false
                                    }
                                }
                            },
                        ) { Text(stringResource(R.string.git_panel_show_remotes)) }
                    }
                    Text(
                        stringResource(R.string.git_panel_sync_hint),
                        modifier = Modifier.padding(top = 4.dp),
                    )
                    syncNote?.let { Text(it, modifier = Modifier.padding(top = 6.dp)) }
                }
                output?.let { out ->
                    Text(out, modifier = Modifier.padding(top = 8.dp))
                    // [Doro fusion] Copy the last read-only command output.
                    TextButton(onClick = { clipboard.setText(AnnotatedString(out)) }) {
                        Text(stringResource(R.string.git_panel_copy_output))
                    }
                }
            }
        }

        // [Doro fusion / Rikka SSH workspace] Read-only host metadata list and
        // template import. Appended here so no new route or settings row is
        // needed; it opens no connection and stores no credential.
        SshHostsSection()
        // [Doro fusion] REAL SSH connect (sshj): probe fingerprint → trust → run.
        SshConnectSection()

        // [Doro fusion / checkpoint] Restorable pre-write snapshots.
        CheckpointSection()
    }

    // Push / pull confirmation dialog.
    if (syncConfirm) {
        val repo = selected
        AlertDialog(
            onDismissRequest = { syncConfirm = false },
            title = {
                Text(stringResource(if (syncPush) R.string.git_panel_push else R.string.git_panel_pull))
            },
            text = {
                Text(
                    stringResource(
                        if (syncPush) R.string.git_panel_push_confirm_body
                        else R.string.git_panel_pull_confirm_body,
                        repo.orEmpty(), remote.trim(),
                    ),
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    syncConfirm = false
                    if (repo != null) {
                        busy = true
                        syncNote = null
                        val push = syncPush
                        val r = remote.trim()
                        scope.launch {
                            val res = GitPanelService.sync(context.applicationContext, repo, r, push)
                            syncNote = res.text
                            busy = false
                            run(GitPanelPolicy.ReadOnlyCommand.STATUS)
                        }
                    }
                }) { Text(stringResource(R.string.git_panel_sync_go)) }
            },
            dismissButton = { TextButton(onClick = { syncConfirm = false }) { Text(stringResource(R.string.group_chat_cancel)) } },
        )
    }

    // Commit confirmation dialog.
    if (commitConfirm) {
        val repo = selected
        AlertDialog(
            onDismissRequest = { commitConfirm = false },
            title = { Text(stringResource(R.string.git_panel_commit_confirm_title)) },
            text = { Text(stringResource(R.string.git_panel_commit_confirm_body, repo.orEmpty(), commitMsg.trim())) },
            confirmButton = {
                TextButton(onClick = {
                    commitConfirm = false
                    if (repo != null) {
                        busy = true
                        commitNote = null
                        scope.launch {
                            val res = GitPanelService.commit(context.applicationContext, repo, commitMsg)
                            commitNote = res.text
                            commitMsg = ""
                            busy = false
                            run(GitPanelPolicy.ReadOnlyCommand.STATUS)
                        }
                    }
                }) { Text(stringResource(R.string.git_panel_commit_go)) }
            },
            dismissButton = { TextButton(onClick = { commitConfirm = false }) { Text(stringResource(R.string.group_chat_cancel)) } },
        )
    }
}
