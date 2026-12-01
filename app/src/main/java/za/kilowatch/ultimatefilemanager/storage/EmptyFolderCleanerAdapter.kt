package za.kilowatch.ultimatefilemanager.storage

import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.CheckBox
import android.widget.ImageView
import android.widget.TextView
import androidx.recyclerview.widget.DiffUtil
import androidx.recyclerview.widget.ListAdapter
import androidx.recyclerview.widget.RecyclerView
import za.kilowatch.ultimatefilemanager.R

data class EmptyFolderRowItem(
    val candidate: EmptyFolderCandidate,
    val isSelected: Boolean
)

/**
 * RecyclerView adapter for Empty Folder Cleaner candidate rows (Mobile & Android TV).
 * Tapping a row (or pressing TV D-pad Select) toggles selection; the secondary inspect icon
 * opens the folder in the browser.
 */
class EmptyFolderCleanerAdapter(
    private val isTv: Boolean,
    private val onToggle: (EmptyFolderCandidate) -> Unit,
    private val onInspect: (EmptyFolderCandidate) -> Unit
) : ListAdapter<EmptyFolderRowItem, EmptyFolderCleanerAdapter.ViewHolder>(DIFF_CALLBACK) {

    class ViewHolder(view: View) : RecyclerView.ViewHolder(view) {
        val cardRow: View = view.findViewById(R.id.cardEmptyFolder)
        val checkSelected: CheckBox = view.findViewById(R.id.checkSelected)
        val txtFolderName: TextView = view.findViewById(R.id.txtFolderName)
        val txtKindBadge: TextView = view.findViewById(R.id.txtKindBadge)
        val txtFolderPath: TextView = view.findViewById(R.id.txtFolderPath)
        val btnInspect: ImageView = view.findViewById(R.id.btnInspect)
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): ViewHolder {
        val layoutRes = if (isTv) R.layout.item_empty_folder_tv else R.layout.item_empty_folder
        val view = LayoutInflater.from(parent.context).inflate(layoutRes, parent, false)
        return ViewHolder(view)
    }

    override fun onBindViewHolder(holder: ViewHolder, position: Int) {
        val item = getItem(position)
        val candidate = item.candidate
        val ctx = holder.itemView.context

        holder.checkSelected.isChecked = item.isSelected
        holder.txtFolderName.text = candidate.name
        holder.txtFolderPath.text = candidate.path
        holder.txtKindBadge.text = when (candidate.kind) {
            EmptyFolderKind.EMPTY -> ctx.getString(R.string.empty_cleaner_badge_empty)
            EmptyFolderKind.NOMEDIA_ONLY -> ctx.getString(R.string.empty_cleaner_badge_nomedia)
            EmptyFolderKind.NESTED_EMPTY -> ctx.getString(R.string.empty_cleaner_badge_nested)
        }

        holder.cardRow.setOnClickListener { onToggle(candidate) }
        holder.cardRow.setOnLongClickListener {
            onInspect(candidate)
            true
        }
        holder.btnInspect.setOnClickListener { onInspect(candidate) }
    }

    companion object {
        private val DIFF_CALLBACK = object : DiffUtil.ItemCallback<EmptyFolderRowItem>() {
            override fun areItemsTheSame(oldItem: EmptyFolderRowItem, newItem: EmptyFolderRowItem): Boolean {
                return oldItem.candidate.path == newItem.candidate.path
            }

            override fun areContentsTheSame(oldItem: EmptyFolderRowItem, newItem: EmptyFolderRowItem): Boolean {
                return oldItem == newItem
            }
        }
    }
}
