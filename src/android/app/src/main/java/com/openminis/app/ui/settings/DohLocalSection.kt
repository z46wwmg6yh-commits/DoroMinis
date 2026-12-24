package com.openminis.app.ui.settings

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.openminis.app.R
import com.openminis.app.network.DohLocalPrefs
import com.openminis.app.network.DohLocalPresets
import com.openminis.app.network.DohLocalSelection
import com.openminis.app.network.DohProbe
import com.openminis.app.network.DohTestRecord
import com.openminis.app.ui.components.DialogTextField
import com.openminis.app.ui.components.MinisTextButton
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * [Doro fusion / Rikka DoH presets, LOCAL slice only] Section embedded in the
 * existing Settings > Network Routing page (no new route, no new settings row).
 *
 * It offers the well-known public DoH endpoints as a local pick list, an
 * optional custom https template, and one explicit probe button. What it does
 * NOT do: enable DoH, install a resolver, change DNS or any route, touch
 * NetworkSettings / NetworkHub / Tailscale / proxies, or send anything on its
 * own. The probe runs only when the button is tapped, uses a fixed example.org
 * query and the app default route, and the chosen endpoint is only stored as a
 * local preference note.
 */
@Composable
fun DohLocalSection() {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var selection by remember { mutableStateOf(DohLocalPrefs.load(context)) }
    var customText by remember { mutableStateOf(selection.customUrl) }
    var testing by remember { mutableStateOf(false) }
    var message by remember { mutableStateOf<String?>(null) }
    var error by remember { mutableStateOf<String?>(null) }

    val selectedUrl = selection.selectedUrl
    val customValid = customText.isBlank() || DohLocalPresets.normalize(customText) != null

    SettingsSection(
        header = stringResource(R.string.doh_local_section),
        footer = stringResource(R.string.doh_local_footer),
    ) {
        SettingsCardBlock {
            Text(
                if (selectedUrl != null) stringResource(R.string.doh_local_selected, selectedUrl)
                else stringResource(R.string.doh_local_none),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        DohLocalPresets.ALL.forEach { preset ->
            val selected = selection.selectedPresetId == preset.id && selection.customUrl.isEmpty()
            Column(modifier = Modifier.fillMaxWidth()) {
                SettingsChoiceRow(
                    title = preset.label,
                    selected = selected,
                    showDivider = false,
                    onSelect = {
                        if (!testing) {
                            message = null
                            error = null
                            val next = DohLocalPrefs.selectPreset(context, preset.id)
                            if (next != null) {
                                selection = next
                                customText = ""
                                message = context.getString(R.string.doh_local_saved_preset, preset.label)
                            } else {
                                error = context.getString(R.string.doh_local_err_write)
                            }
                        }
                    },
                )
                Column(modifier = Modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, bottom = 8.dp)) {
                    Text(
                        preset.url,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Text(
                        stringResource(R.string.doh_local_bootstrap, preset.bootstrapIps.joinToString(", ")),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Text(
                        testResultText(selection.tests[preset.url]),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                HorizontalDivider(
                    modifier = Modifier.padding(start = 16.dp, end = 14.dp),
                    color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f),
                )
            }
        }
        SettingsCardBlock {
            Text(
                stringResource(R.string.doh_local_custom_label),
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            DialogTextField(
                value = customText,
                onValueChange = {
                    customText = it
                    error = null
                    message = null
                },
                placeholder = stringResource(R.string.doh_local_custom_hint),
                singleLine = true,
                isError = !customValid,
                modifier = Modifier.fillMaxWidth(),
            )
            if (!customValid) {
                Text(
                    stringResource(R.string.doh_local_custom_invalid),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.error,
                    modifier = Modifier.padding(top = 4.dp),
                )
            }
            Row(
                modifier = Modifier.fillMaxWidth().padding(top = 6.dp),
                horizontalArrangement = Arrangement.End,
            ) {
                if (!selection.isUnset) {
                    MinisTextButton(
                        enabled = !testing,
                        onClick = {
                            message = null
                            error = null
                            if (DohLocalPrefs.clear(context)) {
                                selection = DohLocalSelection()
                                customText = ""
                                message = context.getString(R.string.doh_local_cleared)
                            } else {
                                error = context.getString(R.string.doh_local_err_write)
                            }
                        },
                    ) { Text(stringResource(R.string.doh_local_clear)) }
                }
                MinisTextButton(
                    enabled = customText.isNotBlank() && customValid && !testing,
                    onClick = {
                        message = null
                        error = null
                        val next = DohLocalPrefs.selectCustomUrl(context, customText)
                        if (next != null) {
                            selection = next
                            customText = next.customUrl
                            message = context.getString(R.string.doh_local_saved_custom)
                        } else {
                            error = context.getString(R.string.doh_local_err_write)
                        }
                    },
                ) { Text(stringResource(R.string.doh_local_custom_save)) }
            }
        }
        SettingsCardBlock {
            Text(
                stringResource(R.string.doh_local_test_label),
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Row(
                modifier = Modifier.fillMaxWidth().padding(top = 6.dp),
                horizontalArrangement = Arrangement.Start,
            ) {
                MinisTextButton(
                    enabled = selectedUrl != null && !testing,
                    onClick = {
                        val url = selectedUrl ?: return@MinisTextButton
                        testing = true
                        message = null
                        error = null
                        scope.launch {
                            val ms = withContext(Dispatchers.IO) { DohProbe.probeLatencyMs(url) }
                            val updated = DohLocalPrefs.recordTest(context, url, ms, System.currentTimeMillis())
                            if (updated != null) selection = updated
                            testing = false
                            val resultText = if (ms != null) {
                                context.getString(R.string.doh_local_test_ok, ms)
                            } else {
                                context.getString(R.string.doh_local_test_failed)
                            }
                            message = if (updated != null) {
                                resultText
                            } else {
                                resultText + " " + context.getString(R.string.doh_local_err_write)
                            }
                        }
                    },
                ) {
                    if (testing) {
                        CircularProgressIndicator(Modifier.size(16.dp), strokeWidth = 2.dp)
                    } else {
                        Text(stringResource(R.string.doh_local_test_button))
                    }
                }
            }
            message?.let {
                Text(
                    it,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.padding(top = 4.dp),
                )
            }
            error?.let {
                Text(
                    it,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.error,
                    modifier = Modifier.padding(top = 4.dp),
                )
            }
        }
    }

    // [Doro fusion] In-app DoH resolver toggle + manual WebDAV / cloud sync (default off).
    WebdavSyncSection()
}

@Composable
private fun testResultText(record: DohTestRecord?): String = when {
    record == null -> stringResource(R.string.doh_local_untested)
    record.latencyMs != null -> stringResource(R.string.doh_local_last_ok, record.latencyMs)
    else -> stringResource(R.string.doh_local_last_failed)
}
