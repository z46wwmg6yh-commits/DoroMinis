package com.openminis.app.security

/**
 * [Doro fusion / Ultra] Session permission tier — a session-wide safety gate
 * that is checked at the real tool dispatch entry (`ChatViewModel.executeTool`)
 * before any existing gate runs.
 *
 * It does NOT replace or widen anything the host already does:
 *  - `STANDARD` (the default) adds no check at all, so an untouched install
 *    behaves exactly as before;
 *  - the existing user_ask / confirmation card pipeline and the P5 UI safety
 *    guard keep running exactly as they did;
 *  - a tier can only REMOVE capabilities or ask the user, never grant more.
 *
 * The classification is a read-only allowlist: a tool name this file does not
 * know is treated as capable of changing state, so `READ_ONLY` blocks it and
 * `CONFIRM` asks about it. A future tool therefore fails closed in the strict
 * tiers instead of slipping through as "unknown".
 */
enum class SessionPermissionMode(val wire: String) {
    /** Only the read-only allowlist may run; every other call is refused. */
    READ_ONLY("read_only"),

    /** Anything outside the read-only allowlist needs an explicit allow card. */
    CONFIRM("confirm"),

    /** Host behaviour unchanged (still subject to every existing host gate). */
    STANDARD("standard"),
    ;

    companion object {
        val DEFAULT = STANDARD

        fun parse(raw: String?): SessionPermissionMode {
            val w = raw?.trim()?.lowercase()?.replace('-', '_') ?: return DEFAULT
            return entries.firstOrNull { it.wire == w } ?: DEFAULT
        }
    }
}

enum class SessionPermissionDecision { ALLOW, CONFIRM, BLOCK }

object SessionPermissionPolicy {

    /**
     * Tools that read only. Anything not listed — including all device tools,
     * shell_execute, file_write/file_edit, browser_use, ui_action, memory
     * writes, delegation and the local goal note tool — counts as state
     * changing. `user_ask` is listed because it is the user's own channel and
     * asking is always allowed.
     */
    val READ_ONLY_SAFE: Set<String> = setOf(
        "file_read",
        "read_image",
        "memory_get",
        "ui_read",
        "web_search",
        "translate_text",
        "user_ask",
        // [Doro fusion / code graph] read-only symbol scan over the workspace.
        "code_graph",
    )

    fun isReadOnlyTool(toolName: String): Boolean = toolName in READ_ONLY_SAFE

    fun decision(mode: SessionPermissionMode, toolName: String): SessionPermissionDecision = when {
        mode == SessionPermissionMode.STANDARD -> SessionPermissionDecision.ALLOW
        isReadOnlyTool(toolName) -> SessionPermissionDecision.ALLOW
        mode == SessionPermissionMode.READ_ONLY -> SessionPermissionDecision.BLOCK
        else -> SessionPermissionDecision.CONFIRM
    }
}
