package io.github.nanomuse.wechat

/**
 * [WeChat v2] Pure replay-guard policy for inbound message ids.
 *
 * iLink's getupdates cursor may be replayed after a reconnect, which would
 * otherwise answer the same WeChat message twice. This object only decides
 * whether an id is new and returns the bounded newest-first list (max
 * [MAX_SEEN_IDS]); storage stays in WeChatBot's own prefs.
 */
object WeChatDedup {
    const val MAX_SEEN_IDS = 200

    /**
     * Returns (nextList, isNew). An empty id cannot be de-duplicated and is
     * treated as new without touching the list.
     */
    fun record(seen: List<String>, rawId: String, max: Int = MAX_SEEN_IDS): Pair<List<String>, Boolean> {
        val id = rawId.trim()
        if (id.isEmpty()) return seen to true
        if (seen.contains(id)) return seen to false
        val bounded = max.coerceIn(1, MAX_SEEN_IDS)
        return (listOf(id) + seen).take(bounded) to true
    }
}
