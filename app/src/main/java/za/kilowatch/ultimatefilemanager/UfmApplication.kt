package za.kilowatch.ultimatefilemanager

import android.app.Application
import android.content.ComponentCallbacks2
import android.os.Build
import android.util.Log
import coil3.ImageLoader
import coil3.PlatformContext
import coil3.SingletonImageLoader
import coil3.gif.AnimatedImageDecoder
import coil3.gif.GifDecoder
import coil3.svg.SvgDecoder
import com.google.android.material.color.DynamicColors
import com.google.android.material.color.DynamicColorsOptions
import za.kilowatch.ultimatefilemanager.settings.ColorblindPrefs
import za.kilowatch.ultimatefilemanager.settings.MaterialYouPrefs
import za.kilowatch.ultimatefilemanager.util.DeviceUtils
import za.kilowatch.ultimatefilemanager.network.AdbManager
import za.kilowatch.ultimatefilemanager.network.DlnaDiscovery
import za.kilowatch.ultimatefilemanager.network.NetworkHttpProxyServer
import za.kilowatch.ultimatefilemanager.viewer.AnimatedPngDecoder
import za.kilowatch.ultimatefilemanager.viewer.AvifDecoder
import za.kilowatch.ultimatefilemanager.viewer.JxlDecoder



import za.kilowatch.ultimatefilemanager.network.PairingServer
import za.kilowatch.ultimatefilemanager.network.SmbSessionPool
import za.kilowatch.ultimatefilemanager.indexing.IndexingRepository
import za.kilowatch.ultimatefilemanager.support.CrashReportManager
import za.kilowatch.ultimatefilemanager.util.GoRoLog
import java.security.Security
import org.bouncycastle.jce.provider.BouncyCastleProvider
import org.apache.sshd.common.util.io.PathUtils
import kotlin.io.path.toPath

/**
 * Global application class for Ultimate File Manager.
 * Ensures long-running services like PairingServer and file indexing system stay alive
 * as long as the application process is running, allowing symmetrical
 * file sharing between paired phones and TVs, plus high-performance file searching.
 */
class UfmApplication : Application(), SingletonImageLoader.Factory {
    companion object {
        lateinit var instance: UfmApplication
            private set

        lateinit var indexingRepository: IndexingRepository
            private set

        fun isIndexingRepositoryInitialized(): Boolean = ::indexingRepository.isInitialized

        /**
         * Process-lifetime coroutine scope for work that must outlive any single
         * Activity — e.g. file transfers running under [za.kilowatch.ultimatefilemanager.util.TransferManager].
         * Backed by SupervisorJob so an uncaught failure in one child never cancels siblings,
         * and by Dispatchers.IO for blocking socket/stream I/O.
         */
        lateinit var applicationScope: kotlinx.coroutines.CoroutineScope
            private set

        private const val VIEWER_CLOSE_TIMEOUT_MS = 2_000L
        private const val VIEWER_CLOSE_POLL_MS = 50L

        /**
         * Activities that hold content open and must therefore be closed before a volume is
         * unmounted. Listed explicitly because the viewers share no common base class — each
         * extends `AppCompatActivity` directly, so there is no type to test against.
         *
         * Keep in sync with `viewer/FileViewerRouter`, which is the single place that decides
         * what opens as a viewer. `ViewerActivitiesRegistrationTest` enforces the pairing in
         * both directions against this package's `AndroidManifest.xml` entries, because a
         * missing name here is a false negative — and one false negative is enough for `vold`
         * to SIGINT the process.
         *
         * `MediaPlayerActivity` is absent because it was unreachable and has been deleted
         * (T022). `TwinWindowPlayerFragment` is absent because it is a fragment inside
         * `TwinWindowActivity`, which must survive an eject — its player is released by that
         * fragment's own teardown (T010).
         *
         * `ui/PackageInstallerActivity` is also reachable from the router (for `.apk`) and does
         * open a descriptor on its source file, but it is deliberately *not* listed: it is not a
         * viewer, it copies its source to a temp file and is gone in seconds, and force-finishing
         * it would abort an install the user did not ask to abort. The release therefore does not
         * touch it at all — stage 4 reports any descriptor it still holds, and the FR-09 warning
         * lets the user decide, rather than cancelling an install on their behalf.
         *
         * `internal` rather than `private` so the test can read it; the set is not API.
         */
        internal val VIEWER_ACTIVITIES: Set<Class<*>> = setOf(
            za.kilowatch.ultimatefilemanager.viewer.ImageViewerActivity::class.java,
            za.kilowatch.ultimatefilemanager.viewer.PdfViewerActivity::class.java,
            za.kilowatch.ultimatefilemanager.viewer.UFMPlayerActivity::class.java,
            za.kilowatch.ultimatefilemanager.viewer.SlideShowActivity::class.java,
            za.kilowatch.ultimatefilemanager.viewer.TextViewerActivity::class.java,
            za.kilowatch.ultimatefilemanager.viewer.EpubViewerActivity::class.java,
            za.kilowatch.ultimatefilemanager.viewer.ZipViewerActivity::class.java,
            za.kilowatch.ultimatefilemanager.viewer.SevenZipViewerActivity::class.java,
            za.kilowatch.ultimatefilemanager.viewer.SpreadsheetViewerActivity::class.java,
            za.kilowatch.ultimatefilemanager.viewer.ExifToolsActivity::class.java,
            za.kilowatch.ultimatefilemanager.viewer.GifCreatorActivity::class.java,
            za.kilowatch.ultimatefilemanager.viewer.ImageCompressActivity::class.java,
            za.kilowatch.ultimatefilemanager.viewer.MusicTaggerActivity::class.java,
            za.kilowatch.ultimatefilemanager.viewer.PresentationViewerActivity::class.java
        )

        private const val MAX_SAFE_SAVED_STATE_BYTES = 350_000 // 350 KB safe Binder threshold
        private const val MAX_SAFE_SINGLE_VIEW_BYTES = 50_000 // 50 KB max per individual view

        /**
         * Inspects and sanitizes an Activity's saved instance state Bundle to prevent
         * TransactionTooLargeException crashes during Activity stop and backgrounding
         * (e.g. `ActivityClient.activityStopped` / `PendingTransactionActions$StopInfo.run`).
         */
        fun sanitizeSavedInstanceState(activity: android.app.Activity, outState: android.os.Bundle) {
            val parcel = android.os.Parcel.obtain()
            val totalSize = try {
                parcel.writeBundle(outState)
                parcel.dataSize()
            } catch (t: Throwable) {
                android.util.Log.w("UfmApplication", "Failed to measure outState bundle size: ${t.message}")
                return
            } finally {
                parcel.recycle()
            }

            if (totalSize <= MAX_SAFE_SAVED_STATE_BYTES) return

            android.util.Log.w("UfmApplication", "Activity ${activity.javaClass.simpleName} saved state exceeds safe threshold ($totalSize bytes > $MAX_SAFE_SAVED_STATE_BYTES bytes), sanitizing...")

            // 1. Inspect and prune oversized items from android:viewHierarchyState -> android:views
            val vhBundle = outState.getBundle("android:viewHierarchyState")
            if (vhBundle != null) {
                val views = vhBundle.getSparseParcelableArray<android.os.Parcelable>("android:views")
                if (views != null && views.size() > 0) {
                    val viewParcel = android.os.Parcel.obtain()
                    try {
                        for (i in views.size() - 1 downTo 0) {
                            viewParcel.setDataPosition(0)
                            viewParcel.setDataSize(0)
                            val item = views.valueAt(i)
                            try {
                                item.writeToParcel(viewParcel, 0)
                                val itemSize = viewParcel.dataSize()
                                if (itemSize > MAX_SAFE_SINGLE_VIEW_BYTES) {
                                    val viewIdHex = "0x" + Integer.toHexString(views.keyAt(i))
                                    android.util.Log.w("UfmApplication", "Pruned oversized view hierarchy state: viewId=$viewIdHex size=$itemSize bytes in ${activity.javaClass.simpleName}")
                                    views.removeAt(i)
                                }
                            } catch (e: Throwable) {
                                android.util.Log.w("UfmApplication", "Failed to serialize view state at index $i, removing: ${e.message}")
                                views.removeAt(i)
                            }
                        }
                    } finally {
                        viewParcel.recycle()
                    }
                }
            }

            // 2. Re-measure to check if still over threshold
            val checkParcel = android.os.Parcel.obtain()
            val remainingSize = try {
                checkParcel.writeBundle(outState)
                checkParcel.dataSize()
            } catch (t: Throwable) {
                totalSize
            } finally {
                checkParcel.recycle()
            }

            if (remainingSize > MAX_SAFE_SAVED_STATE_BYTES) {
                android.util.Log.w("UfmApplication", "Activity ${activity.javaClass.simpleName} saved state remains over threshold after view pruning ($remainingSize bytes), clearing viewHierarchyState")
                outState.remove("android:viewHierarchyState")
            }
        }
    }

    private fun registerStorageMountReceiverForIndex() {
        try {
            val filter = android.content.IntentFilter().apply {
                addAction(android.content.Intent.ACTION_MEDIA_MOUNTED)
                addAction(android.content.Intent.ACTION_MEDIA_UNMOUNTED)
                addAction(android.content.Intent.ACTION_MEDIA_EJECT)
                addAction(android.content.Intent.ACTION_MEDIA_REMOVED)
                addDataScheme("file")
            }
            val receiver = object : android.content.BroadcastReceiver() {
                override fun onReceive(ctx: android.content.Context?, intent: android.content.Intent?) {
                    val action = intent?.action ?: return
                    val path = intent.data?.path
                    if (!isIndexingRepositoryInitialized()) return
                    when (action) {
                        android.content.Intent.ACTION_MEDIA_UNMOUNTED,
                        android.content.Intent.ACTION_MEDIA_EJECT,
                        android.content.Intent.ACTION_MEDIA_REMOVED -> {
                            if (!path.isNullOrBlank()) {
                                indexingRepository.onVolumeUnmounted(path)
                            }
                        }
                        android.content.Intent.ACTION_MEDIA_MOUNTED -> {
                            indexingRepository.onVolumeMounted(path)
                        }
                    }
                }
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                registerReceiver(receiver, filter, RECEIVER_EXPORTED)
            } else {
                registerReceiver(receiver, filter)
            }
        } catch (e: Exception) {
            Log.w(TAG, "Failed to register storage mount receiver for indexing: ${e.message}")
        }
    }

    private val TAG = "UfmApplication"
    @Volatile
    private var pairingServer: PairingServer? = null
    private val pairingServerLock = Any()

    // ── Coil global ImageLoader ───────────────────────────────────────────────────
    // Providing the singleton here ensures every imgIcon.load() call (e.g. in
    // FileAdapter, SafPickerActivity) automatically gets AVIF, animated PNG, SVG
    // and GIF support — not just the image viewer / slideshow activities.
    override fun newImageLoader(context: PlatformContext): ImageLoader {
        return ImageLoader.Builder(context)
            .components {
                if (Build.VERSION.SDK_INT >= 28) {
                    add(AnimatedImageDecoder.Factory())
                } else {
                    add(GifDecoder.Factory())
                }
                add(AnimatedPngDecoder.Factory())
                add(AvifDecoder.Factory())
                add(JxlDecoder.Factory())
                add(za.kilowatch.ultimatefilemanager.viewer.DngDecoder.Factory())
                add(SvgDecoder.Factory())
                add(za.kilowatch.ultimatefilemanager.viewer.SvgzDecoder.Factory())
            }
            .build()
    }

    // Live activities, tracked so a global theme/colour preference change
    // (e.g. toggling Material You) can recreate the WHOLE app — dynamic colors are
    // applied per-activity at creation time, so every activity must re-create to
    // pick up the new palette, not just the current screen.
    private val aliveActivities = java.util.concurrent.CopyOnWriteArraySet<android.app.Activity>()
    private var startedActivityCount = 0

    override fun onCreate() {
        // ── Security provider setup ───────────────────────────────────────────────────
        // Must happen BEFORE super.onCreate() so that:
        //  (a) The Android system BC shim is gone before any SDK initialises.
        //  (b) Our full BouncyCastle provider is registered before Firebase's networking
        //      threads start — eliminating the race that causes the NPE in
        //      OpenSSLSocketFactoryImpl.createSocket() (seen when the provider list is
        //      in a transient state during an active TLS handshake on a Firebase
        //      ThreadPoolExecutor worker).
        //
        // FirebaseInitProvider is removed from the manifest (tools:node="remove") so
        // Firebase does NOT auto-start inside super.onCreate(). Analytics.init() below
        // initialises Firebase on a dedicated background thread, after the provider list
        // is stable, so no Firebase work ever runs on the main thread.
        try { Security.removeProvider("BC") } catch (_: Exception) {}
        try { Security.addProvider(BouncyCastleProvider()) } catch (_: Exception) {}

        // Install crash handler BEFORE super.onCreate() so any exception thrown
        // during Activity/ContentProvider init is captured.
        CrashReportManager.install(this)

        super.onCreate()

        // Pre-warm the locale, font-size & colorblind SharedPreferences caches BEFORE
        // the ANR watchdog is installed (CrashReportManager.installAnrWatchdog below)
        // and before the first Activity cold-starts. Every Activity overrides
        // attachBaseContext() to wrap the base context via LocaleHelper.wrap() ->
        // FontSizeHelper.applyTo() -> getSavedSize() / LocaleHelper.applyTo() ->
        // getSavedLocale(), which synchronously reads the "ufm_prefs" file. On a
        // cold start the first Activity's attachBaseContext is the first touch of
        // that file: getSharedPreferences() spawns the background
        // SharedPreferencesImpl-load thread and the getInt()/getString() blocks the
        // main thread in SharedPreferencesImpl.awaitLoadedLocked() until the file
        // finishes loading from disk. On a slow TV (SDMC DV 8535 4K, SDK 31, app
        // 1.8.7-GOOGLE) that load exceeded the 5 s threshold and produced a genuine
        // ANR report (LanguageWelcomeActivity.attachBaseContext ->
        // SharedPreferencesImpl.getInt -> awaitLoadedLocked). Reading the values
        // here — before the watchdog arms and before any Activity attaches — loads
        // the file once and populates the in-memory caches, so every later
        // attachBaseContext is a pure cache read with no disk I/O on the main thread.
        // ColorblindPrefs is warmed here for the same reason, one step later in the
        // lifecycle: ThemeHelper.applyTheme() reads both colorblind values from the
        // same "ufm_prefs" file, and every Activity calls it in onCreate() BEFORE
        // super.onCreate(). That is a synchronous main-thread read on the critical
        // cold-start path — exactly the shape of the ANR documented above. Reading
        // them here means applyTheme() is a cache read even on the very first launch
        // after install or after a settings restore.
        try {
            za.kilowatch.ultimatefilemanager.settings.FontSizeHelper.getSavedSize(this)
            za.kilowatch.ultimatefilemanager.settings.LocaleHelper.getSavedLocale(this)
            za.kilowatch.ultimatefilemanager.settings.ColorblindPrefs.getType(this)
            za.kilowatch.ultimatefilemanager.settings.ColorblindPrefs.getStrength(this)
            za.kilowatch.ultimatefilemanager.settings.UiStylePrefs.getSavedStyle(this)
            za.kilowatch.ultimatefilemanager.settings.LongPressDurationManager.init(this)
            za.kilowatch.ultimatefilemanager.onboarding.PolicyAcceptanceManager.init(this)
            za.kilowatch.ultimatefilemanager.billing.AutoBackupPrefs.init(this)
        } catch (e: Exception) {
            Log.e(TAG, "Failed to pre-warm locale/font/long-press/acceptance/autobackup prefs", e)
        }

        // Initialise Firebase Analytics asynchronously on a background thread (see the
        // google-flavor Analytics object). FirebaseInitProvider was removed from the
        // manifest to prevent it from firing during super.onCreate() before the security
        // provider setup above ran.
        za.kilowatch.ultimatefilemanager.util.Analytics.init(this)
        instance = this
        applicationScope = kotlinx.coroutines.CoroutineScope(
            kotlinx.coroutines.SupervisorJob() + kotlinx.coroutines.Dispatchers.IO
        )
        za.kilowatch.ultimatefilemanager.archive.ArchivePreviewCache.registerBackgroundCleanup()
        za.kilowatch.ultimatefilemanager.tasks.BackgroundTaskRegistry.attachDownloadBridge(this)
        try {
            androidx.lifecycle.ProcessLifecycleOwner.get().lifecycle.addObserver(
                object : androidx.lifecycle.DefaultLifecycleObserver {
                    override fun onStart(owner: androidx.lifecycle.LifecycleOwner) {
                        za.kilowatch.ultimatefilemanager.tasks.BackgroundTaskRegistry.isAppInForeground = true
                    }
                    override fun onStop(owner: androidx.lifecycle.LifecycleOwner) {
                        za.kilowatch.ultimatefilemanager.tasks.BackgroundTaskRegistry.isAppInForeground = false
                    }
                }
            )
        } catch (_: Exception) {}
        Log.d(TAG, "Starting global UfmApplication...")

        // Initialize managers that are required immediately on startup (avoid race conditions)
        try {
            za.kilowatch.ultimatefilemanager.settings.HiddenFilesManager.init(this)
        } catch (e: Exception) {
            Log.e(TAG, "Failed to initialize hidden files manager", e)
        }
        try {
            za.kilowatch.ultimatefilemanager.recycle.RecycleBinManager.init(this)
        } catch (e: Exception) {
            Log.e(TAG, "Failed to initialize recycle bin manager", e)
        }
        try {
            za.kilowatch.ultimatefilemanager.security.AppSecurityManager.getInstance(this)
            androidx.lifecycle.ProcessLifecycleOwner.get().lifecycle.addObserver(object : androidx.lifecycle.DefaultLifecycleObserver {
                override fun onStop(owner: androidx.lifecycle.LifecycleOwner) {
                    za.kilowatch.ultimatefilemanager.security.AppSecurityManager.getInstance(this@UfmApplication).onAppEnteredBackground()
                }
            })
        } catch (e: Exception) {
            Log.e(TAG, "Failed to initialize AppSecurityManager or its lifecycle observer", e)
        }

        // Apply Material You Dynamic Colors — adapts the app's color scheme to the
        // user's wallpaper on Android 12+ (API 31+), gated to non-TV devices with
        // the Material You preference enabled. The precondition is evaluated per
        // activity-create, so toggling the setting + recreate() re-evaluates it.
        // TV always keeps the fixed brand palette (Theme.UltimateFileManager.Tv).
        //
        // Colorblind Mode suppresses Material You entirely while it is on (FR-22).
        // The accessibility mode is a total rule, not a tie-break: a wallpaper
        // colour appearing on ANY screen is the reported defect, and leaving
        // DynamicColors applied would reintroduce it on every activity that
        // creates after the overlay is applied. Ordering alone would not survive
        // this, because DynamicColors runs per activity-create and would rewrite
        // colorPrimary after ThemeHelper had already applied the overlay. Note
        // this reads the Colorblind PREFERENCE, not the applied overlay, so the
        // two suppression paths (here and ThemeHelper) agree on the same
        // condition whether or not an Activity context is available.
        DynamicColors.applyToActivitiesIfAvailable(
            this,
            DynamicColorsOptions.Builder()
                .setPrecondition { activity, _ ->
                    MaterialYouPrefs.isEnabled(activity) &&
                        !DeviceUtils.isTvDevice(activity) &&
                        !ColorblindPrefs.isEnabled(activity) &&
                        !za.kilowatch.ultimatefilemanager.settings.UiStylePrefs.isPresetOverridingPalette(activity)
                }
                .build()
        )

        // Fix SSHD home folder on Android
        PathUtils.setUserHomeFolderResolver { filesDir.toPath() }

        // Configure libsu defaults safely (mount-master probing + fallback is managed by RootShellWrapper)
        try {
            com.topjohnwu.superuser.Shell.enableVerboseLogging = BuildConfig.DEBUG
            com.topjohnwu.superuser.Shell.setDefaultBuilder(
                com.topjohnwu.superuser.Shell.Builder.create()
                    .setTimeout(15)
            )
        } catch (e: Exception) {
            Log.e(TAG, "Failed to configure libsu defaults", e)
        }

        registerActivityLifecycleCallbacks(object : android.app.Application.ActivityLifecycleCallbacks {
            // onActivityCreated fires from within super.onCreate() — BEFORE setContentView().
            // Posting to the main looper queues the runnable to execute after the full
            // Activity.onCreate() stack (including setContentView) has unwound, so
            // the view hierarchy is guaranteed to exist when it runs.
            private val appliedThemeByActivity = java.util.WeakHashMap<android.app.Activity, Int>()
            private val appliedUiStyleByActivity = java.util.WeakHashMap<android.app.Activity, za.kilowatch.ultimatefilemanager.settings.UiStylePreset>()
            private val mainHandler = android.os.Handler(android.os.Looper.getMainLooper())

            override fun onActivityCreated(activity: android.app.Activity, savedInstanceState: android.os.Bundle?) {
                try {
                    aliveActivities.add(activity)
                    val themeHelper = za.kilowatch.ultimatefilemanager.settings.ThemeHelper
                    val savedTheme = themeHelper.getSavedTheme(activity)
                    appliedThemeByActivity[activity] = savedTheme
                    val isTv = za.kilowatch.ultimatefilemanager.util.DeviceUtils.isTvDevice(activity)
                    val currentUiStyle = za.kilowatch.ultimatefilemanager.settings.UiStylePrefs.getEffectiveStyle(activity)
                    appliedUiStyleByActivity[activity] = currentUiStyle
                    val shouldPaintRoot = if (isTv) {
                        savedTheme == themeHelper.THEME_AMOLED
                    } else {
                        val def = themeHelper.getDefinition(savedTheme)
                        val hasGlobalWallpaper = try {
                            val wp = za.kilowatch.ultimatefilemanager.canvas.CustomCanvasRepository
                                .loadOrCreateDefault(activity).wallpaper
                            wp.applyGlobally && wp.source != za.kilowatch.ultimatefilemanager.canvas.WallpaperSource.THEME_DEFAULT
                        } catch (_: Throwable) {
                            false
                        }
                        currentUiStyle != za.kilowatch.ultimatefilemanager.settings.UiStylePreset.DEFAULT ||
                            def.isOled || def.rootBgDrawableRes != 0 || hasGlobalWallpaper
                    }
                    if (shouldPaintRoot) {
                        mainHandler.post {
                            if (activity.isFinishing || activity.isDestroyed) return@post
                            try {
                                val root: android.view.View? =
                                    activity.findViewById(R.id.main)
                                        ?: (activity.findViewById<android.view.ViewGroup>(android.R.id.content))
                                            ?.getChildAt(0)
                                root?.let {
                                    val isHome = activity is za.kilowatch.ultimatefilemanager.storage.StorageBrowserActivity
                                    themeHelper.applyThemeBackground(activity, it, forceHomeCanvasWallpaper = isHome)
                                }
                            } catch (e: Throwable) {
                                Log.w(TAG, "Failed to apply theme background in onActivityCreated", e)
                            }
                        }
                    }
                    if (!isTv) {
                        mainHandler.post {
                            if (activity.isFinishing || activity.isDestroyed) return@post
                            try {
                                za.kilowatch.ultimatefilemanager.ui.IconTooltipHelper.attachTooltips(activity.window?.decorView)
                            } catch (e: Throwable) {
                                Log.w(TAG, "Failed to attach icon tooltips in onActivityCreated", e)
                            }
                        }
                        if (activity is androidx.fragment.app.FragmentActivity) {
                            activity.supportFragmentManager.registerFragmentLifecycleCallbacks(
                                object : androidx.fragment.app.FragmentManager.FragmentLifecycleCallbacks() {
                                    override fun onFragmentViewCreated(
                                        fm: androidx.fragment.app.FragmentManager,
                                        f: androidx.fragment.app.Fragment,
                                        v: android.view.View,
                                        savedInstanceState: android.os.Bundle?
                                    ) {
                                        try {
                                            za.kilowatch.ultimatefilemanager.ui.IconTooltipHelper.attachTooltips(v)
                                        } catch (e: Throwable) {
                                            Log.w(TAG, "Failed to attach icon tooltips in onFragmentViewCreated", e)
                                        }
                                    }
                                },
                                true
                            )
                        }
                    }
                } catch (e: Throwable) {
                    Log.w(TAG, "Error in onActivityCreated lifecycle callback", e)
                }
            }
            override fun onActivityStarted(activity: android.app.Activity) {
                try {
                    val wasInBackground = startedActivityCount == 0
                    startedActivityCount++
                    if (wasInBackground && isIndexingRepositoryInitialized()) {
                        indexingRepository.reconcileAllIndexedVolumes()
                    }
                } catch (e: Throwable) {
                    Log.w(TAG, "Error in onActivityStarted lifecycle callback", e)
                }
            }
            override fun onActivityResumed(activity: android.app.Activity) {
                try {
                    // Check if Mobile Security App Lock should be prompted
                    if (!activity.isFinishing &&
                        activity !is za.kilowatch.ultimatefilemanager.security.SecurityUnlockActivity &&
                        activity !is za.kilowatch.ultimatefilemanager.onboarding.LanguageWelcomeActivity &&
                        activity !is za.kilowatch.ultimatefilemanager.onboarding.PolicyWelcomeActivity) {
                        val secManager = za.kilowatch.ultimatefilemanager.security.AppSecurityManager.getInstance(this@UfmApplication)
                        if (secManager.shouldPromptLock(activity)) {
                            val intent = android.content.Intent(activity, za.kilowatch.ultimatefilemanager.security.SecurityUnlockActivity::class.java).apply {
                                addFlags(android.content.Intent.FLAG_ACTIVITY_SINGLE_TOP)
                            }
                            activity.startActivity(intent)
                            return
                        }
                    }

                    // Keep last location manager synchronized across all available places in the app
                    za.kilowatch.ultimatefilemanager.storage.LastLocationManager.onActivityResumed(activity)

                    val localeHelper = za.kilowatch.ultimatefilemanager.settings.LocaleHelper
                    val fontHelper  = za.kilowatch.ultimatefilemanager.settings.FontSizeHelper

                    // --- Locale check ---
                    val savedLocale = localeHelper.getSavedLocale(activity)
                    val expectedLang = if (savedLocale == localeHelper.LOCALE_DEFAULT) {
                        java.util.Locale.getDefault().language
                    } else {
                        savedLocale
                    }
                    val actualLang = activity.resources.configuration.locale.language
                    val localeMismatch = (savedLocale != localeHelper.LOCALE_DEFAULT) && (actualLang != expectedLang)

                    // --- Font scale check ---
                    val expectedScale = when (fontHelper.getSavedSize(activity)) {
                        fontHelper.FONT_SMALL -> 0.85f
                        fontHelper.FONT_LARGE -> 1.15f
                        else                  -> 1.00f
                    }
                    val actualScale   = activity.resources.configuration.fontScale
                    val fontMismatch  = Math.abs(actualScale - expectedScale) > 0.01f

                    if (localeMismatch || fontMismatch) {
                        GoRoLog.w("GoRo", "Global Refresh: Recreating ${activity.javaClass.simpleName} " +
                              "(lang=$actualLang→$expectedLang, scale=$actualScale→$expectedScale, localeMismatch=$localeMismatch, fontMismatch=$fontMismatch)")
                        activity.recreate()
                    } else {
                        // --- Theme background enforcement ---
                        // Same-polarity theme switches (e.g. Dark ↔ AMOLED, Dark ↔ Midnight Ocean)
                        // do not trigger AppCompatDelegate recreation on their own. Track the theme
                        // each Activity was created with and recreate if it changed; otherwise
                        // enforce the active OLED solid black or subtle gradient root background.
                        val themeHelper = za.kilowatch.ultimatefilemanager.settings.ThemeHelper
                        val currentTheme = themeHelper.getSavedTheme(activity)
                        val createdTheme = appliedThemeByActivity[activity]
                        val currentUiStyle = za.kilowatch.ultimatefilemanager.settings.UiStylePrefs.getEffectiveStyle(activity)
                        val createdUiStyle = appliedUiStyleByActivity[activity]

                        if ((createdTheme != null && createdTheme != currentTheme) ||
                            (createdUiStyle != null && createdUiStyle != currentUiStyle)
                        ) {
                            if (!activity.isFinishing && !activity.isDestroyed) {
                                activity.recreate()
                            }
                        } else if (currentUiStyle == za.kilowatch.ultimatefilemanager.settings.UiStylePreset.MATERIAL_DESIGN) {
                            val themeRoot: android.view.View? =
                                activity.findViewById(R.id.main)
                                    ?: (activity.findViewById<android.view.ViewGroup>(android.R.id.content))
                                        ?.getChildAt(0)
                            themeRoot?.setBackgroundColor(
                                androidx.core.content.ContextCompat.getColor(activity, R.color.ui_style_material_bg)
                            )
                        } else if (currentUiStyle == za.kilowatch.ultimatefilemanager.settings.UiStylePreset.GLASSMORPHISM) {
                            // Root background (Custom Canvas wallpaper or aurora backdrop) is already painted
                            // in onActivityCreated / StorageBrowserActivity; avoid re-decoding bitmaps on resume.
                        } else if (themeHelper.isAmoled(activity)) {
                            val themeRoot: android.view.View? =
                                activity.findViewById(R.id.main)
                                    ?: (activity.findViewById<android.view.ViewGroup>(android.R.id.content))
                                        ?.getChildAt(0)
                            themeRoot?.setBackgroundColor(android.graphics.Color.BLACK)
                        } else if (!za.kilowatch.ultimatefilemanager.util.DeviceUtils.isTvDevice(activity)) {
                            val def = themeHelper.getDefinition(currentTheme)
                            if (def.rootBgDrawableRes != 0) {
                                val themeRoot: android.view.View? =
                                    activity.findViewById(R.id.main)
                                        ?: (activity.findViewById<android.view.ViewGroup>(android.R.id.content))
                                            ?.getChildAt(0)
                                themeRoot?.setBackgroundResource(def.rootBgDrawableRes)
                            }
                        }
                    }
                    // Edge Swipe Menu overlay synchronization
                    za.kilowatch.ultimatefilemanager.storage.EdgeMenuOverlayController.onActivityResumed(activity)
                } catch (e: Throwable) {
                    Log.w(TAG, "Error in onActivityResumed lifecycle callback", e)
                }
            }
            override fun onActivityPaused(activity: android.app.Activity) {
                try {
                    za.kilowatch.ultimatefilemanager.storage.EdgeMenuOverlayController.onActivityPaused(activity)
                } catch (e: Throwable) {
                    Log.w(TAG, "Error in onActivityPaused lifecycle callback", e)
                }
            }
            override fun onActivityStopped(activity: android.app.Activity) {
                try {
                    startedActivityCount--
                    if (startedActivityCount <= 0) {
                        startedActivityCount = 0
                        if (!activity.isChangingConfigurations && activity !is za.kilowatch.ultimatefilemanager.security.SecurityUnlockActivity) {
                            za.kilowatch.ultimatefilemanager.security.AppSecurityManager.getInstance(this@UfmApplication).onAppEnteredBackground()
                        }
                    }
                } catch (e: Throwable) {
                    Log.w(TAG, "Error in onActivityStopped lifecycle callback", e)
                }
            }
            override fun onActivitySaveInstanceState(activity: android.app.Activity, outState: android.os.Bundle) {
                try {
                    sanitizeSavedInstanceState(activity, outState)
                } catch (e: Throwable) {
                    Log.w(TAG, "Error in onActivitySaveInstanceState lifecycle callback", e)
                }
            }
            override fun onActivityPostSaveInstanceState(activity: android.app.Activity, outState: android.os.Bundle) {
                try {
                    sanitizeSavedInstanceState(activity, outState)
                } catch (e: Throwable) {
                    Log.w(TAG, "Error in onActivityPostSaveInstanceState lifecycle callback", e)
                }
            }
            override fun onActivityDestroyed(activity: android.app.Activity) {
                try {
                    aliveActivities.remove(activity)
                    za.kilowatch.ultimatefilemanager.storage.EdgeMenuOverlayController.onActivityDestroyed(activity)
                    if (activity.isFinishing) {
                        val protectedOrig = activity.intent?.getStringExtra(
                            za.kilowatch.ultimatefilemanager.viewer.FileViewerRouter.EXTRA_PROTECTED_ORIGINAL_PATH
                        )
                        if (!protectedOrig.isNullOrBlank()) {
                            za.kilowatch.ultimatefilemanager.storage.ProtectedFileStagingManager
                                .cleanupBuiltInViewerFile(activity.applicationContext, protectedOrig)
                        }
                    }
                } catch (e: Throwable) {
                    Log.w(TAG, "Error in onActivityDestroyed lifecycle callback", e)
                }
            }
        })
        
        // Offload heavy startup tasks (Indexing, Cache Purge, Hidden Files) to a background thread.
        // These tasks perform significant disk IP and can block the UI thread on low-end TVs.
        Thread {
            android.os.Process.setThreadPriority(android.os.Process.THREAD_PRIORITY_BACKGROUND)

            // 0. Pre-warm ICU LocaleData / NumberFormat cache off the UI thread so the first
            //    ProgressBar.<init> -> formatStateDescription -> NumberFormat.getPercentInstance
            //    call during Activity layout inflation (e.g. OnboardingViewDensityActivity on
            //    Android 11 / SDK 30 TVs) hits the in-memory LocaleData cache instead of invoking
            //    ICU.initLocaleDataNative synchronously on the main thread under cold-start contention.
            try {
                java.text.NumberFormat.getPercentInstance()
                val savedLocale = za.kilowatch.ultimatefilemanager.settings.LocaleHelper.getSavedLocale(this@UfmApplication)
                if (savedLocale != za.kilowatch.ultimatefilemanager.settings.LocaleHelper.LOCALE_DEFAULT) {
                    val customLocale = java.util.Locale.forLanguageTag(savedLocale.replace('_', '-'))
                    java.text.NumberFormat.getPercentInstance(customLocale)
                }
            } catch (e: Throwable) {
                Log.w(TAG, "Failed to pre-warm ICU NumberFormat/LocaleData", e)
            }

            // 1. Initialize file indexing system.
            try {
                indexingRepository = IndexingRepository.getInstance(this)
                indexingRepository.initialize()
                registerStorageMountReceiverForIndex()
                Log.d(TAG, "File indexing system initialized")
            } catch (e: Exception) {
                Log.e(TAG, "Failed to initialize file indexing system", e)
            }

            // 1a. Pre-warm IndexIndicatorPreferenceManager cache off the UI thread.
            try {
                za.kilowatch.ultimatefilemanager.settings.IndexIndicatorPreferenceManager.isEnabled(this@UfmApplication)
            } catch (e: Exception) {
                Log.w(TAG, "Failed to pre-warm IndexIndicatorPreferenceManager", e)
            }

            // 1b. Initialize DLNA client discovery (SSDP engine + listener).
            // Must be called before any DLNA scan; the SSDP multicast socket and
            // listener thread are idle until a scan is requested, so this is cheap.
            try {
                DlnaDiscovery.initialize(this@UfmApplication)
                Log.d(TAG, "DLNA client discovery initialized")
            } catch (e: Exception) {
                Log.e(TAG, "Failed to initialize DLNA discovery", e)
            }
            
            // HiddenFilesManager and RecycleBinManager are initialized synchronously in onCreate to prevent race conditions

            // 4. Purge old temporary files from cache
            purgeOldCacheFiles()

            // 4b. Sweep orphaned in-archive preview directories left by a crash/force-kill.
            za.kilowatch.ultimatefilemanager.archive.ArchivePreviewCache.sweepOrphans(this@UfmApplication)

            // 4. Pre-warm AdbManager — runs EncryptedSharedPreferences + Keystore IPC here,
            //    on a background thread, so TerminalActivity.getInstance() returns instantly
            //    and never blocks the main thread.
            try {
                AdbManager.getInstance()
                Log.d(TAG, "AdbManager pre-warmed successfully")
            } catch (e: Exception) {
                Log.e(TAG, "AdbManager pre-warm failed", e)
            }

            // 4c. Re-attach to any already-running Shizuku-style UfmShellDaemon over loopback
            //     (zero Wireless Debugging traffic, zero OS notification).
            try {
                za.kilowatch.ultimatefilemanager.network.LocalElevatedAdbManager.tryReconnectExistingDaemon(this@UfmApplication)
            } catch (e: Exception) {
                Log.w(TAG, "LocalElevatedAdbManager daemon reconnect check failed", e)
            }

            // 5. Pre-warm NetworkShareRepository — loads network_shares.json from disk and decrypts
            //    passwords via VaultCrypto (KeyStore IPC) on this background thread so that activities
            //    like SafPickerActivity and StorageBrowserActivity never block the main thread.
            try {
                za.kilowatch.ultimatefilemanager.network.NetworkShareRepository.getInstance(this@UfmApplication)
                Log.d(TAG, "NetworkShareRepository pre-warmed successfully")
            } catch (e: Exception) {
                Log.e(TAG, "NetworkShareRepository pre-warm failed", e)
            }

            // 6. Pre-warm PairingManager & SecureTokenStore — initializes AndroidKeyStore
            //    and EncryptedSharedPreferences on this background thread so that
            //    DevicePairingActivity, TvRemoteActivity, and StorageBrowserActivity
            //    never block the main thread.
            try {
                za.kilowatch.ultimatefilemanager.network.PairingManager.getInstance(this@UfmApplication).getAllPairedDevices()
                Log.d(TAG, "PairingManager pre-warmed successfully")
            } catch (e: Exception) {
                Log.e(TAG, "PairingManager pre-warm failed", e)
            }

            // 7. Pre-warm AutoBackupPrefs — loads auto_backup_prefs from disk on this
            //    background thread so StorageBrowserActivity.onResume never blocks the main thread.
            try {
                za.kilowatch.ultimatefilemanager.billing.AutoBackupPrefs.init(this@UfmApplication)
                Log.d(TAG, "AutoBackupPrefs pre-warmed successfully")
            } catch (e: Exception) {
                Log.e(TAG, "AutoBackupPrefs pre-warm failed", e)
            }

            // 8. Re-register instant sync watchers for all enabled sync profiles on background thread
            //    (avoids synchronous profile JSON disk reads and canonicalPath/exists stat calls on UI thread)
            try {
                za.kilowatch.ultimatefilemanager.sync.advanced.InstantSyncWatcher.rewatchAll(this@UfmApplication)
                za.kilowatch.ultimatefilemanager.sync.advanced.InstantSyncForegroundService.syncServiceState(this@UfmApplication)
                za.kilowatch.ultimatefilemanager.sync.advanced.AdvancedSyncScheduler.syncInstantFallback(this@UfmApplication)
                Log.d(TAG, "InstantSyncWatcher watchers & monitor service initialized (background)")
            } catch (e: Exception) {
                Log.e(TAG, "Failed to initialize InstantSyncWatcher watchers", e)
            }

            // 9. Schedule daily Recycle Bin cleanup via WorkManager on background thread
            try {
                val cleanupRequest = androidx.work.PeriodicWorkRequestBuilder<za.kilowatch.ultimatefilemanager.recycle.RecycleBinCleanupWorker>(
                    1, java.util.concurrent.TimeUnit.DAYS
                ).build()
                androidx.work.WorkManager.getInstance(this@UfmApplication).enqueueUniquePeriodicWork(
                    za.kilowatch.ultimatefilemanager.recycle.RecycleBinCleanupWorker.WORK_NAME,
                    androidx.work.ExistingPeriodicWorkPolicy.KEEP,
                    cleanupRequest
                )
                Log.d(TAG, "Recycle Bin cleanup worker scheduled (background)")
            } catch (e: Exception) {
                Log.e(TAG, "Failed to schedule Recycle Bin cleanup", e)
            }

            // 9b. Sync Favorite Folder Notification Badge background worker (no-op / cancels if disabled)
            try {
                if (za.kilowatch.ultimatefilemanager.settings.FavoriteBadgeWorker.hasAnyBackgroundMonitoredFavorite(this@UfmApplication)) {
                    za.kilowatch.ultimatefilemanager.settings.FavoriteBadgeNotifier.ensureChannel(this@UfmApplication)
                }
                za.kilowatch.ultimatefilemanager.settings.FavoriteBadgeWorker.syncSchedule(this@UfmApplication)
            } catch (e: Exception) {
                Log.e(TAG, "Failed to sync FavoriteBadgeWorker", e)
            }

            // 10. Pre-warm ReviewPrefs
            try {
                za.kilowatch.ultimatefilemanager.util.ReviewPrefs.init(this@UfmApplication)
                Log.d(TAG, "ReviewPrefs pre-warmed successfully")
            } catch (e: Exception) {
                Log.e(TAG, "ReviewPrefs pre-warm failed", e)
            }

            // 11. Pre-warm SortFilterPreferenceManager on background thread
            //     (avoids synchronous MasterKey.Builder / EncryptedSharedPreferences Keystore IPC
            //     and Tink crypto initialization on the main thread during FileBrowserActivity.onResume)
            try {
                za.kilowatch.ultimatefilemanager.storage.SortFilterPreferenceManager.init(this@UfmApplication)
                Log.d(TAG, "SortFilterPreferenceManager pre-warmed successfully")
            } catch (e: Exception) {
                Log.e(TAG, "SortFilterPreferenceManager pre-warm failed", e)
            }

            // 12. Pre-warm ShizukuShellWrapper working path prefix on background thread
            //     (ensures protected /Android/data and /Android/obb path resolutions use instant in-memory cache)
            try {
                za.kilowatch.ultimatefilemanager.storage.ShizukuShellWrapper.preWarm()
                Log.d(TAG, "ShizukuShellWrapper pre-warmed successfully")
            } catch (e: Exception) {
                Log.e(TAG, "ShizukuShellWrapper pre-warm failed", e)
            }
            
        }.apply { name = "ufm-startup-io"; start() }

        // BouncyCastle is already registered synchronously above (before super.onCreate).
        // This thread only starts PairingServer, which depends on BC being present.
        Thread {
            // Initialize PairingServer (depends on BouncyCastle, already registered on main thread)
            ensurePairingServerRunning()

            // On Android TV, if paired devices exist and setting is enabled, start background foreground service
            if (DeviceUtils.isTvDevice(this@UfmApplication)) {
                za.kilowatch.ultimatefilemanager.network.TvServerForegroundService.start(this@UfmApplication, delayMs = 2500L)
                // Reset stale channel ID pref (migration: old builds used publishDefaultChannel
                // which silently approved the channel — force a fresh channel creation so the
                // user-facing approval dialog will be shown on next addProgram() call.
                val tvPrefs = getSharedPreferences("ufm_favorites_prefs", android.content.Context.MODE_PRIVATE)
                val migratedKey = "tv_channel_migrated_v3"
                if (!tvPrefs.getBoolean(migratedKey, false)) {
                    tvPrefs.edit().remove("tv_favorites_channel_id").putBoolean(migratedKey, true).apply()
                    android.util.Log.d("UfmApplication", "TV channel pref reset for browsable migration")
                }
                za.kilowatch.ultimatefilemanager.shortcuts.FavoriteHomeScreenManager.ensureTvChannel(this@UfmApplication)
            }
        }.apply { name = "ufm-pairing-init"; isDaemon = true; start() }

        // HTTP proxy for external player streaming (VLC requires HTTP, not content:// pipes)
        Thread {
            try {
                NetworkHttpProxyServer.start()
                Log.d(TAG, "NetworkHttpProxyServer started")
            } catch (t: Throwable) {
                Log.e(TAG, "Failed to start NetworkHttpProxyServer", t)
            }
        }.apply { name = "ufm-http-proxy-init"; isDaemon = true; start() }


        // Start ANR watchdog after super.onCreate() — main looper must exist first
        CrashReportManager.installAnrWatchdog(this)

        // Register network connectivity listener to purge SMB pool on Wi-Fi network transitions.
        // Done on a background thread: registerDefaultNetworkCallback() is a synchronous binder
        // call to the system server (IConnectivityManager.requestNetwork) that can block for
        // >5 s on slow or busy devices while the main thread is still in Application.onCreate()
        // (reported from an onn Full HD Streaming Device, SDK 34, app 1.7.8-GOOGLE), freezing
        // cold startup and tripping the ANR watchdog. NetworkCallback callbacks are delivered on
        // the ConnectivityThread (not the registering thread), so background registration is safe
        // and SMB pool purging on Wi-Fi transitions still works.
        Thread {
            android.os.Process.setThreadPriority(android.os.Process.THREAD_PRIORITY_BACKGROUND)
            registerNetworkCallback()
        }.apply { name = "ufm-net-callback"; isDaemon = true; start() }
    }

    private fun registerNetworkCallback() {
        try {
            val cm = getSystemService(android.content.Context.CONNECTIVITY_SERVICE) as? android.net.ConnectivityManager ?: return
            if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.N) {
                cm.registerDefaultNetworkCallback(object : android.net.ConnectivityManager.NetworkCallback() {
                    private var currentNetwork: android.net.Network? = null

                    override fun onAvailable(network: android.net.Network) {
                        if (currentNetwork != null && currentNetwork != network) {
                            Log.d(TAG, "Network changed -> purging SMB session pool")
                            SmbSessionPool.closeAll()
                        }
                        currentNetwork = network
                    }

                    override fun onLost(network: android.net.Network) {
                        Log.d(TAG, "Network lost -> purging SMB session pool")
                        SmbSessionPool.closeAll()
                        if (currentNetwork == network) currentNetwork = null
                    }
                })
            }
        } catch (e: Exception) {
            Log.e(TAG, "Failed to register network callback", e)
        }
    }

    /**
     * Deletes all files and folders in cacheDir that are older than 1 hour.
     * This covers SMB open cache, upload temps, compression temps, extract temps,
     * and any other temp files the app creates — no pattern list to maintain.
     */
    private fun purgeOldCacheFiles() {
        Log.d(TAG, "Auto-cleanup: checking for old cache files...")

        val threshold = System.currentTimeMillis() - (1 * 60 * 60 * 1000) // 1 hour
        val cache = cacheDir
        if (!cache.exists() || !cache.isDirectory) return

        val files = cache.listFiles() ?: return
        var count = 0

        files.forEach { file ->
            // Never wipe protected/root staging caches on startup — they manage their own
            // 24h TTL + 250 MB LRU cleanup and may hold unsynced external-editor modifications.
            if (file.name == "root_staging" ||
                file.name == za.kilowatch.ultimatefilemanager.storage.ProtectedFileStagingManager.STAGING_DIR_NAME
            ) {
                return@forEach
            }
            if (file.lastModified() < threshold) {
                if (file.isDirectory) file.deleteRecursively() else file.delete()
                count++
            }
        }
        Log.d(TAG, "Auto-cleanup: Purged $count files/folders")
        // Also sweep any orphaned UID-2000 bridge files in externalCacheDir left by a previous crash
        za.kilowatch.ultimatefilemanager.storage.ProtectedFileStagingManager.sweepOrphanedBridgeFiles(this)
    }

    override fun onTrimMemory(level: Int) {
        super.onTrimMemory(level)
        if (level == ComponentCallbacks2.TRIM_MEMORY_UI_HIDDEN) {
            za.kilowatch.ultimatefilemanager.security.AppSecurityManager.getInstance(this).onAppEnteredBackground()
        }
        if (level == ComponentCallbacks2.TRIM_MEMORY_RUNNING_CRITICAL) {
            Log.d(TAG, "Low memory — no cleanup needed (hard deletes, no orphan rows)")
        }
        if (level == ComponentCallbacks2.TRIM_MEMORY_COMPLETE) {
            // Process is about to be killed — cleanly close pooled SMB connections
            // so Windows doesn't hold orphaned sessions until its own idle timeout.
            //
            // Done on a background thread: onTrimMemory runs on the main thread,
            // and closing pooled SMB sessions performs blocking network I/O (each
            // session.close() can wait up to the SMB socket timeout for its LOGOFF/
            // close round-trip), while NetworkHttpProxyServer.stop() closes the
            // server socket and every streaming handle under each session's readLock.
            // Doing this synchronously froze the UI for >5 s on low-end boxes
            // (Xiaomi MIBOX4, SDK 28) and tripped the ANR watchdog. The teardown is
            // best-effort courtesy cleanup (the server has its own idle timeout), so
            // a daemon thread that may not finish before the process dies is fine.
            Log.d(TAG, "TRIM_MEMORY_COMPLETE: closing SMB session pool (background)")
            Thread {
                try {
                    SmbSessionPool.closeAll()
                    NetworkHttpProxyServer.stop()
                } catch (e: Exception) {
                    Log.e(TAG, "Failed to clean up for TRIM_MEMORY_COMPLETE", e)
                }
            }.apply { name = "ufm-memory-trim"; isDaemon = true; start() }
        }
    }

    /**
     * Ensures that [PairingServer] is initialized and running.
     * Can be safely called from background services, initializers, or activities.
     * If called from the main thread, the initialization is dispatched to a background
     * daemon thread to avoid blocking the UI looper on KeyStore/crypto and socket operations.
     */
    fun ensurePairingServerRunning() {
        val current = pairingServer
        if (current != null && current.isServerAlive()) {
            current.ensureUdpListenerRunning()
            return
        }
        if (android.os.Looper.myLooper() == android.os.Looper.getMainLooper()) {
            Thread {
                ensurePairingServerRunning()
            }.apply { name = "ufm-pairing-init"; isDaemon = true; start() }
            return
        }
        synchronized(pairingServerLock) {
            val existing = pairingServer
            if (existing != null) {
                if (existing.isServerAlive()) {
                    existing.ensureUdpListenerRunning()
                    return
                }
                Log.w(TAG, "Existing PairingServer is no longer alive — recreating")
                try { existing.stop() } catch (_: Exception) { }
                pairingServer = null
            }
            if (pairingServer == null) {
                var createdServer: PairingServer? = null
                try {
                    createdServer = PairingServer(this)
                    createdServer.startSecure()
                    pairingServer = createdServer
                    Log.d(TAG, "Global PairingServer started successfully (HTTPS)")
                } catch (t: Throwable) {
                    try { createdServer?.stop() } catch (_: Exception) { }
                    Log.e(TAG, "Failed to start global PairingServer in ensurePairingServerRunning", t)
                }
            }
        }
    }

    /**
     * Call this when a device initiates a PIN-based pairing session.
     */
    fun startPairingMode(pinCode: String) {
        pairingServer?.startPairingMode(pinCode)
    }

    /**
     * Call this to cancel or end a PIN-based pairing session.
     */
    fun stopPairingMode() {
        pairingServer?.stopPairingMode()
    }

    /**
     * Recreate every live activity so a global colour/theme preference change
     * (e.g. toggling Material You) applies app-wide — dynamic colors are applied
     * per-activity at creation time, so each activity must re-create to pick up
     * the new palette. Runs on the main looper to avoid mid-lifecycle re-entrancy.
     */
    fun recreateAllActivities() {
        val snapshot = aliveActivities.toTypedArray()
        val handler = android.os.Handler(android.os.Looper.getMainLooper())
        for (activity in snapshot) {
            if (activity.isFinishing || activity.isDestroyed) continue
            handler.post {
                if (!activity.isFinishing && !activity.isDestroyed) {
                    activity.recreate()
                }
            }
        }
    }

    /**
     * Release-eject stage 2: stop background playback, drop Coil's decoded-bitmap cache, and
     * finish every live viewer — then invoke [onDone] once they are actually gone.
     *
     * Called by the volume release phase *before* the unmount is issued. Closing is
     * unconditional and not scoped to the volume being removed (FR-01, decided in the 2nd
     * planning pass): a viewer that misreports which volume it holds would be a false
     * negative, and one false negative is enough for `vold` to SIGINT the process. The
     * accepted cost is that ejecting a card while viewing internal-storage content also
     * closes that viewer.
     *
     * [onDone] fires on the main thread only once every viewer has been destroyed — the point
     * being that `onDestroy` is where a viewer's `ParcelFileDescriptor`/player/`ImageLoader`
     * is released. Finishing without waiting would let the unmount race the teardown. A
     * timeout bounds the wait so a viewer that refuses to die cannot hang the eject; the
     * inspection stage afterwards reports whatever actually survived.
     *
     * Safe to call from any thread — it hops to the main looper itself.
     */
    fun closeAllViewers(onDone: () -> Unit, timeoutMs: Long = VIEWER_CLOSE_TIMEOUT_MS) {
        val handler = android.os.Handler(android.os.Looper.getMainLooper())

        // [onDone] is a contract rather than a best-effort: stage 1 awaits it with a timeout and
        // records a failure if it never arrives. This guard makes "exactly once" structural
        // instead of something every exit path below has to remember.
        var reported = false
        fun report() {
            if (reported) return
            reported = true
            onDone()
        }

        handler.post {
            try {
                // Playback first: stopService() tears the player and its fd down, whereas
                // ACTION_PAUSE would keep both alive and defeat the purpose.
                try {
                    za.kilowatch.ultimatefilemanager.viewer.UFMPlaybackService.stop(this)
                } catch (e: Exception) {
                    GoRoLog.w(TAG, "closeAllViewers: playback stop failed: ${e.message}")
                }

                // Decoded bitmaps can outlive their views via the process-wide Coil cache. There
                // is no per-volume eviction API, so this is wholesale — accepted in the 2nd
                // planning pass because it costs only a re-decode on the next browse (NFR-01).
                try {
                    SingletonImageLoader.get(this).memoryCache?.clear()
                } catch (e: Exception) {
                    GoRoLog.w(TAG, "closeAllViewers: Coil cache clear failed: ${e.message}")
                }

                liveViewerActivities().forEach { activity ->
                    if (!activity.isFinishing) {
                        try { activity.finish() } catch (e: Exception) {
                            GoRoLog.w(TAG, "closeAllViewers: finish failed for ${activity::class.java.simpleName}: ${e.message}")
                        }
                    }
                }

                val deadline = android.os.SystemClock.uptimeMillis() + timeoutMs
                val poll = object : Runnable {
                    override fun run() {
                        if (liveViewerActivities().isEmpty()) {
                            report()
                            return
                        }
                        if (android.os.SystemClock.uptimeMillis() >= deadline) {
                            GoRoLog.w(TAG, "closeAllViewers: timed out with ${liveViewerActivities().size} viewer(s) alive")
                            report()
                            return
                        }
                        handler.postDelayed(this, VIEWER_CLOSE_POLL_MS)
                    }
                }
                handler.post(poll)
            } catch (e: Exception) {
                // Anything thrown above — including by liveViewerActivities() before the poll
                // was ever scheduled — must still release the caller. Without this it would sit
                // out its full timeout and then be recorded as a failed stage, which is both
                // slower and less accurate than reporting now.
                GoRoLog.w(TAG, "closeAllViewers: aborted: ${e.message}", e)
                report()
            }
        }
    }

    /** Live viewer activities, i.e. those in [VIEWER_ACTIVITIES] that are not already gone. */
    private fun liveViewerActivities(): List<android.app.Activity> =
        aliveActivities.filter { it::class.java in VIEWER_ACTIVITIES && !it.isDestroyed }
}