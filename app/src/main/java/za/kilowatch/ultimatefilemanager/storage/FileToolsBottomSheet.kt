package za.kilowatch.ultimatefilemanager.storage

import android.os.Build
import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.widget.ImageView
import android.widget.TextView
import androidx.interpolator.view.animation.FastOutSlowInInterpolator
import androidx.recyclerview.widget.RecyclerView
import com.google.android.material.bottomsheet.BottomSheetBehavior
import com.google.android.material.bottomsheet.BottomSheetDialog
import com.google.android.material.bottomsheet.BottomSheetDialogFragment
import za.kilowatch.ultimatefilemanager.R
import za.kilowatch.ultimatefilemanager.settings.IconCustomizationManager
import za.kilowatch.ultimatefilemanager.settings.ThemeHelper
import za.kilowatch.ultimatefilemanager.ui.LiquidGlassLensOverlay

class FileToolsBottomSheet : BottomSheetDialogFragment() {

    data class ActionItem(
        val id: String,
        val label: String,
        val defaultIconRes: Int,
        val customIconId: String,
        val action: () -> Unit
    )

    private var actions: List<ActionItem> = emptyList()
    private var titleText: String? = null
    private var subtitleText: String? = null

    fun setActions(actions: List<ActionItem>) {
        this.actions = actions
    }

    fun setTitleAndSubtitle(title: String?, subtitle: String?) {
        this.titleText = title
        this.subtitleText = subtitle
    }

    companion object {
        const val TAG = "FileToolsBottomSheet"
        
        fun newInstance(
            actions: List<ActionItem>,
            title: String? = null,
            subtitle: String? = null
        ): FileToolsBottomSheet {
            return FileToolsBottomSheet().apply {
                setActions(actions)
                setTitleAndSubtitle(title, subtitle)
            }
        }
    }

    override fun onCreateDialog(savedInstanceState: Bundle?): android.app.Dialog {
        val dialog = super.onCreateDialog(savedInstanceState) as BottomSheetDialog
        dialog.setOnShowListener {
            val bottomSheet = dialog.findViewById<View>(com.google.android.material.R.id.design_bottom_sheet)
            if (bottomSheet != null) {
                val behavior = BottomSheetBehavior.from(bottomSheet)
                behavior.state = BottomSheetBehavior.STATE_EXPANDED
                behavior.skipCollapsed = true
            }
            val ctx = context
            val shouldBlur = if (ctx != null && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                when (za.kilowatch.ultimatefilemanager.settings.UiStylePrefs.getEffectiveStyle(ctx)) {
                    za.kilowatch.ultimatefilemanager.settings.UiStylePreset.MATERIAL_DESIGN -> false
                    za.kilowatch.ultimatefilemanager.settings.UiStylePreset.GLASSMORPHISM ->
                        za.kilowatch.ultimatefilemanager.settings.UiStylePrefs.isGlassBlurAllowed(ctx)
                    za.kilowatch.ultimatefilemanager.settings.UiStylePreset.DEFAULT ->
                        QuickAccessManager.isEffectsEnabled(ctx)
                }
            } else {
                false
            }
            if (shouldBlur) {
                try {
                    dialog.window?.let { win ->
                        win.addFlags(WindowManager.LayoutParams.FLAG_BLUR_BEHIND)
                        win.attributes = win.attributes.apply { blurBehindRadius = 36 }
                        win.setBackgroundBlurRadius(32)
                    }
                } catch (_: Exception) {
                    // Gracefully skip on devices where window blur is disabled
                }
            }
        }
        return dialog
    }

    override fun onCreateView(
        inflater: LayoutInflater,
        container: ViewGroup?,
        savedInstanceState: Bundle?
    ): View? {
        return inflater.inflate(R.layout.dialog_file_tools, container, false)
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        
        val txtTitle = view.findViewById<TextView>(R.id.txtTitle)
        val txtSubtitle = view.findViewById<TextView>(R.id.txtSubtitle)
        
        if (titleText != null) {
            txtTitle.text = titleText
            txtTitle.visibility = View.VISIBLE
        }
        
        if (subtitleText != null) {
            txtSubtitle.text = subtitleText
            txtSubtitle.visibility = View.VISIBLE
        }
        
        val ctx = requireContext()
        val effects = when (za.kilowatch.ultimatefilemanager.settings.UiStylePrefs.getEffectiveStyle(ctx)) {
            za.kilowatch.ultimatefilemanager.settings.UiStylePreset.MATERIAL_DESIGN -> false
            za.kilowatch.ultimatefilemanager.settings.UiStylePreset.GLASSMORPHISM -> true
            za.kilowatch.ultimatefilemanager.settings.UiStylePreset.DEFAULT -> QuickAccessManager.isEffectsEnabled(ctx)
        }
        val animations = QuickAccessManager.areAnimationsActive(ctx)
        val isLight = ThemeHelper.isLightTheme(ctx)

        val rvTools = view.findViewById<RecyclerView>(R.id.rvTools)
        rvTools.layoutManager = androidx.recyclerview.widget.GridLayoutManager(ctx, 4)
        rvTools.adapter = ToolsAdapter(actions, animations) {
            dismiss()
        }

        val lensTools = view.findViewById<LiquidGlassLensOverlay>(R.id.lensTools)
        if (effects) {
            lensTools?.apply {
                isLightTheme = isLight
                lensEnabled = true
                animationsEnabled = animations
                attachToGridRecycler(rvTools)
            }
        }
    }

    override fun onDestroyView() {
        view?.findViewById<LiquidGlassLensOverlay>(R.id.lensTools)?.detach()
        super.onDestroyView()
    }

    private class ToolsAdapter(
        private val items: List<ActionItem>,
        private val animationsEnabled: Boolean,
        private val onItemClick: () -> Unit
    ) : RecyclerView.Adapter<ToolsAdapter.ViewHolder>() {

        private val animatedPositions = HashSet<Int>()

        class ViewHolder(view: View) : RecyclerView.ViewHolder(view) {
            val imgIcon: ImageView = view.findViewById(R.id.imgIcon)
            val txtLabel: TextView = view.findViewById(R.id.txtLabel)
        }

        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): ViewHolder {
            val view = LayoutInflater.from(parent.context)
                .inflate(R.layout.item_file_tool, parent, false)
            return ViewHolder(view)
        }

        override fun onBindViewHolder(holder: ViewHolder, position: Int) {
            val item = items[position]
            holder.txtLabel.text = item.label
            
            holder.itemView.scaleX = 1f
            holder.itemView.scaleY = 1f
            if (animationsEnabled && animatedPositions.add(position)) {
                val density = holder.itemView.resources.displayMetrics.density
                holder.itemView.alpha = 0f
                holder.itemView.translationY = 12f * density
                holder.itemView.scaleX = 0.88f
                holder.itemView.scaleY = 0.88f
                holder.itemView.animate()
                    .alpha(1f)
                    .translationY(0f)
                    .scaleX(1f)
                    .scaleY(1f)
                    .setStartDelay((position * 14L).coerceAtMost(160L))
                    .setDuration(220L)
                    .setInterpolator(FastOutSlowInInterpolator())
                    .start()
            } else {
                holder.itemView.alpha = 1f
                holder.itemView.translationY = 0f
            }

            // Apply customization / default icon
            IconCustomizationManager.applyToView(
                holder.itemView.context,
                holder.imgIcon,
                item.customIconId,
                item.defaultIconRes
            )
            
            holder.itemView.setOnClickListener {
                item.action()
                onItemClick()
            }
        }

        override fun getItemCount() = items.size
    }
}
