package za.kilowatch.ultimatefilemanager.storage.media

import android.content.Context
import android.text.format.Formatter
import android.view.KeyEvent
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.ImageView
import android.widget.TextView
import androidx.core.content.ContextCompat
import androidx.recyclerview.widget.DiffUtil
import androidx.recyclerview.widget.RecyclerView
import coil3.request.Disposable
import com.google.android.material.card.MaterialCardView
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import za.kilowatch.ultimatefilemanager.R
import za.kilowatch.ultimatefilemanager.settings.ColorblindPalette
import za.kilowatch.ultimatefilemanager.storage.SortFilterSheet
import java.text.DateFormat
import java.util.Date

/**
 * Adapter rendering chronological day-grouped media items in List or Grid mode,
 * for both Mobile and Android TV. Supports multi-selection Edit Mode and ColorblindPalette focus states.
 */
class MediaItemAdapter(
    private val context: Context,
    private val isTv: Boolean,
    private val scope: CoroutineScope,
    private val onItemClick: (MediaListEntry.Item) -> Unit,
    private val onItemLongClick: (MediaListEntry.Item) -> Unit,
    private val onSelectionChanged: () -> Unit,
    private val onTopRowFocusUp: (() -> Boolean)? = null
) : RecyclerView.Adapter<RecyclerView.ViewHolder>() {

    companion object {
        const val TYPE_DAY_HEADER = 0
        const val TYPE_LIST_ITEM = 1
        const val TYPE_GRID_ITEM = 2
    }

    private var entries: List<MediaListEntry> = emptyList()
    var filterType: SortFilterSheet.FilterType = SortFilterSheet.FilterType.IMAGES
    var isGridMode: Boolean = false
    var spanCount: Int = 3

    var isSelectionMode: Boolean = false
        private set

    private val _selectedPaths = LinkedHashSet<String>()
    val selectedPaths: Set<String> get() = _selectedPaths

    private val dateFormatter: DateFormat = android.text.format.DateFormat.getDateFormat(context)

    fun submitList(newEntries: List<MediaListEntry>) {
        val diff = DiffUtil.calculateDiff(object : DiffUtil.Callback() {
            override fun getOldListSize(): Int = entries.size
            override fun getNewListSize(): Int = newEntries.size
            override fun areItemsTheSame(oldItemPosition: Int, newItemPosition: Int): Boolean {
                val old = entries[oldItemPosition]
                val new = newEntries[newItemPosition]
                return when {
                    old is MediaListEntry.DayHeader && new is MediaListEntry.DayHeader -> old.dateKey == new.dateKey
                    old is MediaListEntry.Item && new is MediaListEntry.Item -> old.path == new.path
                    else -> false
                }
            }
            override fun areContentsTheSame(oldItemPosition: Int, newItemPosition: Int): Boolean =
                entries[oldItemPosition] == newEntries[newItemPosition]
        })
        entries = newEntries
        val validPaths = newEntries.filterIsInstance<MediaListEntry.Item>().mapTo(HashSet()) { it.path }
        _selectedPaths.retainAll(validPaths)
        if (_selectedPaths.isEmpty() && isSelectionMode) {
            isSelectionMode = false
        }
        diff.dispatchUpdatesTo(this)
    }

    fun forceRefresh() {
        notifyDataSetChanged()
    }

    fun getCurrentItems(): List<MediaListEntry.Item> = entries.filterIsInstance<MediaListEntry.Item>()

    fun getSelectedItems(): List<MediaListEntry.Item> =
        entries.filterIsInstance<MediaListEntry.Item>().filter { it.path in _selectedPaths }

    fun enterSelectionModeAt(item: MediaListEntry.Item) {
        if (!isSelectionMode) {
            isSelectionMode = true
        }
        _selectedPaths.add(item.path)
        notifyDataSetChanged()
        onSelectionChanged()
    }

    fun toggleSelection(path: String) {
        if (!_selectedPaths.remove(path)) {
            _selectedPaths.add(path)
        }
        if (_selectedPaths.isEmpty()) {
            isSelectionMode = false
        }
        val idx = entries.indexOfFirst { it is MediaListEntry.Item && it.path == path }
        if (idx >= 0) notifyItemChanged(idx) else notifyDataSetChanged()
        onSelectionChanged()
    }

    fun selectAll() {
        val allItems = getCurrentItems()
        isSelectionMode = allItems.isNotEmpty()
        _selectedPaths.clear()
        allItems.forEach { _selectedPaths.add(it.path) }
        notifyDataSetChanged()
        onSelectionChanged()
    }

    fun invertSelection() {
        val newSelected = getCurrentItems().mapNotNull { item -> item.path.takeUnless { it in _selectedPaths } }
        _selectedPaths.clear()
        _selectedPaths.addAll(newSelected)
        isSelectionMode = _selectedPaths.isNotEmpty()
        notifyDataSetChanged()
        onSelectionChanged()
    }

    fun exitSelectionMode() {
        if (!isSelectionMode && _selectedPaths.isEmpty()) return
        isSelectionMode = false
        _selectedPaths.clear()
        notifyDataSetChanged()
        onSelectionChanged()
    }

    override fun getItemViewType(position: Int): Int {
        if (position !in entries.indices) return TYPE_DAY_HEADER
        return when (entries[position]) {
            is MediaListEntry.DayHeader -> TYPE_DAY_HEADER
            is MediaListEntry.Item -> if (isGridMode) TYPE_GRID_ITEM else TYPE_LIST_ITEM
        }
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): RecyclerView.ViewHolder {
        val inflater = LayoutInflater.from(parent.context)
        return when (viewType) {
            TYPE_DAY_HEADER -> DayHeaderViewHolder(
                inflater.inflate(
                    if (isTv) R.layout.item_media_day_header_tv else R.layout.item_media_day_header,
                    parent,
                    false
                )
            )
            TYPE_GRID_ITEM -> ItemViewHolder(
                inflater.inflate(
                    if (isTv) R.layout.item_media_item_grid_tv else R.layout.item_media_item_grid,
                    parent,
                    false
                )
            )
            else -> ItemViewHolder(
                inflater.inflate(
                    if (isTv) R.layout.item_media_item_list_tv else R.layout.item_media_item_list,
                    parent,
                    false
                )
            )
        }
    }

    override fun onBindViewHolder(holder: RecyclerView.ViewHolder, position: Int) {
        when (val entry = entries[position]) {
            is MediaListEntry.DayHeader -> (holder as DayHeaderViewHolder).bind(entry)
            is MediaListEntry.Item -> (holder as ItemViewHolder).bind(entry)
        }
    }

    override fun onViewRecycled(holder: RecyclerView.ViewHolder) {
        (holder as? ItemViewHolder)?.clearAsync()
        super.onViewRecycled(holder)
    }

    override fun getItemCount(): Int = entries.size

    private fun isInFirstItemRow(adapterPos: Int): Boolean {
        val limit = if (isGridMode) spanCount else 1
        var seenHeaders = 0
        var itemsInFirstGroup = 0
        for (i in 0 until adapterPos) {
            if (entries[i] is MediaListEntry.DayHeader) {
                seenHeaders++
                if (seenHeaders > 1) return false
            } else {
                itemsInFirstGroup++
                if (itemsInFirstGroup >= limit) return false
            }
        }
        return true
    }

    class DayHeaderViewHolder(itemView: View) : RecyclerView.ViewHolder(itemView) {
        private val txtDayHeader: TextView = itemView.findViewById(R.id.txtDayHeader)
        fun bind(header: MediaListEntry.DayHeader) {
            txtDayHeader.text = header.displayDate
        }
    }

    inner class ItemViewHolder(itemView: View) : RecyclerView.ViewHolder(itemView) {
        private val cardThumb: MaterialCardView? = itemView.findViewById(R.id.cardThumb)
        private val imgThumb: ImageView = itemView.findViewById(R.id.imgItemThumb)
        private val imgVideoBadge: ImageView? = itemView.findViewById(R.id.imgItemVideoBadge)
        private val imgCheck: ImageView? = itemView.findViewById(R.id.imgItemCheck)
        private val txtName: TextView? = itemView.findViewById(R.id.txtItemName)
        private val txtDate: TextView? = itemView.findViewById(R.id.txtItemDate)
        private val txtSize: TextView? = itemView.findViewById(R.id.txtItemSize)

        private var coilDisposable: Disposable? = null
        private var thumbJob: Job? = null

        fun clearAsync() {
            coilDisposable?.dispose()
            coilDisposable = null
            thumbJob?.cancel()
            thumbJob = null
        }

        fun bind(item: MediaListEntry.Item) {
            clearAsync()
            txtName?.text = item.name
            txtDate?.text = dateFormatter.format(Date(item.lastModified))
            txtSize?.text = Formatter.formatShortFileSize(context, item.size)

            imgVideoBadge?.visibility =
                if (filterType == SortFilterSheet.FilterType.VIDEOS) View.VISIBLE else View.GONE

            val isSelected = item.path in _selectedPaths
            imgCheck?.visibility = if (isSelected) View.VISIBLE else View.GONE
            itemView.isSelected = isSelected
            if (isTv && cardThumb != null && isGridMode) {
                ColorblindPalette.applyGridSelectionBorder(cardThumb, isSelected, itemView.hasFocus())
            }

            MediaThumbnailLoader.load(
                context = context,
                imageView = imgThumb,
                path = item.path,
                filterType = filterType,
                scope = scope,
                onDisposable = { coilDisposable = it },
                onJob = { thumbJob = it }
            )

            itemView.setOnClickListener {
                if (isSelectionMode) {
                    toggleSelection(item.path)
                } else {
                    onItemClick(item)
                }
            }

            itemView.setOnLongClickListener {
                if (!isSelectionMode) {
                    onItemLongClick(item)
                } else {
                    toggleSelection(item.path)
                }
                true
            }

            if (isTv) {
                val applyColors = { hasFocus: Boolean ->
                    if (hasFocus) {
                        val focusText = ColorblindPalette.focusFillText(context)
                        txtName?.setTextColor(focusText)
                        txtDate?.setTextColor(focusText)
                        txtSize?.setTextColor(focusText)
                    } else {
                        txtName?.setTextColor(ContextCompat.getColor(context, R.color.tv_text_primary))
                        txtDate?.setTextColor(ContextCompat.getColor(context, R.color.tv_text_secondary))
                        txtSize?.setTextColor(ContextCompat.getColor(context, R.color.tv_text_secondary))
                    }
                    if (cardThumb != null && isGridMode) {
                        ColorblindPalette.applyGridSelectionBorder(cardThumb, item.path in _selectedPaths, hasFocus)
                    }
                }
                applyColors(itemView.hasFocus())
                itemView.setOnFocusChangeListener { _, hasFocus -> applyColors(hasFocus) }

                itemView.setOnKeyListener { _, keyCode, event ->
                    if (event.action == KeyEvent.ACTION_DOWN && keyCode == KeyEvent.KEYCODE_DPAD_UP) {
                        val pos = bindingAdapterPosition
                        if (pos != RecyclerView.NO_POSITION && isInFirstItemRow(pos)) {
                            return@setOnKeyListener onTopRowFocusUp?.invoke() ?: false
                        }
                    }
                    false
                }
            }
        }
    }
}
