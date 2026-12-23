package com.openminis.app.ssh

/**
 * [Doro fusion / Rikka SSH workspace] READ-ONLY host metadata.
 *
 * [SshHost] intentionally has NO credential field of any kind: no password,
 * no passphrase, no private key, no token, no agent socket path. This batch
 * stores what the user sees in a host list (alias, address, port, user name
 * and a personal note) and nothing that could authenticate a connection.
 * Credentials stay out of this app's plain preferences by design; when a
 * later batch adds real connections they must go through the platform secure
 * storage and an explicit user confirmation instead.
 */
data class SshHost(
    val alias: String,
    val host: String,
    val port: Int = 22,
    val user: String = "",
    val note: String = "",
)

/**
 * [Doro fusion / Rikka SSH workspace] Pure validation and template import for
 * host METADATA. No Android, no I/O, no network, no socket, no process.
 *
 * Nothing in this object connects to a host or runs a command: it only turns
 * pasted text into validated list entries and refuses anything that looks
 * like a secret instead of storing it.
 */
object SshHostPolicy {

    const val MAX_HOSTS = 30
    const val MAX_ALIAS = 32
    const val MAX_HOST = 253
    const val MAX_USER = 32
    const val MAX_NOTE = 120
    const val MAX_LINE = 200
    const val MAX_TEMPLATE_CHARS = 4000
    const val DEFAULT_PORT = 22

    /** Why a host entry or a template line was refused. Mapped to strings by the UI. */
    enum class Error {
        ALIAS_BLANK,
        ALIAS_TOO_LONG,
        ALIAS_INVALID,
        HOST_BLANK,
        HOST_TOO_LONG,
        HOST_INVALID,
        PORT_INVALID,
        USER_TOO_LONG,
        USER_INVALID,
        NOTE_TOO_LONG,
        LIMIT_REACHED,
        DUPLICATE_ALIAS,
        LINE_TOO_LONG,
        CREDENTIAL_NOT_ALLOWED,
        WRONG_FIELD_COUNT,
    }

    /** One refused template line with its 1-based line number. */
    data class Rejected(val lineNumber: Int, val error: Error)

    /** Result of parsing pasted template text (before merging with a stored list). */
    data class TemplateParse(
        val accepted: List<SshHost>,
        val rejected: List<Rejected>,
    )

    /** Result of merging parsed hosts into an existing list. */
    data class MergeResult(
        val hosts: List<SshHost>,
        val added: Int,
        val duplicates: Int,
        val overLimit: Int,
    )

    private val ALIAS_RE = Regex("^[A-Za-z0-9][A-Za-z0-9._-]*$")
    private val HOSTNAME_RE = Regex("^[A-Za-z0-9]([A-Za-z0-9.-]*[A-Za-z0-9])?$")
    private val USER_RE = Regex("^[A-Za-z0-9][A-Za-z0-9._-]*$")
    private val IPV4_RE = Regex("^(\\d{1,3})\\.(\\d{1,3})\\.(\\d{1,3})\\.(\\d{1,3})$")

    /**
     * Words that indicate a line carries an authentication secret. Such lines
     * are refused outright instead of being trimmed into a host entry, so a
     * pasted `ssh config` or password line can never end up in local prefs.
     */
    private val CREDENTIAL_MARKERS = listOf(
        "-----begin",
        "password",
        "passwd",
        "passphrase",
        "secret",
        "token",
        "apikey",
        "api_key",
        "identityfile",
        "id_rsa",
        "id_dsa",
        "id_ecdsa",
        "id_ed25519",
        "ssh-rsa",
        "ssh-ed25519",
        "ecdsa-sha2",
        "private key",
        "authorization:",
        "bearer ",
    )

    /** Single-line, trimmed form of a user string; control chars become spaces. */
    fun clean(s: String): String =
        s.map { if (it.code < 0x20 || it.code == 0x7F) ' ' else it }.joinToString("").trim()

    private fun hasControl(s: String): Boolean = s.any { it.code < 0x20 || it.code == 0x7F }

    fun looksLikeCredential(line: String): Boolean {
        val l = line.lowercase()
        return CREDENTIAL_MARKERS.any { l.contains(it) }
    }

    private fun isIpv4OrHostname(host: String): Boolean {
        val m = IPV4_RE.matchEntire(host)
        if (m != null) {
            for (i in 1..4) {
                val part = m.groupValues[i]
                if (part.length > 1 && part.startsWith("0")) return false
                val n = part.toIntOrNull() ?: return false
                if (n !in 0..255) return false
            }
            return true
        }
        if (host.startsWith("-") || host.endsWith("-")) return false
        if (host.contains("..")) return false
        return HOSTNAME_RE.matches(host) && host.any { it.isLetter() }
    }

    /** Validate one entry as it would be stored. Null = valid. */
    fun validate(entry: SshHost): Error? {
        val alias = clean(entry.alias)
        if (alias.isEmpty()) return Error.ALIAS_BLANK
        if (alias.length > MAX_ALIAS) return Error.ALIAS_TOO_LONG
        if (hasControl(alias) || !ALIAS_RE.matches(alias)) return Error.ALIAS_INVALID

        val host = clean(entry.host)
        if (host.isEmpty()) return Error.HOST_BLANK
        if (host.length > MAX_HOST) return Error.HOST_TOO_LONG
        if (hasControl(host) || !isIpv4OrHostname(host)) return Error.HOST_INVALID

        if (entry.port !in 1..65535) return Error.PORT_INVALID

        val user = clean(entry.user)
        if (user.length > MAX_USER) return Error.USER_TOO_LONG
        if (user.isNotEmpty() && (hasControl(user) || !USER_RE.matches(user))) return Error.USER_INVALID

        val note = clean(entry.note)
        if (note.length > MAX_NOTE) return Error.NOTE_TOO_LONG
        if (hasControl(note)) return Error.NOTE_TOO_LONG
        return null
    }

    /** Canonical stored form: cleaned strings, default port filled in. */
    fun normalize(entry: SshHost): SshHost = entry.copy(
        alias = clean(entry.alias),
        host = clean(entry.host),
        user = clean(entry.user),
        note = clean(entry.note),
    )

    /**
     * Parse pasted template text.
     *
     * Accepted line shape (whitespace separated, strict, no guessing):
     *   `alias host`
     *   `alias host port`
     *   `alias host port user`
     * Blank lines and lines starting with `#` are skipped. Any line that looks
     * like it carries a secret is rejected with [Error.CREDENTIAL_NOT_ALLOWED]
     * rather than stored. Duplicate aliases inside the same paste are rejected
     * (first occurrence wins). Never throws.
     */
    fun parseTemplate(text: String): TemplateParse {
        val accepted = ArrayList<SshHost>()
        val rejected = ArrayList<Rejected>()
        if (text.isBlank()) return TemplateParse(emptyList(), emptyList())
        val seen = HashSet<String>()
        val source = if (text.length > MAX_TEMPLATE_CHARS) text.substring(0, MAX_TEMPLATE_CHARS) else text
        val lines = source.split('\n')
        for ((index, rawLine) in lines.withIndex()) {
            val lineNumber = index + 1
            val line = rawLine.trim()
            if (line.isEmpty() || line.startsWith("#")) continue
            if (line.length > MAX_LINE) {
                rejected.add(Rejected(lineNumber, Error.LINE_TOO_LONG))
                continue
            }
            if (looksLikeCredential(line)) {
                rejected.add(Rejected(lineNumber, Error.CREDENTIAL_NOT_ALLOWED))
                continue
            }
            val tokens = line.split(Regex("\\s+")).filter { it.isNotEmpty() }
            if (tokens.size < 2 || tokens.size > 4) {
                rejected.add(Rejected(lineNumber, Error.WRONG_FIELD_COUNT))
                continue
            }
            val alias = tokens[0]
            val host = tokens[1]
            // A third field must be a port: a bare word there is not silently
            // reinterpreted as a user name, because the two are easy to swap.
            val port = if (tokens.size >= 3) tokens[2].toIntOrNull() else DEFAULT_PORT
            if (tokens.size >= 3 && port == null) {
                rejected.add(Rejected(lineNumber, Error.PORT_INVALID))
                continue
            }
            val user = if (tokens.size == 4) tokens[3] else ""
            val candidate = normalize(SshHost(alias, host, port ?: DEFAULT_PORT, user, ""))
            val invalid = validate(candidate)
            if (invalid != null) {
                rejected.add(Rejected(lineNumber, invalid))
                continue
            }
            val key = candidate.alias.lowercase()
            if (!seen.add(key)) {
                rejected.add(Rejected(lineNumber, Error.DUPLICATE_ALIAS))
                continue
            }
            accepted.add(candidate)
        }
        return TemplateParse(accepted, rejected)
    }

    /**
     * Merge parsed hosts into the stored list. Existing aliases (compared
     * case-insensitively) are kept and the incoming duplicate is dropped; the
     * result never exceeds [MAX_HOSTS].
     */
    fun merge(existing: List<SshHost>, incoming: List<SshHost>): MergeResult {
        val out = existing.toMutableList()
        val taken = existing.mapTo(HashSet()) { it.alias.lowercase() }
        var added = 0
        var duplicates = 0
        var overLimit = 0
        for (raw in incoming) {
            val candidate = normalize(raw)
            if (validate(candidate) != null) continue
            val key = candidate.alias.lowercase()
            if (key in taken) {
                duplicates++
                continue
            }
            if (out.size >= MAX_HOSTS) {
                overLimit++
                continue
            }
            taken.add(key)
            out.add(candidate)
            added++
        }
        return MergeResult(out, added, duplicates, overLimit)
    }

    /** Remove one entry by alias (case-insensitive). */
    fun remove(hosts: List<SshHost>, alias: String): List<SshHost> =
        hosts.filterNot { it.alias.equals(alias, ignoreCase = true) }

    /** Plain-text description of a host entry, for the read-only list. */
    fun describe(entry: SshHost): String {
        val userPart = if (entry.user.isBlank()) "" else entry.user + "@"
        val portPart = if (entry.port == DEFAULT_PORT) "" else ":" + entry.port
        return userPart + entry.host + portPart
    }
}
