package com.openminis.app.skillrecord

import android.accessibilityservice.AccessibilityService
import android.content.Context
import android.content.Intent
import android.graphics.Path
import android.view.accessibility.AccessibilityNodeInfo
import com.openminis.app.accessibility.MinisAccessibilityService

/**
 * [Doro fusion / Ultra skill recording] Replay engine for recorded skills.
 *
 * Safety model:
 *  - [SkillRecordingPolicy.canReplay] must allow the skill's package and step
 *    count before anything runs (enabled switch, allowlist, step cap).
 *  - The skill's own package must be the foreground app; if the user switches
 *    away at any step, the run stops immediately.
 *  - Only benign actions: click a node found by its recorded label (falling
 *    back to the recorded coordinates), set text in a node, a scroll swipe,
 *    BACK, or wait. No shell, no network, no arbitrary commands.
 *  - Masked (password) steps are never replayed — the text was never stored.
 *
 * Blocking calls: [runAll] must be called off the main thread (gesture
 * dispatch waits on the main looper).
 */
object SkillReplay {

    const val STEP_GAP_MS = 800L
    const val LAUNCH_WAIT_MS = 6000L
    const val MAX_NODES = 2000
    const val MAX_DEPTH = 30
    private const val SWIPE_MS = 300L
    private const val TAP_MS = 60L

    data class Outcome(val index: Int, val ok: Boolean, val code: String)

    data class RunResult(val outcomes: List<Outcome>, val stopCode: String?)

    enum class Fail {
        POLICY_BLOCKED,
        NO_SERVICE,
        NOT_FOREGROUND,
        NO_LAUNCH_INTENT,
        STEP_FAILED,
    }

    private fun normLabel(raw: String): String =
        raw.replace('\n', ' ').replace('\r', ' ').trim().lowercase()

    private fun labelMatches(node: AccessibilityNodeInfo, label: String): Boolean {
        if (label.isEmpty()) return false
        val cd = node.contentDescription?.toString().orEmpty()
        if (normLabel(cd) == label) return true
        val tx = node.text?.toString().orEmpty()
        if (normLabel(tx) == label) return true
        val id = node.viewIdResourceName?.substringAfterLast('/').orEmpty()
        if (id.isNotEmpty() && normLabel(id) == label) return true
        return false
    }

    private fun nodeLabelText(node: AccessibilityNodeInfo): String {
        val cd = normLabel(node.contentDescription?.toString().orEmpty())
        if (cd.isNotEmpty()) return cd
        val tx = normLabel(node.text?.toString().orEmpty())
        if (tx.isNotEmpty()) return tx
        return normLabel(node.viewIdResourceName?.substringAfterLast('/').orEmpty())
    }

    /**
     * Find the node for a recorded label. Breadth-first (visual order), and
     * per pass prefer a node that has a clickable ancestor so the text of a
     * row resolves to the row itself.
     *
     * Pass 1: exact equality (text / contentDescription / view id).
     * Pass 2: containment, for MIUI events whose source is null and whose only
     *         label is the event text, e.g. "WLAN GL-MT3000-5G" while the row
     *         holds two separate Text nodes "WLAN" and "GL-MT3000-5G".
     */
    fun findNodeByLabel(
        roots: List<AccessibilityNodeInfo>,
        label: String,
    ): AccessibilityNodeInfo? {
        val target = normLabel(label)
        if (target.isEmpty()) return null

        fun walk(match: (AccessibilityNodeInfo) -> Boolean): AccessibilityNodeInfo? {
            val queue = ArrayDeque<Pair<AccessibilityNodeInfo, Int>>()
            for (r in roots) queue.add(r to 0)
            var visited = 0
            var fallback: AccessibilityNodeInfo? = null
            while (queue.isNotEmpty() && visited < MAX_NODES) {
                val (node, depth) = queue.removeFirst()
                visited++
                if (match(node)) {
                    if (clickableAncestor(node) != null) return node
                    if (fallback == null) fallback = node
                }
                if (depth >= MAX_DEPTH) continue
                val count = runCatching { node.childCount }.getOrDefault(0)
                for (i in 0 until count) {
                    val child = runCatching { node.getChild(i) }.getOrNull() ?: continue
                    queue.add(child to depth + 1)
                }
            }
            return fallback
        }

        walk { labelMatches(it, target) }?.let { return it }
        return walk { node ->
            val t = nodeLabelText(node)
            t.length >= 2 && t.length <= target.length + 8 &&
                (target.contains(t) || t.contains(target))
        }
    }

    /** Walk up at most 6 ancestors to find a clickable node. */
    fun clickableAncestor(node: AccessibilityNodeInfo?): AccessibilityNodeInfo? {
        var cur = node
        var hops = 0
        while (cur != null && hops < 6) {
            if (cur.isClickable) return cur
            cur = runCatching { cur?.parent }.getOrNull()
            hops++
        }
        return null
    }

    private fun center(node: AccessibilityNodeInfo): Pair<Int, Int>? {
        val r = android.graphics.Rect()
        return try {
            node.getBoundsInScreen(r)
            if (r.width() > 0 && r.height() > 0) r.centerX() to r.centerY() else null
        } catch (_: Throwable) {
            null
        }
    }

    private fun clickAt(service: MinisAccessibilityService, x: Int, y: Int): Boolean {
        val path = Path().apply {
            moveTo(x.toFloat(), y.toFloat())
            lineTo(x.toFloat(), y.toFloat())
        }
        return service.dispatchSimpleGesture(path, 0L, TAP_MS, 2500L)
    }

    private fun swipe(
        service: MinisAccessibilityService,
        direction: String,
    ): Boolean {
        val dm = service.resources.displayMetrics
        val w = dm.widthPixels.toFloat()
        val h = dm.heightPixels.toFloat()
        val cx = w / 2f
        val cy = h / 2f
        val (sx, sy, ex, ey) = when (direction) {
            "up" -> listOf(cx, cy + h * 0.25f, cx, cy - h * 0.25f)
            "left" -> listOf(cx + w * 0.25f, cy, cx - w * 0.25f, cy)
            "right" -> listOf(cx - w * 0.25f, cy, cx + w * 0.25f, cy)
            else -> listOf(cx, cy - h * 0.25f, cx, cy + h * 0.25f) // "down" = content scrolls down
        }
        val path = Path().apply {
            moveTo(sx, sy)
            lineTo(ex, ey)
        }
        return service.dispatchSimpleGesture(path, 0L, SWIPE_MS, 3000L)
    }

    /**
     * Execute one step. Returns a short machine code: `tap:node`, `tap:coord`,
     * `input:set`, `scroll:ok`, `back:ok`, `wait:ok`, or a `fail:*` code.
     */
    fun executeStep(service: MinisAccessibilityService, step: SkillRecordingStore.Step): String {
        return when (step.kind) {
            SkillRecordingPolicy.StepKind.TAP -> {
                val first = executeTap(service, step)
                if (first.startsWith("fail:")) retryAfterBack(service, step, first) else first
            }
            SkillRecordingPolicy.StepKind.INPUT -> {
                val first = executeInput(service, step)
                if (first.startsWith("fail:")) retryAfterBack(service, step, first) else first
            }
            SkillRecordingPolicy.StepKind.SCROLL -> {
                if (swipe(service, step.text.ifEmpty { "down" })) "scroll:ok" else "fail:scroll"
            }
            SkillRecordingPolicy.StepKind.BACK -> {
                if (service.performGlobalAction(AccessibilityService.GLOBAL_ACTION_BACK)) {
                    "back:ok"
                } else "fail:back"
            }
            SkillRecordingPolicy.StepKind.WAIT -> {
                val ms = parseWaitMs(step.text)
                runCatching { Thread.sleep(ms.toLong()) }
                "wait:ok"
            }
        }
    }

    private fun parseWaitMs(raw: String): Int {
        val digits = raw.filter { it.isDigit() }.toIntOrNull() ?: return 1000
        return digits.coerceIn(200, SkillRecordingPolicy.MAX_TIMEOUT_MS)
    }

    /**
     * [12-26 device fix] A recorded skill that presses the hardware / gesture
     * BACK cannot see that BACK (no accessibility event for it), so the next
     * step's target is still one screen deeper and is not found. When a TAP or
     * INPUT cannot find its node, press BACK (up to twice: detail page → list
     * page → main page) and try the same step again.
     * Only when we are still inside the skill's package (runAll checks the
     * foreground before every step; this just avoids leaving the app).
     */
    private fun retryAfterBack(
        service: MinisAccessibilityService,
        step: SkillRecordingStore.Step,
        firstCode: String,
    ): String {
        for (attempt in 1..2) {
            val okBack = runCatching {
                service.performGlobalAction(AccessibilityService.GLOBAL_ACTION_BACK)
            }.getOrDefault(false)
            if (!okBack) break
            runCatching { Thread.sleep(900) }
            val next = when (step.kind) {
                SkillRecordingPolicy.StepKind.TAP -> executeTap(service, step)
                SkillRecordingPolicy.StepKind.INPUT -> executeInput(service, step)
                else -> firstCode
            }
            if (!next.startsWith("fail:")) return next + ":after-back"
        }
        return firstCode
    }

    private fun executeTap(service: MinisAccessibilityService, step: SkillRecordingStore.Step): String {
        val node = findNodeByLabel(service.rootNodes(), step.label)
        val clickable = clickableAncestor(node)
        if (clickable != null) {
            if (runCatching { clickable.performAction(AccessibilityNodeInfo.ACTION_CLICK) }.getOrDefault(false)) {
                return "tap:node"
            }
        }
        val center = node?.let { center(it) }
        if (center != null && clickAt(service, center.first, center.second)) return "tap:node-coord"
        if (step.x >= 0 && step.y >= 0 && clickAt(service, step.x, step.y)) return "tap:coord"
        return "fail:tap-not-found"
    }

    private fun executeInput(service: MinisAccessibilityService, step: SkillRecordingStore.Step): String {
        if (step.masked && step.text.isEmpty()) return "fail:masked-input"
        val node = findNodeByLabel(service.rootNodes(), step.label)
        var target = node
        if (target != null) {
            runCatching { clickableAncestor(target)?.performAction(AccessibilityNodeInfo.ACTION_CLICK) }
            runCatching { target.performAction(AccessibilityNodeInfo.ACTION_FOCUS) }
        } else if (step.x >= 0 && step.y >= 0 && clickAt(service, step.x, step.y)) {
            runCatching { Thread.sleep(300) }
            target = runCatching {
                service.rootInActiveWindow?.findFocus(AccessibilityNodeInfo.FOCUS_INPUT)
            }.getOrNull()
        }
        if (target == null) return "fail:input-not-found"
        val ok = service.setNodeText(target, step.text)
        return if (ok) "input:set" else "fail:input-set"
    }

    /**
     * Launch the skill's package (if not already foreground), wait for it, then
     * run every step. [cancelled] is polled between steps.
     */
    fun runAll(
        context: Context,
        skill: SkillRecordingStore.Skill,
        cancelled: () -> Boolean = { false },
    ): Pair<RunResult?, Fail?> {
        val policy = SkillRecordingPrefs.load(context)
        val decision = SkillRecordingPolicy.canReplay(policy, skill.packageName, skill.steps.size)
        if (!decision.allowed) return null to Fail.POLICY_BLOCKED
        val service = MinisAccessibilityService.getInstance() ?: return null to Fail.NO_SERVICE
        if (service.foregroundPackage().first?.lowercase() != skill.packageName) {
            val intent = runCatching {
                context.packageManager.getLaunchIntentForPackage(skill.packageName)
            }.getOrNull() ?: return null to Fail.NO_LAUNCH_INTENT
            intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_RESET_TASK_IF_NEEDED)
            runCatching { context.startActivity(intent) }
            val deadline = System.currentTimeMillis() + LAUNCH_WAIT_MS
            var reached = false
            while (System.currentTimeMillis() < deadline) {
                if (service.foregroundPackage().first?.lowercase() == skill.packageName) {
                    reached = true
                    break
                }
                runCatching { Thread.sleep(200) }
            }
            if (!reached) return null to Fail.NOT_FOREGROUND
            runCatching { Thread.sleep(400) }
        }
        val outcomes = ArrayList<Outcome>()
        var stop: String? = null
        for ((i, step) in skill.steps.withIndex()) {
            if (cancelled()) {
                stop = "cancelled"
                break
            }
            if (service.foregroundPackage().first?.lowercase() != skill.packageName) {
                stop = "left-app"
                break
            }
            val code = executeStep(service, step)
            outcomes.add(Outcome(i, !code.startsWith("fail:"), code))
            if (step.kind == SkillRecordingPolicy.StepKind.WAIT) continue
            runCatching { Thread.sleep(STEP_GAP_MS) }
        }
        return RunResult(outcomes, stop) to null
    }
}
