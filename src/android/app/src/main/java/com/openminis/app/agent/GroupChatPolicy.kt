package com.openminis.app.agent

import org.json.JSONArray
import org.json.JSONObject
import kotlin.random.Random

/**
 * [Doro fusion / Ultra AI group chat] Pure local policy for the AI group chat
 * settings page.
 *
 * ## What this is
 *
 * A stored configuration (default OFF), a real member list taken from the host
 * sub agent roster, a turn order strategy and an **explicit initiation gate**.
 * Everything here is pure JVM: no Android, no I/O, no model call, no session,
 * no message dispatch.
 *
 * ## What this is NOT
 *
 * **Execution is not wired.** Nothing in this file (or in the settings page that
 * renders it) creates a chat session, sends a prompt to any member, calls a
 * model or spends tokens. The settings page can only save the configuration and
 * run the gate / render a local plan preview for the members the user ticked.
 * The group chat is therefore NOT available as a feature yet: this is the
 * local settings + gate slice only.
 *
 * ## Rules
 *  - [Config.enabled] defaults to false and nothing turns it on by itself.
 *  - [MIN_MEMBERS] (2) real roster members are required before the gate opens;
 *    an empty or single member selection stays blocked. Unknown ids block too.
 *  - The plan is deterministic: the same configuration and seed always produce
 *    the same speaker order, so a preview can be reproduced and unit-tested.
 */
object GroupChatPolicy {

    const val FORMAT_VERSION = 1

    const val MIN_MEMBERS = 2
    const val MAX_MEMBERS = 6

    const val MIN_ROUNDS = 1
    const val MAX_ROUNDS = 12

    const val MIN_SEED = 0L
    const val MAX_SEED = 9_999_999_999L
    const val DEFAULT_SEED = 1L
    const val DEFAULT_ROUNDS = 2

    const val MAX_MEMBER_ID_LEN = 96

    /** Hard ceiling on the generated preview (6 members x 12 rounds). */
    const val MAX_PLAN_TURNS = MAX_MEMBERS * MAX_ROUNDS

    /**
     * Turn order strategies. All three only order who would speak in a round;
     * none of them starts anything.
     */
    enum class TurnStrategy(val wire: String) {
        /** Same member order every round. */
        SEQUENTIAL("sequential"),

        /** Round N starts one member later than round N-1 (round robin start). */
        ROTATE("rotate"),

        /** Each round shuffles the member order with a seed derived from [Config.seed]. */
        RANDOM_ORDER("random_order"),
        ;

        companion object {
            fun fromWire(raw: String?): TurnStrategy? =
                entries.firstOrNull { it.wire == raw?.trim()?.lowercase() }
        }
    }

    data class Config(
        val enabled: Boolean = false,
        val memberIds: List<String> = emptyList(),
        val strategy: TurnStrategy = TurnStrategy.SEQUENTIAL,
        val rounds: Int = DEFAULT_ROUNDS,
        val seed: Long = DEFAULT_SEED,
    )

    /** One scheduled speaker slot in the local preview. Round and position are 1-based. */
    data class SpeakerTurn(val round: Int, val position: Int, val memberId: String)

    /** Why the initiation gate is closed. Codes only; the UI maps them to strings. */
    enum class Blocker {
        /** The feature switch is off (the default). */
        DISABLED,

        /** Fewer than [MIN_MEMBERS] usable members. */
        TOO_FEW_MEMBERS,

        /** More than [MAX_MEMBERS] distinct members configured. */
        TOO_MANY_MEMBERS,

        /** At least one configured id is not in the current sub agent roster. */
        UNKNOWN_MEMBER,

        /** Rounds outside [MIN_ROUNDS]..[MAX_ROUNDS]. */
        BAD_ROUNDS,
    }

    data class Gate(
        val ok: Boolean,
        val blockers: List<Blocker>,
        val members: List<String>,
    )

    /** Distinct, trimmed, non-empty ids in input order, without the member cap. */
    fun distinctIds(raw: Collection<String>?): List<String> {
        if (raw == null) return emptyList()
        val out = LinkedHashSet<String>()
        for (item in raw) {
            val id = item.trim()
            if (id.isEmpty() || id.length > MAX_MEMBER_ID_LEN) continue
            out.add(id)
        }
        return out.toList()
    }

    /**
     * Normalises a member selection: trim, drop blanks and over-long ids, drop
     * duplicates (first occurrence wins) and cap at [MAX_MEMBERS]. Does NOT
     * check the roster — [gate] reports unknown ids instead of hiding them.
     */
    fun sanitizeMembers(raw: Collection<String>?): List<String> =
        distinctIds(raw).take(MAX_MEMBERS)

    /** Parse a typed round count. Null = not a number or outside the allowed range. */
    fun parseRounds(raw: String?): Int? {
        val n = raw?.trim()?.toIntOrNull() ?: return null
        return if (n in MIN_ROUNDS..MAX_ROUNDS) n else null
    }

    /** Parse a typed seed. Null = not a number or outside [MIN_SEED]..[MAX_SEED]. */
    fun parseSeed(raw: String?): Long? {
        val n = raw?.trim()?.toLongOrNull() ?: return null
        return if (n in MIN_SEED..MAX_SEED) n else null
    }

    fun normalize(config: Config): Config = Config(
        enabled = config.enabled,
        memberIds = sanitizeMembers(config.memberIds),
        strategy = config.strategy,
        rounds = config.rounds.coerceIn(MIN_ROUNDS, MAX_ROUNDS),
        seed = config.seed.coerceIn(MIN_SEED, MAX_SEED),
    )

    fun encode(config: Config): String {
        val c = normalize(config)
        return JSONObject()
            .put("v", FORMAT_VERSION)
            .put("enabled", c.enabled)
            .put("strategy", c.strategy.wire)
            .put("rounds", c.rounds)
            .put("seed", c.seed)
            .put("members", JSONArray(c.memberIds))
            .toString()
    }

    /**
     * Decode a stored configuration. Returns null for anything that is not a
     * well-formed record of [FORMAT_VERSION]: bad JSON, wrong version, bad
     * strategy wire, rounds out of range, seed out of range. A bad record is
     * dropped, never repaired; the caller falls back to the default (OFF)
     * configuration.
     */
    fun decode(raw: String?): Config? {
        if (raw.isNullOrBlank()) return null
        val o = runCatching { JSONObject(raw) }.getOrNull() ?: return null
        if (o.optInt("v", 0) != FORMAT_VERSION) return null
        val strategy = TurnStrategy.fromWire(o.optString("strategy")) ?: return null
        val rounds = o.opt("rounds")?.toString()?.let { parseRounds(it) } ?: return null
        val seed = o.optLong("seed", Long.MIN_VALUE).takeIf { it in MIN_SEED..MAX_SEED } ?: return null
        val arr = o.optJSONArray("members") ?: JSONArray()
        val members = (0 until arr.length()).map { arr.optString(it) }
        return Config(
            enabled = o.optBoolean("enabled", false),
            memberIds = sanitizeMembers(members),
            strategy = strategy,
            rounds = rounds,
            seed = seed,
        )
    }

    /**
     * The explicit initiation gate. Pure and deterministic.
     *
     * [knownMemberIds] is the real sub agent roster (definition ids). A gate
     * that is not [Gate.ok] must not start anything; [plan] returns an empty
     * list in that case.
     */
    fun gate(config: Config, knownMemberIds: Collection<String>): Gate {
        val known = knownMemberIds.map { it.trim() }.filter { it.isNotEmpty() }.toSet()
        val configured = distinctIds(config.memberIds)
        val members = configured.take(MAX_MEMBERS)
        val blockers = ArrayList<Blocker>()
        if (!config.enabled) blockers.add(Blocker.DISABLED)
        if (config.rounds !in MIN_ROUNDS..MAX_ROUNDS) blockers.add(Blocker.BAD_ROUNDS)
        if (configured.size > MAX_MEMBERS) blockers.add(Blocker.TOO_MANY_MEMBERS)
        if (members.size < MIN_MEMBERS) blockers.add(Blocker.TOO_FEW_MEMBERS)
        if (members.any { it !in known }) blockers.add(Blocker.UNKNOWN_MEMBER)
        return Gate(ok = blockers.isEmpty(), blockers = blockers.toList(), members = members)
    }

    /**
     * Local preview of the speaker order, or an empty list when [gate] is not
     * ok. Deterministic for a given configuration: [TurnStrategy.RANDOM_ORDER]
     * seeds a fresh [Random] per round from `seed + round`.
     */
    fun plan(config: Config, knownMemberIds: Collection<String>): List<SpeakerTurn> {
        val g = gate(config, knownMemberIds)
        if (!g.ok) return emptyList()
        val members = g.members
        val rounds = config.rounds.coerceIn(MIN_ROUNDS, MAX_ROUNDS)
        val out = ArrayList<SpeakerTurn>()
        for (round in 1..rounds) {
            val order: List<String> = when (config.strategy) {
                TurnStrategy.SEQUENTIAL -> members
                TurnStrategy.ROTATE -> {
                    val shift = (round - 1) % members.size
                    members.drop(shift) + members.take(shift)
                }
                TurnStrategy.RANDOM_ORDER -> members.shuffled(Random(config.seed + round))
            }
            order.forEachIndexed { index, id ->
                out.add(SpeakerTurn(round = round, position = index + 1, memberId = id))
            }
            if (out.size >= MAX_PLAN_TURNS) break
        }
        return out.take(MAX_PLAN_TURNS)
    }
}
