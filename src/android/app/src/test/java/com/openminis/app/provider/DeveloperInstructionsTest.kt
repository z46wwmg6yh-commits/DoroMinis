package com.openminis.app.provider

import com.openminis.app.provider.openai.DeveloperInstructions
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** [FIX-261119-30] Pure rules for moving the system prompt into input[0]. */
class DeveloperInstructionsTest {

    @Test
    fun appliesToGpt62AndNewerOnly() {
        for (id in listOf(
            "gpt-6.2-astra", "gpt-6.2-sol", "gpt-6-2-sol", "openai/gpt-6.2-astra",
            "gpt-6.3-astra", "gpt-6-3-astra", "gpt-7", "gpt-7.1-astra", "gpt-10",
        )) assertTrue(id, DeveloperInstructions.appliesTo(id))
        for (id in listOf("gpt-6.1-sol", "gpt-6-astra", "gpt-6-sol", "gpt-5.6-sol", "gpt-5.4", "claude-opus-5-5")) {
            assertFalse(id, DeveloperInstructions.appliesTo(id))
        }
    }

    @Test
    fun movesInstructionsToTheFrontAsADeveloperMessage() {
        val body = JSONObject().put("instructions", "SYS").put(
            "input",
            JSONArray().put(JSONObject().put("role", "user").put("content", "hi")),
        )
        assertTrue(DeveloperInstructions.moveToInput(body))
        assertEquals("", body.optString("instructions"))
        val input = body.getJSONArray("input")
        assertEquals(2, input.length())
        val first = input.getJSONObject(0)
        assertEquals("developer", first.getString("role"))
        assertEquals("message", first.getString("type"))
        assertEquals("SYS", first.getJSONArray("content").getJSONObject(0).getString("text"))
        assertEquals("user", input.getJSONObject(1).getString("role"))
        // Running it again is a no-op: instructions is empty now, so nothing moves.
        assertFalse(DeveloperInstructions.moveToInput(body))
        assertEquals(2, body.getJSONArray("input").length())
    }

    @Test
    fun noInstructionsLeavesTheBodyAlone() {
        val body = JSONObject().put("input", JSONArray())
        assertFalse(DeveloperInstructions.moveToInput(body))
        assertEquals(0, body.getJSONArray("input").length())
    }

    @Test
    fun rejectionNeeds400Or422AndAPointerAtTheDeveloperMessage() {
        assertTrue(DeveloperInstructions.isRejection(400, "Invalid role 'developer'"))
        assertTrue(DeveloperInstructions.isRejection(422, "instructions: unknown field"))
        assertTrue(DeveloperInstructions.isRejection(400, "input[0] is invalid"))
        assertFalse(DeveloperInstructions.isRejection(400, "context_length exceeded"))
        assertFalse(DeveloperInstructions.isRejection(400, "tool call invalid"))
        assertFalse(DeveloperInstructions.isRejection(500, "developer role"))
    }
}
