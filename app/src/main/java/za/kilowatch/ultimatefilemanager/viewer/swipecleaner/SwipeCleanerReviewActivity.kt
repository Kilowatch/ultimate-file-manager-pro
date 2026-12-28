package za.kilowatch.ultimatefilemanager.viewer.swipecleaner

import android.content.Context
import android.content.Intent
import android.content.res.Configuration
import android.graphics.Color
import android.graphics.drawable.ColorDrawable
import android.os.Bundle
import android.provider.MediaStore
import android.text.format.Formatter
import android.view.View
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.TextView
import android.widget.Toast
import androidx.activity.OnBackPressedCallback
import androidx.activity.enableEdgeToEdge
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.lifecycle.lifecycleScope
import androidx.recyclerview.widget.GridLayoutManager
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.google.android.material.button.MaterialButton
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import za.kilowatch.ultimatefilemanager.R
import za.kilowatch.ultimatefilemanager.network.NetworkFile
import za.kilowatch.ultimatefilemanager.network.NetworkShare
import za.kilowatch.ultimatefilemanager.indexing.recents.RecentsRepository
import za.kilowatch.ultimatefilemanager.recycle.DeleteFlowDialogHelper
import za.kilowatch.ultimatefilemanager.recycle.FolderDeleteRulesManager
import za.kilowatch.ultimatefilemanager.settings.LocaleHelper
import za.kilowatch.ultimatefilemanager.storage.SafFile
import za.kilowatch.ultimatefilemanager.storage.SafTreeManager
import za.kilowatch.ultimatefilemanager.util.DeviceUtils
import java.io.File

/**
 * Dedicated Mobile-Only Activity for reviewing items marked for deletion in Swipe Cleaner Mode.
 *
 * Features:
 * - Grid (default) and List view toggle, persisted in [SwipeCleanerPreferences]
 * - Always-visible thumbnails for every queued item
 * - Per-item removal (rescues item back to the caller's swipe deck) & Clear All
 * - Final confirmation dialog honoring UFM's existing Recycle Bin & Per-Folder Delete Rules
 * - Safe batch deletion via [DeleteFlowDialogHelper] + MediaStore & Recents cleanup
 * - Summary toast + automatic return to Image Viewer / Slideshow once deletion completes
 */
class SwipeCleanerReviewActivity : AppCompatActivity() {

    companion object {
        const val EXTRA_SESSION_TOKEN = "extra_swipe_cleaner_session_token"

        fun createIntent(context: Context, sessionToken: String): Intent =
            Intent(context, SwipeCleanerReviewActivity::class.java).apply {
                putExtra(EXTRA_SESSION_TOKEN, sessionToken)
            }
    }

    private var sessionToken: String = ""
    private var networkShare: NetworkShare? = null
    private val queuedItems = mutableListOf<SwipeCleanerItem>()
    private val deletedIds = LinkedHashSet<String>()
    private var isGridMode: Boolean = true
    private var isDeleting: Boolean = false
    private var resultDelivered: Boolean = false

    private lateinit var headerLayout: View
    private lateinit var bottomActionBar: View
    private lateinit var txtSubtitle: TextView
    private lateinit var btnToggleViewMode: ImageView
    private lateinit var btnClearAll: ImageView
    private lateinit var recyclerView: RecyclerView
    private lateinit var emptyStateLayout: View
    private lateinit var btnConfirmDelete: MaterialButton
    private lateinit var adapter: SwipeCleanerReviewAdapter

    override fun attachBaseContext(newBase: Context) {
        super.attachBaseContext(LocaleHelper.wrap(newBase))
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()

        if (DeviceUtils.isTvDevice(this)) {
            setContentView(R.layout.activity_swipe_cleaner_review_tv)
            finish()
            return
        }

        setContentView(R.layout.activity_swipe_cleaner_review)

        sessionToken = intent.getStringExtra(EXTRA_SESSION_TOKEN).orEmpty()
        val session = SwipeCleanerReviewCache.getSession(sessionToken)
        if (session == null) {
            finish()
            return
        }
        queuedItems.addAll(session.items)
        networkShare = session.networkShare
        isGridMode = SwipeCleanerPreferences.isReviewGridMode(this)

        headerLayout = findViewById(R.id.headerLayout)
        bottomActionBar = findViewById(R.id.bottomActionBar)
        txtSubtitle = findViewById(R.id.txtSubtitle)
        btnToggleViewMode = findViewById(R.id.btnToggleViewMode)
        btnClearAll = findViewById(R.id.btnClearAll)
        recyclerView = findViewById(R.id.recyclerReviewItems)
        emptyStateLayout = findViewById(R.id.emptyStateLayout)
        btnConfirmDelete = findViewById(R.id.btnConfirmDelete)

        setupInsets()
        setupRecyclerView()
        setupButtons()
        updateUi()

        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                if (!isDeleting) {
                    finishWithResult()
                }
            }
        })
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        if (isGridMode && ::recyclerView.isInitialized) {
            applyLayoutManager()
        }
    }

    override fun onDestroy() {
        if (::recyclerView.isInitialized) {
            recyclerView.adapter = null
        }
        if (isFinishing && !resultDelivered && sessionToken.isNotEmpty()) {
            SwipeCleanerReviewCache.clearSession(sessionToken)
        }
        super.onDestroy()
    }

    private fun setupInsets() {
        val headerBaseTop = headerLayout.paddingTop
        val bottomBasePad = bottomActionBar.paddingBottom
        ViewCompat.setOnApplyWindowInsetsListener(findViewById(R.id.main)) { _, insets ->
            val bars = insets.getInsets(WindowInsetsCompat.Type.systemBars())
            headerLayout.setPadding(
                headerLayout.paddingLeft,
                headerBaseTop + bars.top,
                headerLayout.paddingRight,
                headerLayout.paddingBottom
            )
            bottomActionBar.setPadding(
                bottomActionBar.paddingLeft,
                bottomActionBar.paddingTop,
                bottomActionBar.paddingRight,
                bottomBasePad + bars.bottom
            )
            insets
        }
    }

    private fun setupRecyclerView() {
        adapter = SwipeCleanerReviewAdapter(
            context = this,
            isGridMode = isGridMode,
            onRemoveItem = { item ->
                if (!isDeleting) {
                    queuedItems.removeAll { it.id == item.id }
                    updateUi()
                }
            }
        )
        applyLayoutManager()
        recyclerView.adapter = adapter
    }

    private fun applyLayoutManager() {
        recyclerView.layoutManager = if (isGridMode) {
            val isLandscape = resources.configuration.orientation == Configuration.ORIENTATION_LANDSCAPE
            GridLayoutManager(this, if (isLandscape) 4 else 3)
        } else {
            LinearLayoutManager(this)
        }
    }

    private fun setupButtons() {
        findViewById<View>(R.id.btnBack).setOnClickListener {
            if (!isDeleting) finishWithResult()
        }

        btnToggleViewMode.setOnClickListener {
            if (isDeleting) return@setOnClickListener
            isGridMode = !isGridMode
            SwipeCleanerPreferences.setReviewGridMode(this, isGridMode)
            applyLayoutManager()
            adapter.setGridMode(isGridMode)
            updateViewModeIcon()
        }

        btnClearAll.setOnClickListener {
            if (isDeleting || queuedItems.isEmpty()) return@setOnClickListener
            showClearAllConfirmDialog()
        }

        btnConfirmDelete.setOnClickListener {
            if (isDeleting || queuedItems.isEmpty()) return@setOnClickListener
            showFinalDeleteConfirmationDialog()
        }
    }

    private fun updateViewModeIcon() {
        btnToggleViewMode.setImageResource(
            if (isGridMode) R.drawable.ic_view_list else R.drawable.ic_view_grid_medium
        )
    }

    private fun updateUi() {
        updateViewModeIcon()
        adapter.submitList(queuedItems.toList())

        val count = queuedItems.size
        val totalBytes = queuedItems.sumOf { it.sizeBytes.coerceAtLeast(0L) }
        val formattedSize = Formatter.formatShortFileSize(this, totalBytes)

        txtSubtitle.text = if (count == 1) {
            getString(R.string.swipe_cleaner_review_subtitle_one, formattedSize)
        } else {
            getString(R.string.swipe_cleaner_review_subtitle, count, formattedSize)
        }

        if (count == 0) {
            recyclerView.visibility = View.GONE
            emptyStateLayout.visibility = View.VISIBLE
            btnConfirmDelete.isEnabled = false
            btnConfirmDelete.alpha = 0.45f
            btnClearAll.alpha = 0.4f
        } else {
            recyclerView.visibility = View.VISIBLE
            emptyStateLayout.visibility = View.GONE
            btnConfirmDelete.isEnabled = true
            btnConfirmDelete.alpha = 1f
            btnClearAll.alpha = 1f
        }

        val (trashCount, permanentCount) = classifyCurrentQueue()
        btnConfirmDelete.text = when {
            count == 0 -> getString(R.string.swipe_cleaner_review_btn_trash, 0)
            permanentCount == 0 -> if (count == 1) {
                getString(R.string.swipe_cleaner_review_btn_trash_one)
            } else {
                getString(R.string.swipe_cleaner_review_btn_trash, count)
            }
            trashCount == 0 -> if (count == 1) {
                getString(R.string.swipe_cleaner_review_btn_permanent_one)
            } else {
                getString(R.string.swipe_cleaner_review_btn_permanent, count)
            }
            else -> getString(R.string.swipe_cleaner_review_btn_mixed, count)
        }
    }

    private fun classifyCurrentQueue(): Pair<Int, Int> {
        val share = networkShare
        return if (share != null && queuedItems.any { !it.isLocal }) {
            val netItems = queuedItems.filter { !it.isLocal }
            val classification = FolderDeleteRulesManager.classifyNetworkItems(this, share.id, netItems) { it.id }
            classification.recycleBinItems.size to classification.permanentDeleteItems.size
        } else {
            val localItems = queuedItems.filter { it.isLocal }
            val classification = FolderDeleteRulesManager.classifyLocalItems(this, localItems) { it.id }
            classification.recycleBinItems.size to classification.permanentDeleteItems.size
        }
    }

    private fun showClearAllConfirmDialog() {
        val count = queuedItems.size
        showGlassConfirmDialog(
            title = getString(R.string.swipe_cleaner_confirm_clear_title),
            message = getString(R.string.swipe_cleaner_confirm_clear_msg, count),
            positiveText = getString(R.string.swipe_cleaner_confirm_clear_btn),
            isDanger = false
        ) {
            queuedItems.clear()
            updateUi()
        }
    }

    private fun showFinalDeleteConfirmationDialog() {
        val count = queuedItems.size
        val totalBytes = queuedItems.sumOf { it.sizeBytes.coerceAtLeast(0L) }
        val formattedSize = Formatter.formatShortFileSize(this, totalBytes)
        val (trashCount, permanentCount) = classifyCurrentQueue()

        val title: String
        val message: String
        val positiveText: String
        when {
            permanentCount == 0 -> {
                title = getString(R.string.swipe_cleaner_confirm_title_trash)
                message = getString(R.string.swipe_cleaner_confirm_msg_trash, count, formattedSize)
                positiveText = if (count == 1) {
                    getString(R.string.swipe_cleaner_review_btn_trash_one)
                } else {
                    getString(R.string.swipe_cleaner_review_btn_trash, count)
                }
            }
            trashCount == 0 -> {
                title = getString(R.string.swipe_cleaner_confirm_title_permanent)
                message = getString(R.string.swipe_cleaner_confirm_msg_permanent, count, formattedSize)
                positiveText = if (count == 1) {
                    getString(R.string.swipe_cleaner_review_btn_permanent_one)
                } else {
                    getString(R.string.swipe_cleaner_review_btn_permanent, count)
                }
            }
            else -> {
                title = getString(R.string.swipe_cleaner_confirm_title_mixed)
                message = getString(R.string.swipe_cleaner_confirm_msg_mixed, trashCount, permanentCount, formattedSize)
                positiveText = getString(R.string.swipe_cleaner_review_btn_mixed, count)
            }
        }

        showGlassConfirmDialog(
            title = title,
            message = message,
            positiveText = positiveText,
            isDanger = true
        ) {
            executeBatchDeletion()
        }
    }

    private fun showGlassConfirmDialog(
        title: String,
        message: String,
        positiveText: String,
        isDanger: Boolean,
        onConfirm: () -> Unit
    ) {
        val dp = resources.displayMetrics.density
        val container = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundResource(R.drawable.bg_dialog_glass)
            val pad = (22 * dp).toInt()
            setPadding(pad, pad, pad, pad)
        }

        val titleView = TextView(this).apply {
            text = title
            setTextColor(getColor(R.color.mobile_text_primary))
            textSize = 18f
            typeface = android.graphics.Typeface.DEFAULT_BOLD
        }
        val msgView = TextView(this).apply {
            text = message
            setTextColor(getColor(R.color.mobile_text_secondary))
            textSize = 14f
            setLineSpacing(0f, 1.3f)
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply {
                topMargin = (8 * dp).toInt()
                bottomMargin = (20 * dp).toInt()
            }
        }

        val dialog = MaterialAlertDialogBuilder(this, R.style.UFM_Dialog)
            .setView(container)
            .create()
        dialog.window?.setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))

        val primaryColor = if (isDanger) {
            0xFFD32F2F.toInt()
        } else {
            val tv = android.util.TypedValue()
            theme.resolveAttribute(androidx.appcompat.R.attr.colorPrimary, tv, true)
            tv.data
        }

        val btnPositive = MaterialButton(this, null, com.google.android.material.R.attr.materialButtonStyle).apply {
            text = positiveText
            isAllCaps = false
            setTextColor(Color.WHITE)
            backgroundTintList = android.content.res.ColorStateList.valueOf(primaryColor)
            cornerRadius = (12 * dp).toInt()
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                (48 * dp).toInt()
            )
            setOnClickListener {
                dialog.dismiss()
                onConfirm()
            }
        }

        val btnCancel = MaterialButton(this, null, android.R.attr.borderlessButtonStyle).apply {
            text = getString(R.string.cancel)
            isAllCaps = false
            setTextColor(getColor(R.color.mobile_text_secondary))
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                (44 * dp).toInt()
            ).apply {
                topMargin = (6 * dp).toInt()
            }
            setOnClickListener { dialog.dismiss() }
        }

        container.addView(titleView)
        container.addView(msgView)
        container.addView(btnPositive)
        container.addView(btnCancel)
        dialog.show()
    }

    private fun executeBatchDeletion() {
        val itemsToDelete = queuedItems.toList()
        if (itemsToDelete.isEmpty()) return

        isDeleting = true
        val progressDialog = createProgressDialog(itemsToDelete.size)
        val txtProgress = progressDialog.second
        progressDialog.first.show()

        lifecycleScope.launch {
            val share = networkShare
            val summary = if (share != null && itemsToDelete.any { !it.isLocal }) {
                val netFiles = itemsToDelete.map { item ->
                    NetworkFile(
                        name = item.displayName,
                        path = item.id,
                        isDirectory = false,
                        size = item.sizeBytes
                    )
                }
                DeleteFlowDialogHelper.deleteNetworkItemsWithRules(
                    context = this@SwipeCleanerReviewActivity,
                    share = share,
                    items = netFiles,
                    onProgress = { done, total, _ ->
                        runOnUiThread {
                            txtProgress.text = getString(R.string.swipe_cleaner_deleting_progress, done, total)
                        }
                    }
                )
            } else {
                val files = itemsToDelete.map { item ->
                    if (item.isSaf) {
                        SafFile(item.id)
                    } else {
                        File(item.id)
                    }
                }
                val result = DeleteFlowDialogHelper.deleteLocalItemsWithRules(
                    context = this@SwipeCleanerReviewActivity,
                    items = files,
                    onProgress = { done, total, _ ->
                        runOnUiThread {
                            txtProgress.text = getString(R.string.swipe_cleaner_deleting_progress, done, total)
                        }
                    }
                )
                // Clean up MediaStore & Recents for any permanently deleted local files
                withContext(Dispatchers.IO) {
                    val recentsRepo = RecentsRepository.getInstance(this@SwipeCleanerReviewActivity)
                    for (item in itemsToDelete) {
                        if (!item.isSaf && !File(item.id).exists()) {
                            runCatching { recentsRepo.removePath(item.id) }
                            runCatching {
                                contentResolver.delete(
                                    MediaStore.Files.getContentUri("external"),
                                    "${MediaStore.MediaColumns.DATA} = ?",
                                    arrayOf(item.id)
                                )
                            }
                        }
                    }
                }
                result
            }

            if (!isFinishing && !isDestroyed) {
                progressDialog.first.dismiss()
            }
            isDeleting = false

            // Determine which items actually succeeded (for local, check !exists; for network, trust summary if failedCount == 0)
            val succeededIds = withContext(Dispatchers.IO) {
                if (share != null && itemsToDelete.any { !it.isLocal }) {
                    if (summary.failedCount == 0) {
                        itemsToDelete.mapTo(HashSet()) { it.id }
                    } else {
                        emptySet()
                    }
                } else {
                    itemsToDelete.filter { item ->
                        if (item.isSaf) {
                            !SafTreeManager.exists(this@SwipeCleanerReviewActivity, item.id)
                        } else {
                            !File(item.id).exists()
                        }
                    }.mapTo(HashSet()) { it.id }
                }
            }

            deletedIds.addAll(succeededIds)
            queuedItems.removeAll { it.id in succeededIds }

            val toastMsg = DeleteFlowDialogHelper.formatSummaryMessage(this@SwipeCleanerReviewActivity, summary)
            Toast.makeText(this@SwipeCleanerReviewActivity, toastMsg, Toast.LENGTH_SHORT).show()

            // Clarification Q2: automatically return to Image Viewer / Slideshow after deletion finishes
            finishWithResult()
        }
    }

    private fun createProgressDialog(total: Int): Pair<AlertDialog, TextView> {
        val dp = resources.displayMetrics.density
        val container = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = android.view.Gravity.CENTER_VERTICAL
            setBackgroundResource(R.drawable.bg_dialog_glass)
            val pad = (22 * dp).toInt()
            setPadding(pad, pad, pad, pad)
        }
        val progressBar = ProgressBar(this).apply {
            isIndeterminate = true
            layoutParams = LinearLayout.LayoutParams((32 * dp).toInt(), (32 * dp).toInt()).apply {
                marginEnd = (16 * dp).toInt()
            }
        }
        val txtProgress = TextView(this).apply {
            text = getString(R.string.swipe_cleaner_deleting_progress, 0, total)
            setTextColor(getColor(R.color.mobile_text_primary))
            textSize = 15f
        }
        container.addView(progressBar)
        container.addView(txtProgress)

        val dialog = MaterialAlertDialogBuilder(this, R.style.UFM_Dialog)
            .setView(container)
            .setCancelable(false)
            .create()
        dialog.window?.setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
        return dialog to txtProgress
    }

    private fun finishWithResult() {
        resultDelivered = true
        SwipeCleanerReviewCache.putResult(
            token = sessionToken,
            remainingQueuedIds = queuedItems.mapTo(HashSet()) { it.id },
            deletedIds = deletedIds
        )
        setResult(RESULT_OK, Intent().putExtra(EXTRA_SESSION_TOKEN, sessionToken))
        finish()
    }
}
