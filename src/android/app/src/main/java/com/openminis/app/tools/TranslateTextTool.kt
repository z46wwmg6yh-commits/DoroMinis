package com.openminis.app.tools

import android.content.Context
import com.openminis.app.data.model.AgentToolDefinition
import com.openminis.app.data.model.AgentToolParam
import com.openminis.app.i18n.TranslationOutcome
import com.openminis.app.i18n.TranslationPrefs
import com.openminis.app.i18n.TranslationRunner
import kotlinx.coroutines.runBlocking
import org.json.JSONObject

/** [Ultra fusion] Optional translator tool. Off by default; explicit calls only. */
object TranslateTextTool {
    const val NAME = "translate_text"

    fun definition(): AgentToolDefinition = AgentToolDefinition(
        name = NAME,
        description = "Translate text into a target language using the configured translation model. " +
            "Text given to this tool is sent to that model provider.",
        parameters = mapOf(
            "tool_title" to AgentToolParam("string", "A concise 5-10 word summary."),
            "text" to AgentToolParam("string", "Text to translate."),
            "target_lang" to AgentToolParam("string", "Target language; defaults to Settings → Translation language."),
        ),
        required = listOf("tool_title", "text"),
        propertyOrdering = listOf("tool_title", "text", "target_lang"),
    )

    fun execute(context: Context, argsJson: String): ToolExecutionResult {
        if (!TranslationPrefs.isEnabled(context)) {
            return ToolExecutionResult("translate_text is disabled in Settings → Translation.", false)
        }
        val obj = runCatching { JSONObject(argsJson) }.getOrElse {
            return ToolExecutionResult("Error: invalid arguments", false)
        }
        val text = obj.optString("text")
        val lang = obj.optString("target_lang", TranslationPrefs.lang(context))
        return when (val out = runBlocking { TranslationRunner.translate(context, text, lang) }) {
            is TranslationOutcome.Text -> ToolExecutionResult(out.value, true, toolTitle = "Translate")
            is TranslationOutcome.Failed -> ToolExecutionResult("Error: ${out.message}", false, toolTitle = "Translate")
        }
    }
}
