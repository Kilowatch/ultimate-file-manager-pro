package za.kilowatch.ultimatefilemanager.storage.media

import android.content.Context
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

/**
 * Adapter rendering folder-based media albums in Grid or List mode, on Mobile and Android TV.
 * Supports multi-selection Edit Mode and ColorblindPalette-aware TV focus states.
 */
class MediaAlbumAdapter(
    private val context: Context,
    private val isTv: Boolean,
    private val scope: CoroutineScope,
    private val onAlbumClick: (MediaAlbum) -> Unit,
    private val onAlbumLongClick: (MediaAlbum) -> Unit,
    private val onSelectionChanged: () -> Unit,
    private val onTopRowFocusUp: (() -> Boolean)? = null
) : RecyclerView.Adapter<MediaAlbumAdapter.AlbumViewHolder>() {

    companion object {
        private const val TYPE_GRID = 1
        private const val TYPE_LIST = 2
    }

    private var albums: List<MediaAlbum> = emptyList()
    var filterType: SortFilterSheet.FilterType = SortFilterSheet.FilterType.IMAGES
    var isGridMode: Boolean = true
    var spanCount: Int = 3

    var isSelectionMode: Boolean = false
        private set

    private val _selectedPaths = LinkedHashSet<String>()
    val selectedPaths: Set<String> get() = _selectedPaths

    fun submitList(newAlbums: List<MediaAlbum>) {
        val diff = DiffUtil.calculateDiff(object : DiffUtil.Callback() {
            override fun getOldListSize(): Int = albums.size
            override fun getNewListSize(): Int = newAlbums.size
            override fun areItemsTheSame(oldItemPosition: Int, newItemPosition: Int): Boolean =
                albums[oldItemPosition].folderPath == newAlbums[newItemPosition].folderPath
            override fun areContentsTheSame(oldItemPosition: Int, newItemPosition: Int): Boolean =
                albums[oldItemPosition] == newAlbums[newItemPosition]
        })
        albums = newAlbums
        _selectedPaths.retainAll(newAlbums.mapTo(HashSet()) { it.folderPath })
        if (_selectedPaths.isEmpty() && isSelectionMode) {
            isSelectionMode = false
        }
        diff.dispatchUpdatesTo(this)
    }

    fun forceRefresh() {
        notifyDataSetChanged()
    }

    fun getCurrentAlbums(): List<MediaAlbum> = albums

    fun getSelectedAlbums(): List<MediaAlbum> = albums.filter { it.folderPath in _selectedPaths }

    fun enterSelectionModeAt(album: MediaAlbum) {
        if (!isSelectionMode) {
            isSelectionMode = true
        }
        _selectedPaths.add(album.folderPath)
        notifyDataSetChanged()
        onSelectionChanged()
    }

    fun toggleSelection(folderPath: String) {
        if (!_selectedPaths.remove(folderPath)) {
            _selectedPaths.add(folderPath)
        }
        if (_selectedPaths.isEmpty()) {
            isSelectionMode = false
        }
        val idx = albums.indexOfFirst { it.folderPath == folderPath }
        if (idx >= 0) notifyItemChanged(idx) else notifyDataSetChanged()
        onSelectionChanged()
    }

    fun selectAll() {
        isSelectionMode = albums.isNotEmpty()
        _selectedPaths.clear()
        albums.forEach { _selectedPaths.add(it.folderPath) }
        notifyDataSetChanged()
        onSelectionChanged()
    }

    fun invertSelection() {
        val newSelected = albums.mapNotNull { album -> album.folderPath.takeUnless { it in _selectedPaths } }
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

    override fun getItemViewType(position: Int): Int = if (isGridMode) TYPE_GRID else TYPE_LIST

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): AlbumViewHolder {
        val inflater = LayoutInflater.from(parent.context)
        val layoutRes = when {
            viewType == TYPE_GRID && isTv -> R.layout.item_media_album_grid_tv
            viewType == TYPE_GRID -> R.layout.item_media_album_grid
            isTv -> R.layout.item_media_album_list_tv
            else -> R.layout.item_media_album_list
        }
        return AlbumViewHolder(inflater.inflate(layoutRes, parent, false))
    }

    override fun onBindViewHolder(holder: AlbumViewHolder, position: Int) {
        holder.bind(albums[position])
    }

    override fun onViewRecycled(holder: AlbumViewHolder) {
        holder.clearAsync()
        super.onViewRecycled(holder)
    }

    override fun getItemCount(): Int = albums.size

    inner class AlbumViewHolder(itemView: View) : RecyclerView.ViewHolder(itemView) {
        private val cardCover: MaterialCardView? = itemView.findViewById(R.id.cardCover)
        private val imgCover: ImageView = itemView.findViewById(R.id.imgAlbumCover)
        private val imgVideoBadge: ImageView? = itemView.findViewById(R.id.imgAlbumVideoBadge)
        private val imgCheck: ImageView? = itemView.findViewById(R.id.imgAlbumCheck)
        private val txtName: TextView = itemView.findViewById(R.id.txtAlbumName)
        private val txtCount: TextView = itemView.findViewById(R.id.txtAlbumCount)

        private var coilDisposable: Disposable? = null
        private var thumbJob: Job? = null

        fun clearAsync() {
            coilDisposable?.dispose()
            coilDisposable = null
            thumbJob?.cancel()
            thumbJob = null
        }

        fun bind(album: MediaAlbum) {
            clearAsync()
            txtName.text = album.folderName

            val pluralRes = when (filterType) {
                SortFilterSheet.FilterType.VIDEOS -> R.plurals.media_album_videos
                SortFilterSheet.FilterType.AUDIO -> R.plurals.media_album_audio
                else -> R.plurals.media_album_photos
            }
            txtCount.text = context.resources.getQuantityString(pluralRes, album.itemCount, album.itemCount)

            imgVideoBadge?.visibility =
                if (filterType == SortFilterSheet.FilterType.VIDEOS) View.VISIBLE else View.GONE

            val isSelected = album.folderPath in _selectedPaths
            imgCheck?.visibility = if (isSelected) View.VISIBLE else View.GONE
            itemView.isSelected = isSelected
            if (isTv && cardCover != null && isGridMode) {
                ColorblindPalette.applyGridSelectionBorder(cardCover, isSelected, itemView.hasFocus())
            }

            MediaThumbnailLoader.load(
                context = context,
                imageView = imgCover,
                path = album.coverPath,
                filterType = filterType,
                scope = scope,
                onDisposable = { coilDisposable = it },
                onJob = { thumbJob = it }
            )

            itemView.setOnClickListener {
                if (isSelectionMode) {
                    toggleSelection(album.folderPath)
                } else {
                    onAlbumClick(album)
                }
            }

            itemView.setOnLongClickListener {
                if (!isSelectionMode) {
                    onAlbumLongClick(album)
                } else {
                    toggleSelection(album.folderPath)
                }
                true
            }

            if (isTv) {
                val applyColors = { hasFocus: Boolean ->
                    if (hasFocus) {
                        val focusText = ColorblindPalette.focusFillText(context)
                        txtName.setTextColor(focusText)
                        txtCount.setTextColor(focusText)
                    } else {
                        txtName.setTextColor(ContextCompat.getColor(context, R.color.tv_text_primary))
                        txtCount.setTextColor(ContextCompat.getColor(context, R.color.tv_text_secondary))
                    }
                    if (cardCover != null && isGridMode) {
                        ColorblindPalette.applyGridSelectionBorder(cardCover, album.folderPath in _selectedPaths, hasFocus)
                    }
                }
                applyColors(itemView.hasFocus())
                itemView.setOnFocusChangeListener { _, hasFocus -> applyColors(hasFocus) }

                itemView.setOnKeyListener { _, keyCode, event ->
                    if (event.action == KeyEvent.ACTION_DOWN && keyCode == KeyEvent.KEYCODE_DPAD_UP) {
                        val pos = bindingAdapterPosition
                        val topRowThreshold = if (isGridMode) spanCount else 1
                        if (pos != RecyclerView.NO_POSITION && pos < topRowThreshold) {
                            return@setOnKeyListener onTopRowFocusUp?.invoke() ?: false
                        }
                    }
                    false
                }
            }
        }
    }
}
