package za.kilowatch.ultimatefilemanager.settings

import java.util.Locale

/**
 * Pure-Kotlin readiness evaluation, OEM detection, and non-destructive shortcut reconciliation
 * policy for Favorite Folder Notification Badges (Issue #109).
 *
 * Intentionally free of Android framework imports (including `android.util.Log`) so it can
 * be exercised directly by plain-JUnit 4 unit tests.
 */
object FavoriteBadgeDiagnosticsHelper {

    enum class ReadinessStatus {
        READY,
        ACTION_NEEDED,
        INFO
    }

    data class DiagnosticsInput(
        val monitoredCount: Int,
        val backgroundCount: Int,
        val pollIntervalMinutes: Int,
        val lastScanAtMs: Long,
        val hasNotificationPermission: Boolean,
        val appNotificationsEnabled: Boolean,
        val channelEnabled: Boolean,
        val isApi33Plus: Boolean,
        val isIgnoringBatteryOptimizations: Boolean,
        val readableCount: Int,
        val unreadableLabels: List<String>,
        val safRevokedLabels: List<String>,
        val pinnedCount: Int,
        val isTv: Boolean,
        val isXiaomiOrMiui: Boolean,
        val isPinSupported: Boolean
    )

    data class DiagnosticsReport(
        val monitoredStatus: ReadinessStatus,
        val notificationStatus: ReadinessStatus,
        val needsRuntimeNotificationPermission: Boolean,
        val batteryStatus: ReadinessStatus,
        val folderAccessStatus: ReadinessStatus,
        val problemFolderLabels: List<String>,
        val homeSurfaceStatus: ReadinessStatus,
        val highlightOemTips: Boolean
    )

    /**
     * Detects Xiaomi / Redmi / POCO / MIUI / HyperOS devices where aggressive battery
     * restrictions and launcher shortcut icon caching commonly affect badge visibility.
     */
    fun isXiaomiOrMiui(
        manufacturer: String,
        brand: String,
        miuiVersionProp: String = ""
    ): Boolean {
        if (miuiVersionProp.trim().isNotEmpty()) return true
        val m = manufacturer.trim().lowercase(Locale.ROOT)
        val b = brand.trim().lowercase(Locale.ROOT)
        return m.contains("xiaomi") ||
            m.contains("redmi") ||
            m.contains("poco") ||
            b.contains("xiaomi") ||
            b.contains("redmi") ||
            b.contains("poco")
    }

    /**
     * Non-destructive mobile shortcut reconciliation policy:
     * Some OEM launchers (notably MIUI 14 / HyperOS) return an empty list from
     * `ShortcutManagerCompat.getShortcuts(FLAG_MATCH_PINNED)` even when shortcuts are pinned.
     * When [reportedPinnedIds] is empty and UFM already tracks at least one pinned favorite,
     * preserve existing `isPinnedMobile` flags instead of wiping them out.
     */
    fun shouldPreservePinnedFlagOnEmptyReconcile(
        reportedPinnedIds: Set<String>,
        existingPinnedCount: Int
    ): Boolean {
        return reportedPinnedIds.isEmpty() && existingPinnedCount > 0
    }

    /**
     * Evaluates live device and favorite-monitoring inputs into actionable readiness statuses.
     */
    fun evaluate(input: DiagnosticsInput): DiagnosticsReport {
        val monitoredStatus = if (input.monitoredCount > 0) {
            ReadinessStatus.READY
        } else {
            ReadinessStatus.INFO
        }

        val needsRuntimePerm = input.isApi33Plus && !input.hasNotificationPermission
        val notificationsOk = input.hasNotificationPermission &&
            input.appNotificationsEnabled &&
            input.channelEnabled
        val notificationStatus = when {
            notificationsOk -> ReadinessStatus.READY
            input.backgroundCount > 0 -> ReadinessStatus.ACTION_NEEDED
            else -> ReadinessStatus.INFO
        }

        val batteryStatus = when {
            input.isIgnoringBatteryOptimizations -> ReadinessStatus.READY
            input.backgroundCount > 0 -> ReadinessStatus.ACTION_NEEDED
            else -> ReadinessStatus.INFO
        }

        val problemFolders = (input.safRevokedLabels + input.unreadableLabels).distinct()
        val folderAccessStatus = when {
            input.monitoredCount == 0 -> ReadinessStatus.INFO
            problemFolders.isNotEmpty() -> ReadinessStatus.ACTION_NEEDED
            else -> ReadinessStatus.READY
        }

        val homeSurfaceStatus = when {
            input.isTv -> ReadinessStatus.READY
            input.pinnedCount > 0 && input.isXiaomiOrMiui -> ReadinessStatus.INFO
            input.pinnedCount > 0 -> ReadinessStatus.READY
            else -> ReadinessStatus.INFO
        }

        return DiagnosticsReport(
            monitoredStatus = monitoredStatus,
            notificationStatus = notificationStatus,
            needsRuntimeNotificationPermission = needsRuntimePerm,
            batteryStatus = batteryStatus,
            folderAccessStatus = folderAccessStatus,
            problemFolderLabels = problemFolders,
            homeSurfaceStatus = homeSurfaceStatus,
            highlightOemTips = !input.isTv && input.isXiaomiOrMiui
        )
    }
}
