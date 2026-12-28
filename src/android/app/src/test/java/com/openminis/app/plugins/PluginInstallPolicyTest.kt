package com.openminis.app.plugins

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Pure tests for the local plugin-manifest import: validation, install /
 * upgrade / uninstall and the fail-closed codec. No download, no execution.
 */
class PluginInstallPolicyTest {

    private fun manifest(
        id: String = "acme.notes",
        name: String = "Acme Notes",
        version: String = "1.0.0",
        extra: String = "",
    ): String = """{"schema":1,"id":"$id","name":"$name","version":"$version","author":"Acme","description":"notes","transport":"mcp-stdio","entry":"acme-mcp","permissions":["network","files.read"]$extra}"""

    @Test
    fun validManifestParsesEveryField() {
        val r = PluginInstallPolicy.parse(manifest(), now = 42L)
        assertNull(r.reject)
        val p = r.installed!!
        assertEquals("acme.notes", p.id)
        assertEquals("Acme Notes", p.name)
        assertEquals("1.0.0", p.version)
        assertEquals("Acme", p.author)
        assertEquals("mcp-stdio", p.transport)
        assertEquals("acme-mcp", p.entry)
        assertEquals(listOf("network", "files.read"), p.permissions)
        assertEquals(42L, p.installedAt)
    }

    @Test
    fun transportDefaultsToNoneAndPermissionsMayBeOmitted() {
        val r = PluginInstallPolicy.parse("""{"id":"a.b","name":"N","version":"1"}""")
        assertNull(r.reject)
        assertEquals("none", r.installed!!.transport)
        assertTrue(r.installed!!.permissions.isEmpty())
    }

    @Test
    fun emptyHugeAndNonJsonAreRejected() {
        assertEquals(PluginInstallPolicy.Reject.EMPTY, PluginInstallPolicy.parse("   ").reject)
        assertEquals(PluginInstallPolicy.Reject.TOO_LARGE, PluginInstallPolicy.parse("{" + "a".repeat(20_000) + "}").reject)
        assertEquals(PluginInstallPolicy.Reject.NOT_JSON, PluginInstallPolicy.parse("not json").reject)
        assertEquals(PluginInstallPolicy.Reject.NOT_JSON, PluginInstallPolicy.parse("[1,2]").reject)
    }

    @Test
    fun schemaAndFieldValidationAreFailClosed() {
        assertEquals(PluginInstallPolicy.Reject.SCHEMA, PluginInstallPolicy.parse(manifest(extra = "").replace("\"schema\":1", "\"schema\":2")).reject)
        assertEquals(PluginInstallPolicy.Reject.ID, PluginInstallPolicy.parse(manifest(id = "Bad ID")).reject)
        assertEquals(PluginInstallPolicy.Reject.ID, PluginInstallPolicy.parse(manifest(id = "a")).reject)
        assertEquals(PluginInstallPolicy.Reject.NAME, PluginInstallPolicy.parse(manifest(name = "")).reject)
        assertEquals(PluginInstallPolicy.Reject.NAME, PluginInstallPolicy.parse(manifest(name = "x".repeat(61))).reject)
        assertEquals(PluginInstallPolicy.Reject.VERSION, PluginInstallPolicy.parse(manifest(version = "")).reject)
        assertEquals(PluginInstallPolicy.Reject.TRANSPORT, PluginInstallPolicy.parse(manifest().replace("mcp-stdio", "telnet")).reject)
        assertEquals(PluginInstallPolicy.Reject.PERMISSIONS, PluginInstallPolicy.parse(manifest().replace("\"files.read\"", "\"../etc\"")).reject)
        assertEquals(PluginInstallPolicy.Reject.PERMISSIONS, PluginInstallPolicy.parse(manifest().replace("[\"network\",\"files.read\"]", "[\"a\",\"b\",\"c\",\"d\",\"e\",\"f\",\"g\",\"h\",\"i\",\"j\",\"k\",\"l\",\"m\"]")).reject)
        assertEquals(PluginInstallPolicy.Reject.ENTRY, PluginInstallPolicy.parse(manifest().replace("acme-mcp", "x".repeat(201))).reject)
    }

    @Test
    fun installPutsNewestFirstAndUpgradeReplacesTheSameId() {
        val a = PluginInstallPolicy.parse(manifest(id = "acme.notes", version = "1.0.0"), 1).installed!!
        val b = PluginInstallPolicy.parse(manifest(id = "acme.other", name = "Other"), 2).installed!!
        val a2 = PluginInstallPolicy.parse(manifest(id = "acme.notes", version = "2.0.0"), 3).installed!!

        var list = PluginInstallPolicy.install(emptyList(), a)!!
        list = PluginInstallPolicy.install(list, b)!!
        assertEquals(listOf("acme.other", "acme.notes"), list.map { it.id })
        list = PluginInstallPolicy.install(list, a2)!!
        assertEquals(listOf("acme.notes", "acme.other"), list.map { it.id })
        assertEquals("2.0.0", PluginInstallPolicy.installedVersion(list, "acme.notes"))
        assertNull(PluginInstallPolicy.installedVersion(list, "nope"))
    }

    @Test
    fun installStopsAtTheCapButUpgradesStillWork() {
        var list = emptyList<PluginInstallPolicy.Installed>()
        for (i in 0 until PluginInstallPolicy.MAX_INSTALLED) {
            val item = PluginInstallPolicy.parse(manifest(id = "acme.p$i", name = "P$i"), i.toLong()).installed!!
            list = PluginInstallPolicy.install(list, item)!!
        }
        assertEquals(PluginInstallPolicy.MAX_INSTALLED, list.size)
        val extra = PluginInstallPolicy.parse(manifest(id = "acme.extra")).installed!!
        assertNull(PluginInstallPolicy.install(list, extra))
        val upgrade = PluginInstallPolicy.parse(manifest(id = "acme.p0", version = "9.9.9")).installed!!
        val after = PluginInstallPolicy.install(list, upgrade)!!
        assertEquals(PluginInstallPolicy.MAX_INSTALLED, after.size)
        assertEquals("9.9.9", PluginInstallPolicy.installedVersion(after, "acme.p0"))
    }

    @Test
    fun uninstallRemovesOnlyThatId() {
        val a = PluginInstallPolicy.parse(manifest(id = "acme.a", name = "A")).installed!!
        val b = PluginInstallPolicy.parse(manifest(id = "acme.b", name = "B")).installed!!
        val list = PluginInstallPolicy.install(PluginInstallPolicy.install(emptyList(), a)!!, b)!!
        assertEquals(listOf("acme.b"), PluginInstallPolicy.uninstall(list, "acme.a").map { it.id })
        // Newest installed first (b was installed after a).
        assertEquals(listOf("acme.b", "acme.a"), PluginInstallPolicy.uninstall(list, "nope").map { it.id })
    }

    @Test
    fun encodeDecodeRoundTripsAndDecodeIsFailClosed() {
        val item = PluginInstallPolicy.parse(manifest(), 7).installed!!
        val encoded = PluginInstallPolicy.encode(listOf(item))
        assertEquals(listOf(item), PluginInstallPolicy.decode(encoded))
        assertTrue(PluginInstallPolicy.decode(null).isEmpty())
        assertTrue(PluginInstallPolicy.decode("garbage").isEmpty())
        assertTrue(PluginInstallPolicy.decode("""{"v":99,"items":[]}""").isEmpty())
        // A corrupt item is skipped, the valid one survives.
        val mixed = """{"v":1,"items":[{"id":"BAD ID","name":"x","version":"1"},{"id":"ok.one","name":"Ok","version":"1"}]}"""
        val decoded = PluginInstallPolicy.decode(mixed)
        assertEquals(listOf("ok.one"), decoded.map { it.id })
        assertNotNull(decoded.firstOrNull())
    }
}
