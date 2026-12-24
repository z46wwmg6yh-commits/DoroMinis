package com.openminis.app.ui.settings

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.openminis.app.MinisApp
import com.openminis.app.R
import com.openminis.app.data.model.ProviderConfig
import com.openminis.app.i18n.TranslationOutcome
import com.openminis.app.i18n.TranslationPolicy
import com.openminis.app.i18n.TranslationPrefs
import com.openminis.app.i18n.TranslationRunner
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

/** Ultra-inspired single-purpose pad. No conversation, saved text, auto-run or default-model mutation. */
@Composable
fun TranslateScreen(onBack: () -> Unit) {
    val context = LocalContext.current
    val repo = (context.applicationContext as? MinisApp)?.providerRepositoryOrNull
    // Existing in-memory metadata only: no refresh, credentials or provider probing on entry.
    val config = repo?.config?.collectAsState()?.value ?: remember { ProviderConfig() }
    val candidates = TranslationPolicy.usableEntries(config.modelEntries, config.instances)
    var selectedId by remember {
        mutableStateOf(TranslationPrefs.entryId(context)
            ?: TranslationRunner.resolveEntry(config.modelEntries, config.instances, null)?.id)
    }
    val entry = candidates.find { it.id == selectedId }
    val instance = config.instances.find { it.id == entry?.providerInstanceId }
    val scope = rememberCoroutineScope()
    // Deliberately not rememberSaveable: source/result never enter saved-instance state or prefs.
    var source by remember { mutableStateOf("") }
    var target by remember { mutableStateOf(TranslationPrefs.lang(context)) }
    var result by remember { mutableStateOf("") }
    var status by remember { mutableStateOf<Int?>(null) }
    var busy by remember { mutableStateOf(false) }
    var choosing by remember { mutableStateOf(false) }
    var job by remember { mutableStateOf<Job?>(null) }
    var runningLabel by remember { mutableStateOf("") }
    val currentLabel = if (entry != null && instance != null) {
        stringResource(R.string.translate_pad_using, instance.label, entry.model.displayName, entry.model.id)
    } else stringResource(R.string.translate_pad_no_model)
    val leave: () -> Unit = { job?.cancel(); onBack() }
    BackHandler(onBack = leave)
    DisposableEffect(Unit) { onDispose { job?.cancel() } }

    SettingsScaffold(title = stringResource(R.string.translate_pad_title), onBack = leave) {
        SettingsSection(footer = stringResource(R.string.translate_pad_privacy)) {
            Column(Modifier.fillMaxWidth().padding(16.dp)) {
                Text(
                    if (busy) runningLabel else currentLabel,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                TextButton(enabled = !busy, onClick = { choosing = true }) {
                    Text(stringResource(R.string.translate_pad_choose))
                }
                OutlinedTextField(
                    value = target,
                    onValueChange = { if (it.length <= TranslationPolicy.MAX_TARGET_CHARS) { target = it; result = ""; status = null } },
                    enabled = !busy, singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                    label = { Text(stringResource(R.string.translation_language)) },
                )
                OutlinedTextField(
                    value = source,
                    onValueChange = { if (it.length <= TranslationPolicy.MAX_SOURCE_CHARS) { source = it; result = ""; status = null } },
                    enabled = !busy, minLines = 4,
                    modifier = Modifier.fillMaxWidth().padding(top = 12.dp),
                    label = { Text(stringResource(R.string.translate_pad_source)) },
                    supportingText = { Text("${source.length} / ${TranslationPolicy.MAX_SOURCE_CHARS}") },
                )
                Text(stringResource(R.string.translate_pad_target, target), modifier = Modifier.padding(top = 12.dp))
                Button(
                    enabled = !busy && entry != null && TranslationPolicy.validInput(source, target),
                    onClick = {
                        // Guard before launch (not inside it), so queued taps cannot dispatch twice.
                        if (!busy && entry != null && TranslationPolicy.validInput(source, target)) {
                            val pinnedId = entry.id
                            val pinnedInstance = instance?.copy()
                            val pinnedEntry = entry.copy()
                            runningLabel = currentLabel
                            val input = source
                            val language = target.trim()
                            busy = true
                            result = ""
                            status = null
                            job = scope.launch {
                                try {
                                    when (val outcome = TranslationRunner.translate(
                                        context, input, language, pinnedId, pinnedEntry, pinnedInstance,
                                    )) {
                                        is TranslationOutcome.Text -> result = outcome.value
                                        is TranslationOutcome.Failed -> status = R.string.translate_pad_failed
                                    }
                                } catch (e: CancellationException) {
                                    throw e
                                } catch (_: Exception) {
                                    status = R.string.translate_pad_failed
                                } finally {
                                    busy = false
                                }
                            }
                        }
                    },
                    modifier = Modifier.padding(top = 8.dp),
                ) { Text(stringResource(if (busy) R.string.translate_pad_working else R.string.translate_pad_run)) }
                if (busy) {
                    TextButton(onClick = { job?.cancel(); result = ""; status = R.string.translate_pad_cancelled }) {
                        Text(stringResource(R.string.translate_pad_cancel))
                    }
                }
                // [Doro fusion] Clear source text + result in one tap (no model call).
                TextButton(
                    enabled = !busy && (source.isNotEmpty() || result.isNotEmpty()),
                    onClick = { source = ""; result = ""; status = null },
                ) { Text(stringResource(R.string.translate_pad_clear)) }
                status?.let { Text(stringResource(it), color = MaterialTheme.colorScheme.onSurfaceVariant) }
            }
        }
        if (result.isNotBlank()) {
            val clipboard = LocalClipboardManager.current
            SettingsSection(header = stringResource(R.string.translate_pad_result)) {
                Column(Modifier.fillMaxWidth()) {
                    Text(result, modifier = Modifier.fillMaxWidth().padding(16.dp))
                    TextButton(
                        modifier = Modifier.padding(start = 8.dp, bottom = 4.dp),
                        onClick = { clipboard.setText(AnnotatedString(result)) },
                    ) { Text(stringResource(R.string.translate_pad_copy)) }
                }
            }
        }
    }
    if (choosing) {
        AlertDialog(
            onDismissRequest = { choosing = false },
            title = { Text(stringResource(R.string.translate_pad_choose)) },
            text = {
                if (candidates.isEmpty()) Text(stringResource(R.string.translate_pad_no_model))
                else LazyColumn {
                    items(candidates, key = { it.id }) { candidate ->
                        val provider = config.instances.find { it.id == candidate.providerInstanceId }
                        TextButton(onClick = {
                            selectedId = candidate.id
                            // Explicit user selection writes only the dedicated translation slot.
                            TranslationPrefs.setEntryId(context, candidate.id)
                            result = ""
                            status = null
                            choosing = false
                        }) {
                            Text(stringResource(R.string.translate_pad_using,
                                provider?.label.orEmpty(), candidate.model.displayName, candidate.model.id))
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { choosing = false }) { Text(stringResource(R.string.translate_pad_close)) }
            },
        )
    }
}
