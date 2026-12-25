package com.openminis.app.skillrecord

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject

/**
 * [Doro fusion / Ultra skill recording] Recorded-skill model and local library.
 *
 * One recorded skill = a named list of bounded, benign steps captured from the
 * accessibility service while the user operates an allowlisted app. Steps only
 * ever hold a [SkillRecordingPolicy.StepKind] (tap / input / scroll / wait /
 * back), a short label, a short text (masked for password fields), optional
 * screen coordinates and a `masked` flag.
 *
 * Persistence is one JSON string in SharedPreferences (`skill_recordings` /
 * `skills_json`). No Room table, no DB version change. A corrupt entry is
 * dropped, never repaired; unknown `v` drops the whole record.
 */
object SkillRecordingStore {

    const val FORMAT_VERSION = 1
    const val MAX_SKILLS = 50
    const val MAX_NAME_CHARS = 60
    const val MAX_TEXT_CHARS = SkillRecordingPolicy.MAX_TEXT_CHARS

    private const val PREFS = "skill_recordings"
    private const val KEY_SKILLS = "skills_json"

    data class Step(
        val kind: SkillRecordingPolicy.StepKind,
        val label: String = "",
        val text: String = "",
        /** Screen coordinates of the tapped node centre, or -1 when unknown. */
        val x: Int = -1,
        val y: Int = -1,
        /** True when the step captured a password field — the text is never stored. */
        val masked: Boolean = false,
    ) {
        fun withText(newText: String): Step = copy(text = newText)
    }

    data class Skill(
        val id: String,
        val name: String,
        val packageName: String,
        val createdAt: Long,
        val steps: List<Step>,
    )

    /** Map to the policy's step type so estimateDurationMs / count caps still apply. */
    fun toPolicySteps(steps: List<Step>): List<SkillRecordingPolicy.Step> = steps.map {
        SkillRecordingPolicy.Step(
            kind = it.kind,
            label = it.label,
            text = if (it.masked) "" else it.text,
        )
    }

    fun stepSummary(step: Step): String = when (step.kind) {
        SkillRecordingPolicy.StepKind.TAP -> "tap \"${step.label.ifEmpty { "@${step.x},${step.y}" }}\""
        SkillRecordingPolicy.StepKind.INPUT ->
            if (step.masked) "input •••• (${step.label.ifEmpty { "密码框" }})"
            else "input \"${step.label}\" = \"${step.text}\""
        SkillRecordingPolicy.StepKind.SCROLL -> "scroll ${step.text.ifEmpty { "down" }}"
        SkillRecordingPolicy.StepKind.WAIT -> "wait ${step.text.ifEmpty { "1s" }}"
        SkillRecordingPolicy.StepKind.BACK -> "back"
    }

    private fun cleanName(raw: String): String =
        raw.replace('\n', ' ').replace('\r', ' ').trim().take(MAX_NAME_CHARS)

    private fun cleanLabel(raw: String): String =
        raw.replace('\n', ' ').replace('\r', ' ').trim().take(SkillRecordingPolicy.MAX_LABEL_CHARS)

    private fun sanitizeStep(step: Step): Step = Step(
        kind = step.kind,
        label = cleanLabel(step.label),
        text = if (step.masked) "" else step.text.take(MAX_TEXT_CHARS),
        x = step.x.takeIf { it in 0..100000 } ?: -1,
        y = step.y.takeIf { it in 0..100000 } ?: -1,
        masked = step.masked,
    )

    /** Returns null when the skill is structurally unusable (bad package, zero steps). */
    fun sanitizeSkill(skill: Skill?): Skill? {
        if (skill == null) return null
        val pkg = skill.packageName.trim().lowercase()
        if (!SkillRecordingPolicy.isAllowedPackage(pkg)) return null
        val steps = skill.steps.take(SkillRecordingPolicy.MAX_STEPS).map { sanitizeStep(it) }
        if (steps.isEmpty()) return null
        return Skill(
            id = skill.id.trim().take(64).ifEmpty { newId(skill.createdAt) },
            name = cleanName(skill.name).ifEmpty { pkg.substringAfterLast('.') },
            packageName = pkg,
            createdAt = skill.createdAt.coerceAtLeast(0L),
            steps = steps,
        )
    }

    fun newId(nowMs: Long = System.currentTimeMillis()): String = "sk_" + nowMs.toString(36)

    private fun encodeStep(s: Step): JSONObject = JSONObject()
        .put("k", s.kind.wire)
        .put("label", s.label)
        .put("text", s.text)
        .put("x", s.x)
        .put("y", s.y)
        .put("masked", s.masked)

    private fun decodeStep(o: JSONObject): Step? {
        val kind = SkillRecordingPolicy.StepKind.fromWire(o.optString("k")) ?: return null
        return sanitizeStep(
            Step(
                kind = kind,
                label = o.optString("label"),
                text = o.optString("text"),
                x = o.optInt("x", -1),
                y = o.optInt("y", -1),
                masked = o.optBoolean("masked", false),
            ),
        )
    }

    fun encode(skills: List<Skill>): String {
        val arr = JSONArray()
        for (s in skills.take(MAX_SKILLS)) {
            sanitizeSkill(s)?.let { sk ->
                val steps = JSONArray()
                for (st in sk.steps) steps.put(encodeStep(st))
                arr.put(
                    JSONObject()
                        .put("id", sk.id)
                        .put("name", sk.name)
                        .put("pkg", sk.packageName)
                        .put("created", sk.createdAt)
                        .put("steps", steps),
                )
            }
        }
        return JSONObject().put("v", FORMAT_VERSION).put("skills", arr).toString()
    }

    /** Decode the library; a malformed record or unknown version yields an empty list. */
    fun decode(raw: String?): List<Skill> {
        if (raw.isNullOrBlank()) return emptyList()
        val o = runCatching { JSONObject(raw) }.getOrNull() ?: return emptyList()
        if (o.optInt("v", 0) != FORMAT_VERSION) return emptyList()
        val arr = o.optJSONArray("skills") ?: return emptyList()
        val out = ArrayList<Skill>()
        val seenIds = HashSet<String>()
        for (i in 0 until arr.length()) {
            val item = arr.optJSONObject(i) ?: continue
            val stepArr = item.optJSONArray("steps") ?: continue
            val steps = ArrayList<Step>()
            for (j in 0 until stepArr.length()) {
                val so = stepArr.optJSONObject(j) ?: continue
                decodeStep(so)?.let { steps.add(it) }
            }
            val skill = sanitizeSkill(
                Skill(
                    id = item.optString("id"),
                    name = item.optString("name"),
                    packageName = item.optString("pkg"),
                    createdAt = item.optLong("created", 0L),
                    steps = steps,
                ),
            ) ?: continue
            if (!seenIds.add(skill.id)) continue
            out.add(skill)
            if (out.size >= MAX_SKILLS) break
        }
        return out
    }

    // ---- SharedPreferences glue -------------------------------------------------

    private fun prefs(context: Context) =
        context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    fun load(context: Context): List<Skill> {
        val raw = runCatching { prefs(context).getString(KEY_SKILLS, null) }.getOrNull()
        return runCatching { decode(raw) }.getOrDefault(emptyList())
    }

    /** Persist the whole library synchronously. */
    fun save(context: Context, skills: List<Skill>): Boolean = runCatching {
        prefs(context).edit().putString(KEY_SKILLS, encode(skills)).commit()
    }.getOrDefault(false)

    /** Insert or replace by id, newest first, capped at [MAX_SKILLS]. */
    fun upsert(context: Context, skill: Skill): Boolean {
        val clean = sanitizeSkill(skill) ?: return false
        val cur = load(context).filter { it.id != clean.id }
        return save(context, listOf(clean) + cur)
    }

    fun delete(context: Context, id: String): Boolean =
        save(context, load(context).filter { it.id != id })

    fun clear(context: Context): Boolean = save(context, emptyList())
}
