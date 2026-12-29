package com.openminis.app.ui.settings

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.Row
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.Alignment
import com.openminis.app.R
import io.github.nanomuse.hub.Hub
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * [P4/hub] Minimal settings screen for the device hub. Off by default; the
 * endpoint and the account token are entered by hand and the token is kept in
 * EncryptedSharedPreferences (Hub.setToken). No sign-in flow is ported.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun HubSettingsScreen(onBack: () -> Unit) {
    val context = LocalContext.current
    var enabled by remember { mutableStateOf(Hub.enabled(context)) }
    var remote by remember { mutableStateOf(Hub.remoteControl(context)) }
    var endpoint by rememberSaveable { mutableStateOf(Hub.endpoint(context)) }
    var token by rememberSaveable { mutableStateOf("") }
    var saved by remember { mutableStateOf(false) }
    var hasToken by remember { mutableStateOf(Hub.token(context) != null) }
    val connected by Hub.connected.collectAsState()
    val devices by Hub.devices.collectAsState()
    val detail by Hub.detail.collectAsState()
    val others = devices.filter { it.id != Hub.deviceId(context) && it.kind != "web" }

    LaunchedEffect(saved) {
        if (saved) {
            kotlinx.coroutines.delay(1200)
            saved = false
        }
    }

    SettingsScaffold(title = stringResource(R.string.hub_title), onBack = onBack) {
        Column(modifier = Modifier.padding(horizontal = 16.dp)) {
            SettingsSection(header = null) {
                SettingsSwitchRow(
                    title = stringResource(R.string.hub_enabled_title),
                    subtitle = stringResource(R.string.hub_enabled_subtitle),
                    checked = enabled,
                    onCheckedChange = { value ->
                        enabled = value
                        Hub.setEnabled(context, value)
                    },
                    showDivider = true,
                )
                SettingsSwitchRow(
                    title = stringResource(R.string.hub_remote_title),
                    subtitle = stringResource(R.string.hub_remote_subtitle),
                    checked = remote,
                    onCheckedChange = { value ->
                        remote = value
                        Hub.setRemoteControl(context, value)
                    },
                    showDivider = false,
                )
            }

            Spacer(modifier = Modifier.height(16.dp))
            Text(
                text = stringResource(R.string.hub_endpoint_label),
                style = MaterialTheme.typography.labelLarge,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Spacer(modifier = Modifier.height(6.dp))
            OutlinedTextField(
                value = endpoint,
                onValueChange = { endpoint = it.take(200) },
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
            )

            Spacer(modifier = Modifier.height(14.dp))
            Text(
                text = stringResource(R.string.hub_token_label),
                style = MaterialTheme.typography.labelLarge,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Spacer(modifier = Modifier.height(6.dp))
            OutlinedTextField(
                value = token,
                onValueChange = { token = it.take(200) },
                singleLine = true,
                visualTransformation = PasswordVisualTransformation(),
                placeholder = {
                    Text(stringResource(if (hasToken) R.string.hub_token_keep_hint else R.string.hub_token_label))
                },
                modifier = Modifier.fillMaxWidth(),
            )

            Spacer(modifier = Modifier.height(14.dp))
            Button(
                onClick = {
                    Hub.setEndpoint(context, endpoint)
                    if (token.isNotBlank()) Hub.setToken(context, token)
                    token = ""
                    hasToken = Hub.token(context) != null
                    if (enabled && (Hub.token(context)?.isNotBlank() == true)) Hub.restart(context)
                    saved = true
                },
                modifier = Modifier.fillMaxWidth(),
            ) {
                Text(stringResource(R.string.hub_save))
            }

            Spacer(modifier = Modifier.height(14.dp))
            SettingsSection(header = stringResource(R.string.hub_section_status)) {
                Column(modifier = Modifier.padding(16.dp)) {
                    val statusText = when {
                        connected -> stringResource(R.string.hub_status_connected)
                        enabled && !hasToken && token.isBlank() -> stringResource(R.string.hub_status_need_token)
                        enabled -> stringResource(R.string.hub_status_connecting)
                        else -> stringResource(R.string.hub_status_off)
                    }
                    Text(text = statusText, style = MaterialTheme.typography.bodyMedium)
                    if (detail.isNotBlank()) {
                        Text(
                            text = detail,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    Spacer(modifier = Modifier.height(6.dp))
                    Text(
                        text = stringResource(R.string.hub_device_id, Hub.deviceId(context)),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }

            Spacer(modifier = Modifier.height(14.dp))
            SettingsSection(header = stringResource(R.string.hub_devices_title)) {
                Column(modifier = Modifier.padding(16.dp)) {
                    if (others.isEmpty()) {
                        Text(
                            text = stringResource(R.string.hub_devices_empty),
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    } else {
                        for (d in others) {
                            Text(
                                text = "${d.name} · ${d.kind} · " +
                                    stringResource(if (d.online) R.string.hub_device_online else R.string.hub_device_offline),
                                style = MaterialTheme.typography.bodyMedium,
                            )
                        }
                    }
                }
            }

            Spacer(modifier = Modifier.height(14.dp))
            // [Doro fusion / nanoMuse cloud account - first slice] The account
            // key derived from the hub token (never the token itself). Signed
            // out = local. Data scoping itself is not wired yet.
            val accountKey = com.openminis.app.account.AccountScope.key(null, io.github.nanomuse.hub.Hub.token(context))
            SettingsSection(
                header = stringResource(R.string.hub_account_title),
                footer = stringResource(R.string.hub_account_footer),
            ) {
                Column(modifier = Modifier.padding(16.dp)) {
                    Text(
                        text = stringResource(R.string.hub_account_key, com.openminis.app.account.AccountScope.keyLabel(accountKey)),
                        style = MaterialTheme.typography.bodyMedium,
                    )
                    // [Doro fusion / cloud account] Read-only inventory of the
                    // paths that belong to the account (memory, feed, goals,
                    // avatar, shared). Nothing is moved or deleted here.
                    val present = remember(accountKey) {
                        com.openminis.app.account.AccountPathsPolicy
                            .inventory(context.applicationContext.filesDir)
                            .filter { it.exists }
                    }
                    val total = present.fold(0L) { acc, e -> acc + e.bytes }
                    Text(
                        text = stringResource(
                            R.string.hub_account_data,
                            present.size,
                            com.openminis.app.account.AccountPathsPolicy.sizeLabel(total),
                        ),
                        style = MaterialTheme.typography.bodyMedium,
                        modifier = Modifier.padding(top = 6.dp),
                    )
                    present.forEach { e ->
                        Text(
                            text = "• " + e.rel + " · " +
                                com.openminis.app.account.AccountPathsPolicy.sizeLabel(e.bytes),
                            style = MaterialTheme.typography.bodySmall,
                        )
                    }
                    // [Doro fusion / cloud account] What a switch to another
                    // account would put aside. Plan only: nothing is moved.
                    if (accountKey != com.openminis.app.account.AccountScope.LOCAL) {
                        val plan = remember(accountKey) {
                            com.openminis.app.account.AccountPathsPolicy
                                .putAsidePlan(context.applicationContext.filesDir, accountKey)
                        }
                        if (plan.isNotEmpty()) {
                            Text(
                                text = stringResource(R.string.hub_account_put_aside, plan.size),
                                style = MaterialTheme.typography.bodySmall,
                                modifier = Modifier.padding(top = 6.dp),
                            )
                            plan.forEach { (from, to) ->
                                Text(
                                    text = "  " + from + " → " + to,
                                    style = MaterialTheme.typography.bodySmall,
                                )
                            }
                        }
                    }
                    // [Doro fusion / cloud account] Dry run: put the data aside
                    // and immediately bring it back, so the rename path is
                    // exercised for real without leaving anything moved.
                    if (accountKey != com.openminis.app.account.AccountScope.LOCAL) {
                        var dryConfirm by remember { mutableStateOf(false) }
                        var dryResult by remember { mutableStateOf<String?>(null) }
                        val dryScope = rememberCoroutineScope()
                        TextButton(onClick = { dryConfirm = true }) {
                            Text(stringResource(R.string.hub_account_dry_run))
                        }
                        dryResult?.let { r ->
                            Text(r, style = MaterialTheme.typography.bodySmall)
                        }
                        if (dryConfirm) {
                            AlertDialog(
                                onDismissRequest = { dryConfirm = false },
                                title = { Text(stringResource(R.string.hub_account_dry_run_title)) },
                                text = { Text(stringResource(R.string.hub_account_dry_run_body)) },
                                confirmButton = {
                                    TextButton(onClick = {
                                        dryConfirm = false
                                        dryScope.launch {
                                            dryResult = withContext(Dispatchers.IO) {
                                                val dir = context.applicationContext.filesDir
                                                val a = com.openminis.app.account.AccountFileMover.putAside(dir, accountKey)
                                                val b = com.openminis.app.account.AccountFileMover.bringBack(dir, accountKey)
                                                context.getString(
                                                    R.string.hub_account_dry_run_result,
                                                    a.moved.size, b.moved.size, a.failed.size + b.failed.size,
                                                )
                                            }
                                        }
                                    }) { Text(stringResource(R.string.hub_account_dry_run_go)) }
                                },
                                dismissButton = {
                                    TextButton(onClick = { dryConfirm = false }) {
                                        Text(stringResource(R.string.hub_account_dry_run_cancel))
                                    }
                                },
                            )
                        }
                    }
                }
            }

            Spacer(modifier = Modifier.height(14.dp))
            // [Doro fusion / hub persistent tasks] records that survive restarts.
            var taskLog by remember { mutableStateOf(io.github.nanomuse.hub.HubTaskLog.load(context)) }
            SettingsSection(header = stringResource(R.string.hub_tasks_title)) {
                Column(modifier = Modifier.padding(16.dp)) {
                    if (taskLog.isEmpty()) {
                        Text(
                            text = stringResource(R.string.hub_tasks_empty),
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    } else {
                        val fmt = java.text.SimpleDateFormat("MM-dd HH:mm", java.util.Locale.US)
                        for (t in taskLog.reversed()) {
                            Text(
                                text = "${t.sender.ifBlank { "?" }} · ${t.status} · " +
                                    fmt.format(java.util.Date(t.startedAt)),
                                style = MaterialTheme.typography.bodySmall,
                            )
                        }
                        TextButton(onClick = {
                            io.github.nanomuse.hub.HubTaskLog.clear(context)
                            taskLog = emptyList()
                        }) { Text(stringResource(R.string.hub_tasks_clear)) }
                    }
                }
            }

            Spacer(modifier = Modifier.height(14.dp))
            // [Doro fusion / hub approval gate] Devices approved on this phone
            // may send tasks; unapproved ones wait here for the user's decision.
            var grants by remember { mutableStateOf(io.github.nanomuse.hub.HubGrantsStore.grants(context)) }
            var pending by remember { mutableStateOf(io.github.nanomuse.hub.HubGrantsStore.pending(context)) }
            SettingsSection(
                header = stringResource(R.string.hub_grants_title),
                footer = stringResource(R.string.hub_grants_footer),
            ) {
                Column(modifier = Modifier.padding(16.dp)) {
                    if (pending.isEmpty()) {
                        Text(
                            text = stringResource(R.string.hub_grants_pending_empty),
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    for (req in pending) {
                        Column(modifier = Modifier.padding(top = 6.dp)) {
                            Text(
                                text = stringResource(R.string.hub_grants_pending_item, req.name.ifBlank { req.id }, req.text),
                                style = MaterialTheme.typography.bodyMedium,
                            )
                            Row {
                                TextButton(onClick = {
                                    io.github.nanomuse.hub.HubGrantsStore.approve(context, req.id, req.name)
                                    grants = io.github.nanomuse.hub.HubGrantsStore.grants(context)
                                    pending = io.github.nanomuse.hub.HubGrantsStore.pending(context)
                                }) { Text(stringResource(R.string.hub_grants_approve)) }
                                TextButton(onClick = {
                                    io.github.nanomuse.hub.HubGrantsStore.refuse(context, req.id)
                                    pending = io.github.nanomuse.hub.HubGrantsStore.pending(context)
                                }) { Text(stringResource(R.string.hub_grants_refuse)) }
                            }
                        }
                    }
                    Text(
                        text = stringResource(R.string.hub_grants_list_title),
                        style = MaterialTheme.typography.bodyMedium,
                        modifier = Modifier.padding(top = 10.dp),
                    )
                    if (grants.isEmpty()) {
                        Text(
                            text = stringResource(R.string.hub_grants_list_empty),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    for (g in grants) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(
                                text = g.name.ifBlank { g.id },
                                style = MaterialTheme.typography.bodyMedium,
                                modifier = Modifier.weight(1f),
                            )
                            TextButton(onClick = {
                                io.github.nanomuse.hub.HubGrantsStore.revoke(context, g.id)
                                grants = io.github.nanomuse.hub.HubGrantsStore.grants(context)
                            }) { Text(stringResource(R.string.hub_grants_revoke)) }
                        }
                    }
                }
            }

            Spacer(modifier = Modifier.height(14.dp))
            Text(
                text = stringResource(R.string.hub_note),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(horizontal = 4.dp),
            )
            Spacer(modifier = Modifier.height(28.dp))
        }
    }
}
