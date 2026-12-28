package za.kilowatch.ultimatefilemanager.settings

import android.app.Activity
import android.content.Context
import android.graphics.Color
import android.graphics.drawable.ColorDrawable
import android.text.Editable
import android.text.TextWatcher
import android.view.KeyEvent
import android.view.LayoutInflater
import android.view.View
import android.view.WindowManager
import android.view.inputmethod.EditorInfo
import android.widget.TextView
import androidx.appcompat.app.AlertDialog
import com.google.android.material.button.MaterialButton
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.google.android.material.textfield.TextInputEditText
import com.google.android.material.textfield.TextInputLayout
import za.kilowatch.ultimatefilemanager.R
import za.kilowatch.ultimatefilemanager.indexing.recents.RecentsSettingsManager
import za.kilowatch.ultimatefilemanager.storage.recents.HOME_RECENTS_DEFAULT_COUNT
import za.kilowatch.ultimatefilemanager.storage.recents.HOME_RECENTS_MAX_COUNT
import za.kilowatch.ultimatefilemanager.storage.recents.HOME_RECENTS_MIN_COUNT
import za.kilowatch.ultimatefilemanager.storage.recents.parseHomeRecentsCountInput

/**
 * Shared UFMStandard mobile glass dialog for configuring the maximum number of recent files
 * displayed on the Home Page (1..200, default 5).
 */
object HomeRecentCountDialog {

    fun formatCountSubtitle(context: Context, count: Int): String {
        return if (count == 1) {
            context.getString(R.string.settings_home_recent_count_subtitle_one)
        } else {
            context.getString(R.string.settings_home_recent_count_subtitle_other, count)
        }
    }

    fun show(
        context: Context,
        currentCount: Int,
        onSaved: (Int) -> Unit
    ): AlertDialog? {
        val hostActivity = context as? Activity
        if (hostActivity != null && (hostActivity.isFinishing || hostActivity.isDestroyed)) {
            return null
        }

        val dialogView = LayoutInflater.from(context).inflate(R.layout.dialog_home_recent_count, null)
        val txtDesc = dialogView.findViewById<TextView>(R.id.txtRecentCountDesc)
        val tilCount = dialogView.findViewById<TextInputLayout>(R.id.tilRecentCount)
        val edtCount = dialogView.findViewById<TextInputEditText>(R.id.edtRecentCount)
        val btnSave = dialogView.findViewById<MaterialButton>(R.id.btnSaveRecentCount)
        val btnCancel = dialogView.findViewById<MaterialButton>(R.id.btnCancelRecentCount)

        txtDesc.text = context.getString(
            R.string.settings_home_recent_count_dialog_desc,
            HOME_RECENTS_MIN_COUNT,
            HOME_RECENTS_MAX_COUNT,
            HOME_RECENTS_DEFAULT_COUNT
        )

        val presetViews = listOf(
            dialogView.findViewById<View>(R.id.btnPreset3) to 3,
            dialogView.findViewById<View>(R.id.btnPreset5) to 5,
            dialogView.findViewById<View>(R.id.btnPreset10) to 10,
            dialogView.findViewById<View>(R.id.btnPreset20) to 20
        )

        fun syncPresetSelection(selectedValue: Int?) {
            for ((view, value) in presetViews) {
                view?.isSelected = (selectedValue == value)
            }
        }

        for ((view, value) in presetViews) {
            view?.contentDescription = formatCountSubtitle(context, value)
            view?.setOnClickListener {
                tilCount.error = null
                edtCount.setText(value.toString())
                edtCount.setSelection(edtCount.text?.length ?: 0)
                syncPresetSelection(value)
            }
        }

        edtCount.setText(currentCount.toString())
        edtCount.setSelection(edtCount.text?.length ?: 0)
        syncPresetSelection(currentCount)

        edtCount.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {
                if (tilCount.error != null) tilCount.error = null
                syncPresetSelection(parseHomeRecentsCountInput(s?.toString().orEmpty()))
            }
            override fun afterTextChanged(s: Editable?) {}
        })

        val dialog = MaterialAlertDialogBuilder(context, R.style.UFM_Dialog)
            .setView(dialogView)
            .setCancelable(true)
            .create()

        dialog.window?.apply {
            setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
            @Suppress("DEPRECATION")
            setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE)
        }

        val submitAction = {
            val raw = edtCount.text?.toString().orEmpty()
            val parsed = parseHomeRecentsCountInput(raw)
            if (parsed == null) {
                tilCount.error = context.getString(
                    R.string.settings_home_recent_count_error,
                    HOME_RECENTS_MIN_COUNT,
                    HOME_RECENTS_MAX_COUNT
                )
            } else {
                RecentsSettingsManager.setHomePageCount(context, parsed)
                dialog.dismiss()
                onSaved(parsed)
            }
        }

        btnSave.setOnClickListener { submitAction() }
        btnCancel.setOnClickListener { dialog.dismiss() }
        edtCount.setOnEditorActionListener { _, actionId, event ->
            val isEnterKey = actionId == EditorInfo.IME_NULL &&
                event?.keyCode == KeyEvent.KEYCODE_ENTER &&
                event.action == KeyEvent.ACTION_DOWN
            if (actionId == EditorInfo.IME_ACTION_DONE || isEnterKey) {
                submitAction()
                true
            } else {
                false
            }
        }

        dialog.show()
        return dialog
    }
}
