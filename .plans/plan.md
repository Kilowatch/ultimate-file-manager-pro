# Implementation Plan: Image Viewer Flash Fix & Custom Folder Icon Color Preservation

## Goals
Deliver all success criteria defined in [spec.md](file:///F:/Share/UFM/.plans/spec.md):
1. **Zero initial image flash:** Opening local, SAF, or remote/cloud images on Mobile and Android TV (in both system Light Mode and Dark Mode) displays a consistent dark viewer backdrop (`#FF0D0D1A`) with no bright starting-window flash, no broken scene-transition flash, no 1-frame 1:1 unfitted image jump, and no 1-frame `ProgressBar` flash.
2. **Zero navigation/swipe flash:** Swiping or D-pad navigating between images in `ImageViewerActivity` transitions cleanly without flashing stale images, stale zoom/pan matrices, or immediate loading spinners.
3. **Preserved global folder icon/color on badged folders:** Folders with per-folder custom icons (`OVERLAY_BOTTOM_RIGHT` or `CENTERED_CARD`) keep the user's active global folder icon override (e.g., yellow custom folder bitmap or built-in folder override from `IconCustomizationManager`) or global folder tint (`DefaultIconColorManager`) instead of reverting to light-blue `R.drawable.ic_folder`.
4. **Accurate preview, cache invalidation, and cross-container refresh:** `FolderIconDialogHelper` previews reflect the active global folder icon/color, global icon/color edits and backup restores invalidate composed folder caches, and all 4 browsers (Standalone, Tabbed, Twin Window — Local & Network) refresh visible icons immediately.

---

## Architecture Overview

### Part A — Image Viewer Flash Elimination
Research identified **5 concrete root causes** of flashing in `ImageViewerActivity`:
1. **Missing dark manifest theme & Light-mode starting window (`AndroidManifest.xml:1227-1230`, `themes.xml:28-42,152-164`):** `ImageViewerActivity` inherits `@style/Theme.UltimateFileManager` (`windowBackground = #FFF5F5F5` in Light mode, `#FF0B1729` in Dark mode) and `UFM.WindowAnimation` (slide + alpha fade). On TV, `ThemeHelper.applyTheme(this)` runs after the starting window is already drawn. Furthermore, `enableEdgeToEdge()` uses default `SystemBarStyle.auto(...)` instead of dark transparent bars.
   - **Solution:** Define `@style/Theme.UFM.ImageViewer` (dark `#FF0D0D1A` `windowBackground`/`colorBackground`, transparent dark status/nav bars, `windowLightStatusBar = false`, `windowLightNavigationBar = false`, clean fast fade/no-flash window animation), assign it to `ImageViewerActivity` in `AndroidManifest.xml`, keep `enableEdgeToEdge` pinned to `SystemBarStyle.dark(Color.TRANSPARENT)`, and ensure `ImageViewerActivity` does not overwrite its dark window background with Light-mode theme backgrounds.
2. **Broken shared-element scene transition (`FileViewerRouter.kt:401-408`):** `FileViewerRouter` launches `ImageViewerActivity` with `ActivityOptions.makeSceneTransitionAnimation(...)` and `EXTRA_TRANSITION_NAME`, but `ImageViewerActivity` never registers a matching `transitionName` or calls `postponeEnterTransition()`. Android's `ActivityTransitionCoordinator` hides the source icon and flashes the window backdrop before snapping.
   - **Solution:** Launch `ImageViewerActivity` directly without the unmatched shared-element `ActivityOptions` bundle.
3. **One-frame 1:1 identity-matrix jump (`ImageViewerActivity.kt:1324-1335, 1369-1378`):** `imageView.setImageDrawable(drawable)` runs immediately with `ScaleType.MATRIX` while `zoomController?.setImageDimensions(...)` is deferred via `imageView.post { ... }`. On that intermediate frame, the full-res image renders at raw 1:1 scale at `(0, 0)` (or a stale recycled matrix) before snapping to fit-screen on the next frame.
   - **Solution:** Call `zoomController?.setImageDimensions(decodedWidth, decodedHeight)` synchronously right alongside `imageView.setImageDrawable(drawable)` (removing `imageView.post`), and reset `imageView.imageMatrix = Matrix()` + clear `imageView.setImageDrawable(null)` in `bind()` and `recycle()`. When `imageView.width == 0`, `setImageDimensions()` stores `imageWidth`/`imageHeight` so the existing `OnLayoutChangeListener` (`1266-1270`) fits the matrix during layout *before* the first draw.
4. **Immediate `ProgressBar` flash & uncancelled Coil requests (`ImageViewerActivity.kt:1318, 1323, 1390`):** `progressBar.visibility = View.VISIBLE` runs unconditionally before every Coil request, flashing the spinner for 1–2 frames even on fast local/cached loads. Coil's `Disposable` is never stored or disposed on rebind/recycle.
   - **Solution:** Store and dispose the Coil `Disposable` in `PageViewHolder.bind()` and `recycle()`, and debounce showing `progressBar` by `150ms` via a cancellable `Runnable` (cancelled immediately in `onSuccess`, `onError`, `bind()`, and `recycle()`).
5. **Cold per-Activity Coil `ImageLoader` (`ImageViewerActivity.kt:95-112, 245`):** Constructing and shutting down a fresh `ImageLoader` per `ImageViewerActivity` instance guarantees an empty memory cache on every open.
   - **Solution:** Introduce a process-scoped `ImageViewerLoader` helper backed by `applicationContext` with all viewer decoders (AnimatedImage/Gif, APNG, AVIF, JXL, DNG, SVG, SVGZ) so recently viewed images remain memory-cached across consecutive opens without leaking Activity context.

### Part B — Custom Folder Icon Base Color Preservation
Research confirmed that in `images/a.jpeg`, the user set a global yellow custom folder icon via **`IconCustomizationManager`** (`folder_default`), and assigned per-folder custom icons in **`OVERLAY_BOTTOM_RIGHT`** mode via **`CustomFolderIconManager`** on `snaptube` and `WhatsApp`. (`AppIconBadgeHelper` only overlays a separate `imgAppBadge` view for `Android/data|obb|media` children and does not alter `imgIcon`.)

Three concrete gaps cause the bug and stale-cache behavior:
1. **`CustomFolderIconManager.drawStandardFolder()` (`CustomFolderIconManager.kt:751-764`)** hardcodes `ContextCompat.getDrawable(context, R.drawable.ic_folder)` + `baseFolderTint` (`0xFF80D0F5` light blue), completely bypassing `IconCustomizationManager`'s `"folder_default"` / `"folder_network"` custom bitmap or built-in icon override.
   - **Solution:** Add `IconCustomizationManager.resolveFolderBaseIcon(context, isNetwork)` (returning either a custom `Bitmap`, a built-in drawable resource + `shouldTint`, or default `R.drawable.ic_folder`) and `getFolderIconCacheSignature(context, isNetwork)`. Update `CustomFolderIconManager` to thread `isNetwork` (derived from `folderKey.startsWith("net:")` in `applyToImageView`/`applyTvFocusState`), render the resolved global folder base in `drawStandardFolder()`, and include `isNetwork` + the global folder signature in `composedCache` keys. On Android TV focus (`applyTvFocusState`), tint tintable vector bases with `focusTint` while leaving full-color custom bitmaps untinted.
2. **`FolderIconDialogHelper` preview (`FolderIconDialogHelper.kt:133-147`)** omits `isNetwork` when composing and hardcodes `R.drawable.ic_folder` when no custom image is picked yet.
   - **Solution:** Derive `isNetwork = folderKeys.firstOrNull()?.startsWith("net:") == true`, pass it to `CustomFolderIconManager.composeBitmap(...)`, and use `IconCustomizationManager.applyFolderIcon(...)` for the initial preview.
3. **Missing cache invalidations & stale browser refresh (`IconCustomizationManager`, `DefaultIconColorManager`, `SettingsBackupManager`, `FileBrowserActivity`, `FileBrowserFragment`, `TwinWindowActivity`):**
   - `IconCustomizationManager` and `DefaultIconColorManager` never call `CustomFolderIconManager.clearComposedCache()`.
   - `SettingsBackupManager` restore never invalidates `IconCustomizationManager` or `DefaultIconColorManager`.
   - `FileBrowserActivity.onResume()` and `FileBrowserFragment.onResume()` call `loadDirectory()` -> `FileAdapter.submitList()`, which early-returns when file paths/timestamps/sizes haven't changed (`FileAdapter.kt:615-628`), leaving icons stale after returning from Icon Customization or updating a folder in Twin Window.
   - **Solution:** Add a monotonically increasing `iconVersion` counter across `IconCustomizationManager`, `DefaultIconColorManager`, and `CustomFolderIconManager` (incremented on every mutation/invalidation); call `CustomFolderIconManager.clearComposedCache()` whenever global icons/colors change; invalidate `IconCustomizationManager` & `DefaultIconColorManager` in `SettingsBackupManager`; and check the version counter in `FileBrowserActivity.onResume()`, `FileBrowserFragment.onResume()`, and Twin Window sibling-pane notification to trigger `fileAdapter.notifyDataSetChanged()` when icons changed.

### Flavour Resource Audit
A full sweep of `app/src/{main,foss,google,amazon,mobile,nonfoss,tv}/res/` confirmed **zero** flavour overrides exist for `activity_image_viewer*`, `item_slideshow_image*`, `dialog_folder_icon*`, `ic_folder*`, or `themes.xml`. All affected resources live exclusively in `app/src/main/res/`.

---

## Files to Create
### `app/src/main/java/za/kilowatch/ultimatefilemanager/viewer/ImageViewerLoader.kt` — Shared Coil `ImageLoader` for `ImageViewerActivity`
- **What:** Provides a thread-safe, lazily-initialized process-scoped `ImageLoader` (using `context.applicationContext`) configured with the image viewer's full decoder pipeline (`AnimatedImageDecoder`/`GifDecoder`, `AnimatedPngDecoder`, `AvifDecoder`, `JxlDecoder`, `DngDecoder`, `SvgDecoder`, `SvgzDecoder`).
- **Key details:** Exposes `fun get(context: Context): ImageLoader`. Eliminates cold-cache restarts on every `ImageViewerActivity` launch without leaking Activity contexts.

---

## Files to Modify

### Part A — Image Viewer Flash Elimination

#### `app/src/main/res/values/themes.xml` — Dedicated dark image viewer theme
- **What:** Add `Theme.UFM.ImageViewer` (extending `Theme.Material3.Dark.NoActionBar` or `Theme.UFM.Player`) with:
  - `android:windowBackground` = `#FF0D0D1A` (matching `activity_image_viewer.xml` / `activity_image_viewer_tv.xml` / `item_slideshow_image.xml`)
  - `android:colorBackground` = `#FF0D0D1A`
  - `android:statusBarColor` = `@android:color/transparent`
  - `android:navigationBarColor` = `@android:color/transparent`
  - `android:windowLightStatusBar` = `false`
  - `android:windowLightNavigationBar` = `false`
  - `android:windowAnimationStyle` = `@style/UFM.ImageViewer.WindowAnimation` (a clean ~120ms dark fade-in/out over `#FF0D0D1A` instead of `UFM.WindowAnimation` slide+alpha fade)
- **Key details:** Also verify `values-night/themes.xml` does not override `Theme.UFM.ImageViewer` with a different background.

#### `app/src/main/AndroidManifest.xml` — Assign dark theme to `ImageViewerActivity`
- **What:** At lines `1227–1230`, add `android:theme="@style/Theme.UFM.ImageViewer"` to `<activity android:name=".viewer.ImageViewerActivity" ... />` (matching `UFMPlayerActivity` and `SlideShowActivity`).

#### `app/src/main/java/za/kilowatch/ultimatefilemanager/viewer/FileViewerRouter.kt` — Remove broken shared-element transition
- **What:** At lines `401–408`, remove the `ActivityOptions.makeSceneTransitionAnimation(...)` branch for `ImageViewerActivity` and launch with `context.startActivity(intent)` so Android does not run an unmatched shared-element transition.

#### `app/src/main/java/za/kilowatch/ultimatefilemanager/viewer/ImageViewerActivity.kt` — Synchronous matrix fit, debounced spinner, dark edge-to-edge, request disposal, shared loader
- **What:**
  1. `onCreate()` (`lines 121–125`):
     - Do not let `ThemeHelper.applyTheme(this)` replace the dark `#FF0D0D1A` viewer theme with a Light-mode or TV light-gradient theme (keep `Theme.UFM.ImageViewer`, and set `window.setBackgroundDrawable(ColorDrawable(0xFF0D0D1A.toInt()))`).
     - Call `enableEdgeToEdge(statusBarStyle = SystemBarStyle.dark(Color.TRANSPARENT), navigationBarStyle = SystemBarStyle.dark(Color.TRANSPARENT))`.
  2. Replace per-activity `coilLoaderLazy` (`lines 95–112`) and `coilLoader.shutdown()` (`line 245`) with `ImageViewerLoader.get(this)`.
  3. `PageViewHolder` (`lines 1255–1392`):
     - Track `private var coilDisposable: coil3.request.Disposable? = null` and `private val showProgressRunnable = Runnable { progressBar.visibility = View.VISIBLE }`.
     - In `recycle()` and at the start of `bind()`: dispose `coilDisposable`, remove `showProgressRunnable` callbacks, hide `progressBar`, stop any `Animatable`, clear `imageView.setImageDrawable(null)`, and reset `imageView.imageMatrix = Matrix()`.
     - Replace unconditional `progressBar.visibility = View.VISIBLE` (`lines 1318, 1323`) with `progressBar.postDelayed(showProgressRunnable, 150L)` (and cancel it immediately in `onSuccess` and `onError`).
     - In `onSuccess` (`lines 1324–1335`) and DNG fallback (`lines 1369–1378`): call `zoomController?.setImageDimensions(decodedWidth, decodedHeight)` **synchronously** right after setting the drawable/bitmap instead of deferring via `imageView.post { ... }`.

---

### Part B — Custom Folder Icon Base Color Preservation

#### `app/src/main/java/za/kilowatch/ultimatefilemanager/settings/IconCustomizationManager.kt` — Folder base resolver, cache signature, version counter, & composed cache invalidation
- **What:**
  1. Add a sealed/data result `FolderBaseIcon`:
     - `CustomBitmap(val bitmap: Bitmap, val signature: String)`
     - `BuiltinDrawable(val resId: Int, val shouldTint: Boolean, val signature: String)`
  2. Add `resolveFolderBaseIcon(context: Context, isNetwork: Boolean): FolderBaseIcon` using the exact same `"folder_network"` -> `"folder_default"` resolution as `applyFolderIcon()` (`lines 194–211`), checking `customPath` -> `loadCustomBitmap`, then `builtinRes` + `BuiltinIconTintPolicy.shouldTintBuiltinIcon(resId)`, else `R.drawable.ic_folder` (`shouldTint = true`).
  3. Add `getFolderIconCacheSignature(context: Context, isNetwork: Boolean): String` (fast metadata-only lookup from `getOverride`, no bitmap decode on UI thread) for cache key construction.
  4. Add `@Volatile var iconVersion: Long = 0L` (or `AtomicLong`), incremented in `invalidateCache()`, `setCustomPath()`, `setBuiltinRes()`, `clearOverride()`, and `clearAll()`.
  5. Call `CustomFolderIconManager.clearComposedCache()` inside `invalidateCache()`, `setCustomPath()`, `setBuiltinRes()`, `clearOverride()`, and `clearAll()`.

#### `app/src/main/java/za/kilowatch/ultimatefilemanager/settings/DefaultIconColorManager.kt` — Invalidate composed folder cache & bump version
- **What:** In `invalidateCache()`, call `CustomFolderIconManager.clearComposedCache()` and bump `IconCustomizationManager.bumpIconVersion()` (or a shared version helper) so cached folder bitmaps and resumed browsers always reflect color changes.

#### `app/src/main/java/za/kilowatch/ultimatefilemanager/settings/CustomFolderIconManager.kt` — Render active global folder icon as base, update cache key, & bump version
- **What:**
  1. Add `val isNetwork: Boolean = false` parameter (with safe default) to `composeBitmap`, `getComposedBitmap`, `getCachedComposedBitmap`, and `drawStandardFolder`.
  2. In `applyToImageView` (`line 814`) and `applyTvFocusState` (`line 867`), derive `val isNetwork = folderKey.startsWith("net:")` and pass it through.
  3. Update `drawStandardFolder(context, canvas, tintColor, sizePx, isNetwork, isFocused)` (`lines 751–764`):
     - Call `IconCustomizationManager.resolveFolderBaseIcon(context, isNetwork)`.
     - If `CustomBitmap`: draw `bitmap` via `drawBitmapFitCenter(canvas, bitmap, RectF(0f, 0f, sizePx.toFloat(), sizePx.toFloat()), paint)` with **no tint** (preserving the yellow 3D folder or any custom folder pack image).
     - If `BuiltinDrawable`: load `ContextCompat.getDrawable(context, resId)?.mutate()`, apply `tintColor` via `DrawableCompat.setTint` if `shouldTint` is `true`, and draw to `canvas`.
  4. Update `composedCache` key (`lines 777–784, 797`) to:
     `"${entry.fileName}|${entry.mode.name}|$isNetwork|$baseSig|$baseFolderTint|$sizePx"` where `baseSig = IconCustomizationManager.getFolderIconCacheSignature(context, isNetwork)`.
  5. Increment `IconCustomizationManager.bumpIconVersion()` (or `CustomFolderIconManager.iconVersion`) in `saveAndApply`, `updateMode`, `resetFolders`, and `clearCache` so sibling panes/tabs detect changes.

#### `app/src/main/java/za/kilowatch/ultimatefilemanager/settings/FolderIconDialogHelper.kt` — Accurate dialog preview
- **What:**
  1. At `line 103`, derive `val isNetwork = folderKeys.firstOrNull()?.startsWith("net:") == true`.
  2. In `updatePreview()` (`lines 133–147`):
     - Pass `isNetwork = isNetwork` to `CustomFolderIconManager.composeBitmap(...)`.
     - In the `else` branch (`source == null`), replace hardcoded `R.drawable.ic_folder` + `imageTintList` with `IconCustomizationManager.applyFolderIcon(context, imgPreview, isNetwork = isNetwork, defaultTint = baseFolderTint)`.

#### `app/src/main/java/za/kilowatch/ultimatefilemanager/settings/SettingsBackupManager.kt` — Invalidate icon caches on restore
- **What:** At `lines 1148–1159`, call `IconCustomizationManager.invalidateCache()` when `"icon_customization_prefs" in selectedPrefIds` and `DefaultIconColorManager.invalidateCache()` when `"ufm_prefs" in selectedPrefIds`.

#### `app/src/main/java/za/kilowatch/ultimatefilemanager/storage/FileBrowserActivity.kt`, `FileBrowserFragment.kt`, & `app/src/main/java/za/kilowatch/ultimatefilemanager/twin/TwinWindowActivity.kt` — Refresh visible icons on version change
- **What:**
  1. In `FileBrowserActivity` (`onResume`, around `lines 837–884`) and `FileBrowserFragment` (`onResume`, around `lines 627–668`), track `lastSeenIconVersion: Long`. If `IconCustomizationManager.currentIconVersion() != lastSeenIconVersion`, update `lastSeenIconVersion` and call `fileAdapter.notifyDataSetChanged()`.
  2. In `FileBrowserFragment` (`line 4155`) and `NetworkBrowserFragment` (`line 2813`), after `FolderIconDialogHelper` `onApplied` runs in Twin Window mode, notify the host `TwinWindowActivity` (via existing listener or fragment result) so the sibling pane refreshes its adapter immediately if visible.

#### `app/src/main/java/za/kilowatch/ultimatefilemanager/storage/FilePropertiesBottomSheet.kt` & `SearchActivity.kt` — Use global folder icon in dialogs
- **What:** Replace raw `R.drawable.ic_folder` assignments at `FilePropertiesBottomSheet.kt:747` and `SearchActivity.kt:1011` with `IconCustomizationManager.applyFolderIcon(...)` so those dialogs also respect the user's global folder icon customization.

---

## Data Model
- No new SharedPreferences files, keys, or Room schema changes.
- Existing `custom_folder_icons_prefs` and `icon_customization_prefs` formats remain 100% backwards-compatible with Settings Backup/Restore.
- New in-memory helper type in `IconCustomizationManager`:
  ```kotlin
  sealed class FolderBaseIcon {
      abstract val signature: String
      data class CustomBitmap(val bitmap: Bitmap, override val signature: String) : FolderBaseIcon()
      data class BuiltinDrawable(val resId: Int, val shouldTint: Boolean, override val signature: String) : FolderBaseIcon()
  }
  ```

---

## Dependencies
- No new third-party dependencies. Uses existing Coil 3 (`coil3.*`) and AndroidX Core/Activity/Material libraries already in the project.

---

## Test Plan

### Automated Unit Tests
- Add/extend pure JVM unit tests (keeping all tested helper logic free of `android.util.Log`):
  1. **`FolderIconUtils` / Cache Key & Precedence Tests:** Verify `isNetwork` derivation (`"local:/..."` vs `"net:share:/..."`), composed cache key uniqueness across `(fileName, mode, isNetwork, baseSignature, tint, sizePx)`, and icon version bump semantics.
  2. **Compile & Unit Test Verification:**
     - `.\gradlew.bat testGoogleMobileDebugUnitTest`
     - `.\gradlew.bat assembleGoogleMobileDebug`
     - `.\gradlew.bat assembleFossMobileDebug` (verify flavour parity)

### Manual Verification
1. **Image Viewer — Light Mode & Dark Mode (Mobile & Android TV):**
   - Switch Android system to **Light Mode**, open a local JPG/PNG/GIF/WebP image from Local Grid/List view in Standalone, Tabbed, and Twin Window modes → verify zero white/bright flash, zero 1:1 zoomed flash, and zero brief spinner flash.
   - Switch to **Dark Mode** and repeat for Local, SAF, and Network/Cloud images → verify smooth dark transition (`#FF0D0D1A`) with delayed spinner only on slow remote images.
   - Swipe rapidly left/right on Mobile and press D-pad Left/Right rapidly on Android TV → verify zero stale-image or matrix-jump flash.
   - Enter Edit Mode (Draw/Crop/Text) and save → verify editing still works cleanly with `allowHardware(false)`.
2. **Custom Folder Icons — Global Yellow Folder + Per-Folder Badge:**
   - Change the global folder icon in **Icon Customization** to a custom yellow folder image (and also test changing global folder color in **Default Icon Color**).
   - Assign a custom icon in `OVERLAY_BOTTOM_RIGHT` and `CENTERED_CARD` modes to a folder (e.g., `snaptube`, `WhatsApp`) → verify the dialog preview AND Grid/List/Details views keep the yellow base folder underneath the badge.
   - Change the global folder icon again in Settings and press Back to the browser → verify both plain and badged folders update immediately without restarting the app.
   - Test `REPLACE` mode → verify the full-replacement icon is not tinted or overlaid on a folder.
   - Test on Network/Cloud folders (`folder_network` override vs `folder_default` fallback) and in Twin Window mode (editing a folder in one pane refreshes the other pane).
   - Verify Android TV D-pad focus highlight on badged folders respects the 3-state TV focus standard and Colorblind Palette.

---

## Risks & Mitigations
- **Risk:** `ImageViewerActivity` dialogs (`ImageSaveDialog`, `ImageEditDiscardDialog`, `PopupWindow`) might rely on Material/UFM theme attributes from `Theme.UltimateFileManager` if `ThemeHelper.applyTheme(this)` is removed.
  - **Mitigation:** Have `Theme.UFM.ImageViewer` inherit from `Theme.UFM.Player` (or `Base.Theme.UltimateFileManager` dark attributes) so all UFM/Material attributes remain defined while `windowBackground` is guaranteed `#FF0D0D1A`, and keep `window.setBackgroundDrawable(ColorDrawable(0xFF0D0D1A.toInt()))`.
- **Risk:** Calling `setImageDimensions()` synchronously when `imageView.width == 0` (before first layout) could skip `fitImageToView()`.
  - **Mitigation:** `ImageZoomGestureController.setImageDimensions()` stores `imageWidth`/`imageHeight` *before* calling `fitImageToView()`, and `PageViewHolder`'s `OnLayoutChangeListener` calls `zoomController?.fitImageToView()` as soon as the view gets non-zero dimensions — before the first draw pass.
- **Risk:** `IconCustomizationManager.loadCustomBitmap` on a cache miss could do a small disk read if called on the main thread during `FolderIconDialogHelper.updatePreview()`.
  - **Mitigation:** In `CustomFolderIconManager.applyToImageView`, `composeBitmap` already runs on `bgScope` (`Dispatchers.IO`) on cache miss. In `FolderIconDialogHelper`, `IconCustomizationManager`'s `bitmapCache` is already warm from the browser that launched the dialog, and `loadCustomBitmap` decodes small bounded icons (`<= 128px`).
- **Risk:** Shared `ImageViewerLoader` holding memory cache after closing viewer.
  - **Mitigation:** Coil 3's default bounded LRU memory cache automatically evicts under memory pressure and trims on `onTrimMemory`, using `applicationContext` with zero Activity references.
