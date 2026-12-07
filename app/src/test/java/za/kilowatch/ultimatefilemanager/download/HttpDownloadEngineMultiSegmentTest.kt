package za.kilowatch.ultimatefilemanager.download

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.BufferedReader
import java.io.File
import java.io.InputStreamReader
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.security.MessageDigest
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference
import kotlin.random.Random

class HttpDownloadEngineMultiSegmentTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    private class MiniHttpServer(
        private val handler: (method: String, path: String, headers: Map<String, String>, socket: Socket) -> Unit
    ) : AutoCloseable {
        val serverSocket = ServerSocket(0, 50, InetAddress.getByName("127.0.0.1"))
        val port: Int get() = serverSocket.localPort
        private val running = AtomicBoolean(true)
        private val acceptThread = Thread {
            while (running.get()) {
                try {
                    val client = serverSocket.accept()
                    Thread {
                        try {
                            val reader = BufferedReader(InputStreamReader(client.getInputStream()))
                            val requestLine = reader.readLine() ?: return@Thread
                            val parts = requestLine.split(" ")
                            val method = parts.getOrElse(0) { "GET" }
                            val path = parts.getOrElse(1) { "/" }
                            val headers = LinkedHashMap<String, String>()
                            var line = reader.readLine()
                            while (!line.isNullOrEmpty()) {
                                val idx = line.indexOf(':')
                                if (idx > 0) {
                                    headers[line.substring(0, idx).trim().lowercase()] = line.substring(idx + 1).trim()
                                }
                                line = reader.readLine()
                            }
                            handler(method, path, headers, client)
                        } catch (_: Exception) {
                        } finally {
                            runCatching { client.close() }
                        }
                    }.start()
                } catch (_: Exception) {
                }
            }
        }.apply { isDaemon = true; start() }

        override fun close() {
            running.set(false)
            runCatching { serverSocket.close() }
            acceptThread.interrupt()
        }
    }

    private fun sha256(bytes: ByteArray): String =
        MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }

    @Test
    fun multiSegmentDownload_8Connections_producesByteIdenticalFile() {
        val payload = ByteArray(4 * 1024 * 1024) // 4 MB
        Random(42).nextBytes(payload)
        val expectedHash = sha256(payload)
        val rangeRequestsSeen = CopyOnWriteArrayList<String>()

        MiniHttpServer { method, _, headers, socket ->
            val out = socket.getOutputStream()
            val range = headers["range"]
            if (method == "HEAD") {
                val resp = buildString {
                    append("HTTP/1.1 200 OK\r\n")
                    append("Content-Length: ${payload.size}\r\n")
                    append("Accept-Ranges: bytes\r\n")
                    append("ETag: \"v1-4mb\"\r\n")
                    append("Content-Disposition: attachment; filename=\"test_4mb.bin\"\r\n")
                    append("Connection: close\r\n\r\n")
                }
                out.write(resp.toByteArray())
                out.flush()
            } else if (range != null && range.startsWith("bytes=")) {
                rangeRequestsSeen.add(range)
                val spec = range.removePrefix("bytes=").split("-")
                val start = spec[0].toInt()
                val end = spec.getOrNull(1)?.takeIf { it.isNotEmpty() }?.toInt() ?: (payload.size - 1)
                val length = end - start + 1
                val resp = buildString {
                    append("HTTP/1.1 206 Partial Content\r\n")
                    append("Content-Range: bytes $start-$end/${payload.size}\r\n")
                    append("Content-Length: $length\r\n")
                    append("ETag: \"v1-4mb\"\r\n")
                    append("Connection: close\r\n\r\n")
                }
                out.write(resp.toByteArray())
                out.write(payload, start, length)
                out.flush()
            } else {
                val resp = "HTTP/1.1 200 OK\r\nContent-Length: ${payload.size}\r\nConnection: close\r\n\r\n"
                out.write(resp.toByteArray())
                out.write(payload)
                out.flush()
            }
        }.use { server ->
            val destDir = tempFolder.newFolder("multi")
            val engine = HttpDownloadEngine(context = null)
            val latch = CountDownLatch(1)
            val finishedFile = AtomicReference<File?>()
            val errorMsg = AtomicReference<String?>()

            engine.listener = object : HttpDownloadEngine.HttpListener {
                override fun onHttpProbed(id: String, fileName: String, totalBytes: Long, supportsRange: Boolean, etag: String?, lastModified: String?) = Unit
                override fun onHttpProgress(id: String, progressPercent: Int, downloadSpeedBytesPerSec: Long, etaSeconds: Long, downloadedBytes: Long, activeConnections: Int, segments: List<SegmentSplitter.SegmentState>) = Unit
                override fun onHttpSegmentsCheckpoint(id: String, segments: List<SegmentSplitter.SegmentState>, downloadedBytes: Long) = Unit
                override fun onHttpFinished(id: String, file: File) {
                    finishedFile.set(file)
                    latch.countDown()
                }
                override fun onHttpError(id: String, error: String, httpCode: Int, isRetryable: Boolean, isValidatorMismatch: Boolean) {
                    errorMsg.set(error)
                    latch.countDown()
                }
            }

            engine.startOrResumeDownload(
                HttpDownloadEngine.HttpDownloadRequest(
                    id = "multi-1",
                    url = "http://127.0.0.1:${server.port}/download",
                    destinationDir = destDir,
                    requestedSegments = 8,
                    minSplitSizeBytes = 512L * 1024L
                )
            )

            assertTrue("Download timed out", latch.await(15, TimeUnit.SECONDS))
            assertNull("Unexpected error: ${errorMsg.get()}", errorMsg.get())
            val outFile = finishedFile.get()
            assertNotNull(outFile)
            assertEquals("test_4mb.bin", outFile!!.name)
            assertEquals(expectedHash, sha256(outFile.readBytes()))
            assertFalse("Partial file should be cleaned up", File(destDir, "test_4mb.bin.ufmpart").exists())
            assertTrue("Expected >= 4 ranged segment requests, got ${rangeRequestsSeen.size}", rangeRequestsSeen.size >= 4)
        }
    }

    @Test
    fun nonRangeServer_fallsBackToSingleStreamCleanly() {
        val payload = ByteArray(256 * 1024)
        Random(7).nextBytes(payload)
        val expectedHash = sha256(payload)

        MiniHttpServer { method, _, _, socket ->
            val out = socket.getOutputStream()
            if (method == "HEAD") {
                out.write("HTTP/1.1 405 Method Not Allowed\r\nConnection: close\r\n\r\n".toByteArray())
            } else {
                val resp = "HTTP/1.1 200 OK\r\nContent-Length: ${payload.size}\r\nConnection: close\r\n\r\n"
                out.write(resp.toByteArray())
                out.write(payload)
            }
            out.flush()
        }.use { server ->
            val destDir = tempFolder.newFolder("single")
            val engine = HttpDownloadEngine(context = null)
            val latch = CountDownLatch(1)
            val finishedFile = AtomicReference<File?>()

            engine.listener = object : HttpDownloadEngine.HttpListener {
                override fun onHttpProbed(id: String, fileName: String, totalBytes: Long, supportsRange: Boolean, etag: String?, lastModified: String?) = Unit
                override fun onHttpProgress(id: String, progressPercent: Int, downloadSpeedBytesPerSec: Long, etaSeconds: Long, downloadedBytes: Long, activeConnections: Int, segments: List<SegmentSplitter.SegmentState>) = Unit
                override fun onHttpSegmentsCheckpoint(id: String, segments: List<SegmentSplitter.SegmentState>, downloadedBytes: Long) = Unit
                override fun onHttpFinished(id: String, file: File) { finishedFile.set(file); latch.countDown() }
                override fun onHttpError(id: String, error: String, httpCode: Int, isRetryable: Boolean, isValidatorMismatch: Boolean) { latch.countDown() }
            }

            engine.startOrResumeDownload(
                HttpDownloadEngine.HttpDownloadRequest(
                    id = "single-1",
                    url = "http://127.0.0.1:${server.port}/plain.bin",
                    destinationDir = destDir,
                    requestedSegments = 8
                )
            )

            assertTrue(latch.await(10, TimeUnit.SECONDS))
            val file = finishedFile.get()
            assertNotNull(file)
            assertEquals(expectedHash, sha256(file!!.readBytes()))
        }
    }

    @Test
    fun resumeWithEtagMismatch_reportsValidatorMismatch() {
        MiniHttpServer { _, _, _, socket ->
            val out = socket.getOutputStream()
            val resp = "HTTP/1.1 200 OK\r\nContent-Length: 4096\r\nAccept-Ranges: bytes\r\nETag: \"new-etag\"\r\nConnection: close\r\n\r\n"
            out.write(resp.toByteArray())
            out.flush()
        }.use { server ->
            val destDir = tempFolder.newFolder("etag")
            File(destDir, "file.bin.ufmpart").writeBytes(ByteArray(1024))
            val engine = HttpDownloadEngine(context = null)
            val latch = CountDownLatch(1)
            val mismatch = AtomicBoolean(false)

            engine.listener = object : HttpDownloadEngine.HttpListener {
                override fun onHttpProbed(id: String, fileName: String, totalBytes: Long, supportsRange: Boolean, etag: String?, lastModified: String?) = Unit
                override fun onHttpProgress(id: String, progressPercent: Int, downloadSpeedBytesPerSec: Long, etaSeconds: Long, downloadedBytes: Long, activeConnections: Int, segments: List<SegmentSplitter.SegmentState>) = Unit
                override fun onHttpSegmentsCheckpoint(id: String, segments: List<SegmentSplitter.SegmentState>, downloadedBytes: Long) = Unit
                override fun onHttpFinished(id: String, file: File) { latch.countDown() }
                override fun onHttpError(id: String, error: String, httpCode: Int, isRetryable: Boolean, isValidatorMismatch: Boolean) {
                    mismatch.set(isValidatorMismatch)
                    latch.countDown()
                }
            }

            engine.startOrResumeDownload(
                HttpDownloadEngine.HttpDownloadRequest(
                    id = "etag-1",
                    url = "http://127.0.0.1:${server.port}/file.bin",
                    destinationDir = destDir,
                    customFileName = "file.bin",
                    savedEtag = "\"old-etag\"",
                    existingTotalBytes = 4096L,
                    existingSupportsRange = true,
                    existingSegments = listOf(
                        SegmentSplitter.SegmentState(0, 0L, 4095L, downloadedBytes = 1024L, status = SegmentSplitter.SegmentStatus.PAUSED)
                    )
                )
            )

            assertTrue(latch.await(10, TimeUnit.SECONDS))
            assertTrue("Expected validator mismatch flag", mismatch.get())
        }
    }

    @Test
    fun crossOriginRedirect_stripsAuthorizationAndCookieHeaders() {
        val targetReceivedAuth = AtomicReference<String?>()
        val targetReceivedCookie = AtomicReference<String?>()
        val payload = "redirected-ok".toByteArray()

        // Target server on a DIFFERENT port (different origin!)
        MiniHttpServer { method, _, headers, socket ->
            targetReceivedAuth.set(headers["authorization"])
            targetReceivedCookie.set(headers["cookie"])
            val out = socket.getOutputStream()
            val resp = "HTTP/1.1 200 OK\r\nContent-Length: ${payload.size}\r\nConnection: close\r\n\r\n"
            out.write(resp.toByteArray())
            if (method != "HEAD") out.write(payload)
            out.flush()
        }.use { targetServer ->
            MiniHttpServer { _, _, _, socket ->
                val out = socket.getOutputStream()
                val resp = "HTTP/1.1 302 Found\r\nLocation: http://127.0.0.1:${targetServer.port}/final.txt\r\nConnection: close\r\n\r\n"
                out.write(resp.toByteArray())
                out.flush()
            }.use { originServer ->
                val destDir = tempFolder.newFolder("redir")
                val engine = HttpDownloadEngine(context = null)
                val latch = CountDownLatch(1)
                val finished = AtomicReference<File?>()

                engine.listener = object : HttpDownloadEngine.HttpListener {
                    override fun onHttpProbed(id: String, fileName: String, totalBytes: Long, supportsRange: Boolean, etag: String?, lastModified: String?) = Unit
                    override fun onHttpProgress(id: String, progressPercent: Int, downloadSpeedBytesPerSec: Long, etaSeconds: Long, downloadedBytes: Long, activeConnections: Int, segments: List<SegmentSplitter.SegmentState>) = Unit
                    override fun onHttpSegmentsCheckpoint(id: String, segments: List<SegmentSplitter.SegmentState>, downloadedBytes: Long) = Unit
                    override fun onHttpFinished(id: String, file: File) { finished.set(file); latch.countDown() }
                    override fun onHttpError(id: String, error: String, httpCode: Int, isRetryable: Boolean, isValidatorMismatch: Boolean) { latch.countDown() }
                }

                engine.startOrResumeDownload(
                    HttpDownloadEngine.HttpDownloadRequest(
                        id = "redir-1",
                        url = "http://127.0.0.1:${originServer.port}/start",
                        destinationDir = destDir,
                        headers = DownloadCredentialStore.HttpRequestHeaders(
                            cookie = "session=secret123",
                            basicAuthUser = "alice",
                            basicAuthPassword = "secret"
                        )
                    )
                )

                assertTrue(latch.await(10, TimeUnit.SECONDS))
                assertNotNull(finished.get())
                assertNull("Authorization must be stripped on cross-origin redirect", targetReceivedAuth.get())
                assertNull("Cookie must be stripped on cross-origin redirect", targetReceivedCookie.get())
            }
        }
    }
}
