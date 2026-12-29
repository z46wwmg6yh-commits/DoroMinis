package com.openminis.app.account

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

/** Pure tests for the read-only account data inventory and the put-aside plan. */
class AccountPathsPolicyTest {

    @get:Rule
    val tmp = TemporaryFolder()

    @Test
    fun inventoryReportsExistingPathsWithSizes() {
        val root = tmp.newFolder("files")
        File(root, "minis-global/memory").apply { mkdirs() }
        File(root, "minis-global/memory/a.md").writeText("12345")
        File(root, "minis-global/shared").apply { mkdirs() }
        File(root, "minis-global/shared/b.txt").writeText("123")
        val rows = AccountPathsPolicy.inventory(
            root,
            listOf("minis-global/memory", "minis-global/shared", "minis-global/nanomuse/goals.json"),
        )
        assertEquals(3, rows.size)
        assertEquals(5L, rows[0].bytes)
        assertTrue(rows[0].exists)
        assertEquals(3L, rows[1].bytes)
        assertFalse(rows[2].exists)
        assertEquals(0L, rows[2].bytes)
    }

    @Test
    fun putAsidePlanSkipsMissingTargetsAndLocalNeverMoves() {
        val root = tmp.newFolder("files2")
        File(root, "minis-global/memory").apply { mkdirs() }
        File(root, "minis-global/memory/a.md").writeText("x")
        val paths = listOf("minis-global/memory", "minis-global/shared")

        val plan = AccountPathsPolicy.putAsidePlan(root, "acct-A", paths)
        assertEquals(listOf("minis-global/memory" to "accounts/acct-A/minis-global/memory"), plan)

        // Signed out: nothing to put aside.
        assertTrue(AccountPathsPolicy.putAsidePlan(root, AccountScope.LOCAL, paths).isEmpty())

        // Already put aside once: the existing folder is never overwritten.
        File(root, "accounts/acct-A/minis-global/memory").apply { mkdirs() }
        assertTrue(AccountPathsPolicy.putAsidePlan(root, "acct-A", paths).isEmpty())
    }

    @Test
    fun putAsideRelUsesTheSafeAccountDirName() {
        assertEquals(
            "accounts/acct_1/minis-global/memory",
            AccountPathsPolicy.putAsideRel("acct/1", "minis-global/memory"),
        )
        assertEquals("accounts/_local/x", AccountPathsPolicy.putAsideRel(AccountScope.LOCAL, "x"))
    }

    @Test
    fun sizeLabelIsHumanReadable() {
        assertEquals("512 B", AccountPathsPolicy.sizeLabel(512))
        assertEquals("2 KB", AccountPathsPolicy.sizeLabel(2048))
        assertEquals("1.5 MB", AccountPathsPolicy.sizeLabel(1572864))
    }
}
