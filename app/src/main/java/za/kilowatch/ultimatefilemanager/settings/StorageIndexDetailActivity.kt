package za.kilowatch.ultimatefilemanager.settings

import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.drawable.ColorDrawable
import android.os.Bundle
import android.view.View
import android.widget.ImageView
import android.widget.TextView
import android.widget.Toast
import androidx.activity.enableEdgeToEdge
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.lifecycle.lifecycleScope
import com.google.android.material.button.MaterialButton
import com.google.android.material.card.MaterialCardView
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import za.kilowatch.ultimatefilemanager.R
import za.kilowatch.ultimatefilemanager.indexing.FileIndexingService
import za.kilowatch.ultimatefilemanager.indexing.IndexingManager
import za.kilowatch.ultimatefilemanager.indexing.IndexingRepository
import za.kilowatch.ultimatefilemanager.util.DeviceUtils
import za.kilowatch.ultimatefilemanager.util.safeDismiss

/**
 * Detail activity for a specific storage's indexing status.
 * Allows viewing indexing state and deleting indexed records.
 * Follows the Language and Grouped Glass Card design standard.
 */
class StorageIndexDetailActivity : AppCompatActivity() {

    private var isTv = false
    private lateinit var storageId: String
    private lateinit var storageLabel: String
    private lateinit var storagePath: String
    private var txtSubtitle: TextView? = null
    private var activeProgressDialog: AlertDialog? = null
    private var activeRefreshListener: FileIndexingService.IndexingProgressListener? = null

    // Persisted through recreate() to prevent looping when restartPending is still true.
    private var handledFontChange = false
    private var handledLocaleChange = false

    companion object {
        const val EXTRA_STORAGE_ID = "extra_storage_id"
        const val EXTRA_STORAGE_LABEL = "extra_storage_label"
        const val EXTRA_STORAGE_PATH = "extra_storage_path"
    }

    override fun attachBaseContext(newBase: Context) {
        super.attachBaseContext(LocaleHelper.wrap(newBase))
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        ThemeHelper.applyTheme(this)
        super.onCreate(savedInstanceState)
        handledFontChange = savedInstanceState?.getBoolean("font_handled", false) ?: false
        handledLocaleChange = savedInstanceState?.getBoolean("locale_handled", false) ?: false

        enableEdgeToEdge()

        storageId = intent.getStringExtra(EXTRA_STORAGE_ID) ?: ""
        storageLabel = intent.getStringExtra(EXTRA_STORAGE_LABEL) ?: ""
        storagePath = intent.getStringExtra(EXTRA_STORAGE_PATH) ?: ""

        if (storageId.isBlank()) {
            finish()
            return
        }

        isTv = DeviceUtils.isTvDevice(this)
        if (isTv) {
            setContentView(R.layout.activity_storage_index_detail_tv)
        } else {
            setContentView(R.layout.activity_storage_index_detail)
        }

        ViewCompat.setOnApplyWindowInsetsListener(findViewById(R.id.main)) { v, insets ->
            val systemBars = insets.getInsets(WindowInsetsCompat.Type.systemBars())
            val tvPad = if (isTv) (27 * resources.displayMetrics.density).toInt() else 0
            v.setPadding(
                systemBars.left + tvPad, systemBars.top + tvPad,
                systemBars.right + tvPad, systemBars.bottom + tvPad
            )
            insets
        }

        findViewById<TextView>(R.id.txtTitle).text = storageLabel
        txtSubtitle = findViewById(R.id.txtSubtitle)

        val btnBack = findViewById<View>(R.id.btnBack)
        if (isTv && btnBack is ImageView) {
            val whiteCsl = ColorStateList.valueOf(getColor(R.color.tv_text_primary))
            val blackCsl = ColorStateList.valueOf(ColorblindPalette.focusFillText(this))
            btnBack.imageTintList = whiteCsl
            btnBack.setOnFocusChangeListener { _, hasFocus ->
                btnBack.imageTintList = if (hasFocus) blackCsl else whiteCsl
            }
        }
        btnBack.setOnClickListener { finish() }

        val isSafStorage = storagePath.startsWith("saf://") ||
            za.kilowatch.ultimatefilemanager.storage.SafTreeManager.isSaf(this, storagePath)
        val cardRefresh = findViewById<View>(R.id.cardRefreshIndex)
        if (isSafStorage) {
            cardRefresh.visibility = View.GONE
            findViewById<View?>(R.id.dividerRefreshIndex)?.visibility = View.GONE
        } else {
            cardRefresh.setOnClickListener { startManualRefresh() }
        }

        val cardDelete = findViewById<View>(R.id.cardDeleteRecords)
        cardDelete.setOnClickListener { confirmDeleteRecords() }

        if (isTv) {
            if (cardRefresh is MaterialCardView) {
                setupTvRefreshFocus(cardRefresh)
            }
            if (cardDelete is MaterialCardView) {
                setupTvDeleteFocus(cardDelete)
            }
        }

        loadIndexedStats()
    }

    override fun onResume() {
        super.onResume()
        if (LocaleHelper.restartPending && !handledLocaleChange) {
            handledLocaleChange = true
            recreate()
            return
        }
        if (FontSizeHelper.restartPending && !handledFontChange) {
            handledFontChange = true
            recreate()
            return
        }
        loadIndexedStats()
    }

    override fun onDestroy() {
        activeRefreshListener?.let {
            IndexingRepository.getInstance(this).removeProgressListener(it)
        }
        activeRefreshListener = null
        activeProgressDialog.safeDismiss(this)
        activeProgressDialog = null
        super.onDestroy()
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putBoolean("font_handled", handledFontChange)
        outState.putBoolean("locale_handled", handledLocaleChange)
    }

    private fun loadIndexedStats() {
        if (storageId.isBlank()) return
        lifecycleScope.launch {
            val count = withContext(Dispatchers.IO) {
                IndexingRepository.getInstance(this@StorageIndexDetailActivity).getFileCount(storageId)
            }
            if (!isFinishing && !isDestroyed) {
                txtSubtitle?.text = getString(R.string.storage_indexer_indexed_count, count.toString())
            }
        }
    }

    private fun startManualRefresh() {
        if (storageId.isBlank() || storagePath.isBlank()) return
        val repo = IndexingRepository.getInstance(this)
        if (repo.isIndexing(storageId)) {
            Toast.makeText(this, R.string.storage_indexer_already_running, Toast.LENGTH_SHORT).show()
            return
        }

        val storageType = when {
            storagePath.startsWith("saf://") || za.kilowatch.ultimatefilemanager.storage.SafTreeManager.isSaf(this, storagePath) -> "saf"
            else -> IndexingRepository.resolveStorageForPath(storagePath).second
        }

        val dialogView = layoutInflater.inflate(
            if (isTv) R.layout.dialog_indexing_progress_tv else R.layout.dialog_indexing_progress,
            null
        )

        val dialog = MaterialAlertDialogBuilder(this, R.style.UFM_Dialog)
            .setView(dialogView)
            .setCancelable(false)
            .create()

        dialog.window?.setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))

        val txtDescription = dialogView.findViewById<TextView>(R.id.txtDescription)
        val txtProgressStats = dialogView.findViewById<TextView>(R.id.txtProgressStats)
        val btnRunBackground = dialogView.findViewById<MaterialButton>(R.id.btnRunBackground)
        val btnCancel = dialogView.findViewById<MaterialButton>(R.id.btnCancel)

        if (storageLabel.isNotBlank()) {
            txtDescription?.text = storageLabel
        }

        activeRefreshListener?.let { repo.removeProgressListener(it) }
        activeRefreshListener = null
        var runningInBackground = false

        btnCancel.setOnClickListener {
            activeRefreshListener?.let { repo.removeProgressListener(it) }
            activeRefreshListener = null
            FileIndexingService.getInstance(this).cancelIndexing(storageId)
            dialog.safeDismiss(this)
            if (activeProgressDialog === dialog) activeProgressDialog = null
            loadIndexedStats()
        }

        btnRunBackground.setOnClickListener {
            runningInBackground = true
            dialog.safeDismiss(this)
            if (activeProgressDialog === dialog) activeProgressDialog = null
        }

        activeProgressDialog = dialog
        dialog.show()
        if (isTv) btnCancel.requestFocus()

        activeRefreshListener = IndexingManager.getInstance(this).startManualRefresh(
            storageId = storageId,
            storagePath = storagePath,
            storageType = storageType,
            onProgress = { current, _ ->
                runOnUiThread {
                    if (!isFinishing && !isDestroyed && dialog.isShowing) {
                        txtProgressStats.text = getString(R.string.indexed_current_files, current)
                    }
                }
            },
            onComplete = { totalIndexed ->
                runOnUiThread {
                    activeRefreshListener = null
                    dialog.safeDismiss(this)
                    if (activeProgressDialog === dialog) activeProgressDialog = null
                    if (!isFinishing && !isDestroyed) {
                        loadIndexedStats()
                        if (!runningInBackground) {
                            Toast.makeText(
                                this,
                                getString(R.string.storage_indexer_refresh_complete, totalIndexed),
                                Toast.LENGTH_SHORT
                            ).show()
                        }
                    }
                }
            },
            onError = { e ->
                runOnUiThread {
                    activeRefreshListener = null
                    if (!isFinishing && !isDestroyed && dialog.isShowing) {
                        txtProgressStats.text = getString(
                            R.string.error_emessage,
                            e.message ?: getString(R.string.error_generic)
                        )
                        val errColor = if (isTv) ColorblindPalette.tvErrorRed(this)
                                       else ColorblindPalette.denied(this)
                        txtProgressStats.setTextColor(errColor)
                        btnRunBackground.setText(R.string.continue_anyway)
                    }
                }
            }
        )
    }

    private fun confirmDeleteRecords() {
        val dialogView = layoutInflater.inflate(
            if (isTv) R.layout.dialog_storage_index_delete_confirm_tv else R.layout.dialog_storage_index_delete_confirm,
            null
        )

        val dialog = MaterialAlertDialogBuilder(this, R.style.UFM_Dialog)
            .setView(dialogView)
            .create()

        dialog.window?.setBackgroundDrawable(android.graphics.drawable.ColorDrawable(android.graphics.Color.TRANSPARENT))

        val txtMessage = dialogView.findViewById<TextView>(R.id.txtMessage)
        txtMessage?.text = getString(R.string.storage_indexer_delete_confirm_message)

        val btnDeleteConfirm = dialogView.findViewById<View>(R.id.btnDeleteConfirm)
        val btnCancel = dialogView.findViewById<View>(R.id.btnCancel)

        btnDeleteConfirm.setOnClickListener {
            dialog.dismiss()
            val repo = IndexingRepository.getInstance(this)
            repo.clearIndexForStorage(storageId)
            if (storagePath.isNotEmpty()) {
                lifecycleScope.launch(Dispatchers.IO) {
                    repo.deleteTreeFromIndex(storagePath)
                }
            }
            finish()
        }

        btnCancel.setOnClickListener {
            dialog.dismiss()
        }

        dialog.show()
        if (isTv) btnCancel.requestFocus()
    }

    private fun setupTvRefreshFocus(card: MaterialCardView) {
        val yellow = ColorblindPalette.focusFill(this)
        val black = ColorblindPalette.focusFillText(this)
        val white = getColor(R.color.tv_text_primary)
        val secondary = getColor(R.color.tv_text_secondary)

        val txtTitle = card.findViewById<TextView>(R.id.txtRefreshTitle)
        val txtSub = card.findViewById<TextView>(R.id.txtRefreshSubtitle)
        val imgIcon = card.findViewById<ImageView>(R.id.imgRefreshIcon)
        val imgChevron = card.findViewById<ImageView>(R.id.imgRefreshChevron)

        card.setOnFocusChangeListener { _, hasFocus ->
            card.backgroundTintList = ColorStateList.valueOf(if (hasFocus) yellow else 0x1AFFFFFF)
            txtTitle?.setTextColor(if (hasFocus) black else white)
            txtSub?.setTextColor(if (hasFocus) black else secondary)
            imgIcon?.imageTintList = ColorStateList.valueOf(if (hasFocus) black else yellow)
            imgChevron?.imageTintList = ColorStateList.valueOf(if (hasFocus) black else secondary)
        }
    }

    private fun setupTvDeleteFocus(card: MaterialCardView) {
        val yellow = ColorblindPalette.focusFill(this)
        val black = ColorblindPalette.focusFillText(this)
        val secondary = getColor(R.color.tv_text_secondary)
        val errorRed = ColorblindPalette.denied(this)

        val txtDeleteTitle = card.findViewById<TextView>(R.id.txtDeleteTitle)
        val txtDeleteSubtitle = card.findViewById<TextView>(R.id.txtDeleteSubtitle)
        val imgDeleteIcon = card.findViewById<ImageView>(R.id.imgDeleteIcon)
        val imgDeleteChevron = card.findViewById<ImageView>(R.id.imgDeleteChevron)

        card.setOnFocusChangeListener { _, hasFocus ->
            card.backgroundTintList = ColorStateList.valueOf(if (hasFocus) yellow else 0x1AFFFFFF)
            txtDeleteTitle?.setTextColor(if (hasFocus) black else errorRed)
            txtDeleteSubtitle?.setTextColor(if (hasFocus) black else secondary)
            imgDeleteIcon?.imageTintList = ColorStateList.valueOf(if (hasFocus) black else errorRed)
            imgDeleteChevron?.imageTintList = ColorStateList.valueOf(if (hasFocus) black else secondary)
        }
    }
}
