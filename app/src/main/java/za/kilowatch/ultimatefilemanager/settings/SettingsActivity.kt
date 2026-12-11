package za.kilowatch.ultimatefilemanager.settings

import android.content.Context
import android.content.Intent
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.drawable.ColorDrawable
import android.view.LayoutInflater
import android.view.View
import android.os.Bundle
import android.widget.EditText
import android.widget.ImageView
import android.widget.RadioButton
import android.widget.TextView
import android.widget.Toast
import androidx.activity.enableEdgeToEdge
import androidx.appcompat.app.AppCompatActivity
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.launch
import com.google.android.material.button.MaterialButton
import com.google.android.material.card.MaterialCardView
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.google.android.material.switchmaterial.SwitchMaterial
import za.kilowatch.ultimatefilemanager.R
import za.kilowatch.ultimatefilemanager.settings.ColorblindPalette
import za.kilowatch.ultimatefilemanager.security.AppSecurityManager
import za.kilowatch.ultimatefilemanager.security.SecurityDialogHelper
import za.kilowatch.ultimatefilemanager.security.SecurityMode
import za.kilowatch.ultimatefilemanager.util.DeviceUtils
import za.kilowatch.ultimatefilemanager.util.TvFocusHelper
import za.kilowatch.ultimatefilemanager.storage.ViewModeManager
import za.kilowatch.ultimatefilemanager.storage.ViewModeManager.ViewMode
import za.kilowatch.ultimatefilemanager.storage.FloatingBarManager
import za.kilowatch.ultimatefilemanager.viewer.subtitles.SubtitleStyleDialog
import za.kilowatch.ultimatefilemanager.storage.QuickAccessManager
import androidx.activity.result.contract.ActivityResultContracts
import za.kilowatch.ultimatefilemanager.network.LocalNetworkPermissionManager

/**
 * Settings hub screen.
 * Shows Font Size and Analytics toggle.
 */
class SettingsActivity : AppCompatActivity() {

    private val localNetworkPermissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { _ ->
        updateLocalNetworkPermissionStatus()
    }
    private var cardLocalNetworkPermission: View? = null
    private var txtLocalNetworkPermissionSubtitle: TextView? = null
    private var btnLocalNetworkPermissionAction: MaterialButton? = null

    private var isTv = false
    // Persisted through recreate() to prevent looping when restartPending is still true.
    private var handledFontChange = false
    private var handledLocaleChange = false

    // Mobile Security & App Lock views
    private var layoutSectionSecurity: View? = null
    private var cardSecurityEnabled: View? = null
    private var switchSecurityEnabled: SwitchMaterial? = null
    private var txtSecurityEnabledSubtitle: TextView? = null
    private var dividerSecurityMethod: View? = null
    private var cardSecurityMethod: View? = null
    private var imgSecurityMethodIcon: ImageView? = null
    private var txtSecurityMethodSubtitle: TextView? = null
    private var dividerChangeCredential: View? = null
    private var cardChangeCredential: View? = null
    private var imgChangeCredentialIcon: ImageView? = null
    private var txtChangeCredentialTitle: TextView? = null
    private var txtChangeCredentialSubtitle: TextView? = null
    private var dividerAutoLockTimeout: View? = null
    private var cardAutoLockTimeout: View? = null
    private var txtAutoLockTimeoutSubtitle: TextView? = null
    private var cardEncryptionPasskey: View? = null
    private var txtEncryptionPasskeySubtitle: TextView? = null

    private lateinit var switchAnalytics: SwitchMaterial
    private lateinit var txtAnalyticsSubtitle: TextView

    private lateinit var switchCrashReport: SwitchMaterial
    private lateinit var txtCrashReportSubtitle: TextView

    private var cardFossUpdateCheck: View? = null
    private var dividerFossUpdateCheck: View? = null
    private var switchFossUpdateCheck: SwitchMaterial? = null
    private var txtFossUpdateCheckSubtitle: TextView? = null

    private var cardAllFilesAccess: View? = null
    private var dividerAllFilesAccess: View? = null
    private var switchAllFilesAccess: SwitchMaterial? = null
    private var txtAllFilesAccessSubtitle: TextView? = null

    private var cardRootAccess: View? = null
    private var dividerRootAccess: View? = null
    private var switchRootAccess: SwitchMaterial? = null
    private var txtRootAccessSubtitle: TextView? = null

    private lateinit var switchHiddenFiles: SwitchMaterial
    private lateinit var txtHiddenFilesSubtitle: TextView
    private var switchIndexIndicator: SwitchMaterial? = null
    private var txtIndexIndicatorSubtitle: TextView? = null

    private lateinit var txtMediaThumbnailsSubtitle: TextView

    private lateinit var switchCacheCopy: SwitchMaterial
    private lateinit var txtCacheCopySubtitle: TextView

    private lateinit var switchQuickTransfer: SwitchMaterial
    private lateinit var txtQuickTransferSubtitle: TextView
    private var txtDownloadManagerSubtitle: TextView? = null

    private lateinit var switchNetworkOpenCache: SwitchMaterial
    private lateinit var txtNetworkOpenCacheSubtitle: TextView
    private lateinit var switchNetworkMediaProcessCache: SwitchMaterial
    private lateinit var txtNetworkMediaProcessCacheSubtitle: TextView
    private lateinit var txtNetworkTransferThreadsSubtitle: TextView

    private lateinit var switchRecycleBin: SwitchMaterial
    private lateinit var txtRecycleBinSubtitle: TextView

    private var switchTwinWindowLayout: SwitchMaterial? = null
    private var txtTwinWindowLayoutSubtitle: TextView? = null

    private var switchTwinWindowStartup: SwitchMaterial? = null
    private var txtTwinWindowStartupSubtitle: TextView? = null

    private var switchSideBySideVideo: SwitchMaterial? = null
    private var txtSideBySideVideoSubtitle: TextView? = null

    private var switchSideBySideVideoShowControlsOnRepeat: SwitchMaterial? = null
    private var txtSideBySideVideoShowControlsOnRepeatSubtitle: TextView? = null

    private var switchAutoplayNext: SwitchMaterial? = null
    private var txtAutoplayNextSubtitle: TextView? = null

    // Media Player settings
    private var switchBackgroundVideoMode: SwitchMaterial? = null
    private var txtBackgroundVideoSubtitle: TextView? = null
    private var txtSkipLengthSubtitle: TextView? = null
    private var switchMiniPlayer: SwitchMaterial? = null
    private var txtMiniPlayerSubtitle: TextView? = null
    private var switchResumeAfterInterruption: SwitchMaterial? = null
    private var txtResumeAfterInterruptionSubtitle: TextView? = null
    private var switchPlayerGestures: SwitchMaterial? = null
    private var switchPlayerButtonToasts: SwitchMaterial? = null
    private var txtPlayerButtonToastsSubtitle: TextView? = null
    private var txtSubtitleStyleSubtitle: TextView? = null

    private var switchBreadcrumbs: SwitchMaterial? = null
    private var txtBreadcrumbsSubtitle: TextView? = null

    private var switchIconTapEditMode: SwitchMaterial? = null
    private var txtIconTapEditModeSubtitle: TextView? = null

    private var switchSelectionCheckbox: SwitchMaterial? = null
    private var txtSelectionCheckboxSubtitle: TextView? = null

    private var switchScrollingText: SwitchMaterial? = null
    private lateinit var txtScrollingTextSubtitle: TextView

    private lateinit var switchGridIndicators: SwitchMaterial
    private lateinit var txtGridIndicatorsSubtitle: TextView

    private lateinit var switchTipJarPopup: SwitchMaterial
    private lateinit var txtTipJarPopupSubtitle: TextView

    private var switchLeftHandedFab: SwitchMaterial? = null
    private var txtLeftHandedFabSubtitle: TextView? = null

    private var switchFloatingBar: SwitchMaterial? = null
    private var txtQuickAccessStyleSubtitle: TextView? = null
    private var cardQuickAccessEdge: View? = null
    private var txtQuickAccessEdgeSubtitle: TextView? = null
    private var cardQuickAccessEdgeHandle: View? = null
    private var switchQuickAccessEdgeHandle: SwitchMaterial? = null
    private var cardQuickAccessHideTiles: View? = null
    private var switchQuickAccessHideTiles: SwitchMaterial? = null
    private var cardFloatingBarManage: View? = null
    private var dividerQuickAccessManage: View? = null

    private var switchTvBackgroundServer: SwitchMaterial? = null
    private var txtTvBackgroundServerSubtitle: TextView? = null

    private lateinit var cardNetworkThumbnails: View
    private lateinit var txtVideoThumbnailTimeSubtitle: TextView
    private var txtDuplicateRetentionSubtitle: TextView? = null
    private lateinit var txtApkExtractSubtitle: TextView
    private lateinit var txtSearchResultsLimitSubtitle: TextView
    private var txtSafFileActionSubtitle: TextView? = null
    private var txtSafCopyDestinationSubtitle: TextView? = null

    private val safCopyDestPickerLauncher = registerForActivityResult(
        androidx.activity.result.contract.ActivityResultContracts.StartActivityForResult()
    ) { result ->
        if (result.resultCode == RESULT_OK && result.data != null) {
            val selectedPath = result.data?.getStringExtra(za.kilowatch.ultimatefilemanager.storage.FileBrowserActivity.RESULT_SELECTED_LOCAL_PATH)
                ?: result.data?.getStringExtra(za.kilowatch.ultimatefilemanager.network.NetworkBrowserActivity.RESULT_URI)
            if (!selectedPath.isNullOrEmpty()) {
                SafFileActionPreferenceManager.setCopyDestinationPath(this, selectedPath)
                updateSafCopyDestinationSubtitle()
            }
        }
    }

    private var cardSearchContainer: MaterialCardView? = null
    private var edtSettingsSearch: EditText? = null
    private var btnSearchClear: ImageView? = null
    private var switchSettingsSearch: SwitchMaterial? = null
    private var txtSettingsSearchSubtitle: TextView? = null
    private val originalVisibilities = HashMap<View, Int>()



    companion object {
        fun start(context: android.content.Context) =
            context.startActivity(Intent(context, SettingsActivity::class.java))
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

        isTv = DeviceUtils.isTvDevice(this)
        if (isTv) {
            setContentView(R.layout.activity_settings_tv)
        } else {
            setContentView(R.layout.activity_settings)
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

        // Back button
        val btnBack = findViewById<ImageView?>(R.id.btnBack)
        if (isTv) {
            val whiteCsl = android.content.res.ColorStateList.valueOf(getColor(R.color.tv_text_primary))
            val blackCsl = android.content.res.ColorStateList.valueOf(ColorblindPalette.focusFillText(this))
            btnBack?.imageTintList = whiteCsl
            btnBack?.setOnFocusChangeListener { _, hasFocus ->
                btnBack.imageTintList = if (hasFocus) blackCsl else whiteCsl
            }
        }
        btnBack?.setOnClickListener { finish() }

        // List view size toolbar button
        val btnListViewSize = findViewById<ImageView?>(R.id.btnListViewSize)
        if (isTv) {
            btnListViewSize?.let { btn ->
                val whiteCsl = android.content.res.ColorStateList.valueOf(getColor(R.color.tv_text_primary))
                val blackCsl = android.content.res.ColorStateList.valueOf(ColorblindPalette.focusFillText(this))
                btn.imageTintList = whiteCsl
                btn.setOnFocusChangeListener { _, hasFocus ->
                    btn.imageTintList = if (hasFocus) blackCsl else whiteCsl
                }
                btn.setOnClickListener { showTvListSizeOptions() }
            }
        } else {
            btnListViewSize?.setOnClickListener { showListSizeBottomSheet() }
        }

        // Quick Setup Wizard (Reconfigure Mode)
        findViewById<View>(R.id.cardOnboardingWizard)?.setOnClickListener {
            val wizardTarget = if (isTv) {
                za.kilowatch.ultimatefilemanager.onboarding.OnboardingViewDensityActivity::class.java
            } else {
                za.kilowatch.ultimatefilemanager.onboarding.OnboardingAppearanceActivity::class.java
            }
            val intent = Intent(this, wizardTarget).apply {
                putExtra(za.kilowatch.ultimatefilemanager.onboarding.BaseOnboardingStepActivity.EXTRA_RECONFIGURE_MODE, true)
            }
            startActivity(intent)
            overridePendingTransition(R.anim.ufm_slide_in_right, R.anim.ufm_slide_out_left)
        }

        // Font Size row
        val cardFontSize = findViewById<View>(R.id.cardFontSize)
        cardFontSize.setOnClickListener {
            startActivity(Intent(this, FontSizeActivity::class.java))
        }

        // Colorblind Mode row (FR-20)
        findViewById<View>(R.id.cardColorblind)?.setOnClickListener {
            startActivity(Intent(this, ColorblindActivity::class.java))
        }

        // View Appearance section (Mobile Only)
        setupViewAppearanceSection()

        // File Tags row (Mobile Only)
        val cardFileTags = findViewById<View>(R.id.cardFileTags)
        if (isTv) {
            cardFileTags?.visibility = View.GONE
        } else {
            cardFileTags?.setOnClickListener {
                startActivity(Intent(this, FileTagsSettingsActivity::class.java))
            }
        }

        // Analytics toggle
        val cardAnalytics = findViewById<View>(R.id.cardAnalytics)
        switchAnalytics = findViewById(R.id.switchAnalytics)
        txtAnalyticsSubtitle = findViewById(R.id.txtAnalyticsSubtitle)

        val analyticsEnabled = za.kilowatch.ultimatefilemanager.util.AnalyticsPrefs.isEnabled(this)
        switchAnalytics.isChecked = analyticsEnabled
        updateAnalyticsSubtitle(analyticsEnabled)

        // Tapping the whole card or just the switch both toggle it
        cardAnalytics.setOnClickListener { toggleAnalytics() }
        switchAnalytics.setOnCheckedChangeListener(null) // avoid double-fire; card handles it

        // Crash & ANR Reporting toggle
        val cardCrashReport = findViewById<View>(R.id.cardCrashReport)
        switchCrashReport = findViewById(R.id.switchCrashReport)
        txtCrashReportSubtitle = findViewById(R.id.txtCrashReportSubtitle)

        val crashReportEnabled = za.kilowatch.ultimatefilemanager.support.CrashReportManager.isEnabled(this)
        switchCrashReport.isChecked = crashReportEnabled
        updateCrashReportSubtitle(crashReportEnabled)

        cardCrashReport.setOnClickListener { toggleCrashReport() }
        switchCrashReport.setOnCheckedChangeListener(null)

        // Check for Updates (FOSS only — views are absent from non-FOSS layouts so findViewByIds return null)
        cardFossUpdateCheck = findViewById(R.id.cardFossUpdateCheck)
        dividerFossUpdateCheck = findViewById(R.id.dividerFossUpdateCheck)
        switchFossUpdateCheck = findViewById(R.id.switchFossUpdateCheck)
        txtFossUpdateCheckSubtitle = findViewById(R.id.txtFossUpdateCheckSubtitle)

        if (za.kilowatch.ultimatefilemanager.BuildConfig.IS_FOSS) {
            cardFossUpdateCheck?.visibility = View.VISIBLE
            dividerFossUpdateCheck?.visibility = View.VISIBLE

            val autoCheckEnabled = FossUpdatePreferenceManager.isAutoCheckEnabled(this)
            switchFossUpdateCheck?.isChecked = autoCheckEnabled
            updateFossUpdateSubtitle(autoCheckEnabled)

            cardFossUpdateCheck?.setOnClickListener {
                if (!FossUpdatePreferenceManager.isAutoCheckEnabled(this)) {
                    toggleFossAutoCheck()
                } else {
                    za.kilowatch.ultimatefilemanager.update.FossUpdateManager.checkManually(this)
                }
            }

            switchFossUpdateCheck?.setOnClickListener {
                toggleFossAutoCheck()
            }
        } else {
            cardFossUpdateCheck?.visibility = View.GONE
            dividerFossUpdateCheck?.visibility = View.GONE
        }

        // All Files Access toggle (Mobile API 30+)
        cardAllFilesAccess = findViewById(R.id.cardAllFilesAccess)
        dividerAllFilesAccess = findViewById(R.id.dividerAllFilesAccess)
        switchAllFilesAccess = findViewById(R.id.switchAllFilesAccess)
        txtAllFilesAccessSubtitle = findViewById(R.id.txtAllFilesAccessSubtitle)

        if (!isTv && android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.R) {
            cardAllFilesAccess?.visibility = View.VISIBLE
            dividerAllFilesAccess?.visibility = View.VISIBLE
            cardAllFilesAccess?.setOnClickListener {
                launchAllFilesAccessSettings()
            }
        } else {
            cardAllFilesAccess?.visibility = View.GONE
            dividerAllFilesAccess?.visibility = View.GONE
        }

        // Root Access toggle (Mobile only)
        cardRootAccess = findViewById(R.id.cardRootAccess)
        dividerRootAccess = findViewById(R.id.dividerRootAccess)
        switchRootAccess = findViewById(R.id.switchRootAccess)
        txtRootAccessSubtitle = findViewById(R.id.txtRootAccessSubtitle)

        if (!isTv) {
            cardRootAccess?.visibility = View.VISIBLE
            dividerRootAccess?.visibility = View.VISIBLE
            val rootEnabled = RootPreferenceManager.isRootEnabled(this)
            switchRootAccess?.isChecked = rootEnabled
            updateRootAccessSubtitle(rootEnabled)

            cardRootAccess?.setOnClickListener {
                toggleRootAccess()
            }
            switchRootAccess?.setOnCheckedChangeListener(null)
        } else {
            cardRootAccess?.visibility = View.GONE
            dividerRootAccess?.visibility = View.GONE
        }

        // Mock USB OTG Drive (Visible only when MOCK_USB_DRIVE_FEATURE_ENABLED is true)
        val cardMockUsb = findViewById<View>(R.id.cardMockUsb)
        if (!za.kilowatch.ultimatefilemanager.storage.MockUsbStorageManager.MOCK_USB_DRIVE_FEATURE_ENABLED) {
            cardMockUsb?.visibility = View.GONE
        } else {
            cardMockUsb?.visibility = View.VISIBLE
            val cardMockUsbToggle = findViewById<View>(R.id.cardMockUsbToggle)
            val switchMockUsb = findViewById<com.google.android.material.switchmaterial.SwitchMaterial>(R.id.switchMockUsb)
            val rowRemount = findViewById<View>(R.id.rowRemountMockUsb)
            val btnRemount = findViewById<View>(R.id.btnRemountMockUsb)

            fun updateMockUsbUI() {
                val enabled = za.kilowatch.ultimatefilemanager.storage.MockUsbStorageManager.isMockUsbEnabled(this)
                val mounted = za.kilowatch.ultimatefilemanager.storage.MockUsbStorageManager.isMockUsbMounted(this)
                switchMockUsb?.isChecked = enabled
                rowRemount?.visibility = if (enabled && !mounted) View.VISIBLE else View.GONE
            }

            updateMockUsbUI()

            cardMockUsbToggle?.setOnClickListener {
                val current = za.kilowatch.ultimatefilemanager.storage.MockUsbStorageManager.isMockUsbEnabled(this)
                val newEnabled = !current
                za.kilowatch.ultimatefilemanager.storage.MockUsbStorageManager.setMockUsbEnabled(this, newEnabled)
                if (newEnabled) {
                    za.kilowatch.ultimatefilemanager.storage.MockUsbStorageManager.setMockUsbMounted(this, true)
                }
                updateMockUsbUI()
            }

            btnRemount?.setOnClickListener {
                za.kilowatch.ultimatefilemanager.storage.MockUsbStorageManager.remountMockUsb(this)
                updateMockUsbUI()
                android.widget.Toast.makeText(this, R.string.mock_usb_remounted_toast, android.widget.Toast.LENGTH_SHORT).show()
            }
        }

        // Hidden Files toggle
        val cardHiddenFiles = findViewById<View>(R.id.cardHiddenFiles)
        switchHiddenFiles = findViewById(R.id.switchHiddenFiles)
        txtHiddenFilesSubtitle = findViewById(R.id.txtHiddenFilesSubtitle)

        val hiddenFilesEnabled = za.kilowatch.ultimatefilemanager.settings.HiddenFilesManager.isShowHiddenFilesEnabled
        switchHiddenFiles.isChecked = hiddenFilesEnabled
        updateHiddenFilesSubtitle(hiddenFilesEnabled)

        cardHiddenFiles.setOnClickListener { toggleHiddenFiles() }
        switchHiddenFiles.setOnCheckedChangeListener(null)

        // Index Indicator Badge (Lightning Bolt) toggle
        val cardIndexIndicator = findViewById<View>(R.id.cardIndexIndicator)
        switchIndexIndicator = findViewById(R.id.switchIndexIndicator)
        txtIndexIndicatorSubtitle = findViewById(R.id.txtIndexIndicatorSubtitle)
        val indexIndicatorEnabled = IndexIndicatorPreferenceManager.isEnabled(this)
        switchIndexIndicator?.isChecked = indexIndicatorEnabled
        updateIndexIndicatorSubtitle(indexIndicatorEnabled)
        cardIndexIndicator?.setOnClickListener { toggleIndexIndicator() }
        switchIndexIndicator?.setOnCheckedChangeListener(null)

        val cardFlatView = findViewById<View>(R.id.cardFlatView)
        cardFlatView?.setOnClickListener { showFlatViewSettingsDialog() }

        // Recycle Bin toggle
        val cardRecycleBin = findViewById<View>(R.id.cardRecycleBin)
        switchRecycleBin = findViewById(R.id.switchRecycleBin)
        txtRecycleBinSubtitle = findViewById(R.id.txtRecycleBinSubtitle)

        val recycleBinEnabled = za.kilowatch.ultimatefilemanager.recycle.RecycleBinSettingsManager.isEnabled(this)
        switchRecycleBin.isChecked = recycleBinEnabled
        updateRecycleBinSubtitle(recycleBinEnabled)

        cardRecycleBin.setOnClickListener { toggleRecycleBin() }
        switchRecycleBin.setOnCheckedChangeListener(null)

        // Per-Folder Deletion Rules management
        findViewById<View>(R.id.cardFolderDeleteRules)?.setOnClickListener {
            startActivity(Intent(this, za.kilowatch.ultimatefilemanager.recycle.FolderDeleteRulesActivity::class.java))
        }
        updateFolderDeleteRulesSubtitle()

        // Optional Delete Folder vs. Contents Only prompt toggle (default OFF)
        val cardPromptFolderOrContents = findViewById<View>(R.id.cardPromptFolderOrContents)
        val switchPromptFolderOrContents = findViewById<com.google.android.material.switchmaterial.SwitchMaterial>(R.id.switchPromptFolderOrContents)
        val txtPromptFolderOrContentsSubtitle = findViewById<TextView>(R.id.txtPromptFolderOrContentsSubtitle)
        val promptEnabled = za.kilowatch.ultimatefilemanager.recycle.RecycleBinSettingsManager.isPromptFolderOrContentsEnabled(this)
        switchPromptFolderOrContents?.isChecked = promptEnabled
        txtPromptFolderOrContentsSubtitle?.text = getString(
            if (promptEnabled) R.string.settings_prompt_folder_or_contents_on
            else R.string.settings_prompt_folder_or_contents_off
        )
        cardPromptFolderOrContents?.setOnClickListener {
            val newVal = !za.kilowatch.ultimatefilemanager.recycle.RecycleBinSettingsManager.isPromptFolderOrContentsEnabled(this)
            za.kilowatch.ultimatefilemanager.recycle.RecycleBinSettingsManager.setPromptFolderOrContentsEnabled(this, newVal)
            switchPromptFolderOrContents?.isChecked = newVal
            txtPromptFolderOrContentsSubtitle?.text = getString(
                if (newVal) R.string.settings_prompt_folder_or_contents_on
                else R.string.settings_prompt_folder_or_contents_off
            )
        }
        switchPromptFolderOrContents?.setOnCheckedChangeListener(null)

        // Media Thumbnails row
        val cardMediaThumbnails = findViewById<View>(R.id.cardMediaThumbnails)
        txtMediaThumbnailsSubtitle = findViewById(R.id.txtMediaThumbnailsSubtitle)

        val thumbnailsEnabled = za.kilowatch.ultimatefilemanager.settings.ThumbnailPreferenceManager.isEnabled(this)
        updateThumbnailsSubtitle(thumbnailsEnabled)

        cardMediaThumbnails.setOnClickListener {
            startActivity(Intent(this, LocalThumbnailSettingsActivity::class.java))
        }

        // Cache Copying toggle
        val cardCacheCopy = findViewById<View>(R.id.cardCacheCopy)
        switchCacheCopy = findViewById(R.id.switchCacheCopy)
        txtCacheCopySubtitle = findViewById(R.id.txtCacheCopySubtitle)

        val cacheCopyEnabled = za.kilowatch.ultimatefilemanager.settings.CacheCopyPreferenceManager.isEnabled(this)
        switchCacheCopy.isChecked = cacheCopyEnabled
        updateCacheCopySubtitle(cacheCopyEnabled)

        cardCacheCopy.setOnClickListener { toggleCacheCopy() }
        switchCacheCopy.setOnCheckedChangeListener(null)

        // Quick Transfer toggle
        val cardQuickTransfer = findViewById<View>(R.id.cardQuickTransfer)
        switchQuickTransfer = findViewById(R.id.switchQuickTransfer)
        txtQuickTransferSubtitle = findViewById(R.id.txtQuickTransferSubtitle)

        val quickTransferEnabled = za.kilowatch.ultimatefilemanager.settings.QuickTransferPreferenceManager.isEnabled(this)
        switchQuickTransfer.isChecked = quickTransferEnabled
        updateQuickTransferSubtitle(quickTransferEnabled)

        cardQuickTransfer.setOnClickListener { toggleQuickTransfer() }
        switchQuickTransfer.setOnCheckedChangeListener(null)

        // Download Manager Network Policy
        val cardDownloadManager = findViewById<View>(R.id.cardDownloadManager)
        if (cardDownloadManager != null) {
            txtDownloadManagerSubtitle = findViewById(R.id.txtDownloadManagerSubtitle)
            updateDownloadManagerSubtitle()
            cardDownloadManager.setOnClickListener { showDownloadManagerPolicyDialog() }
        }

        // Network Open Cache toggle
        val cardNetworkOpenCache = findViewById<View>(R.id.cardNetworkOpenCache)
        switchNetworkOpenCache = findViewById(R.id.switchNetworkOpenCache)
        txtNetworkOpenCacheSubtitle = findViewById(R.id.txtNetworkOpenCacheSubtitle)

        val networkOpenCacheEnabled = za.kilowatch.ultimatefilemanager.settings.NetworkOpenCachePreferenceManager.isEnabled(this)
        switchNetworkOpenCache.isChecked = networkOpenCacheEnabled
        updateNetworkOpenCacheSubtitle(networkOpenCacheEnabled)

        cardNetworkOpenCache.setOnClickListener { toggleNetworkOpenCache() }
        switchNetworkOpenCache.setOnCheckedChangeListener(null)

        // Network Media Process (Direct Remote vs Copy to Local)
        val cardNetworkMediaProcessCache = findViewById<View>(R.id.cardNetworkMediaProcessCache)
        switchNetworkMediaProcessCache = findViewById(R.id.switchNetworkMediaProcessCache)
        txtNetworkMediaProcessCacheSubtitle = findViewById(R.id.txtNetworkMediaProcessCacheSubtitle)

        val networkMediaProcessCopy = za.kilowatch.ultimatefilemanager.settings.NetworkMediaProcessPreferenceManager.isCopyBeforeProcessing(this)
        switchNetworkMediaProcessCache.isChecked = networkMediaProcessCopy
        updateNetworkMediaProcessCacheSubtitle(networkMediaProcessCopy)

        cardNetworkMediaProcessCache.setOnClickListener { toggleNetworkMediaProcessCache() }
        switchNetworkMediaProcessCache.setOnCheckedChangeListener(null)

        // Network Transfer Threads (FTP / SFTP)
        val cardNetworkTransferThreads = findViewById<View>(R.id.cardNetworkTransferThreads)
        txtNetworkTransferThreadsSubtitle = findViewById(R.id.txtNetworkTransferThreadsSubtitle)
        updateNetworkTransferThreadsSubtitle(NetworkTransferPreferenceManager.getThreadCount(this))
        cardNetworkTransferThreads.setOnClickListener { showNetworkTransferThreadsDialog() }

        // Local Network Protection (Android 17+)
        cardLocalNetworkPermission = findViewById(R.id.cardLocalNetworkPermission)
        txtLocalNetworkPermissionSubtitle = findViewById(R.id.txtLocalNetworkPermissionSubtitle)
        btnLocalNetworkPermissionAction = findViewById(R.id.btnLocalNetworkPermissionAction)
        val onLocalNetClick = View.OnClickListener {
            if (LocalNetworkPermissionManager.hasPermission(this)) {
                LocalNetworkPermissionManager.openAppPermissionSettings(this)
            } else {
                LocalNetworkPermissionManager.checkOrRequest(this, localNetworkPermissionLauncher, onGranted = {
                    updateLocalNetworkPermissionStatus()
                }, onDenied = {
                    updateLocalNetworkPermissionStatus()
                })
            }
        }
        cardLocalNetworkPermission?.setOnClickListener(onLocalNetClick)
        btnLocalNetworkPermissionAction?.setOnClickListener(onLocalNetClick)
        updateLocalNetworkPermissionStatus()

        // Background TV Server toggle (TV only)
        val cardTvBackgroundServer = findViewById<View>(R.id.cardTvBackgroundServer)
        if (cardTvBackgroundServer != null) {
            if (isTv) {
                switchTvBackgroundServer = findViewById(R.id.switchTvBackgroundServer)
                txtTvBackgroundServerSubtitle = findViewById(R.id.txtTvBackgroundServerSubtitle)

                val tvBackgroundServerEnabled = za.kilowatch.ultimatefilemanager.settings.TvBackgroundServerPreferenceManager.isEnabled(this)
                switchTvBackgroundServer?.isChecked = tvBackgroundServerEnabled
                updateTvBackgroundServerSubtitle(tvBackgroundServerEnabled)

                cardTvBackgroundServer.setOnClickListener { toggleTvBackgroundServer() }
                switchTvBackgroundServer?.setOnCheckedChangeListener(null)
            } else {
                cardTvBackgroundServer.visibility = View.GONE
            }
        }

        // Twin Window Layout toggle
        val cardTwinWindowLayout = findViewById<View>(R.id.cardTwinWindowLayout)
        if (cardTwinWindowLayout != null) {
            switchTwinWindowLayout = findViewById(R.id.switchTwinWindowLayout)
            txtTwinWindowLayoutSubtitle = findViewById(R.id.txtTwinWindowLayoutSubtitle)

            val twinWindowVerticalEnabled = za.kilowatch.ultimatefilemanager.settings.TwinWindowPreferenceManager.isVerticalSplit(this)
            switchTwinWindowLayout?.isChecked = twinWindowVerticalEnabled
            updateTwinWindowLayoutSubtitle(twinWindowVerticalEnabled)

            cardTwinWindowLayout.setOnClickListener { toggleTwinWindowLayout() }
            switchTwinWindowLayout?.setOnCheckedChangeListener(null)
        }

        // Twin Window Default Startup toggle
        val cardTwinWindowStartup = findViewById<View>(R.id.cardTwinWindowStartup)
        if (cardTwinWindowStartup != null) {
            switchTwinWindowStartup = findViewById(R.id.switchTwinWindowStartup)
            txtTwinWindowStartupSubtitle = findViewById(R.id.txtTwinWindowStartupSubtitle)

            val twinWindowStartupEnabled = za.kilowatch.ultimatefilemanager.settings.TwinWindowPreferenceManager.isDefaultStartup(this)
            switchTwinWindowStartup?.isChecked = twinWindowStartupEnabled
            updateTwinWindowStartupSubtitle(twinWindowStartupEnabled)

            cardTwinWindowStartup.setOnClickListener { toggleTwinWindowStartup() }
            switchTwinWindowStartup?.setOnCheckedChangeListener(null)
        }

        // Side-by-Side Video toggle
        val cardSideBySideVideo = findViewById<View>(R.id.cardSideBySideVideo)
        if (cardSideBySideVideo != null) {
            switchSideBySideVideo = findViewById(R.id.switchSideBySideVideo)
            txtSideBySideVideoSubtitle = findViewById(R.id.txtSideBySideVideoSubtitle)

            val sideBySideEnabled = SideBySideVideoPreferenceManager.isEnabled(this)
            switchSideBySideVideo?.isChecked = sideBySideEnabled
            updateSideBySideVideoSubtitle(sideBySideEnabled)

            cardSideBySideVideo.setOnClickListener { toggleSideBySideVideo() }
            switchSideBySideVideo?.setOnCheckedChangeListener(null)
        }

        // Side-by-Side Video Show Controls On Repeat toggle
        val cardSideBySideVideoShowControlsOnRepeat = findViewById<View>(R.id.cardSideBySideVideoShowControlsOnRepeat)
        if (cardSideBySideVideoShowControlsOnRepeat != null) {
            switchSideBySideVideoShowControlsOnRepeat = findViewById(R.id.switchSideBySideVideoShowControlsOnRepeat)
            txtSideBySideVideoShowControlsOnRepeatSubtitle = findViewById(R.id.txtSideBySideVideoShowControlsOnRepeatSubtitle)

            val showControlsOnRepeatEnabled = SideBySideVideoPreferenceManager.isShowControlsOnRepeat(this)
            switchSideBySideVideoShowControlsOnRepeat?.isChecked = showControlsOnRepeatEnabled
            updateSideBySideVideoShowControlsOnRepeatSubtitle(showControlsOnRepeatEnabled)

            cardSideBySideVideoShowControlsOnRepeat.setOnClickListener { toggleSideBySideVideoShowControlsOnRepeat() }
            switchSideBySideVideoShowControlsOnRepeat?.setOnCheckedChangeListener(null)
        }

        // Auto-play Next File toggle
        val cardAutoplayNext = findViewById<View>(R.id.cardAutoplayNext)
        if (cardAutoplayNext != null) {
            switchAutoplayNext = findViewById(R.id.switchAutoplayNext)
            txtAutoplayNextSubtitle = findViewById(R.id.txtAutoplayNextSubtitle)

            val autoplayEnabled = AutoplayPreferenceManager.isEnabled(this)
            switchAutoplayNext?.isChecked = autoplayEnabled
            updateAutoplayNextSubtitle(autoplayEnabled)

            cardAutoplayNext.setOnClickListener { toggleAutoplayNext() }
            switchAutoplayNext?.setOnCheckedChangeListener(null)
        }

        // Background Video Mode
        val cardBackgroundVideoMode = findViewById<View>(R.id.cardBackgroundVideoMode)
        if (cardBackgroundVideoMode != null) {
            switchBackgroundVideoMode = findViewById(R.id.switchBackgroundVideoMode)
            txtBackgroundVideoSubtitle = findViewById(R.id.txtBackgroundVideoSubtitle)
            val mode = PlayerPreferencesManager.getBackgroundVideoMode(this)
            switchBackgroundVideoMode?.isChecked = mode == BackgroundVideoMode.PIP
            updateBackgroundVideoSubtitle(mode)
            cardBackgroundVideoMode.setOnClickListener { toggleBackgroundVideoMode() }
            switchBackgroundVideoMode?.setOnCheckedChangeListener(null)
        }

        // Mini-Player toggle
        val cardMiniPlayer = findViewById<View>(R.id.cardMiniPlayer)
        if (cardMiniPlayer != null) {
            switchMiniPlayer = findViewById(R.id.switchMiniPlayer)
            txtMiniPlayerSubtitle = findViewById(R.id.txtMiniPlayerSubtitle)
            val mpEnabled = PlayerPreferencesManager.isMiniPlayerEnabled(this)
            switchMiniPlayer?.isChecked = mpEnabled
            updateMiniPlayerSubtitle(mpEnabled)
            cardMiniPlayer.setOnClickListener { toggleMiniPlayer() }
            switchMiniPlayer?.setOnCheckedChangeListener(null)
        }

        // Resume After Interruption toggle
        val cardResumeAfterInterruption = findViewById<View>(R.id.cardResumeAfterInterruption)
        if (cardResumeAfterInterruption != null) {
            switchResumeAfterInterruption = findViewById(R.id.switchResumeAfterInterruption)
            txtResumeAfterInterruptionSubtitle = findViewById(R.id.txtResumeAfterInterruptionSubtitle)
            val resumeEnabled = PlayerPreferencesManager.isResumeAfterInterruption(this)
            switchResumeAfterInterruption?.isChecked = resumeEnabled
            updateResumeAfterInterruptionSubtitle(resumeEnabled)
            cardResumeAfterInterruption.setOnClickListener { toggleResumeAfterInterruption() }
            switchResumeAfterInterruption?.setOnCheckedChangeListener(null)
        }

        // Player Gestures toggle (mobile only)
        val cardPlayerGestures = findViewById<View>(R.id.cardPlayerGestures)
        if (cardPlayerGestures != null) {
            switchPlayerGestures = findViewById(R.id.switchPlayerGestures)
            val gesturesEnabled = PlayerPreferencesManager.isGesturesEnabled(this)
            switchPlayerGestures?.isChecked = gesturesEnabled
            cardPlayerGestures.setOnClickListener { togglePlayerGestures() }
            switchPlayerGestures?.setOnCheckedChangeListener(null)
        }

        // Player Button Toasts toggle (mobile & TV)
        val cardPlayerButtonToasts = findViewById<View>(R.id.cardPlayerButtonToasts)
        if (cardPlayerButtonToasts != null) {
            switchPlayerButtonToasts = findViewById(R.id.switchPlayerButtonToasts)
            txtPlayerButtonToastsSubtitle = findViewById(R.id.txtPlayerButtonToastsSubtitle)
            val toastsEnabled = PlayerPreferencesManager.isButtonToastsEnabled(this)
            switchPlayerButtonToasts?.isChecked = toastsEnabled
            updatePlayerButtonToastsSubtitle(toastsEnabled)
            cardPlayerButtonToasts.setOnClickListener { togglePlayerButtonToasts() }
            switchPlayerButtonToasts?.setOnCheckedChangeListener(null)
        }

        // Skip Length (forward/back seek)
        val cardSkipLength = findViewById<View>(R.id.cardSkipLength)
        if (cardSkipLength != null) {
            txtSkipLengthSubtitle = findViewById(R.id.txtSkipLengthSubtitle)
            updateSkipLengthSubtitle()
            cardSkipLength.setOnClickListener { showSkipLengthDialog() }
        }

        // Subtitle Style row
        val cardSubtitleStyle = findViewById<View>(R.id.cardSubtitleStyle)
        if (cardSubtitleStyle != null) {
            txtSubtitleStyleSubtitle = findViewById(R.id.txtSubtitleStyleSubtitle)
            updateSubtitleStyleSubtitle()
            cardSubtitleStyle.setOnClickListener {
                SubtitleStyleDialog.show(supportFragmentManager, this) {
                    updateSubtitleStyleSubtitle()
                }
            }
        }

        // Dual-Engine & mpvRx Video Player settings rows
        val cardVideoEngine = findViewById<View>(R.id.cardVideoEngine)
        if (cardVideoEngine != null) {
            updateVideoEngineSubtitle()
            cardVideoEngine.setOnClickListener {
                val cur = PlayerPreferencesManager.getVideoEngineType(this)
                val next = when (cur) {
                    za.kilowatch.ultimatefilemanager.viewer.engine.VideoEngineType.AUTO ->
                        za.kilowatch.ultimatefilemanager.viewer.engine.VideoEngineType.STANDARD
                    za.kilowatch.ultimatefilemanager.viewer.engine.VideoEngineType.STANDARD ->
                        za.kilowatch.ultimatefilemanager.viewer.engine.VideoEngineType.MPV_PRO
                    za.kilowatch.ultimatefilemanager.viewer.engine.VideoEngineType.MPV_PRO ->
                        za.kilowatch.ultimatefilemanager.viewer.engine.VideoEngineType.AUTO
                }
                PlayerPreferencesManager.setVideoEngineType(this, next)
                updateVideoEngineSubtitle()
            }
        }
        val cardVideoDecoder = findViewById<View>(R.id.cardVideoDecoder)
        if (cardVideoDecoder != null) {
            updateVideoDecoderSubtitle()
            cardVideoDecoder.setOnClickListener {
                val list = za.kilowatch.ultimatefilemanager.viewer.engine.DecoderMode.entries
                val cur = PlayerPreferencesManager.getDecoderMode(this)
                val next = list[(cur.ordinal + 1) % list.size]
                PlayerPreferencesManager.setDecoderMode(this, next)
                updateVideoDecoderSubtitle()
            }
        }
        val cardResumeBehavior = findViewById<View>(R.id.cardResumeBehavior)
        if (cardResumeBehavior != null) {
            updateResumeBehaviorSubtitle()
            cardResumeBehavior.setOnClickListener {
                val list = za.kilowatch.ultimatefilemanager.viewer.engine.ResumeBehavior.entries
                val cur = PlayerPreferencesManager.getResumeBehavior(this)
                val next = list[(cur.ordinal + 1) % list.size]
                PlayerPreferencesManager.setResumeBehavior(this, next)
                updateResumeBehaviorSubtitle()
            }
        }
        findViewById<View>(R.id.cardPlaybackHistory)?.setOnClickListener {
            za.kilowatch.ultimatefilemanager.viewer.dialogs.PlaybackHistoryDialog().apply {
                onResumeEntry = { entry ->
                    val intent = Intent(this@SettingsActivity, za.kilowatch.ultimatefilemanager.viewer.UFMPlayerActivity::class.java).apply {
                        putExtra("initialPath", entry.path)
                        if (entry.shareId != null) {
                            putExtra("shareId", entry.shareId)
                            putExtra(
                                za.kilowatch.ultimatefilemanager.network.NetworkBrowserActivity.EXTRA_REMOTE_PATH,
                                entry.remotePath ?: entry.path
                            )
                        }
                    }
                    startActivity(intent)
                }
            }.show(supportFragmentManager, "SettingsPlaybackHistory")
        }
        findViewById<View>(R.id.cardCustomizePlayerControls)?.setOnClickListener {
            za.kilowatch.ultimatefilemanager.viewer.dialogs.PlayerLayoutCustomizerDialog().apply {
                initialProfile = if (isTv) za.kilowatch.ultimatefilemanager.viewer.tools.PlayerButtonConfig.PROFILE_TV
                else za.kilowatch.ultimatefilemanager.viewer.tools.PlayerButtonConfig.PROFILE_PORTRAIT
            }.show(supportFragmentManager, "SettingsLayoutCustomizer")
        }

        // Breadcrumbs toggle (mobile only)
        val cardBreadcrumbs = findViewById<View>(R.id.cardBreadcrumbs)
        if (cardBreadcrumbs != null) {
            switchBreadcrumbs = findViewById(R.id.switchBreadcrumbs)
            txtBreadcrumbsSubtitle = findViewById(R.id.txtBreadcrumbsSubtitle)

            val breadcrumbsEnabled = BreadcrumbsPreferenceManager.isEnabled(this)
            switchBreadcrumbs?.isChecked = breadcrumbsEnabled
            updateBreadcrumbsSubtitle(breadcrumbsEnabled)

            cardBreadcrumbs.setOnClickListener { toggleBreadcrumbs() }
            switchBreadcrumbs?.setOnCheckedChangeListener(null)
        }

        // Tap Icon to Edit Mode toggle (Mobile Only)
        val cardIconTapEditMode = findViewById<View>(R.id.cardIconTapEditMode)
        if (cardIconTapEditMode != null) {
            switchIconTapEditMode = findViewById(R.id.switchIconTapEditMode)
            txtIconTapEditModeSubtitle = findViewById(R.id.txtIconTapEditModeSubtitle)

            val iconTapEditModeEnabled = IconTapEditModePreferenceManager.isEnabled(this)
            switchIconTapEditMode?.isChecked = iconTapEditModeEnabled
            updateIconTapEditModeSubtitle(iconTapEditModeEnabled)

            cardIconTapEditMode.setOnClickListener { toggleIconTapEditMode() }
            switchIconTapEditMode?.setOnCheckedChangeListener(null)
        }

        // Selection Checkboxes toggle (Mobile Only)
        val cardSelectionCheckbox = findViewById<View>(R.id.cardSelectionCheckbox)
        if (cardSelectionCheckbox != null) {
            switchSelectionCheckbox = findViewById(R.id.switchSelectionCheckbox)
            txtSelectionCheckboxSubtitle = findViewById(R.id.txtSelectionCheckboxSubtitle)

            val selectionCheckboxEnabled = SelectionCheckboxPreferenceManager.isEnabled(this)
            switchSelectionCheckbox?.isChecked = selectionCheckboxEnabled
            updateSelectionCheckboxSubtitle(selectionCheckboxEnabled)

            cardSelectionCheckbox.setOnClickListener { toggleSelectionCheckbox() }
            switchSelectionCheckbox?.setOnCheckedChangeListener(null)
        }

        // Scrolling Text / File Name Display
        val cardScrollingText = findViewById<View>(R.id.cardScrollingText)
        switchScrollingText = findViewById(R.id.switchScrollingText)
        txtScrollingTextSubtitle = findViewById(R.id.txtScrollingTextSubtitle)

        updateFileNameDisplaySubtitle()
        cardScrollingText.setOnClickListener { showFileNameDisplayDialog() }
        if (isTv) {
            switchScrollingText?.visibility = View.GONE
        }

        // Left-handed FAB toggle (Mobile Only)
        val cardLeftHandedFab = findViewById<View>(R.id.cardLeftHandedFab)
        if (cardLeftHandedFab != null) {
            switchLeftHandedFab = findViewById(R.id.switchLeftHandedFab)
            txtLeftHandedFabSubtitle = findViewById(R.id.txtLeftHandedFabSubtitle)

            val leftHanded = LeftHandedFabPreferenceManager.isLeftHanded(this)
            switchLeftHandedFab?.isChecked = leftHanded
            updateLeftHandedFabSubtitle(leftHanded)

            cardLeftHandedFab.setOnClickListener { toggleLeftHandedFab() }
            switchLeftHandedFab?.setOnCheckedChangeListener(null)
        }

        // Quick Access section (Floating Bottom Bar & Edge Swipe Menu - Mobile Only)
        setupQuickAccessSection()

        // Grid Indicators toggle — ON = hide, OFF = show (default)
        val cardGridIndicators = findViewById<View>(R.id.cardGridIndicators)
        switchGridIndicators = findViewById(R.id.switchGridIndicators)
        txtGridIndicatorsSubtitle = findViewById(R.id.txtGridIndicatorsSubtitle)

        val gridIndicatorsHidden = GridIndicatorsPreferenceManager.isHidden(this)
        switchGridIndicators.isChecked = gridIndicatorsHidden
        updateGridIndicatorsSubtitle(gridIndicatorsHidden)

        cardGridIndicators.setOnClickListener { toggleGridIndicators() }
        switchGridIndicators.setOnCheckedChangeListener(null)

        // Grid Text Position row (TV)
        findViewById<View>(R.id.cardGridTextPosition)?.setOnClickListener { showGridTextPositionDialog() }
        updateGridTextPositionSubtitleTv()

        // Tip Jar Progress Popup toggle — ON = show, OFF = hide (default ON)
        val cardTipJarPopup = findViewById<View>(R.id.cardTipJarPopup)
        if (cardTipJarPopup != null) {
            switchTipJarPopup = findViewById(R.id.switchTipJarPopup)
            txtTipJarPopupSubtitle = findViewById(R.id.txtTipJarPopupSubtitle)

            val popupEnabled = za.kilowatch.ultimatefilemanager.billing.LoyaltyPrefs.isTipJarPopupEnabled(this)
            switchTipJarPopup.isChecked = popupEnabled
            updateTipJarPopupSubtitle(popupEnabled)

            cardTipJarPopup.setOnClickListener { toggleTipJarPopup() }
            switchTipJarPopup.setOnCheckedChangeListener(null)
        }

        // File Server System Tiles row (mobile-only)
        val cardFileServerTiles = findViewById<View>(R.id.cardFileServerTiles)
        cardFileServerTiles?.setOnClickListener {
            startActivity(Intent(this, FileServerTilesActivity::class.java))
        }

        // Video Thumbnail Time row
        val cardVideoThumbnailTime = findViewById<View>(R.id.cardVideoThumbnailTime)
        txtVideoThumbnailTimeSubtitle = findViewById(R.id.txtVideoThumbnailTimeSubtitle)
        updateVideoThumbnailTimeSubtitle()
        cardVideoThumbnailTime.setOnClickListener {
            startActivity(Intent(this, VideoThumbnailTimeActivity::class.java))
        }

        // Network Thumbnails row
        cardNetworkThumbnails = findViewById(R.id.cardNetworkThumbnails)
        cardNetworkThumbnails.setOnClickListener {
            startActivity(Intent(this, NetworkThumbnailSettingsActivity::class.java))
        }

        // Storage Indexer row
        val cardDbViewer = findViewById<View>(R.id.cardDbViewer)
        cardDbViewer.setOnClickListener {
            startActivity(Intent(this, StorageIndexerActivity::class.java))
        }

        // Duplicate Retention Strategy row
        val cardDuplicateRetention = findViewById<View>(R.id.cardDuplicateRetention)
        txtDuplicateRetentionSubtitle = findViewById(R.id.txtDuplicateRetentionSubtitle)
        updateDuplicateRetentionSubtitle()
        cardDuplicateRetention?.setOnClickListener {
            showDuplicateRetentionSettingsDialog()
        }

        // Manage Custom Drive Names row
        val cardStorageRename = findViewById<View>(R.id.cardStorageRename)
        cardStorageRename?.setOnClickListener {
            startActivity(Intent(this, za.kilowatch.ultimatefilemanager.settings.renamer.StorageRenameActivity::class.java))
        }

        // Manage Favorites row
        val cardFavorites = findViewById<View>(R.id.cardFavorites)
        cardFavorites.setOnClickListener {
            startActivity(Intent(this, ManageFavoritesActivity::class.java))
        }

        // Folder Sort Overrides row
        val cardFolderSort = findViewById<View>(R.id.cardFolderSort)
        cardFolderSort?.setOnClickListener {
            startActivity(Intent(this, FolderSortManagerActivity::class.java))
        }

        // Default Applications row
        val cardDefaultApps = findViewById<View>(R.id.cardDefaultApps)
        cardDefaultApps.setOnClickListener {
            startActivity(Intent(this, DefaultAppsActivity::class.java))
        }

        // Long Press Duration row
        val cardLongPressDuration = findViewById<View>(R.id.cardLongPressDuration)
        cardLongPressDuration.setOnClickListener {
            startActivity(Intent(this, LongPressDurationActivity::class.java))
        }

        // Controls Auto-Hide Duration row
        val cardControlsTimeout = findViewById<View>(R.id.cardControlsTimeout)
        cardControlsTimeout.setOnClickListener {
            startActivity(Intent(this, ControlsTimeoutActivity::class.java))
        }

        // Long Press Toolbar Icons row
        val cardToolbarIcons = findViewById<View>(R.id.cardToolbarIcons)
        cardToolbarIcons?.setOnClickListener {
            startActivity(Intent(this, ToolbarIconsActivity::class.java))
        }

        // Keyboard Shortcuts row (Mobile only)
        if (!isTv) {
            val cardKeyboardShortcuts = findViewById<View>(R.id.cardKeyboardShortcuts)
            cardKeyboardShortcuts?.setOnClickListener {
                startActivity(Intent(this, KeyboardShortcutsActivity::class.java))
            }
        }

        // APK / XAPK Extract row
        val cardApkExtract = findViewById<View>(R.id.cardApkExtract)
        txtApkExtractSubtitle = findViewById(R.id.txtApkExtractSubtitle)
        cardApkExtract.setOnClickListener {
            startActivity(Intent(this, ExtractApkSettingsActivity::class.java))
        }

        // Search Results Limit row
        val cardSearchResultsLimit = findViewById<View>(R.id.cardSearchResultsLimit)
        txtSearchResultsLimitSubtitle = findViewById(R.id.txtSearchResultsLimitSubtitle)
        updateSearchResultsLimitSubtitle()
        cardSearchResultsLimit?.setOnClickListener {
            showSearchResultsLimitDialog()
        }

        // SAF Picked File Action
        val cardSafFileAction = findViewById<View>(R.id.cardSafFileAction)
        txtSafFileActionSubtitle = findViewById(R.id.txtSafFileActionSubtitle)
        updateSafFileActionSubtitle()
        cardSafFileAction?.setOnClickListener {
            showSafFileActionDialog()
        }

        // SAF Copy Destination
        val cardSafCopyDestination = findViewById<View>(R.id.cardSafCopyDestination)
        txtSafCopyDestinationSubtitle = findViewById(R.id.txtSafCopyDestinationSubtitle)
        updateSafCopyDestinationSubtitle()
        cardSafCopyDestination?.setOnClickListener {
            showSafCopyDestinationDialog()
        }

        // TV focus highlight — automatically attached to every focusable Settings row
        // inside layoutSettingsList so no current or future row can miss yellow focus.
        if (isTv) {
            findViewById<android.widget.LinearLayout>(R.id.layoutSettingsList)?.let {
                attachTvSettingsRowFocus(it)
            }
        }

        // Icons row
        val cardIcons = findViewById<View>(R.id.cardIcons)
        cardIcons?.setOnClickListener {
            startActivity(Intent(this, IconCustomizationActivity::class.java))
        }

        // Main Menu View Mode row
        val cardMainMenuViewMode = findViewById<View>(R.id.cardMainMenuViewMode)
        cardMainMenuViewMode?.setOnClickListener {
            startActivity(Intent(this, MainMenuViewModeActivity::class.java))
        }

        // Default Start Screen row
        val cardDefaultStartScreen = findViewById<View>(R.id.cardDefaultStartScreen)
        cardDefaultStartScreen?.setOnClickListener {
            startActivity(Intent(this, StartScreenPreferenceActivity::class.java))
        }

        // Language Selection row
        val cardLanguage = findViewById<View>(R.id.cardLanguage)
        cardLanguage?.setOnClickListener {
            startActivity(Intent(this, LanguageActivity::class.java))
        }

        // Appearance / Theme row
        val cardAppearance = findViewById<View>(R.id.cardAppearance)
        cardAppearance?.setOnClickListener {
            startActivity(Intent(this, ThemeActivity::class.java))
        }

        // Folder Transitions row (Mobile Only - completely hidden on TV)
        val cardFolderTransitions = findViewById<View>(R.id.cardFolderTransitions)
        if (za.kilowatch.ultimatefilemanager.util.DeviceUtils.isTvDevice(this)) {
            cardFolderTransitions?.visibility = android.view.View.GONE
        } else {
            val switchFolderTransitions = findViewById<com.google.android.material.switchmaterial.SwitchMaterial?>(R.id.switchFolderTransitions)
            switchFolderTransitions?.isChecked = za.kilowatch.ultimatefilemanager.util.AnimationHelper.areFolderTransitionsEnabled(this)
            cardFolderTransitions?.setOnClickListener {
                val newState = !(switchFolderTransitions?.isChecked ?: true)
                switchFolderTransitions?.isChecked = newState
                za.kilowatch.ultimatefilemanager.util.AnimationHelper.setFolderTransitionsEnabled(this, newState)
            }
        }

        // Default Icon Colors row
        val cardDefaultIconColors = findViewById<View>(R.id.cardDefaultIconColors)
        cardDefaultIconColors?.setOnClickListener {
            if (DeviceUtils.isTvDevice(this)) {
                startActivity(Intent(this, DefaultIconColorTvActivity::class.java))
            } else {
                DefaultIconColorBottomSheet().show(supportFragmentManager, "DefaultIconColorBottomSheet")
            }
        }

        // Backup & Restore row
        val cardBackupRestore = findViewById<View>(R.id.cardBackupRestore)
        cardBackupRestore?.setOnClickListener {
            startActivity(Intent(this, BackupRestoreActivity::class.java))
        }

        // Auto Backup row
        val cardAutoBackup = findViewById<View>(R.id.cardAutoBackup)
        cardAutoBackup?.setOnClickListener {
            startActivity(Intent(this, AutoBackupActivity::class.java))
        }

        // Mobile Security & App Lock (Mobile only)
        setupSecuritySettings()

        // Initialize settings search view bindings
        cardSearchContainer = findViewById(R.id.cardSearchContainer)
        edtSettingsSearch = findViewById(R.id.edtSettingsSearch)
        btnSearchClear = findViewById(R.id.btnSearchClear)
        switchSettingsSearch = findViewById(R.id.switchSettingsSearch)
        txtSettingsSearchSubtitle = findViewById(R.id.txtSettingsSearchSubtitle)

        // Capture original visibilities of all settings views
        val layoutSettingsList = findViewById<android.widget.LinearLayout>(R.id.layoutSettingsList)
        if (layoutSettingsList != null) {
            fun captureVisibilities(view: View) {
                originalVisibilities[view] = view.visibility
                if (view is android.view.ViewGroup) {
                    for (i in 0 until view.childCount) {
                        captureVisibilities(view.getChildAt(i))
                    }
                }
            }
            captureVisibilities(layoutSettingsList)
        }

        // Setup search toggle card listener
        val cardSettingsSearch = findViewById<View>(R.id.cardSettingsSearch)
        cardSettingsSearch?.setOnClickListener {
            val sw = switchSettingsSearch ?: return@setOnClickListener
            val newValue = !sw.isChecked
            SettingsSearchPreferenceManager.setEnabled(this, newValue)
            updateSearchContainerVisibility(newValue)
        }

        // Setup text listener for search edit text
        edtSettingsSearch?.addTextChangedListener(object : android.text.TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {
                val query = s?.toString()?.trim() ?: ""
                btnSearchClear?.visibility = if (query.isNotEmpty()) View.VISIBLE else View.GONE
                filterSettings(query)
            }
            override fun afterTextChanged(s: android.text.Editable?) {}
        })

        // Setup clear search button listener
        btnSearchClear?.setOnClickListener {
            edtSettingsSearch?.text = null
        }

        // Focus listeners for TV search card highlighting (Clarification Q4:
        // highlight search container with bright yellow border/glow while keeping
        // the dark interior and crisp white input text/hint readable).
        if (isTv) {
            val colors          = TvFocusHelper.colors(this)
            val glassColor      = getColor(R.color.tv_glass_white_10)
            val restingBorder   = getColor(R.color.tv_glass_border)
            val primaryText     = getColor(R.color.tv_text_primary)
            val secondText      = getColor(R.color.tv_text_secondary)
            val imgSearchIcon   = findViewById<ImageView>(R.id.imgSearchIcon)
            val restingStrokePx = (2 * resources.displayMetrics.density).toInt()
            val focusedStrokePx = maxOf((3 * resources.displayMetrics.density).toInt(), colors.strokeWidthPx.toInt())

            val updateSearchFocus = {
                val editFocused = edtSettingsSearch?.hasFocus() == true
                val clearFocused = btnSearchClear?.hasFocus() == true
                val anyFocused = editFocused || clearFocused

                cardSearchContainer?.apply {
                    setCardBackgroundColor(glassColor)
                    strokeColor = if (anyFocused) colors.fill else restingBorder
                    strokeWidth = if (anyFocused) focusedStrokePx else restingStrokePx
                    TvFocusHelper.applyMarker(this, anyFocused)
                }
                edtSettingsSearch?.setTextColor(primaryText)
                edtSettingsSearch?.setHintTextColor(secondText)
                imgSearchIcon?.imageTintList = android.content.res.ColorStateList.valueOf(
                    if (editFocused) colors.fill else secondText
                )
                btnSearchClear?.imageTintList = android.content.res.ColorStateList.valueOf(
                    if (clearFocused) colors.onFill else primaryText
                )
            }
            edtSettingsSearch?.setOnFocusChangeListener { _, _ -> updateSearchFocus() }
            btnSearchClear?.setOnFocusChangeListener { _, _ -> updateSearchFocus() }
        }

        // Apply initial search container visibility from preference manager
        val isSearchEnabled = SettingsSearchPreferenceManager.isEnabled(this)
        updateSearchContainerVisibility(isSearchEnabled)

        applyListSize()
    }

    override fun onResume() {
        super.onResume()
        applyListSize()
        updateColorblindSubtitle()
        updateDownloadManagerSubtitle()
        updateFolderDeleteRulesSubtitle()
        // Refresh the font size subtitle
        val txtFontSizeSubtitle = findViewById<TextView?>(R.id.txtFontSizeSubtitle)
        txtFontSizeSubtitle?.text = when (FontSizeHelper.getSavedSize(this)) {
            FontSizeHelper.FONT_SMALL  -> getString(R.string.font_size_small)
            FontSizeHelper.FONT_LARGE  -> getString(R.string.font_size_large)
            else                       -> getString(R.string.font_size_normal)
        }

        // Refresh language subtitle
        val txtLanguageSubtitle = findViewById<TextView?>(R.id.txtLanguageSubtitle)
        txtLanguageSubtitle?.text = when (LocaleHelper.getSavedLocale(this)) {
            LocaleHelper.LOCALE_EN -> getString(R.string.language_english)
            LocaleHelper.LOCALE_DE -> getString(R.string.language_german)
            LocaleHelper.LOCALE_JA -> getString(R.string.language_japanese)
            LocaleHelper.LOCALE_AR -> getString(R.string.language_arabic)
            LocaleHelper.LOCALE_ES -> getString(R.string.language_spanish)
            LocaleHelper.LOCALE_FR -> getString(R.string.language_french)
            LocaleHelper.LOCALE_HI -> getString(R.string.language_hindi)
            LocaleHelper.LOCALE_ID -> getString(R.string.language_indonesian)
            LocaleHelper.LOCALE_KO -> getString(R.string.language_korean)
            LocaleHelper.LOCALE_PT -> getString(R.string.language_portuguese)
            LocaleHelper.LOCALE_RU -> getString(R.string.language_russian)
            LocaleHelper.LOCALE_TR -> getString(R.string.language_turkish)
            LocaleHelper.LOCALE_UK -> getString(R.string.language_ukrainian)
            LocaleHelper.LOCALE_IT -> getString(R.string.language_italian)
            LocaleHelper.LOCALE_NL -> getString(R.string.language_dutch)
            LocaleHelper.LOCALE_ZH -> getString(R.string.language_chinese)
            LocaleHelper.LOCALE_SV -> getString(R.string.language_swedish)
            LocaleHelper.LOCALE_PL -> getString(R.string.language_polish)
            else                   -> getString(R.string.language_system_default)
        }

        // Refresh analytics subtitle (in case something changed externally)
        if (::switchAnalytics.isInitialized) {
            val enabled = za.kilowatch.ultimatefilemanager.util.AnalyticsPrefs.isEnabled(this)
            switchAnalytics.isChecked = enabled
            updateAnalyticsSubtitle(enabled)
        }

        // Refresh crash & ANR reporting subtitle
        if (::switchCrashReport.isInitialized) {
            val enabled = za.kilowatch.ultimatefilemanager.support.CrashReportManager.isEnabled(this)
            switchCrashReport.isChecked = enabled
            updateCrashReportSubtitle(enabled)
        }

        // Refresh hidden files subtitle
        if (::switchHiddenFiles.isInitialized) {
            val enabled = za.kilowatch.ultimatefilemanager.settings.HiddenFilesManager.isShowHiddenFilesEnabled
            switchHiddenFiles.isChecked = enabled
            updateHiddenFilesSubtitle(enabled)
        }

        // Refresh index indicator badge toggle
        switchIndexIndicator?.let { sw ->
            val enabled = IndexIndicatorPreferenceManager.isEnabled(this)
            sw.isChecked = enabled
            updateIndexIndicatorSubtitle(enabled)
        }

        // Refresh All Files Access status (Mobile API 30+)
        syncAllFilesAccessStatus()

        // Refresh media thumbnails subtitle
        if (::txtMediaThumbnailsSubtitle.isInitialized) {
            val enabled = za.kilowatch.ultimatefilemanager.settings.ThumbnailPreferenceManager.isEnabled(this)
            updateThumbnailsSubtitle(enabled)
        }

        // Refresh video thumbnail time subtitle
        if (::txtVideoThumbnailTimeSubtitle.isInitialized) {
            updateVideoThumbnailTimeSubtitle()
        }

        // Refresh search results limit subtitle
        if (::txtSearchResultsLimitSubtitle.isInitialized) {
            updateSearchResultsLimitSubtitle()
        }

        updateSafFileActionSubtitle()

        // Refresh cache copying subtitle
        if (::switchCacheCopy.isInitialized) {
            val enabled = za.kilowatch.ultimatefilemanager.settings.CacheCopyPreferenceManager.isEnabled(this)
            switchCacheCopy.isChecked = enabled
            updateCacheCopySubtitle(enabled)
        }

        // Refresh quick transfer subtitle
        if (::switchQuickTransfer.isInitialized) {
            val enabled = za.kilowatch.ultimatefilemanager.settings.QuickTransferPreferenceManager.isEnabled(this)
            switchQuickTransfer.isChecked = enabled
            updateQuickTransferSubtitle(enabled)
        }

        // Refresh network open cache subtitle
        if (::switchNetworkOpenCache.isInitialized) {
            val enabled = za.kilowatch.ultimatefilemanager.settings.NetworkOpenCachePreferenceManager.isEnabled(this)
            switchNetworkOpenCache.isChecked = enabled
            updateNetworkOpenCacheSubtitle(enabled)
        }

        // Refresh network media process subtitle
        if (::switchNetworkMediaProcessCache.isInitialized) {
            val enabled = za.kilowatch.ultimatefilemanager.settings.NetworkMediaProcessPreferenceManager.isCopyBeforeProcessing(this)
            switchNetworkMediaProcessCache.isChecked = enabled
            updateNetworkMediaProcessCacheSubtitle(enabled)
        }
        updateLocalNetworkPermissionStatus()

        // Refresh TV background server subtitle
        switchTvBackgroundServer?.let { sw ->
            val enabled = za.kilowatch.ultimatefilemanager.settings.TvBackgroundServerPreferenceManager.isEnabled(this)
            sw.isChecked = enabled
            updateTvBackgroundServerSubtitle(enabled)
        }

        // Refresh Twin Window layout subtitle (mobile only)
        switchTwinWindowLayout?.let { sw ->
            val enabled = za.kilowatch.ultimatefilemanager.settings.TwinWindowPreferenceManager.isVerticalSplit(this)
            sw.isChecked = enabled
            updateTwinWindowLayoutSubtitle(enabled)
        }

        // Refresh Twin Window startup subtitle
        switchTwinWindowStartup?.let { sw ->
            val enabled = za.kilowatch.ultimatefilemanager.settings.TwinWindowPreferenceManager.isDefaultStartup(this)
            sw.isChecked = enabled
            updateTwinWindowStartupSubtitle(enabled)
        }

        // Refresh Side-by-Side Video subtitle
        switchSideBySideVideo?.let { sw ->
            val enabled = SideBySideVideoPreferenceManager.isEnabled(this)
            sw.isChecked = enabled
            updateSideBySideVideoSubtitle(enabled)
        }

        // Refresh Side-by-Side Video Show Controls On Repeat subtitle
        switchSideBySideVideoShowControlsOnRepeat?.let { sw ->
            val enabled = SideBySideVideoPreferenceManager.isShowControlsOnRepeat(this)
            sw.isChecked = enabled
            updateSideBySideVideoShowControlsOnRepeatSubtitle(enabled)
        }

        // Refresh Auto-play Next subtitle
        switchAutoplayNext?.let { sw ->
            val enabled = AutoplayPreferenceManager.isEnabled(this)
            sw.isChecked = enabled
            updateAutoplayNextSubtitle(enabled)
        }

        // Refresh Media Player settings
        txtBackgroundVideoSubtitle?.let {
            val mode = PlayerPreferencesManager.getBackgroundVideoMode(this)
            switchBackgroundVideoMode?.isChecked = mode == BackgroundVideoMode.PIP
            updateBackgroundVideoSubtitle(mode)
        }
        switchMiniPlayer?.let { sw ->
            val enabled = PlayerPreferencesManager.isMiniPlayerEnabled(this)
            sw.isChecked = enabled
            updateMiniPlayerSubtitle(enabled)
        }
        switchResumeAfterInterruption?.let { sw ->
            val enabled = PlayerPreferencesManager.isResumeAfterInterruption(this)
            sw.isChecked = enabled
            updateResumeAfterInterruptionSubtitle(enabled)
        }
        switchPlayerGestures?.let { sw ->
            sw.isChecked = PlayerPreferencesManager.isGesturesEnabled(this)
        }
        switchPlayerButtonToasts?.let { sw ->
            val enabled = PlayerPreferencesManager.isButtonToastsEnabled(this)
            sw.isChecked = enabled
            updatePlayerButtonToastsSubtitle(enabled)
        }
        updateSkipLengthSubtitle()
        updateSubtitleStyleSubtitle()
        updateVideoEngineSubtitle()
        updateVideoDecoderSubtitle()
        updateResumeBehaviorSubtitle()

        // Refresh Breadcrumbs subtitle
        switchBreadcrumbs?.let { sw ->
            val enabled = BreadcrumbsPreferenceManager.isEnabled(this)
            sw.isChecked = enabled
            updateBreadcrumbsSubtitle(enabled)
        }

        // Refresh Icon Tap Edit Mode subtitle
        switchIconTapEditMode?.let { sw ->
            val enabled = IconTapEditModePreferenceManager.isEnabled(this)
            sw.isChecked = enabled
            updateIconTapEditModeSubtitle(enabled)
        }

        // Refresh Selection Checkbox subtitle
        switchSelectionCheckbox?.let { sw ->
            val enabled = SelectionCheckboxPreferenceManager.isEnabled(this)
            sw.isChecked = enabled
            updateSelectionCheckboxSubtitle(enabled)
        }

        // Refresh Scrolling Text / File Name Display subtitle
        if (isTv) {
            switchScrollingText?.let { sw ->
                val enabled = ScrollingTextPreferenceManager.isEnabled(this)
                sw.isChecked = enabled
                updateScrollingTextSubtitle(enabled)
            }
        } else {
            updateFileNameDisplaySubtitle()
        }

        // Refresh Left-handed FAB subtitle
        switchLeftHandedFab?.let { sw ->
            val leftHanded = LeftHandedFabPreferenceManager.isLeftHanded(this)
            sw.isChecked = leftHanded
            updateLeftHandedFabSubtitle(leftHanded)
        }

        // Refresh Quick Access settings
        updateQuickAccessSettingsUi()

        // Refresh Grid Indicators subtitle
        if (::switchGridIndicators.isInitialized) {
            val hidden = GridIndicatorsPreferenceManager.isHidden(this)
            switchGridIndicators.isChecked = hidden
            updateGridIndicatorsSubtitle(hidden)
        }

        // Refresh Tip Jar Popup subtitle
        if (::switchTipJarPopup.isInitialized) {
            val enabled = za.kilowatch.ultimatefilemanager.billing.LoyaltyPrefs.isTipJarPopupEnabled(this)
            switchTipJarPopup.isChecked = enabled
            updateTipJarPopupSubtitle(enabled)
        }

        // Refresh Check for Updates (FOSS)
        if (za.kilowatch.ultimatefilemanager.BuildConfig.IS_FOSS && switchFossUpdateCheck != null) {
            val enabled = FossUpdatePreferenceManager.isAutoCheckEnabled(this)
            switchFossUpdateCheck?.isChecked = enabled
            updateFossUpdateSubtitle(enabled)
        }

        // Refresh Main Menu View Mode subtitle
        val txtMainMenuViewModeSubtitle = findViewById<TextView?>(R.id.txtMainMenuViewModeSubtitle)
        val mode = za.kilowatch.ultimatefilemanager.storage.MainMenuViewModeManager.loadViewMode(this)
        txtMainMenuViewModeSubtitle?.text = if (mode == za.kilowatch.ultimatefilemanager.storage.MainMenuViewModeManager.ViewMode.LIST) {
            getString(R.string.layout_list)
        } else {
            val cols = za.kilowatch.ultimatefilemanager.storage.MainMenuViewModeManager.loadColumnCount(this)
            getString(R.string.layout_grid) + " ($cols ${getString(R.string.column_count).lowercase()})"
        }

        // Refresh Default Start Screen subtitle
        val txtDefaultStartScreenSubtitle = findViewById<TextView?>(R.id.txtDefaultStartScreenSubtitle)
        val usesTwinWindowDefault = TwinWindowPreferenceManager.isDefaultStartup(this)
        val currentStartScreenId = DefaultStartScreenPreferenceManager.getStartScreenId(this)
        val subtitleText = if (usesTwinWindowDefault) {
            getString(R.string.start_screen_twin_window)
        } else {
            when {
                currentStartScreenId == DefaultStartScreenPreferenceManager.ID_LAST_OPENED -> getString(R.string.start_screen_last_opened)
                currentStartScreenId == DefaultStartScreenPreferenceManager.ID_TWIN_WINDOW -> getString(R.string.start_screen_twin_window)
                currentStartScreenId == DefaultStartScreenPreferenceManager.ID_FILE_SERVER -> getString(R.string.start_screen_file_server)
                currentStartScreenId.startsWith(DefaultStartScreenPreferenceManager.PREFIX_STORAGE) -> {
                    val storageId = currentStartScreenId.removePrefix(DefaultStartScreenPreferenceManager.PREFIX_STORAGE)
                    val connectedStorages = za.kilowatch.ultimatefilemanager.storage.StorageBrowserActivity.getConnectedStorages(this, localOnly = false)
                    val targetStorage = connectedStorages.find { it.id == storageId }
                    targetStorage?.label ?: getString(R.string.start_screen_storage_browser)
                }
                else -> getString(R.string.start_screen_storage_browser)
            }
        }
        txtDefaultStartScreenSubtitle?.text = subtitleText

        // Refresh Long Press Duration subtitle
        val txtLongPressDurationSubtitle = findViewById<TextView?>(R.id.txtLongPressDurationSubtitle)
        txtLongPressDurationSubtitle?.text = LongPressDurationManager.formatSaved(this)

        // Refresh Controls Auto-Hide Duration subtitle
        val txtControlsTimeoutSubtitle = findViewById<TextView?>(R.id.txtControlsTimeoutSubtitle)
        txtControlsTimeoutSubtitle?.text = ControlsTimeoutManager.formatSaved(this)

        // Refresh APK Extract subtitle
        if (::txtApkExtractSubtitle.isInitialized) {
            updateApkExtractSubtitle()
        }

        // Refresh Default Icon Colors subtitle
        val txtIconColors = findViewById<TextView?>(R.id.txtDefaultIconColorsSubtitle)
        txtIconColors?.let {
            val hasLight  = DefaultIconColorManager.getCustomColor(this, ThemeHelper.THEME_LIGHT) != null
            val hasDark   = DefaultIconColorManager.getCustomColor(this, ThemeHelper.THEME_DARK) != null
            val hasAmoled = DefaultIconColorManager.getCustomColor(this, ThemeHelper.THEME_AMOLED) != null
            it.text = if (hasLight || hasDark || hasAmoled) {
                getString(R.string.default_icon_color_custom_set)
            } else {
                getString(R.string.default_icon_color_uses_default)
            }
        }

        // Refresh settings search toggle and visibility
        updateSearchContainerVisibility(SettingsSearchPreferenceManager.isEnabled(this))

        // Apply custom icon overrides to settings cards
        applySettingsCardIcons()

        // Refresh Root Access toggle & status
        syncRootAccessStatus()

        // Refresh Mobile Security settings
        if (!isTv && layoutSectionSecurity != null) {
            val secManager = AppSecurityManager.getInstance(this)
            updateSecurityUi(secManager.isSecurityEnabled(), secManager.getSecurityMode())
        }
        updateEncryptionPasskeySubtitle()
        updateViewAppearanceUI()
    }

    private fun updateApkExtractSubtitle() {
        val enabled = ApkExtractPreferenceManager.isEnabled(this)
        txtApkExtractSubtitle.text = if (enabled) {
            val icon = if (ApkExtractPreferenceManager.isExtractIcon(this)) "icon" else ""
            val fieldCount = ApkExtractPreferenceManager.getSelectedFields(this).size
            val parts = mutableListOf<String>()
            if (icon.isNotEmpty()) parts.add(icon)
            if (fieldCount > 0) parts.add("$fieldCount fields")
            val detail = if (parts.isNotEmpty()) " (${parts.joinToString(" + ")})" else ""
            getString(R.string.settings_apk_extract_subtitle_on) + detail
        } else {
            getString(R.string.settings_apk_extract_subtitle_off)
        }
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putBoolean("font_handled", handledFontChange)
        outState.putBoolean("locale_handled", handledLocaleChange)
    }

    private fun toggleAnalytics() {
        val newValue = !switchAnalytics.isChecked
        switchAnalytics.isChecked = newValue
        za.kilowatch.ultimatefilemanager.util.AnalyticsPrefs.setEnabled(this, newValue)
        za.kilowatch.ultimatefilemanager.util.Analytics.setAnalyticsEnabled(this, newValue)
        updateAnalyticsSubtitle(newValue)
    }

    private fun toggleHiddenFiles() {
        val newValue = !switchHiddenFiles.isChecked
        switchHiddenFiles.isChecked = newValue
        za.kilowatch.ultimatefilemanager.settings.HiddenFilesManager.isShowHiddenFilesEnabled = newValue
        updateHiddenFilesSubtitle(newValue)
    }

    private fun toggleIndexIndicator() {
        val sw = switchIndexIndicator ?: return
        val newValue = !sw.isChecked
        sw.isChecked = newValue
        IndexIndicatorPreferenceManager.setEnabled(this, newValue)
        updateIndexIndicatorSubtitle(newValue)
    }

    private fun updateIndexIndicatorSubtitle(enabled: Boolean) {
        txtIndexIndicatorSubtitle?.text = getString(
            if (enabled) R.string.settings_index_indicator_subtitle_enabled
            else R.string.settings_index_indicator_subtitle_disabled
        )
    }

    private fun showFlatViewSettingsDialog() {
        val isTv = za.kilowatch.ultimatefilemanager.util.DeviceUtils.isTvDevice(this)
        val layoutRes = if (isTv) R.layout.dialog_flat_view_settings_tv else R.layout.dialog_flat_view_settings
        val dialogView = layoutInflater.inflate(layoutRes, null)

        val switchSystem = dialogView.findViewById<com.google.android.material.switchmaterial.SwitchMaterial>(R.id.switchSystemFolders)
        val switchExpanded = dialogView.findViewById<com.google.android.material.switchmaterial.SwitchMaterial>(R.id.switchDefaultExpanded)
        val cardSystem = dialogView.findViewById<View>(R.id.cardSystemFolders)
        val cardExpanded = dialogView.findViewById<View>(R.id.cardDefaultExpanded)
        val btnDone = dialogView.findViewById<View>(R.id.btnDone)
        val btnCancel = dialogView.findViewById<View>(R.id.btnCancel)

        var systemFolders = FlatViewPreferenceManager.isSystemFoldersIncluded(this)
        var defaultExpanded = FlatViewPreferenceManager.isDefaultExpanded(this)

        switchSystem?.isChecked = systemFolders
        switchExpanded?.isChecked = defaultExpanded

        cardSystem?.setOnClickListener {
            systemFolders = !systemFolders
            switchSystem?.isChecked = systemFolders
        }

        cardExpanded?.setOnClickListener {
            defaultExpanded = !defaultExpanded
            switchExpanded?.isChecked = defaultExpanded
        }

        val dialog = MaterialAlertDialogBuilder(this, R.style.UFM_Dialog)
            .setView(dialogView)
            .create()

        dialog.window?.setBackgroundDrawable(android.graphics.drawable.ColorDrawable(android.graphics.Color.TRANSPARENT))

        btnDone?.setOnClickListener {
            FlatViewPreferenceManager.setSystemFoldersIncluded(this, systemFolders)
            FlatViewPreferenceManager.setDefaultExpanded(this, defaultExpanded)
            dialog.dismiss()
        }

        btnCancel?.setOnClickListener {
            dialog.dismiss()
        }

        dialog.show()
    }

    private fun updateAnalyticsSubtitle(enabled: Boolean) {
        txtAnalyticsSubtitle.text = if (enabled) {
            getString(R.string.settings_analytics_subtitle_on)
        } else {
            getString(R.string.settings_analytics_subtitle_off)
        }
    }

    private fun toggleCrashReport() {
        val newValue = !switchCrashReport.isChecked
        switchCrashReport.isChecked = newValue
        za.kilowatch.ultimatefilemanager.support.CrashReportManager.setEnabled(this, newValue)
        updateCrashReportSubtitle(newValue)
    }

    private fun updateCrashReportSubtitle(enabled: Boolean) {
        txtCrashReportSubtitle.text = if (enabled) {
            getString(R.string.settings_crash_report_subtitle_on)
        } else {
            getString(R.string.settings_crash_report_subtitle_off)
        }
    }

    private fun toggleFossAutoCheck() {
        val currentlyEnabled = FossUpdatePreferenceManager.isAutoCheckEnabled(this)
        if (!currentlyEnabled) {
            showEnableFossUpdateDialog()
        } else {
            FossUpdatePreferenceManager.setAutoCheckEnabled(this, false)
            switchFossUpdateCheck?.isChecked = false
            updateFossUpdateSubtitle(false)
        }
    }

    private fun showEnableFossUpdateDialog() {
        val dialogView = LayoutInflater.from(this).inflate(
            if (isTv) R.layout.dialog_support_message_tv else R.layout.dialog_support_message,
            null
        )

        val dialog = com.google.android.material.dialog.MaterialAlertDialogBuilder(this, R.style.UFM_Dialog)
            .setView(dialogView)
            .setCancelable(true)
            .create()

        dialog.window?.setBackgroundDrawable(android.graphics.drawable.ColorDrawable(android.graphics.Color.TRANSPARENT))

        val imgIcon = dialogView.findViewById<ImageView>(R.id.imgDialogIcon)
        imgIcon?.setImageResource(R.drawable.ic_install)

        val txtTitle = dialogView.findViewById<TextView>(R.id.txtDialogTitle)
        txtTitle?.text = getString(R.string.settings_foss_update_enable_dialog_title)

        val txtMessage = dialogView.findViewById<TextView>(R.id.txtDialogMessage)
        txtMessage?.text = getString(R.string.settings_foss_update_enable_dialog_desc)

        val btnEnable = dialogView.findViewById<com.google.android.material.button.MaterialButton>(R.id.btnDialogPositive)
        btnEnable?.text = getString(R.string.settings_foss_update_enable_btn)
        btnEnable?.setOnClickListener {
            dialog.dismiss()
            FossUpdatePreferenceManager.setAutoCheckEnabled(this, true)
            switchFossUpdateCheck?.isChecked = true
            updateFossUpdateSubtitle(true)
            za.kilowatch.ultimatefilemanager.update.FossUpdateManager.checkManually(this)
        }

        val btnCancel = dialogView.findViewById<com.google.android.material.button.MaterialButton>(R.id.btnDialogNegative)
        btnCancel?.visibility = View.VISIBLE
        btnCancel?.text = getString(R.string.btn_cancel)
        btnCancel?.setOnClickListener {
            dialog.dismiss()
            switchFossUpdateCheck?.isChecked = false
            updateFossUpdateSubtitle(false)
        }

        dialog.setOnCancelListener {
            switchFossUpdateCheck?.isChecked = false
            updateFossUpdateSubtitle(false)
        }

        dialog.show()
    }

    private fun updateFossUpdateSubtitle(enabled: Boolean) {
        txtFossUpdateCheckSubtitle?.text = if (enabled) {
            getString(R.string.settings_foss_update_subtitle_on)
        } else {
            getString(R.string.settings_foss_update_subtitle_off)
        }
    }

    private fun syncAllFilesAccessStatus() {
        if (!isTv && android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.R) {
            val isGranted = android.os.Environment.isExternalStorageManager()
            switchAllFilesAccess?.isChecked = isGranted
            txtAllFilesAccessSubtitle?.text = if (isGranted) {
                getString(R.string.settings_all_files_access_enabled)
            } else {
                getString(R.string.settings_all_files_access_disabled)
            }
        }
    }

    private fun launchAllFilesAccessSettings() {
        if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.R) {
            try {
                val intent = Intent(
                    android.provider.Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION,
                    android.net.Uri.parse("package:$packageName")
                )
                startActivity(intent)
            } catch (_: Exception) {
                try {
                    val intent = Intent(android.provider.Settings.ACTION_APPLICATION_DETAILS_SETTINGS, android.net.Uri.parse("package:$packageName"))
                    startActivity(intent)
                } catch (_: Exception) {}
            }
        }
    }

    private fun syncRootAccessStatus() {
        if (!isTv) {
            val rootEnabled = RootPreferenceManager.isRootEnabled(this)
            switchRootAccess?.isChecked = rootEnabled
            updateRootAccessSubtitle(rootEnabled)
        }
    }

    private fun updateRootAccessSubtitle(enabled: Boolean) {
        val txt = txtRootAccessSubtitle ?: return
        switchRootAccess?.isEnabled = true
        cardRootAccess?.alpha = 1.0f
        txt.text = when {
            enabled -> getString(R.string.settings_root_access_enabled_subtitle)
            za.kilowatch.ultimatefilemanager.util.RootDetector.isRooted(this) -> getString(R.string.settings_root_access_desc)
            else -> getString(R.string.settings_root_access_try_hidden)
        }
    }

    private fun toggleRootAccess() {
        val current = switchRootAccess?.isChecked == true
        if (current) {
            // Toggling OFF
            RootPreferenceManager.setRootEnabled(this, false)
            switchRootAccess?.isChecked = false
            updateRootAccessSubtitle(false)
        } else {
            // Toggling ON -> Prompt confirmation dialog first (works for KernelSU/APatch/hidden Magisk too)
            showRootGrantConfirmationDialog()
        }
    }

    private fun showRootGrantConfirmationDialog() {
        val rootResult = za.kilowatch.ultimatefilemanager.util.RootDetector.detect(this)
        val managerName = rootResult.rootType.getLocalizedName(this)

        val dialogView = layoutInflater.inflate(R.layout.dialog_support_message, null)
        val dialog = MaterialAlertDialogBuilder(this, R.style.UFM_Dialog)
            .setView(dialogView)
            .setCancelable(true)
            .create()

        dialog.window?.setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))

        val imgIcon = dialogView.findViewById<ImageView>(R.id.imgDialogIcon)
        imgIcon?.setImageResource(R.drawable.ic_root_storage)
        imgIcon?.imageTintList = ColorStateList.valueOf(ColorblindPalette.statusSuccess(this))

        val txtTitle = dialogView.findViewById<TextView>(R.id.txtDialogTitle)
        txtTitle?.text = getString(R.string.root_grant_dialog_title)

        val txtMessage = dialogView.findViewById<TextView>(R.id.txtDialogMessage)
        txtMessage?.text = getString(R.string.root_grant_dialog_desc, managerName)

        val btnPositive = dialogView.findViewById<MaterialButton>(R.id.btnDialogPositive)
        btnPositive?.text = getString(R.string.root_grant_dialog_grant)
        btnPositive?.setOnClickListener {
            dialog.dismiss()
            requestRootPermission()
        }

        val btnNegative = dialogView.findViewById<MaterialButton>(R.id.btnDialogNegative)
        btnNegative?.setText(android.R.string.cancel)
        btnNegative?.visibility = View.VISIBLE
        btnNegative?.setOnClickListener {
            dialog.dismiss()
        }

        dialog.show()
    }

    private fun requestRootPermission() {
        Toast.makeText(this, R.string.root_requesting_title, Toast.LENGTH_SHORT).show()
        RootPreferenceManager.requestRootAccess(this) { granted, errorMsg ->
            RootPreferenceManager.setRootEnabled(applicationContext, granted)
            if (isFinishing || isDestroyed) return@requestRootAccess
            if (granted) {
                switchRootAccess?.isChecked = true
                updateRootAccessSubtitle(true)
                Toast.makeText(this, R.string.settings_root_access_enabled_subtitle, Toast.LENGTH_SHORT).show()
            } else {
                switchRootAccess?.isChecked = false
                updateRootAccessSubtitle(false)
                showRootDeniedDialog(errorMsg)
            }
        }
    }

    private fun showRootDeniedDialog(errorMsg: String?) {
        val dialogView = layoutInflater.inflate(R.layout.dialog_support_message, null)
        val dialog = MaterialAlertDialogBuilder(this, R.style.UFM_Dialog)
            .setView(dialogView)
            .setCancelable(true)
            .create()

        dialog.window?.setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))

        val imgIcon = dialogView.findViewById<ImageView>(R.id.imgDialogIcon)
        imgIcon?.setImageResource(R.drawable.ic_shield_alert)
        imgIcon?.imageTintList = ColorStateList.valueOf(ColorblindPalette.denied(this))

        val txtTitle = dialogView.findViewById<TextView>(R.id.txtDialogTitle)
        txtTitle?.text = getString(R.string.root_denied_title)

        val txtMessage = dialogView.findViewById<TextView>(R.id.txtDialogMessage)
        txtMessage?.text = if (!errorMsg.isNullOrBlank()) {
            getString(R.string.root_denied_details_format, getString(R.string.root_denied_desc), errorMsg)
        } else {
            getString(R.string.root_denied_desc)
        }

        val btnPositive = dialogView.findViewById<MaterialButton>(R.id.btnDialogPositive)
        btnPositive?.text = getString(R.string.btn_ok)
        btnPositive?.setOnClickListener { dialog.dismiss() }

        val btnNegative = dialogView.findViewById<MaterialButton>(R.id.btnDialogNegative)
        btnNegative?.visibility = View.VISIBLE
        btnNegative?.text = getString(R.string.root_copy_diagnostics)
        btnNegative?.setOnClickListener {
            val report = za.kilowatch.ultimatefilemanager.util.RootDetector.buildDiagnosticReport(this)
            val clipboard = getSystemService(android.content.Context.CLIPBOARD_SERVICE) as? android.content.ClipboardManager
            clipboard?.setPrimaryClip(android.content.ClipData.newPlainText(getString(R.string.root_details_title), report))
            Toast.makeText(this, R.string.root_diagnostics_copied, Toast.LENGTH_SHORT).show()
        }

        dialog.show()
    }

    private fun updateHiddenFilesSubtitle(enabled: Boolean) {
        txtHiddenFilesSubtitle.text = if (enabled) {
            getString(R.string.hidden_files_are_visible)
        } else {
            getString(R.string.hidden_files_are_not_visible)
        }
    }

    private fun toggleRecycleBin() {
        val newValue = !switchRecycleBin.isChecked
        switchRecycleBin.isChecked = newValue
        za.kilowatch.ultimatefilemanager.recycle.RecycleBinSettingsManager.setEnabled(this, newValue)
        updateRecycleBinSubtitle(newValue)
    }

    private fun updateRecycleBinSubtitle(enabled: Boolean) {
        txtRecycleBinSubtitle.text = if (enabled) {
            getString(R.string.recycle_bin_title)
        } else {
            getString(R.string.settings_recycle_bin_summary)
        }
    }

    private fun updateFolderDeleteRulesSubtitle() {
        val txt = findViewById<TextView?>(R.id.txtFolderDeleteRulesSubtitle) ?: return
        val count = za.kilowatch.ultimatefilemanager.recycle.FolderDeleteRulesManager.getRuleCount(this)
        txt.text = when (count) {
            0 -> getString(R.string.folder_delete_rules_subtitle_none)
            1 -> getString(R.string.folder_delete_rules_subtitle_one)
            else -> getString(R.string.folder_delete_rules_subtitle_many, count)
        }
    }

    private fun toggleTwinWindowLayout() {
        val sw = switchTwinWindowLayout ?: return
        val newValue = !sw.isChecked
        sw.isChecked = newValue
        za.kilowatch.ultimatefilemanager.settings.TwinWindowPreferenceManager.setVerticalSplit(this, newValue)
        updateTwinWindowLayoutSubtitle(newValue)
    }

    private fun updateThumbnailsSubtitle(enabled: Boolean) {
        txtMediaThumbnailsSubtitle.text = if (enabled) {
            getString(R.string.settings_media_thumbnails_subtitle_on)
        } else {
            getString(R.string.settings_media_thumbnails_subtitle_off)
        }
    }

    private fun updateVideoThumbnailTimeSubtitle() {
        val pct = za.kilowatch.ultimatefilemanager.settings.VideoThumbnailTimePreferenceManager.getPercent(this)
        txtVideoThumbnailTimeSubtitle.text = VideoThumbnailTimePreferenceManager.formatPercent(this, pct)
    }

    private fun updateSearchResultsLimitSubtitle() {
        if (::txtSearchResultsLimitSubtitle.isInitialized) {
            txtSearchResultsLimitSubtitle.text = SearchResultsLimitManager.getLimitSubtitle(this)
        }
    }

    private fun showSearchResultsLimitDialog() {
        val layoutRes = if (isTv) R.layout.dialog_search_results_limit_tv else R.layout.dialog_search_results_limit
        val dialogView = LayoutInflater.from(this).inflate(layoutRes, null)

        val currentLimit = SearchResultsLimitManager.getSearchLimit(this)

        val dialog = com.google.android.material.dialog.MaterialAlertDialogBuilder(this, R.style.UFM_Dialog)
            .setView(dialogView)
            .create()

        dialog.window?.setBackgroundDrawable(android.graphics.drawable.ColorDrawable(android.graphics.Color.TRANSPARENT))

        val options = listOf(
            Triple(R.id.btnLimit200, R.id.checkLimit200, SearchResultsLimitManager.LIMIT_200),
            Triple(R.id.btnLimit500, R.id.checkLimit500, SearchResultsLimitManager.LIMIT_500),
            Triple(R.id.btnLimit1000, R.id.checkLimit1000, SearchResultsLimitManager.LIMIT_1000),
            Triple(R.id.btnLimit2000, R.id.checkLimit2000, SearchResultsLimitManager.LIMIT_2000)
        )

        var defaultFocusView: View? = null

        options.forEach { (btnId, checkId, limit) ->
            val btn = dialogView.findViewById<View>(btnId)
            val check = dialogView.findViewById<ImageView>(checkId)
            val isSelected = currentLimit == limit
            check?.visibility = if (isSelected) View.VISIBLE else View.GONE
            if (isSelected) {
                defaultFocusView = btn
            }

            btn?.setOnClickListener {
                dialog.dismiss()
                SearchResultsLimitManager.setSearchLimit(this, limit)
                updateSearchResultsLimitSubtitle()
                android.widget.Toast.makeText(
                    this,
                    getString(R.string.settings_search_limit_toast, limit),
                    android.widget.Toast.LENGTH_SHORT
                ).show()
            }

            if (isTv && btn != null) {
                setupTvCardFocus(btn)
            }
        }

        dialogView.findViewById<View>(R.id.btnCancel)?.setOnClickListener {
            dialog.dismiss()
        }

        dialog.show()

        if (isTv) {
            (defaultFocusView ?: dialogView.findViewById(R.id.btnLimit500))?.requestFocus()
        }
    }

    private fun updateSafFileActionSubtitle() {
        val action = SafFileActionPreferenceManager.getAction(this)
        txtSafFileActionSubtitle?.setText(SafFileActionPreferenceManager.getSubtitleRes(action))
    }

    private fun updateSafCopyDestinationSubtitle() {
        txtSafCopyDestinationSubtitle?.text = SafFileActionPreferenceManager.getCopyDestinationDisplayName(this)
    }

    private fun showSafCopyDestinationDialog() {
        val layoutRes = if (isTv) R.layout.dialog_saf_destination_setting_tv else R.layout.dialog_saf_destination_setting
        val dialogView = LayoutInflater.from(this).inflate(layoutRes, null)

        val dialog = com.google.android.material.dialog.MaterialAlertDialogBuilder(this, R.style.UFM_Dialog)
            .setView(dialogView)
            .create()

        dialog.window?.setBackgroundDrawable(android.graphics.drawable.ColorDrawable(android.graphics.Color.TRANSPARENT))

        val txtCurrentPath = dialogView.findViewById<TextView>(R.id.txtCurrentDestinationPath)
        val txtDefaultPathInfo = dialogView.findViewById<TextView>(R.id.txtDefaultPathInfo)
        val cardSelectNew = dialogView.findViewById<View>(R.id.cardSelectNewFolder)
        val cardReset = dialogView.findViewById<View>(R.id.cardResetDefault)
        val btnCancel = dialogView.findViewById<View>(R.id.btnCancelDestination)

        val currentPath = SafFileActionPreferenceManager.getCopyDestinationPath(this)
        txtCurrentPath?.text = getString(R.string.saf_copy_destination_title, currentPath)
        txtDefaultPathInfo?.text = SafFileActionPreferenceManager.getDefaultCopyDestinationPath()

        cardSelectNew?.setOnClickListener {
            dialog.dismiss()
            val intent = Intent(this, za.kilowatch.ultimatefilemanager.storage.StorageBrowserActivity::class.java).apply {
                putExtra(za.kilowatch.ultimatefilemanager.storage.FileBrowserActivity.EXTRA_SAF_COPY_DEST_PICKER, true)
            }
            safCopyDestPickerLauncher.launch(intent)
        }

        cardReset?.setOnClickListener {
            dialog.dismiss()
            SafFileActionPreferenceManager.resetCopyDestinationPath(this)
            updateSafCopyDestinationSubtitle()
            android.widget.Toast.makeText(this, getString(R.string.settings_saf_copy_destination_reset_toast), android.widget.Toast.LENGTH_SHORT).show()
        }

        btnCancel?.setOnClickListener {
            dialog.dismiss()
        }

        if (isTv) {
            cardSelectNew?.let { setupTvCardFocus(it) }
            cardReset?.let { setupTvCardFocus(it) }
        }

        dialog.show()

        if (isTv) {
            cardSelectNew?.requestFocus()
        }
    }

    private fun showSafFileActionDialog() {
        val layoutRes = if (isTv) R.layout.dialog_saf_action_setting_tv else R.layout.dialog_saf_action_setting
        val dialogView = LayoutInflater.from(this).inflate(layoutRes, null)

        val currentAction = SafFileActionPreferenceManager.getAction(this)

        val dialog = MaterialAlertDialogBuilder(this, R.style.UFM_Dialog)
            .setView(dialogView)
            .create()

        dialog.window?.setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))

        val options = listOf(
            Triple(R.id.cardOptionAlwaysAsk, R.id.imgCheckAlwaysAsk, SafFileActionPreferenceManager.ACTION_ALWAYS_ASK),
            Triple(R.id.cardOptionOpenViewer, R.id.imgCheckOpenViewer, SafFileActionPreferenceManager.ACTION_OPEN_VIEWER),
            Triple(R.id.cardOptionCopyLocal, R.id.imgCheckCopyLocal, SafFileActionPreferenceManager.ACTION_COPY_LOCAL)
        )

        var defaultFocusView: View? = null

        options.forEach { (cardId, checkId, action) ->
            val card = dialogView.findViewById<View>(cardId)
            val check = dialogView.findViewById<ImageView>(checkId)
            val isSelected = currentAction == action
            check?.visibility = if (isSelected) View.VISIBLE else View.GONE
            if (isSelected) {
                defaultFocusView = card
            }

            card?.setOnClickListener {
                dialog.dismiss()
                SafFileActionPreferenceManager.setAction(this, action)
                updateSafFileActionSubtitle()
            }

            if (isTv && card != null) {
                setupTvCardFocus(card)
            }
        }

        dialogView.findViewById<View>(R.id.btnCancelSetting)?.setOnClickListener {
            dialog.dismiss()
        }

        dialog.show()

        if (isTv) {
            (defaultFocusView ?: dialogView.findViewById<View>(R.id.cardOptionAlwaysAsk))?.requestFocus()
        }
    }

    private fun toggleCacheCopy() {
        val newValue = !switchCacheCopy.isChecked
        switchCacheCopy.isChecked = newValue
        za.kilowatch.ultimatefilemanager.settings.CacheCopyPreferenceManager.setEnabled(this, newValue)
        updateCacheCopySubtitle(newValue)
    }

    private fun updateCacheCopySubtitle(enabled: Boolean) {
        txtCacheCopySubtitle.text = if (enabled) {
            getString(R.string.settings_cache_copy_subtitle_on)
        } else {
            getString(R.string.settings_cache_copy_subtitle_off)
        }
    }

    private fun toggleQuickTransfer() {
        val newValue = !switchQuickTransfer.isChecked
        switchQuickTransfer.isChecked = newValue
        za.kilowatch.ultimatefilemanager.settings.QuickTransferPreferenceManager.setEnabled(this, newValue)
        updateQuickTransferSubtitle(newValue)
    }

    private fun updateQuickTransferSubtitle(enabled: Boolean) {
        txtQuickTransferSubtitle.text = if (enabled) {
            getString(R.string.settings_quick_transfer_subtitle_on)
        } else {
            getString(R.string.settings_quick_transfer_subtitle_off)
        }
    }

    private fun updateDownloadManagerSubtitle() {
        val policy = za.kilowatch.ultimatefilemanager.download.DownloadPreferencesManager.getNetworkPolicy(this)
        val textRes = when (policy) {
            za.kilowatch.ultimatefilemanager.download.DownloadPreferencesManager.NetworkPolicy.WIFI_ONLY ->
                R.string.download_pref_network_policy_wifi_only
            za.kilowatch.ultimatefilemanager.download.DownloadPreferencesManager.NetworkPolicy.ALL_NETWORKS ->
                R.string.download_pref_network_policy_all
        }
        txtDownloadManagerSubtitle?.setText(textRes)
    }

    private fun showDownloadManagerPolicyDialog() {
        val layoutRes = if (isTv) R.layout.dialog_download_network_policy_tv else R.layout.dialog_download_network_policy
        val dialogView = LayoutInflater.from(this).inflate(layoutRes, null)
        val currentPolicy = za.kilowatch.ultimatefilemanager.download.DownloadPreferencesManager.getNetworkPolicy(this)

        val dialog = com.google.android.material.dialog.MaterialAlertDialogBuilder(this, R.style.UFM_Dialog)
            .setView(dialogView)
            .create()

        dialog.window?.setBackgroundDrawable(android.graphics.drawable.ColorDrawable(android.graphics.Color.TRANSPARENT))

        val checkWifi = dialogView.findViewById<ImageView>(R.id.checkPolicyWifi)
        val checkAll = dialogView.findViewById<ImageView>(R.id.checkPolicyAll)

        checkWifi?.visibility = if (currentPolicy == za.kilowatch.ultimatefilemanager.download.DownloadPreferencesManager.NetworkPolicy.WIFI_ONLY) View.VISIBLE else View.GONE
        checkAll?.visibility = if (currentPolicy == za.kilowatch.ultimatefilemanager.download.DownloadPreferencesManager.NetworkPolicy.ALL_NETWORKS) View.VISIBLE else View.GONE

        dialogView.findViewById<View>(R.id.cardPolicyWifi)?.setOnClickListener {
            za.kilowatch.ultimatefilemanager.download.DownloadPreferencesManager.setNetworkPolicy(
                this,
                za.kilowatch.ultimatefilemanager.download.DownloadPreferencesManager.NetworkPolicy.WIFI_ONLY
            )
            updateDownloadManagerSubtitle()
            dialog.dismiss()
        }

        dialogView.findViewById<View>(R.id.cardPolicyAll)?.setOnClickListener {
            za.kilowatch.ultimatefilemanager.download.DownloadPreferencesManager.setNetworkPolicy(
                this,
                za.kilowatch.ultimatefilemanager.download.DownloadPreferencesManager.NetworkPolicy.ALL_NETWORKS
            )
            updateDownloadManagerSubtitle()
            dialog.dismiss()
        }

        dialogView.findViewById<View>(R.id.cardReviewLegal)?.setOnClickListener {
            dialog.dismiss()
            za.kilowatch.ultimatefilemanager.download.DownloadLegalGateHelper.showLegalNoticeDialog(this)
        }

        dialogView.findViewById<View>(R.id.btnCancelPolicy)?.setOnClickListener {
            dialog.dismiss()
        }

        dialog.show()
    }

    private fun toggleNetworkOpenCache() {
        val newValue = !switchNetworkOpenCache.isChecked
        switchNetworkOpenCache.isChecked = newValue
        za.kilowatch.ultimatefilemanager.settings.NetworkOpenCachePreferenceManager.setEnabled(this, newValue)
        updateNetworkOpenCacheSubtitle(newValue)
    }

    private fun updateNetworkOpenCacheSubtitle(enabled: Boolean) {
        txtNetworkOpenCacheSubtitle.text = if (enabled) {
            getString(R.string.settings_network_open_cache_subtitle_on)
        } else {
            getString(R.string.settings_network_open_cache_subtitle_off)
        }
    }

    private fun toggleNetworkMediaProcessCache() {
        val newValue = !switchNetworkMediaProcessCache.isChecked
        switchNetworkMediaProcessCache.isChecked = newValue
        za.kilowatch.ultimatefilemanager.settings.NetworkMediaProcessPreferenceManager.setCopyBeforeProcessing(this, newValue)
        updateNetworkMediaProcessCacheSubtitle(newValue)
    }

    private fun updateNetworkMediaProcessCacheSubtitle(copyToLocal: Boolean) {
        txtNetworkMediaProcessCacheSubtitle.text = if (copyToLocal) {
            getString(R.string.settings_network_media_process_subtitle_on)
        } else {
            getString(R.string.settings_network_media_process_subtitle_off)
        }
    }

    private fun updateLocalNetworkPermissionStatus() {
        val isEnforced = LocalNetworkPermissionManager.isEnforced()
        if (!isEnforced) {
            txtLocalNetworkPermissionSubtitle?.setText(R.string.settings_local_network_status_granted)
            btnLocalNetworkPermissionAction?.visibility = View.GONE
            return
        }
        val hasPerm = LocalNetworkPermissionManager.hasPermission(this)
        if (hasPerm) {
            txtLocalNetworkPermissionSubtitle?.setText(R.string.settings_local_network_status_granted)
            txtLocalNetworkPermissionSubtitle?.setTextColor(getColor(R.color.ufm_granted))
            btnLocalNetworkPermissionAction?.setText(R.string.settings_local_network_btn_manage)
            btnLocalNetworkPermissionAction?.visibility = View.VISIBLE
        } else {
            txtLocalNetworkPermissionSubtitle?.setText(R.string.settings_local_network_status_denied)
            txtLocalNetworkPermissionSubtitle?.setTextColor(getColor(R.color.vpn_warning_amber))
            btnLocalNetworkPermissionAction?.setText(R.string.local_network_banner_grant)
            btnLocalNetworkPermissionAction?.visibility = View.VISIBLE
        }
    }

    private fun updateNetworkTransferThreadsSubtitle(threads: Int) {
        txtNetworkTransferThreadsSubtitle.text = if (threads == 1) {
            getString(R.string.settings_network_transfer_threads_single)
        } else {
            getString(R.string.settings_network_transfer_threads_subtitle, threads)
        }
    }

    private fun showNetworkTransferThreadsDialog() {
        val layoutRes = if (isTv) R.layout.dialog_network_transfer_threads_tv else R.layout.dialog_network_transfer_threads
        val dialogView = LayoutInflater.from(this).inflate(layoutRes, null)

        val currentThreads = NetworkTransferPreferenceManager.getThreadCount(this)

        val dialog = com.google.android.material.dialog.MaterialAlertDialogBuilder(this, R.style.UFM_Dialog)
            .setView(dialogView)
            .create()

        dialog.window?.setBackgroundDrawable(android.graphics.drawable.ColorDrawable(android.graphics.Color.TRANSPARENT))

        val options = listOf(
            Triple(R.id.btnThreads1, R.id.checkThreads1, 1),
            Triple(R.id.btnThreads2, R.id.checkThreads2, 2),
            Triple(R.id.btnThreads4, R.id.checkThreads4, 4),
            Triple(R.id.btnThreads6, R.id.checkThreads6, 6),
            Triple(R.id.btnThreads8, R.id.checkThreads8, 8)
        )

        var defaultFocusView: View? = null

        options.forEach { (btnId, checkId, threads) ->
            val btn = dialogView.findViewById<View>(btnId)
            val check = dialogView.findViewById<ImageView>(checkId)
            val isSelected = currentThreads == threads
            check?.visibility = if (isSelected) View.VISIBLE else View.GONE
            if (isSelected) {
                defaultFocusView = btn
            }

            btn?.setOnClickListener {
                dialog.dismiss()
                NetworkTransferPreferenceManager.setThreadCount(this, threads)
                updateNetworkTransferThreadsSubtitle(threads)
                android.widget.Toast.makeText(
                    this,
                    getString(R.string.settings_network_transfer_threads_toast, threads),
                    android.widget.Toast.LENGTH_SHORT
                ).show()
            }

            if (isTv && btn != null) {
                setupTvCardFocus(btn)
            }
        }

        dialogView.findViewById<View>(R.id.btnCancel)?.setOnClickListener {
            dialog.dismiss()
        }

        dialog.show()

        if (isTv) {
            (defaultFocusView ?: dialogView.findViewById(R.id.btnThreads4))?.requestFocus()
        }
    }

    private fun updateDuplicateRetentionSubtitle() {
        val mode = za.kilowatch.ultimatefilemanager.storage.DuplicateRetentionManager.getPreferenceMode(this)
        val subtitleRes = when (mode) {
            za.kilowatch.ultimatefilemanager.storage.DuplicateRetentionManager.MODE_OLDEST -> R.string.settings_duplicate_retention_summary_oldest
            za.kilowatch.ultimatefilemanager.storage.DuplicateRetentionManager.MODE_NEWEST -> R.string.settings_duplicate_retention_summary_newest
            za.kilowatch.ultimatefilemanager.storage.DuplicateRetentionManager.MODE_MOST_COMPLETE -> R.string.settings_duplicate_retention_summary_most_complete
            else -> R.string.settings_duplicate_retention_summary_ask
        }
        txtDuplicateRetentionSubtitle?.setText(subtitleRes)
    }

    private fun showDuplicateRetentionSettingsDialog() {
        val layoutRes = if (isTv) R.layout.dialog_duplicate_retention_settings_tv else R.layout.dialog_duplicate_retention_settings
        val dialogView = LayoutInflater.from(this).inflate(layoutRes, null)

        val currentMode = za.kilowatch.ultimatefilemanager.storage.DuplicateRetentionManager.getPreferenceMode(this)

        val dialog = com.google.android.material.dialog.MaterialAlertDialogBuilder(this, R.style.UFM_Dialog)
            .setView(dialogView)
            .create()

        dialog.window?.setBackgroundDrawable(android.graphics.drawable.ColorDrawable(android.graphics.Color.TRANSPARENT))

        val options = listOf(
            Triple(R.id.btnRetentionOldest, R.id.checkRetentionOldest, za.kilowatch.ultimatefilemanager.storage.DuplicateRetentionManager.MODE_OLDEST),
            Triple(R.id.btnRetentionNewest, R.id.checkRetentionNewest, za.kilowatch.ultimatefilemanager.storage.DuplicateRetentionManager.MODE_NEWEST),
            Triple(R.id.btnRetentionAsk, R.id.checkRetentionAsk, za.kilowatch.ultimatefilemanager.storage.DuplicateRetentionManager.MODE_ASK)
        )

        var defaultFocusView: View? = null

        options.forEach { (btnId, checkId, mode) ->
            val btn = dialogView.findViewById<View>(btnId)
            val check = dialogView.findViewById<ImageView>(checkId)
            val isSelected = currentMode == mode
            check?.visibility = if (isSelected) View.VISIBLE else View.GONE
            if (isSelected) {
                defaultFocusView = btn
            }

            btn?.setOnClickListener {
                dialog.dismiss()
                za.kilowatch.ultimatefilemanager.storage.DuplicateRetentionManager.setPreferenceMode(this, mode)
                updateDuplicateRetentionSubtitle()
                val label = when (mode) {
                    za.kilowatch.ultimatefilemanager.storage.DuplicateRetentionManager.MODE_OLDEST -> getString(R.string.settings_duplicate_retention_summary_oldest)
                    za.kilowatch.ultimatefilemanager.storage.DuplicateRetentionManager.MODE_NEWEST -> getString(R.string.settings_duplicate_retention_summary_newest)
                    za.kilowatch.ultimatefilemanager.storage.DuplicateRetentionManager.MODE_MOST_COMPLETE -> getString(R.string.settings_duplicate_retention_summary_most_complete)
                    else -> getString(R.string.settings_duplicate_retention_summary_ask)
                }
                android.widget.Toast.makeText(
                    this,
                    getString(R.string.settings_duplicate_retention_toast, label),
                    android.widget.Toast.LENGTH_SHORT
                ).show()
            }

            if (isTv && btn != null) {
                setupTvCardFocus(btn)
            }
        }

        dialogView.findViewById<View>(R.id.btnCancel)?.setOnClickListener {
            dialog.dismiss()
        }

        dialog.show()

        if (isTv) {
            (defaultFocusView ?: dialogView.findViewById(R.id.btnRetentionOldest))?.requestFocus()
        }
    }

    private fun setupQuickAccessSection() {
        val layoutSectionQuickAccess = findViewById<View>(R.id.layoutSectionQuickAccess)
        if (isTv) {
            layoutSectionQuickAccess?.visibility = View.GONE
            return
        }
        val cardQuickAccessStyle = findViewById<View>(R.id.cardQuickAccessStyle) ?: return
        layoutSectionQuickAccess?.visibility = View.VISIBLE

        txtQuickAccessStyleSubtitle = findViewById(R.id.txtQuickAccessStyleSubtitle)
        cardQuickAccessEdge = findViewById(R.id.cardQuickAccessEdge)
        txtQuickAccessEdgeSubtitle = findViewById(R.id.txtQuickAccessEdgeSubtitle)
        cardQuickAccessEdgeHandle = findViewById(R.id.cardQuickAccessEdgeHandle)
        switchQuickAccessEdgeHandle = findViewById(R.id.switchQuickAccessEdgeHandle)
        cardQuickAccessHideTiles = findViewById(R.id.cardQuickAccessHideTiles)
        switchQuickAccessHideTiles = findViewById(R.id.switchQuickAccessHideTiles)
        cardFloatingBarManage = findViewById(R.id.cardFloatingBarManage)
        dividerQuickAccessManage = findViewById(R.id.dividerQuickAccessManage)

        cardQuickAccessStyle.setOnClickListener {
            showQuickAccessStyleDialog()
        }

        cardQuickAccessEdge?.setOnClickListener {
            showQuickAccessEdgeDialog()
        }

        cardQuickAccessEdgeHandle?.setOnClickListener {
            switchQuickAccessEdgeHandle?.let { it.isChecked = !it.isChecked }
        }
        switchQuickAccessEdgeHandle?.setOnCheckedChangeListener { _, isChecked ->
            QuickAccessManager.setEdgeHandleEnabled(this, isChecked)
        }

        cardQuickAccessHideTiles?.setOnClickListener {
            switchQuickAccessHideTiles?.let { it.isChecked = !it.isChecked }
        }
        switchQuickAccessHideTiles?.setOnCheckedChangeListener { _, isChecked ->
            QuickAccessManager.setHideMainTilesEnabled(this, isChecked)
        }

        cardFloatingBarManage?.setOnClickListener {
            startActivity(Intent(this, FloatingBarManageActivity::class.java))
        }

        val swShowAdd = findViewById<SwitchMaterial>(R.id.switchQuickAccessShowAdd)
        findViewById<View>(R.id.cardQuickAccessShowAdd)?.setOnClickListener {
            swShowAdd?.let { it.isChecked = !it.isChecked }
        }
        swShowAdd?.setOnCheckedChangeListener { _, isChecked ->
            QuickAccessManager.setShowAddButton(this, isChecked)
        }

        val swEffects = findViewById<SwitchMaterial>(R.id.switchQuickAccessEffects)
        findViewById<View>(R.id.cardQuickAccessEffects)?.setOnClickListener {
            swEffects?.let { it.isChecked = !it.isChecked }
        }
        swEffects?.setOnCheckedChangeListener { _, isChecked ->
            QuickAccessManager.setEffectsEnabled(this, isChecked)
        }

        val swAutoHide = findViewById<SwitchMaterial>(R.id.switchQuickAccessAutoHide)
        findViewById<View>(R.id.cardQuickAccessAutoHide)?.setOnClickListener {
            swAutoHide?.let { it.isChecked = !it.isChecked }
        }
        swAutoHide?.setOnCheckedChangeListener { _, isChecked ->
            QuickAccessManager.setAutoHideOnScroll(this, isChecked)
        }

        updateQuickAccessSettingsUi()
    }

    private fun showQuickAccessStyleDialog() {
        val dialogView = LayoutInflater.from(this).inflate(R.layout.dialog_quick_access_mode, null)
        val currentMode = QuickAccessManager.getMode(this)

        val dialog = MaterialAlertDialogBuilder(this, R.style.UFM_Dialog)
            .setView(dialogView)
            .create()

        dialog.window?.setBackgroundDrawable(android.graphics.drawable.ColorDrawable(android.graphics.Color.TRANSPARENT))

        val options = listOf(
            Triple(R.id.btnModeDisabled, R.id.checkModeDisabled, QuickAccessManager.MODE_DISABLED),
            Triple(R.id.btnModeBottomBar, R.id.checkModeBottomBar, QuickAccessManager.MODE_BOTTOM_BAR),
            Triple(R.id.btnModeEdgeMenu, R.id.checkModeEdgeMenu, QuickAccessManager.MODE_EDGE_MENU)
        )

        options.forEach { (btnId, checkId, mode) ->
            val btn = dialogView.findViewById<View>(btnId)
            val check = dialogView.findViewById<ImageView>(checkId)
            val isSelected = currentMode == mode
            check?.visibility = if (isSelected) View.VISIBLE else View.GONE

            btn?.setOnClickListener {
                dialog.dismiss()
                QuickAccessManager.setMode(this, mode)
                updateQuickAccessSettingsUi()
            }
        }

        dialogView.findViewById<View>(R.id.btnCancel)?.setOnClickListener {
            dialog.dismiss()
        }

        dialog.show()
    }

    private fun showQuickAccessEdgeDialog() {
        val dialogView = LayoutInflater.from(this).inflate(R.layout.dialog_quick_access_edge, null)
        val currentEdge = QuickAccessManager.getEdgePosition(this)

        val dialog = MaterialAlertDialogBuilder(this, R.style.UFM_Dialog)
            .setView(dialogView)
            .create()

        dialog.window?.setBackgroundDrawable(android.graphics.drawable.ColorDrawable(android.graphics.Color.TRANSPARENT))

        val options = listOf(
            Triple(R.id.btnEdgeLeft, R.id.checkEdgeLeft, QuickAccessManager.EDGE_LEFT),
            Triple(R.id.btnEdgeRight, R.id.checkEdgeRight, QuickAccessManager.EDGE_RIGHT)
        )

        options.forEach { (btnId, checkId, edge) ->
            val btn = dialogView.findViewById<View>(btnId)
            val check = dialogView.findViewById<ImageView>(checkId)
            val isSelected = currentEdge == edge
            check?.visibility = if (isSelected) View.VISIBLE else View.GONE

            btn?.setOnClickListener {
                dialog.dismiss()
                QuickAccessManager.setEdgePosition(this, edge)
                updateQuickAccessSettingsUi()
            }
        }

        dialogView.findViewById<View>(R.id.btnCancel)?.setOnClickListener {
            dialog.dismiss()
        }

        dialog.show()
    }

    private fun updateQuickAccessSettingsUi() {
        if (isTv) return
        val mode = QuickAccessManager.getMode(this)
        val isEdgeMenu = mode == QuickAccessManager.MODE_EDGE_MENU
        val isEnabled = mode != QuickAccessManager.MODE_DISABLED

        txtQuickAccessStyleSubtitle?.text = when (mode) {
            QuickAccessManager.MODE_BOTTOM_BAR -> getString(R.string.quick_access_mode_bottom_bar)
            QuickAccessManager.MODE_EDGE_MENU -> getString(R.string.quick_access_mode_edge_menu)
            else -> getString(R.string.quick_access_mode_disabled)
        }

        val edge = QuickAccessManager.getEdgePosition(this)
        txtQuickAccessEdgeSubtitle?.text = if (edge == QuickAccessManager.EDGE_LEFT) {
            getString(R.string.quick_access_edge_left)
        } else {
            getString(R.string.quick_access_edge_right)
        }

        cardQuickAccessEdge?.visibility = if (isEdgeMenu) View.VISIBLE else View.GONE
        findViewById<View>(R.id.dividerQuickAccessEdge)?.visibility = if (isEdgeMenu) View.VISIBLE else View.GONE

        cardQuickAccessEdgeHandle?.visibility = if (isEdgeMenu) View.VISIBLE else View.GONE
        findViewById<View>(R.id.dividerQuickAccessEdgeHandle)?.visibility = if (isEdgeMenu) View.VISIBLE else View.GONE

        cardQuickAccessHideTiles?.visibility = if (isEdgeMenu) View.VISIBLE else View.GONE
        findViewById<View>(R.id.dividerQuickAccessHideTiles)?.visibility = if (isEdgeMenu) View.VISIBLE else View.GONE

        switchQuickAccessEdgeHandle?.isChecked = QuickAccessManager.isEdgeHandleEnabled(this)
        switchQuickAccessHideTiles?.isChecked = QuickAccessManager.isHideMainTilesEnabled(this)

        val isBottomBar = mode == QuickAccessManager.MODE_BOTTOM_BAR
        val showAddVis = if (isBottomBar) View.VISIBLE else View.GONE
        findViewById<View>(R.id.cardQuickAccessShowAdd)?.visibility = showAddVis
        findViewById<View>(R.id.dividerQuickAccessShowAdd)?.visibility = showAddVis

        // Bar Effects & Animations and Auto-hide on Scroll also apply to the Edit Mode Action Bar,
        // so both remain accessible in every Quick Access mode.
        findViewById<View>(R.id.cardQuickAccessEffects)?.visibility = View.VISIBLE
        findViewById<View>(R.id.dividerQuickAccessEffects)?.visibility = View.VISIBLE
        findViewById<View>(R.id.cardQuickAccessAutoHide)?.visibility = View.VISIBLE
        findViewById<View>(R.id.dividerQuickAccessAutoHide)?.visibility = View.VISIBLE

        findViewById<SwitchMaterial>(R.id.switchQuickAccessShowAdd)?.isChecked = QuickAccessManager.isShowAddButton(this)
        findViewById<SwitchMaterial>(R.id.switchQuickAccessEffects)?.isChecked = QuickAccessManager.isEffectsEnabled(this)
        findViewById<SwitchMaterial>(R.id.switchQuickAccessAutoHide)?.isChecked = QuickAccessManager.isAutoHideOnScroll(this)

        cardFloatingBarManage?.visibility = if (isEnabled) View.VISIBLE else View.GONE
        dividerQuickAccessManage?.visibility = if (isEnabled) View.VISIBLE else View.GONE
    }

    private fun toggleTvBackgroundServer() {
        val sw = switchTvBackgroundServer ?: return
        val newValue = !sw.isChecked
        sw.isChecked = newValue
        za.kilowatch.ultimatefilemanager.settings.TvBackgroundServerPreferenceManager.setEnabled(this, newValue)
        updateTvBackgroundServerSubtitle(newValue)
        if (newValue) {
            za.kilowatch.ultimatefilemanager.network.TvServerForegroundService.start(this)
        } else {
            za.kilowatch.ultimatefilemanager.network.TvServerForegroundService.stop(this)
        }
    }

    private fun updateTvBackgroundServerSubtitle(enabled: Boolean) {
        txtTvBackgroundServerSubtitle?.text = if (enabled) {
            getString(R.string.settings_tv_background_server_subtitle_on)
        } else {
            getString(R.string.settings_tv_background_server_subtitle_off)
        }
    }

    private fun updateTwinWindowLayoutSubtitle(enabled: Boolean) {
        txtTwinWindowLayoutSubtitle?.text = if (enabled) {
            getString(R.string.settings_twin_window_layout_subtitle_vertical)
        } else {
            getString(R.string.settings_twin_window_layout_subtitle_horizontal)
        }
    }

    private fun toggleTwinWindowStartup() {
        val sw = switchTwinWindowStartup ?: return
        val newValue = !sw.isChecked
        sw.isChecked = newValue
        za.kilowatch.ultimatefilemanager.settings.TwinWindowPreferenceManager.setDefaultStartup(this, newValue)
        updateTwinWindowStartupSubtitle(newValue)
    }

    private fun updateTwinWindowStartupSubtitle(enabled: Boolean) {
        txtTwinWindowStartupSubtitle?.text = if (enabled) {
            getString(R.string.settings_twin_window_startup_subtitle_on)
        } else {
            getString(R.string.settings_twin_window_startup_subtitle_off)
        }
    }

    private fun toggleSideBySideVideo() {
        val sw = switchSideBySideVideo ?: return
        val newValue = !sw.isChecked
        sw.isChecked = newValue
        SideBySideVideoPreferenceManager.setEnabled(this, newValue)
        updateSideBySideVideoSubtitle(newValue)
    }

    private fun updateSideBySideVideoSubtitle(enabled: Boolean) {
        txtSideBySideVideoSubtitle?.text = if (enabled) {
            getString(R.string.settings_side_by_side_video_subtitle_on)
        } else {
            getString(R.string.settings_side_by_side_video_subtitle_off)
        }
    }

    private fun toggleSideBySideVideoShowControlsOnRepeat() {
        val sw = switchSideBySideVideoShowControlsOnRepeat ?: return
        val newValue = !sw.isChecked
        sw.isChecked = newValue
        SideBySideVideoPreferenceManager.setShowControlsOnRepeat(this, newValue)
        updateSideBySideVideoShowControlsOnRepeatSubtitle(newValue)
    }

    private fun updateSideBySideVideoShowControlsOnRepeatSubtitle(enabled: Boolean) {
        txtSideBySideVideoShowControlsOnRepeatSubtitle?.text = if (enabled) {
            getString(R.string.settings_side_by_side_video_show_controls_on_repeat_subtitle_on)
        } else {
            getString(R.string.settings_side_by_side_video_show_controls_on_repeat_subtitle_off)
        }
    }

    private fun toggleAutoplayNext() {
        val sw = switchAutoplayNext ?: return
        val newValue = !sw.isChecked
        sw.isChecked = newValue
        AutoplayPreferenceManager.setEnabled(this, newValue)
        updateAutoplayNextSubtitle(newValue)
    }

    private fun updateAutoplayNextSubtitle(enabled: Boolean) {
        txtAutoplayNextSubtitle?.text = if (enabled) {
            getString(R.string.settings_autoplay_next_subtitle_on)
        } else {
            getString(R.string.settings_autoplay_next_subtitle_off)
        }
    }

    // ── Media Player Settings ──────────────────────────────────────

    private fun toggleBackgroundVideoMode() {
        val newMode = PlayerPreferencesManager.cycleBackgroundVideoMode(this)
        switchBackgroundVideoMode?.isChecked = newMode == BackgroundVideoMode.PIP
        updateBackgroundVideoSubtitle(newMode)
    }

    private fun updateBackgroundVideoSubtitle(mode: BackgroundVideoMode) {
        txtBackgroundVideoSubtitle?.text = when (mode) {
            BackgroundVideoMode.PIP -> getString(R.string.settings_background_video_subtitle_pip)
            BackgroundVideoMode.AUDIO_ONLY -> getString(R.string.settings_background_video_subtitle_audio)
        }
    }

    private fun updateSkipLengthSubtitle() {
        txtSkipLengthSubtitle?.text = PlayerPreferencesManager.formatSkipLabel(this)
    }

    private fun updateSubtitleStyleSubtitle() {
        txtSubtitleStyleSubtitle?.text = PlayerPreferencesManager.formatSubtitleStyleSummary(this)
    }

    private fun updateVideoEngineSubtitle() {
        val tv = findViewById<TextView>(R.id.txtVideoEngineSubtitle) ?: return
        tv.text = when (PlayerPreferencesManager.getVideoEngineType(this)) {
            za.kilowatch.ultimatefilemanager.viewer.engine.VideoEngineType.AUTO -> getString(R.string.player_engine_auto)
            za.kilowatch.ultimatefilemanager.viewer.engine.VideoEngineType.MPV_PRO -> getString(R.string.player_engine_mpv_pro)
            za.kilowatch.ultimatefilemanager.viewer.engine.VideoEngineType.STANDARD -> getString(R.string.player_engine_standard)
        }
    }

    private fun updateVideoDecoderSubtitle() {
        val tv = findViewById<TextView>(R.id.txtVideoDecoderSubtitle) ?: return
        tv.text = when (PlayerPreferencesManager.getDecoderMode(this)) {
            za.kilowatch.ultimatefilemanager.viewer.engine.DecoderMode.AUTO -> getString(R.string.player_decoder_auto)
            za.kilowatch.ultimatefilemanager.viewer.engine.DecoderMode.HW -> getString(R.string.player_decoder_hw)
            za.kilowatch.ultimatefilemanager.viewer.engine.DecoderMode.HW_PLUS -> getString(R.string.player_decoder_hw_plus)
            za.kilowatch.ultimatefilemanager.viewer.engine.DecoderMode.SW -> getString(R.string.player_decoder_sw)
        }
    }

    private fun updateResumeBehaviorSubtitle() {
        val tv = findViewById<TextView>(R.id.txtResumeBehaviorSubtitle) ?: return
        tv.text = when (PlayerPreferencesManager.getResumeBehavior(this)) {
            za.kilowatch.ultimatefilemanager.viewer.engine.ResumeBehavior.ALWAYS -> getString(R.string.settings_resume_always)
            za.kilowatch.ultimatefilemanager.viewer.engine.ResumeBehavior.ASK -> getString(R.string.settings_resume_ask)
            za.kilowatch.ultimatefilemanager.viewer.engine.ResumeBehavior.NEVER -> getString(R.string.settings_resume_never)
        }
    }

    private fun showSkipLengthDialog() {
        val layoutRes = if (isTv) R.layout.dialog_skip_length_tv else R.layout.dialog_skip_length
        val dialogView = LayoutInflater.from(this).inflate(layoutRes, null)

        val currentSeconds = PlayerPreferencesManager.getSkipLengthSeconds(this)

        val dialog = com.google.android.material.dialog.MaterialAlertDialogBuilder(this, R.style.UFM_Dialog)
            .setView(dialogView)
            .create()

        dialog.window?.setBackgroundDrawable(android.graphics.drawable.ColorDrawable(android.graphics.Color.TRANSPARENT))

        val options = listOf(
            Triple(R.id.btnSkip3s, R.id.checkSkip3s, 3),
            Triple(R.id.btnSkip5s, R.id.checkSkip5s, 5),
            Triple(R.id.btnSkip10s, R.id.checkSkip10s, 10),
            Triple(R.id.btnSkip20s, R.id.checkSkip20s, 20),
            Triple(R.id.btnSkip30s, R.id.checkSkip30s, 30),
            Triple(R.id.btnSkipDisable, R.id.checkSkipDisable, PlayerPreferencesManager.SKIP_DISABLED)
        )

        var defaultFocusView: View? = null

        options.forEach { (btnId, checkId, seconds) ->
            val btn = dialogView.findViewById<View>(btnId)
            val check = dialogView.findViewById<ImageView>(checkId)
            val isSelected = currentSeconds == seconds
            check?.visibility = if (isSelected) View.VISIBLE else View.GONE
            if (isSelected) {
                defaultFocusView = btn
            }

            btn?.setOnClickListener {
                dialog.dismiss()
                PlayerPreferencesManager.setSkipLengthSeconds(this, seconds)
                updateSkipLengthSubtitle()
        updateSubtitleStyleSubtitle()
        updateVideoEngineSubtitle()
        updateVideoDecoderSubtitle()
        updateResumeBehaviorSubtitle()
                val label = PlayerPreferencesManager.formatSkipLabel(this)
                android.widget.Toast.makeText(this, getString(R.string.skip_length_toast_set, label), android.widget.Toast.LENGTH_SHORT).show()
            }

            if (isTv && btn != null) {
                setupTvCardFocus(btn)
            }
        }

        dialogView.findViewById<View>(R.id.btnCancel)?.setOnClickListener {
            dialog.dismiss()
        }

        dialog.show()

        if (isTv) {
            (defaultFocusView ?: dialogView.findViewById(R.id.btnSkip10s))?.requestFocus()
        }
    }

    private fun toggleMiniPlayer() {
        val sw = switchMiniPlayer ?: return
        val newValue = !sw.isChecked
        sw.isChecked = newValue
        PlayerPreferencesManager.setMiniPlayerEnabled(this, newValue)
        updateMiniPlayerSubtitle(newValue)
    }

    private fun updateMiniPlayerSubtitle(enabled: Boolean) {
        txtMiniPlayerSubtitle?.text = if (enabled) {
            getString(R.string.settings_mini_player_subtitle_on)
        } else {
            getString(R.string.settings_mini_player_subtitle_off)
        }
    }

    private fun toggleResumeAfterInterruption() {
        val sw = switchResumeAfterInterruption ?: return
        val newValue = !sw.isChecked
        sw.isChecked = newValue
        PlayerPreferencesManager.setResumeAfterInterruption(this, newValue)
        updateResumeAfterInterruptionSubtitle(newValue)
    }

    private fun updateResumeAfterInterruptionSubtitle(enabled: Boolean) {
        txtResumeAfterInterruptionSubtitle?.text = if (enabled) {
            getString(R.string.settings_resume_playback_subtitle_on)
        } else {
            getString(R.string.settings_resume_playback_subtitle_off)
        }
    }

    private fun togglePlayerGestures() {
        val sw = switchPlayerGestures ?: return
        val newValue = !sw.isChecked
        sw.isChecked = newValue
        PlayerPreferencesManager.setGesturesEnabled(this, newValue)
    }

    private fun togglePlayerButtonToasts() {
        val sw = switchPlayerButtonToasts ?: return
        val newValue = !sw.isChecked
        sw.isChecked = newValue
        PlayerPreferencesManager.setButtonToastsEnabled(this, newValue)
        updatePlayerButtonToastsSubtitle(newValue)
    }

    private fun updatePlayerButtonToastsSubtitle(enabled: Boolean) {
        txtPlayerButtonToastsSubtitle?.text = if (enabled) {
            getString(R.string.settings_player_toasts_subtitle_on)
        } else {
            getString(R.string.settings_player_toasts_subtitle_off)
        }
    }

    private fun toggleBreadcrumbs() {
        val sw = switchBreadcrumbs ?: return
        val newValue = !sw.isChecked
        sw.isChecked = newValue
        BreadcrumbsPreferenceManager.setEnabled(this, newValue)
        updateBreadcrumbsSubtitle(newValue)
    }

    private fun updateBreadcrumbsSubtitle(enabled: Boolean) {
        txtBreadcrumbsSubtitle?.text = if (enabled) {
            getString(R.string.settings_breadcrumbs_subtitle_on)
        } else {
            getString(R.string.settings_breadcrumbs_subtitle_off)
        }
    }

    private fun toggleIconTapEditMode() {
        val sw = switchIconTapEditMode ?: return
        val newValue = !sw.isChecked
        sw.isChecked = newValue
        IconTapEditModePreferenceManager.setEnabled(this, newValue)
        updateIconTapEditModeSubtitle(newValue)
    }

    private fun updateIconTapEditModeSubtitle(enabled: Boolean) {
        txtIconTapEditModeSubtitle?.text = if (enabled) {
            getString(R.string.settings_icon_tap_edit_mode_subtitle_enabled)
        } else {
            getString(R.string.settings_icon_tap_edit_mode_subtitle_disabled)
        }
    }

    private fun toggleSelectionCheckbox() {
        val sw = switchSelectionCheckbox ?: return
        val newValue = !sw.isChecked
        sw.isChecked = newValue
        SelectionCheckboxPreferenceManager.setEnabled(this, newValue)
        updateSelectionCheckboxSubtitle(newValue)
    }

    private fun updateSelectionCheckboxSubtitle(enabled: Boolean) {
        txtSelectionCheckboxSubtitle?.text = if (enabled) {
            getString(R.string.settings_selection_checkbox_subtitle_enabled)
        } else {
            getString(R.string.settings_selection_checkbox_subtitle_disabled)
        }
    }

    private fun toggleScrollingText() {
        val sw = switchScrollingText ?: return
        val newValue = !sw.isChecked
        sw.isChecked = newValue
        ScrollingTextPreferenceManager.setEnabled(this, newValue)
        updateScrollingTextSubtitle(newValue)
    }

    private fun updateScrollingTextSubtitle(enabled: Boolean) {
        txtScrollingTextSubtitle.text = if (enabled) {
            getString(R.string.settings_scrolling_text_subtitle_on)
        } else {
            getString(R.string.settings_scrolling_text_subtitle_off)
        }
    }

    private fun updateFileNameDisplaySubtitle() {
        if (!::txtScrollingTextSubtitle.isInitialized) return
        val mode = ScrollingTextPreferenceManager.getMode(this)
        val baseLabel = when (mode) {
            ScrollingTextPreferenceManager.MODE_MARQUEE -> {
                val speed = when (ScrollingTextPreferenceManager.getScrollSpeed(this)) {
                    ScrollingTextPreferenceManager.SPEED_SLOW -> getString(R.string.settings_marquee_speed_slow)
                    ScrollingTextPreferenceManager.SPEED_FAST -> getString(R.string.settings_marquee_speed_fast)
                    else -> getString(R.string.settings_marquee_speed_normal)
                }
                "${getString(R.string.settings_file_name_display_marquee)} • $speed"
            }
            ScrollingTextPreferenceManager.MODE_TRUNCATE_MIDDLE -> getString(R.string.settings_file_name_display_truncate_middle)
            ScrollingTextPreferenceManager.MODE_MULTILINE_2 -> getString(R.string.settings_file_name_display_2_lines)
            ScrollingTextPreferenceManager.MODE_MULTILINE_3 -> getString(R.string.settings_file_name_display_3_lines)
            ScrollingTextPreferenceManager.MODE_MULTILINE_UNLIMITED -> getString(R.string.settings_file_name_display_unlimited)
            ScrollingTextPreferenceManager.MODE_TRUNCATE -> getString(R.string.settings_file_name_display_truncate)
            else -> getString(R.string.settings_file_name_display_marquee)
        }
        val showExt = ScrollingTextPreferenceManager.isShowFileExtensions(this)
        txtScrollingTextSubtitle.text = if (showExt) {
            baseLabel
        } else {
            "$baseLabel • ${getString(R.string.settings_file_extensions_hidden_short)}"
        }
    }

    private fun showFileNameDisplayDialog() {
        val layoutRes = if (isTv) R.layout.dialog_file_name_display_tv else R.layout.dialog_file_name_display
        val dialogView = LayoutInflater.from(this).inflate(layoutRes, null)
        var currentMode = ScrollingTextPreferenceManager.getMode(this)
        var currentShowExt = ScrollingTextPreferenceManager.isShowFileExtensions(this)

        val dialog = com.google.android.material.dialog.MaterialAlertDialogBuilder(this, R.style.UFM_Dialog)
            .setView(dialogView)
            .create()

        dialog.window?.setBackgroundDrawable(android.graphics.drawable.ColorDrawable(android.graphics.Color.TRANSPARENT))

        val layoutMarqueeSubOptions = dialogView.findViewById<View>(R.id.layoutMarqueeSubOptions)
        val txtPreview = dialogView.findViewById<TextView>(R.id.txtPreviewFileName)
        val sampleText = getString(R.string.settings_file_name_preview_sample)

        val options = listOf(
            Triple(R.id.btnModeMarquee, R.id.checkModeMarquee, ScrollingTextPreferenceManager.MODE_MARQUEE),
            Triple(R.id.btnMode2Lines, R.id.checkMode2Lines, ScrollingTextPreferenceManager.MODE_MULTILINE_2),
            Triple(R.id.btnMode3Lines, R.id.checkMode3Lines, ScrollingTextPreferenceManager.MODE_MULTILINE_3),
            Triple(R.id.btnModeUnlimited, R.id.checkModeUnlimited, ScrollingTextPreferenceManager.MODE_MULTILINE_UNLIMITED),
            Triple(R.id.btnModeTruncate, R.id.checkModeTruncate, ScrollingTextPreferenceManager.MODE_TRUNCATE),
            Triple(R.id.btnModeTruncateMiddle, R.id.checkModeTruncateMiddle, ScrollingTextPreferenceManager.MODE_TRUNCATE_MIDDLE)
        )

        fun updatePreview(mode: String) {
            if (txtPreview == null) return
            ScrollingTextHelper.cancelScrolling(txtPreview)
            txtPreview.setHorizontallyScrolling(false)
            txtPreview.scrollX = 0

            val previewText = FileNameDisplayHelper.formatDisplayName(
                sampleText,
                isDirectory = false,
                showExtensions = currentShowExt
            )

            when (mode) {
                ScrollingTextPreferenceManager.MODE_MARQUEE -> {
                    txtPreview.maxLines = 1
                    txtPreview.ellipsize = null
                    txtPreview.text = previewText
                    ScrollingTextHelper.applyScrollingText(txtPreview, enabled = true)
                }
                ScrollingTextPreferenceManager.MODE_TRUNCATE_MIDDLE -> {
                    txtPreview.maxLines = 1
                    txtPreview.ellipsize = android.text.TextUtils.TruncateAt.MIDDLE
                    val avail = (txtPreview.width - txtPreview.paddingLeft - txtPreview.paddingRight).toFloat()
                    if (avail > 0) {
                        txtPreview.text = FileNameDisplayHelper.truncateMiddle(previewText, txtPreview.paint, avail)
                    } else {
                        txtPreview.text = previewText
                        txtPreview.post {
                            if (txtPreview.isAttachedToWindow && txtPreview.width > 0) {
                                val currentPreview = FileNameDisplayHelper.formatDisplayName(
                                    sampleText,
                                    isDirectory = false,
                                    showExtensions = currentShowExt
                                )
                                val w = (txtPreview.width - txtPreview.paddingLeft - txtPreview.paddingRight).toFloat()
                                if (w > 0) txtPreview.text = FileNameDisplayHelper.truncateMiddle(currentPreview, txtPreview.paint, w)
                            }
                        }
                    }
                }
                ScrollingTextPreferenceManager.MODE_TRUNCATE -> {
                    txtPreview.maxLines = 1
                    txtPreview.ellipsize = android.text.TextUtils.TruncateAt.END
                    txtPreview.text = previewText
                }
                else -> {
                    txtPreview.maxLines = when (mode) {
                        ScrollingTextPreferenceManager.MODE_MULTILINE_2 -> 2
                        ScrollingTextPreferenceManager.MODE_MULTILINE_3 -> 3
                        else -> 3
                    }
                    txtPreview.ellipsize = android.text.TextUtils.TruncateAt.END
                    txtPreview.text = FileNameDisplayHelper.formatForWrapping(previewText)
                }
            }
        }

        val checkExtShow = dialogView.findViewById<ImageView>(R.id.checkExtShow)
        val checkExtHide = dialogView.findViewById<ImageView>(R.id.checkExtHide)
        fun updateExtSelection(show: Boolean, refreshPreview: Boolean = true) {
            currentShowExt = show
            checkExtShow?.visibility = if (show) View.VISIBLE else View.GONE
            checkExtHide?.visibility = if (show) View.GONE else View.VISIBLE
            if (refreshPreview) updatePreview(currentMode)
        }
        dialogView.findViewById<View>(R.id.btnExtShow)?.setOnClickListener {
            ScrollingTextPreferenceManager.setShowFileExtensions(this, true)
            updateFileNameDisplaySubtitle()
            updateExtSelection(true)
        }
        dialogView.findViewById<View>(R.id.btnExtHide)?.setOnClickListener {
            ScrollingTextPreferenceManager.setShowFileExtensions(this, false)
            updateFileNameDisplaySubtitle()
            updateExtSelection(false)
        }
        updateExtSelection(currentShowExt, refreshPreview = false)

        fun updateModeSelection(selectedMode: String) {
            currentMode = selectedMode
            options.forEach { (btnId, checkId, mode) ->
                val check = dialogView.findViewById<ImageView>(checkId)
                val isSelected = selectedMode == mode
                check?.visibility = if (isSelected) View.VISIBLE else View.GONE
            }
            layoutMarqueeSubOptions?.visibility = if (selectedMode == ScrollingTextPreferenceManager.MODE_MARQUEE) {
                View.VISIBLE
            } else {
                View.GONE
            }
            updatePreview(selectedMode)
        }

        options.forEach { (btnId, _, mode) ->
            val btn = dialogView.findViewById<View>(btnId)
            btn?.setOnClickListener {
                ScrollingTextPreferenceManager.setMode(this, mode)
                updateFileNameDisplaySubtitle()
                updateModeSelection(mode)
            }
        }

        // Marquee Sub-options: Speed
        val cgSpeed = dialogView.findViewById<com.google.android.material.chip.ChipGroup>(R.id.cgSpeed)
        val currentSpeed = ScrollingTextPreferenceManager.getScrollSpeed(this)
        when (currentSpeed) {
            ScrollingTextPreferenceManager.SPEED_SLOW -> dialogView.findViewById<com.google.android.material.chip.Chip>(R.id.chipSpeedSlow)?.isChecked = true
            ScrollingTextPreferenceManager.SPEED_FAST -> dialogView.findViewById<com.google.android.material.chip.Chip>(R.id.chipSpeedFast)?.isChecked = true
            else -> dialogView.findViewById<com.google.android.material.chip.Chip>(R.id.chipSpeedNormal)?.isChecked = true
        }
        cgSpeed?.setOnCheckedStateChangeListener { _, checkedIds ->
            val speed = when {
                checkedIds.contains(R.id.chipSpeedSlow) -> ScrollingTextPreferenceManager.SPEED_SLOW
                checkedIds.contains(R.id.chipSpeedFast) -> ScrollingTextPreferenceManager.SPEED_FAST
                else -> ScrollingTextPreferenceManager.SPEED_NORMAL
            }
            ScrollingTextPreferenceManager.setScrollSpeed(this, speed)
            updateFileNameDisplaySubtitle()
            updatePreview(currentMode)
        }

        // Marquee Sub-options: Loop Mode
        val cgLoop = dialogView.findViewById<com.google.android.material.chip.ChipGroup>(R.id.cgLoop)
        val currentLoop = ScrollingTextPreferenceManager.getLoopMode(this)
        when (currentLoop) {
            ScrollingTextPreferenceManager.LOOP_CONTINUOUS -> dialogView.findViewById<com.google.android.material.chip.Chip>(R.id.chipLoopContinuous)?.isChecked = true
            else -> dialogView.findViewById<com.google.android.material.chip.Chip>(R.id.chipLoopOneShot)?.isChecked = true
        }
        cgLoop?.setOnCheckedStateChangeListener { _, checkedIds ->
            val loop = when {
                checkedIds.contains(R.id.chipLoopContinuous) -> ScrollingTextPreferenceManager.LOOP_CONTINUOUS
                else -> ScrollingTextPreferenceManager.LOOP_ONE_SHOT
            }
            ScrollingTextPreferenceManager.setLoopMode(this, loop)
            updatePreview(currentMode)
        }

        // Marquee Sub-options: Scope
        val cgScope = dialogView.findViewById<com.google.android.material.chip.ChipGroup>(R.id.cgScope)
        val currentScope = ScrollingTextPreferenceManager.getScrollScope(this)
        when (currentScope) {
            ScrollingTextPreferenceManager.SCOPE_FOCUSED -> dialogView.findViewById<com.google.android.material.chip.Chip>(R.id.chipScopeFocused)?.isChecked = true
            else -> dialogView.findViewById<com.google.android.material.chip.Chip>(R.id.chipScopeAll)?.isChecked = true
        }
        cgScope?.setOnCheckedStateChangeListener { _, checkedIds ->
            val scope = when {
                checkedIds.contains(R.id.chipScopeFocused) -> ScrollingTextPreferenceManager.SCOPE_FOCUSED
                else -> ScrollingTextPreferenceManager.SCOPE_ALL
            }
            ScrollingTextPreferenceManager.setScrollScope(this, scope)
        }

        updateModeSelection(currentMode)

        dialogView.findViewById<View>(R.id.btnCancel)?.setOnClickListener {
            dialog.dismiss()
        }

        dialog.setOnDismissListener {
            txtPreview?.let { ScrollingTextHelper.cancelScrolling(it) }
        }

        dialog.show()
    }

    private fun toggleLeftHandedFab() {
        val sw = switchLeftHandedFab ?: return
        val newValue = !sw.isChecked
        sw.isChecked = newValue
        LeftHandedFabPreferenceManager.setLeftHanded(this, newValue)
        updateLeftHandedFabSubtitle(newValue)
    }

    private fun updateLeftHandedFabSubtitle(leftHanded: Boolean) {
        txtLeftHandedFabSubtitle?.text = if (leftHanded) {
            getString(R.string.settings_left_handed_fab_subtitle_on)
        } else {
            getString(R.string.settings_left_handed_fab_subtitle_off)
        }
    }

    private fun toggleGridIndicators() {
        val newValue = !switchGridIndicators.isChecked
        switchGridIndicators.isChecked = newValue
        GridIndicatorsPreferenceManager.setHidden(this, newValue)
        updateGridIndicatorsSubtitle(newValue)
    }

    private fun toggleTipJarPopup() {
        val newValue = !switchTipJarPopup.isChecked
        switchTipJarPopup.isChecked = newValue
        za.kilowatch.ultimatefilemanager.billing.LoyaltyPrefs.setTipJarPopupEnabled(this, newValue)
        updateTipJarPopupSubtitle(newValue)
    }

    private fun updateTipJarPopupSubtitle(enabled: Boolean) {
        txtTipJarPopupSubtitle.text = if (enabled) {
            getString(R.string.settings_tip_jar_popup_subtitle_on)
        } else {
            getString(R.string.settings_tip_jar_popup_subtitle_off)
        }
    }

    private fun updateGridIndicatorsSubtitle(hidden: Boolean) {
        txtGridIndicatorsSubtitle.text = if (hidden) {
            getString(R.string.settings_grid_indicators_subtitle_on)
        } else {
            getString(R.string.settings_grid_indicators_subtitle_off)
        }
    }

    /**
     * The Colorblind row's subtitle: the current type and strength, or that the
     * mode is off.
     *
     * Refreshed in `onResume()` rather than set once in `onCreate`, because the
     * user changes it on `ColorblindActivity` and comes back through `onResume` —
     * the same reason the font size and language subtitles are refreshed there.
     * The values come from [ColorblindPrefs] directly rather than from a result
     * extra, so a change made anywhere (including a settings restore) shows up.
     */
    private fun updateColorblindSubtitle() {
        val subtitle = findViewById<TextView?>(R.id.txtColorblindSubtitle) ?: return
        val type = ColorblindPrefs.getType(this)
        subtitle.text = if (type == ColorblindPrefs.TYPE_OFF) {
            getString(R.string.colorblind_subtitle_off)
        } else {
            getString(
                R.string.colorblind_subtitle_on,
                getString(colorblindTypeLabel(type)),
                getString(colorblindStrengthLabel(ColorblindPrefs.getStrength(this))),
            )
        }
    }

    private fun colorblindTypeLabel(type: Int) = when (type) {
        ColorblindPrefs.TYPE_RED_GREEN -> R.string.colorblind_type_red_green
        ColorblindPrefs.TYPE_BLUE_YELLOW -> R.string.colorblind_type_blue_yellow
        ColorblindPrefs.TYPE_HIGH_CONTRAST -> R.string.colorblind_type_high_contrast
        else -> R.string.colorblind_type_off
    }

    private fun colorblindStrengthLabel(strength: Int) = when (strength) {
        ColorblindPrefs.STRENGTH_LOW -> R.string.colorblind_strength_low
        ColorblindPrefs.STRENGTH_HIGH -> R.string.colorblind_strength_high
        else -> R.string.colorblind_strength_medium
    }

    /**
     * The TV focus treatment for a settings card.
     *
     * Delegates to [TvFocusHelper] so this hub gets the FR-06 outline along with
     * every other screen, and so the focus palette has one implementation. Only
     * the child text/icon re-tinting stays here — that is this screen's own extra
     * behaviour, not part of the shared treatment.
     *
     * The non-`MaterialCardView` branch is kept because a handful of rows are
     * plain `View`s with a background rather than cards; [TvFocusHelper]
     * deliberately takes a `MaterialCardView` because that is the only type whose
     * stroke can be swapped.
     */
    /**
     * Automatically attaches standard TV yellow focus highlighting to every
     * focusable Settings row inside [layoutSettingsList].
     */
    private fun attachTvSettingsRowFocus(layoutSettingsList: android.view.ViewGroup) {
        for (i in 0 until layoutSettingsList.childCount) {
            val sectionView = layoutSettingsList.getChildAt(i)
            if (sectionView.id == R.id.layoutNoResults) continue
            if (sectionView is android.view.ViewGroup) {
                val groupCard = findGroupCard(sectionView)
                val container = groupCard?.getChildAt(0) as? android.view.ViewGroup
                if (container != null) {
                    for (j in 0 until container.childCount) {
                        val row = container.getChildAt(j)
                        if (row is android.view.ViewGroup && row.isFocusable && row.isClickable) {
                            setupTvCardFocus(row)
                        }
                    }
                } else if (sectionView.isFocusable && sectionView.isClickable) {
                    setupTvCardFocus(sectionView)
                }
            }
        }
    }

    private fun setupTvCardFocus(card: View) {
        // Resolved once per card, outside the listener: every accessor is a
        // theme.resolveAttribute call and this fires on every D-pad move.
        val colors      = TvFocusHelper.colors(this)
        val transparent = android.graphics.Color.TRANSPARENT
        val primaryText = getColor(R.color.tv_text_primary)
        val secondText  = getColor(R.color.tv_text_secondary)
        val iconTint    = getColor(R.color.tv_icon_tint)

        card.setOnFocusChangeListener { _, hasFocus ->
            if (card is MaterialCardView) {
                TvFocusHelper.applyCardFocus(card, colors, hasFocus)
            } else {
                TvFocusHelper.applyMarker(card, hasFocus)
                card.setBackgroundColor(if (hasFocus) colors.fill else transparent)
            }
            if (hasFocus) {
                setChildTextColors(card, colors.onFill)
                setChildImageTints(card, colors.onFill)
            } else {
                setChildTextColorsTwo(card, primaryText, secondText)
                setChildImageTints(card, iconTint)
            }
        }
    }

    private fun setChildImageTints(view: android.view.View, color: Int) {
        if (view is ImageView && view.id != R.id.btnBack) {
            view.imageTintList = android.content.res.ColorStateList.valueOf(color)
            return
        }
        if (view is android.view.ViewGroup) {
            for (i in 0 until view.childCount) setChildImageTints(view.getChildAt(i), color)
        }
    }

    private fun setChildTextColors(view: android.view.View, color: Int) {
        if (view is android.widget.Button) return
        if (view is android.widget.TextView) { view.setTextColor(color); return }
        if (view is android.view.ViewGroup) {
            for (i in 0 until view.childCount) setChildTextColors(view.getChildAt(i), color)
        }
    }

    private fun setChildTextColorsTwo(view: android.view.View, primary: Int, secondary: Int) {
        if (view is android.widget.Button) return
        if (view is android.widget.TextView) {
            view.setTextColor(if (view.textSize > resources.displayMetrics.density * 14) primary else secondary)
            return
        }
        if (view is android.view.ViewGroup) {
            for (i in 0 until view.childCount) setChildTextColorsTwo(view.getChildAt(i), primary, secondary)
        }
    }

    private fun applySettingsCardIcons() {
        data class CardIcon(val cardId: Int, val iconId: String, val defaultRes: Int)

        val cards = listOf(
            CardIcon(R.id.cardSecurityEnabled, "settings_security", R.drawable.ic_security_lock),
            CardIcon(R.id.cardSettingsSearch, "settings_search_bar", R.drawable.ic_search),
            CardIcon(R.id.cardDefaultStartScreen, "settings_default_start_screen", R.drawable.ic_storage_internal),
            CardIcon(R.id.cardLanguage, "settings_language", R.drawable.ic_language),
            CardIcon(R.id.cardAppearance, "settings_appearance", R.drawable.ic_theme),
            CardIcon(R.id.cardFolderTransitions, "settings_folder_transitions", R.drawable.ic_transitions),
            CardIcon(R.id.cardIcons, "settings_icons", R.drawable.ic_palette),
            CardIcon(R.id.cardDefaultIconColors, "settings_default_icon_colors", R.drawable.ic_tune),
            CardIcon(R.id.cardBackupRestore, "settings_backup_restore", R.drawable.ic_export),
            CardIcon(R.id.cardAutoBackup, "settings_auto_backup", R.drawable.ic_cloud),
            CardIcon(R.id.cardMainMenuViewMode, "settings_main_menu_layout", R.drawable.ic_view_list),
            CardIcon(R.id.cardFontSize, "settings_font_size", R.drawable.ic_font_size),
            CardIcon(R.id.cardColorblind, "settings_colorblind", R.drawable.ic_colorblind),
            CardIcon(R.id.cardApkExtract, "settings_apk_extract", R.drawable.ic_file_apk),
            CardIcon(R.id.cardSearchResultsLimit, "settings_search_limit", R.drawable.ic_search),
            CardIcon(R.id.cardSafFileAction, "settings_saf_file_action", R.drawable.ic_folder),
            CardIcon(R.id.cardSafCopyDestination, "settings_saf_copy_destination", R.drawable.ic_download),
            CardIcon(R.id.cardLongPressDuration, "settings_long_press", R.drawable.ic_long_press),
            CardIcon(R.id.cardControlsTimeout, "settings_controls_timeout", R.drawable.ic_controls_timeout),
            CardIcon(R.id.cardToolbarIcons, "settings_toolbar_icons", R.drawable.ic_star),
            CardIcon(R.id.cardFavorites, "settings_favorites", R.drawable.ic_star),
            CardIcon(R.id.cardFolderSort, "settings_folder_sort", R.drawable.ic_sort),
            CardIcon(R.id.cardStorageRename, "settings_custom_drive_names", R.drawable.ic_edit),
            CardIcon(R.id.cardDuplicateRetention, "settings_duplicate_retention", R.drawable.ic_duplicate),
            CardIcon(R.id.cardDefaultApps, "settings_default_apps", R.drawable.ic_apps),
            CardIcon(R.id.cardFileServerTiles, "settings_file_server_tiles", R.drawable.ic_ufm_ftp),
            CardIcon(R.id.cardHiddenFiles, "settings_hidden_files", R.drawable.ic_eye),
            CardIcon(R.id.cardIndexIndicator, "settings_index_indicator", R.drawable.ic_lightning),
            CardIcon(R.id.cardFlatView, "settings_flat_view", R.drawable.ic_flat_view),
            CardIcon(R.id.cardRecycleBin, "settings_recycle_bin", R.drawable.ic_delete),
            CardIcon(R.id.cardFolderDeleteRules, "settings_folder_delete_rules", R.drawable.ic_delete_rules),
            CardIcon(R.id.cardMediaThumbnails, "settings_media_thumbnails", R.drawable.ic_photo_video),
            CardIcon(R.id.cardVideoThumbnailTime, "settings_video_thumbnail_time", R.drawable.ic_photo_video),
            CardIcon(R.id.cardNetworkThumbnails, "settings_network_thumbnails", R.drawable.ic_cloud),
            CardIcon(R.id.cardCacheCopy, "settings_cache_copy", R.drawable.ic_copy),
            CardIcon(R.id.cardQuickTransfer, "settings_quick_transfer", R.drawable.ic_copy),
            CardIcon(R.id.cardDownloadManager, "settings_download_manager", R.drawable.ic_download),
            CardIcon(R.id.cardNetworkOpenCache, "settings_network_open_cache", R.drawable.ic_cloud),
            CardIcon(R.id.cardTvBackgroundServer, "settings_tv_background_server", R.drawable.ic_tv),
            CardIcon(R.id.cardSideBySideVideo, "settings_side_by_side_video", R.drawable.ic_play),
            CardIcon(R.id.cardSideBySideVideoShowControlsOnRepeat, "settings_side_by_side_video_show_controls_on_repeat", R.drawable.ic_repeat),
            CardIcon(R.id.cardAutoplayNext, "settings_autoplay_next", R.drawable.ic_play),
            CardIcon(R.id.cardBackgroundVideoMode, "settings_background_video", R.drawable.ic_play),
            CardIcon(R.id.cardMiniPlayer, "settings_mini_player", R.drawable.ic_list_view_custom),
            CardIcon(R.id.cardResumeAfterInterruption, "settings_resume_interruption", R.drawable.ic_phone),
            CardIcon(R.id.cardSkipLength, "settings_skip_length", R.drawable.ic_skip_forward),
            CardIcon(R.id.cardSubtitleStyle, "settings_subtitle_style", R.drawable.ic_subtitles),
            CardIcon(R.id.cardVideoEngine, "media_engine", R.drawable.ic_player_engine),
            CardIcon(R.id.cardVideoDecoder, "media_tuning", R.drawable.ic_player_tuning),
            CardIcon(R.id.cardResumeBehavior, "media_history", R.drawable.ic_player_history),
            CardIcon(R.id.cardPlaybackHistory, "media_history", R.drawable.ic_player_history),
            CardIcon(R.id.cardCustomizePlayerControls, "media_more", R.drawable.ic_player_more),
            CardIcon(R.id.cardRootAccess, "settings_root_access", R.drawable.ic_root_storage),
            CardIcon(R.id.cardAnalytics, "settings_analytics", R.drawable.ic_tune),
            CardIcon(R.id.cardScrollingText, "settings_scrolling_text", R.drawable.ic_font_size),
            CardIcon(R.id.cardGridIndicators, "settings_grid_indicators", R.drawable.ic_view_list),
            CardIcon(R.id.cardGridTextPosition, "settings_grid_text_position", R.drawable.ic_view_grid_medium),
            CardIcon(R.id.cardTipJarPopup, "settings_tip_jar_popup", R.drawable.ic_tip_jar_glow),
            CardIcon(R.id.cardFossUpdateCheck, "settings_foss_update", R.drawable.ic_install)
        )

        for (card in cards) {
            val cardView = findViewById<android.view.ViewGroup?>(card.cardId) ?: continue
            val iconView = findIconImageView(cardView) ?: continue
            IconCustomizationManager.applyToView(this, iconView, card.iconId, card.defaultRes)
        }
    }

    private fun findIconImageView(view: android.view.View): android.widget.ImageView? {
        if (view is android.widget.ImageView && view.id != R.id.imgExpandArrow
            && view.id != R.id.btnBack) return view
        if (view is android.view.ViewGroup) {
            for (i in 0 until view.childCount) {
                val found = findIconImageView(view.getChildAt(i))
                if (found != null) return found
            }
        }
        return null
    }

    private fun updateSearchContainerVisibility(enabled: Boolean) {
        cardSearchContainer?.visibility = if (enabled) View.VISIBLE else View.GONE
        switchSettingsSearch?.isChecked = enabled
        txtSettingsSearchSubtitle?.text = if (enabled) {
            getString(R.string.settings_search_bar_subtitle_on)
        } else {
            getString(R.string.settings_search_bar_subtitle_off)
        }

        if (!enabled) {
            edtSettingsSearch?.text = null
            filterSettings("")
        }
    }

    private fun filterSettings(query: String) {
        val layoutSettingsList = findViewById<android.widget.LinearLayout>(R.id.layoutSettingsList) ?: return
        val layoutNoResults = findViewById<View>(R.id.layoutNoResults)
        var anyVisible = false

        for (i in 0 until layoutSettingsList.childCount) {
            val sectionView = layoutSettingsList.getChildAt(i)
            if (sectionView.id == R.id.layoutNoResults) continue

            if (sectionView is android.view.ViewGroup) {
                var sectionHasVisibleRow = false
                val groupCard = findGroupCard(sectionView)
                val container = groupCard?.getChildAt(0) as? android.view.ViewGroup

                if (container != null) {
                    val visibleRows = mutableListOf<View>()
                    for (j in 0 until container.childCount) {
                        val child = container.getChildAt(j)
                        val isDivider = child !is android.view.ViewGroup || child.id == View.NO_ID
                        if (isDivider) {
                            child.visibility = View.GONE
                            continue
                        }

                        val initialVis = originalVisibilities[child] ?: View.VISIBLE
                        if (initialVis == View.GONE) {
                            child.visibility = View.GONE
                            continue
                        }

                        if (isCardMatching(child, query)) {
                            child.visibility = View.VISIBLE
                            visibleRows.add(child)
                            sectionHasVisibleRow = true
                        } else {
                            if (child.hasFocus()) child.clearFocus()
                            child.visibility = View.GONE
                        }
                    }

                    // Re-show dividers between visible rows
                    for (j in 0 until container.childCount - 1) {
                        val child = container.getChildAt(j)
                        val nextChild = container.getChildAt(j + 1)
                        if (child in visibleRows && nextChild !in visibleRows && nextChild !is android.view.ViewGroup) {
                            val hasNextVisible = (j + 2 until container.childCount).any { container.getChildAt(it) in visibleRows }
                            if (hasNextVisible) {
                                nextChild.visibility = View.VISIBLE
                            }
                        }
                    }
                } else {
                    sectionHasVisibleRow = isCardMatching(sectionView, query)
                }

                if (query.isEmpty()) {
                    val initialVis = originalVisibilities[sectionView] ?: View.VISIBLE
                    sectionView.visibility = initialVis
                    if (container != null) {
                        for (j in 0 until container.childCount) {
                            val c = container.getChildAt(j)
                            c.visibility = originalVisibilities[c] ?: View.VISIBLE
                        }
                    }
                    anyVisible = true
                } else if (sectionHasVisibleRow) {
                    sectionView.visibility = View.VISIBLE
                    anyVisible = true
                } else {
                    sectionView.visibility = View.GONE
                }
            }
        }

        if (query.isNotEmpty() && !anyVisible) {
            layoutNoResults?.visibility = View.VISIBLE
        } else {
            layoutNoResults?.visibility = View.GONE
        }
    }

    private fun findGroupCard(view: View): MaterialCardView? {
        if (view is MaterialCardView) return view
        if (view is android.view.ViewGroup) {
            for (i in 0 until view.childCount) {
                val found = findGroupCard(view.getChildAt(i))
                if (found != null) return found
            }
        }
        return null
    }

    private fun isCardMatching(card: View, query: String): Boolean {
        if (query.isEmpty()) return true
        val sb = StringBuilder()
        getAllTextFromView(card, sb)
        val text = sb.toString()
        return text.contains(query, ignoreCase = true)
    }

    private fun getAllTextFromView(view: View, sb: StringBuilder) {
        if (view is SwitchMaterial) return
        if (view is TextView) {
            sb.append(view.text).append(" ")
        } else if (view is android.view.ViewGroup) {
            for (i in 0 until view.childCount) {
                getAllTextFromView(view.getChildAt(i), sb)
            }
        }
    }

    private fun showListSizeBottomSheet() {
        val sheet = SettingsListSizeBottomSheet.newInstance()
        sheet.onSettingsChanged = {
            applyListSize()
        }
        sheet.show(supportFragmentManager, SettingsListSizeBottomSheet.TAG)
    }

    private fun showTvListSizeOptions() {
        val dialogView = LayoutInflater.from(this).inflate(R.layout.dialog_view_mode_options_tv, null)
        val imgDialogIcon = dialogView.findViewById<ImageView>(R.id.imgDialogIcon)
        val txtDialogTitle = dialogView.findViewById<TextView>(R.id.txtDialogTitle)
        val layoutColumns = dialogView.findViewById<View>(R.id.layoutColumns)
        val layoutListSize = dialogView.findViewById<View>(R.id.layoutListSize)
        val btnTvClose = dialogView.findViewById<View>(R.id.btnTvClose)

        val dialog = android.app.AlertDialog.Builder(this, android.R.style.Theme_Translucent_NoTitleBar)
            .setView(dialogView)
            .create()

        btnTvClose.setOnClickListener { dialog.dismiss() }

        imgDialogIcon.setImageResource(R.drawable.ic_list_view_custom)
        txtDialogTitle.text = getString(R.string.settings_list_size_title)
        layoutListSize.visibility = View.VISIBLE
        layoutColumns.visibility = View.GONE

        val currentSize = SettingsListSizeManager.loadItemSize(this)
        val cardLarge = dialogView.findViewById<MaterialCardView>(R.id.cardSizeLarge)
        val cardMedium = dialogView.findViewById<MaterialCardView>(R.id.cardSizeMedium)
        val cardSmall = dialogView.findViewById<MaterialCardView>(R.id.cardSizeSmall)
        val rbLarge = dialogView.findViewById<RadioButton>(R.id.rbSizeLarge)
        val rbMedium = dialogView.findViewById<RadioButton>(R.id.rbSizeMedium)
        val rbSmall = dialogView.findViewById<RadioButton>(R.id.rbSizeSmall)

        rbLarge.isChecked = currentSize == SettingsListSizeManager.ItemSize.LARGE
        rbMedium.isChecked = currentSize == SettingsListSizeManager.ItemSize.MEDIUM
        rbSmall.isChecked = currentSize == SettingsListSizeManager.ItemSize.SMALL

        val activeColor = getColor(R.color.tv_accent)
        val inactiveColor = getColor(R.color.tv_glass_border)

        cardLarge.strokeColor = if (currentSize == SettingsListSizeManager.ItemSize.LARGE) activeColor else inactiveColor
        cardMedium.strokeColor = if (currentSize == SettingsListSizeManager.ItemSize.MEDIUM) activeColor else inactiveColor
        cardSmall.strokeColor = if (currentSize == SettingsListSizeManager.ItemSize.SMALL) activeColor else inactiveColor

        setupTvCardFocus(cardLarge)
        setupTvCardFocus(cardMedium)
        setupTvCardFocus(cardSmall)

        cardLarge.setOnClickListener {
            SettingsListSizeManager.saveItemSize(this, SettingsListSizeManager.ItemSize.LARGE)
            applyListSize()
            dialog.dismiss()
        }
        cardMedium.setOnClickListener {
            SettingsListSizeManager.saveItemSize(this, SettingsListSizeManager.ItemSize.MEDIUM)
            applyListSize()
            dialog.dismiss()
        }
        cardSmall.setOnClickListener {
            SettingsListSizeManager.saveItemSize(this, SettingsListSizeManager.ItemSize.SMALL)
            applyListSize()
            dialog.dismiss()
        }

        dialog.show()
    }

    private data class ListSizeConfig(
        val cardHeightDp: Int,
        val padH: Int,
        val padV: Int,
        val frameSize: Int,
        val iconSize: Int,
        val titleSize: Float,
        val subSize: Float
    )

    private fun applyListSize() {
        val list = findViewById<android.widget.LinearLayout>(R.id.layoutSettingsList) ?: return
        val currentSize = SettingsListSizeManager.loadItemSize(this)
        val density = resources.displayMetrics.density

        val cfg = when (currentSize) {
            SettingsListSizeManager.ItemSize.LARGE -> {
                if (isTv) ListSizeConfig(0, 24, 20, 48, 44, 22f, 16f)
                else ListSizeConfig(0, 20, 18, 52, 26, 17f, 13f)
            }
            SettingsListSizeManager.ItemSize.MEDIUM -> {
                if (isTv) ListSizeConfig(0, 20, 12, 40, 36, 18f, 14f)
                else ListSizeConfig(0, 16, 12, 44, 22, 15f, 12f)
            }
            SettingsListSizeManager.ItemSize.SMALL -> {
                if (isTv) ListSizeConfig(0, 16, 8, 32, 28, 15f, 12f)
                else ListSizeConfig(0, 12, 8, 36, 18, 13f, 11f)
            }
        }

        val padHPx = (cfg.padH * density).toInt()
        val framePx = (cfg.frameSize * density).toInt()
        val iconPx = (cfg.iconSize * density).toInt()
        val titleSp = cfg.titleSize
        val subSp = cfg.subSize

        fun applyRowElements(inner: android.view.ViewGroup) {
            if (inner.childCount > 0) {
                val firstChild = inner.getChildAt(0)
                if (firstChild is android.widget.FrameLayout) {
                    val lp = firstChild.layoutParams
                    lp.width = framePx
                    lp.height = framePx
                    firstChild.layoutParams = lp

                    if (firstChild.childCount > 0) {
                        (firstChild.getChildAt(0) as? ImageView)?.let { img ->
                            val imgLp = img.layoutParams
                            imgLp.width = iconPx
                            imgLp.height = iconPx
                            img.layoutParams = imgLp
                        }
                    }
                } else if (firstChild is ImageView) {
                    val imgLp = firstChild.layoutParams
                    imgLp.width = iconPx
                    imgLp.height = iconPx
                    firstChild.layoutParams = imgLp
                }
            }

            if (inner.childCount > 1) {
                val textBlock = inner.getChildAt(1) as? android.view.ViewGroup
                textBlock?.let { tb ->
                    if (tb.childCount > 0) {
                        (tb.getChildAt(0) as? TextView)?.textSize = titleSp
                    }
                    if (tb.childCount > 1) {
                        (tb.getChildAt(1) as? TextView)?.textSize = subSp
                    }
                }
            }
        }

        fun applyToViewGroup(vg: android.view.ViewGroup) {
            for (i in 0 until vg.childCount) {
                val child = vg.getChildAt(i)
                val isDirectRow = child is android.view.ViewGroup
                    && child !is MaterialCardView
                    && child.id != View.NO_ID
                    && child.childCount >= 2
                    && (child.getChildAt(0) is android.widget.FrameLayout || child.getChildAt(0) is ImageView)

                val isVerticalNoteRow = child is android.view.ViewGroup
                    && child !is MaterialCardView
                    && child.id != View.NO_ID
                    && child.childCount >= 2
                    && child.getChildAt(0) is android.view.ViewGroup
                    && (child.getChildAt(0) as android.view.ViewGroup).childCount >= 2
                    && ((child.getChildAt(0) as android.view.ViewGroup).getChildAt(0) is android.widget.FrameLayout
                        || (child.getChildAt(0) as android.view.ViewGroup).getChildAt(0) is ImageView)

                if (isDirectRow) {
                    val inner = child as android.view.ViewGroup
                    val padVPx = (cfg.padV * density).toInt()
                    if (isTv) {
                        inner.setPadding(inner.paddingLeft, padVPx, inner.paddingRight, padVPx)
                    } else {
                        inner.setPadding(padHPx, padVPx, padHPx, padVPx)
                    }
                    applyRowElements(inner)
                } else if (isVerticalNoteRow) {
                    val outer = child as android.view.ViewGroup
                    val padVPx = (cfg.padV * density).toInt()
                    if (isTv) {
                        outer.setPadding(outer.paddingLeft, padVPx, outer.paddingRight, padVPx)
                    } else {
                        outer.setPadding(padHPx, padVPx, padHPx, padVPx)
                    }
                    val inner = outer.getChildAt(0) as android.view.ViewGroup
                    applyRowElements(inner)
                    if (outer.childCount > 1) {
                        (outer.getChildAt(1) as? TextView)?.textSize = subSp
                    }
                } else if (child is android.view.ViewGroup) {
                    applyToViewGroup(child)
                }
            }
        }

        applyToViewGroup(list)
    }

    // ── Mobile Security & App Lock Implementation ───────────────────────────

    private fun updateEncryptionPasskeySubtitle() {
        val hasKey = za.kilowatch.ultimatefilemanager.security.UfmPasskeyManager.hasPasskey(this)
        txtEncryptionPasskeySubtitle?.setText(
            if (hasKey) R.string.settings_encryption_passkey_set else R.string.settings_encryption_passkey_not_set
        )
    }

    private fun setupSecuritySettings() {
        layoutSectionSecurity = findViewById(R.id.layoutSectionSecurity)
        cardEncryptionPasskey = findViewById(R.id.cardEncryptionPasskey)
        txtEncryptionPasskeySubtitle = findViewById(R.id.txtEncryptionPasskeySubtitle)
        updateEncryptionPasskeySubtitle()
        cardEncryptionPasskey?.let { card ->
            if (isTv) setupTvCardFocus(card)
            card.setOnClickListener {
                za.kilowatch.ultimatefilemanager.security.InPlaceCryptoDialogs.showSettingsPasskeyManager(this) {
                    updateEncryptionPasskeySubtitle()
                }
            }
        }
        if (isTv) {
            return
        }

        cardSecurityEnabled = findViewById(R.id.cardSecurityEnabled)
        switchSecurityEnabled = findViewById(R.id.switchSecurityEnabled)
        txtSecurityEnabledSubtitle = findViewById(R.id.txtSecurityEnabledSubtitle)
        dividerSecurityMethod = findViewById(R.id.dividerSecurityMethod)
        cardSecurityMethod = findViewById(R.id.cardSecurityMethod)
        imgSecurityMethodIcon = findViewById(R.id.imgSecurityMethodIcon)
        txtSecurityMethodSubtitle = findViewById(R.id.txtSecurityMethodSubtitle)
        dividerChangeCredential = findViewById(R.id.dividerChangeCredential)
        cardChangeCredential = findViewById(R.id.cardChangeCredential)
        imgChangeCredentialIcon = findViewById(R.id.imgChangeCredentialIcon)
        txtChangeCredentialTitle = findViewById(R.id.txtChangeCredentialTitle)
        txtChangeCredentialSubtitle = findViewById(R.id.txtChangeCredentialSubtitle)
        dividerAutoLockTimeout = findViewById(R.id.dividerAutoLockTimeout)
        cardAutoLockTimeout = findViewById(R.id.cardAutoLockTimeout)
        txtAutoLockTimeoutSubtitle = findViewById(R.id.txtAutoLockTimeoutSubtitle)

        val secManager = AppSecurityManager.getInstance(this)
        updateSecurityUi(secManager.isSecurityEnabled(), secManager.getSecurityMode())

        cardSecurityEnabled?.setOnClickListener {
            toggleSecurityLock()
        }

        cardSecurityMethod?.setOnClickListener {
            // Re-authenticate before allowing method change
            SecurityDialogHelper.showDisableConfirmDialog(
                activity = this,
                scope = lifecycleScope,
                onConfirmed = {
                    SecurityDialogHelper.showMethodPicker(
                        context = this,
                        onModeSelected = { newMode ->
                            when (newMode) {
                                SecurityMode.PIN -> {
                                    SecurityDialogHelper.showSetPinFlow(
                                        context = this,
                                        scope = lifecycleScope,
                                        onConfirmed = { updateSecurityUi(true, SecurityMode.PIN) },
                                        onCancel = { updateSecurityUi(false, SecurityMode.NONE) }
                                    )
                                }
                                SecurityMode.PASSWORD -> {
                                    SecurityDialogHelper.showSetPasswordFlow(
                                        context = this,
                                        scope = lifecycleScope,
                                        onConfirmed = { updateSecurityUi(true, SecurityMode.PASSWORD) },
                                        onCancel = { updateSecurityUi(false, SecurityMode.NONE) }
                                    )
                                }
                                SecurityMode.BIOMETRIC -> {
                                    lifecycleScope.launch {
                                        secManager.saveBiometricMode()
                                        updateSecurityUi(true, SecurityMode.BIOMETRIC)
                                    }
                                }
                                SecurityMode.NONE -> {
                                    updateSecurityUi(false, SecurityMode.NONE)
                                }
                            }
                        },
                        onCancel = {
                            updateSecurityUi(false, SecurityMode.NONE)
                        }
                    )
                },
                onCancel = {}
            )
        }

        cardChangeCredential?.setOnClickListener {
            val mode = secManager.getSecurityMode()
            if (mode == SecurityMode.PIN) {
                SecurityDialogHelper.showModifyPinFlow(
                    context = this,
                    scope = lifecycleScope,
                    onConfirmed = {
                        Toast.makeText(this, R.string.settings_security_change_pin, Toast.LENGTH_SHORT).show()
                    },
                    onCancel = {}
                )
            } else if (mode == SecurityMode.PASSWORD) {
                SecurityDialogHelper.showModifyPasswordFlow(
                    context = this,
                    scope = lifecycleScope,
                    onConfirmed = {
                        Toast.makeText(this, R.string.settings_security_change_password, Toast.LENGTH_SHORT).show()
                    },
                    onCancel = {}
                )
            }
        }

        cardAutoLockTimeout?.setOnClickListener {
            showLockTimeoutDialog()
        }
    }

    private fun toggleSecurityLock() {
        val secManager = AppSecurityManager.getInstance(this)
        if (secManager.isSecurityEnabled()) {
            SecurityDialogHelper.showDisableConfirmDialog(
                activity = this,
                scope = lifecycleScope,
                onConfirmed = {
                    updateSecurityUi(false, SecurityMode.NONE)
                    Toast.makeText(this, R.string.settings_security_app_lock_title, Toast.LENGTH_SHORT).show()
                },
                onCancel = {
                    updateSecurityUi(secManager.isSecurityEnabled(), secManager.getSecurityMode())
                }
            )
        } else {
            SecurityDialogHelper.showMethodPicker(
                context = this,
                onModeSelected = { selectedMode ->
                    when (selectedMode) {
                        SecurityMode.PIN -> {
                            SecurityDialogHelper.showSetPinFlow(
                                context = this,
                                scope = lifecycleScope,
                                onConfirmed = {
                                    updateSecurityUi(true, SecurityMode.PIN)
                                },
                                onCancel = {
                                    updateSecurityUi(secManager.isSecurityEnabled(), secManager.getSecurityMode())
                                }
                            )
                        }
                        SecurityMode.PASSWORD -> {
                            SecurityDialogHelper.showSetPasswordFlow(
                                context = this,
                                scope = lifecycleScope,
                                onConfirmed = {
                                    updateSecurityUi(true, SecurityMode.PASSWORD)
                                },
                                onCancel = {
                                    updateSecurityUi(secManager.isSecurityEnabled(), secManager.getSecurityMode())
                                }
                            )
                        }
                        SecurityMode.BIOMETRIC -> {
                            lifecycleScope.launch {
                                secManager.saveBiometricMode()
                                updateSecurityUi(true, SecurityMode.BIOMETRIC)
                            }
                        }
                        SecurityMode.NONE -> {
                            updateSecurityUi(false, SecurityMode.NONE)
                        }
                    }
                },
                onCancel = {
                    updateSecurityUi(secManager.isSecurityEnabled(), secManager.getSecurityMode())
                }
            )
        }
    }

    private fun updateSecurityUi(enabled: Boolean, mode: SecurityMode) {
        switchSecurityEnabled?.isChecked = enabled

        if (enabled) {
            dividerSecurityMethod?.visibility = View.VISIBLE
            cardSecurityMethod?.visibility = View.VISIBLE
            dividerAutoLockTimeout?.visibility = View.VISIBLE
            cardAutoLockTimeout?.visibility = View.VISIBLE

            when (mode) {
                SecurityMode.PIN -> {
                    txtSecurityMethodSubtitle?.text = getString(R.string.settings_security_method_pin)
                    imgSecurityMethodIcon?.setImageResource(R.drawable.ic_dialpad)
                    dividerChangeCredential?.visibility = View.VISIBLE
                    cardChangeCredential?.visibility = View.VISIBLE
                    txtChangeCredentialTitle?.setText(R.string.settings_security_change_pin)
                    txtChangeCredentialSubtitle?.setText(R.string.settings_security_change_pin_subtitle)
                }
                SecurityMode.PASSWORD -> {
                    txtSecurityMethodSubtitle?.text = getString(R.string.settings_security_method_password)
                    imgSecurityMethodIcon?.setImageResource(R.drawable.ic_edit)
                    dividerChangeCredential?.visibility = View.VISIBLE
                    cardChangeCredential?.visibility = View.VISIBLE
                    txtChangeCredentialTitle?.setText(R.string.settings_security_change_password)
                    txtChangeCredentialSubtitle?.setText(R.string.settings_security_change_password_subtitle)
                }
                SecurityMode.BIOMETRIC -> {
                    txtSecurityMethodSubtitle?.text = getString(R.string.settings_security_method_biometric)
                    imgSecurityMethodIcon?.setImageResource(R.drawable.ic_fingerprint)
                    dividerChangeCredential?.visibility = View.GONE
                    cardChangeCredential?.visibility = View.GONE
                }
                SecurityMode.NONE -> {
                    dividerChangeCredential?.visibility = View.GONE
                    cardChangeCredential?.visibility = View.GONE
                }
            }
        } else {
            dividerSecurityMethod?.visibility = View.GONE
            cardSecurityMethod?.visibility = View.GONE
            dividerChangeCredential?.visibility = View.GONE
            cardChangeCredential?.visibility = View.GONE
            dividerAutoLockTimeout?.visibility = View.GONE
            cardAutoLockTimeout?.visibility = View.GONE
        }

        val timeout = AppSecurityManager.getInstance(this).getLockTimeout()
        txtAutoLockTimeoutSubtitle?.text = when (timeout) {
            AppSecurityManager.TIMEOUT_IMMEDIATELY -> getString(R.string.settings_security_lock_immediately)
            AppSecurityManager.TIMEOUT_ONE_MINUTE -> getString(R.string.settings_security_lock_1min)
            AppSecurityManager.TIMEOUT_FIVE_MINUTES -> getString(R.string.settings_security_lock_5min)
            else -> getString(R.string.settings_security_lock_fresh_open)
        }

        // Keep original visibilities updated for settings search filtering
        fun recordVis(v: View?) {
            if (v != null) originalVisibilities[v] = v.visibility
        }
        recordVis(dividerSecurityMethod)
        recordVis(cardSecurityMethod)
        recordVis(dividerChangeCredential)
        recordVis(cardChangeCredential)
        recordVis(dividerAutoLockTimeout)
        recordVis(cardAutoLockTimeout)
    }

    private fun showLockTimeoutDialog() {
        val layoutRes = if (isTv) R.layout.dialog_lock_frequency_tv else R.layout.dialog_lock_frequency
        val dialogView = LayoutInflater.from(this).inflate(layoutRes, null)

        val secManager = AppSecurityManager.getInstance(this)
        val current = secManager.getLockTimeout()

        val dialog = com.google.android.material.dialog.MaterialAlertDialogBuilder(this, R.style.UFM_Dialog)
            .setView(dialogView)
            .create()

        dialog.window?.setBackgroundDrawable(android.graphics.drawable.ColorDrawable(android.graphics.Color.TRANSPARENT))

        val options = listOf(
            Triple(R.id.btnTimeoutFreshOpen, R.id.checkTimeoutFreshOpen, AppSecurityManager.TIMEOUT_FRESH_OPEN_ONLY),
            Triple(R.id.btnTimeoutImmediately, R.id.checkTimeoutImmediately, AppSecurityManager.TIMEOUT_IMMEDIATELY),
            Triple(R.id.btnTimeout1Min, R.id.checkTimeout1Min, AppSecurityManager.TIMEOUT_ONE_MINUTE),
            Triple(R.id.btnTimeout5Min, R.id.checkTimeout5Min, AppSecurityManager.TIMEOUT_FIVE_MINUTES)
        )

        var defaultFocusView: View? = null

        options.forEach { (btnId, checkId, timeoutVal) ->
            val btn = dialogView.findViewById<View>(btnId)
            val check = dialogView.findViewById<ImageView>(checkId)
            val isSelected = current == timeoutVal
            check?.visibility = if (isSelected) View.VISIBLE else View.GONE
            if (isSelected) {
                defaultFocusView = btn
            }

            btn?.setOnClickListener {
                dialog.dismiss()
                lifecycleScope.launch {
                    secManager.setLockTimeout(timeoutVal)
                    updateSecurityUi(secManager.isSecurityEnabled(), secManager.getSecurityMode())
                }
            }

            if (isTv && btn != null) {
                setupTvCardFocus(btn)
            }
        }

        dialogView.findViewById<View>(R.id.btnCancel)?.setOnClickListener {
            dialog.dismiss()
        }

        dialog.show()

        if (isTv) {
            (defaultFocusView ?: dialogView.findViewById(R.id.btnTimeoutFreshOpen))?.requestFocus()
        }
    }

    private fun setupViewAppearanceSection() {
        if (isTv) return
        val cardViewAppearance = findViewById<View>(R.id.cardViewAppearance) ?: return
        val layoutPresets = findViewById<View>(R.id.layoutViewAppearancePresets)
        val imgChevron = findViewById<ImageView>(R.id.imgExpandViewAppearance)

        cardViewAppearance.setOnClickListener {
            val isExpanded = layoutPresets?.visibility == View.VISIBLE
            layoutPresets?.visibility = if (isExpanded) View.GONE else View.VISIBLE
            imgChevron?.animate()?.rotation(if (isExpanded) 0f else 180f)?.setDuration(200)?.start()
        }

        val presetRows = listOf(
            Triple(R.id.rowPresetListSmall, R.id.btnEditPresetListSmall, ViewMode.LIST_SMALL),
            Triple(R.id.rowPresetListMedium, R.id.btnEditPresetListMedium, ViewMode.LIST_MEDIUM),
            Triple(R.id.rowPresetListLarge, R.id.btnEditPresetListLarge, ViewMode.LIST_LARGE),
            Triple(R.id.rowPresetListXLarge, R.id.btnEditPresetListXLarge, ViewMode.LIST_XLARGE),
            Triple(R.id.rowPresetGridSmall, R.id.btnEditPresetGridSmall, ViewMode.GRID_SMALL),
            Triple(R.id.rowPresetGridMedium, R.id.btnEditPresetGridMedium, ViewMode.GRID_MEDIUM),
            Triple(R.id.rowPresetGridLarge, R.id.btnEditPresetGridLarge, ViewMode.GRID_LARGE)
        )

        for ((rowId, editBtnId, mode) in presetRows) {
            findViewById<View>(rowId)?.setOnClickListener {
                ViewModeManager.save(this, mode)
                updateViewAppearanceUI()
            }
            findViewById<View>(editBtnId)?.setOnClickListener {
                val intent = Intent(this, ViewStyleDetailActivity::class.java).apply {
                    putExtra(ViewStyleDetailActivity.EXTRA_VIEW_MODE, mode.name)
                }
                startActivity(intent)
            }
        }

        findViewById<View>(R.id.rowGridTextPosition)?.setOnClickListener {
            showGridTextPositionDialog()
        }

        updateViewAppearanceUI()
    }

    private fun showGridTextPositionDialog() {
        val options = arrayOf(
            getString(R.string.settings_grid_text_position_below),
            getString(R.string.settings_grid_text_position_overlay)
        )
        val currentPosition = GridTextPositionPreferenceManager.getPosition(this)
        val selectedIndex = if (currentPosition == GridTextPositionPreferenceManager.Position.BELOW) 0 else 1

        MaterialAlertDialogBuilder(this, R.style.UFM_Dialog)
            .setTitle(R.string.settings_grid_text_position_title)
            .setSingleChoiceItems(options, selectedIndex) { dialog, which ->
                val newPosition = if (which == 0) GridTextPositionPreferenceManager.Position.BELOW else GridTextPositionPreferenceManager.Position.OVERLAY
                GridTextPositionPreferenceManager.setPosition(this, newPosition)
                updateViewAppearanceUI()
                updateGridTextPositionSubtitleTv()
                dialog.dismiss()
            }
            .setNegativeButton(R.string.btn_cancel, null)
            .show()
    }

    private fun updateGridTextPositionSubtitleTv() {
        val isBelow = GridTextPositionPreferenceManager.isBelow(this)
        findViewById<TextView>(R.id.txtGridTextPositionSubtitleTv)?.setText(
            if (isBelow) R.string.settings_grid_text_position_below else R.string.settings_grid_text_position_overlay
        )
    }

    private fun updateViewAppearanceUI() {
        if (isTv) return
        val currentMode = ViewModeManager.load(this)

        val currentLabel = when (currentMode) {
            ViewMode.LIST_SMALL -> "List: Small"
            ViewMode.LIST_MEDIUM -> "List: Medium"
            ViewMode.LIST_LARGE -> "List: Large"
            ViewMode.LIST_XLARGE -> "List: Extra Large"
            ViewMode.GRID_SMALL -> "Grid: Small"
            ViewMode.GRID_MEDIUM -> "Grid: Medium"
            ViewMode.GRID_LARGE -> "Grid: Large"
        }
        findViewById<TextView>(R.id.txtViewAppearanceSubtitle)?.text = "Active: $currentLabel"

        val checks = mapOf(
            ViewMode.LIST_SMALL to R.id.checkPresetListSmall,
            ViewMode.LIST_MEDIUM to R.id.checkPresetListMedium,
            ViewMode.LIST_LARGE to R.id.checkPresetListLarge,
            ViewMode.LIST_XLARGE to R.id.checkPresetListXLarge,
            ViewMode.GRID_SMALL to R.id.checkPresetGridSmall,
            ViewMode.GRID_MEDIUM to R.id.checkPresetGridMedium,
            ViewMode.GRID_LARGE to R.id.checkPresetGridLarge
        )
        for ((mode, checkId) in checks) {
            findViewById<View>(checkId)?.visibility = if (mode == currentMode) View.VISIBLE else View.INVISIBLE
        }

        val listModes = listOf(
            ViewMode.LIST_SMALL to R.id.txtSpecsListSmall,
            ViewMode.LIST_MEDIUM to R.id.txtSpecsListMedium,
            ViewMode.LIST_LARGE to R.id.txtSpecsListLarge,
            ViewMode.LIST_XLARGE to R.id.txtSpecsListXLarge
        )
        for ((mode, txtId) in listModes) {
            val style = ViewStyleManager.getListStyle(this, mode)
            findViewById<TextView>(txtId)?.text =
                "${style.thumbnailSizeDp} dp · ${style.primaryTextSizeSp} sp / ${style.secondaryTextSizeSp} sp"
        }

        val gridModes = listOf(
            ViewMode.GRID_SMALL to R.id.txtSpecsGridSmall,
            ViewMode.GRID_MEDIUM to R.id.txtSpecsGridMedium,
            ViewMode.GRID_LARGE to R.id.txtSpecsGridLarge
        )
        for ((mode, txtId) in gridModes) {
            val style = ViewStyleManager.getGridStyle(this, mode)
            findViewById<TextView>(txtId)?.text =
                "${style.targetWidthDp} dp cell · ${style.cardMarginDp} dp gap"
        }

        val isBelow = GridTextPositionPreferenceManager.isBelow(this)
        findViewById<TextView>(R.id.txtGridTextPositionSubtitle)?.setText(
            if (isBelow) R.string.settings_grid_text_position_below else R.string.settings_grid_text_position_overlay
        )
    }
}


