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
}
