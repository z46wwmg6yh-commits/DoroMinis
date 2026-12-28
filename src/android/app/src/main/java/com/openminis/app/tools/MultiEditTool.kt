package com.openminis.app.tools

import android.content.Context
import com.openminis.app.data.ContextOffload
import com.openminis.app.data.model.AgentSchemaNode
import com.openminis.app.data.model.AgentToolDefinition
import com.openminis.app.data.model.AgentToolParam
import com.openminis.app.logging.AppLogger
import com.openminis.app.sandbox.PRootKernel
import org.json.JSONArray
import org.json.JSONObject

/**
 * [Doro fusion / Ultra codemode family] `multi_edit` — apply several exact
 * string replacements to one file in a single call, atomically.
 *
 * Same safety envelope as [FileEditTool]: read-only mount guard, per-session
 * path resolver, offload-placeholder refusal on every new_string, size cap and
 * bounded IO (FileToolIO). Nothing is written unless every edit matches.
 */
object MultiEditTool {
    const val NAME = "multi_edit"

    fun definition(): AgentToolDefinition {
        val edit = AgentSchemaNode.Obj(
            properties = listOf(
                "old_string" to AgentSchemaNode.Str("Exact text to find. Must be unique in the file unless replace_all is true."),
                "new_string" to AgentSchemaNode.Str("Replacement text; empty string deletes old_string."),
                "replace_all" to AgentSchemaNode.Bool("Replace all occurrences of old_string (default false)."),
            ),
            required = listOf("old_string", "new_string"),
        )
        return AgentToolDefinition(
            name = NAME,
            description = "Apply several exact-string replacements to one existing file in a single call, atomically: " +
                "if any edit does not match exactly (missing or ambiguous) nothing is written and the error names the " +
                "failing edit index. Use file_read first. Edits run in order, each against the result of the previous one.",
            parameters = mapOf(
                "tool_title" to AgentToolParam("string", "A concise 5-10 word summary of what this tool call does, shown to the user."),
                "path" to AgentToolParam("string", "Absolute Linux path to the file to edit (e.g. /root/script.py)"),
                "edits" to AgentToolParam(
                    "array",
                    "1-${MultiEditPolicy.MAX_EDITS} edits, applied in order: {old_string, new_string, replace_all?}.",
                    schema = AgentSchemaNode.Arr(
                        items = edit,
                        minItems = 1,
                        maxItems = MultiEditPolicy.MAX_EDITS,
                    ),
                ),
            ),
            required = listOf("tool_title", "path", "edits"),
            propertyOrdering = listOf("tool_title", "path", "edits"),
        )
    }

    fun execute(argsJson: String, sessionId: String, context: Context): ToolExecutionResult {
        return try {
            val args = JSONObject(argsJson)
            val path = args.optString("path", "")
            val toolTitle = args.optString("tool_title", NAME)
            val arr = args.optJSONArray("edits")

            if (path.isBlank()) {
                return ToolExecutionResult("Error: 'path' is required", false, toolTitle = toolTitle)
            }
            if (arr == null || arr.length() == 0) {
                return ToolExecutionResult("Error: 'edits' must be a non-empty array", false, toolTitle = toolTitle)
            }
            if (arr.length() > MultiEditPolicy.MAX_EDITS) {
                return ToolExecutionResult(
                    "Error: ${arr.length()} edits given; at most ${MultiEditPolicy.MAX_EDITS} per call",
                    false, toolTitle = toolTitle,
                )
            }

            val edits = ArrayList<MultiEditPolicy.Edit>(arr.length())
            for (i in 0 until arr.length()) {
                val o = arr.optJSONObject(i)
                    ?: return ToolExecutionResult("Error: edits[$i] is not an object", false, toolTitle = toolTitle)
                if (!o.has("old_string") || !o.has("new_string")) {
                    return ToolExecutionResult(
                        "Error: edits[$i] needs both old_string and new_string", false, toolTitle = toolTitle,
                    )
                }
                val oldString = o.optString("old_string", "")
                val newString = o.optString("new_string", "")
                if (oldString.isEmpty()) {
                    return ToolExecutionResult("Error: edits[$i].old_string is empty", false, toolTitle = toolTitle)
                }
                // [T-offload-placeholder-write-guard] same rule as file_edit:
                // only the replacement text is checked.
                if (ContextOffload.isOffloadPlaceholder(newString)) {
                    AppLogger.warning("MultiEdit", "REFUSED offload-placeholder edit path=$path index=$i bytes=${newString.length}")
                    return ToolExecutionResult(
                        ContextOffload.placeholderWriteRefusal("new_string", path),
                        false, toolTitle = toolTitle,
                    )
                }
                edits.add(
                    MultiEditPolicy.Edit(
                        oldString = oldString,
                        newString = newString,
                        replaceAll = o.optBoolean("replace_all", false),
                    ),
                )
            }

            // T219: read-only mount guard — see FileWriteTool for rationale.
            if (PRootKernel.isLinuxPathUnderReadOnlyMount(path)) {
                return ToolExecutionResult(
                    "Error: $path is inside a read-only mounted folder and cannot be modified. " +
                        "Toggle writability in Settings → Mount External Folders if this is a mistake.",
                    false, toolTitle = toolTitle,
                )
            }

            // T123: per-session resolver — same as file_edit.
            val file = PRootKernel.resolveSessionHostPath(sessionId, path, context)
                ?: return ToolExecutionResult("Error: Cannot resolve path: $path", false, toolTitle = toolTitle)

            if (!file.exists()) {
                return ToolExecutionResult("Error: File not found: $path", false, toolTitle = toolTitle)
            }

            try {
                FileToolIO.run("Editing $path", writes = true) {
                    edit(file, path, edits, toolTitle, context)
                }
            } catch (e: FileToolIO.TimedOut) {
                ToolExecutionResult("Error: ${e.message}", false, toolTitle = toolTitle, timedOut = true)
            } catch (e: FileToolIO.OutOfMemory) {
                ToolExecutionResult(
                    "Error: ${e.message} Use the shell (e.g. sed or a script) for large files.",
                    false, toolTitle = toolTitle,
                )
            }
        } catch (e: Exception) {
            ToolExecutionResult("Error editing file: ${e.message}", false)
        }
    }

    /** Apply the edit batch to [file]; writes only when every edit matched. */
    internal fun edit(
        file: java.io.File,
        path: String,
        edits: List<MultiEditPolicy.Edit>,
        toolTitle: String,
        /** [Doro fusion / checkpoint] Snapshot the old content before overwriting. */
        context: android.content.Context? = null,
    ): ToolExecutionResult {
        val size = file.length()
        if (size > FileToolIO.MAX_EDIT_BYTES) {
            return ToolExecutionResult(
                "Error: $path is $size bytes; multi_edit handles files up to ${FileToolIO.MAX_EDIT_BYTES} bytes. " +
                    "Use the shell (e.g. sed or a script) for larger files.",
                false, toolTitle = toolTitle,
            )
        }
        val content = file.readText()
        return when (val res = MultiEditPolicy.apply(content, edits)) {
            is MultiEditPolicy.Result.Fail -> {
                val which = if (res.index >= 0) "edit #${res.index + 1}: " else ""
                ToolExecutionResult(
                    "Error: $which${res.message}. Nothing was written to $path.",
                    false, toolTitle = toolTitle,
                )
            }
            is MultiEditPolicy.Result.Ok -> {
                if (res.text != content) {
                    com.openminis.app.checkpoint.CheckpointStore.snapshotIfExists(context, path, file)
                    file.writeText(res.text)
                }
                ToolExecutionResult(
                    "Edited $path (${edits.size} edit(s), ${res.replacements} replacement(s), ${res.text.length} bytes)",
                    true, toolTitle = toolTitle,
                )
            }
        }
    }
}
