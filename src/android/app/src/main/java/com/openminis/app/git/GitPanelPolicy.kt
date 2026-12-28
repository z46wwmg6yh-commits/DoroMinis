package com.openminis.app.git

/**
 * [Doro fusion / Ultra git panel] PURE policy for the read-only slice — no
 * Android, no I/O, JVM-testable.
 *
 * Deliberate scope: only read-only git verbs are expressible here. There is no
 * `stage`, `commit`, `push`, `pull`, `checkout`, `reset`, `clean` or config
 * verb in this enum, so no UI action can reach a write path — the screen says
 * so instead of showing disabled-looking buttons that pretend to exist.
 *
 * All arguments are single-quoted for the sandbox shell; a relative path is
 * rejected unless it is a plain relative path inside the workspace (no leading
 * slash, no `..` segment, no NUL).
 */
object GitPanelPolicy {

    /** Output budget so a huge diff cannot be pushed into the UI. */
    const val MAX_OUTPUT_CHARS: Int = 20_000

    /** Sandbox budget for one read-only git call. */
    const val TIMEOUT_MS: Long = 15_000L

    enum class ReadOnlyCommand(val id: String) {
        STATUS("status"),
        DIFF_STAT("diff_stat"),
        DIFF("diff"),
        LOG("log"),
        BRANCH("branch"),
    }

    /** [Doro fusion] Budget for one network git call (push / pull). */
    const val SYNC_TIMEOUT_MS: Long = 60_000L

    /**
     * [Doro fusion] Remote names accepted by push / pull: a plain name like
     * `origin`, never an option-looking string. URLs are deliberately not
     * accepted here — the remote must already be configured in the repo.
     */
    fun isSafeRemoteName(name: String?): Boolean {
        val n = name?.trim().orEmpty()
        if (n.isEmpty() || n.length > 40) return false
        if (n.startsWith("-")) return false
        return n.all { it.isLetterOrDigit() || it == '_' || it == '-' || it == '.' }
    }

    /** `git -C <repo> push <remote> HEAD` / `git -C <repo> pull --ff-only <remote>`. */
    fun syncCommandLine(repoPath: String, remote: String, push: Boolean): String? {
        if (repoPath.isBlank() || repoPath.contains('\u0000')) return null
        if (!isSafeRemoteName(remote)) return null
        val dir = shellQuote(repoPath)
        val r = shellQuote(remote.trim())
        return if (push) "git -C $dir push $r HEAD" else "git -C $dir pull --ff-only $r"
    }

    /** `git -C <repo> remote -v` (read-only listing). */
    fun remotesCommandLine(repoPath: String): String? {
        if (repoPath.isBlank() || repoPath.contains('\u0000')) return null
        return "git -C ${shellQuote(repoPath)} remote -v"
    }

    /** True only for a plain relative path inside the workspace. */
    fun isSafeRelativePath(path: String): Boolean {
        if (path.isEmpty() || path.length > 512) return false
        if (path.startsWith("/") || path.contains('\u0000')) return false
        val segments = path.split('/')
        if (segments.any { it == ".." }) return false
        return true
    }

    /** POSIX single-quote escaping: wrap in ' and turn ' into '\''. */
    fun shellQuote(value: String): String =
        "'" + value.replace("'", "'\\''") + "'"

    /** A workspace directory name (session id) must be a single safe segment. */
    fun isSafeWorkspaceName(name: String): Boolean {
        if (name.isEmpty() || name.length > 128) return false
        if (name == "." || name == "..") return false
        return name.none { it == '/' || it == '\u0000' || it == '\n' || it == '\r' }
    }

    /**
     * Build the shell line for [command] against the absolute [workspacePath].
     * Returns null when the workspace path is unusable (blank / NUL) or when a
     * relative path for the path-limited commands is unsafe.
     */
    fun buildCommandLine(
        workspacePath: String,
        command: ReadOnlyCommand,
        relativePath: String? = null,
    ): String? {
        if (workspacePath.isBlank() || workspacePath.contains('\u0000')) return null
        val dir = shellQuote(workspacePath)
        val pathArg = when {
            relativePath == null || relativePath.isEmpty() -> null
            !isSafeRelativePath(relativePath) -> return null
            else -> shellQuote(relativePath)
        }
        if (pathArg != null && command != ReadOnlyCommand.DIFF && command != ReadOnlyCommand.DIFF_STAT && command != ReadOnlyCommand.LOG) {
            return null
        }
        return when (command) {
            ReadOnlyCommand.STATUS ->
                "git -C $dir status --porcelain=v1 -b"
            ReadOnlyCommand.DIFF_STAT ->
                "git -C $dir diff --no-color --stat" + (pathArg?.let { " -- $it" } ?: "")
            ReadOnlyCommand.DIFF ->
                "git -C $dir diff --no-color" + (pathArg?.let { " -- $it" } ?: "")
            ReadOnlyCommand.LOG ->
                "git -C $dir log -n 20 --date=short --pretty=format:'%h %ad %s'" +
                    (pathArg?.let { " -- $it" } ?: "")
            ReadOnlyCommand.BRANCH ->
                "git -C $dir branch --show-current"
        }
    }

    /** Bounded, control-character-free output for display. */
    fun truncate(raw: String, maxChars: Int = MAX_OUTPUT_CHARS): String {
        val clean = buildString {
            for (ch in raw) {
                when {
                    ch == '\n' || ch == '\t' -> append(ch)
                    ch.code < 0x20 || ch.code == 0x7f -> Unit
                    else -> append(ch)
                }
            }
        }
        if (clean.length <= maxChars) return clean
        return clean.take(maxChars) + "\n… (truncated)"
    }

    /**
     * Short human summary of a `status --porcelain=v1 -b` output: branch line
     * plus counts. Pure, used by the screen so a long list stays readable.
     */
    fun summarizeStatus(output: String): String {
        var branch: String? = null
        var changed = 0
        var untracked = 0
        for (line in output.lineSequence()) {
            val l = line.trimEnd()
            if (l.isEmpty()) continue
            if (l.startsWith("## ")) {
                branch = l.removePrefix("## ").trim()
                continue
            }
            changed++
            if (l.startsWith("??")) untracked++
        }
        val b = branch ?: "(unknown branch)"
        return "$b · $changed changed, $untracked untracked"
    }
}
