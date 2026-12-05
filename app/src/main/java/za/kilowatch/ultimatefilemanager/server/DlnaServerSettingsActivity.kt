package za.kilowatch.ultimatefilemanager.server

import android.content.Context
import android.content.Intent
import android.content.res.ColorStateList
import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.ImageView
import android.widget.TextView
import android.widget.Toast
import androidx.activity.OnBackPressedCallback
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.recyclerview.widget.DiffUtil
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.google.android.material.button.MaterialButton
import com.google.android.material.textfield.TextInputEditText
import com.google.android.material.textfield.TextInputLayout
import org.json.JSONArray
import org.json.JSONObject
import za.kilowatch.ultimatefilemanager.R
import za.kilowatch.ultimatefilemanager.settings.FontSizeHelper
import za.kilowatch.ultimatefilemanager.settings.LocaleHelper
import za.kilowatch.ultimatefilemanager.settings.ThemeHelper
import za.kilowatch.ultimatefilemanager.storage.StorageBrowserActivity
import za.kilowatch.ultimatefilemanager.util.DeviceUtils
import za.kilowatch.ultimatefilemanager.util.ThemeColors
import za.kilowatch.ultimatefilemanager.util.TvFocusHelper

/**
 * Settings screen for the DLNA Media Server.
 *
 * Allows the user to configure:
 * - Server name (advertised on the network)
 * - Renderer name (identifies this device as a playback target)
 * - Shared folder list (which folders are exposed via DLNA)
 * - View the configured port
 *
 * Follows the Language & Grouped Glass Card design standard across Mobile & TV.
 */
class DlnaServerSettingsActivity : AppCompatActivity() {

    // ── Views ─────────────────────────────────────────────────────────────────

    private lateinit var editServerName: TextInputEditText
    private lateinit var editRendererName: TextInputEditText
    private lateinit var rvSharedFolders: RecyclerView
    private var layoutEmptyFolders: View? = null
    private var txtNoFolders: TextView? = null
    private lateinit var txtPortInfo: TextView
    private lateinit var btnAddFolder: MaterialButton
    private lateinit var btnSave: MaterialButton

    private var handledFontChange = false
    private var handledLocaleChange = false

    // ── Data ───────────────────────────────────────────────────────────────────

    private val sharedFolders = mutableListOf<DlnaServerPrefs.SharedFolder>()
    private lateinit var folderAdapter: FolderAdapter

    // ── Picker launcher ────────────────────────────────────────────────────────

    private lateinit var folderPickerLauncher: androidx.activity.result.ActivityResultLauncher<Intent>

    // ── Lifecycle ──────────────────────────────────────────────────────────────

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
        }

        val isTv = DeviceUtils.isTvDevice(this)
        if (isTv) {
            setContentView(R.layout.activity_dlna_server_settings_tv)
        } else {
            setContentView(R.layout.activity_dlna_server_settings)
            ThemeHelper.applyAmoledBackground(this, findViewById(R.id.main))
        }

        // Edge-to-edge + IME insets
        val scrollView = findViewById<View>(R.id.scrollView)
        ViewCompat.setOnApplyWindowInsetsListener(findViewById(R.id.main)) { v, insets ->
            val systemBars = insets.getInsets(WindowInsetsCompat.Type.systemBars())
            val ime = insets.getInsets(WindowInsetsCompat.Type.ime())
            val tvPad = if (isTv) (27 * resources.displayMetrics.density).toInt() else 0
            v.setPadding(
                systemBars.left + tvPad,
                systemBars.top + tvPad,
                systemBars.right + tvPad,
                if (isTv) maxOf(systemBars.bottom, ime.bottom) + tvPad else 0
            )
            if (!isTv && scrollView != null) {
                val basePad = (36 * resources.displayMetrics.density).toInt()
                scrollView.setPadding(
                    scrollView.paddingLeft,
                    scrollView.paddingTop,
                    scrollView.paddingRight,
                    maxOf(systemBars.bottom, ime.bottom) + basePad
                )
            }
            insets
        }

        // Register the folder picker launcher
        folderPickerLauncher = registerForActivityResult(
            ActivityResultContracts.StartActivityForResult()
        ) { result ->
            if (result.resultCode == RESULT_OK) {
                val data = result.data ?: return@registerForActivityResult
                val uri = data.getStringExtra(StorageBrowserActivity.RESULT_URI)
                    ?: return@registerForActivityResult
                val label = data.getStringExtra(StorageBrowserActivity.RESULT_LABEL) ?: uri

                if (!DlnaServerPrefs.validateFolderUri(uri)) {
                    Toast.makeText(this, R.string.dlna_folder_unsafe_path, Toast.LENGTH_LONG).show()
                    return@registerForActivityResult
                }

                val normalizedNew = uri.trimEnd('/')
                if (sharedFolders.any { it.uri.trimEnd('/').equals(normalizedNew, ignoreCase = false) }) {
                    Toast.makeText(this, R.string.dlna_folder_already_added, Toast.LENGTH_SHORT).show()
                    return@registerForActivityResult
                }

                val folder = DlnaServerPrefs.SharedFolder(uri, label)
                sharedFolders.add(folder)
                updateFolderList()
            }
        }

        setupViews(isTv)
        loadSettings(savedInstanceState)

        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                saveSettings(showValidationToast = false)
                finish()
            }
        })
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
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putBoolean("font_handled", handledFontChange)
        outState.putBoolean("locale_handled", handledLocaleChange)
        val arr = JSONArray()
        for (f in sharedFolders) {
            arr.put(JSONObject().apply {
                put("uri", f.uri)
                put("label", f.label)
            })
        }
        outState.putString(STATE_SHARED_FOLDERS_JSON, arr.toString())
    }

    // ── View binding ──────────────────────────────────────────────────────────

    private fun setupViews(isTv: Boolean) {
        editServerName   = findViewById(R.id.editServerName)
        editRendererName = findViewById(R.id.editRendererName)
        rvSharedFolders  = findViewById(R.id.rvSharedFolders)
        layoutEmptyFolders = findViewById(R.id.layoutEmptyFolders)
        txtNoFolders     = findViewById(R.id.txtNoFolders)
        txtPortInfo      = findViewById(R.id.txtPortInfo)
        btnAddFolder     = findViewById(R.id.btnAddFolder)
        btnSave          = findViewById(R.id.btnSave)

        // Dynamic theme color application
        val primaryColor = ThemeColors.primary(this)
        val onPrimaryColor = ThemeColors.onPrimary(this)

        if (!isTv) {
            findViewById<TextView>(R.id.labelSectionIdentification)?.setTextColor(primaryColor)
            findViewById<TextView>(R.id.labelSectionSharedFolders)?.setTextColor(primaryColor)

            findViewById<TextInputLayout>(R.id.inputLayoutServerName)?.setBoxStrokeColor(primaryColor)
            findViewById<TextInputLayout>(R.id.inputLayoutRendererName)?.setBoxStrokeColor(primaryColor)

            btnAddFolder.strokeColor = ColorStateList.valueOf(primaryColor)
            btnAddFolder.setTextColor(primaryColor)
            btnAddFolder.iconTint = ColorStateList.valueOf(primaryColor)

            btnSave.backgroundTintList = ColorStateList.valueOf(primaryColor)
            btnSave.setTextColor(onPrimaryColor)
        }

        val tvFocusColors = if (isTv) TvFocusHelper.colors(this) else null
        if (isTv && tvFocusColors != null) {
            findViewById<TextView>(R.id.labelSectionIdentification)?.setTextColor(tvFocusColors.accent)
            findViewById<TextView>(R.id.labelSectionSharedFolders)?.setTextColor(tvFocusColors.accent)
            findViewById<TextInputLayout>(R.id.inputLayoutServerName)?.setBoxStrokeColor(tvFocusColors.accent)
            findViewById<TextInputLayout>(R.id.inputLayoutRendererName)?.setBoxStrokeColor(tvFocusColors.accent)
        }

        // Back button
        val btnBack = findViewById<View>(R.id.btnBack)
        btnBack.setOnClickListener {
            saveSettings(showValidationToast = false)
            finish()
        }
        if (isTv && btnBack is ImageView && tvFocusColors != null) {
            val restTint = ContextCompat.getColor(this, R.color.tv_text_primary)
            btnBack.setOnFocusChangeListener { _, hasFocus ->
                btnBack.imageTintList = ColorStateList.valueOf(if (hasFocus) tvFocusColors.onFill else restTint)
            }
        }

        // Add folder — open the unified storage browser in location-picker mode
        btnAddFolder.setOnClickListener {
            folderPickerLauncher.launch(
                Intent(this, StorageBrowserActivity::class.java).apply {
                    putExtra(StorageBrowserActivity.EXTRA_LOCATION_PICKER, true)
                }
            )
        }

        // Save button
        btnSave.setOnClickListener {
            if (saveSettings(showValidationToast = true)) {
                finish()
            }
        }

        // RecyclerView setup
        folderAdapter = FolderAdapter(isTv, tvFocusColors) { index ->
            sharedFolders.removeAt(index)
            updateFolderList()
        }
        rvSharedFolders.layoutManager = LinearLayoutManager(this)
        rvSharedFolders.adapter = folderAdapter
    }

    // ── Data loading / saving ─────────────────────────────────────────────────

    private fun loadSettings(savedInstanceState: Bundle?) {
        editServerName.setText(DlnaServerPrefs.getDlnaServerName(this))
        editRendererName.setText(DlnaServerPrefs.getDlnaRendererName(this))

        sharedFolders.clear()
        val restoredJson = savedInstanceState?.getString(STATE_SHARED_FOLDERS_JSON)
        if (restoredJson != null) {
            try {
                val arr = JSONArray(restoredJson)
                for (i in 0 until arr.length()) {
                    val obj = arr.optJSONObject(i) ?: continue
                    val u = obj.optString("uri", "").trim()
                    val l = obj.optString("label", "").trim()
                    if (u.isNotEmpty() && l.isNotEmpty()) {
                        sharedFolders.add(DlnaServerPrefs.SharedFolder(u, l))
                    }
                }
            } catch (_: Exception) {
                sharedFolders.addAll(DlnaServerPrefs.getSharedFolders(this))
            }
        } else {
            sharedFolders.addAll(DlnaServerPrefs.getSharedFolders(this))
        }
        updateFolderList()

        val port = DlnaServerPrefs.getDlnaServerPort(this)
        txtPortInfo.text = getString(R.string.dlna_port_info_dynamic, port)
    }

    private fun updateFolderList() {
        val isEmpty = sharedFolders.isEmpty()
        layoutEmptyFolders?.visibility = if (isEmpty) View.VISIBLE else View.GONE
        txtNoFolders?.visibility = if (isEmpty) View.VISIBLE else View.GONE
        rvSharedFolders.visibility = if (isEmpty) View.GONE else View.VISIBLE
        folderAdapter.submitList(sharedFolders.toList())
    }

    private fun saveSettings(showValidationToast: Boolean): Boolean {
        val serverName = editServerName.text?.toString()?.trim().orEmpty()
        val rendererName = editRendererName.text?.toString()?.trim().orEmpty()

        if (showValidationToast && (serverName.isEmpty() || rendererName.isEmpty())) {
            Toast.makeText(this, R.string.dlna_name_required, Toast.LENGTH_SHORT).show()
            return false
        }

        if (serverName.isNotEmpty()) {
            DlnaServerPrefs.setDlnaServerName(this, serverName)
        }
        if (rendererName.isNotEmpty()) {
            DlnaServerPrefs.setDlnaRendererName(this, rendererName)
        }
        DlnaServerPrefs.setSharedFolders(this, sharedFolders.toList())
        if (FileServerService.isDlnaServerEnabled(this)) {
            FileServerService.rescanDlna(this)
        }
        return true
    }

    // ── RecyclerView adapter ──────────────────────────────────────────────────

    /**
     * Adapter that displays each shared folder label and path with a remove button.
     */
    private class FolderAdapter(
        private val isTv: Boolean,
        private val tvFocusColors: TvFocusHelper.FocusColors?,
        private val onRemove: (Int) -> Unit
    ) : RecyclerView.Adapter<FolderAdapter.ViewHolder>() {

        private val folders = mutableListOf<DlnaServerPrefs.SharedFolder>()

        fun submitList(newItems: List<DlnaServerPrefs.SharedFolder>) {
            val oldItems = folders.toList()
            val diff = DiffUtil.calculateDiff(object : DiffUtil.Callback() {
                override fun getOldListSize(): Int = oldItems.size
                override fun getNewListSize(): Int = newItems.size
                override fun areItemsTheSame(oldItemPosition: Int, newItemPosition: Int): Boolean =
                    oldItems[oldItemPosition].uri == newItems[newItemPosition].uri
                override fun areContentsTheSame(oldItemPosition: Int, newItemPosition: Int): Boolean =
                    oldItems[oldItemPosition] == newItems[newItemPosition]
            })
            folders.clear()
            folders.addAll(newItems)
            diff.dispatchUpdatesTo(this)
        }

        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): ViewHolder {
            val layoutId = if (isTv) R.layout.item_dlna_shared_folder_tv else R.layout.item_dlna_shared_folder
            val view = LayoutInflater.from(parent.context).inflate(layoutId, parent, false)
            return ViewHolder(view)
        }

        override fun onBindViewHolder(holder: ViewHolder, position: Int) {
            val folder = folders[position]
            holder.labelText.text = folder.label
            holder.pathText.text = folder.uri
            holder.btnRemove.contentDescription = holder.itemView.context.getString(
                R.string.dlna_remove_folder_cd, folder.label
            )
            holder.btnRemove.setOnClickListener {
                val pos = holder.bindingAdapterPosition
                if (pos != RecyclerView.NO_POSITION) {
                    onRemove(pos)
                }
            }
            if (isTv && holder.btnRemove is ImageView && tvFocusColors != null) {
                val restTint = ContextCompat.getColor(holder.btnRemove.context, R.color.tv_text_secondary)
                holder.btnRemove.setOnFocusChangeListener { _, hasFocus ->
                    holder.btnRemove.imageTintList = ColorStateList.valueOf(
                        if (hasFocus) tvFocusColors.onFill else restTint
                    )
                }
            }
        }

        override fun getItemCount(): Int = folders.size

        class ViewHolder(itemView: View) : RecyclerView.ViewHolder(itemView) {
            val labelText: TextView = itemView.findViewById(R.id.txtFolderLabel)
            val pathText: TextView = itemView.findViewById(R.id.txtFolderPath)
            val btnRemove: View = itemView.findViewById(R.id.btnRemoveFolder)
        }
    }

    companion object {
        private const val STATE_SHARED_FOLDERS_JSON = "saved_shared_folders_json"
    }
}
