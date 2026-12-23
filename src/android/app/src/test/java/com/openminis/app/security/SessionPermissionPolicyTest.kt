package com.openminis.app.security

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * [Doro fusion / Ultra session permission] Pure JVM tests — DECLARED ONLY, not
 * run this round. They pin the safety direction of the tier gate: the default
 * tier adds nothing, a stricter tier can only refuse or ask, and an unknown
 * tool name fails closed instead of slipping through as read-only.
 */
class SessionPermissionPolicyTest {

    @Test
    fun `missing or garbage wire falls back to standard`() {
        assertEquals(SessionPermissionMode.STANDARD, SessionPermissionMode.parse(null))
        assertEquals(SessionPermissionMode.STANDARD, SessionPermissionMode.parse(""))
        assertEquals(SessionPermissionMode.STANDARD, SessionPermissionMode.parse("whatever"))
        assertEquals(SessionPermissionMode.READ_ONLY, SessionPermissionMode.parse("read-only"))
        assertEquals(SessionPermissionMode.CONFIRM, SessionPermissionMode.parse(" CONFIRM "))
    }

    @Test
    fun `standard allows everything, including mutating tools`() {
        for (tool in listOf(
            "shell_execute", "file_write", "file_edit", "browser_use", "ui_action",
            "memory_write", "subagent_task", "goal_plan", "file_read", "some_future_tool",
        )) {
            assertEquals(
                "standard must not add a gate for $tool",
                SessionPermissionDecision.ALLOW,
                SessionPermissionPolicy.decision(SessionPermissionMode.STANDARD, tool),
            )
        }
    }

    @Test
    fun `read only allows the read allowlist and refuses the rest`() {
        for (tool in SessionPermissionPolicy.READ_ONLY_SAFE) {
            assertEquals(
                SessionPermissionDecision.ALLOW,
                SessionPermissionPolicy.decision(SessionPermissionMode.READ_ONLY, tool),
            )
        }
        for (tool in listOf(
            "shell_execute", "file_write", "file_edit", "browser_use", "ui_action",
            "memory_write", "memory_update", "memory_delete", "subagent_task",
            "delegate_task", "goal_plan", "a_device_tool", "brand_new_tool",
        )) {
            assertEquals(
                "$tool must be refused in read only",
                SessionPermissionDecision.BLOCK,
                SessionPermissionPolicy.decision(SessionPermissionMode.READ_ONLY, tool),
            )
        }
    }

    @Test
    fun `confirm asks for everything outside the read allowlist`() {
        assertEquals(
            SessionPermissionDecision.ALLOW,
            SessionPermissionPolicy.decision(SessionPermissionMode.CONFIRM, "file_read"),
        )
        // Unknown names fail closed: ask, never silently allow.
        for (tool in listOf(
            "shell_execute", "file_write", "ui_action", "goal_plan", "brand_new_tool",
        )) {
            assertEquals(
                SessionPermissionDecision.CONFIRM,
                SessionPermissionPolicy.decision(SessionPermissionMode.CONFIRM, tool),
            )
        }
    }

    @Test
    fun `the ask card itself is never gated and classification is a closed allowlist`() {
        assertTrue(SessionPermissionPolicy.isReadOnlyTool("user_ask"))
        assertFalse(SessionPermissionPolicy.isReadOnlyTool("shell_execute"))
        assertFalse(SessionPermissionPolicy.isReadOnlyTool("new_tool_never_listed"))
    }
}
