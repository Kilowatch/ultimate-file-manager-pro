package za.kilowatch.ultimatefilemanager.viewer.dialogs

import android.app.Dialog
import android.content.Context
import android.content.DialogInterface
import android.graphics.Color
import android.graphics.drawable.ColorDrawable
import android.os.Bundle
import android.view.Gravity
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.SeekBar
import android.widget.TextView
import androidx.core.content.ContextCompat
import androidx.fragment.app.DialogFragment
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.google.android.material.bottomsheet.BottomSheetBehavior
import com.google.android.material.bottomsheet.BottomSheetDialog
import com.google.android.material.button.MaterialButton
import za.kilowatch.ultimatefilemanager.R
import za.kilowatch.ultimatefilemanager.util.DeviceUtils

/**
 * Base adaptive `UFMStandard` DialogFragment for all in-player panels:
 * - Mobile: Glass BottomSheet (`bg_bottom_sheet_glass`, expanded, drag handle)
 * - Android TV: Centered Glass Dialog (`bg_dialog_glass`, 680dp max width,
 *   3-state yellow focus / selected-checked accent / bright white unfocused controls,
 *   D-pad `-`/`+` steppers instead of touch-only sliders)
 */
abstract class BasePlayerPanelDialog : DialogFragment() {

    var onDismissCallback: (() -> Unit)? = null

    private var recyclerViewRef: RecyclerView? = null

    protected val isTv: Boolean
        get() = DeviceUtils.isTvDevice(requireContext())

    abstract fun panelTitle(): String
    open fun panelSubtitle(): String? = null
    protected open fun useRecyclerViewBody(): Boolean = false
    protected open fun buildPinnedHeader(headerContainer: LinearLayout) {}
    protected fun getRecyclerView(): RecyclerView? = recyclerViewRef
    abstract fun buildContent(container: LinearLayout, footer: LinearLayout)

    override fun onCreateDialog(savedInstanceState: Bundle?): Dialog {
        return if (isTv) {
            super.onCreateDialog(savedInstanceState)
        } else {
            BottomSheetDialog(requireContext(), R.style.UFM_Dialog).apply {
                setOnShowListener {
                    val sheet = findViewById<FrameLayout>(com.google.android.material.R.id.design_bottom_sheet)
                    sheet?.setBackgroundColor(Color.TRANSPARENT)
                    sheet?.let {
                        val behavior = BottomSheetBehavior.from(it)
                        behavior.state = BottomSheetBehavior.STATE_EXPANDED
                        behavior.skipCollapsed = true
                    }
                }
            }
        }
    }

    override fun onCreateView(
        inflater: LayoutInflater,
        container: ViewGroup?,
        savedInstanceState: Bundle?
    ): View {
        if (savedInstanceState != null) {
            // Dismiss transient player overlay dialogs cleanly on process/config recreation
            dismissAllowingStateLoss()
            return View(requireContext())
        }
        val layoutRes = if (isTv) R.layout.dialog_player_panel_tv else R.layout.dialog_player_panel
        val root = inflater.inflate(layoutRes, container, false)
        root.findViewById<TextView>(R.id.txtPanelTitle).text = panelTitle()
        val sub = panelSubtitle()
        val txtSub = root.findViewById<TextView>(R.id.txtPanelSubtitle)
        if (!sub.isNullOrBlank()) {
            txtSub.text = sub
            txtSub.visibility = View.VISIBLE
        }
        root.findViewById<View>(R.id.btnPanelClose).setOnClickListener { dismiss() }

        val pinnedHeader = root.findViewById<LinearLayout>(R.id.panelPinnedHeaderContainer)
        if (pinnedHeader != null) {
            buildPinnedHeader(pinnedHeader)
            if (pinnedHeader.childCount > 0) {
                pinnedHeader.visibility = View.VISIBLE
            }
        }

        val scrollView = root.findViewById<View>(R.id.panelScrollView)
        val content = root.findViewById<LinearLayout>(R.id.panelContentContainer)
        val recycler = root.findViewById<RecyclerView>(R.id.panelRecyclerView)
        recyclerViewRef = recycler
        if (useRecyclerViewBody() && recycler != null) {
            scrollView?.visibility = View.GONE
            recycler.visibility = View.VISIBLE
            recycler.layoutManager = LinearLayoutManager(requireContext())
        }

        val footer = root.findViewById<LinearLayout>(R.id.panelFooterContainer)
        buildContent(content, footer)
        if (footer.childCount > 0) {
            footer.visibility = View.VISIBLE
        }

        if (isTv) {
            root.post {
                val primaryBody: View = if (useRecyclerViewBody() && recycler != null) recycler else content
                val firstFocusable = findFirstFocusable(primaryBody)
                    ?: pinnedHeader?.let { findFirstFocusable(it) }
                    ?: findFirstFocusable(footer)
                    ?: root.findViewById(R.id.btnPanelClose)
                firstFocusable?.requestFocus()
            }
        }
        return root
    }

    override fun onStart() {
        super.onStart()
        val window = dialog?.window ?: return
        window.setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
        val dm = resources.displayMetrics
        if (isTv) {
            val widthPx = (680 * dm.density).toInt().coerceAtMost(dm.widthPixels - (32 * dm.density).toInt())
            val maxHeightPx = (dm.heightPixels * 0.84f).toInt()
            window.setLayout(widthPx, ViewGroup.LayoutParams.WRAP_CONTENT)
            window.setGravity(Gravity.CENTER)
            view?.layoutParams = view?.layoutParams?.apply {
                height = ViewGroup.LayoutParams.WRAP_CONTENT
            }
            val bodyView = if (useRecyclerViewBody()) {
                view?.findViewById<View>(R.id.panelRecyclerView)
            } else {
                view?.findViewById<View>(R.id.panelScrollView)
            }
            bodyView?.let { bv ->
                val reservedDp = if ((view?.findViewById<View>(R.id.panelPinnedHeaderContainer)?.visibility ?: View.GONE) == View.VISIBLE) {
                    210
                } else {
                    140
                }
                val capPx = (maxHeightPx - (reservedDp * dm.density).toInt()).coerceAtLeast((180 * dm.density).toInt())
                (bv.layoutParams as? LinearLayout.LayoutParams)?.let { lp ->
                    lp.height = ViewGroup.LayoutParams.WRAP_CONTENT
                    lp.weight = 0f
                    bv.layoutParams = lp
                }
                bv.post {
                    if (bv.height > capPx) {
                        (bv.layoutParams as? LinearLayout.LayoutParams)?.let { lp ->
                            lp.height = capPx
                            bv.layoutParams = lp
                        }
                    }
                }
            }
        } else {
            window.setLayout(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
            window.setGravity(Gravity.BOTTOM)
            if (useRecyclerViewBody()) {
                view?.findViewById<View>(R.id.panelRecyclerView)?.let { rv ->
                    val capPx = (dm.heightPixels * 0.48f).toInt()
                    rv.post {
                        if (rv.height > capPx) {
                            (rv.layoutParams as? LinearLayout.LayoutParams)?.let { lp ->
                                lp.height = capPx
                                lp.weight = 0f
                                rv.layoutParams = lp
                            }
                        }
                    }
                }
            }
        }
    }

    override fun onDestroyView() {
        recyclerViewRef?.adapter = null
        recyclerViewRef = null
        super.onDestroyView()
    }

    override fun onDismiss(dialog: DialogInterface) {
        super.onDismiss(dialog)
        onDismissCallback?.invoke()
    }

    private fun findFirstFocusable(view: View): View? {
        if (view !is RecyclerView && view.visibility == View.VISIBLE && view.isFocusable) return view
        if (view is ViewGroup) {
            for (i in 0 until view.childCount) {
                val found = findFirstFocusable(view.getChildAt(i))
                if (found != null) return found
            }
        }
        return null
    }

    // ── UFMStandard UI Factory Helpers (Mobile & Android TV) ────────────

    protected fun dp(value: Int): Int = (value * resources.displayMetrics.density).toInt()

    protected fun addSectionHeader(container: LinearLayout, title: String) {
        val tv = TextView(requireContext()).apply {
            text = title
            textSize = if (isTv) 14f else 12f
            setTextColor(
                ContextCompat.getColor(
                    context,
                    if (isTv) R.color.tv_text_secondary else R.color.mobile_text_secondary
                )
            )
            setPadding(0, dp(10), 0, dp(6))
            isAllCaps = true
        }
        container.addView(tv)
    }

    protected fun addActionRow(
        container: LinearLayout,
        title: String,
        subtitle: String? = null,
        selected: Boolean = false,
        enabled: Boolean = true,
        onClick: () -> Unit
    ): View {
        val ctx = requireContext()
        val btn = createStyledButton(
            ctx = ctx,
            label = if (subtitle.isNullOrBlank()) title else "$title  •  $subtitle",
            selected = selected,
            isPrimary = false
        ).apply {
            isEnabled = enabled
            isFocusable = enabled
            alpha = if (enabled) 1.0f else 0.45f
            gravity = Gravity.START or Gravity.CENTER_VERTICAL
            textAlignment = View.TEXT_ALIGNMENT_VIEW_START
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                dp(if (isTv) 48 else 46)
            ).apply { bottomMargin = dp(8) }
            setOnClickListener { onClick() }
        }
        container.addView(btn)
        return btn
    }

    protected fun addChipRow(
        container: LinearLayout,
        options: List<Pair<String, Boolean>>,
        onSelect: (Int) -> Unit
    ): List<MaterialButton> {
        val ctx = requireContext()
        val scroll = HorizontalScrollView(ctx).apply {
            isHorizontalScrollBarEnabled = false
            isFocusable = false
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = dp(8) }
        }
        val row = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val buttons = ArrayList<MaterialButton>()
        options.forEachIndexed { idx, (label, isSelected) ->
            val chip = createStyledButton(ctx, label, selected = isSelected, isPrimary = false).apply {
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                    dp(if (isTv) 44 else 40)
                ).apply { marginEnd = dp(8) }
                setPadding(dp(14), 0, dp(14), 0)
                setOnClickListener { onSelect(idx) }
            }
            buttons.add(chip)
            row.addView(chip)
        }
        scroll.addView(row)
        container.addView(scroll)
        return buttons
    }

    /**
     * Adaptive numeric control: SeekBar on Mobile, D-pad `-` / `+` stepper row on Android TV.
     */
    protected fun addSliderOrStepper(
        container: LinearLayout,
        label: String,
        min: Int,
        max: Int,
        step: Int,
        initialValue: Int,
        valueFormatter: (Int) -> String = { it.toString() },
        onChanged: (Int) -> Unit
    ): (Int) -> Unit {
        val ctx = requireContext()
        var current = initialValue.coerceIn(min, max)

        val wrapper = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = dp(10) }
        }

        val headerRow = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val txtLabel = TextView(ctx).apply {
            text = label
            textSize = if (isTv) 15f else 14f
            setTextColor(
                ContextCompat.getColor(
                    ctx,
                    if (isTv) R.color.tv_text_primary else R.color.mobile_text_primary
                )
            )
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        }
        val txtValue = TextView(ctx).apply {
            text = valueFormatter(current)
            textSize = if (isTv) 15f else 14f
            setTextColor(Color.parseColor("#FBBF24"))
        }
        headerRow.addView(txtLabel)
        headerRow.addView(txtValue)
        wrapper.addView(headerRow)

        if (isTv) {
            val stepperRow = LinearLayout(ctx).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply { topMargin = dp(6) }
            }
            val btnMinus = createStyledButton(ctx, "−", selected = false, isPrimary = false).apply {
                contentDescription = "$label −"
                layoutParams = LinearLayout.LayoutParams(dp(64), dp(42)).apply { marginEnd = dp(10) }
                setOnClickListener {
                    current = (current - step).coerceIn(min, max)
                    txtValue.text = valueFormatter(current)
                    onChanged(current)
                }
            }
            val btnPlus = createStyledButton(ctx, "+", selected = false, isPrimary = false).apply {
                contentDescription = "$label +"
                layoutParams = LinearLayout.LayoutParams(dp(64), dp(42))
                setOnClickListener {
                    current = (current + step).coerceIn(min, max)
                    txtValue.text = valueFormatter(current)
                    onChanged(current)
                }
            }
            stepperRow.addView(btnMinus)
            stepperRow.addView(btnPlus)
            wrapper.addView(stepperRow)
            container.addView(wrapper)
            return { newVal ->
                current = newVal.coerceIn(min, max)
                txtValue.text = valueFormatter(current)
            }
        } else {
            val seek = SeekBar(ctx).apply {
                this.max = ((max - min) / step).coerceAtLeast(1)
                progress = ((current - min) / step).coerceIn(0, this.max)
                setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                    override fun onProgressChanged(sb: SeekBar?, p: Int, fromUser: Boolean) {
                        if (!fromUser) return
                        current = (min + p * step).coerceIn(min, max)
                        txtValue.text = valueFormatter(current)
                        onChanged(current)
                    }
                    override fun onStartTrackingTouch(sb: SeekBar?) {}
                    override fun onStopTrackingTouch(sb: SeekBar?) {}
                })
            }
            wrapper.addView(seek)
            container.addView(wrapper)
            return { newVal ->
                current = newVal.coerceIn(min, max)
                txtValue.text = valueFormatter(current)
                seek.progress = ((current - min) / step).coerceIn(0, seek.max)
            }
        }
    }

    protected fun createStyledButton(
        ctx: Context,
        label: String,
        selected: Boolean,
        isPrimary: Boolean
    ): MaterialButton {
        return MaterialButton(ctx).apply {
            text = label
            isAllCaps = false
            isFocusable = true
            isSelected = selected
            if (isTv) {
                backgroundTintList = null
                setBackgroundResource(
                    if (isPrimary) R.drawable.selector_tv_button_yellow else R.drawable.selector_tv_button
                )
                setTextColor(ContextCompat.getColorStateList(ctx, R.color.tv_button_text_selector))
            } else {
                backgroundTintList = null
                val sld = android.graphics.drawable.StateListDrawable().apply {
                    addState(
                        intArrayOf(android.R.attr.state_selected),
                        ContextCompat.getDrawable(ctx, R.drawable.bg_chip_selected)
                    )
                    addState(
                        intArrayOf(),
                        ContextCompat.getDrawable(ctx, R.drawable.bg_reindex_option_card)
                    )
                }
                background = sld
                setTextColor(
                    android.content.res.ColorStateList(
                        arrayOf(intArrayOf(android.R.attr.state_selected), intArrayOf()),
                        intArrayOf(
                            ContextCompat.getColor(ctx, R.color.white),
                            ContextCompat.getColor(ctx, R.color.mobile_text_primary)
                        )
                    )
                )
            }
        }
    }
}
