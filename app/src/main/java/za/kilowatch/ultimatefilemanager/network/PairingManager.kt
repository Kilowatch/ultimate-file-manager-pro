package za.kilowatch.ultimatefilemanager.network

import android.content.Context
import android.content.SharedPreferences
import android.os.Looper
import android.util.Log
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.OutputStreamWriter
import java.util.UUID
import java.util.concurrent.Executors

class PairingManager(private val context: Context) {

    private val prefs: SharedPreferences = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
    private val secureStore: SecureTokenStore by lazy { SecureTokenStore.getInstance(context) }

    // Dedicated single-thread writer so disk persistence is serialized and never runs on the main
    // thread. We use commit() (NOT apply()): apply() posts the write to android.app.QueuedWork, and
    // the framework then calls QueuedWork.waitToFinish() on the main thread during
    // Activity.onPause()/onStop(), blocking it for the full fsync() duration — on slow devices or
    // during concurrent disk I/O that flush can exceed 5 s, causing an ANR.
    // commit() is synchronous but never touches QueuedWork, so the main thread is never blocked.
    // See SecureTokenStore, FileTagsManager, and PlayerStateManager KDoc for the same rationale.
    private val ioWriter = Executors.newSingleThreadExecutor { r ->
        Thread(r, "ufm-pairing-writer").apply { isDaemon = true }
    }

    @Volatile
    private var cachedDeviceId: String? = null

    @Volatile
    private var cachedDevices: List<PairedDevice>? = null
    private val cacheLock = Any()

    companion object {
        private const val PREFS_NAME = "UFM_Pairing_Prefs"
        private const val KEY_MY_DEVICE_ID = "my_device_id"
        private const val KEY_PAIRED_DEVICES = "paired_devices_set"

        @Volatile
        private var INSTANCE: PairingManager? = null

        fun getInstance(context: Context): PairingManager {
            return INSTANCE ?: synchronized(this) {
                INSTANCE ?: PairingManager(context.applicationContext).also { INSTANCE = it }
            }
        }

        @androidx.annotation.VisibleForTesting
        fun resetForTesting() {
            synchronized(this) {
                INSTANCE?.let { instance ->
                    synchronized(instance.cacheLock) {
                        instance.cachedDevices = null
                        instance.cachedDeviceId = null
                    }
                }
                INSTANCE = null
            }
        }
    }

    // Get or generate my unique device ID
    fun getMyDeviceId(): String {
        cachedDeviceId?.let { return it }
        synchronized(cacheLock) {
            cachedDeviceId?.let { return it }
            var id = prefs.getString(KEY_MY_DEVICE_ID, null)
            if (id == null) {
                id = UUID.randomUUID().toString()
                val newId = id
                ioWriter.execute {
                    prefs.edit().putString(KEY_MY_DEVICE_ID, newId).commit()
                }
            }
            cachedDeviceId = id
            return id
        }
    }

    fun hasPairedDevices(): Boolean {
        cachedDevices?.let { return it.isNotEmpty() }
        return prefs.getStringSet(KEY_PAIRED_DEVICES, null)?.isNotEmpty() == true
    }

    fun getAllPairedDevices(): List<PairedDevice> {
        cachedDevices?.let { return it.map { d -> d.copy() } }
        synchronized(cacheLock) {
            cachedDevices?.let { return it.map { d -> d.copy() } }
            val deviceStrings = prefs.getStringSet(KEY_PAIRED_DEVICES, emptySet()) ?: emptySet()
            // Migrate any plaintext secrets still embedded in old 9-field CSV entries
            migrateSecretsIfNeeded(deviceStrings)
            val loaded = deviceStrings.mapNotNull { PairedDevice.fromSharedPrefsString(it) }
                .map { device ->
                    // Hydrate secrets from encrypted store
                    device.authToken = secureStore.getToken(device.deviceId)
                    device.certFingerprint = secureStore.getFingerprint(device.deviceId)
                    device
                }
            cachedDevices = loaded
            return loaded.map { it.copy() }
        }
    }

    fun getPairedDevice(deviceId: String): PairedDevice? {
        cachedDevices?.let { cached ->
            return cached.find { it.deviceId == deviceId }?.copy()
        }
        return getAllPairedDevices().find { it.deviceId == deviceId }
    }

    fun addOrUpdateDevice(device: PairedDevice) {
        synchronized(cacheLock) {
            val currentDevices = (cachedDevices ?: getAllPairedDevices()).toMutableList()
            val index = currentDevices.indexOfFirst { it.deviceId == device.deviceId }
            
            if (index != -1) {
                currentDevices[index] = device.copy()
            } else {
                currentDevices.add(device.copy())
            }
            
            cachedDevices = currentDevices.toList()
            saveDevices(currentDevices)
        }
    }

    fun removeDevice(deviceId: String) {
        synchronized(cacheLock) {
            val currentDevices = (cachedDevices ?: getAllPairedDevices()).toMutableList()
            currentDevices.removeAll { it.deviceId == deviceId }
            cachedDevices = currentDevices.toList()
            saveDevices(currentDevices)
            // Remove encrypted secrets for this device
            if (Looper.myLooper() == Looper.getMainLooper()) {
                Thread {
                    secureStore.remove(deviceId)
                }.apply { name = "ufm-remove-pairing-secret"; isDaemon = true; start() }
            } else {
                secureStore.remove(deviceId)
            }
        }
    }
    
    fun updateConnectionStatus(deviceId: String, isConnected: Boolean) {
        synchronized(cacheLock) {
            val currentDevices = (cachedDevices ?: getAllPairedDevices()).toMutableList()
            val index = currentDevices.indexOfFirst { it.deviceId == deviceId }
            if (index != -1) {
                // Never override an explicit manual disconnect back to connected
                if (isConnected && currentDevices[index].manuallyDisconnected) return
                if (currentDevices[index].isConnected != isConnected) {
                    currentDevices[index] = currentDevices[index].copy(isConnected = isConnected)
                    cachedDevices = currentDevices.toList()
                    val stringSet = currentDevices.map { it.toSharedPrefsString() }.toSet()
                    ioWriter.execute {
                        prefs.edit().putStringSet(KEY_PAIRED_DEVICES, stringSet).commit()
                    }
                }
            }
        }
    }

    // Persists paired devices on dedicated single-thread background writer.
    // Uses commit() (NOT apply()) to avoid QueuedWork blocking the main thread during Activity.onPause()/onStop().
    private fun saveDevices(devices: List<PairedDevice>) {
        val stringSet = devices.map { it.toSharedPrefsString() }.toSet()
        ioWriter.execute {
            prefs.edit().putStringSet(KEY_PAIRED_DEVICES, stringSet).commit()
        }

        // Persist secrets to encrypted store
        if (Looper.myLooper() == Looper.getMainLooper()) {
            Thread {
                for (device in devices) {
                    secureStore.put(device.deviceId, device.authToken, device.certFingerprint)
                }
            }.apply { name = "ufm-save-pairing-secrets"; isDaemon = true; start() }
        } else {
            for (device in devices) {
                secureStore.put(device.deviceId, device.authToken, device.certFingerprint)
            }
        }
    }

    /**
     * One-time migration: if the prefs StringSet still contains old 9-field CSV entries
     * (from before token encryption was introduced), extract the token/fingerprint columns,
     * write them to [SecureTokenStore], and re-save the device list using the new 7-field format.
     *
     * This method is idempotent — once all entries are 7 fields it becomes a no-op.
     */
    private fun migrateSecretsIfNeeded(deviceStrings: Set<String>) {
        val needsMigration = deviceStrings.any { it.split(",").size >= 8 }
        if (!needsMigration) return

        Log.i("PairingManager", "Migrating ${deviceStrings.count { it.split(",").size >= 8 }} device(s) from plaintext to encrypted secret storage")

        val migratedDevices = deviceStrings.mapNotNull { raw ->
            val parts = raw.split(",")
            val device = PairedDevice.fromSharedPrefsString(raw) ?: return@mapNotNull null

            // Extract secrets from the old CSV columns if present
            val legacyFingerprint = if (parts.size >= 8 && parts[7].isNotEmpty()) parts[7] else null
            val legacyToken = if (parts.size >= 9 && parts[8].isNotEmpty()) parts[8] else null

            // Write to encrypted store (only if the encrypted store doesn't already have a value)
            val existingToken = secureStore.getToken(device.deviceId)
            val existingFingerprint = secureStore.getFingerprint(device.deviceId)
            secureStore.put(
                device.deviceId,
                token = existingToken ?: legacyToken,
                fingerprint = existingFingerprint ?: legacyFingerprint
            )

            device.apply {
                authToken = existingToken ?: legacyToken
                certFingerprint = existingFingerprint ?: legacyFingerprint
            }
        }

        // Re-save using the new 7-field format (secrets no longer in CSV)
        val newStringSet = migratedDevices.map { it.toSharedPrefsString() }.toSet()
        ioWriter.execute {
            prefs.edit().putStringSet(KEY_PAIRED_DEVICES, newStringSet).commit()
        }
        Log.i("PairingManager", "Migration complete — ${migratedDevices.size} device(s) updated")
    }

    // --- Networking Methods for Outgoing Requests ---

    /**
     * Internal generic POST request helper.
     * @param certFingerprint SHA-256 fingerprint for certificate pinning, or null for TOFU.
     */
    private suspend fun postJson(urlStr: String, json: JSONObject, timeout: Int = 3000, certFingerprint: String? = null, authToken: String? = null): String? = withContext(Dispatchers.IO) {
        var connection: javax.net.ssl.HttpsURLConnection? = null
        try {
            connection = LanHttpsClient.openConnection(context, urlStr, certFingerprint)
            connection.requestMethod = "POST"
            connection.setRequestProperty("Content-Type", "application/json")
            connection.setRequestProperty("Accept", "application/json")
            connection.setRequestProperty("X-UFM-DeviceId", getMyDeviceId())
            if (!authToken.isNullOrEmpty()) {
                connection.setRequestProperty("Authorization", "Bearer $authToken")
            }
            connection.connectTimeout = timeout
            connection.readTimeout = timeout
            connection.doOutput = true

            val out = OutputStreamWriter(connection.outputStream)
            out.write(json.toString())
            out.flush()
            out.close()

            if (connection.responseCode == java.net.HttpURLConnection.HTTP_OK) {
                // Check for token upgrade (legacy device migration)
                val upgradedToken = connection.getHeaderField("X-UFM-Upgraded-Token")
                if (!upgradedToken.isNullOrBlank()) {
                    // Parse deviceId from the POST body to find the right device
                    val targetDeviceId = connection.getHeaderField("X-UFM-DeviceId")
                    Log.d("PairingManager", "Received upgraded token from server")
                }
                return@withContext connection.inputStream.bufferedReader().use { it.readText() }
            } else if (connection.responseCode == java.net.HttpURLConnection.HTTP_GONE) {
                 return@withContext "UNPAIRED"
            } else if (connection.responseCode == 401 || connection.responseCode == 403) {
                 return@withContext "UNAUTHORIZED"
            }
        } catch (e: Exception) {
            // Check if it's an HTTP exception with 401
            if (e.message?.contains("401") == true || e.message?.contains("403") == true) {
                 return@withContext "UNAUTHORIZED"
            }
            Log.e("PairingManager", "POST request failed to $urlStr", e)
        } finally {
            connection?.disconnect()
        }
        return@withContext null
    }

    /**
     * Completes pairing using PIN. Posts to the TV's Server.
     *
     * Uses TOFU (trust-on-first-use) for the initial TLS connection because we
     * don't yet know the server's certificate. The PIN authenticates the peer.
     * After a successful handshake the server cert's SHA-256 fingerprint is
     * captured and stored in [PairedDevice.certFingerprint] for future pinning.
     */
    suspend fun sendPairingRequest(targetIp: String, targetPort: Int, pin: String): Boolean {
        val json = JSONObject().apply {
            put("pin", pin)
            put("deviceId", getMyDeviceId())
            put("deviceName", android.os.Build.MODEL)
            // Just saying we aren't TV in this discovery since typically Phone -> TV
            put("isTv", false)
            put("httpPort", 8085)
            put("manuallyDisconnected", false)
        }

        // Use TOFU (null fingerprint) — first time connecting to this device
        val url = "https://$targetIp:$targetPort/pair"

        // We need the raw connection to capture the cert fingerprint
        return withContext(Dispatchers.IO) {
            var connection: javax.net.ssl.HttpsURLConnection? = null
            try {
                connection = LanHttpsClient.openConnection(context, url, null)
                connection.requestMethod = "POST"
                connection.setRequestProperty("Content-Type", "application/json")
                connection.setRequestProperty("Accept", "application/json")
                connection.setRequestProperty("X-UFM-DeviceId", getMyDeviceId())
                connection.connectTimeout = 5000
                connection.readTimeout = 5000
                connection.doOutput = true

                val out = OutputStreamWriter(connection.outputStream)
                out.write(json.toString())
                out.flush()
                out.close()

                if (connection.responseCode == 401 || connection.responseCode == 403) {
                    return@withContext false  // Wrong PIN
                }

                if (connection.responseCode == java.net.HttpURLConnection.HTTP_OK) {
                    val responseBody = connection.inputStream.bufferedReader().use { it.readText() }

                    // Capture the server certificate fingerprint for future pinning
                    val fingerprint = try {
                        val serverCerts = connection.serverCertificates
                        if (serverCerts.isNotEmpty()) {
                            LanHttpsClient.getCertFingerprint(serverCerts[0])
                        } else null
                    } catch (e: Exception) {
                        Log.w("PairingManager", "Could not capture cert fingerprint", e)
                        null
                    }

                    val resJson = JSONObject(responseBody)
                    val tvId = resJson.getString("deviceId")
                    val tvName = resJson.getString("deviceName")
                    val tvPort = resJson.getInt("httpPort")
                    val isTv = resJson.getBoolean("isTv")
                    val token = resJson.optString("authToken", null)

                    val device = PairedDevice(
                        tvId, tvName, targetIp, tvPort,
                        isConnected = true, isTv = isTv,
                        certFingerprint = fingerprint,
                        authToken = token?.takeIf { it.isNotBlank() }
                    )
                    addOrUpdateDevice(device)
                    return@withContext true
                }
            } catch (e: Exception) {
                Log.e("PairingManager", "Pairing request failed to $url", e)
            } finally {
                connection?.disconnect()
            }
            return@withContext false
        }
    }

    /**
     * Connect to a specific device. Implements UDP Fail-safe if Last IP fails.
     * When connect=false (disconnect), marks the device as manuallyDisconnected so
     * the background ping in onResume does NOT silently restore the connection.
     */
    suspend fun connectToDevice(context: Context, targetDeviceId: String, connect: Boolean): Boolean = withContext(Dispatchers.IO) {
        var device = getPairedDevice(targetDeviceId) ?: return@withContext false

        // On Android TV, paired phones connect as clients and do not run a background PairingServer.
        // Connecting or disconnecting a paired phone on the TV controls whether the TV's PairingServer
        // authorizes that phone (via manuallyDisconnected / isConnected), so persist immediately and
        // notify the phone best-effort without failing if the phone is not listening on port 8085.
        val isLocalTv = za.kilowatch.ultimatefilemanager.util.DeviceUtils.isTvDevice(context)
        if (isLocalTv && !device.isTv) {
            device.manuallyDisconnected = !connect
            device.isConnected = connect
            addOrUpdateDevice(device)
            if (device.lastIp.isNotBlank() && !device.certFingerprint.isNullOrBlank()) {
                val notifyJson = JSONObject().apply {
                    put("deviceId", getMyDeviceId())
                    put("isConnected", connect)
                    put("manuallyDisconnected", !connect)
                }
                val notifyUrl = "https://${device.lastIp}:${device.lastPort}/status"
                postJson(notifyUrl, notifyJson, timeout = 1000, certFingerprint = device.certFingerprint, authToken = device.authToken)
            }
            return@withContext true
        }

        // DISCONNECT: persist intent eagerly so a crash mid-call still honours the
        // user's choice and onResume does not silently reconnect.
        // CONNECT: defer saving until after the network call succeeds — avoids a
        // wasted encrypted write if the device is unreachable.
        if (!connect) {
            device.manuallyDisconnected = true
            device.isConnected = false
            addOrUpdateDevice(device) // single write for disconnect
        }

        val json = JSONObject().apply {
            put("deviceId", getMyDeviceId())
            put("isConnected", connect)
            put("manuallyDisconnected", !connect)
        }

        // Try last known IP
        var ipResolved = false
        var url = "https://${device.lastIp}:${device.lastPort}/status"
        var response = postJson(url, json, timeout = 1500, certFingerprint = device.certFingerprint, authToken = device.authToken)

        if (response == null) {
            // FAILED! IP might have changed. UDP Resolve.
            Log.d("PairingManager", "Failed to connect to last IP. Triggering UDP Resolve...")
            val newIp = PairingDiscovery.resolveDeviceIp(context, targetDeviceId, timeoutMs = 2500)

            if (newIp != null) {
                Log.d("PairingManager", "Resolved new IP: $newIp. Updating Config.")
                // Re-fetch in case another coroutine modified the device while we awaited DNS.
                // Carry the resolved IP in memory; it will be flushed in the single save below.
                device = getPairedDevice(targetDeviceId) ?: return@withContext false
                device.lastIp = newIp
                ipResolved = true

                // Try again via new IP
                url = "https://${device.lastIp}:${device.lastPort}/status"
                response = postJson(url, json, timeout = 2000, certFingerprint = device.certFingerprint, authToken = device.authToken)
            }
        }

        if (response == "UNPAIRED") {
            Log.i("PairingManager", "Target device $targetDeviceId reported 410 Gone on /status — auto-removing locally")
            removeDevice(targetDeviceId)
            val intent = android.content.Intent("za.kilowatch.ufm.PAIRING_UPDATED")
            intent.setPackage(context.packageName)
            context.sendBroadcast(intent)
            return@withContext false
        }

        if (response != null && response != "UNAUTHORIZED") {
            // For CONNECT: write state once here, after network success (deferred save).
            // For DISCONNECT: only write again if a new IP was resolved (already saved above otherwise).
            if (connect) {
                device.manuallyDisconnected = false
                device.isConnected = true
                addOrUpdateDevice(device)
            } else if (ipResolved) {
                addOrUpdateDevice(device)
            }
            return@withContext true
        }

        // Network call failed or was rejected (401/403).
        // Disconnect path: state was persisted eagerly above — no extra write needed.
        // Connect path: nothing to persist since we didn't succeed.
        return@withContext !connect // false for failed connect; true for disconnect (always succeeds locally)
    }

    /**
     * Re-name device on the remote end
     */
    suspend fun renameRemoteDevice(targetDeviceId: String, newName: String): Boolean {
        val device = getPairedDevice(targetDeviceId) ?: return false
        val json = JSONObject().apply {
            put("deviceId", getMyDeviceId())
            put("newName", newName)
        }
        val url = "https://${device.lastIp}:${device.lastPort}/rename"
        return postJson(url, json, certFingerprint = device.certFingerprint, authToken = device.authToken) != null
    }

    /**
     * Ask the remote device to remove us from its list.
     * Falls back to UDP IP rediscovery if the saved lastIp is unreachable.
     */
    suspend fun unpairRemoteDevice(device: PairedDevice): Boolean = withContext(Dispatchers.IO) {
        val json = JSONObject().apply {
            put("deviceId", getMyDeviceId())
        }
        val firstUrl = "https://${device.lastIp}:${device.lastPort}/unpair"
        val firstResp = postJson(firstUrl, json, timeout = 2500, certFingerprint = device.certFingerprint, authToken = device.authToken)
        if (firstResp != null) return@withContext true

        // Fallback: resolve new IP via UDP if remote IP changed
        val newIp = PairingDiscovery.resolveDeviceIp(context, device.deviceId, timeoutMs = 2000L)
            ?: return@withContext false
        val retryUrl = "https://$newIp:${device.lastPort}/unpair"
        postJson(retryUrl, json, timeout = 2500, certFingerprint = device.certFingerprint, authToken = device.authToken) != null
    }

    private enum class PingOutcome { ONLINE, OFFLINE, UNPAIRED }

    /**
     * Checks whether [device] is reachable AND still paired with this device.
     * If the remote server responds with 410 Gone (explicitly unpaired), automatically
     * removes [device] locally and broadcasts PAIRING_UPDATED.
     */
    private suspend fun probeDevice(device: PairedDevice, timeoutMs: Int = 1500): PingOutcome = withContext(Dispatchers.IO) {
        var connection: javax.net.ssl.HttpsURLConnection? = null
        try {
            connection = LanHttpsClient.openConnection(
                context,
                "https://${device.lastIp}:${device.lastPort}/pair-status",
                device.certFingerprint
            )
            connection.requestMethod = "GET"
            connection.setRequestProperty("Connection", "close")
            connection.setRequestProperty("X-UFM-DeviceId", getMyDeviceId())
            if (!device.authToken.isNullOrEmpty()) {
                connection.setRequestProperty("Authorization", "Bearer ${device.authToken}")
            }
            connection.connectTimeout = timeoutMs
            connection.readTimeout = timeoutMs
            val code = connection.responseCode
            when (code) {
                java.net.HttpURLConnection.HTTP_GONE -> {
                    Log.i("PairingManager", "Remote device ${device.deviceId} reported 410 Gone (unpaired) — auto-removing locally")
                    removeDevice(device.deviceId)
                    val intent = android.content.Intent("za.kilowatch.ufm.PAIRING_UPDATED")
                    intent.setPackage(context.packageName)
                    context.sendBroadcast(intent)
                    PingOutcome.UNPAIRED
                }
                java.net.HttpURLConnection.HTTP_OK -> {
                    val upgradedToken = connection.getHeaderField("X-UFM-Upgraded-Token")
                    if (!upgradedToken.isNullOrBlank() && upgradedToken != device.authToken) {
                        val latest = getPairedDevice(device.deviceId)
                        if (latest != null) {
                            latest.authToken = upgradedToken
                            addOrUpdateDevice(latest)
                        }
                    }
                    val body = try { connection.inputStream.bufferedReader().use { it.readText() } } catch (_: Exception) { "" }
                    val manuallyDisconnected = try { JSONObject(body).optBoolean("manuallyDisconnected", false) } catch (_: Exception) { false }
                    if (manuallyDisconnected) PingOutcome.OFFLINE else PingOutcome.ONLINE
                }
                java.net.HttpURLConnection.HTTP_NOT_FOUND -> {
                    // Backward compatibility with older TV builds that do not expose /pair-status
                    PingOutcome.ONLINE
                }
                else -> PingOutcome.OFFLINE
            }
        } catch (e: Exception) {
            PingOutcome.OFFLINE
        } finally {
            connection?.disconnect()
        }
    }

    /**
     * Lightweight ping to see if device HTTP server is reachable and still paired.
     */
    suspend fun pingDevice(device: PairedDevice, timeoutMs: Int = 1500): Boolean =
        probeDevice(device, timeoutMs) == PingOutcome.ONLINE

    /**
     * Pings [device] and, if unreachable, attempts UDP IP rediscovery via [PairingDiscovery.resolveDeviceIp]
     * within the [timeoutMs] total budget. Silently updates saved `lastIp` by `deviceId` if changed.
     * Automatically removes [device] if the peer reports 410 Gone (unpaired).
     *
     * @return Pair of (isOnline, latestDevice)
     */
    suspend fun pingOrRediscoverDevice(
        device: PairedDevice,
        timeoutMs: Long = 2000L
    ): Pair<Boolean, PairedDevice> = withContext(Dispatchers.IO) {
        if (device.certFingerprint.isNullOrBlank()) {
            return@withContext Pair(false, device)
        }
        val deadline = System.currentTimeMillis() + timeoutMs.coerceAtLeast(300L)
        val initialPingTimeout = minOf(800, (timeoutMs / 2).toInt().coerceAtLeast(200))

        when (probeDevice(device, initialPingTimeout)) {
            PingOutcome.ONLINE -> return@withContext Pair(true, device)
            PingOutcome.UNPAIRED -> return@withContext Pair(false, device)
            PingOutcome.OFFLINE -> { /* fall through to UDP IP rediscovery */ }
        }

        val remainingBeforeResolve = deadline - System.currentTimeMillis()
        if (remainingBeforeResolve < 250L) {
            return@withContext Pair(false, device)
        }
        val resolveBudget = (remainingBeforeResolve - 200L).coerceAtLeast(200L)
        val newIp = PairingDiscovery.resolveDeviceIp(context, device.deviceId, timeoutMs = resolveBudget)
            ?: return@withContext Pair(false, device)

        // Re-fetch latest persisted snapshot; do NOT persist newIp until pinned TLS probe succeeds
        val latest = getPairedDevice(device.deviceId) ?: return@withContext Pair(false, device)
        if (latest.certFingerprint.isNullOrBlank()) {
            return@withContext Pair(false, latest)
        }
        val candidate = latest.copy(lastIp = newIp)

        val remainingForPing = (deadline - System.currentTimeMillis()).toInt()
        if (remainingForPing < 150) {
            return@withContext Pair(false, latest)
        }
        when (probeDevice(candidate, remainingForPing.coerceAtMost(1200))) {
            PingOutcome.ONLINE -> {
                if (newIp != latest.lastIp) {
                    addOrUpdateDevice(candidate)
                }
                Pair(true, candidate)
            }
            PingOutcome.UNPAIRED, PingOutcome.OFFLINE -> Pair(false, latest)
        }
    }
}
