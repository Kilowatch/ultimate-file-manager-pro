package za.kilowatch.ultimatefilemanager.shortcuts

import android.app.Activity
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.graphics.drawable.ColorDrawable
import android.net.Uri
import android.os.Build
import android.os.PowerManager
import android.provider.Settings
import android.text.format.DateUtils
import android.view.LayoutInflater
import android.view.View
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AlertDialog
import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.LifecycleOwner
import com.google.android.material.button.MaterialButton
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import za.kilowatch.ultimatefilemanager.R
import za.kilowatch.ultimatefilemanager.settings.ColorblindPalette
import za.kilowatch.ultimatefilemanager.settings.FavoriteBadgeDiagnosticsHelper
import za.kilowatch.ultimatefilemanager.settings.FavoriteBadgeDiffEngine
import za.kilowatch.ultimatefilemanager.settings.FavoriteBadgeManager
import za.kilowatch.ultimatefilemanager.settings.FavoriteBadgeNotifier
import za.kilowatch.ultimatefilemanager.settings.FavoritesManager
import za.kilowatch.ultimatefilemanager.util.DeviceUtils

/**
 * In-app Badge & Background Setup / Diagnostics glass dialog (Mobile + Android TV, Issue #109).
 *
 * Shows live readiness status for monitored folders, notification permission & channel,
 * battery optimization, local/SAF folder readability, home screen shortcuts/widget, and
 * Xiaomi/MIUI OEM setup guidance with safe system settings shortcuts.
 */
object FavoriteBadgeDiagnosticsDialog {

    fun show(
        context: Context,
        activity: Activity?,
        onRequestNotificationPermission: (() -> Unit)? = null,
        onCheckNowCompleted: ((Map<String, Int>) -> Unit)? = null
    ): AlertDialog? {
        if (activity?.isFinishing == true || activity?.isDestroyed == true) return null

        val isTv = DeviceUtils.isTvDevice(context)
        val layoutRes = if (isTv) {
            R.layout.dialog_favorite_badge_diagnostics_tv
        } else {
            R.layout.dialog_favorite_badge_diagnostics
        }
        val view = LayoutInflater.from(context).inflate(layoutRes, null)

        val dialog = MaterialAlertDialogBuilder(context, R.style.UFM_Dialog)
            .setView(view)
            .create()

        val dialogScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
        var loadJob: Job? = null

        val txtMonitoredStatus = view.findViewById<TextView>(R.id.txtDiagMonitoredStatus)
        val txtMonitoredSummary = view.findViewById<TextView>(R.id.txtDiagMonitoredSummary)
        val txtLastScan = view.findViewById<TextView>(R.id.txtDiagLastScan)

        val txtNotifStatus = view.findViewById<TextView>(R.id.txtDiagNotifStatus)
        val txtNotifDetail = view.findViewById<TextView>(R.id.txtDiagNotifDetail)
        val btnNotifAction = view.findViewById<MaterialButton>(R.id.btnDiagNotifAction)

        val txtBatteryStatus = view.findViewById<TextView>(R.id.txtDiagBatteryStatus)
        val txtBatteryDetail = view.findViewById<TextView>(R.id.txtDiagBatteryDetail)
        val btnBatteryAction = view.findViewById<MaterialButton>(R.id.btnDiagBatteryAction)

        val txtFoldersStatus = view.findViewById<TextView>(R.id.txtDiagFoldersStatus)
        val txtFoldersDetail = view.findViewById<TextView>(R.id.txtDiagFoldersDetail)

        val txtHomeStatus = view.findViewById<TextView>(R.id.txtDiagHomeStatus)
        val txtHomeDetail = view.findViewById<TextView>(R.id.txtDiagHomeDetail)

        val cardOemTips = view.findViewById<View?>(R.id.cardDiagOemTips)
        val txtOemDetected = view.findViewById<TextView?>(R.id.txtDiagOemDetected)
        val btnOemAutostart = view.findViewById<View?>(R.id.btnDiagOemAutostart)
        val btnAppInfo = view.findViewById<View?>(R.id.btnDiagAppInfo)

        val btnCheckNow = view.findViewById<MaterialButton>(R.id.btnDiagCheckNow)
        val btnClose = view.findViewById<MaterialButton>(R.id.btnDiagClose)

        fun applyStatusPill(tv: TextView, status: FavoriteBadgeDiagnosticsHelper.ReadinessStatus) {
            when (status) {
                FavoriteBadgeDiagnosticsHelper.ReadinessStatus.READY -> {
                    tv.text = context.getString(R.string.fav_badge_diag_status_ready)
                    tv.setTextColor(safeStatusColor(context, isReady = true))
                }
                FavoriteBadgeDiagnosticsHelper.ReadinessStatus.ACTION_NEEDED -> {
                    tv.text = context.getString(R.string.fav_badge_diag_status_action)
                    tv.setTextColor(safeStatusColor(context, isReady = false))
                }
                FavoriteBadgeDiagnosticsHelper.ReadinessStatus.INFO -> {
                    tv.text = context.getString(R.string.fav_badge_diag_status_info)
                    tv.setTextColor(
                        if (isTv) context.getColor(R.color.tv_text_secondary)
                        else context.getColor(R.color.mobile_text_secondary)
                    )
                }
            }
        }

        fun loadDiagnostics() {
            loadJob?.cancel()
            loadJob = dialogScope.launch {
                val data = withContext(Dispatchers.IO) {
                    val appCtx = context.applicationContext
                    // Ensure channel exists before inspecting its enabled state
                    FavoriteBadgeNotifier.ensureChannel(appCtx)

                    val favorites = FavoritesManager.getFavorites(appCtx)
                    val monitored = favorites.filter {
                        it.monitorNewFiles && FavoriteBadgeDiffEngine.isEligible(
                            it.isFolder, it.isNetwork, it.isStorageTileFavorite
                        )
                    }
                    val bgCount = monitored.count { it.backgroundNotify }
                    val pinnedCount = favorites.count { it.isPinnedMobile }
                    val folderDiags = FavoriteBadgeManager.getFolderDiagnostics(appCtx)
                    val readableCount = folderDiags.count {
                        it.status == FavoriteBadgeManager.FolderAccessStatus.OK
                    }
                    val unreadable = folderDiags.filter {
                        it.status == FavoriteBadgeManager.FolderAccessStatus.MISSING_OR_UNMOUNTED
                    }.map { it.label }
                    val safRevoked = folderDiags.filter {
                        it.status == FavoriteBadgeManager.FolderAccessStatus.SAF_REVOKED
                    }.map { it.label }

                    val pm = appCtx.getSystemService(PowerManager::class.java)
                    val ignoringBattery = try {
                        pm?.isIgnoringBatteryOptimizations(appCtx.packageName) == true
                    } catch (_: Exception) {
                        false
                    }

                    val input = FavoriteBadgeDiagnosticsHelper.DiagnosticsInput(
                        monitoredCount = monitored.size,
                        backgroundCount = bgCount,
                        pollIntervalMinutes = FavoritesManager.getBadgePollIntervalMinutes(appCtx),
                        lastScanAtMs = FavoriteBadgeManager.getLastScanAt(appCtx),
                        hasNotificationPermission = FavoriteBadgeNotifier.hasRuntimeNotificationPermission(appCtx),
                        appNotificationsEnabled = FavoriteBadgeNotifier.areAppNotificationsEnabled(appCtx),
                        channelEnabled = FavoriteBadgeNotifier.isChannelEnabled(appCtx),
                        isApi33Plus = Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU,
                        isIgnoringBatteryOptimizations = ignoringBattery,
                        readableCount = readableCount,
                        unreadableLabels = unreadable,
                        safRevokedLabels = safRevoked,
                        pinnedCount = pinnedCount,
                        isTv = isTv,
                        isXiaomiOrMiui = isCurrentDeviceXiaomiOrMiui(),
                        isPinSupported = FavoriteHomeScreenManager.isMobilePinSupported(appCtx)
                    )
                    input to FavoriteBadgeDiagnosticsHelper.evaluate(input)
                }

                if (activity?.isFinishing == true || activity?.isDestroyed == true || !dialog.isShowing) {
                    return@launch
                }

                val (input, report) = data

                // 1. Monitored Folders Summary
                applyStatusPill(txtMonitoredStatus, report.monitoredStatus)
                txtMonitoredSummary.text = if (input.monitoredCount > 0) {
                    context.getString(
                        R.string.fav_badge_diag_monitored_summary,
                        input.monitoredCount,
                        input.backgroundCount,
                        input.pollIntervalMinutes
                    )
                } else {
                    context.getString(R.string.fav_badge_diag_monitored_none)
                }
                txtLastScan.text = if (input.lastScanAtMs > 0L) {
                    val rel = DateUtils.getRelativeTimeSpanString(
                        input.lastScanAtMs,
                        System.currentTimeMillis(),
                        DateUtils.MINUTE_IN_MILLIS
                    )
                    context.getString(R.string.fav_badge_diag_last_scan, rel)
                } else {
                    context.getString(R.string.fav_badge_diag_last_scan_never)
                }

                // 2. Notifications & Category
                applyStatusPill(txtNotifStatus, report.notificationStatus)
                txtNotifDetail.text = when {
                    report.needsRuntimeNotificationPermission ->
                        context.getString(R.string.fav_badge_diag_notif_missing_perm)
                    !input.appNotificationsEnabled || !input.channelEnabled ->
                        context.getString(R.string.fav_badge_diag_notif_disabled)
                    else ->
                        context.getString(R.string.fav_badge_diag_notif_ready)
                }
                if (report.needsRuntimeNotificationPermission && onRequestNotificationPermission != null) {
                    btnNotifAction.text = context.getString(R.string.fav_badge_diag_notif_grant_btn)
                    btnNotifAction.setOnClickListener {
                        onRequestNotificationPermission.invoke()
                    }
                } else {
                    btnNotifAction.text = context.getString(R.string.fav_badge_diag_notif_settings_btn)
                    btnNotifAction.setOnClickListener {
                        openNotificationChannelSettings(context)
                    }
                }

                // 3. Battery & Background Activity
                applyStatusPill(txtBatteryStatus, report.batteryStatus)
                txtBatteryDetail.text = if (input.isIgnoringBatteryOptimizations) {
                    context.getString(R.string.fav_badge_diag_battery_ready)
                } else {
                    context.getString(R.string.fav_badge_diag_battery_restricted)
                }
                btnBatteryAction.setOnClickListener {
                    openBatterySettings(context)
                }

                // 4. Folder Access Readiness
                applyStatusPill(txtFoldersStatus, report.folderAccessStatus)
                txtFoldersDetail.text = when {
                    input.monitoredCount == 0 ->
                        context.getString(R.string.fav_badge_diag_folders_empty)
                    report.problemFolderLabels.isNotEmpty() ->
                        context.getString(
                            R.string.fav_badge_diag_folders_issues,
                            report.problemFolderLabels.joinToString(", ")
                        )
                    else ->
                        context.getString(R.string.fav_badge_diag_folders_ready, input.readableCount)
                }

                // 5. Home Screen Shortcuts & Widget
                applyStatusPill(txtHomeStatus, report.homeSurfaceStatus)
                txtHomeDetail.text = when {
                    isTv -> context.getString(R.string.fav_badge_diag_home_tv_ready)
                    input.pinnedCount > 0 ->
                        context.getString(R.string.fav_badge_diag_home_mobile_ready, input.pinnedCount)
                    else ->
                        context.getString(R.string.fav_badge_diag_home_mobile_none)
                }

                // 6. OEM / MIUI Tips
                if (!isTv) {
                    cardOemTips?.visibility = View.VISIBLE
                    if (report.highlightOemTips) {
                        txtOemDetected?.visibility = View.VISIBLE
                        txtOemDetected?.setTextColor(safeStatusColor(context, isReady = false))
                    } else {
                        txtOemDetected?.visibility = View.GONE
                    }
                }
            }
        }

        btnOemAutostart?.setOnClickListener { openOemAutostartOrAppInfo(context) }
        btnAppInfo?.setOnClickListener { openAppInfoSettings(context) }

        btnCheckNow.setOnClickListener {
            btnCheckNow.isEnabled = false
            btnCheckNow.text = context.getString(R.string.fav_badge_checking)
            dialogScope.launch {
                val counts = withContext(Dispatchers.IO) {
                    FavoriteBadgeManager.refreshAllMonitoredFolders(
                        context = context.applicationContext,
                        postNotifications = false
                    )
                }
                if (activity?.isFinishing == true || activity?.isDestroyed == true || !dialog.isShowing) {
                    return@launch
                }
                btnCheckNow.isEnabled = true
                btnCheckNow.text = context.getString(R.string.fav_badge_check_now)
                val totalNew = counts.values.sum()
                val msg = if (totalNew > 0) {
                    context.resources.getQuantityString(
                        R.plurals.fav_badge_check_found_toast,
                        totalNew,
                        totalNew
                    )
                } else {
                    context.getString(R.string.fav_badge_check_none_toast)
                }
                Toast.makeText(context, msg, Toast.LENGTH_SHORT).show()
                onCheckNowCompleted?.invoke(counts)
                loadDiagnostics()
            }
        }

        btnClose.setOnClickListener { dialog.dismiss() }

        val lifecycleOwner = activity as? LifecycleOwner
        val lifecycleObserver = if (lifecycleOwner != null) {
            object : DefaultLifecycleObserver {
                override fun onResume(owner: LifecycleOwner) {
                    if (dialog.isShowing) {
                        loadDiagnostics()
                    }
                }

                override fun onDestroy(owner: LifecycleOwner) {
                    if (dialog.isShowing) {
                        dialog.dismiss()
                    }
                }
            }
        } else {
            null
        }
        if (lifecycleOwner != null && lifecycleObserver != null) {
            lifecycleOwner.lifecycle.addObserver(lifecycleObserver)
        }
        dialog.setOnDismissListener {
            if (lifecycleOwner != null && lifecycleObserver != null) {
                lifecycleOwner.lifecycle.removeObserver(lifecycleObserver)
            }
            dialogScope.cancel()
        }

        dialog.show()
        dialog.window?.setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
        if (isTv) {
            btnClose.requestFocus()
        }
        loadDiagnostics()
        return dialog
    }

    fun isCurrentDeviceXiaomiOrMiui(): Boolean {
        val miuiProp = try {
            val clazz = Class.forName("android.os.SystemProperties")
            val get = clazz.getMethod("get", String::class.java)
            (get.invoke(null, "ro.miui.ui.version.name") as? String).orEmpty()
        } catch (_: Throwable) {
            ""
        }
        return FavoriteBadgeDiagnosticsHelper.isXiaomiOrMiui(
            manufacturer = Build.MANUFACTURER.orEmpty(),
            brand = Build.BRAND.orEmpty(),
            miuiVersionProp = miuiProp
        )
    }

    private fun safeStatusColor(context: Context, isReady: Boolean): Int {
        return try {
            if (isReady) ColorblindPalette.statusSuccess(context)
            else ColorblindPalette.statusWarning(context)
        } catch (_: Exception) {
            if (isReady) Color.parseColor("#22C55E") else Color.parseColor("#F59E0B")
        }
    }

    private fun openNotificationChannelSettings(context: Context) {
        val intents = buildList {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                add(
                    Intent(Settings.ACTION_CHANNEL_NOTIFICATION_SETTINGS).apply {
                        putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName)
                        putExtra(Settings.EXTRA_CHANNEL_ID, FavoriteBadgeNotifier.CHANNEL_ID)
                    }
                )
                add(
                    Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).apply {
                        putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName)
                    }
                )
            }
        }
        launchFirstResolvableOrAppInfo(context, intents)
    }

    private fun openBatterySettings(context: Context) {
        val intents = listOf(
            Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS),
            Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS).apply {
                data = Uri.fromParts("package", context.packageName, null)
            }
        )
        launchFirstResolvableOrAppInfo(context, intents)
    }

    private fun openOemAutostartOrAppInfo(context: Context) {
        val intents = listOf(
            Intent().setComponent(
                ComponentName(
                    "com.miui.securitycenter",
                    "com.miui.permcenter.autostart.AutoStartManagementActivity"
                )
            ),
            Intent().setComponent(
                ComponentName(
                    "com.miui.powerkeeper",
                    "com.miui.powerkeeper.ui.HiddenAppsConfigActivity"
                )
            ).apply {
                putExtra("package_name", context.packageName)
                putExtra("package_label", context.applicationInfo.loadLabel(context.packageManager).toString())
            }
        )
        launchFirstResolvableOrAppInfo(context, intents)
    }

    private fun openAppInfoSettings(context: Context) {
        launchFirstResolvableOrAppInfo(context, emptyList())
    }

    private fun launchFirstResolvableOrAppInfo(context: Context, candidates: List<Intent>) {
        val pm = context.packageManager
        for (intent in candidates) {
            try {
                if (context !is Activity) intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                if (intent.resolveActivity(pm) != null) {
                    context.startActivity(intent)
                    return
                }
            } catch (_: Exception) {
                // Fall through to next candidate
            }
        }
        try {
            val appInfo = Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS).apply {
                data = Uri.fromParts("package", context.packageName, null)
                if (context !is Activity) addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            context.startActivity(appInfo)
        } catch (_: Exception) {
        }
    }
}
