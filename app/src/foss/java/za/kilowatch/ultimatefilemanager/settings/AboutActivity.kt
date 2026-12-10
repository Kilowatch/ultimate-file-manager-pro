package za.kilowatch.ultimatefilemanager.settings

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.drawable.ColorDrawable
import android.net.Uri
import android.os.Bundle
import android.view.View
import android.widget.ImageView
import android.widget.TextView
import android.widget.Toast
import androidx.activity.enableEdgeToEdge
import androidx.appcompat.app.AppCompatActivity
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import za.kilowatch.ultimatefilemanager.BuildConfig
import za.kilowatch.ultimatefilemanager.R
import za.kilowatch.ultimatefilemanager.support.SupportActivity
import za.kilowatch.ultimatefilemanager.ui.policy.PolicySelectionActivity
import za.kilowatch.ultimatefilemanager.util.DeviceUtils
import za.kilowatch.ultimatefilemanager.util.RootDetector
import za.kilowatch.ultimatefilemanager.settings.ColorblindPalette

/**
 * FOSS build override for AboutActivity.
 *
 * Extends the standard About screen with:
 *  - A "FOSS Build" badge on the version line
 *  - A Source Code link to the GitHub repository
 *  - A Report a Bug link to GitHub Issues
 *  - The GPL-3.0 notice (satisfies GPL-3.0 §4 user notification requirement)
 */
class AboutActivity : AppCompatActivity() {

    companion object {
        const val GITHUB_REPO_URL   = "https://github.com/Kilowatch/ultimate-file-manager-pro"
        const val GITHUB_ISSUES_URL = "https://github.com/Kilowatch/ultimate-file-manager-pro/issues"
    }

    private var isTv = false

    override fun attachBaseContext(newBase: Context) {
        super.attachBaseContext(LocaleHelper.wrap(newBase))
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        ThemeHelper.applyTheme(this)
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        isTv = DeviceUtils.isTvDevice(this)

        if (isTv) {
            setContentView(R.layout.activity_about_tv)
        } else {
            setContentView(R.layout.activity_about)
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

        setupViews()
    }

    private fun setupViews() {
        // Version string — shows "1.4.7-FOSS" instead of "1.4.7-GOOGLE"
        val flavorStr   = getString(if (isTv) R.string.flavor_tv else R.string.flavor_mobile)
        val versionStr  = getString(R.string.about_version_format, BuildConfig.VERSION_NAME, flavorStr)
        val fossBadge   = " [FOSS]"

        val txtVersion  = findViewById<TextView>(R.id.txtVersion)
        txtVersion.text = versionStr + fossBadge
        txtVersion.setOnClickListener {
            za.kilowatch.ultimatefilemanager.update.FossUpdateManager.checkManually(this)
        }

        // GPL-3.0 notice — satisfies GPL-3.0 §4 user notification requirement
        val txtLicense = findViewById<TextView?>(R.id.txtFossLicense)
        txtLicense?.text = getString(R.string.about_foss_gpl_notice, GITHUB_REPO_URL)

        // Back button
        val btnBack = findViewById<ImageView?>(R.id.btnBack)
        if (isTv) {
            val whiteCsl  = ColorStateList.valueOf(getColor(R.color.tv_text_primary))
            val yellowCsl = ColorStateList.valueOf(ColorblindPalette.focusFillText(this))
            btnBack?.imageTintList = whiteCsl
            btnBack?.setOnFocusChangeListener { _, hasFocus ->
                btnBack.imageTintList = if (hasFocus) yellowCsl else whiteCsl
            }
        }
        btnBack?.setOnClickListener { finish() }

        setupRootStatus(isTv)

        // Support Email row
        findViewById<View?>(R.id.cardSupportEmail)?.setOnClickListener {
            val emailIntent = Intent(Intent.ACTION_SENDTO).apply {
                data = Uri.parse("mailto:support@kilowatch.co.za")
                putExtra(Intent.EXTRA_SUBJECT, "[UFM FOSS] General Inquiry")
            }
            try {
                startActivity(Intent.createChooser(emailIntent, getString(R.string.about_title)))
            } catch (e: Exception) {
                val clipboard = getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
                val clip = ClipData.newPlainText("Support Email", "support@kilowatch.co.za")
                clipboard?.setPrimaryClip(clip)
                Toast.makeText(this, R.string.about_email_copied, Toast.LENGTH_SHORT).show()
            }
        }

        // Check for Updates row
        findViewById<View?>(R.id.cardCheckUpdates)?.setOnClickListener {
            za.kilowatch.ultimatefilemanager.update.FossUpdateManager.checkManually(this)
        }

        // Help & Support row
        findViewById<View?>(R.id.cardHelpSupport)?.setOnClickListener {
            startActivity(Intent(this, SupportActivity::class.java))
        }

        // Rate & Review row
        findViewById<View?>(R.id.cardRateUs)?.setOnClickListener {
            startActivity(Intent(this, RateUsActivity::class.java))
        }

        // Legal & Policies row
        findViewById<View?>(R.id.cardLegal)?.setOnClickListener {
            startActivity(Intent(this, PolicySelectionActivity::class.java))
        }

        // Source Code button — links to GitHub repository
        val btnSourceCode = findViewById<View?>(R.id.btnSourceCode)
        btnSourceCode?.setOnClickListener { openUrl(GITHUB_REPO_URL) }

        // Report a Bug button — links to GitHub Issues
        val btnReportBug = findViewById<View?>(R.id.btnReportBug)
        btnReportBug?.setOnClickListener { openUrl(GITHUB_ISSUES_URL) }
    }

    private fun setupRootStatus(isTv: Boolean) {
        val rootResult = RootDetector.detect(this)
        val txtRootStatus = findViewById<TextView?>(R.id.txtRootStatus)
        val imgRootStatusIcon = findViewById<ImageView?>(R.id.imgRootStatusIcon)
        val cardRootStatus = findViewById<View?>(R.id.cardRootStatus)

        if (isTv) {
            txtRootStatus?.text = rootResult.getSummary(this)
            if (rootResult.isRooted) {
                imgRootStatusIcon?.setImageResource(R.drawable.ic_shield_alert)
                imgRootStatusIcon?.imageTintList = ColorStateList.valueOf(ColorblindPalette.denied(this))
            } else {
                imgRootStatusIcon?.setImageResource(R.drawable.ic_shield_check)
                imgRootStatusIcon?.imageTintList = ColorStateList.valueOf(ColorblindPalette.statusSuccess(this))
            }
        } else {
            val accessState = RootDetector.getAccessState(this)
            val typeName = rootResult.rootType.getLocalizedName(this)
            when (accessState) {
                RootDetector.RootAccessState.ROOTED_GRANTED -> {
                    txtRootStatus?.text = getString(R.string.root_status_granted, typeName)
                    imgRootStatusIcon?.setImageResource(R.drawable.ic_shield_check)
                    imgRootStatusIcon?.imageTintList = ColorStateList.valueOf(ColorblindPalette.statusSuccess(this))
                }
                RootDetector.RootAccessState.ROOT_DETECTED_NOT_GRANTED -> {
                    txtRootStatus?.text = getString(R.string.root_status_detected_not_granted, typeName)
                    imgRootStatusIcon?.setImageResource(R.drawable.ic_shield_alert)
                    imgRootStatusIcon?.imageTintList = ColorStateList.valueOf(ColorblindPalette.denied(this))
                }
                RootDetector.RootAccessState.NOT_ROOTED -> {
                    txtRootStatus?.text = getString(R.string.root_status_not_rooted)
                    imgRootStatusIcon?.setImageResource(R.drawable.ic_shield_check)
                    imgRootStatusIcon?.imageTintList = ColorStateList.valueOf(ColorblindPalette.statusSuccess(this))
                }
            }
        }

        cardRootStatus?.setOnClickListener {
            showRootDiagnosticsDialog(isTv)
        }
    }

    private fun showRootDiagnosticsDialog(isTv: Boolean) {
        val layoutRes = if (isTv) R.layout.dialog_support_message_tv else R.layout.dialog_support_message
        val dialogView = layoutInflater.inflate(layoutRes, null)
        val dialog = MaterialAlertDialogBuilder(this, R.style.UFM_Dialog)
            .setView(dialogView)
            .create()

        dialog.window?.setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))

        val imgIcon = dialogView.findViewById<ImageView>(R.id.imgDialogIcon)
        val txtTitle = dialogView.findViewById<TextView>(R.id.txtDialogTitle)
        val txtMessage = dialogView.findViewById<TextView>(R.id.txtDialogMessage)
        val btnPositive = dialogView.findViewById<com.google.android.material.button.MaterialButton>(R.id.btnDialogPositive)
        val btnNegative = dialogView.findViewById<com.google.android.material.button.MaterialButton>(R.id.btnDialogNegative)

        fun refreshDialogContent() {
            val result = RootDetector.detect(this)
            val accessState = if (isTv) null else RootDetector.getAccessState(this)
            val isGranted = accessState == RootDetector.RootAccessState.ROOTED_GRANTED
            val showAlert = result.isRooted && !isGranted
            imgIcon?.setImageResource(if (showAlert) R.drawable.ic_shield_alert else R.drawable.ic_shield_check)
            val tintColor = if (showAlert) ColorblindPalette.denied(this) else ColorblindPalette.statusSuccess(this)
            imgIcon?.imageTintList = ColorStateList.valueOf(tintColor)

            txtTitle?.text = getString(R.string.root_details_title)
            val report = RootDetector.buildDiagnosticReport(this)
            txtMessage?.text = if (isTv) {
                "$report\n\n${getString(R.string.root_status_tv_passive_note)}"
            } else {
                report
            }
        }

        refreshDialogContent()

        if (isTv) {
            btnPositive?.text = getString(R.string.root_copy_diagnostics)
            btnPositive?.setOnClickListener {
                val report = RootDetector.buildDiagnosticReport(this)
                val clipboard = getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
                clipboard?.setPrimaryClip(ClipData.newPlainText(getString(R.string.root_details_title), report))
                Toast.makeText(this, R.string.root_diagnostics_copied, Toast.LENGTH_SHORT).show()
            }
            btnNegative?.visibility = View.VISIBLE
            btnNegative?.text = getString(R.string.btn_ok)
            btnNegative?.setOnClickListener { dialog.dismiss() }

            val applyTvBtnFocus = { btn: com.google.android.material.button.MaterialButton ->
                val applyStyle = { focused: Boolean ->
                    btn.setBackgroundResource(R.drawable.selector_tv_button)
                    btn.setTextColor(
                        ColorStateList.valueOf(
                            if (focused) ColorblindPalette.focusFillText(this) else getColor(R.color.tv_text_primary)
                        )
                    )
                }
                applyStyle(btn.hasFocus())
                btn.setOnFocusChangeListener { _, hasFocus -> applyStyle(hasFocus) }
            }
            btnPositive?.let(applyTvBtnFocus)
            btnNegative?.let(applyTvBtnFocus)
        } else {
            btnPositive?.text = getString(R.string.root_test_request_action)
            btnPositive?.setOnClickListener {
                btnPositive.isEnabled = false
                Toast.makeText(this, R.string.root_requesting_title, Toast.LENGTH_SHORT).show()
                RootPreferenceManager.requestAndEnableRootAccess(this) { granted, errorMsg ->
                    if (isFinishing || isDestroyed) return@requestAndEnableRootAccess
                    RootDetector.detect(this, forceRefresh = true)
                    setupRootStatus(false)
                    if (dialog.isShowing) {
                        btnPositive.isEnabled = true
                        refreshDialogContent()
                    }
                    if (granted) {
                        Toast.makeText(this, R.string.settings_root_access_enabled_subtitle, Toast.LENGTH_SHORT).show()
                    } else {
                        Toast.makeText(this, errorMsg ?: getString(R.string.root_denied_desc), Toast.LENGTH_LONG).show()
                    }
                }
            }
            btnNegative?.visibility = View.VISIBLE
            btnNegative?.text = getString(R.string.root_copy_diagnostics)
            btnNegative?.setOnClickListener {
                val report = RootDetector.buildDiagnosticReport(this)
                val clipboard = getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
                clipboard?.setPrimaryClip(ClipData.newPlainText(getString(R.string.root_details_title), report))
                Toast.makeText(this, R.string.root_diagnostics_copied, Toast.LENGTH_SHORT).show()
            }
        }

        dialog.show()
        if (isTv) {
            btnPositive?.requestFocus()
        }
    }

    private fun openUrl(url: String) {
        try {
            startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)))
        } catch (e: Exception) {
            Toast.makeText(this, url, Toast.LENGTH_LONG).show()
        }
    }
}
