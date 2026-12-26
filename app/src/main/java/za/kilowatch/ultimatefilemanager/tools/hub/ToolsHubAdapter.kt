package za.kilowatch.ultimatefilemanager.tools.hub

import android.view.KeyEvent
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.ImageView
import android.widget.TextView
import androidx.recyclerview.widget.DiffUtil
import androidx.recyclerview.widget.RecyclerView
import za.kilowatch.ultimatefilemanager.R
import za.kilowatch.ultimatefilemanager.tools.model.SearchableTool

sealed class ToolsHubRow {
    data class SectionHeader(val title: String) : ToolsHubRow()
    data class ToolCard(val tool: SearchableTool, val isRecent: Boolean = false) : ToolsHubRow()
}

class ToolsHubAdapter(
    private val isTv: Boolean,
    private val spanCount: Int = 3,
    private val onTopRowFocusUp: (() -> Boolean)? = null,
    private val onToolClicked: (SearchableTool) -> Unit
) : RecyclerView.Adapter<RecyclerView.ViewHolder>() {

    companion object {
        const val TYPE_HEADER = 0
        const val TYPE_TOOL = 1
    }

    private val rows = mutableListOf<ToolsHubRow>()

    fun submitRows(newRows: List<ToolsHubRow>) {
        val diff = DiffUtil.calculateDiff(object : DiffUtil.Callback() {
            override fun getOldListSize(): Int = rows.size
            override fun getNewListSize(): Int = newRows.size
            override fun areItemsTheSame(oldPos: Int, newPos: Int): Boolean {
                val o = rows[oldPos]
                val n = newRows[newPos]
                return when {
                    o is ToolsHubRow.SectionHeader && n is ToolsHubRow.SectionHeader -> o.title == n.title
                    o is ToolsHubRow.ToolCard && n is ToolsHubRow.ToolCard ->
                        o.isRecent == n.isRecent && o.tool.definition.id == n.tool.definition.id
                    else -> false
                }
            }
            override fun areContentsTheSame(oldPos: Int, newPos: Int): Boolean = rows[oldPos] == newRows[newPos]
        })
        rows.clear()
        rows.addAll(newRows)
        diff.dispatchUpdatesTo(this)
    }

    override fun getItemViewType(position: Int): Int = when (rows[position]) {
        is ToolsHubRow.SectionHeader -> TYPE_HEADER
        is ToolsHubRow.ToolCard -> TYPE_TOOL
    }

    override fun getItemCount(): Int = rows.size

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): RecyclerView.ViewHolder {
        val inflater = LayoutInflater.from(parent.context)
        return when (viewType) {
            TYPE_HEADER -> {
                val layout = if (isTv) R.layout.item_tool_section_header_tv else R.layout.item_tool_section_header
                HeaderVH(inflater.inflate(layout, parent, false))
            }
            else -> {
                val layout = if (isTv) R.layout.item_tool_card_tv else R.layout.item_tool_card
                ToolVH(inflater.inflate(layout, parent, false))
            }
        }
    }

    private fun isInFirstToolRow(adapterPos: Int): Boolean {
        if (adapterPos < 0 || adapterPos >= rows.size) return false
        if (rows[adapterPos] !is ToolsHubRow.ToolCard) return false
        var headersSeen = 0
        var toolsBefore = 0
        for (i in 0 until adapterPos) {
            when (rows[i]) {
                is ToolsHubRow.SectionHeader -> {
                    headersSeen++
                    if (headersSeen > 1) return false
                }
                is ToolsHubRow.ToolCard -> {
                    toolsBefore++
                    if (toolsBefore >= spanCount) return false
                }
            }
        }
        return true
    }

    override fun onBindViewHolder(holder: RecyclerView.ViewHolder, position: Int) {
        when (val row = rows[position]) {
            is ToolsHubRow.SectionHeader -> {
                (holder as HeaderVH).txtHeader.text = row.title
            }
            is ToolsHubRow.ToolCard -> {
                val vh = holder as ToolVH
                val tool = row.tool
                vh.imgIcon.setImageResource(tool.definition.iconRes)
                vh.txtTitle.text = tool.title
                vh.txtDesc.text = tool.subtitle
                vh.txtTvBadge?.visibility = if (isTv && !tool.definition.tvSupported) View.VISIBLE else View.GONE
                vh.itemView.contentDescription = "${tool.title}. ${tool.subtitle}"
                vh.itemView.setOnClickListener { onToolClicked(tool) }
                if (isTv && onTopRowFocusUp != null) {
                    vh.itemView.setOnKeyListener { _, keyCode, event ->
                        if (event.action == KeyEvent.ACTION_DOWN && keyCode == KeyEvent.KEYCODE_DPAD_UP) {
                            val pos = vh.bindingAdapterPosition
                            if (pos != RecyclerView.NO_POSITION && isInFirstToolRow(pos)) {
                                return@setOnKeyListener onTopRowFocusUp.invoke()
                            }
                        }
                        false
                    }
                } else {
                    vh.itemView.setOnKeyListener(null)
                }
            }
        }
    }

    class HeaderVH(view: View) : RecyclerView.ViewHolder(view) {
        val txtHeader: TextView = view.findViewById(R.id.txtSectionHeader)
    }

    class ToolVH(view: View) : RecyclerView.ViewHolder(view) {
        val imgIcon: ImageView = view.findViewById(R.id.imgToolIcon)
        val txtTitle: TextView = view.findViewById(R.id.txtToolTitle)
        val txtDesc: TextView = view.findViewById(R.id.txtToolDesc)
        val txtTvBadge: TextView? = view.findViewById(R.id.txtTvBadge)
    }
}
