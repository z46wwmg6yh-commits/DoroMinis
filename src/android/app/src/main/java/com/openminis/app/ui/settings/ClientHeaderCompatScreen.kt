package com.openminis.app.ui.settings

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.TextButton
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
import com.openminis.app.provider.compat.ClientHeaderCompat

/** [Ultra/Rikka fusion] Single-page global User-Agent compatibility setting. */
@Composable
fun ClientHeaderCompatScreen(onBack: () -> Unit) {
    val context = LocalContext.current
    var mode by remember { mutableStateOf(ClientHeaderCompat.mode(context)) }
    var custom by remember { mutableStateOf(ClientHeaderCompat.customUserAgent(context)) }
    var error by remember { mutableStateOf<String?>(null) }
    var saved by remember { mutableStateOf(false) }

    SettingsScaffold(title = stringResource(R.string.client_compat_title), onBack = onBack) {
        SettingsSection(
            header = stringResource(R.string.client_compat_section),
            footer = stringResource(R.string.client_compat_footer),
        ) {
            SettingsChoiceRow(stringResource(R.string.client_compat_off),
                selected = mode == ClientHeaderCompat.Mode.OFF, showDivider = true,
                onSelect = { mode = ClientHeaderCompat.Mode.OFF; saved = false; error = null })
            SettingsChoiceRow(stringResource(R.string.client_compat_doro),
                selected = mode == ClientHeaderCompat.Mode.DORO, showDivider = true,
                onSelect = { mode = ClientHeaderCompat.Mode.DORO; saved = false; error = null })
            SettingsChoiceRow(stringResource(R.string.client_compat_custom),
                selected = mode == ClientHeaderCompat.Mode.CUSTOM, showDivider = false,
                onSelect = { mode = ClientHeaderCompat.Mode.CUSTOM; saved = false; error = null })
        }
        if (mode == ClientHeaderCompat.Mode.CUSTOM) {
            SettingsSection(header = stringResource(R.string.client_compat_custom_label)) {
                Column(modifier = Modifier.fillMaxWidth().padding(16.dp)) {
                    OutlinedTextField(
                        value = custom,
                        onValueChange = { custom = it; saved = false; error = null },
                        modifier = Modifier.fillMaxWidth(),
                        singleLine = true,
                        label = { Text(stringResource(R.string.client_compat_custom_label)) },
                    )
                    // [Doro fusion] Clear the custom UA text field (still requires Save).
                    TextButton(onClick = { custom = ""; saved = false; error = null }) {
                        Text(stringResource(R.string.client_compat_custom_clear))
                    }
                    if (error != null) Text(error!!, modifier = Modifier.padding(top = 8.dp))
                    if (saved) Text(stringResource(R.string.client_compat_saved),
                        modifier = Modifier.padding(top = 8.dp))
                }
            }
        }
        SettingsSection {
            Column(modifier = Modifier.fillMaxWidth().padding(16.dp)) {
                // [Doro fusion] Read-only summary of the saved mode.
                Text(
                    stringResource(
                        R.string.client_compat_effective,
                        when (ClientHeaderCompat.mode(context)) {
                            ClientHeaderCompat.Mode.OFF -> context.getString(R.string.client_compat_off)
                            ClientHeaderCompat.Mode.DORO -> context.getString(R.string.client_compat_doro)
                            else -> ClientHeaderCompat.customUserAgent(context).take(60)
                        },
                    ),
                    modifier = Modifier.padding(bottom = 8.dp),
                )
                // [Doro fusion] One-tap reset to the default OFF mode.
                TextButton(onClick = {
                    ClientHeaderCompat.setMode(context, ClientHeaderCompat.Mode.OFF)
                    mode = ClientHeaderCompat.Mode.OFF
                    saved = true
                    error = null
                }) { Text(stringResource(R.string.client_compat_reset)) }
                Button(onClick = {
                    if (mode == ClientHeaderCompat.Mode.CUSTOM &&
                        !ClientHeaderCompat.setCustomUserAgent(context, custom)) {
                        error = context.getString(R.string.client_compat_invalid)
                        return@Button
                    }
                    ClientHeaderCompat.setMode(context, mode)
                    saved = true
                    error = null
                }) { Text(stringResource(R.string.client_compat_save)) }
            }
        }
    }
}
