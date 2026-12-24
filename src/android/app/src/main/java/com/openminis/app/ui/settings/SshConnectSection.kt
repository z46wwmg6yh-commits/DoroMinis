package com.openminis.app.ui.settings

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import com.openminis.app.R
import com.openminis.app.ssh.SshClient
import com.openminis.app.ssh.SshConnectPrefs
import com.openminis.app.ssh.SshHost
import com.openminis.app.ssh.SshHostConfigStore
import kotlinx.coroutines.launch

/**
 * [Doro fusion] REAL SSH connection UI (sshj), appended to the Git panel page.
 *
 * Trust on first use: 探测 shows the host key fingerprint; 信任并保存 stores it.
 * Later runs verify the same fingerprint and refuse a changed key. The
 * password is stored Android-Keystore-encrypted. Only the command the user
 * typed into the field below is executed — nothing comes from a model.
 */
@Composable
fun SshConnectSection() {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val hosts = remember { SshHostConfigStore.load(context) }
    var selected by remember { mutableStateOf<SshHost?>(null) }
    var password by remember { mutableStateOf("") }
    var command by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var note by remember { mutableStateOf<String?>(null) }
    var confirmCommit by remember { mutableStateOf(false) }

    SettingsSection(
        header = stringResource(R.string.ssh_connect_section),
        footer = stringResource(R.string.ssh_connect_footer),
    ) {
        Column(Modifier.fillMaxWidth().padding(16.dp)) {
            if (hosts.isEmpty()) {
                Text(stringResource(R.string.ssh_connect_no_hosts))
            }
            for (h in hosts) {
                val active = selected?.alias == h.alias
                TextButton(enabled = !busy, onClick = {
                    selected = h
                    password = ""
                    note = null
                }) {
                    Text((if (active) "● " else "○ ") + h.alias + " · " + h.host + ":" + h.port + " · " + h.user)
                }
            }
            val h = selected
            if (h != null) {
                val savedFp = remember(h.alias) { SshConnectPrefs.fingerprint(context, h.alias) }
                Text(
                    if (savedFp != null) stringResource(R.string.ssh_connect_trusted, savedFp)
                    else stringResource(R.string.ssh_connect_untrusted),
                    style = MaterialTheme.typography.bodySmall,
                )
                OutlinedTextField(
                    value = password,
                    onValueChange = { password = it.take(200) },
                    singleLine = true,
                    visualTransformation = PasswordVisualTransformation(),
                    label = { Text(stringResource(R.string.ssh_connect_password)) },
                    modifier = Modifier.fillMaxWidth().padding(top = 8.dp),
                    enabled = !busy,
                )
                Row(Modifier.padding(top = 8.dp)) {
                    OutlinedButton(enabled = !busy, onClick = {
                        busy = true
                        note = null
                        scope.launch {
                            val res = SshClient.probe(h.host, h.port)
                            note = if (res.ok) {
                                "${context.getString(R.string.ssh_connect_fp_prefix)} ${res.text}"
                            } else res.text
                            busy = false
                        }
                    }) { Text(stringResource(R.string.ssh_connect_probe)) }
                    OutlinedButton(enabled = !busy && !note.isNullOrBlank(), modifier = Modifier.padding(start = 8.dp), onClick = {
                        // The probe result shows as "指纹前缀 SHA256:..."; keep only the fingerprint.
                        val fp = note?.substringAfter("SHA256:", "").orEmpty()
                        if (fp.isNotBlank()) {
                            SshConnectPrefs.setFingerprint(context, h.alias, "SHA256:" + fp.trim())
                            note = context.getString(R.string.ssh_connect_fp_saved)
                        }
                    }) { Text(stringResource(R.string.ssh_connect_trust)) }
                }
                OutlinedTextField(
                    value = command,
                    onValueChange = { command = it.take(500) },
                    singleLine = true,
                    label = { Text(stringResource(R.string.ssh_connect_command)) },
                    modifier = Modifier.fillMaxWidth().padding(top = 8.dp),
                    enabled = !busy,
                )
                if (!confirmCommit) {
                    Button(
                        enabled = !busy && command.isNotBlank() && password.isNotBlank() && savedFp != null,
                        modifier = Modifier.padding(top = 8.dp),
                        onClick = { confirmCommit = true },
                    ) { Text(stringResource(R.string.ssh_connect_run)) }
                }
                if (busy) Text(stringResource(R.string.ssh_connect_running), modifier = Modifier.padding(top = 4.dp))
            }
            note?.let { Text(it, modifier = Modifier.padding(top = 8.dp)) }
        }
    }

    val h = selected
    if (confirmCommit && h != null) {
        AlertDialog(
            onDismissRequest = { confirmCommit = false },
            title = { Text(stringResource(R.string.ssh_connect_confirm_title)) },
            text = { Text(stringResource(R.string.ssh_connect_confirm_body, h.alias, h.host, command.trim())) },
            confirmButton = {
                TextButton(onClick = {
                    confirmCommit = false
                    SshConnectPrefs.setPassword(context, h.alias, password)
                    val fp = SshConnectPrefs.fingerprint(context, h.alias)
                    val cmd = command.trim()
                    busy = true
                    note = null
                    scope.launch {
                        val res = SshClient.run(h.host, h.port, h.user, password, fp, cmd)
                        note = res.text
                        busy = false
                    }
                }) { Text(stringResource(R.string.ssh_connect_confirm_go)) }
            },
            dismissButton = { TextButton(onClick = { confirmCommit = false }) { Text(stringResource(R.string.group_chat_cancel)) } },
        )
    }
}
