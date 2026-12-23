package com.openminis.app.ssh

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * [Doro fusion / Rikka SSH workspace] Pure JVM tests — DECLARED ONLY, not run
 * this round. They pin that host metadata is validated strictly and that
 * anything resembling a credential is refused instead of being stored.
 */
class SshHostPolicyTest {

    @Test
    fun plainHostPassesAndDefaultsAreAccepted() {
        assertNull(SshHostPolicy.validate(SshHost(alias = "home-nas", host = "192.168.1.20")))
        assertNull(SshHostPolicy.validate(SshHost(alias = "git", host = "git.example.org", port = 2222, user = "doro")))
        assertNull(SshHostPolicy.validate(SshHost(alias = "box", host = "nas.local")))
    }

    @Test
    fun aliasAndHostRejectBadShapes() {
        assertEquals(
            SshHostPolicy.Error.ALIAS_BLANK,
            SshHostPolicy.validate(SshHost(alias = "  ", host = "nas.local")),
        )
        assertEquals(
            SshHostPolicy.Error.ALIAS_INVALID,
            SshHostPolicy.validate(SshHost(alias = "two words", host = "nas.local")),
        )
        assertEquals(
            SshHostPolicy.Error.ALIAS_TOO_LONG,
            SshHostPolicy.validate(SshHost(alias = "a".repeat(33), host = "nas.local")),
        )
        // scheme, user@ and inline port are not host names
        assertEquals(
            SshHostPolicy.Error.HOST_INVALID,
            SshHostPolicy.validate(SshHost(alias = "a", host = "ssh://nas.local")),
        )
        assertEquals(
            SshHostPolicy.Error.HOST_INVALID,
            SshHostPolicy.validate(SshHost(alias = "a", host = "doro@nas.local")),
        )
        assertEquals(
            SshHostPolicy.Error.HOST_INVALID,
            SshHostPolicy.validate(SshHost(alias = "a", host = "nas.local:22")),
        )
        assertEquals(
            SshHostPolicy.Error.HOST_INVALID,
            SshHostPolicy.validate(SshHost(alias = "a", host = "999.1.1.1")),
        )
        assertEquals(
            SshHostPolicy.Error.HOST_INVALID,
            SshHostPolicy.validate(SshHost(alias = "a", host = "192.168.01.2")),
        )
        assertEquals(
            SshHostPolicy.Error.HOST_INVALID,
            SshHostPolicy.validate(SshHost(alias = "a", host = "-bad.example")),
        )
    }

    @Test
    fun portAndUserBoundsAreChecked() {
        assertEquals(
            SshHostPolicy.Error.PORT_INVALID,
            SshHostPolicy.validate(SshHost(alias = "a", host = "nas.local", port = 0)),
        )
        assertEquals(
            SshHostPolicy.Error.PORT_INVALID,
            SshHostPolicy.validate(SshHost(alias = "a", host = "nas.local", port = 70000)),
        )
        assertNull(SshHostPolicy.validate(SshHost(alias = "a", host = "nas.local", port = 65535)))
        assertEquals(
            SshHostPolicy.Error.USER_INVALID,
            SshHostPolicy.validate(SshHost(alias = "a", host = "nas.local", user = "do ro")),
        )
        assertEquals(
            SshHostPolicy.Error.USER_TOO_LONG,
            SshHostPolicy.validate(SshHost(alias = "a", host = "nas.local", user = "u".repeat(33))),
        )
    }

    @Test
    fun templateParsesCommentsAndOptionalFields() {
        val parse = SshHostPolicy.parseTemplate(
            """
            # my hosts
            home-nas 192.168.1.20
            git-box git.example.org 2222 git

            lab 10.0.0.5 22
            """.trimIndent(),
        )
        assertEquals(3, parse.accepted.size)
        assertTrue(parse.rejected.isEmpty())
        assertEquals(SshHost("home-nas", "192.168.1.20", 22, ""), parse.accepted[0])
        assertEquals(SshHost("git-box", "git.example.org", 2222, "git"), parse.accepted[1])
        assertEquals(SshHost("lab", "10.0.0.5", 22, ""), parse.accepted[2])
    }

    @Test
    fun credentialLookingLinesAreRefusedNotStored() {
        val parse = SshHostPolicy.parseTemplate(
            """
            nas nas.local 22 doro
            PasswordAuthentication yes
            deploy deploy.example.org 22 "secret"
            identityfile ~/.ssh/id_rsa
            box box.example.org 22 doro token=abc
            -----BEGIN OPENSSH PRIVATE KEY-----
            """.trimIndent(),
        )
        assertEquals(1, parse.accepted.size)
        assertEquals("nas", parse.accepted.single().alias)
        assertEquals(5, parse.rejected.size)
        assertTrue(parse.rejected.all { it.error == SshHostPolicy.Error.CREDENTIAL_NOT_ALLOWED })
        assertEquals(listOf(2, 3, 4, 5, 6), parse.rejected.map { it.lineNumber })
    }

    @Test
    fun wrongFieldCountAndBadPortAreReportedWithLineNumbers() {
        val parse = SshHostPolicy.parseTemplate(
            """
            only-alias
            nas nas.local 22 doro extra
            nas2 nas.local ssh
            """.trimIndent(),
        )
        assertTrue(parse.accepted.isEmpty())
        assertEquals(
            listOf(
                SshHostPolicy.Rejected(1, SshHostPolicy.Error.WRONG_FIELD_COUNT),
                SshHostPolicy.Rejected(2, SshHostPolicy.Error.WRONG_FIELD_COUNT),
                SshHostPolicy.Rejected(3, SshHostPolicy.Error.PORT_INVALID),
            ),
            parse.rejected,
        )
    }

    @Test
    fun duplicatesInsideOnePasteAreRejected() {
        val parse = SshHostPolicy.parseTemplate(
            """
            nas nas.local
            NAS other.local
            """.trimIndent(),
        )
        assertEquals(listOf("nas"), parse.accepted.map { it.alias })
        assertEquals(listOf(SshHostPolicy.Rejected(2, SshHostPolicy.Error.DUPLICATE_ALIAS)), parse.rejected)
    }

    @Test
    fun mergeSkipsExistingAliasesAndEnforcesLimit() {
        val existing = listOf(SshHost("nas", "nas.local", 22, ""))
        val incoming = listOf(
            SshHost("NAS", "other.local", 22, ""),
            SshHost("lab", "10.0.0.5", 22, "doro"),
        )
        val merged = SshHostPolicy.merge(existing, incoming)
        assertEquals(2, merged.hosts.size)
        assertEquals(1, merged.added)
        assertEquals(1, merged.duplicates)
        assertEquals(0, merged.overLimit)

        val full = (1..SshHostPolicy.MAX_HOSTS).map { SshHost("h$it", "host$it.local", 22, "") }
        val over = SshHostPolicy.merge(full, listOf(SshHost("extra", "extra.local")))
        assertEquals(SshHostPolicy.MAX_HOSTS, over.hosts.size)
        assertEquals(0, over.added)
        assertEquals(1, over.overLimit)
    }

    @Test
    fun removeIsCaseInsensitiveAndDescribeOmitsDefaultPort() {
        val hosts = listOf(SshHost("nas", "nas.local", 22, "doro"), SshHost("git", "git.example.org", 2222, ""))
        assertEquals(listOf("git"), SshHostPolicy.remove(hosts, "NAS").map { it.alias })
        assertEquals("doro@nas.local", SshHostPolicy.describe(hosts[0]))
        assertEquals("git.example.org:2222", SshHostPolicy.describe(hosts[1]))
    }

    @Test
    fun credentialMarkerDetectionIsCaseInsensitive() {
        assertTrue(SshHostPolicy.looksLikeCredential("PASSWORD=abc"))
        assertTrue(SshHostPolicy.looksLikeCredential("ssh-ed25519 AAAA..."))
        assertFalse(SshHostPolicy.looksLikeCredential("home-nas 192.168.1.20 22 doro"))
    }
}
