package za.kilowatch.ultimatefilemanager.network

import android.content.Context
import android.net.nsd.NsdManager
import android.net.nsd.NsdServiceInfo
import android.net.wifi.WifiManager
import android.os.Build
import android.util.Log
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.firstOrNull
import kotlinx.coroutines.withTimeoutOrNull
import java.net.Inet4Address
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.NetworkInterface
import java.net.Socket
import java.util.ArrayDeque
import java.util.concurrent.Executor
import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withContext

/**
 * Pure-Kotlin IP address filter for local-device Wireless Debugging discovery.
 * Kept free of android.util.Log so it can be exercised directly by plain-JVM JUnit tests.
 */
object LocalAdbIpFilter {

    private val LOOPBACK_HOSTS = setOf("127.0.0.1", "::1", "0:0:0:0:0:0:0:1", "localhost")

    fun normalizeAddress(raw: String): String {
        return raw.trim().lowercase().substringBefore('%')
    }

    /**
     * Returns true only when [candidateHost] refers to this device (loopback or one of
     * [localInterfaceAddresses]), preventing accidental pairing with another device on the LAN.
     */
    fun isLocalDeviceAddress(candidateHost: String?, localInterfaceAddresses: Set<String>): Boolean {
        if (candidateHost.isNullOrBlank()) return false
        val normalized = normalizeAddress(candidateHost)
        if (normalized.isEmpty()) return false
        if (normalized in LOOPBACK_HOSTS) return true
        return localInterfaceAddresses.any { normalizeAddress(it) == normalized }
    }

    /**
     * Selects the best local address from [candidates], preferring IPv4 over IPv6.
     */
    fun selectPreferredLocalAddress(
        candidates: List<InetAddress>,
        localInterfaceAddresses: Set<String>
    ): String? {
        val localCandidates = candidates.filter {
            isLocalDeviceAddress(it.hostAddress, localInterfaceAddresses)
        }
        val ipv4 = localCandidates.firstOrNull { it is Inet4Address }?.hostAddress
        if (ipv4 != null) return ipv4.substringBefore('%')
        return localCandidates.firstOrNull()?.hostAddress?.substringBefore('%')
    }

    fun collectLocalInterfaceAddresses(): Set<String> {
        val result = mutableSetOf<String>()
        result.addAll(LOOPBACK_HOSTS)
        try {
            val interfaces = NetworkInterface.getNetworkInterfaces() ?: return result
            while (interfaces.hasMoreElements()) {
                val nif = interfaces.nextElement()
                val addrs = nif.inetAddresses
                while (addrs.hasMoreElements()) {
                    val addr = addrs.nextElement()
                    addr.hostAddress?.let { result.add(normalizeAddress(it)) }
                }
            }
        } catch (_: Exception) {
            // Fall back to loopback set if enumeration fails
        }
        return result
    }
}

data class LocalAdbEndpoint(
    val host: String,
    val port: Int,
    val serviceName: String
)

/**
 * Discovers on-device Android 11+ Wireless Debugging mDNS/NSD endpoints:
 * - `_adb-tls-pairing._tcp.` (active while "Pair device with pairing code" dialog is open)
 * - `_adb-tls-connect._tcp.` (active whenever Wireless Debugging is turned on)
 */
object LocalAdbDiscovery {

    private const val TAG = "LocalAdbDiscovery"
    const val SERVICE_TYPE_PAIRING = "_adb-tls-pairing._tcp."
    const val SERVICE_TYPE_CONNECT = "_adb-tls-connect._tcp."

    fun observePairingService(context: Context): Flow<LocalAdbEndpoint> =
        observeLocalService(context.applicationContext, SERVICE_TYPE_PAIRING)

    fun observeConnectService(context: Context): Flow<LocalAdbEndpoint> =
        observeLocalService(context.applicationContext, SERVICE_TYPE_CONNECT)

    suspend fun discoverConnectEndpoint(context: Context, timeoutMs: Long = 2000L): LocalAdbEndpoint? {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) return null
        return withTimeoutOrNull(timeoutMs) {
            observeConnectService(context).firstOrNull()
        }
    }

    /**
     * Fast localhost-only (`127.0.0.1`) probe across Linux's ephemeral port range (`32768..60999`)
     * used by `adbd` when Wireless Debugging is enabled.
     *
     * On some OEM ROMs (e.g., Samsung One UI / Android 14-16), `NsdManager` queries for
     * `_adb-tls-connect._tcp.` receive no mDNS response even though `adbd` is actively listening.
     * Probing `127.0.0.1` never leaves the device, returns `ECONNREFUSED` in microseconds for
     * closed ports, and finds open local listener ports in a few hundred milliseconds.
     */
    suspend fun probeLocalhostOpenPorts(
        startPort: Int = 32768,
        endPort: Int = 60999,
        concurrency: Int = 48
    ): List<Int> = withContext(Dispatchers.IO) {
        val openPorts = java.util.Collections.synchronizedList(mutableListOf<Int>())
        val total = endPort - startPort + 1
        val chunkSize = ((total + concurrency - 1) / concurrency).coerceAtLeast(1)
        coroutineScope {
            (0 until concurrency).map { idx ->
                val from = startPort + idx * chunkSize
                val to = minOf(endPort, from + chunkSize - 1)
                async(Dispatchers.IO) {
                    if (from > to) return@async
                    for (port in from..to) {
                        var socket: Socket? = null
                        try {
                            socket = Socket()
                            socket.connect(InetSocketAddress("127.0.0.1", port), 80)
                            openPorts.add(port)
                        } catch (_: Exception) {
                            // ECONNREFUSED on closed loopback port — immediate return
                        } finally {
                            try { socket?.close() } catch (_: Exception) {}
                        }
                    }
                }
            }.awaitAll()
        }
        Log.d(TAG, "Localhost ephemeral probe found ${openPorts.size} open port(s): $openPorts")
        openPorts.toList()
    }

    suspend fun discoverPairingEndpoint(context: Context, timeoutMs: Long = 4000L): LocalAdbEndpoint? {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) return null
        return withTimeoutOrNull(timeoutMs) {
            observePairingService(context).firstOrNull()
        }
    }

    private fun observeLocalService(context: Context, serviceType: String): Flow<LocalAdbEndpoint> = callbackFlow {
        val nsdManager = context.getSystemService(Context.NSD_SERVICE) as? NsdManager
        if (nsdManager == null) {
            close()
            return@callbackFlow
        }

        val multicastLock = acquireMulticastLock(context)
        val isClosed = AtomicBoolean(false)
        // Run callbacks inline on NsdManager's handler thread (fast, non-blocking) so
        // async onServiceInfoCallbackUnregistered() can never hit a terminated ExecutorService.
        val callbackExecutor = Executor { runnable ->
            if (!isClosed.get()) {
                runnable.run()
            }
        }
        val activeInfoCallbacks = mutableListOf<NsdManager.ServiceInfoCallback>()

        // Serialized resolve queue for API 30-33 (NsdManager.resolveService throws FAILURE_ALREADY_ACTIVE if concurrent)
        val resolveQueue = ArrayDeque<NsdServiceInfo>()
        var isResolving = false

        fun emitIfLocal(serviceName: String, hosts: List<InetAddress>, port: Int) {
            if (isClosed.get() || port <= 0 || hosts.isEmpty()) return
            val localIps = LocalAdbIpFilter.collectLocalInterfaceAddresses()
            val preferred = LocalAdbIpFilter.selectPreferredLocalAddress(hosts, localIps)
            if (preferred != null) {
                Log.d(TAG, "Discovered local $serviceType at $preferred:$port ($serviceName)")
                trySend(LocalAdbEndpoint(host = preferred, port = port, serviceName = serviceName))
            } else {
                Log.v(TAG, "Ignoring non-local $serviceType ($serviceName)")
            }
        }

        fun drainResolveQueue() {
            val nextInfo: NsdServiceInfo = synchronized(resolveQueue) {
                if (isClosed.get() || isResolving || resolveQueue.isEmpty()) return
                isResolving = true
                resolveQueue.removeFirst()
            }
            @Suppress("DEPRECATION")
            try {
                nsdManager.resolveService(nextInfo, object : NsdManager.ResolveListener {
                    override fun onResolveFailed(info: NsdServiceInfo, errorCode: Int) {
                        Log.w(TAG, "resolveService failed ($errorCode) for ${info.serviceName}")
                        synchronized(resolveQueue) { isResolving = false }
                        drainResolveQueue()
                    }

                    override fun onServiceResolved(resolvedInfo: NsdServiceInfo) {
                        @Suppress("DEPRECATION")
                        val host = resolvedInfo.host
                        if (host != null) {
                            emitIfLocal(resolvedInfo.serviceName, listOf(host), resolvedInfo.port)
                        }
                        synchronized(resolveQueue) { isResolving = false }
                        drainResolveQueue()
                    }
                })
            } catch (e: Exception) {
                Log.w(TAG, "resolveService exception: ${e.message}")
                synchronized(resolveQueue) { isResolving = false }
                drainResolveQueue()
            }
        }

        val discoveryListener = object : NsdManager.DiscoveryListener {
            override fun onDiscoveryStarted(regType: String) {
                Log.d(TAG, "NSD discovery started for $regType")
            }

            override fun onServiceFound(serviceInfo: NsdServiceInfo) {
                if (isClosed.get()) return
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
                    val infoCallback = object : NsdManager.ServiceInfoCallback {
                        override fun onServiceInfoCallbackRegistrationFailed(errorCode: Int) {
                            Log.w(TAG, "ServiceInfoCallback reg failed ($errorCode) for ${serviceInfo.serviceName}")
                        }

                        override fun onServiceUpdated(updatedInfo: NsdServiceInfo) {
                            emitIfLocal(updatedInfo.serviceName, updatedInfo.hostAddresses, updatedInfo.port)
                        }

                        override fun onServiceLost() {}
                        override fun onServiceInfoCallbackUnregistered() {}
                    }
                    synchronized(activeInfoCallbacks) {
                        if (isClosed.get()) return
                        activeInfoCallbacks.add(infoCallback)
                        try {
                            nsdManager.registerServiceInfoCallback(serviceInfo, callbackExecutor, infoCallback)
                        } catch (e: Exception) {
                            activeInfoCallbacks.remove(infoCallback)
                            Log.w(TAG, "registerServiceInfoCallback failed: ${e.message}")
                        }
                    }
                } else {
                    synchronized(resolveQueue) {
                        if (isClosed.get()) return
                        resolveQueue.addLast(serviceInfo)
                    }
                    drainResolveQueue()
                }
            }

            override fun onServiceLost(serviceInfo: NsdServiceInfo) {
                Log.d(TAG, "Service lost: ${serviceInfo.serviceName}")
            }

            override fun onDiscoveryStopped(serviceType: String) {
                Log.d(TAG, "NSD discovery stopped for $serviceType")
            }

            override fun onStartDiscoveryFailed(serviceType: String, errorCode: Int) {
                Log.w(TAG, "Start discovery failed ($errorCode) for $serviceType")
                close()
            }

            override fun onStopDiscoveryFailed(serviceType: String, errorCode: Int) {
                Log.w(TAG, "Stop discovery failed ($errorCode) for $serviceType")
            }
        }

        try {
            nsdManager.discoverServices(serviceType, NsdManager.PROTOCOL_DNS_SD, discoveryListener)
        } catch (e: Exception) {
            Log.e(TAG, "Failed to start NSD discovery for $serviceType: ${e.message}")
            close(e)
        }

        awaitClose {
            isClosed.set(true)
            synchronized(resolveQueue) {
                resolveQueue.clear()
                isResolving = false
            }
            try {
                nsdManager.stopServiceDiscovery(discoveryListener)
            } catch (_: Exception) {
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
                synchronized(activeInfoCallbacks) {
                    activeInfoCallbacks.forEach { cb ->
                        try {
                            nsdManager.unregisterServiceInfoCallback(cb)
                        } catch (_: Exception) {
                        }
                    }
                    activeInfoCallbacks.clear()
                }
            }
            try {
                if (multicastLock?.isHeld == true) multicastLock.release()
            } catch (_: Exception) {
            }
        }
    }

    private fun acquireMulticastLock(context: Context): WifiManager.MulticastLock? {
        return try {
            val wifiManager = context.applicationContext.getSystemService(Context.WIFI_SERVICE) as? WifiManager
            wifiManager?.createMulticastLock("ufm_local_adb_nsd")?.apply {
                setReferenceCounted(false)
                acquire()
            }
        } catch (e: Exception) {
            Log.w(TAG, "Could not acquire multicast lock: ${e.message}")
            null
        }
    }
}
