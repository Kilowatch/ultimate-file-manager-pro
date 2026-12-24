package za.kilowatch.ultimatefilemanager.network

import org.apache.commons.net.ftp.FTPClient
import org.apache.commons.net.ftp.FTPFile
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.io.IOException
import java.lang.reflect.Proxy
import javax.net.ssl.SSLSession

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

    @Test
    fun `HostOnlySessionCache shares cached session bytes across ports and PASV IP fallback with defensive copy`() {
        val cache = FtpTlsHelper.HostOnlySessionCache()
        val fakeSession = Proxy.newProxyInstance(
            SSLSession::class.java.classLoader,
            arrayOf(SSLSession::class.java)
        ) { _, method, _ ->
            when (method.name) {
                "getPeerHost" -> "FTP.Example.COM"
                else -> null
            }
        } as SSLSession

        val sessionBytes = byteArrayOf(1, 2, 3, 4, 5)
        cache.putSessionData(fakeSession, sessionBytes)
        // Mutating caller's array must not mutate cached copy
        sessionBytes[0] = 99

        val fetched = cache.getSessionData("ftp.example.com", 50123)
        assertArrayEquals(byteArrayOf(1, 2, 3, 4, 5), fetched)
        // Mutating returned array must not mutate cached copy
        fetched!![1] = 88
        assertArrayEquals(byteArrayOf(1, 2, 3, 4, 5), cache.getSessionData("FTP.EXAMPLE.COM", 21))
        // Per-connection PASV IP fallback returns control session when host is resolved IP
        assertArrayEquals(byteArrayOf(1, 2, 3, 4, 5), cache.getSessionData("203.0.113.10", 50123))
        assertNull(cache.getSessionData(null, 50123))
        assertNull(cache.getSessionData("   ", 50123))

        // Strict cache without connection fallback isolates different hosts
        val strictCache = FtpTlsHelper.HostOnlySessionCache(fallbackToConnectionSession = false)
        strictCache.putSessionData(fakeSession, byteArrayOf(7, 8))
        assertNull(strictCache.getSessionData("other.example.com", 50123))
    }

    @Test
    fun `FtpSessionPool markForceTls12 tracks per-share fallback and clears on closeAll`() {
        val share1 = NetworkShare(type = ShareType.FTP, host = "192.168.1.20", port = 21, ftpTlsMode = "EXPLICIT")
        val share2 = share1.copy(host = "192.168.1.21")
        FtpSessionPool.closeAll()
        assertFalse(FtpSessionPool.isForceTls12(share1))
        assertFalse(FtpSessionPool.isForceTls12(share2))

        FtpSessionPool.markForceTls12(share1)
        assertTrue(FtpSessionPool.isForceTls12(share1))
        assertFalse(FtpSessionPool.isForceTls12(share2))

        FtpSessionPool.closeAll()
        assertFalse(FtpSessionPool.isForceTls12(share1))
    }

    @Test
    fun `isTlsSessionResumptionError matches 425 TLS session resumption messages and nested causes`() {
        assertFalse(FtpTlsHelper.isTlsSessionResumptionError(null))
        assertTrue(
            FtpTlsHelper.isTlsSessionResumptionError(
                IOException("FTP error (425): 425 Cannot secure data connection – TLS session resumption required.")
            )
        )
        assertTrue(
            FtpTlsHelper.isTlsSessionResumptionError(
                RuntimeException(
                    "outer",
                    IOException("FTP error (425): 425 TLS session of data connection not resumed.")
                )
            )
        )
        assertFalse(
            FtpTlsHelper.isTlsSessionResumptionError(
                IOException("FTP error (550): 550 invalid file name or path")
            )
        )
        assertFalse(
            FtpTlsHelper.isTlsSessionResumptionError(
                IOException("FTP error (425): 425 Can't open data connection.")
            )
        )
    }

    @Test
    fun `listFilesRobust preserves 425 TLS error instead of masking with LIST -a 550`() {
        var listHiddenCalled = false
        val fakeClient = object : FTPClient() {
            private var code = 0
            private var reply = ""

            override fun hasFeature(feature: String?): Boolean = feature == "MLSD"

            override fun mlistDir(pathname: String?): Array<FTPFile> {
                code = 425
                reply = "425 TLS session of data connection not resumed."
                throw IOException("425 TLS session of data connection not resumed.")
            }

            override fun listFiles(pathname: String?): Array<FTPFile> {
                if (listHiddenFiles) {
                    listHiddenCalled = true
                    code = 550
                    reply = "550 invalid file name or path"
                } else {
                    code = 425
                    reply = "425 Cannot secure data connection – TLS session resumption required."
                }
                return emptyArray()
            }

            override fun getReplyCode(): Int = code
            override fun getReplyString(): String = reply
        }

        try {
            FtpShareClient.listFilesRobust(fakeClient, "/")
            fail("Expected IOException with 425")
        } catch (e: IOException) {
            assertTrue("Expected 425 error, got: ${e.message}", e.message.orEmpty().contains("425"))
            assertFalse("LIST -a must not be called after fatal 425", listHiddenCalled)
            assertFalse("listHiddenFiles must be reset", fakeClient.listHiddenFiles)
        }
    }

    @Test
    fun `listFilesRobust propagates SSLException from mlistDir and ignores LIST -a 550 on empty dir`() {
        val sslClient = object : FTPClient() {
            override fun hasFeature(feature: String?): Boolean = true
            override fun mlistDir(pathname: String?): Array<FTPFile> {
                throw javax.net.ssl.SSLHandshakeException("data channel TLS failed")
            }
            override fun getReplyCode(): Int = 150
            override fun getReplyString(): String = "150 Opening data connection."
        }
        try {
            FtpShareClient.listFilesRobust(sslClient, "/")
            fail("Expected SSLHandshakeException")
        } catch (_: javax.net.ssl.SSLHandshakeException) { /* expected */ }

        val emptyDirClient = object : FTPClient() {
            private var code = 226
            private var reply = "226 Transfer complete."
            override fun hasFeature(feature: String?): Boolean = false
            override fun listFiles(pathname: String?): Array<FTPFile> {
                if (listHiddenFiles) {
                    code = 550
                    reply = "550 invalid file name or path"
                    return emptyArray()
                }
                code = 226
                reply = "226 Transfer complete."
                return emptyArray()
            }
            override fun getReplyCode(): Int = code
            override fun getReplyString(): String = reply
        }
        val files = FtpShareClient.listFilesRobust(emptyDirClient, "/")
        assertEquals(0, files.size)
        assertFalse(emptyDirClient.listHiddenFiles)
    }
}
