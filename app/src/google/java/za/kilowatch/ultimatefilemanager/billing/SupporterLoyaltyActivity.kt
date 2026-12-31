package za.kilowatch.ultimatefilemanager.billing

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.res.ColorStateList
import android.graphics.Bitmap
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.GridLayout
import android.widget.ImageView
import android.widget.ProgressBar
import android.widget.TextView
import android.widget.Toast
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.lifecycle.lifecycleScope
import com.google.android.material.button.MaterialButton
import com.google.android.material.textfield.TextInputEditText
import com.google.android.material.textfield.TextInputLayout
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.GlobalScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

import org.json.JSONObject
import za.kilowatch.ultimatefilemanager.R
import za.kilowatch.ultimatefilemanager.settings.LocaleHelper
import za.kilowatch.ultimatefilemanager.settings.ThemeHelper
import za.kilowatch.ultimatefilemanager.storage.FileBrowserActivity
import za.kilowatch.ultimatefilemanager.storage.StorageBrowserActivity
import za.kilowatch.ultimatefilemanager.util.DeviceUtils
import za.kilowatch.ultimatefilemanager.settings.ColorblindPalette
import java.util.concurrent.TimeUnit

class SupporterLoyaltyActivity : AppCompatActivity() {

    // Launcher for selecting a custom app icon image via UFM Standard file browsing
    private val pickCustomImageLauncher = registerForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) { result ->
        if (result.resultCode == RESULT_OK) {
            val selectedPath = result.data?.getStringExtra(FileBrowserActivity.RESULT_SELECTED_PATH)
            if (!selectedPath.isNullOrEmpty()) {
                handleCustomImageSelected(selectedPath)
            }
        }
    }

    // Google Play Billing manager — used on all Google Play/non-Amazon devices.
    private lateinit var billingManager: BillingManager

    private lateinit var btnRistretto: MaterialButton
    private lateinit var btnEspresso: MaterialButton
    private lateinit var btnCappuccino: MaterialButton
    private lateinit var btnLatte: MaterialButton
    private lateinit var btnBeans: MaterialButton
    
    private lateinit var txtRistrettoPrice: TextView
    private lateinit var txtEspressoPrice: TextView
    private lateinit var txtCappuccinoPrice: TextView
    private lateinit var txtLattePrice: TextView
    private lateinit var txtBeansPrice: TextView
    
    private lateinit var progressBar: android.widget.ProgressBar
    private lateinit var gridStamps: GridLayout
    private lateinit var txtTippedTitle: TextView
    private lateinit var txtToGoTitle: TextView
    private lateinit var txtMemberTier: TextView
    private lateinit var txtTierBadge: TextView
    private lateinit var txtStatTotal: TextView
    private lateinit var txtStatCoffees: TextView
    private lateinit var txtStatGoalLabel: TextView
    private lateinit var txtStatGoal: TextView
    
    private lateinit var progressGlobal: android.widget.ProgressBar
    private lateinit var txtGlobalPercent: TextView
    private lateinit var txtGlobalTitle: TextView
    private var cardGlobalProgress: View? = null



    private lateinit var txtThankYou: TextView
    private lateinit var txtLoading: TextView
    private var coffeeIcon: ImageView? = null
    
    private var isTv = false
    private val GOAL_TARGET = 15

    override fun attachBaseContext(newBase: android.content.Context) {
        super.attachBaseContext(LocaleHelper.wrap(newBase))
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        ThemeHelper.applyTheme(this)
        super.onCreate(savedInstanceState)

        isTv = DeviceUtils.isTvDevice(this)
        if (isTv) {
            enableEdgeToEdge()
            setContentView(R.layout.activity_supporter_loyalty_tv)
            // Handle TV insets
            val root = findViewById<View>(R.id.tipJarRoot)
            ViewCompat.setOnApplyWindowInsetsListener(root) { v, insets ->
                val systemBars = insets.getInsets(WindowInsetsCompat.Type.systemBars())
                val tvPad = (27 * resources.displayMetrics.density).toInt()
                v.setPadding(
                    systemBars.left + tvPad, systemBars.top + tvPad,
                    systemBars.right + tvPad, systemBars.bottom + tvPad
                )
                insets
            }
        } else {
            enableEdgeToEdge()
            setContentView(R.layout.activity_supporter_loyalty)
            // Handle mobile insets — pad the scroll container so content clears nav bar
            val root = findViewById<View>(R.id.tipJarRoot)
            ViewCompat.setOnApplyWindowInsetsListener(root) { v, insets ->
                val systemBars = insets.getInsets(WindowInsetsCompat.Type.systemBars())
                v.setPadding(
                    systemBars.left, systemBars.top,
                    systemBars.right, systemBars.bottom
                )
                insets
            }
        }

        setupViews(isTv)

        if (za.kilowatch.ultimatefilemanager.util.DeviceUtils.isAmazonDevice(this)) {
            findViewById<View>(R.id.rowRistretto)?.visibility = View.GONE
            findViewById<View>(R.id.dividerRistretto)?.visibility = View.GONE
            findViewById<View>(R.id.rowCappuccino)?.visibility = View.GONE
            findViewById<View>(R.id.dividerCappuccino)?.visibility = View.GONE
            findViewById<View>(R.id.cardGlobalProgress)?.visibility = View.GONE

            setButtonsEnabled(false)
            txtThankYou.visibility = View.VISIBLE
            txtThankYou.text = getString(R.string.billing_unavailable_amazon_msg)
            return
        }

        // Google Play path
        initBilling()
        refreshLoyaltyUI()
        fetchGlobalProgress()

        if (!isTv && !za.kilowatch.ultimatefilemanager.util.DeviceUtils.isAmazonDevice(this)) {
            setupCustomIconSection()
            setupBadgesSection()
            setupLoyaltyPassSection()
        }
    }

    private fun setupViews(isTv: Boolean) {
        val btnBack = findViewById<ImageView>(R.id.btnBack)
        btnBack.setOnClickListener { finish() }

        if (isTv) {
            val whiteCsl = ColorStateList.valueOf(getColor(R.color.tv_text_primary))
            val yellowCsl = ColorStateList.valueOf(ColorblindPalette.focusFillText(this))
            
            btnBack.imageTintList = whiteCsl
            btnBack.setOnFocusChangeListener { _, hasFocus ->
                btnBack.imageTintList = if (hasFocus) yellowCsl else whiteCsl
                if (hasFocus) {
                    btnBack.setBackgroundResource(R.drawable.bg_icon_circle_focused)
                } else {
                    btnBack.setBackgroundResource(R.drawable.bg_icon_circle_accent)
                }
            }
        }

        btnRistretto = findViewById(R.id.btnRistretto)
        btnEspresso  = findViewById(R.id.btnEspresso)
        btnCappuccino = findViewById(R.id.btnCappuccino)
        btnLatte     = findViewById(R.id.btnLatte)
        btnBeans     = findViewById(R.id.btnBeans)
        
        txtRistrettoPrice = findViewById(R.id.txtRistrettoPrice)
        txtEspressoPrice  = findViewById(R.id.txtEspressoPrice)
        txtCappuccinoPrice = findViewById(R.id.txtCappuccinoPrice)
        txtLattePrice     = findViewById(R.id.txtLattePrice)
        txtBeansPrice     = findViewById(R.id.txtBeansPrice)
        
        txtThankYou  = findViewById(R.id.txtThankYou)
        txtLoading   = findViewById(R.id.txtTipLoading)
        txtLoading.text = getString(R.string.tip_jar_loading_play)
        coffeeIcon   = findViewById(R.id.imgCoffeeTv)
        if (coffeeIcon == null) {
            coffeeIcon = window.decorView.findViewWithTag("coffeeIcon")
        }

        progressBar      = findViewById(R.id.progressBar)
        progressGlobal   = findViewById(R.id.progressGlobal)
        txtGlobalPercent = findViewById(R.id.txtGlobalPercent)
        txtGlobalTitle   = findViewById(R.id.txtGlobalTitle)
        cardGlobalProgress = findViewById(R.id.cardGlobalProgress)
        cardGlobalProgress?.visibility = View.GONE
        gridStamps       = findViewById(R.id.gridStamps)
        txtTippedTitle   = findViewById(R.id.txtTippedTitle)
        txtToGoTitle     = findViewById(R.id.txtToGoTitle)
        txtMemberTier    = findViewById(R.id.txtMemberTier)
        txtTierBadge     = findViewById(R.id.txtTierBadge)
        txtStatTotal     = findViewById(R.id.txtStatTotal)
        txtStatCoffees   = findViewById(R.id.txtStatCoffees)
        txtStatGoalLabel = findViewById(R.id.txtStatGoalLabel)
        txtStatGoal      = findViewById(R.id.txtStatGoal)

        // Setup the 15 stamp image views in the grid
        setupStampsGrid()

        setButtonsEnabled(false)
        if (isTv) {
            applyTvFocusLogic(btnRistretto)
            applyTvFocusLogic(btnEspresso)
            applyTvFocusLogic(btnCappuccino)
            applyTvFocusLogic(btnLatte)
            applyTvFocusLogic(btnBeans)
        }

        btnRistretto.setOnClickListener {
            billingManager.launchPurchaseFlow(this, BillingManager.SKU_RISTRETTO)
        }
        btnEspresso.setOnClickListener {
            billingManager.launchPurchaseFlow(this, BillingManager.SKU_ESPRESSO)
        }
        btnCappuccino.setOnClickListener {
            billingManager.launchPurchaseFlow(this, BillingManager.SKU_CAPPUCCINO)
        }
        btnLatte.setOnClickListener {
            billingManager.launchPurchaseFlow(this, BillingManager.SKU_LATTE)
        }
        btnBeans.setOnClickListener {
            billingManager.launchPurchaseFlow(this, BillingManager.SKU_BEANS)
        }
    }
    
    private fun setupStampsGrid() {
        gridStamps.removeAllViews()
        // TV: tiny stamps in a single horizontal row; mobile: standard size
        val stampSizeDp = if (isTv) 16 else 40
        val marginDp    = if (isTv) 1  else 4
        gridStamps.columnCount = if (isTv) 15 else 5

        val stampSize = (stampSizeDp * resources.displayMetrics.density).toInt()
        val margin    = (marginDp    * resources.displayMetrics.density).toInt()

        for (i in 0 until 15) {
            val iv = ImageView(this)
            val params = GridLayout.LayoutParams().apply {
                width  = stampSize
                height = stampSize
                setMargins(margin, margin, margin, margin)
            }
            iv.layoutParams = params
            iv.scaleType = ImageView.ScaleType.FIT_CENTER
            iv.setImageResource(R.drawable.ic_stamp_empty)
            gridStamps.addView(iv)
        }
    }

    private fun applyTvFocusLogic(button: MaterialButton) {
        val focusTint    = ColorStateList.valueOf(ColorblindPalette.focusFill(this))
        val focusText    = ColorblindPalette.focusFillText(this)

        button.setOnFocusChangeListener { _, hasFocus ->
            if (hasFocus) {
                button.backgroundTintList = focusTint
                button.setTextColor(focusText)
            } else {
                button.backgroundTintList = null
                button.setTextColor(android.graphics.Color.WHITE)
            }
        }
    }

    private fun initBilling() {
        billingManager = BillingManager(
            context = this,
            onPurchaseSuccessWithOrder = { sku, orderId ->
                handlePurchaseSuccess(sku, orderId)
                showThankYou(sku) { fetchGlobalProgress() }
            },
            onError = { msg ->
                Toast.makeText(this, msg, Toast.LENGTH_LONG).show()
            }
        )

        billingManager.connect {
            txtLoading.visibility = View.GONE
            updateButtonLabels()
            setButtonsEnabled(true)
        }
    }

    private fun updateButtonLabels() {
        fun priceFor(sku: String): String {
            return billingManager.productDetails[sku]?.let { details ->
                details.oneTimePurchaseOfferDetailsList?.firstOrNull()?.formattedPrice
                    ?: details.oneTimePurchaseOfferDetails?.formattedPrice
            } ?: ""
        }

        val ristrettoPrice = priceFor(BillingManager.SKU_RISTRETTO)
        val espressoPrice  = priceFor(BillingManager.SKU_ESPRESSO)
        val cappuccinoPrice = priceFor(BillingManager.SKU_CAPPUCCINO)
        val lattePrice     = priceFor(BillingManager.SKU_LATTE)
        val beansPrice     = priceFor(BillingManager.SKU_BEANS)

        txtRistrettoPrice.text = ristrettoPrice.ifEmpty { "—" }
        txtEspressoPrice.text  = espressoPrice.ifEmpty { "—" }
        txtCappuccinoPrice.text = cappuccinoPrice.ifEmpty { "—" }
        txtLattePrice.text     = lattePrice.ifEmpty { "—" }
        txtBeansPrice.text     = beansPrice.ifEmpty { "—" }
    }

    private fun handlePurchaseSuccess(sku: String, orderId: String? = null) {
        val tipAmount = when (sku) {
            BillingManager.SKU_RISTRETTO  -> 1
            BillingManager.SKU_ESPRESSO   -> 3
            BillingManager.SKU_CAPPUCCINO -> 5
            BillingManager.SKU_LATTE      -> 10
            BillingManager.SKU_BEANS      -> 25
            else -> 0
        }
        
        if (tipAmount > 0) {
            LoyaltyPrefs.addTip(this, tipAmount)
            refreshLoyaltyUI()
            if (!isTv && !za.kilowatch.ultimatefilemanager.util.DeviceUtils.isAmazonDevice(this)) {
                setupCustomIconSection()
                setupBadgesSection()
                setupLoyaltyPassSection()

                if (!orderId.isNullOrBlank()) {
                    handleTipOrderReceived(orderId, tipAmount * BadgeIconManager.POINTS_PER_DOLLAR)
                }
            }
            // Trigger auto-backup if enabled
            AutoBackupScheduler.runOnceNow(this)
        }
    }

    private fun refreshLoyaltyUI() {
        val totalTipped = if (!isTv && !za.kilowatch.ultimatefilemanager.util.DeviceUtils.isAmazonDevice(this)) {
            maxOf(LoyaltyPrefs.getTotalTipped(this), LoyaltyPassManager.getTotalPoints(this) / BadgeIconManager.POINTS_PER_DOLLAR)
        } else {
            LoyaltyPrefs.getTotalTipped(this)
        }
        
        // Progress bar
        progressBar.progress = Math.min(totalTipped, GOAL_TARGET)
        if (totalTipped >= GOAL_TARGET) {
            progressBar.progressTintList = ColorStateList.valueOf(android.graphics.Color.parseColor("#FFD700")) // Gold
        }

        // Stamps
        for (i in 0 until 15) {
            val iv = gridStamps.getChildAt(i) as ImageView
            iv.setImageResource(
                if (i < totalTipped) R.drawable.ic_stamp_filled
                else R.drawable.ic_stamp_empty
            )
        }

        // Titles
        txtTippedTitle.text = getString(R.string.loyalty_tipped_format, totalTipped)
        
        if (totalTipped < GOAL_TARGET) {
            val toGo = GOAL_TARGET - totalTipped
            txtToGoTitle.text = getString(R.string.loyalty_to_go_format, toGo)
            txtStatGoalLabel.text = getString(R.string.loyalty_stat_to_goal_label)
            txtStatGoal.text = getString(R.string.loyalty_currency_format, toGo)
        } else {
            val beyond = totalTipped - GOAL_TARGET
            txtToGoTitle.text = getString(R.string.loyalty_beyond_goal_format, beyond)
            txtStatGoalLabel.text = getString(R.string.loyalty_stat_beyond_goal_label)
            txtStatGoal.text = getString(R.string.loyalty_currency_format, beyond)
        }
        
        txtStatTotal.text = getString(R.string.loyalty_currency_format, totalTipped)
        txtStatCoffees.text = getString(R.string.loyalty_value_format, totalTipped)

        // Tier Logic
        val tierName: String
        val badgeText: String
        when {
            totalTipped >= 15 -> {
                tierName = getString(R.string.loyalty_tier_legend)
                badgeText = getString(R.string.loyalty_tier_badge_format, 3)
            }
            totalTipped >= 5 -> {
                tierName = getString(R.string.loyalty_tier_champion)
                badgeText = getString(R.string.loyalty_tier_badge_format, 2)
            }
            totalTipped >= 1 -> {
                tierName = getString(R.string.loyalty_tier_supporter)
                badgeText = getString(R.string.loyalty_tier_badge_format, 1)
            }
            else -> {
                tierName = getString(R.string.loyalty_tier_free)
                badgeText = getString(R.string.loyalty_tier_badge_format, 0)
            }
        }
        txtMemberTier.text = tierName
        txtTierBadge.text = badgeText
    }

    // ─── Internet check ───────────────────────────────────────────────────────

    /**
     * Returns true if the device has an active internet connection.
     */
    private fun isInternetAvailable(): Boolean {
        val cm = getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
        val network = cm.activeNetwork ?: return false
        val capabilities = cm.getNetworkCapabilities(network) ?: return false
        return capabilities.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
    }

    // ─── Global progress fetch ────────────────────────────────────────────────

    /**
     * Fetch the global community progress from the server.
     * On success: updates the global progress card UI and caches the values.
     * On failure: card stays hidden (cardGlobalProgress is GONE).
     */
    private fun fetchGlobalProgress() {
        if (!isInternetAvailable()) {
            cardGlobalProgress?.visibility = View.GONE
            return
        }

        // Show cached values immediately if available, then fetch fresh
        val cachedPercent = LoyaltyPrefs.getCachedPercent(this)
        val cachedMonth = LoyaltyPrefs.getCachedMonth(this)
        if (cachedMonth.isNotEmpty()) {
            updateGlobalProgressBar(cachedPercent, cachedMonth)
            cardGlobalProgress?.visibility = View.VISIBLE
        }

        GlobalScope.launch(Dispatchers.IO) {
            try {
                val response = za.kilowatch.ultimatefilemanager.network.UfmHttpClient.getSync(
                    "https://www.kilowatch.co.za/UFM/api/progress.php",
                    timeoutSec = 10
                )
                val body = response.bodyString

                if (!response.isSuccessful || body.isBlank()) {
                    return@launch
                }

                val json = JSONObject(body)
                val percent = json.optInt("percent", 0).coerceIn(0, 100)
                val month = json.optString("month", "")

                if (month.isNotEmpty()) {
                    LoyaltyPrefs.saveCachedProgress(this@SupporterLoyaltyActivity, percent, month)
                    withContext(Dispatchers.Main) {
                        updateGlobalProgressBar(percent, month)
                        cardGlobalProgress?.visibility = View.VISIBLE
                    }
                }
            } catch (_: Exception) {
                // Network error — card stays hidden or shows cached values already set
            }
        }
    }

    /**
     * Update the global progress card UI with the given values.
     * Called on the main thread.
     */
    private fun updateGlobalProgressBar(percent: Int, month: String) {
        progressGlobal.progress = percent
        txtGlobalPercent.text = getString(R.string.loyalty_value_format, percent) + "%"
        val raw = getString(R.string.tip_jar_progress_title_format, month)
        val spannable = android.text.SpannableString(raw)
        val accentColor = androidx.core.content.ContextCompat.getColor(this, R.color.tile_tip_jar_accent)
        val start = raw.indexOf(month)
        if (start >= 0) {
            spannable.setSpan(
                android.text.style.ForegroundColorSpan(accentColor),
                start,
                start + month.length,
                android.text.Spannable.SPAN_EXCLUSIVE_EXCLUSIVE
            )
        }
        txtGlobalTitle.text = spannable
    }

    private fun showThankYou(sku: String, onDismissed: (() -> Unit)? = null) {
        val message = when (sku) {
            BillingManager.SKU_RISTRETTO  -> getString(R.string.tip_jar_thanks_ristretto)
            BillingManager.SKU_ESPRESSO   -> getString(R.string.tip_jar_thanks_espresso)
            BillingManager.SKU_CAPPUCCINO -> getString(R.string.tip_jar_thanks_cappuccino)
            BillingManager.SKU_LATTE      -> getString(R.string.tip_jar_thanks_latte)
            BillingManager.SKU_BEANS      -> getString(R.string.tip_jar_thanks_beans)
            else                          -> getString(R.string.tip_jar_thanks)
        }
        txtThankYou.text = message
        txtThankYou.visibility = View.VISIBLE

        val root = findViewById<ViewGroup>(R.id.tipJarRoot) ?: return
        TipCelebrationHelper.celebrate(
            activity   = this,
            sku        = sku,
            rootView   = root,
            coffeeIcon = coffeeIcon,
            onDismissed = onDismissed
        )
    }

    private fun setButtonsEnabled(enabled: Boolean) {
        btnRistretto.isEnabled  = enabled
        btnEspresso.isEnabled   = enabled
        btnCappuccino.isEnabled = enabled
        btnLatte.isEnabled      = enabled
        btnBeans.isEnabled      = enabled
    }

    private fun setupCustomIconSection() {
        val cardCustomIcon = findViewById<View>(R.id.cardCustomIconSection) ?: return
        val cardItem = findViewById<com.google.android.material.card.MaterialCardView>(R.id.cardCustomIconItem) ?: return
        val imgThumb = findViewById<ImageView>(R.id.imgCustomIconPreviewThumb) ?: return
        val txtDesc = findViewById<TextView>(R.id.txtCustomIconDesc) ?: return
        val btnAction = findViewById<MaterialButton>(R.id.btnCustomIconAction) ?: return

        cardCustomIcon.visibility = View.VISIBLE

        val isUnlocked = BadgeIconManager.getTotalTippedPoints(this) >= CustomIconManager.CUSTOM_ICON_REQUIRED_POINTS || CustomIconManager.isUnlocked(this)
        val hasCustom = CustomIconManager.hasCustomIcon(this)
        val isActive = CustomIconManager.isCustomIconActive(this)
        val customBmp = if (hasCustom) CustomIconManager.getCustomIconBitmap(this) else null

        if (customBmp != null) {
            imgThumb.setImageBitmap(customBmp)
        } else {
            imgThumb.setImageResource(R.drawable.ic_add_photo)
        }

        if (isActive) {
            txtDesc.setText(R.string.custom_icon_item_desc_active)
            btnAction.text = getString(R.string.badge_btn_active)
            btnAction.setIconResource(R.drawable.ic_check_bold)
            btnAction.iconTint = ColorStateList.valueOf(android.graphics.Color.WHITE)
            btnAction.setTextColor(android.graphics.Color.WHITE)
            btnAction.backgroundTintList = ColorStateList.valueOf(android.graphics.Color.parseColor("#10B981"))
            btnAction.strokeWidth = 0
            cardItem.setCardBackgroundColor(android.graphics.Color.parseColor("#1410B981"))
        } else if (hasCustom && isUnlocked) {
            txtDesc.setText(R.string.custom_icon_item_desc_ready)
            btnAction.text = getString(R.string.badge_btn_apply)
            btnAction.setIconResource(R.drawable.ic_check_bold)
            btnAction.iconTint = ColorStateList.valueOf(android.graphics.Color.WHITE)
            btnAction.setTextColor(android.graphics.Color.WHITE)
            btnAction.backgroundTintList = ColorStateList.valueOf(android.graphics.Color.parseColor("#00B4D8"))
            btnAction.strokeWidth = 0
            cardItem.setCardBackgroundColor(android.graphics.Color.TRANSPARENT)
        } else if (isUnlocked) {
            txtDesc.setText(R.string.custom_icon_item_desc_choose)
            btnAction.text = getString(R.string.custom_icon_btn_choose)
            btnAction.setIconResource(R.drawable.ic_file_image)
            btnAction.iconTint = ColorStateList.valueOf(android.graphics.Color.WHITE)
            btnAction.setTextColor(android.graphics.Color.WHITE)
            btnAction.backgroundTintList = ColorStateList.valueOf(android.graphics.Color.parseColor("#8B5CF6"))
            btnAction.strokeWidth = 0
            cardItem.setCardBackgroundColor(android.graphics.Color.TRANSPARENT)
        } else {
            txtDesc.setText(R.string.custom_icon_item_desc_choose)
            btnAction.text = getString(R.string.badge_btn_locked)
            btnAction.setIconResource(R.drawable.ic_lock)
            val lockColor = android.graphics.Color.parseColor("#94A3B8")
            btnAction.iconTint = ColorStateList.valueOf(lockColor)
            btnAction.setTextColor(lockColor)
            btnAction.backgroundTintList = ColorStateList.valueOf(android.graphics.Color.parseColor("#182234"))
            btnAction.strokeColor = ColorStateList.valueOf(android.graphics.Color.parseColor("#334155"))
            btnAction.strokeWidth = (1 * resources.displayMetrics.density).toInt()
            cardItem.setCardBackgroundColor(android.graphics.Color.TRANSPARENT)
        }

        btnAction.setOnClickListener { cardItem.performClick() }

        cardItem.setOnClickListener {
            if (!isUnlocked) {
                showCustomIconLockedDialog()
            } else if (hasCustom) {
                val bmp = CustomIconManager.getCustomIconBitmap(this)
                if (bmp != null) {
                    showCustomIconPreviewDialog(bmp)
                } else {
                    launchUfmImagePicker()
                }
            } else {
                launchUfmImagePicker()
            }
        }
    }

    private fun launchUfmImagePicker() {
        val intent = Intent(this, StorageBrowserActivity::class.java).apply {
            putExtra(FileBrowserActivity.EXTRA_PICKER_MODE, true)
            putExtra(FileBrowserActivity.EXTRA_PICKER_EXTENSIONS, "png,jpg,jpeg,webp,bmp,gif,heic,heif")
        }
        pickCustomImageLauncher.launch(intent)
    }

    private fun handleCustomImageSelected(sourcePath: String) {
        lifecycleScope.launch(Dispatchers.IO) {
            val success = CustomIconManager.processAndSaveCustomIcon(this@SupporterLoyaltyActivity, sourcePath)
            withContext(Dispatchers.Main) {
                if (success) {
                    val bmp = CustomIconManager.getCustomIconBitmap(this@SupporterLoyaltyActivity)
                    setupCustomIconSection()
                    if (bmp != null) {
                        showCustomIconPreviewDialog(bmp)
                    }
                } else {
                    Toast.makeText(
                        this@SupporterLoyaltyActivity,
                        R.string.custom_icon_unsupported_image,
                        Toast.LENGTH_SHORT
                    ).show()
                }
            }
        }
    }

    private fun showCustomIconLockedDialog() {
        val dialogView = LayoutInflater.from(this).inflate(R.layout.dialog_custom_icon_locked, null)
        val txtMsg = dialogView.findViewById<TextView>(R.id.txtDialogCustomLockedMsg)
        val btnFuel = dialogView.findViewById<MaterialButton>(R.id.btnDialogCustomLockedFuel)
        val btnCancel = dialogView.findViewById<MaterialButton>(R.id.btnDialogCustomLockedCancel)

        val totalPoints = BadgeIconManager.getTotalTippedPoints(this)
        val needed = (CustomIconManager.CUSTOM_ICON_REQUIRED_POINTS - totalPoints).coerceAtLeast(0)
        txtMsg.text = getString(R.string.custom_icon_locked_msg, totalPoints, needed)

        val dialog = com.google.android.material.dialog.MaterialAlertDialogBuilder(this, R.style.UFM_Dialog)
            .setView(dialogView)
            .setCancelable(true)
            .create()

        dialog.window?.setBackgroundDrawable(android.graphics.drawable.ColorDrawable(android.graphics.Color.TRANSPARENT))

        btnFuel.setOnClickListener {
            dialog.dismiss()
            findViewById<androidx.core.widget.NestedScrollView>(R.id.scrollTipJar)?.smoothScrollTo(0, 0)
        }

        btnCancel.setOnClickListener {
            dialog.dismiss()
        }

        dialog.show()
    }

    private fun showCustomIconPreviewDialog(bitmap: Bitmap) {
        val dialogView = LayoutInflater.from(this).inflate(R.layout.dialog_custom_icon_preview, null)
        val imgPreview = dialogView.findViewById<ImageView>(R.id.imgDialogCustomIconPreview)
        val btnApply = dialogView.findViewById<MaterialButton>(R.id.btnDialogCustomApply)
        val btnChange = dialogView.findViewById<MaterialButton>(R.id.btnDialogCustomChange)
        val btnCancel = dialogView.findViewById<MaterialButton>(R.id.btnDialogCustomCancel)

        imgPreview.setImageBitmap(bitmap)

        val dialog = com.google.android.material.dialog.MaterialAlertDialogBuilder(this, R.style.UFM_Dialog)
            .setView(dialogView)
            .setCancelable(true)
            .create()

        dialog.window?.setBackgroundDrawable(android.graphics.drawable.ColorDrawable(android.graphics.Color.TRANSPARENT))

        btnApply.setOnClickListener {
            dialog.dismiss()
            CustomIconManager.setCustomIconActive(this, true)
            CustomIconManager.pinHomeScreenShortcut(this, bitmap)
            Toast.makeText(this, R.string.custom_icon_applied_toast, Toast.LENGTH_LONG).show()
            finishAffinity()
        }

        btnChange.setOnClickListener {
            dialog.dismiss()
            launchUfmImagePicker()
        }

        btnCancel.setOnClickListener {
            dialog.dismiss()
        }

        dialog.show()
    }

    private fun setupBadgesSection() {
        val cardBadges = findViewById<View>(R.id.cardBadgesSection) ?: return
        val container = findViewById<ViewGroup>(R.id.containerBadgesList) ?: return
        val imgHeader = findViewById<ImageView>(R.id.imgActiveBadgeHeader)
        cardBadges.visibility = View.VISIBLE

        populateBadgesList(container, imgHeader)
    }

    private fun populateBadgesList(container: ViewGroup, imgHeader: ImageView?) {
        container.removeAllViews()
        val inflater = LayoutInflater.from(this)
        val selectedPoints = BadgeIconManager.getSelectedBadgePoints(this)
        val totalPoints = BadgeIconManager.getTotalTippedPoints(this)

        if (imgHeader != null) {
            imgHeader.setImageResource(R.drawable.ic_ribbon_medal)
        }

        // 1. Default App Icon Option (Restores original launcher icon)
        val defaultView = inflater.inflate(R.layout.item_supporter_badge, container, false)
        val cardDefault = defaultView.findViewById<com.google.android.material.card.MaterialCardView>(R.id.cardBadgeItem)
        val layoutDefaultContainer = defaultView.findViewById<View>(R.id.layoutDefaultIconContainer)
        val imgDefaultSquare = defaultView.findViewById<ImageView>(R.id.imgBadgeSquare)
        val imgDefaultCutout = defaultView.findViewById<ImageView>(R.id.imgBadgeCutout)
        val txtDefaultTitle = defaultView.findViewById<TextView>(R.id.txtBadgeTitle)
        val txtDefaultDesc = defaultView.findViewById<TextView>(R.id.txtBadgeDesc)
        val txtDefaultPoints = defaultView.findViewById<TextView>(R.id.txtBadgePoints)
        val btnDefaultAction = defaultView.findViewById<MaterialButton>(R.id.btnBadgeAction)
        val dividerDefault = defaultView.findViewById<View>(R.id.dividerRow)

        dividerDefault.visibility = View.GONE
        layoutDefaultContainer.visibility = View.VISIBLE
        imgDefaultCutout.visibility = View.GONE
        imgDefaultSquare.setImageResource(R.mipmap.ic_launcher)
        txtDefaultTitle.setText(R.string.badge_default_icon_title)
        txtDefaultDesc.setText(R.string.badge_default_icon_desc)
        txtDefaultPoints.text = getString(R.string.badge_btn_apply)

        val isDefaultActive = (selectedPoints == null || selectedPoints == 0) && !CustomIconManager.isCustomIconActive(this)
        if (isDefaultActive) {
            btnDefaultAction.text = getString(R.string.badge_btn_active)
            btnDefaultAction.setIconResource(R.drawable.ic_check_bold)
            btnDefaultAction.iconTint = ColorStateList.valueOf(android.graphics.Color.WHITE)
            btnDefaultAction.setTextColor(android.graphics.Color.WHITE)
            btnDefaultAction.backgroundTintList = ColorStateList.valueOf(android.graphics.Color.parseColor("#10B981"))
            btnDefaultAction.strokeWidth = 0
            cardDefault.setCardBackgroundColor(android.graphics.Color.parseColor("#1410B981"))
        } else {
            btnDefaultAction.text = getString(R.string.badge_btn_apply)
            btnDefaultAction.setIconResource(R.drawable.ic_check_bold)
            btnDefaultAction.iconTint = ColorStateList.valueOf(android.graphics.Color.WHITE)
            btnDefaultAction.setTextColor(android.graphics.Color.WHITE)
            btnDefaultAction.backgroundTintList = ColorStateList.valueOf(android.graphics.Color.parseColor("#00B4D8"))
            btnDefaultAction.strokeWidth = 0
            cardDefault.setCardBackgroundColor(android.graphics.Color.TRANSPARENT)
        }
        btnDefaultAction.setOnClickListener { defaultView.performClick() }

        defaultView.setOnClickListener {
            if (!isDefaultActive) {
                showDefaultIconConfirmationDialog()
            }
        }
        container.addView(defaultView)

        // 2. 10 Milestone Badges in ascending order (5 points first, 1000 points last)
        for (badge in BadgeIconManager.BADGES) {
            val itemView = inflater.inflate(R.layout.item_supporter_badge, container, false)
            val cardItem = itemView.findViewById<com.google.android.material.card.MaterialCardView>(R.id.cardBadgeItem)
            val layoutContainer = itemView.findViewById<View>(R.id.layoutDefaultIconContainer)
            val imgCutout = itemView.findViewById<ImageView>(R.id.imgBadgeCutout)
            val txtTitle = itemView.findViewById<TextView>(R.id.txtBadgeTitle)
            val txtDesc = itemView.findViewById<TextView>(R.id.txtBadgeDesc)
            val txtPoints = itemView.findViewById<TextView>(R.id.txtBadgePoints)
            val btnAction = itemView.findViewById<MaterialButton>(R.id.btnBadgeAction)
            val dividerRow = itemView.findViewById<View>(R.id.dividerRow)

            dividerRow.visibility = View.VISIBLE

            val isUnlocked = BadgeIconManager.isBadgeUnlocked(this, badge.points)
            val isActive = (selectedPoints == badge.points) && !CustomIconManager.isCustomIconActive(this)

            // Setup View for Cutout Badge
            layoutContainer.visibility = View.GONE
            imgCutout.visibility = View.VISIBLE
            imgCutout.setImageResource(badge.cutoutRes)
            txtTitle.setText(badge.titleRes)
            txtDesc.setText(badge.descRes)
            txtPoints.text = getString(R.string.badge_points_format, badge.points)

            if (isActive) {
                btnAction.text = getString(R.string.badge_btn_active)
                btnAction.setIconResource(R.drawable.ic_check_bold)
                btnAction.iconTint = ColorStateList.valueOf(android.graphics.Color.WHITE)
                btnAction.setTextColor(android.graphics.Color.WHITE)
                btnAction.backgroundTintList = ColorStateList.valueOf(android.graphics.Color.parseColor("#10B981"))
                btnAction.strokeWidth = 0
                cardItem.setCardBackgroundColor(android.graphics.Color.parseColor("#1410B981"))
            } else if (isUnlocked) {
                btnAction.text = getString(R.string.badge_btn_apply)
                btnAction.setIconResource(R.drawable.ic_check_bold)
                btnAction.iconTint = ColorStateList.valueOf(android.graphics.Color.WHITE)
                btnAction.setTextColor(android.graphics.Color.WHITE)
                btnAction.backgroundTintList = ColorStateList.valueOf(android.graphics.Color.parseColor("#00B4D8"))
                btnAction.strokeWidth = 0
                cardItem.setCardBackgroundColor(android.graphics.Color.TRANSPARENT)
            } else {
                btnAction.text = getString(R.string.badge_btn_locked)
                btnAction.setIconResource(R.drawable.ic_lock)
                val lockColor = android.graphics.Color.parseColor("#94A3B8")
                btnAction.iconTint = ColorStateList.valueOf(lockColor)
                btnAction.setTextColor(lockColor)
                btnAction.backgroundTintList = ColorStateList.valueOf(android.graphics.Color.parseColor("#182234"))
                btnAction.strokeColor = ColorStateList.valueOf(android.graphics.Color.parseColor("#334155"))
                btnAction.strokeWidth = (1 * resources.displayMetrics.density).toInt()
                cardItem.setCardBackgroundColor(android.graphics.Color.TRANSPARENT)
            }
            btnAction.setOnClickListener { itemView.performClick() }

            if (isUnlocked) {
                itemView.alpha = 1.0f
                itemView.setOnClickListener {
                    if (BadgeIconManager.getSelectedBadgePoints(this) != badge.points) {
                        showBadgeApplyConfirmationDialog(badge)
                    }
                }
            } else {
                itemView.alpha = 0.85f
                itemView.setOnClickListener {
                    showBadgeLockedDialog(badge)
                }
            }

            container.addView(itemView)
        }
    }

    private fun showBadgeLockedDialog(badge: BadgeItem) {
        val dialogView = LayoutInflater.from(this).inflate(R.layout.dialog_badge_locked, null)
        val imgPreview = dialogView.findViewById<ImageView>(R.id.imgDialogBadgeLockedSquare)
        val txtTitle = dialogView.findViewById<TextView>(R.id.txtDialogBadgeLockedTitle)
        val txtMsg = dialogView.findViewById<TextView>(R.id.txtDialogBadgeLockedMsg)
        val btnFuel = dialogView.findViewById<MaterialButton>(R.id.btnDialogLockedFuel)
        val btnCancel = dialogView.findViewById<MaterialButton>(R.id.btnDialogLockedCancel)

        val totalPoints = BadgeIconManager.getTotalTippedPoints(this)
        val needed = (badge.points - totalPoints).coerceAtLeast(0)

        imgPreview.setImageResource(badge.iconRes)
        txtTitle.setText(badge.titleRes)
        txtMsg.text = getString(R.string.badge_locked_dialog_msg, badge.points, totalPoints, needed)

        val dialog = com.google.android.material.dialog.MaterialAlertDialogBuilder(this, R.style.UFM_Dialog)
            .setView(dialogView)
            .setCancelable(true)
            .create()

        dialog.window?.setBackgroundDrawable(android.graphics.drawable.ColorDrawable(android.graphics.Color.TRANSPARENT))

        btnFuel.setOnClickListener {
            dialog.dismiss()
            findViewById<androidx.core.widget.NestedScrollView>(R.id.scrollTipJar)?.smoothScrollTo(0, 0)
        }

        btnCancel.setOnClickListener {
            dialog.dismiss()
        }

        dialog.show()
    }

    private fun showBadgeApplyConfirmationDialog(badge: BadgeItem) {
        val dialogView = LayoutInflater.from(this).inflate(R.layout.dialog_badge_icon_updated, null)
        val imgPreview = dialogView.findViewById<ImageView>(R.id.imgDialogBadgePreview)
        val txtTitle = dialogView.findViewById<TextView>(R.id.txtDialogTitle)
        val txtSubtitle = dialogView.findViewById<TextView>(R.id.txtDialogSubtitle)
        val txtName = dialogView.findViewById<TextView>(R.id.txtDialogBadgeName)
        val txtNotice = dialogView.findViewById<TextView>(R.id.txtDialogApplyNotice)
        val btnApply = dialogView.findViewById<MaterialButton>(R.id.btnDialogApply)
        val btnCancel = dialogView.findViewById<MaterialButton>(R.id.btnDialogCancel)

        imgPreview.setImageResource(badge.iconRes)
        txtTitle.setText(R.string.badge_apply_dialog_title)
        txtSubtitle.setText(R.string.badge_apply_dialog_subtitle)
        txtName.setText(badge.titleRes)
        txtNotice.setText(R.string.badge_apply_dialog_notice)
        btnApply.setText(R.string.badge_apply_dialog_btn_apply)

        val dialog = com.google.android.material.dialog.MaterialAlertDialogBuilder(this, R.style.UFM_Dialog)
            .setView(dialogView)
            .setCancelable(true)
            .create()

        dialog.window?.setBackgroundDrawable(android.graphics.drawable.ColorDrawable(android.graphics.Color.TRANSPARENT))

        btnApply.setOnClickListener {
            dialog.dismiss()
            CustomIconManager.setCustomIconActive(this, false)
            BadgeIconManager.setSelectedBadge(this, badge.points)
            Toast.makeText(
                this,
                getString(R.string.badge_applied_toast, getString(badge.titleRes)),
                Toast.LENGTH_LONG
            ).show()
            finishAffinity()
        }

        btnCancel.setOnClickListener {
            dialog.dismiss()
        }

        dialog.show()
    }

    private fun showDefaultIconConfirmationDialog() {
        val dialogView = LayoutInflater.from(this).inflate(R.layout.dialog_badge_icon_updated, null)
        val imgPreview = dialogView.findViewById<ImageView>(R.id.imgDialogBadgePreview)
        val txtTitle = dialogView.findViewById<TextView>(R.id.txtDialogTitle)
        val txtSubtitle = dialogView.findViewById<TextView>(R.id.txtDialogSubtitle)
        val txtName = dialogView.findViewById<TextView>(R.id.txtDialogBadgeName)
        val txtNotice = dialogView.findViewById<TextView>(R.id.txtDialogApplyNotice)
        val btnApply = dialogView.findViewById<MaterialButton>(R.id.btnDialogApply)
        val btnCancel = dialogView.findViewById<MaterialButton>(R.id.btnDialogCancel)

        imgPreview.setImageResource(R.mipmap.ic_launcher)
        txtTitle.setText(R.string.badge_default_dialog_title)
        txtSubtitle.setText(R.string.badge_default_dialog_subtitle)
        txtName.setText(R.string.badge_default_icon_title)
        txtNotice.setText(R.string.badge_default_dialog_notice)
        btnApply.setText(R.string.badge_default_dialog_btn_restore)

        val dialog = com.google.android.material.dialog.MaterialAlertDialogBuilder(this, R.style.UFM_Dialog)
            .setView(dialogView)
            .setCancelable(true)
            .create()

        dialog.window?.setBackgroundDrawable(android.graphics.drawable.ColorDrawable(android.graphics.Color.TRANSPARENT))

        btnApply.setOnClickListener {
            dialog.dismiss()
            CustomIconManager.setCustomIconActive(this, false)
            BadgeIconManager.setSelectedBadge(this, null)
            Toast.makeText(this, R.string.badge_reset_toast, Toast.LENGTH_LONG).show()
            finishAffinity()
        }

        btnCancel.setOnClickListener {
            dialog.dismiss()
        }

        dialog.show()
    }

    private fun setupLoyaltyPassSection() {
        if (isTv || za.kilowatch.ultimatefilemanager.util.DeviceUtils.isAmazonDevice(this)) return

        val cardSection = findViewById<View>(R.id.cardLoyaltyPassSection) ?: return
        cardSection.visibility = View.VISIBLE

        val layoutActive = findViewById<View>(R.id.layoutPassActive)
        val layoutInactive = findViewById<View>(R.id.layoutPassInactive)

        val hasPass = LoyaltyPassManager.hasLoyaltyPass(this)
        if (hasPass) {
            layoutActive?.visibility = View.VISIBLE
            layoutInactive?.visibility = View.GONE

            val txtId = findViewById<TextView>(R.id.txtCardLoyaltyId)
            val txtPts = findViewById<TextView>(R.id.txtCardPassPoints)
            val btnClaim = findViewById<MaterialButton>(R.id.btnPassClaimGpa)
            val btnCreds = findViewById<MaterialButton>(R.id.btnPassViewCreds)
            val btnSwitch = findViewById<MaterialButton>(R.id.btnPassSwitch)

            val loyaltyId = LoyaltyPassManager.getLoyaltyId(this)
            txtId?.text = loyaltyId
            txtPts?.text = getString(R.string.loyalty_pass_points_format, LoyaltyPassManager.getTotalPoints(this))

            btnClaim?.setOnClickListener { showClaimPastGpaDialog() }
            btnCreds?.setOnClickListener {
                showCredentialsDialog(loyaltyId, LoyaltyPassManager.getPasskey(this))
            }
            btnSwitch?.setOnClickListener { showRestorePassDialog() }

            // Silent sync in background to update points if any confirmed tips arrived via RTDN
            lifecycleScope.launch {
                val syncRes = LoyaltyPassManager.syncPass(this@SupporterLoyaltyActivity)
                if (syncRes is PassOperationResult.Success) {
                    txtPts?.text = getString(R.string.loyalty_pass_points_format, syncRes.totalPoints)
                    refreshLoyaltySectionsAfterPassChange(includePassCard = false)
                }
            }
        } else {
            layoutActive?.visibility = View.GONE
            layoutInactive?.visibility = View.VISIBLE

            val btnClaim = findViewById<MaterialButton>(R.id.btnNoPassClaimGpa)
            val btnRestore = findViewById<MaterialButton>(R.id.btnNoPassRestore)

            btnClaim?.setOnClickListener { showClaimPastGpaDialog() }
            btnRestore?.setOnClickListener { showRestorePassDialog() }
        }
    }

    private fun refreshLoyaltySectionsAfterPassChange(includePassCard: Boolean = true) {
        if (includePassCard) {
            setupLoyaltyPassSection()
        }
        setupCustomIconSection()
        setupBadgesSection()
        refreshLoyaltyUI()
    }

    private fun handleTipOrderReceived(orderId: String, points: Int) {
        if (LoyaltyPassManager.hasLoyaltyPass(this)) {
            val passId = LoyaltyPassManager.getLoyaltyId(this)
            val passkey = LoyaltyPassManager.getPasskey(this)
            lifecycleScope.launch {
                val res = LoyaltyPassManager.claimToExisting(this@SupporterLoyaltyActivity, orderId, passId, passkey)
                if (res is PassOperationResult.Success) {
                    refreshLoyaltySectionsAfterPassChange()
                    Toast.makeText(
                        this@SupporterLoyaltyActivity,
                        getString(R.string.loyalty_pass_points_format, res.totalPoints),
                        Toast.LENGTH_SHORT
                    ).show()
                }
            }
        } else {
            showUnclaimedTipPromptDialog(orderId, points)
        }
    }

    private fun showUnclaimedTipPromptDialog(orderId: String, points: Int) {
        val dialogView = LayoutInflater.from(this).inflate(R.layout.dialog_unclaimed_tip_prompt, null)
        val txtSubtitle = dialogView.findViewById<TextView>(R.id.txtPromptSubtitle)
        val btnGenerate = dialogView.findViewById<MaterialButton>(R.id.btnGeneratePass)
        val btnConnect = dialogView.findViewById<MaterialButton>(R.id.btnConnectExisting)
        val btnSkip = dialogView.findViewById<MaterialButton>(R.id.btnSkipPrompt)

        txtSubtitle.text = getString(R.string.dialog_unclaimed_tip_subtitle, orderId, points)

        val dialog = com.google.android.material.dialog.MaterialAlertDialogBuilder(this, R.style.UFM_Dialog)
            .setView(dialogView)
            .setCancelable(true)
            .create()

        dialog.window?.setBackgroundDrawable(android.graphics.drawable.ColorDrawable(android.graphics.Color.TRANSPARENT))

        btnGenerate.setOnClickListener {
            btnGenerate.isEnabled = false
            lifecycleScope.launch {
                val res = LoyaltyPassManager.createPass(this@SupporterLoyaltyActivity, orderId)
                dialog.dismiss()
                if (res is PassOperationResult.Success) {
                    refreshLoyaltySectionsAfterPassChange()
                    showCredentialsDialog(res.loyaltyId, res.passkey)
                } else if (res is PassOperationResult.Error) {
                    showUfmInfoDialog(
                        title = getString(R.string.loyalty_dialog_gen_failed_title),
                        subtitle = getString(R.string.loyalty_dialog_gen_failed_subtitle),
                        message = res.message,
                        iconRes = R.drawable.ic_warning
                    )
                }
            }
        }

        btnConnect.setOnClickListener {
            dialog.dismiss()
            showConnectExistingPassDialog(orderId)
        }

        btnSkip.setOnClickListener {
            dialog.dismiss()
        }

        dialog.show()
    }

    private fun showCredentialsDialog(loyaltyId: String, passkey: String?) {
        val dialogView = LayoutInflater.from(this).inflate(R.layout.dialog_loyalty_pass_credentials, null)
        val txtId = dialogView.findViewById<TextView>(R.id.txtCredsLoyaltyId)
        val txtKey = dialogView.findViewById<TextView>(R.id.txtCredsPasskey)
        val btnCopy = dialogView.findViewById<MaterialButton>(R.id.btnCopyCreds)
        val btnDone = dialogView.findViewById<MaterialButton>(R.id.btnDoneCreds)

        txtId.text = loyaltyId
        txtKey.text = passkey ?: "••••-••••-••••-••••"

        val dialog = com.google.android.material.dialog.MaterialAlertDialogBuilder(this, R.style.UFM_Dialog)
            .setView(dialogView)
            .setCancelable(true)
            .create()

        dialog.window?.setBackgroundDrawable(android.graphics.drawable.ColorDrawable(android.graphics.Color.TRANSPARENT))

        btnCopy.setOnClickListener {
            val clipData = ClipData.newPlainText(
                "Loyalty Pass Credentials",
                "Loyalty ID: $loyaltyId\nPasskey: ${passkey ?: ""}"
            )
            val cm = getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
            cm?.setPrimaryClip(clipData)
            Toast.makeText(this, R.string.dialog_pass_creds_copied, Toast.LENGTH_SHORT).show()
        }

        btnDone.setOnClickListener {
            dialog.dismiss()
        }

        dialog.show()
    }

    private fun showUfmInfoDialog(
        title: String,
        subtitle: String,
        message: String,
        iconRes: Int = R.drawable.ic_warning,
        iconTint: Int? = null
    ) {
        val dialogView = LayoutInflater.from(this).inflate(R.layout.dialog_loyalty_info, null)
        val imgHero = dialogView.findViewById<ImageView>(R.id.imgInfoHero)
        val txtTitle = dialogView.findViewById<TextView>(R.id.txtInfoTitle)
        val txtSubtitle = dialogView.findViewById<TextView>(R.id.txtInfoSubtitle)
        val txtMsg = dialogView.findViewById<TextView>(R.id.txtInfoMessage)
        val btnAction = dialogView.findViewById<MaterialButton>(R.id.btnInfoAction)

        imgHero.setImageResource(iconRes)
        if (iconTint != null) {
            imgHero.imageTintList = ColorStateList.valueOf(iconTint)
        }
        txtTitle.text = title
        txtSubtitle.text = subtitle
        txtMsg.text = message

        val dialog = com.google.android.material.dialog.MaterialAlertDialogBuilder(this, R.style.UFM_Dialog)
            .setView(dialogView)
            .setCancelable(true)
            .create()

        dialog.window?.setBackgroundDrawable(android.graphics.drawable.ColorDrawable(android.graphics.Color.TRANSPARENT))

        btnAction.setOnClickListener {
            dialog.dismiss()
        }

        dialog.show()
    }

    private fun showClaimPastGpaDialog() {
        val dialogView = LayoutInflater.from(this).inflate(R.layout.dialog_claim_past_gpa, null)
        val etGpa = dialogView.findViewById<TextInputEditText>(R.id.etGpaInput)
        val progress = dialogView.findViewById<ProgressBar>(R.id.progressClaim)
        val btnClaim = dialogView.findViewById<MaterialButton>(R.id.btnDoClaim)
        val btnCancel = dialogView.findViewById<MaterialButton>(R.id.btnCancelClaim)

        // Attach GPA prefix and auto-hyphenation watcher
        GpaInputFormatter.attachGpaPrefixWatcher(etGpa)

        val dialog = com.google.android.material.dialog.MaterialAlertDialogBuilder(this, R.style.UFM_Dialog)
            .setView(dialogView)
            .setCancelable(true)
            .create()

        dialog.window?.setBackgroundDrawable(android.graphics.drawable.ColorDrawable(android.graphics.Color.TRANSPARENT))

        btnClaim.setOnClickListener {
            val raw = etGpa.text?.toString() ?: ""
            val sanitized = GpaInputFormatter.sanitizeGpa(raw)
            if (!GpaInputFormatter.isValidGpa(sanitized)) {
                showUfmInfoDialog(
                    title = getString(R.string.loyalty_dialog_invalid_gpa_title),
                    subtitle = getString(R.string.loyalty_dialog_invalid_gpa_subtitle),
                    message = getString(R.string.loyalty_dialog_invalid_gpa_msg),
                    iconRes = R.drawable.ic_warning
                )
                return@setOnClickListener
            }

            btnClaim.isEnabled = false
            progress.visibility = View.VISIBLE

            lifecycleScope.launch {
                val check = LoyaltyPassManager.checkGpa(sanitized)
                progress.visibility = View.GONE
                btnClaim.isEnabled = true

                when (check) {
                    is GpaCheckResult.Unclaimed -> {
                        dialog.dismiss()
                        if (LoyaltyPassManager.hasLoyaltyPass(this@SupporterLoyaltyActivity)) {
                            // Link directly to current pass
                            val passId = LoyaltyPassManager.getLoyaltyId(this@SupporterLoyaltyActivity)
                            val passkey = LoyaltyPassManager.getPasskey(this@SupporterLoyaltyActivity)
                            val claimRes = LoyaltyPassManager.claimToExisting(this@SupporterLoyaltyActivity, sanitized, passId, passkey)
                            if (claimRes is PassOperationResult.Success) {
                                refreshLoyaltySectionsAfterPassChange()
                                Toast.makeText(this@SupporterLoyaltyActivity, getString(R.string.loyalty_pass_points_format, claimRes.totalPoints), Toast.LENGTH_SHORT).show()
                            } else if (claimRes is PassOperationResult.Error) {
                                showUfmInfoDialog(
                                    title = getString(R.string.loyalty_dialog_claim_failed_title),
                                    subtitle = getString(R.string.loyalty_dialog_claim_failed_subtitle),
                                    message = claimRes.message,
                                    iconRes = R.drawable.ic_warning
                                )
                            }
                        } else {
                            showUnclaimedTipPromptDialog(sanitized, check.points)
                        }
                    }
                    is GpaCheckResult.AlreadyClaimed -> {
                        showUfmInfoDialog(
                            title = getString(R.string.loyalty_dialog_already_claimed_title),
                            subtitle = getString(R.string.loyalty_dialog_already_claimed_subtitle),
                            message = getString(R.string.loyalty_dialog_already_claimed_msg, sanitized, check.loyaltyId),
                            iconRes = R.drawable.ic_security_lock
                        )
                    }
                    is GpaCheckResult.NotFound -> {
                        showUfmInfoDialog(
                            title = getString(R.string.loyalty_dialog_not_found_title),
                            subtitle = getString(R.string.loyalty_dialog_not_found_subtitle),
                            message = getString(R.string.loyalty_dialog_not_found_msg, sanitized),
                            iconRes = R.drawable.ic_warning
                        )
                    }
                    is GpaCheckResult.Error -> {
                        showUfmInfoDialog(
                            title = getString(R.string.loyalty_dialog_verify_error_title),
                            subtitle = getString(R.string.loyalty_dialog_verify_error_subtitle),
                            message = check.message,
                            iconRes = R.drawable.ic_warning
                        )
                    }
                }
            }
        }

        btnCancel.setOnClickListener {
            dialog.dismiss()
        }

        dialog.show()
    }

    private fun showRestorePassDialog() {
        val dialogView = LayoutInflater.from(this).inflate(R.layout.dialog_loyalty_pass_restore, null)
        val etId = dialogView.findViewById<TextInputEditText>(R.id.etRestoreIdentifier)
        val etKey = dialogView.findViewById<TextInputEditText>(R.id.etRestorePasskey)
        val progress = dialogView.findViewById<ProgressBar>(R.id.progressRestore)
        val btnRestore = dialogView.findViewById<MaterialButton>(R.id.btnDoRestore)
        val btnCancel = dialogView.findViewById<MaterialButton>(R.id.btnCancelRestore)

        val dialog = com.google.android.material.dialog.MaterialAlertDialogBuilder(this, R.style.UFM_Dialog)
            .setView(dialogView)
            .setCancelable(true)
            .create()

        dialog.window?.setBackgroundDrawable(android.graphics.drawable.ColorDrawable(android.graphics.Color.TRANSPARENT))

        btnRestore.setOnClickListener {
            val id = etId.text?.toString()?.trim() ?: ""
            val key = etKey.text?.toString()?.trim() ?: ""

            if (id.isEmpty() || key.isEmpty()) {
                showUfmInfoDialog(
                    title = getString(R.string.loyalty_dialog_missing_details_title),
                    subtitle = getString(R.string.loyalty_dialog_missing_details_subtitle),
                    message = getString(R.string.loyalty_dialog_missing_details_msg),
                    iconRes = R.drawable.ic_warning
                )
                return@setOnClickListener
            }

            btnRestore.isEnabled = false
            progress.visibility = View.VISIBLE

            lifecycleScope.launch {
                val res = LoyaltyPassManager.restorePass(this@SupporterLoyaltyActivity, id, key)
                progress.visibility = View.GONE
                btnRestore.isEnabled = true

                if (res is PassOperationResult.Success) {
                    dialog.dismiss()
                    refreshLoyaltySectionsAfterPassChange()
                    Toast.makeText(
                        this@SupporterLoyaltyActivity,
                        getString(R.string.dialog_restore_pass_success, res.totalPoints),
                        Toast.LENGTH_LONG
                    ).show()
                } else if (res is PassOperationResult.Error) {
                    showUfmInfoDialog(
                        title = getString(R.string.loyalty_dialog_restore_failed_title),
                        subtitle = getString(R.string.loyalty_dialog_restore_failed_subtitle),
                        message = res.message,
                        iconRes = R.drawable.ic_security_lock
                    )
                }
            }
        }

        btnCancel.setOnClickListener {
            dialog.dismiss()
        }

        dialog.show()
    }

    private fun showConnectExistingPassDialog(orderId: String) {
        val dialogView = LayoutInflater.from(this).inflate(R.layout.dialog_connect_existing_pass, null)
        val etId = dialogView.findViewById<TextInputEditText>(R.id.etConnectLoyaltyId)
        val etKey = dialogView.findViewById<TextInputEditText>(R.id.etConnectPasskey)
        val progress = dialogView.findViewById<ProgressBar>(R.id.progressConnect)
        val btnConnect = dialogView.findViewById<MaterialButton>(R.id.btnDoConnect)
        val btnCancel = dialogView.findViewById<MaterialButton>(R.id.btnCancelConnect)

        GpaInputFormatter.attachLoyaltyIdWatcher(etId)

        val dialog = com.google.android.material.dialog.MaterialAlertDialogBuilder(this, R.style.UFM_Dialog)
            .setView(dialogView)
            .setCancelable(true)
            .create()

        dialog.window?.setBackgroundDrawable(android.graphics.drawable.ColorDrawable(android.graphics.Color.TRANSPARENT))

        btnConnect.setOnClickListener {
            val id = etId.text?.toString()?.trim() ?: ""
            val key = etKey.text?.toString()?.trim() ?: ""

            if (!GpaInputFormatter.isValidLoyaltyId(id) || key.isEmpty()) {
                showUfmInfoDialog(
                    title = getString(R.string.loyalty_dialog_invalid_id_title),
                    subtitle = getString(R.string.loyalty_dialog_invalid_id_subtitle),
                    message = getString(R.string.loyalty_dialog_invalid_id_msg),
                    iconRes = R.drawable.ic_warning
                )
                return@setOnClickListener
            }

            btnConnect.isEnabled = false
            progress.visibility = View.VISIBLE

            lifecycleScope.launch {
                val res = LoyaltyPassManager.claimToExisting(this@SupporterLoyaltyActivity, orderId, id, key)
                progress.visibility = View.GONE
                btnConnect.isEnabled = true

                if (res is PassOperationResult.Success) {
                    dialog.dismiss()
                    refreshLoyaltySectionsAfterPassChange()
                    Toast.makeText(
                        this@SupporterLoyaltyActivity,
                        getString(R.string.dialog_restore_pass_success, res.totalPoints),
                        Toast.LENGTH_LONG
                    ).show()
                } else if (res is PassOperationResult.Error) {
                    showUfmInfoDialog(
                        title = getString(R.string.loyalty_dialog_connect_failed_title),
                        subtitle = getString(R.string.loyalty_dialog_connect_failed_subtitle),
                        message = res.message,
                        iconRes = R.drawable.ic_warning
                    )
                }
            }
        }

        btnCancel.setOnClickListener {
            dialog.dismiss()
        }

        dialog.show()
    }

    override fun onDestroy() {
        super.onDestroy()
        if (::billingManager.isInitialized) {
            billingManager.destroy()
        }
    }
}
