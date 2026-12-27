package com.openminis.app.ssh

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * [Doro fusion / SSH key auth] Pure JVM tests for the pasted-key policy.
 * Fixtures are synthetic text, no real key material.
 */
class SshKeyPolicyTest {

    private val openSsh = """
        -----BEGIN OPENSSH PRIVATE KEY-----
        b3BlbnNzaC1rZXktdjEAAAAA
        -----END OPENSSH PRIVATE KEY-----
    """.trimIndent().trim()

    private val rsa = "-----BEGIN RSA PRIVATE KEY-----\nMIIE\n-----END RSA PRIVATE KEY-----\n"

    private val pkcs8Encrypted =
        "-----BEGIN ENCRYPTED PRIVATE KEY-----\nMIIF\n-----END ENCRYPTED PRIVATE KEY-----\n"

    @Test
    fun normalizeUnifiesLineEndingsAndTrailingNewline() {
        val n = SshKeyPolicy.normalize("-----BEGIN X PRIVATE KEY-----\r\nabc\r\n-----END X PRIVATE KEY-----\r\n")
        assertFalse(n.contains("\r"))
        assertTrue(n.endsWith("\n"))
        assertEquals(n, SshKeyPolicy.normalize(n.substring(0, n.length - 1)))
    }

    @Test
    fun publicKeysAreDetected() {
        assertTrue(SshKeyPolicy.looksLikePublicKey("ssh-ed25519 AAAAC3Nza test@host"))
        assertTrue(SshKeyPolicy.looksLikePublicKey("ssh-rsa AAAAB3Nza"))
        assertTrue(SshKeyPolicy.looksLikePublicKey("ecdsa-sha2-nistp256 AAAAE2Vj"))
        assertFalse(SshKeyPolicy.looksLikePublicKey(openSsh))
    }

    @Test
    fun infoReportsTypeAndEncryption() {
        assertEquals("OpenSSH", SshKeyPolicy.info(openSsh)!!.type)
        assertFalse(SshKeyPolicy.info(openSsh)!!.encrypted)
        assertEquals("RSA", SshKeyPolicy.info(rsa)!!.type)
        assertTrue(SshKeyPolicy.info(pkcs8Encrypted)!!.encrypted)
        val legacyEncrypted = "-----BEGIN RSA PRIVATE KEY-----\nProc-Type: 4,ENCRYPTED\nabc\n-----END RSA PRIVATE KEY-----\n"
        assertTrue(SshKeyPolicy.info(legacyEncrypted)!!.encrypted)
        assertNull(SshKeyPolicy.info("not a key"))
        assertNull(SshKeyPolicy.info("-----BEGIN PRIVATE KEY-----\nabc")) // no END line
    }

    @Test
    fun validateAcceptsGoodKeysAndRejectsBad() {
        assertNull(SshKeyPolicy.validate(openSsh))
        assertNull(SshKeyPolicy.validate(rsa))
        assertEquals(SshKeyPolicy.Error.EMPTY, SshKeyPolicy.validate("   "))
        assertEquals(SshKeyPolicy.Error.EMPTY, SshKeyPolicy.validate(null))
        assertEquals(SshKeyPolicy.Error.IS_PUBLIC_KEY, SshKeyPolicy.validate("ssh-ed25519 AAAAC3Nza"))
        assertEquals(SshKeyPolicy.Error.NOT_PRIVATE_KEY, SshKeyPolicy.validate("hello world"))
        assertEquals(SshKeyPolicy.Error.TOO_LONG, SshKeyPolicy.validate("x".repeat(SshKeyPolicy.MAX_PEM_CHARS + 1)))
    }
}
