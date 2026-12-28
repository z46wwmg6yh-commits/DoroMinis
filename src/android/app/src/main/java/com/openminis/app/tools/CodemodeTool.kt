package com.openminis.app.tools

import android.content.Context
import com.openminis.app.data.model.AgentToolDefinition
import com.openminis.app.data.model.AgentToolParam
import com.openminis.app.sandbox.CodemodeSandbox
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import org.json.JSONObject

/**
 * [Doro fusion / Ultra codemode] The codemode entry tool: run several tool
 * calls inside ONE JavaScript (ES5) program and return only its final value.
 *
 * Context economy is the point: nested `tools.<name>(...)` results come back
 * into the script as strings and NEVER enter the conversation. What the model
 * sees is this tool's own toolResult — the serialized script return value. A
 * multi-step aggregation (read 10 files, keep 3 lines) costs one result slot
 * instead of ten.
 *
 * Off by default ([AgentToolSwitch.CODEMODE]): it lets the model run code that
 * calls other tools, so the user turns it on in Settings › Agent tools.
 *
 * Self-recursion is refused: a script calling this tool again would park one
 * IO thread per nesting level in the bridge's runBlocking (a deep nest
 * deadlocks the pool, and Stop cannot reach parked threads). The bridge
 * answers with an honest, model-actionable refusal instead.
 *
 * Permission pipeline: every nested call goes through the [invoke] function the
 * dispatcher injects — the SAME `executeTool` path a model tool-call takes
 * (session permission gate, guards, output policy). The sandbox never executes
 * a tool by itself.
 */
object CodemodeTool {

    const val NAME = "execute_code_js"

    private const val DEFAULT_TIMEOUT_S = 60L
    private const val MAX_TIMEOUT_S = 300L
    private const val MAX_OUTPUT_CHARS = 16 * 1024

    fun definition(): AgentToolDefinition = AgentToolDefinition(
        name = NAME,
        description = "Run MULTIPLE tool calls inside one JavaScript (ES5) program and return only its final value. " +
            "Use for multi-step aggregation tasks — e.g. read 10 files and keep 3 matching lines, or fetch several " +
            "pages and combine one field: the intermediate tool results stay OUT of the conversation, so the only " +
            "cost is this call's return value. Call session tools as tools.<name>(args) with a JSON object argument " +
            "(tools.file_read({\"path\": \"/var/minis/workspace/a.txt\"})); a failed call answers \"ERROR: ...\" and " +
            "the script decides what to do. The script MUST `return` its final value (top-level return works); " +
            "JSON.parse/JSON.stringify and standard globals are available. No print/console — there is no output " +
            "channel besides the return value. JavaScript only; for shell work use shell_execute.",
        parameters = mapOf(
            "tool_title" to AgentToolParam("string", "A concise 5-10 word summary shown to the user."),
            "code" to AgentToolParam(
                "string",
                "JavaScript (ES5) source. Body of an implicit function — use `return value;` for the result. " +
                    "Call tools via tools.<name>({...}); each call returns the tool's output string.",
            ),
            "timeout_seconds" to AgentToolParam(
                "integer",
                "Wall-clock cap for the script, 1-300 (default $DEFAULT_TIMEOUT_S).",
            ),
        ),
        required = listOf("tool_title", "code"),
        propertyOrdering = listOf("tool_title", "code", "timeout_seconds"),
    )

    /**
     * Dispatch entry. [invoke] is the tool executor the dispatcher injects (the
     * same shape every model tool-call takes). [callableNames] is what `tools.*`
     * resolves to — the executor itself stays the authority (a gated-off or
     * unknown name answers its own honest error inside the script).
     */
    suspend fun execute(
        argsJson: String,
        context: Context,
        callableNames: Set<String>,
        invoke: suspend (name: String, argsJson: String) -> ToolExecutionResult,
    ): ToolExecutionResult {
        val args = runCatching { JSONObject(argsJson) }.getOrNull() ?: JSONObject()
        val toolTitle = args.optString("tool_title", NAME).ifBlank { NAME }
        if (!AgentToolSwitch.CODEMODE.isEnabled(context)) {
            return ToolExecutionResult(
                "The $NAME tool is disabled in this app's settings and cannot be used. " +
                    "Do not try it again in this conversation; continue without it, " +
                    "or tell the user it is turned off if the task requires it.",
                false,
                toolTitle = toolTitle,
            )
        }
        val code = args.optString("code").ifBlank { args.optString("script") }
        if (code.isBlank()) {
            return ToolExecutionResult("code required", false, toolTitle = toolTitle)
        }
        val timeoutSeconds = args.optLong("timeout_seconds", DEFAULT_TIMEOUT_S)
            .coerceIn(1L, MAX_TIMEOUT_S)
        val allowed = callableNames - NAME
        val sandbox = CodemodeSandbox(
            host = ExecutorBridge(invoke, allowed),
            limits = CodemodeSandbox.Limits(timeoutMs = timeoutSeconds * 1000),
        )
        return kotlinx.coroutines.withContext(Dispatchers.IO) {
            // The sandbox runs synchronously on THIS IO thread, so marking it
            // here is what lets the bridge below recognize a script thread.
            NestingGuard.enter()
            try {
                val run = sandbox.run(code)
                val error = run.error
                val valueJson = run.valueJson
                when {
                    error != null -> ToolExecutionResult(
                        error,
                        false,
                        toolTitle = toolTitle,
                        timedOut = run.timedOut,
                    )
                    valueJson == null -> ToolExecutionResult(
                        "(no return value after ${run.toolCalls} tool calls) — a codemode script must `return` its result.",
                        true,
                        toolTitle = toolTitle,
                    )
                    else -> ToolExecutionResult(
                        valueJson.take(MAX_OUTPUT_CHARS),
                        true,
                        toolTitle = toolTitle,
                    )
                }
            } finally {
                NestingGuard.exit()
            }
        }
    }

    /**
     * Defense-in-depth against codemode self-recursion: how many sandbox
     * frames are running on THIS thread. The Rhino interpreter runs
     * synchronously on the thread that called [CodemodeSandbox.run], and the
     * bridge's runBlocking parks that very thread per nested tool call — so a
     * script thread starting another codemode frame is the exact shape that
     * parks one IO thread per level. Internal for the guard tests.
     */
    internal object NestingGuard {
        private val depth = ThreadLocal.withInitial { 0 }

        fun enter() {
            depth.set(depth.get() + 1)
        }

        fun exit() {
            val next = depth.get() - 1
            if (next <= 0) {
                // Frame stack empty again: drop the ThreadLocal mapping instead
                // of parking a boxed 0 in it — the IO pool recycles its threads
                // for the app's lifetime.
                depth.remove()
            } else {
                depth.set(next)
            }
        }

        /** True while this thread executes inside a codemode sandbox frame. */
        fun insideScript(): Boolean = depth.get() > 0
    }

    /**
     * The honest refusal the bridge returns for a nested codemode attempt.
     * Model-actionable on purpose: the self-rescue is to inline the logic.
     */
    internal fun nestingRefusal(): String =
        "ERROR: codemode nesting is not supported — inline the logic in one script"

    /**
     * [CodemodeSandbox.ToolHost] backed by the injected executor. Blocks the
     * Rhino thread per call (the sandbox runs on Dispatchers.IO) — EXCEPT for
     * a re-entrant codemode attempt, which is refused without parking anything.
     */
    internal class ExecutorBridge(
        private val invoke: suspend (name: String, argsJson: String) -> ToolExecutionResult,
        private val allowed: Set<String>,
    ) : CodemodeSandbox.ToolHost {

        override fun callableToolNames(): Set<String> = allowed

        override fun callTool(name: String, argsJson: String): String {
            // This thread is inside a sandbox frame, so a call to the ENTRY
            // TOOL would start a SECOND codemode frame — the shape that parks
            // one IO thread per level in runBlocking and deadlocks the pool.
            // Refuse it honestly; ordinary nested tool calls are unaffected.
            if (name == NAME && NestingGuard.insideScript()) return nestingRefusal()
            val result = runBlocking { invoke(name, argsJson) }
            return if (result.success) result.output else "ERROR: ${result.output}"
        }
    }
}
