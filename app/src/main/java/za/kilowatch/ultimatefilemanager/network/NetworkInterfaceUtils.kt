package za.kilowatch.ultimatefilemanager.network

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.os.Build
import android.util.Log
import java.net.Inet4Address
import java.net.NetworkInterface

/**
 * Unified network interface helper supporting both Wi-Fi and wired Ethernet
 * across mobile and Android TV devices without relying on deprecated WifiManager APIs.
 */
object NetworkInterfaceUtils {

    private const val TAG = "NetworkInterfaceUtils"

    /**
     * Returns true if a network interface name represents a potential local LAN
     * interface (Wi-Fi, Ethernet, USB tethering) rather than cellular, VPN, or virtual.
     */
    internal fun isEligibleLanInterfaceName(name: String): Boolean {
        val lower = name.lowercase()
        return !(lower.startsWith("p2p") ||
                lower.startsWith("tun") ||
                lower.startsWith("tap") ||
                lower.startsWith("dummy") ||
                lower.startsWith("rmnet") ||
                lower.startsWith("ccmni") ||
                lower.startsWith("clat") ||
                lower.startsWith("v4-") ||
                lower.startsWith("ppp") ||
                lower.startsWith("ipsec") ||
                lower.startsWith("wg") ||
                lower == "lo")
    }

    internal fun interfacePriority(name: String): Int {
        val lower = name.lowercase()
        return when {
            lower.startsWith("eth") -> 0
            lower.startsWith("wlan") -> 1
            lower.startsWith("en") -> 2
            lower.startsWith("rndis") -> 3
            else -> 4
        }
    }

    /**
     * Finds the primary active local IPv4 address across active non-loopback network interfaces.
     * Prioritizes ConnectivityManager's active Wi-Fi/Ethernet LinkProperties first, then falls
     * back to sorted non-cellular NetworkInterface enumeration.
     */
    fun getActiveLocalIpv4(context: Context): Inet4Address? {
        // 1. Prefer ConnectivityManager active Wi-Fi / Ethernet LinkProperties (most accurate)
        try {
            val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
            if (cm != null && Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
                val activeNetwork = cm.activeNetwork
                val caps = activeNetwork?.let { cm.getNetworkCapabilities(it) }
                val isLan = caps != null && (
                    caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) ||
                        caps.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET)
                    )
                if (isLan) {
                    val lp = cm.getLinkProperties(activeNetwork)
                    val ipv4 = lp?.linkAddresses
                        ?.map { it.address }
                        ?.firstOrNull { addr ->
                            addr is Inet4Address && !addr.isLoopbackAddress && !addr.isLinkLocalAddress
                        } as? Inet4Address
                    if (ipv4 != null) {
                        return ipv4
                    }
                }
            }
        } catch (e: Exception) {
            Log.w(TAG, "ConnectivityManager IPv4 lookup failed, falling back to NetworkInterface", e)
        }

        // 2. Fallback: NetworkInterface enumeration excluding cellular/VPN/virtual interfaces
        return try {
            val interfaces = NetworkInterface.getNetworkInterfaces()?.toList() ?: return null
            val sorted = interfaces.sortedWith(compareBy { interfacePriority(it.name) })

            for (iface in sorted) {
                if (!iface.isUp || iface.isLoopback || iface.isVirtual) continue
                if (!isEligibleLanInterfaceName(iface.name)) continue

                for (addr in iface.inetAddresses) {
                    if (addr is Inet4Address && !addr.isLoopbackAddress && !addr.isLinkLocalAddress) {
                        return addr
                    }
                }
            }
            null
        } catch (e: Exception) {
            Log.e(TAG, "Error resolving active local IPv4 address", e)
            null
        }
    }

    /**
     * Derives the 24-bit subnet prefix (e.g. "192.168.1") for the active LAN interface.
     * Supports both Wi-Fi and wired Ethernet (especially on Android TV).
     */
    fun getSubnetPrefix(context: Context): String? {
        val ipv4 = getActiveLocalIpv4(context) ?: return null
        val bytes = ipv4.address
        if (bytes.size < 4) return null
        val a = bytes[0].toInt() and 0xFF
        val b = bytes[1].toInt() and 0xFF
        val c = bytes[2].toInt() and 0xFF
        return "$a.$b.$c"
    }

    /**
     * Returns true if there is an active local network connection (Wi-Fi or Ethernet).
     */
    fun isLocalNetworkConnected(context: Context): Boolean {
        return try {
            val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
                ?: return getActiveLocalIpv4(context) != null

            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
                val activeNetwork = cm.activeNetwork ?: return false
                val caps = cm.getNetworkCapabilities(activeNetwork) ?: return false
                caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) ||
                        caps.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET)
            } else {
                @Suppress("DEPRECATION")
                val activeInfo = cm.activeNetworkInfo ?: return false
                @Suppress("DEPRECATION")
                activeInfo.isConnected && (
                        activeInfo.type == ConnectivityManager.TYPE_WIFI ||
                                activeInfo.type == ConnectivityManager.TYPE_ETHERNET
                        )
            }
        } catch (e: Exception) {
            Log.w(TAG, "Failed checking connectivity manager, falling back to interface check", e)
            getActiveLocalIpv4(context) != null
        }
    }
}
