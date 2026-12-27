package com.openminis.app.ssh

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import net.schmizz.sshj.SSHClient
import net.schmizz.sshj.transport.verification.HostKeyVerifier
import java.security.MessageDigest
import java.security.PublicKey

/**
 * [Doro fusion] REAL SSH connection via sshj (Apache-2.0).
 *
 * Two-step, trust on first use: [probe] connects once, accepts any host key
 * and returns its SHA-256 fingerprint; the user decides whether to trust it
 * (the UI stores it). [run] then refuses any other key and executes exactly
 * the command string the user typed — never a model-generated command.
 */
object SshClient {

    data class Result(val ok: Boolean, val text: String)

    private fun fingerprint(key: PublicKey): String {
        val d = MessageDigest.getInstance("SHA-256").digest(key.encoded)
        return "SHA256:" + d.joinToString("") { "%02x".format(it) }
    }

    private fun verifier(expected: String?, capture: ((String) -> Unit)? = null): HostKeyVerifier =
        object : HostKeyVerifier {
            override fun verify(hostname: String, port: Int, key: PublicKey): Boolean {
                val fp = fingerprint(key)
                capture?.invoke(fp)
                if (expected == null) return true   // probe mode
                return fp == expected
            }
            override fun findExistingAlgorithms(hostname: String, port: Int): MutableList<String> = mutableListOf()
        }

    /**
     * Connect, run one command, disconnect. Blocking → IO.
     *
     * Auth: a stored private key PEM ([privateKeyPem]) is tried with
     * public-key auth; otherwise the password is used. [keyPassphrase] is the
     * optional passphrase of an encrypted key. Never logs any secret.
     */
    suspend fun run(
        host: String,
        port: Int,
        user: String,
        password: String?,
        fingerprint: String?,
        command: String,
        timeoutMs: Long = 20_000L,
        privateKeyPem: String? = null,
        keyPassphrase: String? = null,
    ): Result = withContext(Dispatchers.IO) {
        val ssh = SSHClient()
        try {
            ssh.addHostKeyVerifier(verifier(fingerprint))
            ssh.connectTimeout = timeoutMs.toInt().coerceAtMost(30_000)
            ssh.connect(host, port)
            val pem = privateKeyPem?.takeIf { it.isNotBlank() }
            if (pem != null) {
                val finder = if (keyPassphrase.isNullOrEmpty()) null else {
                    net.schmizz.sshj.userauth.password.PasswordUtils
                        .createOneOff(keyPassphrase.toCharArray())
                }
                val provider = ssh.loadKeys(SshKeyPolicy.normalize(pem), null, finder)
                ssh.authPublickey(user, provider)
            } else if (!password.isNullOrEmpty()) {
                ssh.authPassword(user, password)
            } else {
                throw IllegalArgumentException("missing credentials")
            }
            val session = ssh.startSession()
            val cmd = session.exec(command)
            val out = cmd.inputStream.bufferedReader().readText()
            val err = cmd.errorStream.bufferedReader().readText()
            val exit = cmd.exitStatus
            cmd.close()
            session.close()
            val body = (out + if (err.isNotBlank()) "\n[stderr]\n$err" else "").trim().take(8000)
            Result(exit == 0, body.ifEmpty { if (exit == 0) "(no output)" else "(no output, exit $exit)" })
        } catch (e: Exception) {
            Result(false, "SSH 失败：" + (e.message ?: e.javaClass.simpleName))
        } finally {
            runCatching { ssh.disconnect() }
        }
    }

    /** Probe: connect only to obtain the host key fingerprint. */
    suspend fun probe(host: String, port: Int, timeoutMs: Long = 15_000L): Result =
        withContext(Dispatchers.IO) {
            var fp: String? = null
            val ssh = SSHClient()
            try {
                ssh.addHostKeyVerifier(verifier(null) { fp = it })
                ssh.connectTimeout = timeoutMs.toInt().coerceAtMost(30_000)
                ssh.connect(host, port)
                val got = fp
                if (got != null) Result(true, got) else Result(false, "未获取到主机密钥指纹")
            } catch (e: Exception) {
                Result(false, "探测失败：" + (e.message ?: e.javaClass.simpleName))
            } finally {
                runCatching { ssh.disconnect() }
            }
        }
}
