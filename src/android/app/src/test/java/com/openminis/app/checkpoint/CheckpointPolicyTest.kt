package com.openminis.app.checkpoint

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** [Doro fusion / checkpoint] Pure JVM tests for the snapshot policy codec. */
class CheckpointPolicyTest {

    private fun snap(id: String, at: Long, path: String = "/root/a.py") =
        CheckpointPolicy.Snapshot(id = id, path = path, hostPath = "/host$path", size = 10, at = at)

    @Test
    fun idsAreValidatedAndDeterministicInShape() {
        val id = CheckpointPolicy.newId("/root/a.py", 1_700_000_000_000L)
        assertTrue(CheckpointPolicy.isValidId(id))
        assertFalse(CheckpointPolicy.isValidId("../etc/passwd"))
        assertFalse(CheckpointPolicy.isValidId(null))
        assertEquals(id, CheckpointPolicy.newId("/root/a.py", 1_700_000_000_000L))
        assertTrue(id != CheckpointPolicy.newId("/root/b.py", 1_700_000_000_000L))
    }

    @Test
    fun encodeDecodeRoundTrip() {
        val list = listOf(snap("cp_a_1", 1L), snap("cp_b_2", 2L))
        assertEquals(list, CheckpointPolicy.decode(CheckpointPolicy.encode(list)))
    }

    @Test
    fun decodeDropsBadIdsAndGarbage() {
        val raw = "{\"v\":1,\"snapshots\":[{\"id\":\"cp_a_1\",\"path\":\"/x\",\"host\":\"/h\",\"size\":1,\"at\":1}," +
            "{\"id\":\"bad id\",\"path\":\"/y\"}]}"
        assertEquals(1, CheckpointPolicy.decode(raw).size)
        assertTrue(CheckpointPolicy.decode(null).isEmpty())
        assertTrue(CheckpointPolicy.decode("{oops").isEmpty())
        assertTrue(CheckpointPolicy.decode("{\"v\":2,\"snapshots\":[]}").isEmpty())
    }

    @Test
    fun pruneKeepsNewestAndListsDroppedIds() {
        val all = (1..CheckpointPolicy.MAX_SNAPSHOTS + 3).map { snap("cp_n$it", it.toLong()) }
        val (keep, drop) = CheckpointPolicy.prune(all)
        assertEquals(CheckpointPolicy.MAX_SNAPSHOTS, keep.size)
        assertEquals(3, drop.size)
        assertEquals(CheckpointPolicy.MAX_SNAPSHOTS + 3L, keep.first().at)
        assertEquals(listOf("cp_n1", "cp_n2", "cp_n3"), drop.toSet().sortedBy { it })
    }

    @Test
    fun sizeLabelIsHumanReadable() {
        assertEquals("512B", CheckpointPolicy.sizeLabel(512))
        assertEquals("2KB", CheckpointPolicy.sizeLabel(2048))
        assertEquals("1MB", CheckpointPolicy.sizeLabel(1024 * 1024))
    }
}
