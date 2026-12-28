package za.kilowatch.ultimatefilemanager.viewer.swipecleaner

import android.content.Context
import android.net.Uri
import android.text.format.Formatter
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.ImageView
import android.widget.TextView
import androidx.recyclerview.widget.RecyclerView
import coil3.SingletonImageLoader
import coil3.request.ImageRequest
import coil3.request.allowHardware
import coil3.request.error
import coil3.request.placeholder
import coil3.request.target
import za.kilowatch.ultimatefilemanager.R
import za.kilowatch.ultimatefilemanager.storage.SafTreeManager
import java.io.File

/**
 * Adapter for [SwipeCleanerReviewActivity] supporting both Grid and List view modes
 * with always-visible thumbnails (Coil 3 image & video frame decoding) and per-item removal.
 */
class SwipeCleanerReviewAdapter(
    private val context: Context,
    private var isGridMode: Boolean,
    private val onRemoveItem: (SwipeCleanerItem) -> Unit
) : RecyclerView.Adapter<SwipeCleanerReviewAdapter.ReviewViewHolder>() {

    companion object {
        private const val VIEW_TYPE_LIST = 0
        private const val VIEW_TYPE_GRID = 1
    }

    private val items = mutableListOf<SwipeCleanerItem>()

    fun submitList(newItems: List<SwipeCleanerItem>) {
        items.clear()
        items.addAll(newItems)
        notifyDataSetChanged()
    }

    fun setGridMode(grid: Boolean) {
        if (isGridMode == grid) return
        isGridMode = grid
        notifyDataSetChanged()
    }

    override fun getItemViewType(position: Int): Int =
        if (isGridMode) VIEW_TYPE_GRID else VIEW_TYPE_LIST

    override fun getItemCount(): Int = items.size

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): ReviewViewHolder {
        val layoutRes = if (viewType == VIEW_TYPE_GRID) {
            R.layout.item_swipe_cleaner_review_grid
        } else {
            R.layout.item_swipe_cleaner_review_list
        }
        val view = LayoutInflater.from(parent.context).inflate(layoutRes, parent, false)
        return ReviewViewHolder(view)
    }

    override fun onBindViewHolder(holder: ReviewViewHolder, position: Int) {
        holder.bind(items[position])
    }

    inner class ReviewViewHolder(itemView: View) : RecyclerView.ViewHolder(itemView) {
        private val imgThumb: ImageView = itemView.findViewById(R.id.imgThumb)
        private val imgVideoBadge: ImageView = itemView.findViewById(R.id.imgVideoBadge)
        private val txtName: TextView = itemView.findViewById(R.id.txtName)
        private val txtSize: TextView = itemView.findViewById(R.id.txtSize)
        private val btnRemove: View = itemView.findViewById(R.id.btnRemove)

        fun bind(item: SwipeCleanerItem) {
            txtName.text = item.displayName
            txtSize.text = if (item.sizeBytes > 0L) {
                Formatter.formatShortFileSize(context, item.sizeBytes)
            } else {
                ""
            }
            imgVideoBadge.visibility = if (item.isVideo) View.VISIBLE else View.GONE

            val fallbackRes = if (item.isVideo) R.drawable.ic_photo_video else R.drawable.ic_photo_video
            val data: Any? = when {
                item.isSaf -> SafTreeManager.getDocumentUriForPath(context, item.id) ?: Uri.parse(item.id)
                item.isLocal -> File(item.id)
                else -> null
            }

            if (data != null) {
                val targetPx = if (isGridMode) 360 else 168
                val request = ImageRequest.Builder(context)
                    .data(data)
                    .size(targetPx, targetPx)
                    .allowHardware(false)
                    .placeholder(fallbackRes)
                    .error(fallbackRes)
                    .target(imgThumb)
                    .build()
                SingletonImageLoader.get(context).enqueue(request)
            } else {
                imgThumb.setImageResource(fallbackRes)
            }

            btnRemove.setOnClickListener {
                onRemoveItem(item)
            }
        }
    }
}
