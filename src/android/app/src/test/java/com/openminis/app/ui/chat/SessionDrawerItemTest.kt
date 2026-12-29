/* SPDX-License-Identifier: GPL-3.0-only; see LICENSE. */
package com.openminis.app.ui.chat

import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import com.openminis.app.data.db.ChatSessionEntity
import com.openminis.app.ui.sessions.visibleTopLevelSessions

class SessionDrawerItemTest {
    @Test
    fun homeAndDrawerVisibilityHideChildrenWithoutReorderingParents() {
        fun session(id: String, parent: String? = null) = ChatSessionEntity(
            id = id, modelId = "", createdAt = 0L, updatedAt = 0L,
            parentSessionId = parent,
        )
        val sessions = listOf(
            session("parent-b"), session("child", "parent-b"),
            session("parent-a"), session("orphan-child", "missing"),
        )
        assertEquals(
            listOf("parent-b", "parent-a"),
            visibleTopLevelSessions(sessions).map { it.id },
        )
        assertTrue(visibleTopLevelSessions(emptyList()).isEmpty())
    }

    private val rows = listOf(
        SessionDrawerItem("second", "Build NOTES", "Drawer review"),
        SessionDrawerItem("first", "中文会话", "构建检查"),
        SessionDrawerItem("untitled"),
    )

    @Test
    fun blankQueryPreservesCallerListAndOrder() {
        assertSame(rows, filterSessionDrawerItems(rows, ""))
        assertSame(rows, filterSessionDrawerItems(rows, " \t\n"))
    }

    @Test
    fun searchTrimsQueryAndIgnoresCase() {
        assertEquals(listOf(rows[0]), filterSessionDrawerItems(rows, "  notes "))
        assertEquals(listOf(rows[0]), filterSessionDrawerItems(rows, "DRAWER"))
    }

    @Test
    fun searchesUnicodeTitlesAndPreviews() {
        assertEquals(listOf(rows[1]), filterSessionDrawerItems(rows, "中文"))
        assertEquals(listOf(rows[1]), filterSessionDrawerItems(rows, "构建"))
    }

    @Test
    fun matchingRowsKeepCallerOrderAndOriginalData() {
        val shared = rows.map { it.copy(preview = "shared") }
        assertEquals(shared, filterSessionDrawerItems(shared, "shared"))
        assertEquals("Build NOTES", rows[0].title)
    }

    @Test
    fun noMatchNullFieldsAndEmptyInputAreSafe() {
        assertTrue(filterSessionDrawerItems(rows, "missing").isEmpty())
        assertTrue(filterSessionDrawerItems(listOf(rows[2]), "null").isEmpty())
        assertTrue(filterSessionDrawerItems(emptyList(), "notes").isEmpty())
    }

    @Test
    fun queryIsLiteralNotRegex() {
        val literal = SessionDrawerItem("literal", "a[b].*")
        assertEquals(listOf(literal), filterSessionDrawerItems(listOf(literal), "[b].*"))
        assertTrue(filterSessionDrawerItems(rows, ".*").isEmpty())
    }

    @Test
    fun projectOnlyKeepsSessionsThatBelongToAProject() {
        val list = listOf(
            SessionDrawerItem("a", "A", projectId = "p1"),
            SessionDrawerItem("b", "B"),
            SessionDrawerItem("c", "C", projectId = ""),
            SessionDrawerItem("d", "D", projectId = "p2"),
        )
        assertEquals(listOf("a", "d"), projectOnlySessions(list).map { it.id })
        assertTrue(projectOnlySessions(emptyList()).isEmpty())
    }

    @Test
    fun ownerFilterHidesOtherAccountsSessionsButKeepsLegacyRows() {
        fun s(id: String, owner: String?) = ChatSessionEntity(
            id = id, modelId = "", createdAt = 0L, updatedAt = 0L, owner = owner,
        )
        val rows = listOf(s("a", "acct-A"), s("b", "acct-B"), s("c", null))
        assertEquals(listOf("a", "c"), visibleTopLevelSessions(rows, "acct-A").map { it.id })
        assertEquals(listOf("b", "c"), visibleTopLevelSessions(rows, "acct-B").map { it.id })
        assertEquals(3, visibleTopLevelSessions(rows, null).size)
    }

    @Test
    fun sortByNameIsCaseInsensitiveAndKeepsBlankTitles() {
        val list = listOf(
            SessionDrawerItem("1", "banana"),
            SessionDrawerItem("2", "Apple"),
            SessionDrawerItem("3", null),
        )
        assertEquals(listOf("2", "1", "3"), drawerSortByName(list).map { it.id })
    }
}
