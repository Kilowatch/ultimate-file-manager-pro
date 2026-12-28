package za.kilowatch.ultimatefilemanager.canvas

import android.content.Context
import android.text.Editable
import android.text.TextWatcher
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.ImageView
import android.widget.TextView
import androidx.core.content.ContextCompat
import androidx.recyclerview.widget.DiffUtil
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.ListAdapter
import androidx.recyclerview.widget.RecyclerView
import com.google.android.material.bottomsheet.BottomSheetDialog
import com.google.android.material.textfield.TextInputEditText
import za.kilowatch.ultimatefilemanager.R
import za.kilowatch.ultimatefilemanager.storage.StorageItem

/**
 * Glass bottom sheet allowing the user to add any of the 5 v1 Custom Canvas card types,
 * including a searchable list of ALL existing UFM Pro Main Menu tiles.
 */
object CanvasAddCardSheet {

    interface Callback {
        fun onPickPinnedFolder()
        fun onPickPinnedFile()
        fun onPickImageTile()
        fun onAddStorageBar(storage: StorageItem?)
        fun onAddRecentFilesCard()
        fun onAddMainMenuTile(tile: StorageItem)
    }

    fun show(context: Context, knownTiles: List<StorageItem>, callback: Callback) {
        val dialog = BottomSheetDialog(context, R.style.UFM_Dialog)
        val root = LayoutInflater.from(context).inflate(R.layout.sheet_canvas_add_card, null)
        dialog.setContentView(root)
        dialog.window?.setBackgroundDrawableResource(android.R.color.transparent)

        root.findViewById<View>(R.id.btnAddPinnedFolder).setOnClickListener {
            dialog.dismiss()
            callback.onPickPinnedFolder()
        }
        root.findViewById<View>(R.id.btnAddPinnedFile).setOnClickListener {
            dialog.dismiss()
            callback.onPickPinnedFile()
        }
        root.findViewById<View>(R.id.btnAddImageTile).setOnClickListener {
            dialog.dismiss()
            callback.onPickImageTile()
        }
        root.findViewById<View>(R.id.btnAddStorageBar).setOnClickListener {
            dialog.dismiss()
            val localStorages = knownTiles.filter {
                it.isActualStorage && !it.isNetworkRoot && !it.isNetworkTile &&
                    !it.favoriteIsNetwork && it.mountPath.isNotBlank() && !it.mountPath.contains("://")
            }
            val primary = localStorages.firstOrNull { !it.isRemovable } ?: localStorages.firstOrNull()
            callback.onAddStorageBar(primary)
        }
        root.findViewById<View?>(R.id.btnAddRecentFilesCard)?.setOnClickListener {
            dialog.dismiss()
            callback.onAddRecentFilesCard()
        }

        val rv = root.findViewById<RecyclerView>(R.id.rvAllMainMenuTiles)
        val edtSearch = root.findViewById<TextInputEditText>(R.id.edtSearchTiles)
        val adapter = TilePickerAdapter { tile ->
            dialog.dismiss()
            callback.onAddMainMenuTile(tile)
        }
        rv.layoutManager = LinearLayoutManager(context)
        rv.adapter = adapter
        adapter.submitList(knownTiles)

        edtSearch.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) = Unit
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) = Unit
            override fun afterTextChanged(s: Editable?) {
                val query = s?.toString()?.trim().orEmpty().lowercase()
                val filtered = if (query.isEmpty()) {
                    knownTiles
                } else {
                    knownTiles.filter {
                        it.label.lowercase().contains(query) ||
                            (it.subtitle?.lowercase()?.contains(query) == true)
                    }
                }
                adapter.submitList(filtered)
            }
        })

        dialog.show()
    }

    private class TilePickerAdapter(
        private val onClick: (StorageItem) -> Unit
    ) : ListAdapter<StorageItem, TilePickerAdapter.VH>(TILE_DIFF) {

        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): VH {
            val view = LayoutInflater.from(parent.context)
                .inflate(R.layout.item_canvas_tile_picker_row, parent, false)
            return VH(view)
        }

        override fun onBindViewHolder(holder: VH, position: Int) {
            val item = getItem(position)
            holder.img.setImageResource(item.iconRes)
            holder.img.imageTintList = android.content.res.ColorStateList.valueOf(
                ContextCompat.getColor(holder.itemView.context, R.color.mobile_icon_tint)
            )
            holder.title.text = item.label
            holder.sub.text = item.subtitle.orEmpty()
            holder.sub.visibility = if (item.subtitle.isNullOrBlank()) View.GONE else View.VISIBLE
            holder.itemView.setOnClickListener { onClick(item) }
        }

        class VH(view: View) : RecyclerView.ViewHolder(view) {
            val img: ImageView = view.findViewById(R.id.imgTileRowIcon)
            val title: TextView = view.findViewById(R.id.txtTileRowTitle)
            val sub: TextView = view.findViewById(R.id.txtTileRowSub)
        }

        companion object {
            private val TILE_DIFF = object : DiffUtil.ItemCallback<StorageItem>() {
                override fun areItemsTheSame(oldItem: StorageItem, newItem: StorageItem): Boolean =
                    oldItem.id == newItem.id

                override fun areContentsTheSame(oldItem: StorageItem, newItem: StorageItem): Boolean =
                    oldItem.label == newItem.label &&
                        oldItem.subtitle == newItem.subtitle &&
                        oldItem.iconRes == newItem.iconRes
            }
        }
    }
}
