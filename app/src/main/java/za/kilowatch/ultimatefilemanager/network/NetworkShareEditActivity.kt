package za.kilowatch.ultimatefilemanager.network

import android.os.Bundle
import android.text.Editable
import android.text.TextWatcher
import android.util.TypedValue
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.ImageButton
import android.widget.ImageView
import android.widget.TextView
import androidx.activity.enableEdgeToEdge
import androidx.appcompat.app.AppCompatActivity
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import com.google.android.material.button.MaterialButton
import com.google.android.material.textfield.TextInputEditText
import com.google.android.material.textfield.TextInputLayout
import za.kilowatch.ultimatefilemanager.R
import za.kilowatch.ultimatefilemanager.settings.ColorblindPalette
import za.kilowatch.ultimatefilemanager.util.DeviceUtils
import za.kilowatch.ultimatefilemanager.settings.FontSizeHelper
import za.kilowatch.ultimatefilemanager.settings.LocaleHelper
import za.kilowatch.ultimatefilemanager.storage.VaultCrypto
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.Uri
import android.net.wifi.WifiManager
import android.widget.ProgressBar
import android.widget.Toast
import androidx.activity.result.ActivityResultLauncher
import androidx.activity.result.contract.ActivityResultContracts
import java.io.File
import java.io.FileOutputStream
import java.net.Inet4Address
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.NetworkInterface
import java.net.Socket
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicInteger
import android.util.Log

/**
 * Add or edit a network share (SMB / FTP).
 * Pass EXTRA_SHARE_ID to edit an existing share; omit for a new one.
 *
 * SMB-only extras:
 *  - btnScanHosts    → scans LAN for TCP-445 hosts, shows discovery dialog, then credential popup
 *  - btnBrowseShares → lists top-level shares via jcifs-ng, lets user pick one for Remote Path
 */
class NetworkShareEditActivity : AppCompatActivity() {

    companion object {
        const val EXTRA_SHARE_ID = "share_id"
    }

    private lateinit var repo: NetworkShareRepository
    private var existingShare: NetworkShare? = null

    /** True only after a test connection has succeeded for the current form values. */
    private var connectionTested = false

    /** Tracks the last selected share type ID to avoid re-clearing fields on re-tap. */
    private var previousTypeId: Int? = null

    /** Host key / TLS certificate fingerprint detected or accepted during connection test (SSH/FTPS). */
    private var testedHostKeyFingerprint: String? = null
    private var testedHostKeyHost: String? = null
    private var testedHostKeyPort: Int = -1
    private var lastFtpTlsMode: String = "PLAIN"

    // Views
    private lateinit var etName:          TextInputEditText
    private lateinit var etHost:          TextInputEditText
    private lateinit var etPort:          TextInputEditText
    private lateinit var etUsername:      TextInputEditText
    private lateinit var etPassword:      TextInputEditText

    private lateinit var tilUsername:     TextInputLayout
    private lateinit var tilPassword:     TextInputLayout

    private var chipSmb:          MaterialButton? = null
    private var chipFtp:          MaterialButton? = null
    private var chipSftp:         MaterialButton? = null
    private var chipScp:          MaterialButton? = null
    private var chipNfs:          MaterialButton? = null
    private var chipDlna:         MaterialButton? = null

    // DLNA-specific views
    private lateinit var btnSelectDlnaDevice: MaterialButton
    private lateinit var txtDlnaSelectedDevice: TextView
    private lateinit var layerHost: View
    private lateinit var layerPort: TextInputLayout
    private lateinit var layerPath: View
    private var selectedDlnaServer: DlnaServerInfo? = null

    private lateinit var tilDomain:       TextInputLayout
    private lateinit var etDomain:        TextInputEditText
    private lateinit var etPath:          TextInputEditText
    private var layerSmbProtocol:         View? = null
    private var chipSmbAuto:              MaterialButton? = null
    private var chipSmb2:                 MaterialButton? = null
    private var chipSmb3:                 MaterialButton? = null

    // FTP Encryption & TLS options (FTP only)
    private var layoutFtpOptions:         View? = null
    private var chipFtpPlain:             MaterialButton? = null
    private var chipFtpExplicit:          MaterialButton? = null
    private var chipFtpImplicit:          MaterialButton? = null
    private var rowFtpAllowInsecureTls:   View? = null
    private var cbFtpAllowInsecureTls:    com.google.android.material.materialswitch.MaterialSwitch? = null

    private var chipReadOnly:             MaterialButton? = null
    private var chipReadWrite:            MaterialButton? = null
    private var swExposeToSaf:            com.google.android.material.materialswitch.MaterialSwitch? = null

    private lateinit var txtResult:       TextView
    private lateinit var txtHostKeyFingerprint: TextView
    private lateinit var btnTest:         View
    private lateinit var btnSave:         View
    private lateinit var txtTitle:        TextView
    private lateinit var btnScanHosts:    ImageButton
    private lateinit var btnScanNfsHosts: ImageButton
    private lateinit var btnBrowseShares: ImageButton

    // SMB Connection Type toggle (Share / Server)
    private var layerSmbConnectionType:   View? = null
    private var chipSmbShare:             MaterialButton? = null
    private var chipSmbServer:            MaterialButton? = null

    // Credentials Card
    private lateinit var cardCredentials: View

    // SSH views
    private lateinit var cardSshAuth:     View
    private lateinit var btnToggleSshAuth: MaterialButton
    private lateinit var etPrivateKey:    TextInputEditText
    private lateinit var btnPickKey:      View
    private lateinit var cbUseKeychain:   com.google.android.material.materialswitch.MaterialSwitch

    // NFS-specific views
    private var layerNfsVersion:  View? = null
    private var chipNfsAuto:      MaterialButton? = null
    private var chipNfs3:         MaterialButton? = null
    private var chipNfs4:         MaterialButton? = null
    private var layerNfsDebugLog: View? = null
    private var txtNfsDebugLog:  TextView? = null
    private var btnCopyDebugLog: View? = null

    // Transfer threads views (FTP / SFTP / SCP)
    private var layerTransferThreads: View? = null
    private var chipThreadsDefault:   MaterialButton? = null
    private var chipThreads1:         MaterialButton? = null
    private var chipThreads2:         MaterialButton? = null
    private var chipThreads4:         MaterialButton? = null
    private var chipThreads8:         MaterialButton? = null

    private val pickKeyLauncher = registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        uri?.let { handleKeyPicked(it) }
    }

    override fun attachBaseContext(newBase: android.content.Context) {
        super.attachBaseContext(LocaleHelper.wrap(newBase))
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        za.kilowatch.ultimatefilemanager.settings.ThemeHelper.applyTheme(this)
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()

        val isTv = DeviceUtils.isTvDevice(this)
        setContentView(
            if (isTv) R.layout.activity_network_share_edit_tv
            else       R.layout.activity_network_share_edit
        )

        ViewCompat.setOnApplyWindowInsetsListener(findViewById(R.id.main)) { v, insets ->
            val sb = insets.getInsets(WindowInsetsCompat.Type.systemBars())
            val ime = insets.getInsets(WindowInsetsCompat.Type.ime())
            // Add 30dp extra padding when the soft keyboard is visible
            val extraKeyboardPadding = if (ime.bottom > 0) {
                TypedValue.applyDimension(
                    TypedValue.COMPLEX_UNIT_DIP, 30f, resources.displayMetrics
                ).toInt()
            } else 0
            v.setPadding(sb.left, sb.top, sb.right, sb.bottom + ime.bottom + extraKeyboardPadding)
            insets
        }

        repo = NetworkShareRepository.getInstance(this)

        bindViews()
        setupTypeToggle()
        setupUsernameWatcher()

        // If editing, populate fields
        val shareId = intent.getStringExtra(EXTRA_SHARE_ID)
        if (shareId != null) {
            existingShare = repo.getById(shareId)
            existingShare?.let { populateFields(it) }
            txtTitle.text = getString(R.string.network_edit_title_edit)
            // Editing an already-saved share: allow saving without re-testing
            connectionTested = true
        } else {
            // New share: Save is locked until test passes
            btnSave.isEnabled = false
        }

        // Any change to connection-relevant fields invalidates the previous test result
        setupConnectionInvalidationWatchers()

        findViewById<ImageView>(R.id.btnBack).setOnClickListener { finish() }
        btnTest.setOnClickListener { testConnection() }
        btnSave.setOnClickListener { saveShare() }

        // Discovery / browse buttons (gated by Android 17 Local Network Access)
        btnScanHosts.setOnClickListener {
            val isDlna = chipDlna?.isChecked == true
            ensureLocalNetworkPermission {
                if (isDlna) showDlnaScanDialog() else showScanDialog()
            }
        }
        btnScanNfsHosts.setOnClickListener {
            ensureLocalNetworkPermission { showNfsScanDialog() }
        }
        btnSelectDlnaDevice.setOnClickListener {
            ensureLocalNetworkPermission { showDlnaScanDialog() }
        }
        btnBrowseShares.setOnClickListener {
            val host = etHost.text?.toString()?.trim().orEmpty()
            if (LocalNetworkPermissionManager.isLoopbackAddress(host)) {
                showShareBrowserDialog()
            } else {
                ensureLocalNetworkPermission { showShareBrowserDialog() }
            }
        }

        updateLocalNetworkBanner()
    }

    private var pendingLocalNetAction: (() -> Unit)? = null

    private val localNetworkPermissionLauncher = registerForActivityResult(
        androidx.activity.result.contract.ActivityResultContracts.RequestPermission()
    ) { isGranted ->
        if (isGranted) {
            updateLocalNetworkBanner(visible = false)
            val action = pendingLocalNetAction
            pendingLocalNetAction = null
            action?.invoke()
        } else {
            pendingLocalNetAction = null
            updateLocalNetworkBanner(visible = true)
            Toast.makeText(this, R.string.toast_local_network_permission_required, Toast.LENGTH_SHORT).show()
        }
    }

    override fun onResume() {
        super.onResume()
        updateLocalNetworkBanner()
    }

    private fun updateLocalNetworkBanner(visible: Boolean = !LocalNetworkPermissionManager.hasPermission(this)) {
        LocalNetworkPermissionManager.bindBanner(
            activity = this,
            bannerRoot = findViewById(R.id.cardLocalNetBanner),
            launcher = localNetworkPermissionLauncher,
            visible = visible,
            onGranted = { updateLocalNetworkBanner(visible = false) },
            onDenied = { updateLocalNetworkBanner(visible = true) }
        )
    }

    private fun ensureLocalNetworkPermission(onGranted: () -> Unit) {
        if (LocalNetworkPermissionManager.hasPermission(this)) {
            updateLocalNetworkBanner(visible = false)
            onGranted()
            return
        }
        pendingLocalNetAction = onGranted
        LocalNetworkPermissionManager.checkOrRequest(
            activity = this,
            launcher = localNetworkPermissionLauncher,
            onGranted = {
                pendingLocalNetAction = null
                updateLocalNetworkBanner(visible = false)
                onGranted()
            },
            onDenied = {
                pendingLocalNetAction = null
                updateLocalNetworkBanner(visible = true)
            }
        )
    }

    private fun bindViews() {
        chipSmb          = findViewById(R.id.chipSmb)
        chipFtp          = findViewById(R.id.chipFtp)
        chipSftp         = findViewById(R.id.chipSftp)
        chipScp          = findViewById(R.id.chipScp)
        chipNfs          = findViewById(R.id.chipNfs)
        chipDlna         = findViewById(R.id.chipDlna)

        etName           = findViewById(R.id.etName)
        etHost           = findViewById(R.id.etHost)
        etPort           = findViewById(R.id.etPort)
        etUsername       = findViewById(R.id.etUsername)
        etPassword       = findViewById(R.id.etPassword)
        tilUsername      = findViewById(R.id.tilUsername)
        tilPassword      = findViewById(R.id.tilPassword)
        tilDomain        = findViewById(R.id.tilDomain)
        etDomain         = findViewById(R.id.etDomain)
        etPath           = findViewById(R.id.etPath)
        layerSmbProtocol = findViewById(R.id.cardSmbProtocol) ?: findViewById(R.id.layerSmbProtocol)
        chipSmbAuto      = findViewById(R.id.chipSmbAuto)
        chipSmb2         = findViewById(R.id.chipSmb2)
        chipSmb3         = findViewById(R.id.chipSmb3)

        // FTP Encryption & TLS options (FTP only)
        layoutFtpOptions       = findViewById(R.id.layoutFtpOptions)
        chipFtpPlain           = findViewById(R.id.chipFtpPlain)
        chipFtpExplicit        = findViewById(R.id.chipFtpExplicit)
        chipFtpImplicit        = findViewById(R.id.chipFtpImplicit)
        rowFtpAllowInsecureTls = findViewById(R.id.rowFtpAllowInsecureTls)
        cbFtpAllowInsecureTls  = findViewById(R.id.cbFtpAllowInsecureTls)

        chipReadOnly     = findViewById(R.id.chipReadOnly)
        chipReadWrite    = findViewById(R.id.chipReadWrite)

        txtResult        = findViewById(R.id.txtTestResult)
        txtHostKeyFingerprint = findViewById(R.id.txtHostKeyFingerprint)
        btnTest          = findViewById(R.id.btnTest)
        btnSave          = findViewById(R.id.btnSave)
        txtTitle         = findViewById(R.id.txtToolbarTitle)
        btnScanHosts     = findViewById(R.id.btnScanHosts)
        btnScanNfsHosts  = findViewById(R.id.btnScanNfsHosts)
        btnBrowseShares  = findViewById(R.id.btnBrowseShares)

        // SMB Connection Type toggle
        layerSmbConnectionType = findViewById(R.id.layerSmbConnectionType)
        chipSmbShare          = findViewById(R.id.chipSmbShare)
        chipSmbServer         = findViewById(R.id.chipSmbServer)

        // DLNA-specific views
        btnSelectDlnaDevice   = findViewById(R.id.btnSelectDlnaDevice)
        txtDlnaSelectedDevice = findViewById(R.id.txtDlnaSelectedDevice)
        layerHost             = findViewById(R.id.layerHost)
        layerPort             = findViewById(R.id.layerPort)
        layerPath             = findViewById(R.id.layerPath)

        cardCredentials  = findViewById(R.id.cardCredentials)
        cardSshAuth      = findViewById(R.id.cardSshAuth)
        etPrivateKey     = findViewById(R.id.etPrivateKey)
        btnPickKey       = findViewById(R.id.btnPickKey)
        cbUseKeychain    = findViewById(R.id.cbUseKeychain)
        findViewById<View?>(R.id.rowUseKeychain)?.setOnClickListener {
            cbUseKeychain.isChecked = !cbUseKeychain.isChecked
        }
        btnToggleSshAuth = findViewById(R.id.btnToggleSshAuth)
        layerNfsVersion  = findViewById(R.id.layerNfsVersion)
        chipNfsAuto      = findViewById(R.id.chipNfsAuto)
        chipNfs3         = findViewById(R.id.chipNfs3)
        chipNfs4         = findViewById(R.id.chipNfs4)
        layerNfsDebugLog = findViewById(R.id.layerNfsDebugLog)
        txtNfsDebugLog   = findViewById(R.id.txtNfsDebugLog)
        btnCopyDebugLog  = findViewById(R.id.btnCopyDebugLog)

        layerTransferThreads = findViewById(R.id.layerTransferThreads)
        chipThreadsDefault   = findViewById(R.id.chipThreadsDefault)
        chipThreads1         = findViewById(R.id.chipThreads1)
        chipThreads2         = findViewById(R.id.chipThreads2)
        chipThreads4         = findViewById(R.id.chipThreads4)
        chipThreads8         = findViewById(R.id.chipThreads8)

        swExposeToSaf    = findViewById(R.id.swExposeToSaf)
        findViewById<View?>(R.id.layoutTvExposeToSaf)?.setOnClickListener {
            swExposeToSaf?.let { sw -> sw.isChecked = !sw.isChecked }
        }
    }

    private fun handleKeyPicked(uri: Uri) {
        try {
            // SEC-MED-6: Extract only the leaf filename from the URI and strip unsafe characters
            // to prevent path traversal when writing to filesDir/ssh_keys/.
            val rawName = uri.lastPathSegment?.substringAfterLast('/') ?: "id_rsa"
            val fileName = rawName
                .replace("..", "")
                .replace("/", "")
                .replace("\\", "")
                .replace("\u0000", "")
                .trim()
                .ifBlank { "id_rsa" }
            val dir = File(filesDir, "ssh_keys")
            dir.mkdirs()
            val destFile = File(dir, fileName)
            
            contentResolver.openInputStream(uri)?.use { input ->
                FileOutputStream(destFile).use { output ->
                    input.copyTo(output)
                }
            }
            etPrivateKey.setText(destFile.absolutePath)
            resetConnectionTested()
        } catch (e: Exception) {
            Log.e("NetworkShareEdit", "Failed to copy key: ${e.message}")
        }
    }

    private fun setupTypeToggle() {
        // Ensure SMB is the default protocol for both mobile and TV
        chipSmb?.isChecked = true
        val isSmbNow = chipSmb?.isChecked == true
        val isDlnaNow = chipDlna?.isChecked == true
        val isNfsNow = chipNfs?.isChecked == true
        cardCredentials.visibility = if (isNfsNow || isDlnaNow) View.GONE else View.VISIBLE
        tilDomain.visibility       = if (isSmbNow) View.VISIBLE else View.GONE
        btnBrowseShares.visibility = if (isSmbNow) View.VISIBLE else View.GONE
        layerSmbProtocol?.visibility = if (isSmbNow) View.VISIBLE else View.GONE
        layerSmbConnectionType?.visibility = if (isSmbNow) View.VISIBLE else View.GONE

        // Apply initial connection type visibility
        applyConnectionTypeVisibility(isSmbNow)

        // DLNA initial visibility
        if (isDlnaNow) {
            applyDlnaVisibility()
        } else {
            btnScanHosts.visibility = if (isSmbNow) View.VISIBLE else View.GONE
        }

        val onTypeChange: (Int) -> Unit = { checkedId ->
            // Clear all provider-specific fields when switching to a different type.
            // Re-tapping the same type chip does NOT clear fields.
            if (previousTypeId != null && previousTypeId != checkedId) {
                clearShareFields()
            }
            previousTypeId = checkedId

            val isSmb = (checkedId == R.id.chipSmb)
            val isFtp = (checkedId == R.id.chipFtp)
            val isSsh = (checkedId == R.id.chipSftp || checkedId == R.id.chipScp)
            val isNfs = (checkedId == R.id.chipNfs)
            val isDlna = (checkedId == R.id.chipDlna)
            val isMultiThreadSupported = (checkedId == R.id.chipFtp || checkedId == R.id.chipSftp || checkedId == R.id.chipScp || checkedId == R.id.chipSmb)

            if (isDlna) {
                applyDlnaVisibility()
            } else {
                // Restore normal visibility when switching away from DLNA
                restoreNormalVisibility(isSmb, isFtp, isSsh, isNfs, isMultiThreadSupported)
            }

            resetConnectionTested()
        }

        // Protocol type buttons
        val typeButtons = listOf(chipSmb, chipFtp, chipSftp, chipScp, chipNfs, chipDlna)
        typeButtons.forEach { btn ->
            btn?.setOnClickListener { clicked ->
                typeButtons.forEach { it?.isChecked = (it == clicked) }
                onTypeChange(clicked.id)
            }
        }

        btnToggleSshAuth.setOnClickListener {
            if (cardSshAuth.visibility == View.VISIBLE) {
                cardSshAuth.visibility = View.GONE
                btnToggleSshAuth.text = getString(R.string.network_btn_show_ssh_auth)
            } else {
                cardSshAuth.visibility = View.VISIBLE
                btnToggleSshAuth.text = getString(R.string.network_btn_hide_ssh_auth)
            }
        }

        btnPickKey.setOnClickListener { pickKeyLauncher.launch(arrayOf("*/*")) }
        etPrivateKey.setOnClickListener { btnPickKey.performClick() }

        // ── SMB Connection Type (Share / Server) ──────────────────────────────
        chipSmbShare?.isChecked = true
        chipSmbServer?.isChecked = false

        val onConnTypeChange: () -> Unit = {
            val isServer = chipSmbServer?.isChecked == true
            layerPath.visibility = if (isServer) View.GONE else View.VISIBLE
            btnBrowseShares.visibility = if (isServer) View.GONE else View.VISIBLE
            resetConnectionTested()
        }

        val connButtons = listOf(chipSmbShare, chipSmbServer)
        connButtons.forEach { btn ->
            btn?.setOnClickListener { clicked ->
                connButtons.forEach { it?.isChecked = (it == clicked) }
                onConnTypeChange()
            }
        }

        // ── NFS Version Selector ──────────────────────────────────────────────
        val nfsButtons = listOf(chipNfsAuto, chipNfs3, chipNfs4)
        chipNfsAuto?.isChecked = true
        nfsButtons.forEach { btn ->
            btn?.setOnClickListener { clicked ->
                nfsButtons.forEach { it?.isChecked = (it == clicked) }
                resetConnectionTested()
            }
        }

        // ── SMB Protocol Selector ─────────────────────────────────────────────
        val smbProtoButtons = listOf(chipSmbAuto, chipSmb2, chipSmb3)
        chipSmbAuto?.isChecked = true
        smbProtoButtons.forEach { btn ->
            btn?.setOnClickListener { clicked ->
                smbProtoButtons.forEach { it?.isChecked = (it == clicked) }
                resetConnectionTested()
            }
        }

        // ── FTP Encryption Mode Selector (FTP only) ───────────────────────────
        val ftpModeButtons = listOf(chipFtpPlain, chipFtpExplicit, chipFtpImplicit)
        chipFtpPlain?.isChecked = true
        ftpModeButtons.forEach { btn ->
            btn?.setOnClickListener { clicked ->
                ftpModeButtons.forEach { it?.isChecked = (it == clicked) }
                val newMode = selectedFtpTlsMode()
                if (newMode != lastFtpTlsMode) {
                    // Per clarifications.md Q2: clear stored cert fingerprint when switching FTP TLS mode
                    testedHostKeyFingerprint = null
                    existingShare = existingShare?.copy(hostKeyFingerprint = null)
                    lastFtpTlsMode = newMode
                }
                updateFtpTlsControls(isFtp = (chipFtp?.isChecked == true), mode = newMode)
                resetConnectionTested()
            }
        }
        rowFtpAllowInsecureTls?.setOnClickListener {
            cbFtpAllowInsecureTls?.let { cb ->
                cb.isChecked = !cb.isChecked
            }
        }
        cbFtpAllowInsecureTls?.setOnCheckedChangeListener { _, _ ->
            resetConnectionTested()
        }

        // ── Access Mode Selector ──────────────────────────────────────────────
        val accessButtons = listOf(chipReadOnly, chipReadWrite)
        chipReadOnly?.isChecked = true
        chipReadWrite?.isChecked = false
        accessButtons.forEach { btn ->
            btn?.setOnClickListener { clicked ->
                accessButtons.forEach { it?.isChecked = (it == clicked) }
            }
        }

        // ── Transfer Threads Selector ───────────────────────────────────────
        val threadButtons = listOf(chipThreadsDefault, chipThreads1, chipThreads2, chipThreads4, chipThreads8)
        chipThreadsDefault?.isChecked = true
        threadButtons.forEach { btn ->
            btn?.setOnClickListener { clicked ->
                threadButtons.forEach { it?.isChecked = (it == clicked) }
            }
        }
    }

    /** Apply layerPath visibility based on whether the connection type is Server mode. */
    private fun applyConnectionTypeVisibility(isSmb: Boolean) {
        if (!isSmb) {
            layerPath.visibility = View.VISIBLE
            btnBrowseShares.visibility = View.GONE
            return
        }
        val isServer = chipSmbServer?.isChecked == true
        layerPath.visibility = if (isServer) View.GONE else View.VISIBLE
        btnBrowseShares.visibility = if (isServer) View.GONE else View.VISIBLE
    }

    /**
     * Clears all connection-specific fields. Called when the user switches
     * share types so that no stale credentials carry over.
     *
     * Preserves: [etName] (display name), [chipReadOnly] / [chipReadWrite] (Read Only / Read Write).
     * Also discards any in-progress edit reference so switching back to the
     * previous type does not restore old field values.
     */
    private fun clearShareFields() {
        etHost.setText("")
        etPort.setText("")
        etUsername.setText("")
        etPassword.setText("")
        etDomain.setText("WORKGROUP")
        etPath.setText("")
        etPrivateKey.setText("")
        cbUseKeychain.isChecked = false
        txtDlnaSelectedDevice.visibility = View.GONE
        txtDlnaSelectedDevice.text = ""
        selectedDlnaServer = null

        chipSmbAuto?.isChecked = true
        chipSmb2?.isChecked = false
        chipSmb3?.isChecked = false

        chipNfsAuto?.isChecked = true
        chipNfs3?.isChecked = false
        chipNfs4?.isChecked = false

        // Reset SMB connection type to Share
        chipSmbShare?.isChecked = true
        chipSmbServer?.isChecked = false

        // Reset FTP TLS state
        chipFtpPlain?.isChecked = true
        chipFtpExplicit?.isChecked = false
        chipFtpImplicit?.isChecked = false
        cbFtpAllowInsecureTls?.isChecked = false
        lastFtpTlsMode = "PLAIN"
        testedHostKeyFingerprint = null
        layerPort.placeholderText = null
        etPort.hint = null

        txtHostKeyFingerprint.visibility = View.GONE
        txtHostKeyFingerprint.text = ""
        txtResult.visibility = View.GONE
        cardSshAuth.visibility = View.GONE
        btnToggleSshAuth.text = getString(R.string.network_btn_show_ssh_auth)
        btnSave.isEnabled = false
        connectionTested = false
        // Discard the edit reference so switching back doesn't restore old data
        existingShare = null
    }

    /** Hide all non-DLNA fields and show DLNA device picker. */
    private fun applyDlnaVisibility() {
        layerHost.visibility = View.GONE
        layerPort.visibility = View.GONE
        layerPath.visibility = View.GONE
        tilUsername.visibility = View.GONE
        tilPassword.visibility = View.GONE
        tilDomain.visibility = View.GONE
        btnBrowseShares.visibility = View.GONE
        btnScanHosts.visibility = View.GONE
        btnScanNfsHosts.visibility = View.GONE
        layerSmbProtocol?.visibility = View.GONE
        layerSmbConnectionType?.visibility = View.GONE
        layoutFtpOptions?.visibility = View.GONE
        layerNfsVersion?.visibility = View.GONE
        btnToggleSshAuth.visibility = View.GONE
        cardSshAuth.visibility = View.GONE
        cardCredentials.visibility = View.GONE
        txtHostKeyFingerprint.visibility = View.GONE
        btnSelectDlnaDevice.visibility = View.VISIBLE

        // Force read-only for DLNA
        chipReadOnly?.isChecked = true
        chipReadWrite?.isChecked = false
        chipReadOnly?.isEnabled = false
        chipReadWrite?.isEnabled = false
    }

    /** Restore normal field visibility when switching away from DLNA. */
    private fun restoreNormalVisibility(
        isSmb: Boolean,
        isFtp: Boolean,
        isSsh: Boolean,
        isNfs: Boolean,
        isMultiThreadSupported: Boolean
    ) {
        layerHost.visibility = View.VISIBLE
        layerPort.visibility = View.VISIBLE
        tilDomain.visibility = if (isSmb) View.VISIBLE else View.GONE
        btnScanHosts.visibility = if (isSmb) View.VISIBLE else View.GONE
        layerSmbProtocol?.visibility = if (isSmb) View.VISIBLE else View.GONE
        layerSmbConnectionType?.visibility = if (isSmb) View.VISIBLE else View.GONE
        layoutFtpOptions?.visibility = if (isFtp) View.VISIBLE else View.GONE
        if (isFtp) {
            updateFtpTlsControls(isFtp = true, mode = selectedFtpTlsMode())
        } else {
            layerPort.placeholderText = null
            etPort.hint = null
        }
        btnSelectDlnaDevice.visibility = View.GONE
        // Apply connection type visibility (hides/shows layerPath + btnBrowseShares)
        applyConnectionTypeVisibility(isSmb)
        txtDlnaSelectedDevice.visibility = View.GONE

        // Credentials card visibility (hidden for NFS and DLNA)
        cardCredentials.visibility = if (isNfs) View.GONE else View.VISIBLE

        // NFS-specific visibility
        tilUsername.visibility = if (isNfs) View.GONE else View.VISIBLE
        tilPassword.visibility = if (isNfs) View.GONE else View.VISIBLE
        layerNfsVersion?.visibility = if (isNfs) View.VISIBLE else View.GONE
        btnScanNfsHosts.visibility = if (isNfs) View.VISIBLE else View.GONE

        layerTransferThreads?.visibility = if (isMultiThreadSupported) View.VISIBLE else View.GONE

        btnToggleSshAuth.visibility = if (isSsh) View.VISIBLE else View.GONE
        cardSshAuth.visibility = View.GONE
        btnToggleSshAuth.text = getString(R.string.network_btn_show_ssh_auth)

        val showFtpCert = isFtp && selectedFtpTlsMode() != "PLAIN"
        txtHostKeyFingerprint.visibility = if (isSsh || showFtpCert) View.VISIBLE else View.GONE
        if (isSsh) {
            txtHostKeyFingerprint.text = getString(R.string.ssh_host_key_not_verified)
            txtHostKeyFingerprint.setOnClickListener(null)
            txtHostKeyFingerprint.isClickable = false
            txtHostKeyFingerprint.isFocusable = false
        } else if (showFtpCert) {
            updateFtpFingerprintDisplay(testedHostKeyFingerprint ?: existingShare?.hostKeyFingerprint)
        }

        // Re-enable access mode
        chipReadOnly?.isEnabled = true
        chipReadWrite?.isEnabled = true
    }

    private fun selectedFtpTlsMode(): String = when {
        chipFtpExplicit?.isChecked == true -> "EXPLICIT"
        chipFtpImplicit?.isChecked == true -> "IMPLICIT"
        else -> "PLAIN"
    }

    private fun updateFtpTlsControls(isFtp: Boolean, mode: String) {
        layoutFtpOptions?.visibility = if (isFtp) View.VISIBLE else View.GONE
        if (!isFtp) return

        val isEncrypted = mode != "PLAIN"
        rowFtpAllowInsecureTls?.visibility = if (isEncrypted) View.VISIBLE else View.GONE
        // Use TextInputLayout.placeholderText (not etPort.hint) so it never overlaps
        // the floating "Port (leave blank for default)" label when the field is unfocused.
        etPort.hint = null
        layerPort.placeholderText = if (mode == "IMPLICIT") "990" else "21"

        if (isEncrypted) {
            updateFtpFingerprintDisplay(testedHostKeyFingerprint ?: existingShare?.hostKeyFingerprint)
        } else {
            txtHostKeyFingerprint.visibility = View.GONE
            txtHostKeyFingerprint.setOnClickListener(null)
            txtHostKeyFingerprint.isClickable = false
            txtHostKeyFingerprint.isFocusable = false
        }
    }

    private fun updateFtpFingerprintDisplay(fp: String?) {
        txtHostKeyFingerprint.visibility = View.VISIBLE
        if (!fp.isNullOrBlank()) {
            txtHostKeyFingerprint.text = getString(R.string.ftp_cert_verified, "SHA256:$fp")
            txtHostKeyFingerprint.isFocusable = true
            txtHostKeyFingerprint.isClickable = true
            txtHostKeyFingerprint.setOnClickListener {
                testedHostKeyFingerprint = null
                existingShare = existingShare?.copy(hostKeyFingerprint = null)
                txtHostKeyFingerprint.text = getString(R.string.ftp_cert_not_verified)
                txtHostKeyFingerprint.setOnClickListener(null)
                txtHostKeyFingerprint.isClickable = false
                txtHostKeyFingerprint.isFocusable = false
                resetConnectionTested()
            }
        } else {
            txtHostKeyFingerprint.text = getString(R.string.ftp_cert_not_verified)
            txtHostKeyFingerprint.setOnClickListener(null)
            txtHostKeyFingerprint.isClickable = false
            txtHostKeyFingerprint.isFocusable = false
        }
    }

    /**
     * Attaches simple TextWatchers to the fields that affect the connection.
     * Any edit resets the "test passed" flag and re-disables Save.
     */
    private fun setupConnectionInvalidationWatchers() {
        val invalidatingFields = listOf(etHost, etPort, etPassword, etPath)
        // etUsername already has its own watcher; piggyback invalidation there via afterTextChanged
        for (field in invalidatingFields) {
            field.addTextChangedListener(object : TextWatcher {
                override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) = Unit
                override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) = Unit
                override fun afterTextChanged(s: Editable?) = resetConnectionTested()
            })
        }
    }

    /** Marks the connection as untested and disables Save until the next successful test. */
    private fun resetConnectionTested() {
        if (connectionTested) {
            connectionTested = false
            btnSave.isEnabled = false
            testedHostKeyFingerprint = null
        }
    }

    /**
     * Watches the Username field. When the user types an email (contains '@'):
     *  - Sets the Domain field to the part after '@'
     *  - Locks the Domain field so it cannot be manually edited
     * When '@' is removed the Domain reverts to "WORKGROUP" and becomes editable again.
     */
    private fun setupUsernameWatcher() {
        etUsername.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) = Unit
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) = Unit
            override fun afterTextChanged(s: Editable?) {
                applyEmailDomainLogic(
                    username  = s?.toString() ?: "",
                    tilDomain = tilDomain,
                    etDomain  = etDomain
                )
                resetConnectionTested()
            }
        })
    }

    /**
     * Shared helper — auto-fills [etDomain] from the email domain when [username] contains '@',
     * and toggles the field's editability accordingly.
     */
    private fun applyEmailDomainLogic(
        username:  String,
        tilDomain: TextInputLayout,
        etDomain:  TextInputEditText,
        defaultDomain: String = "WORKGROUP"
    ) {
        val atIndex = username.indexOf('@')
        if (atIndex > 0) {
            val emailDomain = username.substring(atIndex + 1)
            // Only update if the text actually changed to avoid cursor-jump loops
            if (etDomain.text?.toString() != emailDomain) {
                etDomain.setText(emailDomain)
            }
            etDomain.isEnabled = false
            tilDomain.hint = getString(R.string.network_field_domain) + " (from username)"
        } else {
            etDomain.isEnabled = true
            tilDomain.hint = getString(R.string.network_field_domain)
            // Restore default text if the field was previously locked and is now blank
            if (etDomain.text.isNullOrBlank()) {
                etDomain.setText(defaultDomain)
            }
        }
    }

    private fun populateFields(share: NetworkShare) {
        val typeButtons = listOf(chipSmb, chipFtp, chipSftp, chipScp, chipNfs, chipDlna)
        when (share.type) {
            ShareType.SMB  -> typeButtons.forEach { it?.isChecked = (it?.id == R.id.chipSmb) }
            ShareType.FTP  -> typeButtons.forEach { it?.isChecked = (it?.id == R.id.chipFtp) }
            ShareType.SFTP -> typeButtons.forEach { it?.isChecked = (it?.id == R.id.chipSftp) }
            ShareType.SCP  -> typeButtons.forEach { it?.isChecked = (it?.id == R.id.chipScp) }
            ShareType.NFS  -> typeButtons.forEach { it?.isChecked = (it?.id == R.id.chipNfs) }
            ShareType.DLNA -> typeButtons.forEach { it?.isChecked = (it?.id == R.id.chipDlna) }
            else -> {}
        }
        etName.setText(share.name)
        etHost.setText(share.host)
        etPort.setText(if (share.port > 0) share.port.toString() else "")
        etUsername.setText(share.username)
        
        // Password (decrypted by repository during load)
        etPassword.setText(share.password)
        
        etDomain.setText(share.domain)
        etPath.setText(share.remotePath)
        etPrivateKey.setText(share.privateKeyPath ?: "")
        cbUseKeychain.isChecked = share.useKeychain
        
        if (share.type == ShareType.SMB) {
            val smbProtoButtons = listOf(chipSmbAuto, chipSmb2, chipSmb3)
            when (share.smbProtocol) {
                "SMB2" -> smbProtoButtons.forEach { it?.isChecked = (it?.id == R.id.chipSmb2) }
                "SMB3" -> smbProtoButtons.forEach { it?.isChecked = (it?.id == R.id.chipSmb3) }
                else   -> smbProtoButtons.forEach { it?.isChecked = (it?.id == R.id.chipSmbAuto) }
            }
            // Restore connection type toggle
            if (share.isServerMode) {
                chipSmbServer?.isChecked = true
                chipSmbShare?.isChecked = false
            } else {
                chipSmbShare?.isChecked = true
                chipSmbServer?.isChecked = false
            }
            // Apply connection type visibility so layerPath is hidden for server mode
            applyConnectionTypeVisibility(true)
        }
        
        if (share.readOnly) {
            chipReadOnly?.isChecked = true
            chipReadWrite?.isChecked = false
        } else {
            chipReadWrite?.isChecked = true
            chipReadOnly?.isChecked = false
        }

        swExposeToSaf?.isChecked = share.exposeToSaf

        // Initial visibility
        val isSsh = (share.type == ShareType.SFTP || share.type == ShareType.SCP)
        btnToggleSshAuth.visibility = if (isSsh) View.VISIBLE else View.GONE
        
        if (isSsh && !share.privateKeyPath.isNullOrBlank()) {
            cardSshAuth.visibility = View.VISIBLE
            btnToggleSshAuth.text = getString(R.string.network_btn_hide_ssh_auth)
        } else {
            cardSshAuth.visibility = View.GONE
            btnToggleSshAuth.text = getString(R.string.network_btn_show_ssh_auth)
        }
        
        val isSmb = (share.type == ShareType.SMB)
        tilDomain.visibility       = if (isSmb) View.VISIBLE else View.GONE
        btnScanHosts.visibility    = if (isSmb) View.VISIBLE else View.GONE
        layerSmbProtocol?.visibility = if (isSmb) View.VISIBLE else View.GONE
        layerSmbConnectionType?.visibility = if (isSmb) View.VISIBLE else View.GONE
        // Connection-type-dependent visibility (layerPath + btnBrowseShares)
        applyConnectionTypeVisibility(isSmb)

        val isNfs = (share.type == ShareType.NFS)
        cardCredentials.visibility = if (isNfs || share.type == ShareType.DLNA) View.GONE else View.VISIBLE
        tilUsername.visibility = if (isNfs) View.GONE else View.VISIBLE
        tilPassword.visibility = if (isNfs) View.GONE else View.VISIBLE

        // NFS version selector visibility + state
        layerNfsVersion?.visibility = if (isNfs) View.VISIBLE else View.GONE
        btnScanNfsHosts.visibility = if (isNfs) View.VISIBLE else View.GONE
        if (isNfs) {
            val nfsButtons = listOf(chipNfsAuto, chipNfs3, chipNfs4)
            when (share.nfsVersion) {
                0 -> nfsButtons.forEach { it?.isChecked = (it?.id == R.id.chipNfsAuto) }
                4 -> nfsButtons.forEach { it?.isChecked = (it?.id == R.id.chipNfs4) }
                else -> nfsButtons.forEach { it?.isChecked = (it?.id == R.id.chipNfs3) } // default v3
            }
        }

        // Transfer threads selector visibility + state (FTP / SFTP / SCP / SMB)
        val isMultiThreadSupported = (share.type == ShareType.FTP || share.type == ShareType.SFTP || share.type == ShareType.SCP || share.type == ShareType.SMB)
        layerTransferThreads?.visibility = if (isMultiThreadSupported) View.VISIBLE else View.GONE
        val threadButtons = listOf(chipThreadsDefault, chipThreads1, chipThreads2, chipThreads4, chipThreads8)
        when (share.parallelThreads) {
            1 -> threadButtons.forEach { it?.isChecked = (it?.id == R.id.chipThreads1) }
            2 -> threadButtons.forEach { it?.isChecked = (it?.id == R.id.chipThreads2) }
            4 -> threadButtons.forEach { it?.isChecked = (it?.id == R.id.chipThreads4) }
            8 -> threadButtons.forEach { it?.isChecked = (it?.id == R.id.chipThreads8) }
            else -> threadButtons.forEach { it?.isChecked = (it?.id == R.id.chipThreadsDefault) }
        }

        // DLNA-specific visibility when editing an existing DLNA share
        if (share.type == ShareType.DLNA) {
            applyDlnaVisibility()
            if (share.dlnaUdn.isNotBlank()) {
                txtDlnaSelectedDevice.text = getString(R.string.dlna_selected_device, share.name, share.host)
                txtDlnaSelectedDevice.visibility = View.VISIBLE
            }
        }

        val isFtp = (share.type == ShareType.FTP)
        layoutFtpOptions?.visibility = if (isFtp) View.VISIBLE else View.GONE
        if (isFtp) {
            val mode = FtpTlsMode.fromString(share.ftpTlsMode).name
            lastFtpTlsMode = mode
            val ftpModeButtons = listOf(chipFtpPlain, chipFtpExplicit, chipFtpImplicit)
            when (mode) {
                "EXPLICIT" -> ftpModeButtons.forEach { it?.isChecked = (it?.id == R.id.chipFtpExplicit) }
                "IMPLICIT" -> ftpModeButtons.forEach { it?.isChecked = (it?.id == R.id.chipFtpImplicit) }
                else       -> ftpModeButtons.forEach { it?.isChecked = (it?.id == R.id.chipFtpPlain) }
            }
            cbFtpAllowInsecureTls?.isChecked = share.allowInsecureTls
            testedHostKeyFingerprint = share.hostKeyFingerprint
            testedHostKeyHost = share.host
            testedHostKeyPort = share.port
            updateFtpTlsControls(isFtp = true, mode = mode)
        }

        // Host key / TLS certificate fingerprint display (SSH or encrypted FTP only)
        if (isSsh) {
            updateFingerprintDisplay(share)
        } else if (isFtp && FtpTlsMode.fromString(share.ftpTlsMode) != FtpTlsMode.PLAIN) {
            updateFtpFingerprintDisplay(share.hostKeyFingerprint)
        } else {
            txtHostKeyFingerprint.visibility = View.GONE
        }
    }

    private fun updateFingerprintDisplay(share: NetworkShare) {
        val fp = share.hostKeyFingerprint
        txtHostKeyFingerprint.visibility = View.VISIBLE
        if (fp != null && fp.isNotEmpty()) {
            txtHostKeyFingerprint.text = getString(R.string.ssh_host_key_verified, "SHA256:$fp")
            txtHostKeyFingerprint.setOnClickListener {
                // Clear fingerprint
                existingShare = existingShare?.copy(hostKeyFingerprint = null)
                txtHostKeyFingerprint.text = getString(R.string.ssh_host_key_not_verified)
            }
        } else {
            txtHostKeyFingerprint.text = getString(R.string.ssh_host_key_not_verified)
            txtHostKeyFingerprint.setOnClickListener(null)
        }
    }

    // ── SMB Host Scan ─────────────────────────────────────────────────────────

    private fun showScanDialog() {
        val isTv = DeviceUtils.isTvDevice(this)
        val dialogView = LayoutInflater.from(this).inflate(
            if (isTv) R.layout.dialog_smb_scan_tv else R.layout.dialog_smb_scan_mobile,
            null
        )

        val layerScanning = dialogView.findViewById<View>(R.id.layerScanning)
        val layerResults  = dialogView.findViewById<View>(R.id.layerResults)
        val txtNoHosts    = dialogView.findViewById<TextView>(R.id.txtNoHosts)
        val rvHosts       = dialogView.findViewById<RecyclerView>(R.id.rvHosts)

        val dialog = MaterialAlertDialogBuilder(this, R.style.UFM_Dialog)
            .setView(dialogView)
            .setCancelable(true)
            .create()

        dialog.window?.setBackgroundDrawable(android.graphics.drawable.ColorDrawable(android.graphics.Color.TRANSPARENT))

        dialogView.findViewById<View>(R.id.btnScanCancel).setOnClickListener { dialog.dismiss() }
        dialog.show()

        // Show results area immediately so hosts appear progressively as they respond
        layerScanning.visibility = View.VISIBLE
        layerResults.visibility  = View.VISIBLE
        txtNoHosts.visibility = View.GONE
        rvHosts.visibility    = View.VISIBLE
        rvHosts.layoutManager = LinearLayoutManager(this)

        val hostList = mutableListOf<String>()
        val adapter = SimpleStringAdapter(
            hostList, R.layout.item_smb_host, R.id.txtHostIp
        ) { ip ->
            dialog.dismiss()
            etHost.setText(ip)
            showCredentialDialog(ip)
        }
        rvHosts.adapter = adapter

        // Start scan on background thread with progressive results
        Thread {
            SmbDiscovery.scanLan(this) { ip ->
                runOnUiThread {
                    if (!dialog.isShowing) return@runOnUiThread
                    hostList.add(ip)
                    hostList.sortWith(compareBy { it.split(".").last().toIntOrNull() ?: 0 })
                    adapter.notifyItemInserted(hostList.indexOf(ip))
                }
            }
            runOnUiThread {
                if (!dialog.isShowing) return@runOnUiThread
                layerScanning.visibility = View.GONE
                if (hostList.isEmpty()) {
                    txtNoHosts.visibility = View.VISIBLE
                    rvHosts.visibility    = View.GONE
                }
            }
        }.start()
    }

    // ── Credential Dialog ─────────────────────────────────────────────────────

    /**
     * Shows the credential entry dialog for [host].
     * Pre-fills from any existing saved SMB share for that host, or from the current form.
     */
    private fun showCredentialDialog(host: String) {
        val isTv = DeviceUtils.isTvDevice(this)
        val dialogView = LayoutInflater.from(this).inflate(
            if (isTv) R.layout.dialog_smb_credentials_tv
            else      R.layout.dialog_smb_credentials_mobile,
            null
        )

        val txtCredHost  = dialogView.findViewById<TextView>(R.id.txtCredHost)
        val etCredUser   = dialogView.findViewById<TextInputEditText>(R.id.etCredUsername)
        val etCredPass   = dialogView.findViewById<TextInputEditText>(R.id.etCredPassword)
        val etCredDomain = dialogView.findViewById<TextInputEditText>(R.id.etCredDomain)

        txtCredHost.text = host

        // Pre-fill from any existing saved share with the same host
        val existing = repo.getAll().firstOrNull {
            it.type == ShareType.SMB && it.host.equals(host, ignoreCase = true)
        }
        // Credential dialog — find the domain TIL so we can run the same email-watcher logic
        val tilCredDomain = dialogView.findViewById<TextInputLayout>(R.id.tilCredDomain)

        if (existing != null) {
            etCredUser.setText(existing.username)
            etCredPass.setText(existing.password)
            etCredDomain.setText(existing.domain)
        } else {
            // Fall back to whatever is typed in the current form
            val curUser   = etUsername.text?.toString()?.trim() ?: ""
            val curDomain = etDomain.text?.toString()?.trim() ?: ""
            if (curUser.isNotBlank()) etCredUser.setText(curUser)
            etCredDomain.setText(if (curDomain.isNotBlank()) curDomain else "WORKGROUP")
        }

        // Apply initial state in case the pre-filled username is already an email
        applyEmailDomainLogic(etCredUser.text?.toString() ?: "", tilCredDomain, etCredDomain)

        // Watch the credential-dialog username field live
        etCredUser.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) = Unit
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) = Unit
            override fun afterTextChanged(s: Editable?) {
                applyEmailDomainLogic(
                    username  = s?.toString() ?: "",
                    tilDomain = tilCredDomain,
                    etDomain  = etCredDomain
                )
            }
        })

        val dialog = MaterialAlertDialogBuilder(this, R.style.UFM_Dialog)
            .setView(dialogView)
            .setCancelable(true)
            .create()

        dialog.window?.setBackgroundDrawable(android.graphics.drawable.ColorDrawable(android.graphics.Color.TRANSPARENT))

        dialogView.findViewById<View>(R.id.btnCredCancel).setOnClickListener { dialog.dismiss() }
        dialogView.findViewById<View>(R.id.btnCredConnect).setOnClickListener {
            // Copy credential fields back to the main form
            val credUser = etCredUser.text?.toString() ?: ""
            etUsername.setText(credUser)
            etPassword.setText(etCredPass.text?.toString() ?: "")
            // Domain from the credential dialog already reflects the email split;
            // sync it back (the main form watcher will immediately re-lock it if needed)
            etDomain.setText(etCredDomain.text?.toString()?.ifBlank { "WORKGROUP" } ?: "WORKGROUP")
            dialog.dismiss()
            // Automatically open the share browser only in Share mode.
            // In Server mode the user connects to the whole server, not a specific share.
            val isServerMode = chipSmbServer?.isChecked == true
            if (!isServerMode) {
                showShareBrowserDialog()
            }
        }

        dialog.show()
    }

    // ── Share Browser Dialog ──────────────────────────────────────────────────

    private fun showShareBrowserDialog() {
        val host     = etHost.text?.toString()?.trim() ?: ""
        val username = etUsername.text?.toString()?.trim() ?: ""
        val password = etPassword.text?.toString() ?: ""
        val domain   = etDomain.text?.toString()?.trim()?.ifBlank { "WORKGROUP" } ?: "WORKGROUP"

        if (host.isBlank()) {
            showErrorResult(getString(R.string.network_error_required))
            return
        }

        val isTv = DeviceUtils.isTvDevice(this)
        val dialogView = LayoutInflater.from(this).inflate(
            if (isTv) R.layout.dialog_smb_shares_tv else R.layout.dialog_smb_shares_mobile,
            null
        )

        val layerLoading    = dialogView.findViewById<View>(R.id.layerLoading)
        val layerSharesList = dialogView.findViewById<View>(R.id.layerSharesList)
        val txtNoShares     = dialogView.findViewById<TextView>(R.id.txtNoShares)
        val rvShares        = dialogView.findViewById<RecyclerView>(R.id.rvShares)

        val dialog = MaterialAlertDialogBuilder(this, R.style.UFM_Dialog)
            .setView(dialogView)
            .setCancelable(true)
            .create()

        dialog.window?.setBackgroundDrawable(android.graphics.drawable.ColorDrawable(android.graphics.Color.TRANSPARENT))

        dialogView.findViewById<View>(R.id.btnSharesCancel).setOnClickListener { dialog.dismiss() }
        dialog.show()

        Thread {
            var errorMsg: String? = null
            val allShares = runCatching {
                SmbDiscovery.listShares(host, username, password, domain)
            }.getOrElse { e ->
                errorMsg = e.message ?: getString(R.string.unknown_error)
                emptyList()
            }

            // Filter to only shares the current credentials can actually open.
            // This uses smbj (same library as actual browsing) so the result
            // is consistent — protected shares won't appear for GUEST/blank creds.
            val shares = allShares.filter { shareName ->
                SmbShareClient.isShareAccessible(host, shareName, username, password, domain)
            }

            runOnUiThread {
                if (!dialog.isShowing) return@runOnUiThread
                layerLoading.visibility    = View.GONE
                layerSharesList.visibility = View.VISIBLE

                if (shares.isEmpty()) {
                    txtNoShares.visibility = View.VISIBLE
                    txtNoShares.text = if (errorMsg != null) {
                        getString(R.string.could_not_list_shares_errormsg, errorMsg)
                    } else {
                        getString(R.string.smb_shares_none)
                    }
                    rvShares.visibility    = View.GONE
                } else {
                    txtNoShares.visibility = View.GONE
                    rvShares.visibility    = View.VISIBLE
                    rvShares.layoutManager = LinearLayoutManager(this)
                    rvShares.adapter = SimpleStringAdapter(
                        shares, R.layout.item_smb_share, R.id.txtShareName
                    ) { share ->
                        etPath.setText("/$share")
                        dialog.dismiss()
                    }
                }
            }
        }.start()
    }

    // ── DLNA Scan Dialog ──────────────────────────────────────────────────────

    /** Ports we probe during the active subnet sweep. */
    private val dlnaProbePorts = intArrayOf(8200, 8080)

    private fun showDlnaScanDialog() {
        // Check for any active network (Wi-Fi or Ethernet), not just Wi-Fi.
        val cm = getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
        val isConnected = cm?.activeNetwork != null
        if (!isConnected) {
            Toast.makeText(this, R.string.dlna_wifi_required, Toast.LENGTH_LONG).show()
            return
        }

        // Resolve the local subnet for the active-IP sweep.
        val localIp = getLocalIpAddress()
        val subnetIps = if (localIp != null) buildSubnetIpList(localIp) else emptyList()

        val isTv = DeviceUtils.isTvDevice(this)
        val dialogView = LayoutInflater.from(this).inflate(
            if (isTv) R.layout.dialog_smb_scan_tv else R.layout.dialog_smb_scan_mobile,
            null
        )

        val layerScanning = dialogView.findViewById<View>(R.id.layerScanning)
        val layerResults  = dialogView.findViewById<View>(R.id.layerResults)
        val txtNoHosts    = dialogView.findViewById<TextView>(R.id.txtNoHosts)
        val rvHosts       = dialogView.findViewById<RecyclerView>(R.id.rvHosts)
        val progressBar     = dialogView.findViewById<ProgressBar>(R.id.progressBar)
        val txtScanTitle    = dialogView.findViewById<TextView>(R.id.txtScanTitle)
        val txtScanningLabel = dialogView.findViewById<TextView>(R.id.txtScanningLabel)

        // Override SMB defaults with DLNA-specific strings
        txtScanTitle?.text = getString(R.string.dlna_discovering)
        txtScanningLabel?.text = getString(R.string.dlna_discovering)
        txtNoHosts.text = getString(R.string.dlna_no_servers_found)

        val dialog = MaterialAlertDialogBuilder(this, R.style.UFM_Dialog)
            .setView(dialogView)
            .setCancelable(true)
            .create()

        dialog.window?.setBackgroundDrawable(android.graphics.drawable.ColorDrawable(android.graphics.Color.TRANSPARENT))

        var cancelled = false
        dialogView.findViewById<View>(R.id.btnScanCancel).setOnClickListener {
            cancelled = true
            dialog.dismiss()
        }
        dialog.setOnDismissListener { cancelled = true }
        dialog.show()

        layerScanning.visibility = View.VISIBLE
        layerResults.visibility  = View.VISIBLE
        txtNoHosts.visibility = View.GONE
        rvHosts.visibility    = View.VISIBLE
        rvHosts.layoutManager = LinearLayoutManager(this)

        val serverList = mutableListOf<DlnaServerInfo>()
        val seenUdns = mutableSetOf<String>()

        fun addServer(server: DlnaServerInfo) {
            if (seenUdns.add(server.udn)) {
                serverList.add(server)
            }
        }

        fun rebuildAdapter() {
            val items = serverList.map { "${it.friendlyName} (${it.ip})" }
            rvHosts.adapter = SimpleStringAdapter(
                items, R.layout.item_smb_host, R.id.txtHostIp
            ) { selected ->
                val idx = items.indexOf(selected)
                if (idx >= 0) {
                    val server = serverList.getOrNull(idx) ?: return@SimpleStringAdapter
                    onDlnaServerSelected(server)
                    dialog.dismiss()
                }
            }
        }
        rebuildAdapter()

        // ── Background scan thread ─────────────────────────────────────────
        Thread {
            // ── Phase 1: SSDP M-SEARCH (fast, catches devices on any port) ──
            runOnUiThread {
                if (cancelled) return@runOnUiThread
                txtScanTitle?.text = getString(R.string.dlna_discovering)
            }

            val servers = DlnaDiscovery.scanLan()
            for (s in servers) {
                if (seenUdns.add(s.udn)) serverList.add(s)
            }
            runOnUiThread {
                if (cancelled) return@runOnUiThread
                rebuildAdapter()
            }

            // ── Phase 2: Active subnet sweep (reliable, shows progress) ──
            if (!cancelled && subnetIps.isNotEmpty()) {
                runOnUiThread {
                    if (cancelled) return@runOnUiThread
                    progressBar?.isIndeterminate = false
                    progressBar?.max = subnetIps.size
                    progressBar?.progress = 0
                    layerScanning.visibility = View.VISIBLE
                }

                // Scan in parallel batches to stay fast
                val batchSize = 20
                val pool = Executors.newFixedThreadPool(batchSize)
                val scanned = AtomicInteger(0)
                val subnetPrefix = localIp!!.substringBeforeLast('.')

                val tasks = subnetIps.map { host ->
                    Runnable {
                        if (cancelled) return@Runnable
                        val count = scanned.incrementAndGet()
                        // Update UI every 5 IPs
                        if (count % 5 == 0 || count == subnetIps.size) {
                            runOnUiThread {
                                if (cancelled) return@runOnUiThread
                                val ip = "$subnetPrefix.$host"
                                txtScanTitle?.text = "Scanning $ip ($count/${subnetIps.size}) — Found: ${serverList.size}"
                                progressBar?.progress = count
                            }
                        }

                        // Try each probe port
                        for (port in dlnaProbePorts) {
                            if (cancelled) return@Runnable
                            val ip = "$subnetPrefix.$host"
                            if (tryConnect(ip, port, 200)) {
                                val info = fetchDlnaDescription(ip, port)
                                if (info != null) {
                                    synchronized(serverList) {
                                        addServer(info)
                                    }
                                    runOnUiThread {
                                        if (cancelled) return@runOnUiThread
                                        rebuildAdapter()
                                    }
                                }
                                break  // got a response, no need to try other ports
                            }
                        }
                    }
                }

                tasks.forEach { pool.execute(it) }
                pool.shutdown()
                try { pool.awaitTermination(30, java.util.concurrent.TimeUnit.SECONDS) } catch (_: InterruptedException) {}
            }

            // ── Final UI update ────────────────────────────────────────────
            runOnUiThread {
                if (cancelled) return@runOnUiThread
                layerScanning.visibility = View.GONE
                if (serverList.isEmpty()) {
                    txtNoHosts.visibility = View.VISIBLE
                    rvHosts.visibility    = View.GONE
                } else {
                    txtScanTitle?.text = getString(
                        R.string.dlna_selected_device,
                        "${serverList.size} device(s)",
                        ""
                    ).replace(" ()", "")
                }
            }
        }.start()
    }

    // ── NFS Scan Dialog ────────────────────────────────────────────────────────

    private fun showNfsScanDialog() {
        Log.i("NFS_SCAN", "showNfsScanDialog: opening NFS server discovery dialog...")
        val isTv = DeviceUtils.isTvDevice(this)
        val dialogView = LayoutInflater.from(this).inflate(
            if (isTv) R.layout.dialog_smb_scan_tv else R.layout.dialog_smb_scan_mobile,
            null
        )

        val layerScanning = dialogView.findViewById<View>(R.id.layerScanning)
        val layerResults  = dialogView.findViewById<View>(R.id.layerResults)
        val txtNoHosts    = dialogView.findViewById<TextView>(R.id.txtNoHosts)
        val rvHosts       = dialogView.findViewById<RecyclerView>(R.id.rvHosts)
        val txtScanTitle  = dialogView.findViewById<TextView>(R.id.txtScanTitle)
        val txtScanningLabel = dialogView.findViewById<TextView>(R.id.txtScanningLabel)

        // Override SMB defaults with NFS-specific strings
        txtScanTitle?.text = getString(R.string.nfs_scan_title)
        txtScanningLabel?.text = getString(R.string.nfs_scanning)
        txtNoHosts.text = getString(R.string.nfs_no_servers_found)

        val dialog = MaterialAlertDialogBuilder(this, R.style.UFM_Dialog)
            .setView(dialogView)
            .setCancelable(true)
            .create()

        dialog.window?.setBackgroundDrawable(android.graphics.drawable.ColorDrawable(android.graphics.Color.TRANSPARENT))

        var cancelled = false
        dialogView.findViewById<View>(R.id.btnScanCancel).setOnClickListener {
            cancelled = true
            dialog.dismiss()
        }
        dialog.setOnDismissListener { cancelled = true }
        dialog.show()

        // Show results area immediately so servers appear progressively
        layerScanning.visibility = View.VISIBLE
        layerResults.visibility  = View.VISIBLE
        txtNoHosts.visibility = View.GONE
        rvHosts.visibility    = View.VISIBLE
        rvHosts.layoutManager = LinearLayoutManager(this)

        val serverList = mutableListOf<NfsDiscoveredServer>()

        fun rebuildAdapter() {
            val items = serverList.flatMap { srv ->
                if (srv.exports.isNotEmpty() && srv.exports.size <= 3) {
                    // Show each export path alongside the IP for small sets.
                    srv.exports.map { export ->
                        "${srv.ip}  —  $export" to export
                    }
                } else if (srv.exports.isNotEmpty()) {
                    // Many exports: show the count, opening picker on tap.
                    srv.exports.map { export ->
                        getString(R.string.nfs_server_with_exports, srv.ip, srv.exports.size) to export
                    }
                } else if (srv.exportsError != null) {
                    listOf(srv.ip to srv.exportsError)
                } else {
                    listOf("${srv.ip}  ${getString(R.string.nfs_no_exports)}" to "")
                }
            }
            rvHosts.adapter = SimpleStringAdapter(
                items.map { it.first },
                R.layout.item_smb_host,
                R.id.txtHostIp
            ) { selected ->
                // Find the server whose IP is the prefix of the selected item
                val server = serverList.find { selected.startsWith(it.ip) } ?: return@SimpleStringAdapter
                val exportsForServer = server.exports
                if (exportsForServer.size == 1) {
                    // Single export — pre-fill both host and path
                    etHost.setText(server.ip)
                    etPath.setText(exportsForServer[0])
                    resetConnectionTested()
                    dialog.dismiss()
                } else if (exportsForServer.isNotEmpty()) {
                    // Multiple exports — show export picker
                    dialog.dismiss()
                    showNfsExportPicker(server)
                } else {
                    // No exports — just pre-fill host
                    etHost.setText(server.ip)
                    resetConnectionTested()
                    dialog.dismiss()
                }
            }
        }

        // Start scan on background thread with cancellation support
        Log.i("NFS_SCAN", "showNfsScanDialog: starting scan background thread...")
        Thread {
            Log.i("NFS_SCAN", "showNfsScanDialog: calling NfsDiscovery.scanLan()...")
            val scanStart = System.currentTimeMillis()
            val results = NfsDiscovery.scanLan(
                context = this,
                onServerFound = { server ->
                    runOnUiThread {
                        if (cancelled) return@runOnUiThread
                        Log.i("NFS_SCAN", "showNfsScanDialog: received server: ${server.ip}  exports=${server.exports.size}")
                        serverList.add(server)
                        rebuildAdapter()
                    }
                },
                cancelled = { cancelled }
            )
            val scanTime = System.currentTimeMillis() - scanStart
            Log.i("NFS_SCAN", "showNfsScanDialog: scanLan returned ${results.size} server(s) in ${scanTime}ms")
            for (srv in results) {
                Log.i("NFS_SCAN", "  Result: ${srv.ip}  exports=${srv.exports}  error=${srv.exportsError}")
            }
            runOnUiThread {
                if (cancelled) return@runOnUiThread
                Log.i("NFS_SCAN", "showNfsScanDialog: scan complete — ${results.size} servers, ${serverList.size} in UI list")
                layerScanning.visibility = View.GONE
                if (serverList.isEmpty()) {
                    Log.w("NFS_SCAN", "showNfsScanDialog: no servers found, showing empty state")
                    txtNoHosts.visibility = View.VISIBLE
                    rvHosts.visibility    = View.GONE
                } else {
                    Log.i("NFS_SCAN", "showNfsScanDialog: ${serverList.size} server(s) in list, rebuilding adapter")
                }
            }
        }.start()
    }

    /**
     * Shows an export picker dialog for a server that has multiple exports.
     * Lets the user pick which export path to mount.
     */
    private fun showNfsExportPicker(server: NfsDiscoveredServer) {
        val isTv = DeviceUtils.isTvDevice(this)
        val dialogView = LayoutInflater.from(this).inflate(
            if (isTv) R.layout.dialog_smb_shares_tv else R.layout.dialog_smb_shares_mobile,
            null
        )

        val layerLoading    = dialogView.findViewById<View>(R.id.layerLoading)
        val layerSharesList = dialogView.findViewById<View>(R.id.layerSharesList)
        val txtNoShares     = dialogView.findViewById<TextView>(R.id.txtNoShares)
        val rvShares        = dialogView.findViewById<RecyclerView>(R.id.rvShares)
        val txtSharesTitle  = dialogView.findViewById<TextView>(R.id.txtSharesTitle)

        // Override labels
        txtSharesTitle?.text = getString(R.string.nfs_scan_title)
        txtNoShares.text = getString(R.string.nfs_no_servers_found)

        val dialog = MaterialAlertDialogBuilder(this, R.style.UFM_Dialog)
            .setView(dialogView)
            .setCancelable(true)
            .create()

        dialog.window?.setBackgroundDrawable(android.graphics.drawable.ColorDrawable(android.graphics.Color.TRANSPARENT))

        dialogView.findViewById<View>(R.id.btnSharesCancel).setOnClickListener { dialog.dismiss() }
        dialog.show()

        layerLoading.visibility = View.GONE
        layerSharesList.visibility = View.VISIBLE
        rvShares.visibility = View.VISIBLE
        txtNoShares.visibility = View.GONE
        rvShares.layoutManager = LinearLayoutManager(this)
        rvShares.adapter = SimpleStringAdapter(
            server.exports,
            R.layout.item_smb_share,
            R.id.txtShareName
        ) { export ->
            etHost.setText(server.ip)
            etPath.setText(export)
            resetConnectionTested()
            dialog.dismiss()
        }
    }

    /** Quick TCP connect to [host]:[port] with [timeoutMs] timeout. */
    private fun tryConnect(host: String, port: Int, timeoutMs: Int): Boolean {
        return try {
            val sock = Socket()
            sock.connect(InetSocketAddress(host, port), timeoutMs)
            sock.close()
            true
        } catch (_: Exception) {
            false
        }
    }

    /** Fetch and parse a DLNA device description from http://[ip]:[port]/description.xml. */
    private fun fetchDlnaDescription(ip: String, port: Int): DlnaServerInfo? {
        return try {
            val url = "http://$ip:$port/description.xml"
            val response = UfmHttpClient.getSync(url, timeoutSec = 3)
            if (!response.isSuccessful) {
                return null
            }
            val body = response.bodyBytes
            if (body.isEmpty()) return null

            val builder = za.kilowatch.ultimatefilemanager.server.DlnaXmlParser.newSecureDocumentBuilder()
            val doc = builder.parse(java.io.ByteArrayInputStream(body))
            val deviceElement = doc.getElementsByTagName("device")?.item(0) as? org.w3c.dom.Element
                ?: return null

            val udn = getText(deviceElement, "UDN")?.takeIf { it.isNotBlank() } ?: return null
            val friendlyName = getText(deviceElement, "friendlyName") ?: "Unknown"

            var cds = ""
            var cms = ""
            val sl = doc.getElementsByTagName("serviceList")?.item(0) as? org.w3c.dom.Element
            if (sl != null) {
                val services = sl.getElementsByTagName("service")
                for (i in 0 until services.length) {
                    val svc = services.item(i) as? org.w3c.dom.Element ?: continue
                    val st = getText(svc, "serviceType") ?: ""
                    val cu = getText(svc, "controlURL") ?: ""
                    if (cu.isBlank()) continue
                    val resolved = if (cu.startsWith("/")) "http://$ip:$port$cu" else cu
                    when {
                        st.contains("ContentDirectory:1") -> cds = resolved
                        st.contains("ConnectionManager:1") -> cms = resolved
                    }
                }
            }

            DlnaServerInfo(
                udn = udn,
                friendlyName = friendlyName,
                ip = ip,
                port = port,
                contentDirectoryUrl = cds.ifBlank { "http://$ip:$port/cds/control" },
                connectionManagerUrl = cms.ifBlank { "http://$ip:$port/cms/control" }
            )
        } catch (_: Exception) {
            null
        }
    }

    private fun getText(parent: org.w3c.dom.Element, tag: String): String? {
        val list = parent.getElementsByTagName(tag)
        if (list.length == 0) return null
        return (list.item(0) as? org.w3c.dom.Element)?.textContent?.trim()
    }

    /** Returns the non-loopback IPv4 address of the active network interface. */
    private fun getLocalIpAddress(): String? {
        return try {
            val interfaces = NetworkInterface.getNetworkInterfaces() ?: return null
            while (interfaces.hasMoreElements()) {
                val iface = interfaces.nextElement()
                if (iface.isLoopback || !iface.isUp) continue
                val addrs = iface.inetAddresses
                while (addrs.hasMoreElements()) {
                    val addr = addrs.nextElement()
                    if (addr is Inet4Address && !addr.isLoopbackAddress) {
                        return addr.hostAddress
                    }
                }
            }
            null
        } catch (_: Exception) { null }
    }

    /** Builds a list of host octets (1-254) for a /24 subnet. */
    private fun buildSubnetIpList(localIp: String): List<Int> {
        return (1..254).toList()
    }

    /** Called when the user taps a DLNA server in the scan results list. */
    private fun onDlnaServerSelected(server: DlnaServerInfo) {
        selectedDlnaServer = server
        // Auto-fill name with device's friendly name
        etName.setText(server.friendlyName)
        // Silently populate hidden host/port fields for buildShareFromFields()
        etHost.setText(server.ip)
        etPort.setText(if (server.port > 0) server.port.toString() else "")
        // Show confirmation label
        txtDlnaSelectedDevice.text = getString(R.string.dlna_selected_device, server.friendlyName, server.ip)
        txtDlnaSelectedDevice.visibility = View.VISIBLE
        // Invalidate any previous test result since the device changed
        resetConnectionTested()
    }

    // ── Generic string-list RecyclerView adapter ──────────────────────────────

    private inner class SimpleStringAdapter(
        private val items: List<String>,
        private val itemLayoutRes: Int,
        private val textViewId: Int,
        private val onItemClick: (String) -> Unit
    ) : RecyclerView.Adapter<SimpleStringAdapter.VH>() {

        inner class VH(view: View) : RecyclerView.ViewHolder(view) {
            val txt: TextView = view.findViewById(textViewId)
        }

        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int) =
            VH(LayoutInflater.from(parent.context).inflate(itemLayoutRes, parent, false))

        override fun getItemCount() = items.size

        override fun onBindViewHolder(holder: VH, position: Int) {
            holder.txt.text = items[position]
            holder.itemView.setOnClickListener { onItemClick(items[position]) }
        }
    }

    // ── Build / validate / save ───────────────────────────────────────────────

    private fun buildShareFromFields(): NetworkShare? {
        val name = etName.text?.toString()?.trim() ?: ""
        val host = etHost.text?.toString()?.trim() ?: ""
        if (name.isBlank() || host.isBlank()) {
            showErrorResult(getString(R.string.network_error_required))
            return null
        }
        
        val readOnly = (chipReadOnly?.isChecked == true)
        val rawPath  = etPath.text?.toString()?.trim() ?: ""

        val selectedType = listOf(chipSmb, chipFtp, chipSftp, chipScp, chipNfs, chipDlna).firstOrNull { it?.isChecked == true }?.id
        val type = when (selectedType) {
            R.id.chipSftp -> ShareType.SFTP
            R.id.chipScp  -> ShareType.SCP
            R.id.chipNfs  -> ShareType.NFS
            R.id.chipFtp  -> ShareType.FTP
            R.id.chipDlna -> ShareType.DLNA
            else          -> ShareType.SMB
        }

        val isServerMode = type == ShareType.SMB && chipSmbServer?.isChecked == true

        val normalizedPath = if (isServerMode) {
            ""  // Server mode: no remote path needed
        } else {
            normalizeAndValidateRemotePath(rawPath, type == ShareType.SMB)
                ?: run {
                    showErrorResult(getString(R.string.invalid_path_for_smb_enter_a_share_name_eg_sharename_or_hostsharefolder))
                    return null
                }
        }

        val password = etPassword.text?.toString() ?: ""
        val useKeychain = cbUseKeychain.isChecked
        // Note: Password encryption is handled by NetworkShareRepository during persistence.

        val smbProtocol = if (type == ShareType.SMB) {
            when {
                chipSmb2?.isChecked == true -> "SMB2"
                chipSmb3?.isChecked == true -> "SMB3"
                else                        -> "AUTO"
            }
        } else "AUTO"

        val enteredPort = etPort.text?.toString()?.trim()?.toIntOrNull() ?: 0
        val matchingTestedFp = if (testedHostKeyFingerprint != null &&
            host == testedHostKeyHost &&
            enteredPort == testedHostKeyPort
        ) testedHostKeyFingerprint else null

        return NetworkShare(
            id         = existingShare?.id ?: java.util.UUID.randomUUID().toString(),
            name       = name,
            type       = type,
            host       = host,
            port       = etPort.text?.toString()?.trim()?.toIntOrNull() ?: 0,
            username   = etUsername.text?.toString()?.trim() ?: "",
            password   = password,
            domain     = etDomain.text?.toString()?.trim()?.ifBlank { "WORKGROUP" } ?: "WORKGROUP",
            remotePath = normalizedPath,
            readOnly   = readOnly,
            privateKeyPath = etPrivateKey.text?.toString()?.ifBlank { null },
            useKeychain = useKeychain,
            smbProtocol = smbProtocol,
            dlnaUdn = selectedDlnaServer?.udn ?: existingShare?.dlnaUdn ?: "",
            dlnaContentDirectoryUrl = selectedDlnaServer?.contentDirectoryUrl
                ?: existingShare?.dlnaContentDirectoryUrl ?: "",
            dlnaConnectionManagerUrl = selectedDlnaServer?.connectionManagerUrl
                ?: existingShare?.dlnaConnectionManagerUrl ?: "",
            isCredentialsStripped = false,
            isServerMode = isServerMode,
            hostKeyFingerprint = matchingTestedFp ?: existingShare?.let { existing ->
                if (host != existing.host || enteredPort != existing.port) null else existing.hostKeyFingerprint
            },
            nfsVersion = if (type == ShareType.NFS) {
                when {
                    chipNfsAuto?.isChecked == true -> 0
                    chipNfs4?.isChecked == true    -> 4
                    else                           -> 3
                }
            } else 3,
            exposeToSaf = swExposeToSaf?.isChecked ?: existingShare?.exposeToSaf ?: true,
            parallelThreads = if (type == ShareType.FTP || type == ShareType.SFTP || type == ShareType.SCP || type == ShareType.SMB) {
                when {
                    chipThreads1?.isChecked == true -> 1
                    chipThreads2?.isChecked == true -> 2
                    chipThreads4?.isChecked == true -> 4
                    chipThreads8?.isChecked == true -> 8
                    else                            -> 0
                }
            } else 0,
            allowInsecureTls = if (type == ShareType.FTP) (cbFtpAllowInsecureTls?.isChecked == true) else (existingShare?.allowInsecureTls ?: false),
            ftpTlsMode = if (type == ShareType.FTP) selectedFtpTlsMode() else "PLAIN"
        )
    }

    /**
     * Normalize and validate the remote path entered by the user for SMB shares.
     * Returns a normalized path (leading '/'), or null if invalid.
     */
    private fun normalizeAndValidateRemotePath(input: String, isSmb: Boolean): String? {
        var orig = input.trim()
        if (!isSmb) return orig
        if (orig.isBlank()) return null

        // Handle UNC form: \\host\share\path
        if (orig.startsWith("\\\\")) {
            val trimmed = orig.trimStart('\\')
            val parts = trimmed.split('\\').filter { it.isNotBlank() }
            // Expect at least [host, share]
            if (parts.size >= 2) {
                val rest = parts.drop(1).joinToString("/")
                if (rest.isBlank()) return null
                return "/" + rest.trimStart('/')
            }
            return null
        }

        // Replace backslashes with slashes, remove leading slashes
        var p = orig.replace('\\', '/').trimStart('/')
        if (p.isBlank()) return null
        val shareName = p.split('/', limit = 2)[0]
        if (shareName.isBlank()) return null
        return "/" + p
    }

    private fun testConnection() {
        val share = buildShareFromFields() ?: return
        if (!LocalNetworkPermissionManager.isLoopbackAddress(share.host) &&
            !LocalNetworkPermissionManager.hasPermission(this)
        ) {
            ensureLocalNetworkPermission { testConnection() }
            return
        }
        txtResult.visibility = View.GONE
        showErrorResult(getString(R.string.network_testing))
        btnTest.isEnabled = false
        btnSave.isEnabled = false
        Thread {
            var untrustedCert: FtpCertInfo? = null
            var tlsRequired = false
            // SMB/FTP: null = success, non-null = error message
            val errorMsg: String? = when (share.type) {
                ShareType.SMB  -> {
                    if (share.isServerMode) {
                        // Server mode: test by discovering shares
                        runCatching {
                            SmbDiscovery.listShares(share.host, share.username, share.password, share.domain)
                            null // success
                        }.getOrElse { e ->
                            e.message ?: getString(R.string.unknown_error)
                        }
                    } else {
                        SmbShareClient.testConnection(share)
                    }
                }
                ShareType.FTP  -> {
                    try {
                        FtpShareClient.testConnectionStrict(share)
                    } catch (e: FtpCertUntrustedException) {
                        untrustedCert = e.certInfo
                        getString(R.string.ftp_error_cert_rejected)
                    } catch (e: FtpTlsRequiredException) {
                        tlsRequired = true
                        getString(R.string.ftp_error_tls_required)
                    }
                }
                ShareType.SFTP, ShareType.SCP -> SshShareClient.testConnection(this, share) { fp ->
                    testedHostKeyFingerprint = fp
                }
                ShareType.NFS  -> {
                    Log.i("NFS_TEST", "=== NFS Connection Test: host=${share.host}:${share.effectivePort} path=${share.remotePath} version=${share.nfsVersion} uid=${share.username} ===")
                    NfsShareClient.testConnection(share)
                }
                ShareType.DLNA -> DlnaShareClient.testConnection(share)
                ShareType.TV, ShareType.ONEDRIVE, ShareType.GOOGLE_DRIVE,
                ShareType.DROPBOX, ShareType.AWS_S3, ShareType.IDRIVE_E2, ShareType.WEBDAV -> null
            }
            runOnUiThread {
                if (isFinishing || isDestroyed) return@runOnUiThread
                btnTest.isEnabled = true
                val cert = untrustedCert
                if (cert != null) {
                    connectionTested = false
                    btnSave.isEnabled = false
                    FtpCertDialogHelper.show(
                        context = this,
                        certInfo = cert,
                        onTrust = { fp ->
                            testedHostKeyFingerprint = fp
                            testedHostKeyHost = share.host
                            testedHostKeyPort = share.port
                            if (share.type == ShareType.FTP) {
                                updateFtpFingerprintDisplay(fp)
                            }
                            testConnection()
                        },
                        onCancel = {
                            if (!isFinishing && !isDestroyed) {
                                showErrorResult(getString(R.string.ftp_error_cert_rejected))
                            }
                        }
                    )
                    return@runOnUiThread
                }
                if (errorMsg == null) {
                    connectionTested = true
                    btnSave.isEnabled = true
                    txtResult.visibility = View.GONE
                    var updatedShare = share
                    if (share.type == ShareType.SFTP || share.type == ShareType.SCP) {
                        val persisted = repo.getById(share.id)
                        updatedShare = persisted ?: share.copy(hostKeyFingerprint = testedHostKeyFingerprint)
                    } else if (share.type == ShareType.FTP) {
                        updatedShare = share.copy(hostKeyFingerprint = testedHostKeyFingerprint ?: share.hostKeyFingerprint)
                    }
                    showSuccessDialog(updatedShare)
                } else {
                    connectionTested = false
                    btnSave.isEnabled = false
                    if (tlsRequired) {
                        showErrorResult(errorMsg)
                    } else {
                        val displayMsg = resolveSmbError(errorMsg)
                        showErrorResult(getString(R.string.errormsg, displayMsg))
                    }
                }
            }
        }.start()
    }

    /**
     * Maps sentinel strings from [SmbShareClient] and [NfsShareClient] to localised,
     * user-friendly messages. Falls back to the raw message if it's not a known sentinel.
     */
    private fun resolveSmbError(sentinel: String): String = when (sentinel) {
        SmbShareClient.ErrorSentinel.MAX_CONNECTIONS ->
            getString(R.string.smb_error_max_connections)
        NfsShareClient.ErrorSentinel.STALE_HANDLE ->
            getString(R.string.nfs_error_stale_handle)
        NfsShareClient.ErrorSentinel.PORTMAPPER_UNREACHABLE ->
            getString(R.string.nfs_error_portmapper_unreachable)
        NfsShareClient.ErrorSentinel.PERMISSION_DENIED ->
            getString(R.string.nfs_error_permission_denied)
        NfsShareClient.ErrorSentinel.AUTH_REJECTED ->
            getString(R.string.nfs_error_auth_rejected)
        NfsShareClient.ErrorSentinel.CONNECTION_FAILED ->
            getString(R.string.nfs_error_connection_failed)
        NfsShareClient.ErrorSentinel.PATH_NOT_FOUND ->
            getString(R.string.nfs_error_path_not_found)
        NfsShareClient.ErrorSentinel.SERVICE_UNAVAILABLE ->
            getString(R.string.nfs_error_service_unavailable)
        NfsShareClient.ErrorSentinel.VERSION_MISMATCH ->
            getString(R.string.nfs_error_version_mismatch)
        else -> sentinel
    }

    /** Shows a premium dialog on successful connection test. */
    private fun showSuccessDialog(share: NetworkShare) {
        val isTv = DeviceUtils.isTvDevice(this)
        val dialogView = LayoutInflater.from(this).inflate(
            if (isTv) R.layout.dialog_connection_success_tv
            else      R.layout.dialog_connection_success_mobile,
            null
        )

        val dialog = MaterialAlertDialogBuilder(this, R.style.UFM_Dialog)
            .setView(dialogView)
            .setCancelable(true)
            .create()

        dialog.window?.setBackgroundDrawable(android.graphics.drawable.ColorDrawable(android.graphics.Color.TRANSPARENT))

        dialogView.findViewById<MaterialButton>(R.id.btnSuccessSave).setOnClickListener {
            repo.save(share)
            dialog.dismiss()
            finish()
        }
        dialogView.findViewById<MaterialButton>(R.id.btnSuccessCancel).setOnClickListener {
            dialog.dismiss()
        }

        dialog.show()
    }

    private fun saveShare() {
        if (!connectionTested) return   // safety net; button should already be disabled
        val share = buildShareFromFields() ?: return
        repo.save(share)
        finish()
    }

    /** Shows an inline error or status result (used for errors and getString(R.string.testing)). */
    private fun showErrorResult(msg: String) {
        txtResult.text = msg
        txtResult.visibility = View.VISIBLE
        val isError = !msg.contains(getString(R.string.network_testing))
        txtResult.setTextColor(
            if (isError) ColorblindPalette.denied(this) else getColor(R.color.ufm_primary_light)
        )

        // Show NFS debug log section when an NFS error is displayed
        if (isError && layerNfsDebugLog != null) {
            val lastEntry = NfsDebugLogger.lastEntry()
            if (lastEntry != null) {
                layerNfsDebugLog?.visibility = View.VISIBLE
                txtNfsDebugLog?.text = NfsDebugLogger.exportSummary()
                btnCopyDebugLog?.setOnClickListener {
                    val clipboard = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                    clipboard.setPrimaryClip(
                        ClipData.newPlainText("NFS Debug Log", NfsDebugLogger.exportSummary())
                    )
                    Toast.makeText(this, R.string.nfs_debug_log_copied, Toast.LENGTH_SHORT).show()
                }
            }
        }
    }
}
