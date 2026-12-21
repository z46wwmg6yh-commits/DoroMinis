package com.openminis.app.ui.chat

import com.openminis.app.agent.jobs.AgentCallback
import com.openminis.app.scheduled.ScheduledTaskMarker
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Calls production builders, not a port of their grouping/round algorithms.
 * Rail visibility (>=4 ticks), preferences, gestures and drawing remain UI checks.
 */
class ChatFloorRoundAcceptanceTest {
    private fun user(id: String, text: String = "prompt") =
        ChatMessage(id = id, role = "user", content = text)

    private fun assistant(id: String, text: String = "reply", streaming: Boolean = false) =
        ChatMessage(id = id, role = "assistant", content = text, isStreaming = streaming)

    private fun labels(messages: List<ChatMessage>) =
        buildFlatChatItems(messages).filterIsInstance<FlatChatItem.RoundLabel>()
            .map { it.messageId to it.round }

    private fun callback(id: String) = user(id, AgentCallback(
        kind = AgentCallback.Kind.FINISHED, jobId = "offline-job",
        childSessionId = null, title = "fixture", status = "done", body = "result",
    ).xml)

    private fun scheduled(id: String) = user(id, ScheduledTaskMarker(
        taskId = "offline-task", label = "fixture", nextFireAtMs = null, prompt = "scheduled prompt",
    ).xml)

    @Test fun `empty input produces no ticks`() {
        assertTrue(buildFloorRailTicks(emptyList()).isEmpty())
    }

    @Test fun `three and four actual message groups yield three and four ticks`() {
        // The builders must NOT drop the 3 ticks: the visibility threshold is
        // applied by ChatScreen, not by buildFloorRailTicks.
        val messages = listOf(user("u1"), assistant("a1"), user("u2"), assistant("a2"))
        val three = buildFloorRailTicks(buildFlatChatItems(messages.take(3)))
        val four = buildFloorRailTicks(buildFlatChatItems(messages))
        assertEquals(listOf("m:u1", "m:a1", "m:u2"), three.map { it.key })
        assertEquals(listOf("m:u1", "m:a1", "m:u2", "m:a2"), four.map { it.key })
        assertEquals(3, three.size)
        assertEquals(4, four.size)
    }

    @Test fun `chunks header and footer collapse into one group using last flat row`() {
        val flat = listOf(
            FlatChatItem.AssistantHeader("a1"),
            FlatChatItem.AssistantMarkdownBlock("a1", "text", "one", 0, false, false, "one\n\ntwo"),
            FlatChatItem.AssistantMarkdownBlock("a1", "text", "two", 1, true, false, "one\n\ntwo"),
            FlatChatItem.RoundLabel("a1", 1),
            FlatChatItem.AssistantHeader("a2"),
            FlatChatItem.AssistantText("a2", AssistantBlock(id = "t2", kind = "text", content = "next"), false, "next"),
        )
        assertEquals(listOf(FloorTick(2, "m:a1"), FloorTick(0, "m:a2")), buildFloorRailTicks(flat))
    }

    @Test fun `dedupe suffixes collapse but nonadjacent same id stays separate`() {
        val flat = listOf(
            FlatChatItem.AssistantHeader("a1"), FlatChatItem.RoundLabel("a1#2", 1),
            FlatChatItem.AssistantHeader("a2"), FlatChatItem.AssistantHeader("a1#3"),
        )
        assertEquals(listOf(FloorTick(2, "m:a1"), FloorTick(1, "m:a2"), FloorTick(0, "m:a1")),
            buildFloorRailTicks(flat))
    }

    @Test fun `real prompts advance rounds and only final adjacent assistant gets footer`() {
        val messages = listOf(user("u1"), assistant("a1"), assistant("a2"), user("u2"), assistant("a3"))
        assertEquals(listOf("a2" to 1, "a3" to 2), labels(messages))
    }

    @Test fun `scheduled fire advances round and callback does not`() {
        val messages = listOf(
            user("u1"), assistant("a1"), callback("cb1"), assistant("a2"),
            scheduled("s1"), assistant("a3"), callback("cb2"), assistant("a4"),
            user("u2"), assistant("a5"),
        )
        val flat = buildFlatChatItems(messages)
        // Verify fixture envelopes actually enter the production card paths.
        assertEquals(1, flat.filterIsInstance<FlatChatItem.ScheduledTaskCardItem>().size)
        assertEquals(2, flat.filterIsInstance<FlatChatItem.AgentCallbackCard>().size)
        assertEquals(listOf("a1" to 1, "a2" to 1, "a3" to 2, "a4" to 2, "a5" to 3), labels(messages))
    }

    @Test fun `scheduled fire without human prompt starts first round`() {
        assertEquals(listOf("a1" to 1, "a2" to 2),
            labels(listOf(scheduled("s1"), assistant("a1"), scheduled("s2"), assistant("a2"))))
    }

    @Test fun `streaming final assistant suppresses both its footer and preceding footer`() {
        val messages = listOf(user("u1"), assistant("a1"), assistant("a2", streaming = true))
        assertTrue(labels(messages).isEmpty())
        assertEquals(listOf("a2" to 1), labels(messages.dropLast(1) + assistant("a2")))
    }

    @Test fun `empty final assistant suppresses preceding footer too`() {
        assertTrue(labels(listOf(user("u1"), assistant("a1"), assistant("a2", text = ""))).isEmpty())
        assertTrue(labels(listOf(user("u1"), assistant("a1", text = ""))).isEmpty())
    }

    @Test fun `nonempty text block qualifies while thinking only and empty text do not`() {
        fun withBlock(kind: String, text: String, streaming: Boolean = false) = ChatMessage(
            id = "a1", role = "assistant", content = "", isStreaming = streaming,
            toolBlocks = listOf(AssistantBlock(id = "b1", kind = kind, content = text)),
        )
        assertEquals(listOf("a1" to 1), labels(listOf(user("u1"), withBlock("text", "answer"))))
        assertTrue(labels(listOf(user("u1"), withBlock("text", ""))).isEmpty())
        assertTrue(labels(listOf(user("u1"), withBlock("thinking", "reasoning"))).isEmpty())
        assertTrue(labels(listOf(user("u1"), withBlock("text", "answer", streaming = true))).isEmpty())
    }

    @Test fun `suffix builder retains full history round numbering`() {
        val messages = listOf(user("u1"), assistant("a1"), scheduled("s1"), assistant("a2"),
            callback("cb1"), assistant("a3"), user("u2"), assistant("a4"))
        val full = buildFlatChatItems(messages)
        val suffix = buildFlatChatItems(messages, fromIndex = 4)
        assertEquals(listOf("a3" to 2, "a4" to 3),
            suffix.filterIsInstance<FlatChatItem.RoundLabel>().map { it.messageId to it.round })
        assertEquals(full.filterIsInstance<FlatChatItem.RoundLabel>().takeLast(2),
            suffix.filterIsInstance<FlatChatItem.RoundLabel>())
        assertFalse(suffix.isEmpty())
    }
}
