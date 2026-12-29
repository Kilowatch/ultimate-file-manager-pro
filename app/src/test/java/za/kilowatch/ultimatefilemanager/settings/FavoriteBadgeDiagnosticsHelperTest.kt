package za.kilowatch.ultimatefilemanager.settings

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import za.kilowatch.ultimatefilemanager.settings.FavoriteBadgeDiagnosticsHelper.DiagnosticsInput
import za.kilowatch.ultimatefilemanager.settings.FavoriteBadgeDiagnosticsHelper.ReadinessStatus

class FavoriteBadgeDiagnosticsHelperTest {

    @Test
    fun `isXiaomiOrMiui detects Xiaomi Redmi POCO and MIUI property`() {
        assertTrue(FavoriteBadgeDiagnosticsHelper.isXiaomiOrMiui("Xiaomi", "Redmi", ""))
        assertTrue(FavoriteBadgeDiagnosticsHelper.isXiaomiOrMiui("xiaomi", "xiaomi", ""))
        assertTrue(FavoriteBadgeDiagnosticsHelper.isXiaomiOrMiui("Generic", "POCO", ""))
        assertTrue(FavoriteBadgeDiagnosticsHelper.isXiaomiOrMiui("Unknown", "Unknown", "V14"))
        assertFalse(FavoriteBadgeDiagnosticsHelper.isXiaomiOrMiui("Samsung", "samsung", ""))
        assertFalse(FavoriteBadgeDiagnosticsHelper.isXiaomiOrMiui("Google", "google", ""))
    }

    @Test
    fun `shouldPreservePinnedFlagOnEmptyReconcile protects MIUI tracked shortcuts`() {
        assertTrue(
            FavoriteBadgeDiagnosticsHelper.shouldPreservePinnedFlagOnEmptyReconcile(
                reportedPinnedIds = emptySet(),
                existingPinnedCount = 1
            )
        )
        assertFalse(
            FavoriteBadgeDiagnosticsHelper.shouldPreservePinnedFlagOnEmptyReconcile(
                reportedPinnedIds = emptySet(),
                existingPinnedCount = 0
            )
        )
        assertFalse(
            FavoriteBadgeDiagnosticsHelper.shouldPreservePinnedFlagOnEmptyReconcile(
                reportedPinnedIds = setOf("fav-1"),
                existingPinnedCount = 2
            )
        )
    }

    @Test
    fun `evaluate reports all READY when permissions battery and folders are healthy`() {
        val report = FavoriteBadgeDiagnosticsHelper.evaluate(
            DiagnosticsInput(
                monitoredCount = 2,
                backgroundCount = 1,
                pollIntervalMinutes = 15,
                lastScanAtMs = 1_700_000_000_000L,
                hasNotificationPermission = true,
                appNotificationsEnabled = true,
                channelEnabled = true,
                isApi33Plus = true,
                isIgnoringBatteryOptimizations = true,
                readableCount = 2,
                unreadableLabels = emptyList(),
                safRevokedLabels = emptyList(),
                pinnedCount = 1,
                isTv = false,
                isXiaomiOrMiui = false,
                isPinSupported = true
            )
        )

        assertEquals(ReadinessStatus.READY, report.monitoredStatus)
        assertEquals(ReadinessStatus.READY, report.notificationStatus)
        assertFalse(report.needsRuntimeNotificationPermission)
        assertEquals(ReadinessStatus.READY, report.batteryStatus)
        assertEquals(ReadinessStatus.READY, report.folderAccessStatus)
        assertTrue(report.problemFolderLabels.isEmpty())
        assertEquals(ReadinessStatus.READY, report.homeSurfaceStatus)
        assertFalse(report.highlightOemTips)
    }

    @Test
    fun `evaluate flags ACTION_NEEDED on MIUI when permission battery or folders have issues`() {
        val report = FavoriteBadgeDiagnosticsHelper.evaluate(
            DiagnosticsInput(
                monitoredCount = 2,
                backgroundCount = 2,
                pollIntervalMinutes = 15,
                lastScanAtMs = 0L,
                hasNotificationPermission = false,
                appNotificationsEnabled = true,
                channelEnabled = false,
                isApi33Plus = true,
                isIgnoringBatteryOptimizations = false,
                readableCount = 0,
                unreadableLabels = listOf("Recordings"),
                safRevokedLabels = listOf("SD Card"),
                pinnedCount = 1,
                isTv = false,
                isXiaomiOrMiui = true,
                isPinSupported = true
            )
        )

        assertEquals(ReadinessStatus.ACTION_NEEDED, report.notificationStatus)
        assertTrue(report.needsRuntimeNotificationPermission)
        assertEquals(ReadinessStatus.ACTION_NEEDED, report.batteryStatus)
        assertEquals(ReadinessStatus.ACTION_NEEDED, report.folderAccessStatus)
        assertEquals(listOf("SD Card", "Recordings"), report.problemFolderLabels)
        assertEquals(ReadinessStatus.INFO, report.homeSurfaceStatus)
        assertTrue(report.highlightOemTips)
    }

    @Test
    fun `evaluate suppresses mobile OEM tips on Android TV`() {
        val report = FavoriteBadgeDiagnosticsHelper.evaluate(
            DiagnosticsInput(
                monitoredCount = 1,
                backgroundCount = 0,
                pollIntervalMinutes = 15,
                lastScanAtMs = 1_700_000_000_000L,
                hasNotificationPermission = true,
                appNotificationsEnabled = true,
                channelEnabled = true,
                isApi33Plus = false,
                isIgnoringBatteryOptimizations = false,
                readableCount = 1,
                unreadableLabels = emptyList(),
                safRevokedLabels = emptyList(),
                pinnedCount = 0,
                isTv = true,
                isXiaomiOrMiui = true,
                isPinSupported = false
            )
        )

        assertEquals(ReadinessStatus.INFO, report.batteryStatus)
        assertEquals(ReadinessStatus.READY, report.homeSurfaceStatus)
        assertFalse(report.highlightOemTips)
    }
}
