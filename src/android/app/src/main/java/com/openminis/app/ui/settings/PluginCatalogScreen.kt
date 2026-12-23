package com.openminis.app.ui.settings

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.openminis.app.R
import com.openminis.app.plugins.PluginCatalog
import com.openminis.app.plugins.PluginCatalogPolicy

/**
 * [Doro fusion / Ultra plugin market] OFFLINE catalog, READ-ONLY.
 *
 * One page, one list: bundled reference presets with a local filter field. No
 * remote registry, no install button, no command execution. The footer states
 * that plainly — installing MCP servers stays whatever the existing MCP page
 * already offers.
 */
@Composable
fun PluginCatalogScreen(onBack: () -> Unit) {
    val context = LocalContext.current
    val entries = remember { PluginCatalog.load(context) }
    var query by remember { mutableStateOf("") }
    val shown = remember(query, entries) {
        entries.filter { PluginCatalogPolicy.matchesQuery(it.name, it.summary, it.category, query) }
    }

    SettingsScaffold(title = stringResource(R.string.plugin_catalog_title), onBack = onBack) {
        SettingsSection(
            header = stringResource(R.string.plugin_catalog_section_list),
            footer = stringResource(R.string.plugin_catalog_footer),
        ) {
            Column(Modifier.fillMaxWidth().padding(16.dp)) {
                OutlinedTextField(
                    value = query,
                    onValueChange = { query = it },
                    singleLine = true,
                    label = { Text(stringResource(R.string.plugin_catalog_search)) },
                    modifier = Modifier.fillMaxWidth(),
                )
                if (entries.isEmpty()) {
                    Text(stringResource(R.string.plugin_catalog_empty), modifier = Modifier.padding(top = 8.dp))
                } else if (shown.isEmpty()) {
                    Text(stringResource(R.string.plugin_catalog_no_match), modifier = Modifier.padding(top = 8.dp))
                }
                for (entry in shown) {
                    Column(Modifier.fillMaxWidth().padding(top = 12.dp)) {
                        Text(entry.name)
                        Text(
                            entry.category + " · " + entry.transport +
                                if (PluginCatalogPolicy.needsNetworkLabel(entry.category, entry.requiresNetwork)) {
                                    " · " + stringResource(R.string.plugin_catalog_network_tag)
                                } else {
                                    " · " + stringResource(R.string.plugin_catalog_local_tag)
                                },
                        )
                        Text(entry.summary)
                    }
                }
            }
        }
    }
}
