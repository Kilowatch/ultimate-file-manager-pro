package za.kilowatch.ultimatefilemanager.network

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import fi.iki.elonen.NanoHTTPD
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.ConscryptMode
import za.kilowatch.ultimatefilemanager.util.FileTransferGuard
import java.io.ByteArrayOutputStream
import java.io.File
import java.net.HttpURLConnection
import java.net.ServerSocket
import java.net.Socket
import java.net.URL
import java.net.URLEncoder
import java.security.MessageDigest
import kotlin.random.Random

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
@ConscryptMode(ConscryptMode.Mode.OFF)
class TvPairingAndTransferTest {

    private lateinit var context: Context
    private var server: PairingServer? = null
    private var port: Int = 0
    private val testDeviceId = "phone-test-001"
    private val testAuthToken = "tok-test-secret-12345"
    private lateinit var tempDir: File

    @Before
    fun setup() {
        context = ApplicationProvider.getApplicationContext()
        val uiModeManager = context.getSystemService(Context.UI_MODE_SERVICE) as android.app.UiModeManager
        org.robolectric.Shadows.shadowOf(uiModeManager).currentModeType = android.content.res.Configuration.UI_MODE_TYPE_TELEVISION
        PairingManager.resetForTesting()
        context.getSharedPreferences("UFM_Pairing_Prefs", Context.MODE_PRIVATE).edit().clear().commit()

        tempDir = File(context.cacheDir, "tv_transfer_test_${System.nanoTime()}").apply { mkdirs() }

        // Register a paired phone device
        val pm = PairingManager.getInstance(context)
        pm.addOrUpdateDevice(
            PairedDevice(
                deviceId = testDeviceId,
                name = "Test Phone",
                lastIp = "127.0.0.1",
                lastPort = 8085,
                isConnected = false,
                isTv = false,
                manuallyDisconnected = false,
                authToken = testAuthToken
            )
        )

        port = ServerSocket(0).use { it.localPort }
        server = PairingServer(context, port).apply {
            start(60_000, false)
        }
    }

    @After
    fun tearDown() {
        try { server?.stop() } catch (_: Exception) { }
        server = null
        tempDir.deleteRecursively()
        PairingManager.resetForTesting()
    }

    private fun sha256(bytes: ByteArray): ByteArray =
        MessageDigest.getInstance("SHA-256").digest(bytes)

    @Test
    fun `upload and download preserve exact bytes and Content-Length for binary and empty files`() {
        val payloads = listOf(
            "empty.bin" to ByteArray(0),
            "binary_256k.bin" to Random(42).nextBytes(256 * 1024 + 137)
        )

        for ((name, data) in payloads) {
            val destFile = File(tempDir, name)
            val encodedPath = URLEncoder.encode(destFile.absolutePath, "UTF-8")

            // Upload
            val upConn = (URL("http://127.0.0.1:$port/tv/write?path=$encodedPath").openConnection() as HttpURLConnection).apply {
                requestMethod = "POST"
                doOutput = true
                setRequestProperty("X-UFM-DeviceId", testDeviceId)
                setRequestProperty("Authorization", "Bearer $testAuthToken")
                setRequestProperty("Content-Type", "application/octet-stream")
                setFixedLengthStreamingMode(data.size.toLong())
            }
            upConn.outputStream.use { it.write(data) }
            assertEquals("Upload should succeed for $name", 200, upConn.responseCode)
            upConn.disconnect()

            assertTrue("Uploaded file should exist", destFile.exists())
            assertEquals("Uploaded size mismatch for $name", data.size.toLong(), destFile.length())
            assertArrayEquals("Uploaded SHA-256 mismatch for $name", sha256(data), sha256(destFile.readBytes()))

            // Download and verify exact Content-Length + bytes
            val downConn = (URL("http://127.0.0.1:$port/tv/read?path=$encodedPath").openConnection() as HttpURLConnection).apply {
                requestMethod = "GET"
                setRequestProperty("X-UFM-DeviceId", testDeviceId)
                setRequestProperty("Authorization", "Bearer $testAuthToken")
            }
            assertEquals("Download should succeed for $name", 200, downConn.responseCode)
            assertEquals("Download Content-Length must match file size", data.size.toLong(), downConn.contentLengthLong)
            val downloaded = downConn.inputStream.use { it.readBytes() }
            downConn.disconnect()
            assertArrayEquals("Downloaded SHA-256 mismatch for $name", sha256(data), sha256(downloaded))
        }

        // Valid authenticated request should also keep device marked connected
        val updatedDevice = PairingManager.getInstance(context).getPairedDevice(testDeviceId)
        assertNotNull(updatedDevice)
        assertTrue("Authenticated paired device should be marked connected", updatedDevice!!.isConnected)
    }

    @Test
    fun `truncated upload returns 400 and deletes partial file`() {
        val destFile = File(tempDir, "truncated.bin")
        val encodedPath = URLEncoder.encode(destFile.absolutePath, "UTF-8")
        val declaredLen = 65_536
        val partialBytes = Random(99).nextBytes(4_096)

        val responseHead = Socket("127.0.0.1", port).use { socket ->
            socket.soTimeout = 5000
            val out = socket.getOutputStream()
            val header = buildString {
                append("POST /tv/write?path=$encodedPath HTTP/1.1\r\n")
                append("Host: 127.0.0.1:$port\r\n")
                append("X-UFM-DeviceId: $testDeviceId\r\n")
                append("Authorization: Bearer $testAuthToken\r\n")
                append("Content-Type: application/octet-stream\r\n")
                append("Content-Length: $declaredLen\r\n")
                append("Connection: close\r\n\r\n")
            }
            out.write(header.toByteArray(Charsets.UTF_8))
            out.write(partialBytes)
            out.flush()
            socket.shutdownOutput() // Simulate client disconnect mid-upload

            val respBuf = ByteArrayOutputStream()
            val tmp = ByteArray(1024)
            val inp = socket.getInputStream()
            while (true) {
                val n = inp.read(tmp)
                if (n <= 0) break
                respBuf.write(tmp, 0, n)
            }
            respBuf.toString("UTF-8")
        }

        assertTrue("Expected 400 Bad Request on truncated upload, got: $responseHead", responseHead.startsWith("HTTP/1.1 400"))
        assertFalse("Incomplete partial file must be deleted on truncated upload", destFile.exists())
    }

    @Test
    fun `chunked or missing Content-Length upload returns 411 Length Required`() {
        val destFile = File(tempDir, "chunked_rejected.bin")
        val encodedPath = URLEncoder.encode(destFile.absolutePath, "UTF-8")

        val responseHead = Socket("127.0.0.1", port).use { socket ->
            socket.soTimeout = 5000
            val out = socket.getOutputStream()
            val header = buildString {
                append("POST /tv/write?path=$encodedPath HTTP/1.1\r\n")
                append("Host: 127.0.0.1:$port\r\n")
                append("X-UFM-DeviceId: $testDeviceId\r\n")
                append("Authorization: Bearer $testAuthToken\r\n")
                append("Transfer-Encoding: chunked\r\n")
                append("Connection: close\r\n\r\n")
                append("4\r\nTEST\r\n0\r\n\r\n")
            }
            out.write(header.toByteArray(Charsets.UTF_8))
            out.flush()
            socket.shutdownOutput()
            socket.getInputStream().bufferedReader().readLine() ?: ""
        }

        assertTrue("Expected 411 Length Required, got: $responseHead", responseHead.contains("411"))
        assertFalse("File must not be created when Content-Length is missing", destFile.exists())
    }

    @Test
    fun `same-path rename returns 200 OK without corrupting file`() {
        val file = File(tempDir, "keep_me.bin")
        val content = Random(7).nextBytes(8192)
        file.writeBytes(content)

        val body = """{"path":"${file.absolutePath.replace("\\", "\\\\")}","newPath":"${file.absolutePath.replace("\\", "\\\\")}"}"""
        val conn = (URL("http://127.0.0.1:$port/tv/rename").openConnection() as HttpURLConnection).apply {
            requestMethod = "POST"
            doOutput = true
            setRequestProperty("X-UFM-DeviceId", testDeviceId)
            setRequestProperty("Authorization", "Bearer $testAuthToken")
            setRequestProperty("Content-Type", "application/json")
        }
        conn.outputStream.use { it.write(body.toByteArray(Charsets.UTF_8)) }
        assertEquals(200, conn.responseCode)
        conn.disconnect()

        assertTrue(file.exists())
        assertArrayEquals(content, file.readBytes())
    }

    @Test
    fun `unauthorized or manually disconnected device is blocked with 403`() {
        val file = File(tempDir, "secret.bin").apply { writeBytes("hello".toByteArray()) }
        val encodedPath = URLEncoder.encode(file.absolutePath, "UTF-8")

        // Wrong token
        val wrongTokenConn = (URL("http://127.0.0.1:$port/tv/read?path=$encodedPath").openConnection() as HttpURLConnection).apply {
            requestMethod = "GET"
            setRequestProperty("X-UFM-DeviceId", testDeviceId)
            setRequestProperty("Authorization", "Bearer wrong-token")
        }
        assertEquals(403, wrongTokenConn.responseCode)
        wrongTokenConn.disconnect()

        // Manually disconnected
        val pm = PairingManager.getInstance(context)
        val dev = pm.getPairedDevice(testDeviceId)!!
        dev.manuallyDisconnected = true
        pm.addOrUpdateDevice(dev)

        val disconnectedConn = (URL("http://127.0.0.1:$port/tv/read?path=$encodedPath").openConnection() as HttpURLConnection).apply {
            requestMethod = "GET"
            setRequestProperty("X-UFM-DeviceId", testDeviceId)
            setRequestProperty("Authorization", "Bearer $testAuthToken")
        }
        assertEquals(403, disconnectedConn.responseCode)
        disconnectedConn.disconnect()
    }

    @Test
    fun `connectToDevice returns false on failed connect and true on local disconnect`() = runBlocking {
        val pm = PairingManager.getInstance(context)
        pm.addOrUpdateDevice(
            PairedDevice(
                deviceId = "tv-unreachable-1",
                name = "Offline TV",
                lastIp = "127.0.0.1",
                lastPort = 1, // Unreachable port
                isConnected = false,
                isTv = true,
                manuallyDisconnected = false,
                certFingerprint = "aa".repeat(32),
                authToken = "tok"
            )
        )

        val connectResult = pm.connectToDevice(context, "tv-unreachable-1", connect = true)
        assertFalse("Failed connect to unreachable TV must return false", connectResult)

        val disconnectResult = pm.connectToDevice(context, "tv-unreachable-1", connect = false)
        assertTrue("Local disconnect must return true even when TV is unreachable", disconnectResult)
        assertTrue(pm.getPairedDevice("tv-unreachable-1")!!.manuallyDisconnected)
    }

    @Test
    fun `FileTransferGuard rejects truncated destination and only allows exact byte match`() = runBlocking {
        // Truncated 4 KB destination for 100 KB source must fail guardedCopy and block source deletion
        var attempts = 0
        val truncatedPassed = FileTransferGuard.guardedCopy(
            sourceName = "video.mp4",
            sourceSize = 100_000L,
            verifyDestSize = { 4_096L },
            doCopy = { attempts++ }
        )
        assertFalse("Truncated copy must fail guardedCopy", truncatedPassed)
        assertEquals("Should retry MAX_RETRIES times on truncation", FileTransferGuard.MAX_RETRIES + 1, attempts)
        assertFalse(
            "Move must block source deletion when destination is truncated",
            FileTransferGuard.requireSourceSafeToDelete(destSize = 4_096L, sourceSize = 100_000L, sourceName = "video.mp4")
        )

        // Exact match passes both guardedCopy and requireSourceSafeToDelete
        val exactPassed = FileTransferGuard.guardedCopy(
            sourceName = "video.mp4",
            sourceSize = 100_000L,
            verifyDestSize = { 100_000L },
            doCopy = {}
        )
        assertTrue("Exact byte match must pass guardedCopy", exactPassed)
        assertTrue(
            "Exact byte match must allow source deletion on Move",
            FileTransferGuard.requireSourceSafeToDelete(destSize = 100_000L, sourceSize = 100_000L, sourceName = "video.mp4")
        )

        // Empty 0-byte file
        assertTrue(FileTransferGuard.requireSourceSafeToDelete(destSize = 0L, sourceSize = 0L, sourceName = "empty.txt"))
        assertFalse(FileTransferGuard.requireSourceSafeToDelete(destSize = 0L, sourceSize = 512L, sourceName = "nonempty.txt"))

        // Cloud provider unknown size (-1L) allowed only when allowUnknownDestSize = true
        val cloudUnknownPassed = FileTransferGuard.guardedCopy(
            sourceName = "cloud.bin",
            sourceSize = 100_000L,
            verifyDestSize = { -1L },
            allowUnknownDestSize = true,
            doCopy = {}
        )
        assertTrue("Cloud provider -1L size should pass when allowUnknownDestSize = true", cloudUnknownPassed)

        // CancellationException inside verifyDestSize must propagate
        var cancelledPropagated = false
        try {
            FileTransferGuard.guardedCopy(
                sourceName = "cancel.bin",
                sourceSize = 100_000L,
                verifyDestSize = { throw kotlinx.coroutines.CancellationException("cancelled") },
                doCopy = {}
            )
        } catch (_: kotlinx.coroutines.CancellationException) {
            cancelledPropagated = true
        }
        assertTrue("CancellationException must not be swallowed by guardedCopy", cancelledPropagated)
    }

    @Test
    fun `updateConnectionStatus does not override manuallyDisconnected back to connected`() {
        val pm = PairingManager.getInstance(context)
        val dev = pm.getPairedDevice(testDeviceId)!!
        dev.manuallyDisconnected = true
        dev.isConnected = false
        pm.addOrUpdateDevice(dev)

        pm.updateConnectionStatus(testDeviceId, true)
        assertFalse("Manual disconnect must not be reverted by updateConnectionStatus(true)", pm.getPairedDevice(testDeviceId)!!.isConnected)
    }

    @Test
    fun `pair-status returns 200 when paired and 410 Gone after device is removed`() {
        val okConn = (URL("http://127.0.0.1:$port/pair-status").openConnection() as HttpURLConnection).apply {
            requestMethod = "GET"
            setRequestProperty("X-UFM-DeviceId", testDeviceId)
            setRequestProperty("Authorization", "Bearer $testAuthToken")
        }
        assertEquals(200, okConn.responseCode)
        val okBody = okConn.inputStream.bufferedReader().use { it.readText() }
        okConn.disconnect()
        assertTrue("Expected paired=true in response: $okBody", okBody.contains("\"paired\":true"))

        // Remove the phone on the TV
        PairingManager.getInstance(context).removeDevice(testDeviceId)

        val goneConn = (URL("http://127.0.0.1:$port/pair-status").openConnection() as HttpURLConnection).apply {
            requestMethod = "GET"
            setRequestProperty("X-UFM-DeviceId", testDeviceId)
            setRequestProperty("Authorization", "Bearer $testAuthToken")
        }
        assertEquals("Removed device must receive 410 Gone", 410, goneConn.responseCode)
        goneConn.disconnect()
    }
}
