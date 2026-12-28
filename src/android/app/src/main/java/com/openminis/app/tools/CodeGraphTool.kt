package com.openminis.app.tools

import android.content.Context
import com.openminis.app.codegraph.CodeGraphPolicy
import com.openminis.app.data.model.AgentToolDefinition
import com.openminis.app.data.model.AgentToolParam
import com.openminis.app.sandbox.PRootKernel
import org.json.JSONObject
import java.io.File

/**
 * [Doro fusion / Ultra codemode family] `code_graph` — build a small,
 * read-only symbol index for one workspace path and answer "where is X
 * defined" without shelling out to grep.
 *
 * Regex based (hint, not a compiler fact). Bounded: max 400 source files,
 * 200 KB per file, 4000 symbols, 60 lines of output by default. Uses the same
 * per-session path resolver as file_read; no shell, no network.
 */
object CodeGraphTool {
    const val NAME = "code_graph"
    private const val MAX_DEPTH = 8

    fun definition(): AgentToolDefinition = AgentToolDefinition(
        name = NAME,
        description = "Search a lightweight local code-symbol index (functions, methods, classes, types) for one " +
            "workspace file or directory. Regex based (a hint, not a compiler), read-only, returns " +
            "`path:line kind name` lines. Use it to find where something is defined before file_read.",
        parameters = mapOf(
            "tool_title" to AgentToolParam("string", "A concise 5-10 word summary (e.g. 'Find ChatViewModel definition')."),
            "path" to AgentToolParam("string", "Absolute Linux path to a source file or directory to scan"),
            "query" to AgentToolParam("string", "Case-insensitive substring of the symbol name; omit to list symbols in file order"),
            "limit" to AgentToolParam("integer", "Max symbols to return (1-200, default ${CodeGraphPolicy.DEFAULT_LIMIT})"),
        ),
        required = listOf("tool_title", "path"),
        propertyOrdering = listOf("tool_title", "path", "query", "limit"),
    )

    fun execute(argsJson: String, sessionId: String, context: Context): ToolExecutionResult {
        return try {
            val args = JSONObject(argsJson)
            val path = args.optString("path", "")
            val query = args.optString("query", "").takeIf { it.isNotBlank() }
            val limit = args.optInt("limit", CodeGraphPolicy.DEFAULT_LIMIT)
            val toolTitle = args.optString("tool_title", NAME)

            if (path.isBlank()) {
                return ToolExecutionResult("Error: 'path' is required", false, toolTitle = toolTitle)
            }
            val root = PRootKernel.resolveSessionHostPath(sessionId, path, context)
                ?: return ToolExecutionResult("Error: Cannot resolve path: $path", false, toolTitle = toolTitle)
            if (!root.exists()) {
                return ToolExecutionResult("Error: Path not found: $path", false, toolTitle = toolTitle)
            }
            val pair = try {
                FileToolIO.run("Code graph: $path", writes = false) { scan(root, path) }
            } catch (e: FileToolIO.TimedOut) {
                return ToolExecutionResult("Error: ${e.message}", false, toolTitle = toolTitle, timedOut = true)
            } catch (e: FileToolIO.OutOfMemory) {
                return ToolExecutionResult("Error: ${e.message} Narrow the path.", false, toolTitle = toolTitle)
            }
            val all = pair.first
            val matched = CodeGraphPolicy.search(all, query, limit)
            val text = if (pair.second == 0) {
                "No indexable source files under $path (kt/java/py/js/ts/go/rs/c/cpp/sh/swift/rb, ≤200KB each)."
            } else CodeGraphPolicy.render(matched, all.size)
            ToolExecutionResult(text, true, toolTitle = toolTitle)
        } catch (e: Exception) {
            ToolExecutionResult("Error: ${e.message}", false, toolTitle = NAME)
        }
    }

    /** Walk [root] and extract symbols. Returns (symbols, filesScanned). */
    private fun scan(root: File, displayBase: String): Pair<List<CodeGraphPolicy.Symbol>, Int> {
        val symbols = ArrayList<CodeGraphPolicy.Symbol>()
        var files = 0
        var filesCapHit = false

        fun displayOf(f: File): String {
            if (f == root) return displayBase
            return displayBase.trimEnd('/') + "/" + f.relativeTo(root).path
        }

        fun visit(f: File, depth: Int) {
            if (symbols.size >= CodeGraphPolicy.MAX_SYMBOLS || files >= CodeGraphPolicy.MAX_FILES) {
                filesCapHit = true
                return
            }
            if (f.isDirectory) {
                if (depth > 0 && CodeGraphPolicy.shouldSkipDir(f.name)) return
                if (depth > MAX_DEPTH) return
                val kids = f.listFiles() ?: return
                for (k in kids.sortedBy { it.name }) visit(k, depth + 1)
                return
            }
            if (!f.isFile) return
            val lang = CodeGraphPolicy.langOf(f.name) ?: return
            if (lang.isEmpty()) return
            val size = f.length()
            if (size <= 0 || size > CodeGraphPolicy.MAX_FILE_BYTES) return
            files++
            val text = runCatching { f.readText() }.getOrNull() ?: return
            for (s in CodeGraphPolicy.extract(displayOf(f), text)) {
                symbols.add(s)
                if (symbols.size >= CodeGraphPolicy.MAX_SYMBOLS) return
            }
        }

        visit(root, 0)
        return symbols to files
    }
}
