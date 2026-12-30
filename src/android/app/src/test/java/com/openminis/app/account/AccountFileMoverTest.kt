package com.openminis.app.account

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

/** Round-trip tests for the put-aside mover (real renames in a temp folder). */
class AccountFileMoverTest {

    @get:Rule
    val tmp = TemporaryFolder()

    private fun mk(root: File, rel: String, text: String = "x") {
        val f = File(root, rel)
        f.parentFile?.mkdirs()
        f.writeText(text)
    }

    @Test
    fun putAsideThenBringBackRoundTrips() {
        val root = tmp.newFolder("files")
        mk(root, "minis-global/memory/a.md", "hello")
        mk(root, "minis-global/shared/b.txt", "world")

        val out = AccountFileMover.putAside(root, "acct-A")
        assertEquals(2, out.moved.size)
        assertTrue(out.failed.isEmpty())
        assertFalse(File(root, "minis-global/memory/a.md").exists())
        assertEquals("hello", File(root, "accounts/acct-A/minis-global/memory/a.md").readText())
        assertTrue(AccountFileMover.hasPutAside(root, "acct-A"))
        // A second putAside has nothing left to do.
        assertTrue(AccountFileMover.putAside(root, "acct-A").moved.isEmpty())

        val back = AccountFileMover.bringBack(root, "acct-A")
        assertEquals(2, back.moved.size)
        assertEquals("hello", File(root, "minis-global/memory/a.md").readText())
        assertFalse(AccountFileMover.hasPutAside(root, "acct-A"))
    }

    @Test
    fun neverOverwritesAnExistingDestination() {
        val root = tmp.newFolder("files2")
        mk(root, "minis-global/memory/a.md", "live")
        mk(root, "accounts/acct-A/minis-global/memory/a.md", "old")
        val out = AccountFileMover.putAside(root, "acct-A")
        assertTrue(out.moved.isEmpty())
        assertEquals("live", File(root, "minis-global/memory/a.md").readText())
        assertEquals("old", File(root, "accounts/acct-A/minis-global/memory/a.md").readText())

        // And bringBack never overwrites live data either.
        val back = AccountFileMover.bringBack(root, "acct-A")
        assertTrue(back.moved.isEmpty())
        assertTrue(back.failed.contains("minis-global/memory"))
    }

    @Test
    fun localAccountIsNeverPutAside() {
        val root = tmp.newFolder("files3")
        mk(root, "minis-global/memory/a.md")
        assertTrue(AccountFileMover.putAside(root, AccountScope.LOCAL).moved.isEmpty())
        assertTrue(File(root, "minis-global/memory/a.md").exists())
        assertFalse(AccountFileMover.hasPutAside(root, AccountScope.LOCAL))
        assertTrue(AccountFileMover.bringBack(root, AccountScope.LOCAL).moved.isEmpty())
    }

    @Test
    fun bringBackLeavesNoEmptyPutAsideFolders() {
        val root = tmp.newFolder("files4")
        mk(root, "minis-global/memory/a.md", "hello")
        mk(root, "minis-global/shared/b.txt", "world")
        AccountFileMover.putAside(root, "acct-A")
        assertTrue(File(root, "accounts/acct-A").exists())

        val back = AccountFileMover.bringBack(root, "acct-A")
        assertEquals(2, back.moved.size)
        assertFalse("put-aside folder should be cleaned up", File(root, "accounts/acct-A").exists())
        assertTrue("shared accounts root stays", File(root, "accounts").isDirectory)
        assertEquals("hello", File(root, "minis-global/memory/a.md").readText())
    }

    @Test
    fun switchingAccountsPutsTheOldOnesAsideAndBringsTheNewOnesBack() {
        val root = tmp.newFolder("files5")
        // Outgoing account A: live data.
        mk(root, "minis-global/memory/a.md", "from A")
        // Incoming account B: data sitting in its put-aside folder.
        mk(root, "accounts/acct-B/minis-global/memory/b.md", "from B")

        val sw = AccountFileMover.switchAccount(root, "acct-A", "acct-B")
        assertEquals(1, sw.putAside.moved.size)
        assertEquals(1, sw.bringBack.moved.size)
        assertEquals(0, sw.failed)
        // B's data is now live; A's is put aside.
        assertEquals("from B", File(root, "minis-global/memory/b.md").readText())
        assertEquals("from A", File(root, "accounts/acct-A/minis-global/memory/a.md").readText())
        assertFalse(File(root, "minis-global/memory/a.md").exists())
    }

    @Test
    fun switchingFromLocalNeverOverwritesLocalDataButRestoresWhatIsFree() {
        val root = tmp.newFolder("files6")
        mk(root, "minis-global/memory/local.md", "local")
        mk(root, "accounts/acct-B/minis-global/memory/b.md", "from B")
        mk(root, "accounts/acct-B/minis-global/nanomuse/goals.json", "B goals")

        // LOCAL data is never put aside (AccountPathsPolicy), so switching from
        // LOCAL only attempts the restore.
        val to = AccountFileMover.switchAccount(root, AccountScope.LOCAL, "acct-B")
        assertTrue(to.putAside.moved.isEmpty())
        // B's memory cannot come back while local memory is live (never overwrite).
        assertTrue(to.bringBack.failed.contains("minis-global/memory"))
        assertEquals("local", File(root, "minis-global/memory/local.md").readText())
        // A path with no live counterpart is restored.
        assertEquals("B goals", File(root, "minis-global/nanomuse/goals.json").readText())
        assertEquals(1, to.bringBack.moved.size)

        // Same key: nothing at all.
        val same = AccountFileMover.switchAccount(root, "acct-B", "acct-B")
        assertEquals(0, same.moved)
        assertEquals(0, same.failed)
    }
}
