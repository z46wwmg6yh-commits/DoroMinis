package com.openminis.app.ui.settings

import kotlinx.coroutines.launch
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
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
import com.openminis.app.mcp.McpHttpProbe
import com.openminis.app.mcp.McpStdioProbe
import com.openminis.app.R
import com.openminis.app.data.repository.MCPRepository
import com.openminis.app.mcp.catalog.McpCatalogPolicy
import com.openminis.app.mcp.catalog.McpCatalogStore
import com.openminis.app.ui.components.DialogTextField
import com.openminis.app.ui.components.MinisTextButton

/**
 * [Doro fusion / Ultra MCP resources and prompts] Read-only metadata catalog
 * section embedded in the existing MCP Integrations screen (no new route, no
 * settings row).
 *
 * What it does: shows, per configured MCP server, the resource and prompt
 * metadata the user pasted into a local snapshot, lets the user paste a new
 * snapshot (validated by [McpCatalogPolicy] and stored by [McpCatalogStore]
 * in catalog.json), clear one server, or prune entries whose server is no
 * longer configured.
 *
 * What it never does: no connection to any MCP server, no JSON-RPC, no
 * automatic refresh, no resource read, no prompt invocation, no change to
 * servers.json, no DB change. Every stored item is display-only text.
 */
@Composable
fun McpCatalogSection(servers: List<MCPRepository.MCPServerConfig>) {
    val context = LocalContext.current
    val store = remember { McpCatalogStore(context) }
    var catalogs by remember { mutableStateOf<Map<String, McpCatalogPolicy.Catalog>>(store.load()) }
    var pasteFor by remember { mutableStateOf<String?>(null) }
    var note by remember { mutableStateOf<String?>(null) }
    var error by remember { mutableStateOf<String?>(null) }

    // [Doro fusion] Re-read the local catalog file from disk (no network).
    // [Doro fusion] Explicit one-shot MCP tools/list probe for HTTP servers.
    var probeNotes by remember { mutableStateOf<Map<String, String>>(emptyMap()) }
    val probeScope = rememberCoroutineScope()
    val referenced = remember(servers) { servers.mapTo(HashSet()) { it.id } }
    val orphans = catalogs.keys.filter { it !in referenced }

    SettingsSection(
        header = stringResource(R.string.mcp_catalog_section),
        footer = stringResource(R.string.mcp_catalog_footer),
    ) {
        TextButton(onClick = {
            catalogs = store.load()
            note = context.getString(R.string.mcp_catalog_refreshed)
            error = null
        }, modifier = Modifier.padding(horizontal = 12.dp, vertical = 4.dp)) {
            Text(stringResource(R.string.mcp_catalog_refresh))
        }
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
        // [Doro fusion] HTTP MCP servers: ask tools/list once, show the tool names.
        for (srv in servers) {
            val url = srv.url
            if (!url.isNullOrBlank()) {
                Row(
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 2.dp),
                    verticalAlignment = androidx.compose.ui.Alignment.CenterVertically,
                ) {
                    Text(srv.id, modifier = Modifier.weight(1f), style = MaterialTheme.typography.bodySmall)
                    TextButton(onClick = {
                        probeNotes = probeNotes + (srv.id to context.getString(R.string.mcp_catalog_probing))
                        probeScope.launch {
                            val res = McpHttpProbe.toolsList(url, srv.headers)
                            probeNotes = probeNotes + (srv.id to res)
                        }
                    }) { Text(stringResource(R.string.mcp_catalog_probe)) }
                    TextButton(onClick = {
                        probeNotes = probeNotes + (srv.id to context.getString(R.string.mcp_catalog_probing))
                        probeScope.launch {
                            val p = McpHttpProbe.promptsList(url, srv.headers)
                            val r = McpHttpProbe.resourcesList(url, srv.headers)
                            probeNotes = probeNotes + (srv.id to (p + "\n" + r))
                        }
                    }) { Text(stringResource(R.string.mcp_catalog_probe_pr)) }
                }
                probeNotes[srv.id]?.let { msg ->
                    Text(msg, style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(horizontal = 12.dp))
                }
            }
            // [Doro fusion / MCP stdio] One-shot stdio probe for command servers.
            if (srv.isStdio) {
                Row(
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 2.dp),
                    verticalAlignment = androidx.compose.ui.Alignment.CenterVertically,
                ) {
                    Text(srv.id, modifier = Modifier.weight(1f), style = MaterialTheme.typography.bodySmall)
                    TextButton(onClick = {
                        probeNotes = probeNotes + (srv.id to context.getString(R.string.mcp_catalog_probing))
                        probeScope.launch {
                            val res = McpStdioProbe.probe(
                                context.applicationContext,
                                srv.command.orEmpty(),
                                srv.args,
                                srv.env,
                            )
                            probeNotes = probeNotes + (srv.id to res)
                        }
                    }) { Text(stringResource(R.string.mcp_catalog_probe_stdio)) }
                }
                probeNotes[srv.id]?.let { msg ->
                    Text(msg, style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(horizontal = 12.dp))
                }
            }
        }
        if (servers.isEmpty()) {
            Text(
                stringResource(R.string.mcp_catalog_no_servers),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp),
            )
        }
        servers.forEach { server ->
            val catalog = catalogs[server.id]
            Column(modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 10.dp)) {
                Text(
                    server.id,
                    style = MaterialTheme.typography.titleSmall,
                    color = MaterialTheme.colorScheme.onSurface,
                )
                if (catalog == null) {
                    Text(
                        stringResource(R.string.mcp_catalog_none),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(top = 2.dp),
                    )
                } else {
                    Text(
                        stringResource(
                            R.string.mcp_catalog_summary,
                            catalog.resources.size,
                            catalog.prompts.size,
                        ),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(top = 2.dp),
                    )
                    if (catalog.resources.isNotEmpty()) {
                        Text(
                            stringResource(R.string.mcp_catalog_resources_header),
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(top = 6.dp),
                        )
                        for (r in catalog.resources.take(PREVIEW_PER_KIND)) {
                            val label = buildString {
                                append(r.name.ifBlank { r.uri })
                                if (r.mimeType.isNotBlank()) append(" [").append(r.mimeType).append("]")
                                append("\n").append(r.uri)
                            }
                            Text(
                                "• $label",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurface,
                            )
                        }
                        if (catalog.resources.size > PREVIEW_PER_KIND) {
                            Text(
                                stringResource(
                                    R.string.mcp_catalog_more_resources,
                                    catalog.resources.size - PREVIEW_PER_KIND,
                                ),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                    if (catalog.prompts.isNotEmpty()) {
                        Text(
                            stringResource(R.string.mcp_catalog_prompts_header),
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(top = 6.dp),
                        )
                        for (p in catalog.prompts.take(PREVIEW_PER_KIND)) {
                            val args = if (p.arguments.isEmpty()) "" else " (" + p.arguments.joinToString(", ") + ")"
                            Text(
                                "• ${p.name}$args",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurface,
                            )
                        }
                        if (catalog.prompts.size > PREVIEW_PER_KIND) {
                            Text(
                                stringResource(
                                    R.string.mcp_catalog_more_prompts,
                                    catalog.prompts.size - PREVIEW_PER_KIND,
                                ),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                }
                Row(
                    modifier = Modifier.fillMaxWidth().padding(top = 4.dp),
                    horizontalArrangement = Arrangement.End,
                ) {
                    MinisTextButton(onClick = {
                        note = null
                        error = null
                        pasteFor = server.id
                    }) { Text(stringResource(R.string.mcp_catalog_paste)) }
                    if (catalog != null) {
                        MinisTextButton(onClick = {
                            note = null
                            error = null
                            val updated = store.remove(server.id)
                            if (updated != null) catalogs = updated
                            else error = context.getString(R.string.mcp_catalog_err_write)
                        }) { Text(stringResource(R.string.mcp_catalog_clear)) }
                    }
                }
            }
        }
        if (orphans.isNotEmpty()) {
            SettingsRow(
                title = stringResource(R.string.mcp_catalog_prune, orphans.size),
                subtitle = orphans.joinToString(", "),
                showChevron = false,
                showDivider = false,
                onClick = {
                    note = null
                    error = null
                    val updated = store.prune(referenced)
                    if (updated != null) catalogs = updated
                    else error = context.getString(R.string.mcp_catalog_err_write)
                },
            )
        }
    }

    pasteFor?.let { serverId ->
        var text by remember(serverId) { mutableStateOf("") }
        var dialogError by remember(serverId) { mutableStateOf<String?>(null) }
        AlertDialog(
            onDismissRequest = { pasteFor = null },
            title = { Text(stringResource(R.string.mcp_catalog_dialog_title, serverId)) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        stringResource(R.string.mcp_catalog_dialog_instruction),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    DialogTextField(
                        value = text,
                        onValueChange = { text = it; dialogError = null },
                        placeholder = stringResource(R.string.mcp_catalog_dialog_hint),
                        singleLine = false,
                        modifier = Modifier.height(180.dp),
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
                        val result = McpCatalogPolicy.parseSnapshot(
                            serverId = serverId,
                            text = text,
                            now = System.currentTimeMillis(),
                        )
                        val catalog = result.catalog
                        if (catalog == null) {
                            dialogError = context.getString(catalogErrorMessage(result.error))
                            return@MinisTextButton
                        }
                        val updated = store.put(catalog)
                        if (updated == null) {
                            dialogError = context.getString(R.string.mcp_catalog_err_write)
                            return@MinisTextButton
                        }
                        catalogs = updated
                        val base = context.getString(
                            R.string.mcp_catalog_saved,
                            catalog.resources.size,
                            catalog.prompts.size,
                        )
                        val dropped = result.droppedResources + result.droppedPrompts
                        note = if (dropped > 0) {
                            base + " " + context.getString(R.string.mcp_catalog_saved_dropped, dropped)
                        } else {
                            base
                        }
                        error = null
                        pasteFor = null
                    },
                ) { Text(stringResource(R.string.mcp_catalog_save)) }
            },
            dismissButton = {
                MinisTextButton(onClick = { pasteFor = null }) { Text(stringResource(R.string.cancel)) }
            },
        )
    }
}

private const val PREVIEW_PER_KIND = 4

/** Map a policy [McpCatalogPolicy.Error] to its string resource. */
private fun catalogErrorMessage(error: McpCatalogPolicy.Error?): Int = when (error) {
    McpCatalogPolicy.Error.EMPTY -> R.string.mcp_catalog_err_empty
    McpCatalogPolicy.Error.BAD_SERVER_ID -> R.string.mcp_catalog_err_server
    McpCatalogPolicy.Error.TOO_LARGE -> R.string.mcp_catalog_err_large
    McpCatalogPolicy.Error.BAD_JSON -> R.string.mcp_catalog_err_json
    McpCatalogPolicy.Error.NO_ENTRIES -> R.string.mcp_catalog_err_entries
    null -> R.string.mcp_catalog_err_json
}
