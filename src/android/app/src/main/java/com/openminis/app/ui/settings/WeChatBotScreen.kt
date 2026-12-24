package com.openminis.app.ui.settings

import android.graphics.Bitmap
import android.graphics.Color
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import com.google.zxing.BarcodeFormat
import com.google.zxing.EncodeHintType
import com.google.zxing.qrcode.QRCodeWriter
import com.openminis.app.R
import com.openminis.app.data.model.ProviderConfig
import com.openminis.app.i18n.TranslationPolicy
import com.openminis.app.ui.quota.rememberProviderRepository
import io.github.nanomuse.wechat.IlinkClient
import io.github.nanomuse.wechat.WeChatBinder
import io.github.nanomuse.wechat.WeChatBot
import io.github.nanomuse.wechat.WeChatBotService
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.text.DateFormat
import java.util.Date

/**
 * [WeChat/iLink] Settings page for the WeChat ClawBot bridge. Everything is
 * off by default; binding is a QR scan, credentials live in encrypted prefs.
 */
@Composable
fun WeChatBotScreen(onBack: () -> Unit) {
    val context = LocalContext.current
    val status by WeChatBot.status.collectAsState()
    val bound by WeChatBot.bound.collectAsState()
    val recent by WeChatBot.recent.collectAsState()

    var enabled by remember { mutableStateOf(WeChatBot.enabled(context)) }
    var whitelistText by remember { mutableStateOf(WeChatBot.whitelist(context).joinToString("\n")) }
    var whitelistSaved by remember { mutableStateOf(false) }
    var confirmUnbind by remember { mutableStateOf(false) }
    var pin by remember { mutableStateOf("") }
    // [WeChat v2] Optional dedicated reply model (null = default primary group).
    val repo = rememberProviderRepository()
    val providerCfg by remember(repo) {
        repo?.config ?: kotlinx.coroutines.flow.MutableStateFlow(ProviderConfig())
    }.collectAsState()
    val modelCandidates = remember(providerCfg) {
        TranslationPolicy.usableEntries(providerCfg.modelEntries, providerCfg.instances)
    }
    var replyEntryId by remember { mutableStateOf(WeChatBot.replyEntryId(context)) }
    var choosingModel by remember { mutableStateOf(false) }
    // [WeChat v2.1] Undelivered replies queue (manual retry / discard).
    var failedOut by remember { mutableStateOf(WeChatBot.failedOut(context)) }
    var failedNote by remember { mutableStateOf<String?>(null) }
    val uiScope = rememberCoroutineScope()
    val clipboard = LocalClipboardManager.current

    val binder = remember { WeChatBinder(context) }
    val bindState by binder.state.collectAsState()
    DisposableEffect(Unit) { onDispose { binder.release() } }
    LaunchedEffect(Unit) { WeChatBot.refresh(context) }
    LaunchedEffect(bindState.status) {
        if (bindState.status == "confirmed") {
            enabled = WeChatBot.enabled(context)
            WeChatBot.refresh(context)
        }
    }
    LaunchedEffect(whitelistSaved) {
        if (whitelistSaved) {
            kotlinx.coroutines.delay(1200)
            whitelistSaved = false
        }
    }

    SettingsScaffold(title = stringResource(R.string.wechat_bot_title), onBack = onBack) {
        Column(modifier = Modifier.padding(horizontal = 16.dp)) {
            SettingsSection(header = null) {
                SettingsSwitchRow(
                    title = stringResource(R.string.wechat_bot_enabled_title),
                    subtitle = stringResource(R.string.wechat_bot_enabled_subtitle),
                    checked = enabled,
                    onCheckedChange = { value ->
                        enabled = value
                        WeChatBot.setEnabled(context, value)
                    },
                    showDivider = false,
                )
            }

            Spacer(modifier = Modifier.height(16.dp))
            SettingsSection(header = stringResource(R.string.wechat_bot_status_title)) {
                Column(modifier = Modifier.padding(16.dp)) {
                    Text(
                        text = if (bound) {
                            stringResource(R.string.wechat_bot_bound_info, WeChatBot.botId(context).ifBlank { "—" })
                        } else {
                            stringResource(R.string.wechat_bot_not_bound)
                        },
                        style = MaterialTheme.typography.bodyMedium,
                    )
                    if (bound && WeChatBot.boundAt(context) > 0L) {
                        Text(
                            text = stringResource(
                                R.string.wechat_bot_bound_time,
                                DateFormat.getDateTimeInstance(DateFormat.SHORT, DateFormat.SHORT).format(Date(WeChatBot.boundAt(context))),
                            ),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    Spacer(modifier = Modifier.height(4.dp))
                    Text(
                        text = stringResource(R.string.wechat_bot_status_label, stateLabel(status.state)),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    if (status.detail.isNotBlank()) {
                        Text(
                            text = status.detail,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    Spacer(modifier = Modifier.height(10.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        Button(
                            onClick = { pin = ""; binder.start() },
                            enabled = !bindState.active,
                        ) {
                            Text(stringResource(R.string.wechat_bot_bind))
                        }
                        if (bound) {
                            OutlinedButton(onClick = { confirmUnbind = true }) {
                                Text(stringResource(R.string.wechat_bot_unbind))
                            }
                        }
                    }
                    if (bound) {
                        Row {
                            TextButton(onClick = { WeChatBotService.restart(context) }) {
                                Text(stringResource(R.string.wechat_bot_restart))
                            }
                            // [Doro fusion] Copy the bot id (handy for logs/whitelist).
                            TextButton(onClick = {
                                clipboard.setText(AnnotatedString(WeChatBot.botId(context)))
                            }) { Text(stringResource(R.string.wechat_bot_copy_id)) }
                        }
                    }
                }
            }

            Spacer(modifier = Modifier.height(16.dp))
            SettingsSection(
                header = stringResource(R.string.wechat_bot_reply_model_title),
                footer = stringResource(R.string.wechat_bot_reply_model_footer),
            ) {
                Column(modifier = Modifier.padding(16.dp)) {
                    val chosen = modelCandidates.find { it.id == replyEntryId }
                    val chosenInst = providerCfg.instances.find { it.id == chosen?.providerInstanceId }
                    Text(
                        text = if (chosen != null) {
                            stringResource(
                                R.string.wechat_bot_reply_model_current,
                                chosenInst?.label.orEmpty(),
                                chosen.baseModel.displayName,
                            )
                        } else {
                            stringResource(R.string.wechat_bot_reply_model_default)
                        },
                        style = MaterialTheme.typography.bodyMedium,
                    )
                    val lastGood = remember {
                        modelCandidates.find { it.id == WeChatBot.lastGoodEntryId(context) }
                    }
                    if (lastGood != null) {
                        val lgInst = providerCfg.instances.find { it.id == lastGood.providerInstanceId }
                        Text(
                            text = stringResource(
                                R.string.wechat_bot_last_good,
                                lgInst?.label.orEmpty(),
                                lastGood.baseModel.displayName,
                            ),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    var cooledCount by remember { mutableStateOf(WeChatBot.cooledEntryIds(context).size) }
                    if (cooledCount > 0) {
                        val cooledNames = remember {
                            WeChatBot.cooledEntryIds(context).mapNotNull { id -> modelCandidates.find { it.id == id }?.baseModel?.displayName }
                        }
                        Text(
                            text = stringResource(R.string.wechat_bot_cooled_models, cooledCount, cooledNames.joinToString("、")),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.error,
                        )
                        TextButton(onClick = {
                            WeChatBot.cooledEntryIds(context).forEach { WeChatBot.clearEntryCooldown(context, it) }
                            cooledCount = 0
                        }) { Text(stringResource(R.string.wechat_bot_clear_cooldown)) }
                    }
                    Spacer(modifier = Modifier.height(8.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        OutlinedButton(onClick = { choosingModel = true }) {
                            Text(stringResource(R.string.wechat_bot_reply_model_choose))
                        }
                        if (replyEntryId != null) {
                            TextButton(onClick = {
                                replyEntryId = null
                                WeChatBot.setReplyEntryId(context, null)
                            }) { Text(stringResource(R.string.wechat_bot_reply_model_clear)) }
                        }
                    }
                }
            }

            if (bindState.active || bindState.qrContent.isNotBlank()) {
                Spacer(modifier = Modifier.height(16.dp))
                SettingsSection(header = stringResource(R.string.wechat_bot_bind)) {
                    Column(modifier = Modifier.padding(16.dp)) {
                        val qr = remember(bindState.qrContent) {
                            if (bindState.qrContent.isBlank()) null else qrBitmap(bindState.qrContent, 640)
                        }
                        if (qr != null) {
                            Image(
                                bitmap = qr.asImageBitmap(),
                                contentDescription = null,
                                modifier = Modifier.size(220.dp).align(Alignment.CenterHorizontally),
                            )
                            Spacer(modifier = Modifier.height(8.dp))
                        }
                        Text(
                            text = stringResource(R.string.wechat_bot_qr_hint),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        Spacer(modifier = Modifier.height(4.dp))
                        Text(
                            text = bindStatusText(bindState.status, bindState.message),
                            style = MaterialTheme.typography.bodyMedium,
                        )
                        if (bindState.status == "need_pin" || bindState.status == "pin_wrong") {
                            Spacer(modifier = Modifier.height(8.dp))
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                OutlinedTextField(
                                    value = pin,
                                    onValueChange = { pin = it.filter { c -> c.isDigit() }.take(8) },
                                    label = { Text(stringResource(R.string.wechat_bot_pin_hint)) },
                                    singleLine = true,
                                    modifier = Modifier.weight(1f),
                                )
                                Spacer(modifier = Modifier.size(8.dp))
                                Button(
                                    onClick = { binder.submitPin(pin); pin = "" },
                                    enabled = pin.isNotBlank(),
                                ) {
                                    Text(stringResource(R.string.wechat_bot_pin_ok))
                                }
                            }
                        }
                        if (bindState.qrContent.isNotBlank()) {
                            Spacer(modifier = Modifier.height(8.dp))
                            Text(
                                text = stringResource(R.string.wechat_bot_qr_link),
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                            SelectionContainer {
                                Text(
                                    text = bindState.qrContent,
                                    style = MaterialTheme.typography.bodySmall,
                                    fontFamily = FontFamily.Monospace,
                                )
                            }
                        }
                        Spacer(modifier = Modifier.height(8.dp))
                        TextButton(onClick = { binder.cancel() }) {
                            Text(stringResource(R.string.wechat_bot_cancel))
                        }
                    }
                }
            }

            Spacer(modifier = Modifier.height(16.dp))
            SettingsSection(
                header = stringResource(R.string.wechat_bot_whitelist_title),
                footer = stringResource(R.string.wechat_bot_whitelist_subtitle),
            ) {
                Column(modifier = Modifier.padding(16.dp)) {
                    OutlinedTextField(
                        value = whitelistText,
                        onValueChange = { whitelistText = it.take(2000) },
                        modifier = Modifier.fillMaxWidth(),
                        minLines = 2,
                        maxLines = 6,
                    )
                    Spacer(modifier = Modifier.height(8.dp))
                    Row {
                        Button(
                            onClick = {
                                WeChatBot.setWhitelist(context, whitelistText.split("\n", ","))
                                whitelistSaved = true
                            },
                            modifier = Modifier.weight(1f),
                        ) {
                            Text(stringResource(if (whitelistSaved) R.string.wechat_bot_whitelist_saved else R.string.wechat_bot_whitelist_save))
                        }
                        // [Doro fusion] Clear the whitelist (empty = only the scanner).
                        TextButton(onClick = {
                            whitelistText = ""
                            WeChatBot.setWhitelist(context, emptyList())
                            whitelistSaved = true
                        }) { Text(stringResource(R.string.wechat_bot_whitelist_clear)) }
                    }
                }
            }

            Spacer(modifier = Modifier.height(16.dp))
            SettingsSection(header = stringResource(R.string.wechat_bot_recent_title)) {
                Column(modifier = Modifier.padding(16.dp)) {
                    if (recent.isEmpty()) {
                        Text(
                            text = stringResource(R.string.wechat_bot_recent_empty),
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    } else {
                        // [Doro fusion] Last reply latency: newest "out" minus the
                        // newest "in" that precedes it in the same peer's log.
                        val latency = run {
                            val newestOut = recent.firstOrNull { it.dir == "out" } ?: return@run null
                            val beforeIn = recent.firstOrNull { it.dir == "in" && it.who == newestOut.who && it.at <= newestOut.at }
                                ?: return@run null
                            ((newestOut.at - beforeIn.at).coerceAtLeast(0)) / 1000
                        }
                        if (latency != null) {
                            Text(
                                stringResource(R.string.wechat_bot_last_latency, latency),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.padding(bottom = 6.dp),
                            )
                        }
                        for (e in recent) {
                            val tag = stringResource(if (e.dir == "out") R.string.wechat_bot_recent_out else R.string.wechat_bot_recent_in)
                            val who = e.who.filter { it.isLetterOrDigit() }.take(6)
                            Text(
                                text = "[$tag · $who] ${e.text}",
                                style = MaterialTheme.typography.bodySmall,
                                maxLines = 2,
                            )
                        }
                        Spacer(modifier = Modifier.height(6.dp))
                        Row {
                            TextButton(onClick = { WeChatBot.clearLog(context) }) {
                                Text(stringResource(R.string.wechat_bot_recent_clear))
                            }
                            // [Doro fusion] Copy the visible recent messages.
                            TextButton(onClick = {
                                val txt = recent.joinToString("\n") { e ->
                                    val tag = if (e.dir == "out") "out" else "in"
                                    val who = e.who.filter { it.isLetterOrDigit() }.take(6)
                                    "[$tag · $who] ${e.text}"
                                }
                                clipboard.setText(AnnotatedString(txt))
                            }) { Text(stringResource(R.string.wechat_bot_recent_copy)) }
                        }
                    }
                }
            }

            if (failedOut.isNotEmpty()) {
                Spacer(modifier = Modifier.height(16.dp))
                SettingsSection(
                    header = stringResource(R.string.wechat_bot_failed_title),
                    footer = stringResource(R.string.wechat_bot_failed_footer),
                ) {
                    Column(modifier = Modifier.padding(16.dp)) {
                        for (f in failedOut) {
                            Text(
                                text = "[${f.who.filter { it.isLetterOrDigit() }.take(6)}] ${f.text}",
                                style = MaterialTheme.typography.bodySmall,
                            )
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                TextButton(onClick = {
                                    failedNote = null
                                    uiScope.launch {
                                        val token = WeChatBot.token(context)
                                        val ct = WeChatBot.contextToken(context, f.who).orEmpty()
                                        if (token == null || ct.isBlank()) {
                                            failedNote = context.getString(R.string.wechat_bot_failed_no_token)
                                            return@launch
                                        }
                                        val ok = withContext(Dispatchers.IO) {
                                            runCatching {
                                                IlinkClient(WeChatBot.baseUrl(context), token)
                                                    .sendTextChunked(f.who, ct, f.text).ok
                                            }.getOrDefault(false)
                                        }
                                        if (ok) {
                                            WeChatBot.log(context, "out", f.who, f.text)
                                            failedOut = WeChatBot.removeFailedOut(context, f.at, f.who, f.text)
                                        } else {
                                            failedNote = context.getString(R.string.wechat_bot_failed_retry_failed)
                                        }
                                    }
                                }) { Text(stringResource(R.string.wechat_bot_failed_retry)) }
                                TextButton(onClick = {
                                    failedOut = WeChatBot.removeFailedOut(context, f.at, f.who, f.text)
                                }) { Text(stringResource(R.string.wechat_bot_failed_discard)) }
                            }
                        }
                        failedNote?.let {
                            Text(
                                it,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.error,
                            )
                        }
                        Row {
                            TextButton(onClick = {
                                WeChatBot.clearFailedOut(context)
                                failedOut = emptyList()
                            }) { Text(stringResource(R.string.wechat_bot_failed_clear)) }
                            // [Doro fusion] Retry every queued reply once, oldest first.
                            TextButton(onClick = {
                                failedNote = null
                                uiScope.launch {
                                    val token = WeChatBot.token(context) ?: return@launch
                                    var remaining = failedOut
                                    var okCount = 0
                                    for (f in failedOut.reversed()) {
                                        val ct = WeChatBot.contextToken(context, f.who).orEmpty()
                                        if (ct.isBlank()) continue
                                        val ok = withContext(Dispatchers.IO) {
                                            runCatching {
                                                IlinkClient(WeChatBot.baseUrl(context), token)
                                                    .sendTextChunked(f.who, ct, f.text).ok
                                            }.getOrDefault(false)
                                        }
                                        if (ok) {
                                            WeChatBot.log(context, "out", f.who, f.text)
                                            remaining = WeChatBot.removeFailedOut(context, f.at, f.who, f.text)
                                            okCount++
                                        }
                                    }
                                    failedOut = remaining
                                    failedNote = context.getString(R.string.wechat_bot_failed_retry_all_done, okCount, remaining.size)
                                }
                            }) { Text(stringResource(R.string.wechat_bot_failed_retry_all)) }
                        }
                    }
                }
            }

            Spacer(modifier = Modifier.height(14.dp))
            Text(
                text = stringResource(R.string.wechat_bot_privacy),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(horizontal = 4.dp),
            )
            Spacer(modifier = Modifier.height(28.dp))
        }
    }

    if (choosingModel) {
        AlertDialog(
            onDismissRequest = { choosingModel = false },
            title = { Text(stringResource(R.string.wechat_bot_reply_model_choose)) },
            text = {
                if (modelCandidates.isEmpty()) {
                    Text(stringResource(R.string.wechat_bot_reply_model_empty))
                } else {
                    LazyColumn {
                        items(modelCandidates, key = { it.id }) { candidate ->
                            val inst = providerCfg.instances.find { it.id == candidate.providerInstanceId }
                            TextButton(onClick = {
                                replyEntryId = candidate.id
                                WeChatBot.setReplyEntryId(context, candidate.id)
                                choosingModel = false
                            }) {
                                Text("${inst?.label.orEmpty()} · ${candidate.baseModel.displayName}")
                            }
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { choosingModel = false }) {
                    Text(stringResource(R.string.wechat_bot_cancel))
                }
            },
        )
    }

    if (confirmUnbind) {
        AlertDialog(
            onDismissRequest = { confirmUnbind = false },
            title = { Text(stringResource(R.string.wechat_bot_unbind)) },
            text = { Text(stringResource(R.string.wechat_bot_unbind_confirm)) },
            confirmButton = {
                TextButton(onClick = {
                    confirmUnbind = false
                    WeChatBot.clearBinding(context)
                    WeChatBot.setEnabled(context, false)
                    enabled = false
                    WeChatBot.refresh(context)
                }) { Text(stringResource(R.string.wechat_bot_unbind)) }
            },
            dismissButton = {
                TextButton(onClick = { confirmUnbind = false }) { Text(stringResource(R.string.wechat_bot_cancel)) }
            },
        )
    }
}

@Composable
private fun stateLabel(state: String): String = stringResource(
    when (state) {
        "off" -> R.string.wechat_bot_state_off
        "unbound" -> R.string.wechat_bot_state_unbound
        "polling" -> R.string.wechat_bot_state_polling
        "replying" -> R.string.wechat_bot_state_replying
        "retry" -> R.string.wechat_bot_state_retry
        "paused" -> R.string.wechat_bot_state_paused
        "needs_rebind" -> R.string.wechat_bot_state_needs_rebind
        "send_failed" -> R.string.wechat_bot_state_send_failed
        else -> R.string.wechat_bot_state_off
    },
)

@Composable
private fun bindStatusText(status: String, message: String): String = when (status) {
    "wait" -> stringResource(R.string.wechat_bot_qr_wait)
    "scaned" -> stringResource(R.string.wechat_bot_qr_scaned)
    "need_pin" -> stringResource(R.string.wechat_bot_qr_need_pin)
    "pin_wrong" -> stringResource(R.string.wechat_bot_qr_pin_wrong)
    "expired" -> stringResource(R.string.wechat_bot_qr_expired)
    "confirmed" -> stringResource(R.string.wechat_bot_qr_confirmed)
    "already_bound" -> stringResource(R.string.wechat_bot_qr_already)
    "failed" -> stringResource(R.string.wechat_bot_qr_failed, message)
    else -> ""
}

private fun qrBitmap(text: String, size: Int): Bitmap? = runCatching {
    val hints = mapOf(
        EncodeHintType.MARGIN to 2,
        EncodeHintType.CHARACTER_SET to "UTF-8",
    )
    val matrix = QRCodeWriter().encode(text, BarcodeFormat.QR_CODE, size, size, hints)
    val w = matrix.width
    val h = matrix.height
    val pixels = IntArray(w * h)
    for (y in 0 until h) {
        val offset = y * w
        for (x in 0 until w) {
            pixels[offset + x] = if (matrix.get(x, y)) Color.BLACK else Color.WHITE
        }
    }
    Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888).apply { setPixels(pixels, 0, w, 0, 0, w, h) }
}.getOrNull()
