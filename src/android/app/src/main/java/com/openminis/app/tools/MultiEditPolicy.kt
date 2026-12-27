package com.openminis.app.tools

/**
 * [Doro fusion / Ultra codemode family] Pure logic for the `multi_edit` tool:
 * apply several exact-string replacements to one text atomically.
 *
 * All-or-nothing: if any edit does not match exactly (missing, or ambiguous
 * without `replace_all`) the whole batch fails and the caller must not write
 * the file. Edits are applied in order, each against the result of the
 * previous one. Pure JVM so every rule is unit-testable.
 */
object MultiEditPolicy {

    const val MAX_EDITS = 20

    data class Edit(
        val oldString: String,
        val newString: String,
        val replaceAll: Boolean = false,
    )

    sealed class Result {
        data class Ok(val text: String, val replacements: Int) : Result()
        data class Fail(val index: Int, val message: String) : Result()
    }

    fun countOccurrences(haystack: String, needle: String): Int {
        if (needle.isEmpty()) return 0
        var count = 0
        var from = 0
        while (true) {
            val idx = haystack.indexOf(needle, from)
            if (idx < 0) break
            count++
            from = idx + needle.length
        }
        return count
    }

    fun apply(content: String, edits: List<Edit>): Result {
        if (edits.isEmpty()) return Result.Fail(-1, "no edits given")
        if (edits.size > MAX_EDITS) {
            return Result.Fail(-1, "too many edits (${edits.size}); at most $MAX_EDITS per call")
        }
        var current = content
        var total = 0
        for ((i, e) in edits.withIndex()) {
            if (e.oldString.isEmpty()) {
                return Result.Fail(i, "old_string is empty")
            }
            if (e.oldString == e.newString) return Result.Fail(i, "old_string equals new_string (no-op)")
            val count = countOccurrences(current, e.oldString)
            if (count == 0) {
                return Result.Fail(i, "old_string not found (after applying earlier edits)")
            }
            if (count > 1 && !e.replaceAll) {
                return Result.Fail(
                    i,
                    "old_string found $count times; give more context or set replace_all=true",
                )
            }
            current = if (e.replaceAll) {
                current.replace(e.oldString, e.newString)
            } else {
                current.replaceFirst(e.oldString, e.newString)
            }
            total += if (e.replaceAll) count else 1
        }
        return Result.Ok(current, total)
    }
}
