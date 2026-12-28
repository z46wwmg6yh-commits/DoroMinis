/*
 * SPDX-License-Identifier: GPL-3.0-only
 * Presentation-only adaptation inspired by RikkaMinis (GPL-3.0):
 * Source: Filterrr/RikkaMinis-Ubuntu (derived from logicflow-GYW/RikkaMinis),
 * ui/chat/ChatHistoryDrawer.kt.
 * Local reference: rikka-ubuntu/src/android/app/src/main/java/com/openminis/app/ui/chat/.
 * Uses the host MaterialTheme and resources, not Rikka's project/draft/theme models.
 * See LICENSE.
 */
package com.openminis.app.ui.chat

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalDrawerSheet
import androidx.compose.material3.FilterChip
import androidx.compose.material3.NavigationDrawerItem
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.openminis.app.R

/**
 * Reusable drawer CONTENT, not a navigation host. Mount in ModalNavigationDrawer's
 * drawerContent; the owner supplies DrawerState, animations and gesture policy.
 * [isOpen] must mirror that state so a closed, still-composed drawer never steals
 * Back. Scrim dismissal belongs to the host. Search is hoisted and survives/hides
 * exactly as the owner chooses; this component never changes it on navigation.
 *
 * Only caller-supplied visible rows are searched (title/preview, not transcripts).
 * On row/new-chat clicks, [onClose] is invoked before the navigation callback.
 * No session is created here. The host must reuse its existing draft/new-chat
 * funnel and preserve the old list, settings, network and terminal entry points.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SessionHistoryDrawer(
    sessions: List<SessionDrawerItem>,
    currentSessionId: String?,
    query: String,
    isOpen: Boolean,
    onQueryChange: (String) -> Unit,
    onSessionClick: (String) -> Unit,
    onNewChat: () -> Unit,
    onClose: () -> Unit,
    modifier: Modifier = Modifier,
    projects: List<Pair<String, String>> = emptyList(),
) {
    BackHandler(enabled = isOpen, onBack = onClose)
    var selectedProjectId by androidx.compose.runtime.saveable.rememberSaveable { androidx.compose.runtime.mutableStateOf<String?>(null) }
    // [Doro fusion] Sort order toggle: recent first (default) or name A→Z.
    // Persisted with rememberSaveable so the drawer keeps the choice while the
    // app is alive (it is presentation state, not a setting).
    var sortByName by androidx.compose.runtime.saveable.rememberSaveable { androidx.compose.runtime.mutableStateOf(false) }
    // [Doro fusion / sidebar orchestration] "Only sessions that belong to a project".
    var projectOnly by androidx.compose.runtime.saveable.rememberSaveable { androidx.compose.runtime.mutableStateOf(false) }
    val scopedSessions = if (projectOnly) projectOnlySessions(sessions) else sessions
    val filteredSessions = filterSessionDrawerItems(scopedSessions, query, selectedProjectId)
    val visibleSessions = if (sortByName) drawerSortByName(filteredSessions) else filteredSessions
    val newChatLabel = stringResource(R.string.new_chat)

    ModalDrawerSheet(modifier = modifier) {
        Column(Modifier.fillMaxHeight()) {
            Row(
                modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                TextButton(onClick = {
                    onClose()
                    onNewChat()
                }) {
                    Icon(Icons.Default.Add, contentDescription = null)
                    Text(newChatLabel, modifier = Modifier.padding(start = 8.dp))
                }
                Spacer(Modifier.weight(1f))
                IconButton(onClick = onClose) {
                    Icon(
                        Icons.Default.Close,
                        contentDescription = stringResource(R.string.common_close),
                    )
                }
            }
            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp)) {
                OutlinedTextField(
                    value = query,
                    onValueChange = onQueryChange,
                    modifier = Modifier.weight(1f),
                    label = { Text(stringResource(R.string.search_chats_placeholder)) },
                    singleLine = true,
                )
                // [Doro fusion] One-tap clear of the search box.
                if (query.isNotEmpty()) {
                    TextButton(onClick = { onQueryChange("") }) {
                        Text(stringResource(R.string.search_clear))
                    }
                }
            }
            if (projects.isNotEmpty()) {
                Row(
                    modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState())
                        .padding(horizontal = 12.dp),
                ) {
                    FilterChip(
                        selected = selectedProjectId == null,
                        onClick = { selectedProjectId = null },
                        label = { Text(stringResource(R.string.projects_filter_all)) },
                        modifier = Modifier.padding(end = 6.dp),
                    )
                    projects.forEach { (id, name) ->
                        // [Doro fusion] Show how many conversations are in each project.
                        val count = sessions.count { it.projectId == id }
                        FilterChip(
                            selected = selectedProjectId == id,
                            onClick = { selectedProjectId = id },
                            label = { Text(name.take(12) + " · " + count, maxLines = 1) },
                            modifier = Modifier.padding(end = 6.dp),
                        )
                    }
                }
            }
            // [Doro fusion] Sort toggle row (recent / name).
            Row(
                modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 2.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    stringResource(if (sortByName) R.string.drawer_sort_name else R.string.drawer_sort_recent),
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.weight(1f),
                )
                TextButton(onClick = { sortByName = !sortByName }) {
                    Text(stringResource(if (sortByName) R.string.drawer_sort_switch_to_recent else R.string.drawer_sort_switch_to_name))
                }
                TextButton(onClick = { projectOnly = !projectOnly }) {
                    Text(stringResource(if (projectOnly) R.string.drawer_project_only_on else R.string.drawer_project_only_off))
                }
            }
            HorizontalDivider()
            LazyColumn(
                modifier = Modifier.weight(1f).fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                if (visibleSessions.isEmpty()) {
                    item {
                        Text(
                            text = if (query.isBlank()) {
                                stringResource(R.string.no_sessions)
                            } else {
                                stringResource(R.string.search_no_results, query.trim())
                            },
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.fillMaxWidth().padding(24.dp),
                        )
                    }
                }
                items(visibleSessions, key = { it.id }) { session ->
                    NavigationDrawerItem(
                        selected = session.id == currentSessionId,
                        onClick = {
                            onClose()
                            onSessionClick(session.id)
                        },
                        label = {
                            Column {
                                Text(
                                    text = session.title?.takeIf { it.isNotBlank() } ?: newChatLabel,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                                session.preview?.takeIf { it.isNotBlank() }?.let { preview ->
                                    Text(
                                        text = preview,
                                        style = MaterialTheme.typography.bodySmall,
                                        maxLines = 2,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                }
                            }
                        },
                        modifier = Modifier.padding(horizontal = 12.dp),
                    )
                }
            }
        }
    }
}
