package com.openminis.app.checkpoint

import android.content.Context
import java.io.File

/**
 * [Doro fusion / codemode checkpoint + undo ledger] Stores pre-write snapshots
 * of files that a file tool is about to overwrite, so the previous content can
 * be restored from the settings screen.
 *
 * Snapshots live in the app's private no-backup directory (not in the sandbox,
 * not in any session workspace): `doro-checkpoints/<id>.bak` + `index.json`.
 * Only files up to [CheckpointPolicy.MAX_BYTES_PER] are kept; the newest
 * [CheckpointPolicy.MAX_SNAPSHOTS] survive (older ones are deleted).
 */
object CheckpointStore {

    private const val DIR = "doro-checkpoints"
    private const val INDEX = "index.json"

    private fun dir(context: Context) = File(context.applicationContext.noBackupFilesDir, DIR)
    private fun indexFile(context: Context) = File(dir(context), INDEX)

    private fun readIndex(context: Context): MutableList<CheckpointPolicy.Snapshot> =
        runCatching {
            val f = indexFile(context)
            if (!f.exists()) mutableListOf()
            else CheckpointPolicy.decode(f.readText()).toMutableList()
        }.getOrDefault(mutableListOf())

    private fun writeIndex(context: Context, list: List<CheckpointPolicy.Snapshot>) {
        runCatching {
            val d = dir(context)
            if (!d.exists()) d.mkdirs()
            indexFile(context).writeText(CheckpointPolicy.encode(list))
        }
    }

    /** Snapshot [file] before it is overwritten. Returns the snapshot or null when skipped. */
    fun snapshotIfExists(context: Context?, displayPath: String, file: File?): CheckpointPolicy.Snapshot? {
        if (context == null || file == null) return null
        return runCatching {
            if (!file.isFile) return null
            val size = file.length()
            if (size <= 0 || size > CheckpointPolicy.MAX_BYTES_PER) return null
            val d = dir(context)
            if (!d.exists()) d.mkdirs()
            val now = System.currentTimeMillis()
            var id = CheckpointPolicy.newId(displayPath, now)
            while (File(d, "$id.bak").exists()) id = id + "x"
            val copy = File(d, "$id.bak")
            file.inputStream().use { input -> copy.outputStream().use { out -> input.copyTo(out) } }
            val list = readIndex(context)
            list.add(
                CheckpointPolicy.Snapshot(
                    id = id, path = displayPath, hostPath = file.absolutePath,
                    size = size.toInt(), at = now,
                ),
            )
            val (keep, drop) = CheckpointPolicy.prune(list)
            for (dropId in drop) runCatching { File(d, "$dropId.bak").delete() }
            writeIndex(context, keep)
            // [Doro fusion / Feed] local activity record
            com.openminis.app.feed.FeedStore.record(context, "checkpoint", displayPath)
            keep.firstOrNull { it.id == id }
        }.getOrNull()
    }

    /** Newest first, only entries whose backup file still exists. */
    fun list(context: Context): List<CheckpointPolicy.Snapshot> {
        val d = dir(context)
        return readIndex(context)
            .filter { File(d, "${it.id}.bak").exists() }
            .sortedByDescending { it.at }
    }

    fun read(context: Context, id: String): File? {
        if (!CheckpointPolicy.isValidId(id)) return null
        val f = File(dir(context), "$id.bak")
        return if (f.exists()) f else null
    }

    /** Overwrite the original file with the snapshot bytes. */
    fun restore(context: Context, id: String): Boolean = runCatching {
        val snap = list(context).firstOrNull { it.id == id } ?: return false
        val bak = File(dir(context), "$id.bak")
        val target = File(snap.hostPath)
        target.parentFile?.let { if (!it.exists()) it.mkdirs() }
        bak.inputStream().use { input -> target.outputStream().use { out -> input.copyTo(out) } }
        true
    }.getOrDefault(false)

    fun delete(context: Context, id: String): Boolean = runCatching {
        if (!CheckpointPolicy.isValidId(id)) return false
        File(dir(context), "$id.bak").delete()
        writeIndex(context, readIndex(context).filter { it.id != id })
        true
    }.getOrDefault(false)

    fun clear(context: Context) {
        runCatching {
            val d = dir(context)
            d.listFiles()?.forEach { it.delete() }
        }
    }
}
