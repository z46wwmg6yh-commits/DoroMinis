package com.openminis.app.ui.settings

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.AnnotatedString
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
    val clipboard = LocalClipboardManager.current
    // [Doro fusion] Category filter chips (from the catalog's own categories).
    var category by remember { mutableStateOf<String?>(null) }
    val categories = remember(entries) { entries.map { it.category }.distinct() }
    val shown = remember(query, entries, category) {
        entries.filter { PluginCatalogPolicy.matchesQuery(it.name, it.summary, it.category, query) }
            .filter { category == null || it.category == category }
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
                if (categories.size > 1) {
                    Row(
                        modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(top = 6.dp),
                    ) {
                        FilterChip(
                            selected = category == null,
                            onClick = { category = null },
                            label = { Text(stringResource(R.string.plugin_catalog_all)) },
                            modifier = Modifier.padding(end = 6.dp),
                        )
                        categories.forEach { c ->
                            FilterChip(
                                selected = category == c,
                                onClick = { category = c },
                                label = { Text(c) },
                                modifier = Modifier.padding(end = 6.dp),
                            )
                        }
                    }
                }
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
                        // [Doro fusion] Copy one entry's name/category/summary.
                        TextButton(onClick = {
                            clipboard.setText(AnnotatedString(entry.name + "\n" + entry.category + " · " + entry.transport + "\n" + entry.summary))
                        }) { Text(stringResource(R.string.plugin_catalog_copy)) }
                    }
                }
            }
        }
    }
}
