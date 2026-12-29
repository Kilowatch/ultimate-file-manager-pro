package za.kilowatch.ultimatefilemanager.download

import android.content.Context
import android.graphics.Color
import android.graphics.drawable.ColorDrawable
import android.os.Bundle
import android.text.Editable
import android.text.TextWatcher
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.AdapterView
import android.widget.ArrayAdapter
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.Spinner
import android.widget.TextView
import android.widget.Toast
import androidx.activity.enableEdgeToEdge
import androidx.appcompat.app.AppCompatActivity
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import com.google.android.material.button.MaterialButton
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.google.android.material.materialswitch.MaterialSwitch
import com.google.android.material.textfield.TextInputEditText
import com.google.android.material.textfield.TextInputLayout
import za.kilowatch.ultimatefilemanager.R
import za.kilowatch.ultimatefilemanager.settings.LocaleHelper
import za.kilowatch.ultimatefilemanager.settings.ThemeHelper
import za.kilowatch.ultimatefilemanager.util.DeviceUtils

/**
 * Dedicated Download Manager Settings Activity (single Activity, mobile + Android TV layouts).
 * Configures multi-segment connections, concurrency cap, auto-retry, User-Agent presets,
 * network/power constraints, auto-categorization rules, duplicate policy, and automation.
 */
class DownloadSettingsActivity : AppCompatActivity() {

    private var isTv = false

    override fun attachBaseContext(newBase: Context) {
        super.attachBaseContext(LocaleHelper.wrap(newBase))
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        ThemeHelper.applyTheme(this)
        super.onCreate(savedInstanceState)
        isTv = DeviceUtils.isTvDevice(this)

        if (!isTv) {
            enableEdgeToEdge()
        }

        setContentView(if (isTv) R.layout.activity_download_settings_tv else R.layout.activity_download_settings)

        if (!isTv) {
            val root = findViewById<View>(R.id.main)
            if (root != null) {
                ViewCompat.setOnApplyWindowInsetsListener(root) { v, insets ->
                    val systemBars = insets.getInsets(WindowInsetsCompat.Type.systemBars())
                    v.setPadding(systemBars.left, systemBars.top, systemBars.right, systemBars.bottom)
                    insets
                }
            }
        }

        findViewById<View>(R.id.btnBack)?.setOnClickListener { finish() }

        bindEngineSection()
        bindConstraintsSection()
        bindOrganizationSection()
    }

    override fun onPause() {
        super.onPause()
        DownloadTransferManager.reloadPreferences(this)
    }

    private fun bindEngineSection() {
        val segmentOptions = listOf(1, 2, 4, 6, 8, 12, 16)
        val spinnerSegments = findViewById<Spinner>(R.id.spinnerDefaultSegments)
        setupUfmSpinner(spinnerSegments, segmentOptions.map { "$it" })
        val currentSeg = DownloadPreferencesManager.getDefaultSegments(this)
        val segIdx = segmentOptions.indexOf(currentSeg).takeIf { it >= 0 } ?: 4
        spinnerSegments.setSelection(segIdx, false)
        spinnerSegments.onItemSelectedListener = simpleSelectedListener { pos ->
            DownloadPreferencesManager.setDefaultSegments(this, segmentOptions[pos])
        }

        val concurrentOptions = listOf(1, 2, 3, 4, 5)
        val spinnerConcurrent = findViewById<Spinner>(R.id.spinnerMaxConcurrent)
        setupUfmSpinner(spinnerConcurrent, concurrentOptions.map { "$it" })
        val currentConc = DownloadPreferencesManager.getMaxConcurrentDownloads(this)
        spinnerConcurrent.setSelection(concurrentOptions.indexOf(currentConc).coerceAtLeast(0), false)
        spinnerConcurrent.onItemSelectedListener = simpleSelectedListener { pos ->
            DownloadPreferencesManager.setMaxConcurrentDownloads(this, concurrentOptions[pos])
            DownloadTransferManager.reloadPreferences(this)
        }

        val retryOptions = listOf(0, 1, 2, 3, 5, 10)
        val spinnerRetry = findViewById<Spinner>(R.id.spinnerAutoRetry)
        setupUfmSpinner(spinnerRetry, retryOptions.map { if (it == 0) getString(R.string.download_settings_battery_off) else "$it" })
        val currentRetry = DownloadPreferencesManager.getAutoRetryCount(this)
        spinnerRetry.setSelection(retryOptions.indexOf(currentRetry).takeIf { it >= 0 } ?: 3, false)
        spinnerRetry.onItemSelectedListener = simpleSelectedListener { pos ->
            DownloadPreferencesManager.setAutoRetryCount(this, retryOptions[pos])
        }

        val uaPresets = listOf(
            DownloadPreferencesManager.UserAgentPreset.DEFAULT,
            DownloadPreferencesManager.UserAgentPreset.MOBILE,
            DownloadPreferencesManager.UserAgentPreset.DESKTOP,
            DownloadPreferencesManager.UserAgentPreset.CUSTOM
        )
        val uaLabels = listOf(
            getString(R.string.download_ua_default),
            getString(R.string.download_ua_mobile),
            getString(R.string.download_ua_desktop),
            getString(R.string.download_ua_custom)
        )
        val spinnerUa = findViewById<Spinner>(R.id.spinnerUserAgent)
        val tilCustomUa = findViewById<TextInputLayout>(R.id.tilCustomUserAgent)
        val editCustomUa = findViewById<TextInputEditText>(R.id.editCustomUserAgent)

        setupUfmSpinner(spinnerUa, uaLabels)
        val currentPreset = DownloadPreferencesManager.getUserAgentPreset(this)
        spinnerUa.setSelection(uaPresets.indexOf(currentPreset).coerceAtLeast(0), false)
        tilCustomUa?.visibility = if (currentPreset == DownloadPreferencesManager.UserAgentPreset.CUSTOM) View.VISIBLE else View.GONE
        editCustomUa?.setText(DownloadPreferencesManager.getCustomUserAgent(this))

        spinnerUa.onItemSelectedListener = simpleSelectedListener { pos ->
            val selected = uaPresets[pos]
            DownloadPreferencesManager.setUserAgentPreset(this, selected)
            tilCustomUa?.visibility = if (selected == DownloadPreferencesManager.UserAgentPreset.CUSTOM) View.VISIBLE else View.GONE
        }

        editCustomUa?.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) = Unit
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) = Unit
            override fun afterTextChanged(s: Editable?) {
                DownloadPreferencesManager.setCustomUserAgent(this@DownloadSettingsActivity, s?.toString() ?: "")
            }
        })
    }

    private fun bindConstraintsSection() {
        val switchWifi = findViewById<MaterialSwitch>(R.id.switchWifiOnly)
        switchWifi.isChecked = DownloadPreferencesManager.isWifiOnly(this)
        switchWifi.setOnCheckedChangeListener { _, isChecked ->
            val policy = if (isChecked) {
                DownloadPreferencesManager.NetworkPolicy.WIFI_ONLY
            } else {
                DownloadPreferencesManager.NetworkPolicy.ALL_NETWORKS
            }
            DownloadPreferencesManager.setNetworkPolicy(this, policy)
            DownloadTransferManager.reloadPreferences(this)
        }
        findViewById<View?>(R.id.rowWifiOnly)?.setOnClickListener {
            switchWifi.isChecked = !switchWifi.isChecked
        }

        val switchRoaming = findViewById<MaterialSwitch>(R.id.switchPauseRoaming)
        switchRoaming.isChecked = DownloadPreferencesManager.isPauseOnRoaming(this)
        switchRoaming.setOnCheckedChangeListener { _, isChecked ->
            DownloadPreferencesManager.setPauseOnRoaming(this, isChecked)
            DownloadTransferManager.reloadPreferences(this)
        }
        findViewById<View?>(R.id.rowPauseRoaming)?.setOnClickListener {
            switchRoaming.isChecked = !switchRoaming.isChecked
        }

        val switchCharging = findViewById<MaterialSwitch>(R.id.switchRequireCharging)
        switchCharging.isChecked = DownloadPreferencesManager.isRequireCharging(this)
        switchCharging.setOnCheckedChangeListener { _, isChecked ->
            DownloadPreferencesManager.setRequireCharging(this, isChecked)
            DownloadTransferManager.reloadPreferences(this)
        }
        findViewById<View?>(R.id.rowRequireCharging)?.setOnClickListener {
            switchCharging.isChecked = !switchCharging.isChecked
        }

        val batteryThresholds = listOf(0, 15, 20, 30, 50)
        val batteryLabels = batteryThresholds.map {
            if (it == 0) getString(R.string.download_settings_battery_off) else "< $it%"
        }
        val spinnerBattery = findViewById<Spinner>(R.id.spinnerLowBattery)
        setupUfmSpinner(spinnerBattery, batteryLabels)
        val currentBattery = DownloadPreferencesManager.getLowBatteryThreshold(this)
        spinnerBattery.setSelection(batteryThresholds.indexOf(currentBattery).coerceAtLeast(0), false)
        spinnerBattery.onItemSelectedListener = simpleSelectedListener { pos ->
            DownloadPreferencesManager.setLowBatteryThreshold(this, batteryThresholds[pos])
            DownloadTransferManager.reloadPreferences(this)
        }
    }

    private fun bindOrganizationSection() {
        val switchAutoCat = findViewById<MaterialSwitch>(R.id.switchAutoCategorize)
        switchAutoCat.isChecked = DownloadPreferencesManager.isAutoCategorizeEnabled(this)
        switchAutoCat.setOnCheckedChangeListener { _, isChecked ->
            DownloadPreferencesManager.setAutoCategorizeEnabled(this, isChecked)
        }
        findViewById<View?>(R.id.rowAutoCategorize)?.setOnClickListener {
            switchAutoCat.isChecked = !switchAutoCat.isChecked
        }

        findViewById<MaterialButton>(R.id.btnEditCategoryRules)?.setOnClickListener {
            showCategoryRulesDialog()
        }

        val dupPolicies = listOf(
            DownloadPreferencesManager.DuplicatePolicy.AUTO_RENAME,
            DownloadPreferencesManager.DuplicatePolicy.OVERWRITE,
            DownloadPreferencesManager.DuplicatePolicy.ASK
        )
        val dupLabels = listOf(
            getString(R.string.download_dup_auto_rename),
            getString(R.string.download_dup_overwrite),
            getString(R.string.download_dup_ask)
        )
        val spinnerDup = findViewById<Spinner>(R.id.spinnerDuplicatePolicy)
        setupUfmSpinner(spinnerDup, dupLabels)
        val currentDup = DownloadPreferencesManager.getDuplicatePolicy(this)
        spinnerDup.setSelection(dupPolicies.indexOf(currentDup).coerceAtLeast(0), false)
        spinnerDup.onItemSelectedListener = simpleSelectedListener { pos ->
            DownloadPreferencesManager.setDuplicatePolicy(this, dupPolicies[pos])
        }

        val switchClipboard = findViewById<MaterialSwitch>(R.id.switchClipboardCapture)
        switchClipboard.isChecked = DownloadPreferencesManager.isClipboardCaptureEnabled(this)
        switchClipboard.setOnCheckedChangeListener { _, isChecked ->
            DownloadPreferencesManager.setClipboardCaptureEnabled(this, isChecked)
        }
        findViewById<View?>(R.id.rowClipboardCapture)?.setOnClickListener {
            switchClipboard.isChecked = !switchClipboard.isChecked
        }

        val switchAutoResume = findViewById<MaterialSwitch>(R.id.switchAutoResumeOnOpen)
        switchAutoResume.isChecked = DownloadPreferencesManager.isAutoResumeOnOpen(this)
        switchAutoResume.setOnCheckedChangeListener { _, isChecked ->
            DownloadPreferencesManager.setAutoResumeOnOpen(this, isChecked)
        }
        findViewById<View?>(R.id.rowAutoResumeOnOpen)?.setOnClickListener {
            switchAutoResume.isChecked = !switchAutoResume.isChecked
        }
    }

    private fun showCategoryRulesDialog() {
        val layoutRes = if (isTv) R.layout.dialog_download_category_rules_tv else R.layout.dialog_download_category_rules
        val view = LayoutInflater.from(this).inflate(layoutRes, null)
        val container = view.findViewById<LinearLayout>(R.id.containerCategoryRules)
        val rules = DownloadCategoryMatcher.parseRules(DownloadPreferencesManager.getCategoryRulesJson(this))
            .filter { it.category != DownloadCategoryMatcher.DownloadCategory.OTHER.name }

        val editors = mutableListOf<Pair<DownloadCategoryMatcher.CategoryRule, EditText>>()
        val dp = resources.displayMetrics.density

        fun populateEditors(sourceRules: List<DownloadCategoryMatcher.CategoryRule>) {
            container.removeAllViews()
            editors.clear()
            for (rule in sourceRules) {
                val label = TextView(this).apply {
                    text = "${rule.folderName} (${rule.category})"
                    textSize = if (isTv) 14f else 13f
                    setTextColor(getColor(if (isTv) R.color.tv_text_primary else R.color.mobile_text_primary))
                    setPadding(0, (8 * dp).toInt(), 0, (4 * dp).toInt())
                }
                val edit = EditText(this).apply {
                    setText(rule.extensions.joinToString(", "))
                    setTextColor(getColor(if (isTv) R.color.tv_text_primary else R.color.mobile_text_primary))
                    setHintTextColor(getColor(if (isTv) R.color.tv_text_hint else R.color.mobile_text_secondary))
                    setBackgroundResource(if (isTv) R.drawable.selector_tv_button else R.drawable.bg_reindex_option_card)
                    setPadding((12 * dp).toInt(), (10 * dp).toInt(), (12 * dp).toInt(), (10 * dp).toInt())
                    textSize = 13f
                    isSingleLine = true
                }
                container.addView(label)
                container.addView(edit)
                editors.add(rule to edit)
            }
        }

        populateEditors(rules)

        val dialog = MaterialAlertDialogBuilder(this, R.style.UFM_Dialog)
            .setView(view)
            .create()
        dialog.window?.setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))

        view.findViewById<MaterialButton>(R.id.btnResetCategories)?.setOnClickListener {
            val defaults = DownloadCategoryMatcher.defaultRules()
                .filter { it.category != DownloadCategoryMatcher.DownloadCategory.OTHER.name }
            populateEditors(defaults)
        }

        view.findViewById<MaterialButton>(R.id.btnSaveCategories)?.setOnClickListener {
            val updated = editors.map { (rule, edit) ->
                val exts = edit.text.toString()
                    .split(",", " ", ";")
                    .map { it.trim().trimStart('.').lowercase() }
                    .filter { it.isNotEmpty() }
                    .distinct()
                rule.copy(extensions = exts)
            } + DownloadCategoryMatcher.CategoryRule(
                category = DownloadCategoryMatcher.DownloadCategory.OTHER.name,
                folderName = DownloadCategoryMatcher.DownloadCategory.OTHER.defaultFolderName,
                extensions = emptyList()
            )
            DownloadPreferencesManager.setCategoryRulesJson(this, DownloadCategoryMatcher.serializeRules(updated))
            Toast.makeText(this, R.string.download_category_rules_saved, Toast.LENGTH_SHORT).show()
            dialog.dismiss()
        }

        view.findViewById<MaterialButton>(R.id.btnCancel)?.setOnClickListener {
            dialog.dismiss()
        }

        dialog.show()
        if (isTv) {
            dialog.window?.setLayout(
                (resources.displayMetrics.widthPixels * 0.55).toInt(),
                ViewGroup.LayoutParams.WRAP_CONTENT
            )
        }
    }

    private fun setupUfmSpinner(spinner: Spinner, items: List<String>) {
        val itemLayout = if (isTv) R.layout.item_tv_spinner_dropdown else R.layout.item_dropdown_popup
        val dp = resources.displayMetrics.density
        val adapter = object : ArrayAdapter<String>(this, itemLayout, items) {
            override fun getView(position: Int, convertView: View?, parent: ViewGroup): View {
                val v = super.getView(position, convertView, parent)
                v.minimumHeight = 0
                v.setPadding((12 * dp).toInt(), (8 * dp).toInt(), (12 * dp).toInt(), (8 * dp).toInt())
                return v
            }
        }
        adapter.setDropDownViewResource(itemLayout)
        spinner.adapter = adapter
    }

    private fun simpleSelectedListener(onSelected: (Int) -> Unit) =
        object : AdapterView.OnItemSelectedListener {
            override fun onItemSelected(parent: AdapterView<*>?, view: View?, position: Int, id: Long) {
                onSelected(position)
            }

            override fun onNothingSelected(parent: AdapterView<*>?) = Unit
        }
}
