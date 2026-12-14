package za.kilowatch.ultimatefilemanager.viewer.dialogs

import android.annotation.SuppressLint
import android.view.KeyEvent
import android.view.LayoutInflater
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.widget.ImageButton
import android.widget.ImageView
import android.widget.TextView
import androidx.core.content.ContextCompat
import androidx.core.widget.ImageViewCompat
import androidx.recyclerview.widget.RecyclerView
import za.kilowatch.ultimatefilemanager.R
import za.kilowatch.ultimatefilemanager.viewer.tools.PlayerActionCatalog
import za.kilowatch.ultimatefilemanager.viewer.tools.PlayerButtonConfig
import za.kilowatch.ultimatefilemanager.viewer.tools.PlayerButtonSlot
import java.util.Collections

/**
 * Adapter for [PlayerLayoutCustomizerDialog] rendering compact player control rows.
 * Supports touch drag-and-drop via a dedicated drag handle on Mobile, and D-pad
 * reorder mode via a focusable Reorder button on Android TV.
 */
class PlayerLayoutSlotAdapter(
    private val isTv: Boolean,
    private val onRowToggle: (String) -> Unit,
    private val onStartDrag: (RecyclerView.ViewHolder) -> Unit,
    private val onToggleTvReorder: (String) -> Unit,
    private val onTvMove: (String, Int) -> Unit
) : RecyclerView.Adapter<PlayerLayoutSlotAdapter.SlotViewHolder>() {

    private val items: MutableList<PlayerButtonSlot> = mutableListOf()
    var reorderingActionId: String? = null
        private set

    init {
        setHasStableIds(true)
    }

    fun submitList(newSlots: List<PlayerButtonSlot>) {
        items.clear()
        items.addAll(newSlots)
        notifyDataSetChanged()
    }

    fun updateSlot(updated: PlayerButtonSlot) {
        val idx = items.indexOfFirst { it.actionId == updated.actionId }
        if (idx >= 0) {
            items[idx] = updated
            notifyItemChanged(idx)
        }
    }

    fun setReorderingAction(actionId: String?) {
        val prev = reorderingActionId
        if (prev == actionId) return
        reorderingActionId = actionId
        prev?.let { id ->
            val idx = items.indexOfFirst { it.actionId == id }
            if (idx >= 0) notifyItemChanged(idx)
        }
        actionId?.let { id ->
            val idx = items.indexOfFirst { it.actionId == id }
            if (idx >= 0) notifyItemChanged(idx)
        }
    }

    fun currentSlots(): List<PlayerButtonSlot> = items.toList()

    fun swapItems(fromPos: Int, toPos: Int) {
        if (fromPos !in items.indices || toPos !in items.indices || fromPos == toPos) return
        if (fromPos < toPos) {
            for (i in fromPos until toPos) Collections.swap(items, i, i + 1)
        } else {
            for (i in fromPos downTo toPos + 1) Collections.swap(items, i, i - 1)
        }
        notifyItemMoved(fromPos, toPos)
    }

    override fun getItemId(position: Int): Long = items[position].actionId.hashCode().toLong()

    override fun getItemCount(): Int = items.size

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): SlotViewHolder {
        val layoutRes = if (isTv) R.layout.item_player_layout_slot_tv else R.layout.item_player_layout_slot
        val view = LayoutInflater.from(parent.context).inflate(layoutRes, parent, false)
        return SlotViewHolder(view)
    }

    override fun onBindViewHolder(holder: SlotViewHolder, position: Int) {
        holder.bind(items[position])
    }

    inner class SlotViewHolder(itemView: View) : RecyclerView.ViewHolder(itemView) {
        private val imgIcon: ImageView = itemView.findViewById(R.id.imgActionIcon)
        private val txtTitle: TextView = itemView.findViewById(R.id.txtSlotTitle)
        private val txtStatus: TextView = itemView.findViewById(R.id.txtSlotStatus)
        private val btnDragHandle: ImageView? = itemView.findViewById(R.id.btnDragHandle)
        private val rowToggleArea: View? = itemView.findViewById(R.id.rowToggleArea)
        private val btnTvReorder: ImageButton? = itemView.findViewById(R.id.btnTvReorder)

        @SuppressLint("ClickableViewAccessibility")
        fun bind(slot: PlayerButtonSlot) {
            itemView.animate().cancel()
            itemView.alpha = 1f
            itemView.scaleX = 1f
            itemView.scaleY = 1f

            val ctx = itemView.context
            val isProtected = slot.actionId in PlayerButtonConfig.PROTECTED_ACTIONS
            val isReordering = isTv && slot.actionId == reorderingActionId

            imgIcon.setImageResource(PlayerActionCatalog.iconFor(slot.actionId))
            txtTitle.text = PlayerActionCatalog.titleFor(ctx, slot.actionId)
            txtStatus.text = when {
                isReordering -> ctx.getString(R.string.player_tv_reorder_hint)
                isProtected -> ctx.getString(R.string.player_layout_always_visible)
                slot.visible -> ctx.getString(R.string.player_state_enabled)
                else -> ctx.getString(R.string.player_state_disabled)
            }

            if (isTv) {
                val toggleArea = rowToggleArea ?: itemView
                toggleArea.isSelected = slot.visible
                toggleArea.setOnClickListener {
                    if (reorderingActionId != null) {
                        setReorderingAction(null)
                    } else {
                        onRowToggle(slot.actionId)
                    }
                }
                btnTvReorder?.let { reorderBtn ->
                    reorderBtn.isSelected = isReordering
                    reorderBtn.setOnClickListener {
                        onToggleTvReorder(slot.actionId)
                    }
                    reorderBtn.setOnKeyListener { _, keyCode, event ->
                        if (reorderingActionId == slot.actionId && event.action == KeyEvent.ACTION_DOWN) {
                            when (keyCode) {
                                KeyEvent.KEYCODE_DPAD_UP -> {
                                    onTvMove(slot.actionId, -1)
                                    true
                                }
                                KeyEvent.KEYCODE_DPAD_DOWN -> {
                                    onTvMove(slot.actionId, +1)
                                    true
                                }
                                KeyEvent.KEYCODE_DPAD_CENTER,
                                KeyEvent.KEYCODE_ENTER,
                                KeyEvent.KEYCODE_BACK -> {
                                    onToggleTvReorder(slot.actionId)
                                    true
                                }
                                KeyEvent.KEYCODE_DPAD_LEFT,
                                KeyEvent.KEYCODE_DPAD_RIGHT -> true
                                else -> false
                            }
                        } else {
                            false
                        }
                    }
                }
            } else {
                itemView.setBackgroundResource(
                    if (slot.visible) R.drawable.bg_chip_selected else R.drawable.bg_reindex_option_card
                )
                val primaryColor = ContextCompat.getColor(
                    ctx,
                    if (slot.visible) R.color.white else R.color.mobile_text_primary
                )
                val secondaryColor = ContextCompat.getColor(
                    ctx,
                    if (slot.visible) R.color.white else R.color.mobile_text_secondary
                )
                txtTitle.setTextColor(primaryColor)
                txtStatus.setTextColor(secondaryColor)
                txtStatus.alpha = if (slot.visible) 0.88f else 1f
                ImageViewCompat.setImageTintList(
                    imgIcon,
                    android.content.res.ColorStateList.valueOf(primaryColor)
                )
                btnDragHandle?.let { handle ->
                    ImageViewCompat.setImageTintList(
                        handle,
                        android.content.res.ColorStateList.valueOf(secondaryColor)
                    )
                    handle.setOnTouchListener { _, event ->
                        if (event.actionMasked == MotionEvent.ACTION_DOWN) {
                            onStartDrag(this)
                        }
                        false
                    }
                }
                itemView.setOnClickListener {
                    onRowToggle(slot.actionId)
                }
            }
        }
    }
}
