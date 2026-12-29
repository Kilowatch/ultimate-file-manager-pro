package za.kilowatch.ultimatefilemanager.settings

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import za.kilowatch.ultimatefilemanager.R
import za.kilowatch.ultimatefilemanager.shortcuts.FavoriteHomeScreenManager
import za.kilowatch.ultimatefilemanager.storage.StorageBrowserActivity

/**
 * Posts and cancels grouped per-folder Android status-bar notifications for monitored
 * favorite folders that have background notifications enabled (Issue #107).
 */
object FavoriteBadgeNotifier {

    private const val TAG = "FavoriteBadgeNotifier"
    const val CHANNEL_ID = "favorite_folder_badges"
    private const val GROUP_KEY = "ufm_favorite_folder_badges_group"
    private const val SUMMARY_NOTIFICATION_ID = 41000
    private const val CHILD_ID_BASE = 41001

    fun hasRuntimeNotificationPermission(context: Context): Boolean {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            ContextCompat.checkSelfPermission(
                context,
                Manifest.permission.POST_NOTIFICATIONS
            ) == PackageManager.PERMISSION_GRANTED
        } else {
            true
        }
    }

    fun areAppNotificationsEnabled(context: Context): Boolean {
        return try {
            NotificationManagerCompat.from(context.applicationContext).areNotificationsEnabled()
        } catch (_: Exception) {
            true
        }
    }

    fun isChannelEnabled(context: Context): Boolean {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return true
        return try {
            val nm = context.applicationContext.getSystemService(NotificationManager::class.java)
                ?: return true
            ensureChannel(context, nm)
            val channel = nm.getNotificationChannel(CHANNEL_ID) ?: return true
            channel.importance != NotificationManager.IMPORTANCE_NONE
        } catch (_: Exception) {
            true
        }
    }

    fun canPostNotifications(context: Context): Boolean {
        return hasRuntimeNotificationPermission(context) &&
            areAppNotificationsEnabled(context) &&
            isChannelEnabled(context)
    }

    fun ensureChannel(context: Context) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
        try {
            val nm = context.applicationContext.getSystemService(NotificationManager::class.java) ?: return
            ensureChannel(context.applicationContext, nm)
        } catch (e: Exception) {
            Log.w(TAG, "Failed to ensure favorite badge notification channel: ${e.message}")
        }
    }

    private fun notificationIdFor(favoriteId: String): Int {
        return CHILD_ID_BASE + (favoriteId.hashCode() and 0x7FFF)
    }

    private fun ensureChannel(context: Context, nm: NotificationManager) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            if (nm.getNotificationChannel(CHANNEL_ID) == null) {
                val channel = NotificationChannel(
                    CHANNEL_ID,
                    context.getString(R.string.fav_badge_notif_channel_name),
                    NotificationManager.IMPORTANCE_DEFAULT
                ).apply {
                    description = context.getString(R.string.fav_badge_notif_channel_desc)
                    setShowBadge(true)
                }
                nm.createNotificationChannel(channel)
            }
        }
    }

    /**
     * Posts or updates an individual notification for [favorite] grouped under a UFM summary
     * notification. Reuses [FavoriteHomeScreenManager.createLaunchIntent] so local, SD card,
     * USB, and SAF mount paths all resolve accurately on tap.
     */
    fun notifyNewFiles(
        context: Context,
        favorite: FavoritesManager.FavoriteItem,
        unseenCount: Int,
        postSummary: Boolean = true
    ): Boolean {
        if (unseenCount <= 0) {
            cancelNotification(context, favorite.id)
            return false
        }
        if (!canPostNotifications(context)) return false

        val nm = context.getSystemService(NotificationManager::class.java) ?: return false
        ensureChannel(context, nm)

        return try {
            val openIntent = FavoriteHomeScreenManager.createLaunchIntent(context, favorite).apply {
                // Unique data URI prevents PendingIntent collisions across distinct favorites
                data = Uri.fromParts("ufm-fav-badge", favorite.id, null)
                addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP)
            }
            val notifId = notificationIdFor(favorite.id)
            val pendingIntent = PendingIntent.getActivity(
                context,
                notifId,
                openIntent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )

            val bodyText = context.resources.getQuantityString(
                R.plurals.fav_badge_notif_body,
                unseenCount,
                unseenCount
            )

            val notification = NotificationCompat.Builder(context, CHANNEL_ID)
                .setSmallIcon(R.drawable.ic_folder)
                .setContentTitle(favorite.label.ifBlank { favorite.path })
                .setContentText(bodyText)
                .setNumber(unseenCount)
                .setAutoCancel(true)
                .setOnlyAlertOnce(false)
                .setPriority(NotificationCompat.PRIORITY_DEFAULT)
                .setCategory(NotificationCompat.CATEGORY_STATUS)
                .setGroup(GROUP_KEY)
                .setGroupAlertBehavior(NotificationCompat.GROUP_ALERT_CHILDREN)
                .setContentIntent(pendingIntent)
                .build()

            nm.notify(notifId, notification)
            if (postSummary) {
                postSummaryNotification(context, nm)
            }
            true
        } catch (e: SecurityException) {
            Log.w(TAG, "Notification permission missing: ${e.message}")
            false
        } catch (e: Exception) {
            Log.w(TAG, "Failed to post notification for ${favorite.id}: ${e.message}")
            false
        }
    }

    fun postSummaryNotification(context: Context) {
        if (!canPostNotifications(context)) return
        val nm = context.getSystemService(NotificationManager::class.java) ?: return
        ensureChannel(context, nm)
        postSummaryNotification(context, nm)
    }

    private fun postSummaryNotification(context: Context, nm: NotificationManager) {
        try {
            val mainIntent = Intent(context, StorageBrowserActivity::class.java).apply {
                flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
            }
            val pendingIntent = PendingIntent.getActivity(
                context,
                SUMMARY_NOTIFICATION_ID,
                mainIntent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
            val summary = NotificationCompat.Builder(context, CHANNEL_ID)
                .setSmallIcon(R.drawable.ic_folder)
                .setContentTitle(context.getString(R.string.fav_badge_notif_summary_title))
                .setGroup(GROUP_KEY)
                .setGroupSummary(true)
                .setGroupAlertBehavior(NotificationCompat.GROUP_ALERT_CHILDREN)
                .setOnlyAlertOnce(true)
                .setAutoCancel(true)
                .setPriority(NotificationCompat.PRIORITY_DEFAULT)
                .setContentIntent(pendingIntent)
                .build()
            nm.notify(SUMMARY_NOTIFICATION_ID, summary)
        } catch (e: Exception) {
            Log.w(TAG, "Failed to post summary notification: ${e.message}")
        }
    }

    fun cancelNotification(context: Context, favoriteId: String) {
        try {
            val nm = context.getSystemService(NotificationManager::class.java) ?: return
            val notifId = notificationIdFor(favoriteId)
            nm.cancel(notifId)
            // Exclude notifId explicitly because nm.cancel() is async IPC
            val remainingChildren = nm.activeNotifications.count { sbn ->
                sbn.id != SUMMARY_NOTIFICATION_ID &&
                    sbn.id != notifId &&
                    sbn.notification.group == GROUP_KEY
            }
            if (remainingChildren == 0) {
                nm.cancel(SUMMARY_NOTIFICATION_ID)
            }
        } catch (e: Exception) {
            Log.w(TAG, "Failed to cancel notification for $favoriteId: ${e.message}")
        }
    }

    fun cancelAll(context: Context) {
        try {
            val nm = context.getSystemService(NotificationManager::class.java) ?: return
            for (sbn in nm.activeNotifications) {
                if (sbn.id == SUMMARY_NOTIFICATION_ID || sbn.notification.group == GROUP_KEY) {
                    nm.cancel(sbn.id)
                }
            }
        } catch (e: Exception) {
            Log.w(TAG, "Failed to cancel all favorite badge notifications: ${e.message}")
        }
    }
}
