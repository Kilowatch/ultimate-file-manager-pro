package za.kilowatch.ultimatefilemanager.ui

import android.view.View
import android.view.ViewGroup
import android.widget.ImageView
import android.widget.TextView
import androidx.annotation.IdRes
import za.kilowatch.ultimatefilemanager.R

/**
 * Shared compact TV header layout helper for Twin Window panes.
 *
 * Each Twin Window pane on Android TV is 50% screen width (~479dp). Reducing
 * header padding from 48dp to 12dp, hiding the back divider, and sizing header
 * icons to 36dp ensures every icon in both Pane 1 and Pane 2 fits cleanly with
 * ample title space and never overflows behind Pane 2.
 */
object TvTwinHeaderHelper {

    fun applyCompactHeader(
        rootView: View,
        @IdRes titleId: Int,
        @IdRes subtitleId: Int,
        @IdRes backId: Int,
        @IdRes vararg iconIds: Int
    ) {
        val d = rootView.resources.displayMetrics.density
        val pad12 = (12 * d).toInt()
        val iconSize = (36 * d).toInt()
        val iconPad = (6 * d).toInt()
        val iconMarginEnd = (2 * d).toInt()
        val titleMarginH = (6 * d).toInt()

        rootView.findViewById<View>(R.id.headerLayout)?.setPadding(pad12, 0, pad12, 0)
        rootView.findViewById<View>(R.id.layoutSelectionBar)?.setPadding(pad12, 0, pad12, 0)
        rootView.findViewById<View>(R.id.divider_back)?.visibility = View.GONE

        rootView.findViewById<TextView>(titleId)?.apply {
            textSize = 16f
            (parent as? View)?.let { titleBox ->
                (titleBox.layoutParams as? ViewGroup.MarginLayoutParams)?.apply {
                    marginStart = titleMarginH
                    marginEnd = titleMarginH
                    titleBox.layoutParams = this
                }
            }
        }
        rootView.findViewById<TextView>(subtitleId)?.textSize = 12f

        for (id in iconIds) {
            rootView.findViewById<ImageView>(id)?.apply {
                setPadding(iconPad, iconPad, iconPad, iconPad)
                (layoutParams as? ViewGroup.MarginLayoutParams)?.apply {
                    width = iconSize
                    height = iconSize
                    marginEnd = if (id == backId) 0 else iconMarginEnd
                    layoutParams = this
                }
            }
        }
    }
}
