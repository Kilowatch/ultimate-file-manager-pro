package za.kilowatch.ultimatefilemanager.ui

import android.app.Dialog
import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.drawable.ColorDrawable
import android.view.Gravity
import android.view.KeyEvent
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.widget.ImageView
import android.widget.TextView
import androidx.core.content.ContextCompat
import androidx.core.widget.ImageViewCompat
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import za.kilowatch.ultimatefilemanager.R
import za.kilowatch.ultimatefilemanager.settings.IconCustomizationManager

/**
 * Reusable frosted-glass slide-over action drawer anchored to the right edge of the Android TV
 * screen. Displays categorized, always-labeled icon + text rows for all secondary selection
 * actions (with full Mobile per-file-type parity).
 */
class TvSelectionActionDrawer(
    private val context: Context,
    private val subtitle: String,
    private val sections: List<TvDrawerSection>,
    private val onDismissReturnFocus: () -> Unit = {}
) {

    private var dialog: Dialog? = null
    private var actionExecuted = false

    val isShowing: Boolean
        get() = dialog?.isShowing == true

    fun show() {
        if (sections.isEmpty()) return
        dismissSilently()

        val rootView = LayoutInflater.from(context).inflate(R.layout.layout_tv_action_drawer, null)
        val txtSubtitle = rootView.findViewById<TextView>(R.id.txtDrawerSubtitle)
        val rvActions = rootView.findViewById<RecyclerView>(R.id.rvDrawerActions)

        txtSubtitle.text = subtitle

        val rows = buildList {
            for (section in sections) {
                if (section.actions.isEmpty()) continue
                add(DrawerRow.Header(categoryTitleRes(section.category)))
                for (act in section.actions) {
                    add(DrawerRow.Action(act))
                }
            }
        }

        val dlg = Dialog(context, R.style.UFM_Dialog)
        dlg.setContentView(rootView)
        dlg.setCancelable(true)
        dlg.setCanceledOnTouchOutside(true)

        dlg.window?.let { win ->
            win.setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
            win.setWindowAnimations(R.style.UFM_TvSideDrawerAnim)
            val widthPx = (420 * context.resources.displayMetrics.density).toInt()
            val params = win.attributes
            params.width = widthPx
            params.height = WindowManager.LayoutParams.MATCH_PARENT
            params.gravity = Gravity.END
            params.dimAmount = 0.55f
            win.attributes = params
            win.addFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND)
        }

        rvActions.layoutManager = LinearLayoutManager(context)
        rvActions.adapter = DrawerAdapter(
            rows = rows,
            onActionClick = { tvAction ->
                actionExecuted = true
                dlg.dismiss()
                tvAction.action()
            },
            onLeftExit = {
                dlg.dismiss()
            }
        )

        dlg.setOnKeyListener { _, keyCode, event ->
            if (event.action == KeyEvent.ACTION_DOWN && keyCode == KeyEvent.KEYCODE_MENU) {
                dlg.dismiss()
                true
            } else {
                false
            }
        }

        dlg.setOnShowListener {
            rvActions.post {
                val firstActionIdx = rows.indexOfFirst { it is DrawerRow.Action }
                if (firstActionIdx >= 0) {
                    rvActions.findViewHolderForAdapterPosition(firstActionIdx)?.itemView?.requestFocus()
                }
            }
        }

        dlg.setOnDismissListener {
            dialog = null
            if (!actionExecuted) {
                onDismissReturnFocus()
            }
        }

        actionExecuted = false
        dialog = dlg
        dlg.show()
    }

    fun dismiss() {
        dialog?.dismiss()
    }

    fun dismissSilently() {
        dialog?.setOnDismissListener(null)
        dialog?.dismiss()
        dialog = null
    }

    private fun categoryTitleRes(category: TvActionCategory): Int = when (category) {
        TvActionCategory.SELECTION_AND_FILE -> R.string.tv_drawer_cat_selection_file
        TvActionCategory.PRIVACY_AND_VAULT -> R.string.tv_drawer_cat_privacy_vault
        TvActionCategory.ARCHIVE_AND_MEDIA -> R.string.tv_drawer_cat_archive_media
        TvActionCategory.TOOLS_AND_UTILITIES -> R.string.tv_drawer_cat_tools_utilities
    }

    private sealed class DrawerRow {
        data class Header(val titleRes: Int) : DrawerRow()
        data class Action(val item: TvSelectionAction) : DrawerRow()
    }

    private class DrawerAdapter(
        private val rows: List<DrawerRow>,
        private val onActionClick: (TvSelectionAction) -> Unit,
        private val onLeftExit: () -> Unit
    ) : RecyclerView.Adapter<RecyclerView.ViewHolder>() {

        companion object {
            private const val TYPE_HEADER = 0
            private const val TYPE_ACTION = 1
        }

        override fun getItemViewType(position: Int): Int = when (rows[position]) {
            is DrawerRow.Header -> TYPE_HEADER
            is DrawerRow.Action -> TYPE_ACTION
        }

        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): RecyclerView.ViewHolder {
            val inflater = LayoutInflater.from(parent.context)
            return if (viewType == TYPE_HEADER) {
                HeaderVH(inflater.inflate(R.layout.item_tv_drawer_category, parent, false))
            } else {
                ActionVH(inflater.inflate(R.layout.item_tv_drawer_action, parent, false))
            }
        }

        override fun onBindViewHolder(holder: RecyclerView.ViewHolder, position: Int) {
            when (val row = rows[position]) {
                is DrawerRow.Header -> {
                    (holder as HeaderVH).txtTitle.setText(row.titleRes)
                }
                is DrawerRow.Action -> {
                    val vh = holder as ActionVH
                    val item = row.item
                    val ctx = vh.itemView.context
                    vh.txtLabel.text = item.label
                    IconCustomizationManager.applyToView(ctx, vh.imgIcon, item.customIconId, item.defaultIconRes)

                    if (item.isDanger) {
                        vh.itemView.setBackgroundResource(R.drawable.selector_tv_button_danger)
                        val white = ColorStateList.valueOf(Color.WHITE)
                        vh.txtLabel.setTextColor(white)
                        ImageViewCompat.setImageTintList(vh.imgIcon, white)
                    } else {
                        vh.itemView.setBackgroundResource(R.drawable.selector_tv_button)
                        val selector = ContextCompat.getColorStateList(ctx, R.color.tv_button_text_selector)
                        vh.txtLabel.setTextColor(selector)
                        ImageViewCompat.setImageTintList(vh.imgIcon, selector)
                    }

                    vh.itemView.setOnClickListener { onActionClick(item) }
                    vh.itemView.setOnKeyListener { _, keyCode, event ->
                        if (event.action == KeyEvent.ACTION_DOWN && keyCode == KeyEvent.KEYCODE_DPAD_LEFT) {
                            onLeftExit()
                            true
                        } else {
                            false
                        }
                    }
                }
            }
        }

        override fun getItemCount(): Int = rows.size

        private class HeaderVH(view: View) : RecyclerView.ViewHolder(view) {
            val txtTitle: TextView = view.findViewById(R.id.txtCategoryTitle)
        }

        private class ActionVH(view: View) : RecyclerView.ViewHolder(view) {
            val imgIcon: ImageView = view.findViewById(R.id.imgActionIcon)
            val txtLabel: TextView = view.findViewById(R.id.txtActionLabel)
        }
    }
}
