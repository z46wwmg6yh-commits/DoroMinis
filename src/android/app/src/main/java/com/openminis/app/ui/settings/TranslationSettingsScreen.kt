package com.openminis.app.ui.settings

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.TextButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.openminis.app.R
import com.openminis.app.i18n.TranslationPrefs
import com.openminis.app.i18n.TranslationPolicy
import com.openminis.app.ui.quota.rememberProviderRepository

/** [Ultra fusion] Translation settings: enable optional tool + target language. */
@Composable
fun TranslationSettingsScreen(onBack: () -> Unit) {
    val context = LocalContext.current
    var enabled by remember { mutableStateOf(TranslationPrefs.isEnabled(context)) }
    var messageButton by remember { mutableStateOf(TranslationPrefs.isMessageButtonEnabled(context)) }
    var lang by remember { mutableStateOf(TranslationPrefs.lang(context)) }
    var saved by remember { mutableStateOf(false) }
    var showPad by rememberSaveable { mutableStateOf(false) }
    // [Doro fusion] Show which model is currently picked for translation.
    val repo = rememberProviderRepository()
    val cfg = repo?.config?.collectAsState()?.value
    val chosenId = TranslationPrefs.entryId(context)
    val chosen = remember(cfg, chosenId) {
        if (cfg == null || chosenId == null) null
        else TranslationPolicy.usableEntries(cfg.modelEntries, cfg.instances).find { it.id == chosenId }
    }
    if (showPad) {
        TranslateScreen(onBack = { showPad = false })
        return
    }

    SettingsScaffold(title = stringResource(R.string.translation_settings_title), onBack = onBack) {
        SettingsSection(footer = stringResource(R.string.translation_settings_footer)) {
            SettingsSwitchRow(
                title = stringResource(R.string.translation_enable),
                checked = enabled,
                onCheckedChange = { enabled = it; TranslationPrefs.setEnabled(context, it); saved = false },
                showDivider = false,
            )
        }
        SettingsSection(footer = stringResource(R.string.translation_message_button_footer)) {
            SettingsSwitchRow(
                title = stringResource(R.string.translation_message_button),
                checked = messageButton,
                onCheckedChange = {
                    messageButton = it
                    TranslationPrefs.setMessageButtonEnabled(context, it)
                },
                showDivider = false,
            )
        }
        SettingsSection {
            Column(modifier = Modifier.padding(16.dp)) {
                Button(onClick = { showPad = true }) {
                    Text(stringResource(R.string.translate_pad_title))
                }
                Text(
                    text = if (chosen != null) stringResource(R.string.translation_current_model, chosen.baseModel.displayName)
                    else stringResource(R.string.translation_no_model),
                    modifier = Modifier.padding(top = 6.dp),
                )
                // [Doro fusion] Forget the picked translation model (explicit).
                var hasEntry by remember { mutableStateOf(TranslationPrefs.entryId(context) != null) }
                if (hasEntry) {
                    TextButton(onClick = {
                        TranslationPrefs.setEntryId(context, null)
                        hasEntry = false
                    }) { Text(stringResource(R.string.translation_clear_model)) }
                }
            }
        }
        SettingsSection(header = stringResource(R.string.translation_language)) {
            Column(Modifier.fillMaxWidth().padding(16.dp)) {
                // [Doro fusion] Quick target-language chips (applied + saved on tap).
                Row(Modifier.padding(bottom = 4.dp)) {
                    for (chip in listOf("English", "日本語", "한국어", "繁體中文")) {
                        OutlinedButton(
                            modifier = Modifier.padding(end = 6.dp),
                            onClick = {
                                lang = chip
                                TranslationPrefs.setLang(context, chip)
                                saved = true
                            },
                        ) { Text(chip) }
                    }
                }
                OutlinedTextField(value = lang, onValueChange = { lang = it; saved = false },
                    modifier = Modifier.fillMaxWidth(), singleLine = true,
                    label = { Text(stringResource(R.string.translation_language)) })
                Button(onClick = { TranslationPrefs.setLang(context, lang); saved = true },
                    modifier = Modifier.padding(top = 8.dp)) {
                    Text(stringResource(if (saved) R.string.client_compat_saved else R.string.client_compat_save))
                }
            }
        }
    }
}
