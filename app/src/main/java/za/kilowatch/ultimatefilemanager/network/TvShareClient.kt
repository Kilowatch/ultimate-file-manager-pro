package za.kilowatch.ultimatefilemanager.network

import android.content.Context
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException
import java.io.InputStream
import java.net.ConnectException
import java.net.NoRouteToHostException
import java.net.SocketTimeoutException
import java.net.URLEncoder
import za.kilowatch.ultimatefilemanager.UfmApplication

/**
 * Client for interacting with a connected TV's PairingServer over HTTPS.
 * All connections use [LanHttpsClient] which pins to the bundled self-signed certificate.
 */
object TvShareClient {

    private fun getBaseUrl(share: NetworkShare): String {
        val latestIp = getDeviceForShare(share)?.lastIp?.takeIf { it.isNotBlank() } ?: share.host
        return "https://$latestIp:${share.port}"
    }

    private fun context(): Context = UfmApplication.instance

    private fun getDeviceForShare(share: NetworkShare): PairedDevice? {
        val pm = PairingManager.getInstance(context())
        return pm.getPairedDevice(share.id) ?: pm.getAllPairedDevices().find {
            it.lastIp == share.host && it.lastPort == share.port
        }
    }

    private fun isTransientConnectFailure(t: Throwable): Boolean =
        t is ConnectException || t is SocketTimeoutException || t is NoRouteToHostException

    private fun resolveCandidateShare(share: NetworkShare): Pair<PairedDevice, NetworkShare>? {
        val device = getDeviceForShare(share) ?: return null
        if (device.certFingerprint.isNullOrBlank()) return null
        val newIp = PairingDiscovery.resolveDeviceIpBlocking(context(), device.deviceId, timeoutMs = 2000L)
            ?: return null
        return Pair(device, share.copy(host = newIp))
    }

    private inline fun <T> withRediscoveryRetry(share: NetworkShare, block: (NetworkShare) -> T): T {
        return try {
            block(share)
        } catch (e: Exception) {
            if (!isTransientConnectFailure(e)) throw e
            val (device, candidateShare) = resolveCandidateShare(share) ?: throw e
            val result = block(candidateShare)
            // Persist newIp only after pinned TLS request succeeded
            val pm = PairingManager.getInstance(context())
            val latest = pm.getPairedDevice(device.deviceId) ?: device
            if (candidateShare.host != latest.lastIp) {
                pm.addOrUpdateDevice(latest.copy(lastIp = candidateShare.host))
            }
            result
        }
    }

    private fun addAuthHeaders(connection: javax.net.ssl.HttpsURLConnection, share: NetworkShare) {
        val myId = PairingManager.getInstance(context()).getMyDeviceId()
        connection.setRequestProperty("X-UFM-DeviceId", myId)
        
        val device = getDeviceForShare(share)
        if (device != null && !device.authToken.isNullOrEmpty()) {
            connection.setRequestProperty("Authorization", "Bearer ${device.authToken}")
        }
    }

    private fun checkUpgradedToken(share: NetworkShare, connection: javax.net.ssl.HttpsURLConnection) {
        val upgradedToken = connection.getHeaderField("X-UFM-Upgraded-Token")
        if (!upgradedToken.isNullOrEmpty()) {
            val pm = PairingManager.getInstance(context())
            val device = getDeviceForShare(share)
            if (device != null && device.authToken != upgradedToken) {
                device.authToken = upgradedToken
                pm.addOrUpdateDevice(device)
            }
        }
    }

    /**
     * Resolves the stored certificate fingerprint for a TV share by matching
     * the share's host and port against the paired devices list.
     */
    private fun getCertFingerprintForShare(share: NetworkShare): String? {
        return getDeviceForShare(share)?.certFingerprint
    }

    // A simple POST request for commands
    private fun postCommand(share: NetworkShare, endpoint: String, jsonBody: JSONObject) {
        withRediscoveryRetry(share) { targetShare ->
            val urlStr = "${getBaseUrl(targetShare)}$endpoint"
            var connection: javax.net.ssl.HttpsURLConnection? = null
            try {
                connection = LanHttpsClient.openConnection(context(), urlStr, getCertFingerprintForShare(targetShare))
                connection.requestMethod = "POST"
                connection.doOutput = true
                connection.setRequestProperty("Content-Type", "application/json")
                connection.setRequestProperty("Connection", "close") // Prevent Keep-Alive starvation
                addAuthHeaders(connection, targetShare)
                connection.connectTimeout = 10000
                connection.readTimeout = 15000

                val bodyString = jsonBody.toString()
                connection.outputStream.use { out ->
                    out.write(bodyString.toByteArray(Charsets.UTF_8))
                }

                val code = connection.responseCode
                checkUpgradedToken(targetShare, connection)
                if (code !in 200..299) {
                    val errorMsg = try { connection.errorStream?.bufferedReader()?.readText() } catch (e: Exception) { "Unknown Error" }
                    throw Exception("TV Error ($code): $errorMsg")
                }
            } finally {
                connection?.disconnect()
            }
        }
    }

    fun listFiles(share: NetworkShare, path: String): List<NetworkFile> = withRediscoveryRetry(share) { targetShare ->
        val urlStr = if (path.isEmpty()) {
            "${getBaseUrl(targetShare)}/tv/drives"
        } else {
            "${getBaseUrl(targetShare)}/tv/files?path=${URLEncoder.encode(path, "UTF-8")}"
        }

        var connection: javax.net.ssl.HttpsURLConnection? = null
        try {
            connection = LanHttpsClient.openConnection(context(), urlStr, getCertFingerprintForShare(targetShare))
            connection.requestMethod = "GET"
            connection.setRequestProperty("Connection", "close") // Prevent Keep-Alive starvation
            addAuthHeaders(connection, targetShare)
            connection.connectTimeout = 10000
            connection.readTimeout = 15000

            val code = connection.responseCode
            checkUpgradedToken(targetShare, connection)
            if (code == 200) {
                val responseString = connection.inputStream.bufferedReader().use { it.readText() }
                val jsonArray = JSONArray(responseString)
                val files = mutableListOf<NetworkFile>()
                for (i in 0 until jsonArray.length()) {
                    val item = jsonArray.getJSONObject(i)
                    val folderName = item.getString("name")
                    // Use `label` (human-readable) if provided by the server; fall back to raw folder name
                    val displayName = item.optString("label", "").takeIf { it.isNotBlank() } ?: folderName
                    files.add(
                        NetworkFile(
                            name = displayName,  // Shown in UI (e.g. "Internal Storage")
                            path = item.getString("path"),
                            isDirectory = item.getBoolean("isDirectory"),
                            size = item.optLong("size", 0L),
                            lastModified = item.optLong("lastModified", 0L),
                            freeSpace = item.optLong("freeSpace", -1L)
                        )
                    )
                }
                files
            } else {
                val errorMsg = try { connection.errorStream?.bufferedReader()?.readText() } catch (e: Exception) { "Unknown Error" }
                throw Exception("Failed to list TV files ($code): $errorMsg")
            }
        } finally {
            connection?.disconnect()
        }
    }

    fun mkdir(share: NetworkShare, path: String) {
        postCommand(share, "/tv/mkdir", JSONObject().put("path", path))
    }

    fun deleteFile(share: NetworkShare, path: String) {
        postCommand(share, "/tv/delete", JSONObject().put("path", path))
    }

    fun deleteDir(share: NetworkShare, path: String) {
        postCommand(share, "/tv/delete", JSONObject().put("path", path))
    }

    fun rename(share: NetworkShare, path: String, newPath: String) {
        postCommand(share, "/tv/rename", JSONObject().apply {
            put("path", path)
            put("newPath", newPath)
        })
    }

    suspend fun openInputStream(device: NetworkShare, remotePath: String): InputStream = withContext(Dispatchers.IO) {
        withRediscoveryRetry(device) { targetShare ->
            val urlStr = "${getBaseUrl(targetShare)}/tv/read?path=${URLEncoder.encode(remotePath, "UTF-8")}"
            val connection = LanHttpsClient.openConnection(context(), urlStr, getCertFingerprintForShare(targetShare))
            try {
                connection.requestMethod = "GET"
                connection.setRequestProperty("Connection", "close")
                addAuthHeaders(connection, targetShare)
                connection.connectTimeout = 10000
                connection.readTimeout = 0 // Infinite read timeout while streaming

                val code = connection.responseCode
                checkUpgradedToken(targetShare, connection)
                if (code in 200..299) {
                    val rawStream = connection.inputStream
                    object : java.io.FilterInputStream(rawStream) {
                        @Volatile
                        private var closed = false
                        override fun close() {
                            if (closed) return
                            closed = true
                            try {
                                super.close()
                            } finally {
                                connection.disconnect()
                            }
                        }
                    }
                } else {
                    val errorMsg = try { connection.errorStream?.bufferedReader()?.readText() } catch (e: Exception) { "Unknown Error" }
                    connection.disconnect()
                    throw IOException("Failed to open TV input stream ($code): $errorMsg")
                }
            } catch (e: Exception) {
                connection.disconnect()
                throw e
            }
        }
    }

    /**
     * Uploads a file to the TV by streaming with explicit Content-Length.
     * NanoHTTPD cannot de-chunk Transfer-Encoding:chunked bodies on the server side,
     * so we must set the file size upfront.
     */
    suspend fun uploadStream(
        device: NetworkShare,
        remotePath: String,
        inputStream: InputStream,
        totalSize: Long,
        onProgress: ((bytesCopied: Long, totalBytes: Long) -> Unit)? = null
    ) = withContext(Dispatchers.IO) {
        require(totalSize >= 0L) { "TV upload requires known non-negative totalSize, got $totalSize" }
        val urlStr = "${getBaseUrl(device)}/tv/write?path=${URLEncoder.encode(remotePath, "UTF-8")}"
        val connection = LanHttpsClient.openConnection(context(), urlStr, getCertFingerprintForShare(device))
        try {
            connection.requestMethod = "POST"
            connection.doOutput = true
            connection.setRequestProperty("Connection", "close")
            connection.setRequestProperty("Content-Type", "application/octet-stream")
            addAuthHeaders(connection, device)
            connection.setFixedLengthStreamingMode(totalSize) // Explicit length — no chunked framing
            connection.connectTimeout = 10000
            connection.readTimeout = 60000 // Match server-side transfer timeout

            val copied = connection.outputStream.use { out ->
                za.kilowatch.ultimatefilemanager.util.CopyHelper.copy(inputStream, out, totalSize, onProgress)
            }
            if (copied != totalSize) {
                throw IOException("TV upload truncated: sent $copied of $totalSize bytes")
            }

            val code = connection.responseCode
            checkUpgradedToken(device, connection)
            if (code !in 200..299) {
                val errorMsg = try { connection.errorStream?.bufferedReader()?.readText() } catch (e: Exception) { "Unknown" }
                throw IOException("TV upload failed ($code): $errorMsg")
            }
        } finally {
            connection.disconnect()
        }
    }

    /**
     * Triggers APK installation on the TV for a file already uploaded there.
     */
    fun installApk(share: NetworkShare, remotePath: String) {
        postCommand(share, "/tv/install-apk", JSONObject().put("path", remotePath))
    }

    /**
     * Starts an XAPK install job on the TV. Returns the jobId for status polling.
     */
    fun installXapk(share: NetworkShare, remotePath: String): String = withRediscoveryRetry(share) { targetShare ->
        val urlStr = "${getBaseUrl(targetShare)}/tv/install-xapk"
        var connection: javax.net.ssl.HttpsURLConnection? = null
        try {
            connection = LanHttpsClient.openConnection(context(), urlStr, getCertFingerprintForShare(targetShare))
            connection.requestMethod = "POST"
            connection.doOutput = true
            connection.setRequestProperty("Content-Type", "application/json")
            connection.setRequestProperty("Connection", "close")
            addAuthHeaders(connection, targetShare)
            connection.connectTimeout = 10000
            connection.readTimeout = 30000

            val body = JSONObject().put("path", remotePath).toString()
            connection.outputStream.use { out ->
                out.write(body.toByteArray(Charsets.UTF_8))
            }

            val code = connection.responseCode
            checkUpgradedToken(targetShare, connection)
            if (code in 200..299) {
                val responseStr = connection.inputStream.bufferedReader().use { it.readText() }
                JSONObject(responseStr).optString("jobId", "")
            } else {
                val errorMsg = try { connection.errorStream?.bufferedReader()?.readText() } catch (e: Exception) { "Unknown Error" }
                throw IOException("TV XAPK install error ($code): $errorMsg")
            }
        } finally {
            connection?.disconnect()
        }
    }

    /**
     * Polls the XAPK install job status on the TV.
     * Returns a JSONObject with: status, current, total, currentFile, packageLabel, error
     */
    fun getXapkInstallStatus(share: NetworkShare, jobId: String): JSONObject = withRediscoveryRetry(share) { targetShare ->
        val urlStr = "${getBaseUrl(targetShare)}/tv/install-xapk-status?jobId=${URLEncoder.encode(jobId, "UTF-8")}"
        var connection: javax.net.ssl.HttpsURLConnection? = null
        try {
            connection = LanHttpsClient.openConnection(context(), urlStr, getCertFingerprintForShare(targetShare))
            connection.requestMethod = "GET"
            connection.setRequestProperty("Connection", "close")
            addAuthHeaders(connection, targetShare)
            connection.connectTimeout = 10000
            connection.readTimeout = 15000

            val code = connection.responseCode
            checkUpgradedToken(targetShare, connection)
            if (code in 200..299) {
                val responseStr = connection.inputStream.bufferedReader().use { it.readText() }
                JSONObject(responseStr)
            } else {
                throw IOException("TV XAPK status check failed ($code)")
            }
        } finally {
            connection?.disconnect()
        }
    }

    /**
     * Checks whether ADB (USB debugging) is enabled on the TV.
     */
    fun isAdbEnabled(share: NetworkShare): Boolean {
        return try {
            withRediscoveryRetry(share) { targetShare ->
                val urlStr = "${getBaseUrl(targetShare)}/tv/adb-status"
                var connection: javax.net.ssl.HttpsURLConnection? = null
                try {
                    connection = LanHttpsClient.openConnection(context(), urlStr, getCertFingerprintForShare(targetShare))
                    connection.requestMethod = "GET"
                    connection.setRequestProperty("Connection", "close")
                    addAuthHeaders(connection, targetShare)
                    connection.connectTimeout = 5000
                    connection.readTimeout = 5000

                    val code = connection.responseCode
                    checkUpgradedToken(targetShare, connection)
                    if (code in 200..299) {
                        val body = connection.inputStream.bufferedReader().use { it.readText() }
                        JSONObject(body).optBoolean("adbEnabled", false)
                    } else {
                        false
                    }
                } finally {
                    connection?.disconnect()
                }
            }
        } catch (e: Exception) {
            false
        }
    }

    /**
     * Sends a settings transfer payload to the TV over the existing pinned HTTPS channel.
     *
     * Security:
     *  - Payload is a raw [ByteArray] — never held in a String.
     *  - Sent over the pinned TLS tunnel (LanHttpsClient) with a valid Bearer token.
     *  - Contains a one-time nonce for replay protection (server enforces uniqueness).
     *
     * @return the HTTP response code (202 = accepted by TV, awaiting user approval)
     * @throws Exception on connection failure or non-2xx HTTP response
     */
    fun transferSettings(share: NetworkShare, payloadBytes: ByteArray): Int = withRediscoveryRetry(share) { targetShare ->
        val urlStr = "${getBaseUrl(targetShare)}/tv/transfer-settings"
        var connection: javax.net.ssl.HttpsURLConnection? = null
        try {
            connection = LanHttpsClient.openConnection(context(), urlStr, getCertFingerprintForShare(targetShare))
            connection.requestMethod = "POST"
            connection.doOutput = true
            connection.setRequestProperty("Content-Type", "application/json; charset=utf-8")
            connection.setRequestProperty("Content-Length", payloadBytes.size.toString())
            connection.setRequestProperty("Connection", "close")
            addAuthHeaders(connection, targetShare)
            connection.connectTimeout = 10000
            connection.readTimeout = 15000

            connection.outputStream.use { out -> out.write(payloadBytes) }

            val code = connection.responseCode
            checkUpgradedToken(targetShare, connection)
            if (code !in 200..299) {
                val errorMsg = try {
                    connection.errorStream?.bufferedReader()?.readText()
                } catch (e: Exception) { "Unknown Error" }
                throw IOException("Transfer settings failed ($code): $errorMsg")
            }
            code
        } finally {
            connection?.disconnect()
        }
    }

    data class RemoteDownloadSettings(
        val downloadDir: String,
        val freeBytes: Long,
        val totalBytes: Long,
        val networkPolicy: String,
        val legalAccepted: Boolean
    )

    data class RemoteTransferItem(
        val id: String,
        val title: String,
        val type: String,
        val state: String,
        val totalBytes: Long,
        val downloadedBytes: Long,
        val progressPercent: Int,
        val speedBytesPerSec: Long,
        val etaSeconds: Long,
        val connectedPeers: Int,
        val totalPeers: Int,
        val connectedSeeds: Int,
        val targetFolder: String,
        val errorMessage: String?
    )

    data class RemoteDownloadStatus(
        val settings: RemoteDownloadSettings,
        val transfers: List<RemoteTransferItem>
    )

    fun getDownloadManagerStatus(share: NetworkShare): RemoteDownloadStatus? {
        return try {
            withRediscoveryRetry(share) { targetShare ->
                val urlStr = "${getBaseUrl(targetShare)}/tv/download-manager/status"
                var connection: javax.net.ssl.HttpsURLConnection? = null
                try {
                    connection = LanHttpsClient.openConnection(context(), urlStr, getCertFingerprintForShare(targetShare))
                    connection.requestMethod = "GET"
                    connection.setRequestProperty("Connection", "close")
                    addAuthHeaders(connection, targetShare)
                    connection.connectTimeout = 8000
                    connection.readTimeout = 8000

                    val code = connection.responseCode
                    checkUpgradedToken(targetShare, connection)
                    if (code == 200) {
                val text = connection.inputStream.bufferedReader().use { it.readText() }
                val root = JSONObject(text)
                val sObj = root.getJSONObject("settings")
                val settings = RemoteDownloadSettings(
                    downloadDir = sObj.optString("downloadDir", ""),
                    freeBytes = sObj.optLong("freeBytes", 0L),
                    totalBytes = sObj.optLong("totalBytes", 0L),
                    networkPolicy = sObj.optString("networkPolicy", "WIFI_ONLY"),
                    legalAccepted = sObj.optBoolean("legalAccepted", true)
                )

                val tArray = root.getJSONArray("transfers")
                val list = mutableListOf<RemoteTransferItem>()
                for (i in 0 until tArray.length()) {
                    val obj = tArray.getJSONObject(i)
                    list.add(
                        RemoteTransferItem(
                            id = obj.optString("id", ""),
                            title = obj.optString("title", ""),
                            type = obj.optString("type", "DIRECT_HTTP"),
                            state = obj.optString("state", "DOWNLOADING"),
                            totalBytes = obj.optLong("totalBytes", 0L),
                            downloadedBytes = obj.optLong("downloadedBytes", 0L),
                            progressPercent = obj.optInt("progressPercent", 0),
                            speedBytesPerSec = obj.optLong("speedBytesPerSec", 0L),
                            etaSeconds = obj.optLong("etaSeconds", 0L),
                            connectedPeers = obj.optInt("connectedPeers", 0),
                            totalPeers = obj.optInt("totalPeers", 0),
                            connectedSeeds = obj.optInt("connectedSeeds", 0),
                            targetFolder = obj.optString("targetFolder", ""),
                            errorMessage = if (obj.isNull("errorMessage")) null else obj.optString("errorMessage")
                        )
                    )
                }
                RemoteDownloadStatus(settings, list)
                    } else {
                        null
                    }
                } finally {
                    connection?.disconnect()
                }
            }
        } catch (e: Exception) {
            null
        }
    }

    fun updateDownloadSettings(share: NetworkShare, downloadDir: String? = null, networkPolicy: String? = null, legalAccepted: Boolean? = null): Boolean {
        return try {
            val body = JSONObject().apply {
                if (downloadDir != null) put("downloadDir", downloadDir)
                if (networkPolicy != null) put("networkPolicy", networkPolicy)
                if (legalAccepted != null) put("legalAccepted", legalAccepted)
            }
            postCommand(share, "/tv/download-manager/settings", body)
            true
        } catch (e: Exception) {
            false
        }
    }

    fun executeTransferAction(share: NetworkShare, id: String, action: String, deleteFiles: Boolean = false): Boolean {
        return try {
            val body = JSONObject().apply {
                put("id", id)
                put("action", action)
                put("deleteFiles", deleteFiles)
            }
            postCommand(share, "/tv/download-manager/action", body)
            true
        } catch (e: Exception) {
            false
        }
    }

    fun addDirectDownload(share: NetworkShare, url: String, filename: String? = null, saveDir: String? = null): Boolean {
        return try {
            val body = JSONObject().apply {
                put("url", url)
                if (!filename.isNullOrBlank()) put("filename", filename)
                if (!saveDir.isNullOrBlank()) put("saveDir", saveDir)
            }
            postCommand(share, "/tv/download-manager/add-url", body)
            true
        } catch (e: Exception) {
            false
        }
    }

    fun addMagnetDownload(share: NetworkShare, magnetUri: String, saveDir: String? = null): Boolean {
        return try {
            val body = JSONObject().apply {
                put("magnetUri", magnetUri)
                if (!saveDir.isNullOrBlank()) put("saveDir", saveDir)
            }
            postCommand(share, "/tv/download-manager/add-magnet", body)
            true
        } catch (e: Exception) {
            false
        }
    }

    fun addTorrentDownload(share: NetworkShare, torrentBytes: ByteArray, saveDir: String? = null, selectedIndices: Set<Int>? = null): Boolean {
        return try {
            val body = JSONObject().apply {
                put("torrentBase64", android.util.Base64.encodeToString(torrentBytes, android.util.Base64.NO_WRAP))
                if (!saveDir.isNullOrBlank()) put("saveDir", saveDir)
                if (selectedIndices != null) {
                    val arr = JSONArray()
                    selectedIndices.forEach { arr.put(it) }
                    put("selectedIndices", arr)
                }
            }
            postCommand(share, "/tv/download-manager/add-torrent", body)
            true
        } catch (e: Exception) {
            false
        }
    }
}
