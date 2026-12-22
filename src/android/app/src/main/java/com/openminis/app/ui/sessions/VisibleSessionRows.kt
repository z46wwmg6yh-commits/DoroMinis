/* SPDX-License-Identifier: GPL-3.0-only; see LICENSE. */
package com.openminis.app.ui.sessions

import com.openminis.app.data.db.ChatSessionEntity

/** Shared home-list/drawer visibility policy; preserve the source's ordering. */
internal fun visibleTopLevelSessions(rows: List<ChatSessionEntity>): List<ChatSessionEntity> =
    rows.filter { !it.isChild }
