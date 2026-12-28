package com.openminis.app.ui.settings

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.AlertDialog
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
import com.openminis.app.plugins.PluginCustomPolicy
import com.openminis.app.plugins.PluginCustomStore
import com.openminis.app.plugins.PluginInstallPolicy
import com.openminis.app.plugins.PluginInstallStore

/**
 * [Doro fusion / Ultra plugin market] OFFLINE catalog, READ-ONLY reference
 * presets plus local user-authored entries (metadata only — nothing is
 * installed or executed from here).
 */
@Composable
fun PluginCatalogScreen(onBack: () -> Unit) {
    val context = LocalContext.current
    val bundled = remember { PluginCatalog.load(context) }
    var custom by remember { mutableStateOf(PluginCustomStore.load(context)) }
    var query by remember { mutableStateOf("") }
    val clipboard = LocalClipboardManager.current
    // [Doro fusion] Category filter chips (from the catalog's own categories).
    var category by remember { mutableStateOf<String?>(null) }
    val allEntries = remember(bundled, custom) {
        bundled + PluginCustomPolicy.toCatalogEntries(custom)
    }
    val categories = remember(allEntries) { allEntries.map { it.category }.distinct() }
    val shown = remember(query, allEntries, category) {
        allEntries.filter { PluginCatalogPolicy.matchesQuery(it.name, it.summary, it.category, query) }
            .filter { category == null || it.category == category }
    }

    var showAdd by remember { mutableStateOf(false) }
    var draftName by remember { mutableStateOf("") }
    var draftCategory by remember { mutableStateOf("") }
    var draftTransport by remember { mutableStateOf("") }
    var draftSummary by remember { mutableStateOf("") }
    var addError by remember { mutableStateOf(false) }
    // [Doro fusion / plugin install] Locally imported manifests (metadata only).
    var installed by remember { mutableStateOf(PluginInstallStore.load(context)) }
    var showImport by remember { mutableStateOf(false) }
    var importText by remember { mutableStateOf("") }
    var importError by remember { mutableStateOf<Int?>(null) }
    var importNote by remember { mutableStateOf(false) }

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
                if (allEntries.isEmpty()) {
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

        // [Doro fusion / plugin dev kit slice] User-authored catalogue entries.
        SettingsSection(
            header = stringResource(R.string.plugin_custom_title),
            footer = stringResource(R.string.plugin_custom_footer),
        ) {
            Column(Modifier.fillMaxWidth().padding(16.dp)) {
                if (custom.isEmpty()) {
                    Text(stringResource(R.string.plugin_custom_empty))
                }
                custom.forEach { entry ->
                    Column(Modifier.fillMaxWidth().padding(top = 8.dp)) {
                        Text(entry.name + " · " + entry.category + " · " + entry.transport)
                        if (entry.summary.isNotEmpty()) Text(entry.summary)
                        TextButton(onClick = {
                            PluginCustomStore.remove(context, entry.id)
                            custom = PluginCustomStore.load(context)
                        }) { Text(stringResource(R.string.plugin_custom_delete)) }
                    }
                }
                TextButton(onClick = {
                    draftName = ""; draftCategory = ""; draftTransport = ""; draftSummary = ""; addError = false
                    showAdd = true
                }) { Text(stringResource(R.string.plugin_custom_add)) }
            }
        }

        // [Doro fusion / plugin install] Imported manifests, metadata only.
        SettingsSection(
            header = stringResource(R.string.plugin_install_title),
            footer = stringResource(R.string.plugin_install_footer),
        ) {
            Column(Modifier.fillMaxWidth().padding(16.dp)) {
                if (installed.isEmpty()) {
                    Text(stringResource(R.string.plugin_install_empty))
                }
                installed.forEach { item ->
                    Column(Modifier.fillMaxWidth().padding(top = 8.dp)) {
                        Text(item.name + " " + item.version + " · " + item.transport)
                        if (item.author.isNotEmpty()) Text(item.author)
                        if (item.description.isNotEmpty()) Text(item.description)
                        if (item.permissions.isNotEmpty()) {
                            Text(stringResource(R.string.plugin_install_perms, item.permissions.joinToString(", ")))
                        }
                        TextButton(onClick = {
                            PluginInstallStore.uninstall(context, item.id)
                            installed = PluginInstallStore.load(context)
                        }) { Text(stringResource(R.string.plugin_install_uninstall)) }
                    }
                }
                TextButton(onClick = {
                    importText = ""; importError = null; importNote = false; showImport = true
                }) { Text(stringResource(R.string.plugin_install_import)) }
                if (importNote) {
                    Text(stringResource(R.string.plugin_install_done), modifier = Modifier.padding(top = 4.dp))
                }
            }
        }
    }

    if (showAdd) {
        AlertDialog(
            onDismissRequest = { showAdd = false },
            title = { Text(stringResource(R.string.plugin_custom_dialog_title)) },
            text = {
                Column {
                    OutlinedTextField(
                        value = draftName,
                        onValueChange = { draftName = it; addError = false },
                        singleLine = true,
                        label = { Text(stringResource(R.string.plugin_custom_name)) },
                        modifier = Modifier.fillMaxWidth(),
                    )
                    OutlinedTextField(
                        value = draftCategory,
                        onValueChange = { draftCategory = it },
                        singleLine = true,
                        label = { Text(stringResource(R.string.plugin_custom_category)) },
                        modifier = Modifier.fillMaxWidth(),
                    )
                    OutlinedTextField(
                        value = draftTransport,
                        onValueChange = { draftTransport = it },
                        singleLine = true,
                        label = { Text(stringResource(R.string.plugin_custom_transport)) },
                        modifier = Modifier.fillMaxWidth(),
                    )
                    OutlinedTextField(
                        value = draftSummary,
                        onValueChange = { draftSummary = it },
                        label = { Text(stringResource(R.string.plugin_custom_summary)) },
                        modifier = Modifier.fillMaxWidth(),
                    )
                    if (addError) {
                        Text(
                            stringResource(R.string.plugin_custom_error),
                            modifier = Modifier.padding(top = 6.dp),
                        )
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    val ok = PluginCustomStore.add(
                        context,
                        PluginCustomPolicy.Draft(draftName, draftCategory, draftTransport, draftSummary),
                    )
                    if (ok) {
                        custom = PluginCustomStore.load(context)
                        showAdd = false
                    } else {
                        addError = true
                    }
                }) { Text(stringResource(R.string.plugin_custom_save)) }
            },
            dismissButton = {
                TextButton(onClick = { showAdd = false }) {
                    Text(stringResource(R.string.plugin_custom_cancel))
                }
            },
        )
    }

    if (showImport) {
        AlertDialog(
            onDismissRequest = { showImport = false },
            title = { Text(stringResource(R.string.plugin_install_dialog_title)) },
            text = {
                Column {
                    OutlinedTextField(
                        value = importText,
                        onValueChange = { importText = it; importError = null },
                        label = { Text(stringResource(R.string.plugin_install_json_label)) },
                        modifier = Modifier.fillMaxWidth(),
                    )
                    importError?.let { idx ->
                        Text(
                            stringResource(
                                when (idx) {
                                    1 -> R.string.plugin_install_err_empty
                                    2 -> R.string.plugin_install_err_size
                                    3 -> R.string.plugin_install_err_json
                                    4 -> R.string.plugin_install_err_schema
                                    5 -> R.string.plugin_install_err_id
                                    6 -> R.string.plugin_install_err_name
                                    7 -> R.string.plugin_install_err_version
                                    8 -> R.string.plugin_install_err_author
                                    9 -> R.string.plugin_install_err_description
                                    10 -> R.string.plugin_install_err_transport
                                    11 -> R.string.plugin_install_err_entry
                                    13 -> R.string.plugin_install_err_full
                                    else -> R.string.plugin_install_err_permissions
                                },
                            ),
                            modifier = Modifier.padding(top = 6.dp),
                        )
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    val res = PluginInstallStore.importManifest(context, importText)
                    val bad = res.reject
                    if (bad != null) {
                        importError = bad.ordinal + 1
                    } else {
                        installed = PluginInstallStore.load(context)
                        importNote = true
                        showImport = false
                    }
                }) { Text(stringResource(R.string.plugin_install_save)) }
            },
            dismissButton = {
                TextButton(onClick = { showImport = false }) {
                    Text(stringResource(R.string.plugin_custom_cancel))
                }
            },
        )
    }
}
