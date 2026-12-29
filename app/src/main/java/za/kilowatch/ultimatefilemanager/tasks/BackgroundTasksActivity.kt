package za.kilowatch.ultimatefilemanager.tasks

import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.graphics.drawable.ColorDrawable
import android.os.Bundle
import android.text.format.Formatter
import android.view.LayoutInflater
import android.view.View
import android.view.WindowManager
import android.widget.Button
import android.widget.CheckBox
import android.widget.LinearLayout
import android.widget.TextView
import androidx.activity.enableEdgeToEdge
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import kotlinx.coroutines.launch
import za.kilowatch.ultimatefilemanager.R
import za.kilowatch.ultimatefilemanager.settings.LocaleHelper
import za.kilowatch.ultimatefilemanager.settings.ThemeHelper
import za.kilowatch.ultimatefilemanager.util.DeviceUtils
import java.text.DateFormat
import java.util.Date

/**
 * Unified Background Tasks view page (Mobile + Android TV).
 * Displays active, paused, waiting-for-conflict, and session-history tasks across
 * Copy, Move, Delete, Extract, Compress, Network transfers, HTTP downloads, and Vault.
 */
class BackgroundTasksActivity : AppCompatActivity() {

    private var isTv: Boolean = false
    private var pendingFocusTaskId: String? = null
    private var hasShownFocusedConflict: Boolean = false

    private var activeDialog: AlertDialog? = null
    private var activeConflictTaskId: String? = null

    private lateinit var rvTasks: RecyclerView
    private lateinit var emptyState: View
    private lateinit var tvHeaderSubtitle: TextView
    private lateinit var btnPauseAll: Button
    private lateinit var btnResumeAll: Button
    private lateinit var btnCancelAll: Button
    private lateinit var btnClearHistory: Button
    private lateinit var adapter: BackgroundTasksAdapter

    override fun attachBaseContext(newBase: Context) {
        super.attachBaseContext(LocaleHelper.wrap(newBase))
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        ThemeHelper.applyTheme(this)
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()

        isTv = DeviceUtils.isTvDevice(this)
        setContentView(if (isTv) R.layout.activity_background_tasks_tv else R.layout.activity_background_tasks)

        // Apply FLAG_SECURE immediately before STARTED if Vault tasks exist
        updateSecureFlag(BackgroundTaskRegistry.snapshot())

        val root = findViewById<View>(R.id.main)
        // TV XML already applies @dimen/tv_safe_horizontal (54dp) inside full-bleed header/bars,
        // so only apply system bar insets here to avoid double horizontal padding.
        ViewCompat.setOnApplyWindowInsetsListener(root) { v, insets ->
            val bars = insets.getInsets(WindowInsetsCompat.Type.systemBars())
            v.setPadding(bars.left, bars.top, bars.right, bars.bottom)
            insets
        }

        if (savedInstanceState != null) {
            pendingFocusTaskId = savedInstanceState.getString(STATE_PENDING_FOCUS_TASK_ID)
            hasShownFocusedConflict = savedInstanceState.getBoolean(STATE_HAS_SHOWN_CONFLICT, false)
        } else {
            pendingFocusTaskId = intent?.getStringExtra(EXTRA_FOCUS_TASK_ID)
        }

        bindViews()
        observeTasks()
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putString(STATE_PENDING_FOCUS_TASK_ID, pendingFocusTaskId)
        outState.putBoolean(STATE_HAS_SHOWN_CONFLICT, hasShownFocusedConflict)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        pendingFocusTaskId = intent.getStringExtra(EXTRA_FOCUS_TASK_ID)
        hasShownFocusedConflict = false
        val snapshot = BackgroundTaskRegistry.snapshot()
        adapter.submitList(BackgroundTaskOrdering.buildGroupedList(snapshot)) {
            handlePendingFocusIfReady(snapshot)
        }
    }

    override fun onDestroy() {
        dismissActiveDialog()
        if (::rvTasks.isInitialized) {
            rvTasks.adapter = null
        }
        super.onDestroy()
    }

    private fun dismissActiveDialog() {
        activeDialog?.let { if (it.isShowing) runCatching { it.dismiss() } }
        activeDialog = null
        activeConflictTaskId = null
    }

    private fun bindViews() {
        findViewById<View>(R.id.btnBack).setOnClickListener { finish() }
        tvHeaderSubtitle = findViewById(R.id.tvHeaderSubtitle)
        rvTasks = findViewById(R.id.rvTasks)
        emptyState = findViewById(R.id.emptyState)
        btnPauseAll = findViewById(R.id.btnPauseAll)
        btnResumeAll = findViewById(R.id.btnResumeAll)
        btnCancelAll = findViewById(R.id.btnCancelAll)
        btnClearHistory = findViewById(R.id.btnClearHistory)

        adapter = BackgroundTasksAdapter(
            isTv = isTv,
            onPause = { BackgroundTaskRegistry.pause(it.id) },
            onResume = { BackgroundTaskRegistry.resume(it.id) },
            onCancel = { showCancelConfirmation(it) },
            onResolveConflict = { showConflictDialog(it) },
            onRetry = { BackgroundTaskRegistry.retry(it.id) },
            onDismiss = { BackgroundTaskRegistry.dismiss(it.id) }
        )
        rvTasks.layoutManager = LinearLayoutManager(this)
        rvTasks.adapter = adapter
        rvTasks.itemAnimator = null

        btnPauseAll.setOnClickListener { BackgroundTaskRegistry.pauseAll() }
        btnResumeAll.setOnClickListener { BackgroundTaskRegistry.resumeAll() }
        btnCancelAll.setOnClickListener { showCancelAllConfirmation() }
        btnClearHistory.setOnClickListener { BackgroundTaskRegistry.clearHistory() }
    }

    private fun observeTasks() {
        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                BackgroundTaskRegistry.tasks.collect { tasks ->
                    updateSecureFlag(tasks)
                    // Auto-dismiss open conflict dialog if resolved or cancelled externally
                    val conflictId = activeConflictTaskId
                    if (conflictId != null) {
                        val current = tasks.firstOrNull { it.id == conflictId }
                        if (current == null || current.status != BackgroundTaskStatus.WAITING_CONFLICT) {
                            dismissActiveDialog()
                        }
                    }

                    val counts = BackgroundTaskOrdering.summarize(tasks)
                    updateBulkControls(counts)
                    updateSubtitle(counts)

                    val grouped = BackgroundTaskOrdering.buildGroupedList(tasks)
                    adapter.submitList(grouped) {
                        handlePendingFocusIfReady(tasks)
                    }

                    val isEmpty = tasks.isEmpty()
                    emptyState.visibility = if (isEmpty) View.VISIBLE else View.GONE
                    rvTasks.visibility = if (isEmpty) View.GONE else View.VISIBLE
                }
            }
        }
    }

    private fun updateSecureFlag(tasks: List<BackgroundTaskState>) {
        val hasVault = tasks.any { it.isVaultSensitive }
        if (hasVault) {
            window.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
        } else {
            window.clearFlags(WindowManager.LayoutParams.FLAG_SECURE)
        }
    }

    private fun setBulkButtonEnabled(button: Button, enabled: Boolean) {
        val hadFocus = button.hasFocus()
        button.isEnabled = enabled
        if (isTv) {
            button.isFocusable = enabled
            button.alpha = if (enabled) 1.0f else 0.45f
            if (hadFocus && !enabled) {
                listOf(btnPauseAll, btnResumeAll, btnCancelAll, btnClearHistory)
                    .firstOrNull { it.isEnabled }?.requestFocus()
                    ?: findViewById<View>(R.id.btnBack).requestFocus()
            }
        }
    }

    private fun updateBulkControls(counts: TaskSummaryCounts) {
        setBulkButtonEnabled(btnPauseAll, counts.pausableActiveCount > 0)
        setBulkButtonEnabled(btnResumeAll, counts.pausedCount > 0)
        setBulkButtonEnabled(btnCancelAll, counts.totalOngoing > 0)
        setBulkButtonEnabled(btnClearHistory, counts.historyCount > 0)
    }

    private fun updateSubtitle(counts: TaskSummaryCounts) {
        val parts = buildList {
            if (counts.conflictCount > 0) {
                add(getString(R.string.settings_background_tasks_subtitle_conflict, counts.conflictCount))
            }
            if (counts.activeCount > 0) {
                add(getString(R.string.settings_background_tasks_subtitle_active, counts.activeCount))
            }
            if (counts.pausedCount > 0) {
                add(getString(R.string.settings_background_tasks_subtitle_paused, counts.pausedCount))
            }
        }
        tvHeaderSubtitle.text = parts.joinToString(" • ")
            .ifBlank { getString(R.string.background_tasks_subtitle) }
    }

    private fun handlePendingFocusIfReady(tasks: List<BackgroundTaskState>) {
        val targetId = pendingFocusTaskId ?: return
        val pos = adapter.findPositionForTask(targetId)
        if (pos != RecyclerView.NO_POSITION) {
            rvTasks.scrollToPosition(pos)
            val target = tasks.firstOrNull { it.id == targetId }
            if (target != null && target.status == BackgroundTaskStatus.WAITING_CONFLICT && !hasShownFocusedConflict) {
                hasShownFocusedConflict = true
                showConflictDialog(target)
            } else if (isTv) {
                rvTasks.post {
                    rvTasks.findViewHolderForAdapterPosition(pos)?.itemView
                        ?.findViewById<View>(R.id.btnPrimaryAction)
                        ?.takeIf { it.visibility == View.VISIBLE && it.isEnabled }
                        ?.requestFocus()
                }
            }
            pendingFocusTaskId = null
        }
    }

    private fun showCancelConfirmation(task: BackgroundTaskState) {
        dismissActiveDialog()
        val safe = BackgroundTaskRedactor.redactIfNeeded(
            state = task,
            vaultUnlocked = BackgroundTaskRegistry.isVaultUnlocked(),
            forNotification = false,
            redactedTitle = getString(R.string.background_tasks_vault_redacted_title),
            redactedSubtitle = getString(R.string.background_tasks_vault_redacted_subtitle)
        )
        val view = LayoutInflater.from(this).inflate(R.layout.dialog_background_cancel_confirm, null)
        view.findViewById<TextView>(R.id.tvConfirmTitle).text = getString(R.string.background_tasks_cancel_title)
        view.findViewById<TextView>(R.id.tvConfirmMessage).text =
            getString(R.string.background_tasks_cancel_message, safe.title)

        val dialog = MaterialAlertDialogBuilder(this, R.style.UFM_Dialog)
            .setView(view)
            .create()

        view.findViewById<Button>(R.id.btnConfirmCancel).setOnClickListener {
            BackgroundTaskRegistry.cancel(task.id)
            dismissActiveDialog()
        }
        view.findViewById<Button>(R.id.btnKeepRunning).setOnClickListener {
            dismissActiveDialog()
        }
        dialog.setOnDismissListener {
            if (activeDialog === dialog) {
                activeDialog = null
                activeConflictTaskId = null
            }
        }

        activeDialog = dialog
        dialog.show()
        dialog.window?.let { win ->
            win.setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
            if (task.isVaultSensitive) {
                win.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
            }
        }
    }

    private fun showCancelAllConfirmation() {
        dismissActiveDialog()
        val view = LayoutInflater.from(this).inflate(R.layout.dialog_background_cancel_confirm, null)
        view.findViewById<TextView>(R.id.tvConfirmTitle).text = getString(R.string.background_tasks_cancel_all_title)
        view.findViewById<TextView>(R.id.tvConfirmMessage).text = getString(R.string.background_tasks_cancel_all_message)

        val dialog = MaterialAlertDialogBuilder(this, R.style.UFM_Dialog)
            .setView(view)
            .create()

        view.findViewById<Button>(R.id.btnConfirmCancel).setOnClickListener {
            BackgroundTaskRegistry.cancelAll()
            dismissActiveDialog()
        }
        view.findViewById<Button>(R.id.btnKeepRunning).setOnClickListener {
            dismissActiveDialog()
        }
        dialog.setOnDismissListener {
            if (activeDialog === dialog) {
                activeDialog = null
                activeConflictTaskId = null
            }
        }

        activeDialog = dialog
        dialog.show()
        dialog.window?.let { win ->
            win.setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
            if (BackgroundTaskRegistry.snapshot().any { it.isVaultSensitive }) {
                win.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
            }
        }
    }

    private fun showConflictDialog(task: BackgroundTaskState) {
        dismissActiveDialog()
        val safe = BackgroundTaskRedactor.redactIfNeeded(
            state = task,
            vaultUnlocked = BackgroundTaskRegistry.isVaultUnlocked(),
            forNotification = false,
            redactedTitle = getString(R.string.background_tasks_vault_redacted_title),
            redactedSubtitle = getString(R.string.background_tasks_vault_redacted_subtitle)
        )
        val conflict = safe.conflictInfo ?: return

        val view = LayoutInflater.from(this).inflate(R.layout.dialog_background_conflict, null)
        view.findViewById<TextView>(R.id.tvConflictMessage).text =
            getString(R.string.background_tasks_conflict_message, conflict.itemName)

        val tvSourceMeta = view.findViewById<TextView>(R.id.tvSourceMeta)
        val sourceDesc = formatConflictMeta(conflict.sourceSizeBytes, conflict.sourceModifiedMs)
        if (sourceDesc.isNotBlank()) {
            tvSourceMeta.visibility = View.VISIBLE
            tvSourceMeta.text = getString(R.string.background_tasks_conflict_source_meta, sourceDesc)
        }

        val tvDestMeta = view.findViewById<TextView>(R.id.tvDestMeta)
        val destDesc = formatConflictMeta(conflict.destSizeBytes, conflict.destModifiedMs)
        if (destDesc.isNotBlank()) {
            tvDestMeta.visibility = View.VISIBLE
            tvDestMeta.text = getString(R.string.background_tasks_conflict_dest_meta, destDesc)
        }

        val cardApplyAll = view.findViewById<LinearLayout>(R.id.cardApplyAll)
        val cbApplyAll = view.findViewById<android.widget.CompoundButton>(R.id.cbApplyAll)
        if (conflict.showApplyToAll) {
            cardApplyAll.visibility = View.VISIBLE
            fun syncChecked(checked: Boolean) {
                cbApplyAll.isChecked = checked
                cardApplyAll.isSelected = checked
                ViewCompat.setStateDescription(
                    cardApplyAll,
                    if (checked) getString(android.R.string.yes) else getString(android.R.string.no)
                )
            }
            syncChecked(cbApplyAll.isChecked)
            cardApplyAll.setOnClickListener {
                syncChecked(!cbApplyAll.isChecked)
            }
        } else {
            cardApplyAll.visibility = View.GONE
        }

        val dialog = MaterialAlertDialogBuilder(this, R.style.UFM_Dialog)
            .setView(view)
            .create()

        fun choose(action: TaskConflictAction) {
            val applyAll = conflict.showApplyToAll && cbApplyAll.isChecked
            BackgroundTaskRegistry.resolveConflict(task.id, BackgroundConflictDecision(action, applyAll))
            dismissActiveDialog()
        }

        view.findViewById<Button>(R.id.btnOverwrite).setOnClickListener { choose(TaskConflictAction.OVERWRITE) }
        view.findViewById<Button>(R.id.btnKeepBoth).setOnClickListener { choose(TaskConflictAction.KEEP_BOTH) }
        view.findViewById<Button>(R.id.btnSkip).setOnClickListener { choose(TaskConflictAction.SKIP) }
        view.findViewById<Button>(R.id.btnCancelTask).setOnClickListener { choose(TaskConflictAction.CANCEL) }
        dialog.setOnDismissListener {
            if (activeDialog === dialog) {
                activeDialog = null
                activeConflictTaskId = null
            }
        }

        activeDialog = dialog
        activeConflictTaskId = task.id
        dialog.show()
        dialog.window?.let { win ->
            win.setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
            if (task.isVaultSensitive) {
                win.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
            }
        }
    }

    private fun formatConflictMeta(sizeBytes: Long?, modifiedMs: Long?): String {
        val parts = buildList {
            if (sizeBytes != null && sizeBytes >= 0L) {
                add(Formatter.formatShortFileSize(this@BackgroundTasksActivity, sizeBytes))
            }
            if (modifiedMs != null && modifiedMs > 0L) {
                add(DateFormat.getDateTimeInstance(DateFormat.SHORT, DateFormat.SHORT).format(Date(modifiedMs)))
            }
        }
        return parts.joinToString(" • ")
    }

    companion object {
        const val EXTRA_FOCUS_TASK_ID = "extra_focus_task_id"
        private const val STATE_PENDING_FOCUS_TASK_ID = "state_pending_focus_task_id"
        private const val STATE_HAS_SHOWN_CONFLICT = "state_has_shown_conflict"

        fun createIntent(context: Context, focusTaskId: String? = null): Intent {
            return Intent(context, BackgroundTasksActivity::class.java).apply {
                if (!focusTaskId.isNullOrBlank()) {
                    putExtra(EXTRA_FOCUS_TASK_ID, focusTaskId)
                }
            }
        }
    }
}
