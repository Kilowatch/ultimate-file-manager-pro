# Implementation Plan: Hide Storage Location Dropdown When Only One Location Exists

**Source Spec:** `.plans/spec.md` (GitHub Issue #104)

## Goals
Satisfy all requirements and success criteria in `.plans/spec.md`:
- Completely hide the storage location dropdown and its wrapper container (reclaiming layout space with zero flicker) when 0–1 distinct accessible storage locations exist in **Media Gallery**, **Storage Analyzer**, and **Empty Folder Cleaner (Drive Mode)** on both **Mobile** and **Android TV** across all store flavours (**Google Play**, **Amazon**, **FOSS / F-Droid**).
- Automatically select and load/analyze/scan the sole available storage location when the dropdown is hidden.
- Dynamically show or hide the dropdown in real time on USB/SD mount/unmount events while any of the three screens is open, and refresh cleanly on `onResume` (e.g., after SAF permission changes) without redundant reloads/rescans when unchanged.
- Safely dismiss open dropdown popups, cancel in-flight scans/analyses for unmounted drives, and preserve Android TV D-pad focus continuity and Focused / Selected / Unfocused readability compliance.

## Architecture Overview

To keep the three Activities consistent, leak-free, and unit-testable without duplicating mount/unmount plumbing or visibility logic, the implementation introduces two small shared components in `za.kilowatch.ultimatefilemanager.storage`:

1. **`StorageSelectorVisibilityHelper`** — Pure Kotlin (no Android framework or `android.util.Log` dependencies) encapsulating:
   - The single-vs-multiple visibility threshold (`shouldShowDropdown(distinctPhysicalCount >= 2)`).
   - Selection reconciliation (`reconcileSelection(...)`) that computes whether the list changed, whether the active selection changed, the fallback selection if the active location disappeared, and the target dropdown visibility.
   - Because it is pure Kotlin, it can be exercised directly by plain JUnit tests in `app/src/test/`.
2. **`StorageVolumeChangeObserver`** — A `DefaultLifecycleObserver` combining `StorageEventReceiver` (media mount/unmount/eject/removed + USB attach/detach + mock USB) and API 30+ `StorageManager.StorageVolumeCallback`, registered in `onStart()` and unregistered in `onStop()`, with a 400ms main-thread debounce (`Handler`) to absorb rapid mount/unmount flapping.
   - Also provides a small UI helper object (`StorageDropdownUiHelper`) with:
     - `applyDropdownVisibility(container, spinner, visible, fallbackFocusTarget)` — moves focus to `fallbackFocusTarget` if the spinner/container currently holds focus before hiding, dismisses any open dropdown popup safely, toggles `View.VISIBLE` / `View.GONE`, updates `focusable`/`clickable`, and sets `importantForAccessibility` (`IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS` when hidden, `IMPORTANT_FOR_ACCESSIBILITY_AUTO` when visible).

```
[StorageEventReceiver + StorageVolumeCallback (API 30+)]
                         │
            (400ms debounced on main thread)
                         ▼
          [Activity.refreshStorageOptions()]
          ├─ Enumerate volumes (+ SAF / TV USB) on Dispatchers.IO
          ├─ Reconcile via StorageSelectorVisibilityHelper (pure Kotlin)
          ├─ Apply visibility & TV focus handoff via StorageDropdownUiHelper
          └─ Reload / cancel+fallback ONLY if initial setup or active selection changed
```

### Design Decisions
- **Initial XML visibility = `gone`:** Setting `storageSpinnerContainer` (Media Gallery mobile), `spinnerStorage` (Media Gallery TV), `cardDrive` (Storage Analyzer mobile), and `spinnerDrive` (Storage Analyzer TV) to `android:visibility="gone"` in XML (matching `layoutDrivePicker` which is already `gone` in Empty Folder Cleaner) prevents any brief flicker on cold start or configuration change when only 1 location exists.
- **No redundant reload on first `onResume`:** Each Activity tracks `hasCompletedInitialStorageSetup` so the initial `onResume()` immediately following `onCreate()` does not trigger a duplicate enumeration; subsequent `onResume()` calls (returning from another screen/app) re-evaluate storage availability off the main thread.
- **Programmatic selection guard:** Each Activity guards its `Spinner.OnItemSelectedListener` with a boolean flag (`isSpinnerUpdating`) during adapter binding / `setSelection(...)` so refreshing the spinner list when a second drive is plugged in never triggers an unwanted reload of the already-selected drive.
- **Mobile Media Gallery spacing:** In `activity_media_gallery.xml`, `layoutCategoryChips` has `android:layout_marginTop="8dp"` to separate it from `storageSpinnerContainer`. When `storageSpinnerContainer` is `GONE`, we dynamically set `layoutCategoryChips` top margin to `0dp` (and restore `8dp` when visible) so `layoutControls` reclaims clean vertical space without double top padding.
- **Flavour override check:** Confirmed via source-tree sweep that none of the 6 layouts or spinner item layouts have overrides in `app/src/foss/res/` or `app/src/tv/res/`.

## Files to Create

### `app/src/main/java/za/kilowatch/ultimatefilemanager/storage/StorageSelectorVisibilityHelper.kt` — Pure visibility & selection reconciliation logic
- **What:** Stateless Kotlin object containing pure decision logic for storage location dropdown visibility and selection reconciliation.
- **Key details:**
  - `data class ReconciliationResult(val listChanged: Boolean, val selectionChanged: Boolean, val nextActiveId: String?, val shouldShowDropdown: Boolean)`
  - `fun shouldShowDropdown(distinctPhysicalCount: Int): Boolean = distinctPhysicalCount >= 2`
  - `fun reconcileSelection(previousOptionIds: List<String>, newOptionIds: List<String>, currentActiveId: String?, distinctPhysicalCount: Int): ReconciliationResult`
    - Preserves `currentActiveId` if it is non-blank and present in `newOptionIds`; otherwise falls back to `newOptionIds.firstOrNull()`.
    - `listChanged = previousOptionIds != newOptionIds`
    - `selectionChanged = nextActiveId != currentActiveId`
    - `shouldShowDropdown = shouldShowDropdown(distinctPhysicalCount)`
  - Zero Android framework imports and zero `android.util.Log` calls so plain JUnit tests run cleanly.

### `app/src/main/java/za/kilowatch/ultimatefilemanager/storage/StorageVolumeChangeObserver.kt` — Lifecycle-aware live mount/unmount observer & dropdown UI helper
- **What:** Combines `StorageEventReceiver` + API 30+ `StorageManager.StorageVolumeCallback` into a single `DefaultLifecycleObserver` with 400ms debounce, plus `StorageDropdownUiHelper` for safe visibility/focus/popup handling.
- **Key details:**
  - `class StorageVolumeChangeObserver(private val context: Context, private val debounceMs: Long = 400L, private val onStorageChanged: () -> Unit) : DefaultLifecycleObserver`
    - `onStart(owner)`: registers `StorageEventReceiver` via `StorageEventReceiver.register(context, receiver)` and (on `Build.VERSION_CODES.R`+) registers `StorageManager.StorageVolumeCallback`.
    - `onStop(owner)`: cancels pending debounce callbacks on `Handler(Looper.getMainLooper())`, unregisters `StorageEventReceiver` (defensively catching `IllegalArgumentException`), and unregisters `StorageVolumeCallback`.
  - `object StorageDropdownUiHelper`:
    - `fun dismissSpinnerPopupSafely(spinner: Spinner)`: safely dismisses any open dropdown popup before hiding (calling `onDetachedFromWindow` only via safe guarded fallback if popup is showing, plus `spinner.clearFocus()`).
    - `fun applyDropdownVisibility(container: View, spinner: Spinner, visible: Boolean, isTv: Boolean, fallbackFocusTarget: View?)`:
      - When hiding (`!visible`): checks `spinner.hasFocus() || container.hasFocus()`, moves focus to `fallbackFocusTarget?.requestFocus()` if needed, calls `dismissSpinnerPopupSafely(spinner)`, sets `spinner.isFocusable = false`, `spinner.isFocusableInTouchMode = false`, `spinner.isClickable = false`, `container.visibility = View.GONE`, and `container.importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS`.
      - When showing (`visible`): sets `container.visibility = View.VISIBLE`, `container.importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_AUTO`, `spinner.isClickable = true`, and `spinner.isFocusable = isTv`.

### `app/src/test/java/za/kilowatch/ultimatefilemanager/storage/StorageSelectorVisibilityHelperTest.kt` — Unit tests for pure visibility & reconciliation logic
- **What:** Plain JUnit 4 tests covering all visibility threshold and reconciliation scenarios.
- **Key details:** Tests 0 locations (hidden, null active), 1 location (hidden, auto-selects sole location), 2+ locations (visible, preserves active selection), Media Gallery synthetic `"__ALL__"` entry with 1 physical location (still hidden), live mount 1 → 2 (visible, preserves selection, `selectionChanged = false`), live unmount 2 → 1 of inactive drive (hidden, preserves active, `selectionChanged = false`), live unmount 2 → 1 of active drive (hidden, falls back to remaining, `selectionChanged = true`), and identical list re-check (`listChanged = false`, `selectionChanged = false`).

## Files to Modify

### `app/src/main/res/layout/activity_media_gallery.xml` — Initial hidden state for mobile storage dropdown
- **What:** Set `android:visibility="gone"` on `storageSpinnerContainer` (line 220) to prevent initial/rotation flicker when only 1 storage exists.

### `app/src/main/res/layout/activity_media_gallery_tv.xml` — Initial hidden state for TV storage dropdown
- **What:** Set `android:visibility="gone"` on `spinnerStorage` (line 63) to prevent initial/rotation flicker on Android TV when only 1 storage exists.

### `app/src/main/res/layout/activity_storage_analyzer.xml` — Initial hidden state for mobile drive picker card
- **What:** Set `android:visibility="gone"` on `cardDrive` (line 103) to prevent initial/rotation flicker when only 1 drive exists.

### `app/src/main/res/layout/activity_storage_analyzer_tv.xml` — Initial hidden state & UFMStandard dropdown mode for TV drive spinner
- **What:** Set `android:visibility="gone"` and `android:spinnerMode="dropdown"` on `spinnerDrive` (line 66) to prevent initial/rotation flicker and conform to `UFMStandard`.

### `app/src/main/java/za/kilowatch/ultimatefilemanager/storage/media/MediaGalleryActivity.kt` — Dynamic storage dropdown visibility & live mount/unmount handling
- **What:** Wire `StorageSelectorVisibilityHelper`, `StorageVolumeChangeObserver`, and `StorageDropdownUiHelper` into Media Gallery's storage selector lifecycle.
- **Key details:**
  - Add `private var storageSpinnerContainer: View? = null`, `private var layoutCategoryChips: View? = null`, `private var storageRefreshJob: Job? = null`, and `private var hasCompletedInitialStorageSetup = false`.
  - Bind `storageSpinnerContainer = findViewById(R.id.storageSpinnerContainer)` and `layoutCategoryChips = findViewById(R.id.layoutCategoryChips)` in `bindViews()` (around line 321).
  - Register `StorageVolumeChangeObserver(this) { refreshStorageOptions(isInitialSetup = false) }` via `lifecycle.addObserver(...)` in `onCreate()`.
  - Override `onResume()` to call `if (hasCompletedInitialStorageSetup) refreshStorageOptions(isInitialSetup = false)`.
  - Refactor `setupStorageSelector()` (lines 475–555) into `refreshStorageOptions(isInitialSetup: Boolean, onInitialReady: (() -> Unit)? = null)`:
    - Cancels any prior `storageRefreshJob`, enumerates primary + `StorageManager.storageVolumes` (+ TV USB roots) on `Dispatchers.IO`.
    - Computes `distinctPhysicalCount = physicalList.size` (before prepending `ALL_STORAGES_KEY` when `physicalList.size > 1`).
    - Calls `StorageSelectorVisibilityHelper.reconcileSelection(...)` using previous vs. new option IDs and `selectedStorageKey`.
    - Applies visibility via `StorageDropdownUiHelper.applyDropdownVisibility(container = storageSpinnerContainer ?: spinnerStorage, spinner = spinnerStorage, visible = result.shouldShowDropdown, isTv = isTv, fallbackFocusTarget = btnSelectMode ?: btnSearchToggle)`.
    - On mobile, updates `layoutCategoryChips` top margin (`8dp` if visible, `0dp` if hidden).
    - Rebinds `spinnerStorage` adapter only when `isInitialSetup || result.listChanged`, guarding `onItemSelected` with `isSpinnerInitializing = true`.
    - When `result.selectionChanged` (and not `isInitialSetup`): updates `selectedStorageKey`, exits selection mode, closes any open album if its path is no longer under an available root, and calls `loadMediaForCurrentSelection()` (which automatically cancels in-flight `loadJob` / `drillDownJob`).
    - When unchanged (`!result.listChanged && !result.selectionChanged`), performs no reload.

### `app/src/main/java/za/kilowatch/ultimatefilemanager/storage/StorageAnalyzerActivity.kt` — Dynamic drive dropdown visibility & live mount/unmount handling
- **What:** Wire `StorageSelectorVisibilityHelper`, `StorageVolumeChangeObserver`, and `StorageDropdownUiHelper` into Storage Analyzer's drive picker lifecycle.
- **Key details:**
  - Add `private var cardDrive: View? = null`, `private var isSpinnerUpdating = false`, `private var driveRefreshJob: Job? = null`, and `private var hasCompletedInitialDriveSetup = false`.
  - Bind `cardDrive = findViewById(R.id.cardDrive)` in `onCreate()` (around line 169).
  - Register `StorageVolumeChangeObserver(this) { refreshDriveOptions(isInitialSetup = false) }` via `lifecycle.addObserver(...)` in `onCreate()`.
  - In `onResume()` (around line 250), call `if (hasCompletedInitialDriveSetup) refreshDriveOptions(isInitialSetup = false)`.
  - Refactor `setupDrivePicker()` (lines 691–764) into `refreshDriveOptions(isInitialSetup: Boolean)`:
    - Cancels any prior `driveRefreshJob`, enumerates readable `StorageManager.storageVolumes` + `indexingRepo.isStorageFullyIndexed(storageId)` on `Dispatchers.IO` (fallback to `/storage/emulated/0` if readable).
    - Calls `StorageSelectorVisibilityHelper.reconcileSelection(...)` keyed by normalized `entry.path.absolutePath`.
    - Calls `StorageDropdownUiHelper.applyDropdownVisibility(container = cardDrive ?: spinnerDrive, spinner = spinnerDrive, visible = result.shouldShowDropdown, isTv = isTv, fallbackFocusTarget = findViewById(R.id.btnReindex) ?: findViewById(R.id.btnBack))`.
    - Rebinds `spinnerDrive` adapter only when `isInitialSetup || result.listChanged`, setting `isSpinnerUpdating = true` before `adapter` / `setSelection(...)` and clearing it safely in `onItemSelected` (or via `spinnerDrive.post { isSpinnerUpdating = false }`).
    - If `isInitialSetup`: sets `selectedDrive` and calls `startAnalysis()`.
    - If `!isInitialSetup && result.selectionChanged`: cancels in-flight analysis via `viewModel.clearReport()`, updates `selectedDrive`, and calls `startAnalysis()` for the fallback drive (or leaves empty if 0 drives).
    - If `!isInitialSetup && !result.selectionChanged`: preserves current analysis with zero redundant work.

### `app/src/main/java/za/kilowatch/ultimatefilemanager/storage/EmptyFolderCleanerActivity.kt` — Dynamic drive dropdown visibility & live mount/unmount/SAF handling
- **What:** Wire `StorageSelectorVisibilityHelper`, `StorageVolumeChangeObserver`, and `StorageDropdownUiHelper` into Empty Folder Cleaner's Drive Mode lifecycle while preserving Folder Mode as always hidden.
- **Key details:**
  - Add `private var isSpinnerUpdating = false`, `private var driveRefreshJob: Job? = null`, and `private var hasCompletedInitialDriveSetup = false`.
  - In `onCreate()` (around line 148), when `isDriveMode`: register `StorageVolumeChangeObserver(this) { refreshDriveOptions(isInitialSetup = false) }` via `lifecycle.addObserver(...)`. Do not register in Folder Mode.
  - Override `onResume()`: if `isDriveMode && hasCompletedInitialDriveSetup`, call `refreshDriveOptions(isInitialSetup = false)` (catches SAF additions/revocations as well as mount/unmount while backgrounded).
  - Refactor `setupDrivePicker()` (lines 219–318) into `refreshDriveOptions(isInitialSetup: Boolean)`:
    - Never touches `layoutDrivePicker` if `!isDriveMode` (keeps Folder Mode hidden per FR-06).
    - Cancels any prior `driveRefreshJob`, enumerates `StorageManager.storageVolumes` + persisted `SafLocationRepository.getLocations(this)` (with tree permission check) on `Dispatchers.IO`.
    - If empty, hides `layoutDrivePicker` via `StorageDropdownUiHelper.applyDropdownVisibility(...)`, cancels any running scan if `!isInitialSetup`, and shows existing `empty_cleaner_no_storage` empty state.
    - Otherwise reconciles via `StorageSelectorVisibilityHelper.reconcileSelection(...)` keyed by normalized `option.path`.
    - Calls `StorageDropdownUiHelper.applyDropdownVisibility(container = layoutDrivePicker, spinner = spinnerDrive, visible = result.shouldShowDropdown, isTv = isTv, fallbackFocusTarget = btnRescan)`.
    - Rebinds `spinnerDrive` adapter only when `isInitialSetup || result.listChanged`, guarding `onItemSelected` with `isSpinnerUpdating` so programmatic refreshes do not restart scans.
    - If `isInitialSetup` and `viewModel.uiState.value is EmptyFolderCleanerViewModel.UiState.Idle`, calls `viewModel.startScan(active.path, active.volumeRootPath, isVolumeRoot = true)` even when the dropdown is hidden.
    - If `!isInitialSetup && result.selectionChanged`: calls `viewModel.cancelScan()`, updates `selectedVolumeRootPath`, and calls `viewModel.startScan(...)` for the fallback location.

## Data Model
- No Room database schema changes, no SharedPreferences changes, and no settings backup changes.
- In-memory value type only:
  - `StorageSelectorVisibilityHelper.ReconciliationResult(listChanged: Boolean, selectionChanged: Boolean, nextActiveId: String?, shouldShowDropdown: Boolean)`

## Dependencies
- No new third-party dependencies.
- Reuses existing AndroidX Lifecycle (`DefaultLifecycleObserver`), Kotlin Coroutines (`lifecycleScope`, `Dispatchers.IO`), and existing `StorageEventReceiver`.

## Test Plan
1. **Unit Tests (Plain JUnit 4):**
   - Run `./gradlew testMobileGoogleDebugUnitTest` covering `StorageSelectorVisibilityHelperTest` for all count/reconciliation transitions (0, 1, 2+, synthetic `"__ALL__"` option, live mount 1→2, live unmount 2→1 of active vs. inactive drive, unchanged refresh).
2. **Compilation & Multi-Flavour Build Verification:**
   - Verify compilation across flavours/platforms (`assembleMobileGoogleDebug`, `assembleTvGoogleDebug`, `assembleMobileFossDebug`, `assembleMobileAmazonDebug`) to ensure zero resource/layout/API issues.
3. **On-Device / Emulator Verification (Mobile & Android TV):**
   - **FR-01 / FR-02 / FR-03 (1 location):** Open Media Gallery, Storage Analyzer, and Empty Folder Cleaner (Drive Mode) on a device with only Internal Storage → verify dropdown and container are completely hidden (no gap, no flicker on rotation) and each screen automatically loads/analyzes/scans Internal Storage.
   - **FR-02 / FR-07 (2+ locations):** Connect USB/SD or add SAF location → verify dropdown is visible, switches locations normally, and on Android TV satisfies Focused (yellow / Colorblind Palette + dark text), Selected/Checked (accent surface + 2dp border + white text), and Unfocused (frosted glass + crisp white text) readability.
   - **FR-04 (Live mount/unmount):** While each screen is open, mount a second volume (or trigger mock USB) → verify dropdown appears immediately preserving current selection; unmount while active (and with dropdown open) → verify popup dismisses cleanly, dropdown hides, TV D-pad focus moves safely to an adjacent header control, in-flight scan/analysis cancels, and screen falls back to Internal Storage.
   - **FR-05 (Resume refresh):** Background Empty Folder Cleaner, add/revoke a SAF location, return → verify dropdown appears/hides on resume without redundant rescan when unchanged.
   - **FR-06 (Folder Mode):** Launch Empty Folder Cleaner in Folder Mode with 2+ drives → verify drive picker remains hidden.

## Risks & Mitigations
- **`Spinner.onItemSelected` firing asynchronously after `setSelection`:** Android's `AdapterView` often posts `onItemSelected` on the next layout pass, which can race with a boolean guard cleared synchronously. → Mitigation: Compare the chosen item's ID against the currently active ID (`chosen.id == activeId`) inside `onItemSelected` as the primary no-op guard, in addition to the `isSpinnerUpdating` flag.
- **Orphaned Spinner popup window on live unmount:** Hiding a `Spinner` (`View.GONE`) while its `DropdownPopup` is open can leave a detached popup or throw `WindowManager.BadTokenException` on some OEMs. → Mitigation: `StorageDropdownUiHelper.dismissSpinnerPopupSafely` defensively dismisses any open popup before setting `View.GONE` and wraps in `runCatching` so it never crashes.
- **TV D-pad focus loss when hiding a focused Spinner:** If the user has D-pad focus on `spinnerStorage` or `spinnerDrive` when a USB drive is unplugged, setting `View.GONE` without moving focus can drop focus to the root view. → Mitigation: `applyDropdownVisibility` explicitly checks `spinner.hasFocus() || container.hasFocus()` and transfers focus to an adjacent visible header control (`fallbackFocusTarget`) before hiding.
- **Rapid USB mount/unmount event bursts:** Android often emits `ACTION_MEDIA_EJECT`, `ACTION_MEDIA_UNMOUNTED`, `ACTION_MEDIA_REMOVED`, and `StorageVolumeCallback.onStateChanged` within milliseconds. → Mitigation: 400ms debounce in `StorageVolumeChangeObserver` + cancellation of any prior `refreshJob` ensures only the final settled state is enumerated and applied.
- **No `CHANGELOG.md` version bump:** Per project rules, a single batched `### Fixed` entry will be added to `CHANGELOG.md` at the end of `/implement` with no version bump.
