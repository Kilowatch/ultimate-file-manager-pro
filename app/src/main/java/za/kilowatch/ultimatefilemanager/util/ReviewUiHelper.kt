package za.kilowatch.ultimatefilemanager.util

import android.app.Activity
import android.graphics.Color
import android.graphics.drawable.ColorDrawable
import android.util.Log
import android.view.LayoutInflater
import android.view.View
import android.widget.TextView
import androidx.fragment.app.FragmentActivity
import com.google.android.material.button.MaterialButton
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import za.kilowatch.ultimatefilemanager.BuildConfig
import za.kilowatch.ultimatefilemanager.R
import za.kilowatch.ultimatefilemanager.settings.ColorblindPalette
import za.kilowatch.ultimatefilemanager.billing.SupporterLoyaltyActivity

/**
 * Handles the visual presentation of the "Rate Us" popup for both Mobile and TV.
 */
object ReviewUiHelper {

    private const val TAG = "GoRoRating"

    /**
     * Shows a premium, theme-reactive review popup.
     */
    fun showReviewPopup(activity: Activity) {
        if (activity.isFinishing || activity.isDestroyed) return
        if (activity is androidx.lifecycle.LifecycleOwner &&
            !activity.lifecycle.currentState.isAtLeast(androidx.lifecycle.Lifecycle.State.STARTED)) {
            return
        }
        val isTv = DeviceUtils.isTvDevice(activity)
        
        val builder = MaterialAlertDialogBuilder(activity, R.style.UFM_Dialog)
        val inflater = LayoutInflater.from(activity)
        val view = if (isTv) {
            inflater.inflate(R.layout.dialog_review_premium_tv, null)
        } else {
            inflater.inflate(R.layout.dialog_review_premium, null)
        }

        builder.setView(view)
        val dialog = builder.create()
        dialog.setCanceledOnTouchOutside(false)
        dialog.setCancelable(false)

        val btnRate = view.findViewById<MaterialButton>(R.id.btnRate)
        
        // Dynamically set button text based on store
        if (BuildConfig.IS_FOSS) {
            btnRate.text = activity.getString(R.string.rate_us_button_fdroid)
        } else if (DeviceUtils.isAmazonDevice(activity)) {
            btnRate.text = activity.getString(R.string.rate_us_button_amazon)
        } else {
            btnRate.text = activity.getString(R.string.rate_us_button_play)
        }

        val btnTipLink = view.findViewById<View>(R.id.btnTipLink)
        val btnMaybeLater = view.findViewById<MaterialButton>(R.id.btnMaybeLater)
        val btnNoThanks = view.findViewById<MaterialButton>(R.id.btnNoThanks)

        Log.d(TAG, "showReviewPopup: displaying dialog (isTv=$isTv)")

        btnRate.setOnClickListener {
            Log.d(TAG, "Dialog: Tapped 'Rate the App'")
            if (BuildConfig.IS_FOSS && !BuildConfig.FDROID_RATING_ENABLED) {
                android.widget.Toast.makeText(activity, R.string.rating_unavailable_fdroid_msg, android.widget.Toast.LENGTH_LONG).show()
            } else if (DeviceUtils.isAmazonDevice(activity) && !BuildConfig.AMAZON_RATING_ENABLED) {
                android.widget.Toast.makeText(activity, R.string.rating_unavailable_amazon_msg, android.widget.Toast.LENGTH_LONG).show()
            } else {
                ReviewPrefs.onRateUsTapped(activity)
                ReviewHelper.launchInAppReview(activity)
            }
            dialog.dismiss()
        }

        btnTipLink.setOnClickListener {
            Log.d(TAG, "Dialog: Tapped 'Tip Jar Link'")
            if (DeviceUtils.isAmazonDevice(activity) && !BuildConfig.AMAZON_IAP_ENABLED) {
                android.widget.Toast.makeText(activity, R.string.billing_unavailable_amazon_coming_soon, android.widget.Toast.LENGTH_LONG).show()
            } else {
                ReviewPrefs.onNoThanks(activity)
                activity.startActivity(android.content.Intent(activity, SupporterLoyaltyActivity::class.java))
            }
            dialog.dismiss()
        }

        btnMaybeLater.setOnClickListener {
            Log.d(TAG, "Dialog: Tapped 'Maybe Later'")
            ReviewPrefs.onMaybeLater(activity)
            dialog.dismiss()
        }

        btnNoThanks.setOnClickListener {
            Log.d(TAG, "Dialog: Tapped 'No Thanks'")
            ReviewPrefs.onNoThanks(activity)
            dialog.dismiss()
        }

        // TV-specific focus management
        if (isTv) {
            btnRate.requestFocus()
            
            val defaultColor = activity.getColor(R.color.tv_button_bg_tint)
            val focusColor = ColorblindPalette.focusFill(activity)
            val defaultTextColor = activity.getColor(R.color.tv_text_primary)
            val tipDefaultTextColor = activity.getColor(R.color.tile_tip_jar_accent)
            val focusTextColor = ColorblindPalette.focusFillText(activity)

            listOf(btnRate, btnMaybeLater, btnNoThanks, btnTipLink).forEach { btn ->
                btn.setOnFocusChangeListener { _, hasFocus ->
                    if (btn is MaterialButton) {
                        if (hasFocus) {
                            btn.setBackgroundColor(focusColor)
                            btn.setTextColor(focusTextColor)
                        } else {
                            btn.setBackgroundColor(defaultColor)
                            btn.setTextColor(defaultTextColor)
                        }
                    } else if (btn is TextView) {
                        if (hasFocus) {
                            btn.setTextColor(focusTextColor)
                        } else {
                            btn.setTextColor(tipDefaultTextColor)
                        }
                    }
                }
            }
        }

        try {
            dialog.show()
            dialog.window?.setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
        } catch (e: Exception) {
            Log.w(TAG, "showReviewPopup: Failed to show dialog: ${e.message}")
        }
    }
}
