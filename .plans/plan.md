# Implementation Plan: Separate Favorite Folder Navigation from Last Opened Location

**Reference:** [GitHub Issue #93](https://github.com/Kilowatch/ultimate-file-manager-pro/issues/93) · [spec.md](file:///F:/Share/UFM/.plans/spec.md)

## Goals
Ensure external Favorite shortcuts (Mobile home screen pinned shortcuts and Android TV home channel cards, including shortcuts already pinned before this change) always open their saved folder path directly without recording, overwriting, or clearing **Last Opened Location** — across the entire Favorite-launched browser session (initial open, subfolder/parent navigation, viewer return, background/resume, and process-death recreation), on both Mobile and Android TV across all store flavours, with no new Settings toggles, backup keys, UI controls, or string changes.

## Architecture Overview
Use an **intent-extra isolation marker** carried on external Favorite shortcut launches and checked centrally in `LastLocationManager` and the two standalone browser activities (`FileBrowserActivity` and `NetworkBrowserActivity`):

1. **Backward-compatible detection helper:** `LastLocationManager.isFromFavoriteShortcut(intent)` returns `true` if the `Intent` carries either the new explicit boolean extra `EXTRA_FROM_FAVORITE_SHORTCUT` (`"extra_from_favorite_shortcut"`) **or** the existing `"favId"` extra already embedded in previously pinned Mobile shortcuts and Android TV preview channel cards. Existing pinned shortcuts therefore gain isolation immediately without requiring users to re-pin them.
2. **Explicit tagging on all external shortcut builders:** Both `FavoriteHomeScreenManager` (`createLaunchIntent`, `createTrampolineIntent`) and `FavoriteShortcutActivity` (`routeNetworkFavorite`, `routeLocalFavorite`) attach `EXTRA_FROM_FAVORITE_SHORTCUT = true` to every browser/trampoline `Intent` they construct. `TvPreviewManager` and `CreateShortcutActivity` already delegate to `FavoriteHomeScreenManager.createLaunchIntent()`, so they inherit the extra automatically.
3. **Browser session isolation:** `FileBrowserActivity.recordCurrentLocation()` and `NetworkBrowserActivity.recordCurrentLocation()` skip writing to `LastLocationManager` when `LastLocationManager.isFromFavoriteShortcut(intent)` is `true`. Because Android preserves `activity.intent` extras across subfolder navigation, viewer launches/returns, background/resume, and OS process-death recreation, the entire Favorite-launched session stays isolated automatically with zero extra persistent state.
4. **Trampoline & generic activity exclusion:** `LastLocationManager.isRecordableGenericActivity()` excludes `FavoriteShortcutActivity` (plus `CreateShortcutActivity` and any `Activity` whose `intent` satisfies `isFromFavoriteShortcut(intent)`). `LastLocationManager.resolveStartIntent()` also guards against stale `FavoriteShortcutActivity` entries self-healing to `StorageBrowserActivity`.
5. **In-app Favorites & explicit exit unchanged:** Neither `StorageBrowserActivity` nor `ManageFavoritesActivity` passes `"favId"` or `EXTRA_FROM_FAVORITE_SHORTCUT` when opening a Favorite from inside the app, so in-app navigation continues updating **Last Opened Location**. When a user taps the main-menu return button (`btnReturnMainMenu` in `NetworkBrowserActivity`) or otherwise enters `StorageBrowserActivity`, normal tracking resumes as specified in FR-08.
6. **App lock compatibility:** `UfmApplication.onActivityResumed()` launches `SecurityUnlockActivity` (already excluded from `isRecordableGenericActivity()`) before returning early. After unlocking, the underlying Favorite browser resumes with its original `Intent` still carrying the isolation extra, so `recordCurrentLocation()` remains a no-op.

```mermaid
flowchart TD
    A["External Favorite Shortcut<br/>(Mobile Pin / TV Channel Card)"] --> B{"Direct or Trampoline?"}
    B -->|"Direct (folder/storage)"| C["FileBrowserActivity / NetworkBrowserActivity<br/>extras: EXTRA_FROM_FAVORITE_SHORTCUT=true + favId"]
    B -->|"Trampoline (file / legacy)"| D["FavoriteShortcutActivity<br/>(excluded from isRecordableGenericActivity)"]
    D -->|"Folder / File parent"| C
    D -->|"Error / missing target"| E["FavShortcutErrorSheet -> finish()<br/>(LastLocationManager untouched)"]
    C -->|"onResume / onPause / navigate"| F{"isFromFavoriteShortcut(intent)?"}
    F -->|"true"| G["Skip LastLocationManager.record*()"]
    F -->|"false (normal / in-app Favorite)"| H["Persist Last Opened Location"]
```

## Files to Create
None — all changes are minimal, targeted edits to existing files.

## Files to Modify

### `app/src/main/java/za/kilowatch/ultimatefilemanager/storage/LastLocationManager.kt` — Central marker, detection helper, and trampoline exclusions
- **What:** Add the isolation extra constant, detection helper, and exclude Favorite shortcut trampoline/creation activities from generic activity recording and restoration.
- **Key details:**
  - Add constant:
    ```kotlin
    const val EXTRA_FROM_FAVORITE_SHORTCUT = "extra_from_favorite_shortcut"
    ```
  - Add helper:
    ```kotlin
    fun isFromFavoriteShortcut(intent: Intent?): Boolean {
        if (intent == null) return false
        return intent.getBooleanExtra(EXTRA_FROM_FAVORITE_SHORTCUT, false) ||
            intent.hasExtra("favId")
    }
    ```
  - In `onActivityResumed(activity)` (lines 195–201):
    - Skip calling `recordStorageBrowser(context)` when `isFromFavoriteShortcut(activity.intent)` is `true` (so broken-Favorite redirects to `StorageBrowserActivity` leave **Last Opened Location** intact).
  - In `isRecordableGenericActivity(activity)` (lines 226–289):
    - Return `false` if `isFromFavoriteShortcut(activity.intent)` is `true`.
    - Add `className == "za.kilowatch.ultimatefilemanager.shortcuts.FavoriteShortcutActivity"` and `className == "za.kilowatch.ultimatefilemanager.shortcuts.CreateShortcutActivity"` to the exclusion list (lines 264–286).
  - In `resolveStartIntent(context)` generic activity guard (lines 413–421):
    - Add `className == "za.kilowatch.ultimatefilemanager.shortcuts.FavoriteShortcutActivity"` so any hypothetical stale entry self-heals to `StorageBrowserActivity`.

### `app/src/main/java/za/kilowatch/ultimatefilemanager/shortcuts/FavoriteHomeScreenManager.kt` — Tag all generated shortcut launch intents
- **What:** Attach `EXTRA_FROM_FAVORITE_SHORTCUT = true` to every `Intent` returned by `createLaunchIntent()` and `createTrampolineIntent()`.
- **Key details:**
  - `createLaunchIntent()` (lines 48–111): add `putExtra(LastLocationManager.EXTRA_FROM_FAVORITE_SHORTCUT, true)` in all 3 direct branches:
    - Network folder (`NetworkBrowserActivity`, line 69)
    - Local SAF/`content://` (`FileBrowserActivity`, line 86)
    - Local directory/storage tile (`FileBrowserActivity`, line 103)
  - `createTrampolineIntent()` (lines 116–128): add `putExtra(LastLocationManager.EXTRA_FROM_FAVORITE_SHORTCUT, true)` at line 125.
  - Note: `TvPreviewManager.addProgram()` (line 157), `TvPreviewManager.reconcileTv()` (line 300), and `CreateShortcutActivity.returnShortcutResult()` (line 115) all call `createLaunchIntent()`, so they inherit the extra automatically.

### `app/src/main/java/za/kilowatch/ultimatefilemanager/shortcuts/FavoriteShortcutActivity.kt` — Tag all routed browser intents
- **What:** Attach `EXTRA_FROM_FAVORITE_SHORTCUT = true` to every `FileBrowserActivity` and `NetworkBrowserActivity` `Intent` launched by the trampoline.
- **Key details:**
  - `routeNetworkFavorite()` (lines 98–148): add `putExtra(LastLocationManager.EXTRA_FROM_FAVORITE_SHORTCUT, true)` in both the folder branch (line 117) and the file-parent branch (line 144).
  - `routeLocalFavorite()` (lines 156–190): add `putExtra(LastLocationManager.EXTRA_FROM_FAVORITE_SHORTCUT, true)` in both the SAF/`content://` branch (line 163) and the local directory/storage branch (line 185).
  - Also pass `putExtra(LastLocationManager.EXTRA_FROM_FAVORITE_SHORTCUT, true)`? No — wait: for `isManageFavorites` (line 48), opening Manage Favorites is a management screen, NOT a favorite folder shortcut session; leaving it untagged is appropriate and matches the spec.

### `app/src/main/java/za/kilowatch/ultimatefilemanager/storage/FileBrowserActivity.kt` — Skip recording during isolated Favorite sessions
- **What:** Guard `recordCurrentLocation()` (lines 923–943) so Favorite-shortcut sessions never write to `LastLocationManager`.
- **Key details:**
  - Compute `val isFavoriteShortcut = LastLocationManager.isFromFavoriteShortcut(intent)`.
  - Change line 931 from `if (!isAnyPicker && ::rootPath.isInitialized && ::currentDir.isInitialized)` to `if (!isAnyPicker && !isFavoriteShortcut && ::rootPath.isInitialized && ::currentDir.isInitialized)`.
  - This covers all 3 invocation paths: `LastLocationManager.onActivityResumed()` (`UfmApplication.kt:445`), `FileBrowserActivity.onPause()` (line 920), and directory navigation (line 5767).

### `app/src/main/java/za/kilowatch/ultimatefilemanager/network/NetworkBrowserActivity.kt` — Skip recording during isolated Favorite sessions
- **What:** Guard `recordCurrentLocation()` (lines 834–852) so Favorite-shortcut sessions never write to `LastLocationManager`.
- **Key details:**
  - Compute `val isFavoriteShortcut = za.kilowatch.ultimatefilemanager.storage.LastLocationManager.isFromFavoriteShortcut(intent)`.
  - Change line 839 from `if (!isAnyPicker && ::share.isInitialized)` to `if (!isAnyPicker && !isFavoriteShortcut && ::share.isInitialized)`.
  - This covers `LastLocationManager.onActivityResumed()` (`UfmApplication.kt:445`) and `NetworkBrowserActivity.onPause()` (line 831).
  - Line 1214 (`btnReturnMainMenu`) explicitly calls `recordStorageBrowser(this)` when the user exits to the main menu, which intentionally resumes normal tracking per FR-08.
  - Missing/deleted share redirects (lines 702–705, 721–724, 739–742): when `LastLocationManager.isFromFavoriteShortcut(intent)` is `true`, also attach `putExtra(LastLocationManager.EXTRA_FROM_FAVORITE_SHORTCUT, true)` to the `StorageBrowserActivity` redirect `Intent` so displaying the unavailable-storage snackbar does not overwrite **Last Opened Location**.

### `app/src/main/java/za/kilowatch/ultimatefilemanager/storage/StorageBrowserActivity.kt` — Preserve Last Opened Location on broken-Favorite redirects
- **What:** Guard `recordStorageBrowser(this)` in `onResume()` (lines 1497–1499) when launched via a broken-Favorite redirect.
- **Key details:**
  - Change `if (!isAnyPickerActive)` to `if (!isAnyPickerActive && !za.kilowatch.ultimatefilemanager.storage.LastLocationManager.isFromFavoriteShortcut(intent))`.
  - Normal launches and explicit returns to the main menu do not carry the extra and continue recording `STORAGE_BROWSER` normally.

### `app/src/test/java/za/kilowatch/ultimatefilemanager/storage/LastLocationManagerTest.kt` — Unit tests for Favorite shortcut isolation
- **What:** Add Robolectric unit tests verifying the new detection helper, trampoline exclusions, and shortcut intent tagging.
- **Key details:**
  - `testIsFromFavoriteShortcutDetectsNewExtraAndLegacyFavId()`: verifies `EXTRA_FROM_FAVORITE_SHORTCUT = true`, legacy `"favId"` extra alone, normal `Intent()` (`false`), and `null` (`false`).
  - `testIsRecordableGenericActivityExcludesFavoriteShortcuts()`: verifies `FavoriteShortcutActivity`, `CreateShortcutActivity`, and a `SettingsActivity` with `EXTRA_FROM_FAVORITE_SHORTCUT = true` or `"favId"` all return `false`.
  - `testStaleFavoriteShortcutActivitySelfHealsToStorageBrowser()`: verifies a stored `GENERIC_ACTIVITY` pointing to `FavoriteShortcutActivity` resolves to `StorageBrowserActivity` and self-heals prefs.
  - `testFavoriteHomeScreenManagerTagsLaunchIntents()`: verifies `createLaunchIntent()` (local folder, SAF, network folder) and `createTrampolineIntent()` all include `EXTRA_FROM_FAVORITE_SHORTCUT == true`.

### `CHANGELOG.md` — Unreleased entry (during `/implement`, no version bump)
- **What:** Add a single `### Fixed` / `### Changed` entry under the current top version header noting that external Favorite shortcuts (Mobile pinned shortcuts and Android TV home channel cards) no longer overwrite **Last Opened Location**.

## Data Model
No new SharedPreferences keys, database tables, Room migrations, or backup/restore entries. Only one in-memory `Intent` boolean extra constant: `LastLocationManager.EXTRA_FROM_FAVORITE_SHORTCUT = "extra_from_favorite_shortcut"`.

## Dependencies
None — no new libraries or dependencies required.

## Test Plan
- **Automated (Robolectric):**
  - Run `./gradlew testGoogleDebugUnitTest --tests "za.kilowatch.ultimatefilemanager.storage.LastLocationManagerTest"` (and run existing `FavoriteItemTest` / `FavoritesManagerProtocolTest` if desired).
  - Verify all existing tests pass and all 4 new Favorite-isolation tests pass.
- **Manual Verification:**
  1. **Mobile — Local Favorite shortcut:** Set startup screen to **Last Opened Location**, browse to `Folder A`, launch a pinned Favorite shortcut for `Folder B`, navigate into `Folder B/Subfolder`, background/close, then launch UFM from the app launcher icon → opens `Folder A`.
  2. **Mobile — Legacy pre-existing shortcut:** Tap a shortcut pinned before this update (which only carries `favId`) → opens the Favorite folder and leaves `Folder A` intact.
  3. **Mobile — Network/Cloud/SAF Favorite shortcut:** Repeat step 1 with an SMB/cloud/SAF Favorite shortcut → opens the saved path and leaves `Folder A` intact.
  4. **Mobile — Viewer round-trip & process death:** From inside a Favorite-launched session, open an image/video/document, return to the folder, background the app (simulate process kill if possible), resume from Recents → stays isolated; launching via launcher icon still opens `Folder A`.
  5. **Mobile — Broken Favorite shortcut:** Delete or unmount a Favorite's target folder and tap its shortcut → error sheet appears and `Folder A` remains saved.
  6. **Mobile — App Lock enabled:** With app lock on, tap a Favorite shortcut, unlock → opens the Favorite folder and leaves `Folder A` intact.
  7. **Android TV — Preview channel card:** Set startup screen to **Last Opened Location**, browse to `Folder A`, open a Favorite card from the Android TV home channel → opens the Favorite folder without overwriting `Folder A`.
  8. **In-app Favorites (control case):** Open a Favorite from the main menu tile or Manage Favorites inside UFM → **does** update **Last Opened Location** normally.
  9. **Exit to Main Menu:** From an isolated Favorite session, tap Return to Main Menu → normal **Last Opened Location** tracking resumes.

## Risks & Mitigations
- **Already-pinned shortcuts lack the new boolean extra** → Mitigated by `LastLocationManager.isFromFavoriteShortcut()` checking `intent.hasExtra("favId")` as well as `EXTRA_FROM_FAVORITE_SHORTCUT`.
- **In-app Favorite accidentally passing `"favId"`** → Verified via codebase search: only `FavoriteHomeScreenManager`, `FavoriteShortcutActivity`, `FileBrowserActivity:622`, and `NetworkBrowserActivity:8802` reference `"favId"` as an `Intent` extra. `StorageBrowserActivity:4999` only uses a local variable named `favId` when saving a favorite.
- **Process death / OS activity recreation losing isolation flag** → Mitigated because Android automatically persists and restores `activity.intent` extras across configuration changes and process-death recreation (no separate field or `onSaveInstanceState` needed).
- **Android TV preview channel cards holding stale `intentUri` without the new extra** → Mitigated both immediately via `hasExtra("favId")` and automatically on next reconciliation via `TvPreviewManager.reconcileTv()` (line 300), which updates `COLUMN_INTENT_URI` from `createLaunchIntent()`.
- **No flavour/resource override risk** → No XML layouts, drawables, or strings are modified; all changes are in `app/src/main/java` (shared across Google, Amazon, and FOSS flavours) and unit tests.
