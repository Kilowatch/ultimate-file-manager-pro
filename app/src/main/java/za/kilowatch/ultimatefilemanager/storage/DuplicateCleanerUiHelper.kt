package za.kilowatch.ultimatefilemanager.storage

import android.app.Activity
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.drawable.ColorDrawable
import android.media.MediaScannerConnection
import android.text.format.Formatter
import android.util.TypedValue
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.view.inputmethod.EditorInfo
import android.widget.ArrayAdapter
import android.widget.ImageView
import android.widget.Spinner
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.core.content.FileProvider
import androidx.lifecycle.LifecycleCoroutineScope
import com.google.android.material.button.MaterialButton
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.google.android.material.textfield.TextInputEditText
import com.google.android.material.textfield.TextInputLayout
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import za.kilowatch.ultimatefilemanager.R
import za.kilowatch.ultimatefilemanager.UfmApplication
import za.kilowatch.ultimatefilemanager.indexing.FileIndex
import za.kilowatch.ultimatefilemanager.indexing.IndexingRepository
import za.kilowatch.ultimatefilemanager.recycle.FolderDeleteRulesManager
import za.kilowatch.ultimatefilemanager.recycle.RecycleBinManager
import za.kilowatch.ultimatefilemanager.storage.DuplicateRetentionManager.DuplicateDetectionMethod
import za.kilowatch.ultimatefilemanager.viewer.MediaIntentHelper
import za.kilowatch.ultimatefilemanager.viewer.ProtectedFileOpener
import java.io.File
import java.text.DateFormat
import java.text.NumberFormat
import java.util.Date

/**
 * Shared UI, filtering, and file-action helper for both the Storage Analyzer Duplicates tab
 * and FolderDuplicateFinderActivity.
 */
object DuplicateCleanerUiHelper {

    enum class SizeUnit(val multiplierBytes: Long) {
        KB(1024L),
        MB(1024L * 1024L),
        GB(1024L * 1024L * 1024L)
    }

    /**
     * Pure-Kotlin base-1024 file size formatter (e.g. 524288 -> "512 KB") so chip labels match
     * [SizeUnit] and [PRESET_SIZES] binary math on all Android API levels.
     */
    fun formatBase1024Size(bytes: Long): String {
        val safe = bytes.coerceAtLeast(0L)
        if (safe < 1024L) return "$safe B"
        val units = arrayOf("KB", "MB", "GB")
        var value = safe / 1024.0
        var unitIdx = 0
        while (unitIdx < units.lastIndex && kotlin.math.round(value * 10.0) / 10.0 >= 1024.0) {
            value /= 1024.0
            unitIdx++
        }
        val rounded = kotlin.math.round(value * 10.0) / 10.0
        val text = if (rounded % 1.0 == 0.0) {
            rounded.toLong().toString()
        } else {
            String.format(java.util.Locale.US, "%.1f", rounded)
        }
        return "$text ${units[unitIdx]}"
    }

    const val SIZE_ALL = 0L
    const val SIZE_100_KB = 100L * 1024L
    const val SIZE_1_MB = 1024L * 1024L
    const val SIZE_5_MB = 5L * 1024L * 1024L
    const val SIZE_10_MB = 10L * 1024L * 1024L
    const val SIZE_50_MB = 50L * 1024L * 1024L

    private val PRESET_SIZES = setOf(SIZE_ALL, SIZE_100_KB, SIZE_1_MB, SIZE_5_MB, SIZE_10_MB, SIZE_50_MB)

    /**
     * Binds the inline detection-method and minimum-size filter buttons inside [root]
     * for both Mobile and Android TV (applying TV focus/selected selectors when [isTv]).
     */
    fun bindFilterBar(
        root: View,
        isTv: Boolean,
        currentMethod: DuplicateDetectionMethod,
        currentMinBytes: Long,
        onMethodSelected: (DuplicateDetectionMethod) -> Unit,
        onMinSizeSelected: (Long) -> Unit
    ) {
        val ctx = root.context
        val btnSizeName = root.findViewById<MaterialButton>(R.id.btnMethodSizeName)
        val btnContentHash = root.findViewById<MaterialButton>(R.id.btnMethodContentHash)
        val btnPerceptual = root.findViewById<MaterialButton>(R.id.btnMethodPerceptual)

        val btnAll = root.findViewById<MaterialButton>(R.id.btnSizeAll)
        val btn100Kb = root.findViewById<MaterialButton>(R.id.btnSize100Kb)
        val btn1Mb = root.findViewById<MaterialButton>(R.id.btnSize1Mb)
        val btn5Mb = root.findViewById<MaterialButton>(R.id.btnSize5Mb)
        val btn10Mb = root.findViewById<MaterialButton>(R.id.btnSize10Mb)
        val btn50Mb = root.findViewById<MaterialButton>(R.id.btnSize50Mb)
        val btnCustom = root.findViewById<MaterialButton>(R.id.btnSizeCustom)

        val isCustom = currentMinBytes > 0L && currentMinBytes !in PRESET_SIZES
        btnCustom?.text = if (isCustom) {
            ctx.getString(R.string.dup_size_filter_custom_value, formatBase1024Size(currentMinBytes))
        } else {
            ctx.getString(R.string.dup_size_filter_custom)
        }

        val methodButtons = listOf(
            btnSizeName to (currentMethod == DuplicateDetectionMethod.SIZE_AND_NAME),
            btnContentHash to (currentMethod == DuplicateDetectionMethod.CONTENT_HASH),
            btnPerceptual to (currentMethod == DuplicateDetectionMethod.PERCEPTUAL_SIMILARITY)
        )
        val sizeButtons = listOf(
            btnAll to (currentMinBytes == SIZE_ALL),
            btn100Kb to (currentMinBytes == SIZE_100_KB),
            btn1Mb to (currentMinBytes == SIZE_1_MB),
            btn5Mb to (currentMinBytes == SIZE_5_MB),
            btn10Mb to (currentMinBytes == SIZE_10_MB),
            btn50Mb to (currentMinBytes == SIZE_50_MB),
            btnCustom to isCustom
        )

        if (isTv) {
            root.findViewById<TextView>(R.id.txtMethodLabel)?.setTextColor(ContextCompat.getColor(ctx, R.color.tv_text_secondary))
            root.findViewById<TextView>(R.id.txtSizeFilterLabel)?.setTextColor(ContextCompat.getColor(ctx, R.color.tv_text_secondary))
        }

        val primaryColor = com.google.android.material.color.MaterialColors.getColor(
            ctx, androidx.appcompat.R.attr.colorPrimary, ContextCompat.getColor(ctx, R.color.ufm_primary)
        )
        val onPrimaryColor = com.google.android.material.color.MaterialColors.getColor(
            ctx, com.google.android.material.R.attr.colorOnPrimary, contrastInkForBackground(primaryColor)
        )
        val mobileCardBg = ContextCompat.getColor(ctx, R.color.mobile_glass_card)
        val mobileStroke = ContextCompat.getColor(ctx, R.color.mobile_glass_stroke)
        val mobileTextPrimary = ContextCompat.getColor(ctx, R.color.mobile_text_primary)
        val tvTextSelector = ContextCompat.getColorStateList(ctx, R.color.tv_button_text_selector)

        fun styleButton(btn: MaterialButton?, active: Boolean) {
            if (btn == null) return
            if (isTv) {
                btn.backgroundTintList = null
                btn.strokeWidth = 0
                btn.setBackgroundResource(R.drawable.selector_tv_button)
                if (tvTextSelector != null) btn.setTextColor(tvTextSelector)
                btn.isSelected = active
            } else {
                btn.isSelected = active
                btn.backgroundTintList = ColorStateList.valueOf(if (active) primaryColor else mobileCardBg)
                btn.strokeColor = ColorStateList.valueOf(if (active) primaryColor else mobileStroke)
                btn.setTextColor(if (active) onPrimaryColor else mobileTextPrimary)
            }
        }

        methodButtons.forEach { (btn, active) -> styleButton(btn, active) }
        sizeButtons.forEach { (btn, active) -> styleButton(btn, active) }

        btnSizeName?.setOnClickListener { onMethodSelected(DuplicateDetectionMethod.SIZE_AND_NAME) }
        btnContentHash?.setOnClickListener { onMethodSelected(DuplicateDetectionMethod.CONTENT_HASH) }
        btnPerceptual?.setOnClickListener { onMethodSelected(DuplicateDetectionMethod.PERCEPTUAL_SIMILARITY) }

        btnAll?.setOnClickListener { onMinSizeSelected(SIZE_ALL) }
        btn100Kb?.setOnClickListener { onMinSizeSelected(SIZE_100_KB) }
        btn1Mb?.setOnClickListener { onMinSizeSelected(SIZE_1_MB) }
        btn5Mb?.setOnClickListener { onMinSizeSelected(SIZE_5_MB) }
        btn10Mb?.setOnClickListener { onMinSizeSelected(SIZE_10_MB) }
        btn50Mb?.setOnClickListener { onMinSizeSelected(SIZE_50_MB) }
        btnCustom?.setOnClickListener {
            showCustomSizeDialog(ctx, isTv) { bytes ->
                onMinSizeSelected(bytes)
            }
        }
    }

    /**
     * Applies TV D-pad focus & readability styling to action buttons inside shared layouts.
     */
    fun applyTvActionButtonStyle(btn: MaterialButton?, primary: Boolean = false, danger: Boolean = false) {
        if (btn == null) return
        val ctx = btn.context
        btn.backgroundTintList = null
        btn.strokeWidth = 0
        when {
            danger -> {
                btn.setBackgroundResource(R.drawable.selector_tv_button_danger)
                val dangerCsl = tvDangerTextColorStateList(ctx)
                btn.setTextColor(dangerCsl)
                btn.iconTint = dangerCsl
            }
            primary -> {
                btn.setBackgroundResource(R.drawable.selector_tv_button_yellow)
                ContextCompat.getColorStateList(ctx, R.color.tv_button_text_selector)?.let {
                    btn.setTextColor(it)
                    btn.iconTint = it
                }
            }
            else -> {
                btn.setBackgroundResource(R.drawable.selector_tv_button)
                ContextCompat.getColorStateList(ctx, R.color.tv_button_text_selector)?.let {
                    btn.setTextColor(it)
                    btn.iconTint = it
                }
            }
        }
    }

    /**
     * Returns a 2-state ColorStateList for TV danger buttons (`selector_tv_button_danger`)
     * that computes contrast-safe ink against `?attr/ufmDenied` (supporting Dark + Colorblind pastels).
     */
    fun tvDangerTextColorStateList(context: Context): ColorStateList {
        val deniedBg = com.google.android.material.color.MaterialColors.getColor(
            context, R.attr.ufmDenied, ContextCompat.getColor(context, R.color.ufm_denied)
        )
        val focusedInk = contrastInkForBackground(deniedBg)
        val defaultInk = ContextCompat.getColor(context, R.color.tv_text_primary)
        return ColorStateList(
            arrayOf(intArrayOf(android.R.attr.state_focused), intArrayOf()),
            intArrayOf(focusedInk, defaultInk)
        )
    }

    /**
     * Returns high-contrast ink (white or near-black) for a given solid background color,
     * ensuring WCAG AA readability across Light, Dark, and Colorblind palettes.
     */
    fun contrastInkForBackground(bgColor: Int): Int {
        return if (androidx.core.graphics.ColorUtils.calculateLuminance(bgColor) > 0.42) {
            Color.parseColor("#FF0B1729")
        } else {
            Color.WHITE
        }
    }

    private fun isActivityDestroyed(context: Context): Boolean {
        val act = context as? Activity ?: return false
        return act.isFinishing || act.isDestroyed
    }

    /**
     * Filters [groups] so only files >= [minSizeBytes] remain, dissolving any group that
     * drops below 2 files and recalculating [DuplicateGroup.wastedBytes].
     */
    fun filterGroupsByMinSize(
        groups: List<DuplicateGroup>,
        minSizeBytes: Long
    ): List<DuplicateGroup> {
        if (minSizeBytes <= 0L) return groups
        return groups.mapNotNull { group ->
            val filteredFiles = group.files.filter { it.size >= minSizeBytes }
            if (filteredFiles.size < 2) {
                null
            } else {
                val wasted = filteredFiles.sumOf { it.size } - filteredFiles.minOf { it.size }
                group.copy(files = filteredFiles, wastedBytes = wasted)
            }
        }.sortedByDescending { it.wastedBytes }
    }

    /**
     * Parses a decimal size string with [unit] into bytes, or returns null if invalid,
     * non-positive, or overflowing [Long.MAX_VALUE].
     */
    fun computeCustomSizeBytes(input: String, unit: SizeUnit): Long? {
        val normalized = input.trim().replace(',', '.')
        if (normalized.isEmpty()) return null
        val value = normalized.toDoubleOrNull() ?: return null
        if (value.isNaN() || value.isInfinite() || value <= 0.0) return null
        val bytesDouble = value * unit.multiplierBytes.toDouble()
        if (bytesDouble.isNaN() || bytesDouble.isInfinite() || bytesDouble >= Long.MAX_VALUE.toDouble()) {
            return null
        }
        val bytes = bytesDouble.toLong()
        return if (bytes > 0L) bytes else null
    }

    fun showCustomSizeDialog(
        context: Context,
        isTv: Boolean,
        onSizeConfirmed: (Long) -> Unit
    ) {
        if (isActivityDestroyed(context)) return
        val layoutRes = if (isTv) R.layout.dialog_duplicate_custom_size_tv else R.layout.dialog_duplicate_custom_size
        val dialogView = LayoutInflater.from(context).inflate(layoutRes, null)
        val til = dialogView.findViewById<TextInputLayout>(R.id.tilCustomSize)
        val edt = dialogView.findViewById<TextInputEditText>(R.id.edtCustomSize)
        val btnApply = dialogView.findViewById<View>(R.id.btnApplyCustomSize)
        val btnCancel = dialogView.findViewById<View>(R.id.btnCancelCustomSize)

        var selectedUnit = SizeUnit.MB

        if (isTv) {
            val btnKb = dialogView.findViewById<View>(R.id.btnUnitKb)
            val btnMb = dialogView.findViewById<View>(R.id.btnUnitMb)
            val btnGb = dialogView.findViewById<View>(R.id.btnUnitGb)
            fun updateUnitButtons(unit: SizeUnit) {
                selectedUnit = unit
                btnKb?.isSelected = unit == SizeUnit.KB
                btnMb?.isSelected = unit == SizeUnit.MB
                btnGb?.isSelected = unit == SizeUnit.GB
            }
            updateUnitButtons(SizeUnit.MB)
            btnKb?.setOnClickListener { updateUnitButtons(SizeUnit.KB) }
            btnMb?.setOnClickListener { updateUnitButtons(SizeUnit.MB) }
            btnGb?.setOnClickListener { updateUnitButtons(SizeUnit.GB) }
        } else {
            val spinner = dialogView.findViewById<Spinner>(R.id.spinnerSizeUnit)
            val units = listOf(
                context.getString(R.string.dup_custom_size_unit_kb),
                context.getString(R.string.dup_custom_size_unit_mb),
                context.getString(R.string.dup_custom_size_unit_gb)
            )
            val density = context.resources.displayMetrics.density
            val hPad = (12 * density).toInt()
            val vPad = (8 * density).toInt()
            val adapter = object : ArrayAdapter<String>(context, R.layout.item_dropdown_popup, units) {
                override fun getView(position: Int, convertView: View?, parent: ViewGroup): View {
                    val v = super.getView(position, convertView, parent)
                    v.minimumHeight = 0
                    v.setPadding(hPad, vPad, hPad, vPad)
                    return v
                }
            }
            adapter.setDropDownViewResource(R.layout.item_dropdown_popup)
            spinner?.adapter = adapter
            spinner?.setSelection(1, false)
            spinner?.onItemSelectedListener = object : android.widget.AdapterView.OnItemSelectedListener {
                override fun onItemSelected(parent: android.widget.AdapterView<*>?, view: View?, pos: Int, id: Long) {
                    selectedUnit = when (pos) {
                        0 -> SizeUnit.KB
                        2 -> SizeUnit.GB
                        else -> SizeUnit.MB
                    }
                }
                override fun onNothingSelected(parent: android.widget.AdapterView<*>?) {}
            }
        }

        val dialog = MaterialAlertDialogBuilder(context, R.style.UFM_Dialog)
            .setView(dialogView)
            .create()
        dialog.window?.setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))

        val submit = {
            val raw = edt?.text?.toString().orEmpty()
            val normalized = raw.trim().replace(',', '.')
            val parsed = normalized.toDoubleOrNull()
            when {
                parsed == null || parsed.isNaN() || parsed <= 0.0 -> {
                    til?.error = context.getString(R.string.dup_custom_size_error_invalid)
                }
                parsed.isInfinite() -> {
                    til?.error = context.getString(R.string.dup_custom_size_error_overflow)
                }
                else -> {
                    val bytes = computeCustomSizeBytes(raw, selectedUnit)
                    if (bytes == null) {
                        til?.error = context.getString(R.string.dup_custom_size_error_overflow)
                    } else {
                        til?.error = null
                        dialog.dismiss()
                        onSizeConfirmed(bytes)
                    }
                }
            }
        }

        edt?.setOnEditorActionListener { _, actionId, _ ->
            if (actionId == EditorInfo.IME_ACTION_DONE) {
                submit()
                true
            } else {
                false
            }
        }
        btnApply?.setOnClickListener { submit() }
        btnCancel?.setOnClickListener { dialog.dismiss() }

        dialog.show()
        if (isTv) {
            val widthPx = (650 * context.resources.displayMetrics.density).toInt()
            dialog.window?.setLayout(widthPx, ViewGroup.LayoutParams.WRAP_CONTENT)
            edt?.requestFocus()
        }
    }

    fun showFileActionsDialog(
        activity: AppCompatActivity,
        scope: LifecycleCoroutineScope,
        isTv: Boolean,
        file: FileIndex,
        group: DuplicateGroup?,
        onFileDeleted: (FileIndex) -> Unit,
        onMissingFile: (FileIndex) -> Unit
    ) {
        if (activity.isFinishing || activity.isDestroyed) return
        val layoutRes = if (isTv) R.layout.dialog_duplicate_file_actions_tv else R.layout.dialog_duplicate_file_actions
        val dialogView = LayoutInflater.from(activity).inflate(layoutRes, null)

        val imgIcon = dialogView.findViewById<ImageView>(R.id.imgItemIcon)
        val txtName = dialogView.findViewById<TextView>(R.id.txtItemName)
        val txtMeta = dialogView.findViewById<TextView>(R.id.txtItemMeta)
        val txtFullPath = dialogView.findViewById<TextView>(R.id.txtFullPath)
        val txtMatchContext = dialogView.findViewById<TextView>(R.id.txtMatchContext)
        val btnCopyPath = dialogView.findViewById<View>(R.id.btnCopyPath)
        val btnOpen = dialogView.findViewById<View>(R.id.btnActionOpen)
        val btnOpenFolder = dialogView.findViewById<View>(R.id.btnActionOpenFolder)
        val btnDelete = dialogView.findViewById<View>(R.id.btnActionDelete)
        val btnCancel = dialogView.findViewById<View>(R.id.btnCancel)

        val ext = file.filename.substringAfterLast('.', "").lowercase()
        val iconRes = when {
            ext in setOf("mp4", "mkv", "avi", "mov", "wmv", "flv", "webm", "jpg", "jpeg", "png", "gif", "webp", "bmp", "heic", "heif", "avif", "jxl", "svg") -> R.drawable.ic_photo_video
            ext in setOf("mp3", "m4a", "aac", "flac", "wav", "ogg", "opus") -> R.drawable.ic_audio
            ext in setOf("apk", "apks", "xapk", "apkm") -> R.drawable.ic_apps
            ext in setOf("zip", "rar", "7z", "tar", "gz") -> R.drawable.ic_folder
            else -> R.drawable.ic_file
        }
        imgIcon?.setImageResource(iconRes)

        val formattedSize = Formatter.formatShortFileSize(activity, file.size)
        val exactBytes = NumberFormat.getIntegerInstance().format(file.size)
        val sizeText = activity.getString(R.string.dup_details_size_exact, formattedSize, exactBytes)
        val modifiedText = DateFormat.getDateTimeInstance(DateFormat.MEDIUM, DateFormat.SHORT)
            .format(Date(file.lastModified))

        txtName?.text = file.filename
        txtMeta?.text = "$sizeText · $modifiedText"
        txtFullPath?.text = file.path

        txtMatchContext?.text = when (group?.detectionMethod) {
            DuplicateDetectionMethod.PERCEPTUAL_SIMILARITY -> {
                val sim = group.similarityPercent ?: PerceptualImageHasher.DEFAULT_SIMILARITY_PERCENT
                activity.getString(R.string.dup_details_match_perceptual, sim)
            }
            DuplicateDetectionMethod.CONTENT_HASH -> {
                activity.getString(R.string.dup_details_match_hash, group.hash)
            }
            else -> activity.getString(R.string.dup_details_match_size_name)
        }

        val dialog = MaterialAlertDialogBuilder(activity, R.style.UFM_Dialog)
            .setView(dialogView)
            .create()
        dialog.window?.setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))

        btnCopyPath?.setOnClickListener {
            val clipboard = activity.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
            clipboard?.setPrimaryClip(ClipData.newPlainText(file.filename, file.path))
            Toast.makeText(activity, R.string.dup_details_path_copied, Toast.LENGTH_SHORT).show()
        }

        btnOpen?.setOnClickListener {
            dialog.dismiss()
            openDuplicateFile(activity, scope, file, onMissingFile)
        }

        btnOpenFolder?.setOnClickListener {
            dialog.dismiss()
            openContainingFolder(activity, file)
        }

        btnDelete?.setOnClickListener {
            dialog.dismiss()
            showSingleDeleteConfirm(activity, scope, isTv, file, onFileDeleted)
        }

        btnCancel?.setOnClickListener { dialog.dismiss() }

        dialog.show()
        if (isTv) {
            val widthPx = (650 * activity.resources.displayMetrics.density).toInt()
            dialog.window?.setLayout(widthPx, ViewGroup.LayoutParams.WRAP_CONTENT)
            btnOpen?.requestFocus()
        }
    }

    private fun openDuplicateFile(
        activity: AppCompatActivity,
        scope: LifecycleCoroutineScope,
        file: FileIndex,
        onMissingFile: (FileIndex) -> Unit
    ) {
        scope.launch {
            val f = File(file.path)
            val isSpecial = SafTreeManager.isSafPath(file.path) ||
                file.path.contains("/Android/data/") ||
                file.path.contains("/Android/obb/")
            val existsOnDisk = if (isSpecial) true else withContext(Dispatchers.IO) { f.exists() }
            if (!existsOnDisk) {
                if (!activity.isFinishing && !activity.isDestroyed) {
                    Toast.makeText(activity, R.string.dup_file_missing_error, Toast.LENGTH_SHORT).show()
                }
                onMissingFile(file)
                return@launch
            }

            ProtectedFileOpener.openFile(
                activity = activity,
                scope = scope,
                file = f,
                onFallbackExternal = { resolvedFile ->
                    try {
                        val extension = resolvedFile.extension.lowercase()
                        val mime = android.webkit.MimeTypeMap.getSingleton().getMimeTypeFromExtension(extension)
                            ?: file.mimeType.ifEmpty { "*/*" }
                        val uri = FileProvider.getUriForFile(activity, "${activity.packageName}.fileprovider", resolvedFile)
                        val intent = Intent(Intent.ACTION_VIEW).apply {
                            setDataAndType(uri, mime)
                            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION)
                            MediaIntentHelper.attachMediaExtras(this, resolvedFile.name, file.size, mime)
                        }
                        if (intent.resolveActivity(activity.packageManager) != null) {
                            activity.startActivity(intent)
                        } else {
                            Toast.makeText(activity, R.string.no_app_found_to_open_this_file_type, Toast.LENGTH_SHORT).show()
                        }
                    } catch (e: Exception) {
                        val msg = e.localizedMessage ?: e.javaClass.simpleName
                        Toast.makeText(activity, activity.getString(R.string.unable_to_open_file_emessage, msg), Toast.LENGTH_SHORT).show()
                    }
                }
            )
        }
    }

    private fun openContainingFolder(activity: AppCompatActivity, file: FileIndex) {
        val (sid, stype, volumeRoot) = IndexingRepository.resolveStorageForPath(file.folderPath)
        val intent = Intent(activity, FileBrowserActivity::class.java).apply {
            putExtra(FileBrowserActivity.EXTRA_MOUNT_PATH, volumeRoot)
            putExtra(FileBrowserActivity.EXTRA_INITIAL_PATH, file.folderPath)
            putExtra(FileBrowserActivity.EXTRA_FOCUS_PATH, file.path)
            putExtra(FileBrowserActivity.EXTRA_STORAGE_ID, sid)
            putExtra(FileBrowserActivity.EXTRA_STORAGE_LABEL, File(volumeRoot).name.ifEmpty { sid })
            putExtra(FileBrowserActivity.EXTRA_STORAGE_TYPE, stype)
        }
        activity.startActivity(intent)
    }

    private fun showSingleDeleteConfirm(
        activity: AppCompatActivity,
        scope: LifecycleCoroutineScope,
        isTv: Boolean,
        file: FileIndex,
        onFileDeleted: (FileIndex) -> Unit
    ) {
        if (activity.isFinishing || activity.isDestroyed) return
        val layoutRes = if (isTv) R.layout.dialog_analyzer_delete_confirm_tv else R.layout.dialog_analyzer_delete_confirm
        val dialogView = LayoutInflater.from(activity).inflate(layoutRes, null)
        dialogView.findViewById<TextView>(R.id.txtTitle)?.text =
            activity.getString(R.string.analyzer_delete_single_confirm_title)
        dialogView.findViewById<TextView>(R.id.txtDeleteMessage)?.text =
            activity.getString(
                R.string.analyzer_delete_single_confirm_msg,
                file.filename,
                Formatter.formatShortFileSize(activity, file.size)
            )
        val btnConfirm = dialogView.findViewById<View>(R.id.btnDeleteConfirm)
        val btnCancel = dialogView.findViewById<View>(R.id.btnCancel)

        val dialog = MaterialAlertDialogBuilder(activity, R.style.UFM_Dialog)
            .setView(dialogView)
            .create()
        dialog.window?.setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))

        btnConfirm?.setOnClickListener {
            dialog.dismiss()
            executeSingleDelete(activity, scope, file, onFileDeleted)
        }
        btnCancel?.setOnClickListener { dialog.dismiss() }

        dialog.show()
        if (isTv) {
            val widthPx = (650 * activity.resources.displayMetrics.density).toInt()
            dialog.window?.setLayout(widthPx, ViewGroup.LayoutParams.WRAP_CONTENT)
            btnCancel?.requestFocus()
        }
    }

    private fun executeSingleDelete(
        activity: AppCompatActivity,
        scope: LifecycleCoroutineScope,
        file: FileIndex,
        onFileDeleted: (FileIndex) -> Unit
    ) {
        val appCtx = activity.applicationContext
        scope.launch {
            val (deleted, movedTrashId) = withContext(Dispatchers.IO) {
                val f = File(file.path)
                val rule = FolderDeleteRulesManager.resolveForLocalItem(appCtx, f)
                var trashId: Long? = null
                val ok = if (rule.shouldMoveToRecycleBin) {
                    val (sid, stype, _) = IndexingRepository.resolveStorageForPath(file.path)
                    trashId = RecycleBinManager.moveToTrashWithId(appCtx, f, stype, sid, sid)
                    trashId != null
                } else {
                    val isSaf = SafTreeManager.isSafPath(file.path) ||
                        SafTreeManager.hasTreePermissionForPath(appCtx, file.path)
                    when {
                        isSaf -> SafTreeManager.delete(appCtx, file.path)
                        ShizukuShellWrapper.canUseShizukuForPath(file.path) -> ShizukuShellWrapper.delete(file.path)
                        else -> f.delete() || !f.exists()
                    }
                }
                if (ok) {
                    runCatching { UfmApplication.indexingRepository.deleteFromIndex(listOf(file.path)) }
                    runCatching { MediaScannerConnection.scanFile(appCtx, arrayOf(file.path), null, null) }
                }
                Pair(ok, trashId)
            }
            if (deleted) {
                onFileDeleted(file)
                if (movedTrashId != null && !activity.isFinishing && !activity.isDestroyed) {
                    val anchor = activity.findViewById<View>(android.R.id.content)
                    za.kilowatch.ultimatefilemanager.recycle.RecycleBinUndoHelper.showUndoSnackbar(
                        anchorView = anchor,
                        lifecycleOwner = activity,
                        movedIds = listOf(movedTrashId),
                        message = activity.getString(R.string.recycle_bin_move_success, 1),
                        onRestored = {
                            if (!activity.isFinishing && !activity.isDestroyed) {
                                activity.recreate()
                            }
                        }
                    )
                }
            } else if (!activity.isFinishing && !activity.isDestroyed) {
                Toast.makeText(activity, R.string.delete_error, Toast.LENGTH_SHORT).show()
            }
        }
    }
}
