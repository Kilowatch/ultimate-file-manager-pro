package za.kilowatch.ultimatefilemanager.recycle

import android.content.Context
import android.graphics.Color
import android.graphics.drawable.ColorDrawable
import android.view.LayoutInflater
import android.view.View
import android.widget.ImageView
import android.widget.TextView
import android.widget.Toast
import com.google.android.material.button.MaterialButton
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import za.kilowatch.ultimatefilemanager.R
import za.kilowatch.ultimatefilemanager.util.DeviceUtils

/**
 * Target folder descriptor for Delete Rules prompting.
 */
data class FolderDeleteRuleTarget(
    val scopeKey: String,
    val folderPath: String,
    val displayName: String,
    val storageLabel: String
)

/**
 * UFMStandard glass dialog controller for configuring Per-Folder Deletion Rules.
 * Supports single-folder prompting and sequential multi-folder prompting (1 of N) with Skip & Cancel.
 */
object FolderDeleteRuleDialogHelper {

    fun showForFolders(
        context: Context,
        targets: List<FolderDeleteRuleTarget>,
        onComplete: (wasCancelled: Boolean) -> Unit
    ) {
        if (targets.isEmpty()) {
            onComplete(false)
            return
        }
        showAtIndex(context, targets, 0, onComplete)
    }

    private fun showAtIndex(
        context: Context,
        targets: List<FolderDeleteRuleTarget>,
        index: Int,
        onComplete: (wasCancelled: Boolean) -> Unit
    ) {
        if (index >= targets.size) {
            onComplete(false)
            return
        }

        val target = targets[index]
        val isMulti = targets.size > 1
        val isLast = index == targets.lastIndex
        val isTv = DeviceUtils.isTvDevice(context)

        val layoutRes = if (isTv) R.layout.dialog_folder_delete_rule_tv else R.layout.dialog_folder_delete_rule
        val view = LayoutInflater.from(context).inflate(layoutRes, null)

        val txtProgress = view.findViewById<TextView>(R.id.txtProgress)
        val txtFolderName = view.findViewById<TextView>(R.id.txtFolderName)
        val txtFolderPath = view.findViewById<TextView>(R.id.txtFolderPath)
        val txtCurrentStatus = view.findViewById<TextView>(R.id.txtCurrentStatus)
        val txtInheritSubtitle = view.findViewById<TextView>(R.id.txtInheritSubtitle)

        val cardRecycle = view.findViewById<View>(R.id.cardOptRecycleBin)
        val cardPermanent = view.findViewById<View>(R.id.cardOptPermanent)
        val cardInherit = view.findViewById<View>(R.id.cardOptInherit)

        val imgCheckRecycle = view.findViewById<ImageView>(R.id.imgCheckRecycleBin)
        val imgCheckPermanent = view.findViewById<ImageView>(R.id.imgCheckPermanent)
        val imgCheckInherit = view.findViewById<ImageView>(R.id.imgCheckInherit)

        val btnSave = view.findViewById<MaterialButton>(R.id.btnSave)
        val btnSkip = view.findViewById<MaterialButton>(R.id.btnSkip)
        val btnCancel = view.findViewById<MaterialButton>(R.id.btnCancel)

        if (isMulti) {
            txtProgress.visibility = View.VISIBLE
            txtProgress.text = context.getString(R.string.folder_delete_rules_progress, index + 1, targets.size)
            btnSkip.visibility = View.VISIBLE
            btnSave.text = context.getString(
                if (isLast) R.string.folder_delete_rules_btn_save else R.string.folder_delete_rules_btn_next
            )
        } else {
            txtProgress.visibility = View.GONE
            btnSkip.visibility = View.GONE
            btnSave.text = context.getString(R.string.folder_delete_rules_btn_save)
        }

        val normPath = FolderDeleteRuleResolver.normalizePath(target.folderPath)
        txtFolderName.text = target.displayName.ifBlank { normPath.substringAfterLast('/').ifEmpty { normPath } }
        txtFolderPath.text = if (target.storageLabel.isNotBlank()) {
            "${target.storageLabel} • $normPath"
        } else {
            normPath
        }

        val currentEffective = FolderDeleteRuleResolver.resolveEffectiveBehavior(
            scopeKey = target.scopeKey,
            folderPath = normPath,
            rules = FolderDeleteRulesManager.getAllRules(context),
            globalRecycleBinEnabled = RecycleBinSettingsManager.isEnabled(context)
        )
        val behaviorLabel = formatBehaviorLabel(context, currentEffective.effectiveBehavior)
        txtCurrentStatus.text = when (currentEffective.source) {
            DeleteRuleSource.EXPLICIT ->
                context.getString(R.string.folder_delete_rules_current_explicit, behaviorLabel)
            DeleteRuleSource.INHERITED_FOLDER ->
                context.getString(
                    R.string.folder_delete_rules_current_inherited,
                    behaviorLabel,
                    currentEffective.matchedRule?.displayName ?: currentEffective.matchedRule?.folderPath.orEmpty()
                )
            DeleteRuleSource.GLOBAL_DEFAULT ->
                context.getString(R.string.folder_delete_rules_current_global, behaviorLabel)
        }

        val inherited = FolderDeleteRulesManager.resolveInheritedForFolder(context, target.scopeKey, normPath)
        val inheritedLabel = formatBehaviorLabel(context, inherited.effectiveBehavior)
        txtInheritSubtitle.text = context.getString(R.string.folder_delete_rules_opt_inherit_desc, inheritedLabel)

        var selectedBehavior = FolderDeleteRulesManager.getExplicitRule(context, target.scopeKey, normPath)

        fun updateSelectionUi() {
            imgCheckRecycle.visibility =
                if (selectedBehavior == FolderDeleteBehavior.RECYCLE_BIN) View.VISIBLE else View.INVISIBLE
            imgCheckPermanent.visibility =
                if (selectedBehavior == FolderDeleteBehavior.PERMANENT_DELETE) View.VISIBLE else View.INVISIBLE
            imgCheckInherit.visibility =
                if (selectedBehavior == FolderDeleteBehavior.INHERIT) View.VISIBLE else View.INVISIBLE

            cardRecycle.isSelected = selectedBehavior == FolderDeleteBehavior.RECYCLE_BIN
            cardPermanent.isSelected = selectedBehavior == FolderDeleteBehavior.PERMANENT_DELETE
            cardInherit.isSelected = selectedBehavior == FolderDeleteBehavior.INHERIT
        }
        updateSelectionUi()

        cardRecycle.setOnClickListener {
            selectedBehavior = FolderDeleteBehavior.RECYCLE_BIN
            updateSelectionUi()
        }
        cardPermanent.setOnClickListener {
            selectedBehavior = FolderDeleteBehavior.PERMANENT_DELETE
            updateSelectionUi()
        }
        cardInherit.setOnClickListener {
            selectedBehavior = FolderDeleteBehavior.INHERIT
            updateSelectionUi()
        }

        val dialog = MaterialAlertDialogBuilder(context, R.style.UFM_Dialog)
            .setView(view)
            .setCancelable(true)
            .create()

        var handled = false

        btnSave.setOnClickListener {
            handled = true
            FolderDeleteRulesManager.setRule(
                context = context,
                scopeKey = target.scopeKey,
                folderPath = normPath,
                displayName = target.displayName,
                storageLabel = target.storageLabel,
                behavior = selectedBehavior
            )
            if (!isMulti) {
                Toast.makeText(
                    context,
                    context.getString(R.string.folder_delete_rules_saved, txtFolderName.text),
                    Toast.LENGTH_SHORT
                ).show()
            }
            dialog.dismiss()
            showAtIndex(context, targets, index + 1, onComplete)
        }

        btnSkip.setOnClickListener {
            handled = true
            dialog.dismiss()
            showAtIndex(context, targets, index + 1, onComplete)
        }

        btnCancel.setOnClickListener {
            handled = true
            dialog.dismiss()
            onComplete(true)
        }

        dialog.setOnCancelListener {
            if (!handled) {
                handled = true
                onComplete(true)
            }
        }

        dialog.show()
        dialog.window?.setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
    }

    fun formatBehaviorLabel(context: Context, behavior: FolderDeleteBehavior): String {
        return when (behavior) {
            FolderDeleteBehavior.RECYCLE_BIN -> context.getString(R.string.folder_delete_rules_badge_recycle)
            FolderDeleteBehavior.PERMANENT_DELETE -> context.getString(R.string.folder_delete_rules_badge_permanent)
            FolderDeleteBehavior.INHERIT -> context.getString(R.string.folder_delete_rules_opt_inherit_title)
        }
    }
}
