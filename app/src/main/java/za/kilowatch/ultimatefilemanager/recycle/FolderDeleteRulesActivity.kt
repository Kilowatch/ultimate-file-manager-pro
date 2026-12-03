package za.kilowatch.ultimatefilemanager.recycle

import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.drawable.ColorDrawable
import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.widget.ImageView
import android.widget.TextView
import android.widget.Toast
import androidx.activity.enableEdgeToEdge
import androidx.appcompat.app.AppCompatActivity
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.google.android.material.button.MaterialButton
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import za.kilowatch.ultimatefilemanager.R
import za.kilowatch.ultimatefilemanager.settings.ColorblindPalette
import za.kilowatch.ultimatefilemanager.settings.LocaleHelper
import za.kilowatch.ultimatefilemanager.settings.ThemeHelper
import za.kilowatch.ultimatefilemanager.util.DeviceUtils

/**
 * Centralized management screen for viewing, editing, removing, and clearing
 * all Per-Folder Deletion Rules.
 *
 * Supports both Mobile (frosted glass) and Android TV (D-pad focus) layouts.
 */
class FolderDeleteRulesActivity : AppCompatActivity() {

    private var isTv = false

    private lateinit var recyclerRules: RecyclerView
    private lateinit var layoutEmpty: View
    private lateinit var cardInfo: View
    private lateinit var btnClearAll: View
    private lateinit var txtSubtitle: TextView
    private lateinit var adapter: FolderDeleteRulesAdapter

    override fun attachBaseContext(newBase: Context) {
        super.attachBaseContext(LocaleHelper.wrap(newBase))
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        ThemeHelper.applyTheme(this)
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()

        isTv = DeviceUtils.isTvDevice(this)
        setContentView(
            if (isTv) R.layout.activity_folder_delete_rules_tv
            else R.layout.activity_folder_delete_rules
        )

        ViewCompat.setOnApplyWindowInsetsListener(findViewById(R.id.main)) { v, insets ->
            val systemBars = insets.getInsets(WindowInsetsCompat.Type.systemBars())
            val tvPad = if (isTv) (27 * resources.displayMetrics.density).toInt() else 0
            v.setPadding(
                systemBars.left + tvPad,
                systemBars.top + tvPad,
                systemBars.right + tvPad,
                systemBars.bottom + tvPad
            )
            insets
        }

        setupHeader()
        setupRecycler()
    }

    override fun onResume() {
        super.onResume()
        loadRules()
    }

    private fun setupHeader() {
        val btnBack = findViewById<ImageView?>(R.id.btnBack)
        btnBack?.setOnClickListener { finish() }

        btnClearAll = findViewById(R.id.btnClearAll)
        btnClearAll.setOnClickListener { showClearAllDialog() }

        txtSubtitle = findViewById(R.id.txtSubtitle)

        if (isTv) {
            val whiteCsl = ColorStateList.valueOf(getColor(R.color.tv_text_primary))
            val focusTextCsl = ColorStateList.valueOf(ColorblindPalette.focusFillText(this))
            listOf(btnBack, btnClearAll as? ImageView).forEach { btn ->
                btn?.imageTintList = whiteCsl
                btn?.setOnFocusChangeListener { _, hasFocus ->
                    btn.imageTintList = if (hasFocus) focusTextCsl else whiteCsl
                }
            }
        }
    }

    private fun setupRecycler() {
        cardInfo = findViewById(R.id.cardInfo)
        recyclerRules = findViewById(R.id.recyclerRules)
        layoutEmpty = findViewById(R.id.layoutEmpty)

        recyclerRules.layoutManager = LinearLayoutManager(this)
        adapter = FolderDeleteRulesAdapter(
            isTv = isTv,
            onEditRule = { rule ->
                FolderDeleteRuleDialogHelper.showForFolders(
                    context = this,
                    targets = listOf(
                        FolderDeleteRuleTarget(
                            scopeKey = rule.scopeKey,
                            folderPath = rule.folderPath,
                            displayName = rule.displayName,
                            storageLabel = rule.storageLabel
                        )
                    ),
                    onComplete = { loadRules() }
                )
            },
            onRemoveRule = { rule -> showRemoveRuleDialog(rule) }
        )
        recyclerRules.adapter = adapter
    }

    private fun loadRules() {
        val rules = FolderDeleteRulesManager.getAllRules(this)
        adapter.submitList(rules)

        txtSubtitle.text = when (rules.size) {
            0 -> getString(R.string.folder_delete_rules_subtitle_none)
            1 -> getString(R.string.folder_delete_rules_subtitle_one)
            else -> getString(R.string.folder_delete_rules_subtitle_many, rules.size)
        }

        val hasRules = rules.isNotEmpty()
        recyclerRules.visibility = if (hasRules) View.VISIBLE else View.GONE
        layoutEmpty.visibility = if (hasRules) View.GONE else View.VISIBLE
        btnClearAll.visibility = if (hasRules) View.VISIBLE else View.GONE
    }

    private fun showRemoveRuleDialog(rule: FolderDeleteRule) {
        val layoutRes = if (isTv) R.layout.dialog_file_delete_confirm_tv else R.layout.dialog_file_delete_confirm
        val view = LayoutInflater.from(this).inflate(layoutRes, null)

        val dialog = MaterialAlertDialogBuilder(this, R.style.UFM_Dialog)
            .setView(view)
            .create()

        view.findViewById<TextView>(R.id.txtTitle)?.text = getString(R.string.folder_delete_rules_remove_title)
        view.findViewById<TextView>(R.id.txtDeleteMessage)?.text =
            getString(R.string.folder_delete_rules_remove_msg, rule.displayName)
        view.findViewById<MaterialButton>(R.id.btnDeleteConfirm)?.apply {
            text = getString(R.string.delete_confirm)
            setOnClickListener {
                dialog.dismiss()
                FolderDeleteRulesManager.removeRule(this@FolderDeleteRulesActivity, rule.scopeKey, rule.folderPath)
                Toast.makeText(
                    this@FolderDeleteRulesActivity,
                    getString(R.string.folder_delete_rules_removed),
                    Toast.LENGTH_SHORT
                ).show()
                loadRules()
            }
        }
        view.findViewById<View>(R.id.btnCancel)?.setOnClickListener { dialog.dismiss() }

        dialog.show()
        dialog.window?.setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
    }

    private fun showClearAllDialog() {
        val count = FolderDeleteRulesManager.getRuleCount(this)
        if (count == 0) return

        val layoutRes = if (isTv) R.layout.dialog_file_delete_confirm_tv else R.layout.dialog_file_delete_confirm
        val view = LayoutInflater.from(this).inflate(layoutRes, null)

        val dialog = MaterialAlertDialogBuilder(this, R.style.UFM_Dialog)
            .setView(view)
            .create()

        view.findViewById<TextView>(R.id.txtTitle)?.text = getString(R.string.folder_delete_rules_clear_all_title)
        view.findViewById<TextView>(R.id.txtDeleteMessage)?.text =
            getString(R.string.folder_delete_rules_clear_all_msg, count)
        view.findViewById<MaterialButton>(R.id.btnDeleteConfirm)?.apply {
            text = getString(R.string.delete_confirm)
            setOnClickListener {
                dialog.dismiss()
                FolderDeleteRulesManager.clearAllRules(this@FolderDeleteRulesActivity)
                Toast.makeText(
                    this@FolderDeleteRulesActivity,
                    getString(R.string.folder_delete_rules_cleared),
                    Toast.LENGTH_SHORT
                ).show()
                loadRules()
            }
        }
        view.findViewById<View>(R.id.btnCancel)?.setOnClickListener { dialog.dismiss() }

        dialog.show()
        dialog.window?.setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
    }
}
