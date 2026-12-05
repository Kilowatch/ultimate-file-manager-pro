package za.kilowatch.ultimatefilemanager.ui

import android.app.Activity
import android.app.Dialog
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.GradientDrawable
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.widget.ImageView
import android.widget.TextView
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import androidx.viewpager2.widget.ViewPager2
import com.google.android.material.bottomsheet.BottomSheetDialog
import com.google.android.material.button.MaterialButton
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.google.android.material.snackbar.Snackbar
import com.google.android.material.tabs.TabLayout
import com.google.android.material.tabs.TabLayoutMediator
import za.kilowatch.ultimatefilemanager.R
import za.kilowatch.ultimatefilemanager.storage.FileClipboard
import za.kilowatch.ultimatefilemanager.settings.ColorblindPalette
import za.kilowatch.ultimatefilemanager.util.DeviceUtils

/**
 * Shared Mobile & Android TV multi-slot clipboard sheet used across
 * Standalone, Tabbed, and Twin Window browser modes.
 *
 * Reuses existing layouts (`bottom_sheet_clipboard.xml`, `dialog_clipboard_tv.xml`,
 * `item_clipboard_slot_page.xml`, `item_clipboard_entry.xml`, `item_clipboard_entry_tv.xml`)
 * and adds brief Undo snackbar support on item/slot removal and Clear All.
 */
object ClipboardSheetHelper {

    fun show(
        activity: Activity,
        anchorView: View?,
        onPasteAll: () -> Unit,
        onPasteSlot: (slotId: Long) -> Unit,
        onClipboardMutated: () -> Unit
    ) {
        if (activity.isFinishing || activity.isDestroyed) return
        if (!FileClipboard.hasItems()) return

        val isOnTv = DeviceUtils.isTvDevice(activity)
        val colorCopy = activity.getColor(R.color.ufm_primary)
        val colorCut = ColorblindPalette.denied(activity)

        val layoutRes = if (isOnTv) R.layout.dialog_clipboard_tv else R.layout.bottom_sheet_clipboard
        val itemLayoutRes = if (isOnTv) R.layout.item_clipboard_entry_tv else R.layout.item_clipboard_entry
        val inflater = LayoutInflater.from(activity)
        val contentView = inflater.inflate(layoutRes, null)

        val tabLayout = contentView.findViewById<TabLayout>(R.id.tabClipboardSlots)
        val viewPager = contentView.findViewById<ViewPager2>(R.id.vpClipboardSlots)
        val btnPasteHere = contentView.findViewById<MaterialButton>(R.id.btnPasteHere)
        val btnPasteSlot = contentView.findViewById<MaterialButton?>(R.id.btnPasteSlot)
        val btnRemoveSlot = contentView.findViewById<MaterialButton?>(R.id.btnRemoveSlot)
        val btnClearAll = contentView.findViewById<MaterialButton>(R.id.btnClearClipboard)
        val txtTitle = contentView.findViewById<TextView>(R.id.txtClipboardTitle)
        val layoutSlotActions = contentView.findViewById<View?>(R.id.layoutSlotActions)

        if (isOnTv) {
            viewPager.isUserInputEnabled = false
        }

        val dialog: Dialog = if (isOnTv) {
            MaterialAlertDialogBuilder(activity, R.style.UFM_Dialog)
                .setView(contentView)
                .create()
        } else {
            BottomSheetDialog(activity).apply {
                setContentView(contentView)
            }
        }

        fun showUndoSnackbar(snapshot: FileClipboard.Snapshot, messageRes: Int) {
            val targetView = anchorView ?: activity.findViewById(android.R.id.content) ?: return
            Snackbar.make(targetView, activity.getString(messageRes), Snackbar.LENGTH_LONG)
                .setAction(activity.getString(R.string.action_undo)) {
                    FileClipboard.restoreSnapshot(snapshot)
                    onClipboardMutated()
                }
                .show()
        }

        fun updateUI() {
            val slots = FileClipboard.slots
            val total = FileClipboard.totalItemCount()
            if (slots.isEmpty() || total == 0) {
                dialog.dismiss()
                onClipboardMutated()
                return
            }

            if (slots.size <= 1) {
                txtTitle.text = if (total == 1) {
                    activity.getString(R.string.clipboard_1_file)
                } else {
                    activity.getString(R.string.clipboard_total_files, total)
                }
                tabLayout.visibility = View.GONE
                btnPasteHere.text = activity.getString(R.string.paste_here)
                layoutSlotActions?.visibility = View.GONE
            } else {
                txtTitle.text = activity.getString(R.string.clipboard_slots_title, slots.size, total)
                tabLayout.visibility = View.VISIBLE
                btnPasteHere.text = activity.getString(R.string.paste_all_slots)
                layoutSlotActions?.visibility = View.VISIBLE
            }
            onClipboardMutated()
        }

        class SlotItemViewHolder(val v: View) : RecyclerView.ViewHolder(v)
        class SlotPageViewHolder(val view: View) : RecyclerView.ViewHolder(view) {
            val recycler: RecyclerView = view.findViewById(R.id.recyclerSlotItems)
        }

        val pagerAdapter = object : RecyclerView.Adapter<SlotPageViewHolder>() {
            override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): SlotPageViewHolder {
                return SlotPageViewHolder(inflater.inflate(R.layout.item_clipboard_slot_page, parent, false))
            }

            override fun getItemCount(): Int = FileClipboard.slots.size

            override fun onBindViewHolder(holder: SlotPageViewHolder, position: Int) {
                val slot = FileClipboard.slots.getOrNull(position) ?: return
                val itemsRecycler = holder.recycler
                itemsRecycler.layoutManager = LinearLayoutManager(activity)

                itemsRecycler.adapter = object : RecyclerView.Adapter<SlotItemViewHolder>() {
                    override fun onCreateViewHolder(p: ViewGroup, vt: Int): SlotItemViewHolder =
                        SlotItemViewHolder(inflater.inflate(itemLayoutRes, p, false))

                    override fun getItemCount(): Int = slot.items.size

                    override fun onBindViewHolder(h: SlotItemViewHolder, itemPos: Int) {
                        val item = slot.items.getOrNull(itemPos) ?: return
                        val v = h.itemView
                        val txtOp = v.findViewById<TextView>(R.id.txtOperation)
                        val txtName = v.findViewById<TextView>(R.id.txtFileName)
                        val btnRemove = v.findViewById<ImageView>(R.id.btnRemoveClipboard)

                        val isMove = item.operation == FileClipboard.Operation.MOVE
                        txtOp.text = when (item.operation) {
                            FileClipboard.Operation.MOVE -> "CUT"
                            FileClipboard.Operation.COPY -> "COPY"
                            FileClipboard.Operation.EXTRACT -> "EXTRACT"
                        }
                        (txtOp.background?.mutate() as? GradientDrawable)?.setColor(
                            if (isMove) colorCut else colorCopy
                        )

                        val prefix = if (item is FileClipboard.ClipItem.Remote) "[Remote] " else ""
                        txtName.text = "$prefix${item.name}"

                        if (isOnTv) {
                            val yellowTint = ColorStateList.valueOf(ColorblindPalette.focusFill(v.context))
                            val redTint = ColorStateList.valueOf(ColorblindPalette.denied(v.context))
                            btnRemove.setOnFocusChangeListener { _, hasFocus ->
                                btnRemove.imageTintList = if (hasFocus) yellowTint else redTint
                            }
                        }

                        btnRemove.setOnClickListener {
                            val snapshot = FileClipboard.snapshot()
                            FileClipboard.removeItem(slot.id, item)
                            updateUI()
                            notifyDataSetChanged()
                            viewPager.adapter?.notifyDataSetChanged()
                            if (!FileClipboard.hasItems()) {
                                showUndoSnackbar(snapshot, R.string.clipboard_removed_undo)
                            }
                        }
                    }
                }
            }
        }

        viewPager.adapter = pagerAdapter

        TabLayoutMediator(tabLayout, viewPager) { tab, position ->
            val slot = FileClipboard.slots.getOrNull(position)
            tab.text = slot?.let { "${it.label} (${it.totalCount})" } ?: "Slot ${position + 1}"
        }.attach()

        updateUI()

        btnPasteHere.setOnClickListener {
            dialog.dismiss()
            onPasteAll()
        }

        btnPasteSlot?.setOnClickListener {
            val slot = FileClipboard.slots.getOrNull(viewPager.currentItem)
            if (slot != null) {
                dialog.dismiss()
                onPasteSlot(slot.id)
            }
        }

        btnRemoveSlot?.setOnClickListener {
            val slot = FileClipboard.slots.getOrNull(viewPager.currentItem)
            if (slot != null) {
                val snapshot = FileClipboard.snapshot()
                FileClipboard.removeSlot(slot.id)
                updateUI()
                pagerAdapter.notifyDataSetChanged()
                if (!FileClipboard.hasItems()) {
                    showUndoSnackbar(snapshot, R.string.clipboard_removed_undo)
                }
            }
        }

        btnClearAll.setOnClickListener {
            val snapshot = FileClipboard.snapshot()
            FileClipboard.clear()
            onClipboardMutated()
            dialog.dismiss()
            showUndoSnackbar(snapshot, R.string.clipboard_cleared_undo)
        }

        if (isOnTv) {
            val yellowCsl = ColorStateList.valueOf(ColorblindPalette.focusFill(activity))
            val blackText = ColorblindPalette.focusFillText(activity)
            val whiteColor = activity.getColor(R.color.tv_text_primary)
            val glassCsl = ColorStateList.valueOf(0x26FFFFFF.toInt())

            btnPasteHere.isFocusable = true
            btnPasteHere.isFocusableInTouchMode = true
            btnPasteHere.setOnFocusChangeListener { _, hasFocus ->
                btnPasteHere.backgroundTintList = if (hasFocus) yellowCsl else glassCsl
                val textColor = if (hasFocus) blackText else whiteColor
                btnPasteHere.setTextColor(textColor)
                btnPasteHere.iconTint = ColorStateList.valueOf(textColor)
            }

            btnPasteSlot?.apply {
                isFocusable = true
                isFocusableInTouchMode = true
                setOnFocusChangeListener { _, hasFocus ->
                    backgroundTintList = if (hasFocus) yellowCsl else glassCsl
                    setTextColor(if (hasFocus) blackText else whiteColor)
                }
            }

            btnRemoveSlot?.apply {
                isFocusable = true
                isFocusableInTouchMode = true
                setOnFocusChangeListener { _, hasFocus ->
                    backgroundTintList = if (hasFocus) yellowCsl else glassCsl
                    setTextColor(if (hasFocus) blackText else whiteColor)
                }
            }

            btnClearAll.isFocusable = true
            btnClearAll.isFocusableInTouchMode = true
            btnClearAll.setOnFocusChangeListener { _, hasFocus ->
                btnClearAll.backgroundTintList = if (hasFocus) yellowCsl else glassCsl
                btnClearAll.setTextColor(if (hasFocus) blackText else whiteColor)
            }
        }

        dialog.show()

        if (isOnTv) {
            dialog.window?.setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
            dialog.window?.setLayout(
                (activity.resources.displayMetrics.widthPixels * 0.75).toInt()
                    .coerceAtLeast((680 * activity.resources.displayMetrics.density).toInt()),
                WindowManager.LayoutParams.WRAP_CONTENT
            )
            btnPasteHere.post { btnPasteHere.requestFocus() }
        }
    }

    /** Convenience helper to remove items with a brief Undo snackbar from outside the sheet (e.g. Tools menu). */
    fun showUndoSnackbar(anchorView: View?, snapshot: FileClipboard.Snapshot, messageRes: Int, onRestored: () -> Unit) {
        val view = anchorView ?: return
        val ctx = view.context
        Snackbar.make(view, ctx.getString(messageRes), Snackbar.LENGTH_LONG)
            .setAction(ctx.getString(R.string.action_undo)) {
                FileClipboard.restoreSnapshot(snapshot)
                onRestored()
            }
            .show()
    }
}
