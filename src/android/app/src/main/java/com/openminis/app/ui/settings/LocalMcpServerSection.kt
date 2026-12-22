package com.openminis.app.ui.settings

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import com.openminis.app.R
import com.openminis.app.mcp.server.LocalMcpServer
import com.openminis.app.ui.components.MinisTextButton

/**
 * [P6/local-mcp-server] Section embedded in the existing MCP Integrations
 * screen: the opt-in switch / status / masked-token + copy affordances for the
 * read-only local MCP server that other apps on this device can call over
 * 127.0.0.1:18790.
 *
 * The real token is only ever put on the clipboard by an explicit tap here; it
 * is shown masked, never logged, and the client template below displays the
 * masked form only.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun LocalMcpServerSection() {
    val context = LocalContext.current
    val clipboard = LocalClipboardManager.current
    var enabled by remember { mutableStateOf(LocalMcpServer.enabled(context)) }
    val status by LocalMcpServer.status.collectAsState()
    val lastError by LocalMcpServer.lastError.collectAsState()
    var masked by remember { mutableStateOf(LocalMcpServer.maskedToken(context)) }
    var note by remember { mutableStateOf("") }
    var confirmRotate by remember { mutableStateOf(false) }

    val endpoint = LocalMcpServer.endpointUrl()
    val template = localMcpClientConfigTemplate(endpoint, masked)

    SettingsSection(
        header = stringResource(R.string.mcp_local_title),
        footer = stringResource(R.string.mcp_local_footer),
    ) {
        SettingsSwitchRow(
            title = stringResource(R.string.mcp_local_enabled_title),
            subtitle = stringResource(R.string.mcp_local_enabled_subtitle),
            checked = enabled,
            onCheckedChange = { value ->
                enabled = value
                note = ""
                if (value) LocalMcpServer.enable(context) else LocalMcpServer.disable(context)
                masked = LocalMcpServer.maskedToken(context)
            },
            showDivider = true,
        )
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            val statusText = when {
                status == LocalMcpServer.Status.RUNNING -> stringResource(R.string.mcp_local_status_running)
                status == LocalMcpServer.Status.ERROR ->
                    stringResource(R.string.mcp_local_status_error, lastError.ifBlank { "unknown" })
                else -> stringResource(R.string.mcp_local_status_off)
            }
            Text(text = statusText, style = MaterialTheme.typography.bodyMedium)
            Text(
                text = stringResource(R.string.mcp_local_endpoint, endpoint),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                fontFamily = FontFamily.Monospace,
            )
            Text(
                text = stringResource(R.string.mcp_local_root, LocalMcpServer.rootName(context)),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Text(
                text = stringResource(R.string.mcp_local_token, masked),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                fontFamily = FontFamily.Monospace,
            )
        }
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            MinisTextButton(onClick = {
                clipboard.setText(AnnotatedString(LocalMcpServer.token(context)))
                note = context.getString(R.string.mcp_local_copied_token)
            }) { Text(stringResource(R.string.mcp_local_copy_token)) }
            MinisTextButton(onClick = {
                val real = LocalMcpServer.token(context)
                clipboard.setText(AnnotatedString(localMcpClientConfigTemplate(endpoint, real)))
                note = context.getString(R.string.mcp_local_copied_config)
            }) { Text(stringResource(R.string.mcp_local_copy_config)) }
            MinisTextButton(onClick = { confirmRotate = true }) {
                Text(stringResource(R.string.mcp_local_rotate))
            }
        }
        if (note.isNotBlank()) {
            Text(
                text = note,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.primary,
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 6.dp),
            )
        }
        Spacer(Modifier.height(4.dp))
        Text(
            text = stringResource(R.string.mcp_local_template_label),
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp),
        )
        Text(
            text = template,
            style = MaterialTheme.typography.bodySmall,
            fontFamily = FontFamily.Monospace,
            modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp),
        )
        Spacer(Modifier.height(8.dp))
    }

    if (confirmRotate) {
        AlertDialog(
            onDismissRequest = { confirmRotate = false },
            title = { Text(stringResource(R.string.mcp_local_rotate_title)) },
            text = { Text(stringResource(R.string.mcp_local_rotate_message)) },
            confirmButton = {
                MinisTextButton(onClick = {
                    LocalMcpServer.regenerateToken(context)
                    masked = LocalMcpServer.maskedToken(context)
                    confirmRotate = false
                    note = context.getString(R.string.mcp_local_rotated)
                }) { Text(stringResource(R.string.mcp_local_rotate_confirm)) }
            },
            dismissButton = {
                MinisTextButton(onClick = { confirmRotate = false }) {
                    Text(stringResource(R.string.cancel))
                }
            },
        )
    }
}

/**
 * Client config snippet. [secret] is either the masked display form or, only on
 * an explicit copy tap, the real token; it is never logged.
 */
private fun localMcpClientConfigTemplate(endpoint: String, secret: String): String = """
    {
      "mcpServers": {
        "dorominis-local": {
          "url": "$endpoint",
          "headers": { "Authorization": "Bearer $secret" }
        }
      }
    }
""".trimIndent()

/** Settings-facing convenience: the next launch hint shown next to the switch. */
@Composable
fun localMcpServerUsesLoopback(): Boolean = true
