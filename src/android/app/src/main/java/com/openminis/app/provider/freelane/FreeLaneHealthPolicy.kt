package com.openminis.app.provider.freelane

/**
 * [Doro fusion / free-lane health status] Pure classification of a
 * [FreeLaneHealthProbe.Result] into a short status the directory page can
 * show next to the lane. No Android, no network — the probe result is passed
 * in, nothing is fetched here.
 *
 * The directory page used to print a static "health unverified" line; with a
 * probe result in hand that line can say what was actually observed. The
 * wording deliberately never claims a model is callable: a reachable
 * `/models` endpoint says nothing about completion requests.
 */
object FreeLaneHealthPolicy {

    /** One of: unknown, ok, limited, refused, unreachable. */
    fun classify(ok: Boolean, code: Int): String = when {
        code == 0 -> "unreachable"
        code == 429 -> "limited"
        code == 401 || code == 403 -> "refused"
        ok -> "ok"
        else -> "unreachable"
    }

    /**
     * Suggestion for the user given the status and how many models the lane
     * lists. Returns a key, not a sentence, so the UI owns the wording.
     * Keys: none, wait, key, try_other.
     */
    fun advice(status: String, modelCount: Int): String = when {
        modelCount <= 0 -> "none"
        status == "limited" -> "wait"
        status == "refused" -> "key"
        status == "unreachable" -> "try_other"
        else -> "none"
    }

    /** True when the status means "do not bother adding this lane right now". */
    fun blocksAdd(status: String): Boolean = status == "limited" || status == "refused"
}
