package com.openminis.app.artifacts

import com.openminis.app.project.ProjectPolicy
import java.io.File
import java.io.FileInputStream
import java.io.IOException
import java.nio.file.Files
import java.security.MessageDigest
import java.util.Locale

/**
 * [Doro fusion / Rikka artifacts center] READ-ONLY file snapshot service.
 *
 * Two root types only, and only when the user picks one:
 *  - a project root under `<filesDir>/minis-global/projects/<id>` (from the
 *    existing project table — no new table or DB version);
 *  - a chat session workspace `<filesDir>/minis-sessions/<sid>/workspace`.
 *
 * Nothing here creates, writes, deletes, moves or rolls back a file. Every
 * path is verified through [ArtifactPathPolicy] (normalised, no symlink
 * segment, canonical result inside the base). Walking is bounded by
 * [ArtifactSnapshotPolicy] depth/entry/child/hash caps so a huge directory is
 * skipped rather than enumerated, and the snapshot lives only in memory.
 */
object ArtifactSnapshotService {

    data class RootRef(
        val kind: ArtifactRootKind,
        val id: String,
        val label: String,
        /** Base passed to ArtifactPathPolicy (global projects root or session workspace). */
        val baseDir: File,
        /** Physical directory that is actually walked. */
        val physicalRoot: File,
        /** Relative prefix required by PROJECT_ROOT (<projectId>/). */
        val relativePrefix: String,
    )

    /** Project root for an existing project; null when the directory is unsafe or missing. */
    fun projectRoot(filesDir: File, projectId: String, projectName: String): RootRef? {
        val resolved = ProjectPolicy.resolveProjectRoot(filesDir, projectId) ?: return null
        val base = File(filesDir, ProjectPolicy.GLOBAL_PROJECTS_SUBDIR)
        return RootRef(
            kind = ArtifactRootKind.PROJECT_ROOT,
            id = projectId,
            label = projectName.ifBlank { projectId },
            baseDir = base,
            physicalRoot = resolved,
            relativePrefix = "$projectId/",
        )
    }

    /**
     * Session workspaces that already contain a `workspace` directory. Shallow
     * scan only (at most 200 session folders, no recursion into them), bounded
     * and sorted newest first.
     */
    fun discoverSessionRoots(filesDir: File, limit: Int = 40): List<RootRef> {
        val root = File(filesDir, "minis-sessions")
        val rootCanonical = try {
            root.canonicalFile
        } catch (e: IOException) {
            return emptyList()
        }
        if (!rootCanonical.isDirectory) return emptyList()
        val children = rootCanonical.listFiles() ?: return emptyList()
        val out = ArrayList<Pair<RootRef, Long>>()
        var scanned = 0
        for (child in children) {
            if (scanned >= 200) break
            if (!child.isDirectory) continue
            if (!isSafeSegment(child.name)) continue
            scanned++
            if (Files.isSymbolicLink(child.toPath())) continue
            val workspace = File(child, "workspace")
            if (Files.isSymbolicLink(workspace.toPath())) continue
            if (!workspace.isDirectory) continue
            val canonical = try {
                workspace.canonicalFile
            } catch (e: IOException) {
                continue
            }
            val prefix = rootCanonical.path + File.separator
            if (!canonical.path.startsWith(prefix)) continue
            val ref = RootRef(
                kind = ArtifactRootKind.SESSION_WORKSPACE,
                id = child.name,
                label = "会话 ${child.name.take(8)}",
                baseDir = canonical,
                physicalRoot = canonical,
                relativePrefix = "",
            )
            out.add(ref to canonical.lastModified())
        }
        return out.sortedByDescending { it.second }.take(limit).map { it.first }
    }

    private fun isSafeSegment(name: String): Boolean {
        if (name.isEmpty() || name.length > 128) return false
        if (name == "." || name == "..") return false
        return name.none { it == '/' || it == '\\' || it == '\u0000' || it == '\n' || it == '\r' }
    }

    /** Build one immutable in-memory snapshot of [root]. Read-only. */
    fun snapshot(root: RootRef, now: Long = System.currentTimeMillis()): ArtifactSnapshotPolicy.Snapshot {
        val entries = ArrayList<ArtifactSnapshotPolicy.Entry>()
        var truncated = false
        var skippedDirs = 0
        var oversizeDirs = 0
        var skippedSymlinks = 0
        var hashBudgetLeft = ArtifactSnapshotPolicy.MAX_TOTAL_HASH_BYTES.toLong()
        var hashBudgetExhausted = false
        var totalBytes = 0L

        val stack = ArrayDeque<Pair<File, Int>>()
        stack.addLast(root.physicalRoot to 0)

        while (stack.isNotEmpty() && !ArtifactSnapshotPolicy.reachedEntryCap(entries.size)) {
            val (dir, depth) = stack.removeLast()
            val children = try {
                dir.listFiles()
            } catch (t: Throwable) {
                null
            } ?: continue
            if (ArtifactSnapshotPolicy.exceedsDirectoryBudget(children.size)) {
                oversizeDirs++
                truncated = true
                continue
            }
            val sorted = children.sortedBy { it.name }
            for (child in sorted) {
                if (ArtifactSnapshotPolicy.reachedEntryCap(entries.size)) {
                    truncated = true
                    break
                }
                if (Files.isSymbolicLink(child.toPath())) {
                    skippedSymlinks++
                    continue
                }
                val rel = try {
                    child.relativeTo(root.physicalRoot).path.replace(File.separatorChar, '/')
                } catch (t: Throwable) {
                    continue
                }
                val normalizedRel = ArtifactPathPolicy.normalizeRelative(rel) ?: continue
                val fullRelative = root.relativePrefix + normalizedRel
                if (!ArtifactSnapshotPolicy.isAllowedRelative(root.kind, fullRelative)) continue

                if (child.isDirectory) {
                    if (ArtifactSnapshotPolicy.skippedDirectory(child.name)) {
                        skippedDirs++
                        continue
                    }
                    if (depth + 1 > ArtifactSnapshotPolicy.MAX_DEPTH) {
                        truncated = true
                        continue
                    }
                    val resolvedDir = ArtifactPathPolicy.resolveDirectoryWithin(root.baseDir, fullRelative) ?: continue
                    val canonicalChild = try {
                        child.canonicalFile
                    } catch (e: IOException) {
                        continue
                    }
                    if (resolvedDir.path != canonicalChild.path) continue
                    stack.addLast(resolvedDir to depth + 1)
                } else if (child.isFile) {
                    val resolved = ArtifactPathPolicy.resolveWithin(root.baseDir, fullRelative) ?: continue
                    val canonicalChild = try {
                        child.canonicalFile
                    } catch (e: IOException) {
                        continue
                    }
                    if (resolved.path != canonicalChild.path) continue
                    val size = try {
                        resolved.length()
                    } catch (t: Throwable) {
                        0L
                    }
                    val hash: Pair<String, Boolean> = if (hashBudgetLeft <= 0L) {
                        hashBudgetExhausted = true
                        "" to false
                    } else {
                        hashFile(resolved, hashBudgetLeft)
                    }
                    if (hash.first.isNotEmpty()) {
                        val hashedBytes = minOf(size, ArtifactSnapshotPolicy.MAX_HASH_BYTES.toLong())
                        hashBudgetLeft = (hashBudgetLeft - hashedBytes).coerceAtLeast(0L)
                    }
                    val mtime = try {
                        resolved.lastModified()
                    } catch (t: Throwable) {
                        0L
                    }
                    entries.add(
                        ArtifactSnapshotPolicy.Entry(
                            relativePath = normalizedRel,
                            sizeBytes = size,
                            lastModifiedMs = mtime,
                            sha256 = hash.first,
                            hashComplete = hash.second,
                        ),
                    )
                    totalBytes += size
                }
            }
        }
        val ordered = ArtifactSnapshotPolicy.orderEntries(entries)
        return ArtifactSnapshotPolicy.Snapshot(
            rootLabel = root.label,
            rootKind = root.kind,
            generatedAt = now,
            entries = ordered,
            truncated = truncated,
            skippedDirectories = skippedDirs,
            skippedOversizeDirs = oversizeDirs,
            skippedSymlinks = skippedSymlinks,
            hashBudgetExhausted = hashBudgetExhausted,
            totalBytes = totalBytes,
            snapshotDigest = ArtifactSnapshotPolicy.snapshotDigest(ordered),
        )
    }

    /**
     * SHA-256 of at most min(file size, MAX_HASH_BYTES, remaining budget)
     * leading bytes. Second value is false when only a prefix was hashed.
     */
    private fun hashFile(file: File, budgetLeft: Long): Pair<String, Boolean> {
        val size = try {
            file.length()
        } catch (t: Throwable) {
            return "" to false
        }
        val cap = minOf(
            size,
            ArtifactSnapshotPolicy.MAX_HASH_BYTES.toLong(),
            budgetLeft,
        ).toInt()
        if (cap <= 0) return ArtifactSnapshotPolicy.sha256Hex(ByteArray(0)) to (size == 0L)
        return try {
            val digest = MessageDigest.getInstance("SHA-256")
            var read = 0
            FileInputStream(file).use { input ->
                val buf = ByteArray(64 * 1024)
                while (read < cap) {
                    val n = input.read(buf, 0, minOf(buf.size, cap - read))
                    if (n <= 0) break
                    digest.update(buf, 0, n)
                    read += n
                }
            }
            val hex = digest.digest().joinToString("") { String.format(Locale.US, "%02x", it.toInt() and 0xFF) }
            hex to (read.toLong() >= size)
        } catch (t: Throwable) {
            "" to false
        }
    }
}
