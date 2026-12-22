package com.openminis.app.tools

/** Deterministic, no sleeps, no Android dependencies. One instance per session. */
internal class UiSafetyGuard(private val nowMs: () -> Long = { System.nanoTime() / 1_000_000 }) {
    private data class Lane(
        var last: Long? = null, var signature: String? = null, var repeats: Int = 0,
        var failures: Int = 0, var blockedUntil: Long = 0, var busy: Boolean = false,
    )
    private val lanes = mutableMapOf<String, Lane>()

    @Synchronized fun begin(tool: String, signature: String): String? {
        if (tool != "ui_read" && tool != "ui_action") return null
        val lane = lanes.getOrPut(tool) { Lane() }
        val now = nowMs()
        if (lane.busy) return "UI safety: another $tool is running; retry after it completes."
        if (now < lane.blockedUntil) return "UI safety: $tool cooling down; retry in ${lane.blockedUntil - now} ms."
        if (lane.blockedUntil != 0L || lane.last?.let { now - it >= COOLDOWN_MS } == true) {
            lane.signature = null; lane.repeats = 0; lane.failures = 0; lane.blockedUntil = 0
        }
        val interval = if (tool == "ui_read") 250L else 750L
        lane.last?.let {
            if (now - it < interval) return "UI safety: $tool minimum interval is $interval ms; retry in ${interval - (now - it)} ms."
        }
        val repeats = if (lane.signature == signature) lane.repeats + 1 else 1
        val limit = if (tool == "ui_read") 8 else 3
        if (repeats > limit) {
            lane.blockedUntil = now + COOLDOWN_MS
            return "UI safety: repeated $tool limit ($limit) reached; retry after ${COOLDOWN_MS} ms."
        }
        lane.signature = signature; lane.repeats = repeats; lane.last = now; lane.busy = true
        return null
    }

    @Synchronized fun complete(tool: String, success: Boolean) {
        val lane = lanes[tool] ?: return
        if (!lane.busy) return
        lane.busy = false
        lane.failures = if (success) 0 else lane.failures + 1
        if (lane.failures >= 3) lane.blockedUntil = nowMs() + COOLDOWN_MS
    }

    companion object { const val COOLDOWN_MS = 30_000L }
}

/** Strict JSON integer coordinates; no string coercion, truncation or overflow. */
internal object UiCoordinates {
    fun parse(raw: Any?): Int? = when (raw) {
        is Byte -> raw.toInt().takeIf { it >= 0 }
        is Short -> raw.toInt().takeIf { it >= 0 }
        is Int -> raw.takeIf { it >= 0 }
        is Long -> raw.takeIf { it in 0..Int.MAX_VALUE.toLong() }?.toInt()
        else -> null // Includes Double/Float (even 1.0), NaN, Infinity and strings.
    }
}
