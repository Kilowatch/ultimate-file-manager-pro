package za.kilowatch.ultimatefilemanager.server

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.os.Handler
import android.os.Looper
import android.util.Log
import androidx.core.content.ContextCompat
import io.ktor.http.*
import io.ktor.http.content.OutgoingContent
import io.ktor.server.application.*
import io.ktor.server.engine.*
import io.ktor.server.netty.*
import io.ktor.server.request.*
import io.ktor.server.response.*
import io.ktor.server.routing.*
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.w3c.dom.Element
import org.w3c.dom.Node
import za.kilowatch.ultimatefilemanager.R
import za.kilowatch.ultimatefilemanager.network.DlnaSsdpEngine
import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.io.IOException
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Embedded DLNA Media Server powered by Ktor Netty.
 *
 * Serves UPnP device descriptions, ContentDirectory / ConnectionManager
 * SOAP endpoints, and media file streaming to DLNA control points on the
 * local network.  Discovery is handled by [DlnaSsdpEngine].
 *
 * ## Architecture
 * ```
 * UfmDlnaServer (this)
 *  ├── Ktor Netty embedded server (HTTP)
 *  │   ├── GET  /description.xml      – UPnP device description
 *  │   ├── GET  /ContentDirectory.xml – ContentDirectory:1 SCPD
 *  │   ├── GET  /ConnectionManager.xml – ConnectionManager:1 SCPD
 *  │   ├── POST /cds/control          – ContentDirectory SOAP
 *  │   ├── POST /cms/control          – ConnectionManager SOAP
 *  │   ├── GET  /media/{id}           – Media file streaming (Range)
 *  │   └── HEAD /media/{id}           – Media file headers
 *  └── DlnaSsdpEngine (periodic NOTIFY alive)
 * ```
 *
 * ## Thread safety
 * - The Ktor server is started/stopped from the service thread.
 * - SSDP NOTIFY runs on the main looper (Handler).
 * - Route handlers run on Netty event-loop threads and delegate SOAP
 *   dispatch to thread-safe stateless objects ([DlnaContentDirectory],
 *   [DlnaConnectionManager]).
 * - [DlnaSecurityFilter] provides connection limiting, rate limiting,
 *   and path-validation services that are all thread-safe.
 */
class UfmDlnaServer(context: Context) {

    private val appContext: Context = context.applicationContext
    private val backgroundScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val stopRequested = AtomicBoolean(false)

    companion object {
        const val TAG = "UfmDlnaServer"
        const val DEFAULT_PORT = 8200

        /** Interval (ms) between periodic SSDP NOTIFY alive messages. */
        private const val NOTIFY_INTERVAL_MS = 1_700_000L

        /** Buffer size (bytes) used for media file streaming. */
        private const val STREAM_BUFFER_SIZE = 65536

        /** Hard cap on SOAP request bodies read into memory. */
        private const val MAX_SOAP_BODY_BYTES = 65536
    }

    // -----------------------------------------------------------------
    // Instance state
    // -----------------------------------------------------------------

    private var ktorServer: io.ktor.server.engine.EmbeddedServer<*, *>? = null

    /** Unique device name, generated once per instance. */
    private val udn: String = java.util.UUID.randomUUID().toString()

    private val notifyHandler = Handler(Looper.getMainLooper())

    private fun buildAnnouncedNtTypes(): List<Pair<String, String>> {
        val deviceType = "urn:schemas-upnp-org:device:MediaServer:1"
        val cdsType = "urn:schemas-upnp-org:service:ContentDirectory:1"
        val cmsType = "urn:schemas-upnp-org:service:ConnectionManager:1"
        return listOf(
            "upnp:rootdevice" to "uuid:$udn::upnp:rootdevice",
            "uuid:$udn"       to "uuid:$udn",
            deviceType        to "uuid:$udn::$deviceType",
            cdsType           to "uuid:$udn::$cdsType",
            cmsType           to "uuid:$udn::$cmsType"
        )
    }

    private val cachedIconPng: ByteArray by lazy { renderServerIconPng() }

    private fun renderServerIconPng(): ByteArray {
        val size = 48
        val bitmap = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
        return try {
            val canvas = Canvas(bitmap)
            val drawable = ContextCompat.getDrawable(appContext, R.drawable.ic_dlna)
                ?: ContextCompat.getDrawable(appContext, R.mipmap.ic_launcher)
            drawable?.let {
                it.setBounds(0, 0, size, size)
                it.draw(canvas)
            }
            val out = ByteArrayOutputStream()
            bitmap.compress(Bitmap.CompressFormat.PNG, 100, out)
            out.toByteArray()
        } finally {
            bitmap.recycle()
        }
    }

    private val notifyRunnable = object : Runnable {
        override fun run() {
            if (!isRunning || stopRequested.get()) return
            val ntTypes = buildAnnouncedNtTypes()
            backgroundScope.launch {
                if (!isRunning || stopRequested.get()) return@launch
                for ((ntVal, usnVal) in ntTypes) {
                    DlnaSsdpEngine.sendNotifyAlive(
                        nt = ntVal,
                        usn = usnVal,
                        location = serverLocation,
                        bypassRateLimit = true
                    )
                }
            }
            notifyHandler.postDelayed(this, NOTIFY_INTERVAL_MS)
        }
    }

    /** The current server location URL used in SSDP notifications. */
    @Volatile
    private var serverLocation: String = ""

    @Volatile
    var isRunning: Boolean = false
        private set

    // ── Start / Stop ──────────────────────────────────────────────────────────

    /**
     * Starts the DLNA Media Server on the given [bindAddress] and the
     * port configured through [DlnaServerPrefs].
     *
     * @param bindAddress The local Wi-Fi IP address to bind to.
     * @return `true` if the server started successfully; `false` on failure
     *         (port conflict, invalid address, etc.).
     */
    fun start(bindAddress: String): Boolean {
        if (isRunning) {
            Log.w(TAG, "DLNA server already running")
            return true
        }
        stopRequested.set(false)

        val port = DlnaServerPrefs.getDlnaServerPort(appContext)
        var ssdpAcquired = false

        return try {
            ktorServer = embeddedServer(Netty, port = port, host = bindAddress) {
                routing {
                    get("/description.xml") {
                        handleDeviceDescription(call)
                    }
                    get("/icon.png") {
                        handleIcon(call)
                    }
                    get("/ContentDirectory.xml") {
                        handleContentDirectoryScpd(call)
                    }
                    get("/ConnectionManager.xml") {
                        handleConnectionManagerScpd(call)
                    }
                    post("/cds/control") {
                        handleCdsControl(call)
                    }
                    post("/cms/control") {
                        handleCmsControl(call)
                    }
                    route("/cds/event") {
                        handle { handleGenaEvent(call) }
                    }
                    route("/cms/event") {
                        handle { handleGenaEvent(call) }
                    }
                    get("/media/{id}") {
                        handleMediaStream(call)
                    }
                    head("/media/{id}") {
                        handleMediaHead(call)
                    }
                }
            }
            ktorServer?.start(wait = false)

            if (stopRequested.get()) {
                cleanupStartupAbort(ssdpAcquired)
                return false
            }

            serverLocation = "http://$bindAddress:$port/description.xml"

            // Initialize media index and trigger background scan
            val folders = DlnaServerPrefs.getSharedFolders(appContext)
            DlnaMediaIndex.initialize(appContext, folders)
            DlnaMediaIndex.rescan()
            Log.i(TAG, "Media index scan started for ${folders.size} folder(s)")

            // Acquire SSDP engine (multicast socket, join group, acquire lock)
            val ssdpOk = DlnaSsdpEngine.acquire(appContext, bindAddress, "dlna_server")
            ssdpAcquired = ssdpOk
            Log.i(TAG, "SSDP engine initialization: ${if (ssdpOk) "OK" else "FAILED"}")

            // UPnP 1.0 §1.2.2: send NOTIFY for all 5 NT types (rootdevice, uuid,
            // device type, ContentDirectory:1, ConnectionManager:1).
            val notifyLocation = serverLocation
            val ntTypes = buildAnnouncedNtTypes()
            for (i in 0 until 3) {
                if (stopRequested.get()) {
                    cleanupStartupAbort(ssdpAcquired)
                    return false
                }
                for ((ntVal, usnVal) in ntTypes) {
                    DlnaSsdpEngine.sendNotifyAlive(
                        nt = ntVal,
                        usn = usnVal,
                        location = notifyLocation,
                        bypassRateLimit = true
                    )
                }
                Log.d(TAG, "Sent SSDP NOTIFY alive burst ${i + 1}/3")
                if (i < 2) {
                    try {
                        Thread.sleep(1000L)
                    } catch (_: InterruptedException) {
                        Thread.currentThread().interrupt()
                        cleanupStartupAbort(ssdpAcquired)
                        return false
                    }
                }
            }

            if (stopRequested.get()) {
                cleanupStartupAbort(ssdpAcquired)
                return false
            }

            // Schedule periodic announcements
            notifyHandler.postDelayed(notifyRunnable, NOTIFY_INTERVAL_MS)

            isRunning = true
            Log.i(TAG, "DLNA server started on $bindAddress:$port (SSDP ${if (ssdpOk) "active" else "offline — check Wi-Fi"})")
            true
        } catch (e: Exception) {
            Log.e(TAG, "Failed to start DLNA server on $bindAddress:$port", e)
            cleanupStartupAbort(ssdpAcquired)
            false
        }
    }

    private fun cleanupStartupAbort(ssdpAcquired: Boolean) {
        notifyHandler.removeCallbacks(notifyRunnable)
        if (ssdpAcquired) {
            for ((ntVal, usnVal) in buildAnnouncedNtTypes()) {
                DlnaSsdpEngine.sendByeBye(nt = ntVal, usn = usnVal)
            }
            DlnaSsdpEngine.release("dlna_server")
        }
        try {
            ktorServer?.stop(500, 1000)
        } catch (e: Exception) {
            Log.w(TAG, "Error stopping Ktor after aborted start", e)
        }
        ktorServer = null
        isRunning = false
    }

    /**
     * Stops the DLNA Media Server, sends SSDP byebye, cancels the periodic
     * NOTIFY loop, and shuts down the Ktor server gracefully.
     */
    fun stop() {
        val wasStopRequested = stopRequested.getAndSet(true)
        if (!isRunning && ktorServer == null) {
            if (!wasStopRequested) {
                Log.w(TAG, "DLNA server already stopped")
            }
            return
        }

        isRunning = false

        // Send SSDP byebye for all 5 announced NT types so no stale USNs remain
        for ((ntVal, usnVal) in buildAnnouncedNtTypes()) {
            DlnaSsdpEngine.sendByeBye(nt = ntVal, usn = usnVal)
        }
        DlnaSsdpEngine.release("dlna_server")

        // Stop the periodic NOTIFY loop
        notifyHandler.removeCallbacks(notifyRunnable)

        // Graceful Ktor shutdown (1000 ms grace, 2000 ms timeout)
        try {
            ktorServer?.stop(1000, 2000)
        } catch (e: Exception) {
            Log.e(TAG, "Error stopping Ktor server", e)
        }
        ktorServer = null
        Log.i(TAG, "DLNA server stopped")
    }

    /**
     * Reloads configured shared folders from [DlnaServerPrefs] and triggers
     * a background rescan while the server continues running.
     */
    fun reloadFoldersAndRescan() {
        val folders = DlnaServerPrefs.getSharedFolders(appContext)
        DlnaMediaIndex.initialize(appContext, folders)
        DlnaMediaIndex.rescan()
        Log.i(TAG, "Reloaded ${folders.size} shared folder(s) and triggered rescan")
    }

    // ── Route Handlers ───────────────────────────────────────────────────────

    private suspend fun handleIcon(call: ApplicationCall) {
        if (!acquireConnection(call)) return
        try {
            call.respondBytes(cachedIconPng, contentType = ContentType.Image.PNG)
        } finally {
            releaseConnection()
        }
    }

    private suspend fun handleGenaEvent(call: ApplicationCall) {
        if (!acquireConnection(call)) return
        try {
            val method = call.request.httpMethod.value.uppercase()
            when (method) {
                "SUBSCRIBE" -> {
                    val sid = call.request.headers["SID"] ?: "uuid:${java.util.UUID.randomUUID()}"
                    call.response.header("SID", sid)
                    call.response.header("TIMEOUT", "Second-1800")
                    call.respond(HttpStatusCode.OK)
                }
                "UNSUBSCRIBE" -> {
                    call.respond(HttpStatusCode.OK)
                }
                else -> {
                    call.respond(HttpStatusCode.MethodNotAllowed)
                }
            }
        } finally {
            releaseConnection()
        }
    }

    /**
     * GET /description.xml — UPnP device description.
     */
    private suspend fun handleDeviceDescription(call: ApplicationCall) {
        if (!acquireConnection(call)) return
        try {
            val serverName = DlnaServerPrefs.getDlnaServerName(appContext)
            val description = buildDeviceDescription(serverName)
            call.respondText(description, contentType = ContentType.Text.Xml)
        } finally {
            releaseConnection()
        }
    }

    /**
     * GET /ContentDirectory.xml — ContentDirectory:1 SCPD.
     */
    private suspend fun handleContentDirectoryScpd(call: ApplicationCall) {
        if (!acquireConnection(call)) return
        try {
            call.respondText(
                text = CONTENT_DIRECTORY_SCPD,
                contentType = ContentType.Text.Xml
            )
        } finally {
            releaseConnection()
        }
    }

    /**
     * GET /ConnectionManager.xml — ConnectionManager:1 SCPD.
     */
    private suspend fun handleConnectionManagerScpd(call: ApplicationCall) {
        if (!acquireConnection(call)) return
        try {
            call.respondText(
                text = CONNECTION_MANAGER_SCPD,
                contentType = ContentType.Text.Xml
            )
        } finally {
            releaseConnection()
        }
    }

    private suspend fun receiveBoundedSoapBytes(call: ApplicationCall, headersMap: Map<String, String>): ByteArray? {
        val declaredLength = call.request.headers[HttpHeaders.ContentLength]?.toLongOrNull()
        if (declaredLength != null && declaredLength > MAX_SOAP_BODY_BYTES) {
            return null
        }
        if (!DlnaSecurityFilter.validateRequestSize(headersMap, null)) {
            return null
        }
        val bytes = withContext(Dispatchers.IO) {
            val stream = call.receiveStream()
            val out = ByteArrayOutputStream()
            val buf = ByteArray(4096)
            var total = 0
            while (true) {
                val n = stream.read(buf)
                if (n == -1) break
                total += n
                if (total > MAX_SOAP_BODY_BYTES) {
                    return@withContext null
                }
                out.write(buf, 0, n)
            }
            out.toByteArray()
        } ?: return null
        if (!DlnaSecurityFilter.validateRequestSize(headersMap, bytes)) {
            return null
        }
        return bytes
    }

    /**
     * POST /cds/control — ContentDirectory SOAP action dispatch.
     */
    private suspend fun handleCdsControl(call: ApplicationCall) {
        if (!acquireConnection(call)) return
        try {
            val headersMap = buildHeadersMap(call)
            val bodyBytes = receiveBoundedSoapBytes(call, headersMap)
            if (bodyBytes == null) {
                call.respondText("Payload Too Large", status = HttpStatusCode(413, "Payload Too Large"))
                return
            }

            val soapActionHeader = call.request.headers["SOAPACTION"] ?: ""
            val sourceIp = call.request.local.remoteHost
            val soapBody = DlnaXmlParser.parseSoapBody(bodyBytes.inputStream())
            val actionName = extractSoapActionName(soapActionHeader).ifBlank {
                extractActionNameFromBody(soapBody)
            }

            val allowedRoots = DlnaServerPrefs.getSharedFolders(appContext).map { it.uri }

            // Strip "/description.xml" to get the base URL for media streams
            val mediaBaseUrl = serverLocation.removeSuffix("/description.xml")
            val result = DlnaContentDirectory.handleSoapActionWithStatus(
                actionName = actionName,
                soapBody = soapBody,
                sourceIp = sourceIp,
                allowedRoots = allowedRoots,
                baseUrl = mediaBaseUrl
            )

            call.response.header("EXT", "")
            val status = if (result.isFault) HttpStatusCode.InternalServerError else HttpStatusCode.OK
            call.respondText(
                text = result.xml,
                contentType = ContentType.Text.Xml.withCharset(Charsets.UTF_8),
                status = status
            )
        } catch (e: Exception) {
            Log.e(TAG, "Error handling CDS control action", e)
            call.response.header("EXT", "")
            call.respondText(
                text = buildSoapFault("Internal server error"),
                contentType = ContentType.Text.Xml.withCharset(Charsets.UTF_8),
                status = HttpStatusCode.InternalServerError
            )
        } finally {
            releaseConnection()
        }
    }

    /**
     * POST /cms/control — ConnectionManager SOAP action dispatch.
     */
    private suspend fun handleCmsControl(call: ApplicationCall) {
        if (!acquireConnection(call)) return
        try {
            val headersMap = buildHeadersMap(call)
            val bodyBytes = receiveBoundedSoapBytes(call, headersMap)
            if (bodyBytes == null) {
                call.respondText("Payload Too Large", status = HttpStatusCode(413, "Payload Too Large"))
                return
            }

            val soapActionHeader = call.request.headers["SOAPACTION"] ?: ""
            val soapBody = DlnaXmlParser.parseSoapBody(bodyBytes.inputStream())
            val actionName = extractSoapActionName(soapActionHeader).ifBlank {
                extractActionNameFromBody(soapBody)
            }

            val responseXml = DlnaConnectionManager.handleSoapAction(actionName, soapBody)
            val isFault = responseXml.contains("<s:Fault>")

            call.response.header("EXT", "")
            call.respondText(
                text = responseXml,
                contentType = ContentType.Text.Xml.withCharset(Charsets.UTF_8),
                status = if (isFault) HttpStatusCode.InternalServerError else HttpStatusCode.OK
            )
        } catch (e: Exception) {
            Log.e(TAG, "Error handling CMS control action", e)
            call.response.header("EXT", "")
            call.respondText(
                text = buildSoapFault("Internal server error"),
                contentType = ContentType.Text.Xml.withCharset(Charsets.UTF_8),
                status = HttpStatusCode.InternalServerError
            )
        } finally {
            releaseConnection()
        }
    }

    /**
     * GET /media/{id} — Stream a media file with optional HTTP Range support.
     */
    private suspend fun handleMediaStream(call: ApplicationCall) {
        if (!acquireConnection(call)) return
        try {
            val id = call.parameters["id"]
            if (id == null) {
                call.respond(HttpStatusCode.BadRequest)
                return
            }

            val mediaItem = DlnaMediaIndex.getItem(id)
            if (mediaItem == null || mediaItem.isContainer || mediaItem.mimeType.isBlank()) {
                call.respond(HttpStatusCode.NotFound)
                return
            }

            // Validate the item's path against allowed roots
            val allowedRoots = DlnaServerPrefs.getSharedFolders(appContext).map { it.uri }
            val validatedPath = DlnaSecurityFilter.validatePath(mediaItem.uri, allowedRoots)
            if (validatedPath == null) {
                call.respond(HttpStatusCode.Forbidden)
                return
            }

            // Rate-limit per source IP
            val sourceIp = call.request.local.remoteHost
            if (!DlnaSecurityFilter.allowRequest(
                    sourceIp, DlnaSecurityFilter.EndpointType.HTTP_STREAM
                )
            ) {
                call.respond(HttpStatusCode.TooManyRequests)
                return
            }

            streamMedia(call, mediaItem)
        } finally {
            releaseConnection()
        }
    }

    /**
     * HEAD /media/{id} — Return media headers without the body.
     */
    private suspend fun handleMediaHead(call: ApplicationCall) {
        if (!acquireConnection(call)) return
        try {
            val id = call.parameters["id"]
            if (id == null) {
                call.respond(HttpStatusCode.BadRequest)
                return
            }

            val mediaItem = DlnaMediaIndex.getItem(id)
            if (mediaItem == null || mediaItem.isContainer || mediaItem.mimeType.isBlank()) {
                call.respond(HttpStatusCode.NotFound)
                return
            }

            val allowedRoots = DlnaServerPrefs.getSharedFolders(appContext).map { it.uri }
            val validatedPath = DlnaSecurityFilter.validatePath(mediaItem.uri, allowedRoots)
            if (validatedPath == null) {
                call.respond(HttpStatusCode.Forbidden)
                return
            }

            val sourceIp = call.request.local.remoteHost
            if (!DlnaSecurityFilter.allowRequest(
                    sourceIp, DlnaSecurityFilter.EndpointType.HTTP_STREAM
                )
            ) {
                call.respond(HttpStatusCode.TooManyRequests)
                return
            }

            val parsedContentType = ContentType.parse(mediaItem.mimeType)
            call.respond(object : OutgoingContent.NoContent() {
                override val status: HttpStatusCode = HttpStatusCode.OK
                override val contentType: ContentType = parsedContentType
                override val contentLength: Long = mediaItem.size
                override val headers: Headers = Headers.build {
                    append(HttpHeaders.AcceptRanges, "bytes")
                    append("transferMode.dlna.org", "Streaming")
                    append("contentFeatures.dlna.org", DlnaXmlParser.DLNA_CONTENT_FEATURES)
                }
            })
        } finally {
            releaseConnection()
        }
    }

    // ── Media Streaming ──────────────────────────────────────────────────────

    /**
     * Streams [mediaItem] content to the client, handling HTTP Range requests
     * for partial content delivery.
     */
    private suspend fun streamMedia(
        call: ApplicationCall,
        mediaItem: MediaItem
    ) {
        val fileSize = mediaItem.size
        val rangeHeader = call.request.headers[HttpHeaders.Range]
        val rangeOutcome = parseRangeHeader(rangeHeader, fileSize)
        if (rangeOutcome is RangeParseResult.Unsatisfiable) {
            call.response.header(HttpHeaders.ContentRange, "bytes */$fileSize")
            call.respond(HttpStatusCode.RequestedRangeNotSatisfiable)
            return
        }

        val parsedContentType = ContentType.parse(mediaItem.mimeType)
        val startOffset = when (rangeOutcome) {
            is RangeParseResult.Satisfiable -> rangeOutcome.start
            else -> 0L
        }

        val openedStream: InputStream = try {
            withContext(Dispatchers.IO) {
                UfmFileSystemBridge.openInputStream(appContext, mediaItem.uri, startOffset)
            }
        } catch (e: IOException) {
            Log.w(TAG, "Unable to open media stream for ${mediaItem.id}", e)
            call.respond(HttpStatusCode.NotFound)
            return
        } catch (e: Exception) {
            Log.e(TAG, "Error opening media stream for ${mediaItem.id}", e)
            call.respond(HttpStatusCode.InternalServerError)
            return
        }

        try {
            if (rangeOutcome is RangeParseResult.Satisfiable) {
                val start = rangeOutcome.start
                val end = rangeOutcome.end
                val contentLength = end - start + 1

                call.response.header(HttpHeaders.ContentRange, "bytes $start-$end/$fileSize")
                call.response.header(HttpHeaders.AcceptRanges, "bytes")
                call.response.header("transferMode.dlna.org", "Streaming")
                call.response.header("contentFeatures.dlna.org", DlnaXmlParser.DLNA_CONTENT_FEATURES)

                call.respondOutputStream(parsedContentType, HttpStatusCode.PartialContent, contentLength) {
                    val buf = ByteArray(STREAM_BUFFER_SIZE)
                    var remaining = contentLength
                    openedStream.use { stream ->
                        while (remaining > 0) {
                            val toRead = minOf(buf.size.toLong(), remaining).toInt()
                            val n = stream.read(buf, 0, toRead)
                            if (n == -1) break
                            write(buf, 0, n)
                            remaining -= n
                        }
                    }
                }
            } else {
                call.response.header(HttpHeaders.AcceptRanges, "bytes")
                call.response.header("transferMode.dlna.org", "Streaming")
                call.response.header("contentFeatures.dlna.org", DlnaXmlParser.DLNA_CONTENT_FEATURES)

                val lengthOpt = if (fileSize >= 0L) fileSize else null
                call.respondOutputStream(parsedContentType, HttpStatusCode.OK, lengthOpt) {
                    val buf = ByteArray(STREAM_BUFFER_SIZE)
                    openedStream.use { stream ->
                        var n: Int
                        while (stream.read(buf).also { n = it } != -1) {
                            write(buf, 0, n)
                        }
                    }
                }
            }
        } catch (e: IOException) {
            // Client disconnect is expected — log at debug level
            Log.d(TAG, "Client disconnected during media stream: ${mediaItem.id}")
        } catch (e: Exception) {
            Log.e(TAG, "Error streaming media: ${mediaItem.id}", e)
        } finally {
            try {
                openedStream.close()
            } catch (e: Exception) {
                Log.w(TAG, "Error closing input stream for ${mediaItem.id}", e)
            }
        }
    }

    // ── Security Helpers ────────────────────────────────────────────────────

    /**
     * Acquires a connection slot and validates the request URI length.
     *
     * @return `true` if the request should proceed, `false` if the response
     *         has already been sent (503 Service Unavailable or 414 URI Too
     *         Long).
     */
    private suspend fun acquireConnection(call: ApplicationCall): Boolean {
        if (!DlnaSecurityFilter.tryAcquireConnection()) {
            call.respond(HttpStatusCode.ServiceUnavailable)
            return false
        }
        if (!DlnaSecurityFilter.validateUriLength(call.request.uri)) {
            DlnaSecurityFilter.releaseConnection()
            call.respondText("URI Too Long", status = HttpStatusCode(414, "URI Too Long"))
            return false
        }
        return true
    }

    /** Releases a connection slot acquired via [acquireConnection]. */
    private fun releaseConnection() {
        DlnaSecurityFilter.releaseConnection()
    }

    /**
     * Converts the Ktor request headers into a flat [Map] for the security
     * size validator.  When a header has multiple values only the first is
     * included.
     */
    private fun buildHeadersMap(call: ApplicationCall): Map<String, String> {
        val map = mutableMapOf<String, String>()
        for (name in call.request.headers.names()) {
            map[name] = call.request.headers[name] ?: ""
        }
        return map
    }

    // ── SOAP Helpers ────────────────────────────────────────────────────────

    /**
     * Extracts the action name from a SOAPACTION header value.
     *
     * Input:  `"urn:schemas-upnp-org:service:ContentDirectory:1#Browse"`
     * Output: `"Browse"`
     */
    private fun extractSoapActionName(soapAction: String): String {
        val cleaned = soapAction.trim().trim('"')
        val hashIndex = cleaned.lastIndexOf('#')
        return when {
            hashIndex >= 0 -> cleaned.substring(hashIndex + 1).trim()
            cleaned.startsWith("urn:", ignoreCase = true) -> ""
            else -> cleaned
        }
    }

    private fun extractActionNameFromBody(envelope: Element): String {
        var child = envelope.firstChild
        var body: Element? = null
        while (child != null) {
            if (child.nodeType == Node.ELEMENT_NODE) {
                val el = child as Element
                if (el.localName == "Body" || el.tagName == "Body" || el.tagName.endsWith(":Body")) {
                    body = el
                    break
                }
            }
            child = child.nextSibling
        }
        val target = body ?: envelope
        var actionNode = target.firstChild
        while (actionNode != null) {
            if (actionNode.nodeType == Node.ELEMENT_NODE) {
                val el = actionNode as Element
                return el.localName ?: el.tagName.substringAfter(':')
            }
            actionNode = actionNode.nextSibling
        }
        return ""
    }

    /**
     * Builds a minimal SOAP 1.1 fault envelope for internal error responses.
     */
    private fun buildSoapFault(message: String): String {
        val safeMessage = DlnaXmlParser.encodeXmlText(DlnaXmlParser.stripControlChars(message))
        return """<?xml version="1.0" encoding="UTF-8"?>
<s:Envelope xmlns:s="http://schemas.xmlsoap.org/soap/envelope/"
            s:encodingStyle="http://schemas.xmlsoap.org/soap/encoding/">
  <s:Body>
    <s:Fault>
      <faultcode>s:Client</faultcode>
      <faultstring>$safeMessage</faultstring>
    </s:Fault>
  </s:Body>
</s:Envelope>"""
    }

    // ── Range Header Parser ─────────────────────────────────────────────────

    internal sealed interface RangeParseResult {
        data object Absent : RangeParseResult
        data class Satisfiable(val start: Long, val end: Long) : RangeParseResult
        data object Unsatisfiable : RangeParseResult
    }

    /**
     * Parses an HTTP Range header and returns [RangeParseResult].
     */
    internal fun parseRangeHeader(
        rangeHeader: String?,
        fileSize: Long
    ): RangeParseResult {
        if (rangeHeader == null) return RangeParseResult.Absent
        if (fileSize <= 0L) return RangeParseResult.Unsatisfiable
        if (!rangeHeader.startsWith("bytes=", ignoreCase = true)) return RangeParseResult.Unsatisfiable

        val range = rangeHeader.substringAfter("bytes=").trim()
        val parts = range.split("-")
        if (parts.size != 2) return RangeParseResult.Unsatisfiable

        val startStr = parts[0].trim()
        val endStr = parts[1].trim()

        return when {
            // Suffix range: "-500" → last 500 bytes
            startStr.isEmpty() && endStr.isNotEmpty() -> {
                val suffixLength = endStr.toLongOrNull() ?: return RangeParseResult.Unsatisfiable
                if (suffixLength <= 0L) return RangeParseResult.Unsatisfiable
                val start = maxOf(0L, fileSize - suffixLength)
                RangeParseResult.Satisfiable(start, fileSize - 1)
            }
            // Explicit or open-ended range: "0-499" or "500-"
            startStr.isNotEmpty() -> {
                val start = startStr.toLongOrNull() ?: return RangeParseResult.Unsatisfiable
                if (start < 0L || start >= fileSize) return RangeParseResult.Unsatisfiable
                val end = if (endStr.isNotEmpty()) {
                    endStr.toLongOrNull() ?: return RangeParseResult.Unsatisfiable
                } else {
                    fileSize - 1
                }
                if (end < start) return RangeParseResult.Unsatisfiable
                RangeParseResult.Satisfiable(start, minOf(end, fileSize - 1))
            }
            else -> RangeParseResult.Unsatisfiable
        }
    }

    // ── Device Description XML ──────────────────────────────────────────────

    /**
     * Builds a complete UPnP device description XML string for a MediaServer:1
     * device.
     */
    private fun buildDeviceDescription(friendlyName: String): String {
        val safeName = DlnaXmlParser.encodeXmlText(DlnaXmlParser.stripControlChars(friendlyName))
        return """<?xml version="1.0"?>
<root xmlns="urn:schemas-upnp-org:device-1-0">
  <specVersion>
    <major>1</major>
    <minor>0</minor>
  </specVersion>
  <device>
    <deviceType>urn:schemas-upnp-org:device:MediaServer:1</deviceType>
    <dlna:X_DLNADOC xmlns:dlna="urn:schemas-dlna-org:device-1-0">DMS-1.50</dlna:X_DLNADOC>
    <friendlyName>$safeName</friendlyName>
    <manufacturer>UFM</manufacturer>
    <manufacturerURL></manufacturerURL>
    <modelName>UFM Media Server</modelName>
    <UDN>uuid:$udn</UDN>
    <iconList>
      <icon>
        <mimetype>image/png</mimetype>
        <width>48</width>
        <height>48</height>
        <depth>32</depth>
        <url>/icon.png</url>
      </icon>
    </iconList>
    <serviceList>
      <service>
        <serviceType>urn:schemas-upnp-org:service:ContentDirectory:1</serviceType>
        <serviceId>urn:upnp-org:serviceId:ContentDirectory</serviceId>
        <SCPDURL>/ContentDirectory.xml</SCPDURL>
        <controlURL>/cds/control</controlURL>
        <eventSubURL>/cds/event</eventSubURL>
      </service>
      <service>
        <serviceType>urn:schemas-upnp-org:service:ConnectionManager:1</serviceType>
        <serviceId>urn:upnp-org:serviceId:ConnectionManager</serviceId>
        <SCPDURL>/ConnectionManager.xml</SCPDURL>
        <controlURL>/cms/control</controlURL>
        <eventSubURL>/cms/event</eventSubURL>
      </service>
    </serviceList>
  </device>
</root>"""
    }

    // ── Static SCPD Documents ───────────────────────────────────────────────

    /**
     * Complete ContentDirectory:1 SCPD XML document describing the Browse,
     * Search, GetSearchCapabilities, GetSortCapabilities, and
     * GetSystemUpdateID actions along with their state variables.
     */
    private val CONTENT_DIRECTORY_SCPD: String = buildString {
        appendLine("""<?xml version="1.0" encoding="UTF-8"?>""")
        appendLine("""<scpd xmlns="urn:schemas-upnp-org:service-1-0">""")
        appendLine("""  <specVersion>""")
        appendLine("""    <major>1</major>""")
        appendLine("""    <minor>0</minor>""")
        appendLine("""  </specVersion>""")
        appendLine("""  <actionList>""")

        // --- Browse ---
        appendLine("""    <action>""")
        appendLine("""      <name>Browse</name>""")
        appendLine("""      <argumentList>""")
        appendLine("""        <argument><name>ObjectID</name><direction>in</direction><relatedStateVariable>A_ARG_TYPE_ObjectID</relatedStateVariable></argument>""")
        appendLine("""        <argument><name>BrowseFlag</name><direction>in</direction><relatedStateVariable>A_ARG_TYPE_BrowseFlag</relatedStateVariable></argument>""")
        appendLine("""        <argument><name>Filter</name><direction>in</direction><relatedStateVariable>A_ARG_TYPE_Filter</relatedStateVariable></argument>""")
        appendLine("""        <argument><name>StartingIndex</name><direction>in</direction><relatedStateVariable>A_ARG_TYPE_Index</relatedStateVariable></argument>""")
        appendLine("""        <argument><name>RequestedCount</name><direction>in</direction><relatedStateVariable>A_ARG_TYPE_Count</relatedStateVariable></argument>""")
        appendLine("""        <argument><name>SortCriteria</name><direction>in</direction><relatedStateVariable>A_ARG_TYPE_SortCriteria</relatedStateVariable></argument>""")
        appendLine("""        <argument><name>Result</name><direction>out</direction><relatedStateVariable>A_ARG_TYPE_Result</relatedStateVariable></argument>""")
        appendLine("""        <argument><name>NumberReturned</name><direction>out</direction><relatedStateVariable>A_ARG_TYPE_Count</relatedStateVariable></argument>""")
        appendLine("""        <argument><name>TotalMatches</name><direction>out</direction><relatedStateVariable>A_ARG_TYPE_Count</relatedStateVariable></argument>""")
        appendLine("""        <argument><name>UpdateID</name><direction>out</direction><relatedStateVariable>A_ARG_TYPE_UpdateID</relatedStateVariable></argument>""")
        appendLine("""      </argumentList>""")
        appendLine("""    </action>""")

        // --- Search ---
        appendLine("""    <action>""")
        appendLine("""      <name>Search</name>""")
        appendLine("""      <argumentList>""")
        appendLine("""        <argument><name>ContainerID</name><direction>in</direction><relatedStateVariable>A_ARG_TYPE_ObjectID</relatedStateVariable></argument>""")
        appendLine("""        <argument><name>SearchCriteria</name><direction>in</direction><relatedStateVariable>A_ARG_TYPE_SearchCriteria</relatedStateVariable></argument>""")
        appendLine("""        <argument><name>Filter</name><direction>in</direction><relatedStateVariable>A_ARG_TYPE_Filter</relatedStateVariable></argument>""")
        appendLine("""        <argument><name>StartingIndex</name><direction>in</direction><relatedStateVariable>A_ARG_TYPE_Index</relatedStateVariable></argument>""")
        appendLine("""        <argument><name>RequestedCount</name><direction>in</direction><relatedStateVariable>A_ARG_TYPE_Count</relatedStateVariable></argument>""")
        appendLine("""        <argument><name>SortCriteria</name><direction>in</direction><relatedStateVariable>A_ARG_TYPE_SortCriteria</relatedStateVariable></argument>""")
        appendLine("""        <argument><name>Result</name><direction>out</direction><relatedStateVariable>A_ARG_TYPE_Result</relatedStateVariable></argument>""")
        appendLine("""        <argument><name>NumberReturned</name><direction>out</direction><relatedStateVariable>A_ARG_TYPE_Count</relatedStateVariable></argument>""")
        appendLine("""        <argument><name>TotalMatches</name><direction>out</direction><relatedStateVariable>A_ARG_TYPE_Count</relatedStateVariable></argument>""")
        appendLine("""        <argument><name>UpdateID</name><direction>out</direction><relatedStateVariable>A_ARG_TYPE_UpdateID</relatedStateVariable></argument>""")
        appendLine("""      </argumentList>""")
        appendLine("""    </action>""")

        // --- GetSearchCapabilities ---
        appendLine("""    <action>""")
        appendLine("""      <name>GetSearchCapabilities</name>""")
        appendLine("""      <argumentList>""")
        appendLine("""        <argument><name>SearchCaps</name><direction>out</direction><relatedStateVariable>A_ARG_TYPE_SearchCapabilities</relatedStateVariable></argument>""")
        appendLine("""      </argumentList>""")
        appendLine("""    </action>""")

        // --- GetSortCapabilities ---
        appendLine("""    <action>""")
        appendLine("""      <name>GetSortCapabilities</name>""")
        appendLine("""      <argumentList>""")
        appendLine("""        <argument><name>SortCaps</name><direction>out</direction><relatedStateVariable>A_ARG_TYPE_SortCapabilities</relatedStateVariable></argument>""")
        appendLine("""      </argumentList>""")
        appendLine("""    </action>""")

        // --- GetSystemUpdateID ---
        appendLine("""    <action>""")
        appendLine("""      <name>GetSystemUpdateID</name>""")
        appendLine("""      <argumentList>""")
        appendLine("""        <argument><name>Id</name><direction>out</direction><relatedStateVariable>SystemUpdateID</relatedStateVariable></argument>""")
        appendLine("""      </argumentList>""")
        appendLine("""    </action>""")

        appendLine("""  </actionList>""")
        appendLine("""  <serviceStateTable>""")
        appendLine("""    <stateVariable sendEvents="no"><name>A_ARG_TYPE_ObjectID</name><dataType>string</dataType></stateVariable>""")
        appendLine("""    <stateVariable sendEvents="no"><name>A_ARG_TYPE_BrowseFlag</name><dataType>string</dataType><allowedValueList><allowedValue>BrowseMetadata</allowedValue><allowedValue>BrowseDirectChildren</allowedValue></allowedValueList></stateVariable>""")
        appendLine("""    <stateVariable sendEvents="no"><name>A_ARG_TYPE_Filter</name><dataType>string</dataType></stateVariable>""")
        appendLine("""    <stateVariable sendEvents="no"><name>A_ARG_TYPE_Count</name><dataType>ui4</dataType></stateVariable>""")
        appendLine("""    <stateVariable sendEvents="no"><name>A_ARG_TYPE_Index</name><dataType>ui4</dataType></stateVariable>""")
        appendLine("""    <stateVariable sendEvents="no"><name>A_ARG_TYPE_SortCriteria</name><dataType>string</dataType></stateVariable>""")
        appendLine("""    <stateVariable sendEvents="no"><name>A_ARG_TYPE_Result</name><dataType>string</dataType></stateVariable>""")
        appendLine("""    <stateVariable sendEvents="no"><name>A_ARG_TYPE_UpdateID</name><dataType>ui4</dataType></stateVariable>""")
        appendLine("""    <stateVariable sendEvents="no"><name>A_ARG_TYPE_SearchCriteria</name><dataType>string</dataType></stateVariable>""")
        appendLine("""    <stateVariable sendEvents="no"><name>A_ARG_TYPE_SearchCapabilities</name><dataType>string</dataType></stateVariable>""")
        appendLine("""    <stateVariable sendEvents="no"><name>A_ARG_TYPE_SortCapabilities</name><dataType>string</dataType></stateVariable>""")
        appendLine("""    <stateVariable sendEvents="yes"><name>SystemUpdateID</name><dataType>ui4</dataType></stateVariable>""")
        appendLine("""  </serviceStateTable>""")
        append("""</scpd>""")
    }

    /**
     * Complete ConnectionManager:1 SCPD XML document describing the
     * GetProtocolInfo, GetCurrentConnectionIDs, GetCurrentConnectionInfo,
     * and PrepareForConnection actions along with their state variables.
     */
    private val CONNECTION_MANAGER_SCPD: String = buildString {
        appendLine("""<?xml version="1.0" encoding="UTF-8"?>""")
        appendLine("""<scpd xmlns="urn:schemas-upnp-org:service-1-0">""")
        appendLine("""  <specVersion>""")
        appendLine("""    <major>1</major>""")
        appendLine("""    <minor>0</minor>""")
        appendLine("""  </specVersion>""")
        appendLine("""  <actionList>""")

        // --- GetProtocolInfo ---
        appendLine("""    <action>""")
        appendLine("""      <name>GetProtocolInfo</name>""")
        appendLine("""      <argumentList>""")
        appendLine("""        <argument><name>Source</name><direction>out</direction><relatedStateVariable>SourceProtocolInfo</relatedStateVariable></argument>""")
        appendLine("""        <argument><name>Sink</name><direction>out</direction><relatedStateVariable>SinkProtocolInfo</relatedStateVariable></argument>""")
        appendLine("""      </argumentList>""")
        appendLine("""    </action>""")

        // --- GetCurrentConnectionIDs ---
        appendLine("""    <action>""")
        appendLine("""      <name>GetCurrentConnectionIDs</name>""")
        appendLine("""      <argumentList>""")
        appendLine("""        <argument><name>ConnectionIDs</name><direction>out</direction><relatedStateVariable>CurrentConnectionIDs</relatedStateVariable></argument>""")
        appendLine("""      </argumentList>""")
        appendLine("""    </action>""")

        // --- GetCurrentConnectionInfo ---
        appendLine("""    <action>""")
        appendLine("""      <name>GetCurrentConnectionInfo</name>""")
        appendLine("""      <argumentList>""")
        appendLine("""        <argument><name>ConnectionID</name><direction>in</direction><relatedStateVariable>A_ARG_TYPE_ConnectionID</relatedStateVariable></argument>""")
        appendLine("""        <argument><name>RcsID</name><direction>out</direction><relatedStateVariable>A_ARG_TYPE_ConnectionID</relatedStateVariable></argument>""")
        appendLine("""        <argument><name>AVTransportID</name><direction>out</direction><relatedStateVariable>A_ARG_TYPE_ConnectionID</relatedStateVariable></argument>""")
        appendLine("""        <argument><name>ProtocolInfo</name><direction>out</direction><relatedStateVariable>A_ARG_TYPE_ProtocolInfo</relatedStateVariable></argument>""")
        appendLine("""        <argument><name>PeerConnectionManager</name><direction>out</direction><relatedStateVariable>A_ARG_TYPE_ConnectionManager</relatedStateVariable></argument>""")
        appendLine("""        <argument><name>PeerConnectionID</name><direction>out</direction><relatedStateVariable>A_ARG_TYPE_ConnectionID</relatedStateVariable></argument>""")
        appendLine("""        <argument><name>Direction</name><direction>out</direction><relatedStateVariable>A_ARG_TYPE_Direction</relatedStateVariable></argument>""")
        appendLine("""        <argument><name>Status</name><direction>out</direction><relatedStateVariable>A_ARG_TYPE_Status</relatedStateVariable></argument>""")
        appendLine("""      </argumentList>""")
        appendLine("""    </action>""")

        // --- PrepareForConnection ---
        appendLine("""    <action>""")
        appendLine("""      <name>PrepareForConnection</name>""")
        appendLine("""      <argumentList>""")
        appendLine("""        <argument><name>RemoteProtocolInfo</name><direction>in</direction><relatedStateVariable>A_ARG_TYPE_ProtocolInfo</relatedStateVariable></argument>""")
        appendLine("""        <argument><name>PeerConnectionManager</name><direction>in</direction><relatedStateVariable>A_ARG_TYPE_ConnectionManager</relatedStateVariable></argument>""")
        appendLine("""        <argument><name>PeerConnectionID</name><direction>in</direction><relatedStateVariable>A_ARG_TYPE_ConnectionID</relatedStateVariable></argument>""")
        appendLine("""        <argument><name>Direction</name><direction>in</direction><relatedStateVariable>A_ARG_TYPE_Direction</relatedStateVariable></argument>""")
        appendLine("""        <argument><name>ConnectionID</name><direction>out</direction><relatedStateVariable>A_ARG_TYPE_ConnectionID</relatedStateVariable></argument>""")
        appendLine("""        <argument><name>AVTransportID</name><direction>out</direction><relatedStateVariable>A_ARG_TYPE_ConnectionID</relatedStateVariable></argument>""")
        appendLine("""        <argument><name>RcsID</name><direction>out</direction><relatedStateVariable>A_ARG_TYPE_ConnectionID</relatedStateVariable></argument>""")
        appendLine("""      </argumentList>""")
        appendLine("""    </action>""")

        appendLine("""  </actionList>""")
        appendLine("""  <serviceStateTable>""")
        appendLine("""    <stateVariable sendEvents="no"><name>SourceProtocolInfo</name><dataType>string</dataType></stateVariable>""")
        appendLine("""    <stateVariable sendEvents="no"><name>SinkProtocolInfo</name><dataType>string</dataType></stateVariable>""")
        appendLine("""    <stateVariable sendEvents="yes"><name>CurrentConnectionIDs</name><dataType>string</dataType></stateVariable>""")
        appendLine("""    <stateVariable sendEvents="no"><name>A_ARG_TYPE_ConnectionID</name><dataType>ui4</dataType></stateVariable>""")
        appendLine("""    <stateVariable sendEvents="no"><name>A_ARG_TYPE_ProtocolInfo</name><dataType>string</dataType></stateVariable>""")
        appendLine("""    <stateVariable sendEvents="no"><name>A_ARG_TYPE_ConnectionManager</name><dataType>string</dataType></stateVariable>""")
        appendLine("""    <stateVariable sendEvents="no"><name>A_ARG_TYPE_Direction</name><dataType>string</dataType><allowedValueList><allowedValue>Input</allowedValue><allowedValue>Output</allowedValue></allowedValueList></stateVariable>""")
        appendLine("""    <stateVariable sendEvents="no"><name>A_ARG_TYPE_Status</name><dataType>string</dataType><allowedValueList><allowedValue>OK</allowedValue><allowedValue>ContentFormatMismatch</allowedValue><allowedValue>InsufficientBandwidth</allowedValue><allowedValue>UnreliableChannel</allowedValue><allowedValue>Unknown</allowedValue></allowedValueList></stateVariable>""")
        appendLine("""  </serviceStateTable>""")
        append("""</scpd>""")
    }
}
