package com.openminis.app.git

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * [Doro fusion / Ultra git panel] Pure JVM tests — DECLARED ONLY, not run this
 * round. They pin the read-only boundary: only whitelisted read verbs exist,
 * arguments are shell-quoted, traversal paths rejected, output bounded.
 */
class GitPanelPolicyTest {

    @Test
    fun onlyReadOnlyVerbsExist() {
        val ids = GitPanelPolicy.ReadOnlyCommand.values().map { it.id }.toSet()
        assertEquals(setOf("status", "diff_stat", "diff", "log", "branch"), ids)
        for (forbidden in listOf("commit", "push", "pull", "stage", "add", "reset", "checkout", "clean")) {
            assertFalse(ids.contains(forbidden))
        }
    }

    @Test
    fun statusCommandUsesPorcelainAndBranch() {
        val line = GitPanelPolicy.buildCommandLine("/data/x/minis-sessions/abc", GitPanelPolicy.ReadOnlyCommand.STATUS)
        assertNotNull(line)
        assertEquals("git -C '/data/x/minis-sessions/abc' status --porcelain=v1 -b", line!!)
    }

    @Test
    fun diffCommandsCarryNoColor() {
        val stat = GitPanelPolicy.buildCommandLine("/w", GitPanelPolicy.ReadOnlyCommand.DIFF_STAT)
        val diff = GitPanelPolicy.buildCommandLine("/w", GitPanelPolicy.ReadOnlyCommand.DIFF)
        assertTrue(stat!!.contains("--no-color"))
        assertTrue(diff!!.contains("--no-color"))
        assertTrue(stat.contains("--stat"))
    }

    @Test
    fun relativePathIsQuotedAndLimitedToDiffLikeCommands() {
        val diff = GitPanelPolicy.buildCommandLine("/w", GitPanelPolicy.ReadOnlyCommand.DIFF, "src/a b.kt")
        assertNotNull(diff)
        assertTrue(diff!!.endsWith("-- 'src/a b.kt'"))
        // status/branch take no path argument here
        assertNull(GitPanelPolicy.buildCommandLine("/w", GitPanelPolicy.ReadOnlyCommand.STATUS, "a.kt"))
        assertNull(GitPanelPolicy.buildCommandLine("/w", GitPanelPolicy.ReadOnlyCommand.BRANCH, "a.kt"))
    }

    @Test
    fun unsafePathsRejected() {
        assertFalse(GitPanelPolicy.isSafeRelativePath("/etc/passwd"))
        assertFalse(GitPanelPolicy.isSafeRelativePath("../x"))
        assertFalse(GitPanelPolicy.isSafeRelativePath("a/../../b"))
        assertFalse(GitPanelPolicy.isSafeRelativePath(""))
        assertTrue(GitPanelPolicy.isSafeRelativePath("src/main/A.kt"))
        assertNull(GitPanelPolicy.buildCommandLine("/w", GitPanelPolicy.ReadOnlyCommand.DIFF, "../x"))
        assertNull(GitPanelPolicy.buildCommandLine("  ", GitPanelPolicy.ReadOnlyCommand.STATUS))
        assertNull(GitPanelPolicy.buildCommandLine("/w\u0000", GitPanelPolicy.ReadOnlyCommand.STATUS))
    }

    @Test
    fun shellQuoteEscapesEmbeddedSingleQuote() {
        assertEquals("'it'\\''s'", GitPanelPolicy.shellQuote("it's"))
    }

    @Test
    fun workspaceNameMustBeOneSafeSegment() {
        assertTrue(GitPanelPolicy.isSafeWorkspaceName("0f8a-1234"))
        assertFalse(GitPanelPolicy.isSafeWorkspaceName(".."))
        assertFalse(GitPanelPolicy.isSafeWorkspaceName("."))
        assertFalse(GitPanelPolicy.isSafeWorkspaceName("a/b"))
        assertFalse(GitPanelPolicy.isSafeWorkspaceName(""))
    }

    @Test
    fun statusSummaryCountsChangedAndUntracked() {
        val out = "## main...origin/main [ahead 1]\n M a.kt\n?? b.txt\n?? c.txt\n"
        val summary = GitPanelPolicy.summarizeStatus(out)
        assertTrue(summary.startsWith("main...origin/main"))
        assertTrue(summary.contains("3 changed"))
        assertTrue(summary.contains("2 untracked"))
        assertTrue(GitPanelPolicy.summarizeStatus("").contains("unknown branch"))
    }

    @Test
    fun outputIsBoundedAndStripped() {
        val t = GitPanelPolicy.truncate("a".repeat(100) + "\u0007", 10)
        assertTrue(t.startsWith("aaaaaaaaaa"))
        assertTrue(t.contains("truncated"))
        assertFalse(t.contains("\u0007"))
    }

    // [Doro fusion] push / pull policy.
    @Test
    fun safeRemoteNameRejectsOptionsAndOddities() {
        assertTrue(GitPanelPolicy.isSafeRemoteName("origin"))
        assertTrue(GitPanelPolicy.isSafeRemoteName("up-stream.1"))
        assertTrue(!GitPanelPolicy.isSafeRemoteName("-oops"))
        assertTrue(!GitPanelPolicy.isSafeRemoteName(""))
        assertTrue(!GitPanelPolicy.isSafeRemoteName("a b"))
        assertTrue(!GitPanelPolicy.isSafeRemoteName("url://x"))
        assertTrue(!GitPanelPolicy.isSafeRemoteName("x".repeat(41)))
    }

    @Test
    fun syncCommandsAreQuotedAndValidateInputs() {
        val push = GitPanelPolicy.syncCommandLine("/root/repo", "origin", push = true)!!
        assertEquals("git -C '/root/repo' push 'origin' HEAD", push)
        val pull = GitPanelPolicy.syncCommandLine("/root/repo", "origin", push = false)!!
        assertEquals("git -C '/root/repo' pull --ff-only 'origin'", pull)
        assertEquals(null, GitPanelPolicy.syncCommandLine("/root/repo", "-bad", true))
        assertEquals(null, GitPanelPolicy.syncCommandLine("", "origin", true))
        assertEquals("git -C '/root/repo' remote -v", GitPanelPolicy.remotesCommandLine("/root/repo"))
    }
}
