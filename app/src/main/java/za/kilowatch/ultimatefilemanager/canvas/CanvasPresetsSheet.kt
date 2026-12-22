package za.kilowatch.ultimatefilemanager.canvas

import android.content.Context
import android.view.LayoutInflater
import android.view.View
import android.widget.TextView
import com.google.android.material.bottomsheet.BottomSheetDialog
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.google.android.material.materialswitch.MaterialSwitch
import za.kilowatch.ultimatefilemanager.R

/**
 * Glass bottom sheet for `.ufmcanvas` plaintext preset export/import and Reset to Default Layout.
 * (Scoped strictly to file export/import + reset in v1 per clarifications.md.)
 */
object CanvasPresetsSheet {

    interface Callback {
        fun onExportPreset(includeWallpaper: Boolean)
        fun onImportPreset()
        fun onResetToDefault()
    }

    fun show(context: Context, callback: Callback) {
        val dialog = BottomSheetDialog(context, R.style.UFM_Dialog)
        val root = LayoutInflater.from(context).inflate(R.layout.sheet_canvas_presets, null)
        dialog.setContentView(root)
        dialog.window?.setBackgroundDrawableResource(android.R.color.transparent)

        val switchWallpaper = root.findViewById<MaterialSwitch>(R.id.switchIncludeWallpaper)

        root.findViewById<View>(R.id.btnPresetExport).setOnClickListener {
            dialog.dismiss()
            callback.onExportPreset(switchWallpaper.isChecked)
        }
        root.findViewById<View>(R.id.btnPresetImport).setOnClickListener {
            dialog.dismiss()
            callback.onImportPreset()
        }
        root.findViewById<View>(R.id.btnPresetResetDefault).setOnClickListener {
            dialog.dismiss()
            showResetConfirm(context, callback)
        }

        dialog.show()
    }

    fun showImportPreviewDialog(
        context: Context,
        preview: CanvasPresetCodec.PresetPreviewSummary,
        onApply: () -> Unit
    ) {
        val view = LayoutInflater.from(context).inflate(R.layout.dialog_canvas_preset_preview, null)
        val txtCards = view.findViewById<TextView>(R.id.txtPreviewCards)
        val txtWp = view.findViewById<TextView>(R.id.txtPreviewWallpaper)
        val txtRedacted = view.findViewById<TextView>(R.id.txtPreviewRedacted)

        txtCards.text = context.getString(R.string.canvas_preset_preview_cards, preview.totalCards, preview.missingCount)
        txtWp.text = context.getString(
            if (preview.hasBundledWallpaper) R.string.canvas_preset_preview_wallpaper_yes
            else R.string.canvas_preset_preview_wallpaper_no
        )
        if (preview.redactedCount > 0) {
            txtRedacted.text = context.getString(R.string.canvas_preset_preview_redacted, preview.redactedCount)
            txtRedacted.visibility = View.VISIBLE
        } else {
            txtRedacted.visibility = View.GONE
        }

        val dialog = MaterialAlertDialogBuilder(context, R.style.UFM_Dialog)
            .setView(view)
            .create()
        dialog.window?.setBackgroundDrawableResource(android.R.color.transparent)

        view.findViewById<View>(R.id.btnPreviewCancel).setOnClickListener { dialog.dismiss() }
        view.findViewById<View>(R.id.btnPreviewApply).setOnClickListener {
            dialog.dismiss()
            onApply()
        }
        dialog.show()
    }

    private fun showResetConfirm(context: Context, callback: Callback) {
        val view = LayoutInflater.from(context).inflate(R.layout.dialog_canvas_preset_preview, null)
        view.findViewById<TextView>(R.id.txtPreviewTitle).text = context.getString(R.string.canvas_reset_confirm_title)
        view.findViewById<TextView>(R.id.txtPreviewCards).text = context.getString(R.string.canvas_reset_confirm_msg)
        view.findViewById<View>(R.id.txtPreviewWallpaper).visibility = View.GONE
        view.findViewById<View>(R.id.txtPreviewRedacted).visibility = View.GONE

        val dialog = MaterialAlertDialogBuilder(context, R.style.UFM_Dialog)
            .setView(view)
            .create()
        dialog.window?.setBackgroundDrawableResource(android.R.color.transparent)

        view.findViewById<View>(R.id.btnPreviewCancel).setOnClickListener { dialog.dismiss() }
        val btnConfirm = view.findViewById<com.google.android.material.button.MaterialButton>(R.id.btnPreviewApply)
        btnConfirm.setText(R.string.canvas_reset_default)
        btnConfirm.setOnClickListener {
            dialog.dismiss()
            callback.onResetToDefault()
        }
        dialog.show()
    }
}
