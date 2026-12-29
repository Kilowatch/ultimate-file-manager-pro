package za.kilowatch.ultimatefilemanager.storage

import android.app.Activity
import android.content.Intent
import android.os.Bundle
import android.util.Log
import android.view.View
import androidx.activity.enableEdgeToEdge
import androidx.activity.OnBackPressedCallback
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.updatePadding
import androidx.fragment.app.Fragment
import androidx.lifecycle.lifecycleScope
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.google.android.material.snackbar.Snackbar
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.ensureActive
import kotlin.coroutines.coroutineContext
import kotlin.coroutines.cancellation.CancellationException
import za.kilowatch.ultimatefilemanager.R
import za.kilowatch.ultimatefilemanager.UfmApplication
import za.kilowatch.ultimatefilemanager.network.*
import za.kilowatch.ultimatefilemanager.checksum.*
import za.kilowatch.ultimatefilemanager.settings.ApkExtractPreferenceManager
import za.kilowatch.ultimatefilemanager.util.ApkMetadataExtractor
import za.kilowatch.ultimatefilemanager.util.DeviceUtils
import za.kilowatch.ultimatefilemanager.util.TransferProgressDialogHelper
import android.widget.TextView
import android.widget.Toast
import com.google.android.material.progressindicator.LinearProgressIndicator
import za.kilowatch.ultimatefilemanager.util.TransferConflictHelper
import za.kilowatch.ultimatefilemanager.settings.FontSizeHelper
import za.kilowatch.ultimatefilemanager.settings.LocaleHelper
import za.kilowatch.ultimatefilemanager.settings.SideBySideVideoPreferenceManager
import za.kilowatch.ultimatefilemanager.viewer.FileViewerRouter
import za.kilowatch.ultimatefilemanager.viewer.TwinWindowPlayerFragment
import za.kilowatch.ultimatefilemanager.settings.ThemeHelper
import java.io.File
import java.io.InputStream
import java.io.OutputStream
import android.view.MotionEvent
import android.view.GestureDetector
import androidx.constraintlayout.widget.ConstraintLayout
import androidx.constraintlayout.widget.Guideline
import kotlin.math.abs

/**
 * Twin Window (Dual-pane) Activity.
 * Orchestrates file operations between two panes, which can be Local or Network storage.
 */
class TwinWindowActivity : AppCompatActivity() {

    companion object {
        private const val TAG_TWIN = "TwinWindowActivity"

        /** Optional: pre-seed pane 1 with a specific local path (e.g. from FileBrowserActivity) */
        const val EXTRA_TOP_LOCAL_PATH  = "twin_top_local_path"
        /** Optional: label for the local path pane (e.g. "Internal Storage") */
        const val EXTRA_TOP_LOCAL_LABEL = "twin_top_local_label"
        /** Optional: the current subfolder within the local mount (start here, but root stays correct) */
        const val EXTRA_TOP_LOCAL_INITIAL_PATH = "twin_top_local_initial_path"
        /** Optional: pre-seed pane 1 with a network share ID (e.g. from NetworkBrowserActivity) */
        const val EXTRA_TOP_SHARE_ID    = "twin_top_share_id"
        /** Optional: current subfolder path within the network share (so pane 1 opens at the right place) */
        const val EXTRA_TOP_SHARE_PATH  = "twin_top_share_path"
    }

    override fun attachBaseContext(newBase: android.content.Context) {
        super.attachBaseContext(LocaleHelper.wrap(newBase))
    }

    private var pane1: Fragment? = null
    private var pane2: Fragment? = null

    /**
     * FR-08(c): listens for a volume disappearing from under a pane. Registered for the whole
     * Activity lifetime rather than in `onStart`, so a removal that lands while the app is
     * backgrounded is still seen — the prune is deferred to the next resume rather than lost.
     */
    private var volumeReceiver: android.content.BroadcastReceiver? = null

    override fun onResume() {
        super.onResume()
        // Re-checks unconditionally, which covers three cases in one path: a removal that arrived
        // while this Activity was backgrounded (the receiver deliberately did nothing then), a
        // removal that happened before this Activity existed (process death, or starting Twin
        // Window after the drive was already pulled — no broadcast could reach us), and the
        // ordinary case where there is simply nothing to prune.
        prunePanesOnRemovedVolumes(null)
    }

    override fun onPause() {
        super.onPause()
        za.kilowatch.ultimatefilemanager.storage.LastLocationManager.recordTwinWindow(this)
    }

    private val clipboardListener = FileClipboard.ClipboardChangeListener {
        updateBothPanesPasteFab()
    }

    private fun updateBothPanesPasteFab() {
        (getPane1() as? FileBrowserFragment)?.updatePasteFab()
        (getPane1() as? NetworkBrowserFragment)?.updatePasteFab()
        (getPane2() as? FileBrowserFragment)?.updatePasteFab()
        (getPane2() as? NetworkBrowserFragment)?.updatePasteFab()
    }

    private fun checkTargetReadOnlyAndPrompt(fragment: Fragment): Boolean {
        return when (fragment) {
            is NetworkBrowserFragment -> {
                val share = fragment.getShare()
                val access = za.kilowatch.ultimatefilemanager.network.DestinationWritabilityChecker.peekNetwork(
                    share, fragment.getCurrentPath()
                )
                if (access.isKnownReadOnly) {
                    za.kilowatch.ultimatefilemanager.ui.ReadOnlyDialogHelper.showReadOnlyDialog(this, share, access)
                    true
                } else {
                    false
                }
            }
            is FileBrowserFragment -> {
                val dir = fragment.getCurrentDir()
                val isSpecialLocal = dir is SafFile || dir is RootFile ||
                    SafTreeManager.isSafPath(dir.absolutePath) ||
                    RootShellWrapper.isRootPath(dir.absolutePath) ||
                    ShizukuShellWrapper.canUseShizukuForPath(dir.absolutePath)
                if (isSpecialLocal) return false
                val access = za.kilowatch.ultimatefilemanager.network.DestinationWritabilityChecker.checkLocal(dir)
                if (access.isKnownReadOnly) {
                    za.kilowatch.ultimatefilemanager.ui.ReadOnlyDialogHelper.showReadOnlyDialog(this, null, access)
                    true
                } else {
                    false
                }
            }
            else -> false
        }
    }

    override fun onDestroy() {
        super.onDestroy()
        guidelineAnimator?.cancel()
        guidelineAnimator = null
        FileClipboard.removeListener(clipboardListener)
        volumeReceiver?.let {
            try {
                unregisterReceiver(it)
            } catch (_: Exception) {}
        }
    }

    // Tracks pane 1's original type for restoration after closing the player.
    // Pane 1 can be seeded as either local (default) or network (via intent extras).
    private var pane1IsNetwork: Boolean = false
    private var pane1ShareId: String? = null
    private var pane1SharePath: String = ""
    private var pane1LocalMountPath: String? = null
    private var pane1LocalLabel: String? = null

    private fun isFullStoragePermissionGranted(): Boolean {
        return if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.R) {
            android.os.Environment.isExternalStorageManager()
        } else {
            androidx.core.content.ContextCompat.checkSelfPermission(
                this,
                android.Manifest.permission.READ_EXTERNAL_STORAGE
            ) == android.content.pm.PackageManager.PERMISSION_GRANTED
        }
    }

    private fun isPathAccessible(path: String?): Boolean {
        if (path.isNullOrEmpty()) return false
        if (za.kilowatch.ultimatefilemanager.storage.SafTreeManager.isSaf(this, path)) return true
        if (path == "/" || za.kilowatch.ultimatefilemanager.storage.RootShellWrapper.isRootPath(path)) {
            return za.kilowatch.ultimatefilemanager.settings.RootPreferenceManager.isRootEnabled(this)
        }
        if (isFullStoragePermissionGranted() && java.io.File(path).exists()) return true
        return false
    }

    private fun getDefaultStoragePair(): Pair<Pair<String, String>, Pair<String, String>> {
        val internalPath = android.os.Environment.getExternalStorageDirectory().absolutePath
        val internalLabel = getString(R.string.storage_internal)

        if (isFullStoragePermissionGranted() && java.io.File(internalPath).canRead()) {
            return Pair(Pair(internalPath, internalLabel), Pair(internalPath, internalLabel))
        }

        // If all files permission is not granted, check for available SAF storages
        val safLocations = za.kilowatch.ultimatefilemanager.storage.SafLocationRepository.getLocations(this)
        if (safLocations.isNotEmpty()) {
            val loc1 = safLocations.first()
            val loc2 = safLocations.getOrNull(1) ?: loc1
            val path1 = "saf://${loc1.id}"
            val path2 = "saf://${loc2.id}"
            return Pair(Pair(path1, loc1.displayName), Pair(path2, loc2.displayName))
        }

        return Pair(Pair(internalPath, internalLabel), Pair(internalPath, internalLabel))
    }


    private var selectedPaneIndex: Int = 1 // 1 or 2

    private var isVerticalSplitMode: Boolean = false
    private var guidelineAnimator: android.animation.ValueAnimator? = null
    private var currentTransferConnection: AutoCloseable? = null // raw TCP connection — close() kills SMB socket instantly

    private val storagePickerLauncher = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
        if (result.resultCode == Activity.RESULT_OK) {
            val data = result.data ?: return@registerForActivityResult
            val isNetwork = data.getBooleanExtra("is_network", false)
            val isApps = data.getBooleanExtra("is_apps", false)
            
            if (isNetwork) {
                val shareId = data.getStringExtra("share_id") ?: return@registerForActivityResult
                // Remember pane 2 choice so it is restored on next launch
                if (selectedPaneIndex == 2) {
                    za.kilowatch.ultimatefilemanager.settings.TwinWindowPreferenceManager
                        .savePane2Selection(this, "network", shareId = shareId)
                }
                // Track pane 1 type so restorePane(1) can restore correctly
                if (selectedPaneIndex == 1) {
                    pane1IsNetwork = true
                    pane1ShareId = shareId
                    pane1SharePath = intent.getStringExtra(EXTRA_TOP_SHARE_PATH) ?: ""
                }
                setupNetworkPane(selectedPaneIndex, shareId, requestInitialFocus = true)
            } else if (isApps) {
                if (selectedPaneIndex == 2) {
                    za.kilowatch.ultimatefilemanager.settings.TwinWindowPreferenceManager
                        .savePane2Selection(this, "apps")
                }
                setupAppPane(selectedPaneIndex)
            } else {
                val path = data.getStringExtra("result_selected_local_path") 
                           ?: data.getStringExtra(FileBrowserActivity.EXTRA_MOUNT_PATH) 
                           ?: return@registerForActivityResult
                val label = data.getStringExtra(FileBrowserActivity.EXTRA_STORAGE_LABEL) ?: "Storage"
                // Remember pane 2 choice so it is restored on next launch
                if (selectedPaneIndex == 2) {
                    za.kilowatch.ultimatefilemanager.settings.TwinWindowPreferenceManager
                        .savePane2Selection(this, "local", path = path, label = label)
                }
                setupLocalPane(selectedPaneIndex, path, label, requestInitialFocus = true)
            }
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        ThemeHelper.applyTheme(this)
        super.onCreate(null)
        FileClipboard.addListener(clipboardListener)
        
        val isTv = DeviceUtils.isTvDevice(this)
        val isVerticalSplit = za.kilowatch.ultimatefilemanager.settings.TwinWindowPreferenceManager.isVerticalSplit(this)
        isVerticalSplitMode = isVerticalSplit

        val layoutId = if (isTv && isVerticalSplit) {
            R.layout.activity_twin_window_tv
        } else if (isTv && !isVerticalSplit) {
            R.layout.activity_twin_window_horizontal_tv
        } else if (isVerticalSplit) {
            R.layout.activity_twin_window_vertical
        } else {
            R.layout.activity_twin_window
        }
        setContentView(layoutId)

        if (!isTv) {
            val savedRatio = za.kilowatch.ultimatefilemanager.settings.TwinWindowPreferenceManager.getSplitRatio(this, isVerticalSplit)
            applyGuidelineRatioImmediate(savedRatio)
            setupDividerResize(isVerticalSplit)
        }

        val root = findViewById<View>(android.R.id.content)
        ViewCompat.setOnApplyWindowInsetsListener(root) { view, insets ->
            val bars = insets.getInsets(WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.ime())
            view.updatePadding(left = bars.left, top = bars.top, right = bars.right, bottom = bars.bottom)
            
            val imeVisible = insets.isVisible(WindowInsetsCompat.Type.ime())
            val p1Id = R.id.pane1
            val p2Id = R.id.pane2
            
            val pane1 = findViewById<View>(p1Id)
            val pane2 = findViewById<View>(p2Id)
            val divider = findViewById<View>(R.id.divider)
            val dividerHandle = findViewById<View>(R.id.dividerHandle)

            if (imeVisible && pane1 != null && pane2 != null && divider != null) {
                val focus = currentFocus
                if (focus != null) {
                    if (isViewInPane(focus, pane2)) {
                        pane1.visibility = View.GONE
                        divider.visibility = View.GONE
                        dividerHandle?.visibility = View.GONE
                        pane2.visibility = View.VISIBLE
                    } else if (isViewInPane(focus, pane1)) {
                        pane2.visibility = View.GONE
                        divider.visibility = View.GONE
                        dividerHandle?.visibility = View.GONE
                        pane1.visibility = View.VISIBLE
                    }
                }
            } else if (pane1 != null && pane2 != null && divider != null) {
                pane1.visibility = View.VISIBLE
                pane2.visibility = View.VISIBLE
                divider.visibility = View.VISIBLE
                dividerHandle?.visibility = View.VISIBLE
            }
            
            insets
        }
        registerVolumeReceiver()

        // Initialize panes — pane 1 can be seeded by the caller, pane 2 restores last selection
        val defaultStorages = getDefaultStoragePair()
        val defaultPane1 = defaultStorages.first
        val defaultPane2 = defaultStorages.second

        val topLocalPath  = intent.getStringExtra(EXTRA_TOP_LOCAL_PATH)
        val topLocalLabel = intent.getStringExtra(EXTRA_TOP_LOCAL_LABEL)
        val topLocalInitialPath = intent.getStringExtra(EXTRA_TOP_LOCAL_INITIAL_PATH) ?: ""
        val topShareId    = intent.getStringExtra(EXTRA_TOP_SHARE_ID)
        val topSharePath  = intent.getStringExtra(EXTRA_TOP_SHARE_PATH) ?: ""

        when {
            topLocalPath != null && isPathAccessible(topLocalPath) -> {
                pane1IsNetwork = false
                val validLabel = topLocalLabel ?: defaultPane1.second
                val validInit = if (topLocalInitialPath.isNotEmpty() && isPathAccessible(topLocalInitialPath)) topLocalInitialPath else ""
                setupLocalPane(1, topLocalPath, validLabel, validInit, requestInitialFocus = true)
            }
            topShareId   != null && isShareValid(topShareId) -> {
                pane1IsNetwork = true
                pane1ShareId = topShareId
                pane1SharePath = topSharePath
                setupNetworkPane(1, topShareId, topSharePath, requestInitialFocus = true)
            }
            else                 -> {
                pane1IsNetwork = false
                setupLocalPane(1, defaultPane1.first, defaultPane1.second, requestInitialFocus = true)
            }
        }

        // Restore pane 2's last remembered storage selection.
        // Fallback to default storage if the saved path is not accessible (SD card removed or permission missing)
        // or if a network share ID was saved but is now unavailable — keeping the UX clean.
        val p2PrefsManager = za.kilowatch.ultimatefilemanager.settings.TwinWindowPreferenceManager
        val p2Type        = p2PrefsManager.getPane2Type(this)
        val p2Path        = p2PrefsManager.getPane2LocalPath(this)
        val p2Label       = p2PrefsManager.getPane2LocalLabel(this)
        val p2ShareId     = p2PrefsManager.getPane2ShareId(this)
        val p2InitialPath = p2PrefsManager.getPane2InitialPath(this) ?: ""
        val p2PathValid   = isPathAccessible(p2Path)
        val p2InitValid   = if (p2Type == "network") p2InitialPath.isNotEmpty() else isPathAccessible(p2InitialPath)
        val p2ShareValid  = p2ShareId != null && isShareValid(p2ShareId)
        val resetUnreachableTvPane2 = intent.getBooleanExtra(LastLocationManager.EXTRA_RESET_UNREACHABLE_TV_PANE2, false)
        if (resetUnreachableTvPane2) {
            intent.removeExtra(LastLocationManager.EXTRA_RESET_UNREACHABLE_TV_PANE2)
        }

        when {
            p2Type == "network" && p2ShareValid && !resetUnreachableTvPane2 -> {
                setupNetworkPane(2, p2ShareId!!, if (p2InitValid) p2InitialPath else "", requestInitialFocus = false)
            }
            p2Type == "network" && resetUnreachableTvPane2 -> {
                p2PrefsManager.savePane2Selection(this, "local", path = defaultPane2.first, label = defaultPane2.second)
                setupLocalPane(2, defaultPane2.first, defaultPane2.second, "", requestInitialFocus = false)
                window.decorView.post {
                    if (!isFinishing && !isDestroyed) {
                        android.widget.Toast.makeText(this, R.string.tv_twin_pane_reset_toast, android.widget.Toast.LENGTH_LONG).show()
                    }
                }
            }
            p2Type == "apps"                         -> setupAppPane(2)
            p2Type == "local" && p2PathValid          -> setupLocalPane(2, p2Path!!, p2Label ?: defaultPane2.second, if (p2InitValid) p2InitialPath else "", requestInitialFocus = false)
            else                                     -> setupLocalPane(2, defaultPane2.first, defaultPane2.second, "", requestInitialFocus = false)
        }

        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                val focusedFragment = getFocusedFragment()
                if (focusedFragment is TwinWindowPlayerFragment) {
                    focusedFragment.onClosePlayer?.invoke()
                    return
                }
                if (dispatchBackPressToFragment(focusedFragment)) {
                    return
                }

                // When pressing back from Twin Window and the focused pane is at root,
                // navigate back to the main Storage screen (Main Menu).
                val intent = Intent(this@TwinWindowActivity, StorageBrowserActivity::class.java)
                intent.flags = Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_NEW_TASK
                startActivity(intent)
                finish()
            }
        })
    }

    override fun onStop() {
        super.onStop()
        // Snapshot pane 2's storage identity AND current subfolder so both are restored on next
        // launch. savePane2Selection() is normally called by storagePickerLauncher, but TV users
        // often keep the default Internal Storage and navigate sub-folders without ever touching
        // the Drive Picker — in that case p2Path is never saved and onCreate()'s else-fallback
        // ignores the saved p2InitialPath. Writing both values here fixes that gap.
        val prefs = za.kilowatch.ultimatefilemanager.settings.TwinWindowPreferenceManager
        val defaultPane2 = getDefaultStoragePair().second
        when (val f = getPane2()) {
            is FileBrowserFragment -> {
                prefs.savePane2InitialPath(this, f.getCurrentDir().absolutePath)
                prefs.savePane2Selection(
                    this, "local",
                    path  = f.getRootPath().ifEmpty { defaultPane2.first },
                    label = f.getStorageLabel().ifEmpty { defaultPane2.second }
                )
            }
            is NetworkBrowserFragment -> {
                val share = f.getShare()
                val rawPath = f.getCurrentPath().trimStart('/')
                val shareName = share.remotePath.trimStart('/')
                // For share-mode, remotePath is already in the repo — save path as-is (relative).
                // For server-mode, include share name prefix so first-navigation can extract it.
                val savedPath = if (share.isServerMode) {
                    val strippedPath = if (rawPath.startsWith("$shareName/")) {
                        rawPath.removePrefix("$shareName/")
                    } else if (rawPath == shareName) {
                        ""
                    } else {
                        rawPath
                    }
                    if (strippedPath.isEmpty()) shareName else "$shareName/$strippedPath"
                } else {
                    rawPath
                }
                android.util.Log.d("AfterVideo", "onStop savePane2: rawPath='$rawPath' savedPath='$savedPath' serverMode=${share.isServerMode} shareId=${share.id}")
                prefs.savePane2InitialPath(this, savedPath)
                prefs.savePane2Selection(this, "network", shareId = share.id)
            }
            else -> { /* AppBrowser — no sub-path to save */ }
        }
    }

    private fun isViewInPane(view: View, pane: View): Boolean {
        var current: android.view.ViewParent? = view.parent
        while (current != null) {
            if (current === pane) return true
            current = current.parent
        }
        return false
    }

    private fun isShareValid(shareId: String): Boolean {
        if (shareId.isEmpty()) return false
        val repoShare = za.kilowatch.ultimatefilemanager.network.NetworkShareRepository.getInstance(this).getById(shareId)
        if (repoShare != null) return true
        val onlineShare = za.kilowatch.ultimatefilemanager.network.OnlineStorageRepository.getInstance(this).getById(shareId)
        if (onlineShare != null) return true
        val pairedDev = za.kilowatch.ultimatefilemanager.network.PairingManager.getInstance(this).getPairedDevice(shareId)
        if (pairedDev != null) return true
        return false
    }

    private fun setupLocalPane(index: Int, path: String, label: String, initialPath: String = "", requestInitialFocus: Boolean = false) {
        val defaultStorages = getDefaultStoragePair()
        val defaultForPane = if (index == 1) defaultStorages.first else defaultStorages.second

        val isPathValid = isPathAccessible(path)
        val validPath = if (isPathValid) path else defaultForPane.first
        val validLabel = if (isPathValid) label else defaultForPane.second

        val validInit = if (isPathAccessible(initialPath)) initialPath else ""

        if (index == 1) {
            pane1IsNetwork = false
            pane1ShareId = null
            pane1SharePath = validInit
            pane1LocalMountPath = validPath
            pane1LocalLabel = validLabel
        }

        // Both panes show their back button so the user can navigate/exit from either side.
        val fragment = FileBrowserFragment.newInstance(validPath, validLabel, isTwinWindow = true, hideBack = false, initialPath = validInit, requestInitialFocus = requestInitialFocus)
        fragment.onStoragePickerRequested = {
            selectedPaneIndex = index
            launchStoragePicker()
        }
        fragment.onActionRequested = { action -> onActionRequested(fragment, action) }
        fragment.onNavigateAtRoot = { showInPaneRootPicker(index) }
        // Apps-switch button only appears on the left (source) pane for local storage
        if (index == 1) {
            fragment.onSwitchToApps = { setupAppPane(1) }
        }
        fragment.onMediaFileSelected = { file ->
            handleMediaFileSelected(index, file.absolutePath, file.name, null, null)
        }
        fragment.onCloseTwinWindow = {
            val closePath = fragment.getCurrentDir().absolutePath
            android.util.Log.d("TPath", "Close twin window (local): index=$index mountPath='${fragment.getRootPath()}' currentDir='$closePath'")
            val rootMount = fragment.getRootPath()
            val isClosingRoot = rootMount == "/" ||
                za.kilowatch.ultimatefilemanager.storage.RootShellWrapper.isRootPath(closePath)
            val intent = Intent(this, FileBrowserActivity::class.java).apply {
                putExtra(FileBrowserActivity.EXTRA_MOUNT_PATH, rootMount)
                putExtra(FileBrowserActivity.EXTRA_STORAGE_LABEL, fragment.getStorageLabel())
                putExtra(FileBrowserActivity.EXTRA_STORAGE_ID, fragment.getStorageId())
                putExtra(FileBrowserActivity.EXTRA_STORAGE_TYPE, if (isClosingRoot) "ROOT" else fragment.getStorageType())
                putExtra(FileBrowserActivity.EXTRA_IS_ROOT_STORAGE, isClosingRoot)
                putExtra(FileBrowserActivity.EXTRA_INITIAL_PATH, closePath)
                flags = Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_NEW_TASK
            }
            startActivity(intent)
            finish()
        }
        replacePane(index, fragment)
    }

    private fun setupNetworkPane(index: Int, shareId: String, initialPath: String = "", requestInitialFocus: Boolean = false) {
        val defaultForPane = if (index == 1) getDefaultStoragePair().first else getDefaultStoragePair().second

        if (!isShareValid(shareId)) {
            setupLocalPane(index, defaultForPane.first, defaultForPane.second, requestInitialFocus = requestInitialFocus)
            return
        }

        val fragment = NetworkBrowserFragment.newInstance(shareId, initialPath = initialPath, isTwinWindow = true, requestInitialFocus = requestInitialFocus)
        fragment.onInvalidShare = {
            setupLocalPane(index, defaultForPane.first, defaultForPane.second, requestInitialFocus = requestInitialFocus)
        }
        fragment.onStoragePickerRequested = {
            selectedPaneIndex = index
            launchStoragePicker()
        }
        fragment.onActionRequested = { action -> onActionRequested(fragment, action) }
        fragment.onNavigateAtRoot = { showInPaneRootPicker(index) }
        fragment.onExitToMainMenu = { showInPaneRootPicker(index) }
        fragment.onMediaFileSelected = { networkFile ->
            val liveShare = fragment.getShare()
            val remotePath = liveShare?.remotePath ?: ""
            handleMediaFileSelected(index, networkFile.path, networkFile.name, shareId, null, remotePath)
        }
        fragment.onCloseTwinWindow = {
            val liveShare = fragment.getShare()
            // In server-mode SMB, the fragment's share.remotePath holds the active SMB share name
            // (e.g. "/Share") and getCurrentPath() is relative to that share root (e.g. "/Camera").
            // NetworkBrowserActivity expects EXTRA_INITIAL_PATH to be the full path with the share
            // name as the first segment (e.g. "Share/Camera") so it can re-derive the share name
            // on first navigation. Without this reconstruction, the share name is dropped and the
            // subfolder name (e.g. "Camera") is mistakenly used as the SMB share name.
            // IMPORTANT: getCurrentPath() may already include the share name (e.g. "PrivateDL/MM")
            // when the twin window was initialised with a path containing the share name.
            // Strip any existing share name prefix before reconstructing, to avoid duplication.
            val rawPath = fragment.getCurrentPath().trimStart('/')
            val initialPath = if (liveShare.isServerMode) {
                val shareName = liveShare.remotePath.trimStart('/')
                val stripped = if (rawPath.startsWith("$shareName/")) {
                    rawPath.removePrefix("$shareName/")
                } else if (rawPath == shareName) {
                    ""
                } else {
                    rawPath
                }
                if (stripped.isEmpty()) shareName else "$shareName/$stripped"
            } else {
                rawPath
            }
            android.util.Log.d("TPath", "Close twin window (network): index=$index share.id=${liveShare.id} serverMode=${liveShare.isServerMode} rawPath='$rawPath' initialPath='$initialPath'")
            val intent = Intent(this, NetworkBrowserActivity::class.java).apply {
                putExtra(NetworkBrowserActivity.EXTRA_SHARE_ID, liveShare.id)
                putExtra(NetworkBrowserActivity.EXTRA_STORAGE_LABEL, liveShare.name)
                putExtra(NetworkBrowserActivity.EXTRA_INITIAL_PATH, initialPath)
                flags = Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_NEW_TASK
            }
            startActivity(intent)
            finish()
        }
        replacePane(index, fragment)
    }

    private fun showInPaneRootPicker(index: Int) {
        val picker = TwinPaneRootPickerFragment.newInstance(index).apply {
            onLocalSelected = { path, label ->
                if (index == 2) {
                    za.kilowatch.ultimatefilemanager.settings.TwinWindowPreferenceManager
                        .savePane2Selection(this@TwinWindowActivity, "local", path = path, label = label)
                }
                setupLocalPane(index, path, label, requestInitialFocus = true)
            }
            onNetworkSelected = { shareId ->
                if (index == 2) {
                    za.kilowatch.ultimatefilemanager.settings.TwinWindowPreferenceManager
                        .savePane2Selection(this@TwinWindowActivity, "network", shareId = shareId)
                }
                if (index == 1) {
                    pane1IsNetwork = true
                    pane1ShareId = shareId
                    pane1SharePath = ""
                }
                setupNetworkPane(index, shareId, requestInitialFocus = true)
            }
            onAppsSelected = {
                if (index == 2) {
                    za.kilowatch.ultimatefilemanager.settings.TwinWindowPreferenceManager
                        .savePane2Selection(this@TwinWindowActivity, "apps")
                }
                setupAppPane(index)
            }
            onCloseTwinWindow = {
                val intent = Intent(this@TwinWindowActivity, StorageBrowserActivity::class.java).apply {
                    flags = Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_NEW_TASK
                }
                startActivity(intent)
                finish()
            }
        }
        replacePane(index, picker)
    }

    private fun setupAppPane(index: Int) {
        val fragment = AppBrowserFragment.newInstance(isTwinWindow = true)
        fragment.onStoragePickerRequested = {
            selectedPaneIndex = index
            launchStoragePicker()
        }
        fragment.onActionRequested = { action -> onActionRequested(fragment, action) }
        // Back button restores the local file browser for this pane
        fragment.onNavigateBack = {
            val defaultForPane = if (index == 1) getDefaultStoragePair().first else getDefaultStoragePair().second
            setupLocalPane(index, defaultForPane.first, defaultForPane.second, requestInitialFocus = true)
        }
        replacePane(index, fragment)
    }


    private fun replacePane(index: Int, fragment: Fragment) {
        val paneId = if (index == 1) R.id.pane1 else R.id.pane2

        if (index == 1) pane1 = fragment else pane2 = fragment

        supportFragmentManager.beginTransaction()
            .replace(paneId, fragment)
            .commit()
    }

    private fun handleMediaFileSelected(index: Int, filePath: String, fileName: String, shareId: String?, provider: String?, remotePath: String = "") {
        if (!SideBySideVideoPreferenceManager.isEnabled(this)) {
            if (shareId != null) {
                // Network file — route to UFMPlayerActivity instead of local FileViewerRouter
                val share = za.kilowatch.ultimatefilemanager.network.NetworkShareRepository.getInstance(this).getById(shareId)
                if (share != null) {
                    val currentPane = getPaneFragment(index)
                    val playlist = if (currentPane is za.kilowatch.ultimatefilemanager.network.NetworkBrowserFragment) {
                        currentPane.getSortedFiles().filter {
                            val x = it.name.substringAfterLast('.', "").lowercase()
                            FileViewerRouter.isAudio(x) || FileViewerRouter.isVideo(x)
                        }.map { it.path }
                    } else null

                    val cacheKey = if (!playlist.isNullOrEmpty()) {
                        za.kilowatch.ultimatefilemanager.viewer.PlaylistCache.put(playlist)
                    } else null

                    val intent = Intent(this, za.kilowatch.ultimatefilemanager.viewer.UFMPlayerActivity::class.java).apply {
                        putExtra("shareId", shareId)
                        putExtra(za.kilowatch.ultimatefilemanager.network.NetworkBrowserActivity.EXTRA_REMOTE_PATH, remotePath)
                        putExtra("shareHost", share.host)
                        putExtra("shareName", share.name)
                        putExtra("initialPath", filePath)
                        if (cacheKey != null) {
                            putExtra("playlistCacheKey", cacheKey)
                        }
                    }
                    startActivity(intent)
                    return
                }
            }
            val file = java.io.File(filePath)
            if (file.exists()) {
                FileViewerRouter.openFile(this, file)
            }
            return
        }

        val otherIndex = if (index == 1) 2 else 1
        val otherFragment = getPaneFragment(otherIndex)
        var otherIsPlayingUnmuted = false
        if (otherFragment is TwinWindowPlayerFragment && otherFragment.hasPlayer) {
            if (otherFragment.isPlaying) {
                otherIsPlayingUnmuted = true
            }
        }

        if (otherIsPlayingUnmuted) {
            showAudioConflictDialog { muteNew ->
                replacePaneWithPlayer(index, filePath, fileName, shareId, provider, muteNew, remotePath)
            }
        } else {
            replacePaneWithPlayer(index, filePath, fileName, shareId, provider, false, remotePath)
        }
    }

    private fun showAudioConflictDialog(onResult: (muteNew: Boolean) -> Unit) {
        val isTv = za.kilowatch.ultimatefilemanager.util.DeviceUtils.isTvDevice(this)
        val layoutRes = if (isTv) R.layout.dialog_support_message_tv else R.layout.dialog_support_message
        val dialogView = layoutInflater.inflate(layoutRes, null)
        val imgIcon = dialogView.findViewById<android.widget.ImageView>(R.id.imgDialogIcon)
        val txtTitle = dialogView.findViewById<TextView>(R.id.txtDialogTitle)
        val txtMessage = dialogView.findViewById<TextView>(R.id.txtDialogMessage)
        val btnPositive = dialogView.findViewById<com.google.android.material.button.MaterialButton>(R.id.btnDialogPositive)
        val btnNegative = dialogView.findViewById<com.google.android.material.button.MaterialButton>(R.id.btnDialogNegative)

        imgIcon?.setImageResource(R.drawable.ic_audio)
        txtTitle?.setText(R.string.audio_conflict_title)
        txtMessage?.setText(R.string.audio_conflict_message)
        btnPositive?.setText(R.string.ok)
        btnNegative?.visibility = View.VISIBLE
        btnNegative?.setText(R.string.player_mute)

        val dialog = MaterialAlertDialogBuilder(this, R.style.UFM_Dialog)
            .setView(dialogView)
            .setCancelable(false)
            .create()

        btnPositive?.setOnClickListener {
            dialog.dismiss()
            onResult(false)
        }

        btnNegative?.setOnClickListener {
            dialog.dismiss()
            onResult(true)
        }

        dialog.show()
        dialog.window?.setBackgroundDrawable(android.graphics.drawable.ColorDrawable(android.graphics.Color.TRANSPARENT))
    }

    private fun replacePaneWithPlayer(index: Int, filePath: String, fileName: String, shareId: String?, provider: String?, startMuted: Boolean, remotePath: String = "") {
        // Save the current pane's state before replacing it with the player,
        // so restorePane can correctly restore the pane after the player closes.
        val exitingFragment = getPaneFragment(index)
        val prefs = za.kilowatch.ultimatefilemanager.settings.TwinWindowPreferenceManager
        val internalPath = android.os.Environment.getExternalStorageDirectory().absolutePath
        if (exitingFragment is za.kilowatch.ultimatefilemanager.network.NetworkBrowserFragment) {
            val netFrag = exitingFragment
            val liveShare = netFrag.getShare()
            // Normalise the current path: strip any existing share name prefix first,
            // then reconstruct with the canonical share name. This avoids duplicating
            // the share name when getCurrentPath() already contains it (e.g. from the
            // twin window initial path like "PrivateDL/MM").
            val rawPath = netFrag.getCurrentPath().trimStart('/')
            val shareName = liveShare.remotePath.trimStart('/')
            // For server-mode, the path needs the share name prefix so the first-navigation
            // logic can extract it on restore (repo has remotePath=""). For share-mode,
            // remotePath is already set in the repo, so save the path as-is (relative).
            val canonPath = if (liveShare.isServerMode) {
                val strippedPath = if (rawPath.startsWith("$shareName/")) {
                    rawPath.removePrefix("$shareName/")
                } else if (rawPath == shareName) {
                    ""
                } else {
                    rawPath
                }
                if (strippedPath.isEmpty()) shareName else "$shareName/$strippedPath"
            } else {
                rawPath
            }
            if (index == 2) {
                android.util.Log.d("AfterVideo", "replacePaneWithPlayer(2): saving path='$canonPath' shareId=${liveShare.id} rawPath='$rawPath' serverMode=${liveShare.isServerMode}")
                prefs.savePane2InitialPath(this, canonPath)
                prefs.savePane2Selection(this, "network", shareId = liveShare.id)
            } else {
                pane1IsNetwork = true
                pane1ShareId = liveShare.id
                pane1SharePath = canonPath
                android.util.Log.d("AfterVideo", "replacePaneWithPlayer(1): saving path='$canonPath' shareId=${liveShare.id}")
            }
        } else if (exitingFragment is za.kilowatch.ultimatefilemanager.storage.FileBrowserFragment) {
            val localFrag = exitingFragment
            val localPath = localFrag.getCurrentDir().absolutePath
            val mountPath = localFrag.getRootPath()
            val mountLabel = localFrag.getStorageLabel()
            if (index == 2) {
                prefs.savePane2InitialPath(this, localPath)
                prefs.savePane2Selection(this, "local", path = mountPath.ifEmpty { getDefaultStoragePair().second.first }, label = mountLabel.ifEmpty { getDefaultStoragePair().second.second })
            } else {
                pane1IsNetwork = false
                pane1SharePath = localPath
                pane1LocalMountPath = mountPath
                pane1LocalLabel = mountLabel
                android.util.Log.d("AfterVideo", "replacePaneWithPlayer(1-local): saving path='$localPath' mount='$mountPath'")
            }
            android.util.Log.d("AfterVideo", "replacePaneWithPlayer($index-local): saving path='$localPath'")
        }
        val ext = fileName.substringAfterLast(".").lowercase()
        val isVideo = FileViewerRouter.isVideo(ext) || !FileViewerRouter.isAudio(ext)
        val fragment = TwinWindowPlayerFragment.newInstance(
            filePath = filePath,
            fileName = fileName,
            isVideo = isVideo,
            paneIndex = index,
            startMuted = startMuted,
            shareId = shareId,
            remotePath = remotePath
        )
        fragment.onClosePlayer = {
            android.util.Log.d("AfterVideo", "onClosePlayer called: index=$index shareId=$shareId remotePath=$remotePath pane1IsNetwork=$pane1IsNetwork pane1ShareId=$pane1ShareId")
            collapsePanes()
            restorePane(index)
        }
        fragment.onToggleFullscreen = { paneIdx, fullscreen ->
            if (fullscreen) {
                expandPane(paneIdx)
            } else {
                collapsePanes()
            }
        }
        replacePane(index, fragment)
    }

    private fun expandPane(paneIndex: Int) {
        val targetPercent = if (paneIndex == 1) 1f else 0f
        findViewById<View>(R.id.dividerHandle)?.visibility = View.GONE
        findViewById<View>(R.id.divider)?.visibility = View.GONE
        animateGuideline(targetPercent)
    }

    private fun collapsePanes() {
        findViewById<View>(R.id.divider)?.visibility = View.VISIBLE
        findViewById<View>(R.id.dividerHandle)?.visibility = View.VISIBLE
        val target = if (!DeviceUtils.isTvDevice(this)) {
            za.kilowatch.ultimatefilemanager.settings.TwinWindowPreferenceManager.getSplitRatio(this, isVerticalSplitMode)
        } else {
            TwinWindowSplitPolicy.DEFAULT_RATIO
        }
        animateGuideline(target)
    }

    /**
     * Closes pane [index] and promotes the surviving pane to the full window (FR-06).
     *
     * Reached only through FR-08(c) — a volume removed outside the app while a pane is browsing
     * it. Twin Window has no eject entry point (FR-13 excludes it), so this never runs while the
     * user is driving the window, which is what makes closing a pane out from under them
     * acceptable here and nowhere else.
     *
     * `expandPane` takes the *surviving* index, not the closed one: it maps index 1 to a
     * guideline at 1f (pane 1 fills the window) and index 2 to 0f (pane 2 fills it), and both
     * the vertical and horizontal twin layouts constrain their panes off the same guideline, so
     * the one call works for either orientation.
     *
     * The removal is an async `commit()` rather than `commitNow()` deliberately. FR-08(c)
     * explicitly covers a removal that arrives while the app is backgrounded, and `commitNow()`
     * throws `IllegalStateException` once state has been saved. Hiding the container makes the
     * brief window before the transaction executes invisible instead of leaving a half-drawn
     * pane, and the fragment field is nulled so [getPane1]/[getPane2] report no pane once the
     * removal has run.
     */
    private fun closePane(index: Int) {
        val closingPaneId = if (index == 1) R.id.pane1 else R.id.pane2
        val survivingIndex = if (index == 1) 2 else 1

        supportFragmentManager.findFragmentById(closingPaneId)?.let { fragment ->
            supportFragmentManager.beginTransaction().remove(fragment).commit()
        }
        if (index == 1) pane1 = null else pane2 = null

        findViewById<View>(closingPaneId)?.visibility = View.GONE
        expandPane(survivingIndex)
    }

    /**
     * FR-08(c): closes whatever pane is showing a volume that has gone away.
     *
     * [removedPath] is the path the OS named in the broadcast, when there was one; it is
     * authoritative and lets the pane be matched without guessing. It is null on the `onResume`
     * re-check, which has to fall back to asking whether the mount is still there.
     *
     * While the Activity is not started nothing is done at all — not even the prune. FR-08(c)'s
     * backgrounded clause allows the removal to proceed and requires the explanation to appear
     * when the user next looks, and deferring the whole action is what makes that work: closing a
     * pane or finishing the Activity while it is invisible would consume the removal with no way
     * to report it, and `onResume` re-runs this to do the work in the foreground.
     */
    private fun prunePanesOnRemovedVolumes(removedPath: String?) {
        if (!lifecycle.currentState.isAtLeast(androidx.lifecycle.Lifecycle.State.STARTED)) {
            Log.d(TAG_TWIN, "Volume removal received while not started; deferring to onResume")
            return
        }

        // The broadcast says *which* volume went; the onResume re-check does not, so it has to
        // ask the filesystem. That stat is a blocking syscall against a card that has just
        // failed — the exact case this path exists for, and the one where it is slowest — so it
        // runs off the main thread, with the pruning applied back on it.
        if (removedPath == null) {
            // The roots are read here, on the main thread: FragmentManager access is not
            // thread-safe. Only the stat itself is offloaded.
            val roots = listOf(1 to localPaneRoot(getPane1()), 2 to localPaneRoot(getPane2()))
            lifecycleScope.launch {
                val affected = withContext(Dispatchers.IO) {
                    roots.mapNotNull { (index, root) ->
                        if (root != null && !File(root).exists()) index else null
                    }
                }
                if (affected.isNotEmpty()) closePanesForRemoval(affected)
            }
            return
        }

        val affected = mutableListOf<Int>()
        if (isPaneOnVolume(getPane1(), removedPath)) affected.add(1)
        if (isPaneOnVolume(getPane2(), removedPath)) affected.add(2)
        if (affected.isEmpty()) return
        closePanesForRemoval(affected)
    }

    /** Applies the pane pruning decided by [prunePanesOnRemovedVolumes]. Runs on the main thread. */
    private fun closePanesForRemoval(affected: List<Int>) {
        if (affected.size == 2) {
            // Both panes were on it, so FR-06's Twin Window destination — collapse to the
            // surviving pane — has no survivor to collapse to. Fall back to the Main Menu, which
            // is what the other containers do when the last surface on a volume is closed.
            Log.i(TAG_TWIN, "Both panes were on the removed volume; returning to the Main Menu")
            Toast.makeText(
                this,
                getString(R.string.twin_window_storage_unavailable_exit),
                Toast.LENGTH_LONG
            ).show()
            val intent = Intent(this, StorageBrowserActivity::class.java).apply {
                flags = Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_NEW_TASK
            }
            startActivity(intent)
            finish()
            return
        }

        val closedIndex = affected.first()
        Log.i(TAG_TWIN, "Volume removed; closing pane $closedIndex")
        closePane(closedIndex)
        Toast.makeText(
            this,
            getString(R.string.twin_window_storage_unavailable_closed),
            Toast.LENGTH_LONG
        ).show()
    }

    /**
     * The pane's root when it is a local pane on removable media, else null.
     *
     * Network and cloud panes hold no local volume, so they are never affected — which is also
     * why the `is FileBrowserFragment` test is the whole of that case rather than a per-type list.
     * [UsbEjectManager.isRemovablePath] excludes internal storage and SAF trees, so a drive going
     * away can never close a pane that was never on it.
     *
     * Main thread only: reads the fragment's state.
     */
    private fun localPaneRoot(fragment: Fragment?): String? {
        if (fragment !is FileBrowserFragment) return null
        val root = fragment.getRootPath()
        if (root.isEmpty()) return null
        if (!UsbEjectManager.isRemovablePath(this, root)) return null
        return root
    }

    /** Pure path comparison against a volume the broadcast named. Main thread only. */
    private fun isPaneOnVolume(fragment: Fragment?, removedPath: String): Boolean {
        val root = localPaneRoot(fragment) ?: return false
        return root == removedPath || root.startsWith("$removedPath/")
    }

    private fun registerVolumeReceiver() {
        val filter = android.content.IntentFilter().apply {
            addAction(Intent.ACTION_MEDIA_UNMOUNTED)
            addAction(Intent.ACTION_MEDIA_EJECT)
            addAction(Intent.ACTION_MEDIA_REMOVED)
            // An unsafe yank. The sibling of ACTION_MEDIA_REMOVED, and the case where a pane is
            // most likely to be sitting on a volume that is already gone.
            addAction(Intent.ACTION_MEDIA_BAD_REMOVAL)
            addDataScheme("file")
        }
        volumeReceiver = object : android.content.BroadcastReceiver() {
            override fun onReceive(context: android.content.Context?, intent: Intent?) {
                prunePanesOnRemovedVolumes(intent?.data?.path)
            }
        }
        // These are protected system broadcasts, so the Android 14 export flag is not strictly
        // required here — but the rest of the app registers this same media filter through the
        // guarded form (RecentsChangeWatcher, NetworkBrowserActivity, NetworkFileAdapter), and
        // this was the one place that did not.
        try {
            if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.TIRAMISU) {
                registerReceiver(volumeReceiver, filter, android.content.Context.RECEIVER_NOT_EXPORTED)
            } else {
                registerReceiver(volumeReceiver, filter)
            }
        } catch (e: Exception) {
            Log.w(TAG_TWIN, "Failed to register volume receiver: ${e.message}")
        }
    }

    private fun applyGuidelineRatioImmediate(ratio: Float) {
        val guideline = findViewById<Guideline>(R.id.splitGuideline) ?: return
        val params = guideline.layoutParams as? ConstraintLayout.LayoutParams ?: return
        params.guidePercent = ratio
        guideline.layoutParams = params
    }

    private fun animateGuideline(targetPercent: Float) {
        val guideline = findViewById<Guideline>(R.id.splitGuideline) ?: return
        guidelineAnimator?.cancel()
        val params = guideline.layoutParams as? ConstraintLayout.LayoutParams ?: return
        val start = params.guidePercent
        val animator = android.animation.ValueAnimator.ofFloat(start, targetPercent)
        animator.duration = 300
        animator.addUpdateListener { anim ->
            val p = guideline.layoutParams as? ConstraintLayout.LayoutParams ?: return@addUpdateListener
            p.guidePercent = anim.animatedValue as Float
            guideline.layoutParams = p
        }
        animator.addListener(object : android.animation.AnimatorListenerAdapter() {
            override fun onAnimationEnd(animation: android.animation.Animator) {
                if (guidelineAnimator === animator) {
                    guidelineAnimator = null
                }
            }

            override fun onAnimationCancel(animation: android.animation.Animator) {
                if (guidelineAnimator === animator) {
                    guidelineAnimator = null
                }
            }
        })
        guidelineAnimator = animator
        animator.start()
    }

    private fun restorePane(index: Int) {
        val prefs = za.kilowatch.ultimatefilemanager.settings.TwinWindowPreferenceManager
        val defaultStorages = getDefaultStoragePair()
        val defaultForPane = if (index == 1) defaultStorages.first else defaultStorages.second

        val p2Type = prefs.getPane2Type(this)
        val p2Path = prefs.getPane2LocalPath(this)
        val p2Label = prefs.getPane2LocalLabel(this)
        val p2ShareId = prefs.getPane2ShareId(this)
        val p2InitialPath = prefs.getPane2InitialPath(this) ?: ""
        val p2PathValid = isPathAccessible(p2Path)
        android.util.Log.d("AfterVideo", "restorePane: index=$index p2Type=$p2Type p2ShareId=$p2ShareId p2InitialPath=$p2InitialPath pane1IsNetwork=$pane1IsNetwork pane1ShareId=$pane1ShareId")

        if (index == 1) {
            // Restore pane 1 to its saved type and path
            if (pane1IsNetwork && pane1ShareId != null) {
                android.util.Log.d("AfterVideo", "restorePane(1): restoring network share id=$pane1ShareId path=$pane1SharePath")
                setupNetworkPane(1, pane1ShareId!!, pane1SharePath, requestInitialFocus = true)
            } else {
                val mountToRestore = pane1LocalMountPath ?: defaultForPane.first
                val labelToRestore = pane1LocalLabel ?: defaultForPane.second
                val initToRestore = if (isPathAccessible(pane1SharePath)) pane1SharePath else ""
                android.util.Log.d("AfterVideo", "restorePane(1): restoring local path=$initToRestore mount=$mountToRestore")
                setupLocalPane(1, mountToRestore, labelToRestore, initialPath = initToRestore, requestInitialFocus = true)
            }
        } else {
            android.util.Log.d("AfterVideo", "restorePane(2): type=$p2Type shareId=$p2ShareId initPath=$p2InitialPath")
            when {
                p2Type == "network" && p2ShareId != null -> setupNetworkPane(2, p2ShareId, p2InitialPath, requestInitialFocus = true)
                p2Type == "apps" -> setupAppPane(2)
                p2Type == "local" && p2PathValid -> setupLocalPane(2, p2Path!!, p2Label ?: defaultForPane.second, p2InitialPath, requestInitialFocus = true)
                else -> setupLocalPane(2, defaultForPane.first, defaultForPane.second, p2InitialPath, requestInitialFocus = true)
            }
        }
    }

    private fun getPaneFragment(index: Int): Fragment? {
        return if (index == 1) getPane1() else getPane2()
    }

    private fun setupDividerResize(isVerticalSplit: Boolean) {
        val handle = findViewById<View>(R.id.dividerHandle) ?: return
        val guideline = findViewById<Guideline>(R.id.splitGuideline) ?: return
        val container = guideline.parent as? View ?: return
        val touchSlop = android.view.ViewConfiguration.get(this).scaledTouchSlop
        val minPanePx = (56 * resources.displayMetrics.density).toInt()

        var suppressDragForGesture = false
        val gestureDetector = android.view.GestureDetector(
            this,
            object : android.view.GestureDetector.SimpleOnGestureListener() {
                override fun onDoubleTap(e: MotionEvent): Boolean {
                    suppressDragForGesture = true
                    animateGuideline(TwinWindowSplitPolicy.DEFAULT_RATIO)
                    za.kilowatch.ultimatefilemanager.settings.TwinWindowPreferenceManager.setSplitRatio(
                        this@TwinWindowActivity,
                        isVerticalSplit,
                        TwinWindowSplitPolicy.DEFAULT_RATIO
                    )
                    return true
                }
            }
        )

        handle.setOnTouchListener(object : View.OnTouchListener {
            private var startCoord = 0f
            private var startRatio = TwinWindowSplitPolicy.DEFAULT_RATIO
            private var isDragging = false

            override fun onTouch(v: View, event: MotionEvent): Boolean {
                if (event.actionMasked == MotionEvent.ACTION_DOWN) {
                    suppressDragForGesture = false
                }
                if (gestureDetector.onTouchEvent(event)) {
                    isDragging = false
                    return true
                }
                if (suppressDragForGesture) {
                    if (event.actionMasked == MotionEvent.ACTION_UP || event.actionMasked == MotionEvent.ACTION_CANCEL) {
                        suppressDragForGesture = false
                        v.parent?.requestDisallowInterceptTouchEvent(false)
                    }
                    return true
                }

                when (event.actionMasked) {
                    MotionEvent.ACTION_DOWN -> {
                        guidelineAnimator?.cancel()
                        startCoord = if (isVerticalSplit) event.rawX else event.rawY
                        startRatio = (guideline.layoutParams as? ConstraintLayout.LayoutParams)?.guidePercent
                            ?: TwinWindowSplitPolicy.DEFAULT_RATIO
                        isDragging = false
                        v.parent?.requestDisallowInterceptTouchEvent(true)
                        return true
                    }
                    MotionEvent.ACTION_MOVE -> {
                        val currentCoord = if (isVerticalSplit) event.rawX else event.rawY
                        val deltaPx = currentCoord - startCoord
                        if (!isDragging && abs(deltaPx) > touchSlop) {
                            isDragging = true
                        }
                        if (isDragging) {
                            val containerSize = if (isVerticalSplit) container.width else container.height
                            val (minRatio, maxRatio) = TwinWindowSplitPolicy.computeBounds(containerSize, minPanePx)
                            val newRatio = TwinWindowSplitPolicy.applyDragDelta(
                                startRatio = startRatio,
                                deltaPx = deltaPx,
                                containerSizePx = containerSize,
                                minRatio = minRatio,
                                maxRatio = maxRatio
                            )
                            applyGuidelineRatioImmediate(newRatio)
                        }
                        return true
                    }
                    MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                        v.parent?.requestDisallowInterceptTouchEvent(false)
                        if (isDragging) {
                            val finalRatio = (guideline.layoutParams as? ConstraintLayout.LayoutParams)?.guidePercent
                                ?: TwinWindowSplitPolicy.DEFAULT_RATIO
                            za.kilowatch.ultimatefilemanager.settings.TwinWindowPreferenceManager.setSplitRatio(
                                this@TwinWindowActivity,
                                isVerticalSplit,
                                finalRatio
                            )
                            isDragging = false
                        } else if (event.actionMasked == MotionEvent.ACTION_UP) {
                            v.performClick()
                        }
                        return true
                    }
                }
                return false
            }
        })
    }

    override fun onConfigurationChanged(newConfig: android.content.res.Configuration) {
        super.onConfigurationChanged(newConfig)
        if (DeviceUtils.isTvDevice(this)) return
        val guideline = findViewById<Guideline>(R.id.splitGuideline) ?: return
        val container = guideline.parent as? View ?: return
        container.post {
            if (isFinishing || isDestroyed) return@post
            val current = (guideline.layoutParams as? ConstraintLayout.LayoutParams)?.guidePercent ?: return@post
            if (current <= 0f || current >= 1f) return@post
            val containerSize = if (isVerticalSplitMode) container.width else container.height
            val minPanePx = (56 * resources.displayMetrics.density).toInt()
            val (minRatio, maxRatio) = TwinWindowSplitPolicy.computeBounds(containerSize, minPanePx)
            val clamped = TwinWindowSplitPolicy.clampRatio(current, minRatio, maxRatio)
            if (clamped != current) {
                applyGuidelineRatioImmediate(clamped)
            }
        }
    }

    private fun launchStoragePicker() {
        val intent = Intent(this, StorageBrowserActivity::class.java).apply {
            putExtra(FileBrowserActivity.EXTRA_PICKER_MODE, true)
            putExtra(StorageBrowserActivity.EXTRA_DRIVE_PICKER, true)
        }
        storagePickerLauncher.launch(intent)
    }

    // --- Unified File Operations (Called by Fragments) ---

    fun onActionRequested(sourceFragment: Fragment, action: String) {
        val targetFragment = if (sourceFragment === getPane1()) getPane2() else getPane1()
        if (targetFragment == null) return
        if (action == "refresh_icons") {
            when (targetFragment) {
                is FileBrowserFragment -> targetFragment.refreshVisibleIcons()
                is NetworkBrowserFragment -> targetFragment.refreshVisibleIcons()
            }
            return
        }
        if (targetFragment is TwinPaneRootPickerFragment && (action == "copy" || action == "move")) {
            Toast.makeText(this, R.string.twin_root_picker_select_dest_toast, Toast.LENGTH_SHORT).show()
            return
        }

        val sourceFiles = getSelectedItems(sourceFragment)
        if (sourceFiles.isEmpty()) return

        when (action) {
            "copy" -> {
                if (checkTargetReadOnlyAndPrompt(targetFragment)) return
                showConfirmDialog(sourceFiles, targetFragment, isMove = false)
            }
            "move" -> {
                if (checkTargetReadOnlyAndPrompt(targetFragment)) return
                showConfirmDialog(sourceFiles, targetFragment, isMove = true)
            }
            "delete" -> {
                if (checkTargetReadOnlyAndPrompt(sourceFragment)) return
                showDeleteConfirm(sourceFiles, sourceFragment)
            }
            "compare" -> showTwinCompare(sourceFiles, targetFragment)
        }
    }

    private fun toUfmFileSource(item: Any, fragment: Fragment): UfmFileSource? {
        return when (item) {
            is File -> LocalFileSource(item)
            is NetworkFile -> {
                val share = (fragment as? NetworkBrowserFragment)?.getShare()
                if (share != null) NetworkFileSource(share, item) else null
            }
            else -> null
        }
    }

    private fun showTwinCompare(sourceFiles: List<Any>, targetFragment: Fragment) {
        val targetFiles = getSelectedItems(targetFragment).filter { item ->
            when (item) {
                is File -> !item.isDirectory
                is NetworkFile -> !item.isDirectory
                else -> false
            }
        }
        val sourceFragment = (if (targetFragment === getPane1()) getPane2() else getPane1()) ?: return
        val validSourceFiles = sourceFiles.filter { item ->
            when (item) {
                is File -> !item.isDirectory
                is NetworkFile -> !item.isDirectory
                else -> false
            }
        }

        if (validSourceFiles.size == 1 && targetFiles.size == 1) {
            val src1 = toUfmFileSource(validSourceFiles[0], sourceFragment)
            val src2 = toUfmFileSource(targetFiles[0], targetFragment)
            if (src1 != null && src2 != null) {
                FileCompareDialogFragment.newInstance(src1, src2)
                    .show(supportFragmentManager, FileCompareDialogFragment.TAG)
                return
            }
        } else if (validSourceFiles.size == 2) {
            val src1 = toUfmFileSource(validSourceFiles[0], sourceFragment)
            val src2 = toUfmFileSource(validSourceFiles[1], sourceFragment)
            if (src1 != null && src2 != null) {
                FileCompareDialogFragment.newInstance(src1, src2)
                    .show(supportFragmentManager, FileCompareDialogFragment.TAG)
                return
            }
        }

        Snackbar.make(findViewById(android.R.id.content), getString(R.string.checksum_compare_select_hint), Snackbar.LENGTH_LONG).show()
    }

    private fun getSelectedItems(fragment: Fragment): List<Any> {
        return if (fragment is FileBrowserFragment) {
            fragment.getSelectedFiles()
        } else if (fragment is NetworkBrowserFragment) {
            fragment.getSelectedFiles()
        } else if (fragment is AppBrowserFragment) {
            fragment.getSelectedFiles()
        } else {
            emptyList()
        }
    }

    private fun showConfirmDialog(files: List<Any>, target: Fragment, isMove: Boolean) {
        val actionLabel = if (isMove) getString(R.string.action_move) else getString(R.string.action_copy)
        val destName = getDestName(target)
        val message = getString(R.string.actionlabel_filessize_items_to_destname, actionLabel, files.size, destName)
        val isTv = za.kilowatch.ultimatefilemanager.util.DeviceUtils.isTvDevice(this)

        val layoutRes = if (isTv) R.layout.dialog_support_message_tv else R.layout.dialog_support_message
        val dialogView = layoutInflater.inflate(layoutRes, null)
        val imgIcon = dialogView.findViewById<android.widget.ImageView>(R.id.imgDialogIcon)
        val txtTitle = dialogView.findViewById<TextView>(R.id.txtDialogTitle)
        val txtMessage = dialogView.findViewById<TextView>(R.id.txtDialogMessage)
        val btnPositive = dialogView.findViewById<com.google.android.material.button.MaterialButton>(R.id.btnDialogPositive)
        val btnNegative = dialogView.findViewById<com.google.android.material.button.MaterialButton>(R.id.btnDialogNegative)

        imgIcon?.setImageResource(if (isMove) R.drawable.ic_move else R.drawable.ic_copy)
        txtTitle?.text = actionLabel
        txtMessage?.text = message
        btnPositive?.text = actionLabel
        btnNegative?.visibility = View.VISIBLE
        btnNegative?.setText(R.string.cancel)

        val dialog = MaterialAlertDialogBuilder(this, R.style.UFM_Dialog)
            .setView(dialogView)
            .create()

        btnPositive?.setOnClickListener {
            dialog.dismiss()
            performTransfer(files, target, isMove)
        }

        btnNegative?.setOnClickListener {
            dialog.dismiss()
        }

        dialog.show()
        dialog.window?.setBackgroundDrawable(android.graphics.drawable.ColorDrawable(android.graphics.Color.TRANSPARENT))
    }

    private fun getDestName(fragment: Fragment): String {
        return if (fragment is FileBrowserFragment) {
            fragment.getCurrentDir().name.ifEmpty { "Storage" }
        } else if (fragment is NetworkBrowserFragment) {
            fragment.getCurrentPath().substringAfterLast("/", getString(R.string.root))
        } else {
            getString(R.string.destination_1)
        }
    }

    private fun showDeleteConfirm(files: List<Any>, source: Fragment) {
        val srcShare = (source as? za.kilowatch.ultimatefilemanager.network.NetworkBrowserFragment)?.getShare()
        val shareId = srcShare?.id
        val hasProtected = files.any { item ->
            when (item) {
                is java.io.File -> {
                    za.kilowatch.ultimatefilemanager.settings.ProtectedFilesManager.isOrContainsProtected(this, item.absolutePath)
                }
                is za.kilowatch.ultimatefilemanager.network.NetworkFile -> {
                    za.kilowatch.ultimatefilemanager.settings.ProtectedFilesManager.isOrContainsProtected(this, item.path, shareId)
                }
                else -> false
            }
        }
        if (hasProtected) {
            val isTv = za.kilowatch.ultimatefilemanager.util.DeviceUtils.isTvDevice(this)
            za.kilowatch.ultimatefilemanager.settings.ProtectedFilesManager.showProtectedDeleteDialog(this, isTv)
            return
        }

        val netShare = (source as? za.kilowatch.ultimatefilemanager.network.NetworkBrowserFragment)?.getShare()
        val localFiles = files.filterIsInstance<java.io.File>()
        val netFiles = files.filterIsInstance<za.kilowatch.ultimatefilemanager.network.NetworkFile>()

        if (netShare != null && netFiles.isNotEmpty()) {
            val allFolders = netFiles.all { it.isDirectory }
            val folderClassification = za.kilowatch.ultimatefilemanager.recycle.FolderDeleteRulesManager
                .classifyNetworkItems(this, netShare.id, netFiles) { it.path }

            if (allFolders && za.kilowatch.ultimatefilemanager.recycle.RecycleBinSettingsManager.isPromptFolderOrContentsEnabled(this)) {
                val contentsClassification = za.kilowatch.ultimatefilemanager.recycle.FolderDeleteRulesManager
                    .classifyNetworkFoldersContents(this, netShare.id, netFiles) { it.path }
                za.kilowatch.ultimatefilemanager.recycle.DeleteFlowDialogHelper.showFolderOrContentsChoiceDialog(
                    context = this,
                    singleFolderName = if (netFiles.size == 1) netFiles.first().name else null,
                    folderCount = netFiles.size,
                    folderClassification = folderClassification,
                    contentsClassification = contentsClassification,
                    onDeleteFolders = { performDelete(netFiles, source) },
                    onDeleteContentsOnly = {
                        lifecycleScope.launch(Dispatchers.IO) {
                            val children = za.kilowatch.ultimatefilemanager.recycle.DeleteFlowDialogHelper
                                .listNetworkFolderChildren(netShare, netFiles)
                            withContext(Dispatchers.Main) {
                                if (children.isEmpty()) {
                                    showPremiumSnackbar(getString(R.string.delete_contents_already_empty))
                                } else {
                                    performDelete(children, source)
                                }
                            }
                        }
                    }
                )
                return
            }

            za.kilowatch.ultimatefilemanager.recycle.DeleteFlowDialogHelper.showDeleteConfirmDialog(
                context = this,
                classification = folderClassification,
                folderCount = netFiles.count { it.isDirectory },
                fileCount = netFiles.count { !it.isDirectory },
                singleItemName = if (netFiles.size == 1) netFiles.first().name else null,
                onConfirm = { forcePermanent -> performDelete(netFiles, source, forcePermanent) }
            )
            return
        }

        if (localFiles.isNotEmpty()) {
            val allFolders = localFiles.all { it.isDirectory }
            val folderClassification = za.kilowatch.ultimatefilemanager.recycle.FolderDeleteRulesManager
                .classifyLocalItems(this, localFiles) { it.absolutePath }

            if (allFolders && za.kilowatch.ultimatefilemanager.recycle.RecycleBinSettingsManager.isPromptFolderOrContentsEnabled(this)) {
                val contentsClassification = za.kilowatch.ultimatefilemanager.recycle.FolderDeleteRulesManager
                    .classifyLocalFoldersContents(this, localFiles) { it.absolutePath }
                za.kilowatch.ultimatefilemanager.recycle.DeleteFlowDialogHelper.showFolderOrContentsChoiceDialog(
                    context = this,
                    singleFolderName = if (localFiles.size == 1) localFiles.first().name else null,
                    folderCount = localFiles.size,
                    folderClassification = folderClassification,
                    contentsClassification = contentsClassification,
                    onDeleteFolders = { performDelete(localFiles, source) },
                    onDeleteContentsOnly = {
                        lifecycleScope.launch(Dispatchers.IO) {
                            val children = za.kilowatch.ultimatefilemanager.recycle.DeleteFlowDialogHelper
                                .listLocalFolderChildren(this@TwinWindowActivity, localFiles)
                            withContext(Dispatchers.Main) {
                                if (children.isEmpty()) {
                                    showPremiumSnackbar(getString(R.string.delete_contents_already_empty))
                                } else {
                                    performDelete(children, source)
                                }
                            }
                        }
                    }
                )
                return
            }

            za.kilowatch.ultimatefilemanager.recycle.DeleteFlowDialogHelper.showDeleteConfirmDialog(
                context = this,
                classification = folderClassification,
                folderCount = localFiles.count { it.isDirectory },
                fileCount = localFiles.count { !it.isDirectory },
                singleItemName = if (localFiles.size == 1) localFiles.first().name else null,
                onConfirm = { forcePermanent -> performDelete(localFiles, source, forcePermanent) }
            )
        }
    }

    private fun performDelete(items: List<Any>, source: Fragment, forcePermanent: Boolean = false) {
        val folderName = if (items.size == 1 && items[0] is java.io.File && (items[0] as java.io.File).isDirectory) (items[0] as java.io.File).name else ""
        val srcShare = (source as? za.kilowatch.ultimatefilemanager.network.NetworkBrowserFragment)?.getShare()
        val isNetwork = srcShare != null

        val isIndexed = if (isNetwork) {
            false
        } else {
            val firstItem = items.firstOrNull()
            if (firstItem is java.io.File) {
                val (storageId, _, _) = za.kilowatch.ultimatefilemanager.indexing.IndexingRepository.resolveStorageForPath(firstItem.absolutePath)
                UfmApplication.indexingRepository.isStorageFullyIndexed(storageId) && !UfmApplication.indexingRepository.hasUserDeclinedIndexing(storageId)
            } else false
        }

        val progressDialog = za.kilowatch.ultimatefilemanager.indexing.IndexingUiHelper.showDeletionProgressDialog(this, folderName, isIndexing = isIndexed)

        lifecycleScope.launch(Dispatchers.IO) {
            try {
                val summary = if (srcShare != null) {
                    za.kilowatch.ultimatefilemanager.recycle.DeleteFlowDialogHelper.deleteNetworkItemsWithRules(
                        this@TwinWindowActivity,
                        srcShare,
                        items.filterIsInstance<za.kilowatch.ultimatefilemanager.network.NetworkFile>(),
                        forcePermanent = forcePermanent
                    )
                } else {
                    za.kilowatch.ultimatefilemanager.recycle.DeleteFlowDialogHelper.deleteLocalItemsWithRules(
                        this@TwinWindowActivity,
                        items.filterIsInstance<java.io.File>(),
                        forcePermanent = forcePermanent
                    )
                }

                withContext(Dispatchers.Main) {
                    refreshFragment(getPane1())
                    refreshFragment(getPane2())
                    val msg = za.kilowatch.ultimatefilemanager.recycle.DeleteFlowDialogHelper
                        .formatSummaryMessage(this@TwinWindowActivity, summary)
                    if (summary.movedTrashIds.isNotEmpty()) {
                        za.kilowatch.ultimatefilemanager.recycle.RecycleBinUndoHelper.showUndoSnackbar(
                            anchorView = findViewById(android.R.id.content),
                            lifecycleOwner = this@TwinWindowActivity,
                            movedIds = summary.movedTrashIds,
                            message = msg,
                            onRestored = {
                                if (!isFinishing && !isDestroyed) {
                                    refreshFragment(getPane1())
                                    refreshFragment(getPane2())
                                }
                            }
                        )
                    } else {
                        showPremiumSnackbar(msg)
                    }
                }
            } finally {
                withContext(Dispatchers.Main) {
                    progressDialog.dismiss()
                }
            }
        }
    }

    private fun performTransfer(
        files: List<Any>,
        target: Fragment,
        isMove: Boolean,
        overrideSrcShare: NetworkShare? = null,
        onCompleted: ((succeeded: Boolean) -> Unit)? = null
    ) {
        var isCancelled = false
        val outcomeTracker = za.kilowatch.ultimatefilemanager.util.TransferOutcomeTracker()
        val targetIsLocal = target is FileBrowserFragment
        val targetIsDir = if (targetIsLocal) (target as FileBrowserFragment).getCurrentDir() else null
        val targetNetShare = if (!targetIsLocal) (target as NetworkBrowserFragment).getShare() else null
        val targetNetPath = if (!targetIsLocal) (target as NetworkBrowserFragment).getCurrentPath() else null
        val sourceFragment = if (target === getPane1()) getPane2() else getPane1()
        val srcShare = overrideSrcShare
            ?: (sourceFragment as? NetworkBrowserFragment)?.getShare()
            ?: (files.firstOrNull() as? NetworkFile)?.let {
                val shareId = (sourceFragment as? NetworkBrowserFragment)?.arguments?.getString("share_id")
                    ?: FileClipboard.remoteEntries.firstOrNull()?.sourceShareId
                    ?: ""
                if (shareId.isNotEmpty()) {
                    za.kilowatch.ultimatefilemanager.network.NetworkShareRepository.getInstance(this@TwinWindowActivity).getById(shareId)
                        ?: za.kilowatch.ultimatefilemanager.network.OnlineStorageRepository.getInstance(this@TwinWindowActivity).getById(shareId)?.toNetworkShare()
                } else null
            }

        val totalFiles = files.size
        val fileCounter = IntArray(1) { 0 }

        val isTv = za.kilowatch.ultimatefilemanager.util.DeviceUtils.isTvDevice(this@TwinWindowActivity)
        val layoutRes = if (isTv) R.layout.dialog_transfer_progress_tv else R.layout.dialog_transfer_progress
        val dialogView = layoutInflater.inflate(layoutRes, null)
        val txtTitle = dialogView.findViewById<TextView>(R.id.txtProgressTitle)
        val txtFiles = dialogView.findViewById<TextView>(R.id.txtProgressFiles)
        val txtCurrentFile = dialogView.findViewById<TextView>(R.id.txtProgressCurrentFile)
        val txtSize = dialogView.findViewById<TextView>(R.id.txtProgressSize)
        val txtSpeed = dialogView.findViewById<TextView>(R.id.txtProgressSpeed)
        val progressFile = dialogView.findViewById<LinearProgressIndicator>(R.id.progressFile)

        txtTitle.text = if (isMove) getString(R.string.moving_files) else getString(R.string.copying_files_1)
        txtFiles.text = getString(R.string.item_0_totalfiles, totalFiles)

        val helper = TransferProgressDialogHelper(this@TwinWindowActivity, dialogView, isTv)

        val dialog = MaterialAlertDialogBuilder(this@TwinWindowActivity, R.style.UFM_Dialog)
            .setView(dialogView)
            .setCancelable(false)
            .create()

        dialog.show()
        dialog.window?.setBackgroundDrawable(android.graphics.drawable.ColorDrawable(android.graphics.Color.TRANSPARENT))
        helper.attachCancelButton(dialog) {
            isCancelled = true
            runCatching { currentTransferConnection?.close() }
            currentTransferConnection = null
        }

        val twinTaskId = za.kilowatch.ultimatefilemanager.tasks.BackgroundTaskRegistry.register(
            type = if (isMove) {
                za.kilowatch.ultimatefilemanager.tasks.BackgroundTaskType.MOVE
            } else {
                za.kilowatch.ultimatefilemanager.tasks.BackgroundTaskType.COPY
            },
            title = if (isMove) getString(R.string.moving_files) else getString(R.string.copying_files_1),
            totalItems = totalFiles,
            supportsPause = false,
            supportsResume = false,
            onCancel = {
                isCancelled = true
                runCatching { currentTransferConnection?.close() }
                currentTransferConnection = null
            }
        )

        var speedLastBytes = 0L
        var speedLastMs = android.os.SystemClock.elapsedRealtime()

        val onProgress: (String, Long, Long, Int, Int) -> Unit = { fileName, copied, total, index, totalCount ->
            za.kilowatch.ultimatefilemanager.tasks.BackgroundTaskRegistry.updateProgress(
                taskId = twinTaskId,
                currentItemName = fileName,
                itemsProcessed = fileCounter[0],
                totalItems = totalFiles,
                bytesProcessed = if (totalFiles <= 1) copied else null,
                totalBytes = if (totalFiles <= 1) total else null
            )
            runOnUiThread {
                if (isFinishing || isDestroyed) return@runOnUiThread
                runCatching {
                    txtFiles.text = getString(R.string.item_index_totalcount, fileCounter[0], totalFiles)
                    txtCurrentFile.text = fileName
                    if (total > 0) {
                        val percent = ((copied * 100L) / total).toInt().coerceIn(0, 100)
                        progressFile.isIndeterminate = false
                        progressFile.progress = percent
                        val copiedMb = copied / (1024 * 1024)
                        val totalMb = total / (1024 * 1024)
                        txtSize.text = getString(R.string.copiedmb_mb_totalmb_mb_percent, copiedMb.toString(), totalMb.toString(), percent)
                    } else {
                        progressFile.isIndeterminate = true
                        txtSize.setText(R.string.processing)
                    }

                    val nowMs = android.os.SystemClock.elapsedRealtime()
                    val deltaMs = nowMs - speedLastMs
                    if (copied == 0L) {
                        speedLastBytes = 0L
                        speedLastMs = nowMs
                        txtSpeed?.text = ""
                        helper.updateSpeed(0.0)
                    } else if (deltaMs >= 500L) {
                        val deltaBytes = copied - speedLastBytes
                        if (deltaBytes > 0) {
                            val mbps = (deltaBytes.toDouble() / (deltaMs / 1000.0)) / (1024.0 * 1024.0)
                            txtSpeed?.text = getString(R.string.transfer_speed_mbs, mbps)
                            helper.updateSpeed(mbps)
                        }
                        speedLastBytes = copied
                        speedLastMs = nowMs
                    }
                }
            }
        }

        lifecycleScope.launch(Dispatchers.IO) {
            try {
                    if (target is FileBrowserFragment) {
                        val destDir = target.getCurrentDir()
                        val storageId = target.getStorageId()
                        val storageType = target.getStorageType()
                        val applyToAllRef = booleanArrayOf(false)
                        var globalAction: za.kilowatch.ultimatefilemanager.util.TransferConflictHelper.ConflictAction? = null
                        
                        val db = za.kilowatch.ultimatefilemanager.indexing.UfmIndexingDatabase.getInstance(this@TwinWindowActivity)
                        val dao = db.fileIndexDao()
                        val metadataExtractor = za.kilowatch.ultimatefilemanager.indexing.MetadataExtractor(this@TwinWindowActivity)
                        val pendingIndices = mutableListOf<za.kilowatch.ultimatefilemanager.indexing.FileIndex>()

                        suspend fun flushIndices() {
                            if (pendingIndices.isNotEmpty()) {
                                dao.insertAll(pendingIndices.toList())
                                pendingIndices.clear()
                            }
                        }

                        suspend fun processItem(item: Any, currentDestPath: String) {
                            if (isCancelled) throw kotlinx.coroutines.CancellationException()
                            val itemName = itemBaseName(item)
                            val actualItem = if (item is AppItem) File(item.sourceDir) else item
                            
                            val isDestSaf = za.kilowatch.ultimatefilemanager.storage.SafTreeManager.isSafPath(currentDestPath) ||
                                            za.kilowatch.ultimatefilemanager.storage.SafTreeManager.hasTreePermissionForPath(this@TwinWindowActivity, currentDestPath)
                            val isSrcSaf = actualItem is za.kilowatch.ultimatefilemanager.storage.SafFile ||
                                           (actualItem is File && (za.kilowatch.ultimatefilemanager.storage.SafTreeManager.isSafPath(actualItem.absolutePath) ||
                                           za.kilowatch.ultimatefilemanager.storage.SafTreeManager.hasTreePermissionForPath(this@TwinWindowActivity, actualItem.absolutePath)))

                            val destBase = if (isDestSaf) {
                                za.kilowatch.ultimatefilemanager.storage.SafFile(
                                    currentDestPath,
                                    itemName,
                                    (actualItem as? File)?.isDirectory ?: (actualItem as? NetworkFile)?.isDirectory ?: false
                                )
                            } else if (za.kilowatch.ultimatefilemanager.storage.ShizukuShellWrapper.canUseShizukuForPath(currentDestPath)) {
                                za.kilowatch.ultimatefilemanager.storage.ShizukuFile(currentDestPath, itemName, true)
                            } else {
                                File(currentDestPath, itemName)
                            }

                            if (actualItem is File) {
                                // ── AppItem special case ────────────────────────────────────────
                                // sourceDir points to the APK *directory* on modern Android
                                // (e.g. /data/app/com.foo~xyz/). We must copy ONLY base.apk from
                                // that directory and rename it to "{AppName}.apk" — never recurse
                                // into the directory, as that would expose base.apk / split_config.*
                                // with their raw system filenames.
                                if (item is AppItem) {
                                    val useXapk = item.splitSourceDirs.isNotEmpty() || item.hasObb
                                    val finalDest = za.kilowatch.ultimatefilemanager.util.TransferConflictHelper.uniqueLocalFile(File(currentDestPath), itemName, this@TwinWindowActivity)

                                    fileCounter[0]++
                                    try {
                                        if (!useXapk) {
                                            // ── Simple APK: copy base.apk → AppName.apk ──────────────
                                            val src = File(item.sourceDir)
                                            val apkFile = if (src.isDirectory) {
                                                src.listFiles()?.firstOrNull { it.name == "base.apk" }
                                                    ?: src.listFiles()?.firstOrNull { it.extension == "apk" }
                                            } else src

                                            if (apkFile != null) {
                                                val writtenFile = za.kilowatch.ultimatefilemanager.util.TransferConflictHelper.copyLocalToLocalAtomic(
                                                    apkFile, finalDest,
                                                    za.kilowatch.ultimatefilemanager.util.TransferConflictHelper.ConflictAction.KEEP_BOTH
                                                ) { c, t -> onProgress(itemName, c, t, fileCounter[0], totalFiles) }
                                                if (storageId.isNotEmpty() && !UfmApplication.indexingRepository.hasUserDeclinedIndexing(storageId)) {
                                                    pendingIndices.add(metadataExtractor.extractMetadata(writtenFile, storageId, storageType, za.kilowatch.ultimatefilemanager.indexing.MetadataExtractor.HashAlgorithm.NONE))
                                                    if (pendingIndices.size >= 50) flushIndices()
                                                }
                                                outcomeTracker.recordSuccess()
                                            } else {
                                                outcomeTracker.recordFailure(itemName, java.io.FileNotFoundException("APK not found: ${item.sourceDir}"))
                                            }
                                        } else {
                                            // ── XAPK: zip base.apk + splits + OBBs + manifest ────────
                                            withContext(Dispatchers.IO) {
                                                val outStream = if (isDestSaf) {
                                                    za.kilowatch.ultimatefilemanager.storage.SafTreeManager.createFile(this@TwinWindowActivity, currentDestPath, finalDest.name)
                                                    za.kilowatch.ultimatefilemanager.storage.SafTreeManager.openOutputStream(this@TwinWindowActivity, finalDest.absolutePath)
                                                        ?: throw java.io.IOException("Cannot open SAF output stream for ${finalDest.absolutePath}")
                                                } else {
                                                    java.io.FileOutputStream(finalDest)
                                                }
                                                java.util.zip.ZipOutputStream(outStream).use { zip ->
                                                    fun addEntry(src: File, entryName: String) {
                                                        val stream = za.kilowatch.ultimatefilemanager.util.LocalFileErrorClassifier.openLocalInputStreamOrNull(src)
                                                            ?: return
                                                        stream.use { inp ->
                                                            zip.putNextEntry(java.util.zip.ZipEntry(entryName))
                                                            inp.copyTo(zip)
                                                            zip.closeEntry()
                                                        }
                                                    }

                                                    // base.apk
                                                    val srcDir = File(item.sourceDir)
                                                    val baseApk = if (srcDir.isDirectory)
                                                        srcDir.listFiles()?.firstOrNull { it.name == "base.apk" }
                                                    else srcDir
                                                    if (baseApk != null) addEntry(baseApk, "base.apk")

                                                    // split APKs
                                                    item.splitSourceDirs.forEachIndexed { i, path ->
                                                        val f = File(path)
                                                        if (f.exists()) addEntry(f, f.name.ifEmpty { "split_$i.apk" })
                                                    }

                                                    // OBB files
                                                    try {
                                                        val obbDir = File(android.os.Environment.getExternalStorageDirectory(), "Android/obb/${item.packageName}")
                                                        obbDir.listFiles()?.filter { it.isFile && it.extension.equals("obb", ignoreCase = true) }
                                                            ?.forEach { addEntry(it, "obb/${it.name}") }
                                                    } catch (_: Exception) {}

                                                    // manifest.json
                                                    val pkgInfo = runCatching { packageManager.getPackageInfo(item.packageName, 0) }.getOrNull()
                                                    val version = pkgInfo?.versionName ?: "1.0"
                                                    val manifest = """{"xapk_version":2,"package_name":"${item.packageName}","name":"${item.name}","version_name":"$version"}"""
                                                    zip.putNextEntry(java.util.zip.ZipEntry("manifest.json"))
                                                    zip.write(manifest.toByteArray())
                                                    zip.closeEntry()
                                                }
                                            }
                                            if (storageId.isNotEmpty() && !UfmApplication.indexingRepository.hasUserDeclinedIndexing(storageId)) {
                                                pendingIndices.add(metadataExtractor.extractMetadata(finalDest, storageId, storageType, za.kilowatch.ultimatefilemanager.indexing.MetadataExtractor.HashAlgorithm.NONE))
                                                if (pendingIndices.size >= 50) flushIndices()
                                            }
                                            outcomeTracker.recordSuccess()
                                        }
                                    } catch (e: Exception) {
                                        za.kilowatch.ultimatefilemanager.util.LocalFileErrorClassifier.rethrowIfCancellation(e)
                                        if (isCancelled) throw CancellationException()
                                        if (!isDestSaf) runCatching { finalDest.delete() }
                                        outcomeTracker.recordFailure(itemName, e)
                                        za.kilowatch.ultimatefilemanager.util.GoRoLog.e("TwinWindow", "AppItem extract error: ${e.message}")
                                    }
                                    if (finalDest.exists() && ApkExtractPreferenceManager.isEnabled(this@TwinWindowActivity)) {
                                        val baseName = finalDest.nameWithoutExtension
                                        val parentDir = finalDest.parentFile
                                        if (parentDir != null) {
                                            val appInfo = ApkMetadataExtractor.extractAppInfo(this@TwinWindowActivity, item.packageName)
                                            if (appInfo != null) {
                                                if (ApkExtractPreferenceManager.isExtractIcon(this@TwinWindowActivity)) {
                                                    ApkMetadataExtractor.saveIcon(appInfo, parentDir, baseName)
                                                }
                                                val fields = ApkExtractPreferenceManager.getSelectedFields(this@TwinWindowActivity)
                                                if (fields.isNotEmpty()) {
                                                    ApkMetadataExtractor.saveMetadataJson(appInfo, parentDir, baseName, fields)
                                                }
                                            }
                                        }
                                    }
                                    return  // ← never fall through to the generic directory traversal
                                }
                                // ── Generic File handling (non-AppItem) ────────────────────────
                                if (actualItem.isDirectory) {
                                    val hasConflict = za.kilowatch.ultimatefilemanager.util.TransferConflictHelper.localFileExists(
                                        File(currentDestPath), itemName, this@TwinWindowActivity
                                    )

                                    var effectiveDest = destBase
                                    if (hasConflict) {
                                        val resolvedAction = globalAction ?: withContext(Dispatchers.Main) {
                                            za.kilowatch.ultimatefilemanager.util.TransferConflictHelper.showConflictDialog(
                                                this@TwinWindowActivity, itemName, true, -1L, applyToAllRef
                                            ).also { if (applyToAllRef[0]) globalAction = it }
                                        }
                                        when (resolvedAction) {
                                            za.kilowatch.ultimatefilemanager.util.TransferConflictHelper.ConflictAction.CANCEL -> {
                                                isCancelled = true
                                                throw CancellationException()
                                            }
                                            za.kilowatch.ultimatefilemanager.util.TransferConflictHelper.ConflictAction.SKIP -> return
                                            za.kilowatch.ultimatefilemanager.util.TransferConflictHelper.ConflictAction.KEEP_BOTH -> {
                                                effectiveDest = za.kilowatch.ultimatefilemanager.util.TransferConflictHelper.uniqueLocalFolder(
                                                    File(currentDestPath), itemName, this@TwinWindowActivity
                                                )
                                            }
                                            za.kilowatch.ultimatefilemanager.util.TransferConflictHelper.ConflictAction.OVERWRITE -> {
                                                effectiveDest = destBase
                                            }
                                        }
                                    }

                                    if (isDestSaf) {
                                        if (!za.kilowatch.ultimatefilemanager.storage.SafTreeManager.exists(this@TwinWindowActivity, effectiveDest.absolutePath)) {
                                            za.kilowatch.ultimatefilemanager.storage.SafTreeManager.mkdir(this@TwinWindowActivity, currentDestPath, effectiveDest.name)
                                        }
                                    } else if (za.kilowatch.ultimatefilemanager.storage.ShizukuShellWrapper.canUseShizukuForPath(effectiveDest.absolutePath)) {
                                        if (!za.kilowatch.ultimatefilemanager.storage.ShizukuShellWrapper.exists(effectiveDest.absolutePath)) {
                                            za.kilowatch.ultimatefilemanager.storage.ShizukuShellWrapper.mkdir(effectiveDest.absolutePath)
                                        }
                                    } else {
                                        effectiveDest.mkdirs()
                                    }

                                    // Index the new folder immediately
                                    if (storageId.isNotEmpty() && !UfmApplication.indexingRepository.hasUserDeclinedIndexing(storageId)) {
                                        pendingIndices.add(metadataExtractor.extractMetadata(effectiveDest, storageId, storageType, za.kilowatch.ultimatefilemanager.indexing.MetadataExtractor.HashAlgorithm.NONE))
                                        if (pendingIndices.size >= 50) flushIndices()
                                    }
                                    val children = if (isSrcSaf) {
                                        za.kilowatch.ultimatefilemanager.storage.SafTreeManager.listFiles(this@TwinWindowActivity, actualItem.absolutePath)
                                    } else {
                                        actualItem.listFiles()?.toList()
                                    }
                                    if (children != null) {
                                        for (child in children) { 
                                            if (isCancelled) break
                                            processItem(child, effectiveDest.absolutePath) 
                                        }
                                    }
                                    if (isMove && !isCancelled && item !is AppItem) { 
                                        try { 
                                            if (isSrcSaf) {
                                                za.kilowatch.ultimatefilemanager.storage.SafTreeManager.deleteRecursively(this@TwinWindowActivity, actualItem.absolutePath)
                                            } else if (za.kilowatch.ultimatefilemanager.storage.ShizukuShellWrapper.canUseShizukuForPath(actualItem.absolutePath)) {
                                                za.kilowatch.ultimatefilemanager.storage.ShizukuShellWrapper.delete(actualItem.absolutePath)
                                            } else {
                                                actualItem.delete() 
                                            }
                                            za.kilowatch.ultimatefilemanager.UfmApplication.indexingRepository.deleteTreeFromIndex(actualItem.absolutePath)
                                        } catch (_: Exception) {} 
                                        FileTagsManager.onPathMoved(this@TwinWindowActivity, actualItem.absolutePath, effectiveDest.absolutePath)
                                    } else if (!isCancelled && item !is AppItem) {
                                        FileTagsManager.onPathCopied(this@TwinWindowActivity, actualItem.absolutePath, effectiveDest.absolutePath)
                                    }
                                } else {
                                    val hasConflict = za.kilowatch.ultimatefilemanager.util.TransferConflictHelper.localFileExists(
                                        File(currentDestPath), itemName, this@TwinWindowActivity
                                    )
                                    val resolvedAction = if (hasConflict) {
                                        val destSize = za.kilowatch.ultimatefilemanager.util.TransferConflictHelper.localFileSize(
                                            File(currentDestPath), itemName, this@TwinWindowActivity
                                        )
                                        globalAction ?: withContext(Dispatchers.Main) {
                                            za.kilowatch.ultimatefilemanager.util.TransferConflictHelper.showConflictDialog(
                                                this@TwinWindowActivity, itemName, false, destSize, applyToAllRef
                                            ).also { if (applyToAllRef[0]) globalAction = it }
                                        }
                                    } else za.kilowatch.ultimatefilemanager.util.TransferConflictHelper.ConflictAction.KEEP_BOTH

                                    if (resolvedAction == za.kilowatch.ultimatefilemanager.util.TransferConflictHelper.ConflictAction.CANCEL) {
                                        isCancelled = true
                                        throw CancellationException()
                                    }
                                    if (resolvedAction == za.kilowatch.ultimatefilemanager.util.TransferConflictHelper.ConflictAction.SKIP) return

                                    val finalDest = if (resolvedAction == za.kilowatch.ultimatefilemanager.util.TransferConflictHelper.ConflictAction.KEEP_BOTH)
                                        za.kilowatch.ultimatefilemanager.util.TransferConflictHelper.uniqueLocalFile(File(currentDestPath), itemName, this@TwinWindowActivity)
                                    else destBase

                                    fileCounter[0]++
                                    try {
                                        val writtenFile = za.kilowatch.ultimatefilemanager.util.TransferConflictHelper.copyLocalToLocalAtomic(actualItem, finalDest, resolvedAction) { c, t -> onProgress(itemName, c, t, fileCounter[0], totalFiles) }
                                        if (isMove && item !is AppItem) {
                                            if (isSrcSaf) {
                                                za.kilowatch.ultimatefilemanager.storage.SafTreeManager.delete(this@TwinWindowActivity, actualItem.absolutePath)
                                            } else if (za.kilowatch.ultimatefilemanager.storage.ShizukuShellWrapper.canUseShizukuForPath(actualItem.absolutePath)) {
                                                za.kilowatch.ultimatefilemanager.storage.ShizukuShellWrapper.delete(actualItem.absolutePath)
                                            } else {
                                                actualItem.delete()
                                            }
                                            za.kilowatch.ultimatefilemanager.UfmApplication.indexingRepository.deleteTreeFromIndex(actualItem.absolutePath)
                                            FileTagsManager.onPathMoved(this@TwinWindowActivity, actualItem.absolutePath, finalDest.absolutePath)
                                        } else if (item !is AppItem) {
                                            FileTagsManager.onPathCopied(this@TwinWindowActivity, actualItem.absolutePath, finalDest.absolutePath)
                                        }
                                        
                                        // Index immediately
                                        if (storageId.isNotEmpty() && !UfmApplication.indexingRepository.hasUserDeclinedIndexing(storageId)) {
                                            pendingIndices.add(metadataExtractor.extractMetadata(writtenFile, storageId, storageType, za.kilowatch.ultimatefilemanager.indexing.MetadataExtractor.HashAlgorithm.NONE))
                                            if (pendingIndices.size >= 50) flushIndices()
                                        }
                                        outcomeTracker.recordSuccess()
                                    } catch (e: Exception) {
                                        za.kilowatch.ultimatefilemanager.util.LocalFileErrorClassifier.rethrowIfCancellation(e)
                                        if (isCancelled) throw CancellationException()
                                        outcomeTracker.recordFailure(itemName, e)
                                        za.kilowatch.ultimatefilemanager.util.GoRoLog.e("TwinWindow", "Error: ${e.message}")
                                    }
                                }
                            } else if (actualItem is NetworkFile && srcShare != null) {
                                if (actualItem.isDirectory) {
                                    val hasConflict = za.kilowatch.ultimatefilemanager.util.TransferConflictHelper.localFileExists(
                                        File(currentDestPath), itemName, this@TwinWindowActivity
                                    )

                                    var effectiveDest = destBase
                                    if (hasConflict) {
                                        val resolvedAction = globalAction ?: withContext(Dispatchers.Main) {
                                            za.kilowatch.ultimatefilemanager.util.TransferConflictHelper.showConflictDialog(
                                                this@TwinWindowActivity, itemName, true, -1L, applyToAllRef
                                            ).also { if (applyToAllRef[0]) globalAction = it }
                                        }
                                        when (resolvedAction) {
                                            za.kilowatch.ultimatefilemanager.util.TransferConflictHelper.ConflictAction.CANCEL -> {
                                                isCancelled = true
                                                throw CancellationException()
                                            }
                                            za.kilowatch.ultimatefilemanager.util.TransferConflictHelper.ConflictAction.SKIP -> return
                                            za.kilowatch.ultimatefilemanager.util.TransferConflictHelper.ConflictAction.KEEP_BOTH -> {
                                                effectiveDest = za.kilowatch.ultimatefilemanager.util.TransferConflictHelper.uniqueLocalFolder(
                                                    File(currentDestPath), itemName, this@TwinWindowActivity
                                                )
                                            }
                                            za.kilowatch.ultimatefilemanager.util.TransferConflictHelper.ConflictAction.OVERWRITE -> {
                                                effectiveDest = destBase
                                            }
                                        }
                                    }

                                    if (isDestSaf) {
                                        if (!za.kilowatch.ultimatefilemanager.storage.SafTreeManager.exists(this@TwinWindowActivity, effectiveDest.absolutePath)) {
                                            za.kilowatch.ultimatefilemanager.storage.SafTreeManager.mkdir(this@TwinWindowActivity, currentDestPath, effectiveDest.name)
                                        }
                                    } else if (za.kilowatch.ultimatefilemanager.storage.ShizukuShellWrapper.canUseShizukuForPath(effectiveDest.absolutePath)) {
                                        if (!za.kilowatch.ultimatefilemanager.storage.ShizukuShellWrapper.exists(effectiveDest.absolutePath)) {
                                            za.kilowatch.ultimatefilemanager.storage.ShizukuShellWrapper.mkdir(effectiveDest.absolutePath)
                                        }
                                    } else {
                                        effectiveDest.mkdirs()
                                    }

                                    if (storageId.isNotEmpty() && !UfmApplication.indexingRepository.hasUserDeclinedIndexing(storageId)) {
                                        pendingIndices.add(metadataExtractor.extractMetadata(effectiveDest, storageId, storageType, za.kilowatch.ultimatefilemanager.indexing.MetadataExtractor.HashAlgorithm.NONE))
                                        if (pendingIndices.size >= 50) flushIndices()
                                    }
                                    val children = when(srcShare.type) {
                                        ShareType.SMB -> SmbShareClient.listFiles(srcShare, actualItem.path)
                                        ShareType.FTP -> FtpShareClient.listFiles(srcShare, actualItem.path)
                                        ShareType.TV -> TvShareClient.listFiles(srcShare, actualItem.path)
                                        ShareType.SFTP, ShareType.SCP -> SshShareClient.listFiles(srcShare, actualItem.path)
                                        ShareType.ONEDRIVE -> OnedriveShareClient.listFiles(srcShare, actualItem.path)
                                        ShareType.GOOGLE_DRIVE -> GoogleDriveShareClient.listFiles(srcShare, actualItem.path)
                                        ShareType.DROPBOX -> DropboxShareClient.listFiles(srcShare, actualItem.path)
                                        ShareType.AWS_S3, ShareType.IDRIVE_E2 -> S3ShareClient.listFiles(srcShare, actualItem.path)
                                        ShareType.WEBDAV -> WebDavShareClient.listFiles(srcShare, actualItem.path)
                                        ShareType.NFS -> NfsShareClient.listFiles(srcShare, actualItem.path)
                                        ShareType.DLNA -> DlnaShareClient.listFiles(srcShare, actualItem.path)
                                    }
                                    for (child in children) {
                                        if (isCancelled) break
                                        processItem(child, effectiveDest.absolutePath) 
                                    }
                                    if (isMove && !isCancelled) {
                                        try { TransferConflictHelper.deleteNetworkDirRecursively(srcShare, actualItem.path) } catch (_: Exception) {}
                                        FileTagsManager.onPathMoved(this@TwinWindowActivity, actualItem.path, effectiveDest.absolutePath)
                                    } else {
                                        FileTagsManager.onPathCopied(this@TwinWindowActivity, actualItem.path, effectiveDest.absolutePath)
                                    }
                                } else {
                                    val hasConflict = za.kilowatch.ultimatefilemanager.util.TransferConflictHelper.localFileExists(
                                        File(currentDestPath), itemName, this@TwinWindowActivity
                                    )
                                    val resolvedAction = if (hasConflict) {
                                        val destSize = za.kilowatch.ultimatefilemanager.util.TransferConflictHelper.localFileSize(
                                            File(currentDestPath), itemName, this@TwinWindowActivity
                                        )
                                        globalAction ?: withContext(Dispatchers.Main) {
                                            za.kilowatch.ultimatefilemanager.util.TransferConflictHelper.showConflictDialog(
                                                this@TwinWindowActivity, itemName, false, destSize, applyToAllRef
                                            ).also { if (applyToAllRef[0]) globalAction = it }
                                        }
                                    } else za.kilowatch.ultimatefilemanager.util.TransferConflictHelper.ConflictAction.OVERWRITE

                                    if (resolvedAction == za.kilowatch.ultimatefilemanager.util.TransferConflictHelper.ConflictAction.CANCEL) {
                                        isCancelled = true
                                        throw CancellationException()
                                    }
                                    if (resolvedAction == za.kilowatch.ultimatefilemanager.util.TransferConflictHelper.ConflictAction.SKIP) return

                                    val finalDest = if (resolvedAction == za.kilowatch.ultimatefilemanager.util.TransferConflictHelper.ConflictAction.KEEP_BOTH)
                                        za.kilowatch.ultimatefilemanager.util.TransferConflictHelper.uniqueLocalFile(File(currentDestPath), itemName, this@TwinWindowActivity)
                                    else destBase

                                    fileCounter[0]++
                                    try {
                                        val writtenDest = za.kilowatch.ultimatefilemanager.util.TransferConflictHelper.downloadNetworkToLocalAtomic(
                                            srcShare, actualItem, finalDest, resolvedAction,
                                            onProgress = { c, t -> onProgress(itemName, c, t, fileCounter[0], totalFiles) },
                                            onConnectionReady = { conn -> currentTransferConnection = conn }
                                        )
                                        currentTransferConnection = null

                                        if (storageId.isNotEmpty() && !UfmApplication.indexingRepository.hasUserDeclinedIndexing(storageId)) {
                                            pendingIndices.add(metadataExtractor.extractMetadata(writtenDest, storageId, storageType, za.kilowatch.ultimatefilemanager.indexing.MetadataExtractor.HashAlgorithm.NONE))
                                            if (pendingIndices.size >= 50) flushIndices()
                                        }

                                        if (isMove) {
                                            when(srcShare.type) {
                                                ShareType.SMB -> SmbShareClient.deleteFile(srcShare, actualItem.path)
                                                ShareType.FTP -> FtpShareClient.deleteFile(srcShare, actualItem.path)
                                                ShareType.TV -> TvShareClient.deleteFile(srcShare, actualItem.path)
                                                ShareType.SFTP, ShareType.SCP -> SshShareClient.delete(srcShare, actualItem.path, actualItem.isDirectory)
                                                ShareType.ONEDRIVE -> OnedriveShareClient.deleteFile(srcShare, actualItem.path)
                                                ShareType.GOOGLE_DRIVE -> GoogleDriveShareClient.deleteFile(srcShare, actualItem.path)
                                                ShareType.DROPBOX -> DropboxShareClient.deleteFile(srcShare, actualItem.path)
                                                ShareType.AWS_S3, ShareType.IDRIVE_E2 -> S3ShareClient.deleteFile(srcShare, actualItem.path)
                                                ShareType.WEBDAV -> WebDavShareClient.deleteFile(srcShare, actualItem.path)
                                                ShareType.NFS -> NfsShareClient.deleteFile(srcShare, actualItem.path)
                                                ShareType.DLNA -> throw UnsupportedOperationException("DLNA is read-only")
                                            }
                                            FileTagsManager.onPathMoved(this@TwinWindowActivity, actualItem.path, writtenDest.absolutePath)
                                        } else {
                                            FileTagsManager.onPathCopied(this@TwinWindowActivity, actualItem.path, writtenDest.absolutePath)
                                        }
                                        outcomeTracker.recordSuccess()
                                    } catch (e: CancellationException) {
                                        throw e
                                    } catch (e: Exception) {
                                        if (isCancelled) throw CancellationException()
                                        za.kilowatch.ultimatefilemanager.util.GoRoLog.e("TwinWindow", "Error: ${e.message}")
                                        outcomeTracker.recordFailure(itemName, e)
                                    }
                                }
                            }
                        }

                        for (it in files) { 
                            coroutineContext.ensureActive()
                            processItem(it, destDir.absolutePath) 
                        }
                        flushIndices()

                    } else if (target is NetworkBrowserFragment) {
                        val dstShare = target.getShare()
                        val rawPath = target.getCurrentPath()
                        val dstPath = if (dstShare.type == ShareType.TV) {
                            rawPath
                        } else {
                            val stripped = rawPath.removePrefix(dstShare.docIdPrefix).trimStart('/')
                            if (dstShare.type == ShareType.SMB && dstShare.isServerMode && dstShare.remotePath.isNotEmpty()) {
                                val prefix = dstShare.remotePath.trimStart('/')
                                when {
                                    stripped.startsWith("$prefix/", ignoreCase = true) -> stripped.substring(prefix.length + 1)
                                    stripped.equals(prefix, ignoreCase = true) -> ""
                                    else -> stripped
                                }
                            } else {
                                stripped
                            }
                        }
                        val applyToAllRef = booleanArrayOf(false)
                        var globalAction: za.kilowatch.ultimatefilemanager.util.TransferConflictHelper.ConflictAction? = null

                        fun recordNetFailure(name: String, err: Throwable?, destDir: String) {
                            val cat = za.kilowatch.ultimatefilemanager.util.TransferErrorClassifier.classify(err)
                            if (za.kilowatch.ultimatefilemanager.util.TransferErrorClassifier.isReadOnlyOrAccessDenied(cat)) {
                                za.kilowatch.ultimatefilemanager.network.DestinationWritabilityChecker.markServerReadOnly(dstShare.id, destDir)
                            }
                            outcomeTracker.recordFailure(name, err)
                        }

                        // Pre-check destination writability BEFORE any conflict dialog can be shown (FR-05, FR-07).
                        val preAccess = za.kilowatch.ultimatefilemanager.network.DestinationWritabilityChecker.checkNetwork(dstShare, dstPath)
                        if (preAccess.isKnownReadOnly) {
                            val errCat = if (preAccess == za.kilowatch.ultimatefilemanager.network.DestinationWritabilityChecker.WriteAccess.READ_ONLY_SETTING) {
                                za.kilowatch.ultimatefilemanager.util.TransferErrorCategory.READ_ONLY_SETTING
                            } else {
                                za.kilowatch.ultimatefilemanager.util.TransferErrorCategory.READ_ONLY_SERVER
                            }
                            files.forEach { f -> outcomeTracker.recordFailure(itemBaseName(f), errCat) }
                        } else {

                        suspend fun processItemNet(item: Any, currentDestPath: String) {
                            if (isCancelled) throw CancellationException()
                            val itemName = itemBaseName(item)
                            val actualItem = if (item is AppItem) File(item.sourceDir) else item
                            val targetPath = if (currentDestPath.isEmpty() || currentDestPath == "/") itemName else "${currentDestPath.trimEnd('/')}/$itemName"

                            if (actualItem is File) {
                                val isSrcSaf = actualItem is za.kilowatch.ultimatefilemanager.storage.SafFile ||
                                               za.kilowatch.ultimatefilemanager.storage.SafTreeManager.isSafPath(actualItem.absolutePath) ||
                                               za.kilowatch.ultimatefilemanager.storage.SafTreeManager.hasTreePermissionForPath(this@TwinWindowActivity, actualItem.absolutePath)

                                if (actualItem.isDirectory) {
                                    val conflictData = try {
                                        val list = when(dstShare.type) {
                                            ShareType.SMB -> SmbShareClient.listFiles(dstShare, currentDestPath)
                                            ShareType.FTP -> FtpShareClient.listFiles(dstShare, currentDestPath)
                                            ShareType.TV -> TvShareClient.listFiles(dstShare, currentDestPath)
                                            ShareType.SFTP, ShareType.SCP -> SshShareClient.listFiles(dstShare, currentDestPath)
                                            ShareType.ONEDRIVE -> OnedriveShareClient.listFiles(dstShare, currentDestPath)
                                            ShareType.GOOGLE_DRIVE -> GoogleDriveShareClient.listFiles(dstShare, currentDestPath)
                                            ShareType.DROPBOX -> DropboxShareClient.listFiles(dstShare, currentDestPath)
                                            ShareType.AWS_S3, ShareType.IDRIVE_E2 -> S3ShareClient.listFiles(dstShare, currentDestPath)
                                            ShareType.WEBDAV -> WebDavShareClient.listFiles(dstShare, currentDestPath)
                                            ShareType.NFS -> NfsShareClient.listFiles(dstShare, currentDestPath)
                                            ShareType.DLNA -> DlnaShareClient.listFiles(dstShare, currentDestPath)
                                        }
                                        Pair(za.kilowatch.ultimatefilemanager.util.TransferConflictHelper.networkFileExists(itemName, list), list)
                                    } catch(_: Exception) { Pair(false, emptyList<NetworkFile>()) }

                                    val hasConflict = conflictData.first
                                    val destChildren = conflictData.second

                                    var effectiveDest = targetPath
                                    if (hasConflict) {
                                        val resolvedAction = globalAction ?: withContext(Dispatchers.Main) {
                                            za.kilowatch.ultimatefilemanager.util.TransferConflictHelper.showConflictDialog(
                                                this@TwinWindowActivity, itemName, true, -1L, applyToAllRef
                                            ).also { if (applyToAllRef[0]) globalAction = it }
                                        }
                                        when (resolvedAction) {
                                            za.kilowatch.ultimatefilemanager.util.TransferConflictHelper.ConflictAction.CANCEL -> {
                                                isCancelled = true
                                                throw CancellationException()
                                            }
                                            za.kilowatch.ultimatefilemanager.util.TransferConflictHelper.ConflictAction.SKIP -> {
                                                outcomeTracker.recordSkipped()
                                                return
                                            }
                                            za.kilowatch.ultimatefilemanager.util.TransferConflictHelper.ConflictAction.KEEP_BOTH -> {
                                                effectiveDest = za.kilowatch.ultimatefilemanager.util.TransferConflictHelper.uniqueNetworkPath(currentDestPath, itemName, destChildren, isFolder = true)
                                            }
                                            za.kilowatch.ultimatefilemanager.util.TransferConflictHelper.ConflictAction.OVERWRITE -> {
                                                effectiveDest = targetPath
                                            }
                                        }
                                    }

                                    var dirCreatedOrExists = hasConflict
                                    try {
                                        when(dstShare.type) {
                                            ShareType.SMB -> SmbShareClient.mkdir(dstShare, effectiveDest)
                                            ShareType.FTP -> FtpShareClient.mkdir(dstShare, effectiveDest)
                                            ShareType.TV -> TvShareClient.mkdir(dstShare, effectiveDest)
                                            ShareType.SFTP, ShareType.SCP -> SshShareClient.mkdir(dstShare, effectiveDest)
                                            ShareType.ONEDRIVE -> OnedriveShareClient.mkdir(dstShare, effectiveDest)
                                            ShareType.GOOGLE_DRIVE -> GoogleDriveShareClient.mkdir(dstShare, effectiveDest)
                                            ShareType.DROPBOX -> DropboxShareClient.mkdir(dstShare, effectiveDest)
                                            ShareType.AWS_S3, ShareType.IDRIVE_E2 -> S3ShareClient.mkdir(dstShare, effectiveDest)
                                            ShareType.WEBDAV -> WebDavShareClient.mkdir(dstShare, effectiveDest)
                                            ShareType.NFS -> NfsShareClient.mkdir(dstShare, effectiveDest)
                                            ShareType.DLNA -> throw UnsupportedOperationException("DLNA is read-only")
                                        }
                                        dirCreatedOrExists = true
                                    } catch (e: CancellationException) {
                                        throw e
                                    } catch (e: Exception) {
                                        za.kilowatch.ultimatefilemanager.util.GoRoLog.e("TwinWindow", "mkdir failed for effectiveDest=$effectiveDest: ${e.message}", e)
                                        if (!dirCreatedOrExists) {
                                            recordNetFailure(itemName, e, currentDestPath)
                                            return
                                        }
                                    }
                                    val failuresBeforeDir = outcomeTracker.failedCount
                                    val children = if (isSrcSaf) {
                                        za.kilowatch.ultimatefilemanager.storage.SafTreeManager.listFiles(this@TwinWindowActivity, actualItem.absolutePath)
                                    } else {
                                        actualItem.listFiles()?.toList()
                                    }
                                    if (children != null) {
                                        for (child in children) {
                                            if (isCancelled) break
                                            coroutineContext.ensureActive()
                                            processItemNet(child, effectiveDest)
                                        }
                                    }
                                    val dirHadChildFailure = outcomeTracker.failedCount > failuresBeforeDir
                                    if (children.isNullOrEmpty()) {
                                        outcomeTracker.recordSuccess()
                                    }
                                    if (isMove && !isCancelled && !dirHadChildFailure && item !is AppItem) {
                                        try {
                                            if (isSrcSaf) {
                                                za.kilowatch.ultimatefilemanager.storage.SafTreeManager.deleteRecursively(this@TwinWindowActivity, actualItem.absolutePath)
                                            } else if (za.kilowatch.ultimatefilemanager.storage.ShizukuShellWrapper.canUseShizukuForPath(actualItem.absolutePath)) {
                                                za.kilowatch.ultimatefilemanager.storage.ShizukuShellWrapper.delete(actualItem.absolutePath)
                                            } else {
                                                actualItem.delete()
                                            }
                                        } catch (_: Exception) {}
                                        FileTagsManager.onPathMoved(this@TwinWindowActivity, actualItem.absolutePath, effectiveDest)
                                    } else if (!isCancelled && item !is AppItem) {
                                        FileTagsManager.onPathCopied(this@TwinWindowActivity, actualItem.absolutePath, effectiveDest)
                                    }
                                } else {
                                    // Conflict check against currentFiles (memory-only where possible, but here we just re-list or use an empty list for simplicity in common cases)
                                    val conflictData = try {
                                        val list = when(dstShare.type) {
                                            ShareType.SMB -> SmbShareClient.listFiles(dstShare, currentDestPath)
                                            ShareType.FTP -> FtpShareClient.listFiles(dstShare, currentDestPath)
                                            ShareType.TV -> TvShareClient.listFiles(dstShare, currentDestPath)
                                            ShareType.SFTP, ShareType.SCP -> SshShareClient.listFiles(dstShare, currentDestPath)
                                            ShareType.ONEDRIVE -> OnedriveShareClient.listFiles(dstShare, currentDestPath)
                                            ShareType.GOOGLE_DRIVE -> GoogleDriveShareClient.listFiles(dstShare, currentDestPath)
                                            ShareType.DROPBOX -> DropboxShareClient.listFiles(dstShare, currentDestPath)
                                            ShareType.AWS_S3, ShareType.IDRIVE_E2 -> S3ShareClient.listFiles(dstShare, currentDestPath)
                                            ShareType.WEBDAV -> WebDavShareClient.listFiles(dstShare, currentDestPath)
                                            ShareType.NFS -> NfsShareClient.listFiles(dstShare, currentDestPath)
                                            ShareType.DLNA -> DlnaShareClient.listFiles(dstShare, currentDestPath)
                                        }
                                        Pair(za.kilowatch.ultimatefilemanager.util.TransferConflictHelper.networkFileExists(itemName, list), list)
                                    } catch(_: Exception) { Pair(false, emptyList<NetworkFile>()) }

                                    val hasConflict = conflictData.first
                                    val destChildren = conflictData.second

                                    val resolvedAction = if (hasConflict) {
                                        globalAction ?: withContext(Dispatchers.Main) {
                                            za.kilowatch.ultimatefilemanager.util.TransferConflictHelper.showConflictDialog(
                                                this@TwinWindowActivity, itemName, false, -1L, applyToAllRef
                                            ).also { if (applyToAllRef[0]) globalAction = it }
                                        }
                                    } else za.kilowatch.ultimatefilemanager.util.TransferConflictHelper.ConflictAction.KEEP_BOTH

                                    if (resolvedAction == za.kilowatch.ultimatefilemanager.util.TransferConflictHelper.ConflictAction.CANCEL) {
                                        isCancelled = true
                                        throw CancellationException()
                                    }
                                    if (resolvedAction == za.kilowatch.ultimatefilemanager.util.TransferConflictHelper.ConflictAction.SKIP) {
                                        outcomeTracker.recordSkipped()
                                        return
                                    }

                                    val finalPath = if (resolvedAction == za.kilowatch.ultimatefilemanager.util.TransferConflictHelper.ConflictAction.KEEP_BOTH)
                                        za.kilowatch.ultimatefilemanager.util.TransferConflictHelper.uniqueNetworkPath(currentDestPath, itemName, destChildren)
                                    else targetPath

                                    fileCounter[0]++
                                    val expectedSize = if (isSrcSaf) {
                                        za.kilowatch.ultimatefilemanager.storage.SafTreeManager.getFileSize(this@TwinWindowActivity, actualItem.absolutePath)
                                    } else {
                                        actualItem.length()
                                    }
                                    try {
                                        za.kilowatch.ultimatefilemanager.util.TransferConflictHelper.uploadLocalToNetworkAtomic(
                                            actualItem, dstShare, finalPath,
                                            onProgress = { c, t -> onProgress(itemName, c, t, fileCounter[0], totalFiles) },
                                            onConnectionReady = { conn -> currentTransferConnection = conn }
                                        )
                                        currentTransferConnection = null
                                        za.kilowatch.ultimatefilemanager.util.TransferConflictHelper.verifyRemoteWriteSize(dstShare, finalPath, expectedSize)
                                        if (isMove && item !is AppItem) {
                                            if (isSrcSaf) {
                                                val deleted = za.kilowatch.ultimatefilemanager.storage.SafTreeManager.deleteRecursively(this@TwinWindowActivity, actualItem.absolutePath)
                                                if (!deleted) {
                                                    za.kilowatch.ultimatefilemanager.storage.SafTreeManager.delete(this@TwinWindowActivity, actualItem.absolutePath)
                                                }
                                            } else if (za.kilowatch.ultimatefilemanager.storage.ShizukuShellWrapper.canUseShizukuForPath(actualItem.absolutePath)) {
                                                za.kilowatch.ultimatefilemanager.storage.ShizukuShellWrapper.delete(actualItem.absolutePath)
                                            } else {
                                                actualItem.delete()
                                            }
                                            za.kilowatch.ultimatefilemanager.UfmApplication.indexingRepository.deleteTreeFromIndex(actualItem.absolutePath)
                                            FileTagsManager.onPathMoved(this@TwinWindowActivity, actualItem.absolutePath, finalPath)
                                        } else if (item !is AppItem) {
                                            FileTagsManager.onPathCopied(this@TwinWindowActivity, actualItem.absolutePath, finalPath)
                                        }
                                        outcomeTracker.recordSuccess()
                                    } catch (e: Exception) {
                                        if (isCancelled || e is CancellationException) throw CancellationException()
                                        za.kilowatch.ultimatefilemanager.util.GoRoLog.e("TwinWindow", "Error: ${e.message}")
                                        recordNetFailure(itemName, e, currentDestPath)
                                    }
                                }
                            } else if (actualItem is NetworkFile && srcShare != null) {
                                if (actualItem.isDirectory) {
                                    val conflictData = try {
                                        val list = when(dstShare.type) {
                                            ShareType.SMB -> SmbShareClient.listFiles(dstShare, currentDestPath)
                                            ShareType.FTP -> FtpShareClient.listFiles(dstShare, currentDestPath)
                                            ShareType.TV -> TvShareClient.listFiles(dstShare, currentDestPath)
                                            ShareType.SFTP, ShareType.SCP -> SshShareClient.listFiles(dstShare, currentDestPath)
                                            ShareType.ONEDRIVE -> OnedriveShareClient.listFiles(dstShare, currentDestPath)
                                            ShareType.GOOGLE_DRIVE -> GoogleDriveShareClient.listFiles(dstShare, currentDestPath)
                                            ShareType.DROPBOX -> DropboxShareClient.listFiles(dstShare, currentDestPath)
                                            ShareType.AWS_S3, ShareType.IDRIVE_E2 -> S3ShareClient.listFiles(dstShare, currentDestPath)
                                            ShareType.WEBDAV -> WebDavShareClient.listFiles(dstShare, currentDestPath)
                                            ShareType.NFS -> NfsShareClient.listFiles(dstShare, currentDestPath)
                                            ShareType.DLNA -> DlnaShareClient.listFiles(dstShare, currentDestPath)
                                        }
                                        Pair(za.kilowatch.ultimatefilemanager.util.TransferConflictHelper.networkFileExists(itemName, list), list)
                                    } catch(_: Exception) { Pair(false, emptyList<NetworkFile>()) }

                                    val hasConflict = conflictData.first
                                    val destChildren = conflictData.second

                                    var effectiveDest = targetPath
                                    if (hasConflict) {
                                        val resolvedAction = globalAction ?: withContext(Dispatchers.Main) {
                                            za.kilowatch.ultimatefilemanager.util.TransferConflictHelper.showConflictDialog(
                                                this@TwinWindowActivity, itemName, true, -1L, applyToAllRef
                                            ).also { if (applyToAllRef[0]) globalAction = it }
                                        }
                                        when (resolvedAction) {
                                            za.kilowatch.ultimatefilemanager.util.TransferConflictHelper.ConflictAction.CANCEL -> {
                                                isCancelled = true
                                                throw CancellationException()
                                            }
                                            za.kilowatch.ultimatefilemanager.util.TransferConflictHelper.ConflictAction.SKIP -> {
                                                outcomeTracker.recordSkipped()
                                                return
                                            }
                                            za.kilowatch.ultimatefilemanager.util.TransferConflictHelper.ConflictAction.KEEP_BOTH -> {
                                                effectiveDest = za.kilowatch.ultimatefilemanager.util.TransferConflictHelper.uniqueNetworkPath(currentDestPath, itemName, destChildren, isFolder = true)
                                            }
                                            za.kilowatch.ultimatefilemanager.util.TransferConflictHelper.ConflictAction.OVERWRITE -> {
                                                effectiveDest = targetPath
                                            }
                                        }
                                    }

                                    var dirCreatedOrExists = hasConflict
                                    try {
                                        when(dstShare.type) {
                                            ShareType.SMB -> SmbShareClient.mkdir(dstShare, effectiveDest)
                                            ShareType.FTP -> FtpShareClient.mkdir(dstShare, effectiveDest)
                                            ShareType.TV -> TvShareClient.mkdir(dstShare, effectiveDest)
                                            ShareType.SFTP, ShareType.SCP -> SshShareClient.mkdir(dstShare, effectiveDest)
                                            ShareType.ONEDRIVE -> OnedriveShareClient.mkdir(dstShare, effectiveDest)
                                            ShareType.GOOGLE_DRIVE -> GoogleDriveShareClient.mkdir(dstShare, effectiveDest)
                                            ShareType.DROPBOX -> DropboxShareClient.mkdir(dstShare, effectiveDest)
                                            ShareType.AWS_S3, ShareType.IDRIVE_E2 -> S3ShareClient.mkdir(dstShare, effectiveDest)
                                            ShareType.WEBDAV -> WebDavShareClient.mkdir(dstShare, effectiveDest)
                                            ShareType.NFS -> NfsShareClient.mkdir(dstShare, effectiveDest)
                                            ShareType.DLNA -> throw UnsupportedOperationException("DLNA is read-only")
                                        }
                                        dirCreatedOrExists = true
                                    } catch (e: CancellationException) {
                                        throw e
                                    } catch (e: Exception) {
                                        za.kilowatch.ultimatefilemanager.util.GoRoLog.e("TwinWindow", "mkdir failed for effectiveDest=$effectiveDest: ${e.message}", e)
                                        if (!dirCreatedOrExists) {
                                            recordNetFailure(itemName, e, currentDestPath)
                                            return
                                        }
                                    }
                                    val failuresBeforeDir = outcomeTracker.failedCount
                                    val children = when(srcShare.type) {
                                        ShareType.SMB -> SmbShareClient.listFiles(srcShare, actualItem.path)
                                        ShareType.FTP -> FtpShareClient.listFiles(srcShare, actualItem.path)
                                        ShareType.TV -> TvShareClient.listFiles(srcShare, actualItem.path)
                                        ShareType.SFTP, ShareType.SCP -> SshShareClient.listFiles(srcShare, actualItem.path)
                                        ShareType.ONEDRIVE -> OnedriveShareClient.listFiles(srcShare, actualItem.path)
                                        ShareType.GOOGLE_DRIVE -> GoogleDriveShareClient.listFiles(srcShare, actualItem.path)
                                        ShareType.DROPBOX -> DropboxShareClient.listFiles(srcShare, actualItem.path)
                                        ShareType.AWS_S3, ShareType.IDRIVE_E2 -> S3ShareClient.listFiles(srcShare, actualItem.path)
                                        ShareType.WEBDAV -> WebDavShareClient.listFiles(srcShare, actualItem.path)
                                        ShareType.NFS -> NfsShareClient.listFiles(srcShare, actualItem.path)
                                        ShareType.DLNA -> DlnaShareClient.listFiles(srcShare, actualItem.path)
                                    }
                                    for (child in children) {
                                        if (isCancelled) break
                                        coroutineContext.ensureActive()
                                        processItemNet(child, effectiveDest)
                                    }
                                    val dirHadChildFailure = outcomeTracker.failedCount > failuresBeforeDir
                                    if (children.isEmpty()) {
                                        outcomeTracker.recordSuccess()
                                    }
                                    if (isMove && !isCancelled && !dirHadChildFailure) {
                                        try { TransferConflictHelper.deleteNetworkDirRecursively(srcShare, actualItem.path) } catch (_: Exception) {}
                                        FileTagsManager.onPathMoved(this@TwinWindowActivity, actualItem.path, effectiveDest)
                                    } else if (!isCancelled) {
                                        FileTagsManager.onPathCopied(this@TwinWindowActivity, actualItem.path, effectiveDest)
                                    }
                                } else {
                                    val conflictData = try {
                                        val list = when(dstShare.type) {
                                            ShareType.SMB -> SmbShareClient.listFiles(dstShare, currentDestPath)
                                            ShareType.FTP -> FtpShareClient.listFiles(dstShare, currentDestPath)
                                            ShareType.TV -> TvShareClient.listFiles(dstShare, currentDestPath)
                                            ShareType.SFTP, ShareType.SCP -> SshShareClient.listFiles(dstShare, currentDestPath)
                                            ShareType.ONEDRIVE -> OnedriveShareClient.listFiles(dstShare, currentDestPath)
                                            ShareType.GOOGLE_DRIVE -> GoogleDriveShareClient.listFiles(dstShare, currentDestPath)
                                            ShareType.DROPBOX -> DropboxShareClient.listFiles(dstShare, currentDestPath)
                                            ShareType.AWS_S3, ShareType.IDRIVE_E2 -> S3ShareClient.listFiles(dstShare, currentDestPath)
                                            ShareType.WEBDAV -> WebDavShareClient.listFiles(dstShare, currentDestPath)
                                            ShareType.NFS -> NfsShareClient.listFiles(dstShare, currentDestPath)
                                            ShareType.DLNA -> DlnaShareClient.listFiles(dstShare, currentDestPath)
                                        }
                                        Pair(za.kilowatch.ultimatefilemanager.util.TransferConflictHelper.networkFileExists(itemName, list), list)
                                    } catch(_: Exception) { Pair(false, emptyList<NetworkFile>()) }

                                    val hasConflict = conflictData.first
                                    val destChildren = conflictData.second

                                    val resolvedAction = if (hasConflict) {
                                        globalAction ?: withContext(Dispatchers.Main) {
                                            za.kilowatch.ultimatefilemanager.util.TransferConflictHelper.showConflictDialog(
                                                this@TwinWindowActivity, itemName, false, -1L, applyToAllRef
                                            ).also { if (applyToAllRef[0]) globalAction = it }
                                        }
                                    } else za.kilowatch.ultimatefilemanager.util.TransferConflictHelper.ConflictAction.KEEP_BOTH

                                    if (resolvedAction == za.kilowatch.ultimatefilemanager.util.TransferConflictHelper.ConflictAction.CANCEL) {
                                        isCancelled = true
                                        throw kotlinx.coroutines.CancellationException()
                                    }
                                    if (resolvedAction == za.kilowatch.ultimatefilemanager.util.TransferConflictHelper.ConflictAction.SKIP) {
                                        outcomeTracker.recordSkipped()
                                        return
                                    }

                                    val finalPath = if (resolvedAction == za.kilowatch.ultimatefilemanager.util.TransferConflictHelper.ConflictAction.KEEP_BOTH)
                                        za.kilowatch.ultimatefilemanager.util.TransferConflictHelper.uniqueNetworkPath(currentDestPath, itemName, destChildren)
                                    else targetPath

                                    fileCounter[0]++
                                    val useTmp = dstShare.type != ShareType.AWS_S3 && dstShare.type != ShareType.IDRIVE_E2 && dstShare.type != ShareType.WEBDAV && dstShare.type != ShareType.NFS && dstShare.type != ShareType.TV
                                    val tmpPath = if (useTmp) "$finalPath.ufm_tmp" else finalPath
                                    var writeAttempted = false
                                    var destVerified = false
                                    try {
                                        onProgress(itemName, 0, actualItem.size, fileCounter[0], totalFiles)
                                        writeAttempted = true
                                        za.kilowatch.ultimatefilemanager.util.TransferConflictHelper.copyNetworkFileToNetwork(
                                            srcShare, actualItem, dstShare, tmpPath, onProgress, fileCounter[0], totalFiles,
                                            onConnectionReady = { conn -> currentTransferConnection = conn }
                                        )
                                        currentTransferConnection = null
                                        
                                        if (resolvedAction == za.kilowatch.ultimatefilemanager.util.TransferConflictHelper.ConflictAction.OVERWRITE && useTmp) {
                                            try {
                                                when (dstShare.type) {
                                                    ShareType.SMB -> SmbShareClient.deleteFile(dstShare, finalPath)
                                                    ShareType.FTP -> FtpShareClient.deleteFile(dstShare, finalPath)
                                                    ShareType.TV -> TvShareClient.deleteFile(dstShare, finalPath)
                                                    ShareType.SFTP, ShareType.SCP -> SshShareClient.delete(dstShare, finalPath, false) // This is a file (tmpPath renamed to finalPath)
                                                    ShareType.ONEDRIVE -> OnedriveShareClient.deleteFile(dstShare, finalPath)
                                                    ShareType.GOOGLE_DRIVE -> GoogleDriveShareClient.deleteFile(dstShare, finalPath)
                                                    ShareType.DROPBOX -> DropboxShareClient.deleteFile(dstShare, finalPath)
                                                    ShareType.AWS_S3, ShareType.IDRIVE_E2 -> S3ShareClient.deleteFile(dstShare, finalPath)
                                                    ShareType.WEBDAV -> WebDavShareClient.deleteFile(dstShare, finalPath)
                                                    ShareType.NFS -> NfsShareClient.deleteFile(dstShare, finalPath)
                                                    ShareType.DLNA -> throw UnsupportedOperationException("DLNA is read-only")
                                                }
                                            } catch (_: Exception) {}
                                        }
                                        
                                        if (useTmp) {
                                            when (dstShare.type) {
                                            ShareType.SMB -> SmbShareClient.rename(dstShare, tmpPath, finalPath)
                                            ShareType.FTP -> FtpShareClient.rename(dstShare, tmpPath, finalPath)
                                            ShareType.TV -> TvShareClient.rename(dstShare, tmpPath, finalPath)
                                            ShareType.SFTP, ShareType.SCP -> SshShareClient.rename(dstShare, tmpPath, finalPath)
                                            ShareType.ONEDRIVE -> OnedriveShareClient.rename(dstShare, tmpPath, finalPath)
                                            ShareType.GOOGLE_DRIVE -> GoogleDriveShareClient.rename(dstShare, tmpPath, finalPath)
                                            ShareType.DROPBOX -> DropboxShareClient.rename(dstShare, tmpPath, finalPath)
                                            ShareType.AWS_S3, ShareType.IDRIVE_E2 -> S3ShareClient.rename(dstShare, tmpPath, finalPath)
                                            ShareType.WEBDAV -> WebDavShareClient.rename(dstShare, tmpPath, finalPath)
                                            ShareType.NFS -> NfsShareClient.rename(dstShare, tmpPath, finalPath)
                                            ShareType.DLNA -> throw UnsupportedOperationException("DLNA is read-only")
                                            }
                                        }

                                        za.kilowatch.ultimatefilemanager.util.TransferConflictHelper.verifyRemoteWriteSize(dstShare, finalPath, actualItem.size)
                                        destVerified = true

                                        if (isMove) {
                                            when (srcShare.type) {
                                                ShareType.SMB -> SmbShareClient.deleteFile(srcShare, actualItem.path)
                                                ShareType.FTP -> FtpShareClient.deleteFile(srcShare, actualItem.path)
                                                ShareType.TV -> TvShareClient.deleteFile(srcShare, actualItem.path)
                                                ShareType.SFTP, ShareType.SCP -> SshShareClient.delete(srcShare, actualItem.path, actualItem.isDirectory)
                                                ShareType.ONEDRIVE -> OnedriveShareClient.deleteFile(srcShare, actualItem.path)
                                                ShareType.GOOGLE_DRIVE -> GoogleDriveShareClient.deleteFile(srcShare, actualItem.path)
                                                ShareType.DROPBOX -> DropboxShareClient.deleteFile(srcShare, actualItem.path)
                                                ShareType.AWS_S3, ShareType.IDRIVE_E2 -> S3ShareClient.deleteFile(srcShare, actualItem.path)
                                                ShareType.WEBDAV -> WebDavShareClient.deleteFile(srcShare, actualItem.path)
                                                ShareType.NFS -> NfsShareClient.deleteFile(srcShare, actualItem.path)
                                                ShareType.DLNA -> throw UnsupportedOperationException("DLNA is read-only")
                                            }
                                            FileTagsManager.onPathMoved(this@TwinWindowActivity, actualItem.path, finalPath)
                                        } else {
                                            FileTagsManager.onPathCopied(this@TwinWindowActivity, actualItem.path, finalPath)
                                        }
                                        outcomeTracker.recordSuccess()
                                    } catch (e: CancellationException) {
                                        if (!destVerified && (useTmp || (dstShare.type == ShareType.TV && writeAttempted))) {
                                            withContext(kotlinx.coroutines.NonCancellable) {
                                                runCatching {
                                                    when (dstShare.type) {
                                                        ShareType.SMB -> SmbShareClient.deleteFile(dstShare, tmpPath)
                                                        ShareType.FTP -> FtpShareClient.deleteFile(dstShare, tmpPath)
                                                        ShareType.TV -> TvShareClient.deleteFile(dstShare, tmpPath)
                                                        ShareType.SFTP, ShareType.SCP -> SshShareClient.delete(dstShare, tmpPath, false)
                                                        ShareType.ONEDRIVE -> OnedriveShareClient.deleteFile(dstShare, tmpPath)
                                                        ShareType.GOOGLE_DRIVE -> GoogleDriveShareClient.deleteFile(dstShare, tmpPath)
                                                        ShareType.DROPBOX -> DropboxShareClient.deleteFile(dstShare, tmpPath)
                                                        ShareType.AWS_S3, ShareType.IDRIVE_E2 -> S3ShareClient.deleteFile(dstShare, tmpPath)
                                                        ShareType.WEBDAV -> WebDavShareClient.deleteFile(dstShare, tmpPath)
                                                        ShareType.NFS -> NfsShareClient.deleteFile(dstShare, tmpPath)
                                                        ShareType.DLNA -> {}
                                                    }
                                                }
                                            }
                                        }
                                        throw e
                                    } catch (e: Exception) {
                                        if (!destVerified && (useTmp || (dstShare.type == ShareType.TV && writeAttempted))) {
                                            withContext(kotlinx.coroutines.NonCancellable) {
                                                runCatching {
                                                    when (dstShare.type) {
                                                        ShareType.SMB -> SmbShareClient.deleteFile(dstShare, tmpPath)
                                                        ShareType.FTP -> FtpShareClient.deleteFile(dstShare, tmpPath)
                                                        ShareType.TV -> TvShareClient.deleteFile(dstShare, tmpPath)
                                                        ShareType.SFTP, ShareType.SCP -> SshShareClient.delete(dstShare, tmpPath, false)
                                                        ShareType.ONEDRIVE -> OnedriveShareClient.deleteFile(dstShare, tmpPath)
                                                        ShareType.GOOGLE_DRIVE -> GoogleDriveShareClient.deleteFile(dstShare, tmpPath)
                                                        ShareType.DROPBOX -> DropboxShareClient.deleteFile(dstShare, tmpPath)
                                                        ShareType.AWS_S3, ShareType.IDRIVE_E2 -> S3ShareClient.deleteFile(dstShare, tmpPath)
                                                        ShareType.WEBDAV -> WebDavShareClient.deleteFile(dstShare, tmpPath)
                                                        ShareType.NFS -> NfsShareClient.deleteFile(dstShare, tmpPath)
                                                        ShareType.DLNA -> {}
                                                    }
                                                }
                                            }
                                        }
                                        if (isCancelled) throw CancellationException()
                                        za.kilowatch.ultimatefilemanager.util.GoRoLog.e("TwinWindow", "Error: ${e.message}")
                                        recordNetFailure(itemName, e, currentDestPath)
                                    }
                                }
                            }
                        }

                        for (it in files) {
                            coroutineContext.ensureActive()
                            processItemNet(it, dstPath)
                        }
                        } // end else !preAccess.isKnownReadOnly
                }
            } catch (e: CancellationException) {
                isCancelled = true
                throw e
            } catch (e: Throwable) {
                za.kilowatch.ultimatefilemanager.tasks.BackgroundTaskRegistry.markFailed(twinTaskId, e.message)
                throw e
            } finally {
                when {
                    isCancelled -> za.kilowatch.ultimatefilemanager.tasks.BackgroundTaskRegistry.markCancelled(twinTaskId)
                    else -> za.kilowatch.ultimatefilemanager.tasks.BackgroundTaskRegistry.markCompleted(twinTaskId)
                }
                withContext(Dispatchers.Main) {
                    if (!isFinishing && !isDestroyed) {
                        runCatching { dialog.dismiss() }
                    }
                    refreshFragment(getPane1())
                    refreshFragment(getPane2())

                    // Clear selections
                    (getPane1() as? FileBrowserFragment)?.exitSelectionMode()
                    (getPane1() as? NetworkBrowserFragment)?.exitSelectionMode()
                    (getPane1() as? AppBrowserFragment)?.exitSelectionMode()
                    (getPane2() as? FileBrowserFragment)?.exitSelectionMode()
                    (getPane2() as? NetworkBrowserFragment)?.exitSelectionMode()
                    (getPane2() as? AppBrowserFragment)?.exitSelectionMode()

                    if (!isCancelled) {
                        (target as? FileBrowserFragment)?.getCurrentDir()?.let { destDir ->
                            za.kilowatch.ultimatefilemanager.sync.advanced.InstantSyncWatcher.notifyDirectoryChanged(this@TwinWindowActivity, destDir.absolutePath)
                        }
                        val opLabel = if (isMove) getString(R.string.action_move) else getString(R.string.action_copy)
                        val successMsg = if (isMove) getString(R.string.move_complete) else getString(R.string.copy_complete)
                        if (target is NetworkBrowserFragment || outcomeTracker.failedCount > 0 || outcomeTracker.isAllSkipped) {
                            za.kilowatch.ultimatefilemanager.ui.TransferResultDialogHelper.showOutcome(
                                context = this@TwinWindowActivity,
                                operationLabel = opLabel,
                                successMessage = successMsg,
                                tracker = outcomeTracker,
                                onSuccessFeedback = { msg -> showPremiumSnackbar(msg) }
                            )
                        } else {
                            showPremiumSnackbar(successMsg)
                        }
                    }
                    onCompleted?.invoke(!isCancelled && outcomeTracker.failedCount == 0)
                }
            }
        }
    }

    private suspend fun countAllItems(items: List<Any>, share: NetworkShare? = null): Int {
        var count = 0
        for (item in items) {
            val actualItem = if (item is AppItem) File(item.sourceDir) else item
            if (actualItem is File) {
                count += if (actualItem.isDirectory) za.kilowatch.ultimatefilemanager.util.TransferConflictHelper.countLocalFiles(actualItem) else 1
            } else if (actualItem is NetworkFile) {
                count += if (actualItem.isDirectory && share != null) {
                    za.kilowatch.ultimatefilemanager.util.TransferConflictHelper.countNetworkFiles(share, actualItem.path)
                } else {
                    1
                }
            }
        }
        return if (count == 0) items.size else count
    }

    private suspend fun syncFolderWithIndex(directory: File, storageId: String, storageType: String) {
        if (storageId.isEmpty()) return
        if (UfmApplication.indexingRepository.hasUserDeclinedIndexing(storageId)) return
        
        try {
            val db = za.kilowatch.ultimatefilemanager.indexing.UfmIndexingDatabase.getInstance(this@TwinWindowActivity)
            val dao = db.fileIndexDao()
            val metadataExtractor = za.kilowatch.ultimatefilemanager.indexing.MetadataExtractor(this@TwinWindowActivity)
            
            val actualFiles: List<File> = if (za.kilowatch.ultimatefilemanager.storage.ShizukuShellWrapper.canUseShizukuForPath(directory.absolutePath)) {
                when (val res = za.kilowatch.ultimatefilemanager.storage.ShizukuShellWrapper.listFilesDetailed(directory.absolutePath)) {
                    is za.kilowatch.ultimatefilemanager.storage.ShizukuShellWrapper.ShizukuListResult.Success -> res.files
                    is za.kilowatch.ultimatefilemanager.storage.ShizukuShellWrapper.ShizukuListResult.PermissionDenied,
                    is za.kilowatch.ultimatefilemanager.storage.ShizukuShellWrapper.ShizukuListResult.Error -> return
                }
            } else if (za.kilowatch.ultimatefilemanager.storage.SafTreeManager.hasTreePermissionForPath(this@TwinWindowActivity, directory.absolutePath)) {
                za.kilowatch.ultimatefilemanager.storage.SafTreeManager.listFiles(this@TwinWindowActivity, directory.absolutePath)
            } else {
                directory.listFiles()?.toList() ?: emptyList<File>()
            }
            val actualFilePaths = actualFiles.map { it.absolutePath }.toSet()
            
            val fileIndices = actualFiles.map { 
                metadataExtractor.extractMetadata(it, storageId, storageType, za.kilowatch.ultimatefilemanager.indexing.MetadataExtractor.HashAlgorithm.NONE) 
            }
            if (fileIndices.isNotEmpty()) {
                dao.insertAll(fileIndices)
            }
            
            val existingInDb = dao.getFilesInFolder(directory.absolutePath)
            val stalePaths = existingInDb.map { it.path }.filter { it !in actualFilePaths }
            stalePaths.forEach { dao.deleteByPath(it) }
            
            za.kilowatch.ultimatefilemanager.util.GoRoLog.d("TwinWindow", "Synchronized folder to DB index: ${directory.absolutePath}")
        } catch (e: Exception) {
            za.kilowatch.ultimatefilemanager.util.GoRoLog.e("TwinWindow", "Error syncing folder: ${e.message}")
        }
    }

    private fun itemBaseName(item: Any): String = when (item) {
        is File        -> item.name
        is NetworkFile -> item.name
        is AppItem     -> {
            val useXapk = item.splitSourceDirs.isNotEmpty() || item.hasObb
            if (useXapk) "${item.name}.xapk" else "${item.name}.apk"
        }
        else -> ""
    }

    private fun refreshFragment(fragment: Fragment?) {
        if (fragment == null || !fragment.isAdded) return
        if (fragment is FileBrowserFragment) fragment.refresh()
        else if (fragment is NetworkBrowserFragment) fragment.loadDirectory()
    }

    private fun getPane1(): Fragment? {
        return supportFragmentManager.findFragmentById(R.id.pane1) ?: pane1
    }

    private fun getPane2(): Fragment? {
        return supportFragmentManager.findFragmentById(R.id.pane2) ?: pane2
    }

    private fun switchActivePane() {
        val p1Id = R.id.pane1
        val p2Id = R.id.pane2
        val inPane1 = findViewById<View>(p1Id)?.hasFocus() == true
        val targetFragment = if (inPane1) getPane2() else getPane1()
        targetFragment?.view?.findViewById<View>(R.id.recyclerFiles)?.requestFocus()
            ?: findViewById<View>(if (inPane1) p2Id else p1Id)?.requestFocus()
    }

    private fun focusPane(paneNumber: Int) {
        val p1Id = R.id.pane1
        val p2Id = R.id.pane2
        val targetFragment = if (paneNumber == 1) getPane1() else getPane2()
        val targetContainerId = if (paneNumber == 1) p1Id else p2Id
        targetFragment?.view?.findViewById<View>(R.id.recyclerFiles)?.requestFocus()
            ?: findViewById<View>(targetContainerId)?.requestFocus()
    }

    override fun dispatchKeyEvent(event: android.view.KeyEvent): Boolean {
        val isTv = za.kilowatch.ultimatefilemanager.util.DeviceUtils.isTvDevice(this)
        if (!isTv && za.kilowatch.ultimatefilemanager.settings.KeyboardPreferenceManager.isMasterEnabled(this)) {
            val keyCode = event.keyCode
            val isDualPaneEnabled = za.kilowatch.ultimatefilemanager.settings.KeyboardPreferenceManager.isDualPaneSwitchEnabled(this)
            val isInputFocused = currentFocus is android.widget.EditText

            if (!isInputFocused && event.action == android.view.KeyEvent.ACTION_DOWN) {
                if (isDualPaneEnabled) {
                    if (keyCode == android.view.KeyEvent.KEYCODE_TAB || (event.isCtrlPressed && keyCode == android.view.KeyEvent.KEYCODE_W)) {
                        switchActivePane()
                        return true
                    }
                    if (keyCode == android.view.KeyEvent.KEYCODE_1 && !event.isCtrlPressed && !event.isAltPressed && !event.isShiftPressed) {
                        focusPane(1)
                        return true
                    }
                    if (keyCode == android.view.KeyEvent.KEYCODE_2 && !event.isCtrlPressed && !event.isAltPressed && !event.isShiftPressed) {
                        focusPane(2)
                        return true
                    }
                }
            }

            val focusedFrag = getFocusedFragment()
            if (focusedFrag is FileBrowserFragment && focusedFrag.handleKeyEvent(event)) {
                return true
            }
        }

        if (isTv) {
            if (event.action == android.view.KeyEvent.ACTION_DOWN && event.keyCode == android.view.KeyEvent.KEYCODE_MENU) {
                val activeFrag = getFocusedFragment()
                val handled = when (activeFrag) {
                    is FileBrowserFragment -> activeFrag.toggleTvSelectionDrawer()
                    is za.kilowatch.ultimatefilemanager.network.NetworkBrowserFragment -> activeFrag.toggleTvSelectionDrawer()
                    else -> false
                }
                if (handled) return true
            }
            val isVerticalSplit = za.kilowatch.ultimatefilemanager.settings.TwinWindowPreferenceManager.isVerticalSplit(this)
            if (!isVerticalSplit) {
                val isLeftOrRight = event.keyCode == android.view.KeyEvent.KEYCODE_DPAD_LEFT || event.keyCode == android.view.KeyEvent.KEYCODE_DPAD_RIGHT
                if (isLeftOrRight && event.action == android.view.KeyEvent.ACTION_DOWN) {
                    val p1Id = R.id.pane1
                    val p2Id = R.id.pane2
                    val focusedView = currentFocus
                    val inPane1 = findViewById<View>(p1Id)?.hasFocus() == true
                    val inPane2 = findViewById<View>(p2Id)?.hasFocus() == true
                    val activeFragment = if (inPane1) getPane1() else if (inPane2) getPane2() else null

                    if (activeFragment != null) {
                        val activeRecycler = activeFragment.view?.findViewById<androidx.recyclerview.widget.RecyclerView>(R.id.recyclerFiles)
                        val isFileItem = activeRecycler != null && focusedView != null && activeRecycler.findContainingViewHolder(focusedView) != null

                        if (isFileItem) {
                            val pillsVisible = activeFragment.view?.findViewById<View>(R.id.layoutActionPillsScroll)?.visibility == View.VISIBLE
                            if (pillsVisible) {
                                val pillCopy = activeFragment.view?.findViewById<View>(R.id.btnPillCopy)
                                pillCopy?.requestFocus()
                                return true
                            } else {
                                val nextPaneFragment = if (inPane1) getPane2() else getPane1()
                                val nextRecyclerView = nextPaneFragment?.view?.findViewById<View>(R.id.recyclerFiles)
                                if (nextRecyclerView != null) {
                                    nextRecyclerView.requestFocus()
                                } else {
                                    findViewById<View>(p2Id)?.requestFocus()
                                }
                                if (inPane1) selectedPaneIndex = 2 else if (inPane2) selectedPaneIndex = 1
                                return true
                            }
                        }
                    }
                } else if (isLeftOrRight && event.action == android.view.KeyEvent.ACTION_UP) {
                    val focusedView = currentFocus
                    val inPane1 = findViewById<View>(R.id.pane1)?.hasFocus() == true
                    val inPane2 = findViewById<View>(R.id.pane2)?.hasFocus() == true
                    val activeFragment = if (inPane1) getPane1() else if (inPane2) getPane2() else null
                    if (activeFragment != null) {
                        val activeRecycler = activeFragment.view?.findViewById<androidx.recyclerview.widget.RecyclerView>(R.id.recyclerFiles)
                        val isFileItem = activeRecycler != null && focusedView != null && activeRecycler.findContainingViewHolder(focusedView) != null
                        if (isFileItem) return true
                    }
                }
            }
        }
        return super.dispatchKeyEvent(event)
    }

    private fun getFocusedFragment(): Fragment? {
        if (findViewById<View>(R.id.pane1)?.hasFocus() == true) return getPane1()
        if (findViewById<View>(R.id.pane2)?.hasFocus() == true) return getPane2()

        // Fallback: if neither has focus (e.g. focus is on a title), return pane 1
        return getPane1()
    }

    private fun dispatchBackPressToFragment(fragment: Fragment?): Boolean {
        return when (fragment) {
            is FileBrowserFragment -> fragment.handleBackPress()
            is NetworkBrowserFragment -> fragment.handleBackPress()
            is AppBrowserFragment -> fragment.handleBackPress()
            else -> false
        }
    }

    fun onPasteRequested(targetFragment: Fragment) {
        if (!FileClipboard.hasItems()) return
        if (checkTargetReadOnlyAndPrompt(targetFragment)) return

        za.kilowatch.ultimatefilemanager.ui.ClipboardSheetHelper.show(
            activity = this,
            anchorView = findViewById(android.R.id.content),
            onPasteAll = { pasteClipboardSlots(targetFragment, targetSlotId = null) },
            onPasteSlot = { slotId -> pasteClipboardSlots(targetFragment, targetSlotId = slotId) },
            onClipboardMutated = { updateBothPanesPasteFab() }
        )
    }

    private fun pasteClipboardSlots(targetFragment: Fragment, targetSlotId: Long?) {
        val slotsToPaste = if (targetSlotId != null) {
            FileClipboard.slots.filter { it.id == targetSlotId }
        } else {
            FileClipboard.slots.toList()
        }
        if (slotsToPaste.isEmpty()) return

        data class TransferBatch(
            val slotId: Long,
            val items: List<Any>,
            val isMove: Boolean,
            val srcShare: NetworkShare?,
            val isLastBatchInSlot: Boolean
        )

        val repo = za.kilowatch.ultimatefilemanager.network.NetworkShareRepository.getInstance(this)
        val onlineRepo = za.kilowatch.ultimatefilemanager.network.OnlineStorageRepository.getInstance(this)
        val batches = mutableListOf<TransferBatch>()

        for (slot in slotsToPaste) {
            // Group items within each slot by (isMove, sourceShareId, sourceRemotePath) so COPY and MOVE
            // operations never mix and each remote share resolves to its own NetworkShare.
            val grouped = linkedMapOf<Triple<Boolean, String, String>, MutableList<Any>>()
            for (item in slot.items) {
                val itemIsMove = item.operation == FileClipboard.Operation.MOVE || item.operation == FileClipboard.Operation.EXTRACT
                val key = when (item) {
                    is FileClipboard.ClipItem.Local -> Triple(itemIsMove, "", "")
                    is FileClipboard.ClipItem.Remote -> Triple(itemIsMove, item.sourceShareId, item.sourceRemotePath)
                }
                val payload: Any = when (item) {
                    is FileClipboard.ClipItem.Local -> item.file
                    is FileClipboard.ClipItem.Remote -> item.file
                }
                grouped.getOrPut(key) { mutableListOf() }.add(payload)
            }

            val entries = grouped.entries.toList()
            entries.forEachIndexed { idx, (key, payloadList) ->
                val (batchIsMove, shareId, remotePath) = key
                val resolvedShare = if (shareId.isNotEmpty()) {
                    var fromRepo = repo.getById(shareId)
                    if (fromRepo?.isServerMode == true && remotePath.isNotEmpty()) {
                        fromRepo = fromRepo.copy(remotePath = remotePath)
                    }
                    fromRepo ?: onlineRepo.getById(shareId)?.toNetworkShare()
                } else null
                batches.add(
                    TransferBatch(
                        slotId = slot.id,
                        items = payloadList,
                        isMove = batchIsMove,
                        srcShare = resolvedShare,
                        isLastBatchInSlot = idx == entries.lastIndex
                    )
                )
            }
        }

        if (batches.isEmpty()) return

        fun runBatch(index: Int) {
            if (index >= batches.size) {
                if (targetSlotId == null) {
                    FileClipboard.clear()
                }
                updateBothPanesPasteFab()
                return
            }
            val batch = batches[index]
            performTransfer(
                files = batch.items,
                target = targetFragment,
                isMove = batch.isMove,
                overrideSrcShare = batch.srcShare,
                onCompleted = { _ ->
                    if (batch.isLastBatchInSlot) {
                        FileClipboard.removeSlot(batch.slotId)
                    }
                    updateBothPanesPasteFab()
                    runBatch(index + 1)
                }
            )
        }
        runBatch(0)
    }

    private fun showPremiumSnackbar(message: String) {
        Snackbar.make(findViewById(android.R.id.content), message, Snackbar.LENGTH_SHORT).show()
    }

}

