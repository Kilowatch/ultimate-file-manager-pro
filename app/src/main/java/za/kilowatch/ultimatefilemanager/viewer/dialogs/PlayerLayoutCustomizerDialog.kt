package za.kilowatch.ultimatefilemanager.viewer.dialogs

import android.content.res.ColorStateList
import android.os.Build
import android.view.Gravity
import android.view.View
import android.widget.HorizontalScrollView
import android.widget.ImageView
import android.widget.LinearLayout
import androidx.core.content.ContextCompat
import androidx.core.widget.ImageViewCompat
import androidx.recyclerview.widget.ItemTouchHelper
import androidx.recyclerview.widget.RecyclerView
import za.kilowatch.ultimatefilemanager.R
import za.kilowatch.ultimatefilemanager.viewer.tools.PlayerActionCatalog
import za.kilowatch.ultimatefilemanager.viewer.tools.PlayerButtonConfig
import za.kilowatch.ultimatefilemanager.viewer.tools.PlayerButtonSlot

/**
 * Customizable & reorderable player controls dialog supporting separate profiles
 * for Mobile Portrait, Mobile Landscape, and Android TV.
 * Features a pinned live layout preview bar, touch drag-and-drop on Mobile,
 * and D-pad reorder mode on Android TV.
 */
class PlayerLayoutCustomizerDialog : BasePlayerPanelDialog() {

    var initialProfile: String = PlayerButtonConfig.PROFILE_PORTRAIT
    var onLayoutChanged: ((String) -> Unit)? = null

    private var activeProfile: String = PlayerButtonConfig.PROFILE_PORTRAIT
    private var slots: List<PlayerButtonSlot> = emptyList()
    private var previewStrip: LinearLayout? = null
    private var slotAdapter: PlayerLayoutSlotAdapter? = null
    private var itemTouchHelper: ItemTouchHelper? = null

    override fun panelTitle(): String = getString(R.string.player_action_customize_controls)

    override fun useRecyclerViewBody(): Boolean = true

    override fun buildPinnedHeader(headerContainer: LinearLayout) {
        activeProfile = if (isTv) PlayerButtonConfig.PROFILE_TV else initialProfile

        if (!isTv) {
            addSectionHeader(headerContainer, getString(R.string.player_layout_profile))
            val profiles = listOf(
                PlayerButtonConfig.PROFILE_PORTRAIT to getString(R.string.player_layout_portrait),
                PlayerButtonConfig.PROFILE_LANDSCAPE to getString(R.string.player_layout_landscape)
            )
            val chips = addChipRow(headerContainer, profiles.map { it.second to (it.first == activeProfile) }) {}
            chips.forEachIndexed { idx, btn ->
                btn.setOnClickListener {
                    val selectedProfile = profiles[idx].first
                    if (activeProfile == selectedProfile) return@setOnClickListener
                    activeProfile = selectedProfile
                    chips.forEachIndexed { j, b -> b.isSelected = (j == idx) }
                    loadAndRender()
                }
            }
        }

        addSectionHeader(headerContainer, getString(R.string.player_layout_preview))
        val ctx = requireContext()
        val scroll = HorizontalScrollView(ctx).apply {
            isHorizontalScrollBarEnabled = false
            isFocusable = false
            setBackgroundResource(
                if (isTv) R.drawable.bg_tv_side_dock else R.drawable.bg_reindex_option_card
            )
            setPadding(dp(8), dp(6), dp(8), dp(6))
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            )
        }
        val strip = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            )
        }
        scroll.addView(strip)
        headerContainer.addView(scroll)
        previewStrip = strip
    }

    override fun buildContent(container: LinearLayout, footer: LinearLayout) {
        val rv = getRecyclerView()
        val adapter = PlayerLayoutSlotAdapter(
            isTv = isTv,
            onRowToggle = { actionId -> toggleSlotVisibility(actionId) },
            onStartDrag = { holder -> itemTouchHelper?.startDrag(holder) },
            onToggleTvReorder = { actionId ->
                val current = slotAdapter?.reorderingActionId
                slotAdapter?.setReorderingAction(if (current == actionId) null else actionId)
            },
            onTvMove = { actionId, delta -> moveTvSlot(actionId, delta) }
        )
        slotAdapter = adapter
        rv?.adapter = adapter

        if (!isTv && rv != null) {
            val helper = ItemTouchHelper(object : ItemTouchHelper.SimpleCallback(
                ItemTouchHelper.UP or ItemTouchHelper.DOWN,
                0
            ) {
                private var dragMoved = false

                override fun isLongPressDragEnabled(): Boolean = false

                override fun onSelectedChanged(viewHolder: RecyclerView.ViewHolder?, actionState: Int) {
                    super.onSelectedChanged(viewHolder, actionState)
                    if (actionState == ItemTouchHelper.ACTION_STATE_DRAG) {
                        dragMoved = false
                        viewHolder?.itemView?.apply {
                            alpha = 0.92f
                            scaleX = 1.02f
                            scaleY = 1.02f
                        }
                    }
                }

                override fun clearView(recyclerView: RecyclerView, viewHolder: RecyclerView.ViewHolder) {
                    super.clearView(recyclerView, viewHolder)
                    viewHolder.itemView.apply {
                        alpha = 1f
                        scaleX = 1f
                        scaleY = 1f
                    }
                    if (dragMoved) {
                        dragMoved = false
                        val ctx = context ?: return
                        slots = PlayerButtonConfig.enforceProtection(
                            adapter.currentSlots().mapIndexed { i, s -> s.copy(order = i) }
                        )
                        PlayerButtonConfig.save(ctx, activeProfile, slots)
                        renderPreview()
                        onLayoutChanged?.invoke(activeProfile)
                    }
                }

                override fun onMove(
                    recyclerView: RecyclerView,
                    viewHolder: RecyclerView.ViewHolder,
                    target: RecyclerView.ViewHolder
                ): Boolean {
                    val fromPos = viewHolder.bindingAdapterPosition
                    val toPos = target.bindingAdapterPosition
                    if (fromPos == RecyclerView.NO_POSITION || toPos == RecyclerView.NO_POSITION) return false
                    adapter.swapItems(fromPos, toPos)
                    dragMoved = true
                    return true
                }

                override fun onSwiped(viewHolder: RecyclerView.ViewHolder, direction: Int) {}
            })
            helper.attachToRecyclerView(rv)
            itemTouchHelper = helper
        }

        loadAndRender()

        addActionRow(footer, getString(R.string.player_layout_reset_default)) {
            slotAdapter?.setReorderingAction(null)
            slots = PlayerButtonConfig.reset(requireContext(), activeProfile)
            slotAdapter?.submitList(slots)
            renderPreview()
            onLayoutChanged?.invoke(activeProfile)
        }
    }

    override fun onDestroyView() {
        itemTouchHelper?.attachToRecyclerView(null)
        itemTouchHelper = null
        slotAdapter = null
        previewStrip = null
        super.onDestroyView()
    }

    private fun loadAndRender() {
        slots = PlayerButtonConfig.load(requireContext(), activeProfile)
        slotAdapter?.setReorderingAction(null)
        slotAdapter?.submitList(slots)
        renderPreview()
    }

    private fun toggleSlotVisibility(actionId: String) {
        if (actionId in PlayerButtonConfig.PROTECTED_ACTIONS) return
        val current = slots.firstOrNull { it.actionId == actionId } ?: return
        slots = PlayerButtonConfig.toggleVisibility(slots, actionId, !current.visible)
        PlayerButtonConfig.save(requireContext(), activeProfile, slots)
        slots.firstOrNull { it.actionId == actionId }?.let { slotAdapter?.updateSlot(it) }
        renderPreview()
        onLayoutChanged?.invoke(activeProfile)
    }

    private fun moveTvSlot(actionId: String, delta: Int) {
        val fromIdx = slots.indexOfFirst { it.actionId == actionId }
        if (fromIdx < 0) return
        val toIdx = (fromIdx + delta).coerceIn(0, slots.lastIndex)
        if (toIdx == fromIdx) return

        slots = PlayerButtonConfig.moveTo(slots, fromIdx, toIdx)
        slotAdapter?.swapItems(fromIdx, toIdx)
        PlayerButtonConfig.save(requireContext(), activeProfile, slots)
        renderPreview()
        onLayoutChanged?.invoke(activeProfile)

        val rv = getRecyclerView() ?: return
        rv.scrollToPosition(toIdx)
        rv.post {
            rv.findViewHolderForAdapterPosition(toIdx)
                ?.itemView
                ?.findViewById<View>(R.id.btnTvReorder)
                ?.requestFocus()
        }
    }

    private fun renderPreview() {
        val strip = previewStrip ?: return
        val ctx = context ?: return
        strip.removeAllViews()
        val iconTint = ContextCompat.getColor(
            ctx,
            if (isTv) R.color.tv_text_primary else R.color.mobile_text_primary
        )
        val fixedTopRight = if (!isTv) {
            setOf(
                PlayerButtonConfig.ACTION_QUICK_MENU,
                PlayerButtonConfig.ACTION_SCREEN_LOCK,
                PlayerButtonConfig.ACTION_ROTATE
            )
        } else {
            emptySet()
        }
        val enabledSlots = slots.filter { it.visible && it.actionId !in fixedTopRight }
        enabledSlots.forEachIndexed { idx, slot ->
            val label = PlayerActionCatalog.titleFor(ctx, slot.actionId)
            val icon = ImageView(ctx).apply {
                setImageResource(PlayerActionCatalog.iconFor(slot.actionId))
                contentDescription = label
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                    tooltipText = label
                }
                scaleType = ImageView.ScaleType.FIT_CENTER
                val size = dp(32)
                val pad = dp(6)
                setPadding(pad, pad, pad, pad)
                ImageViewCompat.setImageTintList(this, ColorStateList.valueOf(iconTint))
                layoutParams = LinearLayout.LayoutParams(size, size).apply {
                    if (idx > 0) marginStart = dp(4)
                }
            }
            strip.addView(icon)
        }
    }
}
