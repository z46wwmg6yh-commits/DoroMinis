package com.openminis.app.ui.chat

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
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

/**
 * [Doro fusion] In-memory only translations produced by the explicit button.
 * Nothing is written to prefs, DB or files; a new process starts empty.
 */
internal object MessageTranslateCache {
    val results = mutableStateMapOf<String, String>()
}

/**
 * [Doro fusion] Explicit "Translate" button under a finished assistant reply.
 *
 * Rules (all deliberate):
 *  - OFF by default (TranslationPrefs.isMessageButtonEnabled); when off this
 *    composable draws nothing at all;
 *  - only the visible last text block of a finished reply hosts it; streaming
 *    messages show no button;
 *  - nothing is sent until the user taps the button; each tap sends only this
 *    message's text to the translation model the user explicitly picked in
 *    Settings → Translation (TranslationPrefs.entryId) — never the main chat
 *    default; without a saved usable choice it refuses and says so;
 *  - the result is shown locally only (in-memory cache), never saved;
 *  - leaving the item or tapping Cancel cancels the running request.
 */
@Composable
internal fun MessageTranslateRow(
    messageKey: String,
    sourceText: String,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val clipboard = LocalClipboardManager.current
    if (!TranslationPrefs.isMessageButtonEnabled(context)) return
    var busy by remember(messageKey) { mutableStateOf(false) }
    var statusRes by remember(messageKey) { mutableStateOf<Int?>(null) }
    var job by remember(messageKey) { mutableStateOf<Job?>(null) }
    val scope = rememberCoroutineScope()
    DisposableEffect(messageKey) { onDispose { job?.cancel() } }
    val result = MessageTranslateCache.results[messageKey]

    fun start() {
        if (busy) return
        val pinnedId = TranslationPrefs.entryId(context)
        if (pinnedId == null) {
            statusRes = R.string.message_translate_no_model
            return
        }
        val repo = (context.applicationContext as? MinisApp)?.providerRepositoryOrNull
        val config = repo?.config?.value ?: ProviderConfig()
        val usable = TranslationPolicy.usableEntries(config.modelEntries, config.instances)
        val pinnedEntry = usable.find { it.id == pinnedId }
        val pinnedInstance = pinnedEntry?.let { e -> config.instances.find { it.id == e.providerInstanceId }?.copy() }
        if (pinnedEntry == null || pinnedInstance == null) {
            statusRes = R.string.message_translate_model_unavailable
            return
        }
        val target = TranslationPrefs.lang(context)
        if (!TranslationPolicy.validInput(sourceText, target)) {
            statusRes = R.string.message_translate_too_long
            return
        }
        statusRes = null
        busy = true
        val pinned = pinnedEntry.copy()
        job = scope.launch {
            try {
                when (val outcome = TranslationRunner.translate(
                    context, sourceText, target, pinnedId, pinned, pinnedInstance,
                )) {
                    is TranslationOutcome.Text -> {
                        MessageTranslateCache.results[messageKey] = outcome.value
                        statusRes = null
                    }
                    is TranslationOutcome.Failed -> statusRes = R.string.message_translate_failed
                }
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                statusRes = R.string.message_translate_failed
            } finally {
                busy = false
            }
        }
    }

    Column(modifier.padding(top = 2.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            TextButton(enabled = !busy, onClick = { start() }) {
                Text(stringResource(if (busy) R.string.message_translate_busy else R.string.message_translate_button))
            }
            if (busy) {
                TextButton(onClick = {
                    job?.cancel()
                    statusRes = R.string.message_translate_cancelled
                }) { Text(stringResource(R.string.message_translate_cancel)) }
            } else if (result != null) {
                // [Doro fusion] Copy the shown translation.
                TextButton(onClick = { clipboard.setText(AnnotatedString(result)) }) {
                    Text(stringResource(R.string.message_translate_copy))
                }
                TextButton(onClick = { MessageTranslateCache.results.remove(messageKey) }) {
                    Text(stringResource(R.string.message_translate_hide))
                }
            }
        }
        statusRes?.let {
            Text(
                stringResource(it),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        if (result != null) {
            Text(
                stringResource(R.string.message_translate_result_label, TranslationPrefs.lang(context)),
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            SelectionContainer {
                Text(
                    result,
                    style = MaterialTheme.typography.bodyMedium,
                    modifier = Modifier.padding(top = 2.dp),
                )
            }
        }
    }
}
