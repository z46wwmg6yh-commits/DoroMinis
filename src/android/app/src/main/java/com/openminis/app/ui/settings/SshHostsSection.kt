package com.openminis.app.ui.settings

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import com.openminis.app.R
import com.openminis.app.ssh.SshHostConfigStore
import com.openminis.app.ssh.SshHostPolicy
import com.openminis.app.ui.components.DialogTextField
import com.openminis.app.ui.components.MinisTextButton

/**
 * [Doro fusion / Rikka SSH workspace] READ-ONLY host list + template import,
 * embedded in the existing Git panel screen (no new route, no settings row).
 *
 * What it does: keeps alias / address / port / user / note for hosts the user
 * typed, shows them, imports them from a plain-text template and lets the user
 * remove one or clear the list.
 *
 * What it never does: no connection is opened, no ssh command or library is
 * called, no known-host fingerprint is fetched or trusted, no notification or
 * background service is used, and NO credential is stored — there is no field
 * for a password, passphrase or key, and template lines that look like secrets
 * are rejected. Real credentials stay with the system secure storage and an
 * explicit user confirmation in a later batch.
 */
@Composable
fun SshHostsSection() {
    val context = LocalContext.current
    var hosts by remember { mutableStateOf(SshHostConfigStore.load(context)) }
    var showImport by remember { mutableStateOf(false) }
    var note by remember { mutableStateOf<String?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    var rejected by remember { mutableStateOf<List<SshHostPolicy.Rejected>>(emptyList()) }

    SettingsSection(
        header = stringResource(R.string.ssh_hosts_section),
        footer = stringResource(R.string.ssh_hosts_footer),
    ) {
        note?.let { text ->
            Text(
                text,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.primary,
                modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
            )
        }
        error?.let { text ->
            Text(
                text,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.error,
                modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
            )
        }
        if (hosts.isEmpty()) {
            Text(
                stringResource(R.string.ssh_hosts_empty),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp),
            )
        }
        hosts.forEach { host ->
            Column(modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 10.dp)) {
                Text(
                    host.alias,
                    style = MaterialTheme.typography.titleSmall,
                    color = MaterialTheme.colorScheme.onSurface,
                )
                Text(
                    SshHostPolicy.describe(host),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(top = 2.dp),
                )
                if (host.note.isNotBlank()) {
                    Text(
                        host.note,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(top = 2.dp),
                    )
                }
                MinisTextButton(onClick = {
                    hosts = SshHostConfigStore.remove(context, host.alias)
                    note = null
                    error = null
                    rejected = emptyList()
                }) { Text(stringResource(R.string.ssh_hosts_remove)) }
            }
        }
        if (hosts.isNotEmpty()) {
            MinisTextButton(onClick = {
                SshHostConfigStore.clear(context)
                hosts = emptyList()
                note = null
                error = null
                rejected = emptyList()
            }) { Text(stringResource(R.string.ssh_hosts_clear)) }
        }
        MinisTextButton(onClick = { showImport = true }) {
            Text(stringResource(R.string.ssh_hosts_import))
        }
        if (rejected.isNotEmpty()) {
            Text(
                stringResource(R.string.ssh_hosts_rejected_header, rejected.size),
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp),
            )
            for (item in rejected) {
                Text(
                    stringResource(
                        R.string.ssh_hosts_rejected_line,
                        item.lineNumber,
                        context.getString(sshHostErrorText(item.error)),
                    ),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 2.dp),
                )
            }
        }
    }

    if (showImport) {
        var text by remember { mutableStateOf("") }
        var dialogError by remember { mutableStateOf<String?>(null) }
        AlertDialog(
            onDismissRequest = { showImport = false },
            title = { Text(stringResource(R.string.ssh_hosts_dialog_title)) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        stringResource(R.string.ssh_hosts_dialog_instruction),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Text(
                        stringResource(R.string.ssh_hosts_dialog_example),
                        style = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace),
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    DialogTextField(
                        value = text,
                        onValueChange = { text = it; dialogError = null },
                        placeholder = stringResource(R.string.ssh_hosts_dialog_hint),
                        singleLine = false,
                        modifier = Modifier.height(160.dp),
                        textStyle = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace),
                    )
                    dialogError?.let {
                        Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
                    }
                }
            },
            confirmButton = {
                MinisTextButton(
                    enabled = text.isNotBlank(),
                    onClick = {
                        if (text.length > SshHostPolicy.MAX_TEMPLATE_CHARS) {
                            dialogError = context.getString(R.string.ssh_hosts_err_too_large)
                            return@MinisTextButton
                        }
                        val outcome = SshHostConfigStore.importTemplate(context, text)
                        hosts = outcome.hosts
                        rejected = outcome.rejected
                        val parts = ArrayList<String>()
                        parts.add(context.getString(R.string.ssh_hosts_result_added, outcome.added))
                        if (outcome.duplicates > 0) {
                            parts.add(context.getString(R.string.ssh_hosts_result_duplicates, outcome.duplicates))
                        }
                        if (outcome.overLimit > 0) {
                            parts.add(context.getString(R.string.ssh_hosts_result_over_limit, outcome.overLimit))
                        }
                        if (outcome.rejected.isNotEmpty()) {
                            parts.add(context.getString(R.string.ssh_hosts_result_rejected, outcome.rejected.size))
                        }
                        note = parts.joinToString(" ")
                        error = null
                        showImport = false
                    },
                ) { Text(stringResource(R.string.ssh_hosts_import_confirm)) }
            },
            dismissButton = {
                MinisTextButton(onClick = { showImport = false }) { Text(stringResource(R.string.cancel)) }
            },
        )
    }
}

/** Map a policy [SshHostPolicy.Error] to its string resource. */
private fun sshHostErrorText(error: SshHostPolicy.Error): Int = when (error) {
    SshHostPolicy.Error.ALIAS_BLANK -> R.string.ssh_hosts_err_alias_blank
    SshHostPolicy.Error.ALIAS_TOO_LONG -> R.string.ssh_hosts_err_alias_long
    SshHostPolicy.Error.ALIAS_INVALID -> R.string.ssh_hosts_err_alias_invalid
    SshHostPolicy.Error.HOST_BLANK -> R.string.ssh_hosts_err_host_blank
    SshHostPolicy.Error.HOST_TOO_LONG -> R.string.ssh_hosts_err_host_long
    SshHostPolicy.Error.HOST_INVALID -> R.string.ssh_hosts_err_host_invalid
    SshHostPolicy.Error.PORT_INVALID -> R.string.ssh_hosts_err_port
    SshHostPolicy.Error.USER_TOO_LONG -> R.string.ssh_hosts_err_user
    SshHostPolicy.Error.USER_INVALID -> R.string.ssh_hosts_err_user
    SshHostPolicy.Error.NOTE_TOO_LONG -> R.string.ssh_hosts_err_note
    SshHostPolicy.Error.LIMIT_REACHED -> R.string.ssh_hosts_err_limit
    SshHostPolicy.Error.DUPLICATE_ALIAS -> R.string.ssh_hosts_err_duplicate
    SshHostPolicy.Error.LINE_TOO_LONG -> R.string.ssh_hosts_err_line_long
    SshHostPolicy.Error.CREDENTIAL_NOT_ALLOWED -> R.string.ssh_hosts_err_credential
    SshHostPolicy.Error.WRONG_FIELD_COUNT -> R.string.ssh_hosts_err_fields
}
