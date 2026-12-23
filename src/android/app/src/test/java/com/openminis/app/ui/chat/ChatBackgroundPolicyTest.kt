package com.openminis.app.ui.chat

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Pure arithmetic/name-policy checks; no user image, URI, preference or device. */
class ChatBackgroundPolicyTest {
    @Test fun onlyOwnedUuidNamesAreAccepted() {
        val owned = "wallpaper-12345678-abcd-4321-abcd-1234567890ab.jpg"
        assertTrue(ChatBackgroundPolicy.validName(owned))
        listOf("../$owned", "/$owned", "wallpaper---.jpg", "wallpaper-secret.jpg",
            "wallpaper-12345678-abcd-4321-abcd-1234567890ab.jpg.tmp", "photo.jpg", "").forEach {
            assertFalse(it, ChatBackgroundPolicy.validName(it))
        }
    }

    @Test fun dimIsFiniteAndClamped() {
        assertEquals(0f, ChatBackgroundPolicy.dim(-1f), 0f)
        assertEquals(1f, ChatBackgroundPolicy.dim(2f), 0f)
        assertEquals(0.35f, ChatBackgroundPolicy.dim(0.35f), 0f)
        assertEquals(ChatBackgroundPolicy.DEFAULT_DIM, ChatBackgroundPolicy.dim(Float.NaN), 0f)
        assertEquals(ChatBackgroundPolicy.DEFAULT_DIM, ChatBackgroundPolicy.dim(Float.POSITIVE_INFINITY), 0f)
    }

    @Test fun messageOpacityIsFiniteAndClamped() {
        assertEquals(0f, ChatBackgroundPolicy.messageOpacity(-1f), 0f)
        assertEquals(1f, ChatBackgroundPolicy.messageOpacity(2f), 0f)
        assertEquals(ChatBackgroundPolicy.DEFAULT_MESSAGE_OPACITY,
            ChatBackgroundPolicy.messageOpacity(Float.NEGATIVE_INFINITY), 0f)
        assertEquals(ChatBackgroundPolicy.DEFAULT_MESSAGE_OPACITY,
            ChatBackgroundPolicy.messageOpacity(Float.NaN), 0f)
    }

    @Test fun decodeUsesHostSamplingCeiling() {
        assertEquals(1, ChatBackgroundPolicy.sampleSize(100, 200))
        assertEquals(1, ChatBackgroundPolicy.sampleSize(2048, 2048))
        assertEquals(2, ChatBackgroundPolicy.sampleSize(4096, 2048))
        assertEquals(64, ChatBackgroundPolicy.sampleSize(100000, 1000))
        assertEquals(64, ChatBackgroundPolicy.sampleSize(1000, 100000))
    }

    @Test fun adaptiveViewportIsOptIn() {
        assertFalse(ChatBackgroundPolicy.DEFAULT_RESIZE_WITH_INPUT)
        assertEquals(20L * 1024 * 1024, ChatBackgroundPolicy.MAX_BYTES)
        assertEquals(2048, ChatBackgroundPolicy.MAX_EDGE)
    }
}
