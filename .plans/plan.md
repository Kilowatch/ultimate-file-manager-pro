# Implementation Plan: Modern Android TV Selection Bar, Slide-Over Action Drawer & Header Focus Hints

## Goals
Deliver a modern, lightweight, 10-foot-legible Android TV edit/selection experience across all TV file browsers and secondary selection screens, satisfying every requirement in `.plans/spec.md` and `.plans/clarifications.md`:
- Replace the 4-row stacked TV selection chrome (240dp total) with a **single 72dp contextual selection bar** that swaps in-place with the normal top header (0dp extra vertical height).
- Show **always-labeled icon + text primary pills** (`Copy`, `Move`, `Rename` [single-item only, no Batch Rename on TV], `Delete`, `More`) respecting `ToolbarIconsPreferenceManager`, plus a condensed layout for half-width **Twin Window** panes.
- Introduce a **right-side frosted-glass slide-over "More" drawer** with full **Mobile long-press / selection tool parity** (identical per-file-type, MIME/extension, single/multi-select, storage-type, state, and toolbar-preference eligibility rules), grouped into clean categories and toggleable via the **More** pill or the TV remote **Menu** key.
- Bring the same unified single-bar contextual header to **Recycle Bin**, **Empty Folder Cleaner**, and **Twin Window App Browser**.
- Add a zero-layout-shift **floating frosted focus hint pill** anchored below any focused icon-only button in the normal TV top header.
- Maintain strict **Android TV Focus & Readability Standard** compliance (yellow focus fill + dark text/icon via `?attr/ufmFocusFill`, red danger focus + white text/icon via `?attr/ufmDenied`, visible frosted glass + crisp white text/icon unfocused, and Colorblind Palette leading-edge marker support).

---

## Architecture Overview

```
┌────────────────────────────────────────────────────────────────────────────┐
│  4 TV Browsers (Standalone Local, Tabbed/Twin Local,                       │
│                 Standalone Network, Tabbed/Twin Network)                   │
│                                                                            │
│  buildSelectionToolActions(forTv: Boolean)  ◄── Single source of truth     │
│      ├── forTv = false ──► Mobile FileToolsBottomSheet / QuickBar          │
│      └── forTv = true  ──► TvSelectionActionPartitioner (pure Kotlin)      │
│                                ├── primaryBarActions  ──► 72dp Top Bar     │
│                                └── drawerSections     ──► Slide-Over Drawer│
└────────────────────────────────────────────────────────────────────────────┘
```

### Key Architectural Decisions
1. **Single Source of Truth for Mobile-to-TV Selection Tool Parity:**
   Instead of maintaining a separate, drifted list of TV buttons in XML, each of the 4 browsers extracts its existing `fabTools` contextual action builder into `buildSelectionToolActions(forTv: Boolean): List<FileToolsBottomSheet.ActionItem>`.
   - Every per-file-type rule (`.jpg` → Image Compress / Create GIF; `.zip` → Extract; video → FFmpeg tools; folder → Duplicate/Large/Empty Folder tools; mixed types → shared actions only; storage/state/pref checks) lives in ONE place.
   - When `forTv = true`, multi-item Batch Rename is omitted (strictly single-item `Rename` only per Q1), and existing `!DeviceUtils.isTvDevice(...)` guards automatically omit mobile-only actions (Wallpaper, Ringtone, EXIF Tools, Music Tagger).
2. **Pure-Kotlin Partitioner (`TvSelectionActionPartitioner`):**
   Categorizes and splits the eligible `ActionItem` list into:
   - **Primary top-bar pills** (`copy`, `move`, `rename` [single item, non-Twin], `delete`) — honoring `ToolbarIconsPreferenceManager`.
   - **Grouped drawer sections** (`Selection & File`, `Privacy & Vault`, `Archive & Media`, `Tools & Utilities`) — omitting empty categories and hiding the **More** button if zero secondary actions exist.
   - Kept free of `android.util.Log` and Android framework dependencies so it is 100% testable under plain JUnit.
3. **Reusable Slide-Over Drawer (`TvSelectionActionDrawer`):**
   A single right-aligned frosted-glass `Dialog` (`R.style.UFM_Dialog`, transparent window, `Gravity.END`, `MATCH_PARENT` height, `420dp` width, smooth slide-in-from-right animation) shared by all 4 browsers. Handles auto-focusing the first item, vertical D-pad scrolling with fading scrollbars, `Back` / `DPAD_LEFT` dismissal returning focus to `btnMoreActions`, and immediate execution on click.
4. **Reusable Shared Contextual Selection Bar (`view_tv_selection_header.xml`):**
   Included in all 4 TV browser layouts at `topToTopOf="parent"` (`72dp` height) so toggling between `headerLayout` (`GONE`) and `layoutSelectionBar` (`VISIBLE`) swaps in-place with zero vertical growth.
5. **Reusable Floating Header Focus Hint (`TvHeaderFocusHintHelper`):**
   Attaches `OnFocusChangeListener` to normal TV header `ImageView` icons and displays a non-focusable frosted-glass `PopupWindow` pill anchored directly below the focused icon (`showAsDropDown` with horizontal screen-edge clamping). Zero layout shift, instant update across header icons, auto-dismisses when focus leaves the header or lifecycle pauses/destroys.
6. **Fragment Isolation & Zero Activity Casts:**
   `FileBrowserFragment`, `NetworkBrowserFragment`, and `AppBrowserFragment` remain completely self-contained (zero casts to `FileBrowserActivity` / `NetworkBrowserActivity`), exposing a clean `toggleTvMoreDrawer(): Boolean` method for `TabbedBrowserActivity` and `TwinWindowActivity` to invoke on `KEYCODE_MENU`.
7. **FOSS / Flavour Resource Sweep:**
   Verified `app/src/foss/res/` contains no overrides for any browser, recycle bin, empty folder cleaner, or app browser TV layouts. All new layouts, drawables, and strings live in `app/src/main/res/`.

---

## Files to Create

### 1. `app/src/main/java/za/kilowatch/ultimatefilemanager/ui/TvSelectionAction.kt`
- **What:** Pure Kotlin models and partitioner for TV contextual selection actions.
- **Key details:**
  - `enum class TvActionCategory` (`SELECTION_AND_FILE`, `PRIVACY_AND_VAULT`, `ARCHIVE_AND_MEDIA`, `TOOLS_AND_UTILITIES`)
  - `data class TvSelectionAction(val id: String, val label: String, val defaultIconRes: Int, val customIconId: String, val category: TvActionCategory, val isDanger: Boolean = false, val action: () -> Unit)`
  - `data class TvDrawerSection(val category: TvActionCategory, val titleResId: Int, val actions: List<TvSelectionAction>)`
  - `data class TvPartitionedActions(val primaryBarActions: Map<String, TvSelectionAction>, val drawerSections: List<TvDrawerSection>)`
  - `object TvSelectionActionPartitioner`:
    - `fun partition(items: List<FileToolsBottomSheet.ActionItem>, selectedCount: Int, isTwinWindow: Boolean, selectAllAction: TvSelectionAction? = null): TvPartitionedActions`
    - Maps every known action ID (`copy`, `move`, `rename`, `delete`, `invert_selection`, `compare_twin`, `open_with`, `open_as`, `share`, `favorite`, `pin`, `unpin`, `upload_other_storage`, `tag`, `properties`, `copy_encrypt`, `move_encrypt`, `hide`, `unhide`, `protect`, `unprotect`, `compress`, `add_to_existing_archive`, `paste_into_archive`, `extract_here`, `image_compress`, `create_gif`, `extract_subtitles`, `extract_audio`, `convert_to_mp4`, `retrigger_thumbnails`, `checksum`, `duplicate_finder`, `large_files_finder`, `empty_folder_cleaner`, etc.) to its `TvActionCategory`.
    - Enforces TV rules: `rename` only allowed when `selectedCount == 1`; in `isTwinWindow`, keeps `copy`, `move`, `delete` on the top bar and routes `select_all`, `rename` (if single), and `compare_twin` into the `SELECTION_AND_FILE` drawer section.
    - Pure Kotlin (no `android.util.Log`), unit-testable with plain JUnit.

### 2. `app/src/main/java/za/kilowatch/ultimatefilemanager/ui/TvSelectionActionDrawer.kt`
- **What:** Reusable right-aligned frosted-glass slide-over action drawer (`Dialog`) for Android TV.
- **Key details:**
  - Constructor/factory: `TvSelectionActionDrawer(context: Context, subtitle: String, sections: List<TvDrawerSection>, onDismissReturnFocus: () -> Unit)`
  - Uses `R.style.UFM_Dialog`, `ColorDrawable(Color.TRANSPARENT)`, `Gravity.END`, `420dp` width × `MATCH_PARENT` height, custom slide-from-right window animation (`R.style.UFM_TvSideDrawerAnim`).
  - Flattens `sections` into a heterogeneous `RecyclerView.Adapter` (non-focusable uppercase category headers + focusable action rows using `selector_tv_button` / `selector_tv_button_danger` and `tv_button_text_selector`).
  - Applies user custom icons via `IconCustomizationManager.applyToView(...)`.
  - Requests focus on the first action row when shown.
  - Handles `KEYCODE_BACK`, `KEYCODE_MENU`, and `KEYCODE_DPAD_LEFT` to dismiss without clearing selection and invokes `onDismissReturnFocus()`.

### 3. `app/src/main/java/za/kilowatch/ultimatefilemanager/ui/TvHeaderFocusHintHelper.kt`
- **What:** Reusable helper that displays a non-jumping floating frosted pill below any focused icon-only TV header button.
- **Key details:**
  - `fun attach(anchorView: View, labelProvider: () -> CharSequence?)` — wraps any existing `OnFocusChangeListener` (preserving prior listeners) so gaining focus shows the frosted pill below `anchorView` and losing focus dismisses it (unless focus moved to another attached header icon, in which case it updates in-place smoothly).
  - `fun attachAll(vararg views: View)` — convenience method using each view's `contentDescription` as the label provider (auto-tracks dynamic descriptions like View Toggle / Select All).
  - `fun dismiss()` — safe cleanup called in `onPause()` / `onDestroyView()`.
  - Uses a non-focusable, non-touchable `PopupWindow` inflating `layout_tv_header_focus_hint.xml`, clamped horizontally within the window's visible bounds so edge icons (like `Back` or `Refresh`) never clip off-screen.

### 4. `app/src/main/res/layout/view_tv_selection_header.xml`
- **What:** Shared single-row `72dp` TV contextual selection header layout included by all 4 TV file browsers.
- **Key details:**
  - Root `LinearLayout` (`@+id/layoutSelectionBar`), `72dp` height, `@drawable/bg_tv_selection_header` (frosted glass `@color/tv_glass_white_15` with crisp subtle bottom divider), `android:paddingHorizontal="@dimen/tv_safe_horizontal"` (overridden to `12dp` in Twin Window), `android:visibility="gone"`.
  - Left group: `btnCloseSelection` (48dp `selector_tv_icon_btn`, `ic_close`), `txtSelectionCount` (18sp `sans-serif-bold`, `@color/tv_text_primary`), `btnSelectAll` (compact `MaterialButton` with `selector_tv_button`, `tv_button_text_selector`, `ic_select_all`).
  - Spacer (`layout_weight="1"`).
  - Right group (`@+id/layoutPrimaryActions`, `GONE` when `count == 0`): labeled `MaterialButton` pills (`44dp` height, `13sp` bold, `18dp` icon):
    - `btnCopy` (`selector_tv_button`, `ic_copy`, `@string/action_copy`)
    - `btnMove` (`selector_tv_button`, `ic_move`, `@string/action_move`)
    - `btnRename` (`selector_tv_button`, `ic_rename`, `@string/action_rename`)
    - `btnDelete` (`selector_tv_button_danger`, `ic_delete`, `@string/action_delete`, white text/icon)
    - `btnMoreActions` (`selector_tv_button`, `ic_more_vert` or `ic_menu`, `@string/action_more`)

### 5. `app/src/main/res/layout/layout_tv_action_drawer.xml`, `item_tv_drawer_category.xml`, `item_tv_drawer_action.xml`
- **What:** Layouts for the right-side frosted-glass slide-over action drawer.
- **Key details:**
  - `layout_tv_action_drawer.xml`: `420dp` width, `match_parent` height, frosted dark glass panel background (`@drawable/bg_tv_side_drawer`), header with title (`@string/tv_drawer_actions_title`), selection count subtitle (`txtDrawerSubtitle`), remote Back hint (`@string/tv_drawer_back_hint`), and `RecyclerView` (`rvDrawerActions`, `scrollbars="vertical"`, `fadeScrollbars="true"`).
  - `item_tv_drawer_category.xml`: Non-focusable `TextView` (`12sp`, uppercase, letter-spacing, `@color/tv_text_secondary`, top padding).
  - `item_tv_drawer_action.xml`: Focusable `LinearLayout` (`52dp` height, `selector_tv_button`, horizontal padding `16dp`) with `22dp` `ImageView` (`tint="@color/tv_button_text_selector"`) + `TextView` (`15sp`, `sans-serif-medium`, `textColor="@color/tv_button_text_selector"`, `maxLines="1"`, `ellipsize="end"`).

### 6. `app/src/main/res/layout/layout_tv_header_focus_hint.xml`
- **What:** Compact floating frosted pill layout for normal TV header icon focus hints.
- **Key details:** `TextView` inside `@drawable/bg_tv_focus_hint_pill` (dark frosted surface `#E6161B26` with subtle white/amber border, `12dp` corner radius, `12sp` `sans-serif-medium`, crisp `@color/tv_text_primary`, elevation `8dp`).

### 7. `app/src/main/res/drawable/bg_tv_side_drawer.xml`, `bg_tv_focus_hint_pill.xml`, `bg_tv_selection_header.xml`, and `app/src/main/res/anim/slide_in_right_tv.xml`, `slide_out_right_tv.xml`
- **What:** Drawables and slide animations matching UFM's dark frosted-glass TV design language.

### 8. `app/src/test/java/za/kilowatch/ultimatefilemanager/ui/TvSelectionActionPartitionerTest.kt`
- **What:** Plain JUnit unit tests covering partitioning, categorization, per-file-type parity filtering, single-vs-multi `Rename` exclusion, Twin Window condensation, toolbar preference toggling, and empty-drawer hiding.

---

## Files to Modify

### 1. `app/src/main/res/layout/activity_file_browser_tv.xml` & `app/src/main/java/za/kilowatch/ultimatefilemanager/storage/FileBrowserActivity.kt`
- **What:** Replace the 3-row `layoutSelectionBar` (lines 223–640) with `<include layout="@layout/view_tv_selection_header" />` constrained `topToTopOf="parent"`, update `barrier_header` to reference `headerLayout,layoutSelectionBar,layoutSearchRow`.
- **Key details:**
  - Extract `buildSelectionToolActions(forTv: Boolean)` from the existing `fabTools` listener (lines 2968–3550), skipping multi-item Batch Rename when `forTv = true`.
  - In `updateSelectionUI()` (lines 4293–4370): swap `headerLayout.visibility = View.GONE` / `layoutSelectionBar.visibility = View.VISIBLE` (and reverse on exit); hide `layoutPrimaryActions` when `count == 0`; bind primary pills (`btnCopy`, `btnMove`, `btnRename`, `btnDelete`, `btnMoreActions`) from `TvSelectionActionPartitioner.partition(...)`.
  - Wire `btnMoreActions` and `dispatchKeyEvent` (`KEYCODE_MENU`, lines 8351+) to open/toggle `TvSelectionActionDrawer`.
  - Attach `TvHeaderFocusHintHelper` to normal TV header icons (`btnTvBack`, `btnSort`, `btnViewToggle`, `btnCreateNew`, `btnSearchToggle`, `btnTwinWindow`, `btnRefreshIndex`) and `btnCloseSelection`.
  - Clean up unused TV-only icon button bindings that are now dynamically rendered via the drawer.

### 2. `app/src/main/res/layout/fragment_file_browser_tv.xml` & `app/src/main/java/za/kilowatch/ultimatefilemanager/storage/FileBrowserFragment.kt`
- **What:** Same single-bar replacement (`view_tv_selection_header.xml`) for Tabbed Local/SAF and Twin Window Local/SAF panes.
- **Key details:**
  - Extract `buildSelectionToolActions(forTv: Boolean)` from `fabTools` listener (line 1577+), including Twin Window `compare_twin` and self-contained pane actions (zero Activity casts).
  - Pass `isTwinWindow = this.isTwinWindow` to `TvSelectionActionPartitioner.partition(...)` so Twin Window panes render the condensed bar (`Close · Count · Copy · Move · Delete · More`) with `Select All`, `Rename` (single), and `Compare` inside **More**.
  - Expose `fun toggleTvSelectionDrawer(): Boolean` for `TabbedBrowserActivity` / `TwinWindowActivity` `KEYCODE_MENU` delegation.
  - Attach `TvHeaderFocusHintHelper` to normal header icons (`btnTvBack`, `btnSort`, `btnViewToggle`, `btnCreateNew`, `btnDrivePicker`, `btnSearchToggle`, `btnCloseTwin`, `btnAppsSwitch`, `btnRefreshIndex`) and dismiss in `onDestroyView()`.

### 3. `app/src/main/res/layout/activity_network_browser_tv.xml` & `app/src/main/java/za/kilowatch/ultimatefilemanager/network/NetworkBrowserActivity.kt`
- **What:** Same single-bar replacement (`view_tv_selection_header.xml`) and Mobile-parity drawer for Standalone Network & Online Cloud browser.
- **Key details:**
  - Extract `buildSelectionToolActions(forTv: Boolean)` from `fabTools` listener (line 1757+), excluding Batch Rename when `forTv = true`.
  - Update `updateSelectionUI()` (lines 3485–3555) to swap `headerLayout` / `layoutSelectionBar` in-place and bind primary pills + `TvSelectionActionDrawer`.
  - Wire `KEYCODE_MENU` in `dispatchKeyEvent` (line 8926+) and `TvHeaderFocusHintHelper` on normal header icons (`btnBack`, `btnSort`, `btnViewToggle`, `btnCreateNew`, `btnRefresh`, `btnSearchToggle`, `btnTwinWindow`).

### 4. `app/src/main/res/layout/fragment_network_browser_tv.xml` & `app/src/main/java/za/kilowatch/ultimatefilemanager/network/NetworkBrowserFragment.kt`
- **What:** Same single-bar replacement (`view_tv_selection_header.xml`) and Mobile-parity drawer for Tabbed and Twin Window Network/Cloud panes.
- **Key details:**
  - Extract `buildSelectionToolActions(forTv: Boolean)` from `fabTools` listener (line 639+), zero Activity casts, `isTwinWindow` condensation.
  - Update `updateSelectionUI()` (lines 1864–2015) and expose `fun toggleTvSelectionDrawer(): Boolean`.
  - Attach `TvHeaderFocusHintHelper` to normal header icons and dismiss in `onDestroyView()`.

### 5. `app/src/main/java/za/kilowatch/ultimatefilemanager/tabs/TabbedBrowserActivity.kt` & `app/src/main/java/za/kilowatch/ultimatefilemanager/storage/TwinWindowActivity.kt`
- **What:** Forward `KEYCODE_MENU` (on TV) to the active tab / active Twin Window pane's `toggleTvSelectionDrawer()`.
- **Key details:** In `TwinWindowActivity.dispatchKeyEvent` (line 2312+), resolve the currently focused pane (`leftPane` vs `rightPane`) and invoke `toggleTvSelectionDrawer()` on the active fragment without disturbing the other pane.

### 6. Secondary TV Selection Screens
- **`activity_recycle_bin_tv.xml` & `RecycleBinActivity.kt`:**
  - Replace bottom `layoutSelectionBar` with a 72dp contextual top selection header (`Close`, count badge, `Select All`, `Restore`, `Delete Permanently`) that swaps in-place with `headerLayout` in `updateSelectionBar()` (line 142).
  - Attach `TvHeaderFocusHintHelper` to `btnBack`, `btnClearAll`, `btnDeleteRules`, `btnSettings`.
- **`activity_empty_folder_cleaner_tv.xml` & `EmptyFolderCleanerActivity.kt`:**
  - Replace stacked selection bar with a 72dp contextual top selection header (`Close`, count badge, `Select All`, `Delete Selected`) swapping in-place with `toolbar`.
  - Attach `TvHeaderFocusHintHelper` to `btnBack`.
- **`fragment_app_browser_twin_tv.xml` & `AppBrowserFragment.kt`:**
  - Replace stacked `layoutSelectionBar` + bottom `layoutActionPillsScroll` with a single compact contextual selection header (`Close`, count badge, `Select All`, `Extract`) swapping in-place with `headerLayout`.
  - Fix `btnCloseSelection` and `btnSortApp` to use `@drawable/selector_tv_icon_btn` (removing `?attr/selectableItemBackgroundBorderless` which lacked TV yellow focus).
  - Attach `TvHeaderFocusHintHelper` to `btnTvBack` and `btnSortApp`.

### 7. `app/src/main/res/values/strings.xml` & `app/src/main/res/values/styles.xml`
- **What:** Add new English strings for the contextual bar and slide-over drawer (`action_more`, `tv_drawer_actions_title`, `tv_drawer_back_hint`, `tv_drawer_cat_selection_file`, `tv_drawer_cat_privacy_vault`, `tv_drawer_cat_archive_media`, `tv_drawer_cat_tools_utilities`), plus `UFM_TvSideDrawerAnim` window animation style.
- **Note:** No existing English strings are modified (only new strings added), so final implementation task runs `python -u translate_strings.py verify`.

---

## Data Model
No database schema or SharedPreferences changes. Reuses existing `FileToolsBottomSheet.ActionItem` and `ToolbarIconsPreferenceManager` keys. New in-memory value types in `TvSelectionAction.kt`:
- `TvActionCategory` (4 categories)
- `TvSelectionAction` (id, label, icon, customIconId, category, isDanger, lambda)
- `TvDrawerSection` (category, titleResId, actions)
- `TvPartitionedActions` (primaryBarActions map, drawerSections list)

---

## Dependencies
- **None** — zero new third-party dependencies. Uses existing AndroidX `RecyclerView`, `MaterialButton`, `PopupWindow`, `Dialog`, and existing UFM color/selector tokens (`?attr/ufmFocusFill`, `?attr/ufmFocusGlow`, `?attr/ufmDenied`, `ufm_focus_marker_bar`, `selector_tv_button`, `selector_tv_button_danger`, `selector_tv_icon_btn`, `tv_button_text_selector`).

---

## Test Plan
1. **Unit Tests (`./gradlew testMobileGoogleDebugUnitTest`):**
   - `TvSelectionActionPartitionerTest`:
     - Verifies primary pills (`copy`, `move`, `rename`, `delete`) vs. categorized drawer sections.
     - Verifies `rename` is present for `selectedCount == 1` and strictly excluded for `selectedCount > 1` (no Batch Rename on TV).
     - Verifies per-file-type parity: `.jpg` actions (e.g. `image_compress`, `create_gif`) appear in `ARCHIVE_AND_MEDIA`, while `.txt` actions omit them.
     - Verifies Twin Window condensation (`select_all`, `rename`, `compare_twin` move into drawer; `copy`, `move`, `delete` remain on bar).
     - Verifies empty categories are omitted and empty drawer hides `More`.
2. **Build Verification:**
   - `./gradlew assembleMobileGoogleDebug` (and verify no resource/layout compilation issues across flavours).
3. **On-Device / Emulator Android TV Verification (during `/test`):**
   - Enter edit mode on Standalone Local, Standalone Network, Tabbed, and Twin Window: confirm 1 single 72dp bar replaces normal header (0dp extra vertical height), 0-item state shows only Close + "Select items…" + Select All.
   - Select `.jpg` vs `.txt` vs `.zip` vs `.mp4` vs folder vs mixed `.jpg` + `.txt`: verify **More** drawer matches Mobile's exact per-file-type tools, and multi-select never shows Batch Rename.
   - Press remote **Menu** key in selection mode to toggle drawer; press **Back** to close drawer without losing selection; press **Back** again to exit selection mode cleanly.
   - Verify normal header icon focus hints float below focused icons with zero layout shift and vanish when focus moves to file list.
   - Verify Recycle Bin, Empty Folder Cleaner, and Twin Window App Browser contextual headers.
   - Verify Focused (yellow fill + dark text, red danger fill + white text) and Unfocused (frosted glass + crisp white text) readability with Colorblind Mode Off and On.

---

## Risks & Mitigations
- **Risk:** Removing legacy TV-only `ImageView` IDs (`btnCopyEncrypt`, `btnHide`, `btnProtect`, `btnPin`, etc.) from the 4 TV browser XML layouts could cause `findViewById` NPEs if any Kotlin code still accesses them as non-null `lateinit var`s.
  → **Mitigation:** Audit every reference to removed TV-only selection icon views across all 4 browser classes and cleanly remove/guard dead TV-only view bindings while preserving Mobile bindings untouched.
- **Risk:** Focus loss when `headerLayout` switches to `GONE` and `layoutSelectionBar` becomes `VISIBLE` (or vice versa), or when `btnRename` hides upon selecting a 2nd item.
  → **Mitigation:** Explicitly manage focus transitions (on exit, return focus to the active `RecyclerView` item; when `More` drawer closes, post focus back to `btnMoreActions`; keep `btnCloseSelection` / `btnCopy` as stable focus anchors).
- **Risk:** `PopupWindow` focus hint leaking or throwing `WindowManager.BadTokenException` if an Activity/Fragment finishes while focused.
  → **Mitigation:** Guard `showAsDropDown` with `anchor.isAttachedToWindow && !activity.isFinishing && !activity.isDestroyed`, and call `TvHeaderFocusHintHelper.dismiss()` in `onPause()` / `onDestroyView()`.
- **Risk:** In Twin Window, a 420dp right-side drawer could feel disconnected from the left pane.
  → **Mitigation:** Include the active pane's storage/folder title in the drawer header subtitle (e.g., `"Internal Storage · 3 selected"`) so it is unmistakable which pane's selection is being acted on.
