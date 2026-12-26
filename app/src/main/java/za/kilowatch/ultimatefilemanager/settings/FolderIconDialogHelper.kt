package za.kilowatch.ultimatefilemanager.settings

import android.content.Context
import android.content.Intent
import android.content.res.ColorStateList
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.drawable.ColorDrawable
import android.view.LayoutInflater
import android.view.View
import android.widget.ImageView
import android.widget.ProgressBar
import android.widget.TextView
import android.widget.Toast
import androidx.core.content.ContextCompat
import androidx.core.view.ViewCompat
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.lifecycleScope
import com.google.android.material.button.MaterialButton
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import za.kilowatch.ultimatefilemanager.R
import za.kilowatch.ultimatefilemanager.storage.FileBrowserActivity
import za.kilowatch.ultimatefilemanager.storage.StorageBrowserActivity
import za.kilowatch.ultimatefilemanager.util.DeviceUtils
import java.io.File

/**
 * Shared UFMStandard dialog controller for customizing per-folder icons on Mobile and Android TV.
 * Works identically inside Activities and Fragments with zero Activity casts.
 */
object FolderIconDialogHelper {

    fun buildImagePickerIntent(context: Context): Intent {
        return Intent(context, StorageBrowserActivity::class.java).apply {
            putExtra(FileBrowserActivity.EXTRA_PICKER_MODE, true)
            putExtra(
                FileBrowserActivity.EXTRA_PICKER_EXTENSIONS,
                FolderIconUtils.SUPPORTED_EXTENSIONS.joinToString(",")
            )
            putExtra(FileBrowserActivity.EXTRA_PICKER_LOCAL_ONLY, true)
        }
    }

    fun show(
        context: Context,
        lifecycleOwner: LifecycleOwner,
        folderKeys: List<String>,
        folderDisplayLabel: String,
        initialSourcePath: String? = null,
        onLaunchImagePicker: (Intent) -> Unit,
        onApplied: () -> Unit
    ) {
        if (folderKeys.isEmpty()) return

        val isTv = DeviceUtils.isTvDevice(context)
        val layoutRes = if (isTv) R.layout.dialog_folder_icon_tv else R.layout.dialog_folder_icon
        val view = LayoutInflater.from(context).inflate(layoutRes, null)

        val txtSubtitle = view.findViewById<TextView>(R.id.txtSubtitle)
        val imgPreview = view.findViewById<ImageView>(R.id.imgPreview)
        val progressDecode = view.findViewById<ProgressBar>(R.id.progressDecode)
        val btnChooseImage = view.findViewById<MaterialButton>(R.id.btnChooseImage)
        val cardCentered = view.findViewById<View>(R.id.cardModeCentered)
        val cardOverlay = view.findViewById<View>(R.id.cardModeOverlay)
        val cardReplace = view.findViewById<View>(R.id.cardModeReplace)
        val txtError = view.findViewById<TextView>(R.id.txtError)
        val btnApply = view.findViewById<MaterialButton>(R.id.btnApply)
        val btnReset = view.findViewById<MaterialButton>(R.id.btnReset)
        val btnCancel = view.findViewById<MaterialButton>(R.id.btnCancel)

        txtSubtitle.text = if (folderKeys.size == 1) {
            context.getString(R.string.folder_icon_dialog_subtitle_single, folderDisplayLabel)
        } else {
            context.getString(R.string.folder_icon_dialog_subtitle_multi, folderKeys.size)
        }

        val firstExisting = folderKeys.firstNotNullOfOrNull { CustomFolderIconManager.getEntry(context, it) }
        val hasAnyCustom = CustomFolderIconManager.hasAnyCustomIcon(context, folderKeys)
        val allHaveCustom = CustomFolderIconManager.allHaveCustomIcon(context, folderKeys)

        var selectedMode: FolderIconMode = firstExisting?.mode ?: FolderIconMode.CENTERED_CARD
        var pickedBitmap: Bitmap? = null
        var existingBitmap: Bitmap? = firstExisting?.let { CustomFolderIconManager.getCachedStoredBitmap(it) }
        var isBusy = false
        var decodeJob: Job? = null

        btnReset.visibility = if (hasAnyCustom) View.VISIBLE else View.GONE
        if (firstExisting != null || !initialSourcePath.isNullOrBlank()) {
            btnChooseImage.text = context.getString(R.string.folder_icon_change_image)
        }

        val isNetwork = folderKeys.firstOrNull()?.let { FolderIconUtils.isNetworkFolderKey(it) } == true
        val baseFolderTint = if (isTv) {
            DefaultIconColorManager.getTvIconTint(context)
        } else {
            DefaultIconColorManager.getMobileIconTint(context)
        }

        fun setApplyEnabled(enabled: Boolean) {
            btnApply.isEnabled = enabled
            btnApply.alpha = if (enabled) 1f else 0.55f
        }

        fun setActionButtonsEnabled(enabled: Boolean) {
            btnChooseImage.isEnabled = enabled
            btnReset.isEnabled = enabled
            btnCancel.isEnabled = enabled
            cardCentered.isEnabled = enabled
            cardOverlay.isEnabled = enabled
            cardReplace.isEnabled = enabled
        }

        fun updateModeSelectionUi() {
            val centeredSelected = selectedMode == FolderIconMode.CENTERED_CARD
            val overlaySelected = selectedMode == FolderIconMode.OVERLAY_BOTTOM_RIGHT
            val replaceSelected = selectedMode == FolderIconMode.REPLACE

            cardCentered.isSelected = centeredSelected
            cardOverlay.isSelected = overlaySelected
            cardReplace.isSelected = replaceSelected

            val selectedDesc = context.getString(R.string.folder_icon_state_selected)
            val unselectedDesc = context.getString(R.string.folder_icon_state_not_selected)
            ViewCompat.setStateDescription(cardCentered, if (centeredSelected) selectedDesc else unselectedDesc)
            ViewCompat.setStateDescription(cardOverlay, if (overlaySelected) selectedDesc else unselectedDesc)
            ViewCompat.setStateDescription(cardReplace, if (replaceSelected) selectedDesc else unselectedDesc)
        }

        fun updatePreview() {
            val source = pickedBitmap ?: existingBitmap
            if (source != null) {
                val composed = CustomFolderIconManager.composeBitmap(
                    context = context,
                    customBitmap = source,
                    mode = selectedMode,
                    baseFolderTint = baseFolderTint,
                    sizePx = 152,
                    isNetwork = isNetwork
                )
                imgPreview.imageTintList = null
                imgPreview.setImageBitmap(composed)
            } else {
                IconCustomizationManager.applyFolderIcon(
                    context = context,
                    view = imgPreview,
                    isNetwork = isNetwork,
                    defaultTint = baseFolderTint
                )
            }
        }

        fun updateApplyEnabled() {
            setApplyEnabled(!isBusy && ((pickedBitmap != null) || allHaveCustom))
        }

        if (isTv) {
            attachTvModeCardFocusColors(
                context, cardCentered,
                view.findViewById(R.id.imgModeCentered),
                view.findViewById(R.id.txtModeCenteredTitle),
                view.findViewById(R.id.txtModeCenteredDesc)
            )
            attachTvModeCardFocusColors(
                context, cardOverlay,
                view.findViewById(R.id.imgModeOverlay),
                view.findViewById(R.id.txtModeOverlayTitle),
                view.findViewById(R.id.txtModeOverlayDesc)
            )
            attachTvModeCardFocusColors(
                context, cardReplace,
                view.findViewById(R.id.imgModeReplace),
                view.findViewById(R.id.txtModeReplaceTitle),
                view.findViewById(R.id.txtModeReplaceDesc)
            )
        }

        updateModeSelectionUi()
        updatePreview()
        updateApplyEnabled()

        cardCentered.setOnClickListener {
            selectedMode = FolderIconMode.CENTERED_CARD
            updateModeSelectionUi()
            updatePreview()
        }
        cardOverlay.setOnClickListener {
            selectedMode = FolderIconMode.OVERLAY_BOTTOM_RIGHT
            updateModeSelectionUi()
            updatePreview()
        }
        cardReplace.setOnClickListener {
            selectedMode = FolderIconMode.REPLACE
            updateModeSelectionUi()
            updatePreview()
        }

        val dialog = MaterialAlertDialogBuilder(context, R.style.UFM_Dialog)
            .setView(view)
            .create()
        dialog.window?.setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
        dialog.setOnDismissListener {
            decodeJob?.cancel()
            decodeJob = null
        }

        btnChooseImage.setOnClickListener {
            dialog.dismiss()
            onLaunchImagePicker(buildImagePickerIntent(context))
        }

        btnApply.setOnClickListener {
            if (isBusy) return@setOnClickListener
            val bitmap = pickedBitmap
            if (bitmap != null) {
                isBusy = true
                progressDecode.visibility = View.VISIBLE
                setApplyEnabled(false)
                setActionButtonsEnabled(false)
                lifecycleOwner.lifecycleScope.launch {
                    val ok = CustomFolderIconManager.saveAndApply(context, folderKeys, bitmap, selectedMode)
                    if (!dialog.isShowing) return@launch
                    isBusy = false
                    progressDecode.visibility = View.GONE
                    setActionButtonsEnabled(true)
                    if (ok) {
                        Toast.makeText(context, R.string.folder_icon_applied, Toast.LENGTH_SHORT).show()
                        onApplied()
                        dialog.dismiss()
                    } else {
                        txtError.text = context.getString(R.string.folder_icon_error_load_failed)
                        txtError.visibility = View.VISIBLE
                        updateApplyEnabled()
                    }
                }
            } else if (allHaveCustom) {
                CustomFolderIconManager.updateMode(context, folderKeys, selectedMode)
                Toast.makeText(context, R.string.folder_icon_applied, Toast.LENGTH_SHORT).show()
                onApplied()
                dialog.dismiss()
            } else {
                txtError.text = context.getString(R.string.folder_icon_pick_required)
                txtError.visibility = View.VISIBLE
            }
        }

        btnReset.setOnClickListener {
            if (isBusy) return@setOnClickListener
            isBusy = true
            progressDecode.visibility = View.VISIBLE
            setApplyEnabled(false)
            setActionButtonsEnabled(false)
            lifecycleOwner.lifecycleScope.launch {
                CustomFolderIconManager.resetFolders(context, folderKeys)
                if (!dialog.isShowing) return@launch
                isBusy = false
                progressDecode.visibility = View.GONE
                Toast.makeText(context, R.string.folder_icon_reset_done, Toast.LENGTH_SHORT).show()
                onApplied()
                dialog.dismiss()
            }
        }

        btnCancel.setOnClickListener { dialog.dismiss() }

        dialog.show()

        // Asynchronously warm existing stored bitmap preview if it wasn't cached in RAM.
        if (existingBitmap == null && firstExisting != null && initialSourcePath.isNullOrBlank()) {
            val appCtx = context.applicationContext
            lifecycleOwner.lifecycleScope.launch {
                val loaded = withContext(Dispatchers.IO) {
                    CustomFolderIconManager.loadStoredBitmap(appCtx, firstExisting)
                }
                if (!dialog.isShowing || loaded == null || pickedBitmap != null) return@launch
                existingBitmap = loaded
                updatePreview()
            }
        }

        if (!initialSourcePath.isNullOrBlank()) {
            val ext = File(initialSourcePath).extension.lowercase()
            if (!FolderIconUtils.isSupportedExtension(ext)) {
                txtError.text = context.getString(R.string.folder_icon_error_unsupported)
                txtError.visibility = View.VISIBLE
            } else {
                isBusy = true
                progressDecode.visibility = View.VISIBLE
                setApplyEnabled(false)
                decodeJob = lifecycleOwner.lifecycleScope.launch {
                    val decoded = CustomFolderIconManager.decodeSourceBitmap(context, initialSourcePath)
                    if (!dialog.isShowing) return@launch
                    isBusy = false
                    progressDecode.visibility = View.GONE
                    if (decoded != null) {
                        pickedBitmap = decoded
                        txtError.visibility = View.GONE
                        updatePreview()
                    } else {
                        txtError.text = context.getString(R.string.folder_icon_error_load_failed)
                        txtError.visibility = View.VISIBLE
                    }
                    updateApplyEnabled()
                }
            }
        }
    }

    private fun attachTvModeCardFocusColors(
        context: Context,
        card: View,
        icon: ImageView,
        title: TextView,
        desc: TextView
    ) {
        val normalTitle = ContextCompat.getColor(context, R.color.tv_text_primary)
        val normalDesc = ContextCompat.getColor(context, R.color.tv_text_secondary)
        val normalAccent = ColorblindPalette.focusAccent(context)
        val focusText = ColorblindPalette.focusFillText(context)

        icon.imageTintList = ColorStateList.valueOf(normalAccent)

        card.setOnFocusChangeListener { _, hasFocus ->
            if (hasFocus) {
                title.setTextColor(focusText)
                desc.setTextColor(focusText)
                icon.imageTintList = ColorStateList.valueOf(focusText)
            } else {
                title.setTextColor(normalTitle)
                desc.setTextColor(normalDesc)
                icon.imageTintList = ColorStateList.valueOf(normalAccent)
            }
        }
    }
}
