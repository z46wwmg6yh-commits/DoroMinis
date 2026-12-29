package com.openminis.app.account

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Pure tests for the account-scope rules (no Android, no network). */
class AccountScopeTest {

    @Test
    fun keyPrefersAccountIdThenTokenHashThenLocal() {
        assertEquals("acct-1", AccountScope.key("acct-1", "tok"))
        assertEquals("tok".hashCode().toString(), AccountScope.key(null, "tok"))
        assertEquals("", AccountScope.key(null, null))
        assertEquals("", AccountScope.key("  ", ""))
        // The raw token never becomes the key.
        assertFalse(AccountScope.key(null, "tok").contains("tok"))
    }

    @Test
    fun dirNameIsSafeAndLocalHasItsOwnFolder() {
        assertEquals("_local", AccountScope.dirName(AccountScope.LOCAL))
        assertEquals("acct.1_-a", AccountScope.dirName("acct.1_-a"))
        assertEquals("bad__name", AccountScope.dirName("bad/ name"))
        // Never a traversal or an empty name.
        assertEquals("account", AccountScope.dirName(".."))
        assertEquals("account", AccountScope.dirName("...."))
        assertEquals("account", AccountScope.dirName("/"))
    }

    @Test
    fun refusedKeyIsKeptUnlessTheAccountIsGone() {
        assertTrue(AccountScope.keepOnRefusedKey("unauthorized"))
        assertTrue(AccountScope.keepOnRefusedKey(null))
        assertFalse(AccountScope.keepOnRefusedKey(AccountScope.ACCOUNT_DELETED))
    }

    @Test
    fun reconcileClaimsHidesAndFindsStale() {
        val r = AccountScope.reconcile(
            sessionIds = listOf("s1", "s2", "s3"),
            owners = mapOf("s1" to "acct-A", "gone" to "acct-A"),
            syncOwners = mapOf("s2" to "acct-B"),
            current = "acct-A",
        )
        assertEquals(mapOf("s2" to "acct-B", "s3" to "acct-A"), r.claimed)
        assertEquals(setOf("gone"), r.stale)
        assertEquals(setOf("s2"), r.hidden)
    }

    @Test
    fun signedOutSeesOnlyLocalSessions() {
        val r = AccountScope.reconcile(
            sessionIds = listOf("a", "b"),
            owners = mapOf("a" to "acct-A", "b" to AccountScope.LOCAL),
            syncOwners = emptyMap(),
            current = AccountScope.LOCAL,
        )
        assertEquals(setOf("a"), r.hidden)
        assertTrue(r.claimed.isEmpty())
    }

    @Test
    fun accountPrefsAndPathsAreScopedByPrefix() {
        assertTrue(AccountScope.isAccountPref("feed.items"))
        assertTrue(AccountScope.isAccountPref("main_chat.draft"))
        assertFalse(AccountScope.isAccountPref("hub.token"))
        assertTrue(AccountScope.accountPaths.contains("minis-global/memory"))
    }

    @Test
    fun visibleShowsOwnAndLegacyRowsOnly() {
        assertTrue(AccountScope.visible("acct-A", "acct-A"))
        assertFalse(AccountScope.visible("acct-B", "acct-A"))
        // Legacy rows (null / blank owner) count as local and stay visible.
        assertTrue(AccountScope.visible(null, "acct-A"))
        assertTrue(AccountScope.visible("", "acct-A"))
        assertTrue(AccountScope.visible(null, AccountScope.LOCAL))
    }

    @Test
    fun keyLabelNeverShowsTheWholeKeyOrTheToken() {
        assertEquals("本机（未登录）", AccountScope.keyLabel(AccountScope.LOCAL))
        assertEquals("abcdefgh…", AccountScope.keyLabel("abcdefgh12345678"))
        assertEquals("short", AccountScope.keyLabel("short"))
    }
}
