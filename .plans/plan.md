# Implementation Plan: Custom Per-Folder Icons

## Goals
Implement per-folder custom icons across Mobile and Android TV (Standalone, Tabbed, and Twin Window modes for Local, SAF, Network, and Cloud folders), satisfying all requirements in `.plans/spec.md`:
- Triggered **only** from the **Tools** menu after long-pressing one or more folders (hidden for files or mixed file+folder selections; not added as a Floating Quick Action Bar button).
- Three display modes with live preview:
  1. **Replace Entire Icon** (`REPLACE`)
  2. **Overlay at Bottom-Right** (`OVERLAY_BOTTOM_RIGHT`)
  3. **Centered Inside Folder** (`CENTERED_CARD` — layered white front card with offset backing card peeking from behind top-right, matching `images/a.jpeg`)
- Image/icon selection via UFM's existing internal browser (`EXTRA_PICKER_MODE` + `EXTRA_PICKER_EXTENSIONS`), accepting `PNG`, `JPG/JPEG`, `WebP`, `GIF` (first frame), `SVG`, and `ICO`.
- New custom vector icon `ic_folder_custom.xml` registered across UFM's icon customization, icon pack export, and Toolbar Icons settings.
- Internal downscaled image storage (`filesDir/folder_icons/`), automatic cleanup of unreferenced images on reset, and full integration with `SettingsBackupManager` (including base64 `icon_files` export/restore).
- Full Android TV D-pad 3-state compliance (yellow focus + dark text/icons, accent-tinted 2dp border when selected/checked unfocused, frosted glass + crisp white text/icons unfocused) and Colorblind Palette support.
- Zero new third-party dependencies (reuses existing Coil 3.4.0 `SvgDecoder`/`GifDecoder` + lightweight pure-Kotlin ICO decoder).

---

## Architecture Overview

```
Long-press folder(s) (no files)
  └─▶ Tools Menu (FileToolsBottomSheet on Mobile / TvSelectionActionPartitioner on TV)
        └─▶ "Change Folder Icon" (ACTION_CHANGE_FOLDER_ICON, guarded by KEY_CHANGE_FOLDER_ICON & all { it.isDirectory })
              └─▶ FolderIconDialogHelper.show(...)
                    ├── Mobile: dialog_folder_icon.xml (UFMStandard glass dialog)
                    ├── TV:     dialog_folder_icon_tv.xml (UFMStandard 700dp glass dialog, 3-state cards)
                    ├── Live Preview (uses CustomFolderIconManager.composePreviewDrawable)
                    ├── Mode cards: Replace | Bottom-Right Overlay | Centered Inside Folder
                    ├── "Choose Image" → caller's ActivityResultLauncher → StorageBrowserActivity
                    │     (EXTRA_PICKER_MODE=true, EXTRA_PICKER_EXTENSIONS="png,jpg,jpeg,webp,gif,svg,ico")
                    ├── "Reset to Default" (visible if any selected folder has a custom icon)
                    └── "Apply" → CustomFolderIconManager.applyToFolders(...)
                                    ├─ Decodes & downscales image (max 256×256) to filesDir/folder_icons/<id>.png
                                    ├─ Saves folderKey → FolderIconEntry(fileName, mode) in custom_folder_icons_prefs
                                    ├─ Clears memory caches & triggers adapter.notifyDataSetChanged()
                                    └─ On Reset: removes entries & deletes orphaned PNG files
```

### Key Architectural Decisions
1. **Zero new dependencies:**
   - PNG, JPG/JPEG, WebP, GIF (first frame), and SVG are decoded using UFM's already-configured singleton Coil `ImageLoader` (`UfmApplication.kt:222–242`, which registers `AnimatedImageDecoder`/`GifDecoder`, `SvgDecoder`, `SvgzDecoder`, etc.) on `Dispatchers.IO`.
   - ICO decoding reuses a focused pure-Kotlin ICO parser supporting embedded PNG frames (common in modern `.ico` files) and uncompressed 24/32-bit BMP/DIB frames (selecting the largest frame up to 256px).
2. **No extra ImageViews in `item_file*.xml`:**
   - `CustomFolderIconManager` composites the final `Drawable`/`Bitmap` for `OVERLAY_BOTTOM_RIGHT` and `CENTERED_CARD` in memory and caches it in an `LruCache<String, Bitmap>` keyed by `"$imageFileName|$mode|$baseFolderTint|$sizePx"`.
   - Works identically across all 5 shared item layouts (`item_file`, `item_file_compact`, `item_file_grid`, `item_file_grid_overlay`, `item_file_tv`) with zero layout inflation overhead.
3. **Tools-only entry point (per user clarification):**
   - Registered in `ToolbarIconsPreferenceManager` (`KEY_CHANGE_FOLDER_ICON`, `ACTION_CHANGE_FOLDER_ICON`) and `ToolbarIconsActivity` (so users can toggle it on/off in Settings).
   - Added to `buildSelectionToolActions(forTv)` across all 4 browsers **only** when `count > 0 && selected.all { it.isDirectory } && pm.isIconEnabled(ctx, pm.KEY_CHANGE_FOLDER_ICON)`.
   - **Not** added as a button in `FloatingQuickActionBar` (`bindSelection` / `DEFAULT_QUICK_BAR_ITEMS`), so it appears strictly inside the Tools menu.
   - Allowed on read-only network shares because icons are stored internally inside UFM and never written to the remote share.
4. **Fragment safety & Twin Window compatibility:**
   - Zero Activity casts inside `FileBrowserFragment` or `NetworkBrowserFragment`.
   - Each browser holds its own `ActivityResultLauncher<Intent>` and passes a `launchPicker: (Intent) -> Unit` callback into `FolderIconDialogHelper`.
   - Execution is fully self-contained within the active pane in Twin Window mode.
5. **TV focus tinting guard:**
   - Both `FileAdapter.kt` and `NetworkFileAdapter.kt` currently overwrite `imgIcon.imageTintList` with `blackCsl` on TV focus when `!isThumbnail`.
   - Tagging `imgIcon` with `R.id.tag_custom_folder_icon = true` when a custom folder icon is bound ensures `setOnFocusChangeListener` does **not** flatten custom images/badges into solid black silhouettes. For `OVERLAY_BOTTOM_RIGHT` and `CENTERED_CARD`, the base folder silhouette re-composes cleanly with the focused dark tint (or remains legible against the yellow focus highlight) while keeping the custom image/card crisp and untinted.
6. **Relative filenames for bulletproof Backup/Restore:**
   - `custom_folder_icons_prefs` stores only the filename (e.g. `"f_<sha256_prefix>.png"`) relative to `filesDir/folder_icons/`.
   - `SettingsBackupManager` exports `filesDir/folder_icons/*.png` inside the existing `icon_files` base64 JSON block and restores them with the existing canonical-path traversal guard — zero absolute-path drift across devices.

---

## Files to Create

### 1. `app/src/main/java/za/kilowatch/ultimatefilemanager/settings/CustomFolderIconManager.kt`
- **What:** Core manager for storing, caching, decoding, composing, and cleaning up per-folder custom icons.
- **Key details:**
  - `enum class FolderIconMode { REPLACE, OVERLAY_BOTTOM_RIGHT, CENTERED_CARD }`
  - `data class FolderIconEntry(val fileName: String, val mode: FolderIconMode)`
  - Prefs: `PREFS_NAME = "custom_folder_icons_prefs"`, `KEY_ENTRIES = "folder_icon_entries"` (JSON map of `folderKey -> {"file": fileName, "mode": mode.name}`), `ICON_DIR = "folder_icons"`.
  - Folder key builders:
    - `localFolderKey(path: String): String = "local:${path.trimEnd('/')}"`
    - `networkFolderKey(shareId: String, remotePath: String): String = "net:$shareId:${remotePath.trimEnd('/')}"` *(for SMB `isServerMode`, `folder.path` already includes the leading share segment so keys stay unique across shares).*
  - Public API:
    - `getEntry(context: Context, folderKey: String): FolderIconEntry?`
    - `hasAnyCustomIcon(context: Context, folderKeys: Collection<String>): Boolean`
    - `decodeSourceBitmap(context: Context, sourcePath: String, maxSizePx: Int = 256): Bitmap?` *(suspending on `Dispatchers.IO`; handles PNG/JPG/WebP/GIF-first-frame/SVG via Coil `SingletonImageLoader`, and ICO via internal pure-Kotlin decoder supporting embedded PNG + 24/32-bit DIB BMP frames; rejects empty/corrupt/oversized files safely)*
    - `saveAndApply(context: Context, folderKeys: Collection<String>, sourceBitmap: Bitmap, mode: FolderIconMode): Boolean` *(compresses to PNG in `filesDir/folder_icons/<hash>.png` capped at 256px & <1 MB, deduplicating identical hashes, updates prefs, clears caches)*
    - `updateMode(context: Context, folderKeys: Collection<String>, mode: FolderIconMode)` *(changes mode for already-customized folders without requiring re-picking an image)*
    - `resetFolders(context: Context, folderKeys: Collection<String>)` *(removes entries, deletes unreferenced PNG files in `filesDir/folder_icons/`, clears caches)*
    - `composeBitmap(context: Context, customBitmap: Bitmap, mode: FolderIconMode, baseFolderTint: Int, sizePx: Int = 128): Bitmap`
      - `REPLACE`: fits `customBitmap` preserving aspect ratio inside `sizePx × sizePx`.
      - `OVERLAY_BOTTOM_RIGHT`: renders the standard folder drawable (from `IconCustomizationManager` / `R.drawable.ic_folder`) tinted with `baseFolderTint`, then draws `customBitmap` inside a bottom-right badge (~46% of canvas) with a subtle rounded backing pill/border for crisp separation.
      - `CENTERED_CARD`: renders the standard folder drawable tinted with `baseFolderTint`, then draws a layered card frame centered on the folder body (matching `images/a.jpeg`): a softer, slightly offset translucent backing card peeking from behind the top-right corner, a crisp white front card with subtle border/shadow, and `customBitmap` centered with clean padding inside the front card.
    - `applyToImageView(context: Context, imageView: ImageView, folderKey: String, baseFolderTint: Int, fallbackApply: () -> Unit): Boolean` *(checks entry; if present, binds cached composed bitmap synchronously or loads async with tag guard, sets `imageTintList = null`, sets `scaleType = FIT_CENTER`, tags `R.id.tag_custom_folder_icon = true`; returns `true` when custom icon applied, `false` otherwise)*
    - `clearCache()` *(called after restore or icon customization changes)*
  - **Memory caches:** `rawBitmapCache: LruCache<String, Bitmap>(64)` and `composedCache: LruCache<String, Bitmap>(96)`.
  - **Note:** Keep pure key/ICO/mode helpers free of `android.util.Log` where unit-tested so plain JUnit tests run cleanly without `isReturnDefaultValues = true`.

### 2. `app/src/main/java/za/kilowatch/ultimatefilemanager/settings/FolderIconDialogHelper.kt`
- **What:** Shared UFMStandard dialog controller for Mobile and Android TV.
- **Key details:**
  - Single entry point:
    ```kotlin
    fun show(
        context: Context,
        lifecycleOwner: LifecycleOwner,
        folderKeys: List<String>,
        folderDisplayLabel: String, // e.g. folder name or "3 folders"
        initialSourcePath: String? = null,
        onLaunchImagePicker: (Intent) -> Unit,
        onApplied: () -> Unit
    )
    ```
  - Chooses `R.layout.dialog_folder_icon_tv` when `DeviceUtils.isTvDevice(context)` else `R.layout.dialog_folder_icon`.
  - Uses `MaterialAlertDialogBuilder(context, R.style.UFM_Dialog).setView(view).create()` and `window?.setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))` with embedded buttons (no `.setPositiveButton()` / `.setNegativeButton()`).
  - Binds the 3 glass option cards (`cardModeReplace`, `cardModeOverlay`, `cardModeCentered`), keeping `isSelected` / `isChecked` in sync so TV displays the accent-tinted 2dp border when unfocused and yellow fill + dark text when focused.
  - Updates `imgPreview` live via `CustomFolderIconManager.composeBitmap(...)` whenever mode or selected image changes.
  - Shows `btnReset` only when `CustomFolderIconManager.hasAnyCustomIcon(context, folderKeys)` is `true`.
  - **Re-entry after picking image:** Caller's `ActivityResultLauncher` callback receives `RESULT_SELECTED_PATH` (or `RESULT_SELECTED_LOCAL_PATH`) and re-opens `FolderIconDialogHelper.show(...)` with `initialSourcePath = pickedPath` (or updates the active dialog's preview state directly if kept via a lightweight handle), decoding asynchronously on `Dispatchers.IO` and showing a clear error toast/inline message if the file is unsupported, empty, or corrupted.
  - **Single-image picker Intent:**
    ```kotlin
    Intent(context, StorageBrowserActivity::class.java).apply {
        putExtra(FileBrowserActivity.EXTRA_PICKER_MODE, true)
        putExtra(FileBrowserActivity.EXTRA_PICKER_EXTENSIONS, "png,jpg,jpeg,webp,gif,svg,ico")
    }
    ```
    *(Also note: optional `FileBrowserActivity.EXTRA_PICKER_LOCAL_ONLY = true` so `StorageBrowserActivity` hides remote Network/Cloud tiles during this picker per FR-11.)*

### 3. `app/src/main/res/drawable/ic_folder_custom.xml`
- **What:** New 24×24dp Material-style vector icon depicting a folder with a small image/badge mark in the bottom-right corner, matching `ic_folder.xml` visual weight and tinting behavior (`?attr/colorControlNormal` / `#FFFFFF` path fill).

### 4. `app/src/main/res/layout/dialog_folder_icon.xml`
- **What:** Mobile UFMStandard glass dialog (`bg_dialog_glass`, 24dp padding, vertical `NestedScrollView` with `scrollbars="vertical"`, `fadeScrollbars="true"`, `fillViewport="true"`).
- **Contents:** Header (icon badge + title + folder label subtitle), live preview container (`72dp × 72dp` centered), **Choose Image** button, 3 glass option cards (`bg_reindex_option_card` with mini icon, bold title, concise subtitle — **Replace Entire Icon**, **Overlay at Bottom-Right**, **Centered Inside Folder**), inline error text (gone by default), and stacked embedded buttons: **Apply** (primary filled `MaterialButton`), **Reset to Default** (outlined/danger, conditional), **Cancel** (text button).

### 5. `app/src/main/res/layout/dialog_folder_icon_tv.xml`
- **What:** TV UFMStandard glass dialog (`bg_dialog_glass`, 700dp width, 32dp padding, `NestedScrollView` with `scrollbars="vertical"`, `fadeScrollbars="true"`, `fillViewport="true"`).
- **TV 3-State Compliance:**
  - All 3 mode option cards use `@drawable/selector_tv_item_row` (yellow focus + marker bar, accent-tinted surface + 2dp accent border when `state_selected`/`state_checked` unfocused, frosted glass + border unfocused).
  - **Choose Image**, **Apply**, **Reset to Default**, **Cancel** use `@drawable/selector_tv_button_yellow` / `@drawable/selector_tv_button` / `@drawable/selector_tv_button_danger` with `app:backgroundTint="@null"` and `@color/tv_button_text_selector` (white text on unfocused frosted glass, dark text on yellow focus).
  - Logical top-to-bottom D-pad focus order starting on **Choose Image** (or **Apply** if image already selected).

### 6. `app/src/main/res/values/ids.xml` (or append to existing)
- **What:** Add `<item name="tag_custom_folder_icon" type="id" />` and `<item name="tag_custom_folder_key" type="id" />` for safe adapter ViewHolder tagging.

### 7. Unit Test: `app/src/test/java/za/kilowatch/ultimatefilemanager/settings/CustomFolderIconManagerTest.kt`
- **What:** Plain JUnit tests for folder key normalization (`localFolderKey`, `networkFolderKey`, SMB server-mode path uniqueness), `FolderIconMode` enum parsing/fallback, and ICO binary header/frame parsing edge cases (empty, truncated, invalid magic, valid PNG-in-ICO header).

---

## Files to Modify

### Adapters & ViewHolder Tagging
1. **`app/src/main/java/za/kilowatch/ultimatefilemanager/storage/FileAdapter.kt`**
   - In `FileViewHolder.bind()` directory branch (around L1503–1515): check `CustomFolderIconManager.applyToImageView(context, imgIcon, localFolderKey(file.absolutePath), tintColor) { IconCustomizationManager.applyFolderIcon(...) }`.
   - In `FileViewHolder.recycle()` (L1085–1100): clear `tag_custom_folder_icon` and `tag_custom_folder_key`.
   - In `itemView.setOnFocusChangeListener` (L1859–1904): skip overwriting `imgIcon.imageTintList` when `imgIcon.getTag(R.id.tag_custom_folder_icon) == true` (and if the mode is `OVERLAY_BOTTOM_RIGHT` or `CENTERED_CARD`, re-compose the folder silhouette tint cleanly using `focusFillText(ctx)` on focus and `accentCsl` on blur so the base folder remains sharp on yellow focus while the custom image stays untinted).

2. **`app/src/main/java/za/kilowatch/ultimatefilemanager/network/NetworkFileAdapter.kt`**
   - Accept optional `shareId: String = ""` (or callback/setter so `NetworkBrowserActivity` and `NetworkBrowserFragment` provide the active `share.id`).
   - In `ViewHolder.bind()` regular network folder branch (L1155–1177): check `CustomFolderIconManager.applyToImageView(context, imgIcon, networkFolderKey(shareId, file.path), iconTintColor) { IconCustomizationManager.applyFolderIcon(...) }`.
   - In `ViewHolder.unbind()` (L714–716): clear `tag_custom_folder_icon` and `tag_custom_folder_key`.
   - In `itemView.setOnFocusChangeListener` (L1265–1306): same TV focus guard as `FileAdapter.kt`.

### All 4 Browsers (Synchronized Tools Action + Image Picker Launcher)
3. **`app/src/main/java/za/kilowatch/ultimatefilemanager/storage/FileBrowserActivity.kt`**
   - Add `const val EXTRA_PICKER_LOCAL_ONLY = "extra_picker_local_only"` in companion object (L443–461).
   - Register `folderIconImagePickerLauncher` via `registerForActivityResult(ActivityResultContracts.StartActivityForResult())`.
   - In `buildSelectionToolActions(forTv)` (around L3507, next to `ACTION_DELETE_RULES`):
     ```kotlin
     if (count > 0 && selected.all { it.isDirectory } && pm.isIconEnabled(this, pm.KEY_CHANGE_FOLDER_ICON)) {
         items.add(
             FileToolsBottomSheet.ActionItem(
                 id = pm.ACTION_CHANGE_FOLDER_ICON,
                 label = getString(R.string.action_change_folder_icon),
                 defaultIconRes = R.drawable.ic_folder_custom,
                 customIconId = "toolbar_change_folder_icon"
             ) { openChangeFolderIconDialog(selected) }
         )
     }
     ```
   - Implement `openChangeFolderIconDialog(selected: List<File>, initialSourcePath: String? = null)` calling `FolderIconDialogHelper.show(...)` and refreshing adapter on apply/reset.
   - **Do NOT** add to `FloatingQuickActionBar` buttons.

4. **`app/src/main/java/za/kilowatch/ultimatefilemanager/storage/FileBrowserFragment.kt`**
   - Register `folderIconImagePickerLauncher` on the Fragment.
   - Add `ACTION_CHANGE_FOLDER_ICON` inside `buildSelectionToolActions(forTv)` (around L2157) with identical folder-only guard (`count > 0 && selected.all { it.isDirectory } && pm.isIconEnabled(context, pm.KEY_CHANGE_FOLDER_ICON)`).
   - Implement self-contained `openChangeFolderIconDialog(selected, initialSourcePath)` using `requireContext()`, `viewLifecycleOwner`, and Fragment's launcher (**no Activity casts**, works cleanly inside Tabbed and Twin Window modes).

5. **`app/src/main/java/za/kilowatch/ultimatefilemanager/network/NetworkBrowserActivity.kt`**
   - Pass `share.id` to `NetworkFileAdapter`.
   - Register `folderIconImagePickerLauncher`.
   - Add `ACTION_CHANGE_FOLDER_ICON` inside `buildSelectionToolActions(forTv)` (around L3422) with guard `count > 0 && selected.all { it.isDirectory } && pm.isIconEnabled(this, pm.KEY_CHANGE_FOLDER_ICON)` *(no `!share.readOnly` gate — custom icons are stored locally in UFM)*.
   - Implement `openChangeFolderIconDialog(selected, initialSourcePath)` using `CustomFolderIconManager.networkFolderKey(share.id, folder.path)`.

6. **`app/src/main/java/za/kilowatch/ultimatefilemanager/network/NetworkBrowserFragment.kt`**
   - Pass `share.id` to `NetworkFileAdapter`.
   - Register `folderIconImagePickerLauncher` on the Fragment.
   - Add `ACTION_CHANGE_FOLDER_ICON` inside `buildSelectionToolActions(forTv)` (around L1998) with identical guard (`no !share.readOnly` gate, **no Activity casts**).
   - Implement self-contained `openChangeFolderIconDialog(selected, initialSourcePath)`.

7. **`app/src/main/java/za/kilowatch/ultimatefilemanager/storage/StorageBrowserActivity.kt`**
   - In picker-mode setup (around L1417–1420, L4015–4016): forward `FileBrowserActivity.EXTRA_PICKER_LOCAL_ONLY` when present, and hide remote Network/Cloud tiles while `EXTRA_PICKER_LOCAL_ONLY` is true so image picking browses local/SAF storage only (FR-11).

### Registration Checklists (Icon, Toolbar Action, Backup, Strings)
8. **`app/src/main/java/za/kilowatch/ultimatefilemanager/settings/ToolbarIconsPreferenceManager.kt`**
   - Add `const val KEY_CHANGE_FOLDER_ICON = "pref_icon_change_folder_icon"` (default enabled `true`).
   - Add `const val ACTION_CHANGE_FOLDER_ICON = "change_folder_icon"`.
   - Do **NOT** add to `DEFAULT_QUICK_BAR_ITEMS`.

9. **`app/src/main/java/za/kilowatch/ultimatefilemanager/settings/ToolbarIconsActivity.kt`**
   - Add `ToolbarItem` in `getSections()` under `toolbar_section_tools_media` so users can toggle **Change Folder Icon** visibility inside the Tools menu.
   - Note: Keep it out of the Quick Action Bar pin list (or skip adding to `getQuickActionDef` / `mapPrefKeyToQuickAction` if `ToolbarIconsActivity` separates Tools-only toggles from Quick Bar pins — verify during implementation).

10. **`app/src/main/java/za/kilowatch/ultimatefilemanager/settings/IconCustomizationManager.kt`**
    - Add `R.drawable.ic_folder_custom` to `ALL_BUILTIN_ICONS` under `// Toolbar / Actions`.

11. **`app/src/main/java/za/kilowatch/ultimatefilemanager/settings/IconCustomizationActivity.kt`**
    - Add `IconItemData("toolbar_change_folder_icon", getString(R.string.icon_toolbar_change_folder_icon), R.drawable.ic_folder_custom, emptyList())` inside `buildToolbarIcons()`.

12. **`app/src/main/java/za/kilowatch/ultimatefilemanager/settings/IconPackExportActivity.kt`**
    - Add `"toolbar_change_folder_icon"` to the `"toolbar"` category inside `loadCategories()`.

13. **`app/src/main/java/za/kilowatch/ultimatefilemanager/settings/SettingsBackupManager.kt`**
    - `getAvailableBackupItems()`: add `add("custom_folder_icons_prefs", context.getString(R.string.backup_pref_custom_folder_icons))`.
    - `parseBackupContent()`: add `"custom_folder_icons_prefs" to R.string.backup_pref_custom_folder_icons` in `prefsMapping`.
    - `performExport()` (`iconDirs`, around L561): add `if (selectedIds.contains("custom_folder_icons_prefs")) iconDirs.add("custom_folder_icons_prefs" to "folder_icons")`.
    - `performRestore()`: after `icon_files` extraction (L1052–1077), call `CustomFolderIconManager.clearCache()` (relative filenames require no path rewriting).

14. **`app/src/main/res/values/strings.xml`**
    - Add translatable string resources:
      - `action_change_folder_icon`
      - `toolbar_desc_change_folder_icon`
      - `icon_toolbar_change_folder_icon`
      - `backup_pref_custom_folder_icons`
      - `folder_icon_dialog_title`, `folder_icon_dialog_subtitle_single`, `folder_icon_dialog_subtitle_multi`
      - `folder_icon_choose_image`, `folder_icon_change_image`, `folder_icon_apply`, `folder_icon_reset`, `folder_icon_preview_label`
      - `folder_icon_mode_replace`, `folder_icon_mode_replace_desc`
      - `folder_icon_mode_overlay`, `folder_icon_mode_overlay_desc`
      - `folder_icon_mode_centered`, `folder_icon_mode_centered_desc`
      - `folder_icon_error_unsupported`, `folder_icon_error_load_failed`, `folder_icon_applied`, `folder_icon_reset_done`
    - Final implementation task will run `python -u translate_strings.py verify` (per repo rule).

---

## Data Model

`SharedPreferences`: **`custom_folder_icons_prefs`**
- Key: `folder_icon_entries` (JSON string)
```json
{
  "local:/storage/emulated/0/WhatsApp": {
    "file": "f_3a8c9b12e4f1.png",
    "mode": "CENTERED_CARD"
  },
  "net:share-uuid-123:/docker/media": {
    "file": "f_91d04e77ab2c.png",
    "mode": "OVERLAY_BOTTOM_RIGHT"
  }
}
```
Stored image files: `context.filesDir/folder_icons/f_<sha256_prefix_12>.png` (max 256×256px, PNG preserving alpha).

---

## Dependencies
- **None added.** Reuses existing:
  - `io.coil-kt.coil3:coil`, `coil-gif`, `coil-svg` (3.4.0) configured in `UfmApplication.kt`.
  - Pure-Kotlin ICO decoder in `CustomFolderIconManager.kt`.

---

## Test Plan
- **Unit tests** (`CustomFolderIconManagerTest.kt`):
  - Folder key generation & trailing-slash normalization (`local:` vs `net:`).
  - SMB server-mode key uniqueness across different shares.
  - `FolderIconMode` parsing and default fallback for unknown values.
  - ICO parser handles empty, truncated, invalid magic, and embedded PNG frames without throwing.
- **Build verification:**
  - `./gradlew testMobileGoogleDebugUnitTest`
  - `./gradlew assembleMobileGoogleDebug assembleTvGoogleDebug`
- **Manual / device verification (Mobile & Android TV):**
  - Long-press single folder → Tools shows **Change Folder Icon**; verify it is **not** in the Floating Quick Action Bar.
  - Long-press multiple folders → Tools shows **Change Folder Icon**; batch apply updates all selected folders.
  - Long-press a file, or mixed file + folder → **Change Folder Icon** is hidden.
  - Test all 3 display modes (**Replace**, **Overlay at Bottom-Right**, **Centered Inside Folder** matching `images/a.jpeg`) in both list and grid views across Standalone, Tabbed, and Twin Window modes (Local, SAF, Network/Cloud).
  - Pick each supported format: PNG (transparent), JPG, WebP, GIF (first frame), SVG, ICO.
  - Pick an invalid/corrupt file → friendly error message, no crash, existing icon preserved.
  - Delete/move the original source image → custom icon remains visible from internal copy.
  - Reset to Default → restores standard icon and removes unused PNG from `filesDir/folder_icons/`.
  - Toggle **Change Folder Icon** off/on in Toolbar Icons settings → hidden/shown in Tools menu.
  - Export Settings Backup → verify `custom_folder_icons_prefs` + `icon_files/folder_icons/*.png` present; restore onto clean state → custom icons render immediately.
  - Android TV: verify D-pad navigation, yellow focus + dark text/icons, accent-tinted 2dp border on active mode card when unfocused, and crisp white text on unfocused frosted-glass buttons (including Colorblind Palette).

---

## Risks & Mitigations
- **TV focus tinting flattens custom icons to black silhouettes** → Tag `imgIcon` with `R.id.tag_custom_folder_icon = true` and handle focus changes explicitly in both `FileAdapter.kt` and `NetworkFileAdapter.kt`.
- **Large / malformed SVG or high-MP image causes OOM or ANR** → Decode strictly on `Dispatchers.IO` bounded to `256×256px` via Coil `size(256)` + `BitmapFactory` `inSampleSize` fallback, wrapped in safe error handling returning `null`.
- **ICO format variants** → Support embedded PNG frames (covers modern Windows/web icons) and uncompressed 24/32-bit BMP/DIB frames; reject unsupported/corrupt ICOs cleanly with user-friendly message.
- **SMB server-mode path collisions** → `folder.path` already includes the leading share name segment, so `networkFolderKey(share.id, folder.path)` uniquely scopes every share's folders.
- **Orphaned icon files growing on disk** → Deduplicate identical images via content SHA-256 prefix filename, and delete any PNG file no longer referenced by any entry during `resetFolders(...)`.
- **Activity casts in Fragments** → `FolderIconDialogHelper` takes `context`, `lifecycleOwner`, and a `onLaunchImagePicker: (Intent) -> Unit` lambda; zero Activity casts.
