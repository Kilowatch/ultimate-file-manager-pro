# Code Review: Custom Per-Folder Icons

## Summary
Audited all 6 newly created files and all 13 modified integration files across Core/UI, Adapters, all 4 Browser containers, Toolbar/Icon registration, and Settings Backup/Restore. **Zero Critical issues** were found, and no concrete Activity casts exist in either Fragment. **8 Major**, **16 Minor**, and **10 Suggestions** were identified and are all approved for immediate fix prior to `T021`.

## Findings

### 🔴 Critical
*(None)*

### 🟠 Major
1. **[ToolbarIconsActivity.kt:160, 177-265, 456-480]** `KEY_CHANGE_FOLDER_ICON` is added to `getSections()` without disabling Quick Bar pinning — `mapPrefKeyToQuickAction` falls through to raw pref key and `getQuickActionDef` falls back to `"More"`. *Fix: Add `allowQuickBar: Boolean = true` to `ToolbarItem`, set `allowQuickBar = false` on `KEY_CHANGE_FOLDER_ICON`, hide `btnQuickBarToggle` when `!item.allowQuickBar`, and defensively map `KEY_CHANGE_FOLDER_ICON`/`ACTION_CHANGE_FOLDER_ICON`.*
2. **[SettingsBackupManager.kt:842, 1063-1089]** `icon_files` restores all entries unconditionally (even when `custom_folder_icons_prefs` is deselected), does not restrict prefixes to known icon directories, and only calls `CustomFolderIconManager.clearCache()` inside `if (iconFilesObj != null)`. *Fix: Hoist `selectedPrefIds`, whitelist `tile_icons/`, `custom_icons/`, `folder_icons/` gated by matching pref selection, and always invalidate `CustomFolderIconManager.clearCache()` when `custom_folder_icons_prefs` is restored.*
3. **[FileBrowserActivity.kt / FileBrowserFragment.kt / NetworkBrowserActivity.kt / NetworkBrowserFragment.kt]** `pendingFolderIconKeys` / `pendingFolderIconLabel` are lost on configuration change / process death while the image picker is open. *Fix: Save and restore them via `onSaveInstanceState` / `savedInstanceState` across all 4 browsers.*
4. **[CustomFolderIconManager.kt:256-267, 497-504, 518-562]** `applyToImageView()` and `applyTvFocusState()` decode/compose synchronously on the main thread during cache misses. *Fix: On cache miss, show fallback immediately and load/compose asynchronously on `Dispatchers.IO`, checking `tag_custom_folder_key` before posting to the `ImageView`.*
5. **[CustomFolderIconManager.kt:384-419; FolderIconDialogHelper.kt:183, 204]** `saveAndApply()` and `resetFolders()` run PNG compression, hashing, rename, and orphan cleanup synchronously on the main thread while holding `synchronized(this)`. *Fix: Convert to `suspend` functions on `Dispatchers.IO`, move orphan file deletion outside the lock, and disable action buttons while running.*
6. **[CustomFolderIconManager.kt:393-403, 459]** Unchecked `compress()` / `renameTo()` return values and leaked `.tmp_*.png` files on error. *Fix: Compress to `ByteArrayOutputStream`, check `renameTo()` (fallback copy+delete or return `false`), and always clean up temp file in `finally`.*
7. **[dialog_folder_icon_tv.xml:294-298]** `btnReset` hardcodes `android:textColor="@android:color/white"`, making it unreadable in Light Mode when unfocused. *Fix: Use `@color/selector_tv_danger_button_text`.*
8. **[FolderIconDialogHelper.kt:219-231]** In-flight `decodeSourceBitmap()` coroutine is not cancelled on dialog dismiss, and raw dialog loses state on rotation. *Fix: Cancel `decodeJob` in `setOnDismissListener`.*

### 🟡 Minor
1. **[FileAdapter.kt:1526-1534; NetworkFileAdapter.kt:1167-1175]** TV focus tint mismatch when a customized folder is rebound while already focused. *Fix: Pass `focusFillText(context)` when `isTv && itemView.hasFocus()`.*
2. **[FileBrowserFragment.kt:4103-4123; NetworkBrowserFragment.kt:2759-2779]** Missing `isAdded && view != null` and `::fileAdapter.isInitialized` guards before accessing `viewLifecycleOwner` / `fileAdapter`. *Fix: Add explicit guards.*
3. **[CustomFolderIconManager.kt:331]** ICO size check (`MAX_ICO_BYTES`) happens after `file.readBytes()`. *Fix: Check `file.length() > MAX_ICO_BYTES` before reading.*
4. **[CustomFolderIconManager.kt:366]** ICO DIB decoder truncates odd `biHeight`. *Fix: Reject `rawHeight <= 0 || rawHeight % 2 != 0`.*
5. **[CustomFolderIconManager.kt:330-355]** ICO decoder lacks fallback across entries and copies PNG slice. *Fix: Sort entries best-first and try each using `(bytes, offset, size)`.*
6. **[CustomFolderIconManager.kt:207, 265, 304, 323, 353, 417]** Silent exception swallowing with no logging. *Fix: Log with `Log.w(TAG, ...)` (keeping `FolderIconUtils` free of `Log`).*
7. **[CustomFolderIconManager.kt:183]** `mkdirs()` runs on every `iconsDir()` call. *Fix: Create directory only on write paths.*
8. **[CustomFolderIconManager.kt:180-181, 262]** `LruCache` sized by entry count instead of bytes, and `loadStoredBitmap()` lacks `inSampleSize` bounds. *Fix: Override `sizeOf()` by byte count and bound disk decoding to `MAX_ICON_PX`.*
9. **[FolderIconDialogHelper.kt:246; dialog_folder_icon_tv.xml:37, 134, 182, 228]** Unfocused TV mode icons hardcode `R.color.tv_accent` instead of `ColorblindPalette.focusAccent(ctx)` / `?attr/ufmFocusAccent`. *Fix: Use `ColorblindPalette.focusAccent(context)` and `?attr/ufmFocusAccent`.*
10. **[FolderIconDialogHelper.kt:81]** Synchronous `loadStoredBitmap()` before `dialog.show()`. *Fix: Load asynchronously on `Dispatchers.IO` or use cached bitmap only.*
11. **[FolderIconDialogHelper.kt:218]** `btnApply.alpha` not updated to `0.55f` while decoding. *Fix: Reuse `setApplyEnabled(enabled)` helper.*
12. **[dialog_folder_icon.xml:67, 118, 173, 228]** `bg_reindex_option_card` uses `#0D000000` default fill (subtle on dark glass). *Fix: Acceptable for existing card standard; ensure clear selected stroke/fill via `isSelected`.*
13. **[dialog_folder_icon_tv.xml:5]** Fixed `700dp` root width may clip on 720p TVs. *Fix: Use `match_parent` on root (standard dialog window constrains width).*
14. **[dialog_folder_icon.xml:101, 290, 306, 322; dialog_folder_icon_tv.xml:108, 279, 292, 302]** Fixed button heights dip below 48dp / may clip large fonts. *Fix: Use `wrap_content` + `minHeight="48dp"` (mobile) / `52dp` (TV).*

### 🔵 Suggestions
1. **[CustomFolderIconManager.kt:312-316, 338-342]** Extract `computeSampleSize(width, height, maxSizePx): Int`.
2. **[CustomFolderIconManager.kt:393-398]** Compress to `ByteArrayOutputStream` to hash before writing once.
3. **[CustomFolderIconManager.kt:202]** Use `optString("mode", "")` instead of `null`.
4. **[CustomFolderIconManager.kt:370-377]** Sort ICO entries helper in `FolderIconUtils`.
5. **[FolderIconDialogHelper.kt:152-165]** Set `AccessibilityDelegate` / `stateDescription` on mode cards for TalkBack selection state.
6. **[dialog_folder_icon.xml:88; dialog_folder_icon_tv.xml:95]** Add `contentDescription` to `progressDecode`.
7. **[FileBrowserActivity.kt / FileBrowserFragment.kt / NetworkBrowserActivity.kt / NetworkBrowserFragment.kt]** Keep `onApplied` refresh clean (and safe across all containers).

## Checklist Coverage
- **Clean:** No Critical crashes, no Activity casts in Fragments, R8 keep rules clean, `ic_folder_custom.xml` and `ids.xml` clean, Icon Customization & Icon Pack registrations complete, `StorageBrowserActivity` `isPickerLocalOnly` filtering clean, `NetworkFileAdapter.share` updates clean.
- **Findings addressed:** All Major, Minor, and Suggestion items queued for immediate fix per user approval.

## Verdict
**Approved — follow-up `/review` pass completed with 0 Critical, 0 Major, and 3 Minor items, all fixed** (in-place ViewHolder tag resets in `FileAdapter`/`NetworkFileAdapter`, `tag_custom_folder_tint` async TV focus race guard in `CustomFolderIconManager`, and `.png` + `<= 1 MB` restore validation in `SettingsBackupManager`).
