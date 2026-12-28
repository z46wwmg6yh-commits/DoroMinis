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
import androidx.compose.material3.Switch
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
import com.openminis.app.backup.BackupExporter
import com.openminis.app.backup.CloudSyncSnapshot
import com.openminis.app.backup.WebdavClient
import com.openminis.app.network.DohAppDns
import com.openminis.app.network.DohLocalPresets
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * [Doro fusion] In-app DoH toggle (default off, confirm on enable) plus the
 * manual WebDAV backup and optional cloud-sync snapshot controls.
 */
@Composable
fun WebdavSyncSection() {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var dohOn by remember { mutableStateOf(DohAppDns.isEnabled(context)) }
    var dohNote by remember { mutableStateOf<String?>(null) }
    var url by remember { mutableStateOf(WebdavClient.url(context)) }
    var user by remember { mutableStateOf(WebdavClient.user(context)) }
    var pass by remember { mutableStateOf("") }
    var note by remember { mutableStateOf<String?>(null) }
    var busy by remember { mutableStateOf(false) }
    var syncOn by remember { mutableStateOf(false) }
    var backupConfirm by remember { mutableStateOf(false) }
    var backupNote by remember { mutableStateOf<String?>(null) }

    SettingsSection(
        header = stringResource(R.string.doh_app_section),
        footer = stringResource(R.string.doh_app_footer),
    ) {
        Column(Modifier.fillMaxWidth().padding(16.dp)) {
            Row {
                Text(stringResource(R.string.doh_app_toggle), modifier = Modifier.weight(1f))
                Switch(checked = dohOn, onCheckedChange = { on ->
                    if (!on) {
                        DohAppDns.setEnabled(context, false)
                        dohOn = false
                        dohNote = null
                    } else if (DohLocalPresets.byUrl(DohAppDns.endpointUrl(context)) != null ||
                        DohLocalPresets.normalize(DohAppDns.endpointUrl(context)) != null
                    ) {
                        DohAppDns.setEnabled(context, true)
                        dohOn = true
                        dohNote = context.getString(R.string.doh_app_on)
                    } else {
                        dohNote = context.getString(R.string.doh_app_need_preset)
                    }
                })
            }
            TextButton(enabled = !busy, onClick = {
                val u = DohAppDns.endpointUrl(context)
                if (u == null) {
                    dohNote = context.getString(R.string.doh_app_need_preset)
                } else {
                    busy = true
                    scope.launch {
                        val res = withContext(Dispatchers.IO) {
                            runCatching { DohAppDns.checkLookup("example.org", u) }.getOrDefault(emptyList())
                        }
                        dohNote = if (res.isEmpty()) context.getString(R.string.doh_app_check_fail)
                        else context.getString(R.string.doh_app_check_ok, res.joinToString(", "))
                        busy = false
                    }
                }
            }) { Text(stringResource(R.string.doh_app_check)) }
            dohNote?.let { Text(it, style = MaterialTheme.typography.bodySmall) }
        }
    }

    SettingsSection(
        header = stringResource(R.string.webdav_section),
        footer = stringResource(R.string.webdav_footer),
    ) {
        Column(Modifier.fillMaxWidth().padding(16.dp)) {
            OutlinedTextField(value = url, onValueChange = { url = it }, singleLine = true,
                label = { Text(stringResource(R.string.webdav_url)) }, modifier = Modifier.fillMaxWidth())
            OutlinedTextField(value = user, onValueChange = { user = it }, singleLine = true,
                label = { Text(stringResource(R.string.webdav_user)) }, modifier = Modifier.fillMaxWidth().padding(top = 6.dp))
            OutlinedTextField(value = pass, onValueChange = { pass = it.take(200) }, singleLine = true,
                visualTransformation = PasswordVisualTransformation(),
                label = { Text(stringResource(R.string.webdav_password)) }, modifier = Modifier.fillMaxWidth().padding(top = 6.dp))
            Row(Modifier.padding(top = 6.dp)) {
                Button(enabled = !busy, onClick = {
                    WebdavClient.save(context, url, user, pass)
                    pass = ""
                    note = context.getString(R.string.webdav_saved)
                }) { Text(stringResource(R.string.client_compat_save)) }
                OutlinedButton(enabled = !busy, modifier = Modifier.padding(start = 8.dp), onClick = {
                    WebdavClient.save(context, url, user, pass)
                    busy = true
                    note = null
                    scope.launch {
                        val res = withContext(Dispatchers.IO) {
                            WebdavClient.upload(context, "doro-minis/cloud-sync.json",
                                CloudSyncSnapshot.build(context).toByteArray())
                        }
                        note = context.getString(R.string.webdav_uploaded, res.text)
                        busy = false
                    }
                }) { Text(stringResource(R.string.webdav_upload)) }
            }
            Row(Modifier.padding(top = 4.dp)) {
                Text(stringResource(R.string.cloud_sync_toggle), modifier = Modifier.weight(1f))
                Switch(checked = syncOn, onCheckedChange = { syncOn = it; note = null })
            }
            if (syncOn) {
                OutlinedButton(enabled = !busy, onClick = {
                    busy = true
                    scope.launch {
                        val (ok, bytes) = withContext(Dispatchers.IO) {
                            WebdavClient.download(context, "doro-minis/cloud-sync.json")
                        }
                        if (!ok || bytes == null) {
                            note = context.getString(R.string.cloud_sync_download_fail)
                        } else {
                            val (applied, err) = CloudSyncSnapshot.apply(context, String(bytes))
                            note = if (err != null) err else context.getString(R.string.cloud_sync_applied, applied)
                        }
                        busy = false
                    }
                }) { Text(stringResource(R.string.cloud_sync_download_apply)) }
            }
            // [Doro fusion] Full .minisbak package upload (explicit confirm first).
            Row(Modifier.padding(top = 8.dp)) {
                OutlinedButton(enabled = !busy, onClick = { backupConfirm = true }) {
                    Text(stringResource(R.string.webdav_backup_upload))
                }
            }
            backupNote?.let { Text(it, style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(top = 4.dp)) }
            note?.let { Text(it, style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(top = 4.dp)) }
        }
    }

    if (backupConfirm) {
        AlertDialog(
            onDismissRequest = { backupConfirm = false },
            title = { Text(stringResource(R.string.webdav_backup_confirm_title)) },
            text = { Text(stringResource(R.string.webdav_backup_confirm_body)) },
            confirmButton = {
                TextButton(onClick = {
                    backupConfirm = false
                    busy = true
                    backupNote = context.getString(R.string.webdav_backup_working)
                    scope.launch {
                        backupNote = withContext(Dispatchers.IO) {
                            try {
                                val app = context.applicationContext
                                val summary = BackupExporter(
                                    app,
                                    com.openminis.app.data.db.AppDatabase.getInstance(app),
                                ).export(BackupExporter.Options())
                                val file = summary.packageFile
                                val size = file.length()
                                if (size > 64L * 1024 * 1024) {
                                    file.delete()
                                    return@withContext context.getString(
                                        R.string.webdav_backup_too_big, (size / 1024 / 1024).toInt(),
                                    )
                                }
                                val stamp = SimpleDateFormat("yyyyMMdd-HHmm", Locale.US).format(Date())
                                val name = "backup-$stamp.minisbak"
                                val up = WebdavClient.upload(
                                    context, "doro-minis/$name", file.readBytes(), "application/octet-stream",
                                )
                                file.delete()
                                if (up.ok) context.getString(R.string.webdav_backup_done, name, (size / 1024).toInt())
                                else context.getString(R.string.webdav_backup_fail, up.text)
                            } catch (e: Exception) {
                                context.getString(R.string.webdav_backup_fail, e.message ?: e.javaClass.simpleName)
                            }
                        }
                        busy = false
                    }
                }) { Text(stringResource(R.string.webdav_backup_go)) }
            },
            dismissButton = {
                TextButton(onClick = { backupConfirm = false }) {
                    Text(stringResource(R.string.group_chat_cancel))
                }
            },
        )
    }
}
