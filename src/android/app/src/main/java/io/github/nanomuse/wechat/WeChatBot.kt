package io.github.nanomuse.wechat

import android.content.Context
import com.openminis.app.logging.AppLogger
import com.openminis.app.util.EncryptedPrefsFactory
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.json.JSONArray
import org.json.JSONObject

/**
 * [WeChat/iLink] Local state for the WeChat ClawBot (iLink) bridge.
 *
 * Everything here is OFF by default. The bot_token / context tokens live in
 * EncryptedSharedPreferences; the poll cursor, whitelist, recent transcript
 * and per-peer session ids live in a plain prefs file (they are not secrets).
 *
 * Scope: 1v1 private chats only. iLink bots cannot join groups and cannot
 * start a conversation on their own — a reply always carries the inbound
 * message's context_token.
 */
object WeChatBot {
    const val VERSION = "1.0.0"
    private const val TAG = "WeChatBot"

    private const val PREFS = "doro_wechat_bot"
    private const val SECRET_PREFS = "doro_wechat_bot_secret"

    private const val K_ENABLED = "wc.enabled"
    private const val K_CURSOR = "wc.cursor"
    private const val K_WHITELIST = "wc.whitelist"
    private const val K_LOG = "wc.log"
    private const val K_SESSIONS = "wc.sessions"
    private const val K_PAUSED_UNTIL = "wc.paused_until"
    private const val K_TOKEN = "wc.bot_token"
    private const val K_BASEURL = "wc.baseurl"
    private const val K_BOT_ID = "wc.bot_id"
    private const val K_OWNER = "wc.owner_id"
    private const val K_BOUND_AT = "wc.bound_at"
    private const val K_CONTEXT_TOKENS = "wc.context_tokens"
    private const val K_SEEN_IDS = "wc.seen_ids"
    private const val K_REPLY_ENTRY = "wc.reply_entry_id"
    private const val K_FAILED_OUT = "wc.failed_out"
    private const val K_ENTRY_COOLDOWN = "wc.entry_cooldown"
    private const val K_LAST_GOOD_ENTRY = "wc.last_good_entry"
    private const val K_MSG_HISTORY = "wc.msg_history"
    private const val MAX_MSG_HISTORY = 100

    private const val MAX_LOG = 20
    private const val MAX_FAILED_OUT = 20
    private const val MAX_SEEN_IDS = 200

    /** One line of the local transcript ring (kept on device only). */
    data class Entry(val at: Long, val dir: String, val who: String, val text: String)

    /** [WeChat v2] A reply that could not be delivered (kept locally for manual retry). */
    data class FailedOut(val at: Long, val who: String, val text: String)

    /** Runtime status for the settings screen. */
    data class Status(val state: String, val detail: String = "", val at: Long = 0L)

    private val _status = MutableStateFlow(Status("off"))
    val status: StateFlow<Status> = _status.asStateFlow()

    private val _bound = MutableStateFlow(false)
    val bound: StateFlow<Boolean> = _bound.asStateFlow()

    private val _recent = MutableStateFlow<List<Entry>>(emptyList())
    val recent: StateFlow<List<Entry>> = _recent.asStateFlow()

    private fun prefs(context: Context) =
        context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    private fun secret(context: Context) =
        EncryptedPrefsFactory.safeCreate(context.applicationContext, SECRET_PREFS)

    // ---- switch ----------------------------------------------------------

    fun enabled(context: Context): Boolean = prefs(context).getBoolean(K_ENABLED, false)

    fun setEnabled(context: Context, on: Boolean) {
        prefs(context).edit().putBoolean(K_ENABLED, on).apply()
        if (on) autoStart(context) else WeChatBotService.stop(context)
        refresh(context)
    }

    /** Resume polling after an app restart / reboot if the user had it on. */
    fun autoStart(context: Context) {
        if (enabled(context) && isBound(context)) WeChatBotService.start(context)
        refresh(context)
    }

    // ---- credentials (encrypted) -----------------------------------------

    fun isBound(context: Context): Boolean = !token(context).isNullOrBlank()

    fun token(context: Context): String? =
        secret(context).getString(K_TOKEN, null)?.takeIf { it.isNotBlank() }

    fun baseUrl(context: Context): String =
        secret(context).getString(K_BASEURL, null)?.takeIf { it.isNotBlank() } ?: IlinkClient.DEFAULT_BASE

    fun botId(context: Context): String = secret(context).getString(K_BOT_ID, "").orEmpty()

    fun ownerId(context: Context): String = secret(context).getString(K_OWNER, "").orEmpty()

    fun boundAt(context: Context): Long = secret(context).getLong(K_BOUND_AT, 0L)

    fun saveBinding(context: Context, token: String, baseUrl: String, botId: String, ownerId: String) {
        secret(context).edit()
            .putString(K_TOKEN, token)
            .putString(K_BASEURL, baseUrl.ifBlank { IlinkClient.DEFAULT_BASE })
            .putString(K_BOT_ID, botId)
            .putString(K_OWNER, ownerId)
            .putLong(K_BOUND_AT, System.currentTimeMillis())
            .apply()
        AppLogger.info(TAG, "bound bot=${botId.take(8)}…")
        refresh(context)
    }

    fun clearBinding(context: Context) {
        secret(context).edit()
            .remove(K_TOKEN).remove(K_BASEURL).remove(K_BOT_ID).remove(K_OWNER).remove(K_BOUND_AT)
            .remove(K_CONTEXT_TOKENS)
            .apply()
        prefs(context).edit().remove(K_CURSOR).remove(K_PAUSED_UNTIL).remove(K_SEEN_IDS).remove(K_MSG_HISTORY).apply()
        refresh(context)
    }

    /** Recent bot tokens, newest first — sent to get_bot_qrcode as local_token_list. */
    fun recentTokens(context: Context): List<String> =
        token(context)?.let { listOf(it) } ?: emptyList()

    // ---- cursor / session pause ------------------------------------------

    fun cursor(context: Context): String = prefs(context).getString(K_CURSOR, "").orEmpty()

    fun setCursor(context: Context, value: String) {
        if (value.isNotEmpty()) prefs(context).edit().putString(K_CURSOR, value).apply()
    }

    fun pausedUntil(context: Context): Long = prefs(context).getLong(K_PAUSED_UNTIL, 0L)

    fun setPausedUntil(context: Context, at: Long) {
        prefs(context).edit().putLong(K_PAUSED_UNTIL, at).apply()
    }

    // ---- context tokens (encrypted, per peer) ----------------------------

    private fun contextTokens(context: Context): JSONObject =
        runCatching { JSONObject(secret(context).getString(K_CONTEXT_TOKENS, "{}")) }.getOrDefault(JSONObject())

    fun contextToken(context: Context, userId: String): String? =
        contextTokens(context).optString(userId, "").takeIf { it.isNotBlank() }

    fun setContextToken(context: Context, userId: String, token: String) {
        if (userId.isBlank() || token.isBlank()) return
        val o = contextTokens(context)
        o.put(userId, token)
        secret(context).edit().putString(K_CONTEXT_TOKENS, o.toString()).apply()
    }

    fun clearContextTokens(context: Context) {
        secret(context).edit().remove(K_CONTEXT_TOKENS).apply()
    }

    // ---- whitelist --------------------------------------------------------

    fun whitelist(context: Context): List<String> {
        val raw = prefs(context).getString(K_WHITELIST, "[]") ?: "[]"
        return runCatching {
            val a = JSONArray(raw)
            (0 until a.length()).mapNotNull { a.optString(it).takeIf(String::isNotBlank) }
        }.getOrDefault(emptyList())
    }

    fun setWhitelist(context: Context, ids: List<String>) {
        val clean = ids.map { it.trim() }.filter { it.isNotBlank() }.distinct()
        prefs(context).edit().putString(K_WHITELIST, JSONArray(clean).toString()).apply()
    }

    /** Empty whitelist = only the scanned owner may talk to the bot. */
    fun allows(context: Context, userId: String): Boolean {
        if (userId.isBlank()) return false
        val list = whitelist(context)
        if (list.isNotEmpty()) return list.contains(userId)
        val owner = ownerId(context)
        return owner.isNotBlank() && owner == userId
    }

    // ---- per-peer chat session -------------------------------------------

    /**
     * [WeChat v2] Session keys are scoped to the bound bot id, so re-binding a
     * different WeChat bot never reuses another account's conversations. The
     * legacy bare-userId key is still read as a fallback for sessions created
     * before this change.
     */
    private fun sessionKey(context: Context, userId: String): String {
        val bot = botId(context)
        return if (bot.isBlank()) userId else "$bot|$userId"
    }

    fun sessionFor(context: Context, userId: String): String? {
        val o = runCatching { JSONObject(prefs(context).getString(K_SESSIONS, "{}")) }.getOrNull() ?: return null
        val scoped = o.optString(sessionKey(context, userId), "")
        return scoped.takeIf { it.isNotBlank() } ?: o.optString(userId, "").takeIf { it.isNotBlank() }
    }

    fun setSessionFor(context: Context, userId: String, sessionId: String) {
        val o = runCatching { JSONObject(prefs(context).getString(K_SESSIONS, "{}")) }.getOrDefault(JSONObject())
        o.put(sessionKey(context, userId), sessionId)
        o.remove(userId)
        prefs(context).edit().putString(K_SESSIONS, o.toString()).apply()
    }

    /**
     * [WeChat v2] Replay guard: returns true the first time [messageId] is
     * seen (and records it, newest first, at most [MAX_SEEN_IDS]), false for a
     * duplicate delivered again after a reconnect / cursor replay. An empty id
     * cannot be deduplicated and is treated as new.
     */
    fun markMessageSeenIfNew(context: Context, messageId: String): Boolean {
        val id = messageId.trim()
        if (id.isEmpty()) return true
        val (next, isNew) = WeChatDedup.record(seenIds(context), id, MAX_SEEN_IDS)
        if (!isNew) return false
        prefs(context).edit().putString(K_SEEN_IDS, JSONArray(next).toString()).apply()
        return true
    }

    private fun seenIds(context: Context): List<String> = runCatching {
        val a = JSONArray(prefs(context).getString(K_SEEN_IDS, "[]"))
        (0 until a.length()).mapNotNull { a.optString(it).takeIf(String::isNotBlank) }
    }.getOrDefault(emptyList())

    fun clearSessions(context: Context) {
        prefs(context).edit().remove(K_SESSIONS).apply()
    }

    /**
     * [WeChat v2] Optional dedicated reply model (a ModelEntry id picked in
     * the settings page). Null / blank = follow the default primary group.
     */
    fun replyEntryId(context: Context): String? =
        prefs(context).getString(K_REPLY_ENTRY, null)?.takeIf { it.isNotBlank() }

    // ---- failed-model cooldown (5 min) ------------------------------------

    private const val ENTRY_COOLDOWN_MS = 5 * 60_000L

    /** Entry ids that recently failed to produce a reply; expired ones are pruned. */
    fun cooledEntryIds(context: Context, now: Long = System.currentTimeMillis()): Set<String> = runCatching {
        val o = JSONObject(prefs(context).getString(K_ENTRY_COOLDOWN, "{}"))
        val keep = JSONObject()
        val out = HashSet<String>()
        val it = o.keys()
        while (it.hasNext()) {
            val k = it.next()
            val until = o.optLong(k, 0L)
            if (until > now) { out.add(k); keep.put(k, until) }
        }
        if (keep.length() != o.length()) {
            prefs(context).edit().putString(K_ENTRY_COOLDOWN, keep.toString()).apply()
        }
        out
    }.getOrDefault(emptySet())

    fun markEntryCooled(context: Context, entryId: String, now: Long = System.currentTimeMillis()) {
        if (entryId.isBlank()) return
        val o = runCatching { JSONObject(prefs(context).getString(K_ENTRY_COOLDOWN, "{}")) }.getOrDefault(JSONObject())
        o.put(entryId, now + ENTRY_COOLDOWN_MS)
        prefs(context).edit().putString(K_ENTRY_COOLDOWN, o.toString()).apply()
    }

    fun clearEntryCooldown(context: Context, entryId: String) {
        val o = runCatching { JSONObject(prefs(context).getString(K_ENTRY_COOLDOWN, "{}")) }.getOrDefault(JSONObject())
        if (o.has(entryId)) {
            o.remove(entryId)
            prefs(context).edit().putString(K_ENTRY_COOLDOWN, o.toString()).apply()
        }
    }

    // ---- last good reply model (avoid hitting a 429 wall first) -----------

    fun lastGoodEntryId(context: Context): String? =
        prefs(context).getString(K_LAST_GOOD_ENTRY, null)?.takeIf { it.isNotBlank() }

    fun setLastGoodEntry(context: Context, entryId: String) {
        if (entryId.isBlank()) return
        prefs(context).edit().putString(K_LAST_GOOD_ENTRY, entryId.trim()).apply()
    }

    // ---- inbound message-id → text history (for svr_id quotes) ------------

    /** Remember the text of an inbound message id so a later quote can resolve it. */
    fun rememberInboundText(context: Context, messageId: String, text: String) {
        val id = messageId.trim()
        val t = text.trim()
        if (id.isEmpty() || t.isEmpty()) return
        val cur = msgHistory(context).filter { it.first != id }
        val next = (listOf(id to t.take(500)) + cur).take(MAX_MSG_HISTORY)
        val arr = JSONArray()
        next.forEach { (i, x) -> arr.put(JSONObject().put("i", i).put("x", x)) }
        prefs(context).edit().putString(K_MSG_HISTORY, arr.toString()).apply()
    }

    /** Text previously received for [messageId], or null when unknown. */
    fun lookupInboundText(context: Context, messageId: String): String? {
        val id = messageId.trim()
        if (id.isEmpty()) return null
        return msgHistory(context).firstOrNull { it.first == id }?.second
    }

    private fun msgHistory(context: Context): List<Pair<String, String>> = runCatching {
        val a = JSONArray(prefs(context).getString(K_MSG_HISTORY, "[]"))
        (0 until a.length()).mapNotNull { i ->
            val o = a.optJSONObject(i) ?: return@mapNotNull null
            val id = o.optString("i"); val x = o.optString("x")
            if (id.isBlank() || x.isBlank()) null else id to x
        }
    }.getOrDefault(emptyList())

    fun setReplyEntryId(context: Context, id: String?) {
        val e = prefs(context).edit()
        if (id.isNullOrBlank()) e.remove(K_REPLY_ENTRY) else e.putString(K_REPLY_ENTRY, id.trim())
        e.apply()
    }

    // ---- local transcript ring -------------------------------------------

    fun log(context: Context, dir: String, who: String, text: String) {
        val cur = entries(context)
        val next = (listOf(Entry(System.currentTimeMillis(), dir, who, text.take(500))) + cur).take(MAX_LOG)
        val arr = JSONArray()
        next.forEach { e ->
            arr.put(JSONObject().put("t", e.at).put("d", e.dir).put("w", e.who).put("x", e.text))
        }
        prefs(context).edit().putString(K_LOG, arr.toString()).apply()
        _recent.value = next
    }

    private fun entries(context: Context): List<Entry> = runCatching {
        val a = JSONArray(prefs(context).getString(K_LOG, "[]"))
        (0 until a.length()).map { i ->
            val o = a.optJSONObject(i) ?: JSONObject()
            Entry(o.optLong("t"), o.optString("d"), o.optString("w"), o.optString("x"))
        }
    }.getOrDefault(emptyList())

    fun clearLog(context: Context) {
        prefs(context).edit().remove(K_LOG).apply()
        _recent.value = emptyList()
    }

    // ---- undelivered replies (manual retry) -------------------------------

    fun failedOut(context: Context): List<FailedOut> = runCatching {
        val a = JSONArray(prefs(context).getString(K_FAILED_OUT, "[]"))
        (0 until a.length()).mapNotNull { i ->
            val o = a.optJSONObject(i) ?: return@mapNotNull null
            val who = o.optString("w"); val text = o.optString("x")
            if (who.isBlank() || text.isBlank()) null
            else FailedOut(o.optLong("t"), who, text)
        }
    }.getOrDefault(emptyList())

    /** Record one failed delivery (newest first, at most [MAX_FAILED_OUT]). */
    fun addFailedOut(context: Context, who: String, text: String): List<FailedOut> {
        val entry = FailedOut(System.currentTimeMillis(), who, text.take(4000))
        val next = (listOf(entry) + failedOut(context)).take(MAX_FAILED_OUT)
        writeFailed(context, next)
        return next
    }

    /** Drop the first queue entry matching (at, who, text) — the one just retried/skipped. */
    fun removeFailedOut(context: Context, at: Long, who: String, text: String): List<FailedOut> {
        val cur = failedOut(context).toMutableList()
        val idx = cur.indexOfFirst { it.at == at && it.who == who && it.text == text }
        if (idx >= 0) cur.removeAt(idx)
        writeFailed(context, cur)
        return cur
    }

    fun clearFailedOut(context: Context) {
        prefs(context).edit().remove(K_FAILED_OUT).apply()
    }

    private fun writeFailed(context: Context, list: List<FailedOut>) {
        val arr = JSONArray()
        list.forEach { arr.put(JSONObject().put("t", it.at).put("w", it.who).put("x", it.text)) }
        prefs(context).edit().putString(K_FAILED_OUT, arr.toString()).apply()
    }

    // ---- status -----------------------------------------------------------

    fun setStatus(state: String, detail: String = "") {
        _status.value = Status(state, detail, System.currentTimeMillis())
    }

    /** Push prefs-derived state into the flows the settings UI observes. */
    fun refresh(context: Context) {
        _bound.value = isBound(context)
        _recent.value = entries(context)
        if (!enabled(context)) _status.value = Status("off", at = System.currentTimeMillis())
        else if (!isBound(context)) _status.value = Status("unbound", at = System.currentTimeMillis())
    }
}
