package za.kilowatch.ultimatefilemanager.recycle

import android.content.res.ColorStateList
import android.util.TypedValue
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.ImageView
import android.widget.TextView
import androidx.recyclerview.widget.DiffUtil
import androidx.recyclerview.widget.ListAdapter
import androidx.recyclerview.widget.RecyclerView
import za.kilowatch.ultimatefilemanager.R

class FolderDeleteRulesAdapter(
    private val isTv: Boolean,
    private val onEditRule: (FolderDeleteRule) -> Unit,
    private val onRemoveRule: (FolderDeleteRule) -> Unit
) : ListAdapter<FolderDeleteRule, FolderDeleteRulesAdapter.RuleViewHolder>(DIFF_CALLBACK) {

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): RuleViewHolder {
        val layoutRes = if (isTv) R.layout.item_folder_delete_rule_tv else R.layout.item_folder_delete_rule
        val view = LayoutInflater.from(parent.context).inflate(layoutRes, parent, false)
        return RuleViewHolder(view)
    }

    override fun onBindViewHolder(holder: RuleViewHolder, position: Int) {
        holder.bind(getItem(position))
    }

    inner class RuleViewHolder(itemView: View) : RecyclerView.ViewHolder(itemView) {
        private val cardRuleItem: View = itemView.findViewById(R.id.cardRuleItem)
        private val txtFolderName: TextView = itemView.findViewById(R.id.txtFolderName)
        private val txtFolderPath: TextView = itemView.findViewById(R.id.txtFolderPath)
        private val imgRuleBadgeIcon: ImageView = itemView.findViewById(R.id.imgRuleBadgeIcon)
        private val txtRuleBadge: TextView = itemView.findViewById(R.id.txtRuleBadge)
        private val btnRemoveRule: View = itemView.findViewById(R.id.btnRemoveRule)

        fun bind(rule: FolderDeleteRule) {
            val ctx = itemView.context
            txtFolderName.text = rule.displayName
            txtFolderPath.text = if (rule.storageLabel.isNotBlank()) {
                "${rule.storageLabel} • ${rule.folderPath}"
            } else {
                rule.folderPath
            }

            val isPermanent = rule.behavior == FolderDeleteBehavior.PERMANENT_DELETE
            val attrRes = if (isPermanent) R.attr.ufmDenied else androidx.appcompat.R.attr.colorPrimary
            val tv = TypedValue()
            val badgeColor = if (ctx.theme.resolveAttribute(attrRes, tv, true)) {
                tv.data
            } else {
                ctx.getColor(if (isTv) R.color.tv_text_primary else R.color.mobile_text_primary)
            }

            txtRuleBadge.text = FolderDeleteRuleDialogHelper.formatBehaviorLabel(ctx, rule.behavior)
            txtRuleBadge.setTextColor(badgeColor)
            imgRuleBadgeIcon.imageTintList = ColorStateList.valueOf(badgeColor)

            cardRuleItem.setOnClickListener { onEditRule(rule) }
            btnRemoveRule.setOnClickListener { onRemoveRule(rule) }
        }
    }

    companion object {
        private val DIFF_CALLBACK = object : DiffUtil.ItemCallback<FolderDeleteRule>() {
            override fun areItemsTheSame(oldItem: FolderDeleteRule, newItem: FolderDeleteRule): Boolean {
                return oldItem.scopeKey == newItem.scopeKey && oldItem.folderPath == newItem.folderPath
            }

            override fun areContentsTheSame(oldItem: FolderDeleteRule, newItem: FolderDeleteRule): Boolean {
                return oldItem == newItem
            }
        }
    }
}
