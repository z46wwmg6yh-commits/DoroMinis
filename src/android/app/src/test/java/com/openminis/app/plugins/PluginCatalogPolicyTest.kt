package com.openminis.app.plugins

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * [Doro fusion / Ultra plugin market] Pure JVM tests — DECLARED ONLY, not run
 * this round. They pin the offline boundary: the bundled source is never
 * installable, unknown transports/categories are hidden, network entries are
 * labelled.
 */
class PluginCatalogPolicyTest {

    private val offline = PluginCatalogPolicy.SOURCE_BUNDLED_OFFLINE

    @Test
    fun bundledOfflineCatalogIsNeverInstallable() {
        assertFalse(PluginCatalogPolicy.isInstallable(offline))
        assertTrue(PluginCatalogPolicy.isInstallable("remote-registry"))
    }

    @Test
    fun displayableRequiresSaneFields() {
        assertTrue(PluginCatalogPolicy.isDisplayable("offline/a", "A", "local", "stdio", offline))
        assertFalse(PluginCatalogPolicy.isDisplayable("", "A", "local", "stdio", offline))
        assertFalse(PluginCatalogPolicy.isDisplayable("offline/a", "", "local", "stdio", offline))
        assertFalse(PluginCatalogPolicy.isDisplayable("offline/a", "A", "unknown", "stdio", offline))
        assertFalse(PluginCatalogPolicy.isDisplayable("offline/a", "A", "local", "carrier-pigeon", offline))
        assertFalse(PluginCatalogPolicy.isDisplayable("x".repeat(129), "A", "local", "stdio", offline))
        // a remote source is not displayable in the offline catalog
        assertFalse(PluginCatalogPolicy.isDisplayable("offline/a", "A", "local", "stdio", "remote-registry"))
    }

    @Test
    fun networkEntriesAreLabelled() {
        assertTrue(PluginCatalogPolicy.needsNetworkLabel("network", false))
        assertTrue(PluginCatalogPolicy.needsNetworkLabel("local", true))
        assertFalse(PluginCatalogPolicy.needsNetworkLabel("local", false))
    }

    @Test
    fun queryMatchesNameSummaryOrCategory() {
        assertTrue(PluginCatalogPolicy.matchesQuery("Git read-only", "reads git log", "local", ""))
        assertTrue(PluginCatalogPolicy.matchesQuery("Git read-only", "reads git log", "local", "  GIT "))
        assertTrue(PluginCatalogPolicy.matchesQuery("Git read-only", "reads git log", "local", "log"))
        assertTrue(PluginCatalogPolicy.matchesQuery("Git read-only", "reads git log", "local", "local"))
        assertFalse(PluginCatalogPolicy.matchesQuery("Git read-only", "reads git log", "local", "sqlite"))
    }
}
