package za.kilowatch.ultimatefilemanager.ui.elevated

import android.animation.ObjectAnimator
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.Drawable
import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.ImageView
import android.widget.TextView
import android.widget.Toast
import androidx.activity.enableEdgeToEdge
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.core.graphics.ColorUtils
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.widget.ImageViewCompat
import androidx.lifecycle.lifecycleScope
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.google.android.material.button.MaterialButton
import com.google.android.material.card.MaterialCardView
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.google.android.material.materialswitch.MaterialSwitch
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.repeatOnLifecycle
import eu.darken.porter.sdk.PermissionState
import eu.darken.porter.sdk.Porter
import eu.darken.porter.sdk.PorterApiProvider
import za.kilowatch.ultimatefilemanager.R
import za.kilowatch.ultimatefilemanager.databinding.ItemElevatedManagerBinding
import za.kilowatch.ultimatefilemanager.databinding.ItemElevatedManagerTvBinding
import za.kilowatch.ultimatefilemanager.settings.ColorblindPalette
import za.kilowatch.ultimatefilemanager.settings.ElevatedAccessPreferenceManager
import za.kilowatch.ultimatefilemanager.settings.LocaleHelper
import za.kilowatch.ultimatefilemanager.settings.ThemeHelper
import android.util.Log
import za.kilowatch.ultimatefilemanager.storage.RootShellWrapper
import za.kilowatch.ultimatefilemanager.storage.ShizukuShellWrapper
import za.kilowatch.ultimatefilemanager.update.ElevatedAppDownloadManager
import za.kilowatch.ultimatefilemanager.util.DeviceUtils

/**
 * The screen-level views from `activity_elevated_access[_tv].xml`.
 *
 * Resolved by id rather than by binding because **the two layouts have different binding
 * classes**. The 22 ids are the contract between the two files — identical on both form factors,
 * which is what lets one Activity serve them — so holding them by id is the honest expression of
 * that contract rather than a workaround.
 *
 * `toolbar` and `scrollView` are structural and deliberately absent: nothing reads them, and a field
 * nobody assigns is how `txtServiceModeVal` came to be dead in the layout this screen replaces.
 *
 * `heroCard` is a plain [View] for the same reason [ElevatedAccessViewRefs.card] is: it is a
 * `MaterialCardView` on mobile and a `LinearLayout` on TV. The hero *stroke* is a Material-card
 * affordance with no TV counterpart, so it is applied through a cast at the call site rather than
 * forced onto a common supertype that does not have it.
 */
private class ElevatedAccessScreenRefs(
    val root: View,
    val backButton: View,
    val recheckButton: MaterialButton,
    val enableButton: MaterialButton,
    val heroCard: View,
    val statusIconBg: View,
    val statusIcon: ImageView,
    val heroAppName: TextView?,
    val statusTitle: TextView,
    val statusBadge: TextView,
    val statusDescription: TextView,
    val protectedCheck: ImageView,
    val speedCheck: ImageView,
    val securityCheck: ImageView,
    val managersContainer: ViewGroup,
    val managersSection: View,
    val progressDetection: View,
    val serviceInfoCard: View,
    val serviceProviderValue: TextView,
    val servicePermissionValue: TextView,
    val setupGuideCard: View,
    val setupStep1: TextView?,
    val setupStep2: TextView?,
    val setupStep3: TextView?
) {
    companion object {
        fun from(root: View) = ElevatedAccessScreenRefs(
            root = root,
            backButton = root.findViewById(R.id.btnBack),
            recheckButton = root.findViewById(R.id.btnRecheckStatus),
            enableButton = root.findViewById(R.id.btnShizukuEnable),
            heroCard = root.findViewById(R.id.cardStatusHero),
            statusIconBg = root.findViewById(R.id.layoutStatusIconBg),
            statusIcon = root.findViewById(R.id.imgStatusIcon),
            heroAppName = root.findViewById(R.id.txtHeroAppName),
            statusTitle = root.findViewById(R.id.txtShizukuStatus),
            statusBadge = root.findViewById(R.id.txtStatusBadge),
            statusDescription = root.findViewById(R.id.txtShizukuDescription),
            protectedCheck = root.findViewById(R.id.icProtectedCheck),
            speedCheck = root.findViewById(R.id.icSpeedCheck),
            securityCheck = root.findViewById(R.id.icSecurityCheck),
            managersContainer = root.findViewById(R.id.layoutManagersContainer),
            managersSection = root.findViewById(R.id.layoutManagersSection),
            progressDetection = root.findViewById(R.id.progressDetection),
            serviceInfoCard = root.findViewById(R.id.cardServiceInfo),
            serviceProviderValue = root.findViewById(R.id.txtServiceProviderVal),
            servicePermissionValue = root.findViewById(R.id.txtServicePermissionVal),
            setupGuideCard = root.findViewById(R.id.cardSetupGuide),
            setupStep1 = root.findViewById(R.id.txtSetupStep1),
            setupStep2 = root.findViewById(R.id.txtSetupStep2),
            setupStep3 = root.findViewById(R.id.txtSetupStep3)
        )
    }
}

/**
 * Elevated Access — the single Activity that replaces both `ShizukuActivity` and
 * `ShizukuTvActivity`.
 *
 * One class, two layouts, selected by [DeviceUtils.isTvDevice]. The layouts are structurally very
 * different (the TV one is a `ConstraintLayout` over a gradient, the mobile one a card stack) but
 * expose the same ids, so the branch happens exactly once, here, and nothing below it knows which
 * form factor it is on.
 *
 * State is produced by [ElevatedAccessResolver] — this class queries nothing itself. It renders,
 * and it performs the actions the cards ask for.
 */
class ElevatedAccessActivity : AppCompatActivity() {

    private lateinit var refs: ElevatedAccessScreenRefs
    private var isTv = false

    /**
     * One renderer per manager card, keyed by manager. Built once in [buildManagerCards] and
     * rebound on every refresh — the cards are not rebuilt, because rebuilding them on resume would
     * throw away focus, which on TV is the difference between a usable screen and a lost cursor.
     */
    private val cardRenderers = LinkedHashMap<ElevatedManager, ElevatedAccessRenderer>()

    /**
     * True once a resolved state has been drawn at least once. Gates the detection state in
     * [refresh] so the progress bar appears on first load only, not on every resume.
     */
    private var hasRenderedResolvedState = false
    private var hasRequestedInitialTvFocus = false

    /** The manager whose card was tapped while a start attempt is running, or null. */
    private var startingManager: ElevatedManager? = null
    private var startingDialog: AlertDialog? = null
    private var authDialog: AlertDialog? = null
    private var disconnectDialog: AlertDialog? = null
    private var refreshJob: kotlinx.coroutines.Job? = null
    private var tvConnectJob: kotlinx.coroutines.Job? = null

    private var statusAnimator: ObjectAnimator? = null

    /**
     * Neutral hero colour, captured from the layout so both variants keep their own.
     *
     * **The layouts' `txtShizukuStatus` colour is load-bearing, not decoration.** [heroAccentFor]
     * returns this value for [ServiceState.UNKNOWN], so whatever the layouts declare there becomes
     * the colour of "UFM cannot tell". Both must therefore declare a *neutral* token
     * (`mobile_card_text_primary` / `tv_text_primary`). The TV layout previously declared
     * `?attr/ufmShizukuError`, which would have rendered "unknown" in the error colour — a claim the
     * screen is not entitled to make. It also fixes the first frame: the layouts ship
     * `@string/shizuku_not_installed` as placeholder text, and no state colour is known at
     * inflation time.
     */
    private var heroNeutralColor: Int = 0
    private var placeholderTint: ColorStateList? = null

    /** The manager the hero panel currently describes. Kept so its button knows its target. */
    private var heroState: ManagerState? = null

    private var pendingLocalNetAction: (() -> Unit)? = null
    private var mobileReconnectJob: kotlinx.coroutines.Job? = null

    private val notificationPermissionLauncher = registerForActivityResult(
        androidx.activity.result.contract.ActivityResultContracts.RequestPermission()
    ) { granted ->
        if (granted) {
            ensureLocalNetworkPermission { launchMobileWirelessPairing() }
        } else {
            Toast.makeText(this, R.string.elevated_ufm_notif_permission_rationale, Toast.LENGTH_LONG).show()
        }
    }

    private val localNetworkPermissionLauncher = registerForActivityResult(
        androidx.activity.result.contract.ActivityResultContracts.RequestPermission()
    ) { granted ->
        val action = pendingLocalNetAction
        pendingLocalNetAction = null
        if (granted) {
            action?.invoke()
        } else {
            Toast.makeText(this, R.string.toast_local_network_permission_required, Toast.LENGTH_SHORT).show()
        }
    }

    private fun ensureLocalNetworkPermission(onGranted: () -> Unit) {
        pendingLocalNetAction = onGranted
        za.kilowatch.ultimatefilemanager.network.LocalNetworkPermissionManager.checkOrRequest(
            activity = this,
            launcher = localNetworkPermissionLauncher,
            onGranted = {
                pendingLocalNetAction = null
                onGranted()
            },
            onDenied = {
                pendingLocalNetAction = null
                Toast.makeText(this, R.string.toast_local_network_permission_required, Toast.LENGTH_SHORT).show()
            }
        )
    }

    /**
     * System reads, behind the same seam the resolver's unit tests use. A `status` screen must not
     * mutate, and [ElevatedAccessProbe] is what enforces that — see its own documentation.
     */
    private val probe: ElevatedAccessProbe by lazy { SystemElevatedAccessProbe(applicationContext) }
    private val resolver: ElevatedAccessResolver by lazy { ElevatedAccessResolver(probe) }

    private val permissionRequestCode = 1001

    /**
     * Wraps the base context for locale.
     *
     * Note for anyone following `CLAUDE.md`'s Activity convention verbatim: it names
     * `LocaleManagerWrapper.setLocale(...)`, a class that **does not exist anywhere in this
     * project**. The real API is [LocaleHelper.wrap], which is what every other Activity here
     * calls.
     */
    override fun attachBaseContext(newBase: Context) {
        super.attachBaseContext(LocaleHelper.wrap(newBase))
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        ThemeHelper.applyTheme(this)
        super.onCreate(savedInstanceState)

        // Before setContentView, per the convention. `enableEdgeToEdge()` *is* `EdgeToEdge.enable(this)`
        // — the androidx-activity extension delegates to it — and is what the other 110 Activities
        // in this project call.
        enableEdgeToEdge()

        isTv = DeviceUtils.isTvDevice(this)
        val layoutRes =
            if (isTv) R.layout.activity_elevated_access_tv else R.layout.activity_elevated_access
        val root = LayoutInflater.from(this).inflate(layoutRes, null)
        setContentView(root)

        refs = ElevatedAccessScreenRefs.from(root)
        heroNeutralColor = refs.statusTitle.currentTextColor
        placeholderTint = refs.statusIcon.imageTintList

        refs.backButton.setOnClickListener {
            if (isTv && tvConnectJob?.isActive == true) {
                cancelTvDirectLocalAdb()
            } else {
                finish()
            }
        }
        onBackPressedDispatcher.addCallback(
            this,
            object : androidx.activity.OnBackPressedCallback(true) {
                override fun handleOnBackPressed() {
                    if (isTv && tvConnectJob?.isActive == true) {
                        cancelTvDirectLocalAdb()
                    } else {
                        isEnabled = false
                        onBackPressedDispatcher.onBackPressed()
                    }
                }
            }
        )
        refs.recheckButton.setOnClickListener {
            refresh()
            Toast.makeText(this, R.string.shizuku_recheck_status, Toast.LENGTH_SHORT).show()
        }
        refs.enableButton.setOnClickListener {
            heroState?.let { hero ->
                if (hero.installed) onManagerAction(hero.manager, hero.serviceState)
            }
        }

        ViewCompat.setOnApplyWindowInsetsListener(refs.root) { v, insets ->
            val bars = insets.getInsets(WindowInsetsCompat.Type.systemBars())
            v.setPadding(bars.left, bars.top, bars.right, bars.bottom)
            insets
        }

        buildManagerCards()

        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                launch {
                    try {
                        Porter.connection.collect {
                            refresh()
                        }
                    } catch (ce: kotlinx.coroutines.CancellationException) {
                        throw ce
                    } catch (e: Throwable) {
                        Log.w("ElevatedAccess", "Porter.connection collection failed: ${e.message}")
                    }
                }
                launch {
                    za.kilowatch.ultimatefilemanager.network.LocalElevatedAdbManager.state.collect {
                        refresh()
                    }
                }
            }
        }

        refresh()
    }

    override fun onResume() {
        super.onResume()
        // If UFM Built-in is paired & enabled, lazily try connecting when returning from Settings
        if (za.kilowatch.ultimatefilemanager.network.LocalNetworkPermissionManager.hasPermission(this) &&
            za.kilowatch.ultimatefilemanager.network.LocalElevatedAdbManager.isPaired(this) &&
            ElevatedAccessPreferenceManager.isLocalAdbEnabled(this) &&
            !za.kilowatch.ultimatefilemanager.network.LocalElevatedAdbManager.isConnected()
        ) {
            lifecycleScope.launch(Dispatchers.IO) {
                za.kilowatch.ultimatefilemanager.network.LocalElevatedAdbManager.ensureConnected(applicationContext)
            }
        }
        // FR-11: a user who installs a manager and comes back sees its real icon and state without
        // restarting UFM. Nothing needs invalidating by hand — the resolver re-reads the system.
        refresh()
    }

    override fun onDestroy() {
        super.onDestroy()
        tvConnectJob?.cancel()
        tvConnectJob = null
        refreshJob?.cancel()
        refreshJob = null
        statusAnimator?.cancel()
        statusAnimator = null
        startingDialog?.dismiss()
        startingDialog = null
        authDialog?.dismiss()
        authDialog = null
        disconnectDialog?.dismiss()
        disconnectDialog = null
    }

    // ── Card construction ───────────────────────────────────────────────────

    /**
     * One card per [ElevatedManager], in declaration order.
     *
     * The container is filled from the enum, never from XML, so the order a user sees cannot drift
     * between the two layouts and Porter is first on both (FR-02/FR-04/FR-05). A fourth manager
     * would need no layout change at all.
     */
    private fun buildManagerCards() {
        val container = refs.managersContainer
        container.removeAllViews()
        cardRenderers.clear()

        val inflater = LayoutInflater.from(this)
        val showBuiltIn = za.kilowatch.ultimatefilemanager.network.LocalElevatedAdbManager.isSupported(this)
        ElevatedManager.entries.filter { !it.isBuiltIn || showBuiltIn }.forEach { manager ->
            val viewRefs = if (isTv) {
                ElevatedAccessViewRefs.from(
                    ItemElevatedManagerTvBinding.inflate(inflater, container, false)
                )
            } else {
                ElevatedAccessViewRefs.from(
                    ItemElevatedManagerBinding.inflate(inflater, container, false)
                )
            }
            container.addView(viewRefs.card)
            cardRenderers[manager] = ElevatedAccessRenderer(
                activity = this,
                refs = viewRefs,
                isTv = isTv,
                onAction = ::onManagerAction,
                onDownload = ::onManagerDownload,
                onOpen = ::onManagerOpen,
                onToggleAccess = ::onToggleAppAccess
            )
        }
    }

    // ── Rendering ───────────────────────────────────────────────────────────

    private fun refresh() {
        // NFR-07 / E-18: enter the loading state before the first read, so the screen is never
        // briefly a settled-looking picture of a system nobody has looked at yet.
        //
        // First pass only. Later refreshes — every onResume, including the very common "tap Open
        // Porter, authorize, come back" round trip (FR-11) — leave the already-resolved screen up
        // and swap it when the new state lands. That picture is complete rather than partial, so
        // E-18 is not in play, and re-showing the bar each time would blank the cards' buttons and
        // hide the description for a read that takes milliseconds.
        if (!hasRenderedResolvedState) renderDetecting()

        refreshJob?.cancel()
        refreshJob = lifecycleScope.launch {
            try {
                // Binding and launcher-icon reads are IPC and disk; keep them off the main thread.
                val state = withContext(Dispatchers.IO) { resolver.resolve() }
                render(state)
            } catch (ce: kotlinx.coroutines.CancellationException) {
                throw ce
            } catch (e: Throwable) {
                Log.w("ElevatedAccess", "refresh resolve failed: ${e.message}")
            }
        }
    }

    private fun render(state: ElevatedAccessUiState) {
        ElevatedManager.entries.forEach { manager ->
            val managerState = state.managers.firstOrNull { it.manager == manager } ?: return@forEach
            cardRenderers[manager]?.bind(managerState, state.waitingForPorter)
        }

        val hero = heroManagerFor(state)
        heroState = hero
        renderHero(hero)
        renderServiceInfo(hero)

        // This is the only path that draws a resolved state, so it is what releases the gate in
        // refresh(). Set last, after the screen is actually consistent.
        hasRenderedResolvedState = true
        requestInitialTvFocusIfNeeded()
    }

    private fun requestInitialTvFocusIfNeeded() {
        if (!isTv || hasRequestedInitialTvFocus) return
        hasRequestedInitialTvFocus = true
        refs.root.post {
            if (isFinishing || isDestroyed) return@post
            val firstManagerTarget = findFirstVisibleFocusable(refs.managersContainer)
            when {
                firstManagerTarget != null -> firstManagerTarget.requestFocus()
                refs.recheckButton.visibility == View.VISIBLE -> refs.recheckButton.requestFocus()
                else -> refs.backButton.requestFocus()
            }
        }
    }

    private fun findFirstVisibleFocusable(view: View): View? {
        if (view.visibility != View.VISIBLE) return null
        if (view is ViewGroup) {
            for (i in 0 until view.childCount) {
                val found = findFirstVisibleFocusable(view.getChildAt(i))
                if (found != null) return found
            }
            return if (view.isFocusable) view else null
        }
        return if (view.isFocusable) view else null
    }

    /**
     * NFR-07 / E-18 — the state shown from [refresh] until the resolve lands.
     *
     * The manager cards are deliberately **left unbound** rather than rendered from
     * [ElevatedAccessUiState.loading]: every conditional view in both item layouts ships
     * `android:visibility="gone"` and the text fields start empty, so unbind cards read as pending.
     * Binding them from the loading state would render three "Not installed" lines, which is a claim
     * about managers that have not been looked for yet — the exact outcome E-18 forbids. The hero is
     * reset by hand for the same reason: [heroManagerFor] would otherwise fall through to its
     * "first entry" branch and report Porter as not installed.
     *
     * The description is hidden rather than set, because the layouts ship
     * `shizuku_status_not_installed_desc` as its placeholder text — leaving it up would contradict
     * the "checking…" title directly above it. [renderHero] restores its visibility.
     */
    private fun renderDetecting() {
        statusAnimator?.cancel()
        statusAnimator = null
        refs.statusIcon.alpha = 1f
        heroState = null

        refs.progressDetection.visibility = View.VISIBLE

        refs.statusIcon.setImageResource(R.drawable.ic_shield_alert)
        ImageViewCompat.setImageTintList(refs.statusIcon, ColorStateList.valueOf(heroNeutralColor))
        refs.statusIconBg.setBackgroundResource(R.drawable.bg_badge_unavailable)

        refs.heroAppName?.visibility = View.GONE
        refs.statusTitle.setText(R.string.elevated_detecting)
        refs.statusDescription.visibility = View.GONE
        refs.statusBadge.visibility = View.GONE
        refs.enableButton.visibility = View.GONE

        // Neutral, like every other statement this screen makes about a state it has not observed.
        (refs.heroCard as? MaterialCardView)?.strokeColor =
            ColorUtils.setAlphaComponent(heroNeutralColor, HERO_STROKE_ALPHA)

        refs.protectedCheck.visibility = View.GONE
        refs.speedCheck.visibility = View.GONE
        refs.securityCheck.visibility = View.GONE
        refs.serviceInfoCard.visibility = View.GONE
        refs.setupGuideCard.visibility = View.GONE
    }

    /**
     * Which manager the hero describes.
     *
     * Order of preference: whoever is actually connected, then whoever the SDK is routed to, then
     * any installed manager, then the first entry. The last two exist so the panel is never blank —
     * a hero that says nothing is worse than one that names the manager whose absence is the
     * problem.
     */
    private fun heroManagerFor(state: ElevatedAccessUiState): ManagerState =
        state.managers.firstOrNull { it.serviceState == ServiceState.CONNECTED && it.isActiveBackend }
            ?: state.managers.firstOrNull { it.serviceState == ServiceState.CONNECTED }
            ?: state.managers.firstOrNull { it.serviceState == ServiceState.SEARCHING_PAIRING }
            ?: state.managers.firstOrNull {
                it.isActiveBackend && it.serviceState != ServiceState.NOT_INSTALLED
            }
            ?: state.managers.firstOrNull { it.installed }
            ?: state.managers.first()

    private fun renderHero(hero: ManagerState) {
        statusAnimator?.cancel()
        statusAnimator = null
        refs.statusIcon.alpha = 1f

        // Leave the detection state behind: the resolve has landed, so the progress bar goes and the
        // description line comes back (renderDetecting hides it — see its note).
        refs.progressDetection.visibility = View.GONE
        refs.statusDescription.visibility = View.VISIBLE

        val accent = heroAccentFor(hero.serviceState)
        val titleRes: Int
        val badgeRes: Int?
        val descriptionRes: Int
        val showEnable: Boolean
        val enableLabelRes: Int
        val enableIconRes: Int

        val builtInTv = isTv && hero.manager.isBuiltIn
        when (hero.serviceState) {
            ServiceState.CONNECTED -> {
                titleRes = R.string.shizuku_enabled_and_active
                badgeRes = R.string.shizuku_badge_connected
                descriptionRes = R.string.shizuku_status_active_desc
                showEnable = false
                enableLabelRes = R.string.shizuku_btn_enable
                enableIconRes = R.drawable.ic_shield_check
            }

            ServiceState.RUNNING_UNAUTHORIZED -> {
                titleRes = R.string.shizuku_not_authorized
                badgeRes = R.string.shizuku_badge_auth_needed
                descriptionRes = R.string.shizuku_status_unauthorized_desc
                showEnable = true
                enableLabelRes = R.string.shizuku_btn_authorize
                enableIconRes = R.drawable.ic_check_circle
            }

            ServiceState.NOT_PAIRED -> {
                titleRes = if (builtInTv) {
                    R.string.elevated_ufm_tv_state_not_connected
                } else {
                    R.string.elevated_ufm_state_not_paired
                }
                badgeRes = R.string.shizuku_badge_stopped
                descriptionRes = if (builtInTv) {
                    R.string.elevated_ufm_tv_builtin_desc
                } else {
                    R.string.elevated_ufm_builtin_desc
                }
                showEnable = true
                enableLabelRes = if (builtInTv) {
                    R.string.elevated_ufm_tv_btn_connect
                } else {
                    R.string.elevated_ufm_btn_pair
                }
                enableIconRes = R.drawable.ic_shield_protected
            }

            ServiceState.SEARCHING_PAIRING -> {
                titleRes = if (builtInTv) {
                    R.string.elevated_ufm_tv_state_connecting
                } else {
                    R.string.elevated_ufm_state_searching
                }
                badgeRes = R.string.shizuku_badge_auth_needed
                descriptionRes = if (builtInTv) {
                    R.string.elevated_ufm_tv_desc_connecting
                } else {
                    R.string.local_adb_pairing_searching_text
                }
                showEnable = true
                enableLabelRes = if (builtInTv) {
                    R.string.cancel
                } else {
                    R.string.elevated_ufm_btn_cancel_pairing
                }
                enableIconRes = R.drawable.ic_shield_protected
            }

            ServiceState.DISABLED -> {
                titleRes = R.string.elevated_ufm_state_disabled
                badgeRes = R.string.elevated_ufm_badge_disabled
                descriptionRes = if (builtInTv) {
                    R.string.elevated_ufm_tv_desc_disabled
                } else {
                    R.string.elevated_ufm_desc_disabled
                }
                showEnable = true
                enableLabelRes = R.string.elevated_ufm_btn_enable
                enableIconRes = R.drawable.ic_shield_check
            }

            ServiceState.NOT_RUNNING -> {
                titleRes = when {
                    builtInTv -> R.string.elevated_ufm_tv_state_adb_off
                    hero.manager.isBuiltIn -> R.string.elevated_ufm_state_wireless_off
                    else -> R.string.shizuku_service_not_running
                }
                badgeRes = R.string.shizuku_badge_stopped
                descriptionRes = if (builtInTv) {
                    R.string.elevated_ufm_tv_desc_adb_off
                } else {
                    R.string.shizuku_status_stopped_desc
                }
                showEnable = true
                enableLabelRes = if (hero.manager.isBuiltIn) {
                    R.string.elevated_ufm_btn_reconnect
                } else {
                    R.string.shizuku_btn_start_service
                }
                enableIconRes = R.drawable.ic_lightning
            }

            // The manager is missing, or it is installed on a channel UFM cannot observe. Neither
            // is a failure of anything the user can see, so the panel states it and offers no
            // action beyond the per-card download/open the cards already carry.
            ServiceState.NOT_INSTALLED,
            ServiceState.UNKNOWN -> {
                titleRes = if (hero.serviceState == ServiceState.UNKNOWN) {
                    R.string.elevated_state_unknown
                } else {
                    R.string.shizuku_not_installed
                }
                badgeRes = if (hero.serviceState == ServiceState.UNKNOWN) {
                    null
                } else {
                    R.string.shizuku_badge_unavailable
                }
                descriptionRes = R.string.shizuku_status_not_installed_desc
                showEnable = false
                enableLabelRes = R.string.shizuku_btn_enable
                enableIconRes = R.drawable.ic_shield_check
            }
        }

        // Top App Icon: matches the bare ImageView in the manager cards below
        val launcherIcon = hero.launcherIcon
        if (launcherIcon != null) {
            refs.statusIcon.setImageDrawable(launcherIcon)
            ImageViewCompat.setImageTintList(refs.statusIcon, null)
            refs.statusIconBg.background = null
        } else {
            refs.statusIcon.setImageResource(hero.manager.brandIconRes)
            ImageViewCompat.setImageTintList(refs.statusIcon, placeholderTint ?: ColorStateList.valueOf(accent))
            refs.statusIconBg.background = null
        }
        refs.statusIcon.contentDescription = getString(hero.manager.titleRes)

        // Top App Name: prominent app identity
        refs.heroAppName?.setText(
            if (builtInTv) R.string.elevated_ufm_tv_builtin_title else hero.manager.titleRes
        )
        refs.heroAppName?.visibility = View.VISIBLE

        refs.statusTitle.setText(titleRes)
        refs.statusDescription.setText(descriptionRes)

        if (badgeRes != null) {
            refs.statusBadge.setText(badgeRes)
            refs.statusBadge.setBackgroundResource(heroBadgeBackgroundFor(hero.serviceState))
            refs.statusBadge.setTextColor(accent)
            refs.statusBadge.visibility = View.VISIBLE
        } else {
            refs.statusBadge.visibility = View.GONE
        }

        // The stroke is a MaterialCardView affordance. The TV hero is a plain LinearLayout panel
        // that carries its own background, so there is nothing to stroke there — this is the one
        // place the two form factors genuinely differ in what they *can* render.
        (refs.heroCard as? MaterialCardView)?.strokeColor =
            ColorUtils.setAlphaComponent(accent, HERO_STROKE_ALPHA)

        refs.enableButton.visibility = if (showEnable) View.VISIBLE else View.GONE
        if (showEnable) {
            refs.enableButton.setText(enableLabelRes)
            refs.enableButton.setIconResource(enableIconRes)
        }

        val active = hero.serviceState == ServiceState.CONNECTED
        val checkVisibility = if (active) View.VISIBLE else View.GONE
        refs.protectedCheck.visibility = checkVisibility
        refs.speedCheck.visibility = checkVisibility
        refs.securityCheck.visibility = checkVisibility

        // The guide is for getting set up; once it works it is noise.
        refs.setupGuideCard.visibility = if (active) View.GONE else View.VISIBLE
        if (isTv && !active) {
            if (builtInTv) {
                refs.setupStep1?.setText(R.string.elevated_ufm_tv_setup_step_1)
                refs.setupStep2?.setText(R.string.elevated_ufm_tv_setup_step_2)
                refs.setupStep3?.setText(R.string.elevated_ufm_tv_setup_step_3)
            } else {
                refs.setupStep1?.setText(R.string.shizuku_step_1)
                refs.setupStep2?.setText(R.string.shizuku_step_2)
                refs.setupStep3?.setText(R.string.shizuku_step_3)
            }
        }

        if (active) {
            statusAnimator = ObjectAnimator.ofFloat(refs.statusIcon, "alpha", 1f, 0.4f, 1f).apply {
                duration = 1500
                repeatCount = ObjectAnimator.INFINITE
                start()
            }
        }
    }

    private fun heroBadgeBackgroundFor(state: ServiceState): Int = when (state) {
        ServiceState.CONNECTED -> R.drawable.bg_badge_connected
        ServiceState.RUNNING_UNAUTHORIZED,
        ServiceState.SEARCHING_PAIRING -> R.drawable.bg_status_badge_accent
        ServiceState.NOT_RUNNING,
        ServiceState.NOT_PAIRED,
        ServiceState.DISABLED -> R.drawable.bg_badge_inactive
        ServiceState.NOT_INSTALLED,
        ServiceState.UNKNOWN -> R.drawable.bg_badge_unavailable
    }

    /**
     * Only shown while something is actually connected — it names the backend that supplied the
     * live binder, which is meaningless when there is none.
     *
     * The value is the manager's own name rather than a "<name> Service" literal. The row's label is
     * already "Service Provider", so the name alone reads correctly, and a composed literal would
     * have to be assembled from an untranslatable English suffix.
     */
    private fun renderServiceInfo(hero: ManagerState) {
        if (hero.serviceState != ServiceState.CONNECTED) {
            refs.serviceInfoCard.visibility = View.GONE
            return
        }
        refs.serviceInfoCard.visibility = View.VISIBLE
        val builtInTv = isTv && hero.manager.isBuiltIn
        refs.serviceProviderValue.setText(
            if (builtInTv) R.string.elevated_ufm_tv_builtin_title else hero.manager.titleRes
        )
        refs.servicePermissionValue.setText(
            when {
                builtInTv -> R.string.elevated_ufm_tv_state_connected
                hero.manager.isBuiltIn -> R.string.elevated_ufm_state_connected
                else -> R.string.shizuku_permission_granted_api
            }
        )
        refs.servicePermissionValue.setTextColor(ColorblindPalette.shizukuOk(this))
    }

    private fun heroAccentFor(state: ServiceState): Int = when (state) {
        ServiceState.CONNECTED -> ColorblindPalette.shizukuOk(this)
        ServiceState.RUNNING_UNAUTHORIZED,
        ServiceState.SEARCHING_PAIRING -> ColorblindPalette.focusAccent(this)
        ServiceState.NOT_RUNNING -> ColorblindPalette.statusWarning(this)
        ServiceState.NOT_INSTALLED -> ColorblindPalette.shizukuError(this)
        // Neutral on purpose: UFM cannot observe this manager, so colouring the statement would
        // assert something it does not know. Same rule as ElevatedAccessRenderer.bindStateLine.
        ServiceState.UNKNOWN,
        ServiceState.NOT_PAIRED,
        ServiceState.DISABLED -> heroNeutralColor
    }

    // ── Actions ─────────────────────────────────────────────────────────────

    private fun onManagerAction(manager: ElevatedManager, state: ServiceState) {
        if (manager.isBuiltIn) {
            when (state) {
                ServiceState.NOT_PAIRED -> startLocalAdbPairing()
                ServiceState.SEARCHING_PAIRING -> {
                    if (isTv) {
                        cancelTvDirectLocalAdb()
                    } else {
                        za.kilowatch.ultimatefilemanager.network.LocalAdbPairingService.cancel(this)
                        refresh()
                    }
                }
                ServiceState.NOT_RUNNING -> reconnectLocalAdb()
                ServiceState.CONNECTED -> onToggleAppAccess(manager, false)
                ServiceState.DISABLED -> enableAppAccess(manager)
                else -> Unit
            }
            return
        }

        when (state) {
            // FR-15: confirm, then trigger that manager's permission request.
            ServiceState.RUNNING_UNAUTHORIZED -> showAuthDialog()

            // FR-16/17/18: the start chain.
            ServiceState.NOT_RUNNING -> startManagerService(manager)

            // The renderer offers no action in these states, so there is nothing to do.
            ServiceState.CONNECTED,
            ServiceState.DISABLED,
            ServiceState.UNKNOWN,
            ServiceState.NOT_INSTALLED,
            ServiceState.NOT_PAIRED,
            ServiceState.SEARCHING_PAIRING -> Unit
        }
    }

    private fun startLocalAdbPairing() {
        if (isTv) {
            ensureLocalNetworkPermission { startTvDirectLocalAdb() }
            return
        }
        if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.TIRAMISU &&
            androidx.core.content.ContextCompat.checkSelfPermission(
                this,
                android.Manifest.permission.POST_NOTIFICATIONS
            ) != android.content.pm.PackageManager.PERMISSION_GRANTED
        ) {
            notificationPermissionLauncher.launch(android.Manifest.permission.POST_NOTIFICATIONS)
            return
        }
        ensureLocalNetworkPermission { launchMobileWirelessPairing() }
    }

    private fun startTvDirectLocalAdb() {
        if (tvConnectJob?.isActive == true) return
        ElevatedAccessPreferenceManager.setLocalAdbEnabled(this, true)
        tvConnectJob = lifecycleScope.launch {
            try {
                val ok = za.kilowatch.ultimatefilemanager.network.LocalElevatedAdbManager
                    .connectTvDirect(applicationContext)
                Toast.makeText(
                    this@ElevatedAccessActivity,
                    if (ok) R.string.elevated_ufm_tv_connected_toast else R.string.elevated_ufm_tv_connect_failed_toast,
                    if (ok) Toast.LENGTH_SHORT else Toast.LENGTH_LONG
                ).show()
            } catch (ce: kotlinx.coroutines.CancellationException) {
                throw ce
            } catch (e: Throwable) {
                Log.w("ElevatedAccess", "TV direct local ADB connect failed: ${e.message}")
                Toast.makeText(
                    this@ElevatedAccessActivity,
                    R.string.elevated_ufm_tv_connect_failed_toast,
                    Toast.LENGTH_LONG
                ).show()
            } finally {
                tvConnectJob = null
                refresh()
            }
        }
    }

    private fun cancelTvDirectLocalAdb() {
        tvConnectJob?.cancel()
        tvConnectJob = null
        za.kilowatch.ultimatefilemanager.network.LocalElevatedAdbManager.setPairingActive(this, false)
        refresh()
    }

    private fun launchMobileWirelessPairing() {
        // Start foreground service while UFM is in the foreground (Android 14+ FGS requirement)
        za.kilowatch.ultimatefilemanager.network.LocalAdbPairingService.start(this)
        Toast.makeText(this, R.string.elevated_ufm_dev_options_hint, Toast.LENGTH_LONG).show()
        openDeveloperOptions()
    }

    private fun openDeveloperOptions() {
        try {
            startActivity(Intent(android.provider.Settings.ACTION_APPLICATION_DEVELOPMENT_SETTINGS))
        } catch (_: Exception) {
            try {
                startActivity(Intent(android.provider.Settings.ACTION_SETTINGS))
            } catch (_: Exception) {
            }
        }
    }

    private fun reconnectLocalAdb() {
        if (isTv) {
            ensureLocalNetworkPermission { startTvDirectLocalAdb() }
            return
        }
        ensureLocalNetworkPermission {
            if (mobileReconnectJob?.isActive == true) return@ensureLocalNetworkPermission
            ElevatedAccessPreferenceManager.setLocalAdbEnabled(this, true)
            mobileReconnectJob = lifecycleScope.launch {
                try {
                    val ok = withContext(Dispatchers.IO) {
                        za.kilowatch.ultimatefilemanager.network.LocalElevatedAdbManager.ensureConnected(applicationContext)
                    }
                    Toast.makeText(
                        this@ElevatedAccessActivity,
                        if (ok) R.string.elevated_ufm_reconnected_toast else R.string.elevated_ufm_reconnect_failed_toast,
                        Toast.LENGTH_SHORT
                    ).show()
                    refresh()
                } finally {
                    mobileReconnectJob = null
                }
            }
        }
    }

    private fun onManagerDownload(manager: ElevatedManager) {
        if (manager.isBuiltIn) {
            disconnectDialog?.dismiss()
            disconnectDialog = za.kilowatch.ultimatefilemanager.ui.UfmDialogHelper.showConfirmation(
                context = this,
                title = getString(R.string.elevated_ufm_forget_confirm_title),
                message = getString(R.string.elevated_ufm_forget_confirm_desc),
                iconRes = R.drawable.ic_warning,
                positiveText = getString(R.string.elevated_ufm_forget_btn),
                negativeText = getString(R.string.cancel),
                onPositive = {
                    za.kilowatch.ultimatefilemanager.network.LocalElevatedAdbManager.forgetPairing(this)
                    ElevatedAccessPreferenceManager.setLocalAdbEnabled(this, true)
                    Toast.makeText(this, R.string.elevated_ufm_unpaired_toast, Toast.LENGTH_SHORT).show()
                    refresh()
                },
                onNegative = {}
            )
            return
        }
        ElevatedAppDownloadManager.startDownloadFlow(this, manager.toDownloadableApp())
    }

    private fun onManagerOpen(manager: ElevatedManager) {
        if (manager.isBuiltIn) {
            openDeveloperOptions()
            return
        }
        openManagerApp(manager)
    }

    private fun openManagerApp(manager: ElevatedManager) {
        val launchIntent = packageManager.getLaunchIntentForPackage(manager.packageName)
            ?: packageManager.getLeanbackLaunchIntentForPackage(manager.packageName)
        if (launchIntent != null) {
            startActivity(launchIntent)
        } else {
            Toast.makeText(this, R.string.shizuku_manager_open_error, Toast.LENGTH_SHORT).show()
        }
    }

    /**
     * FR-15. The dialog is the confirmation step; the request itself goes through
     * `ShizukuShellWrapper`, which re-attaches once if the client has detached rather than throwing.
     */
    private fun showAuthDialog() {
        val dialogView = layoutInflater.inflate(
            if (isTv) R.layout.dialog_shizuku_auth_tv else R.layout.dialog_shizuku_auth,
            null
        )
        val dialog = MaterialAlertDialogBuilder(this, R.style.UFM_Dialog)
            .setView(dialogView)
            .setCancelable(true)
            .create()

        dialogView.findViewById<View>(R.id.btnAuthorize).setOnClickListener {
            dialog.dismiss()
            lifecycleScope.launch {
                try {
                    val state = ShizukuShellWrapper.requestPermission()
                    if (state is PermissionState.Granted) {
                        refresh()
                    } else if (state is PermissionState.Denied && state.permanentlyDenied) {
                        Toast.makeText(this@ElevatedAccessActivity, R.string.shizuku_start_failed, Toast.LENGTH_SHORT).show()
                    } else {
                        refresh()
                    }
                } catch (e: Throwable) {
                    Log.w("ElevatedAccess", "Authorize request failed: ${e.message}")
                    refresh()
                }
            }
        }
        dialogView.findViewById<View>(R.id.btnCancel).setOnClickListener { dialog.dismiss() }

        dialog.show()
        dialog.window?.setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
    }

    /**
     * FR-16 — the start chain, in the specified order, with a bounded wait after each attempt.
     *
     * The order is not arbitrary. A start broadcast asks the manager to bring its daemon up; if that
     * is ignored, the binder-request broadcast asks it to hand over a binder it may already hold; and
     * if neither produces a binder, the only remaining move is to put the manager's own UI in front
     * of the user, because from outside the app there is nothing else left to try.
     *
     * Porter's start broadcast is deliberately **absent** from step one. It is gated by an auth token
     * in Porter's private preferences that no other app can read (spec CR-02), and its receiver class
     * name is not part of the published SDK — sending a guessed component name would be a no-op that
     * reads like a real attempt. Porter therefore enters the chain at step two, where its documented
     * broadcast action does exist.
     *
     * The whole chain is bounded: [BINDER_WAIT_STEPS] × [BINDER_WAIT_INTERVAL_MS] per attempt, on the
     * main dispatcher but suspending, so the UI never blocks and the screen never hangs (E-01).
     * Nothing here reports success — [refresh] re-reads the system afterwards, so the screen can only
     * show "connected" if a live binder actually appeared (FR-18).
     */
    private fun startManagerService(manager: ElevatedManager) {
        if (startingManager != null) return
        startingManager = manager
        showStartingDialog()

        lifecycleScope.launch {
            try {
                sendStartBroadcast(manager)
                var started = awaitBinder()

                if (!started) {
                    sendBinderRequestBroadcast(manager)
                    started = awaitBinder()
                }

                startingDialog?.dismiss()
                startingDialog = null
                startingManager = null

                if (!started) {
                    // Step three: hand the user the one thing that can still change the outcome.
                    Toast.makeText(
                        this@ElevatedAccessActivity,
                        R.string.shizuku_start_failed,
                        Toast.LENGTH_LONG
                    ).show()
                    openManagerApp(manager)
                }

                refresh()
            } catch (e: Throwable) {
                Log.w("ElevatedAccess", "startManagerService failed: ${e.message}")
                startingDialog?.dismiss()
                startingDialog = null
                startingManager = null
                refresh()
            }
        }
    }

    private fun showStartingDialog() {
        val dialogView = layoutInflater.inflate(R.layout.dialog_shizuku_starting, null)
        startingDialog = MaterialAlertDialogBuilder(this, R.style.UFM_Dialog)
            .setView(dialogView)
            .setCancelable(false)
            .create()
            .also { dialog ->
                dialog.show()
                dialog.window?.setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
            }
    }

    /**
     * Step one of FR-16 — ask the manager to start its daemon.
     *
     * Null for Porter, and null means "skip", not "try a guess": see [startManagerService].
     */
    private fun sendStartBroadcast(manager: ElevatedManager) {
        // Action to the receiver that handles it. Every one of these receivers is `exported`, which
        // is why an explicit component is enough and no permission is needed to address it.
        val (action, receiverClass) = when (manager) {
            ElevatedManager.UFM_BUILTIN,
            ElevatedManager.PORTER -> return
            ElevatedManager.SHIZUKU ->
                "moe.shizuku.privileged.api.START" to
                    "${manager.packageName}.receiver.ManualStartReceiver"

            ElevatedManager.SHEVERY ->
                "com.hamondev.shevery.START" to
                    "${manager.packageName}.receiver.ManualStartReceiver"
        }

        try {
            sendBroadcast(
                Intent(action).setComponent(ComponentName(manager.packageName, receiverClass))
            )
        } catch (e: Exception) {
            // A manager that has no such receiver simply does not answer. That is the case the
            // bounded wait is for, not an error worth surfacing.
            e.printStackTrace()
        }
    }

    /**
     * Step two of FR-16 — ask the manager to hand over a binder it may already hold.
     *
     * Both actions are the ones the managers' own SDKs broadcast to request a binder from a process
     * that cannot reach their provider directly: `ShizukuProvider.requestBinderForNonProviderProcess`
     * sends `moe.shizuku.api.action.BINDER_RECEIVED` to the Shizuku package, and Porter's
     * `PorterApiProvider` sends the same shape of intent under `eu.darken.porter.sdk.action.*`.
     *
     * The literals are intentional. They are constants published by libraries that are not a
     * compile-time dependency of this class, and writing them out keeps that visible at the point of
     * use rather than hiding it in an import that would not exist.
     */
    private fun sendBinderRequestBroadcast(manager: ElevatedManager) {
        if (manager == ElevatedManager.PORTER) {
            try {
                PorterApiProvider.requestBinderForNonProviderProcess(this)
            } catch (e: Throwable) {
                Log.w("ElevatedAccess", "requestBinderForNonProviderProcess failed: ${e.message}")
            }
        }
        val action = when (manager) {
            ElevatedManager.UFM_BUILTIN -> return
            ElevatedManager.PORTER -> "eu.darken.porter.sdk.action.BINDER_RECEIVED"
            ElevatedManager.SHIZUKU,
            ElevatedManager.SHEVERY -> "moe.shizuku.api.action.BINDER_RECEIVED"
        }
        try {
            sendBroadcast(Intent(action).setPackage(manager.packageName))
        } catch (e: Exception) {
            e.printStackTrace()
        }
    }

    /** FR-17 — a bounded wait for a binder, suspending rather than blocking. */
    private suspend fun awaitBinder(): Boolean {
        repeat(BINDER_WAIT_STEPS) {
            delay(BINDER_WAIT_INTERVAL_MS)
            if (probe.isServiceBound()) return true
        }
        return false
    }

    private fun ElevatedManager.toDownloadableApp(): ElevatedAppDownloadManager.ElevatedApp =
        when (this) {
            ElevatedManager.UFM_BUILTIN,
            ElevatedManager.PORTER -> ElevatedAppDownloadManager.ElevatedApp.PORTER
            ElevatedManager.SHIZUKU -> ElevatedAppDownloadManager.ElevatedApp.SHIZUKU
            ElevatedManager.SHEVERY -> ElevatedAppDownloadManager.ElevatedApp.SHEVERY
        }

    // ── Per-Application Allow App Access Toggle ───────────────────────────────

    private fun onToggleAppAccess(manager: ElevatedManager, enable: Boolean) {
        val managerTitle = getString(manager.titleRes)
        if (!enable) {
            // Confirm with user before disconnecting elevated access
            disconnectDialog?.dismiss()
            disconnectDialog = za.kilowatch.ultimatefilemanager.ui.UfmDialogHelper.showConfirmation(
                context = this,
                title = getString(R.string.elevated_disconnect_confirm_title),
                message = getString(R.string.elevated_disconnect_confirm_desc, managerTitle),
                iconRes = R.drawable.ic_warning,
                positiveText = getString(R.string.elevated_btn_disconnect),
                negativeText = getString(R.string.cancel),
                onPositive = { disconnectAppAccess(manager) },
                onNegative = { refresh() }
            )?.apply {
                setOnCancelListener { refresh() }
            }
        } else {
            enableAppAccess(manager)
        }
    }

    private fun disconnectAppAccess(manager: ElevatedManager) {
        val managerTitle = getString(manager.titleRes)
        lifecycleScope.launch {
            try {
                if (manager.isBuiltIn) {
                    // Disable in UFM preferences without forgetting pairing or tearing down the
                    // background daemon, so re-enabling later is instant and needs no re-pairing.
                    ElevatedAccessPreferenceManager.setLocalAdbEnabled(this@ElevatedAccessActivity, false)
                } else {
                    ElevatedAccessPreferenceManager.setManagerEnabled(this@ElevatedAccessActivity, manager, false)
                }
                refresh()
                Toast.makeText(
                    this@ElevatedAccessActivity,
                    getString(R.string.shizuku_app_access_revoked, managerTitle),
                    Toast.LENGTH_SHORT
                ).show()
            } catch (e: Throwable) {
                Log.w("ElevatedAccess", "disconnectAppAccess failed: ${e.message}")
            }
        }
    }

    private fun enableAppAccess(manager: ElevatedManager) {
        val managerTitle = getString(manager.titleRes)
        lifecycleScope.launch {
            try {
                if (manager.isBuiltIn) {
                    ElevatedAccessPreferenceManager.setLocalAdbEnabled(this@ElevatedAccessActivity, true)
                    withContext(Dispatchers.IO) {
                        za.kilowatch.ultimatefilemanager.network.LocalElevatedAdbManager.ensureConnected(applicationContext)
                    }
                    refresh()
                    return@launch
                }
                ElevatedAccessPreferenceManager.setManagerEnabled(this@ElevatedAccessActivity, manager, true)

                // If root is authorized, grant permission via su shell
                if (RootShellWrapper.isAuthorized(this@ElevatedAccessActivity)) {
                    withContext(Dispatchers.IO) {
                        try {
                            RootShellWrapper.runCommand("pm grant $packageName ${manager.permission}")
                        } catch (e: Throwable) {
                            Log.w("ElevatedAccess", "Root pm grant error: ${e.message}")
                        }
                    }
                }

                val isAuth = withContext(Dispatchers.IO) { probe.isAuthorized() }
                if (!isAuth) {
                    val state = ShizukuShellWrapper.requestPermission()
                    if (state !is PermissionState.Granted) {
                        openManagerApp(manager)
                    }
                } else {
                    Toast.makeText(
                        this@ElevatedAccessActivity,
                        getString(R.string.shizuku_app_access_granted_toast, managerTitle),
                        Toast.LENGTH_SHORT
                    ).show()
                }
                refresh()
            } catch (e: Throwable) {
                Log.w("ElevatedAccess", "enableAppAccess failed: ${e.message}")
                refresh()
            }
        }
    }

    private companion object {
        /** How many times [awaitBinder] re-checks before giving up on one attempt. */
        const val BINDER_WAIT_STEPS = 10

        /** Gap between those checks. 10 × 200 ms ≈ 2 s per attempt, ~4 s for the whole chain. */
        const val BINDER_WAIT_INTERVAL_MS = 200L

        /** 25 % — the alpha the hero card's stroke carried before this screen had a palette. */
        const val HERO_STROKE_ALPHA = 0x40
    }
}
