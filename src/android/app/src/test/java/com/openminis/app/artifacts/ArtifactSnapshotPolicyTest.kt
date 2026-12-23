package com.openminis.app.artifacts

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * [Doro fusion / Rikka artifacts center] Pure JVM tests — DECLARED ONLY, not
 * run this round. They pin the read-only snapshot rules: deterministic
 * digests, newest-first display order, root-kind path rules and the hard scan
 * limits that keep a huge directory from being enumerated.
 */
class ArtifactSnapshotPolicyTest {

    private fun entry(path: String, size: Long = 1, mtime: Long = 10, sha: String = "aa") =
        ArtifactSnapshotPolicy.Entry(
            relativePath = path,
            sizeBytes = size,
            lastModifiedMs = mtime,
            sha256 = sha,
            hashComplete = true,
        )

    @Test
    fun sha256MatchesKnownVector() {
        assertEquals(
            "ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad",
            ArtifactSnapshotPolicy.sha256Hex("abc".toByteArray(Charsets.UTF_8)),
        )
    }

    @Test
    fun snapshotDigestIsOrderIndependentAndContentSensitive() {
        val a = entry("a.txt", 1, 1, "aa")
        val b = entry("b.txt", 2, 2, "bb")
        val d1 = ArtifactSnapshotPolicy.snapshotDigest(listOf(a, b))
        val d2 = ArtifactSnapshotPolicy.snapshotDigest(listOf(b, a))
        assertEquals(d1, d2)
        val changed = ArtifactSnapshotPolicy.snapshotDigest(listOf(a, b.copy(sha256 = "cc")))
        assertNotEquals(d1, changed)
        val sizeChanged = ArtifactSnapshotPolicy.snapshotDigest(listOf(a, b.copy(sizeBytes = 3)))
        assertNotEquals(d1, sizeChanged)
        assertEquals(64, d1.length)
    }

    @Test
    fun orderHelpersKeepPathOrderAndNewestFirstView() {
        val a = entry("a.txt", mtime = 100)
        val b = entry("b/c.txt", mtime = 300)
        val c = entry("a/z.txt", mtime = 200)
        assertEquals(listOf("a.txt", "a/z.txt", "b/c.txt"), ArtifactSnapshotPolicy.orderEntries(listOf(c, b, a)).map { it.relativePath })
        assertEquals(listOf("b/c.txt", "a/z.txt", "a.txt"), ArtifactSnapshotPolicy.byNewest(listOf(a, b, c)).map { it.relativePath })
    }

    @Test
    fun rootKindPathRulesRejectWrongShape() {
        assertTrue(ArtifactSnapshotPolicy.isAllowedRelative(ArtifactRootKind.SESSION_WORKSPACE, "notes/a.md"))
        assertTrue(ArtifactSnapshotPolicy.isAllowedRelative(ArtifactRootKind.PROJECT_ROOT, "proj-1/notes/a.md"))
        // Project relative paths must carry the project id segment.
        assertFalse(ArtifactSnapshotPolicy.isAllowedRelative(ArtifactRootKind.PROJECT_ROOT, "notes/a.md"))
        // Traversal is rejected by ArtifactPathPolicy.normalizeRelative underneath.
        assertFalse(ArtifactSnapshotPolicy.isAllowedRelative(ArtifactRootKind.SESSION_WORKSPACE, "../secret"))
    }

    @Test
    fun internalAndHeavyDirectoriesAreSkippedByName() {
        assertTrue(ArtifactSnapshotPolicy.skippedDirectory(".git"))
        assertTrue(ArtifactSnapshotPolicy.skippedDirectory(".traces"))
        assertTrue(ArtifactSnapshotPolicy.skippedDirectory("node_modules"))
        assertTrue(ArtifactSnapshotPolicy.skippedDirectory("__pycache__"))
        assertFalse(ArtifactSnapshotPolicy.skippedDirectory("notes"))
        assertFalse(ArtifactSnapshotPolicy.skippedDirectory("artifacts"))
    }

    @Test
    fun scanLimitsAreHardCaps() {
        assertEquals(6, ArtifactSnapshotPolicy.MAX_DEPTH)
        assertEquals(300, ArtifactSnapshotPolicy.MAX_ENTRIES)
        assertFalse(ArtifactSnapshotPolicy.exceedsDirectoryBudget(ArtifactSnapshotPolicy.MAX_CHILDREN_PER_DIR))
        assertTrue(ArtifactSnapshotPolicy.exceedsDirectoryBudget(ArtifactSnapshotPolicy.MAX_CHILDREN_PER_DIR + 1))
        assertFalse(ArtifactSnapshotPolicy.reachedEntryCap(ArtifactSnapshotPolicy.MAX_ENTRIES - 1))
        assertTrue(ArtifactSnapshotPolicy.reachedEntryCap(ArtifactSnapshotPolicy.MAX_ENTRIES))
        assertTrue(ArtifactSnapshotPolicy.MAX_HASH_BYTES <= 1024 * 1024)
        assertTrue(ArtifactSnapshotPolicy.MAX_TOTAL_HASH_BYTES >= ArtifactSnapshotPolicy.MAX_HASH_BYTES)
    }

    @Test
    fun digestAndByteFormattersStayShort() {
        assertEquals("12345678", ArtifactSnapshotPolicy.shortDigest("1234567890abcdef", 8))
        assertEquals("abc", ArtifactSnapshotPolicy.shortDigest("abc", 8))
        assertEquals("0 B", ArtifactSnapshotPolicy.formatBytes(0))
        assertEquals("1023 B", ArtifactSnapshotPolicy.formatBytes(1023))
        assertEquals("1.0 KB", ArtifactSnapshotPolicy.formatBytes(1024))
        assertEquals("?", ArtifactSnapshotPolicy.formatBytes(-1))
    }
}
