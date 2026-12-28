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
import com.openminis.app.artifacts.ArtifactVersionPolicy
import com.openminis.app.artifacts.ArtifactVersionStore
import com.openminis.app.data.db.AppDatabase
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * [Doro fusion / Rikka artifacts center] READ-ONLY snapshot page with a local
 * version compare slice.
 *
 * The user picks an existing project root or session workspace and explicitly
 * asks for a snapshot. The page lists current files with size, mtime and a
 * SHA-256 digest, bounded by ArtifactSnapshotPolicy. The snapshot itself is
 * still never written, and no original file is ever written, renamed, deleted
 * or rolled back; there is no database table and no network call.
 *
 * The local version slice only records the metadata of a snapshot the user
 * took into the app private folder (at most 8 records per root, oldest
 * pruned), compares the current snapshot against one chosen baseline, and can
 * write that comparison as a plain-text file into the app private exports
 * folder (at most 20 kept). A comparison proves files differ; it cannot
 * restore them. A listed file is only a file present now — the page says so
 * instead of calling old files results of the latest conversation.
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
    var versions by remember { mutableStateOf<List<ArtifactVersionStore.VersionMeta>>(emptyList()) }
    var baselineFile by remember { mutableStateOf<String?>(null) }
    var diff by remember { mutableStateOf<ArtifactVersionPolicy.SnapshotDiff?>(null) }
    var versionBusy by remember { mutableStateOf(false) }
    var versionMessage by remember { mutableStateOf<String?>(null) }
    var exportPath by remember { mutableStateOf<String?>(null) }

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

    fun loadVersions(root: ArtifactSnapshotService.RootRef) {
        scope.launch {
            val list = runCatching {
                withContext(Dispatchers.IO) { ArtifactVersionStore.listVersions(filesDir, root) }
            }.getOrDefault(emptyList())
            versions = list
            if (baselineFile == null || list.none { it.fileName == baselineFile }) {
                baselineFile = list.firstOrNull()?.fileName
            }
        }
    }

    fun saveVersion(root: ArtifactSnapshotService.RootRef, snap: ArtifactSnapshotPolicy.Snapshot) {
        scope.launch {
            versionBusy = true
            versionMessage = null
            val saved = runCatching {
                withContext(Dispatchers.IO) { ArtifactVersionStore.saveVersion(filesDir, root, snap) }
            }.getOrNull()
            versionMessage = if (saved != null) {
                context.getString(R.string.artifact_version_saved, saved)
            } else {
                context.getString(R.string.artifact_version_save_failed)
            }
            versionBusy = false
            loadVersions(root)
        }
    }

    fun compareWithBaseline(
        root: ArtifactSnapshotService.RootRef,
        baseline: String,
        current: ArtifactSnapshotPolicy.Snapshot,
    ) {
        scope.launch {
            versionBusy = true
            versionMessage = null
            exportPath = null
            val result = runCatching {
                withContext(Dispatchers.IO) {
                    val base = ArtifactVersionStore.loadSnapshot(filesDir, root, baseline)
                        ?: return@withContext null
                    ArtifactVersionPolicy.diff(base, current)
                }
            }
            result.onSuccess { computed ->
                diff = computed
                if (computed == null) {
                    versionMessage = context.getString(R.string.artifact_version_compare_failed, baseline)
                }
            }.onFailure {
                diff = null
                versionMessage = context.getString(
                    R.string.artifact_version_compare_failed,
                    it::class.simpleName ?: "error",
                )
            }
            versionBusy = false
        }
    }

    fun exportComparison(d: ArtifactVersionPolicy.SnapshotDiff) {
        scope.launch {
            versionBusy = true
            versionMessage = null
            val text = ArtifactVersionPolicy.renderText(d)
            val file = runCatching {
                withContext(Dispatchers.IO) { ArtifactVersionStore.exportDiffText(filesDir, text) }
            }.getOrNull()
            exportPath = file?.absolutePath
            if (file == null) versionMessage = context.getString(R.string.artifact_version_export_failed)
            versionBusy = false
        }
    }

    LaunchedEffect(Unit) { loadRoots() }
    LaunchedEffect(selected) {
        diff = null
        exportPath = null
        versionMessage = null
        selected?.let { loadVersions(it) }
    }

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

        SettingsSection(
            header = stringResource(R.string.artifact_version_section),
            footer = stringResource(R.string.artifact_version_section_footer),
        ) {
            Column(Modifier.fillMaxWidth().padding(16.dp)) {
                if (versionMessage != null) Text(versionMessage ?: "")
                val currentRoot = selected
                val snap = snapshot
                if (currentRoot == null) {
                    Text(stringResource(R.string.artifact_version_need_snapshot))
                } else {
                    Button(
                        enabled = snap != null && !versionBusy,
                        onClick = { if (snap != null) saveVersion(currentRoot, snap) },
                    ) {
                        Text(
                            stringResource(
                                if (versionBusy) R.string.artifact_version_saving else R.string.artifact_version_save,
                            ),
                        )
                    }
                    Text(
                        stringResource(R.string.artifact_version_list_header, versions.size),
                        modifier = Modifier.padding(top = 12.dp),
                    )
                    if (versions.isEmpty()) Text(stringResource(R.string.artifact_version_none))
                    for (version in versions) {
                        val active = version.fileName == baselineFile
                        TextButton(
                            enabled = !versionBusy,
                            onClick = {
                                baselineFile = version.fileName
                                diff = null
                                exportPath = null
                            },
                        ) {
                            Text(
                                stringResource(
                                    if (active) R.string.artifact_version_item_active else R.string.artifact_version_item,
                                    ArtifactSnapshotPolicy.formatTimestamp(version.generatedAt),
                                    version.entryCount,
                                    ArtifactSnapshotPolicy.shortDigest(version.digest),
                                ),
                            )
                        }
                    }
                    val baseline = baselineFile
                    if (baseline == null) {
                        Text(
                            stringResource(R.string.artifact_version_pick_baseline),
                            modifier = Modifier.padding(top = 8.dp),
                        )
                    } else {
                        val baselineMeta = versions.firstOrNull { it.fileName == baseline }
                        Text(
                            stringResource(
                                R.string.artifact_version_baseline,
                                ArtifactSnapshotPolicy.formatTimestamp(baselineMeta?.generatedAt ?: 0L),
                            ),
                            modifier = Modifier.padding(top = 8.dp),
                        )
                        Button(
                            enabled = snap != null && !versionBusy,
                            modifier = Modifier.padding(top = 8.dp),
                            onClick = {
                                if (snap != null) {
                                    compareWithBaseline(currentRoot, baseline, snap)
                                }
                            },
                        ) {
                            Text(
                                stringResource(
                                    if (versionBusy) R.string.artifact_version_comparing else R.string.artifact_version_compare,
                                ),
                            )
                        }
                    }
                    if (snap == null) {
                        Text(
                            stringResource(R.string.artifact_version_need_snapshot),
                            modifier = Modifier.padding(top = 8.dp),
                        )
                    }
                    val currentDiff = diff
                    if (currentDiff != null) {
                        Text(
                            stringResource(
                                R.string.artifact_version_diff_header,
                                ArtifactSnapshotPolicy.formatTimestamp(currentDiff.beforeGeneratedAt),
                                ArtifactSnapshotPolicy.formatTimestamp(currentDiff.afterGeneratedAt),
                            ),
                            modifier = Modifier.padding(top = 12.dp),
                        )
                        Text(
                            stringResource(
                                R.string.artifact_version_diff_counts,
                                currentDiff.added,
                                currentDiff.removed,
                                currentDiff.modified,
                                currentDiff.unchanged,
                                currentDiff.unknown,
                            ),
                        )
                        if (currentDiff.partial) {
                            Text(stringResource(R.string.artifact_version_diff_partial))
                        }
                        val lines = ArtifactVersionPolicy.renderLines(currentDiff)
                        if (lines.isEmpty()) {
                            Text(stringResource(R.string.artifact_version_diff_no_change))
                        } else {
                            Text(
                                stringResource(R.string.artifact_version_diff_lines_header, lines.size),
                                modifier = Modifier.padding(top = 8.dp),
                            )
                            lines.take(200).forEach { line ->
                                Text(line, modifier = Modifier.padding(top = 4.dp))
                            }
                        }
                        Button(
                            enabled = !versionBusy,
                            modifier = Modifier.padding(top = 12.dp),
                            onClick = { exportComparison(currentDiff) },
                        ) {
                            Text(
                                stringResource(
                                    if (versionBusy) R.string.artifact_version_exporting else R.string.artifact_version_export,
                                ),
                            )
                        }
                        Text(
                            stringResource(R.string.artifact_version_export_note),
                            modifier = Modifier.padding(top = 4.dp),
                        )
                        val exported = exportPath
                        if (exported != null) {
                            Text(stringResource(R.string.artifact_version_exported, exported))
                        }
                    }
                }
            }
        }

        // [Doro fusion / rollback] Restore a file to its pre-write checkpoint.
        CheckpointSection()
    }
}
