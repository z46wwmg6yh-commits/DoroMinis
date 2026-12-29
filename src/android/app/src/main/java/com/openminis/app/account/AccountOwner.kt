package com.openminis.app.account

import android.content.Context
import com.openminis.app.data.db.AppDatabase
import io.github.nanomuse.hub.Hub

/**
 * [Doro fusion / nanoMuse cloud account — first slice] Where the account key
 * comes from on this phone and the one write that uses it: claiming sessions
 * that have no owner yet.
 *
 * Today the key is derived from the hub token (AccountScope.key); with no hub
 * token the key is LOCAL. Claiming never touches a session that already has an
 * owner, so a later sign-in cannot steal another account's rows.
 */
object AccountOwner {

    /**
     * [Doro fusion / cloud account] Application context captured in
     * MinisApp.onCreate so non-UI callers (session creation) can stamp the
     * owner without threading a Context through.
     */
    @Volatile private var appContext: Context? = null

    fun install(context: Context) {
        appContext = context.applicationContext
    }

    /** The account key for this phone right now (LOCAL when signed out). */
    fun current(context: Context): String =
        AccountScope.key(null, runCatching { Hub.token(context) }.getOrNull())

    /** Same as [current] using the installed context; null when not installed. */
    fun current(): String? = appContext?.let { current(it) }

    /** Gives every owner-less session the current account key. Returns how many. */
    suspend fun claim(db: AppDatabase, current: String): Int {
        val dao = db.chatDao()
        val ids = dao.sessionIdsWithoutOwner()
        for (id in ids) dao.setSessionOwner(id, current)
        return ids.size
    }
}
