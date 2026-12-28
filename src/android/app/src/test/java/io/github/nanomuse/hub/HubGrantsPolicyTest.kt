package io.github.nanomuse.hub

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Pure tests for the hub task-approval lists (granted devices / pending requests). */
class HubGrantsPolicyTest {

    @Test
    fun nothingIsGrantedUntilApproved() {
        val none = emptyList<HubGrantsPolicy.Grant>()
        assertFalse(HubGrantsPolicy.isGranted(none, "dev-A"))
        assertFalse(HubGrantsPolicy.isGranted(none, null))
        assertFalse(HubGrantsPolicy.isGranted(none, "  "))
        val one = HubGrantsPolicy.grant(none, "dev-A", "Phone A", 1L)
        assertTrue(HubGrantsPolicy.isGranted(one, "dev-A"))
        assertFalse(HubGrantsPolicy.isGranted(one, "dev-B"))
    }

    @Test
    fun grantIsNewestFirstDedupedAndCapped() {
        var list = emptyList<HubGrantsPolicy.Grant>()
        for (i in 0 until HubGrantsPolicy.MAX_GRANTS + 3) {
            list = HubGrantsPolicy.grant(list, "dev-$i", "N$i", i.toLong())
        }
        assertEquals(HubGrantsPolicy.MAX_GRANTS, list.size)
        assertFalse(HubGrantsPolicy.isGranted(list, "dev-0"))
        list = HubGrantsPolicy.grant(list, list.last().id, "Renamed", 99L)
        assertEquals("Renamed", list.first().name)
        assertEquals(list.size, list.map { it.id }.distinct().size)
    }

    @Test
    fun revokeRemovesOnlyThatDevice() {
        var list = HubGrantsPolicy.grant(emptyList(), "a", "A", 1)
        list = HubGrantsPolicy.grant(list, "b", "B", 2)
        assertEquals(listOf("a"), HubGrantsPolicy.revoke(list, "b").map { it.id })
        assertEquals(list.map { it.id }, HubGrantsPolicy.revoke(list, "zzz").map { it.id })
    }

    @Test
    fun pendingKeepsOneRowPerDeviceWithTheNewestText() {
        var p = HubGrantsPolicy.notePending(emptyList(), "dev-A", "Phone A", "first  request", 1L)
        assertEquals("first request", p.single().text)
        p = HubGrantsPolicy.notePending(p, "dev-A", "Phone A", "second", 2L)
        assertEquals(1, p.size)
        assertEquals("second", p.first().text)
        p = HubGrantsPolicy.notePending(p, "dev-B", "Phone B", "x".repeat(500), 3L)
        assertEquals(2, p.size)
        assertEquals(HubGrantsPolicy.MAX_TEXT, p.first().text.length)
        assertEquals(1, HubGrantsPolicy.dropPending(p, "dev-B").size)
    }

    @Test
    fun codecsRoundTripAndAreFailClosed() {
        val grants = HubGrantsPolicy.grant(emptyList(), "dev-A", "Phone A", 5L)
        assertEquals(grants, HubGrantsPolicy.decodeGrants(HubGrantsPolicy.encodeGrants(grants)))
        assertTrue(HubGrantsPolicy.decodeGrants(null).isEmpty())
        assertTrue(HubGrantsPolicy.decodeGrants("garbage").isEmpty())
        assertTrue(HubGrantsPolicy.decodeGrants("""{"v":99,"grants":[]}""").isEmpty())

        val pending = HubGrantsPolicy.notePending(emptyList(), "dev-A", "Phone A", "hi", 7L)
        assertEquals(pending, HubGrantsPolicy.decodePending(HubGrantsPolicy.encodePending(pending)))
        assertTrue(HubGrantsPolicy.decodePending("").isEmpty())
        // Entries with an empty id are skipped, valid ones survive.
        val mixed = """{"v":1,"grants":[{"id":"","name":"x"},{"id":"ok","name":"Ok","at":1}]}"""
        assertEquals(listOf("ok"), HubGrantsPolicy.decodeGrants(mixed).map { it.id })
    }
}
