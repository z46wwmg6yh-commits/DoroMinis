package com.openminis.app.artifacts

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * [Doro fusion / Rikka artifacts center — local version compare] Pure JVM
 * tests — DECLARED ONLY, not run this round.
 *
 * They pin the parts that decide what a saved version record may contain and
 * how two snapshots are compared: round-trip encoding, loose/tampered record
 * refusal, safe directory keys, file-name uniqueness, pruning count, the five
 * change kinds, the "partial evidence" flag and the bounded export text.
 */
class ArtifactVersionPolicyTest {

    private fun entry(
        path: String,
        size: Long = 1,
        mtime: Long = 10,
        sha: String = "a".repeat(64),
        complete: Boolean = true,
    ) = ArtifactSnapshotPolicy.Entry(
        relativePath = path,
        sizeBytes = size,
        lastModifiedMs = mtime,
        sha256 = sha,
        hashComplete = complete,
    )

    private fun snapshot(
        entries: List<ArtifactSnapshotPolicy.Entry>,
        kind: ArtifactRootKind = ArtifactRootKind.SESSION_WORKSPACE,
        at: Long = 1_700_000_000_000L,
        truncated: Boolean = false,
        hashBudgetExhausted: Boolean = false,
    ) = ArtifactSnapshotPolicy.Snapshot(
        rootLabel = "root",
        rootKind = kind,
        generatedAt = at,
        entries = ArtifactSnapshotPolicy.orderEntries(entries),
        truncated = truncated,
        skippedDirectories = 0,
        skippedOversizeDirs = 0,
        skippedSymlinks = 0,
        hashBudgetExhausted = hashBudgetExhausted,
        totalBytes = entries.sumOf { it.sizeBytes },
        snapshotDigest = ArtifactSnapshotPolicy.snapshotDigest(entries),
    )

    @Test
    fun encodeDecodeRoundTripKeepsEntriesAndRecomputesDigest() {
        val original = snapshot(listOf(entry("a.txt", 3), entry("dir/b.txt", 5)))
        val text = ArtifactVersionPolicy.encode(original)
        val decoded = ArtifactVersionPolicy.decode(text, ArtifactRootKind.SESSION_WORKSPACE)
        assertNotNull(decoded)
        decoded!!
        assertEquals(original.entries, decoded.entries)
        assertEquals(original.snapshotDigest, decoded.snapshotDigest)
        assertEquals(original.generatedAt, decoded.generatedAt)
        assertEquals(original.totalBytes, decoded.totalBytes)
    }

    @Test
    fun decodeDropsUnreadableWrongVersionAndWrongKindRecords() {
        assertNull(ArtifactVersionPolicy.decode("not json"))
        assertNull(ArtifactVersionPolicy.decode(""))
        assertNull(ArtifactVersionPolicy.decode("{\"format_version\":99,\"generated_at\":123}"))
        val text = ArtifactVersionPolicy.encode(snapshot(listOf(entry("a.txt"))))
        assertNull(ArtifactVersionPolicy.decode(text, ArtifactRootKind.PROJECT_ROOT))
    }

    @Test
    fun decodeRejectsUnsafePathsAndBadDigests() {
        val raw = "{\"format_version\":1,\"root_label\":\"r\",\"root_kind\":\"SESSION_WORKSPACE\"," +
            "\"generated_at\":1700000000000,\"entries\":[" +
            "{\"p\":\"../escape.txt\",\"s\":1,\"m\":1,\"h\":\"\",\"c\":true}," +
            "{\"p\":\"ok.txt\",\"s\":2,\"m\":1,\"h\":\"short\",\"c\":true}," +
            "{\"p\":\"good.txt\",\"s\":3,\"m\":1,\"h\":\"" + "b".repeat(64) + "\",\"c\":true}]}"
        val decoded = ArtifactVersionPolicy.decode(raw, ArtifactRootKind.SESSION_WORKSPACE)
        assertNotNull(decoded)
        assertEquals(listOf("good.txt"), decoded!!.entries.map { it.relativePath })
    }

    @Test
    fun projectRootEntriesNeedProjectPrefix() {
        val raw = "{\"format_version\":1,\"root_label\":\"r\",\"root_kind\":\"PROJECT_ROOT\"," +
            "\"generated_at\":1700000000000,\"entries\":[" +
            "{\"p\":\"no-prefix.txt\",\"s\":1,\"m\":1,\"h\":\"\",\"c\":true}," +
            "{\"p\":\"proj1/ok.txt\",\"s\":1,\"m\":1,\"h\":\"\",\"c\":true}]}"
        val decoded = ArtifactVersionPolicy.decode(raw, ArtifactRootKind.PROJECT_ROOT)
        assertNotNull(decoded)
        assertEquals(listOf("proj1/ok.txt"), decoded!!.entries.map { it.relativePath })
    }

    @Test
    fun rootKeyIsSanitisedAndBounded() {
        val key = ArtifactVersionPolicy.rootKey(ArtifactRootKind.PROJECT_ROOT, "../../etc/passwd")
        assertTrue(key.startsWith("project_"))
        assertFalse(key.contains("/"))
        assertFalse(key.contains(".."))
        assertTrue(key.length <= 8 + 48)
        assertEquals("session_root", ArtifactVersionPolicy.rootKey(ArtifactRootKind.SESSION_WORKSPACE, ".."))
    }

    @Test
    fun versionFileNamesAreUniqueAndRecognised() {
        val stamp = ArtifactVersionPolicy.versionFileName(1_700_000_000_000L)
        assertTrue(ArtifactVersionPolicy.isVersionFileName(stamp))
        assertFalse(ArtifactVersionPolicy.isVersionFileName("notes.json"))
        assertFalse(ArtifactVersionPolicy.isVersionFileName("../v-20260101-000000-000.json"))
        val second = ArtifactVersionPolicy.uniqueName(stamp, setOf(stamp))
        assertFalse(second == stamp)
        assertTrue(ArtifactVersionPolicy.isVersionFileName(second))
        val third = ArtifactVersionPolicy.uniqueName(stamp, setOf(stamp, second))
        assertTrue(third != stamp && third != second)
    }

    @Test
    fun pruneCountKeepsAtMostTheCap() {
        assertEquals(0, ArtifactVersionPolicy.pruneCount(0))
        assertEquals(0, ArtifactVersionPolicy.pruneCount(ArtifactVersionPolicy.MAX_VERSIONS_PER_ROOT))
        assertEquals(1, ArtifactVersionPolicy.pruneCount(ArtifactVersionPolicy.MAX_VERSIONS_PER_ROOT + 1))
        assertEquals(5, ArtifactVersionPolicy.pruneCount(5, 0))
    }

    @Test
    fun diffReportsAddedRemovedModifiedUnchangedAndUnknown() {
        val before = snapshot(
            listOf(
                entry("same.txt", 1, sha = "1".repeat(64)),
                entry("changed.txt", 1, sha = "2".repeat(64)),
                entry("gone.txt", 1, sha = "3".repeat(64)),
                entry("nohash.txt", 1, sha = ""),
            ),
        )
        val after = snapshot(
            listOf(
                entry("same.txt", 1, sha = "1".repeat(64)),
                entry("changed.txt", 4, sha = "9".repeat(64)),
                entry("new.txt", 2, sha = "4".repeat(64)),
                entry("nohash.txt", 1, sha = ""),
            ),
            at = before.generatedAt + 1_000,
        )
        val diff = ArtifactVersionPolicy.diff(before, after)
        assertEquals(1, diff.added)
        assertEquals(1, diff.removed)
        assertEquals(1, diff.modified)
        assertEquals(1, diff.unchanged)
        assertEquals(1, diff.unknown)
        assertTrue(diff.hasChanges)
        val byPath = diff.changes.associateBy { it.relativePath }
        assertEquals(ArtifactVersionPolicy.ChangeKind.ADDED, byPath.getValue("new.txt").kind)
        assertEquals(ArtifactVersionPolicy.ChangeKind.REMOVED, byPath.getValue("gone.txt").kind)
        assertEquals(ArtifactVersionPolicy.ChangeKind.MODIFIED, byPath.getValue("changed.txt").kind)
        assertEquals(3L, byPath.getValue("changed.txt").sizeDelta)
        assertEquals(ArtifactVersionPolicy.ChangeKind.UNCHANGED, byPath.getValue("same.txt").kind)
        assertEquals(ArtifactVersionPolicy.ChangeKind.UNKNOWN, byPath.getValue("nohash.txt").kind)
        // an entry with no digest makes the whole comparison partial
        assertTrue(diff.partial)
        // paths stay sorted
        assertEquals(diff.changes.map { it.relativePath }.sorted(), diff.changes.map { it.relativePath })
    }

    @Test
    fun identicalSnapshotsHaveNoChangesAndTruncationMarksPartial() {
        val e = entry("a.txt", 1, sha = "5".repeat(64))
        val a = snapshot(listOf(e))
        val b = snapshot(listOf(e), at = a.generatedAt + 10)
        val diff = ArtifactVersionPolicy.diff(a, b)
        assertEquals(0, diff.added + diff.removed + diff.modified + diff.unknown)
        assertFalse(diff.hasChanges)
        assertFalse(diff.partial)

        val truncated = snapshot(listOf(e), truncated = true)
        val truncatedDiff = ArtifactVersionPolicy.diff(truncated, b)
        assertTrue(truncatedDiff.partial)
        assertTrue(truncatedDiff.beforeTruncated)
    }

    @Test
    fun renderLinesAndTextAreBoundedAndMarkChanges() {
        val before = snapshot(listOf(entry("old.txt", 1), entry("mod.txt", 1, sha = "1".repeat(64))))
        val after = snapshot(
            listOf(entry("new.txt", 2), entry("mod.txt", 2, sha = "2".repeat(64))),
            at = before.generatedAt + 5,
        )
        val diff = ArtifactVersionPolicy.diff(before, after)
        val lines = ArtifactVersionPolicy.renderLines(diff)
        assertEquals(3, lines.size)
        assertTrue(lines.any { it.startsWith("+ new.txt") })
        assertTrue(lines.any { it.startsWith("- old.txt") })
        assertTrue(lines.any { it.startsWith("~ mod.txt") })
        // unchanged lines are excluded by default
        assertTrue(ArtifactVersionPolicy.renderLines(diff, includeUnchanged = true).none { it.startsWith("=") })

        val text = ArtifactVersionPolicy.renderText(diff)
        assertTrue(text.contains("new.txt"))
        assertTrue(text.contains("old.txt"))
        assertTrue(text.contains("新增"))
        val tiny = ArtifactVersionPolicy.renderText(diff, maxChars = 40)
        assertTrue(tiny.length <= 200)
        assertTrue(tiny.contains("已截断"))
    }

    @Test
    fun exportNamePrefixAndKindLabelsAreSafe() {
        assertEquals("artifacts", ArtifactVersionPolicy.exportNamePrefix(""))
        assertEquals("a_b", ArtifactVersionPolicy.exportNamePrefix("a/b"))
        assertEquals("新增", ArtifactVersionPolicy.kindLabel(ArtifactVersionPolicy.ChangeKind.ADDED))
    }
}
