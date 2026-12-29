package za.kilowatch.ultimatefilemanager.storage

import android.content.Intent
import android.content.res.ColorStateList
import android.graphics.BitmapFactory
import android.graphics.Color
import android.os.Bundle
import android.text.format.Formatter
import android.util.TypedValue
import android.view.KeyEvent
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TableLayout
import android.widget.TableRow
import android.widget.TextView
import androidx.core.content.ContextCompat
import androidx.core.widget.NestedScrollView
import com.google.android.material.button.MaterialButton
import androidx.lifecycle.lifecycleScope
import com.google.android.material.bottomsheet.BottomSheetBehavior
import com.google.android.material.bottomsheet.BottomSheetDialog
import com.google.android.material.bottomsheet.BottomSheetDialogFragment
import com.google.android.material.chip.Chip
import com.google.android.material.chip.ChipGroup
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.google.android.material.textfield.TextInputEditText
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import za.kilowatch.ultimatefilemanager.R
import za.kilowatch.ultimatefilemanager.network.NetworkFile
import za.kilowatch.ultimatefilemanager.settings.HiddenFilesManager
import za.kilowatch.ultimatefilemanager.settings.PinnedFilesManager
import za.kilowatch.ultimatefilemanager.settings.ProtectedFilesManager
import za.kilowatch.ultimatefilemanager.viewer.FileViewerRouter
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

class FilePropertiesBottomSheet : BottomSheetDialogFragment() {

    // Views
    private lateinit var imgPropertiesIcon: ImageView
    private lateinit var txtFilename: TextView
    private lateinit var txtTypeSubtitle: TextView

    private lateinit var rowType: View
    private lateinit var lblType: TextView
    private lateinit var txtTypeValue: TextView

    private lateinit var rowOpensWith: View
    private lateinit var txtOpensWithValue: TextView

    private lateinit var rowLocation: View
    private lateinit var txtLocationValue: TextView

    private lateinit var rowSize: View
    private lateinit var txtSizeValue: TextView
    private var rowSizeOnDisk: View? = null
    private var txtSizeOnDiskValue: TextView? = null
    private var txtSizeOnDiskPercentage: TextView? = null
    private var badgeSparseWarning: TextView? = null

    private lateinit var rowContains: View
    private lateinit var txtContainsValue: TextView

    private lateinit var rowDimensions: View
    private lateinit var txtDimensionsValue: TextView

    private lateinit var dividerDates: View
    private lateinit var tableTimestamps: View
    private lateinit var rowModified: View
    private lateinit var txtModifiedValue: TextView

    private lateinit var dividerRoot: View
    private lateinit var tableRootProperties: View
    private lateinit var rowPermissions: View
    private lateinit var txtPermissionsValue: TextView
    private lateinit var rowOwnerGroup: View
    private lateinit var txtOwnerGroupValue: TextView
    private lateinit var rowSelinux: View
    private lateinit var txtSelinuxValue: TextView
    private lateinit var rowSymlink: View
    private lateinit var txtSymlinkValue: TextView

    private lateinit var dividerAttributes: View
    private lateinit var layoutAttributes: View
    private lateinit var cgAttributes: ChipGroup

    private lateinit var layoutTagsSection: View
    private lateinit var btnEditTags: ImageView
    private lateinit var cgTags: ChipGroup
    private lateinit var txtNoTags: TextView

    // APK / XAPK details views (Mobile Only)
    private lateinit var layoutPropertiesIconContainer: FrameLayout
    private lateinit var layoutApkDetails: View
    private lateinit var btnCopyApkPackage: View
    private lateinit var txtApkPackageName: TextView
    private lateinit var txtApkVersionValue: TextView
    private lateinit var txtApkInstalledValue: TextView
    private lateinit var rowApkStatusActions: View
    private lateinit var badgeApkStatus: TextView
    private lateinit var btnApkOpen: MaterialButton
    private lateinit var txtApkTargetValue: TextView
    private lateinit var txtApkMinValue: TextView
    private lateinit var btnApkPlayStore: MaterialButton
    private lateinit var btnApkManifest: MaterialButton
    private lateinit var btnApkCertificate: MaterialButton
    private lateinit var btnApkInstallAction: MaterialButton

    // Audio details views (Mobile Only)
    private lateinit var layoutAudioTagDetails: View
    private lateinit var btnEditAudioTags: MaterialButton
    private lateinit var rowAudioTitle: View
    private lateinit var txtAudioTitle: TextView
    private lateinit var rowAudioArtist: View
    private lateinit var txtAudioArtist: TextView
    private lateinit var rowAudioAlbum: View
    private lateinit var txtAudioAlbum: TextView
    private lateinit var rowAudioTechSpecs: View
    private lateinit var txtAudioTechSpecs: TextView

    // FFmpeg Media Stream Details views
    private lateinit var layoutMediaStreamDetails: View
    private lateinit var tableMediaStreams: TableLayout
    private lateinit var scrollPropertiesRoot: NestedScrollView
    private lateinit var layoutRecentFilesDetails: View
    private lateinit var containerRecentFilesList: LinearLayout
    private lateinit var txtRecentFilesMoreCount: TextView

    private var filePaths: ArrayList<String> = arrayListOf()
    private var isDirList: BooleanArray = booleanArrayOf()
    private var fileSizes: LongArray = longArrayOf()
    private var lastModifiedList: LongArray = longArrayOf()
    private var isNetwork: Boolean = false
    private var parentPathArg: String = ""
    private var isRecentFiles: Boolean = false

    private var calcJob: Job? = null

    companion object {
        const val TAG = "FilePropertiesBottomSheet"

        private const val ARG_FILE_PATHS = "arg_file_paths"
        private const val ARG_IS_DIR_LIST = "arg_is_dir_list"
        private const val ARG_FILE_SIZES = "arg_file_sizes"
        private const val ARG_LAST_MODIFIED_LIST = "arg_last_modified_list"
        private const val ARG_IS_NETWORK = "arg_is_network"
        private const val ARG_PARENT_PATH = "arg_parent_path"
        private const val ARG_IS_RECENT_FILES = "arg_is_recent_files"

        const val MAX_RECENT_DETAIL_ITEMS = 100

        private const val ARG_FILE_PATH = "arg_file_path"
        private const val ARG_IS_DIRECTORY = "arg_is_directory"
        private const val ARG_FILE_SIZE = "arg_file_size"
        private const val ARG_LAST_MODIFIED = "arg_last_modified"

        /**
         * Percent-decodes a URI/path string without converting literal '+' characters into spaces.
         */
        fun decodePercentSafe(value: String): String {
            return try {
                java.net.URLDecoder.decode(value.replace("+", "%2B"), "UTF-8")
            } catch (_: IllegalArgumentException) {
                value
            } catch (_: java.io.UnsupportedEncodingException) {
                value
            }
        }

        /**
         * Extracts the parent directory string for local, SAF (`content://`), or network paths.
         * Pure JVM logic (no Android Context/Log dependencies) so it can be verified with plain JUnit.
         */
        fun extractParentPath(path: String, isNetwork: Boolean): String {
            if (path.isEmpty()) return ""
            if (isNetwork || path.startsWith("content://")) {
                val normalized = if (path.startsWith("content://")) {
                    decodePercentSafe(path)
                } else {
                    path
                }
                val clean = if (normalized.length > 1) normalized.trimEnd('/') else normalized
                val schemeIdx = clean.indexOf("://")
                val minSlashIdx = if (schemeIdx >= 0) schemeIdx + 3 else 0
                val idx = clean.lastIndexOf('/')
                return when {
                    idx < minSlashIdx -> ""
                    idx > 0 -> clean.substring(0, idx)
                    idx == 0 -> "/"
                    else -> ""
                }
            }
            return File(path).parent ?: ""
        }

        /**
         * Returns the shared parent folder path when all [filePaths] reside in the same directory,
         * or `null` when items reside in two or more distinct directories ("Multiple Locations").
         */
        fun resolveMultiLocationDisplay(filePaths: List<String>, isNetwork: Boolean): String? {
            if (filePaths.isEmpty()) return ""
            val firstParent = extractParentPath(filePaths[0], isNetwork)
            for (i in 1 until filePaths.size) {
                if (extractParentPath(filePaths[i], isNetwork) != firstParent) {
                    return null
                }
            }
            return firstParent.ifEmpty { "/" }
        }

        fun newInstanceForLocalFiles(
            files: List<File>,
            isRecentFiles: Boolean = false
        ): FilePropertiesBottomSheet {
            return FilePropertiesBottomSheet().apply {
                arguments = Bundle().apply {
                    val paths = ArrayList(files.map { it.absolutePath })
                    putStringArrayList(ARG_FILE_PATHS, paths)
                    putBooleanArray(ARG_IS_DIR_LIST, files.map { it.isDirectory }.toBooleanArray())
                    putLongArray(ARG_FILE_SIZES, files.map { if (it.isDirectory) 0L else it.length() }.toLongArray())
                    putLongArray(ARG_LAST_MODIFIED_LIST, files.map { it.lastModified() }.toLongArray())
                    putBoolean(ARG_IS_NETWORK, false)
                    putBoolean(ARG_IS_RECENT_FILES, isRecentFiles)
                    putString(ARG_PARENT_PATH, resolveMultiLocationDisplay(paths, false) ?: "")
                }
            }
        }

        fun newInstanceForNetworkFiles(files: List<NetworkFile>, parentPath: String = ""): FilePropertiesBottomSheet {
            return FilePropertiesBottomSheet().apply {
                arguments = Bundle().apply {
                    putStringArrayList(ARG_FILE_PATHS, ArrayList(files.map { it.path }))
                    putBooleanArray(ARG_IS_DIR_LIST, files.map { it.isDirectory }.toBooleanArray())
                    putLongArray(ARG_FILE_SIZES, files.map { it.size }.toLongArray())
                    putLongArray(ARG_LAST_MODIFIED_LIST, files.map { it.lastModified }.toLongArray())
                    putBoolean(ARG_IS_NETWORK, true)
                    val derivedParent = if (parentPath.isNotEmpty()) parentPath else files.firstOrNull()?.path?.substringBeforeLast('/', "") ?: ""
                    putString(ARG_PARENT_PATH, derivedParent)
                }
            }
        }

        fun newInstance(
            filePath: String,
            isDirectory: Boolean,
            size: Long,
            lastModified: Long,
            isNetwork: Boolean
        ): FilePropertiesBottomSheet {
            return FilePropertiesBottomSheet().apply {
                arguments = Bundle().apply {
                    putStringArrayList(ARG_FILE_PATHS, arrayListOf(filePath))
                    putBooleanArray(ARG_IS_DIR_LIST, booleanArrayOf(isDirectory))
                    putLongArray(ARG_FILE_SIZES, longArrayOf(size))
                    putLongArray(ARG_LAST_MODIFIED_LIST, longArrayOf(lastModified))
                    putBoolean(ARG_IS_NETWORK, isNetwork)
                    putString(ARG_FILE_PATH, filePath)
                    putBoolean(ARG_IS_DIRECTORY, isDirectory)
                    putLong(ARG_FILE_SIZE, size)
                    putLong(ARG_LAST_MODIFIED, lastModified)
                }
            }
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        arguments?.let {
            filePaths = it.getStringArrayList(ARG_FILE_PATHS) ?: arrayListOf()
            if (filePaths.isEmpty()) {
                val legacyPath = it.getString(ARG_FILE_PATH)
                if (!legacyPath.isNullOrEmpty()) {
                    filePaths = arrayListOf(legacyPath)
                    isDirList = booleanArrayOf(it.getBoolean(ARG_IS_DIRECTORY, false))
                    fileSizes = longArrayOf(it.getLong(ARG_FILE_SIZE, 0L))
                    lastModifiedList = longArrayOf(it.getLong(ARG_LAST_MODIFIED, 0L))
                }
            } else {
                isDirList = it.getBooleanArray(ARG_IS_DIR_LIST) ?: booleanArrayOf()
                fileSizes = it.getLongArray(ARG_FILE_SIZES) ?: longArrayOf()
                lastModifiedList = it.getLongArray(ARG_LAST_MODIFIED_LIST) ?: longArrayOf()
            }
            isNetwork = it.getBoolean(ARG_IS_NETWORK, false)
            parentPathArg = it.getString(ARG_PARENT_PATH) ?: ""
            isRecentFiles = it.getBoolean(ARG_IS_RECENT_FILES, false)
        }
    }

    override fun onCreateDialog(savedInstanceState: Bundle?): android.app.Dialog {
        val dialog = super.onCreateDialog(savedInstanceState) as BottomSheetDialog
        dialog.setOnShowListener {
            val bottomSheet = dialog.findViewById<View>(com.google.android.material.R.id.design_bottom_sheet)
            if (bottomSheet != null) {
                val behavior = BottomSheetBehavior.from(bottomSheet)
                behavior.state = BottomSheetBehavior.STATE_EXPANDED
                behavior.skipCollapsed = true
            }
        }
        return dialog
    }

    override fun onCreateView(
        inflater: LayoutInflater,
        container: ViewGroup?,
        savedInstanceState: Bundle?
    ): View? {
        return inflater.inflate(R.layout.dialog_file_properties, container, false)
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)

        imgPropertiesIcon = view.findViewById(R.id.imgPropertiesIcon)
        txtFilename = view.findViewById(R.id.txtFilename)
        txtTypeSubtitle = view.findViewById(R.id.txtTypeSubtitle)
        scrollPropertiesRoot = view.findViewById(R.id.scrollPropertiesRoot)
        layoutRecentFilesDetails = view.findViewById(R.id.layoutRecentFilesDetails)
        containerRecentFilesList = view.findViewById(R.id.containerRecentFilesList)
        txtRecentFilesMoreCount = view.findViewById(R.id.txtRecentFilesMoreCount)

        rowType = view.findViewById(R.id.rowType)
        lblType = view.findViewById(R.id.lblType)
        txtTypeValue = view.findViewById(R.id.txtTypeValue)

        rowOpensWith = view.findViewById(R.id.rowOpensWith)
        txtOpensWithValue = view.findViewById(R.id.txtOpensWithValue)

        rowLocation = view.findViewById(R.id.rowLocation)
        txtLocationValue = view.findViewById(R.id.txtLocationValue)

        rowSize = view.findViewById(R.id.rowSize)
        txtSizeValue = view.findViewById(R.id.txtSizeValue)
        rowSizeOnDisk = view.findViewById(R.id.rowSizeOnDisk)
        txtSizeOnDiskValue = view.findViewById(R.id.txtSizeOnDiskValue)
        txtSizeOnDiskPercentage = view.findViewById(R.id.txtSizeOnDiskPercentage)
        badgeSparseWarning = view.findViewById(R.id.badgeSparseWarning)

        rowContains = view.findViewById(R.id.rowContains)
        txtContainsValue = view.findViewById(R.id.txtContainsValue)

        rowDimensions = view.findViewById(R.id.rowDimensions)
        txtDimensionsValue = view.findViewById(R.id.txtDimensionsValue)

        dividerDates = view.findViewById(R.id.dividerDates)
        tableTimestamps = view.findViewById(R.id.tableTimestamps)
        rowModified = view.findViewById(R.id.rowModified)
        txtModifiedValue = view.findViewById(R.id.txtModifiedValue)

        dividerRoot = view.findViewById(R.id.dividerRoot)
        tableRootProperties = view.findViewById(R.id.tableRootProperties)
        rowPermissions = view.findViewById(R.id.rowPermissions)
        txtPermissionsValue = view.findViewById(R.id.txtPermissionsValue)
        rowOwnerGroup = view.findViewById(R.id.rowOwnerGroup)
        txtOwnerGroupValue = view.findViewById(R.id.txtOwnerGroupValue)
        rowSelinux = view.findViewById(R.id.rowSelinux)
        txtSelinuxValue = view.findViewById(R.id.txtSelinuxValue)
        rowSymlink = view.findViewById(R.id.rowSymlink)
        txtSymlinkValue = view.findViewById(R.id.txtSymlinkValue)

        dividerAttributes = view.findViewById(R.id.dividerAttributes)
        layoutAttributes = view.findViewById(R.id.layoutAttributes)
        cgAttributes = view.findViewById(R.id.cgAttributes)

        layoutTagsSection = view.findViewById(R.id.layoutTagsSection)
        btnEditTags = view.findViewById(R.id.btnEditTags)
        cgTags = view.findViewById(R.id.cgTags)
        txtNoTags = view.findViewById(R.id.txtNoTags)

        layoutPropertiesIconContainer = view.findViewById(R.id.layoutPropertiesIconContainer)
        layoutApkDetails = view.findViewById(R.id.layoutApkDetails)
        btnCopyApkPackage = view.findViewById(R.id.btnCopyApkPackage)
        txtApkPackageName = view.findViewById(R.id.txtApkPackageName)
        txtApkVersionValue = view.findViewById(R.id.txtApkVersionValue)
        txtApkInstalledValue = view.findViewById(R.id.txtApkInstalledValue)
        rowApkStatusActions = view.findViewById(R.id.rowApkStatusActions)
        badgeApkStatus = view.findViewById(R.id.badgeApkStatus)
        btnApkOpen = view.findViewById(R.id.btnApkOpen)
        txtApkTargetValue = view.findViewById(R.id.txtApkTargetValue)
        txtApkMinValue = view.findViewById(R.id.txtApkMinValue)
        btnApkPlayStore = view.findViewById(R.id.btnApkPlayStore)
        btnApkManifest = view.findViewById(R.id.btnApkManifest)
        btnApkCertificate = view.findViewById(R.id.btnApkCertificate)
        btnApkInstallAction = view.findViewById(R.id.btnApkInstallAction)

        layoutAudioTagDetails = view.findViewById(R.id.layoutAudioTagDetails)
        btnEditAudioTags = view.findViewById(R.id.btnEditAudioTags)
        rowAudioTitle = view.findViewById(R.id.rowAudioTitle)
        txtAudioTitle = view.findViewById(R.id.txtAudioTitle)
        rowAudioArtist = view.findViewById(R.id.rowAudioArtist)
        txtAudioArtist = view.findViewById(R.id.txtAudioArtist)
        rowAudioAlbum = view.findViewById(R.id.rowAudioAlbum)
        txtAudioAlbum = view.findViewById(R.id.txtAudioAlbum)
        rowAudioTechSpecs = view.findViewById(R.id.rowAudioTechSpecs)
        txtAudioTechSpecs = view.findViewById(R.id.txtAudioTechSpecs)

        layoutMediaStreamDetails = view.findViewById(R.id.layoutMediaStreamDetails)
        tableMediaStreams = view.findViewById(R.id.tableMediaStreams)

        setupWindowsProperties()
    }

    override fun onDestroyView() {
        super.onDestroyView()
        calcJob?.cancel()
    }

    private fun setupWindowsProperties() {
        val count = filePaths.size
        if (count == 0) return

        if (count == 1) {
            val path = filePaths.first()
            val isDirectory = isDirList.firstOrNull() ?: false
            val fileSize = fileSizes.firstOrNull() ?: 0L
            val lastModified = lastModifiedList.firstOrNull() ?: 0L

            val name = if (isNetwork) {
                path.substringAfterLast('/')
            } else {
                File(path).name
            }

            val parentPath = if (parentPathArg.isNotEmpty()) {
                parentPathArg
            } else if (isNetwork) {
                path.substringBeforeLast('/', "")
            } else {
                File(path).parent ?: ""
            }

            // 1. Header
            layoutRecentFilesDetails.visibility = View.GONE
            txtFilename.text = name
            layoutPropertiesIconContainer.setBackgroundResource(R.drawable.bg_icon_circle)
            val density = resources.displayMetrics.density
            imgPropertiesIcon.layoutParams.width = (28 * density).toInt()
            imgPropertiesIcon.layoutParams.height = (28 * density).toInt()
            val typedVal = android.util.TypedValue()
            requireContext().theme.resolveAttribute(android.R.attr.textColorPrimary, typedVal, true)
            imgPropertiesIcon.imageTintList = android.content.res.ColorStateList.valueOf(typedVal.data)
            imgPropertiesIcon.setImageResource(resolveIconRes(name, isDirectory, count))

            val (subtitle, fullType) = resolveFileType(name, isDirectory)
            txtTypeSubtitle.text = subtitle

            // 2. General Table
            lblType.text = if (isDirectory) getString(R.string.properties_label_type_general) else getString(R.string.properties_label_type)
            txtTypeValue.text = fullType

            if (!isDirectory) {
                val opensWith = resolveOpensWith(name)
                if (opensWith.isNotEmpty()) {
                    rowOpensWith.visibility = View.VISIBLE
                    txtOpensWithValue.text = opensWith
                } else {
                    rowOpensWith.visibility = View.GONE
                }
            } else {
                rowOpensWith.visibility = View.GONE
            }

            txtLocationValue.text = if (parentPath.isEmpty()) "/" else parentPath

            // 3. Size & Contains & Dimensions
            if (!isDirectory) {
                rowContains.visibility = View.GONE
                txtSizeValue.text = formatWindowsSize(fileSize)

                // Inspect physical disk allocation (sparse / incomplete download)
                if (!isNetwork) {
                    val file = java.io.File(path)
                    val alloc = za.kilowatch.ultimatefilemanager.util.SparseFileUtils.getFileAllocation(file)
                    if (alloc.isSparse) {
                        rowSizeOnDisk?.visibility = View.VISIBLE
                        val formattedAlloc = formatWindowsSize(alloc.allocatedBytes)
                        txtSizeOnDiskValue?.text = formattedAlloc
                        txtSizeOnDiskPercentage?.text = getString(R.string.properties_sparse_allocated_pct, alloc.allocationPercentage)
                        txtSizeOnDiskPercentage?.visibility = View.VISIBLE
                        badgeSparseWarning?.visibility = View.VISIBLE
                    } else {
                        rowSizeOnDisk?.visibility = View.GONE
                    }
                } else {
                    rowSizeOnDisk?.visibility = View.GONE
                }

                // Dimensions for images
                val ext = name.substringAfterLast('.').lowercase()
                val isRawImage = ext in za.kilowatch.ultimatefilemanager.viewer.FileViewerRouter.RAW_EXTENSIONS
                if (!isNetwork && (ext in setOf("jpg", "jpeg", "png", "webp", "heic", "heif", "avif", "jxl", "bmp", "gif") || isRawImage)) {
                    rowDimensions.visibility = View.VISIBLE
                    txtDimensionsValue.text = "…"
                    val ctx = context?.applicationContext
                    viewLifecycleOwner.lifecycleScope.launch(Dispatchers.IO) {
                        try {
                            val isSaf = ctx != null && (za.kilowatch.ultimatefilemanager.storage.SafTreeManager.isSafPath(path) ||
                                        za.kilowatch.ultimatefilemanager.storage.SafTreeManager.hasTreePermissionForPath(ctx, path))
                            val width: Int
                            val height: Int
                            if (isRawImage) {
                                val safUri = if (isSaf && ctx != null) {
                                    za.kilowatch.ultimatefilemanager.storage.SafTreeManager.getDocumentUriForPath(ctx, path)
                                } else null
                                val dims = za.kilowatch.ultimatefilemanager.viewer.DngDecodeHelper.readDimensions(
                                    ctx,
                                    if (isSaf) null else java.io.File(path),
                                    safUri
                                )
                                width = dims?.first ?: -1
                                height = dims?.second ?: -1
                            } else if (ext == "jxl") {
                                // BitmapFactory cannot read JXL headers; JxlCoder has no getSize().
                                // Decode at thumbnail size — decodeSampled returns proportional dims.
                                val (w, h) = try {
                                    val bytes = if (isSaf && ctx != null) {
                                        za.kilowatch.ultimatefilemanager.storage.SafTreeManager.openInputStream(ctx, path)?.use { it.readBytes() }
                                    } else {
                                        java.io.File(path).readBytes()
                                    }
                                    if (bytes != null) {
                                        val thumb = com.awxkee.jxlcoder.JxlCoder.decodeSampled(bytes, 256, 256)
                                        val dims = thumb.width to thumb.height
                                        thumb.recycle()
                                        dims
                                    } else -1 to -1
                                } catch (_: Exception) { -1 to -1 }
                                width = w; height = h
                            } else {
                                val options = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                                if (isSaf && ctx != null) {
                                    za.kilowatch.ultimatefilemanager.storage.SafTreeManager.openInputStream(ctx, path)?.use { inStream ->
                                        BitmapFactory.decodeStream(inStream, null, options)
                                    }
                                } else {
                                    BitmapFactory.decodeFile(path, options)
                                }
                                width = options.outWidth
                                height = options.outHeight
                            }
                            if (width > 0 && height > 0) {
                                val megapixels = (width * height) / 1_000_000.0
                                val mpString = if (megapixels >= 0.1) {
                                    String.format(Locale.getDefault(), " (%.1f MP)", megapixels)
                                } else ""
                                withContext(Dispatchers.Main) {
                                    if (isAdded) {
                                        txtDimensionsValue.text = "${width} x ${height}$mpString"
                                    }
                                }
                            } else {
                                withContext(Dispatchers.Main) {
                                    if (isAdded) rowDimensions.visibility = View.GONE
                                }
                            }
                        } catch (_: Exception) {
                            withContext(Dispatchers.Main) {
                                if (isAdded) rowDimensions.visibility = View.GONE
                            }
                        }
                    }
                } else {
                    rowDimensions.visibility = View.GONE
                }
            } else {
                // Single Folder
                rowDimensions.visibility = View.GONE
                rowContains.visibility = View.VISIBLE

                if (isNetwork) {
                    txtSizeValue.text = getString(R.string.properties_type_folder)
                    txtContainsValue.text = getString(R.string.properties_type_folder)
                } else {
                    txtSizeValue.text = getString(R.string.properties_calculating_size)
                    txtContainsValue.text = getString(R.string.properties_calculating_size)
                    calcJob?.cancel()
                    val ctx = context?.applicationContext
                    calcJob = viewLifecycleOwner.lifecycleScope.launch(Dispatchers.IO) {
                        var totalBytes = 0L
                        var totalFiles = 0
                        var totalFolders = 0

                        val isRoot = za.kilowatch.ultimatefilemanager.storage.RootShellWrapper.isRootPath(path)
                        val isSaf = !isRoot && ctx != null && (za.kilowatch.ultimatefilemanager.storage.SafTreeManager.isSafPath(path) ||
                                    za.kilowatch.ultimatefilemanager.storage.SafTreeManager.hasTreePermissionForPath(ctx, path))

                        if (isRoot) {
                            val items = za.kilowatch.ultimatefilemanager.storage.RootShellWrapper.listFiles(path)
                            for (item in items) {
                                if (item.isDirectory) {
                                    totalFolders++
                                } else {
                                    totalFiles++
                                    totalBytes += item.length()
                                }
                            }
                        } else if (isSaf && ctx != null) {
                            val items = za.kilowatch.ultimatefilemanager.storage.SafTreeManager.walkSafTopDown(ctx, path)
                            for (item in items) {
                                if (item.isDirectory) {
                                    totalFolders++
                                } else {
                                    totalFiles++
                                    totalBytes += item.length()
                                }
                            }
                        } else {
                            val folder = File(path)
                            if (folder.exists() && folder.isDirectory) {
                                folder.walkTopDown().onEnter { true }.forEach { sub ->
                                    if (sub != folder) {
                                        if (sub.isDirectory) {
                                            totalFolders++
                                        } else if (sub.isFile) {
                                            totalFiles++
                                            totalBytes += sub.length()
                                        }
                                    }
                                }
                            }
                        }

                        withContext(Dispatchers.Main) {
                            if (!isAdded) return@withContext
                            txtSizeValue.text = formatWindowsSize(totalBytes)
                            txtContainsValue.text = String.format(Locale.getDefault(), "%d Files, %d Folders", totalFiles, totalFolders)
                        }
                    }
                }
            }

            // 4. Timestamps
            if (lastModified > 0L) {
                dividerDates.visibility = View.VISIBLE
                tableTimestamps.visibility = View.VISIBLE
                try {
                    val sdf = SimpleDateFormat("EEEE, d MMMM yyyy, h:mm:ss a", Locale.getDefault())
                    txtModifiedValue.text = sdf.format(Date(lastModified))
                } catch (e: Exception) {
                    txtModifiedValue.text = ""
                }
            } else {
                dividerDates.visibility = View.GONE
                tableTimestamps.visibility = View.GONE
            }

            // 4.5 Root / POSIX Metadata
            val isRoot = !isNetwork && (za.kilowatch.ultimatefilemanager.storage.RootShellWrapper.isRootPath(path) || path == "/")
            if (isRoot) {
                dividerRoot.visibility = View.VISIBLE
                tableRootProperties.visibility = View.VISIBLE
                viewLifecycleOwner.lifecycleScope.launch(Dispatchers.IO) {
                    val posix = za.kilowatch.ultimatefilemanager.storage.RootShellWrapper.getPosixPermissions(path)
                    val ownerGroup = za.kilowatch.ultimatefilemanager.storage.RootShellWrapper.getOwnerGroup(path)
                    val selinux = za.kilowatch.ultimatefilemanager.storage.RootShellWrapper.getSelinuxContext(path)
                    withContext(Dispatchers.Main) {
                        if (!isAdded) return@withContext
                        if (posix != null) {
                            rowPermissions.visibility = View.VISIBLE
                            txtPermissionsValue.text = posix
                            rowPermissions.isClickable = true
                            rowPermissions.setOnClickListener {
                                showChmodDialog(path, txtPermissionsValue.text.toString(), txtPermissionsValue)
                            }
                        } else {
                            rowPermissions.visibility = View.GONE
                        }
                        if (ownerGroup != null) {
                            rowOwnerGroup.visibility = View.VISIBLE
                            txtOwnerGroupValue.text = ownerGroup
                        } else {
                            rowOwnerGroup.visibility = View.GONE
                        }
                        if (selinux != null) {
                            rowSelinux.visibility = View.VISIBLE
                            txtSelinuxValue.text = selinux
                        } else {
                            rowSelinux.visibility = View.GONE
                        }
                    }
                }
            } else {
                dividerRoot.visibility = View.GONE
                tableRootProperties.visibility = View.GONE
            }

            // 5. Attributes
            setupAttributes(listOf(path), booleanArrayOf(isDirectory))

            // 6. Tags (Single file only)
            if (!isDirectory && !isRoot) {
                layoutTagsSection.visibility = View.VISIBLE
                loadTags(path)
                btnEditTags.setOnClickListener { showEditTagsDialog(path) }
            } else {
                layoutTagsSection.visibility = View.GONE
            }

            // 7. APK / XAPK Details (Single file, mobile only)
            val isMobile = context != null && !za.kilowatch.ultimatefilemanager.util.DeviceUtils.isTvDevice(context)
            val isApkOrBundle = !isDirectory && !isNetwork && za.kilowatch.ultimatefilemanager.util.ApkPackageDetailsHelper.isApkOrBundle(name)
            if (isMobile && isApkOrBundle) {
                loadApkDetails(path, name)
            } else {
                layoutApkDetails.visibility = View.GONE
            }

            // 8. Audio Tags (Single audio file, mobile only)
            val ext = name.substringAfterLast('.', "").lowercase()
            val isAudio = !isDirectory && !isNetwork && za.kilowatch.ultimatefilemanager.viewer.FileViewerRouter.isAudio(ext)
            if (isMobile && isAudio) {
                loadAudioTagDetails(path)
            } else {
                layoutAudioTagDetails.visibility = View.GONE
            }

            // 9. FFmpeg Media Stream Details (Single video or audio file)
            val isVideoOrAudio = !isDirectory && !isNetwork &&
                (FileViewerRouter.isVideo(ext) || FileViewerRouter.isAudio(ext))
            if (isVideoOrAudio && za.kilowatch.ultimatefilemanager.media.FFmpegMediaHelper.isAvailable()) {
                loadMediaStreamDetails(path)
            } else {
                layoutMediaStreamDetails.visibility = View.GONE
            }

        } else {
            // Multiple Items Selected
            layoutApkDetails.visibility = View.GONE
            layoutAudioTagDetails.visibility = View.GONE
            layoutMediaStreamDetails.visibility = View.GONE
            dividerRoot.visibility = View.GONE
            tableRootProperties.visibility = View.GONE

            val directFiles = isDirList.count { !it }
            val directFolders = isDirList.count { it }

            // 1. Header
            txtFilename.text = getString(R.string.properties_multiple_items_title, count)
            val propsCtx = requireContext()
            val multiFolderTint = if (za.kilowatch.ultimatefilemanager.util.DeviceUtils.isTvDevice(propsCtx)) {
                za.kilowatch.ultimatefilemanager.settings.DefaultIconColorManager.getTvIconTint(propsCtx)
            } else {
                za.kilowatch.ultimatefilemanager.settings.DefaultIconColorManager.getMobileIconTint(propsCtx)
            }
            za.kilowatch.ultimatefilemanager.settings.IconCustomizationManager.applyFolderIcon(
                propsCtx,
                imgPropertiesIcon,
                isNetwork = isNetwork,
                defaultTint = multiFolderTint
            )
            val directBreakdown = String.format(Locale.getDefault(), "%d files, %d folders", directFiles, directFolders)
            txtTypeSubtitle.text = "${getString(R.string.properties_type_multiple)} ($directBreakdown)"

            // 2. General Table
            lblType.text = getString(R.string.properties_label_type_general)
            txtTypeValue.text = getString(R.string.properties_type_multiple)
            rowOpensWith.visibility = View.GONE
            rowDimensions.visibility = View.GONE

            val resolvedLocation = resolveMultiLocationDisplay(filePaths, isNetwork)
            txtLocationValue.text = when {
                resolvedLocation != null -> resolvedLocation
                filePaths.size <= 1 && parentPathArg.isNotEmpty() -> parentPathArg
                else -> getString(R.string.properties_location_multiple)
            }

            rowContains.visibility = View.VISIBLE
            txtContainsValue.text = directBreakdown
            rowSizeOnDisk?.visibility = View.GONE

            // 3. Size & Scanning
            if (isNetwork) {
                val totalKnownSize = fileSizes.sum()
                txtSizeValue.text = formatWindowsSize(totalKnownSize)
            } else {
                txtSizeValue.text = getString(R.string.properties_calculating_size)
                calcJob?.cancel()
                val ctx = context?.applicationContext
                calcJob = viewLifecycleOwner.lifecycleScope.launch(Dispatchers.IO) {
                    var totalBytes = 0L
                    var totalFiles = 0
                    var totalFolders = 0

                    for (i in filePaths.indices) {
                        val p = filePaths[i]
                        val isD = isDirList.getOrNull(i) ?: false
                        val isRoot = za.kilowatch.ultimatefilemanager.storage.RootShellWrapper.isRootPath(p)
                        val isSaf = !isRoot && ctx != null && (za.kilowatch.ultimatefilemanager.storage.SafTreeManager.isSafPath(p) ||
                                    za.kilowatch.ultimatefilemanager.storage.SafTreeManager.hasTreePermissionForPath(ctx, p))

                        if (isRoot) {
                            if (isD) {
                                totalFolders++
                                val items = za.kilowatch.ultimatefilemanager.storage.RootShellWrapper.listFiles(p)
                                for (item in items) {
                                    if (item.isDirectory) {
                                        totalFolders++
                                    } else {
                                        totalFiles++
                                        totalBytes += item.length()
                                    }
                                }
                            } else {
                                totalFiles++
                                totalBytes += za.kilowatch.ultimatefilemanager.storage.RootShellWrapper.getFileSize(p).coerceAtLeast(0L)
                            }
                        } else if (isSaf && ctx != null) {
                            if (isD) {
                                totalFolders++
                                val items = za.kilowatch.ultimatefilemanager.storage.SafTreeManager.walkSafTopDown(ctx, p)
                                for (item in items) {
                                    if (item.isDirectory) {
                                        totalFolders++
                                    } else {
                                        totalFiles++
                                        totalBytes += item.length()
                                    }
                                }
                            } else {
                                totalFiles++
                                totalBytes += za.kilowatch.ultimatefilemanager.storage.SafTreeManager.getFileSize(ctx, p).coerceAtLeast(0L)
                            }
                        } else {
                            val f = File(p)
                            if (!f.exists()) continue

                            if (isD || f.isDirectory) {
                                totalFolders++
                                f.walkTopDown().onEnter { true }.forEach { sub ->
                                    if (sub != f) {
                                        if (sub.isDirectory) {
                                            totalFolders++
                                        } else if (sub.isFile) {
                                            totalFiles++
                                            totalBytes += sub.length()
                                        }
                                    }
                                }
                            } else {
                                totalFiles++
                                totalBytes += f.length()
                            }
                        }
                    }

                    withContext(Dispatchers.Main) {
                        if (!isAdded) return@withContext
                        txtSizeValue.text = formatWindowsSize(totalBytes)
                        txtContainsValue.text = String.format(Locale.getDefault(), "%d Files, %d Folders", totalFiles, totalFolders)
                    }
                }
            }

            // Timestamps: for multiple items, hide modified date or show common date if identical
            val allSameDate = lastModifiedList.isNotEmpty() && lastModifiedList.all { it == lastModifiedList[0] && it > 0L }
            if (allSameDate) {
                dividerDates.visibility = View.VISIBLE
                tableTimestamps.visibility = View.VISIBLE
                val sdf = SimpleDateFormat("EEEE, d MMMM yyyy, h:mm:ss a", Locale.getDefault())
                txtModifiedValue.text = sdf.format(Date(lastModifiedList[0]))
            } else {
                dividerDates.visibility = View.GONE
                tableTimestamps.visibility = View.GONE
            }

            // 4. Attributes
            setupAttributes(filePaths, isDirList)

            // 5. Recent Files per-file scrollable breakdown
            if (isRecentFiles && count > 1) {
                layoutRecentFilesDetails.visibility = View.VISIBLE
                populateRecentFilesBreakdown()
            } else {
                layoutRecentFilesDetails.visibility = View.GONE
            }

            // 6. TV D-pad scrollability when no focusable per-file rows are present
            configureTvRootScrollIfNeeded()

            // Tags hidden for multi items
            layoutTagsSection.visibility = View.GONE
        }
    }

    private fun populateRecentFilesBreakdown() {
        val ctx = context ?: return
        containerRecentFilesList.removeAllViews()

        val inflater = LayoutInflater.from(ctx)
        val isTv = za.kilowatch.ultimatefilemanager.util.DeviceUtils.isTvDevice(ctx)
        val dateFormatter = SimpleDateFormat("d MMM yyyy, h:mm a", Locale.getDefault())
        val displayCount = minOf(filePaths.size, MAX_RECENT_DETAIL_ITEMS)

        val tvFocusTextColor = if (isTv) {
            val tv = TypedValue()
            if (ctx.theme.resolveAttribute(R.attr.ufmFocusFillText, tv, true)) tv.data else Color.BLACK
        } else 0
        val tvUnfocusedPrimary = if (isTv) ContextCompat.getColor(ctx, R.color.tv_text_primary) else 0
        val tvUnfocusedSecondary = if (isTv) ContextCompat.getColor(ctx, R.color.tv_text_secondary) else 0

        for (i in 0 until displayCount) {
            val path = filePaths[i]
            val isDir = isDirList.getOrNull(i) ?: false
            val size = fileSizes.getOrNull(i) ?: 0L
            val lastMod = lastModifiedList.getOrNull(i) ?: 0L

            val decodedName = if (path.startsWith("content://")) {
                decodePercentSafe(path).substringAfterLast('/')
            } else {
                path.trimEnd(File.separatorChar, '/').substringAfterLast(File.separatorChar).substringAfterLast('/')
            }

            val parentDisplay = extractParentPath(path, isNetwork).ifEmpty { "/" }
            val sizeText = Formatter.formatFileSize(ctx, size)
            val metaText = if (lastMod > 0L) {
                "$sizeText · ${dateFormatter.format(Date(lastMod))}"
            } else {
                sizeText
            }

            val row = inflater.inflate(R.layout.item_property_recent_file, containerRecentFilesList, false)
            val imgIcon = row.findViewById<ImageView>(R.id.imgRecentItemIcon)
            val txtName = row.findViewById<TextView>(R.id.txtRecentItemName)
            val txtPath = row.findViewById<TextView>(R.id.txtRecentItemPath)
            val txtMeta = row.findViewById<TextView>(R.id.txtRecentItemMeta)

            imgIcon.setImageResource(resolveIconRes(decodedName, isDir, 1))
            txtName.text = decodedName
            txtPath.text = parentDisplay
            txtMeta.text = metaText

            if (isTv) {
                row.setBackgroundResource(R.drawable.selector_tv_item_row)
                row.isFocusable = true
                row.isFocusableInTouchMode = false
                applyTvRowFocusColors(
                    hasFocus = false,
                    imgIcon = imgIcon,
                    txtName = txtName,
                    txtPath = txtPath,
                    txtMeta = txtMeta,
                    focusedColor = tvFocusTextColor,
                    unfocusedPrimary = tvUnfocusedPrimary,
                    unfocusedSecondary = tvUnfocusedSecondary
                )
                row.setOnFocusChangeListener { _, hasFocus ->
                    applyTvRowFocusColors(
                        hasFocus = hasFocus,
                        imgIcon = imgIcon,
                        txtName = txtName,
                        txtPath = txtPath,
                        txtMeta = txtMeta,
                        focusedColor = tvFocusTextColor,
                        unfocusedPrimary = tvUnfocusedPrimary,
                        unfocusedSecondary = tvUnfocusedSecondary
                    )
                }
                if (i == 0) {
                    row.setOnKeyListener { _, keyCode, event ->
                        if (event.action == KeyEvent.ACTION_DOWN &&
                            keyCode == KeyEvent.KEYCODE_DPAD_UP &&
                            scrollPropertiesRoot.canScrollVertically(-1)
                        ) {
                            scrollPropertiesRoot.smoothScrollTo(0, 0)
                            true
                        } else {
                            false
                        }
                    }
                }
            }

            containerRecentFilesList.addView(row)
        }

        val remaining = filePaths.size - displayCount
        if (remaining > 0) {
            txtRecentFilesMoreCount.text = getString(R.string.properties_more_items_count, remaining)
            txtRecentFilesMoreCount.visibility = View.VISIBLE
            if (isTv) {
                txtRecentFilesMoreCount.setBackgroundResource(R.drawable.selector_tv_item_row)
                txtRecentFilesMoreCount.isFocusable = true
                txtRecentFilesMoreCount.isFocusableInTouchMode = false
                txtRecentFilesMoreCount.setTextColor(tvUnfocusedSecondary)
                txtRecentFilesMoreCount.setOnFocusChangeListener { _, hasFocus ->
                    txtRecentFilesMoreCount.setTextColor(if (hasFocus) tvFocusTextColor else tvUnfocusedSecondary)
                }
            }
        } else {
            txtRecentFilesMoreCount.visibility = View.GONE
            txtRecentFilesMoreCount.isFocusable = false
        }
    }

    private fun applyTvRowFocusColors(
        hasFocus: Boolean,
        imgIcon: ImageView,
        txtName: TextView,
        txtPath: TextView,
        txtMeta: TextView,
        focusedColor: Int,
        unfocusedPrimary: Int,
        unfocusedSecondary: Int
    ) {
        val primary = if (hasFocus) focusedColor else unfocusedPrimary
        val secondary = if (hasFocus) focusedColor else unfocusedSecondary
        imgIcon.imageTintList = ColorStateList.valueOf(primary)
        txtName.setTextColor(primary)
        txtPath.setTextColor(secondary)
        txtMeta.setTextColor(secondary)
    }

    private fun configureTvRootScrollIfNeeded() {
        val ctx = context ?: return
        if (!za.kilowatch.ultimatefilemanager.util.DeviceUtils.isTvDevice(ctx)) return
        if (isRecentFiles && filePaths.size > 1) {
            scrollPropertiesRoot.isFocusable = false
            scrollPropertiesRoot.setOnKeyListener(null)
            return
        }
        scrollPropertiesRoot.isFocusable = true
        scrollPropertiesRoot.setOnKeyListener { v, keyCode, event ->
            val scrollView = v as? NestedScrollView ?: return@setOnKeyListener false
            if (event.action == KeyEvent.ACTION_DOWN) {
                val step = (72 * v.resources.displayMetrics.density).toInt()
                when (keyCode) {
                    KeyEvent.KEYCODE_DPAD_DOWN -> {
                        val next = android.view.FocusFinder.getInstance()
                            .findNextFocus(scrollView, scrollView.findFocus(), View.FOCUS_DOWN)
                        if (next == null && scrollView.canScrollVertically(1)) {
                            scrollView.smoothScrollBy(0, step)
                            true
                        } else {
                            false
                        }
                    }
                    KeyEvent.KEYCODE_DPAD_UP -> {
                        val next = android.view.FocusFinder.getInstance()
                            .findNextFocus(scrollView, scrollView.findFocus(), View.FOCUS_UP)
                        if (next == null && scrollView.canScrollVertically(-1)) {
                            scrollView.smoothScrollBy(0, -step)
                            true
                        } else {
                            false
                        }
                    }
                    else -> false
                }
            } else {
                false
            }
        }
    }

    private fun setupAttributes(paths: List<String>, isDirArray: BooleanArray) {
        cgAttributes.removeAllViews()
        val context = context ?: return

        // Check read-only / writable
        if (!isNetwork) {
            val allFiles = paths.map { File(it) }
            val hasReadOnly = allFiles.any { it.exists() && !it.canWrite() }
            val allReadOnly = allFiles.all { it.exists() && !it.canWrite() }

            if (allReadOnly) {
                addAttributeChip(getString(R.string.properties_attr_read_only))
            } else if (!hasReadOnly) {
                addAttributeChip(getString(R.string.properties_attr_read_write))
            }
        }

        // Check hidden
        val hasHidden = paths.any { p ->
            val name = p.substringAfterLast(if (isNetwork) '/' else File.separatorChar)
            name.startsWith(".") || HiddenFilesManager.isPathJunkOrHidden(p)
        }
        if (hasHidden) {
            addAttributeChip(getString(R.string.properties_attr_hidden))
        }

        // Check protected
        val hasProtected = paths.any { p ->
            ProtectedFilesManager.isProtected(context, p)
        }
        if (hasProtected) {
            addAttributeChip(getString(R.string.properties_attr_protected))
        }

        // Check pinned
        val hasPinned = paths.any { p ->
            PinnedFilesManager.isPinned(context, p)
        }
        if (hasPinned) {
            addAttributeChip(getString(R.string.properties_attr_pinned))
        }

        // If no attributes, show read/write
        if (cgAttributes.childCount == 0) {
            addAttributeChip(getString(R.string.properties_attr_read_write))
        }
    }

    private fun addAttributeChip(label: String) {
        val context = context ?: return
        val chip = Chip(context).apply {
            text = label
            isClickable = false
            isFocusable = false
            setEnsureMinTouchTargetSize(false)
            chipMinHeight = resources.displayMetrics.density * 28f
            textSize = 12f
            setChipBackgroundColorResource(android.R.color.transparent)
            setChipStrokeColorResource(com.google.android.material.R.color.material_on_surface_stroke)
            chipStrokeWidth = resources.displayMetrics.density * 1f
        }
        cgAttributes.addView(chip)
    }

    private fun formatWindowsSize(bytes: Long): String {
        val context = context ?: return "$bytes bytes"
        val human = Formatter.formatFileSize(context, bytes)
        val exact = String.format(Locale.getDefault(), "%,d bytes", bytes)
        return "$human ($exact)"
    }

    private fun resolveFileType(name: String, isDirectory: Boolean): Pair<String, String> {
        if (isDirectory) {
            val folderStr = getString(R.string.properties_type_folder)
            return Pair(folderStr, folderStr)
        }

        val ext = name.substringAfterLast('.', "").lowercase()
        if (ext.isEmpty()) {
            return Pair("File", "File")
        }

        return when (ext) {
            "jpg", "jpeg" -> Pair("JPEG image (.${ext})", "JPEG Image (.${ext})")
            "png", "apng" -> Pair("${ext.uppercase()} image (.${ext})", "${ext.uppercase()} Image (.${ext})")
            "gif" -> Pair("GIF image (.gif)", "GIF Image (.gif)")
            "webp" -> Pair("WEBP image (.webp)", "WEBP Image (.webp)")
            "svg" -> Pair("SVG image (.svg)", "Scalable Vector Graphics (.svg)")
            "svgz" -> Pair("Compressed SVG image (.svgz)", "Gzipped Scalable Vector Graphics (.svgz)")
            "bmp" -> Pair("BMP image (.bmp)", "Bitmap Image (.bmp)")
            "heic", "heif", "hif", "avif", "avifs" -> Pair("${ext.uppercase()} image (.${ext})", "${ext.uppercase()} Image (.${ext})")
            "jxl" -> Pair("JPEG XL image (.jxl)", "JPEG XL Image (.jxl)")
            "hdr", "exr" -> Pair("${ext.uppercase()} HDR image (.${ext})", "${ext.uppercase()} High Dynamic Range Image (.${ext})")
            "mpo", "jps", "pns" -> Pair("3D stereoscopic image (.${ext})", "3D Stereoscopic Image (.${ext})")
            "tiff", "tif" -> Pair("TIFF image (.${ext})", "Tagged Image File Format (.${ext})")
            "ico", "cur", "ani" -> Pair("Icon / Cursor image (.${ext})", "Windows Icon / Cursor (.${ext})")
            "tga", "targa", "dds" -> Pair("${ext.uppercase()} texture image (.${ext})", "${ext.uppercase()} Texture Image (.${ext})")
            "psd", "psb" -> Pair("Photoshop document (.${ext})", "Adobe Photoshop Document (.${ext})")
            "ai" -> Pair("Illustrator artwork (.ai)", "Adobe Illustrator Artwork (.ai)")
            "xcf" -> Pair("GIMP image (.xcf)", "GIMP Image Document (.xcf)")
            "kra" -> Pair("Krita document (.kra)", "Krita Painting Document (.kra)")
            "clip" -> Pair("Clip Studio document (.clip)", "Clip Studio Paint Document (.clip)")
            "wbmp", "pcx", "pbm", "pgm", "ppm", "pnm" -> Pair("${ext.uppercase()} bitmap (.${ext})", "${ext.uppercase()} Bitmap Image (.${ext})")
            "wmf", "emf" -> Pair("Windows Metafile (.${ext})", "Windows Metafile Vector Graphics (.${ext})")

            // Camera RAW
            "cr2", "cr3", "crw" -> Pair("Canon RAW image (.${ext})", "Canon Camera RAW Image (.${ext})")
            "nef", "nrw" -> Pair("Nikon RAW image (.${ext})", "Nikon Camera RAW Image (.${ext})")
            "arw", "srf", "sr2" -> Pair("Sony RAW image (.${ext})", "Sony Camera RAW Image (.${ext})")
            "raf" -> Pair("Fujifilm RAW image (.raf)", "Fujifilm Camera RAW Image (.raf)")
            "rw2" -> Pair("Panasonic RAW image (.rw2)", "Panasonic Lumix RAW Image (.rw2)")
            "orf" -> Pair("Olympus RAW image (.orf)", "Olympus Camera RAW Image (.orf)")
            "pef", "ptx" -> Pair("Pentax RAW image (.${ext})", "Pentax Camera RAW Image (.${ext})")
            "dng" -> Pair("Adobe DNG image (.dng)", "Digital Negative RAW Image (.dng)")
            "3fr" -> Pair("Hasselblad RAW image (.3fr)", "Hasselblad Camera RAW Image (.3fr)")
            "rwl" -> Pair("Leica RAW image (.rwl)", "Leica Camera RAW Image (.rwl)")
            "iiq" -> Pair("Phase One RAW image (.iiq)", "Phase One Camera RAW Image (.iiq)")
            "mef" -> Pair("Mamiya RAW image (.mef)", "Mamiya Camera RAW Image (.mef)")
            "srw" -> Pair("Samsung RAW image (.srw)", "Samsung Camera RAW Image (.srw)")
            "x3f" -> Pair("Sigma RAW image (.x3f)", "Sigma Foveon RAW Image (.x3f)")
            "erf" -> Pair("Epson RAW image (.erf)", "Epson Camera RAW Image (.erf)")
            "kdc", "dcr", "k25" -> Pair("Kodak RAW image (.${ext})", "Kodak Camera RAW Image (.${ext})")
            "mrw" -> Pair("Minolta RAW image (.mrw)", "Minolta Camera RAW Image (.mrw)")
            "mos" -> Pair("Leaf RAW image (.mos)", "Leaf Camera RAW Image (.mos)")
            "raw" -> Pair("RAW image (.raw)", "Raw Camera Image (.raw)")

            // Documents, Spreadsheets & Presentations
            "pdf" -> Pair("PDF Document (.pdf)", "Adobe Acrobat Document (.pdf)")
            "doc", "docx" -> Pair("Word Document (.${ext})", "Microsoft Word Document (.${ext})")
            "xls", "xlsx", "csv" -> Pair("Excel Worksheet (.${ext})", "Microsoft Excel Worksheet (.${ext})")
            in FileViewerRouter.PRESENTATION_EXTENSIONS -> Pair("Presentation (.${ext})", "Presentation Slide Deck (.${ext})")
            in FileViewerRouter.SUBTITLE_EXTENSIONS -> Pair("${ext.uppercase()} Subtitle (.${ext})", "${ext.uppercase()} Subtitle File (.${ext})")
            "txt" -> Pair("Text Document (.txt)", "Plain Text Document (.txt)")
            "json" -> Pair("JSON File (.json)", "JSON Source File (.json)")
            "xml" -> Pair("XML Document (.xml)", "XML Document (.xml)")
            "html", "htm" -> Pair("HTML Document (.${ext})", "HTML Document (.${ext})")
            "md", "markdown" -> Pair("Markdown Document (.${ext})", "Markdown Document (.${ext})")
            "zip" -> Pair("ZIP archive (.zip)", "Compressed (zipped) Folder (.zip)")
            "7z" -> Pair("7Z archive (.7z)", "7-Zip Archive (.7z)")
            "rar" -> Pair("RAR archive (.rar)", "WinRAR Archive (.rar)")
            "tar", "gz", "bz2", "xz" -> Pair("${ext.uppercase()} archive (.${ext})", "${ext.uppercase()} Archive (.${ext})")

            // Videos
            "mp4" -> Pair("MP4 video (.mp4)", "MP4 Video (.mp4)")
            "mkv" -> Pair("MKV video (.mkv)", "Matroska Video (.mkv)")
            "avi" -> Pair("AVI video (.avi)", "Audio Video Interleave (.avi)")
            "mov", "qt" -> Pair("QuickTime video (.${ext})", "QuickTime Movie (.${ext})")
            "mjpeg", "mjpg", "mjp" -> Pair("Motion JPEG video (.${ext})", "Motion JPEG Video (.${ext})")
            "m4v" -> Pair("Apple video (.m4v)", "Apple Video Container (.m4v)")
            "webm" -> Pair("WebM video (.webm)", "WebM Video (.webm)")
            "wmv", "asf", "wm" -> Pair("Windows Media video (.${ext})", "Windows Media Video (.${ext})")
            "flv", "f4v" -> Pair("Flash video (.${ext})", "Flash Video (.${ext})")
            "3gp", "3g2", "3gp2" -> Pair("3GPP video (.${ext})", "3GPP Multimedia Video (.${ext})")
            "ts", "m2ts", "mts", "m2t", "tp", "trp" -> Pair("Transport Stream video (.${ext})", "MPEG Transport Stream Video (.${ext})")
            "vob", "evo" -> Pair("DVD video object (.${ext})", "DVD Video Object (.${ext})")
            "mpg", "mpeg", "mpe", "m1v", "m2v", "mpv" -> Pair("MPEG video (.${ext})", "MPEG Video (.${ext})")
            "ogv", "ogm" -> Pair("Ogg video (.${ext})", "Ogg Media Video (.${ext})")
            "rm", "rmvb" -> Pair("RealMedia video (.${ext})", "RealMedia Video (.${ext})")
            "mxf" -> Pair("MXF broadcast video (.mxf)", "Material Exchange Format Video (.mxf)")
            "dv" -> Pair("Digital video (.dv)", "Digital Video Recording (.dv)")
            "divx", "xvid" -> Pair("${ext.uppercase()} video (.${ext})", "${ext.uppercase()} Video (.${ext})")
            "mk3d" -> Pair("Matroska 3D video (.mk3d)", "Matroska 3D Stereoscopic Video (.mk3d)")

            // Audio
            "mp3" -> Pair("MP3 audio (.mp3)", "MP3 Audio (.mp3)")
            "flac" -> Pair("FLAC audio (.flac)", "Free Lossless Audio (.flac)")
            "wav" -> Pair("WAV audio (.wav)", "Waveform Audio (.wav)")
            "m4a", "aac", "ogg" -> Pair("${ext.uppercase()} audio (.${ext})", "${ext.uppercase()} Audio (.${ext})")
            "apk" -> Pair("Android Package (.apk)", "Android Application Package (.apk)")
            "xapk" -> Pair("Split APK Bundle (.xapk)", "Split Android Application Package (.xapk)")
            "apks" -> Pair("Split APK Bundle (.apks)", "Split Android Application Package (.apks)")
            "apkm" -> Pair("APKMirror Bundle (.apkm)", "APKMirror Application Package (.apkm)")
            "aab" -> Pair("Android App Bundle (.aab)", "Android App Bundle (.aab)")
            else -> Pair("${ext.uppercase()} File (.${ext})", "${ext.uppercase()} File (.${ext})")
        }
    }

    private fun resolveOpensWith(name: String): String {
        val ext = name.substringAfterLast('.', "").lowercase()
        return when {
            ext in FileViewerRouter.IMAGE_EXTENSIONS -> getString(R.string.properties_viewer_photo)
            FileViewerRouter.isVideo(ext) || FileViewerRouter.isAudio(ext) -> getString(R.string.properties_viewer_player)
            ext in FileViewerRouter.PRESENTATION_EXTENSIONS -> getString(R.string.open_as_presentation)
            ext in FileViewerRouter.SUBTITLE_EXTENSIONS -> getString(R.string.properties_viewer_text)
            ext in FileViewerRouter.TEXT_EXTENSIONS || FileViewerRouter.isDotConfigFile(name) -> getString(R.string.properties_viewer_text)
            ext in setOf("zip", "7z", "rar", "tar", "gz", "bz2", "xz", "iso", "jar") -> getString(R.string.properties_viewer_archive)
            ext in setOf("xls", "xlsx", "csv", "xlsm", "xltx", "xltm", "xlt", "xlsb") -> getString(R.string.properties_viewer_spreadsheet)
            ext == "pdf" -> getString(R.string.properties_viewer_pdf)
            ext in setOf("apk", "xapk", "apks", "apkm") -> "Package Installer"
            else -> getString(R.string.properties_viewer_default)
        }
    }

    private fun resolveIconRes(name: String, isDirectory: Boolean, count: Int): Int {
        if (count > 1) return R.drawable.ic_folder
        if (isDirectory) return R.drawable.ic_folder

        val ext = name.substringAfterLast('.', "").lowercase()
        return when {
            ext in FileViewerRouter.IMAGE_EXTENSIONS -> R.drawable.ic_file_image
            FileViewerRouter.isVideo(ext) -> R.drawable.ic_file_video
            FileViewerRouter.isAudio(ext) -> R.drawable.ic_file_audio
            ext in setOf("zip", "7z", "rar", "tar", "gz", "bz2", "xz", "iso", "jar") -> R.drawable.ic_file_archive
            ext == "pdf" -> R.drawable.ic_file_pdf
            ext in setOf("doc", "docx") -> R.drawable.ic_file_word
            ext in setOf("xls", "xlsx", "csv", "xlsm", "xltx", "xltm", "xlt", "xlsb") -> R.drawable.ic_file_spreadsheet
            ext in FileViewerRouter.PRESENTATION_EXTENSIONS -> R.drawable.ic_file_presentation
            ext in FileViewerRouter.SUBTITLE_EXTENSIONS -> R.drawable.ic_file_subtitle
            ext in FileViewerRouter.TEXT_EXTENSIONS || FileViewerRouter.isDotConfigFile(name) -> R.drawable.ic_file_code
            ext in setOf("apk", "aab", "xapk", "apks", "apkm") -> R.drawable.ic_file_apk
            else -> R.drawable.ic_file_generic
        }
    }

    private fun loadTags(singlePath: String) {
        cgTags.removeAllViews()
        val tags = FileTagsManager.getTags(requireContext(), singlePath)
        if (tags.isEmpty()) {
            txtNoTags.visibility = View.VISIBLE
            cgTags.visibility = View.GONE
        } else {
            txtNoTags.visibility = View.GONE
            cgTags.visibility = View.VISIBLE

            for (tag in tags) {
                val chip = LayoutInflater.from(requireContext())
                    .inflate(R.layout.item_tag_chip, cgTags, false) as Chip
                chip.text = "#$tag"
                cgTags.addView(chip)
            }
        }
    }

    private fun showEditTagsDialog(singlePath: String) {
        val currentTags = FileTagsManager.getTags(requireContext(), singlePath)
        val allCreatedTags = FileTagsManager.getAllCreatedTags(requireContext())
        val isTv = za.kilowatch.ultimatefilemanager.util.DeviceUtils.isTvDevice(requireContext())

        val layoutRes = if (isTv) R.layout.dialog_edit_tags_tv else R.layout.dialog_edit_tags
        val dialogView = LayoutInflater.from(requireContext()).inflate(layoutRes, null)
        val edtInput = dialogView.findViewById<TextInputEditText>(R.id.edtTagsInput)
        val txtHeader = dialogView.findViewById<TextView>(R.id.txtCreatedTagsHeader)
        val cgExisting = dialogView.findViewById<ChipGroup>(R.id.cgExistingTags)

        val chipsMap = mutableMapOf<String, Chip>()

        if (allCreatedTags.isNotEmpty()) {
            txtHeader.visibility = View.VISIBLE
            for (tag in allCreatedTags) {
                val chip = LayoutInflater.from(requireContext())
                    .inflate(R.layout.item_tag_chip, cgExisting, false) as Chip
                chip.text = "#$tag"
                cgExisting.addView(chip)
                chipsMap[tag] = chip
            }
        }

        fun updateChipsFromInput(inputStr: String) {
            val parsedTags = FileTagsManager.sanitizeAndSplit(inputStr).toSet()
            for ((cleanTag, chip) in chipsMap) {
                chip.setOnCheckedChangeListener(null)
                chip.isChecked = parsedTags.contains(cleanTag)
                chip.setOnCheckedChangeListener { _, isChecked ->
                    val currentText = edtInput.text?.toString() ?: ""
                    val tagsList = FileTagsManager.sanitizeAndSplit(currentText).toMutableList()
                    if (isChecked) {
                        if (!tagsList.contains(cleanTag)) {
                            tagsList.add(cleanTag)
                        }
                    } else {
                        tagsList.remove(cleanTag)
                    }
                    edtInput.setText(tagsList.joinToString(", "))
                    edtInput.setSelection(edtInput.text?.length ?: 0)
                }
            }
        }

        val initialText = currentTags.joinToString(", ")
        edtInput.setText(initialText)
        edtInput.setSelection(edtInput.text?.length ?: 0)
        updateChipsFromInput(initialText)

        edtInput.addTextChangedListener(object : android.text.TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {}
            override fun afterTextChanged(s: android.text.Editable?) {
                updateChipsFromInput(s?.toString() ?: "")
            }
        })

        val btnCancel = dialogView.findViewById<View>(R.id.btnCancel)
        val btnDone = dialogView.findViewById<View>(R.id.btnDone)

        val dialog = MaterialAlertDialogBuilder(requireContext(), R.style.UFM_Dialog)
            .setView(dialogView)
            .create()

        btnCancel?.setOnClickListener {
            dialog.dismiss()
        }

        btnDone?.setOnClickListener {
            val textInput = edtInput?.text?.toString() ?: ""
            val newTags = FileTagsManager.sanitizeAndSplit(textInput).toSet()
            FileTagsManager.saveTags(requireContext(), singlePath, newTags)
            loadTags(singlePath)
            dialog.dismiss()
        }

        dialog.show()
        dialog.window?.setBackgroundDrawable(android.graphics.drawable.ColorDrawable(android.graphics.Color.TRANSPARENT))
        za.kilowatch.ultimatefilemanager.util.DialogInputHelper.setupDialogInput(dialog, edtInput) {
            btnDone?.performClick()
        }
    }

    private fun loadApkDetails(path: String, name: String) {
        val ctx = context?.applicationContext ?: return
        viewLifecycleOwner.lifecycleScope.launch(Dispatchers.IO) {
            val isSaf = za.kilowatch.ultimatefilemanager.storage.SafTreeManager.isSafPath(path) ||
                    za.kilowatch.ultimatefilemanager.storage.SafTreeManager.hasTreePermissionForPath(ctx, path)

            var tempSafFile: File? = null
            val apkFile = if (isSaf) {
                try {
                    val ext = name.substringAfterLast('.', "apk")
                    tempSafFile = File(ctx.cacheDir, "props_saf_inspect_${System.currentTimeMillis()}.$ext")
                    za.kilowatch.ultimatefilemanager.storage.SafTreeManager.openInputStream(ctx, path)?.use { input ->
                        tempSafFile.outputStream().use { output -> input.copyTo(output) }
                    }
                    tempSafFile
                } catch (_: Exception) { null }
            } else {
                File(path)
            }

            if (apkFile == null || !apkFile.exists()) return@launch

            val details = za.kilowatch.ultimatefilemanager.util.ApkPackageDetailsHelper.parse(ctx, apkFile)

            withContext(Dispatchers.Main) {
                if (!isAdded || details == null) return@withContext
                displayApkDetails(details, apkFile)
            }
        }
    }

    private fun displayApkDetails(
        details: za.kilowatch.ultimatefilemanager.util.ApkPackageDetailsHelper.ApkPackageDetails,
        apkFile: File
    ) {
        layoutApkDetails.visibility = View.VISIBLE

        // 1. Icon & Header
        if (details.icon != null) {
            imgPropertiesIcon.imageTintList = null
            imgPropertiesIcon.layoutParams.width = ViewGroup.LayoutParams.MATCH_PARENT
            imgPropertiesIcon.layoutParams.height = ViewGroup.LayoutParams.MATCH_PARENT
            imgPropertiesIcon.scaleType = ImageView.ScaleType.FIT_CENTER
            layoutPropertiesIconContainer.background = null
            imgPropertiesIcon.setImageDrawable(details.icon)
        }
        if (details.appName.isNotEmpty() && details.appName != txtFilename.text.toString()) {
            val originalFilename = txtFilename.text.toString()
            txtFilename.text = details.appName
            txtTypeSubtitle.text = "$originalFilename • ${if (details.isSplit) "Split APK Bundle" else "Android Package"}"
        }

        // 2. Package Name (clickable chip / tap to copy)
        txtApkPackageName.text = details.packageName
        val copyPackageListener = View.OnClickListener {
            val cm = requireContext().getSystemService(android.content.Context.CLIPBOARD_SERVICE) as android.content.ClipboardManager
            cm.setPrimaryClip(android.content.ClipData.newPlainText("Package Name", details.packageName))
            android.widget.Toast.makeText(
                requireContext(),
                "${details.packageName}: ${getString(R.string.apk_details_copied)}",
                android.widget.Toast.LENGTH_SHORT
            ).show()
        }
        btnCopyApkPackage.setOnClickListener(copyPackageListener)
        txtApkPackageName.setOnClickListener(copyPackageListener)

        // 3. Version
        txtApkVersionValue.text = "${details.versionName} ${details.versionCode}".trim()

        // 4. Installed Status
        if (details.installedVersionName != null) {
            txtApkInstalledValue.text = "${details.installedVersionName} ${details.installedVersionCode ?: ""}".trim()
            rowApkStatusActions.visibility = View.VISIBLE
            badgeApkStatus.visibility = View.VISIBLE
            when (details.installState) {
                za.kilowatch.ultimatefilemanager.util.ApkPackageDetailsHelper.InstallState.SAME_VERSION -> {
                    badgeApkStatus.text = getString(R.string.apk_details_status_same)
                    badgeApkStatus.setBackgroundResource(R.drawable.bg_apk_status_same)
                    badgeApkStatus.setTextColor(0xFF81C784.toInt())
                }
                za.kilowatch.ultimatefilemanager.util.ApkPackageDetailsHelper.InstallState.UPDATE_AVAILABLE -> {
                    badgeApkStatus.text = getString(R.string.apk_details_status_update)
                    badgeApkStatus.setBackgroundResource(R.drawable.bg_apk_status_update)
                    badgeApkStatus.setTextColor(0xFF64B5F6.toInt())
                }
                za.kilowatch.ultimatefilemanager.util.ApkPackageDetailsHelper.InstallState.NEWER_INSTALLED -> {
                    badgeApkStatus.text = getString(R.string.apk_details_status_downgrade)
                    badgeApkStatus.setBackgroundResource(R.drawable.bg_apk_status_downgrade)
                    badgeApkStatus.setTextColor(0xFFFFB74D.toInt())
                }
                else -> {
                    badgeApkStatus.visibility = View.GONE
                }
            }

            // Show "Open" button
            btnApkOpen.visibility = View.VISIBLE
            btnApkOpen.setOnClickListener {
                val launchIntent = requireContext().packageManager.getLaunchIntentForPackage(details.packageName)
                if (launchIntent != null) {
                    startActivity(launchIntent)
                } else {
                    try {
                        val appInfoIntent = android.content.Intent(android.provider.Settings.ACTION_APPLICATION_DETAILS_SETTINGS).apply {
                            data = android.net.Uri.fromParts("package", details.packageName, null)
                        }
                        startActivity(appInfoIntent)
                    } catch (_: Exception) {
                        android.widget.Toast.makeText(requireContext(), "Unable to open app", android.widget.Toast.LENGTH_SHORT).show()
                    }
                }
            }
        } else {
            txtApkInstalledValue.text = getString(R.string.apk_details_not_installed)
            badgeApkStatus.visibility = View.VISIBLE
            badgeApkStatus.text = getString(R.string.apk_details_not_installed)
            badgeApkStatus.setBackgroundResource(R.drawable.bg_apk_status_not_installed)
            badgeApkStatus.setTextColor(0xFF90A4AE.toInt())
            rowApkStatusActions.visibility = View.VISIBLE
            btnApkOpen.visibility = View.GONE
        }

        // 5. Target & Min SDK
        txtApkTargetValue.text = details.targetSdkDisplay
        txtApkMinValue.text = details.minSdkDisplay

        // 6. Action: Play Store
        btnApkPlayStore.setOnClickListener {
            try {
                val intent = android.content.Intent(android.content.Intent.ACTION_VIEW, android.net.Uri.parse("market://details?id=${details.packageName}")).apply {
                    addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK)
                }
                startActivity(intent)
            } catch (_: Exception) {
                val webIntent = android.content.Intent(android.content.Intent.ACTION_VIEW, android.net.Uri.parse("https://play.google.com/store/apps/details?id=${details.packageName}")).apply {
                    addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK)
                }
                startActivity(webIntent)
            }
        }

        // 7. Action: Manifest
        btnApkManifest.setOnClickListener {
            val ctx = context?.applicationContext ?: return@setOnClickListener
            viewLifecycleOwner.lifecycleScope.launch(Dispatchers.IO) {
                val manifestXml = za.kilowatch.ultimatefilemanager.util.ApkPackageDetailsHelper.decodeManifest(apkFile)
                withContext(Dispatchers.Main) {
                    if (!isAdded) return@withContext
                    if (!manifestXml.isNullOrBlank()) {
                        try {
                            val manifestFile = File(ctx.cacheDir, "${details.packageName}_manifest.xml")
                            manifestFile.writeText(manifestXml)
                            val intent = android.content.Intent(requireContext(), za.kilowatch.ultimatefilemanager.viewer.TextViewerActivity::class.java).apply {
                                putExtra(FileViewerRouter.EXTRA_FILE_PATH, manifestFile.absolutePath)
                                putExtra(FileViewerRouter.EXTRA_FILE_NAME, "AndroidManifest.xml")
                            }
                            startActivity(intent)
                        } catch (e: Exception) {
                            android.widget.Toast.makeText(requireContext(), R.string.apk_details_manifest_error, android.widget.Toast.LENGTH_SHORT).show()
                        }
                    } else {
                        android.widget.Toast.makeText(requireContext(), R.string.apk_details_manifest_error, android.widget.Toast.LENGTH_SHORT).show()
                    }
                }
            }
        }

        // 8. Action: Certificate
        btnApkCertificate.setOnClickListener {
            if (details.certificateInfo != null) {
                val sheet = ApkCertificateBottomSheet.newInstance(details.packageName, details.certificateInfo)
                sheet.show(parentFragmentManager, ApkCertificateBottomSheet.TAG)
            } else {
                android.widget.Toast.makeText(requireContext(), R.string.apk_details_cert_error, android.widget.Toast.LENGTH_SHORT).show()
            }
        }

        // 9. Action: Install (always visible in Row 2, using entire width alongside Certificate)
        btnApkInstallAction.visibility = View.VISIBLE
        if (details.installState == za.kilowatch.ultimatefilemanager.util.ApkPackageDetailsHelper.InstallState.UPDATE_AVAILABLE) {
            btnApkInstallAction.text = getString(R.string.apk_details_status_update)
        } else {
            btnApkInstallAction.text = getString(R.string.apk_details_install)
        }
        btnApkInstallAction.setOnClickListener {
            try {
                val installIntent = android.content.Intent(requireContext(), za.kilowatch.ultimatefilemanager.ui.PackageInstallerActivity::class.java).apply {
                    data = android.net.Uri.fromFile(apkFile)
                }
                startActivity(installIntent)
                dismiss()
            } catch (e: Exception) {
                android.widget.Toast.makeText(requireContext(), "Failed to start install: ${e.message}", android.widget.Toast.LENGTH_SHORT).show()
            }
        }
    }

    private fun loadAudioTagDetails(path: String) {
        val ctx = context?.applicationContext ?: return
        viewLifecycleOwner.lifecycleScope.launch(Dispatchers.IO) {
            val tagData = try {
                za.kilowatch.ultimatefilemanager.audio.AudioTagManager.readTags(ctx, path)
            } catch (e: Exception) {
                za.kilowatch.ultimatefilemanager.util.LocalFileErrorClassifier.rethrowIfCancellation(e)
                null
            }
            withContext(Dispatchers.Main) {
                if (!isAdded || tagData == null) {
                    layoutAudioTagDetails.visibility = View.GONE
                    return@withContext
                }
                displayAudioTagDetails(path, tagData)
            }
        }
    }

    private fun displayAudioTagDetails(path: String, data: za.kilowatch.ultimatefilemanager.audio.AudioTagData) {
        layoutAudioTagDetails.visibility = View.VISIBLE

        if (data.title.isNotEmpty()) {
            rowAudioTitle.visibility = View.VISIBLE
            txtAudioTitle.text = data.title
        } else {
            rowAudioTitle.visibility = View.GONE
        }

        if (data.artist.isNotEmpty()) {
            rowAudioArtist.visibility = View.VISIBLE
            txtAudioArtist.text = data.artist
        } else {
            rowAudioArtist.visibility = View.GONE
        }

        if (data.album.isNotEmpty()) {
            rowAudioAlbum.visibility = View.VISIBLE
            txtAudioAlbum.text = data.album
        } else {
            rowAudioAlbum.visibility = View.GONE
        }

        val specs = buildList {
            if (data.format.isNotEmpty()) add(data.format)
            if (data.bitrate.isNotEmpty()) add(data.bitrate)
            if (data.sampleRate.isNotEmpty()) add(data.sampleRate)
            val dur = data.formattedDuration()
            if (dur != "--:--") add(dur)
        }.joinToString(" • ")

        if (specs.isNotEmpty()) {
            rowAudioTechSpecs.visibility = View.VISIBLE
            txtAudioTechSpecs.text = specs
        } else {
            rowAudioTechSpecs.visibility = View.GONE
        }

        btnEditAudioTags.setOnClickListener {
            dismissAllowingStateLoss()
            startActivity(Intent(requireContext(), za.kilowatch.ultimatefilemanager.viewer.MusicTaggerActivity::class.java).apply {
                putStringArrayListExtra(
                    za.kilowatch.ultimatefilemanager.viewer.MusicTaggerActivity.EXTRA_FILE_PATHS,
                    arrayListOf(path)
                )
            })
        }
    }

    private fun loadMediaStreamDetails(path: String) {
        val file = File(path)
        viewLifecycleOwner.lifecycleScope.launch(Dispatchers.IO) {
            val mediaInfo = za.kilowatch.ultimatefilemanager.media.FFmpegMediaHelper.getMediaInfo(file)
            withContext(Dispatchers.Main) {
                if (!isAdded || mediaInfo == null || mediaInfo.streams.isEmpty()) {
                    layoutMediaStreamDetails.visibility = View.GONE
                    return@withContext
                }
                layoutMediaStreamDetails.visibility = View.VISIBLE
                tableMediaStreams.removeAllViews()

                // Container / Format
                addMediaPropRow(getString(R.string.media_format), mediaInfo.format.uppercase())

                // Overall Bitrate
                if (mediaInfo.bitrate > 0) {
                    addMediaPropRow(getString(R.string.media_bitrate), "${mediaInfo.bitrate / 1000} kbps")
                }

                // Video Streams
                mediaInfo.videoStreams.forEachIndexed { idx, v ->
                    val label = if (mediaInfo.videoStreams.size > 1) "Video #${idx + 1}" else "Video"
                    val desc = buildString {
                        append(v.codec.uppercase())
                        if (v.width > 0 && v.height > 0) append(" • ${v.width}×${v.height}")
                        if (v.fps > 0) append(" @ ${String.format(Locale.US, "%.2f", v.fps)} fps")
                        if (v.bitrate > 0) append(" • ${v.bitrate / 1000} kbps")
                    }
                    addMediaPropRow(label, desc)
                }

                // Audio Streams
                mediaInfo.audioStreams.forEachIndexed { idx, a ->
                    val label = if (mediaInfo.audioStreams.size > 1) "Audio #${idx + 1}" else "Audio"
                    val desc = buildString {
                        append(a.codec.uppercase())
                        if (a.channels > 0) append(" • ${a.channels} ch")
                        if (a.sampleRate > 0) append(" • ${a.sampleRate} Hz")
                        if (a.lang.isNotEmpty()) append(" • ${a.lang.uppercase()}")
                        if (a.title.isNotEmpty()) append(" (${a.title})")
                    }
                    addMediaPropRow(label, desc)
                }

                // Subtitle Streams
                mediaInfo.subtitleStreams.forEachIndexed { idx, s ->
                    val label = if (mediaInfo.subtitleStreams.size > 1) "Subtitle #${idx + 1}" else "Subtitle"
                    val desc = buildString {
                        append(s.codec.uppercase())
                        if (s.lang.isNotEmpty()) append(" • ${s.lang.uppercase()}")
                        if (s.title.isNotEmpty()) append(" (${s.title})")
                    }
                    addMediaPropRow(label, desc)
                }
            }
        }
    }

    private fun addMediaPropRow(label: String, value: String) {
        val ctx = context ?: return
        val row = TableRow(ctx).apply {
            setPadding(0, 0, 0, (6 * resources.displayMetrics.density).toInt())
        }
        val lbl = TextView(ctx).apply {
            text = label
            setTextColor(ContextCompat.getColor(ctx, R.color.mobile_text_secondary))
            textSize = 13f
            setPadding(0, 0, (16 * resources.displayMetrics.density).toInt(), 0)
        }
        val valTxt = TextView(ctx).apply {
            text = value
            setTextColor(ContextCompat.getColor(ctx, R.color.mobile_text_primary))
            textSize = 13f
            typeface = android.graphics.Typeface.MONOSPACE
        }
        row.addView(lbl)
        row.addView(valTxt)
        tableMediaStreams.addView(row)
    }

    private fun showChmodDialog(path: String, currentPosix: String, txtPermissionsValue: TextView) {
        val ctx = context ?: return
        val layoutRes = if (za.kilowatch.ultimatefilemanager.util.DeviceUtils.isTvDevice(ctx)) {
            R.layout.dialog_file_rename_tv
        } else {
            R.layout.dialog_file_rename
        }
        val dialogView = LayoutInflater.from(ctx).inflate(layoutRes, null)
        val dialog = MaterialAlertDialogBuilder(ctx, R.style.UFM_Dialog)
            .setView(dialogView)
            .setCancelable(true)
            .create()

        dialogView.findViewById<TextView>(R.id.txtTitle)?.text = getString(R.string.root_chmod_title)
        dialogView.findViewById<TextView>(R.id.txtOriginalName)?.apply {
            isSingleLine = false
            maxLines = 2
            text = "$path\n$currentPosix"
        }
        val inputLayout = dialogView.findViewById<com.google.android.material.textfield.TextInputLayout>(R.id.inputLayoutFileName)
        inputLayout?.hint = getString(R.string.root_chmod_hint)
        val editMode = dialogView.findViewById<com.google.android.material.textfield.TextInputEditText>(R.id.editFileName)
        val existingOctal = Regex("""\(([0-7]{3,4})\)""").find(currentPosix)?.groupValues?.get(1).orEmpty()
        editMode?.setText(existingOctal)
        editMode?.setSelection(editMode.text?.length ?: 0)

        val btnApply = dialogView.findViewById<com.google.android.material.button.MaterialButton>(R.id.btnSaveRename)
        btnApply?.text = getString(R.string.root_chmod_apply)
        btnApply?.setOnClickListener {
            val mode = editMode?.text?.toString()?.trim().orEmpty()
            if (!Regex("""^[0-7]{3,4}$""").matches(mode)) {
                inputLayout?.error = getString(R.string.root_chmod_invalid)
                return@setOnClickListener
            }
            inputLayout?.error = null
            btnApply.isEnabled = false
            viewLifecycleOwner.lifecycleScope.launch(Dispatchers.IO) {
                val ok = RootShellWrapper.chmod(path, mode)
                val refreshed = if (ok) RootShellWrapper.getPosixPermissions(path) else null
                withContext(Dispatchers.Main) {
                    if (!isAdded) return@withContext
                    btnApply.isEnabled = true
                    if (ok) {
                        if (refreshed != null) txtPermissionsValue.text = refreshed
                        android.widget.Toast.makeText(ctx, getString(R.string.root_chmod_success, mode), android.widget.Toast.LENGTH_SHORT).show()
                        dialog.dismiss()
                    } else {
                        android.widget.Toast.makeText(ctx, R.string.root_chmod_failed, android.widget.Toast.LENGTH_LONG).show()
                    }
                }
            }
        }
        dialogView.findViewById<com.google.android.material.button.MaterialButton>(R.id.btnCancel)?.setOnClickListener {
            dialog.dismiss()
        }
        dialog.show()
        dialog.window?.setBackgroundDrawable(android.graphics.drawable.ColorDrawable(android.graphics.Color.TRANSPARENT))
    }
}
