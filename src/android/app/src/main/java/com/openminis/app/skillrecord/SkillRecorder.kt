package com.openminis.app.skillrecord

import android.content.Context
import android.graphics.Rect
import android.os.Build
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo

/**
 * [Doro fusion / Ultra skill recording] In-process recorder feeding
 * [MinisAccessibilityService] events into a step list.
 *
 * Nothing is recorded unless a session was explicitly started by the user
 * (Settings → 技能录制与回放 → 开始录制) and [SkillRecordingPolicy.canRecord]
 * allows the chosen package. Only events whose package equals the chosen one
 * are looked at. Capture is purely local: steps live in memory until the user
 * taps 停止并保存, which writes one JSON entry to the shared-preferences library.
 *
 * Captured kinds: TAP (VIEW_CLICKED), INPUT (VIEW_TEXT_CHANGED, coalesced while
 * the same field keeps changing, password fields masked), SCROLL (VIEW_SCROLLED,
 * coalesced within 1.5 s). WAIT / BACK are never captured from events.
 */
object SkillRecorder {

    private const val TAG = "SkillRecord"

    private const val TAP_DEDUPE_MS = 700L
    private const val INPUT_COALESCE_MS = 4000L
    private const val SCROLL_COALESCE_MS = 1500L

    data class State(
        val active: Boolean = false,
        val packageName: String? = null,
        val startedAt: Long = 0L,
        val steps: List<SkillRecordingStore.Step> = emptyList(),
        val limitReached: Boolean = false,
        val maxSteps: Int = SkillRecordingPolicy.MAX_STEPS,
    )

    sealed class StartResult {
        data class Started(val packageName: String, val maxSteps: Int) : StartResult()
        data class Blocked(val blockers: List<SkillRecordingPolicy.Blocker>) : StartResult()
    }

    private val lock = Any()
    private val steps = ArrayList<SkillRecordingStore.Step>()
    private var activePkg: String? = null
    private var startedAt = 0L
    private var maxSteps = SkillRecordingPolicy.MAX_STEPS
    private var limitReached = false
    private var lastTapAt = 0L
    private var lastTapKey = ""
    private var lastInputAt = 0L
    private var lastInputKey = ""
    private var lastScrollAt = 0L
    private var lastActionAt = 0L
    private val windowStack = ArrayList<String>()

    fun state(): State = synchronized(lock) {
        State(activePkg != null, activePkg, startedAt, steps.toList(), limitReached, maxSteps)
    }

    fun isRecording(): Boolean = activePkg != null

    /** Start a session against [packageName]. The policy gate is checked here. */
    fun start(context: Context, packageName: String?): StartResult {
        val policy = SkillRecordingPrefs.load(context)
        val decision = SkillRecordingPolicy.canRecord(policy, packageName)
        if (!decision.allowed) return StartResult.Blocked(decision.blockers)
        synchronized(lock) {
            steps.clear()
            activePkg = decision.foregroundPackage
            startedAt = System.currentTimeMillis()
            maxSteps = policy.maxSteps
            limitReached = false
            lastTapAt = 0L
            lastTapKey = ""
            lastInputAt = 0L
            lastInputKey = ""
            lastScrollAt = 0L
            lastActionAt = 0L
            windowStack.clear()
        }
        return StartResult.Started(decision.foregroundPackage.orEmpty(), policy.maxSteps)
    }

    /** Stop and persist. Returns null when nothing valid was captured. */
    fun stopAndSave(context: Context, name: String): SkillRecordingStore.Skill? {
        val (pkg, captured, at) = synchronized(lock) {
            val p = activePkg
            val s = steps.toList()
            val t = startedAt
            activePkg = null
            steps.clear()
            limitReached = false
            Triple(p, s, t)
        }
        if (pkg.isNullOrEmpty() || captured.isEmpty()) return null
        val skill = SkillRecordingStore.sanitizeSkill(
            SkillRecordingStore.Skill(
                id = SkillRecordingStore.newId(at),
                name = name.trim().ifEmpty { defaultName(pkg, at) },
                packageName = pkg,
                createdAt = at,
                steps = captured,
            ),
        ) ?: return null
        SkillRecordingStore.upsert(context, skill)
        runCatching {
            com.openminis.app.feed.FeedStore.record(context, "skill", "${skill.name} (${skill.steps.size})")
        }
        return skill
    }

    fun cancel() {
        synchronized(lock) {
            activePkg = null
            steps.clear()
            limitReached = false
        }
    }

    fun defaultName(pkg: String, at: Long = System.currentTimeMillis()): String {
        val cal = java.util.Calendar.getInstance().apply { timeInMillis = at }
        val mm = (cal.get(java.util.Calendar.MONTH) + 1).toString().padStart(2, '0')
        val dd = cal.get(java.util.Calendar.DAY_OF_MONTH).toString().padStart(2, '0')
        val hh = cal.get(java.util.Calendar.HOUR_OF_DAY).toString().padStart(2, '0')
        val mi = cal.get(java.util.Calendar.MINUTE).toString().padStart(2, '0')
        return "${pkg.substringAfterLast('.')} · $mm-$dd $hh:$mi"
    }

    /** Called from the accessibility service for every event. Never throws. */
    fun onEvent(event: AccessibilityEvent?) {
        val pkg = activePkg ?: return
        if (event == null) return
        if (event.packageName?.toString() != pkg) return
        val now = System.currentTimeMillis()
        when (event.eventType) {
            AccessibilityEvent.TYPE_VIEW_CLICKED -> recordTap(event, now)
            AccessibilityEvent.TYPE_VIEW_TEXT_CHANGED -> recordInput(event, now)
            AccessibilityEvent.TYPE_VIEW_SCROLLED -> recordScroll(event, now)
            AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED -> recordWindow(event, now)
        }
    }

    private fun log(message: String) {
        runCatching { com.openminis.app.logging.AppLogger.info(TAG, message) }
    }

    private fun eventText(event: AccessibilityEvent): String = runCatching {
        event.text?.joinToString(" ") { it?.toString() ?: "" }?.trim().orEmpty()
    }.getOrDefault("")

    private fun eventDesc(event: AccessibilityEvent): String = runCatching {
        event.contentDescription?.toString()?.trim().orEmpty()
    }.getOrDefault("")

    private fun addStep(step: SkillRecordingStore.Step): Boolean {
        lastActionAt = System.currentTimeMillis()
        if (steps.size >= maxSteps) {
            limitReached = true
            return false
        }
        steps.add(step)
        return true
    }

    private fun boundsOf(node: AccessibilityNodeInfo?): Rect? {
        if (node == null) return null
        val r = Rect()
        return try {
            node.getBoundsInScreen(r)
            if (r.width() > 0 && r.height() > 0) r else null
        } catch (_: Throwable) {
            null
        }
    }

    private fun labelOf(node: AccessibilityNodeInfo?): String {
        if (node == null) return ""
        val cd = node.contentDescription?.toString()?.trim().orEmpty()
        if (cd.isNotEmpty()) return clean(cd)
        val tx = node.text?.toString()?.trim().orEmpty()
        if (tx.isNotEmpty()) return clean(tx)
        val id = node.viewIdResourceName?.substringAfterLast('/')?.trim().orEmpty()
        if (id.isNotEmpty()) return clean(id)
        return clean(node.className?.toString()?.substringAfterLast('.') ?: "")
    }

    /** Breadth-first search of at most 60 descendants for the first text / description. */
    private fun firstDescendantLabel(node: AccessibilityNodeInfo?): String {
        if (node == null) return ""
        val queue = ArrayDeque<AccessibilityNodeInfo>()
        queue.add(node)
        var visited = 0
        while (queue.isNotEmpty() && visited < 60) {
            val n = queue.removeFirst()
            visited++
            val tx = n.text?.toString()?.trim().orEmpty()
            if (tx.isNotEmpty()) return clean(tx)
            val cd = n.contentDescription?.toString()?.trim().orEmpty()
            if (cd.isNotEmpty()) return clean(cd)
            val count = runCatching { n.childCount }.getOrDefault(0)
            for (i in 0 until minOf(count, 12)) {
                runCatching { n.getChild(i) }.getOrNull()?.let { queue.add(it) }
            }
        }
        return ""
    }

    /**
     * [12-25 device fix] Label for the clicked node. MIUI hands us the row
     * container (e.g. a "LinearLayout" with no text of its own) or a null
     * source; prefer the node's own text/desc, then the first descendant text,
     * then the event's contentDescription / text — never just a class name
     * when something better exists.
     */
    private fun labelFor(event: AccessibilityEvent, node: AccessibilityNodeInfo?): String {
        val own = labelOf(node)
        val ownClass = node?.className?.toString()?.substringAfterLast('.') ?: ""
        val weak = own.isEmpty() || (ownClass.isNotEmpty() && own == ownClass)
        if (!weak) return own
        val descendant = firstDescendantLabel(node)
        if (descendant.isNotEmpty()) return descendant
        val fromEvent = clean(eventDesc(event).ifEmpty { eventText(event) })
        if (fromEvent.isNotEmpty()) return fromEvent
        return own
    }

    private fun clean(raw: String): String =
        raw.replace('\n', ' ').replace('\r', ' ').trim().take(SkillRecordingPolicy.MAX_LABEL_CHARS)

    private fun recordTap(event: AccessibilityEvent, now: Long) {
        val node = runCatching { event.source }.getOrNull()
        val rect = boundsOf(node)
        val label = labelFor(event, node)
        val cx = rect?.centerX() ?: -1
        val cy = rect?.centerY() ?: -1
        log("click src=${node != null} label='$label' at=$cx,$cy evText='${eventText(event).take(40)}'")
        if (label.isEmpty() && cx < 0) return
        val key = "$label|$cx,$cy"
        synchronized(lock) {
            if (activePkg == null) return
            if (key == lastTapKey && now - lastTapAt < TAP_DEDUPE_MS) return
            lastTapKey = key
            lastTapAt = now
            lastInputKey = ""
            addStep(
                SkillRecordingStore.Step(
                    kind = SkillRecordingPolicy.StepKind.TAP,
                    label = label,
                    x = cx,
                    y = cy,
                ),
            )
        }
    }

    private fun recordInput(event: AccessibilityEvent, now: Long) {
        val node = runCatching { event.source }.getOrNull()
        val masked = runCatching { event.isPassword }.getOrDefault(false) ||
            runCatching { node?.isPassword == true }.getOrDefault(false)
        val label = labelFor(event, node)
        val rect = boundsOf(node)
        val cx = rect?.centerX() ?: -1
        val cy = rect?.centerY() ?: -1
        val value = eventText(event)
        log("input src=${node != null} label='$label' masked=$masked chars=${value.length}")
        val key = "$label|$cx,$cy"
        val step = SkillRecordingStore.Step(
            kind = SkillRecordingPolicy.StepKind.INPUT,
            label = label,
            text = if (masked) "" else value.take(SkillRecordingStore.MAX_TEXT_CHARS),
            x = cx,
            y = cy,
            masked = masked,
        )
        synchronized(lock) {
            if (activePkg == null) return
            val last = steps.lastOrNull()
            val sameField = key == lastInputKey && now - lastInputAt < INPUT_COALESCE_MS &&
                last?.kind == SkillRecordingPolicy.StepKind.INPUT
            if (sameField && last != null) {
                // Keep one step per field: the latest text wins.
                steps[steps.size - 1] = last.copy(
                    text = step.text,
                    label = step.label.ifEmpty { last.label },
                    masked = last.masked || step.masked,
                )
            } else {
                if (!addStep(step)) return
            }
            lastInputKey = key
            lastInputAt = now
            lastTapKey = ""
        }
    }

    /**
     * [12-26 device fix] Hardware/gesture BACK is not visible as an
     * accessibility event, so a skill that navigates back would replay out of
     * order. Heuristic: remember the window (activity/dialog) class stack; a
     * WINDOW_STATE_CHANGED back to an earlier class on the stack — with no
     * tap/input/scroll in the last 800 ms — means the user went back, so record
     * a BACK step and pop the stack. A dialog closing right after a tap does
     * not add a (bogus) BACK step.
     */
    private fun recordWindow(event: AccessibilityEvent, now: Long) {
        val cls = event.className?.toString()?.substringAfterLast('.')?.trim().orEmpty()
        if (cls.isEmpty()) return
        synchronized(lock) {
            if (activePkg == null) return
            val idx = windowStack.indexOf(cls)
            val lastIdx = windowStack.lastIndex
            if (idx == lastIdx) return
            if (idx >= 0) {
                val recentAction = lastActionAt > 0 && now - lastActionAt < 800
                log("window back to $cls (recentAction=$recentAction)")
                if (!recentAction) {
                    addStep(SkillRecordingStore.Step(kind = SkillRecordingPolicy.StepKind.BACK, label = cls))
                }
                while (windowStack.size > idx + 1) windowStack.removeAt(windowStack.size - 1)
            } else {
                windowStack.add(cls)
                log("window -> $cls (depth=${windowStack.size})")
            }
        }
    }

    private fun recordScroll(event: AccessibilityEvent, now: Long) {
        val dy = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            runCatching { event.scrollDeltaY }.getOrDefault(0)
        } else 0
        val direction = if (dy > 0) "down" else if (dy < 0) "up" else "down"
        val node = runCatching { event.source }.getOrNull()
        val label = labelOf(node)
        log("scroll dir=$direction dy=$dy src=${node != null}")
        synchronized(lock) {
            if (activePkg == null) return
            val last = steps.lastOrNull()
            if (last?.kind == SkillRecordingPolicy.StepKind.SCROLL &&
                now - lastScrollAt < SCROLL_COALESCE_MS
            ) {
                // Coalesce a swipe burst into a single scroll step.
                lastScrollAt = now
                return
            }
            if (!addStep(
                    SkillRecordingStore.Step(
                        kind = SkillRecordingPolicy.StepKind.SCROLL,
                        label = label,
                        text = direction,
                    ),
                )
            ) return
            lastScrollAt = now
        }
    }
}
