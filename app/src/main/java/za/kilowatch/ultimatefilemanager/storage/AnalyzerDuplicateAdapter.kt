package za.kilowatch.ultimatefilemanager.storage

import android.graphics.Color
import android.text.format.Formatter
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.CheckBox
import android.widget.ImageView
import android.widget.TextView
import androidx.core.content.ContextCompat
import androidx.recyclerview.widget.RecyclerView
import za.kilowatch.ultimatefilemanager.R
import za.kilowatch.ultimatefilemanager.indexing.FileIndex

/**
 * Two view-type adapter for the Duplicates tab.
 *
 * - VIEW_TYPE_GROUP  = expandable group header (filename preview, hash fingerprint, wasted space badge)
 * - VIEW_TYPE_FILE   = child file row with checkbox, type icon, path, and size
 *
 * The host activity observes [checkedFiles] and shows/hides a delete FAB accordingly.
 */
class AnalyzerDuplicateAdapter(
    private var groups : List<DuplicateGroup>,
    private val isTv   : Boolean = false,
    private val targetFolder: String? = null,
    var onSelectionChanged: (count: Int) -> Unit = {}
) : RecyclerView.Adapter<RecyclerView.ViewHolder>() {

    // Flat list: alternating GROUP + FILE items
    private data class GroupItem(val group: DuplicateGroup)
    private data class FileItem(val file: FileIndex, val group: DuplicateGroup)
    private sealed class Row { data class G(val g: GroupItem) : Row(); data class F(val f: FileItem) : Row() }

    private val collapsedGroups = mutableSetOf<String>()   // collapsed hash keys
    private var rows: List<Row> = buildRows(groups)

    // Lazily cached TV focused-state ColorStateLists (zero per-bind allocations)
    private var tvPreservedCsl: android.content.res.ColorStateList? = null
    private var tvBadgeInFolderCsl: android.content.res.ColorStateList? = null
    private var tvBadgeSubfolderCsl: android.content.res.ColorStateList? = null
    private var tvBadgeAcrossCsl: android.content.res.ColorStateList? = null

    private fun focusedBadgeCsl(ctx: android.content.Context, defaultColor: Int): android.content.res.ColorStateList {
        val focusedInk = za.kilowatch.ultimatefilemanager.settings.ColorblindPalette.focusFillText(ctx)
        return android.content.res.ColorStateList(
            arrayOf(intArrayOf(android.R.attr.state_focused), intArrayOf()),
            intArrayOf(focusedInk, defaultColor)
        )
    }

    /** Currently selected file paths (for deletion). */
    val checkedFiles = mutableSetOf<FileIndex>()

    /** File paths designated as preserved originals by smart bulk selection. */
    val preservedPaths = mutableSetOf<String>()

    /** Invoked when the user taps the file info/actions button or long-presses a file row. */
    var onFileInfoClick: ((file: FileIndex, group: DuplicateGroup?) -> Unit)? = null

    fun reconcileSelectionWithVisibleGroups(visibleGroups: List<DuplicateGroup>) {
        val visiblePaths = visibleGroups.flatMap { it.files }.mapTo(HashSet()) { it.path }
        val removedChecked = checkedFiles.removeAll { it.path !in visiblePaths }
        preservedPaths.removeAll { it !in visiblePaths }
        if (removedChecked) {
            onSelectionChanged(checkedFiles.size)
        }
    }

    private fun buildRows(gs: List<DuplicateGroup>): List<Row> {
        val result = mutableListOf<Row>()
        for (g in gs) {
            result.add(Row.G(GroupItem(g)))
            if (!collapsedGroups.contains(g.hash)) {
                g.files.forEach { f -> result.add(Row.F(FileItem(f, g))) }
            }
        }
        return result
    }

    fun submitList(newGroups: List<DuplicateGroup>) {
        groups = newGroups
        allocationCache.clear()
        refresh()
    }

    private fun refresh() {
        rows = buildRows(groups)
        notifyDataSetChanged()
    }

    private val allocationCache = mutableMapOf<String, za.kilowatch.ultimatefilemanager.util.FileAllocation>()

    private fun getCachedAllocation(path: String): za.kilowatch.ultimatefilemanager.util.FileAllocation? {
        return allocationCache[path]
    }

    /**
     * Selects all duplicate files across all groups based on [policy],
     * keeping exactly 1 original copy per group preserved.
     * Enforces complete file protection (never auto-deletes complete files over incomplete files).
     *
     * @return count of selected files to delete.
     */
    fun selectAllDuplicates(policy: DuplicateRetentionManager.DuplicateRetentionPolicy = DuplicateRetentionManager.DuplicateRetentionPolicy.KEEP_OLDEST): Int {
        checkedFiles.clear()
        preservedPaths.clear()

        for (g in groups) {
            if (g.files.size <= 1) continue
            val sorted = when (policy) {
                DuplicateRetentionManager.DuplicateRetentionPolicy.KEEP_MOST_COMPLETE -> {
                    g.files.sortedWith(
                        compareByDescending<FileIndex> { getCachedAllocation(it.path)?.allocationPercentage ?: 100 }
                            .thenBy { it.lastModified }
                            .thenBy { it.path.length }
                            .thenBy { it.path }
                    )
                }
                DuplicateRetentionManager.DuplicateRetentionPolicy.KEEP_OLDEST -> {
                    // Always protect complete files over incomplete/sparse files
                    g.files.sortedWith(
                        compareByDescending<FileIndex> { if (getCachedAllocation(it.path)?.isSparse == true) 0 else 1 }
                            .thenBy { it.lastModified }
                            .thenBy { it.path.length }
                            .thenBy { it.path }
                    )
                }
                DuplicateRetentionManager.DuplicateRetentionPolicy.KEEP_NEWEST -> {
                    // Always protect complete files over incomplete/sparse files
                    g.files.sortedWith(
                        compareByDescending<FileIndex> { if (getCachedAllocation(it.path)?.isSparse == true) 0 else 1 }
                            .thenByDescending { it.lastModified }
                            .thenBy { it.path.length }
                            .thenBy { it.path }
                    )
                }
            }
            val original = sorted.first()
            preservedPaths.add(original.path)
            checkedFiles.addAll(sorted.drop(1))
        }
        refresh()
        onSelectionChanged(checkedFiles.size)
        return checkedFiles.size
    }

    /**
     * Clears all selections and preserved badges.
     */
    fun clearSelection() {
        checkedFiles.clear()
        preservedPaths.clear()
        refresh()
        onSelectionChanged(0)
    }

    /** Remove file rows for a set of paths (after deletion). */
    fun removeFiles(deletedPaths: Set<String>) {
        val updated = groups.mapNotNull { g ->
            val remaining = g.files.filter { it.path !in deletedPaths }
            if (remaining.size < 2) {
                null
            } else {
                val wasted = remaining.sumOf { it.size } - remaining.minOf { it.size }
                g.copy(files = remaining, wastedBytes = wasted)
            }
        }
        val removed = checkedFiles.removeAll { it.path in deletedPaths }
        preservedPaths.removeAll(deletedPaths)
        submitList(updated)
        if (removed) {
            onSelectionChanged(checkedFiles.size)
        }
    }

    override fun getItemViewType(position: Int) =
        if (rows[position] is Row.G) VIEW_GROUP else VIEW_FILE

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): RecyclerView.ViewHolder {
        val inf = LayoutInflater.from(parent.context)
        return if (viewType == VIEW_GROUP) {
            val layout = if (isTv) R.layout.item_analyzer_duplicate_group_tv else R.layout.item_analyzer_duplicate_group
            GroupVH(inf.inflate(layout, parent, false))
        } else {
            val layout = if (isTv) R.layout.item_analyzer_duplicate_file_tv else R.layout.item_analyzer_duplicate_file
            FileVH(inf.inflate(layout, parent, false))
        }
    }

    override fun onBindViewHolder(holder: RecyclerView.ViewHolder, position: Int) {
        val ctx = holder.itemView.context
        when (val row = rows[position]) {
            is Row.G -> {
                val g  = row.g.group
                val vh = holder as GroupVH
                
                val previewName = g.files.firstOrNull()?.filename ?: ctx.getString(R.string.analyzer_tab_duplicates)
                vh.txtFileNamePreview?.text = previewName
                vh.txtHash.text = when (g.detectionMethod) {
                    DuplicateRetentionManager.DuplicateDetectionMethod.SIZE_AND_NAME ->
                        ctx.getString(R.string.dup_method_size_name)
                    DuplicateRetentionManager.DuplicateDetectionMethod.PERCEPTUAL_SIMILARITY ->
                        ctx.getString(R.string.dup_method_perceptual_badge, g.similarityPercent ?: PerceptualImageHasher.DEFAULT_SIMILARITY_PERCENT)
                    DuplicateRetentionManager.DuplicateDetectionMethod.CONTENT_HASH ->
                        "MD5 · ⋯${g.hash.takeLast(12)}"
                }
                
                val countStr = if (g.files.size == 1) ctx.getString(R.string.analyzer_duplicate_copy_singular, 1) else ctx.getString(R.string.analyzer_duplicate_copy_plural, g.files.size)
                val savesStr = ctx.getString(R.string.analyzer_duplicate_saves, Formatter.formatFileSize(ctx, g.wastedBytes))
                vh.txtCount?.text = countStr
                vh.txtWasted.text = savesStr
                
                val collapsed = collapsedGroups.contains(g.hash)
                vh.imgChevron?.rotation = if (collapsed) 0f else 90f
                vh.txtToggle?.text = if (collapsed) "▶" else "▼"
                
                // Show unverified badge if skipped full verification
                val unverifiedVis = if (g.isVerified) View.GONE else View.VISIBLE
                vh.layoutUnverified?.visibility = unverifiedVis
                vh.txtUnverifiedBadge?.visibility = unverifiedVis

                vh.itemView.setOnClickListener {
                    if (collapsed) collapsedGroups.remove(g.hash) else collapsedGroups.add(g.hash)
                    refresh()
                }
            }
            is Row.F -> {
                val fi = row.f.file
                val parentGroup = row.f.group
                val vh = holder as FileVH
                vh.txtName.text   = fi.filename
                vh.txtPath.text   = fi.folderPath
                vh.txtSize.text   = Formatter.formatFileSize(ctx, fi.size)

                val ext = fi.filename.substringAfterLast('.', "").lowercase()
                val iconRes = when {
                    ext in MEDIA_EXTS ||
                        ext in za.kilowatch.ultimatefilemanager.viewer.FileViewerRouter.RAW_EXTENSIONS -> R.drawable.ic_photo_video
                    ext in AUDIO_EXTS -> R.drawable.ic_audio
                    ext in APK_EXTS -> R.drawable.ic_apps
                    ext in ARCHIVE_EXTS -> R.drawable.ic_folder
                    else -> R.drawable.ic_file
                }
                vh.imgFileIcon?.setImageResource(iconRes)

                // Preserved "Original" badge
                val isPreserved = fi.path in preservedPaths && checkedFiles.isNotEmpty()
                vh.txtPreservedBadge?.visibility = if (isPreserved) View.VISIBLE else View.GONE
                if (isTv && isPreserved) {
                    val csl = tvPreservedCsl ?: focusedBadgeCsl(
                        ctx, androidx.core.content.ContextCompat.getColor(ctx, R.color.ufm_primary)
                    ).also { tvPreservedCsl = it }
                    vh.txtPreservedBadge?.setTextColor(csl)
                }

                // Sparse / incomplete download badge (cached only, zero main-thread I/O)
                val alloc = getCachedAllocation(fi.path)
                if (alloc != null && alloc.isSparse) {
                    vh.txtSparseBadge?.visibility = View.VISIBLE
                    vh.txtSparseBadge?.text = ctx.getString(R.string.analyzer_badge_partial, alloc.allocationPercentage)
                } else {
                    vh.txtSparseBadge?.visibility = View.GONE
                }

                if (!targetFolder.isNullOrEmpty()) {
                    val cleanFileFolder = fi.folderPath.trimEnd('/')
                    val cleanTarget = targetFolder.trimEnd('/')
                    vh.txtLocationBadge.visibility = View.VISIBLE
                    when {
                        cleanFileFolder.equals(cleanTarget, ignoreCase = true) -> {
                            vh.txtLocationBadge.text = ctx.getString(R.string.badge_in_folder)
                            vh.txtLocationBadge.setBackgroundResource(R.drawable.bg_badge_in_folder)
                            if (isTv) {
                                val csl = tvBadgeInFolderCsl ?: focusedBadgeCsl(ctx, COLOR_BADGE_IN_FOLDER).also { tvBadgeInFolderCsl = it }
                                vh.txtLocationBadge.setTextColor(csl)
                            } else {
                                vh.txtLocationBadge.setTextColor(COLOR_BADGE_IN_FOLDER)
                            }
                        }
                        cleanFileFolder.startsWith("$cleanTarget/", ignoreCase = true) -> {
                            vh.txtLocationBadge.text = ctx.getString(R.string.badge_subfolder)
                            vh.txtLocationBadge.setBackgroundResource(R.drawable.bg_badge_subfolder)
                            if (isTv) {
                                val csl = tvBadgeSubfolderCsl ?: focusedBadgeCsl(ctx, COLOR_BADGE_SUBFOLDER).also { tvBadgeSubfolderCsl = it }
                                vh.txtLocationBadge.setTextColor(csl)
                            } else {
                                vh.txtLocationBadge.setTextColor(COLOR_BADGE_SUBFOLDER)
                            }
                        }
                        else -> {
                            vh.txtLocationBadge.text = ctx.getString(R.string.badge_across_storage)
                            vh.txtLocationBadge.setBackgroundResource(R.drawable.bg_badge_across_storage)
                            if (isTv) {
                                val csl = tvBadgeAcrossCsl ?: focusedBadgeCsl(ctx, COLOR_BADGE_ACROSS).also { tvBadgeAcrossCsl = it }
                                vh.txtLocationBadge.setTextColor(csl)
                            } else {
                                vh.txtLocationBadge.setTextColor(COLOR_BADGE_ACROSS)
                            }
                        }
                    }
                } else {
                    vh.txtLocationBadge.visibility = View.GONE
                }

                vh.checkbox.contentDescription = fi.filename
                vh.checkbox.setOnCheckedChangeListener(null)
                vh.checkbox.isChecked = checkedFiles.any { it.path == fi.path }
                vh.checkbox.setOnCheckedChangeListener { _, checked ->
                    val wasEmpty = checkedFiles.isEmpty()
                    if (checked) {
                        if (checkedFiles.none { it.path == fi.path }) checkedFiles.add(fi)
                    } else {
                        checkedFiles.removeAll { it.path == fi.path }
                    }
                    val nowEmpty = checkedFiles.isEmpty()
                    var groupBadgeRemoved = false
                    val allChecked = parentGroup.files.all { gf -> checkedFiles.any { it.path == gf.path } }
                    if (allChecked) {
                        parentGroup.files.forEach {
                            if (preservedPaths.remove(it.path)) {
                                groupBadgeRemoved = true
                            }
                        }
                    }
                    onSelectionChanged(checkedFiles.size)
                    if (wasEmpty != nowEmpty || groupBadgeRemoved) {
                        vh.itemView.post { notifyDataSetChanged() }
                    } else {
                        val isPreserved = fi.path in preservedPaths && !nowEmpty
                        vh.txtPreservedBadge?.visibility = if (isPreserved) View.VISIBLE else View.GONE
                    }
                }
                vh.itemView.setOnClickListener { vh.checkbox.isChecked = !vh.checkbox.isChecked }
                vh.itemView.setOnLongClickListener {
                    onFileInfoClick?.invoke(fi, parentGroup)
                    true
                }
                vh.btnFileInfo?.setOnClickListener {
                    onFileInfoClick?.invoke(fi, parentGroup)
                }
            }
        }
    }

    override fun getItemCount(): Int = rows.size

    inner class GroupVH(v: View) : RecyclerView.ViewHolder(v) {
        val txtFileNamePreview: TextView? = v.findViewById(R.id.txtDupFileNamePreview)
        val txtHash           : TextView  = v.findViewById(R.id.txtDupHash)
        val txtWasted         : TextView  = v.findViewById(R.id.txtDupWasted)
        val txtCount          : TextView? = v.findViewById(R.id.txtDupCount)
        val imgChevron        : ImageView? = v.findViewById(R.id.imgDupChevron)
        val txtToggle         : TextView? = v.findViewById(R.id.txtDupToggle)
        val txtUnverifiedBadge: TextView? = v.findViewById(R.id.txtUnverifiedBadge)
        val layoutUnverified  : View?     = v.findViewById(R.id.layoutUnverifiedBadge)
    }

    inner class FileVH(v: View) : RecyclerView.ViewHolder(v) {
        val txtName          : TextView  = v.findViewById(R.id.txtDupFileName)
        val txtPath          : TextView  = v.findViewById(R.id.txtDupFilePath)
        val txtSize          : TextView  = v.findViewById(R.id.txtDupFileSize)
        val txtPreservedBadge: TextView? = v.findViewById(R.id.txtDupPreservedBadge)
        val txtSparseBadge   : TextView? = v.findViewById(R.id.txtDupSparseBadge)
        val txtLocationBadge : TextView  = v.findViewById(R.id.txtDupLocationBadge)
        val imgFileIcon      : ImageView? = v.findViewById(R.id.imgDupFileIcon)
        val checkbox         : CheckBox  = v.findViewById(R.id.checkDupFile)
        val btnFileInfo      : ImageView? = v.findViewById(R.id.btnDupFileInfo)
    }

    companion object {
        private const val VIEW_GROUP = 0
        private const val VIEW_FILE  = 1
        private val COLOR_BADGE_IN_FOLDER = Color.parseColor("#00897B")
        private val COLOR_BADGE_SUBFOLDER = Color.parseColor("#0284C7")
        private val COLOR_BADGE_ACROSS    = Color.parseColor("#F57C00")
        private val MEDIA_EXTS = setOf("mp4", "mkv", "avi", "mov", "wmv", "flv", "webm", "jpg", "jpeg", "png", "gif", "webp", "bmp", "heic", "heif", "avif", "jxl", "svg")
        private val AUDIO_EXTS = setOf("mp3", "m4a", "aac", "flac", "wav", "ogg", "opus")
        private val APK_EXTS = setOf("apk", "apks", "xapk", "apkm")
        private val ARCHIVE_EXTS = setOf("zip", "rar", "7z", "tar", "gz")
    }
}
