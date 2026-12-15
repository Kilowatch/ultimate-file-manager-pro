package za.kilowatch.ultimatefilemanager.shortcuts

import android.app.Activity
import android.content.Context
import android.graphics.Color
import android.graphics.drawable.ColorDrawable
import android.view.LayoutInflater
import android.view.View
import android.view.WindowManager
import android.widget.ImageView
import android.widget.TextView
import androidx.appcompat.app.AlertDialog
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.google.android.material.textfield.TextInputEditText
import java.util.UUID
import za.kilowatch.ultimatefilemanager.R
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
        onValidationError: ((String) -> Unit)? = null,
        onSaved: (() -> Unit)? = null
    ) {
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
                showOnMainMenu = wantMainMenu
            )

            FavoritesManager.addFavorite(context, favorite)
            onSaved?.invoke()
            dialog.dismiss()

            if (wantDeviceHome) {
                FavoriteHomeScreenManager.pinOrSchedule(context, favorite, activity)
            }
        }

        btnCancel?.setOnClickListener {
            dialog.dismiss()
        }

        if (activity?.isFinishing == true || activity?.isDestroyed == true) return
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
    }

    fun showDestinationPickerDialog(
        context: Context,
        activity: Activity?,
        favorite: FavoriteItem,
        onUpdated: (FavoriteItem) -> Unit
    ) {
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

        btnSave?.setOnClickListener {
            dialog.dismiss()
            if (selectedDest == initialDest) return@setOnClickListener

            val wasPinned = if (isOnTv) favorite.isPinnedTv else favorite.isPinnedMobile
            val wantPinned = selectedDest == FavoriteDestination.DEVICE_HOME || selectedDest == FavoriteDestination.BOTH
            val updated = favorite.withDestination(selectedDest, isOnTv)

            FavoritesManager.updateItem(context, updated)

            if (wasPinned && !wantPinned) {
                if (isOnTv) {
                    FavoriteHomeScreenManager.removeProgram(context, favorite)
                } else {
                    FavoriteHomeScreenManager.disableShortcut(context, favorite)
                }
            } else if (!wasPinned && wantPinned) {
                FavoriteHomeScreenManager.pinOrSchedule(context, updated, activity)
            }

            onUpdated(updated)
        }

        btnCancel?.setOnClickListener {
            dialog.dismiss()
        }

        if (activity?.isFinishing == true || activity?.isDestroyed == true) return
        dialog.show()
        dialog.window?.setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
        if (isOnTv) {
            btnCancel?.requestFocus()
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
}
