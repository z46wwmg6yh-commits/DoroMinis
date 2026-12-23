package com.openminis.app.skillrecord

import org.json.JSONArray
import org.json.JSONObject

/**
 * [Doro fusion / Ultra skill recording] Pure local policy for the native skill
 * recording / replay foundation.
 *
 * ## What this is
 *
 * The policy half only: an OFF-by-default switch, a per-app allowlist (the
 * foreground package must be on it), a step allowlist (five benign input kinds
 * only — no shell, no network, no clipboard, no arbitrary command) and bounded
 * step count / timeout. Every decision is a pure function of the stored policy
 * plus the foreground package the caller observed, so it can be unit-tested.
 *
 * ## What this is NOT
 *
 * **No recording and no replay is implemented or executed here.** Nothing in
 * this file (or in the settings section that renders it) captures a screen,
 * reads UI nodes into a stored script, injects a tap or replays a step. The
 * settings page only reads the existing accessibility service for the current
 * foreground package name, read-only, when the user taps the check row.
 *
 * This gate is a separate, additional policy: it does not replace
 * [com.openminis.app.accessibility.A11yAppPolicy] (the per-app read/tap
 * allowlist) nor the UiSafetyGuard pacing / loop protection, and it never
 * loosens either of them.
 *
 * ## Defaults
 *  - [Policy.enabled] is false; [Policy.packages] is empty.
 *  - Disabled OR empty allowlist OR unknown foreground package all block.
 *  - The allowlist regex is duplicated from [A11yAppPolicy] on purpose so this
 *    policy stays pure JVM; it accepts dotted package names only.
 */
object SkillRecordingPolicy {

    const val FORMAT_VERSION = 1

    const val MIN_STEPS = 1
    const val MAX_STEPS = 40
    const val MAX_PACKAGES = 50

    const val MAX_LABEL_CHARS = 80
    const val MAX_TEXT_CHARS = 200

    const val MIN_TIMEOUT_MS = 500
    const val MAX_TIMEOUT_MS = 15000
    const val DEFAULT_TIMEOUT_MS = 5000

    /** Same shape as A11yAppPolicy's package regex: letters/digits/underscore segments, at least one dot. */
    private val PACKAGE_RE = Regex("^[A-Za-z0-9_]+(\\.[A-Za-z0-9_]+)+$")

    /** The only step kinds a recording could ever hold. All benign, all bounded. */
    enum class StepKind(val wire: String) {
        TAP("tap"),
        INPUT("input"),
        SCROLL("scroll"),
        WAIT("wait"),
        BACK("back"),
        ;

        companion object {
            fun fromWire(raw: String?): StepKind? =
                entries.firstOrNull { it.wire == raw?.trim()?.lowercase() }
        }
    }

    data class Step(
        val kind: StepKind,
        val label: String = "",
        val text: String = "",
        val timeoutMs: Int = DEFAULT_TIMEOUT_MS,
    )

    data class Policy(
        val enabled: Boolean = false,
        val packages: Set<String> = emptySet(),
        val maxSteps: Int = MAX_STEPS,
        val stepTimeoutMs: Int = DEFAULT_TIMEOUT_MS,
    )

    /** Why a recording / replay decision is blocked. Codes only; the UI maps them to strings. */
    enum class Blocker {
        DISABLED,
        EMPTY_ALLOWLIST,
        NO_FOREGROUND_PACKAGE,
        PACKAGE_NOT_ALLOWED,
        NO_STEPS,
        STEP_LIMIT,
    }

    data class Decision(
        val allowed: Boolean,
        val blockers: List<Blocker>,
        val foregroundPackage: String?,
    )

    fun isAllowedPackage(raw: String?): Boolean {
        val pkg = raw?.trim()?.lowercase().orEmpty()
        return pkg.isNotEmpty() && PACKAGE_RE.matches(pkg)
    }

    /** Lowercase, deduplicate, drop invalid names, cap at [MAX_PACKAGES]. */
    fun sanitizePackages(raw: Collection<String>?): Set<String> {
        if (raw == null) return emptySet()
        val out = LinkedHashSet<String>()
        for (item in raw) {
            for (part in item.split(',', '\n', '\r', ';', ' ')) {
                val pkg = part.trim().lowercase()
                if (pkg.isEmpty()) continue
                if (!PACKAGE_RE.matches(pkg)) continue
                out.add(pkg)
                if (out.size >= MAX_PACKAGES) return out
            }
        }
        return out
    }

    /** Clamp numeric fields into range and clean the allowlist. */
    fun normalize(policy: Policy): Policy = Policy(
        enabled = policy.enabled,
        packages = sanitizePackages(policy.packages),
        maxSteps = policy.maxSteps.coerceIn(MIN_STEPS, MAX_STEPS),
        stepTimeoutMs = policy.stepTimeoutMs.coerceIn(MIN_TIMEOUT_MS, MAX_TIMEOUT_MS),
    )

    fun encode(policy: Policy): String {
        val p = normalize(policy)
        return JSONObject()
            .put("v", FORMAT_VERSION)
            .put("enabled", p.enabled)
            .put("max_steps", p.maxSteps)
            .put("step_timeout_ms", p.stepTimeoutMs)
            .put("packages", JSONArray(p.packages.sorted()))
            .toString()
    }

    /**
     * Decode a stored policy. Null for anything that is not a well-formed
     * record of [FORMAT_VERSION], including an out-of-range step cap or
     * timeout. A bad record is dropped, not repaired; the caller falls back to
     * [Policy] (OFF, empty allowlist).
     */
    fun decode(raw: String?): Policy? {
        if (raw.isNullOrBlank()) return null
        val o = runCatching { JSONObject(raw) }.getOrNull() ?: return null
        if (o.optInt("v", 0) != FORMAT_VERSION) return null
        val maxSteps = o.optInt("max_steps", -1)
        val timeout = o.optInt("step_timeout_ms", -1)
        if (maxSteps !in MIN_STEPS..MAX_STEPS) return null
        if (timeout !in MIN_TIMEOUT_MS..MAX_TIMEOUT_MS) return null
        val arr = o.optJSONArray("packages") ?: JSONArray()
        val list = (0 until arr.length()).map { arr.optString(it) }
        return Policy(
            enabled = o.optBoolean("enabled", false),
            packages = sanitizePackages(list),
            maxSteps = maxSteps,
            stepTimeoutMs = timeout,
        )
    }

    /**
     * Normalise a step list: trim label / text to their bounds, clamp each
     * timeout and cap the count at [MAX_STEPS]. Kinds are already restricted
     * to [StepKind] by the type, so nothing arbitrary can slip in.
     */
    fun sanitizeSteps(steps: Collection<Step>?): List<Step> {
        if (steps == null) return emptyList()
        val out = ArrayList<Step>()
        for (s in steps) {
            out.add(
                Step(
                    kind = s.kind,
                    label = s.label.trim().take(MAX_LABEL_CHARS),
                    text = s.text.take(MAX_TEXT_CHARS),
                    timeoutMs = s.timeoutMs.coerceIn(MIN_TIMEOUT_MS, MAX_TIMEOUT_MS),
                ),
            )
            if (out.size >= MAX_STEPS) break
        }
        return out
    }

    private fun lifecycleBlockers(p: Policy, pkg: String?): List<Blocker> {
        val blockers = ArrayList<Blocker>()
        if (!p.enabled) blockers.add(Blocker.DISABLED)
        if (p.packages.isEmpty()) blockers.add(Blocker.EMPTY_ALLOWLIST)
        if (pkg.isNullOrEmpty()) blockers.add(Blocker.NO_FOREGROUND_PACKAGE)
        else if (pkg !in p.packages) blockers.add(Blocker.PACKAGE_NOT_ALLOWED)
        return blockers
    }

    private fun normalizePkg(foregroundPackage: String?): String? =
        foregroundPackage?.trim()?.lowercase()?.takeIf { it.isNotEmpty() }

    /** Could a recording start against this foreground package? */
    fun canRecord(policy: Policy, foregroundPackage: String?): Decision {
        val p = normalize(policy)
        val pkg = normalizePkg(foregroundPackage)
        val blockers = lifecycleBlockers(p, pkg)
        return Decision(blockers.isEmpty(), blockers, pkg)
    }

    /** Could this many captured steps be replayed against this foreground package? */
    fun canReplay(policy: Policy, foregroundPackage: String?, stepCount: Int): Decision {
        val p = normalize(policy)
        val pkg = normalizePkg(foregroundPackage)
        val blockers = lifecycleBlockers(p, pkg).toMutableList()
        if (stepCount < MIN_STEPS) blockers.add(Blocker.NO_STEPS)
        if (stepCount > p.maxSteps) blockers.add(Blocker.STEP_LIMIT)
        return Decision(blockers.isEmpty(), blockers, pkg)
    }

    /** Whether one more step would still fit under the policy's step cap. */
    fun canAddStep(policy: Policy, currentStepCount: Int): Boolean =
        currentStepCount < normalize(policy).maxSteps

    /** Sum of the per-step timeouts, clamped to Int.MAX_VALUE. */
    fun estimateDurationMs(steps: Collection<Step>?): Int {
        var total = 0L
        for (s in sanitizeSteps(steps)) {
            total += s.timeoutMs
            if (total >= Int.MAX_VALUE) return Int.MAX_VALUE
        }
        return total.toInt()
    }
}
