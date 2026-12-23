package com.openminis.app.network

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * [Doro fusion / Rikka DoH presets, LOCAL slice] Pure JVM tests — DECLARED
 * ONLY, not run this round.
 *
 * They pin the preset list, the https template rules, the local selection
 * codec (default empty, bad records dropped), the explicit probe URL and the
 * fixed RFC 8484 query bytes. Nothing here opens a socket.
 */
class DohLocalPolicyTest {

    @Test
    fun presetsAreHttpsAndLookupWorks() {
        assertEquals(5, DohLocalPresets.ALL.size)
        assertEquals(DohLocalPresets.ALL.size, DohLocalPresets.ALL.map { it.id }.toSet().size)
        for (p in DohLocalPresets.ALL) {
            assertTrue(p.url, p.url.startsWith("https://"))
            assertTrue(p.url, DohLocalPresets.isValid(p.url))
            assertEquals(p.id, DohLocalPresets.byId(p.id)?.id)
            assertEquals(p.id, DohLocalPresets.byUrl(p.url)?.id)
            assertTrue(p.bootstrapIps.isNotEmpty())
        }
        assertEquals("alidns", DohLocalPresets.DEFAULT_PRESET_ID)
        assertNotNull(DohLocalPresets.byId("alidns"))
        assertNull(DohLocalPresets.byId("unknown"))
        assertNull(DohLocalPresets.byUrl("https://example.org/dns-query"))
    }

    @Test
    fun templateValidationIsHttpsOnlyAndStrict() {
        assertEquals("https://dns.google/dns-query", DohLocalPresets.normalize(" https://dns.google/dns-query "))
        assertNull(DohLocalPresets.normalize(null))
        assertNull(DohLocalPresets.normalize(""))
        assertNull(DohLocalPresets.normalize("http://dns.google/dns-query"))
        assertNull(DohLocalPresets.normalize("https://dns.google/dns-query?x=1"))
        assertNull(DohLocalPresets.normalize("https://dns.google/dns-query#frag"))
        assertNull(DohLocalPresets.normalize("https://user:pw@dns.google/dns-query"))
        assertNull(DohLocalPresets.normalize("https://dns.google:8443/dns-query"))
        assertNull(DohLocalPresets.normalize("https://dns.google"))
        assertNull(DohLocalPresets.normalize("https://dns.google/"))
        assertNull(DohLocalPresets.normalize("https://dns.google /dns-query"))
        assertNull(DohLocalPresets.normalize("https:///dns-query"))
        assertNull(DohLocalPresets.normalize("https://dns.google/" + "a".repeat(DohLocalPresets.MAX_URL_CHARS)))
        assertEquals("https://dns.google:443/dns-query", DohLocalPresets.normalize("https://dns.google:443/dns-query"))
    }

    @Test
    fun defaultSelectionIsEmptyAndNotApplied() {
        val empty = DohLocalCodec.decode(null)
        assertNull(empty.selectedPresetId)
        assertEquals("", empty.customUrl)
        assertNull(empty.selectedUrl)
        assertTrue(empty.isUnset)
        assertTrue(empty.tests.isEmpty())
        // A preset selection resolves to its URL; no resolver or route is touched by this file.
        val preset = DohLocalSelection(selectedPresetId = "google")
        assertEquals("https://dns.google/dns-query", preset.selectedUrl)
    }

    @Test
    fun codecRoundTripsAndDropsBadRecords() {
        val selection = DohLocalSelection(
            selectedPresetId = "quad9",
            customUrl = "",
            tests = mapOf(
                "https://dns.google/dns-query" to DohTestRecord("https://dns.google/dns-query", 1000L, 42L),
                "https://dns.quad9.net/dns-query" to DohTestRecord("https://dns.quad9.net/dns-query", 2000L, null),
            ),
        )
        val decoded = DohLocalCodec.decode(DohLocalCodec.encode(selection))
        assertEquals(selection, decoded)
        // Wrong version / bad JSON / unknown preset / bad URLs -> empty default.
        assertTrue(DohLocalCodec.decode("{\"v\":2,\"selectedId\":\"google\"}").isUnset)
        assertTrue(DohLocalCodec.decode("not json").isUnset)
        assertTrue(DohLocalCodec.decode("{\"v\":1,\"selectedId\":\"gone\"}").isUnset)
        val hostile = DohLocalCodec.decode(
            "{\"v\":1,\"selectedId\":\"google\",\"customUrl\":\"http://evil/x\",\"tests\":{\"http://evil/x\":{\"at\":1}}}",
        )
        assertEquals("google", hostile.selectedPresetId)
        assertEquals("", hostile.customUrl)
        assertTrue(hostile.tests.isEmpty())
        // A stored preset wins over a leftover custom URL.
        val both = DohLocalCodec.decode("{\"v\":1,\"selectedId\":\"google\",\"customUrl\":\"https://dns.google/dns-query\"}")
        assertEquals("", both.customUrl)
        // Custom-only selection works and resolves.
        val custom = DohLocalCodec.decode(
            DohLocalCodec.encode(DohLocalSelection(customUrl = "https://doh.example.org/dns-query")),
        )
        assertNull(custom.selectedPresetId)
        assertEquals("https://doh.example.org/dns-query", custom.selectedUrl)
        // Test records are capped and invalid keys dropped.
        val many = (0 until DohLocalCodec.MAX_TESTS + 5).associate { i ->
            "https://doh$i.example.org/dns-query" to DohTestRecord("https://doh$i.example.org/dns-query", i.toLong(), 1L)
        }
        val capped = DohLocalCodec.decode(DohLocalCodec.encode(DohLocalSelection(tests = many)))
        assertEquals(DohLocalCodec.MAX_TESTS, capped.tests.size)
    }

    @Test
    fun probeQueryIsFixedAndUrlIsBuiltPure() {
        assertEquals("GisBAAABAAAAAAAAB2V4YW1wbGUDb3JnAAABAAE", DohProbe.QUERY_BASE64URL)
        assertEquals(29, DohProbe.queryBytes().size)
        assertEquals(0x1a, DohProbe.queryBytes()[0].toInt() and 0xff)
        assertEquals(0x2b, DohProbe.queryBytes()[1].toInt() and 0xff)
        assertEquals(
            "https://dns.google/dns-query?dns=GisBAAABAAAAAAAAB2V4YW1wbGUDb3JnAAABAAE",
            DohProbe.probeUrl("https://dns.google/dns-query"),
        )
        assertNull(DohProbe.probeUrl("http://dns.google/dns-query"))
        assertNull(DohProbe.probeUrl("https://dns.google/dns-query?x=1"))
        // RFC 4648 base64url vectors, no padding.
        assertEquals("", DohProbe.base64Url(ByteArray(0)))
        assertEquals("Zg", DohProbe.base64Url("f".toByteArray()))
        assertEquals("Zm8", DohProbe.base64Url("fo".toByteArray()))
        assertEquals("Zm9v", DohProbe.base64Url("foo".toByteArray()))
        assertEquals("Zm9vYg", DohProbe.base64Url("foob".toByteArray()))
        assertEquals("Zm9vYmE", DohProbe.base64Url("fooba".toByteArray()))
        assertEquals("Zm9vYmFy", DohProbe.base64Url("foobar".toByteArray()))
        assertFalse(DohProbe.QUERY_BASE64URL.contains('='))
    }
}
