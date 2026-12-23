package com.openminis.app.mcp.catalog

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * [Doro fusion / Ultra MCP resources and prompts] Pure JVM tests — DECLARED
 * ONLY, not run this round.
 *
 * They pin the local read-only catalog: the two accepted JSON shapes, the
 * strict entry validation, dedupe and caps, the local file codec round trip
 * and the bad-record policy (drop, never repair).
 */
class McpCatalogPolicyTest {

    @Test
    fun parsesTopLevelShapeAndKeepsOnlyMetadata() {
        val json = """
            {"resources":[
              {"uri":"file:///data/report.md","name":"report","description":" monthly report ","mimeType":"text/markdown","contents":"SECRET BODY"},
              {"uri":"https://example.org/a","name":""}
            ],"prompts":[
              {"name":"summarize","description":"short","arguments":[{"name":"style"},{"name":"style"},"length"]}
            ]}
        """.trimIndent()
        val result = McpCatalogPolicy.parseSnapshot("fs-server", json, now = 1234L)
        assertTrue(result.ok)
        assertEquals(null, result.error)
        assertEquals(0, result.droppedResources)
        val catalog = result.catalog!!
        assertEquals("fs-server", catalog.serverId)
        assertEquals(1234L, catalog.savedAt)
        assertEquals(2, catalog.resources.size)
        assertEquals("report", catalog.resources[0].name)
        assertEquals("monthly report", catalog.resources[0].description)
        assertEquals("text/markdown", catalog.resources[0].mimeType)
        assertEquals("https://example.org/a", catalog.resources[1].uri)
        assertEquals(1, catalog.prompts.size)
        assertEquals("summarize", catalog.prompts[0].name)
        assertEquals(listOf("style", "length"), catalog.prompts[0].arguments)
        // No resource contents or prompt bodies exist on the model at all.
        assertEquals(4, McpCatalogPolicy.ResourceEntry::class.java.declaredFields.size)
        assertEquals(3, McpCatalogPolicy.PromptEntry::class.java.declaredFields.size)
    }

    @Test
    fun parsesWrappedResultShape() {
        val json = """{"jsonrpc":"2.0","id":3,"result":{"resources":[{"uri":"mem://a","name":"A"}]}}"""
        val result = McpCatalogPolicy.parseSnapshot("srv", json, now = 5L)
        assertTrue(result.ok)
        assertEquals(1, result.catalog!!.resources.size)
        assertTrue(result.catalog!!.prompts.isEmpty())
    }

    @Test
    fun rejectsBadInputWithoutThrowing() {
        assertEquals(McpCatalogPolicy.Error.EMPTY, McpCatalogPolicy.parseSnapshot("s", "  ").error)
        assertEquals(McpCatalogPolicy.Error.BAD_JSON, McpCatalogPolicy.parseSnapshot("s", "{not json").error)
        assertEquals(McpCatalogPolicy.Error.NO_ENTRIES, McpCatalogPolicy.parseSnapshot("s", "{\"tools\":[]}").error)
        assertEquals(
            McpCatalogPolicy.Error.NO_ENTRIES,
            McpCatalogPolicy.parseSnapshot("s", "{\"resources\":[{\"name\":\"no-uri\"},42]}").error,
        )
        assertEquals(McpCatalogPolicy.Error.BAD_SERVER_ID, McpCatalogPolicy.parseSnapshot("  ", "{}").error)
        assertEquals(
            McpCatalogPolicy.Error.TOO_LARGE,
            McpCatalogPolicy.parseSnapshot("s", "{" + "x".repeat(McpCatalogPolicy.MAX_INPUT_CHARS)).error,
        )
        val noEntries = McpCatalogPolicy.parseSnapshot("s", "{\"resources\":[{\"name\":\"no-uri\"},42]}")
        assertEquals(2, noEntries.droppedResources)
    }

    @Test
    fun truncatesFieldLengthsAndDedupes() {
        val longUri = "https://example.org/" + "a".repeat(McpCatalogPolicy.MAX_URI_CHARS + 20)
        val json = """{"resources":[{"uri":"$longUri"},{"uri":"$longUri"}],"prompts":[{"name":"${"p".repeat(McpCatalogPolicy.MAX_NAME_CHARS + 5)}","arguments":["a","a","b"]}]}"""
        val result = McpCatalogPolicy.parseSnapshot("srv", json, now = 9L)
        val catalog = result.catalog!!
        assertEquals(1, catalog.resources.size)
        assertEquals(McpCatalogPolicy.MAX_URI_CHARS, catalog.resources[0].uri.length)
        assertEquals(1, result.droppedResources)
        assertEquals(McpCatalogPolicy.MAX_NAME_CHARS, catalog.prompts[0].name.length)
        assertEquals(listOf("a", "b"), catalog.prompts[0].arguments)
    }

    @Test
    fun capsTheNumberOfEntries() {
        val resources = (0 until McpCatalogPolicy.MAX_RESOURCES + 7).joinToString(",") { "{\"uri\":\"file:///f$it\"}" }
        val prompts = (0 until McpCatalogPolicy.MAX_PROMPTS + 3).joinToString(",") { "{\"name\":\"p$it\"}" }
        val json = "{\"resources\":[$resources],\"prompts\":[$prompts]}"
        val result = McpCatalogPolicy.parseSnapshot("srv", json, now = 1L)
        val catalog = result.catalog!!
        assertEquals(McpCatalogPolicy.MAX_RESOURCES, catalog.resources.size)
        assertEquals(McpCatalogPolicy.MAX_PROMPTS, catalog.prompts.size)
        assertEquals(7, result.droppedResources)
        assertEquals(3, result.droppedPrompts)
    }

    @Test
    fun encodeDecodeRoundTripsAndDropsBadRecords() {
        val catalog = McpCatalogPolicy.Catalog(
            serverId = "srv",
            resources = listOf(McpCatalogPolicy.ResourceEntry("file:///a", "a", "desc", "text/plain")),
            prompts = listOf(McpCatalogPolicy.PromptEntry("p", "d", listOf("x"))),
            savedAt = 77L,
        )
        val encoded = McpCatalogPolicy.encodeAll(mapOf("srv" to catalog, "empty" to McpCatalogPolicy.Catalog("empty")))
        val decoded = McpCatalogPolicy.decodeAll(encoded)
        assertEquals(1, decoded.size)
        assertEquals(catalog, decoded["srv"])
        // Bad / empty / wrong-version inputs read as an empty map.
        assertTrue(McpCatalogPolicy.decodeAll(null).isEmpty())
        assertTrue(McpCatalogPolicy.decodeAll("not json").isEmpty())
        assertTrue(McpCatalogPolicy.decodeAll("{\"v\":2,\"catalogs\":{\"srv\":{\"resources\":[]}}}").isEmpty())
        assertTrue(McpCatalogPolicy.decodeAll("{\"v\":1,\"catalogs\":{\"srv\":{\"resources\":[],\"prompts\":[]}}}").isEmpty())
        // One bad entry is skipped, the good one survives.
        val mixed = "{\"v\":1,\"catalogs\":{\"bad\":42,\"srv\":{\"resources\":[{\"uri\":\"file:///a\"}],\"prompts\":[],\"savedAt\":5}}}"
        val partial = McpCatalogPolicy.decodeAll(mixed)
        assertEquals(setOf("srv"), partial.keys)
        assertNotNull(partial["srv"])
        assertNull(partial["bad"])
        assertEquals(5L, partial["srv"]!!.savedAt)
        assertFalse(partial["srv"]!!.isEmpty)
    }

    @Test
    fun serverIdSanitizerBoundsLength() {
        assertEquals("srv", McpCatalogPolicy.sanitizeServerId(" srv "))
        assertNull(McpCatalogPolicy.sanitizeServerId(""))
        assertNull(McpCatalogPolicy.sanitizeServerId("x".repeat(McpCatalogPolicy.MAX_SERVER_ID_CHARS + 1)))
    }
}
