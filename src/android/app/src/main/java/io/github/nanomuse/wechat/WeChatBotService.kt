package io.github.nanomuse.wechat

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import androidx.core.app.NotificationCompat
import com.openminis.app.R
import com.openminis.app.logging.AppLogger
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import java.util.concurrent.ConcurrentHashMap

/**
 * [WeChat/iLink] Foreground service that keeps the ClawBot long-poll alive.
 *
 * Loop: getupdates (35s long-poll) → for each finished USER text message from
 * an allowed peer → run it through the normal agent loop (headless session
 * per peer) → sendmessage with the inbound context_token. Default OFF.
 */
class WeChatBotService : Service() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var poller: Job? = null

    // [WeChat v2] Per-peer latest-only dispatch: an inbound message replaces
    // any older pending one for that peer and cancels its in-flight reply
    // (stopping the headless generation too); up to three peers are answered
    // at the same time, the rest wait for a slot.
    private data class Pending(val client: IlinkClient, val msgs: List<IlinkClient.InboundMsg>)
    private val pending = ConcurrentHashMap<String, Pending>()
    private val peerJobs = ConcurrentHashMap<String, Job>()
    private val replySlots = Semaphore(3)

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) {
            WeChatBot.setEnabled(this, false)
            stopSelf()
            return START_NOT_STICKY
        }
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                startForeground(NOTIFICATION_ID, buildNotification(), ServiceInfo.FOREGROUND_SERVICE_TYPE_REMOTE_MESSAGING)
            } else {
                startForeground(NOTIFICATION_ID, buildNotification())
            }
        } catch (e: Exception) {
            AppLogger.warning(TAG, "startForeground failed: ${e.message}")
            stopSelf()
            return START_NOT_STICKY
        }
        if (poller == null || poller?.isActive != true) {
            poller = scope.launch { pollLoop() }
        }
        return START_STICKY
    }

    override fun onDestroy() {
        scope.cancel()
        pending.clear()
        peerJobs.clear()
        super.onDestroy()
        runCatching { WeChatBot.setStatus("off") }
    }

    private suspend fun pollLoop() {
        var failures = 0
        while (scope.isActive) {
            if (!WeChatBot.enabled(this) || !WeChatBot.isBound(this)) {
                WeChatBot.setStatus(if (WeChatBot.enabled(this)) "unbound" else "off")
                break
            }
            val waitUntil = WeChatBot.pausedUntil(this)
            if (waitUntil > System.currentTimeMillis()) {
                WeChatBot.setStatus("paused", "token 失效，暂停到 " + java.text.DateFormat.getTimeInstance().format(java.util.Date(waitUntil)))
                delay(30_000)
                continue
            }
            val token = WeChatBot.token(this) ?: break
            val client = IlinkClient(WeChatBot.baseUrl(this), token)
            try {
                WeChatBot.setStatus("polling")
                val r = client.getUpdates(WeChatBot.cursor(this), 35_000)
                if (r.ret == -14 || r.errcode == -14) {
                    // Token/session revoked (re-bound elsewhere or expired): back off 1h.
                    WeChatBot.setPausedUntil(this, System.currentTimeMillis() + 3_600_000L)
                    WeChatBot.clearContextTokens(this)
                    WeChatBot.setStatus("needs_rebind", "token 已失效，请在设置里重新扫码")
                    AppLogger.warning(TAG, "getupdates ret=-14 → paused 1h")
                    continue
                }
                if (!r.ok) {
                    failures += 1
                    WeChatBot.setStatus("retry", "ret=${r.ret} errcode=${r.errcode} ${r.errmsg}")
                    delay(if (failures >= 3) 30_000 else 2_000)
                    continue
                }
                failures = 0
                if (r.cursor.isNotEmpty()) WeChatBot.setCursor(this, r.cursor)
                for (m in r.msgs) {
                    runCatching { dispatch(client, m) }
                        .onFailure { AppLogger.warning(TAG, "dispatch failed: ${it.message}") }
                }
                // No messages (long-poll timed out) → loop immediately.
            } catch (e: Exception) {
                if (!scope.isActive) break
                failures += 1
                WeChatBot.setStatus("retry", e.javaClass.simpleName + ": " + (e.message ?: ""))
                delay(if (failures >= 3) 30_000 else 2_000)
            }
        }
        if (WeChatBot.enabled(this) && WeChatBot.isBound(this)) {
            // Loop ended for an unexpected reason while still enabled — let the
            // next startService retry later rather than spinning hot.
            AppLogger.info(TAG, "poll loop ended; service stays until stopped")
        }
    }

    /**
     * Filter, de-duplicate and hand one inbound message to its peer worker.
     * Never suspends the poll loop: the reply runs in its own coroutine.
     */
    private fun dispatch(client: IlinkClient, m: IlinkClient.InboundMsg) {
        if (m.groupId.isNotBlank()) return // iLink bots cannot join groups
        if (m.messageType != 1) return // only user messages
        if (m.messageState != 2) return // only finished messages
        if (m.fromUserId.isBlank()) return
        if (!WeChatBot.allows(this, m.fromUserId)) {
            AppLogger.info(TAG, "ignored message from non-whitelisted peer")
            return
        }
        // [WeChat v2] Replay guard: the same message id delivered again after
        // a reconnect / cursor replay must not trigger a second reply.
        if (!WeChatBot.markMessageSeenIfNew(this, m.messageId)) {
            AppLogger.info(TAG, "duplicate message ignored")
            return
        }
        val peer = m.fromUserId
        // [WeChat v2.1] Rapid messages from the same peer are MERGED (newest
        // last, at most 6) and answered once — mirroring the mature plugin's
        // "coalesce pending messages per user" behaviour. A message arriving
        // while an older reply is still generating cancels it and the new
        // worker answers the merged text.
        val merged = ((pending[peer]?.msgs ?: emptyList()) + m).takeLast(6)
        pending[peer] = Pending(client, merged)
        val previous = peerJobs[peer]
        if (previous != null && previous.isActive) {
            // A newer message from the same peer wins: cancel the old reply
            // first and let the new worker start only after the old one has
            // finished its cleanup (so it can stop the old generation safely).
            previous.cancel()
        }
        peerJobs[peer] = scope.launch {
            if (previous != null) runCatching { previous.join() }
            runWorker(peer)
        }
    }

    private suspend fun runWorker(peer: String) {
        replySlots.withPermit {
            val item = pending[peer] ?: return@withPermit
            try {
                handleMessages(item.client, item.msgs)
            } catch (e: CancellationException) {
                // Superseded by a newer message or the service is stopping:
                // stop the in-flight generation for this peer's session.
                withContext(NonCancellable) { stopGenerationFor(peer) }
                throw e
            } finally {
                if (pending[peer] == item) pending.remove(peer)
            }
        }
    }

    /** Ask the headless chat to stop generating for this peer's session. */
    private suspend fun stopGenerationFor(peer: String) {
        val sid = WeChatBot.sessionFor(this, peer) ?: return
        runCatching {
            withContext(Dispatchers.Main) {
                com.openminis.app.debug.HeadlessChatRunner
                    .viewModelFor(this@WeChatBotService, sid)
                    .stopByUser()
            }
        }.onFailure { AppLogger.warning(TAG, "stopGeneration failed: ${it.javaClass.simpleName}") }
    }

    /**
     * Handle one merged batch of inbound messages from the same peer: answer
     * once, in order. Replies that still cannot be delivered after retries
     * are queued locally (WeChatBot.failedOut) for the settings page to retry.
     */
    private suspend fun handleMessages(client: IlinkClient, msgs: List<IlinkClient.InboundMsg>) {
        if (msgs.isEmpty()) return
        val last = msgs.last()
        val peer = last.fromUserId
        val text = msgs.map { it.text.trim() }.filter { it.isNotEmpty() }.joinToString("\n")
        // [WeChat v3] Quote text: inline item/title first, else look up the
        // referenced message id in our local inbound history.
        val quotes = msgs.mapNotNull { m ->
            val inline = m.quoteText.trim()
            val resolved = if (inline.isNotEmpty()) inline else if (m.quoteSvrId.isNotEmpty()) {
                WeChatBot.lookupInboundText(this, m.quoteSvrId).orEmpty()
            } else ""
            resolved.takeIf { it.isNotEmpty() }
        }
        val quote = quotes.distinct().joinToString("\n")
        for (m in msgs) {
            if (m.contextToken.isNotBlank()) WeChatBot.setContextToken(this, m.fromUserId, m.contextToken)
            WeChatBot.log(this, "in", m.fromUserId, if (m.text.isNotBlank()) m.text.trim() else "[${m.kind}]")
            // Remember text message ids so a later svr_id quote can find them.
            if (m.messageId.isNotBlank() && m.text.isNotBlank()) {
                WeChatBot.rememberInboundText(this, m.messageId, m.text)
            }
        }

        // [WeChat v2/v3] Inbound images and files: download + AES-ECB decrypt to
        // local files and hand them to the chat as attachments (one per item).
        val attachments = mutableListOf<com.openminis.app.ui.chat.InputAttachment>()
        var mediaFailed = false
        var failedKind = ""
        for (m in msgs) {
            if (m.media == null) continue
            when (m.kind) {
                "image" -> {
                    val att = runCatching { fetchImageAttachment(client, m) }.getOrNull()
                    if (att != null) attachments.add(att) else { mediaFailed = true; failedKind = "图片" }
                }
                "file" -> {
                    val att = runCatching { fetchFileAttachment(client, m) }.getOrNull()
                    if (att != null) attachments.add(att) else { mediaFailed = true; failedKind = "文件" }
                }
            }
        }
        if (text.isEmpty() && attachments.isEmpty()) {
            if (mediaFailed) {
                replyNotice(client, last, "收到${failedKind}啦，但没下下来（网络或解密失败），稍后再发一次试试 🍊")
                return
            }
            val notice = when (last.kind) {
                "voice", "voice_media" -> "收到语音啦，但这条没转出文字，本姑娘还听不了原始语音… 发文字吧 🍊"
                "file" -> "收到文件" + (last.media?.fileName?.takeIf { it.isNotBlank() }?.let { "「$it」" } ?: "") +
                    "啦，暂时还不支持自动读取文件内容。"
                "video" -> "收到视频啦，暂时还不支持自动看视频…"
                else -> "本姑娘现在还只看得懂文字和图片消息 🍊"
            }
            replyNotice(client, last, notice)
            return
        }
        // [WeChat v2] Quoted/referenced text is folded in front of the user's
        // own text so the model sees what the reply refers to.
        val mediaDefault = if (attachments.any { it.isImage }) "用户发来图片，请查看并回复。" else "用户发来文件，请查看并回复。"
        val promptText = when {
            quote.isNotBlank() && text.isNotEmpty() -> "[引用]\n$quote\n\n$text"
            quote.isNotBlank() -> "[引用]\n$quote\n\n" +
                (if (attachments.isNotEmpty()) mediaDefault else "（对方引用了上面这条消息）")
            text.isNotEmpty() -> text
            else -> mediaDefault
        }
        WeChatBot.setStatus("replying", promptText.take(40))

        var ticket: String? = null
        runCatching { ticket = client.getTypingTicket(peer, last.contextToken) }
        runCatching { ticket?.let { client.sendTyping(peer, it, true) } }

        val reply = WeChatReplyRunner.reply(this, peer, promptText, attachments)
        runCatching { ticket?.let { client.sendTyping(peer, it, false) } }

        val out = reply?.takeIf { it.isNotBlank() }
            ?: "（本姑娘这会儿脑袋卡壳… 几条路线的模型都限流或没回话，稍后再发一次；也可以在「设置→微信 Bot」里换个回复模型 🍊）"
        sendReplyWithRetry(client, last, out)
        WeChatBot.setStatus("polling")
    }

    /**
     * [WeChat v2.1] Send one reply with two automatic retries (1s, 3s). If it
     * still fails (or there is no context token) the text is stored in the
     * local "undelivered" queue so the settings page can retry it later.
     */
    private suspend fun sendReplyWithRetry(client: IlinkClient, m: IlinkClient.InboundMsg, out: String): Boolean {
        val peer = m.fromUserId
        val ct = m.contextToken.ifBlank { WeChatBot.contextToken(this, peer).orEmpty() }
        if (ct.isBlank()) {
            AppLogger.warning(TAG, "no context_token for peer — reply queued as undelivered")
            WeChatBot.addFailedOut(this, peer, out)
            return false
        }
        var res = client.sendTextChunked(peer, ct, out)
        var attempt = 1
        while (!res.ok && attempt <= 2) {
            delay(if (attempt == 1) 1_000L else 3_000L)
            attempt += 1
            res = client.sendTextChunked(peer, ct, out)
        }
        if (res.ok) {
            WeChatBot.log(this, "out", peer, out)
            return true
        }
        AppLogger.warning(TAG, "sendmessage failed after retries ret=${res.ret}")
        WeChatBot.setStatus("send_failed", "ret=${res.ret}")
        WeChatBot.addFailedOut(this, peer, out)
        return false
    }

    /** Send a short fixed notice for a message we cannot turn into a prompt. */
    private suspend fun replyNotice(client: IlinkClient, m: IlinkClient.InboundMsg, notice: String) {
        val ct = m.contextToken.ifBlank { WeChatBot.contextToken(this, m.fromUserId).orEmpty() }
        if (ct.isBlank()) return
        runCatching { client.sendText(m.fromUserId, ct, notice) }
            .onSuccess { WeChatBot.log(this, "out", m.fromUserId, notice) }
    }

    /**
     * [WeChat v3] Download one inbound file item, decrypt it, keep it under
     * filesDir/wechat_incoming and return a DOCUMENT attachment (name kept
     * from the file_item, sanitised; never overwrites an existing file).
     */
    private suspend fun fetchFileAttachment(
        client: IlinkClient,
        m: IlinkClient.InboundMsg,
    ): com.openminis.app.ui.chat.InputAttachment? {
        val media = m.media ?: return null
        val url = WeChatMedia.downloadUrl(media.fullUrl, media.encryptQueryParam) ?: return null
        val key = WeChatMedia.resolveKeyHex("", media.mediaAesKey) ?: return null
        return withContext(Dispatchers.IO) {
            val enc = runCatching { client.downloadBytes(url, WeChatMedia.MAX_MEDIA_BYTES) }.getOrNull()
                ?: return@withContext null
            val plain = runCatching { WeChatMedia.decryptEcb(enc, key) }.getOrNull()
                ?: return@withContext null
            val rawName = media.fileName.ifBlank { "wechat-file-" + System.currentTimeMillis() }
            val safeName = rawName.replace(Regex("[\\\\/:*?\"<>|\\p{Cntrl}]"), "_").take(80)
                .ifBlank { "wechat-file.bin" }
            val mime = WeChatMedia.mimeForFileName(safeName)
            val dir = java.io.File(filesDir, "wechat_incoming").apply { mkdirs() }
            val direct = java.io.File(dir, safeName)
            val target = if (direct.exists()) java.io.File(dir, System.currentTimeMillis().toString() + "-" + safeName) else direct
            runCatching { target.writeBytes(plain) }.getOrNull() ?: return@withContext null
            com.openminis.app.ui.chat.InputAttachment(
                fileName = safeName,
                uri = android.net.Uri.fromFile(target),
                mimeType = mime,
                kind = com.openminis.app.ui.chat.InputAttachment.Kind.DOCUMENT,
            )
        }
    }

    /**
     * [WeChat v2] Download one inbound image, decrypt it, store it under
     * filesDir/wechat_incoming and return an IMAGE attachment. Returns null
     * when the URL/key is missing or decryption/saving fails.
     */
    private suspend fun fetchImageAttachment(
        client: IlinkClient,
        m: IlinkClient.InboundMsg,
    ): com.openminis.app.ui.chat.InputAttachment? {
        val media = m.media ?: return null
        val url = WeChatMedia.downloadUrl(media.fullUrl, media.encryptQueryParam) ?: return null
        val key = WeChatMedia.resolveKeyHex(media.imageAesKey, media.mediaAesKey) ?: return null
        return withContext(Dispatchers.IO) {
            val enc = runCatching { client.downloadBytes(url, WeChatMedia.MAX_MEDIA_BYTES) }.getOrNull()
                ?: return@withContext null
            val plain = runCatching { WeChatMedia.decryptEcb(enc, key) }.getOrNull()
                ?: return@withContext null
            val mime = WeChatMedia.sniffImageMime(plain)
            if (!mime.startsWith("image/")) return@withContext null
            val dir = java.io.File(filesDir, "wechat_incoming").apply { mkdirs() }
            val safeId = m.messageId.filter { it.isLetterOrDigit() || it == '-' || it == '_' }.take(40)
            val file = java.io.File(dir, "wx-" + safeId + "-" + System.currentTimeMillis() + "." + WeChatMedia.extensionFor(mime))
            runCatching { file.writeBytes(plain) }.getOrNull() ?: return@withContext null
            com.openminis.app.ui.chat.InputAttachment(
                fileName = file.name,
                uri = android.net.Uri.fromFile(file),
                mimeType = mime,
                kind = com.openminis.app.ui.chat.InputAttachment.Kind.IMAGE,
            )
        }
    }

    private fun buildNotification(): android.app.Notification {
        val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && nm.getNotificationChannel(CHANNEL) == null) {
            nm.createNotificationChannel(
                NotificationChannel(CHANNEL, getString(R.string.wechat_bot_service_channel), NotificationManager.IMPORTANCE_MIN)
                    .apply { setShowBadge(false) },
            )
        }
        val open = packageManager.getLaunchIntentForPackage(packageName)?.let {
            PendingIntent.getActivity(this, 0, it, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
        }
        val stop = PendingIntent.getService(
            this, 1, Intent(this, WeChatBotService::class.java).setAction(ACTION_STOP),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        return NotificationCompat.Builder(this, CHANNEL)
            .setSmallIcon(android.R.drawable.ic_dialog_info)
            .setContentTitle(getString(R.string.wechat_bot_service_title))
            .setContentText(getString(R.string.wechat_bot_service_text))
            .setOngoing(true)
            .setSilent(true)
            .setPriority(NotificationCompat.PRIORITY_MIN)
            .setCategory(NotificationCompat.CATEGORY_SERVICE)
            .apply { if (open != null) setContentIntent(open) }
            .addAction(0, getString(R.string.wechat_bot_service_stop), stop)
            .build()
    }

    companion object {
        private const val TAG = "WeChatBotService"
        private const val CHANNEL = "doro_wechat_bot_service"
        private const val NOTIFICATION_ID = 9109
        private const val ACTION_STOP = "io.github.nanomuse.wechat.STOP"

        fun start(context: Context) {
            val intent = Intent(context, WeChatBotService::class.java)
            try {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) context.startForegroundService(intent) else context.startService(intent)
            } catch (e: Exception) {
                AppLogger.warning(TAG, "could not start: ${e.message}")
            }
        }

        fun stop(context: Context) {
            context.stopService(Intent(context, WeChatBotService::class.java))
        }

        /** [WeChat v3] Explicit stop + start (settings "restart listener" button). */
        fun restart(context: Context) {
            stop(context)
            if (WeChatBot.isEnabled(context) && WeChatBot.isBound(context)) start(context)
        }
    }
}
