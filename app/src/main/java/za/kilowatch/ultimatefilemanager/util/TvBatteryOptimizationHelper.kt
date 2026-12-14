package za.kilowatch.ultimatefilemanager.util

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.graphics.drawable.ColorDrawable
import android.net.Uri
import android.os.Build
import android.os.PowerManager
import android.provider.Settings
import android.view.LayoutInflater
import android.view.View
import android.widget.TextView
import com.google.android.material.button.MaterialButton
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import za.kilowatch.ultimatefilemanager.R
import za.kilowatch.ultimatefilemanager.network.PairingManager
import za.kilowatch.ultimatefilemanager.settings.TvBackgroundServerPreferenceManager

/**
 * Checks Android TV battery optimization status and presents a UFMStandard TV guidance
 * dialog with Sony Bravia / Android 14 standby tips and permission-free settings navigation.
 */
object TvBatteryOptimizationHelper {

    fun isIgnoringBatteryOptimizations(context: Context): Boolean {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.M) return true
        val pm = context.getSystemService(Context.POWER_SERVICE) as? PowerManager ?: return true
        return try {
            pm.isIgnoringBatteryOptimizations(context.packageName)
        } catch (_: Exception) {
            true
        }
    }

    fun shouldShowPrompt(context: Context): Boolean {
        if (!DeviceUtils.isTvDevice(context)) return false
        if (!TvBackgroundServerPreferenceManager.isEnabled(context)) return false
        if (TvBackgroundServerPreferenceManager.isBatteryPromptDismissed(context)) return false
        if (!PairingManager.getInstance(context).hasPairedDevices()) return false
        return !isIgnoringBatteryOptimizations(context)
    }

    fun showGuidanceDialog(activity: Activity, fromSettings: Boolean = false) {
        if (activity.isFinishing || activity.isDestroyed) return

        val dialogView = LayoutInflater.from(activity).inflate(R.layout.dialog_tv_battery_guidance_tv, null)
        val txtSubtitle = dialogView.findViewById<TextView>(R.id.txtSubtitle)
        val btnDontAsk = dialogView.findViewById<MaterialButton>(R.id.btnDontAskAgain)
        val btnLater = dialogView.findViewById<MaterialButton>(R.id.btnLater)
        val btnDisableOpt = dialogView.findViewById<MaterialButton>(R.id.btnDisableOptimization)

        if (isIgnoringBatteryOptimizations(activity)) {
            txtSubtitle.text = activity.getString(R.string.settings_tv_battery_guidance_exempt)
            if (fromSettings) {
                btnDisableOpt.text = activity.getString(R.string.tv_battery_guidance_btn_open_settings)
            }
        }
        if (fromSettings) {
            btnDontAsk.visibility = View.GONE
        }

        val dialog = MaterialAlertDialogBuilder(activity, R.style.UFM_Dialog)
            .setView(dialogView)
            .create()

        btnDontAsk.setOnClickListener {
            TvBackgroundServerPreferenceManager.setBatteryPromptDismissed(activity, true)
            dialog.dismiss()
        }
        btnLater.setOnClickListener {
            dialog.dismiss()
        }
        btnDisableOpt.setOnClickListener {
            dialog.dismiss()
            openBatterySettings(activity)
        }

        dialog.show()
        dialog.window?.setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
        btnDisableOpt.post { btnDisableOpt.requestFocus() }
    }

    fun openBatterySettings(context: Context) {
        val candidates = listOf(
            Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS),
            Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS).apply {
                data = Uri.fromParts("package", context.packageName, null)
            }
        )
        for (intent in candidates) {
            try {
                if (context !is Activity) {
                    intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                }
                context.startActivity(intent)
                return
            } catch (_: Exception) {
                // Try next fallback intent
            }
        }
    }
}
