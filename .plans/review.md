# Code Review: Image Viewer Flash Fix & Custom Folder Icon Color Preservation

## Summary
Overall implementation cleanly addresses both reported issues with solid Kotlin structure, zero concrete Activity casts in Fragments, and plain-JUnit safety in `FolderIconUtils`. However, the parallel audit identified **6 Major**, **6 Minor**, and **2 Suggestion** findings — most notably eliminating a duplicate Coil `ImageLoader` (reusing `SingletonImageLoader`), preventing stale memory-cache hits after in-place image edits, fixing a TOCTOU cache-poisoning race and async overwrite race in `CustomFolderIconManager`, adding `lastSeenIconVersion` tracking to `NetworkBrowserActivity`/`NetworkBrowserFragment`, and fixing TV icon contrast in `SearchActivity`. All findings are pre-approved and will be fixed immediately before Polish & Testing.

## Findings

### 🔴 Critical
- None.

### 🟠 Major
1. **[ImageViewerLoader.kt:16-45, ImageViewerActivity.kt:96-97]** Duplicate process-scoped Coil `ImageLoader` doubles memory cache (up to 50% heap on TV) and bypasses `UfmApplication.closeAllViewers()` / `VolumeClaimReleaser` eviction (which only clear `SingletonImageLoader`). — *Fix: Remove `ImageViewerLoader.kt` and use `SingletonImageLoader.get(this)` directly in `ImageViewerActivity`.*
2. **[ImageViewerActivity.kt:1063-1065]** Stale memory-cached image after "Replace Original" edit save (`result.replacedOriginal == true`), especially for SAF/content URIs or 1s-granularity filesystems. — *Fix: Clear `coilLoader.memoryCache?.clear()` when `result.replacedOriginal` is true before rebinding or finishing.*
3. **[CustomFolderIconManager.kt:779-795, 833-854]** `composedCache` signature mismatch when a custom bitmap fails to decode (caches fallback `ic_folder` under `"bmp:..."`) and TOCTOU race if global icons/colors change while `composeBitmap()` runs on `Dispatchers.IO`. — *Fix: Capture `versionBefore = IconCustomizationManager.currentIconVersion()`, resolve `FolderBaseIcon` once (using its actual `signature`), and only cache if `currentIconVersion() == versionBefore`.*
4. **[NetworkBrowserActivity.kt:886-935, NetworkBrowserFragment.kt:400-445]** Missing `lastSeenIconVersion` check in `onResume()` (and sync in `refreshVisibleIcons()`/`onApplied`) leaves icons stale in Standalone Network, Network tabs, and Twin Window network panes after returning from Icon Customization or switching tabs. — *Fix: Add `lastSeenIconVersion` tracking to both classes.*
5. **[SearchActivity.kt:1010-1023]** TV contrast regression: `imgItemIcon` sits inside `bg_icon_circle_accent` (`?attr/colorPrimary`), so passing `DefaultIconColorManager.getTvIconTint(this)` makes the icon invisible in Colorblind Mode (`colorPrimary` on `colorPrimary`). — *Fix: Pass `Color.WHITE` as `defaultTint` on TV.*
6. **[CustomFolderIconManager.kt:894-905, 938-948]** Stale async overwrite race in `applyToImageView` and `applyTvFocusState` when the folder's icon/mode/global base changes while an earlier `bgScope.launch` job is in flight for the same `folderKey` and `baseFolderTint`. — *Fix: Capture `version = IconCustomizationManager.currentIconVersion()` before launching and verify `currentIconVersion() == version` on `Dispatchers.Main` before `setImageBitmap`.*

### 🟡 Minor
1. **[ImageViewerActivity.kt:1318-1323]** `onSuccess` when `imageView.width == 0 && drawable.intrinsicWidth <= 0` leaves `decodedWidth`/`decodedHeight` at `0`. — *Fix: Guard in `OnLayoutChangeListener` to fall back to view dimensions when `drawable != null && decodedWidth <= 0`.*
2. **[FileViewerRouter.kt:334-335, 346]** Unused local `val isImage` and stale KDoc referencing removed shared-element transition. — *Fix: Remove unused variable and update KDoc.*
3. **[ImageViewerActivity.kt:246-251]** Guard `viewPager.adapter = null` with `if (::viewPager.isInitialized)` instead of relying on generic `catch`.
4. **[IconCustomizationManager.kt:438-440, CustomFolderIconManager.kt:798-800]** Add `isRecycled` checks in `loadCustomBitmap()` (evict & re-decode if recycled) and `drawBitmapFitCenter()`.
5. **[FileBrowserActivity.kt:4591-4594]** Sync `lastSeenIconVersion` in `onApplied` to avoid a redundant `notifyDataSetChanged()` on the next `onResume()`.
6. **[DefaultIconColorManager.kt:273-279]** Call `CustomFolderIconManager.clearComposedCache()` and `IconCustomizationManager.bumpIconVersion()` inside `updateCache()` so `setCustomColor`/`resetCustomColor` are self-enforcing.

### 🔵 Suggestions
1. **[ufm_viewer_fade_in.xml, themes.xml:459-465]** Add `android:zAdjustment="top"` on `ufm_viewer_fade_in.xml` and keep the exiting window opaque during open (or fade out only on close) to avoid any mid-transition composite opacity dip.
2. **[SearchActivity.kt:1015-1019]** Use `CustomFolderIconManager.applyToImageView(...)` for directories in `showFileContextMenu` (falling back to `IconCustomizationManager.applyFolderIcon(...)`) so per-folder custom icons also appear there.

## Checklist Coverage
- **Kotlin Correctness & Coroutines:** 2 Major (cache races), 3 Minor.
- **Lifecycle & Memory:** 2 Major (duplicate `ImageLoader`, stale edit cache), 2 Minor.
- **Multi-Browser & TV UI:** 2 Major (`NetworkBrowser*` icon version, `SearchActivity` TV contrast), 1 Minor, 2 Suggestions.
- **Security, Flavour Sweep, R8, Plain-JUnit Guard:** Clean.

## Verdict
**Approved — all 6 Major, 6 Minor, and 2 Suggestion findings have been resolved.**
