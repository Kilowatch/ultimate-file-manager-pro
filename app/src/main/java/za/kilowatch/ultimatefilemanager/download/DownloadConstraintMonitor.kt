package za.kilowatch.ultimatefilemanager.download

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import android.os.BatteryManager
import android.os.Build
import android.util.Log

/**
 * Evaluates and monitors device network and power constraints for the Download Manager:
 * - Wi-Fi only policy
 * - Pause on roaming / metered mobile network
 * - Require charging
 * - Pause below low-battery threshold
 */
class DownloadConstraintMonitor(
    private val context: Context,
    private val onConstraintsChanged: (BlockReason?) -> Unit
) {
    enum class BlockReason {
        WAITING_WIFI,
        WAITING_ROAMING,
        WAITING_CHARGING,
        WAITING_BATTERY
    }

    private var isStarted = false
    private var networkCallback: ConnectivityManager.NetworkCallback? = null
    private var powerReceiver: BroadcastReceiver? = null
    private var lastReportedReason: BlockReason? = null
    private var hasReportedInitial = false

    fun evaluateCurrentBlockReason(): BlockReason? {
        // 1. Network checks
        val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
        val activeNetwork = cm?.activeNetwork
        val caps = if (activeNetwork != null) cm.getNetworkCapabilities(activeNetwork) else null
        val isWifiOrEthernet = caps?.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) == true ||
            caps?.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET) == true

        if (DownloadPreferencesManager.isWifiOnly(context) && !isWifiOrEthernet) {
            return BlockReason.WAITING_WIFI
        }

        if (DownloadPreferencesManager.isPauseOnRoaming(context)) {
            val isNotRoaming = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                caps?.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_ROAMING) == true
            } else {
                true
            }
            val isCellular = caps?.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR) == true
            if (isCellular && !isNotRoaming) {
                return BlockReason.WAITING_ROAMING
            }
        }

        // 2. Power / Battery checks
        val batteryIntent = context.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
        val status = batteryIntent?.getIntExtra(BatteryManager.EXTRA_STATUS, -1) ?: -1
        val isCharging = status == BatteryManager.BATTERY_STATUS_CHARGING ||
            status == BatteryManager.BATTERY_STATUS_FULL

        if (DownloadPreferencesManager.isRequireCharging(context) && !isCharging) {
            return BlockReason.WAITING_CHARGING
        }

        val lowBatteryThreshold = DownloadPreferencesManager.getLowBatteryThreshold(context)
        if (lowBatteryThreshold > 0 && !isCharging && batteryIntent != null) {
            val level = batteryIntent.getIntExtra(BatteryManager.EXTRA_LEVEL, -1)
            val scale = batteryIntent.getIntExtra(BatteryManager.EXTRA_SCALE, -1)
            if (level >= 0 && scale > 0) {
                val pct = (level * 100) / scale
                if (pct < lowBatteryThreshold) {
                    return BlockReason.WAITING_BATTERY
                }
            }
        }

        return null
    }

    fun start() {
        if (isStarted) return
        isStarted = true

        val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
        if (cm != null) {
            val request = NetworkRequest.Builder()
                .addCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
                .build()
            val callback = object : ConnectivityManager.NetworkCallback() {
                override fun onAvailable(network: Network) = dispatchIfChanged()
                override fun onLost(network: Network) = dispatchIfChanged()
                override fun onCapabilitiesChanged(network: Network, caps: NetworkCapabilities) = dispatchIfChanged()
            }
            try {
                cm.registerNetworkCallback(request, callback)
                networkCallback = callback
            } catch (e: Exception) {
                Log.w(TAG, "Failed to register network constraint callback", e)
            }
        }

        val receiver = object : BroadcastReceiver() {
            override fun onReceive(ctx: Context?, intent: Intent?) {
                dispatchIfChanged()
            }
        }
        val filter = IntentFilter().apply {
            addAction(Intent.ACTION_POWER_CONNECTED)
            addAction(Intent.ACTION_POWER_DISCONNECTED)
            addAction(Intent.ACTION_BATTERY_CHANGED)
        }
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                context.registerReceiver(receiver, filter, Context.RECEIVER_NOT_EXPORTED)
            } else {
                context.registerReceiver(receiver, filter)
            }
            powerReceiver = receiver
        } catch (e: Exception) {
            Log.w(TAG, "Failed to register power/battery constraint receiver", e)
        }
    }

    fun recheckNow() {
        val current = evaluateCurrentBlockReason()
        lastReportedReason = current
        hasReportedInitial = true
        onConstraintsChanged(current)
    }

    private fun dispatchIfChanged() {
        val current = evaluateCurrentBlockReason()
        if (!hasReportedInitial || current != lastReportedReason) {
            lastReportedReason = current
            hasReportedInitial = true
            onConstraintsChanged(current)
        }
    }

    companion object {
        private const val TAG = "DownloadConstraintMon"
    }
}
