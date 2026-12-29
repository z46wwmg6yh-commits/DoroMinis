package com.openminis.app.account

/**
 * [Doro fusion / nanoMuse cloud account — first slice] Pure account-scope
 * rules, ported from nanoMuse's `AccountScope`: whose chat a session is, how
 * an account's key is derived, and which local paths belong to an account.
 *
 * This slice has no backend and no sign-in flow: it only decides ownership
 * from whatever account key the caller derived (today: from the hub token).
 * [LOCAL] is the owner of what was made while nobody was signed in.
 *
 * Fail-closed by design: a missing key is [LOCAL], never a guessed account.
 */
object AccountScope {

    /** The owner of what was made with nobody signed in. */
    const val LOCAL = ""

    /** The relay's error code for a key whose account no longer exists. */
    const val ACCOUNT_DELETED = "account_deleted"

    /**
     * The key an account's data is filed under: the relay's opaque id when it
     * gives one, else a hash of the token, else [LOCAL] (signed out). Never the
     * token or address itself.
     */
    fun key(accountId: String?, token: String?): String =
        accountId?.takeIf { it.isNotBlank() }
            ?: token?.takeIf { it.isNotBlank() }?.hashCode()?.toString()
            ?: LOCAL

    /**
     * The directory name an account's put-aside files live under. Never "." or
     * ".." (both would escape the accounts folder), never an empty segment.
     */
    fun dirName(account: String): String {
        if (account == LOCAL) return "_local"
        val mapped = account.map {
            if (it.isLetterOrDigit() || it == '.' || it == '_' || it == '-') it else '_'
        }.joinToString("")
        if (mapped.isEmpty() || mapped.all { it == '_' }) return "account"
        // Pure dots (".", "..", "....") would walk out of the accounts folder.
        if (mapped.all { it == '.' }) return "account"
        return mapped.take(64)
    }

    /**
     * When the relay refuses a key (a 401 nobody here asked for), the data is
     * kept aside for the next sign-in with the same account — unless the relay
     * says the account itself is gone.
     */
    fun keepOnRefusedKey(code: String?): Boolean = code != ACCOUNT_DELETED

    /** What [reconcile] decided: owners to write, rows to drop, what to hide now. */
    data class Reconciled(
        val claimed: Map<String, String>,
        val stale: Set<String>,
        val hidden: Set<String>,
    )

    /**
     * Every session gets an owner: one with no owner row goes to the account
     * its sync mapping names, else to [current]. Rows whose session is gone are
     * stale. The lists show the signed-in owner's sessions and no others.
     */
    fun reconcile(
        sessionIds: Collection<String>,
        owners: Map<String, String>,
        syncOwners: Map<String, String?>,
        current: String,
    ): Reconciled {
        val claimed = LinkedHashMap<String, String>()
        for (id in sessionIds) {
            if (id in owners) continue
            claimed[id] = syncOwners[id]?.takeIf { it.isNotBlank() } ?: current
        }
        val live = sessionIds.toSet()
        val stale = owners.keys.filterNot { it in live }.toSet()
        val hidden = (owners + claimed).filter { (id, owner) -> owner != current && id in live }.keys
        return Reconciled(claimed, stale, hidden)
    }

    /** Preferences key prefixes that belong to the account, not to the phone. */
    val accountPrefPrefixes: List<String> = listOf("main_chat.", "first_conversation.", "feed.")

    fun isAccountPref(key: String): Boolean = accountPrefPrefixes.any { key.startsWith(it) }

    /** Files/folders under filesDir that belong to the account. */
    val accountPaths: List<String> = listOf(
        "minis-global/memory",
        "minis-global/nanomuse/feed",
        "minis-global/nanomuse/feed-preferences.md",
        "minis-global/nanomuse/goals.json",
        "minis-global/nanomuse/avatar",
        "minis-global/shared",
    )

    /**
     * Whether a session with [owner] is listed for [current]. Rows from before
     * the owner column existed (null / blank) count as local, so nothing
     * disappears before the claim step has run.
     */
    fun visible(owner: String?, current: String): Boolean =
        owner.isNullOrEmpty() || owner == current

    /** A short label for the account key shown in the UI (never the raw token). */
    fun keyLabel(key: String): String = when {
        key == LOCAL -> "本机（未登录）"
        key.length <= 8 -> key
        else -> key.take(8) + "…"
    }
}
