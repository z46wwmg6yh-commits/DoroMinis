package com.openminis.app.agent

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * [Doro fusion / Ultra AI group chat] Pure JVM tests — DECLARED ONLY, not run
 * this round.
 *
 * They pin the local settings slice: OFF by default, encode / decode with bad
 * records dropped, member sanitation, the explicit initiation gate (two real
 * roster members, known ids, round range) and the deterministic speaker plan.
 */
class GroupChatPolicyTest {

    private val roster = listOf("builtin", "scout", "writer", "coder", "planner", "reviewer", "extra")

    @Test
    fun defaultConfigIsOffAndGateBlocks() {
        val config = GroupChatPolicy.Config()
        assertFalse(config.enabled)
        assertTrue(config.memberIds.isEmpty())
        assertEquals(GroupChatPolicy.TurnStrategy.SEQUENTIAL, config.strategy)
        assertEquals(GroupChatPolicy.DEFAULT_ROUNDS, config.rounds)
        assertEquals(GroupChatPolicy.DEFAULT_SEED, config.seed)

        val gate = GroupChatPolicy.gate(config, roster)
        assertFalse(gate.ok)
        assertTrue(gate.blockers.contains(GroupChatPolicy.Blocker.DISABLED))
        assertTrue(gate.blockers.contains(GroupChatPolicy.Blocker.TOO_FEW_MEMBERS))
        assertTrue(GroupChatPolicy.plan(config, roster).isEmpty())
    }

    @Test
    fun encodeDecodeRoundTrip() {
        val config = GroupChatPolicy.Config(
            enabled = true,
            memberIds = listOf("scout", "coder"),
            strategy = GroupChatPolicy.TurnStrategy.ROTATE,
            rounds = 4,
            seed = 7L,
        )
        val decoded = GroupChatPolicy.decode(GroupChatPolicy.encode(config))
        assertEquals(config, decoded)
    }

    @Test
    fun decodeDropsBadRecords() {
        assertNull(GroupChatPolicy.decode(null))
        assertNull(GroupChatPolicy.decode(""))
        assertNull(GroupChatPolicy.decode("not json"))
        assertNull(GroupChatPolicy.decode("{\"v\":2,\"strategy\":\"sequential\",\"rounds\":2,\"seed\":1,\"members\":[]}"))
        assertNull(GroupChatPolicy.decode("{\"v\":1,\"strategy\":\"nope\",\"rounds\":2,\"seed\":1,\"members\":[]}"))
        assertNull(GroupChatPolicy.decode("{\"v\":1,\"strategy\":\"sequential\",\"rounds\":0,\"seed\":1,\"members\":[]}"))
        assertNull(GroupChatPolicy.decode("{\"v\":1,\"strategy\":\"sequential\",\"rounds\":13,\"seed\":1,\"members\":[]}"))
        assertNull(GroupChatPolicy.decode("{\"v\":1,\"strategy\":\"sequential\",\"rounds\":2,\"seed\":-1,\"members\":[]}"))
        val ok = GroupChatPolicy.decode(
            "{\"v\":1,\"enabled\":false,\"strategy\":\"random_order\",\"rounds\":1,\"seed\":0,\"members\":[\"scout\",\"scout\"]}",
        )
        assertNotNull(ok)
        val decodedOk = ok!!
        assertEquals(listOf("scout"), decodedOk.memberIds)
        assertEquals(GroupChatPolicy.TurnStrategy.RANDOM_ORDER, decodedOk.strategy)
        assertFalse(decodedOk.enabled)
    }

    @Test
    fun sanitizeMembersTrimsDedupesAndCaps() {
        val raw = listOf(" scout ", "scout", "", "   ", "coder", "writer", "a", "b", "c", "d")
        val cleaned = GroupChatPolicy.sanitizeMembers(raw)
        assertEquals(listOf("scout", "coder", "writer", "a", "b", "c"), cleaned)
        assertEquals(GroupChatPolicy.MAX_MEMBERS, cleaned.size)
        assertEquals(emptyList<String>(), GroupChatPolicy.sanitizeMembers(null))
        val tooLong = "x".repeat(GroupChatPolicy.MAX_MEMBER_ID_LEN + 1)
        assertEquals(emptyList<String>(), GroupChatPolicy.sanitizeMembers(listOf(tooLong)))
    }

    @Test
    fun parseRoundsAndSeedBoundaries() {
        assertEquals(1, GroupChatPolicy.parseRounds("1"))
        assertEquals(12, GroupChatPolicy.parseRounds(" 12 "))
        assertNull(GroupChatPolicy.parseRounds("0"))
        assertNull(GroupChatPolicy.parseRounds("13"))
        assertNull(GroupChatPolicy.parseRounds("abc"))
        assertNull(GroupChatPolicy.parseRounds(null))

        assertEquals(0L, GroupChatPolicy.parseSeed("0"))
        assertEquals(9_999_999_999L, GroupChatPolicy.parseSeed("9999999999"))
        assertNull(GroupChatPolicy.parseSeed("-1"))
        assertNull(GroupChatPolicy.parseSeed("10000000000"))
        assertNull(GroupChatPolicy.parseSeed("x"))
        assertNull(GroupChatPolicy.parseSeed(null))
    }

    @Test
    fun gateNeedsTwoKnownMembers() {
        val one = GroupChatPolicy.Config(enabled = true, memberIds = listOf("scout"))
        val oneGate = GroupChatPolicy.gate(one, roster)
        assertFalse(oneGate.ok)
        assertEquals(listOf(GroupChatPolicy.Blocker.TOO_FEW_MEMBERS), oneGate.blockers)

        val unknown = GroupChatPolicy.Config(enabled = true, memberIds = listOf("scout", "ghost"))
        val unknownGate = GroupChatPolicy.gate(unknown, roster)
        assertFalse(unknownGate.ok)
        assertTrue(unknownGate.blockers.contains(GroupChatPolicy.Blocker.UNKNOWN_MEMBER))
        assertTrue(GroupChatPolicy.plan(unknown, roster).isEmpty())

        val tooMany = GroupChatPolicy.Config(
            enabled = true,
            memberIds = listOf("builtin", "scout", "writer", "coder", "planner", "reviewer", "extra"),
        )
        val tooManyGate = GroupChatPolicy.gate(tooMany, roster)
        assertFalse(tooManyGate.ok)
        assertTrue(tooManyGate.blockers.contains(GroupChatPolicy.Blocker.TOO_MANY_MEMBERS))
        assertEquals(GroupChatPolicy.MAX_MEMBERS, tooManyGate.members.size)

        val badRounds = GroupChatPolicy.Config(
            enabled = true,
            memberIds = listOf("scout", "coder"),
            rounds = 99,
        )
        val badRoundsGate = GroupChatPolicy.gate(badRounds, roster)
        assertFalse(badRoundsGate.ok)
        assertTrue(badRoundsGate.blockers.contains(GroupChatPolicy.Blocker.BAD_ROUNDS))
    }

    @Test
    fun gateOpensForTwoKnownMembers() {
        val config = GroupChatPolicy.Config(enabled = true, memberIds = listOf("scout", "coder"))
        val gate = GroupChatPolicy.gate(config, roster)
        assertTrue(gate.ok)
        assertTrue(gate.blockers.isEmpty())
        assertEquals(listOf("scout", "coder"), gate.members)
    }

    @Test
    fun sequentialPlanRepeatsTheSameOrder() {
        val config = GroupChatPolicy.Config(
            enabled = true,
            memberIds = listOf("scout", "coder", "writer"),
            strategy = GroupChatPolicy.TurnStrategy.SEQUENTIAL,
            rounds = 2,
        )
        val plan = GroupChatPolicy.plan(config, roster)
        assertEquals(6, plan.size)
        assertEquals(listOf("scout", "coder", "writer", "scout", "coder", "writer"), plan.map { it.memberId })
        assertEquals(listOf(1, 1, 1, 2, 2, 2), plan.map { it.round })
        assertEquals(listOf(1, 2, 3, 1, 2, 3), plan.map { it.position })
    }

    @Test
    fun rotatePlanShiftsTheStartEachRound() {
        val config = GroupChatPolicy.Config(
            enabled = true,
            memberIds = listOf("scout", "coder", "writer"),
            strategy = GroupChatPolicy.TurnStrategy.ROTATE,
            rounds = 3,
        )
        val plan = GroupChatPolicy.plan(config, roster)
        assertEquals(
            listOf("scout", "coder", "writer", "coder", "writer", "scout", "writer", "scout", "coder"),
            plan.map { it.memberId },
        )
    }

    @Test
    fun randomOrderIsDeterministicAndBounded() {
        val config = GroupChatPolicy.Config(
            enabled = true,
            memberIds = listOf("builtin", "scout", "writer", "coder", "planner", "reviewer"),
            strategy = GroupChatPolicy.TurnStrategy.RANDOM_ORDER,
            rounds = 12,
            seed = 12345L,
        )
        val first = GroupChatPolicy.plan(config, roster)
        val second = GroupChatPolicy.plan(config, roster)
        assertEquals(first, second)
        assertEquals(GroupChatPolicy.MAX_PLAN_TURNS, first.size)
        for (round in 1..12) {
            val ids = first.filter { it.round == round }.map { it.memberId }
            assertEquals(config.memberIds.toSet(), ids.toSet())
            assertEquals(config.memberIds.size, ids.size)
        }
    }
}
