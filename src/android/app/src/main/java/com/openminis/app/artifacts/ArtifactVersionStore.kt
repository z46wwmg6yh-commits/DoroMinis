package com.openminis.app.artifacts

import java.io.File
import java.io.IOException

/**
 * [Doro fusion / Rikka artifacts center — local version compare slice] File
 * layer for the local version records and the local comparison export.
 *
 * Where it writes: ONLY inside the app private directory, under
 *  - `<filesDir>/minis-artifacts/versions/<rootKey>/v-<stamp>.json`
 *  - `<filesDir>/minis-artifacts/exports/diff-<stamp>.txt`
 *
 * What it never touches: the project root or session workspace that was
 * snapshotted. There is no write, rename, delete or rollback on any user file
 * — a version record is only metadata (path, size, mtime, digest) copied out
 * of a snapshot the user already took. Records are capped at 8 per root and
 * only files this slice itself named are pruned; exports are capped at 20.
 * No database, no table, no migration, no network.
 */
object ArtifactVersionStore {

    const val VERSIONS_SUBDIR = "minis-artifacts/versions"
    const val EXPORTS_SUBDIR = "minis-artifacts/exports"
    const val MAX_EXPORT_FILES = 20
    const val EXPORT_PREFIX = "diff-"
    const val EXPORT_SUFFIX = ".txt"

    private val EXPORT_FILE_REGEX = Regex("^diff-\\d{8}-\\d{6}-\\d{3}(-\\d+)?\\.txt$")

    data class VersionMeta(
        val fileName: String,
        val sizeBytes: Long,
        val generatedAt: Long,
        val entryCount: Int,
        val digest: String,
    )

    /** Directory of one root; created on demand, canonical result must stay inside the base. */
    private fun rootDir(filesDir: File, rootKind: ArtifactRootKind, rootId: String): File? {
        val base = File(filesDir, VERSIONS_SUBDIR)
        val key = ArtifactVersionPolicy.rootKey(rootKind, rootId)
        val dir = File(base, key)
        return try {
            val baseCanonical = base.canonicalFile
            if (!dir.exists() && !dir.mkdirs()) return null
            val canonical = dir.canonicalFile
            val prefix = baseCanonical.path + File.separator
            if (!canonical.path.startsWith(prefix)) return null
            canonical
        } catch (e: IOException) {
            null
        } catch (t: Throwable) {
            null
        }
    }

    private fun ownVersionNames(dir: File): List<String> =
        try {
            dir.list()?.filter { ArtifactVersionPolicy.isVersionFileName(it) }?.sorted() ?: emptyList()
        } catch (t: Throwable) {
            emptyList()
        }

    /** Stored versions of one root, newest first. Corrupt records are skipped. */
    fun listVersions(filesDir: File, root: ArtifactSnapshotService.RootRef): List<VersionMeta> {
        val dir = rootDir(filesDir, root.kind, root.id) ?: return emptyList()
        val out = ArrayList<VersionMeta>()
        for (name in ownVersionNames(dir).asReversed()) {
            val file = File(dir, name)
            val snapshot = readSnapshotFile(file, root.kind) ?: continue
            out.add(
                VersionMeta(
                    fileName = name,
                    sizeBytes = try {
                        file.length()
                    } catch (t: Throwable) {
                        0L
                    },
                    generatedAt = snapshot.generatedAt,
                    entryCount = snapshot.entries.size,
                    digest = snapshot.snapshotDigest,
                ),
            )
            if (out.size >= ArtifactVersionPolicy.MAX_VERSIONS_PER_ROOT) break
        }
        return out
    }

    /** Read one stored record back into a snapshot. Returns null when unreadable. */
    fun loadSnapshot(filesDir: File, root: ArtifactSnapshotService.RootRef, fileName: String): ArtifactSnapshotPolicy.Snapshot? {
        if (!ArtifactVersionPolicy.isVersionFileName(fileName)) return null
        val dir = rootDir(filesDir, root.kind, root.id) ?: return null
        val file = File(dir, fileName)
        return readSnapshotFile(file, root.kind)
    }

    private fun readSnapshotFile(file: File, kind: ArtifactRootKind): ArtifactSnapshotPolicy.Snapshot? {
        return try {
            if (!file.isFile) null
            else if (file.length() > ArtifactVersionPolicy.MAX_STORED_CHARS) null
            else ArtifactVersionPolicy.decode(file.readText(Charsets.UTF_8), expectedKind = kind)
        } catch (t: Throwable) {
            null
        }
    }

    /**
     * Store the snapshot metadata as a local version record. Returns the file
     * name on success, null when it was refused (unwritable, too large, or the
     * directory could not be verified). Never throws to the caller.
     */
    fun saveVersion(
        filesDir: File,
        root: ArtifactSnapshotService.RootRef,
        snapshot: ArtifactSnapshotPolicy.Snapshot,
    ): String? {
        return try {
            val dir = rootDir(filesDir, root.kind, root.id) ?: return null
            val encoded = ArtifactVersionPolicy.encode(snapshot)
            if (encoded.length > ArtifactVersionPolicy.MAX_STORED_CHARS) return null
            val existing = ownVersionNames(dir).toSet()
            val stamp = if (snapshot.generatedAt > 0L) snapshot.generatedAt else System.currentTimeMillis()
            val name = ArtifactVersionPolicy.uniqueName(
                ArtifactVersionPolicy.versionFileName(stamp),
                existing,
            )
            val tmp = File(dir, ".tmp-" + name)
            tmp.writeText(encoded, Charsets.UTF_8)
            val target = File(dir, name)
            if (!tmp.renameTo(target)) {
                tmp.delete()
                return null
            }
            val names = ownVersionNames(dir)
            val drop = ArtifactVersionPolicy.pruneCount(names.size)
            if (drop > 0) names.take(drop).forEach { File(dir, it).delete() }
            name
        } catch (t: Throwable) {
            null
        }
    }

    private fun exportsDir(filesDir: File): File? {
        val base = File(filesDir, EXPORTS_SUBDIR)
        return try {
            if (!base.exists() && !base.mkdirs()) return null
            base.canonicalFile
        } catch (t: Throwable) {
            null
        }
    }

    private fun ownExportNames(dir: File): List<String> =
        try {
            dir.list()?.filter { EXPORT_FILE_REGEX.matches(it) }?.sorted() ?: emptyList()
        } catch (t: Throwable) {
            emptyList()
        }

    /**
     * Write a comparison text into the app private exports folder. Bounded to
     * [ArtifactVersionPolicy.MAX_EXPORT_CHARS]; older exports beyond
     * [MAX_EXPORT_FILES] are pruned. Returns the file, or null when refused.
     */
    fun exportDiffText(filesDir: File, text: String): File? {
        return try {
            val dir = exportsDir(filesDir) ?: return null
            if (text.length > ArtifactVersionPolicy.MAX_EXPORT_CHARS) return null
            val stamp = ArtifactVersionPolicy.versionFileName(System.currentTimeMillis())
                .removePrefix(ArtifactVersionPolicy.FILE_PREFIX)
                .removeSuffix(ArtifactVersionPolicy.FILE_SUFFIX)
            var name = EXPORT_PREFIX + stamp + EXPORT_SUFFIX
            val existing = ownExportNames(dir).toSet()
            if (name in existing) {
                var n = 2
                while (("${EXPORT_PREFIX}$stamp-$n$EXPORT_SUFFIX") in existing && n < 9999) n += 1
                name = "${EXPORT_PREFIX}$stamp-$n$EXPORT_SUFFIX"
            }
            val tmp = File(dir, ".tmp-" + name)
            tmp.writeText(text, Charsets.UTF_8)
            val target = File(dir, name)
            if (!tmp.renameTo(target)) {
                tmp.delete()
                return null
            }
            val names = ownExportNames(dir)
            val drop = (names.size - MAX_EXPORT_FILES).coerceAtLeast(0)
            if (drop > 0) names.take(drop).forEach { File(dir, it).delete() }
            target
        } catch (t: Throwable) {
            null
        }
    }
}
