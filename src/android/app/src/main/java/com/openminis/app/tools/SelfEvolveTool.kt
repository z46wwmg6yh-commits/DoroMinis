package com.openminis.app.tools

import android.content.Context
import com.openminis.app.data.model.AgentToolDefinition
import com.openminis.app.data.model.AgentToolParam
import com.openminis.app.evolve.SelfEvolveStore
import org.json.JSONObject

/**
 * [Doro fusion / Ultra self-evolution] `self_evolve` — record one short,
 * durable lesson that will be injected into later system prompts.
 *
 * Local prefs only. Text is one line, ≤ 240 chars, at most 20 notes (oldest
 * dropped); an identical note is refreshed rather than duplicated.
 */
object SelfEvolveTool {
    const val NAME = "self_evolve"

    fun definition(): AgentToolDefinition = AgentToolDefinition(
        name = NAME,
        description = "Record ONE durable, generalizable lesson (a user correction, a preference, a working habit) " +
            "into the self-evolution notes that are injected into future system prompts. Use only for lessons that " +
            "will still matter in later conversations — not for one-off task state, secrets, or anything specific " +
            "to the current request. One sentence, max 240 characters.",
        parameters = mapOf(
            "tool_title" to AgentToolParam("string", "A concise 5-10 word summary of the lesson recorded."),
            "text" to AgentToolParam("string", "The lesson, one sentence, max 240 chars."),
        ),
        required = listOf("tool_title", "text"),
        propertyOrdering = listOf("tool_title", "text"),
    )

    fun execute(argsJson: String, context: Context): ToolExecutionResult {
        return try {
            val args = JSONObject(argsJson)
            val toolTitle = args.optString("tool_title", NAME)
            val text = args.optString("text", "").trim()
            if (text.isEmpty()) {
                return ToolExecutionResult("Error: 'text' is required", false, toolTitle = toolTitle)
            }
            if (text.length > com.openminis.app.evolve.SelfEvolvePolicy.MAX_CHARS) {
                return ToolExecutionResult(
                    "Error: text is ${text.length} chars; keep it to one sentence of at most " +
                        "${com.openminis.app.evolve.SelfEvolvePolicy.MAX_CHARS} characters.",
                    false, toolTitle = toolTitle,
                )
            }
            val clean = com.openminis.app.evolve.SelfEvolvePolicy.cleanText(text)
            val before = SelfEvolveStore.load(context)
            val count = SelfEvolveStore.add(context, clean)
            if (count == null) {
                return ToolExecutionResult("Error: text was blank after cleaning", false, toolTitle = toolTitle)
            }
            val refreshed = before.any { it.text == clean }
            ToolExecutionResult(
                if (refreshed) "Lesson already noted (refreshed): $clean — $count note(s) stored."
                else "Noted: $clean — $count note(s) stored (injected into later prompts).",
                true, toolTitle = toolTitle,
            )
        } catch (e: Exception) {
            ToolExecutionResult("Error: ${e.message}", false)
        }
    }
}
