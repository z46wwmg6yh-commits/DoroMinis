/*
 * SPDX-License-Identifier: GPL-3.0-only
 * Presentation-only adaptation inspired by RikkaMinis (GPL-3.0):
 * Source: Filterrr/RikkaMinis-Ubuntu (derived from logicflow-GYW/RikkaMinis),
 * ui/chat/ChatHistoryDrawer.kt and DrawerSessionFilter.kt.
 * Local reference: rikka-ubuntu/src/android/app/src/main/java/com/openminis/app/ui/chat/.
 * No project, draft, repository or theme-specific code is imported. See LICENSE.
 */
package com.openminis.app.ui.chat

/**
 * A caller-prepared visible session. IDs must be unique and stable.
 * The caller owns visibility (including hiding child sessions), ordering and any
 * localized fallback title. This type deliberately has no persistence dependency.
 */
data class SessionDrawerItem(
    val id: String,
    val title: String? = null,
    val preview: String? = null,
)

/** Local title/preview search only; does not perform full-transcript search. */
internal fun filterSessionDrawerItems(
    sessions: List<SessionDrawerItem>,
    query: String,
): List<SessionDrawerItem> {
    val needle = query.trim()
    if (needle.isEmpty()) return sessions
    return sessions.filter { item ->
        item.title.orEmpty().contains(needle, ignoreCase = true) ||
            item.preview.orEmpty().contains(needle, ignoreCase = true)
    }
}
