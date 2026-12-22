package za.kilowatch.ultimatefilemanager.network

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.IOException

class FtpTlsHelperTest {

    @Test
    fun `FtpTlsMode fromString parses valid aliases and defaults to PLAIN`() {
        assertEquals(FtpTlsMode.PLAIN, FtpTlsMode.fromString(null))
        assertEquals(FtpTlsMode.PLAIN, FtpTlsMode.fromString(""))
        assertEquals(FtpTlsMode.PLAIN, FtpTlsMode.fromString("PLAIN"))
        assertEquals(FtpTlsMode.PLAIN, FtpTlsMode.fromString("unknown"))
        assertEquals(FtpTlsMode.EXPLICIT, FtpTlsMode.fromString("EXPLICIT"))
        assertEquals(FtpTlsMode.EXPLICIT, FtpTlsMode.fromString("ftpes"))
        assertEquals(FtpTlsMode.IMPLICIT, FtpTlsMode.fromString("implicit"))
        assertEquals(FtpTlsMode.IMPLICIT, FtpTlsMode.fromString("FTPS"))
    }

    @Test
    fun `NetworkShare effectivePort resolves 21 for PLAIN and EXPLICIT and 990 for IMPLICIT`() {
        val plain = NetworkShare(type = ShareType.FTP, host = "example.com", port = 0, ftpTlsMode = "PLAIN")
        val explicit = plain.copy(ftpTlsMode = "EXPLICIT")
        val implicit = plain.copy(ftpTlsMode = "IMPLICIT")
        val custom = implicit.copy(port = 2121)

        assertEquals(21, plain.effectivePort)
        assertEquals(21, explicit.effectivePort)
        assertEquals(990, implicit.effectivePort)
        assertEquals(2121, custom.effectivePort)
    }

    @Test
    fun `classifyFtpError maps 534 and 522 and TLS 530 replies to FtpTlsRequiredException`() {
        val e534 = FtpTlsHelper.classifyFtpError(534, "534 Policy requires SSL.\r\n")
        assertTrue(e534 is FtpTlsRequiredException)
        assertEquals(534, (e534 as FtpTlsRequiredException).replyCode)
        assertEquals("534 Policy requires SSL.", e534.replyText)

        val e522 = FtpTlsHelper.classifyFtpError(522, "522 Data connection cannot be opened with this PROT setting.")
        assertTrue(e522 is FtpTlsRequiredException)

        val e530Tls = FtpTlsHelper.classifyFtpError(530, "530 Non-anonymous sessions must use encryption.")
        assertTrue(e530Tls is FtpTlsRequiredException)

        val e530Normal = FtpTlsHelper.classifyFtpError(530, "530 Login or password incorrect!")
        assertFalse(e530Normal is FtpTlsRequiredException)
        assertTrue(e530Normal is IOException)
    }

    @Test
    fun `sanitizeReply strips control characters and collapses whitespace`() {
        assertEquals("no reply", FtpTlsHelper.sanitizeReply(null))
        assertEquals("no reply", FtpTlsHelper.sanitizeReply("   "))
        assertEquals("534 Policy requires SSL.", FtpTlsHelper.sanitizeReply("534\r\nPolicy\t\trequires   SSL.\r\n"))
        assertEquals("clean text", FtpTlsHelper.sanitizeReply("clean\u001B\u202Etext\u0000"))
        assertEquals("CN= example.com", FtpTlsHelper.sanitizeDisplayText("CN=\u202Eexample.com\u0007"))
    }

    @Test(expected = IllegalArgumentException::class)
    fun `FtpTlsMode fromStringStrict rejects unknown non-blank mode`() {
        FtpTlsMode.fromStringStrict("BOGUS_MODE")
    }

    @Test
    fun `FtpSessionPool poolKey isolates TLS mode, allowInsecureTls, password, and fingerprint`() {
        val base = NetworkShare(
            type = ShareType.FTP,
            host = "192.168.1.10",
            port = 21,
            username = "pavel",
            password = "secret",
            ftpTlsMode = "PLAIN",
            allowInsecureTls = false,
            hostKeyFingerprint = null
        )
        val kPlain = FtpSessionPool.poolKey(base)
        val kExplicit = FtpSessionPool.poolKey(base.copy(ftpTlsMode = "EXPLICIT"))
        val kImplicit = FtpSessionPool.poolKey(base.copy(ftpTlsMode = "IMPLICIT"))
        val kInsecure = FtpSessionPool.poolKey(base.copy(ftpTlsMode = "EXPLICIT", allowInsecureTls = true))
        val kPwd = FtpSessionPool.poolKey(base.copy(password = "other"))
        val kFp = FtpSessionPool.poolKey(base.copy(ftpTlsMode = "EXPLICIT", hostKeyFingerprint = "abcd1234"))
        val kFpUpper = FtpSessionPool.poolKey(base.copy(ftpTlsMode = "EXPLICIT", hostKeyFingerprint = "ABCD1234"))

        assertNotEquals(kPlain, kExplicit)
        assertNotEquals(kExplicit, kImplicit)
        assertNotEquals(kExplicit, kInsecure)
        assertNotEquals(kPlain, kPwd)
        assertNotEquals(kExplicit, kFp)
        assertEquals(kFp, kFpUpper)
        assertFalse(kPlain.toString().contains("secret"))
        assertTrue(kPlain.toString().contains("<redacted>"))
    }
}
