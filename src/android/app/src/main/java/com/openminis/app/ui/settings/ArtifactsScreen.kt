package com.openminis.app.ui.settings

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.openminis.app.R
import com.openminis.app.artifacts.ArtifactRootKind
import com.openminis.app.artifacts.ArtifactSnapshotPolicy
import com.openminis.app.artifacts.ArtifactSnapshotService
import com.openminis.app.data.db.AppDatabase
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * [Doro fusion / Rikka artifacts center] READ-ONLY snapshot page.
 *
 * The user picks an existing project root or session workspace and explicitly
 * asks for a snapshot. The page lists current files with size, mtime and a
 * SHA-256 digest, bounded by ArtifactSnapshotPolicy. There is no write,
 * delete, rollback, version history or export button, no database table and
 * no network call. A listed file is only a file present now — the page says
 * so instead of calling old files results of the latest conversation.
 */
@Composable
fun ArtifactsScreen(onBack: () -> Unit) {
    val context = LocalContext.current
    val filesDir = context.applicationContext.filesDir
    val scope = rememberCoroutineScope()

    var roots by remember { mutableStateOf<List<ArtifactSnapshotService.RootRef>>(emptyList()) }
    var selected by remember { mutableStateOf<ArtifactSnapshotService.RootRef?>(null) }
    var snapshot by remember { mutableStateOf<ArtifactSnapshotPolicy.Snapshot?>(null) }
    var loadingRoots by remember { mutableStateOf(true) }
    var scanning by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }

    fun loadRoots() {
        scope.launch {
            loadingRoots = true
            error = null
            val result = runCatching {
                withContext(Dispatchers.IO) {
                    val projectDao = AppDatabase.getInstance(context.applicationContext).projectDao()
                    val projects = projectDao.listActive()
                    val projectRoots = projects.mapNotNull { p ->
                        ArtifactSnapshotService.projectRoot(filesDir, p.id, p.name)
                    }
                    projectRoots + ArtifactSnapshotService.discoverSessionRoots(filesDir)
                }
            }
            result.onSuccess { list ->
                roots = list
                if (selected == null || list.none { it.id == selected?.id && it.kind == selected?.kind }) {
                    selected = list.firstOrNull()
                }
            }.onFailure {
                roots = emptyList()
                error = it::class.simpleName ?: "error"
            }
            loadingRoots = false
        }
    }

    fun takeSnapshot(root: ArtifactSnapshotService.RootRef) {
        scope.launch {
            scanning = true
            error = null
            snapshot = null
            val result = runCatching {
                withContext(Dispatchers.IO) { ArtifactSnapshotService.snapshot(root) }
            }
            result.onSuccess { snapshot = it }
                .onFailure {
                    snapshot = null
                    error = it::class.simpleName ?: "error"
                }
            scanning = false
        }
    }

    LaunchedEffect(Unit) { loadRoots() }

    SettingsScaffold(title = stringResource(R.string.artifact_center_title), onBack = onBack) {
        SettingsSection(
            header = stringResource(R.string.artifact_center_section_roots),
            footer = stringResource(R.string.artifact_center_roots_footer),
        ) {
            Column(Modifier.fillMaxWidth().padding(16.dp)) {
                TextButton(onClick = { loadRoots() }) {
                    Text(stringResource(R.string.artifact_center_rescan))
                }
                if (loadingRoots) Text(stringResource(R.string.artifact_center_loading))
                if (roots.isEmpty() && !loadingRoots) {
                    Text(stringResource(R.string.artifact_center_no_roots))
                }
                for (root in roots) {
                    val active = selected?.id == root.id && selected?.kind == root.kind
                    val tag = if (root.kind == ArtifactRootKind.PROJECT_ROOT) {
                        stringResource(R.string.artifact_center_kind_project)
                    } else {
                        stringResource(R.string.artifact_center_kind_session)
                    }
                    TextButton(onClick = {
                        selected = root
                        snapshot = null
                        error = null
                    }) {
                        Text((if (active) "● " else "○ ") + "[" + tag + "] " + root.label)
                    }
                }
                val current = selected
                if (current != null) {
                    Button(
                        enabled = !scanning,
                        modifier = Modifier.padding(top = 8.dp),
                        onClick = { takeSnapshot(current) },
                    ) {
                        Text(stringResource(R.string.artifact_center_take_snapshot))
                    }
                }
            }
        }

        SettingsSection(header = stringResource(R.string.artifact_center_section_snapshot)) {
            Column(Modifier.fillMaxWidth().padding(16.dp)) {
                if (scanning) Text(stringResource(R.string.artifact_center_scanning))
                if (error != null) Text(stringResource(R.string.artifact_center_error, error ?: ""))
                val snap = snapshot
                if (snap == null) {
                    if (!scanning) Text(stringResource(R.string.artifact_center_pick))
                } else {
                    Text(stringResource(R.string.artifact_center_snapshot_header, snap.rootLabel))
                    Text(
                        stringResource(
                            R.string.artifact_center_snapshot_meta,
                            ArtifactSnapshotPolicy.formatTimestamp(snap.generatedAt),
                            snap.entries.size,
                            ArtifactSnapshotPolicy.formatBytes(snap.totalBytes),
                        ),
                    )
                    Text(stringResource(R.string.artifact_center_snapshot_digest, snap.snapshotDigest))
                    if (snap.truncated) Text(stringResource(R.string.artifact_center_truncated))
                    if (snap.skippedDirectories > 0 || snap.skippedOversizeDirs > 0 || snap.skippedSymlinks > 0) {
                        Text(
                            stringResource(
                                R.string.artifact_center_skipped,
                                snap.skippedDirectories,
                                snap.skippedOversizeDirs,
                                snap.skippedSymlinks,
                            ),
                        )
                    }
                    if (snap.hashBudgetExhausted) Text(stringResource(R.string.artifact_center_hash_budget))
                    if (snap.entries.isEmpty()) {
                        Text(stringResource(R.string.artifact_center_empty), modifier = Modifier.padding(top = 8.dp))
                    }
                    Text(
                        stringResource(R.string.artifact_center_entries_header, snap.entries.size),
                        modifier = Modifier.padding(top = 12.dp),
                    )
                    for (entry in ArtifactSnapshotPolicy.byNewest(snap.entries)) {
                        Column(Modifier.fillMaxWidth().padding(top = 8.dp)) {
                            Text(entry.relativePath)
                            Text(
                                ArtifactSnapshotPolicy.formatBytes(entry.sizeBytes) +
                                    " · " + ArtifactSnapshotPolicy.formatTimestamp(entry.lastModifiedMs),
                            )
                            when {
                                entry.sha256.isEmpty() ->
                                    Text(stringResource(R.string.artifact_center_hash_missing))
                                !entry.hashComplete ->
                                    Text(
                                        stringResource(
                                            R.string.artifact_center_hash_partial,
                                            ArtifactSnapshotPolicy.shortDigest(entry.sha256),
                                        ),
                                    )
                                else ->
                                    Text(stringResource(R.string.artifact_center_hash_full, ArtifactSnapshotPolicy.shortDigest(entry.sha256, 16)))
                            }
                        }
                    }
                }
            }
        }
    }
}
