package za.kilowatch.ultimatefilemanager.viewer

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.text.Editable
import android.text.TextWatcher
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.CheckBox
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.RadioButton
import android.widget.RadioGroup
import android.widget.TextView
import android.widget.Toast
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.lifecycle.lifecycleScope
import androidx.recyclerview.widget.RecyclerView
import coil3.load
import com.google.android.material.button.MaterialButton
import com.google.android.material.card.MaterialCardView
import com.google.android.material.chip.Chip
import com.google.android.material.tabs.TabLayout
import com.google.android.material.textfield.TextInputEditText
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import za.kilowatch.ultimatefilemanager.R
import za.kilowatch.ultimatefilemanager.settings.LocaleHelper
import za.kilowatch.ultimatefilemanager.settings.ThemeHelper
import za.kilowatch.ultimatefilemanager.storage.SafFile
import za.kilowatch.ultimatefilemanager.storage.SafTreeManager
import za.kilowatch.ultimatefilemanager.tools.common.ToolFileStagingHelper
import za.kilowatch.ultimatefilemanager.tools.common.ToolImageDecoder
import za.kilowatch.ultimatefilemanager.tools.common.ToolOutputDestination
import za.kilowatch.ultimatefilemanager.tools.common.ToolPickerHelper
import za.kilowatch.ultimatefilemanager.util.DeviceUtils
import za.kilowatch.ultimatefilemanager.util.ExifCleanDestinationMode
import za.kilowatch.ultimatefilemanager.util.ExifPrivacyManager
import za.kilowatch.ultimatefilemanager.util.ExifPrivacyOptions
import za.kilowatch.ultimatefilemanager.util.ExifRenamePreviewItem
import za.kilowatch.ultimatefilemanager.util.ExifRenameResolver
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Activity for Photo EXIF Inspection, Privacy Scrubbing, and Batch EXIF Renaming (Mobile & Android TV).
 */
class ExifToolsActivity : AppCompatActivity() {

    companion object {
        const val EXTRA_FILE_PATHS = "extra_file_paths"
        const val EXTRA_INITIAL_TAB = "extra_initial_tab"
        const val EXTRA_CLEAN_PRESET = "extra_clean_preset"
        const val PRESET_GPS_ONLY = "gps_only"
        const val PRESET_FULL = "full"
    }

    private var isTv = false
    private var pickerTempDir: File? = null
    private val pickedSourcePaths = mutableListOf<String>()
    private val tempStagedPaths = mutableSetOf<String>()
    private var defaultPickedDestination: ToolOutputDestination? = null

    override fun onDestroy() {
        ToolFileStagingHelper.cleanupDir(pickerTempDir)
        ToolFileStagingHelper.cleanupUnifiedPickerFiles(this, pickedSourcePaths)
        super.onDestroy()
    }

    private val addPhotosLauncher = registerForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) { result ->
        val picked = if (result.resultCode == RESULT_OK) {
            ToolPickerHelper.extractPickedPaths(result.data)
        } else {
            emptyList()
        }
        if (picked.isNotEmpty()) {
            pickedSourcePaths.addAll(picked)
            defaultPickedDestination = ToolFileStagingHelper.resolveDefaultDestination(this, picked.firstOrNull())
            lifecycleScope.launch(Dispatchers.IO) {
                val tempDir = pickerTempDir ?: ToolFileStagingHelper.createSessionTempDir(
                    this@ExifToolsActivity,
                    "exif"
                ).also { pickerTempDir = it }
                val staged = picked.mapNotNull { path ->
                    ToolFileStagingHelper.stageToLocalFile(this@ExifToolsActivity, path, tempDir)
                }
                withContext(Dispatchers.Main) {
                    if (staged.isNotEmpty()) {
                        for (sf in staged) {
                            files.add(sf.localFile)
                            if (sf.isTempCopy) {
                                tempStagedPaths.add(sf.localFile.absolutePath)
                            }
                        }
                        bindLoadedFiles()
                    } else if (files.isEmpty()) {
                        finish()
                    }
                }
            }
        } else if (files.isEmpty()) {
            finish()
        }
    }

    private val files = mutableListOf<File>()
    private var selectedIndex = 0
    private var customDestination: ToolOutputDestination? = null

    // UI References
    private lateinit var txtPhotoCount: TextView
    private lateinit var recyclerThumbs: RecyclerView
    private lateinit var thumbAdapter: ExifThumbAdapter
    private lateinit var tabLayout: TabLayout

    // Tab Containers
    private lateinit var layoutInspect: LinearLayout
    private lateinit var layoutClean: LinearLayout
    private lateinit var layoutRename: LinearLayout

    // Inspect Tab Views
    private lateinit var cardRawReadOnlyNotice: MaterialCardView
    private lateinit var txtRawReadOnlyNotice: TextView
    private lateinit var txtCoordinates: TextView
    private lateinit var layoutLocationActions: LinearLayout
    private lateinit var btnViewMap: MaterialButton
    private lateinit var btnRemoveGpsSingle: MaterialButton
    private lateinit var txtCameraMakeModel: TextView
    private lateinit var txtLensModel: TextView
    private lateinit var txtExposureSummary: TextView
    private lateinit var txtOpticsExtra: TextView
    private lateinit var txtDateTaken: TextView
    private lateinit var txtDateDigitized: TextView
    private lateinit var txtDimensions: TextView
    private lateinit var txtSoftware: TextView
    private lateinit var txtAuthorCopyright: TextView
    private lateinit var txtUserComment: TextView
    private lateinit var btnWipeSingle: MaterialButton

    // Clean Tab Views
    private lateinit var rgCleanPresets: RadioGroup
    private lateinit var rbCleanFull: RadioButton
    private lateinit var rbCleanGpsOnly: RadioButton
    private lateinit var rbCleanCustom: RadioButton
    private lateinit var layoutCustomCleanOptions: LinearLayout
    private lateinit var chkCleanGps: CheckBox
    private lateinit var chkCleanDevice: CheckBox
    private lateinit var chkCleanAuthor: CheckBox
    private lateinit var chkCleanDates: CheckBox
    private lateinit var chkCleanCamera: CheckBox
    private lateinit var rgDestination: RadioGroup
    private lateinit var rbDestOverwrite: RadioButton
    private lateinit var rbDestCopy: RadioButton
    private lateinit var rbDestFolder: RadioButton
    private lateinit var layoutOutputFolder: LinearLayout
    private lateinit var txtOutputFolderPath: TextView
    private lateinit var btnPickOutputFolder: MaterialButton
    private lateinit var btnStartClean: MaterialButton

    // Rename Tab Views
    private lateinit var edtPattern: TextInputEditText
    private lateinit var recyclerRenamePreview: RecyclerView
    private lateinit var renamePreviewAdapter: ExifRenamePreviewAdapter
    private lateinit var btnStartRename: MaterialButton

    private val folderPickerLauncher = registerForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) { result ->
        if (result.resultCode == RESULT_OK) {
            ToolPickerHelper.extractOutputDestination(this, result.data)?.let { dest ->
                customDestination = dest
                txtOutputFolderPath.text = dest.displayLabel
                layoutOutputFolder.visibility = View.VISIBLE
            }
        }
    }

    override fun attachBaseContext(newBase: Context) {
        super.attachBaseContext(LocaleHelper.wrap(newBase))
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        ThemeHelper.applyTheme(this)
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        isTv = DeviceUtils.isTvDevice(this)
        setContentView(if (isTv) R.layout.activity_exif_tools_tv else R.layout.activity_exif_tools)

        ViewCompat.setOnApplyWindowInsetsListener(findViewById(R.id.main)) { v, insets ->
            val systemBars = insets.getInsets(WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.ime())
            v.setPadding(systemBars.left, systemBars.top, systemBars.right, systemBars.bottom)
            insets
        }

        initViews()
        loadInputFiles()
    }

    private fun initViews() {
        findViewById<ImageView>(R.id.btnBack).setOnClickListener { finish() }
        txtPhotoCount = findViewById(R.id.txtPhotoCount)
        recyclerThumbs = findViewById(R.id.recyclerThumbs)
        tabLayout = findViewById(R.id.tabLayout)

        layoutInspect = findViewById(R.id.layoutInspect)
        layoutClean = findViewById(R.id.layoutClean)
        layoutRename = findViewById(R.id.layoutRename)

        // Inspect
        cardRawReadOnlyNotice = findViewById(R.id.cardRawReadOnlyNotice)
        txtRawReadOnlyNotice = findViewById(R.id.txtRawReadOnlyNotice)
        txtCoordinates = findViewById(R.id.txtCoordinates)
        layoutLocationActions = findViewById(R.id.layoutLocationActions)
        btnViewMap = findViewById(R.id.btnViewMap)
        btnRemoveGpsSingle = findViewById(R.id.btnRemoveGpsSingle)
        txtCameraMakeModel = findViewById(R.id.txtCameraMakeModel)
        txtLensModel = findViewById(R.id.txtLensModel)
        txtExposureSummary = findViewById(R.id.txtExposureSummary)
        txtOpticsExtra = findViewById(R.id.txtOpticsExtra)
        txtDateTaken = findViewById(R.id.txtDateTaken)
        txtDateDigitized = findViewById(R.id.txtDateDigitized)
        txtDimensions = findViewById(R.id.txtDimensions)
        txtSoftware = findViewById(R.id.txtSoftware)
        txtAuthorCopyright = findViewById(R.id.txtAuthorCopyright)
        txtUserComment = findViewById(R.id.txtUserComment)
        btnWipeSingle = findViewById(R.id.btnWipeSingle)

        // Clean
        rgCleanPresets = findViewById(R.id.rgCleanPresets)
        rbCleanFull = findViewById(R.id.rbCleanFull)
        rbCleanGpsOnly = findViewById(R.id.rbCleanGpsOnly)
        rbCleanCustom = findViewById(R.id.rbCleanCustom)
        layoutCustomCleanOptions = findViewById(R.id.layoutCustomCleanOptions)
        chkCleanGps = findViewById(R.id.chkCleanGps)
        chkCleanDevice = findViewById(R.id.chkCleanDevice)
        chkCleanAuthor = findViewById(R.id.chkCleanAuthor)
        chkCleanDates = findViewById(R.id.chkCleanDates)
        chkCleanCamera = findViewById(R.id.chkCleanCamera)
        rgDestination = findViewById(R.id.rgDestination)
        rbDestOverwrite = findViewById(R.id.rbDestOverwrite)
        rbDestCopy = findViewById(R.id.rbDestCopy)
        rbDestFolder = findViewById(R.id.rbDestFolder)
        layoutOutputFolder = findViewById(R.id.layoutOutputFolder)
        txtOutputFolderPath = findViewById(R.id.txtOutputFolderPath)
        btnPickOutputFolder = findViewById(R.id.btnPickOutputFolder)
        btnStartClean = findViewById(R.id.btnStartClean)

        // Rename
        edtPattern = findViewById(R.id.edtPattern)
        recyclerRenamePreview = findViewById(R.id.recyclerRenamePreview)
        btnStartRename = findViewById(R.id.btnStartRename)

        setupTabs()
        setupInspectActions()
        setupCleanActions()
        setupRenameActions()
    }

    private fun loadInputFiles() {
        val paths = intent.getStringArrayListExtra(EXTRA_FILE_PATHS) ?: emptyList()
        files.clear()
        for (p in paths) {
            val isSaf = SafTreeManager.isSaf(this, p)
            val f = if (isSaf) SafFile(p) else File(p)
            val exists = if (isSaf) SafTreeManager.exists(this, p) else (f.exists() && f.isFile)
            if (exists) {
                files.add(f)
            }
        }

        if (files.isEmpty()) {
            addPhotosLauncher.launch(
                ToolPickerHelper.buildFilePickerIntent(
                    this,
                    ToolImageDecoder.DECODABLE_IMAGE_EXTENSIONS,
                    multiSelect = true
                )
            )
            return
        }

        bindLoadedFiles()
    }

    private fun bindLoadedFiles() {
        txtPhotoCount.text = getString(R.string.exif_photo_count, files.size)
        btnStartRename.text = getString(R.string.exif_btn_start_rename, files.size)

        thumbAdapter = ExifThumbAdapter(files, selectedIndex) { pos ->
            selectedIndex = pos
            thumbAdapter.setSelectedPosition(pos)
            displayCurrentPhotoMetadata()
        }
        recyclerThumbs.adapter = thumbAdapter

        displayCurrentPhotoMetadata()
        updateRenamePreview()

        val initialTab = intent.getIntExtra(EXTRA_INITIAL_TAB, 0)
        if (initialTab in 0..2) {
            tabLayout.getTabAt(initialTab)?.select()
        }
        if (intent.getStringExtra(EXTRA_CLEAN_PRESET) == PRESET_GPS_ONLY) {
            rgCleanPresets.check(R.id.rbCleanGpsOnly)
        }
    }

    private fun setupTabs() {
        tabLayout.addOnTabSelectedListener(object : TabLayout.OnTabSelectedListener {
            override fun onTabSelected(tab: TabLayout.Tab?) {
                when (tab?.position) {
                    0 -> {
                        layoutInspect.visibility = View.VISIBLE
                        layoutClean.visibility = View.GONE
                        layoutRename.visibility = View.GONE
                    }
                    1 -> {
                        layoutInspect.visibility = View.GONE
                        layoutClean.visibility = View.VISIBLE
                        layoutRename.visibility = View.GONE
                    }
                    2 -> {
                        layoutInspect.visibility = View.GONE
                        layoutClean.visibility = View.GONE
                        layoutRename.visibility = View.VISIBLE
                        updateRenamePreview()
                    }
                }
            }
            override fun onTabUnselected(tab: TabLayout.Tab?) = Unit
            override fun onTabReselected(tab: TabLayout.Tab?) = Unit
        })
    }

    private fun displayCurrentPhotoMetadata() {
        if (selectedIndex !in files.indices) return
        val currentFile = files[selectedIndex]

        lifecycleScope.launch(Dispatchers.IO) {
            val details = ExifPrivacyManager.readFullDetails(this@ExifToolsActivity, currentFile)
            val modifiedDateStr = SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.getDefault()).format(Date(currentFile.lastModified()))

            withContext(Dispatchers.Main) {
                val writable = ExifPrivacyManager.isWritableFormat(currentFile)
                if (writable) {
                    cardRawReadOnlyNotice.visibility = View.GONE
                } else {
                    cardRawReadOnlyNotice.visibility = View.VISIBLE
                    txtRawReadOnlyNotice.text = if (ExifPrivacyManager.isRawFormat(currentFile)) {
                        getString(R.string.exif_write_unsupported_raw)
                    } else {
                        getString(
                            R.string.exif_unsupported_write_format,
                            currentFile.extension.uppercase(Locale.US).ifBlank { "FILE" }
                        )
                    }
                }
                btnRemoveGpsSingle.isEnabled = writable
                btnRemoveGpsSingle.alpha = if (writable) 1.0f else 0.45f
                btnWipeSingle.isEnabled = writable
                btnWipeSingle.alpha = if (writable) 1.0f else 0.45f

                // Location
                if (details.hasGps && details.latitude != null && details.longitude != null) {
                    val altText = details.altitude?.let { " (Alt: ${String.format(Locale.US, "%.1fm", it)})" } ?: ""
                    txtCoordinates.text = "${details.formattedCoordinates}$altText"
                    layoutLocationActions.visibility = View.VISIBLE

                    btnViewMap.setOnClickListener {
                        openCoordinatesOnMap(details.latitude, details.longitude, currentFile.name)
                    }

                    btnRemoveGpsSingle.setOnClickListener {
                        lifecycleScope.launch(Dispatchers.IO) {
                            val success = ExifPrivacyManager.removeGpsOnly(this@ExifToolsActivity, currentFile)
                            var publishedMsg: String? = null
                            if (success && currentFile.absolutePath in tempStagedPaths) {
                                val dest = customDestination
                                    ?: defaultPickedDestination
                                    ?: ToolFileStagingHelper.resolveDefaultDestination(this@ExifToolsActivity, null)
                                val pub = ToolFileStagingHelper.publishOutputFiles(
                                    this@ExifToolsActivity,
                                    listOf(currentFile),
                                    dest
                                )
                                publishedMsg = ToolPickerHelper.formatPublishMessage(this@ExifToolsActivity, pub)
                            }
                            withContext(Dispatchers.Main) {
                                if (success) {
                                    val msg = publishedMsg
                                        ?: getString(R.string.exif_single_photo_cleaned, currentFile.name)
                                    Toast.makeText(this@ExifToolsActivity, msg, Toast.LENGTH_SHORT).show()
                                    thumbAdapter.notifyItemChanged(selectedIndex)
                                    displayCurrentPhotoMetadata()
                                } else {
                                    Toast.makeText(
                                        this@ExifToolsActivity,
                                        R.string.exif_single_clean_failed,
                                        Toast.LENGTH_SHORT
                                    ).show()
                                }
                            }
                        }
                    }
                } else {
                    txtCoordinates.text = getString(R.string.exif_no_location)
                    layoutLocationActions.visibility = View.GONE
                }

                // Camera & Optics
                val makeModel = listOfNotNull(details.cameraMake, details.cameraModel).joinToString(" ").takeIf { it.isNotBlank() }
                    ?: getString(R.string.exif_no_camera)
                txtCameraMakeModel.text = makeModel

                txtLensModel.visibility = if (details.lensModel != null) View.VISIBLE else View.GONE
                txtLensModel.text = details.lensModel ?: ""

                val exposureParts = listOfNotNull(
                    details.focalLength,
                    details.aperture,
                    details.shutterSpeed,
                    details.iso?.let { "ISO $it" }
                )
                txtExposureSummary.text = if (exposureParts.isNotEmpty()) exposureParts.joinToString(" · ") else "—"

                val extraParts = listOfNotNull(
                    details.flash?.let { "Flash: $it" },
                    details.whiteBalance?.let { "WB: $it" }
                )
                txtOpticsExtra.visibility = if (extraParts.isNotEmpty()) View.VISIBLE else View.GONE
                txtOpticsExtra.text = extraParts.joinToString(" · ")

                // Date
                txtDateTaken.text = details.dateTaken?.let { "Taken: $it" } ?: getString(R.string.exif_no_date)
                txtDateDigitized.text = details.dateDigitized?.let { "Digitized: $it" } ?: "Modified: $modifiedDateStr"

                // Device & Personal
                txtDimensions.text = "Dimensions: ${details.formattedDimensions}"
                txtSoftware.visibility = if (details.software != null) View.VISIBLE else View.GONE
                txtSoftware.text = "Software: ${details.software ?: ""}"

                val authorCopy = listOfNotNull(
                    details.artist?.let { "Artist: $it" },
                    details.copyright?.let { "Copyright: $it" }
                ).joinToString(" · ")
                txtAuthorCopyright.visibility = if (authorCopy.isNotBlank()) View.VISIBLE else View.GONE
                txtAuthorCopyright.text = authorCopy

                txtUserComment.visibility = if (details.userComment != null) View.VISIBLE else View.GONE
                txtUserComment.text = "Comment: ${details.userComment ?: ""}"
            }
        }
    }

    private fun openCoordinatesOnMap(lat: Double, lng: Double, label: String) {
        val geoUri = Uri.parse("geo:$lat,$lng?q=$lat,$lng(${Uri.encode(label)})")
        val mapIntent = Intent(Intent.ACTION_VIEW, geoUri)
        try {
            if (mapIntent.resolveActivity(packageManager) != null) {
                startActivity(mapIntent)
            } else {
                val webIntent = Intent(
                    Intent.ACTION_VIEW,
                    Uri.parse("https://www.google.com/maps/search/?api=1&query=$lat,$lng")
                )
                startActivity(webIntent)
            }
        } catch (_: ActivityNotFoundException) {
            Toast.makeText(this, R.string.exif_no_browser_for_map, Toast.LENGTH_SHORT).show()
        } catch (_: Exception) {
            Toast.makeText(this, R.string.exif_no_browser_for_map, Toast.LENGTH_SHORT).show()
        }
    }

    private fun setupInspectActions() {
        btnWipeSingle.setOnClickListener {
            if (selectedIndex !in files.indices) return@setOnClickListener
            val target = files[selectedIndex]

            za.kilowatch.ultimatefilemanager.ui.UfmDialogHelper.showConfirmation(
                context = this,
                title = getString(R.string.exif_confirm_overwrite_title),
                message = getString(R.string.exif_confirm_overwrite_msg, 1),
                iconRes = R.drawable.ic_warning,
                positiveText = getString(R.string.compress_btn_start),
                negativeText = getString(R.string.cancel),
                onPositive = {
                    lifecycleScope.launch(Dispatchers.IO) {
                        val options = ExifPrivacyOptions(
                            stripGps = true,
                            stripDevice = true,
                            stripAuthor = true,
                            stripDates = false,
                            stripCameraSettings = false
                        )
                        val success = ExifPrivacyManager.stripMetadata(this@ExifToolsActivity, target, target, options)
                        var publishedMsg: String? = null
                        if (success && target.absolutePath in tempStagedPaths) {
                            val dest = customDestination
                                ?: defaultPickedDestination
                                ?: ToolFileStagingHelper.resolveDefaultDestination(this@ExifToolsActivity, null)
                            val pub = ToolFileStagingHelper.publishOutputFiles(
                                this@ExifToolsActivity,
                                listOf(target),
                                dest
                            )
                            publishedMsg = ToolPickerHelper.formatPublishMessage(this@ExifToolsActivity, pub)
                        }
                        withContext(Dispatchers.Main) {
                            if (success) {
                                val msg = publishedMsg
                                    ?: getString(R.string.exif_single_photo_cleaned, target.name)
                                Toast.makeText(this@ExifToolsActivity, msg, Toast.LENGTH_SHORT).show()
                                thumbAdapter.notifyItemChanged(selectedIndex)
                                displayCurrentPhotoMetadata()
                            } else {
                                Toast.makeText(
                                    this@ExifToolsActivity,
                                    R.string.exif_single_clean_failed,
                                    Toast.LENGTH_SHORT
                                ).show()
                            }
                        }
                    }
                }
            )
        }
    }

    private fun setupCleanActions() {
        rgCleanPresets.setOnCheckedChangeListener { _, checkedId ->
            layoutCustomCleanOptions.visibility = if (checkedId == R.id.rbCleanCustom) View.VISIBLE else View.GONE
        }

        rgDestination.setOnCheckedChangeListener { _, checkedId ->
            layoutOutputFolder.visibility = if (checkedId == R.id.rbDestFolder) View.VISIBLE else View.GONE
        }

        btnPickOutputFolder.setOnClickListener {
            folderPickerLauncher.launch(ToolPickerHelper.buildFolderPickerIntent(this))
        }

        btnStartClean.setOnClickListener {
            val options = when (rgCleanPresets.checkedRadioButtonId) {
                R.id.rbCleanGpsOnly -> ExifPrivacyOptions(
                    stripGps = true,
                    stripDevice = false,
                    stripAuthor = false,
                    stripDates = false,
                    stripCameraSettings = false
                )
                R.id.rbCleanCustom -> ExifPrivacyOptions(
                    stripGps = chkCleanGps.isChecked,
                    stripDevice = chkCleanDevice.isChecked,
                    stripAuthor = chkCleanAuthor.isChecked,
                    stripDates = chkCleanDates.isChecked,
                    stripCameraSettings = chkCleanCamera.isChecked
                )
                else -> ExifPrivacyOptions( // Full Wipe
                    stripGps = true,
                    stripDevice = true,
                    stripAuthor = true,
                    stripDates = false,
                    stripCameraSettings = false
                )
            }

            when (rgDestination.checkedRadioButtonId) {
                R.id.rbDestOverwrite -> {
                    za.kilowatch.ultimatefilemanager.ui.UfmDialogHelper.showConfirmation(
                        context = this,
                        title = getString(R.string.exif_confirm_overwrite_title),
                        message = getString(R.string.exif_confirm_overwrite_msg, files.size),
                        iconRes = R.drawable.ic_warning,
                        positiveText = getString(R.string.compress_btn_start),
                        negativeText = getString(R.string.cancel),
                        onPositive = {
                            performBatchClean(options, ExifCleanDestinationMode.OVERWRITE_IN_PLACE, null)
                        }
                    )
                }
                R.id.rbDestCopy -> {
                    performBatchClean(options, ExifCleanDestinationMode.SAVE_COPY_SAME_DIR, null)
                }
                R.id.rbDestFolder -> {
                    val chosen = customDestination
                    if (chosen == null) {
                        Toast.makeText(this, R.string.exif_select_folder_first, Toast.LENGTH_SHORT).show()
                        return@setOnClickListener
                    }
                    performBatchClean(options, ExifCleanDestinationMode.SAVE_TO_CUSTOM_DIR, chosen)
                }
            }
        }
    }

    private fun performBatchClean(
        options: ExifPrivacyOptions,
        mode: ExifCleanDestinationMode,
        destination: ToolOutputDestination?
    ) {
        val progressDialog = za.kilowatch.ultimatefilemanager.media.MediaOperationProgressDialog(
            this,
            getString(R.string.exif_tab_clean),
            getString(R.string.exif_cleaning_progress, 1, files.size),
            R.drawable.ic_exif_cleaner
        )
        progressDialog.show()

        lifecycleScope.launch(Dispatchers.IO) {
            val skippedUnsupportedCount = files.count { !ExifPrivacyManager.isWritableFormat(it) }
            val hasTempStagedFiles = files.any { it.absolutePath in tempStagedPaths }
            val needsPublishPipeline = destination is ToolOutputDestination.Network ||
                (destination is ToolOutputDestination.Local && SafTreeManager.isSaf(this@ExifToolsActivity, destination.dirPath)) ||
                hasTempStagedFiles

            var successCount = 0
            val errors = mutableListOf<String>()
            var publishResult: ToolFileStagingHelper.PublishResult? = null
            var effectivePublishDest: ToolOutputDestination? = null

            if (needsPublishPipeline) {
                val stagingOutDir = ToolFileStagingHelper.createSessionTempDir(this@ExifToolsActivity, "exif_clean_out")
                try {
                    val produced = mutableListOf<File>()
                    files.forEachIndexed { idx, file ->
                        withContext(Dispatchers.Main) {
                            progressDialog.setMessage(getString(R.string.exif_cleaning_progress, idx + 1, files.size))
                        }
                        if (!ExifPrivacyManager.isWritableFormat(file)) return@forEachIndexed
                        val outName = if (mode == ExifCleanDestinationMode.SAVE_COPY_SAME_DIR) {
                            val ext = file.extension
                            if (ext.isNotEmpty()) "${file.nameWithoutExtension}_cleaned.$ext"
                            else "${file.nameWithoutExtension}_cleaned"
                        } else {
                            file.name
                        }
                        val tempOut = ToolFileStagingHelper.uniqueFile(stagingOutDir, outName)
                        if (ExifPrivacyManager.stripMetadata(this@ExifToolsActivity, file, tempOut, options)) {
                            produced.add(tempOut)
                            successCount++
                        } else {
                            errors.add(file.name)
                        }
                    }
                    if (produced.isNotEmpty()) {
                        val targetDest = destination
                            ?: defaultPickedDestination
                            ?: ToolFileStagingHelper.resolveDefaultDestination(this@ExifToolsActivity, null)
                        effectivePublishDest = targetDest
                        publishResult = ToolFileStagingHelper.publishOutputFiles(
                            this@ExifToolsActivity,
                            produced,
                            targetDest
                        )
                    }
                } finally {
                    ToolFileStagingHelper.cleanupDir(stagingOutDir)
                }
            } else {
                val localCustomDir = (destination as? ToolOutputDestination.Local)?.let { File(it.dirPath) }
                val (count, errs) = ExifPrivacyManager.batchStripMetadata(
                    context = this@ExifToolsActivity,
                    files = files,
                    options = options,
                    outputDir = localCustomDir,
                    mode = mode
                ) { current, total ->
                    lifecycleScope.launch(Dispatchers.Main) {
                        progressDialog.setMessage(getString(R.string.exif_cleaning_progress, current, total))
                    }
                }
                successCount = count
                errors.addAll(errs)
            }

            withContext(Dispatchers.Main) {
                progressDialog.dismiss()
                if (publishResult != null && effectivePublishDest != null) {
                    val pubMsg = ToolPickerHelper.formatPublishMessage(this@ExifToolsActivity, publishResult!!)
                    Toast.makeText(this@ExifToolsActivity, pubMsg, Toast.LENGTH_LONG).show()
                    thumbAdapter.notifyDataSetChanged()
                    displayCurrentPhotoMetadata()
                } else if (skippedUnsupportedCount > 0) {
                    val msg = if (successCount > 0) {
                        getString(R.string.exif_batch_skipped_raw, successCount, skippedUnsupportedCount)
                    } else {
                        val firstUnsupported = files.firstOrNull { !ExifPrivacyManager.isWritableFormat(it) }
                        if (firstUnsupported != null && !ExifPrivacyManager.isRawFormat(firstUnsupported)) {
                            getString(
                                R.string.exif_unsupported_write_format,
                                firstUnsupported.extension.uppercase(Locale.US).ifBlank { "FILE" }
                            )
                        } else {
                            getString(R.string.exif_write_unsupported_raw)
                        }
                    }
                    Toast.makeText(this@ExifToolsActivity, msg, Toast.LENGTH_LONG).show()
                    if (successCount > 0) {
                        thumbAdapter.notifyDataSetChanged()
                        displayCurrentPhotoMetadata()
                    }
                } else if (successCount > 0) {
                    Toast.makeText(this@ExifToolsActivity, getString(R.string.exif_clean_success, successCount), Toast.LENGTH_LONG).show()
                    thumbAdapter.notifyDataSetChanged()
                    displayCurrentPhotoMetadata()
                }
                if (errors.isNotEmpty()) {
                    Toast.makeText(this@ExifToolsActivity, getString(R.string.exif_clean_error, errors.first()), Toast.LENGTH_SHORT).show()
                }
            }
        }
    }

    private fun setupRenameActions() {
        renamePreviewAdapter = ExifRenamePreviewAdapter(emptyList())
        recyclerRenamePreview.adapter = renamePreviewAdapter

        edtPattern.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) = Unit
            override fun onTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {
                updateRenamePreview()
            }
            override fun afterTextChanged(s: Editable?) = Unit
        })

        // Preset Chips
        findViewById<Chip>(R.id.chipPresetDateOriginal).setOnClickListener {
            edtPattern.setText(ExifRenameResolver.PRESET_DATE_ORIGINAL)
        }
        findViewById<Chip>(R.id.chipPresetDateOnly).setOnClickListener {
            edtPattern.setText(ExifRenameResolver.PRESET_DATE_ONLY)
        }
        findViewById<Chip>(R.id.chipPresetCameraDate).setOnClickListener {
            edtPattern.setText(ExifRenameResolver.PRESET_CAMERA_DATE)
        }

        // Token Chips
        fun insertToken(token: String) {
            val start = edtPattern.selectionStart.coerceAtLeast(0)
            val end = edtPattern.selectionEnd.coerceAtLeast(0)
            edtPattern.text?.replace(Math.min(start, end), Math.max(start, end), token)
        }

        findViewById<Chip>(R.id.chipTokenYear).setOnClickListener { insertToken("{YYYY}") }
        findViewById<Chip>(R.id.chipTokenMonth).setOnClickListener { insertToken("{MM}") }
        findViewById<Chip>(R.id.chipTokenDay).setOnClickListener { insertToken("{DD}") }
        findViewById<Chip>(R.id.chipTokenTime).setOnClickListener { insertToken("{hh}{mm}{ss}") }
        findViewById<Chip>(R.id.chipTokenModel).setOnClickListener { insertToken("{MODEL}") }
        findViewById<Chip>(R.id.chipTokenOriginal).setOnClickListener { insertToken("{ORIGINAL}") }
        findViewById<Chip>(R.id.chipTokenSeq).setOnClickListener { insertToken("{#}") }

        btnStartRename.setOnClickListener {
            performBatchRename()
        }
    }

    private fun updateRenamePreview() {
        val pattern = edtPattern.text?.toString()?.trim().orEmpty().ifEmpty { "{ORIGINAL}" }
        lifecycleScope.launch(Dispatchers.IO) {
            val previewItems = ExifRenameResolver.generatePreview(files, pattern)
            withContext(Dispatchers.Main) {
                renamePreviewAdapter.updateItems(previewItems)
            }
        }
    }

    private fun performBatchRename() {
        val items = renamePreviewAdapter.getItems()
        if (items.isEmpty()) return

        val progressDialog = za.kilowatch.ultimatefilemanager.media.MediaOperationProgressDialog(
            this,
            getString(R.string.exif_tab_rename),
            getString(R.string.exif_renaming_progress, 1, items.size),
            R.drawable.ic_edit
        )
        progressDialog.show()

        lifecycleScope.launch(Dispatchers.IO) {
            val (successCount, errors) = ExifRenameResolver.executeBatchRename(items, this@ExifToolsActivity) { current, total ->
                lifecycleScope.launch(Dispatchers.Main) {
                    progressDialog.setMessage(getString(R.string.exif_renaming_progress, current, total))
                }
            }

            withContext(Dispatchers.Main) {
                progressDialog.dismiss()
                if (successCount > 0) {
                    Toast.makeText(this@ExifToolsActivity, getString(R.string.exif_rename_success, successCount), Toast.LENGTH_LONG).show()
                    // Reload file references
                    files.clear()
                    files.addAll(items.map { it.targetFile })
                    thumbAdapter.notifyDataSetChanged()
                    displayCurrentPhotoMetadata()
                    updateRenamePreview()
                }
                if (errors.isNotEmpty()) {
                    Toast.makeText(this@ExifToolsActivity, getString(R.string.exif_rename_error, errors.first()), Toast.LENGTH_SHORT).show()
                }
            }
        }
    }

    // ── Adapters ─────────────────────────────────────────────────────────

    private inner class ExifThumbAdapter(
        private val list: List<File>,
        private var selectedPos: Int,
        private val onSelect: (Int) -> Unit
    ) : RecyclerView.Adapter<ExifThumbAdapter.ThumbViewHolder>() {

        fun setSelectedPosition(pos: Int) {
            val oldPos = selectedPos
            selectedPos = pos
            notifyItemChanged(oldPos)
            notifyItemChanged(selectedPos)
        }

        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): ThumbViewHolder {
            val view = LayoutInflater.from(parent.context).inflate(R.layout.item_exif_photo_thumb, parent, false)
            return ThumbViewHolder(view)
        }

        override fun onBindViewHolder(holder: ThumbViewHolder, position: Int) {
            val file = list[position]
            val boundPath = file.absolutePath
            holder.itemView.tag = boundPath
            holder.txtGpsBadge.visibility = View.GONE

            val isSaf = file is SafFile || SafTreeManager.isSaf(this@ExifToolsActivity, boundPath)
            val model: Any = if (isSaf) {
                SafTreeManager.getDocumentUriForPath(this@ExifToolsActivity, boundPath) ?: file
            } else {
                file
            }
            holder.imgThumb.load(model)

            val isSelected = position == selectedPos
            holder.cardThumb.strokeWidth = if (isSelected) (3 * resources.displayMetrics.density).toInt() else 0

            // Check GPS asynchronously with ViewHolder recycling guard
            lifecycleScope.launch(Dispatchers.IO) {
                val hasGps = try {
                    val exif = if (isSaf) {
                        SafTreeManager.openInputStream(this@ExifToolsActivity, boundPath)?.use { inStream ->
                            androidx.exifinterface.media.ExifInterface(inStream)
                        }
                    } else {
                        androidx.exifinterface.media.ExifInterface(boundPath)
                    }
                    exif?.latLong != null
                } catch (_: Exception) { false }

                withContext(Dispatchers.Main) {
                    if (holder.itemView.tag == boundPath) {
                        holder.txtGpsBadge.visibility = if (hasGps) View.VISIBLE else View.GONE
                    }
                }
            }

            holder.itemView.setOnClickListener {
                val adapterPos = holder.bindingAdapterPosition
                if (adapterPos != RecyclerView.NO_POSITION) {
                    onSelect(adapterPos)
                }
            }
        }

        override fun getItemCount(): Int = list.size

        inner class ThumbViewHolder(view: View) : RecyclerView.ViewHolder(view) {
            val cardThumb: MaterialCardView = view.findViewById(R.id.cardThumb)
            val imgThumb: ImageView = view.findViewById(R.id.imgThumb)
            val txtGpsBadge: TextView = view.findViewById(R.id.txtGpsBadge)
        }
    }

    private class ExifRenamePreviewAdapter(
        private var items: List<ExifRenamePreviewItem>
    ) : RecyclerView.Adapter<ExifRenamePreviewAdapter.PreviewViewHolder>() {

        fun updateItems(newItems: List<ExifRenamePreviewItem>) {
            items = newItems
            notifyDataSetChanged()
        }

        fun getItems(): List<ExifRenamePreviewItem> = items

        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): PreviewViewHolder {
            val view = LayoutInflater.from(parent.context).inflate(R.layout.item_exif_preview, parent, false)
            return PreviewViewHolder(view)
        }

        override fun onBindViewHolder(holder: PreviewViewHolder, position: Int) {
            val item = items[position]
            val orig = item.originalFile
            val isSaf = orig is SafFile || SafTreeManager.isSaf(holder.itemView.context, orig.absolutePath)
            val model: Any = if (isSaf) {
                SafTreeManager.getDocumentUriForPath(holder.itemView.context, orig.absolutePath) ?: orig
            } else {
                orig
            }
            holder.imgItemThumb.load(model)
            holder.txtOriginalName.text = item.originalName
            holder.txtNewName.text = item.newName

            holder.txtConflictBadge.visibility = if (item.hasConflict) View.VISIBLE else View.GONE
        }

        override fun getItemCount(): Int = items.size

        class PreviewViewHolder(view: View) : RecyclerView.ViewHolder(view) {
            val imgItemThumb: ImageView = view.findViewById(R.id.imgItemThumb)
            val txtOriginalName: TextView = view.findViewById(R.id.txtOriginalName)
            val txtNewName: TextView = view.findViewById(R.id.txtNewName)
            val txtConflictBadge: TextView = view.findViewById(R.id.txtConflictBadge)
        }
    }
}
