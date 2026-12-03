# Implementation Plan: Per-Folder Deletion Rules

## Goals
Implement **Per-Folder Deletion Rules** and the optional **Delete Folder vs. Contents Only** prompt per `.plans/spec.md` and `.plans/clarifications.md`:
1. Support three folder deletion states (**Inherit**, **Move to Recycle Bin**, **Permanently Delete**) with closest-ancestor inheritance and boundary-safe path matching across Local, SD/USB/SAF, Network (SMB/FTP/SFTP/WebDAV/NFS/TV), and Cloud storage — working even when global Recycle Bin is OFF.
2. Provide a folder-only **Delete Rules** tool in Edit/Selection Mode across all 4 browser implementations (`FileBrowserActivity`, `FileBrowserFragment`, `NetworkBrowserActivity`, `NetworkBrowserFragment`) covering Standalone, Tabbed, and Twin Window modes, strictly hidden when any non-folder is selected and obeying Toolbar Icons show/hide customization.
3. Prompt single folders directly and multi-folder selections sequentially (1 of N, with Skip and Cancel preserving earlier saves), automatically exiting Edit Mode on completion and staying in Edit Mode on cancel.
4. Provide a centralized **Folder Delete Rules** management screen (`FolderDeleteRulesActivity`, Mobile + TV layouts) accessible from Settings (directly below Recycle Bin) and from inside `RecycleBinActivity`.
5. Enforce per-folder rules across all deletion entry points (browsers, Search, Flat View, Media/Slideshow viewer, and utility cleaners/finders) with clear Recycle Bin / Permanent Delete / Mixed-Rule confirmation feedback.
6. Provide an optional Settings toggle (disabled by default) to prompt **Delete folder(s) & contents** vs. **Delete contents only (keep folder)** when deleting selected folder(s).
7. Automatically clean up stored rules on in-app folder deletion (Trash or Permanent) and migrate rule paths on in-app folder rename/move, with full Settings Backup & Restore support and full Icon Customization registration.

---

## Architecture Overview

```mermaid
flowchart TD
    UI["Edit Mode 'Delete Rules' Tool\n(All 4 Browsers: Standalone / Tabbed / Twin)"] --> Dlg["FolderDeleteRuleDialogHelper\n(Single & Sequential 1..N Prompt)"]
    Settings["Settings Card + RecycleBinActivity Shortcut"] --> Act["FolderDeleteRulesActivity\n(Mobile + TV Management Screen)"]
    Act --> Dlg
    Dlg --> Mgr["FolderDeleteRulesManager\n(SharedPreferences: recycle_bin_prefs)"]
    Mgr --> Res["FolderDeleteRuleResolver\n(Pure Kotlin, Plain-JUnit Testable)"]
    DelEntry["All Deletion Entry Points\n(Browsers, Tabbed, Twin, SlideShow, Utilities)"] --> Flow["DeleteFlowDialogHelper\n(Folder-vs-Contents + Mixed-Rule Confirm)"]
    Flow --> Mgr
    Flow --> RB["RecycleBinManager\n(moveToTrash / moveNetworkToTrash)"]
    DelEntry --> Sync["Lifecycle Sync\n(onFolderDeleted / onFolderRenamedOrMoved)"]
    Sync --> Mgr
```

### Key Architectural Decisions
1. **Pure Logic Isolation (`FolderDeleteRuleResolver.kt`):** All path normalization, boundary-safe ancestor matching (`/Download` vs. `/Downloads`), closest-ancestor precedence, batch classification (All Trash / All Permanent / Mixed), rename/move path migration, and deletion pruning live in a pure Kotlin object with **zero** Android imports (no `android.util.Log`), enabling fast plain-JUnit unit tests.
2. **Scoped Keys (`"local"` vs. `"net:<shareId>"`):** Rules are keyed by `(scopeKey, normalizedPath)` so identical paths on different SMB/FTP/Cloud shares (e.g., `/Downloads` on NAS A vs. `/Downloads` on Google Drive) never collide.
3. **Zero-Friction Backup Compatibility:** Both the JSON rules list (`folder_delete_rules_json`) and the folder-vs-contents prompt toggle (`prompt_delete_folder_or_contents`, default `false`) are stored inside the existing `recycle_bin_prefs` SharedPreferences file, which is already registered in `SettingsBackupManager.kt` (lines 279 & 624). Old backups import cleanly with defaults; new backups automatically preserve all rules and preferences.
4. **Main Menu Recycle Bin Visibility:** `StorageBrowserActivity.kt` (lines 614 & 5651) currently hides the Recycle Bin tile when global Recycle Bin is OFF. We update it to show the tile whenever `RecycleBinSettingsManager.isEnabled(ctx) || FolderDeleteRulesManager.hasAnyTrashRule(ctx)` so users with global Trash OFF + per-folder Trash rules can always access and restore trashed files.
5. **Unified Delete Flow & Fragment Self-Containment:** `TabbedBrowserActivity`, `TwinWindowActivity`, and `NetworkBrowserFragment` currently lacked Recycle Bin integration in their delete paths. Centralizing classification and confirmation UI in `DeleteFlowDialogHelper` brings all 4 browsers + Tabbed + Twin + SlideShow to 100% parity with zero concrete Activity casts inside Fragments.

---

## Data Model

### `FolderDeleteBehavior` (Enum)
- `INHERIT` — No explicit rule; inherit from closest ancestor or global Recycle Bin setting.
- `RECYCLE_BIN` — Move deleted items inside this folder to Recycle Bin.
- `PERMANENT_DELETE` — Permanently delete items inside this folder immediately.

### `FolderDeleteRule` (Data Class)
```kotlin
data class FolderDeleteRule(
    val scopeKey: String,        // "local" or "net:<shareId>"
    val folderPath: String,      // Normalized path (no trailing slash unless "/")
    val displayName: String,     // Folder display name
    val storageLabel: String,    // Human-readable storage/share label
    val behavior: FolderDeleteBehavior, // RECYCLE_BIN or PERMANENT_DELETE
    val updatedAt: Long = 0L
)
```

### `ResolvedDeleteRule` (Data Class)
```kotlin
data class ResolvedDeleteRule(
    val effectiveBehavior: FolderDeleteBehavior, // RECYCLE_BIN or PERMANENT_DELETE
    val source: RuleSource,                      // EXPLICIT, INHERITED_FOLDER, GLOBAL_DEFAULT
    val matchedRule: FolderDeleteRule? = null
)
```

### SharedPreferences Keys (`recycle_bin_prefs`)
- `folder_delete_rules_json` (`String`, default `""`): JSON array of `FolderDeleteRule` objects.
- `prompt_delete_folder_or_contents` (`Boolean`, default `false`): Controls FR-14 prompt.

### Toolbar / Icon Keys (`toolbar_icons_prefs`)
- `KEY_DELETE_RULES = "pref_icon_delete_rules"` (`Boolean`, default `true`)
- `ACTION_DELETE_RULES = "delete_rules"`

---

## Files to Create

### Pure Logic & Persistence
1. **`app/src/main/java/za/kilowatch/ultimatefilemanager/recycle/FolderDeleteRuleResolver.kt`**
   - **What:** Pure Kotlin rule resolution, path normalization, batch classification, rename/move migration, and deletion pruning.
   - **Key details:** Zero Android imports; handles root `"/"`, trailing slashes, Windows/SMB backslashes, and strict segment boundaries (`path == rule || path.startsWith("$rule/")`).
2. **`app/src/main/java/za/kilowatch/ultimatefilemanager/recycle/FolderDeleteRulesManager.kt`**
   - **What:** Thread-safe SharedPreferences persistence wrapper around `recycle_bin_prefs` (`folder_delete_rules_json`) delegating all matching logic to `FolderDeleteRuleResolver`.
   - **Key details:** Safe JSON parsing with fail-safe fallback to global setting (NFR-02); exposes `resolveForLocalItem`, `resolveForLocalFolderContents`, `resolveForNetworkItem`, `resolveForNetworkFolderContents`, `hasAnyTrashRule`, `onFolderDeleted`, `onFolderRenamedOrMoved`.

### Shared UI Dialog Helpers
3. **`app/src/main/java/za/kilowatch/ultimatefilemanager/recycle/FolderDeleteRuleDialogHelper.kt`**
   - **What:** UFMStandard glass dialog controller for single-folder and sequential multi-folder (1 of N) rule configuration, plus single-rule editing from Settings.
   - **Key details:** Supports `UFM_Dialog` + `bg_dialog_glass` + transparent window + embedded buttons; Skip & Cancel handling in multi-folder mode; callback `onComplete(wasCancelled: Boolean)` so browsers exit Edit Mode only when completed.
4. **`app/src/main/java/za/kilowatch/ultimatefilemanager/recycle/DeleteFlowDialogHelper.kt`**
   - **What:** Shared UFMStandard confirmation dialog builder for:
     - Optional **Delete Folder vs. Contents Only** choice dialog (FR-14).
     - Effective delete confirmation dialog (All Recycle Bin / All Permanent Delete / Mixed-Rule split warning per FR-10 & FR-11).

### Centralized Settings Management Screen (1 Activity, 2 Layouts)
5. **`app/src/main/java/za/kilowatch/ultimatefilemanager/recycle/FolderDeleteRulesActivity.kt`**
   - **What:** Centralized management screen mirroring `ManageFavoritesActivity` / `FolderSortManagerActivity`.
   - **Key details:** Overrides `attachBaseContext(LocaleHelper.wrap(newBase))`, calls `enableEdgeToEdge()`, switches between `activity_folder_delete_rules.xml` and `activity_folder_delete_rules_tv.xml`, handles TV focus highlights, tap-to-edit rule, individual remove, Clear All with confirmation, and empty state.
6. **`app/src/main/java/za/kilowatch/ultimatefilemanager/recycle/FolderDeleteRulesAdapter.kt`**
   - **What:** RecyclerView adapter displaying folder icon, name, path/storage subtitle, colorblind-safe text+icon rule badge (*Recycle Bin* / *Permanent Delete*), and delete button.

### Layouts & Drawables
7. **`app/src/main/res/drawable/ic_delete_rules.xml`** — New vector icon (folder/trash rule glyph, 24dp).
8. **`app/src/main/res/layout/activity_folder_delete_rules.xml`** & **`activity_folder_delete_rules_tv.xml`** — Mobile (56dp frosted toolbar) & TV (72dp header) management layouts with vertical `fadeScrollbars="true"`.
9. **`app/src/main/res/layout/item_folder_delete_rule.xml`** & **`item_folder_delete_rule_tv.xml`** — List item layouts for Mobile & TV.
10. **`app/src/main/res/layout/dialog_folder_delete_rule.xml`** & **`dialog_folder_delete_rule_tv.xml`** — UFMStandard glass dialog with progress pill, current status text, 3 glass option cards (`Move to Recycle Bin`, `Permanently Delete`, `Use Default / Inherit`), and embedded Save/Next, Skip, Cancel buttons.
11. **`app/src/main/res/layout/dialog_delete_folder_choice.xml`** & **`dialog_delete_folder_choice_tv.xml`** — UFMStandard glass dialog with 2 glass option cards (`Delete folder(s) & contents`, `Delete contents only`) and embedded Cancel button.

### Unit Tests
12. **`app/src/test/java/za/kilowatch/ultimatefilemanager/recycle/FolderDeleteRuleResolverTest.kt`**
    - **What:** Plain-JUnit test suite covering closest-ancestor inheritance, prefix boundary collision (`/Download` vs `/Downloads`), global OFF + Trash rule, global ON + Permanent rule, scope isolation (`local` vs `net:share1`), mixed-batch classification, rename/move migration, and deletion pruning.

---

## Files to Modify

### Settings, Recycle Bin & Manifest
- **`app/src/main/java/za/kilowatch/ultimatefilemanager/recycle/RecycleBinSettingsManager.kt`**
  - Add `KEY_PROMPT_FOLDER_OR_CONTENTS = "prompt_delete_folder_or_contents"` with `isPromptFolderOrContentsEnabled(context)` (default `false`) and `setPromptFolderOrContentsEnabled(context, enabled)`.
- **`app/src/main/AndroidManifest.xml`**
  - Register `.recycle.FolderDeleteRulesActivity` (`android:exported="false"`, `android:label="@string/folder_delete_rules_title"`).
- **`app/src/main/res/layout/activity_settings.xml`** (around line 3389) & **`activity_settings_tv.xml`** (around line 1650)
  - Add `cardFolderDeleteRules` (opens `FolderDeleteRulesActivity`, subtitle shows rule count) and `cardPromptFolderOrContents` (toggle switch, default OFF) directly below `cardRecycleBin`.
- **`app/src/main/java/za/kilowatch/ultimatefilemanager/settings/SettingsActivity.kt`** (around lines 471–482, `onResume`, `applySettingsCardIcons`)
  - Wire `cardFolderDeleteRules` click + live subtitle count update in `onResume()`, wire `cardPromptFolderOrContents` toggle, and register the new card icon in `applySettingsCardIcons()`.
- **`app/src/main/res/layout/activity_recycle_bin.xml`** (around line 95) & **`activity_recycle_bin_tv.xml`** (around line 65)
  - Add `btnDeleteRules` shortcut button in the header next to `btnSettings`.
- **`app/src/main/java/za/kilowatch/ultimatefilemanager/recycle/RecycleBinActivity.kt`** (around line 87)
  - Wire `btnDeleteRules` to launch `FolderDeleteRulesActivity` (with TV focus handling).
- **`app/src/main/java/za/kilowatch/ultimatefilemanager/storage/StorageBrowserActivity.kt`** (lines 614 & 5651)
  - Show Recycle Bin tile when `RecycleBinSettingsManager.isEnabled(ctx) || FolderDeleteRulesManager.hasAnyTrashRule(ctx)`.

### Icon & Toolbar Customization Checklists
- **`app/src/main/java/za/kilowatch/ultimatefilemanager/settings/ToolbarIconsPreferenceManager.kt`**
  - Add `KEY_DELETE_RULES` and `ACTION_DELETE_RULES`.
- **`app/src/main/java/za/kilowatch/ultimatefilemanager/settings/ToolbarIconsActivity.kt`**
  - Add `Delete Rules` toggle entry in `populateIconsList()` and Quick Bar selectable items list.
- **`app/src/main/java/za/kilowatch/ultimatefilemanager/settings/IconCustomizationManager.kt`**
  - Add `R.drawable.ic_delete_rules` to `ALL_BUILTIN_ICONS`.
- **`app/src/main/java/za/kilowatch/ultimatefilemanager/settings/IconCustomizationActivity.kt`**
  - Register `toolbar_delete_rules` and `settings_folder_delete_rules` in `IconItemData` categories.
- **`app/src/main/java/za/kilowatch/ultimatefilemanager/settings/IconPackExportActivity.kt`**
  - Add the new icon IDs to the export categories.

### All 4 Browser Implementations (Tools FAB, Quick Action Bar, Delete Flow, Lifecycle Sync)
- **`app/src/main/java/za/kilowatch/ultimatefilemanager/storage/FileBrowserActivity.kt`**
  - Add `Delete Rules` tool in Tools FAB (`fabTools` / `FileToolsBottomSheet`) and `floatingQuickBar` with strict folder-only + `isIconEnabled(KEY_DELETE_RULES)` guard.
  - Update delete confirmation & `performDelete` (lines 4374–4520) to use `DeleteFlowDialogHelper` (folder-vs-contents prompt + per-item Trash/Permanent classification + contents-only deletion + `FolderDeleteRulesManager.onFolderDeleted`).
  - Hook `onFolderRenamedOrMoved` on folder rename/move.
- **`app/src/main/java/za/kilowatch/ultimatefilemanager/storage/FileBrowserFragment.kt`**
  - Add `Delete Rules` tool in Tools FAB and `floatingQuickBar` (strict folder-only + `isIconEnabled(KEY_DELETE_RULES)` guard, self-contained with zero Activity casts, works in both Tabbed and Twin Window).
  - Hook `onFolderRenamedOrMoved` on folder rename.
- **`app/src/main/java/za/kilowatch/ultimatefilemanager/network/NetworkBrowserActivity.kt`**
  - Add `Delete Rules` tool in Tools FAB and `floatingQuickBar` (strict folder-only + `!share.readOnly` + `isIconEnabled(KEY_DELETE_RULES)` guard).
  - Update delete confirmation & execution (lines 5256–5360) to use `DeleteFlowDialogHelper` (folder-vs-contents prompt + per-item Trash/Permanent classification + contents-only network deletion + `onFolderDeleted`).
  - Hook `onFolderRenamedOrMoved` on network folder rename/move.
- **`app/src/main/java/za/kilowatch/ultimatefilemanager/network/NetworkBrowserFragment.kt`**
  - Add `Delete Rules` tool in Tools FAB and `floatingQuickBar` (strict folder-only + `!share.readOnly` + `isIconEnabled(KEY_DELETE_RULES)` guard, zero Activity casts).
  - Upgrade `showDeleteConfirmation()` (line 2412) to support Recycle Bin + per-folder rules + folder-vs-contents prompt + `onFolderDeleted`.
  - Hook `onFolderRenamedOrMoved` on network folder rename.

### Container & Utility Deletion Entry Points
- **`app/src/main/java/za/kilowatch/ultimatefilemanager/tabs/TabbedBrowserActivity.kt`** (lines 2200 & 2256)
  - Upgrade `onDeleteRequested` and `onNetworkDeleteRequested` to use `DeleteFlowDialogHelper`, Recycle Bin + per-folder rules, folder-vs-contents prompt, and `onFolderDeleted`.
- **`app/src/main/java/za/kilowatch/ultimatefilemanager/storage/TwinWindowActivity.kt`** (lines 1181–1270)
  - Upgrade delete confirmation and `performDelete` to use `DeleteFlowDialogHelper`, Recycle Bin + per-folder rules, folder-vs-contents prompt, and `onFolderDeleted` (for both local and network panes).
- **`app/src/main/java/za/kilowatch/ultimatefilemanager/viewer/SlideShowActivity.kt`** (lines 1141–1185)
  - Replace global `RecycleBinManager.isEnabled` check with `FolderDeleteRulesManager.resolveForLocalItem(this, file)`.
- **Utility Deletion Tools (Q6):**
  - `StorageAnalyzerViewModel.kt`, `FolderDuplicateFinderViewModel.kt`, `FolderLargeFilesFinderViewModel.kt`, and `EmptyFolderCleanerViewModel.kt` / `EmptyFolderCleanerActivity.kt` — resolve per-folder rules via `FolderDeleteRulesManager` wherever Recycle Bin applies, and call `onFolderDeleted` when directories are removed.

### Resources & Localization
- **`app/src/main/res/values/strings.xml`**
  - Add all new English string resources (tool label, icon customization names, dialog titles/messages/cards, Settings card titles/subtitles, Recycle Bin shortcut content description, empty state, mixed-rule warning, folder-vs-contents prompt strings).
  - Note: No existing English strings modified; run `python -u translate_strings.py verify` at the end of `/implement`.
- **Flavour Sweep (`app/src/foss/res/`):** Verified no `activity_settings*` or `activity_recycle_bin*` overrides exist in `foss/res/`.

---

## Dependencies
- No new third-party dependencies required. Uses existing AndroidX, Material 3, Kotlin Coroutines, `org.json`, and existing `RecycleBinManager` / `SettingsBackupManager` infrastructure.

---

## Test Plan
1. **Unit Tests (`./gradlew :app:testGoogleDebugUnitTest --tests "*.FolderDeleteRuleResolverTest"`):**
   - Closest-ancestor precedence (`/A` = Permanent, `/A/B` = Trash, `/A/B/C` → Trash).
   - Boundary safety (`/Download` rule does not match `/Downloads/file.txt`).
   - Root folder rule (`/` matches all descendants in that scope).
   - Scope isolation (`local` vs `net:shareA` vs `net:shareB`).
   - Global OFF + explicit `RECYCLE_BIN` rule → resolves to `RECYCLE_BIN`.
   - Global ON + explicit `PERMANENT_DELETE` rule → resolves to `PERMANENT_DELETE`.
   - Mixed-batch classification (counts of Trash vs Permanent items).
   - Rename/move migration (updates folder + nested descendant rules).
   - Folder deletion pruning (removes folder + nested descendant rules, leaves sibling rules intact).
2. **Build Verification:**
   - `./gradlew :app:assembleGoogleDebug` and `./gradlew :app:assembleFossDebug` compile cleanly with zero errors.
3. **Manual Verification (Mobile & Android TV):**
   - Edit Mode strict visibility: `Delete Rules` visible ONLY when 1+ folders (no files) selected; hidden for files or mixed selections; obeys Toolbar Icons hide toggle.
   - Single-folder & multi-folder sequential prompting (Skip, Cancel, Complete → Edit Mode exit behavior).
   - Deletion enforcement across Standalone, Tabbed, Twin Window (Local/SAF & Network/Cloud), SlideShow, and utility finders.
   - Mixed-rule deletion confirmation breakdown warning (e.g., Flat View / Search).
   - Optional **Delete Folder vs. Contents Only** prompt (OFF by default; when ON, deleting contents applies folder's own rule and preserves folder + rule; deleting folder applies parent rule and removes folder's rule from Settings).
   - Settings **Folder Delete Rules** screen (via Settings card and Recycle Bin shortcut) + Settings Backup & Restore round-trip.

---

## Risks & Mitigations
- **Risk:** Deleting a folder via "Delete contents only" on Network/Cloud shares requires listing children first and handling nested directories safely.
  - **Mitigation:** Implement a clean per-share child-listing helper in `NetworkBrowserActivity` / `NetworkBrowserFragment` / `TabbedBrowserActivity` / `TwinWindowActivity` (reusing existing share list clients) and gracefully handle empty folders with a clear snackbar.
- **Risk:** Forgetting one of the 4 browser implementations or introducing an Activity cast in a Fragment.
  - **Mitigation:** Keep `FolderDeleteRuleDialogHelper` and `DeleteFlowDialogHelper` taking `Context` (never concrete Activity types) and verify all 4 browsers in `/tasks` and `/review`.
- **Risk:** Users with global Recycle Bin OFF + per-folder Trash rules unable to find Recycle Bin to restore files.
  - **Mitigation:** Update `StorageBrowserActivity` lines 614 & 5651 to display the Recycle Bin tile whenever `hasAnyTrashRule(ctx)` is true.
- **Risk:** Stale rules lingering after folder deletion.
  - **Mitigation:** Hook `FolderDeleteRulesManager.onFolderDeleted(...)` at every folder deletion completion point (both Trash and Permanent Delete) and prune descendant rules automatically.
