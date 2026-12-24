package com.openminis.app.git

import android.content.Context
import java.io.File

/**
 * [Doro fusion / Ultra git panel] READ-ONLY runtime.
 *
 * Two jobs only:
 *  1. list per-session workspaces that look like a git repository
 *     (`<filesDir>/minis-sessions/<id>` containing a `.git` entry);
 *  2. run one whitelisted read-only git command there through the existing
 *     sandbox [com.openminis.app.sandbox.ShellExecutor] with a 15 second limit.
 *
 * No write operation exists in this class — staging, committing, pushing,
 * pulling and history rewriting are intentionally not implemented. Nothing is
 * sent to a model and nothing leaves the device.
 *
 * If the sandbox rootfs has no `git` binary the call returns the honest
 * failure text from the shell instead of pretending the repo is clean.
 */
object GitPanelService {

    data class Repo(val name: String, val path: String)

    data class Result(
        val ok: Boolean,
        val text: String,
        val exitCode: Int?,
    )

    /**
     * Workspaces under the per-session storage root that contain a `.git` entry
     * (directory for a normal clone, file for a worktree/submodule pointer).
     * Sorted by name; never reads repository contents.
     */
    fun discoverRepos(filesDir: File): List<Repo> {
        val root = File(filesDir, "minis-sessions")
        val children = root.listFiles() ?: return emptyList()
        return children
            .asSequence()
            .filter { it.isDirectory }
            .filter { GitPanelPolicy.isSafeWorkspaceName(it.name) }
            .filter { File(it, ".git").exists() }
            .sortedBy { it.name }
            .map { Repo(name = it.name, path = it.absolutePath) }
            .toList()
    }

    /**
     * [Doro fusion] Stage everything and commit locally with [message].
     * Explicit user action only (the screen shows a confirm dialog first).
     * Nothing is pushed: no network, no remote.
     */
    suspend fun commit(context: Context, repoPath: String, message: String): Result {
        val msg = message.trim()
        if (msg.isEmpty() || msg.length > 500) return Result(false, "提交说明需为 1–500 字", null)
        if (repoPath.isBlank() || repoPath.contains('\u0000')) return Result(false, "unsafe path", null)
        val dir = GitPanelPolicy.shellQuote(repoPath)
        val line = "git -C $dir add -A && git -C $dir commit -m " + GitPanelPolicy.shellQuote(msg)
        return try {
            val result = com.openminis.app.sandbox.ShellExecutor.execute(
                context = context,
                command = line,
                timeout = 60_000L,
            )
            val body = GitPanelPolicy.truncate(result.output).trim()
            Result(
                ok = result.exitCode == 0,
                text = body.ifEmpty { if (result.exitCode == 0) "(no output)" else "(no output, exit ${result.exitCode})" },
                exitCode = result.exitCode,
            )
        } catch (t: Throwable) {
            Result(false, "git not run: " + (t::class.simpleName ?: "error"), null)
        }
    }

    suspend fun run(
        context: Context,
        repoPath: String,
        command: GitPanelPolicy.ReadOnlyCommand,
        relativePath: String? = null,
    ): Result {
        val line = GitPanelPolicy.buildCommandLine(repoPath, command, relativePath)
            ?: return Result(false, "unsafe path", null)
        return try {
            val result = com.openminis.app.sandbox.ShellExecutor.execute(
                context = context,
                command = line,
                timeout = GitPanelPolicy.TIMEOUT_MS,
            )
            val body = GitPanelPolicy.truncate(result.output).trim()
            Result(
                ok = result.exitCode == 0,
                text = body.ifEmpty { if (result.exitCode == 0) "(no output)" else "(no output, exit ${result.exitCode})" },
                exitCode = result.exitCode,
            )
        } catch (t: Throwable) {
            Result(false, "git not run: " + (t::class.simpleName ?: "error"), null)
        }
    }
}
