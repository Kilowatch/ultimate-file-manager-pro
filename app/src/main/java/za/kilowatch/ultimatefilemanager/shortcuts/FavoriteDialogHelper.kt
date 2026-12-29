package za.kilowatch.ultimatefilemanager.shortcuts

import android.Manifest
import android.app.Activity
import android.content.Context
import android.graphics.Color
import android.graphics.drawable.ColorDrawable
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.view.LayoutInflater
import android.view.View
import android.view.WindowManager
import android.widget.ImageView
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AlertDialog
import androidx.core.app.ActivityCompat
import androidx.core.view.ViewCompat
import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.LifecycleOwner
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.google.android.material.textfield.TextInputEditText
import kotlinx.coroutines.launch
import java.util.UUID
import za.kilowatch.ultimatefilemanager.R
import za.kilowatch.ultimatefilemanager.settings.FavoriteBadgeDiffEngine
import za.kilowatch.ultimatefilemanager.settings.FavoriteBadgeManager
import za.kilowatch.ultimatefilemanager.settings.FavoriteBadgeNotifier
import za.kilowatch.ultimatefilemanager.settings.FavoriteBadgeWorker
import za.kilowatch.ultimatefilemanager.settings.FavoritesManager
import za.kilowatch.ultimatefilemanager.settings.FavoritesManager.FavoriteDestination
import za.kilowatch.ultimatefilemanager.settings.FavoritesManager.FavoriteItem
import za.kilowatch.ultimatefilemanager.util.DeviceUtils
import za.kilowatch.ultimatefilemanager.util.DialogInputHelper

/**
 * Shared helper for the "Name Favorite" dialog (across all browser entry points)
 * and the "Favorite Destination" picker dialog (used in Manage Favorites).
 */
object FavoriteDialogHelper {

    private const val REQ_CODE_POST_NOTIFICATIONS = 41099

    fun showAddFavoriteDialog(
        context: Context,
        activity: Activity?,
        originalName: String,
        path: String,
        isFolder: Boolean,
        isNetwork: Boolean,
        shareId: String? = null,
        showSoftInputOnShow: Boolean = false,
        focusSaveOnTv: Boolean = false,
        onRequestNotificationPermission: (() -> Unit)? = null,
        onValidationError: ((String) -> Unit)? = null,
        onSaved: (() -> Unit)? = null
    ): AlertDialog? {
        val isOnTv = DeviceUtils.isTvDevice(context)
        val layoutRes = if (isOnTv) R.layout.dialog_add_favorite_tv else R.layout.dialog_add_favorite
        val dialogView = LayoutInflater.from(context).inflate(layoutRes, null)

        val dialog = MaterialAlertDialogBuilder(context, R.style.UFM_Dialog)
            .setView(dialogView)
            .create()

        val txtOriginalName = dialogView.findViewById<TextView>(R.id.txtOriginalName)
        val edtFavoriteName = dialogView.findViewById<TextInputEditText>(R.id.edtFavoriteName)
        val btnSaveFavorite = dialogView.findViewById<View>(R.id.btnSaveFavorite)
        val btnCancel = dialogView.findViewById<View>(R.id.btnCancel)

        txtOriginalName?.text = originalName
        edtFavoriteName?.setText(originalName)
        edtFavoriteName?.selectAll()

        var selectedDest = FavoriteDestination.NONE
        bindDestinationCards(dialogView, isOnTv, context, selectedDest) { newDest ->
            selectedDest = newDest
        }

        val badgeEligible = FavoriteBadgeDiffEngine.isEligible(
            isFolder = isFolder,
            isNetwork = isNetwork,
            isStorageTileFavorite = false
        )
        var monitorNewFiles = false
        var backgroundNotify = false
        if (badgeEligible) {
            bindBadgeOptions(
                root = dialogView,
                initialMonitor = false,
                initialBackground = false,
                onBackgroundEnabled = {
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
                        !FavoriteBadgeNotifier.canPostNotifications(context)
                    ) {
                        if (onRequestNotificationPermission != null) {
                            onRequestNotificationPermission.invoke()
                        } else if (activity != null) {
                            ActivityCompat.requestPermissions(
                                activity,
                                arrayOf(Manifest.permission.POST_NOTIFICATIONS),
                                REQ_CODE_POST_NOTIFICATIONS
                            )
                        }
                    }
                },
                onChanged = { mon, bg ->
                    monitorNewFiles = mon
                    backgroundNotify = bg
                }
            )
        }

        btnSaveFavorite?.setOnClickListener {
            val name = edtFavoriteName?.text?.toString()?.trim().orEmpty()
            if (name.isEmpty()) {
                val msg = context.getString(R.string.favorite_name_empty)
                if (onValidationError != null) {
                    onValidationError(msg)
                } else {
                    edtFavoriteName?.error = msg
                }
                return@setOnClickListener
            }

            val wantMainMenu = selectedDest == FavoriteDestination.MAIN_MENU || selectedDest == FavoriteDestination.BOTH
            val wantDeviceHome = selectedDest == FavoriteDestination.DEVICE_HOME || selectedDest == FavoriteDestination.BOTH

            val favorite = FavoriteItem(
                id = UUID.randomUUID().toString(),
                path = path,
                label = name,
                isFolder = isFolder,
                isNetwork = isNetwork,
                shareId = shareId,
                isPinnedMobile = (!isOnTv && wantDeviceHome),
                isPinnedTv = (isOnTv && wantDeviceHome),
                showOnMainMenu = wantMainMenu,
                monitorNewFiles = badgeEligible && monitorNewFiles,
                backgroundNotify = badgeEligible && monitorNewFiles && backgroundNotify
            )

            val existingBefore = FavoritesManager.getFavorites(context).firstOrNull { it.path == path }
            val saved = FavoritesManager.addFavorite(context, favorite)
            if (saved.monitorNewFiles) {
                if (existingBefore == null || !existingBefore.monitorNewFiles) {
                    FavoriteBadgeManager.establishBaselineAsync(context, saved)
                }
                FavoriteBadgeWorker.syncSchedule(context)
            }
            onSaved?.invoke()
            dialog.dismiss()

            if (wantDeviceHome) {
                FavoriteHomeScreenManager.pinOrSchedule(context, saved, activity)
            }
        }

        btnCancel?.setOnClickListener {
            dialog.dismiss()
        }

        if (activity?.isFinishing == true || activity?.isDestroyed == true) return null
        attachAutoDismiss(dialog, activity)
        dialog.show()
        dialog.window?.setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))

        DialogInputHelper.setupDialogInput(dialog, edtFavoriteName) {
            btnSaveFavorite?.performClick()
        }
        if (showSoftInputOnShow && !isOnTv) {
            dialog.window?.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_STATE_VISIBLE)
            edtFavoriteName?.requestFocus()
        }
        if (isOnTv && focusSaveOnTv) {
            btnSaveFavorite?.post { btnSaveFavorite.requestFocus() }
        }
        return dialog
    }

    fun showDestinationPickerDialog(
        context: Context,
        activity: Activity?,
        favorite: FavoriteItem,
        onRequestNotificationPermission: (() -> Unit)? = null,
        onMarkedSeen: (() -> Unit)? = null,
        onUpdated: (FavoriteItem) -> Unit
    ): AlertDialog? {
        val isOnTv = DeviceUtils.isTvDevice(context)
        val layoutRes = if (isOnTv) R.layout.dialog_favorite_destination_tv else R.layout.dialog_favorite_destination
        val dialogView = LayoutInflater.from(context).inflate(layoutRes, null)

        val dialog = MaterialAlertDialogBuilder(context, R.style.UFM_Dialog)
            .setView(dialogView)
            .create()

        val txtFavoriteLabel = dialogView.findViewById<TextView>(R.id.txtFavoriteLabel)
        val btnSave = dialogView.findViewById<View>(R.id.btnSaveDestination)
        val btnCancel = dialogView.findViewById<View>(R.id.btnCancel)

        txtFavoriteLabel?.text = favorite.label

        val initialDest = favorite.getDestination(isOnTv)
        var selectedDest = initialDest
        bindDestinationCards(dialogView, isOnTv, context, selectedDest) { newDest ->
            selectedDest = newDest
        }

        val badgeEligible = FavoriteBadgeDiffEngine.isEligible(
            isFolder = favorite.isFolder,
            isNetwork = favorite.isNetwork,
            isStorageTileFavorite = favorite.isStorageTileFavorite
        )
        var monitorNewFiles = favorite.monitorNewFiles
        var backgroundNotify = favorite.backgroundNotify
        if (badgeEligible) {
            bindBadgeOptions(
                root = dialogView,
                initialMonitor = favorite.monitorNewFiles,
                initialBackground = favorite.backgroundNotify,
                onBackgroundEnabled = {
                    if (!FavoriteBadgeNotifier.canPostNotifications(context)) {
                        onRequestNotificationPermission?.invoke()
                    }
                },
                onChanged = { mon, bg ->
                    monitorNewFiles = mon
                    backgroundNotify = bg
                }
            )
            val txtSafRevokedHint = dialogView.findViewById<TextView>(R.id.txtSafRevokedHint)
            if (FavoriteBadgeManager.isSafPermissionRevoked(context, favorite.id)) {
                txtSafRevokedHint?.visibility = View.VISIBLE
            }
            val btnMarkSeen = dialogView.findViewById<View>(R.id.btnMarkSeen)
            if (FavoriteBadgeManager.getUnseenCount(context, favorite.id) > 0) {
                btnMarkSeen?.visibility = View.VISIBLE
                btnMarkSeen?.setOnClickListener {
                    btnMarkSeen.isEnabled = false
                    FavoriteBadgeManager.markFavoriteSeenAsync(context, favorite.id) {
                        Handler(Looper.getMainLooper()).post {
                            if (activity?.isFinishing == true || activity?.isDestroyed == true) return@post
                            btnMarkSeen.visibility = View.GONE
                            Toast.makeText(context, R.string.fav_badge_marked_seen_toast, Toast.LENGTH_SHORT).show()
                            onMarkedSeen?.invoke()
                        }
                    }
                }
            }
            val btnRefreshShortcut = dialogView.findViewById<View>(R.id.btnRefreshShortcut)
            if (!isOnTv && (favorite.isPinnedMobile || FavoriteHomeScreenManager.isShortcutReportedPinned(context, favorite.id))) {
                btnRefreshShortcut?.visibility = View.VISIBLE
                btnRefreshShortcut?.setOnClickListener {
                    btnRefreshShortcut.isEnabled = false
                    val appCtx = context.applicationContext
                    kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.Dispatchers.IO).launch {
                        val result = FavoriteHomeScreenManager.refreshPinnedShortcut(appCtx, favorite)
                        val isXiaomi = FavoriteBadgeDiagnosticsDialog.isCurrentDeviceXiaomiOrMiui()
                        Handler(Looper.getMainLooper()).post {
                            if (activity?.isFinishing == true || activity?.isDestroyed == true) return@post
                            btnRefreshShortcut.isEnabled = true
                            when (result) {
                                FavoriteHomeScreenManager.ShortcutRefreshResult.UPDATED -> {
                                    val toastRes = if (isXiaomi) {
                                        R.string.fav_badge_shortcut_refreshed_miui_toast
                                    } else {
                                        R.string.fav_badge_shortcut_refreshed_toast
                                    }
                                    Toast.makeText(context, toastRes, Toast.LENGTH_LONG).show()
                                }
                                FavoriteHomeScreenManager.ShortcutRefreshResult.NOT_SUPPORTED -> {
                                    Toast.makeText(context, R.string.fav_badge_shortcut_not_supported_toast, Toast.LENGTH_LONG).show()
                                }
                                FavoriteHomeScreenManager.ShortcutRefreshResult.RATE_LIMITED,
                                FavoriteHomeScreenManager.ShortcutRefreshResult.FAILED -> {
                                    showRepinShortcutPrompt(context, activity, favorite)
                                }
                            }
                        }
                    }
                }
            }
            val btnBadgeSetup = dialogView.findViewById<View>(R.id.btnBadgeSetup)
            btnBadgeSetup?.visibility = View.VISIBLE
            btnBadgeSetup?.setOnClickListener {
                FavoriteBadgeDiagnosticsDialog.show(
                    context = context,
                    activity = activity,
                    onRequestNotificationPermission = onRequestNotificationPermission,
                    onCheckNowCompleted = { onMarkedSeen?.invoke() }
                )
            }
        }

        btnSave?.setOnClickListener {
            dialog.dismiss()
            val effectiveMonitor = badgeEligible && monitorNewFiles
            val effectiveBg = effectiveMonitor && backgroundNotify
            val badgeChanged = effectiveMonitor != favorite.monitorNewFiles || effectiveBg != favorite.backgroundNotify
            if (selectedDest == initialDest && !badgeChanged) return@setOnClickListener

            val wasPinned = if (isOnTv) favorite.isPinnedTv else favorite.isPinnedMobile
            val wantPinned = selectedDest == FavoriteDestination.DEVICE_HOME || selectedDest == FavoriteDestination.BOTH
            val updated = favorite.withDestination(selectedDest, isOnTv).copy(
                monitorNewFiles = effectiveMonitor,
                backgroundNotify = effectiveBg
            )

            FavoritesManager.updateItem(context, updated)

            if (effectiveMonitor && !favorite.monitorNewFiles) {
                FavoriteBadgeManager.establishBaselineAsync(context, updated)
            } else if (!effectiveMonitor && favorite.monitorNewFiles) {
                FavoriteBadgeManager.onFavoriteDisabledOrRemoved(context, updated.id)
            }
            if (badgeChanged) {
                FavoriteBadgeWorker.syncSchedule(context)
            }

            if (wasPinned && !wantPinned) {
                if (isOnTv) {
                    FavoriteHomeScreenManager.removeProgram(context, updated)
                } else {
                    FavoriteHomeScreenManager.disableShortcut(context, updated)
                }
            } else if (!wasPinned && wantPinned) {
                FavoriteHomeScreenManager.pinOrSchedule(context, updated, activity)
            }

            onUpdated(updated)
        }

        btnCancel?.setOnClickListener {
            dialog.dismiss()
        }

        if (activity?.isFinishing == true || activity?.isDestroyed == true) return null
        attachAutoDismiss(dialog, activity)
        dialog.show()
        dialog.window?.setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
        if (isOnTv) {
            btnCancel?.requestFocus()
        }
        return dialog
    }

    private fun attachAutoDismiss(dialog: AlertDialog, activity: Activity?) {
        val owner = activity as? LifecycleOwner ?: return
        val observer = object : DefaultLifecycleObserver {
            override fun onDestroy(owner: LifecycleOwner) {
                if (dialog.isShowing) {
                    dialog.dismiss()
                }
                owner.lifecycle.removeObserver(this)
            }
        }
        owner.lifecycle.addObserver(observer)
        dialog.setOnDismissListener {
            owner.lifecycle.removeObserver(observer)
        }
    }

    private fun bindDestinationCards(
        root: View,
        isOnTv: Boolean,
        context: Context,
        initial: FavoriteDestination,
        onSelected: (FavoriteDestination) -> Unit
    ) {
        val optNone = root.findViewById<View>(R.id.optFavNone)
        val optMainMenu = root.findViewById<View>(R.id.optFavMainMenu)
        val optDeviceHome = root.findViewById<View>(R.id.optFavDeviceHome)
        val optBoth = root.findViewById<View>(R.id.optFavBoth)

        val chkNone = root.findViewById<ImageView>(R.id.imgCheckNone)
        val chkMainMenu = root.findViewById<ImageView>(R.id.imgCheckMainMenu)
        val chkDeviceHome = root.findViewById<ImageView>(R.id.imgCheckDeviceHome)
        val chkBoth = root.findViewById<ImageView>(R.id.imgCheckBoth)

        val pinSupported = isOnTv || FavoriteHomeScreenManager.isMobilePinSupported(context)
        if (!pinSupported) {
            optDeviceHome?.visibility = View.GONE
            optBoth?.visibility = View.GONE
        }

        val options = listOf(
            Triple(FavoriteDestination.NONE, optNone, chkNone),
            Triple(FavoriteDestination.MAIN_MENU, optMainMenu, chkMainMenu),
            Triple(FavoriteDestination.DEVICE_HOME, optDeviceHome, chkDeviceHome),
            Triple(FavoriteDestination.BOTH, optBoth, chkBoth)
        )

        fun applySelection(dest: FavoriteDestination) {
            for ((d, card, check) in options) {
                val selected = (d == dest)
                card?.isSelected = selected
                check?.visibility = if (selected) View.VISIBLE else View.GONE
            }
        }

        val effectiveInitial = if (!pinSupported && (initial == FavoriteDestination.DEVICE_HOME || initial == FavoriteDestination.BOTH)) {
            if (initial == FavoriteDestination.BOTH) FavoriteDestination.MAIN_MENU else FavoriteDestination.NONE
        } else {
            initial
        }
        applySelection(effectiveInitial)
        onSelected(effectiveInitial)

        for ((dest, card, _) in options) {
            card?.setOnClickListener {
                applySelection(dest)
                onSelected(dest)
            }
        }
    }

    private fun bindBadgeOptions(
        root: View,
        initialMonitor: Boolean,
        initialBackground: Boolean,
        onBackgroundEnabled: (() -> Unit)? = null,
        onChanged: (monitorNewFiles: Boolean, backgroundNotify: Boolean) -> Unit
    ) {
        val section = root.findViewById<View>(R.id.layoutBadgeSection) ?: return
        val optMonitor = root.findViewById<View>(R.id.optFavMonitorNewFiles)
        val chkMonitor = root.findViewById<ImageView>(R.id.imgCheckMonitorNewFiles)
        val optBg = root.findViewById<View>(R.id.optFavBackgroundNotify)
        val chkBg = root.findViewById<ImageView>(R.id.imgCheckBackgroundNotify)

        section.visibility = View.VISIBLE
        var monitor = initialMonitor
        var background = initialMonitor && initialBackground

        fun refreshUi() {
            optMonitor?.isSelected = monitor
            optMonitor?.let {
                ViewCompat.setStateDescription(
                    it,
                    it.context.getString(if (monitor) android.R.string.yes else android.R.string.no)
                )
            }
            chkMonitor?.visibility = if (monitor) View.VISIBLE else View.GONE
            optBg?.visibility = if (monitor) View.VISIBLE else View.GONE
            optBg?.isSelected = background
            optBg?.let {
                ViewCompat.setStateDescription(
                    it,
                    it.context.getString(if (background) android.R.string.yes else android.R.string.no)
                )
            }
            chkBg?.visibility = if (background) View.VISIBLE else View.GONE
        }

        refreshUi()
        onChanged(monitor, background)

        optMonitor?.setOnClickListener {
            monitor = !monitor
            if (!monitor) background = false
            refreshUi()
            onChanged(monitor, background)
        }

        optBg?.setOnClickListener {
            val enabling = !background
            background = enabling
            refreshUi()
            onChanged(monitor, background)
            if (enabling) {
                onBackgroundEnabled?.invoke()
            }
        }
    }

    private fun showRepinShortcutPrompt(
        context: Context,
        activity: Activity?,
        favorite: FavoriteItem
    ) {
        if (activity?.isFinishing == true || activity?.isDestroyed == true) return
        val density = context.resources.displayMetrics.density
        val pad = (22 * density).toInt()
        val gap = (12 * density).toInt()

        val root = android.widget.LinearLayout(context).apply {
            orientation = android.widget.LinearLayout.VERTICAL
            setBackgroundResource(R.drawable.bg_dialog_glass)
            setPadding(pad, pad, pad, pad)
        }
        val titleView = TextView(context).apply {
            text = context.getString(R.string.fav_badge_shortcut_repin_title)
            setTextColor(context.getColor(R.color.mobile_text_primary))
            textSize = 17f
            typeface = android.graphics.Typeface.create("sans-serif-black", android.graphics.Typeface.NORMAL)
        }
        val msgView = TextView(context).apply {
            text = context.getString(R.string.fav_badge_shortcut_repin_message)
            setTextColor(context.getColor(R.color.mobile_text_secondary))
            textSize = 13.5f
            setPadding(0, (8 * density).toInt(), 0, (16 * density).toInt())
        }
        val btnRepin = com.google.android.material.button.MaterialButton(
            context,
            null,
            com.google.android.material.R.attr.materialButtonStyle
        ).apply {
            text = context.getString(R.string.fav_badge_shortcut_repin_btn)
            cornerRadius = (12 * density).toInt()
            insetTop = 0
            insetBottom = 0
            layoutParams = android.widget.LinearLayout.LayoutParams(
                android.widget.LinearLayout.LayoutParams.MATCH_PARENT,
                (48 * density).toInt()
            ).apply { bottomMargin = (6 * density).toInt() }
        }
        val btnCancel = com.google.android.material.button.MaterialButton(
            context,
            null,
            android.R.attr.borderlessButtonStyle
        ).apply {
            text = context.getString(R.string.cancel)
            setTextColor(context.getColor(R.color.mobile_text_secondary))
            insetTop = 0
            insetBottom = 0
            layoutParams = android.widget.LinearLayout.LayoutParams(
                android.widget.LinearLayout.LayoutParams.MATCH_PARENT,
                (44 * density).toInt()
            ).apply { topMargin = (gap / 4) }
        }
        root.addView(titleView)
        root.addView(msgView)
        root.addView(btnRepin)
        root.addView(btnCancel)

        val repinDialog = MaterialAlertDialogBuilder(context, R.style.UFM_Dialog)
            .setView(root)
            .create()
        btnRepin.setOnClickListener {
            repinDialog.dismiss()
            FavoriteHomeScreenManager.pinShortcut(context, favorite)
        }
        btnCancel.setOnClickListener { repinDialog.dismiss() }
        attachAutoDismiss(repinDialog, activity)
        repinDialog.show()
        repinDialog.window?.setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
    }
}
