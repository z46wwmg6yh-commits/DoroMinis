package com.openminis.app.provider.freelane

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Pure tests for the probe-result classification shown on the directory page. */
class FreeLaneHealthPolicyTest {

    @Test
    fun classificationFollowsTheHttpCode() {
        assertEquals("unreachable", FreeLaneHealthPolicy.classify(ok = false, code = 0))
        assertEquals("limited", FreeLaneHealthPolicy.classify(ok = false, code = 429))
        assertEquals("limited", FreeLaneHealthPolicy.classify(ok = true, code = 429))
        assertEquals("refused", FreeLaneHealthPolicy.classify(ok = false, code = 401))
        assertEquals("refused", FreeLaneHealthPolicy.classify(ok = false, code = 403))
        assertEquals("ok", FreeLaneHealthPolicy.classify(ok = true, code = 200))
        assertEquals("ok", FreeLaneHealthPolicy.classify(ok = true, code = 405))
        assertEquals("unreachable", FreeLaneHealthPolicy.classify(ok = false, code = 500))
    }

    @Test
    fun adviceDependsOnStatusAndWhetherAnyModelIsListed() {
        assertEquals("none", FreeLaneHealthPolicy.advice("ok", 2))
        assertEquals("none", FreeLaneHealthPolicy.advice("limited", 0))
        assertEquals("wait", FreeLaneHealthPolicy.advice("limited", 1))
        assertEquals("key", FreeLaneHealthPolicy.advice("refused", 3))
        assertEquals("try_other", FreeLaneHealthPolicy.advice("unreachable", 1))
    }

    @Test
    fun onlyLimitedAndRefusedBlockAdding() {
        assertTrue(FreeLaneHealthPolicy.blocksAdd("limited"))
        assertTrue(FreeLaneHealthPolicy.blocksAdd("refused"))
        assertFalse(FreeLaneHealthPolicy.blocksAdd("ok"))
        assertFalse(FreeLaneHealthPolicy.blocksAdd("unreachable"))
        assertFalse(FreeLaneHealthPolicy.blocksAdd("unknown"))
    }
}
