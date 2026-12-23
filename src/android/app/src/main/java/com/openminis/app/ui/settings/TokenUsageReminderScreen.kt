package com.openminis.app.ui.settings

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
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
import com.openminis.app.data.TokenUsageReminderPrefs

/**
 * [Doro fusion / token-usage reminder] Settings page for the per-run
 * token-usage heads-up threshold.
 *
 * Deliberately plain: one persisted number (0 = off, default 200000). The
 * page promises only what the feature does — a local notice at most once per
 * run, shown after the run ends, based on provider-reported usage. No price
 * conversion, no enforcement, no network. [TokenUsageReminderPrefs] rejects
 * out-of-range input so an accidental save cannot silently disable or
 * enlarge the threshold.
 */
@Composable
fun TokenUsageReminderScreen(onBack: () -> Unit) {
    val context = LocalContext.current
    var stored by remember { mutableStateOf(TokenUsageReminderPrefs.warnAt(context)) }
    var input by remember { mutableStateOf(stored.toString()) }
    var error by remember { mutableStateOf<String?>(null) }
    var saved by remember { mutableStateOf(false) }

    SettingsScaffold(title = stringResource(R.string.token_usage_reminder_settings_title), onBack = onBack) {
        SettingsSection(footer = stringResource(R.string.token_usage_reminder_footer)) {
            Column(Modifier.fillMaxWidth().padding(16.dp)) {
                Text(
                    if (stored == TokenUsageReminderPrefs.OFF) {
                        stringResource(R.string.token_usage_reminder_status_off)
                    } else {
                        stringResource(R.string.token_usage_reminder_status_on, stored, stored / 1000)
                    },
                )
                OutlinedTextField(
                    value = input,
                    onValueChange = { input = it; error = null; saved = false },
                    singleLine = true,
                    label = { Text(stringResource(R.string.token_usage_reminder_field)) },
                    modifier = Modifier.fillMaxWidth().padding(top = 8.dp),
                )
                Text(
                    stringResource(R.string.token_usage_reminder_hint),
                    modifier = Modifier.padding(top = 8.dp),
                )
                if (error != null) Text(error!!, modifier = Modifier.padding(top = 8.dp))
                if (saved) Text(stringResource(R.string.token_usage_reminder_saved), modifier = Modifier.padding(top = 8.dp))
                Button(
                    modifier = Modifier.padding(top = 8.dp),
                    onClick = {
                        val parsed = TokenUsageReminderPrefs.parseInput(input)
                        if (parsed == null) {
                            error = context.getString(R.string.token_usage_reminder_invalid)
                            saved = false
                            return@Button
                        }
                        TokenUsageReminderPrefs.setWarnAt(context, parsed)
                        stored = TokenUsageReminderPrefs.warnAt(context)
                        input = stored.toString()
                        error = null
                        saved = true
                    },
                ) { Text(stringResource(R.string.token_usage_reminder_save)) }
            }
        }
    }
}
