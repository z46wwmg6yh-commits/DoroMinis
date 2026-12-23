package com.openminis.app.provider

import com.openminis.app.provider.freelane.FreeLaneAddPolicy
import com.openminis.app.provider.freelane.FreeLaneDirectory
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * [DoroMinis free-lane add-provider] Pure rules that decide what the import
 * writes. Declared, NOT run in this round (no Gradle / no cloud build allowed
 * here).
 *
 * The repository mutators themselves (addInstance/addEntry/addGroup) need
 * Android Context, Room and encrypted prefs, so the importer around them is
 * covered only by static review; these cases pin the decisions that could
 * silently create the wrong thing: a foreign provider being treated as ours,
 * a made-up Kilo key, a duplicate model id, or a group holding someone else
 * entries being rewritten.
 */
class FreeLaneAddPolicyTest {

    private val zen = FreeLaneDirectory.Lane.ZEN
    private val kilo = FreeLaneDirectory.Lane.KILO

    @Test
    fun labelsCarryReservedPrefixAndLaneName() {
        assertEquals("FreeLane - OpenCode Zen", FreeLaneAddPolicy.instanceLabel(zen))
        assertEquals("FreeLane - Kilo", FreeLaneAddPolicy.instanceLabel(kilo))
        assertTrue(FreeLaneAddPolicy.instanceLabel(zen).startsWith(FreeLaneAddPolicy.LABEL_PREFIX))
        assertEquals("FreeLane - Kilo (models)", FreeLaneAddPolicy.groupName(kilo))
        assertFalse(FreeLaneAddPolicy.groupName(kilo) == FreeLaneAddPolicy.instanceLabel(kilo))
    }

    @Test
    fun zenKeyIsThePublishedPublicPlaceholder() {
        assertEquals("public", FreeLaneAddPolicy.seedApiKey(zen))
    }

    @Test
    fun kiloGetsNoKeyAndIsNotFaked() {
        assertNull(FreeLaneAddPolicy.seedApiKey(kilo))
        assertTrue(FreeLaneAddPolicy.laneSupported(kilo))
    }

    @Test
    fun bothLanesAreSupportedByTheExistingProviderModel() {
        assertTrue(FreeLaneAddPolicy.laneSupported(zen))
        assertTrue(FreeLaneAddPolicy.laneSupported(kilo))
    }

    @Test
    fun v1SuffixFollowsTheDirectoryBaseUrlConvention() {
        assertFalse(FreeLaneAddPolicy.appendV1Suffix(zen))
        assertTrue(FreeLaneAddPolicy.appendV1Suffix(kilo))
        assertEquals(zen.modelsUrl, zen.base.trimEnd('/') + "/models")
    }

    @Test
    fun ownInstanceRequiresReservedLabelAndLaneBase() {
        assertTrue(
            FreeLaneAddPolicy.isOwnInstance(
                "FreeLane - OpenCode Zen",
                "https://opencode.ai/zen/v1",
                zen,
            ),
        )
        // Trailing slash on the stored base is normalized.
        assertTrue(
            FreeLaneAddPolicy.isOwnInstance(
                "FreeLane - Kilo",
                "https://api.kilo.ai/api/gateway/",
                kilo,
            ),
        )
        // A user provider on the same host with their own label is NOT ours.
        assertFalse(
            FreeLaneAddPolicy.isOwnInstance(
                "My Zen",
                "https://opencode.ai/zen/v1",
                zen,
            ),
        )
        // Our label pointing elsewhere is not ours either.
        assertFalse(
            FreeLaneAddPolicy.isOwnInstance(
                "FreeLane - OpenCode Zen",
                "https://example.invalid/v1",
                zen,
            ),
        )
        // Cross-lane mismatch: Kilo label but Zen base.
        assertFalse(
            FreeLaneAddPolicy.isOwnInstance(
                "FreeLane - Kilo",
                zen.base,
                kilo,
            ),
        )
        assertFalse(FreeLaneAddPolicy.isOwnInstance(null, null, zen))
    }

    @Test
    fun sanitizeKeepsOrderDropsBlanksAndDuplicates() {
        val out = FreeLaneAddPolicy.sanitizeModelIds(
            listOf(" big-pickle ", "kilo-auto/free", "big-pickle", "", "   ", "a b"),
        )
        assertEquals(listOf("big-pickle", "kilo-auto/free"), out)
    }

    @Test
    fun sanitizeDropsOverlongIds() {
        val long = "m".repeat(257)
        assertEquals(emptyList<String>(), FreeLaneAddPolicy.sanitizeModelIds(listOf(long)))
        assertEquals(1, FreeLaneAddPolicy.sanitizeModelIds(listOf("m".repeat(256))).size)
    }

    @Test
    fun groupIsOnlyExtendableWhenEveryMemberIsOurs() {
        assertTrue(FreeLaneAddPolicy.groupEditableBy(listOf("inst-1/model-a", "inst-1/model-b"), "inst-1"))
        assertFalse(FreeLaneAddPolicy.groupEditableBy(listOf("inst-1/model-a", "other/model-b"), "inst-1"))
        assertFalse(FreeLaneAddPolicy.groupEditableBy(listOf("legacy-random-uuid"), "inst-1"))
        // An empty group holds nothing foreign.
        assertTrue(FreeLaneAddPolicy.groupEditableBy(emptyList(), "inst-1"))
        assertFalse(FreeLaneAddPolicy.groupEditableBy(emptyList(), ""))
    }
}
