package za.kilowatch.ultimatefilemanager.server

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.res.ColorStateList
import android.os.Bundle
import android.view.View
import android.view.ViewGroup
import android.widget.ImageView
import android.widget.TextView
import android.widget.Toast
import androidx.activity.enableEdgeToEdge
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import com.google.android.material.button.MaterialButton
import com.google.android.material.card.MaterialCardView
import com.google.android.material.materialswitch.MaterialSwitch
import za.kilowatch.ultimatefilemanager.R
import za.kilowatch.ultimatefilemanager.network.LocalNetworkPermissionManager
import za.kilowatch.ultimatefilemanager.settings.ColorblindPalette
import za.kilowatch.ultimatefilemanager.settings.FontSizeHelper
import za.kilowatch.ultimatefilemanager.settings.LocaleHelper
import za.kilowatch.ultimatefilemanager.settings.ThemeHelper
import za.kilowatch.ultimatefilemanager.util.DeviceUtils
import za.kilowatch.ultimatefilemanager.util.ThemeColors
import za.kilowatch.ultimatefilemanager.util.TvFocusHelper

/**
 * Dedicated screen for the two DLNA services:
 *  - DLNA Media Server (toggle + status URL + settings navigation)
 *  - DLNA Media Renderer (toggle + status)
 *
 * Follows the Language & Grouped Glass Card design standard across Mobile & TV.
 * Observes [FileServerService.serverState] to update status text in real-time.
 */
class DlnaHostActivity : AppCompatActivity() {

    private lateinit var switchDlna: MaterialSwitch
    private lateinit var switchDlnaRenderer: MaterialSwitch
    private lateinit var txtDlnaUrl: TextView
    private lateinit var txtDlnaRendererUrl: TextView
    private lateinit var txtDlnaIndexStatus: TextView
    private lateinit var btnDlnaRescan: MaterialButton

    private var handledFontChange = false
    private var handledLocaleChange = false
    private var pendingActionType: String? = null
    private var initialCreate = true

    override fun attachBaseContext(newBase: Context) {
        super.attachBaseContext(LocaleHelper.wrap(newBase))
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        ThemeHelper.applyTheme(this)
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()

        if (savedInstanceState != null) {
            handledFontChange = savedInstanceState.getBoolean("font_handled", false)
            handledLocaleChange = savedInstanceState.getBoolean("locale_handled", false)
            pendingActionType = savedInstanceState.getString("pending_action_type")
            initialCreate = false
        }

        val isTv = DeviceUtils.isTvDevice(this)
        if (isTv) {
            setContentView(R.layout.activity_dlna_host_tv)
        } else {
            setContentView(R.layout.activity_dlna_host)
            ThemeHelper.applyAmoledBackground(this, findViewById(R.id.main))
        }

        val scrollView = findViewById<View>(R.id.scrollView)
        ViewCompat.setOnApplyWindowInsetsListener(findViewById(R.id.main)) { v, insets ->
            val systemBars = insets.getInsets(WindowInsetsCompat.Type.systemBars())
            val tvPad = if (isTv) (27 * resources.displayMetrics.density).toInt() else 0
            v.setPadding(
                systemBars.left + tvPad,
                systemBars.top + tvPad,
                systemBars.right + tvPad,
                if (isTv) systemBars.bottom + tvPad else 0
            )
            if (!isTv && scrollView != null) {
                val basePad = (32 * resources.displayMetrics.density).toInt()
                scrollView.setPadding(
                    scrollView.paddingLeft,
                    scrollView.paddingTop,
                    scrollView.paddingRight,
                    systemBars.bottom + basePad
                )
            }
            insets
        }

        bindViews(isTv)
        setupToggles()
        loadSavedState()

        FileServerService.serverState.observe(this) { state ->
            updateServerStatus(state)
        }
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

        loadSavedState()

        if (pendingActionType != null && LocalNetworkPermissionManager.hasPermission(this)) {
            val type = pendingActionType
            pendingActionType = null
            runPendingAction(type)
        }
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putBoolean("font_handled", handledFontChange)
        outState.putBoolean("locale_handled", handledLocaleChange)
        outState.putString("pending_action_type", pendingActionType)
    }

    private fun runPendingAction(type: String?) {
        when (type) {
            ACTION_SERVER -> {
                suppressToggleCallbacks = true
                switchDlna.isChecked = true
                suppressToggleCallbacks = false
                FileServerService.startDlna(this)
                ServerMonitorWorker.schedule(this)
            }
            ACTION_RENDERER -> {
                suppressToggleCallbacks = true
                switchDlnaRenderer.isChecked = true
                suppressToggleCallbacks = false
                FileServerService.startRenderer(this)
                ServerMonitorWorker.schedule(this)
            }
        }
    }

    // ── View binding ──────────────────────────────────────────────────────────

    private fun bindViews(isTv: Boolean) {
        switchDlna         = findViewById(R.id.switchDlna)
        switchDlnaRenderer = findViewById(R.id.switchDlnaRenderer)
        txtDlnaUrl         = findViewById(R.id.txtDlnaUrl)
        txtDlnaRendererUrl = findViewById(R.id.txtDlnaRendererUrl)
        txtDlnaIndexStatus = findViewById(R.id.txtDlnaIndexStatus)
        btnDlnaRescan      = findViewById(R.id.btnDlnaRescan)

        // Section headers & button primary color tinting (Mobile)
        if (!isTv) {
            val primaryColor = ThemeColors.primary(this)
            findViewById<TextView>(R.id.labelSectionServices)?.setTextColor(primaryColor)
            findViewById<TextView>(R.id.labelSectionConfig)?.setTextColor(primaryColor)
            btnDlnaRescan.strokeColor = ColorStateList.valueOf(primaryColor)
            btnDlnaRescan.setTextColor(primaryColor)
        }

        // Back button
        val btnBack = findViewById<ImageView>(R.id.btnBack)
        btnBack.setOnClickListener { finish() }

        onBackPressedDispatcher.addCallback(this,
            object : androidx.activity.OnBackPressedCallback(true) {
                override fun handleOnBackPressed() { finish() }
            })

        // Tap entire card row to toggle switch
        val dlnaCard = findViewById<View>(R.id.layoutDlnaCard)
        val rendererCard = findViewById<View>(R.id.layoutDlnaRendererCard)
        val settingsCard = findViewById<View>(R.id.layoutDlnaSettingsCard)
        dlnaCard?.setOnClickListener { switchDlna.toggle() }
        rendererCard?.setOnClickListener { switchDlnaRenderer.toggle() }

        // Manual Rescan button
        btnDlnaRescan.setOnClickListener {
            FileServerService.rescanDlna(this)
        }

        // Settings navigation
        val settingsClickListener = View.OnClickListener {
            startActivity(Intent(this, DlnaServerSettingsActivity::class.java))
        }
        findViewById<View>(R.id.btnDlnaSettings)?.setOnClickListener(settingsClickListener)
        settingsCard?.setOnClickListener(settingsClickListener)

        if (isTv) {
            val focusColors = TvFocusHelper.colors(this)
            findViewById<TextView>(R.id.labelSectionServices)?.setTextColor(focusColors.accent)
            findViewById<TextView>(R.id.labelSectionConfig)?.setTextColor(focusColors.accent)
            val restIconTint = ContextCompat.getColor(this, R.color.tv_text_primary)
            btnBack.setOnFocusChangeListener { _, hasFocus ->
                btnBack.imageTintList = ColorStateList.valueOf(if (hasFocus) focusColors.onFill else restIconTint)
            }
            listOf(dlnaCard, rendererCard, settingsCard).forEach { view ->
                if (view is MaterialCardView) {
                    applyTvCardFocusWithTextInversion(view, focusColors)
                }
            }
            if (initialCreate) {
                dlnaCard?.requestFocus()
            }
        }

        // Tap-to-copy URL box
        txtDlnaUrl.setOnClickListener {
            val rawAddress = (txtDlnaUrl.tag as? String)?.takeIf { it.isNotBlank() }
                ?: FileServerService.serverState.value?.dlnaAddress?.takeIf { it != "N/A" }
                ?: txtDlnaUrl.text.toString()
            if (rawAddress.isNotEmpty()) {
                val clipboard = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                val clip = ClipData.newPlainText(getString(R.string.dlna_clipboard_label_server), rawAddress)
                clipboard.setPrimaryClip(clip)
                Toast.makeText(this, getString(R.string.tile_color_export_copied), Toast.LENGTH_SHORT).show()
            }
        }

        txtDlnaRendererUrl.setOnClickListener {
            val rawAddress = (txtDlnaRendererUrl.tag as? String)?.takeIf { it.isNotBlank() }
                ?: FileServerService.serverState.value?.ipAddress?.takeIf { it != "0.0.0.0" }
                ?: txtDlnaRendererUrl.text.toString()
            if (rawAddress.isNotEmpty()) {
                val clipboard = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                val clip = ClipData.newPlainText(getString(R.string.dlna_clipboard_label_renderer), rawAddress)
                clipboard.setPrimaryClip(clip)
                Toast.makeText(this, getString(R.string.tile_color_export_copied), Toast.LENGTH_SHORT).show()
            }
        }
    }

    private var suppressToggleCallbacks = false

    private val localNetworkPermissionLauncher = registerForActivityResult(
        androidx.activity.result.contract.ActivityResultContracts.RequestPermission()
    ) { isGranted ->
        if (isGranted) {
            val type = pendingActionType
            pendingActionType = null
            runPendingAction(type)
        } else {
            pendingActionType = null
            loadSavedState()
            Toast.makeText(this, R.string.toast_local_network_permission_required, Toast.LENGTH_LONG).show()
        }
    }

    // ── Toggle listeners ──────────────────────────────────────────────────────

    private fun setupToggles() {
        switchDlna.setOnCheckedChangeListener { _, isChecked ->
            if (suppressToggleCallbacks) return@setOnCheckedChangeListener
            if (isChecked) {
                val folders = DlnaServerPrefs.getSharedFolders(this)
                if (folders.isEmpty()) {
                    suppressToggleCallbacks = true
                    switchDlna.isChecked = false
                    suppressToggleCallbacks = false
                    Toast.makeText(this, R.string.dlna_no_shared_folders, Toast.LENGTH_LONG).show()
                    return@setOnCheckedChangeListener
                }
                if (!LocalNetworkPermissionManager.hasPermission(this)) {
                    suppressToggleCallbacks = true
                    switchDlna.isChecked = false
                    suppressToggleCallbacks = false
                    pendingActionType = ACTION_SERVER
                    LocalNetworkPermissionManager.checkOrRequest(
                        activity = this,
                        launcher = localNetworkPermissionLauncher,
                        onGranted = {
                            pendingActionType = null
                            runPendingAction(ACTION_SERVER)
                        },
                        onDenied = {
                            pendingActionType = null
                            Toast.makeText(this, R.string.toast_local_network_permission_required, Toast.LENGTH_LONG).show()
                        }
                    )
                    return@setOnCheckedChangeListener
                }
                FileServerService.startDlna(this)
                ServerMonitorWorker.schedule(this)
            } else {
                FileServerService.stopDlna(this)
                FileServerService.setDlnaServerEnabled(this, false)
                if (!FileServerService.isFtpEnabled(this) &&
                    !FileServerService.isSftpEnabled(this) &&
                    !FileServerService.isDlnaRendererEnabled(this)
                ) {
                    ServerMonitorWorker.cancel(this)
                }
            }
        }

        switchDlnaRenderer.setOnCheckedChangeListener { _, isChecked ->
            if (suppressToggleCallbacks) return@setOnCheckedChangeListener
            if (isChecked) {
                if (!LocalNetworkPermissionManager.hasPermission(this)) {
                    suppressToggleCallbacks = true
                    switchDlnaRenderer.isChecked = false
                    suppressToggleCallbacks = false
                    pendingActionType = ACTION_RENDERER
                    LocalNetworkPermissionManager.checkOrRequest(
                        activity = this,
                        launcher = localNetworkPermissionLauncher,
                        onGranted = {
                            pendingActionType = null
                            runPendingAction(ACTION_RENDERER)
                        },
                        onDenied = {
                            pendingActionType = null
                            Toast.makeText(this, R.string.toast_local_network_permission_required, Toast.LENGTH_LONG).show()
                        }
                    )
                    return@setOnCheckedChangeListener
                }
                FileServerService.startRenderer(this)
                ServerMonitorWorker.schedule(this)
            } else {
                FileServerService.stopRenderer(this)
                FileServerService.setDlnaRendererEnabled(this, false)
                if (!FileServerService.isFtpEnabled(this) && !FileServerService.isSftpEnabled(this)
                    && !FileServerService.isDlnaServerEnabled(this)) {
                    ServerMonitorWorker.cancel(this)
                }
            }
        }
    }

    // ── State helpers ─────────────────────────────────────────────────────────

    private fun loadSavedState() {
        suppressToggleCallbacks = true
        try {
            switchDlna.isChecked = FileServerService.isDlnaServerEnabled(this)
            switchDlnaRenderer.isChecked = FileServerService.isDlnaRendererEnabled(this)
        } finally {
            suppressToggleCallbacks = false
        }
    }

    private fun applyTvCardFocusWithTextInversion(
        card: MaterialCardView,
        focusColors: TvFocusHelper.FocusColors
    ) {
        val textViews = mutableListOf<Pair<TextView, ColorStateList>>()
        val chevron = card.findViewById<ImageView>(R.id.iconDlnaSettingsChevron)
        val restingChevronTint = chevron?.imageTintList
        collectTextViews(card, textViews)
        card.setOnFocusChangeListener { _, hasFocus ->
            TvFocusHelper.applyCardFocus(card, focusColors, hasFocus)
            for ((tv, restingColors) in textViews) {
                // Keep boxed URL text legible against its own container background
                if (tv.id == R.id.txtDlnaUrl || tv.id == R.id.txtDlnaRendererUrl) continue
                if (hasFocus) {
                    tv.setTextColor(focusColors.onFill)
                } else {
                    tv.setTextColor(restingColors)
                }
            }
            if (chevron != null) {
                if (hasFocus) {
                    chevron.imageTintList = ColorStateList.valueOf(focusColors.onFill)
                } else {
                    chevron.imageTintList = restingChevronTint
                }
            }
        }
    }

    private fun collectTextViews(view: View, out: MutableList<Pair<TextView, ColorStateList>>) {
        if (view is TextView && view !is MaterialSwitch && view !is MaterialButton) {
            out.add(view to view.textColors)
        } else if (view is ViewGroup) {
            for (i in 0 until view.childCount) {
                collectTextViews(view.getChildAt(i), out)
            }
        }
    }

    private fun updateServerStatus(state: ServerState) {
        val isTv = DeviceUtils.isTvDevice(this)
        if (state.dlnaRunning && state.dlnaPort > 0) {
            txtDlnaUrl.tag = "${state.ipAddress}:${state.dlnaPort}"
            txtDlnaUrl.text = getString(R.string.dlna_server_running, state.ipAddress, state.dlnaPort)
            txtDlnaUrl.visibility = View.VISIBLE

            txtDlnaIndexStatus.visibility = View.VISIBLE
            btnDlnaRescan.visibility = View.VISIBLE
            if (state.dlnaScanning) {
                txtDlnaIndexStatus.text = getString(R.string.dlna_status_scanning)
                if (isTv && btnDlnaRescan.hasFocus()) {
                    findViewById<View>(R.id.layoutDlnaCard)?.requestFocus()
                }
                btnDlnaRescan.isEnabled = false
                if (isTv) {
                    btnDlnaRescan.isFocusable = false
                    btnDlnaRescan.alpha = 0.5f
                }
            } else {
                btnDlnaRescan.isEnabled = true
                if (isTv) {
                    btnDlnaRescan.isFocusable = true
                    btnDlnaRescan.alpha = 1.0f
                }
                txtDlnaIndexStatus.text = if (state.dlnaIndexedCount == 0) {
                    getString(R.string.dlna_status_no_media)
                } else {
                    getString(R.string.dlna_status_indexed_items, state.dlnaIndexedCount)
                }
            }
        } else {
            txtDlnaUrl.tag = null
            txtDlnaUrl.visibility = View.GONE
            txtDlnaIndexStatus.visibility = View.GONE
            if (isTv && btnDlnaRescan.hasFocus()) {
                findViewById<View>(R.id.layoutDlnaCard)?.requestFocus()
            }
            btnDlnaRescan.visibility = View.GONE
        }

        if (state.rendererRunning) {
            txtDlnaRendererUrl.tag = state.ipAddress
            txtDlnaRendererUrl.text = getString(R.string.dlna_renderer_running, state.ipAddress)
            txtDlnaRendererUrl.visibility = View.VISIBLE
        } else {
            txtDlnaRendererUrl.tag = null
            txtDlnaRendererUrl.visibility = View.GONE
        }
    }

    companion object {
        private const val ACTION_SERVER = "server"
        private const val ACTION_RENDERER = "renderer"
    }
}
