/* SPDX-License-Identifier: GPL-3.0-only; see LICENSE. */
package com.openminis.app.ui.sessions

import com.openminis.app.data.db.ChatSessionEntity

/** Shared home-list/drawer visibility policy; preserve the source's ordering. */
internal fun visibleTopLevelSessions(rows: List<ChatSessionEntity>): List<ChatSessionEntity> =
    rows.filter { !it.isChild }

/**
 * [Doro fusion / cloud account] Same, plus: only sessions owned by [owner]
 * (or owner-less legacy rows) are listed. Passing null keeps the old behaviour.
 */
internal fun visibleTopLevelSessions(
    rows: List<ChatSessionEntity>,
    owner: String?,
): List<ChatSessionEntity> =
    rows.filter { !it.isChild && (owner == null || com.openminis.app.account.AccountScope.visible(it.owner, owner)) }
