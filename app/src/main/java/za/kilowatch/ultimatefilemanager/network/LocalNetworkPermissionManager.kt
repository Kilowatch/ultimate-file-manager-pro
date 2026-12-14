package za.kilowatch.ultimatefilemanager.network

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Color
import android.graphics.drawable.ColorDrawable
import android.net.Uri
import android.os.Build
import android.provider.Settings
import android.view.LayoutInflater
import android.view.View
import android.widget.TextView
import androidx.activity.ComponentActivity
import androidx.activity.result.ActivityResultLauncher
import androidx.core.app.ActivityCompat
import androidx.core.content.ContextCompat
import com.google.android.material.button.MaterialButton
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import za.kilowatch.ultimatefilemanager.R
import za.kilowatch.ultimatefilemanager.util.DeviceUtils

/**
 * Central manager responsible for Android 17 (API 37) Local Network Protection (LNP)
 * runtime permission checks, contextual rationales, and recovery flows.
 */
object LocalNetworkPermissionManager {

    const val PERMISSION = "android.permission.ACCESS_LOCAL_NETWORK"
    private const val PREFS_NAME = "ufm_local_network_prefs"
    private const val KEY_HAS_REQUESTED_BEFORE = "has_requested_local_network"

    /**
     * Local Network Protection is officially enforced for Android 17 (API 37)+.
     */
    fun isEnforced(): Boolean = Build.VERSION.SDK_INT >= 37

    /**
     * Checks if local network access is granted. Always returns true on pre-Android 17 devices.
     */
    fun hasPermission(context: Context): Boolean {
        if (!isEnforced()) return true
        return ContextCompat.checkSelfPermission(
            context,
            PERMISSION
        ) == PackageManager.PERMISSION_GRANTED
    }

    /**
     * Loopback / localhost connections (e.g., local proxy, on-device debugging)
     * are exempted from Local Network Protection.
     */
    fun isLoopbackAddress(host: String?): Boolean {
        if (host.isNullOrBlank()) return false
        val trimmed = extractHost(host).lowercase()
        return trimmed == "localhost" ||
                trimmed == "127.0.0.1" ||
                trimmed == "::1" ||
                trimmed == "0:0:0:0:0:0:0:1"
    }

    /**
     * Extracts the bare hostname/IP from either a full URL (e.g. `https://192.168.1.50:5006/dav`)
     * or a raw `host[:port]` string.
     */
    fun extractHost(hostOrUrl: String?): String {
        if (hostOrUrl.isNullOrBlank()) return ""
        val trimmed = hostOrUrl.trim()
        val candidate = if (trimmed.contains("://")) trimmed else "http://$trimmed"
        val parsed = try {
            java.net.URI(candidate).host
        } catch (_: Exception) {
            null
        }
        val raw = (parsed ?: trimmed.substringBefore('/').substringBefore('?')).trim()
        return raw.removePrefix("[").removeSuffix("]")
    }

    /**
     * Returns true when [hostOrUrl] points to a non-loopback local/LAN host
     * (RFC1918 private IPv4, link-local IPv4, IPv6 ULA/link-local, `.local`/`.lan`/`.home`,
     * or a single-label hostname without dots).
     */
    fun isLocalOrLanHost(hostOrUrl: String?): Boolean {
        val host = extractHost(hostOrUrl).lowercase()
        if (host.isEmpty() || isLoopbackAddress(host)) return false

        // IPv4 check
        val ipv4Parts = host.split('.')
        if (ipv4Parts.size == 4 && ipv4Parts.all { part -> part.toIntOrNull()?.let { it in 0..255 } == true }) {
            val a = ipv4Parts[0].toInt()
            val b = ipv4Parts[1].toInt()
            return a == 10 ||
                    (a == 172 && b in 16..31) ||
                    (a == 192 && b == 168) ||
                    (a == 169 && b == 254)
        }

        // IPv6 check (bare address contains ':')
        if (host.contains(':')) {
            return host.startsWith("fe80:") ||
                    host.startsWith("fc") ||
                    host.startsWith("fd")
        }

        // mDNS / local domain suffixes or single-label hostname
        return !host.contains('.') ||
                host.endsWith(".local") ||
                host.endsWith(".lan") ||
                host.endsWith(".home") ||
                host.endsWith(".internal")
    }

    /**
     * Checks if permission was permanently denied by the user ("Don't ask again").
     */
    fun isPermanentlyDenied(activity: Activity): Boolean {
        if (!isEnforced()) return false
        if (hasPermission(activity)) return false
        val prefs = activity.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val hasRequested = prefs.getBoolean(KEY_HAS_REQUESTED_BEFORE, false)
        return hasRequested && !ActivityCompat.shouldShowRequestPermissionRationale(activity, PERMISSION)
    }

    private fun markRequested(context: Context) {
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .putBoolean(KEY_HAS_REQUESTED_BEFORE, true)
            .apply()
    }

    /**
     * Navigates directly to the system App Details / Permissions Settings page for UFM.
     */
    fun openAppPermissionSettings(activity: Activity) {
        try {
            val intent = Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS).apply {
                data = Uri.fromParts("package", activity.packageName, null)
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            activity.startActivity(intent)
        } catch (_: Exception) {
            try {
                val fallback = Intent(Settings.ACTION_SETTINGS).apply {
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                }
                activity.startActivity(fallback)
            } catch (_: Exception) {
                // Ignore if device has no system Settings activity
            }
        }
    }

    /**
     * Contextual entry point: Checks permission and triggers UFMStandard rationale dialog
     * before delegating to the OS runtime request launcher.
     */
    fun checkOrRequest(
        activity: ComponentActivity,
        launcher: ActivityResultLauncher<String>?,
        onGranted: () -> Unit,
        onDenied: () -> Unit
    ) {
        if (hasPermission(activity)) {
            onGranted()
            return
        }

        showRationaleDialog(
            activity = activity,
            launcher = launcher,
            onGranted = onGranted,
            onDenied = onDenied
        )
    }

    /**
     * Displays the UFMStandard Frosted Glass Rationale Dialog (mobile or TV).
     */
    fun showRationaleDialog(
        activity: Activity,
        launcher: ActivityResultLauncher<String>?,
        onGranted: (() -> Unit)? = null,
        onDenied: (() -> Unit)? = null
    ) {
        if (activity.isFinishing || activity.isDestroyed) return
        val isTv = DeviceUtils.isTvDevice(activity)
        val layoutRes = if (isTv) {
            R.layout.dialog_local_network_rationale_tv
        } else {
            R.layout.dialog_local_network_rationale
        }

        val dialogView = LayoutInflater.from(activity).inflate(layoutRes, null)
        val isPermDenied = isPermanentlyDenied(activity)

        val dialog = MaterialAlertDialogBuilder(activity, R.style.UFM_Dialog)
            .setView(dialogView)
            .setCancelable(true)
            .setOnCancelListener { onDenied?.invoke() }
            .create()

        val btnPrimary = dialogView.findViewById<MaterialButton>(R.id.btnLocalNetPrimary)
        val btnSecondary = dialogView.findViewById<MaterialButton>(R.id.btnLocalNetSecondary)
        val txtMessage = dialogView.findViewById<TextView>(R.id.txtLocalNetMessage)

        if (isPermDenied) {
            btnPrimary?.setText(R.string.local_network_btn_settings)
            txtMessage?.setText(R.string.local_network_rationale_settings_message)
        } else {
            btnPrimary?.setText(R.string.local_network_btn_continue)
            txtMessage?.setText(R.string.local_network_rationale_message)
        }

        btnPrimary?.setOnClickListener {
            dialog.dismiss()
            if (isPermDenied) {
                onDenied?.invoke()
                openAppPermissionSettings(activity)
            } else {
                markRequested(activity)
                if (launcher != null) {
                    launcher.launch(PERMISSION)
                } else if (activity is ComponentActivity) {
                    ActivityCompat.requestPermissions(activity, arrayOf(PERMISSION), 7101)
                }
            }
        }

        btnSecondary?.setOnClickListener {
            dialog.dismiss()
            onDenied?.invoke()
        }

        dialog.show()
        dialog.window?.setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
    }

    /**
     * Binds and updates the reusable Local Network permission banner (`cardLocalNetBanner`).
     * Automatically hides the banner when permission is granted or pre-Android 17,
     * and switches the button label to "Open Settings" when permanently denied.
     */
    fun bindBanner(
        activity: ComponentActivity,
        bannerRoot: View?,
        launcher: ActivityResultLauncher<String>?,
        visible: Boolean = !hasPermission(activity),
        onGranted: () -> Unit = {},
        onDenied: () -> Unit = {}
    ) {
        val banner = bannerRoot ?: return
        if (!visible || hasPermission(activity)) {
            banner.visibility = View.GONE
            return
        }
        banner.visibility = View.VISIBLE
        val btnGrant = banner.findViewById<MaterialButton>(R.id.btnBannerGrant)
        btnGrant?.setText(
            if (isPermanentlyDenied(activity)) R.string.local_network_btn_settings
            else R.string.local_network_banner_grant
        )
        btnGrant?.setOnClickListener {
            checkOrRequest(
                activity = activity,
                launcher = launcher,
                onGranted = {
                    banner.visibility = View.GONE
                    onGranted()
                },
                onDenied = {
                    banner.visibility = View.VISIBLE
                    onDenied()
                }
            )
        }
    }
}
