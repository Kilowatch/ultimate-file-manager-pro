package za.kilowatch.ultimatefilemanager.network

import android.content.Context
import android.os.Build
import android.util.Base64
import android.util.Log
import io.github.muntashirakon.adb.AdbConnection
import io.github.muntashirakon.adb.AdbStream
import io.github.muntashirakon.adb.PairingConnectionCtx
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.io.BufferedReader
import java.io.ByteArrayOutputStream
import java.io.DataInputStream
import java.io.IOException
import java.io.InputStream
import java.io.InputStreamReader
import java.io.OutputStream
import java.net.InetSocketAddress
import java.net.Socket
import java.security.SecureRandom
import java.util.UUID
import java.util.concurrent.atomic.AtomicLong
import kotlin.coroutines.resume
import za.kilowatch.ultimatefilemanager.util.DeviceUtils

/**
 * Dedicated local Wireless Debugging (TLS-ADB) backend for UFM Built-in Elevated Access.
 *
 * Works like Shizuku:
 * - Connects to local Wireless Debugging ONCE (~0.5 s) to launch [UfmShellDaemon] as `uid=2000`
 *   via `app_process`, then IMMEDIATELY closes the ADB connection so Android dismisses the
 *   "Wireless debugging connected" notification and never spams it again.
 * - All subsequent elevated commands and binary file streams communicate directly with the
 *   persistent `127.0.0.1` loopback daemon authenticated by a per-session 256-bit token.
 * - Survives app restarts and Wi-Fi toggles until device reboot (just like Shizuku).
 * - Automatically falls back to a mutex-serialized direct ADB connection if `app_process`
 *   bootstrap is blocked on an exotic ROM.
 */
object LocalElevatedAdbManager {

    private const val TAG = "LocalElevatedAdb"
    private const val DEVICE_PREFS = "local_adb_device_state"
    private const val KEY_PAIRED = "local_adb_paired"
    private const val KEY_LAST_CONNECT_HOST = "local_adb_last_connect_host"
    private const val KEY_LAST_CONNECT_PORT = "local_adb_last_connect_port"
    private const val KEY_DAEMON_PORT = "local_adb_daemon_port"
    private const val KEY_DAEMON_TOKEN = "local_adb_daemon_token"
    private const val CONNECT_TIMEOUT_MS = 5000L
    private const val TV_LOCAL_ADB_HOST = "127.0.0.1"
    private const val TV_LOCAL_ADB_PORT = 5555
    private const val TV_INTERACTIVE_CONNECT_TIMEOUT_MS = 45_000L
    private const val PAIR_TIMEOUT_MS = 15000L
    private const val DAEMON_CONNECT_TIMEOUT_MS = 1000
    private const val DAEMON_PING_READ_TIMEOUT_MS = 1500
    private const val DAEMON_CMD_READ_TIMEOUT_MS = 35_000

    enum class LocalAdbState {
        NOT_PAIRED,
        SEARCHING_PAIRING,
        WIRELESS_DEBUGGING_OFF,
        CONNECTED
    }

    private val connectMutex = Mutex()
    private val connectionLock = Any()
    private val adbCommandLock = Any()
    private val connectionEpoch = AtomicLong(0L)

    @Volatile
    private var pooledConnection: AdbConnection? = null
    @Volatile
    private var daemonPort: Int = -1
    @Volatile
    private var daemonToken: String? = null
    @Volatile
    private var daemonAlive: Boolean = false
    @Volatile
    private var pairingActive: Boolean = false

    private val _state = MutableStateFlow(LocalAdbState.NOT_PAIRED)
    val state: StateFlow<LocalAdbState> = _state.asStateFlow()

    fun isSupported(context: Context): Boolean =
        Build.VERSION.SDK_INT >= Build.VERSION_CODES.R || DeviceUtils.isTvDevice(context)

    fun isPaired(context: Context): Boolean {
        if (!isSupported(context)) return false
        return context.applicationContext
            .getSharedPreferences(DEVICE_PREFS, Context.MODE_PRIVATE)
            .getBoolean(KEY_PAIRED, false)
    }

    fun isPairingActive(): Boolean = pairingActive

    fun setPairingActive(context: Context, active: Boolean) {
        pairingActive = active
        refreshState(context)
    }

    fun markPaired(context: Context) {
        context.applicationContext
            .getSharedPreferences(DEVICE_PREFS, Context.MODE_PRIVATE)
            .edit()
            .putBoolean(KEY_PAIRED, true)
            .apply()
        refreshState(context)
    }

    fun forgetPairing(context: Context) {
        connectionEpoch.incrementAndGet()
        shutdownDaemonBestEffort(context)
        disconnect(context)
        za.kilowatch.ultimatefilemanager.storage.ShizukuShellWrapper.invalidateMountCaches()
        pairingActive = false
        context.applicationContext
            .getSharedPreferences(DEVICE_PREFS, Context.MODE_PRIVATE)
            .edit()
            .remove(KEY_PAIRED)
            .remove(KEY_LAST_CONNECT_HOST)
            .remove(KEY_LAST_CONNECT_PORT)
            .remove(KEY_DAEMON_PORT)
            .remove(KEY_DAEMON_TOKEN)
            .apply()
        _state.value = LocalAdbState.NOT_PAIRED
    }

    private fun isDaemonAliveFast(): Boolean {
        return daemonAlive && daemonPort in 1..65535 && !daemonToken.isNullOrEmpty()
    }

    private fun isDirectAdbConnected(): Boolean {
        val conn = synchronized(connectionLock) { pooledConnection } ?: return false
        return try {
            conn.isConnected
        } catch (_: Exception) {
            false
        }
    }

    fun isConnected(): Boolean {
        return isDaemonAliveFast() || isDirectAdbConnected()
    }

    fun refreshState(context: Context): LocalAdbState {
        val next = when {
            !isSupported(context) -> LocalAdbState.NOT_PAIRED
            pairingActive -> LocalAdbState.SEARCHING_PAIRING
            !isPaired(context) -> LocalAdbState.NOT_PAIRED
            isConnected() -> LocalAdbState.CONNECTED
            else -> LocalAdbState.WIRELESS_DEBUGGING_OFF
        }
        val prev = _state.value
        _state.value = next
        if (next == LocalAdbState.CONNECTED && prev != LocalAdbState.CONNECTED) {
            za.kilowatch.ultimatefilemanager.storage.ShizukuShellWrapper.invalidateMountCaches()
        }
        return next
    }

    /**
     * Fast, non-ADB check on app startup to re-attach to an already-running [UfmShellDaemon]
     * from a previous app session (e.g. after app swipe-away, before device reboot).
     * Never touches Wireless Debugging and never triggers any OS notification.
     */
    fun tryReconnectExistingDaemon(context: Context): Boolean {
        if (!isSupported(context) || !isPaired(context)) return false
        if (isDaemonAliveFast()) {
            if (pingDaemon(daemonPort, daemonToken!!)) {
                _state.value = LocalAdbState.CONNECTED
                return true
            }
            clearDaemonMemoryState()
        }
        val prefs = context.applicationContext.getSharedPreferences(DEVICE_PREFS, Context.MODE_PRIVATE)
        val savedPort = prefs.getInt(KEY_DAEMON_PORT, -1)
        val savedToken = prefs.getString(KEY_DAEMON_TOKEN, null)
        if (savedPort in 1..65535 && !savedToken.isNullOrEmpty()) {
            if (pingDaemon(savedPort, savedToken)) {
                synchronized(connectionLock) {
                    daemonPort = savedPort
                    daemonToken = savedToken
                    daemonAlive = true
                }
                _state.value = LocalAdbState.CONNECTED
                za.kilowatch.ultimatefilemanager.storage.ShizukuShellWrapper.invalidateMountCaches()
                Log.i(TAG, "Re-attached to running UfmShellDaemon on 127.0.0.1:$savedPort (zero ADB)")
                return true
            }
            // Stale daemon info (e.g. after reboot)
            prefs.edit()
                .remove(KEY_DAEMON_PORT)
                .remove(KEY_DAEMON_TOKEN)
                .apply()
        }
        return false
    }

    /**
     * Pairs with the local Wireless Debugging pairing service on [host]:[port] using [pairingCode]
     * with a bounded timeout and cancellation support, marks device paired on success, and
     * immediately bootstraps [UfmShellDaemon] (then closes ADB so the OS notification disappears).
     */
    suspend fun pair(context: Context, host: String, port: Int, pairingCode: String): Result<Unit> =
        withContext(Dispatchers.IO) {
            val cleanHost = host.trim()
            val cleanCode = pairingCode.trim()
            if (cleanHost.isEmpty() || port !in 1..65535) {
                return@withContext Result.failure(IllegalArgumentException("Invalid pairing host or port"))
            }
            val localIps = LocalAdbIpFilter.collectLocalInterfaceAddresses()
            if (!LocalAdbIpFilter.isLocalDeviceAddress(cleanHost, localIps)) {
                return@withContext Result.failure(SecurityException("Refusing to pair Local Elevated ADB with non-local host"))
            }
            if (cleanCode.length != 6 || !cleanCode.all { it.isDigit() }) {
                return@withContext Result.failure(IllegalArgumentException("Pairing code must be 6 digits"))
            }
            try {
                val (privateKey, cert) = AdbManager.getInstance(context.applicationContext).getAuthCredentials()
                val ctx = PairingConnectionCtx(
                    cleanHost,
                    port,
                    cleanCode.toByteArray(Charsets.UTF_8),
                    privateKey,
                    cert,
                    "UltimateFM"
                )
                val pairOutcome = withTimeoutOrNull(PAIR_TIMEOUT_MS) {
                    suspendCancellableCoroutine<Result<Unit>> { cont ->
                        val worker = Thread {
                            try {
                                ctx.start()
                                if (cont.isActive) cont.resume(Result.success(Unit))
                            } catch (t: Throwable) {
                                Log.e(TAG, "PairingConnectionCtx.start() failed on $cleanHost:$port: ${t.javaClass.simpleName}: ${t.message}", t)
                                if (cont.isActive) cont.resume(Result.failure(t))
                            } finally {
                                try { ctx.close() } catch (_: Exception) {}
                            }
                        }
                        cont.invokeOnCancellation {
                            try { ctx.close() } catch (_: Exception) {}
                            worker.interrupt()
                        }
                        worker.start()
                    }
                } ?: run {
                    try { ctx.close() } catch (_: Exception) {}
                    Result.failure(IOException("Pairing timed out"))
                }

                if (pairOutcome.isFailure) {
                    return@withContext pairOutcome
                }

                pairingActive = false
                markPaired(context)
                // Give adbd a brief moment to register the newly paired key before TLS connect
                kotlinx.coroutines.delay(500L)
                // Best-effort immediate bootstrap of UfmShellDaemon (closes ADB right after!)
                ensureConnected(context)
                Result.success(Unit)
            } catch (ce: CancellationException) {
                throw ce
            } catch (e: Exception) {
                Log.e(TAG, "Local Wireless Debugging pairing failed on $cleanHost:$port: ${e.message}", e)
                Result.failure(e)
            }
        }

    /**
     * Interactive direct local ADB connection for Android TV / Fire TV on `127.0.0.1:5555`.
     * No 6-digit Wireless Debugging PIN is required — connects directly to local ADB debugging,
     * allowing Android TV's native "Allow USB/Network debugging?" RSA prompt to appear when
     * not yet trusted, then bootstraps [UfmShellDaemon] and closes the transient ADB socket.
     */
    suspend fun connectTvDirect(context: Context): Boolean = withContext(Dispatchers.IO) {
        if (!isSupported(context)) {
            refreshState(context)
            return@withContext false
        }
        if (isConnected()) {
            markPaired(context)
            _state.value = LocalAdbState.CONNECTED
            return@withContext true
        }

        val startEpoch = connectionEpoch.get()
        pairingActive = true
        refreshState(context)
        try {
            connectMutex.withLock {
                if (connectionEpoch.get() != startEpoch) {
                    return@withLock false
                }
                if (isConnected()) {
                    markPaired(context)
                    _state.value = LocalAdbState.CONNECTED
                    return@withLock true
                }

                // Priority 0: Re-attach to an already-running UfmShellDaemon without touching ADB
                if (tryReconnectExistingDaemon(context)) {
                    markPaired(context)
                    return@withLock true
                }

                // Direct loopback TCP ADB on port 5555 with extended interactive timeout for TV prompt
                if (connectAndBootstrapDaemon(
                        context,
                        TV_LOCAL_ADB_HOST,
                        TV_LOCAL_ADB_PORT,
                        startEpoch,
                        TV_INTERACTIVE_CONNECT_TIMEOUT_MS
                    )
                ) {
                    context.applicationContext
                        .getSharedPreferences(DEVICE_PREFS, Context.MODE_PRIVATE)
                        .edit()
                        .putBoolean(KEY_PAIRED, true)
                        .putString(KEY_LAST_CONNECT_HOST, TV_LOCAL_ADB_HOST)
                        .putInt(KEY_LAST_CONNECT_PORT, TV_LOCAL_ADB_PORT)
                        .apply()
                    _state.value = LocalAdbState.CONNECTED
                    return@withLock true
                }
                false
            }
        } finally {
            pairingActive = false
            refreshState(context)
        }
    }

    /**
     * Ensures the Shizuku-style UID-2000 [UfmShellDaemon] (or fallback serialized ADB session)
     * is ready. Checks an already-running daemon FIRST (zero ADB, zero OS notification).
     * Only connects to local ADB once when the daemon is not running, bootstraps it,
     * and immediately closes ADB so Android dismisses "Wireless debugging connected".
     */
    suspend fun ensureConnected(context: Context): Boolean = withContext(Dispatchers.IO) {
        if (!isSupported(context) || !isPaired(context)) {
            refreshState(context)
            return@withContext false
        }
        if (isConnected()) {
            _state.value = LocalAdbState.CONNECTED
            return@withContext true
        }

        val startEpoch = connectionEpoch.get()
        connectMutex.withLock {
            if (connectionEpoch.get() != startEpoch || !isPaired(context)) {
                refreshState(context)
                return@withLock false
            }
            if (isConnected()) {
                _state.value = LocalAdbState.CONNECTED
                return@withLock true
            }

            // Priority 0: Re-attach to already-running UfmShellDaemon without touching ADB
            if (tryReconnectExistingDaemon(context)) {
                return@withLock true
            }

            val prefs = context.applicationContext.getSharedPreferences(DEVICE_PREFS, Context.MODE_PRIVATE)

            // Android TV / Fire TV path: connect directly to local TCP ADB on 127.0.0.1:5555
            // (TV has no Wireless Debugging mDNS service or ephemeral pairing ports)
            if (DeviceUtils.isTvDevice(context)) {
                if (connectionEpoch.get() == startEpoch &&
                    connectAndBootstrapDaemon(
                        context,
                        TV_LOCAL_ADB_HOST,
                        TV_LOCAL_ADB_PORT,
                        startEpoch,
                        CONNECT_TIMEOUT_MS
                    )
                ) {
                    prefs.edit()
                        .putString(KEY_LAST_CONNECT_HOST, TV_LOCAL_ADB_HOST)
                        .putInt(KEY_LAST_CONNECT_PORT, TV_LOCAL_ADB_PORT)
                        .apply()
                    _state.value = LocalAdbState.CONNECTED
                    return@withLock true
                }
                refreshState(context)
                return@withLock false
            }

            val cachedHost = prefs.getString(KEY_LAST_CONNECT_HOST, null)
            val cachedPort = prefs.getInt(KEY_LAST_CONNECT_PORT, -1)

            // Fast path: try last known Wireless Debugging port
            if (!cachedHost.isNullOrBlank() && cachedPort > 0) {
                if (connectAndBootstrapDaemon(context, cachedHost, cachedPort, startEpoch)) {
                    _state.value = LocalAdbState.CONNECTED
                    return@withLock true
                }
            }

            // Discovery path 1: resolve live _adb-tls-connect._tcp port via NSD/mDNS
            val discovered = LocalAdbDiscovery.discoverConnectEndpoint(context, timeoutMs = 2000L)
            if (discovered != null &&
                connectionEpoch.get() == startEpoch &&
                connectAndBootstrapDaemon(context, discovered.host, discovered.port, startEpoch)
            ) {
                prefs.edit()
                    .putString(KEY_LAST_CONNECT_HOST, discovered.host)
                    .putInt(KEY_LAST_CONNECT_PORT, discovered.port)
                    .apply()
                _state.value = LocalAdbState.CONNECTED
                return@withLock true
            }

            // Discovery path 2: fallback localhost ephemeral port probe (Samsung / Android 14-16)
            if (connectionEpoch.get() == startEpoch) {
                val candidatePorts = LocalAdbDiscovery.probeLocalhostOpenPorts()
                for (port in candidatePorts) {
                    if (connectionEpoch.get() != startEpoch) break
                    if (connectAndBootstrapDaemon(context, "127.0.0.1", port, startEpoch)) {
                        prefs.edit()
                            .putString(KEY_LAST_CONNECT_HOST, "127.0.0.1")
                            .putInt(KEY_LAST_CONNECT_PORT, port)
                            .apply()
                        _state.value = LocalAdbState.CONNECTED
                        return@withLock true
                    }
                }
            }

            refreshState(context)
            false
        }
    }

    /**
     * Blocking convenience wrapper for background-thread callers such as [ShizukuShellWrapper].
     */
    fun ensureConnectedBlocking(context: Context): Boolean {
        if (isConnected()) return true
        if (!isSupported(context) || !isPaired(context)) return false
        return try {
            runBlocking { ensureConnected(context) }
        } catch (e: Exception) {
            Log.w(TAG, "ensureConnectedBlocking failed: ${e.message}")
            false
        }
    }

    private suspend fun connectAndBootstrapDaemon(
        context: Context,
        host: String,
        port: Int,
        expectedEpoch: Long,
        timeoutMs: Long = CONNECT_TIMEOUT_MS
    ): Boolean {
        val adbConn = tryConnectAdbEndpoint(context, host, port, timeoutMs) ?: return false
        if (connectionEpoch.get() != expectedEpoch) {
            try { adbConn.close() } catch (_: Exception) {}
            return false
        }

        // Launch Shizuku-style UID-2000 loopback daemon over this one-shot ADB connection
        val daemonResult = bootstrapDaemonOverAdb(context, adbConn)
        if (daemonResult != null) {
            val (dPort, dToken) = daemonResult
            // Immediately close ADB so Android dismisses "Wireless debugging connected"!
            try { adbConn.close() } catch (_: Exception) {}

            synchronized(connectionLock) {
                if (connectionEpoch.get() != expectedEpoch) {
                    sendShutdownPacket(dPort, dToken)
                    return false
                }
                val previousAdb = pooledConnection
                pooledConnection = null
                try { previousAdb?.close() } catch (_: Exception) {}
                daemonPort = dPort
                daemonToken = dToken
                daemonAlive = true
            }
            context.applicationContext
                .getSharedPreferences(DEVICE_PREFS, Context.MODE_PRIVATE)
                .edit()
                .putInt(KEY_DAEMON_PORT, dPort)
                .putString(KEY_DAEMON_TOKEN, dToken)
                .apply()
            Log.i(TAG, "UfmShellDaemon active on 127.0.0.1:$dPort — ADB connection closed (Shizuku mode)")
            return true
        }

        // Fallback: keep serialized direct ADB connection if app_process was blocked
        Log.w(TAG, "UfmShellDaemon bootstrap failed; falling back to serialized direct ADB connection")
        synchronized(connectionLock) {
            if (connectionEpoch.get() != expectedEpoch) {
                try { adbConn.close() } catch (_: Exception) {}
                return false
            }
            val previous = pooledConnection
            pooledConnection = adbConn
            try { previous?.close() } catch (_: Exception) {}
        }
        return true
    }

    private suspend fun tryConnectAdbEndpoint(
        context: Context,
        host: String,
        port: Int,
        timeoutMs: Long = CONNECT_TIMEOUT_MS
    ): AdbConnection? {
        val localIps = LocalAdbIpFilter.collectLocalInterfaceAddresses()
        if (!LocalAdbIpFilter.isLocalDeviceAddress(host, localIps)) {
            Log.w(TAG, "Refusing to connect Local Elevated ADB to non-local host: $host")
            return null
        }
        val (privateKey, cert) = try {
            AdbManager.getInstance(context.applicationContext).getAuthCredentials()
        } catch (e: Exception) {
            Log.e(TAG, "Failed to load ADB credentials: ${e.message}")
            return null
        }

        val candidate = try {
            AdbConnection.Builder(host, port)
                .setApi(Build.VERSION.SDK_INT)
                .setPrivateKey(privateKey)
                .setCertificate(cert)
                .setDeviceName("UltimateFM")
                .build()
        } catch (e: Exception) {
            Log.w(TAG, "AdbConnection.Builder failed for $host:$port: ${e.message}")
            return null
        }

        val connected = withTimeoutOrNull(timeoutMs) {
            suspendCancellableCoroutine<Boolean> { cont ->
                val worker = Thread {
                    try {
                        val ok = candidate.connect()
                        if (ok && cont.isActive) {
                            cont.resume(true)
                        } else {
                            try { candidate.close() } catch (_: Exception) {}
                            if (cont.isActive) cont.resume(false)
                        }
                    } catch (t: Throwable) {
                        Log.w(TAG, "Connect to $host:$port failed: ${t.javaClass.simpleName}: ${t.message}")
                        try { candidate.close() } catch (_: Exception) {}
                        if (cont.isActive) cont.resume(false)
                    }
                }
                cont.invokeOnCancellation {
                    try { candidate.close() } catch (_: Exception) {}
                    worker.interrupt()
                }
                worker.start()
            }
        } ?: false

        return if (connected) {
            Log.i(TAG, "Connected to local Wireless Debugging at $host:$port")
            candidate
        } else {
            try { candidate.close() } catch (_: Exception) {}
            null
        }
    }

    private fun bootstrapDaemonOverAdb(context: Context, adbConn: AdbConnection): Pair<Int, String>? {
        val apkPath = context.applicationInfo?.sourceDir
        if (apkPath.isNullOrBlank()) {
            Log.w(TAG, "Cannot bootstrap UfmShellDaemon: sourceDir is blank")
            return null
        }

        val token = generateSessionToken()
        val daemonClass = UfmShellDaemon::class.java.name
        val quotedApk = shellQuote(apkPath)

        // Note: IFS= read -r TOK reads the single \n-terminated token from stdin immediately
        // without waiting for EOF (AdbStream does not support TCP half-close).
        val script = """
            umask 077
            IFS= read -r TOK || exit 1
            TOK_FILE="/data/local/tmp/.ufm_tok_$$"
            PORT_FILE="/data/local/tmp/.ufm_port_$$"
            printf '%s' "${'$'}TOK" > "${'$'}TOK_FILE"
            chmod 600 "${'$'}TOK_FILE"
            rm -f "${'$'}PORT_FILE"
            if command -v setsid >/dev/null 2>&1; then
                CLASSPATH=$quotedApk setsid app_process /system/bin $daemonClass "${'$'}TOK_FILE" "${'$'}PORT_FILE" </dev/null >/dev/null 2>&1 &
            else
                CLASSPATH=$quotedApk nohup app_process /system/bin $daemonClass "${'$'}TOK_FILE" "${'$'}PORT_FILE" </dev/null >/dev/null 2>&1 &
            fi
            i=0
            while [ "${'$'}i" -lt 50 ]; do
                if [ -s "${'$'}PORT_FILE" ]; then
                    PORT=${'$'}(cat "${'$'}PORT_FILE")
                    rm -f "${'$'}PORT_FILE"
                    echo "READY:${'$'}PORT"
                    exit 0
                fi
                i=${'$'}((i + 1))
                sleep 0.1
            done
            rm -f "${'$'}TOK_FILE" "${'$'}PORT_FILE"
            echo "TIMEOUT"
            exit 1
        """.trimIndent()

        var stream: AdbStream? = null
        return try {
            stream = adbConn.open("exec:sh -c ${shellQuote(script)}")
            val out = stream.openOutputStream()
            out.write("$token\n".toByteArray(Charsets.UTF_8))
            out.flush()

            var launchedPort: Int? = null
            BufferedReader(InputStreamReader(stream.openInputStream())).use { reader ->
                var line: String?
                while (reader.readLine().also { line = it } != null) {
                    val trimmed = line!!.trim()
                    if (trimmed.startsWith("READY:")) {
                        launchedPort = trimmed.removePrefix("READY:").trim().toIntOrNull()
                        break
                    }
                }
            }
            if (launchedPort != null && launchedPort!! in 1..65535 && pingDaemon(launchedPort!!, token)) {
                launchedPort!! to token
            } else {
                Log.w(TAG, "UfmShellDaemon did not report a reachable READY port (got=$launchedPort)")
                null
            }
        } catch (e: Exception) {
            Log.w(TAG, "bootstrapDaemonOverAdb failed: ${e.message}")
            null
        } finally {
            try { stream?.close() } catch (_: Exception) {}
        }
    }

    private fun generateSessionToken(): String {
        val bytes = ByteArray(32)
        SecureRandom().nextBytes(bytes)
        val sb = StringBuilder(64)
        for (b in bytes) {
            sb.append(String.format("%02x", b))
        }
        return sb.toString()
    }

    private fun pingDaemon(port: Int, token: String): Boolean {
        return try {
            Socket().use { socket ->
                socket.tcpNoDelay = true
                socket.connect(InetSocketAddress("127.0.0.1", port), DAEMON_CONNECT_TIMEOUT_MS)
                socket.soTimeout = DAEMON_PING_READ_TIMEOUT_MS
                val out = socket.getOutputStream()
                out.write("AUTH $token\nPING\n".toByteArray(Charsets.UTF_8))
                out.flush()
                val resp = readHeaderLine(socket.getInputStream())
                resp == "PONG"
            }
        } catch (_: Exception) {
            false
        }
    }

    private fun sendShutdownPacket(port: Int, token: String) {
        try {
            Socket().use { socket ->
                socket.connect(InetSocketAddress("127.0.0.1", port), 500)
                socket.soTimeout = 500
                val out = socket.getOutputStream()
                out.write("AUTH $token\nSHUTDOWN\n".toByteArray(Charsets.UTF_8))
                out.flush()
                readHeaderLine(socket.getInputStream())
            }
        } catch (_: Exception) {
        }
    }

    private fun shutdownDaemonBestEffort(context: Context) {
        val (port, token) = synchronized(connectionLock) {
            val p = daemonPort
            val t = daemonToken
            daemonPort = -1
            daemonToken = null
            daemonAlive = false
            p to t
        }
        val prefs = context.applicationContext.getSharedPreferences(DEVICE_PREFS, Context.MODE_PRIVATE)
        val targetPort = if (port in 1..65535) port else prefs.getInt(KEY_DAEMON_PORT, -1)
        val targetToken = token ?: prefs.getString(KEY_DAEMON_TOKEN, null)
        if (targetPort in 1..65535 && !targetToken.isNullOrEmpty()) {
            Thread { sendShutdownPacket(targetPort, targetToken) }.start()
        }
    }

    private fun clearDaemonMemoryState() {
        synchronized(connectionLock) {
            daemonPort = -1
            daemonToken = null
            daemonAlive = false
        }
    }

    fun disconnect(context: Context? = null) {
        val oldAdb = synchronized(connectionLock) {
            val prev = pooledConnection
            pooledConnection = null
            daemonPort = -1
            daemonToken = null
            daemonAlive = false
            prev
        }
        try {
            oldAdb?.close()
        } catch (_: Exception) {
        }
        za.kilowatch.ultimatefilemanager.storage.ShizukuShellWrapper.invalidateMountCaches()
        if (context != null) {
            refreshState(context)
        } else if (_state.value == LocalAdbState.CONNECTED) {
            _state.value = LocalAdbState.WIRELESS_DEBUGGING_OFF
        }
    }

    private fun disconnectAdbIfSame(context: Context, failedConn: AdbConnection?) {
        if (failedConn == null) return
        var closed = false
        synchronized(connectionLock) {
            if (pooledConnection === failedConn) {
                pooledConnection = null
                closed = true
            }
        }
        if (closed) {
            try { failedConn.close() } catch (_: Exception) {}
            refreshState(context)
        }
    }

    /**
     * Executes a shell command via the persistent [UfmShellDaemon] (concurrent loopback TCP,
     * zero ADB notification spam) or the serialized direct-ADB fallback.
     */
    fun runCommand(context: Context, command: String): Pair<Int, List<String>> {
        if (!ensureConnectedBlocking(context)) return -1 to emptyList()

        // Fast path: Shizuku-style persistent UID-2000 loopback daemon
        val (dPort, dToken, alive) = synchronized(connectionLock) {
            Triple(daemonPort, daemonToken, daemonAlive)
        }
        if (alive && dPort in 1..65535 && !dToken.isNullOrEmpty()) {
            execTextViaDaemon(dPort, dToken, command)?.let { return it }
            // Daemon socket failed (e.g. daemon killed) -> re-bootstrap once and retry
            clearDaemonMemoryState()
            if (!ensureConnectedBlocking(context)) return -1 to emptyList()
            val (dPort2, dToken2, alive2) = synchronized(connectionLock) {
                Triple(daemonPort, daemonToken, daemonAlive)
            }
            if (alive2 && dPort2 in 1..65535 && !dToken2.isNullOrEmpty()) {
                return execTextViaDaemon(dPort2, dToken2, command) ?: (-1 to emptyList())
            }
        }

        // Fallback path: mutex-serialized direct ADB connection
        synchronized(adbCommandLock) {
            val conn1 = synchronized(connectionLock) { pooledConnection }
            return executeOnceDirectAdb(conn1, command) ?: run {
                disconnectAdbIfSame(context, conn1)
                if (!ensureConnectedBlocking(context)) return -1 to emptyList()
                val conn2 = synchronized(connectionLock) { pooledConnection }
                executeOnceDirectAdb(conn2, command) ?: (-1 to emptyList())
            }
        }
    }

    private fun execTextViaDaemon(port: Int, token: String, command: String): Pair<Int, List<String>>? {
        return try {
            Socket().use { socket ->
                socket.tcpNoDelay = true
                socket.connect(InetSocketAddress("127.0.0.1", port), DAEMON_CONNECT_TIMEOUT_MS)
                socket.soTimeout = DAEMON_CMD_READ_TIMEOUT_MS
                val b64 = Base64.encodeToString(command.toByteArray(Charsets.UTF_8), Base64.NO_WRAP)
                val out = socket.getOutputStream()
                out.write("AUTH $token\nEXEC_TEXT $b64\n".toByteArray(Charsets.UTF_8))
                out.flush()

                val dis = DataInputStream(socket.getInputStream())
                val exitCode = dis.readInt()
                val len = dis.readInt()
                if (len < 0 || len > 16 * 1024 * 1024) {
                    throw IOException("Invalid daemon response length: $len")
                }
                val bytes = ByteArray(len)
                dis.readFully(bytes)
                val text = String(bytes, Charsets.UTF_8)
                val lines = if (text.isEmpty()) {
                    emptyList()
                } else {
                    text.trimEnd('\n', '\r').split('\n').map { it.trimEnd('\r') }
                }
                exitCode to lines
            }
        } catch (e: Exception) {
            Log.w(TAG, "UfmShellDaemon EXEC_TEXT failed: ${e.message}")
            null
        }
    }

    private fun executeOnceDirectAdb(conn: AdbConnection?, command: String): Pair<Int, List<String>>? {
        if (conn == null) return null
        return try {
            val marker = "__UFM_EXIT_${UUID.randomUUID().toString().replace("-", "")}__"
            val wrapped = "($command); echo \"$marker\$?\""
            val stream = conn.open("exec:sh -c ${shellQuote(wrapped)}")
            val lines = mutableListOf<String>()
            var exitCode = 0
            try {
                BufferedReader(InputStreamReader(stream.openInputStream())).use { reader ->
                    var line: String?
                    while (reader.readLine().also { line = it } != null) {
                        val l = line!!
                        if (l.startsWith(marker)) {
                            exitCode = l.removePrefix(marker).trim().toIntOrNull() ?: 0
                        } else {
                            lines.add(l)
                        }
                    }
                }
            } finally {
                try { stream.close() } catch (_: Exception) {}
            }
            exitCode to lines
        } catch (e: Exception) {
            Log.w(TAG, "Local ADB command failed: ${e.message}")
            null
        }
    }

    /**
     * Opens an 8-bit clean binary InputStream reading stdout of [command].
     * Uses [UfmShellDaemon] loopback TCP when active (concurrent, zero ADB traffic).
     */
    @Throws(IOException::class)
    fun openExecInputStream(context: Context, command: String): InputStream {
        if (!ensureConnectedBlocking(context)) {
            throw IOException("Local Wireless Debugging is not connected")
        }

        val (dPort, dToken, alive) = synchronized(connectionLock) {
            Triple(daemonPort, daemonToken, daemonAlive)
        }
        if (alive && dPort in 1..65535 && !dToken.isNullOrEmpty()) {
            return openDaemonExecInputStream(dPort, dToken, command)
        }

        val stream = synchronized(adbCommandLock) { openExecWithRetry(context, command) }
            ?: throw IOException("Failed to open local ADB exec stream")
        val raw = stream.openInputStream()
        return object : InputStream() {
            override fun read(): Int = raw.read()
            override fun read(b: ByteArray, off: Int, len: Int): Int = raw.read(b, off, len)
            override fun close() {
                try { raw.close() } catch (_: Exception) {}
                try { stream.close() } catch (_: Exception) {}
            }
        }
    }

    @Throws(IOException::class)
    private fun openDaemonExecInputStream(port: Int, token: String, command: String): InputStream {
        val socket = Socket()
        try {
            socket.tcpNoDelay = true
            socket.connect(InetSocketAddress("127.0.0.1", port), DAEMON_CONNECT_TIMEOUT_MS)
            socket.soTimeout = DAEMON_CMD_READ_TIMEOUT_MS
            val b64 = Base64.encodeToString(command.toByteArray(Charsets.UTF_8), Base64.NO_WRAP)
            val out = socket.getOutputStream()
            out.write("AUTH $token\nEXEC_STREAM_OUT $b64\n".toByteArray(Charsets.UTF_8))
            out.flush()

            val rawIn = socket.getInputStream()
            val ack = readHeaderLine(rawIn)
            if (ack != "OK") {
                throw IOException("Daemon rejected EXEC_STREAM_OUT: $ack")
            }
            socket.soTimeout = 0 // Unbounded for large media/file reads
            return object : InputStream() {
                override fun read(): Int = rawIn.read()
                override fun read(b: ByteArray, off: Int, len: Int): Int = rawIn.read(b, off, len)
                override fun close() {
                    try { rawIn.close() } catch (_: Exception) {}
                    try { socket.close() } catch (_: Exception) {}
                }
            }
        } catch (e: IOException) {
            try { socket.close() } catch (_: Exception) {}
            throw e
        }
    }

    /**
     * Opens an 8-bit clean binary OutputStream writing to stdin of [command].
     * Uses [UfmShellDaemon] loopback TCP when active (concurrent, zero ADB traffic).
     */
    @Throws(IOException::class)
    fun openExecOutputStream(context: Context, command: String): OutputStream {
        if (!ensureConnectedBlocking(context)) {
            throw IOException("Local Wireless Debugging is not connected")
        }

        val (dPort, dToken, alive) = synchronized(connectionLock) {
            Triple(daemonPort, daemonToken, daemonAlive)
        }
        if (alive && dPort in 1..65535 && !dToken.isNullOrEmpty()) {
            return openDaemonExecOutputStream(dPort, dToken, command)
        }

        val stream = synchronized(adbCommandLock) { openExecWithRetry(context, command) }
            ?: throw IOException("Failed to open local ADB exec stream")
        val raw = stream.openOutputStream()
        return object : OutputStream() {
            override fun write(b: Int) = raw.write(b)
            override fun write(b: ByteArray, off: Int, len: Int) = raw.write(b, off, len)
            override fun flush() = raw.flush()
            override fun close() {
                try { raw.flush() } catch (_: Exception) {}
                try { raw.close() } catch (_: Exception) {}
                try { stream.close() } catch (_: Exception) {}
            }
        }
    }

    @Throws(IOException::class)
    private fun openDaemonExecOutputStream(port: Int, token: String, command: String): OutputStream {
        val socket = Socket()
        try {
            socket.tcpNoDelay = true
            socket.connect(InetSocketAddress("127.0.0.1", port), DAEMON_CONNECT_TIMEOUT_MS)
            socket.soTimeout = DAEMON_CMD_READ_TIMEOUT_MS
            val b64 = Base64.encodeToString(command.toByteArray(Charsets.UTF_8), Base64.NO_WRAP)
            val rawOut = socket.getOutputStream()
            rawOut.write("AUTH $token\nEXEC_STREAM_IN $b64\n".toByteArray(Charsets.UTF_8))
            rawOut.flush()

            val rawIn = socket.getInputStream()
            val ack = readHeaderLine(rawIn)
            if (ack != "OK") {
                throw IOException("Daemon rejected EXEC_STREAM_IN: $ack")
            }
            socket.soTimeout = 0
            return object : OutputStream() {
                private var closed = false
                override fun write(b: Int) = rawOut.write(b)
                override fun write(b: ByteArray, off: Int, len: Int) = rawOut.write(b, off, len)
                override fun flush() = rawOut.flush()
                override fun close() {
                    if (closed) return
                    closed = true
                    var writeStatus = -1
                    try {
                        rawOut.flush()
                        socket.shutdownOutput()
                        socket.soTimeout = 60_000
                        writeStatus = rawIn.read()
                    } finally {
                        try { socket.close() } catch (_: Exception) {}
                    }
                    if (writeStatus != 0) {
                        throw IOException("Daemon EXEC_STREAM_IN exited with non-zero status ($writeStatus)")
                    }
                }
            }
        } catch (e: IOException) {
            try { socket.close() } catch (_: Exception) {}
            throw e
        }
    }

    private fun openExecWithRetry(context: Context, command: String): AdbStream? {
        val conn1 = synchronized(connectionLock) { pooledConnection }
        return try {
            conn1?.open("exec:$command")
        } catch (e: Exception) {
            Log.w(TAG, "openExec failed, reconnecting: ${e.message}")
            disconnectAdbIfSame(context, conn1)
            if (!ensureConnectedBlocking(context)) return null
            val conn2 = synchronized(connectionLock) { pooledConnection }
            try {
                conn2?.open("exec:$command")
            } catch (e2: Exception) {
                Log.e(TAG, "openExec retry failed: ${e2.message}")
                null
            }
        }
    }

    private fun readHeaderLine(input: InputStream): String? {
        val baos = ByteArrayOutputStream(64)
        while (true) {
            val b = input.read()
            if (b == -1) return null
            if (b == '\n'.code) {
                val bytes = baos.toByteArray()
                var len = bytes.size
                if (len > 0 && bytes[len - 1] == '\r'.code.toByte()) {
                    len--
                }
                return String(bytes, 0, len, Charsets.UTF_8)
            }
            if (baos.size() >= 4096) return null
            baos.write(b)
        }
    }

    private fun shellQuote(s: String): String = "'" + s.replace("'", "'\\''") + "'"
}
