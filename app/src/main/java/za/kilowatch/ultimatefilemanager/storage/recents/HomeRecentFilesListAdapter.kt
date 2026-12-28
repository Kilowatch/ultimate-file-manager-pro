package za.kilowatch.ultimatefilemanager.storage.recents

import android.content.Context
import android.text.format.DateUtils
import android.text.format.Formatter
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.ImageView
import android.widget.TextView
import androidx.recyclerview.widget.DiffUtil
import androidx.recyclerview.widget.ListAdapter
import androidx.recyclerview.widget.RecyclerView
import kotlinx.coroutines.CoroutineScope
import za.kilowatch.ultimatefilemanager.R
import za.kilowatch.ultimatefilemanager.indexing.recents.RecentFileItem

/**
 * Shared callbacks for interactive actions inside both the Modern Categorized Recent Files
 * category and the Custom Canvas Recent Files bento card.
 */
data class HomeRecentFilesCallbacks(
    val onFileClick: (RecentFileItem, View?) -> Unit,
    val onViewAllClick: () -> Unit,
    val onGrantPermissionClick: () -> Unit,
    val onOpenSettingsClick: () -> Unit
)

/**
 * Shared view binder used by both inline rows (<= [HOME_RECENTS_INLINE_THRESHOLD] items)
 * and [HomeRecentFilesListAdapter.ViewHolder] (> [HOME_RECENTS_INLINE_THRESHOLD] items).
 */
fun bindHomeRecentFileViews(
    context: Context,
    divider: View?,
    imgThumb: ImageView?,
    imgFallbackIcon: ImageView?,
    txtName: TextView?,
    txtMeta: TextView?,
    item: RecentFileItem,
    showTopDivider: Boolean,
    scope: CoroutineScope?,
    primaryTextColor: Int? = null,
    secondaryTextColor: Int? = null
) {
    divider?.visibility = if (showTopDivider) View.VISIBLE else View.GONE
    txtName?.text = item.displayName
    if (primaryTextColor != null) {
        txtName?.setTextColor(primaryTextColor)
    }

    val meta = formatHomeRecentMeta(context, item)
    if (meta.isNotEmpty()) {
        txtMeta?.text = meta
        if (secondaryTextColor != null) {
            txtMeta?.setTextColor(secondaryTextColor)
        }
        txtMeta?.visibility = View.VISIBLE
    } else {
        txtMeta?.text = ""
        txtMeta?.visibility = View.GONE
    }

    if (imgThumb != null) {
        HomeRecentThumbnailLoader.load(context, imgThumb, imgFallbackIcon, item, scope)
    }
}

/**
 * Convenience binder for directly inflated inline rows inside `layoutCategoryItems`.
 */
fun bindHomeRecentFileRow(
    rowView: View,
    item: RecentFileItem,
    showTopDivider: Boolean,
    scope: CoroutineScope?,
    onClick: ((RecentFileItem, View?) -> Unit)?
) {
    val imgThumb = rowView.findViewById<ImageView?>(R.id.imgRecentThumb)
    val imgFallback = rowView.findViewById<ImageView?>(R.id.imgRecentFallbackIcon)
    bindHomeRecentFileViews(
        context = rowView.context,
        divider = rowView.findViewById(R.id.dividerRecentRow),
        imgThumb = imgThumb,
        imgFallbackIcon = imgFallback,
        txtName = rowView.findViewById(R.id.txtRecentFileName),
        txtMeta = rowView.findViewById(R.id.txtRecentFileMeta),
        item = item,
        showTopDivider = showTopDivider,
        scope = scope
    )
    rowView.setOnClickListener {
        onClick?.invoke(item, imgThumb)
    }
}

private fun formatHomeRecentMeta(context: Context, item: RecentFileItem): String {
    val sizePart = if (item.sizeBytes >= 0L) {
        Formatter.formatShortFileSize(context, item.sizeBytes)
    } else {
        ""
    }
    val datePart = if (item.lastModified > 0L) {
        DateUtils.getRelativeTimeSpanString(
            item.lastModified,
            System.currentTimeMillis(),
            DateUtils.MINUTE_IN_MILLIS,
            DateUtils.FORMAT_ABBREV_RELATIVE
        ).toString()
    } else {
        ""
    }
    return when {
        sizePart.isNotEmpty() && datePart.isNotEmpty() -> "$sizePart • $datePart"
        sizePart.isNotEmpty() -> sizePart
        datePart.isNotEmpty() -> datePart
        else -> ""
    }
}

/**
 * Cancels any active thumbnail loads on home-recent child views inside [container] before clearing
 * or recycling, skipping unrelated regular category tile views.
 */
fun cancelHomeRecentThumbnailsIn(container: ViewGroup) {
    for (i in 0 until container.childCount) {
        val child = container.getChildAt(i)
        when (child.id) {
            R.id.cardHomeRecentFile -> {
                child.findViewById<ImageView?>(R.id.imgRecentThumb)?.let {
                    HomeRecentThumbnailLoader.cancel(it)
                }
            }
            R.id.containerHomeRecentList -> {
                val innerRv = child.findViewById<RecyclerView?>(R.id.recyclerHomeRecentFiles)
                if (innerRv != null) {
                    for (j in 0 until innerRv.childCount) {
                        innerRv.getChildAt(j)
                            .findViewById<ImageView?>(R.id.imgRecentThumb)
                            ?.let { HomeRecentThumbnailLoader.cancel(it) }
                    }
                    innerRv.adapter = null
                }
            }
        }
    }
}

/**
 * Recycling adapter used inside the bounded-height Recent Files category container
 * when more than [HOME_RECENTS_INLINE_THRESHOLD] recent files are configured.
 */
class HomeRecentFilesListAdapter(
    var scope: CoroutineScope?,
    var onItemClick: ((RecentFileItem, View?) -> Unit)?,
    var primaryTextColor: Int? = null,
    var secondaryTextColor: Int? = null,
    var onItemLongClick: (() -> Boolean)? = null
) : ListAdapter<RecentFileItem, HomeRecentFilesListAdapter.ViewHolder>(DIFF_CALLBACK) {

    inner class ViewHolder(itemView: View) : RecyclerView.ViewHolder(itemView) {
        val divider: View? = itemView.findViewById(R.id.dividerRecentRow)
        val imgThumb: ImageView? = itemView.findViewById(R.id.imgRecentThumb)
        val imgFallbackIcon: ImageView? = itemView.findViewById(R.id.imgRecentFallbackIcon)
        val txtName: TextView? = itemView.findViewById(R.id.txtRecentFileName)
        val txtMeta: TextView? = itemView.findViewById(R.id.txtRecentFileMeta)
        val imgChevron: ImageView? = itemView.findViewById(R.id.imgRecentChevron)
        var boundItem: RecentFileItem? = null

        init {
            itemView.setOnClickListener {
                val item = boundItem ?: return@setOnClickListener
                onItemClick?.invoke(item, imgThumb)
            }
            itemView.setOnLongClickListener {
                onItemLongClick?.invoke() ?: false
            }
        }
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): ViewHolder {
        val view = LayoutInflater.from(parent.context)
            .inflate(R.layout.item_home_recent_file, parent, false)
        return ViewHolder(view)
    }

    override fun onBindViewHolder(holder: ViewHolder, position: Int) {
        val item = getItem(position)
        holder.boundItem = item
        bindHomeRecentFileViews(
            context = holder.itemView.context,
            divider = holder.divider,
            imgThumb = holder.imgThumb,
            imgFallbackIcon = holder.imgFallbackIcon,
            txtName = holder.txtName,
            txtMeta = holder.txtMeta,
            item = item,
            showTopDivider = position > 0,
            scope = scope,
            primaryTextColor = primaryTextColor,
            secondaryTextColor = secondaryTextColor
        )
        secondaryTextColor?.let { color ->
            holder.imgChevron?.imageTintList = android.content.res.ColorStateList.valueOf(color)
        }
    }

    override fun onCurrentListChanged(
        previousList: MutableList<RecentFileItem>,
        currentList: MutableList<RecentFileItem>
    ) {
        super.onCurrentListChanged(previousList, currentList)
        // Ensure top hairline divider on positions 0..1 stays accurate after head inserts/removals
        if (previousList.firstOrNull()?.uriOrPath != currentList.firstOrNull()?.uriOrPath) {
            if (currentList.isNotEmpty()) notifyItemChanged(0)
            if (currentList.size > 1) notifyItemChanged(1)
        }
    }

    override fun onViewRecycled(holder: ViewHolder) {
        super.onViewRecycled(holder)
        holder.boundItem = null
        holder.imgThumb?.let { HomeRecentThumbnailLoader.cancel(it) }
    }

    companion object {
        private val DIFF_CALLBACK = object : DiffUtil.ItemCallback<RecentFileItem>() {
            override fun areItemsTheSame(oldItem: RecentFileItem, newItem: RecentFileItem): Boolean {
                return oldItem.uriOrPath == newItem.uriOrPath
            }

            override fun areContentsTheSame(oldItem: RecentFileItem, newItem: RecentFileItem): Boolean {
                return oldItem == newItem
            }
        }
    }
}
