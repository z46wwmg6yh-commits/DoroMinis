package com.openminis.app.account

import java.io.File

/**
 * [Doro fusion / nanoMuse cloud account — put-aside executor] Moves the
 * account's files between their live place under `filesDir` and the put-aside
 * folder `accounts/<dirName(key)>/…`, following [AccountPathsPolicy].
 *
 * Rules, in order of importance:
 *  - never overwrite: a destination that already exists aborts that entry;
 *  - never touch [AccountScope.LOCAL] data (nothing to put aside);
 *  - every move is a rename inside one filesystem — no copy, no delete;
 *  - a failed rename leaves the source where it was (renameTo is atomic).
 *
 * The caller decides *when*: this object only performs what the plan says.
 */
object AccountFileMover {

    data class Outcome(val moved: List<Pair<String, String>>, val failed: List<String>)

    private fun ensureParent(f: File): Boolean {
        val parent = f.parentFile ?: return false
        return parent.exists() || parent.mkdirs()
    }

    /** Move the existing account paths into `accounts/<key>/…` (put aside). */
    fun putAside(filesDir: File, accountKey: String): Outcome {
        val moved = ArrayList<Pair<String, String>>()
        val failed = ArrayList<String>()
        for ((fromRel, toRel) in AccountPathsPolicy.putAsidePlan(filesDir, accountKey)) {
            val from = File(filesDir, fromRel)
            val to = File(filesDir, toRel)
            if (to.exists()) { failed.add(fromRel); continue }
            if (!ensureParent(to)) { failed.add(fromRel); continue }
            if (from.renameTo(to)) moved.add(fromRel to toRel) else failed.add(fromRel)
        }
        return Outcome(moved, failed)
    }

    /**
     * Bring a key's put-aside data back to the live paths. Entries whose live
     * path already exists are left alone (never overwrite live data).
     */
    fun bringBack(filesDir: File, accountKey: String): Outcome {
        if (accountKey == AccountScope.LOCAL) return Outcome(emptyList(), emptyList())
        val moved = ArrayList<Pair<String, String>>()
        val failed = ArrayList<String>()
        for (rel in AccountScope.accountPaths) {
            val from = File(filesDir, AccountPathsPolicy.putAsideRel(accountKey, rel))
            if (!from.exists()) continue
            val to = File(filesDir, rel)
            if (to.exists()) { failed.add(rel); continue }
            if (!ensureParent(to)) { failed.add(rel); continue }
            if (from.renameTo(to)) moved.add(rel to rel) else failed.add(rel)
        }
        // Reclaim the now-empty put-aside folders (accounts/<key>/minis-global/…),
        // stopping before the shared `accounts` root itself.
        pruneEmptyUpward(File(filesDir, "accounts/" + AccountScope.dirName(accountKey)), File(filesDir, "accounts"))
        return Outcome(moved, failed)
    }

    /**
     * Delete empty directories inside [start] bottom-up (the whole put-aside
     * tree of one account), then climb to [stop] (exclusive) while the
     * parents stay empty. Non-empty folders are left alone.
     */
    private fun pruneEmptyUpward(start: File, stop: File) {
        fun prune(d: File): Boolean {
            if (!d.isDirectory) return false
            val kids = d.listFiles() ?: return false
            for (k in kids) if (k.isDirectory) prune(k)
            return d.list()?.isEmpty() == true && d.delete()
        }
        if (start.isDirectory) prune(start)
        var d = start.parentFile
        while (d != null && d != stop && d.path.length > stop.path.length) {
            val children = d.list()
            if (!d.isDirectory || children == null || children.isNotEmpty()) break
            if (!d.delete()) break
            d = d.parentFile
        }
    }

    /** True when anything of [accountKey] is sitting in its put-aside folder. */
    fun hasPutAside(filesDir: File, accountKey: String): Boolean =
        accountKey != AccountScope.LOCAL &&
            AccountScope.accountPaths.any { File(filesDir, AccountPathsPolicy.putAsideRel(accountKey, it)).exists() }

    /** What one [switchAccount] did: the outgoing put-aside and the incoming restore. */
    data class SwitchOutcome(val putAside: Outcome, val bringBack: Outcome) {
        val moved: Int get() = putAside.moved.size + bringBack.moved.size
        val failed: Int get() = putAside.failed.size + bringBack.failed.size
    }

    /**
     * One account switch: put the outgoing account's live data aside, then
     * bring the incoming account's put-aside data back to the live paths.
     *
     * Order matters: put-aside runs first so the incoming restore never has to
     * fight live data belonging to the outgoing account (bringBack skips a
     * live path that already exists). Switching to or from [AccountScope.LOCAL]
     * only runs the half that applies — LOCAL has nothing to put aside and
     * nothing put aside to restore. The same key on both sides is a no-op.
     */
    fun switchAccount(filesDir: File, fromKey: String, toKey: String): SwitchOutcome {
        if (fromKey == toKey) return SwitchOutcome(Outcome(emptyList(), emptyList()), Outcome(emptyList(), emptyList()))
        return SwitchOutcome(putAside(filesDir, fromKey), bringBack(filesDir, toKey))
    }
}
