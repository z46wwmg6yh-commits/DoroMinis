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
        return Outcome(moved, failed)
    }

    /** True when anything of [accountKey] is sitting in its put-aside folder. */
    fun hasPutAside(filesDir: File, accountKey: String): Boolean =
        accountKey != AccountScope.LOCAL &&
            AccountScope.accountPaths.any { File(filesDir, AccountPathsPolicy.putAsideRel(accountKey, it)).exists() }
}
