package za.kilowatch.ultimatefilemanager.settings

import android.Manifest
import android.content.Context
import android.graphics.Color
import android.graphics.drawable.ColorDrawable
import android.os.Build
import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.AdapterView
import android.widget.ArrayAdapter
import android.widget.ImageView
import android.widget.Spinner
import android.widget.TextView
import android.widget.Toast
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.lifecycle.lifecycleScope
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import za.kilowatch.ultimatefilemanager.R
import za.kilowatch.ultimatefilemanager.shortcuts.FavoriteDialogHelper
import za.kilowatch.ultimatefilemanager.shortcuts.FavoriteHomeScreenManager
import za.kilowatch.ultimatefilemanager.util.DeviceUtils

/**
 * Activity to view and manage user favorites.
 * Supports both Mobile (frosted glass) and Android TV (yellow focus) themes.
 */
class ManageFavoritesActivity : AppCompatActivity() {

    private var isTv = false
    private var activeDialog: AlertDialog? = null
    private var badgeRefreshJob: Job? = null
    private var manualCheckJob: Job? = null
    private lateinit var recyclerFavorites: RecyclerView
    private lateinit var layoutEmpty: View
    private lateinit var cardInfo: View
    private var cardBadgeInterval: View? = null
    private var layoutBadgeIntervalRow: View? = null
    private var spinnerBadgeInterval: Spinner? = null
    private var btnCheckNow: com.google.android.material.button.MaterialButton? = null
    private var btnBadgeSetup: com.google.android.material.button.MaterialButton? = null
    private var isManualChecking = false
    private var suppressIntervalCallback = false
    private lateinit var btnClearAll: View
    private lateinit var adapter: ManageFavoritesAdapter

    private val badgeChangeListener = FavoriteBadgeManager.BadgeChangeListener { counts ->
        if (!isFinishing && !isDestroyed) {
            loadFavorites(countsOverride = counts)
        }
    }

    private val notificationPermissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted ->
        if (!granted) {
            Toast.makeText(this, R.string.fav_badge_notif_permission_denied, Toast.LENGTH_LONG).show()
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
        setContentView(if (isTv) R.layout.activity_manage_favorites_tv else R.layout.activity_manage_favorites)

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
        btnBack?.setOnClickListener { finish() }

        btnClearAll = findViewById(R.id.btnClearAll)
        btnClearAll.setOnClickListener { showClearAllConfirmDialog() }

        if (isTv) {
            setupHeaderButtonFocus(btnBack)
            setupHeaderButtonFocus(btnClearAll as? ImageView)
        }

        cardInfo = findViewById(R.id.cardInfo)
        cardBadgeInterval = findViewById(R.id.cardBadgeInterval)
        layoutBadgeIntervalRow = findViewById(R.id.layoutBadgeIntervalRow)
        spinnerBadgeInterval = findViewById(R.id.spinnerBadgeInterval)
        btnCheckNow = findViewById(R.id.btnCheckNow)
        btnBadgeSetup = findViewById(R.id.btnBadgeSetup)
        recyclerFavorites = findViewById(R.id.recyclerFavorites)
        layoutEmpty = findViewById(R.id.layoutEmpty)

        setupBadgeIntervalSpinner()
        btnCheckNow?.setOnClickListener { runManualCheckNow() }
        btnBadgeSetup?.setOnClickListener {
            activeDialog?.dismiss()
            activeDialog = za.kilowatch.ultimatefilemanager.shortcuts.FavoriteBadgeDiagnosticsDialog.show(
                context = this,
                activity = this,
                onRequestNotificationPermission = {
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
                        !FavoriteBadgeNotifier.hasRuntimeNotificationPermission(this)
                    ) {
                        notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
                    }
                },
                onCheckNowCompleted = { counts ->
                    if (!isFinishing && !isDestroyed) {
                        loadFavorites(countsOverride = counts)
                    }
                }
            )
        }

        recyclerFavorites.layoutManager = LinearLayoutManager(this)
        adapter = ManageFavoritesAdapter(
            isTv = isTv,
            onItemClick = { favorite ->
                activeDialog?.dismiss()
                activeDialog = FavoriteDialogHelper.showDestinationPickerDialog(
                    context = this,
                    activity = this,
                    favorite = favorite,
                    onRequestNotificationPermission = {
                        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
                            !FavoriteBadgeNotifier.hasRuntimeNotificationPermission(this)
                        ) {
                            notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
                        }
                    },
                    onMarkedSeen = {
                        loadFavorites()
                    }
                ) {
                    loadFavorites()
                    Toast.makeText(this, R.string.fav_dest_updated_toast, Toast.LENGTH_SHORT).show()
                }
            },
            onDeleteClick = { favorite ->
                showDeleteFavoriteDialog(favorite)
            }
        )
        recyclerFavorites.adapter = adapter

        loadFavorites()
    }

    private fun setupHeaderButtonFocus(btn: ImageView?) {
        if (btn == null) return
        val whiteCsl = android.content.res.ColorStateList.valueOf(getColor(R.color.tv_text_primary))
        val blackCsl = android.content.res.ColorStateList.valueOf(ColorblindPalette.focusFillText(this))
        btn.imageTintList = whiteCsl
        btn.setOnFocusChangeListener { _, hasFocus ->
            btn.imageTintList = if (hasFocus) blackCsl else whiteCsl
        }
    }

    override fun onStart() {
        super.onStart()
        FavoriteBadgeManager.addBadgeChangeListener(badgeChangeListener)
    }

    override fun onStop() {
        super.onStop()
        FavoriteBadgeManager.removeBadgeChangeListener(badgeChangeListener)
    }

    private fun runManualCheckNow() {
        if (isManualChecking) return
        isManualChecking = true
        btnCheckNow?.isEnabled = false
        btnCheckNow?.text = getString(R.string.fav_badge_checking)
        manualCheckJob?.cancel()
        manualCheckJob = lifecycleScope.launch(Dispatchers.IO) {
            try {
                val counts = try {
                    FavoriteBadgeManager.refreshAllMonitoredFolders(
                        context = applicationContext,
                        postNotifications = false
                    )
                } catch (_: Exception) {
                    FavoriteBadgeManager.getAllUnseenCounts(applicationContext)
                }
                withContext(Dispatchers.Main) {
                    if (isFinishing || isDestroyed) return@withContext
                    loadFavorites(countsOverride = counts)
                    val totalNew = counts.values.sum()
                    val msg = if (totalNew > 0) {
                        resources.getQuantityString(R.plurals.fav_badge_check_found_toast, totalNew, totalNew)
                    } else {
                        getString(R.string.fav_badge_check_none_toast)
                    }
                    Toast.makeText(this@ManageFavoritesActivity, msg, Toast.LENGTH_SHORT).show()
                }
            } finally {
                withContext(kotlinx.coroutines.NonCancellable + Dispatchers.Main) {
                    isManualChecking = false
                    if (!isFinishing && !isDestroyed) {
                        btnCheckNow?.isEnabled = true
                        btnCheckNow?.text = getString(R.string.fav_badge_check_now)
                    }
                }
            }
        }
    }

    override fun onResume() {
        super.onResume()
        val currentList = FavoritesManager.getFavorites(this)
        if (currentList.isNotEmpty()) {
            if (isTv) {
                FavoriteHomeScreenManager.reconcileTv(this, currentList)
            } else {
                FavoriteHomeScreenManager.reconcileMobile(this, currentList)
            }
        }
        loadFavorites(if (currentList.isNotEmpty()) FavoritesManager.getFavorites(this) else currentList)
        badgeRefreshJob?.cancel()
        badgeRefreshJob = lifecycleScope.launch(Dispatchers.IO) {
            try {
                val beforeCounts = FavoriteBadgeManager.getAllUnseenCounts(applicationContext)
                val afterCounts = FavoriteBadgeManager.refreshAllMonitoredFolders(applicationContext, postNotifications = false)
                if (afterCounts != beforeCounts) {
                    withContext(Dispatchers.Main) {
                        if (!isFinishing && !isDestroyed) {
                            loadFavorites(countsOverride = afterCounts)
                        }
                    }
                }
            } catch (_: Exception) {
            }
        }
    }

    private fun setupBadgeIntervalSpinner() {
        val spinner = spinnerBadgeInterval ?: return
        val intervals = FavoriteBadgeDiffEngine.ALLOWED_POLL_INTERVALS_MINUTES
        val labels = listOf(
            getString(R.string.fav_badge_interval_15m),
            getString(R.string.fav_badge_interval_30m),
            getString(R.string.fav_badge_interval_60m)
        )
        val itemLayout = if (isTv) R.layout.item_tv_spinner_dropdown else R.layout.item_dropdown_popup
        val density = resources.displayMetrics.density
        val padH = (12 * density).toInt()
        val padV = (8 * density).toInt()
        val spinnerAdapter = object : ArrayAdapter<String>(this, itemLayout, labels) {
            override fun getView(position: Int, convertView: View?, parent: ViewGroup): View {
                val view = super.getView(position, convertView, parent)
                view.minimumHeight = 0
                view.setPadding(padH, padV, padH, padV)
                if (isTv) {
                    view.background = null
                    view.isDuplicateParentStateEnabled = true
                }
                return view
            }
        }
        spinnerAdapter.setDropDownViewResource(itemLayout)
        spinner.adapter = spinnerAdapter

        val savedInterval = FavoritesManager.getBadgePollIntervalMinutes(this)
        val initialIdx = intervals.indexOf(savedInterval).coerceAtLeast(0)
        suppressIntervalCallback = true
        spinner.setSelection(initialIdx, false)
        suppressIntervalCallback = false

        spinner.onItemSelectedListener = object : AdapterView.OnItemSelectedListener {
            override fun onItemSelected(parent: AdapterView<*>?, view: View?, position: Int, id: Long) {
                if (suppressIntervalCallback) return
                val selectedMinutes = intervals.getOrElse(position) {
                    FavoriteBadgeDiffEngine.DEFAULT_POLL_INTERVAL_MINUTES
                }
                if (FavoritesManager.getBadgePollIntervalMinutes(this@ManageFavoritesActivity) != selectedMinutes) {
                    FavoritesManager.setBadgePollIntervalMinutes(this@ManageFavoritesActivity, selectedMinutes)
                }
            }

            override fun onNothingSelected(parent: AdapterView<*>?) {}
        }
    }

    override fun onDestroy() {
        activeDialog?.dismiss()
        activeDialog = null
        super.onDestroy()
    }

    private fun showTrackedDialog(dialog: AlertDialog, tvFocusTarget: View?) {
        if (isFinishing || isDestroyed) return
        activeDialog?.dismiss()
        activeDialog = dialog
        dialog.setOnDismissListener {
            if (activeDialog === dialog) activeDialog = null
        }
        dialog.show()
        if (isTv) {
            tvFocusTarget?.requestFocus()
        }
    }

    private fun loadFavorites(
        preloaded: List<FavoritesManager.FavoriteItem>? = null,
        countsOverride: Map<String, Int>? = null
    ) {
        val list = preloaded ?: FavoritesManager.getFavorites(this)
        val isEmpty = list.isEmpty()

        if (isEmpty) {
            recyclerFavorites.visibility = View.GONE
            cardInfo.visibility = View.GONE
            cardBadgeInterval?.visibility = View.GONE
            btnClearAll.visibility = View.GONE
            layoutEmpty.visibility = View.VISIBLE
        } else {
            recyclerFavorites.visibility = View.VISIBLE
            cardInfo.visibility = View.VISIBLE
            val hasMonitored = list.any {
                it.monitorNewFiles &&
                    FavoriteBadgeDiffEngine.isEligible(it.isFolder, it.isNetwork, it.isStorageTileFavorite)
            }
            val hasBackground = list.any {
                it.monitorNewFiles && it.backgroundNotify &&
                    FavoriteBadgeDiffEngine.isEligible(it.isFolder, it.isNetwork, it.isStorageTileFavorite)
            }
            cardBadgeInterval?.visibility = if (hasMonitored) View.VISIBLE else View.GONE
            layoutBadgeIntervalRow?.visibility = if (hasBackground) View.VISIBLE else View.GONE
            btnClearAll.visibility = View.VISIBLE
            layoutEmpty.visibility = View.GONE
            val counts = countsOverride ?: FavoriteBadgeManager.getAllUnseenCounts(this)
            val uiItems = list.map { fav ->
                FavoriteUiItem(
                    favorite = fav,
                    unseenCount = if (fav.monitorNewFiles) (counts[fav.id] ?: 0) else 0
                )
            }
            adapter.submitList(uiItems)
        }
    }

    private fun showDeleteFavoriteDialog(favorite: FavoritesManager.FavoriteItem) {
        val dest = favorite.getDestination(isTv)
        if (dest != FavoritesManager.FavoriteDestination.NONE) {
            showHomeOptionsDialog(favorite)
        } else {
            showSingleDeleteConfirmDialog(favorite)
        }
    }

    private fun showHomeOptionsDialog(favorite: FavoritesManager.FavoriteItem) {
        val dialogView = LayoutInflater.from(this).inflate(
            if (isTv) R.layout.dialog_favorite_home_options_tv
            else R.layout.dialog_favorite_home_options,
            null
        )

        val txtLabel = dialogView.findViewById<TextView>(R.id.txtFavoriteLabel)
        val btnRemoveFromMainMenu = dialogView.findViewById<View>(R.id.btnRemoveFromMainMenu)
        val btnRemoveFromHome = dialogView.findViewById<View>(R.id.btnRemoveFromHome)
        val btnRemoveFromBoth = dialogView.findViewById<View>(R.id.btnRemoveFromBoth)
        val btnDeleteFavorite = dialogView.findViewById<View>(R.id.btnDeleteFavorite)
        val btnCancel = dialogView.findViewById<View>(R.id.btnCancel)

        txtLabel?.text = favorite.label

        val dest = favorite.getDestination(isTv)
        val onMainMenu = dest == FavoritesManager.FavoriteDestination.MAIN_MENU || dest == FavoritesManager.FavoriteDestination.BOTH
        val onDeviceHome = dest == FavoritesManager.FavoriteDestination.DEVICE_HOME || dest == FavoritesManager.FavoriteDestination.BOTH
        val onBoth = dest == FavoritesManager.FavoriteDestination.BOTH

        btnRemoveFromMainMenu?.visibility = if (onMainMenu) View.VISIBLE else View.GONE
        btnRemoveFromHome?.visibility = if (onDeviceHome) View.VISIBLE else View.GONE
        btnRemoveFromBoth?.visibility = if (onBoth) View.VISIBLE else View.GONE

        val dialog = MaterialAlertDialogBuilder(this, R.style.UFM_Dialog)
            .setView(dialogView)
            .create()

        dialog.window?.setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))

        btnRemoveFromMainMenu?.setOnClickListener {
            dialog.dismiss()
            FavoritesManager.updateItem(this, favorite.copy(showOnMainMenu = false))
            loadFavorites()
            Toast.makeText(this, R.string.fav_main_menu_removed_toast, Toast.LENGTH_SHORT).show()
        }

        btnRemoveFromHome?.setOnClickListener {
            dialog.dismiss()
            if (isTv) {
                FavoriteHomeScreenManager.removeProgram(this, favorite)
                if (FavoriteHomeScreenManager.isMobilePinSupported(this)) {
                    FavoriteHomeScreenManager.disableShortcut(this, favorite)
                }
                loadFavorites()
            } else {
                showRemoveHomeShortcutDialog(favorite)
            }
        }

        btnRemoveFromBoth?.setOnClickListener {
            dialog.dismiss()
            val updated = favorite.withDestination(FavoritesManager.FavoriteDestination.NONE, isTv)
            FavoritesManager.updateItem(this, updated)
            if (isTv) {
                FavoriteHomeScreenManager.removeProgram(this, favorite)
                if (FavoriteHomeScreenManager.isMobilePinSupported(this)) {
                    FavoriteHomeScreenManager.disableShortcut(this, favorite)
                }
            } else {
                FavoriteHomeScreenManager.disableShortcut(this, favorite)
            }
            loadFavorites()
            Toast.makeText(this, R.string.fav_both_removed_toast, Toast.LENGTH_SHORT).show()
        }

        btnDeleteFavorite?.setOnClickListener {
            dialog.dismiss()
            showSingleDeleteConfirmDialog(favorite)
        }

        btnCancel?.setOnClickListener {
            dialog.dismiss()
        }

        showTrackedDialog(dialog, btnCancel)
    }

    private fun showRemoveHomeShortcutDialog(favorite: FavoritesManager.FavoriteItem) {
        val dialogView = LayoutInflater.from(this).inflate(
            if (isTv) R.layout.dialog_remove_home_shortcut_tv
            else R.layout.dialog_remove_home_shortcut,
            null
        )

        val btnDisable = dialogView.findViewById<View>(R.id.btnDisableShortcut)
        val btnCancel = dialogView.findViewById<View>(R.id.btnCancel)

        val dialog = MaterialAlertDialogBuilder(this, R.style.UFM_Dialog)
            .setView(dialogView)
            .create()

        dialog.window?.setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))

        btnDisable?.setOnClickListener {
            dialog.dismiss()
            FavoriteHomeScreenManager.disableShortcut(this, favorite)
            loadFavorites()
        }

        btnCancel?.setOnClickListener {
            dialog.dismiss()
        }

        dialog.show()

        if (isTv) {
            btnCancel?.requestFocus()
        }
    }

    private fun showSingleDeleteConfirmDialog(favorite: FavoritesManager.FavoriteItem) {
        val dialogView = LayoutInflater.from(this).inflate(
            if (isTv) R.layout.dialog_favorite_remove_confirm_tv
            else R.layout.dialog_favorite_remove_confirm,
            null
        )

        val txtMessage = dialogView.findViewById<TextView>(R.id.txtMessage)
        val btnRemoveConfirm = dialogView.findViewById<View>(R.id.btnRemoveConfirm)
        val btnCancel = dialogView.findViewById<View>(R.id.btnCancel)

        txtMessage.text = getString(R.string.manage_favorites_remove_confirm_message, favorite.label)

        val dialog = MaterialAlertDialogBuilder(this, R.style.UFM_Dialog)
            .setView(dialogView)
            .create()

        dialog.window?.setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))

        btnRemoveConfirm.setOnClickListener {
            dialog.dismiss()
            deleteFavorite(favorite)
        }

        btnCancel.setOnClickListener {
            dialog.dismiss()
        }

        dialog.show()

        if (isTv) {
            btnCancel?.requestFocus()
        }
    }

    private fun showClearAllConfirmDialog() {
        val dialogView = LayoutInflater.from(this).inflate(
            if (isTv) R.layout.dialog_favorites_clear_all_confirm_tv
            else R.layout.dialog_favorites_clear_all_confirm,
            null
        )

        val btnClearConfirm = dialogView.findViewById<View>(R.id.btnClearConfirm)
        val btnCancel = dialogView.findViewById<View>(R.id.btnCancel)

        val dialog = MaterialAlertDialogBuilder(this, R.style.UFM_Dialog)
            .setView(dialogView)
            .create()

        dialog.window?.setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))

        btnClearConfirm.setOnClickListener {
            dialog.dismiss()
            FavoritesManager.clearAllFavorites(this)
            loadFavorites()
            Toast.makeText(this, R.string.manage_favorites_cleared_all_toast, Toast.LENGTH_SHORT).show()
        }

        btnCancel.setOnClickListener {
            dialog.dismiss()
        }

        dialog.show()

        if (isTv) {
            btnCancel.requestFocus()
        }
    }

    private fun deleteFavorite(favorite: FavoritesManager.FavoriteItem) {
        FavoritesManager.removeFavorite(this, favorite.path)
        loadFavorites()
        Toast.makeText(this, getString(R.string.manage_favorites_removed, favorite.label), Toast.LENGTH_SHORT).show()
    }
}
