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
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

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
                    runCatching { handleMessage(client, m) }
                        .onFailure { AppLogger.warning(TAG, "handle message failed: ${it.message}") }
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

    private suspend fun handleMessage(client: IlinkClient, m: IlinkClient.InboundMsg) {
        if (m.groupId.isNotBlank()) return // iLink bots cannot join groups
        if (m.messageType != 1) return // only user messages
        if (m.messageState != 2) return // only finished messages
        if (m.fromUserId.isBlank()) return
        if (!WeChatBot.allows(this, m.fromUserId)) {
            AppLogger.info(TAG, "ignored message from non-whitelisted peer")
            return
        }
        val text = m.text.trim()
        if (m.contextToken.isNotBlank()) WeChatBot.setContextToken(this, m.fromUserId, m.contextToken)
        if (text.isEmpty()) {
            // Non-text (image/file/video): not supported by this bridge yet.
            val ct = m.contextToken.ifBlank { WeChatBot.contextToken(this, m.fromUserId).orEmpty() }
            if (ct.isNotBlank()) {
                runCatching { client.sendText(m.fromUserId, ct, "本姑娘现在还只看得懂文字消息 🍊") }
            }
            return
        }
        WeChatBot.log(this, "in", m.fromUserId, text)
        WeChatBot.setStatus("replying", text.take(40))

        var ticket: String? = null
        runCatching { ticket = client.getTypingTicket(m.fromUserId, m.contextToken) }
        runCatching { ticket?.let { client.sendTyping(m.fromUserId, it, true) } }

        val reply = WeChatReplyRunner.reply(this, m.fromUserId, text)
        runCatching { ticket?.let { client.sendTyping(m.fromUserId, it, false) } }

        val out = reply?.takeIf { it.isNotBlank() } ?: "（本姑娘这会儿没想出来… 稍后再发一次试试）"
        val ct = m.contextToken.ifBlank { WeChatBot.contextToken(this, m.fromUserId).orEmpty() }
        if (ct.isBlank()) {
            AppLogger.warning(TAG, "no context_token for peer — cannot send")
            return
        }
        val res = client.sendTextChunked(m.fromUserId, ct, out)
        if (res.ok) {
            WeChatBot.log(this, "out", m.fromUserId, out)
        } else {
            AppLogger.warning(TAG, "sendmessage failed ret=${res.ret}")
            WeChatBot.setStatus("send_failed", "ret=${res.ret}")
        }
        WeChatBot.setStatus("polling")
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
    }
}
