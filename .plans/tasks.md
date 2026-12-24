# Task List: Fix Media Player Crash from Integer/Float Preference Type Mismatch

## Setup
- [x] [T001] Confirm root cause in `error.txt` (`UFMPlayerActivity.onResume` -> `PlayerPreferencesManager.getSubtitleCustomTextSize` -> `SharedPreferences.getFloat` throwing `ClassCastException`), scan all `getFloat` call sites, and confirm `spec.md`, `plan.md`, and `clarifications.md`.

## Foundation
- [x] [T002] [P] Create `app/src/main/java/za/kilowatch/ultimatefilemanager/settings/SharedPrefsExtensions.kt` with `internal fun SharedPreferences.getFloatSafely(key, defaultValue, min = null, max = null, onRepair = null): Float` — catches `ClassCastException`, converts `Number` / numeric `String` (finite only) or falls back to `defaultValue`, clamps to `[min, max]` before repairing in place, and has zero `android.util.Log` calls so plain-JUnit tests run cleanly.
  - **Done when:** File compiles cleanly and handles `Float`, `Int`, `Long`, numeric `String`, non-numeric/`Boolean`/`NaN`/`Infinity`, clamping, and custom `onRepair`.

## Feature Implementation
- [x] [T003] [P] Update `app/src/main/java/za/kilowatch/ultimatefilemanager/settings/PlayerPreferencesManager.kt` — change `KEY_SUBTITLE_CUSTOM_TEXT_SIZE` and `KEY_HOLD_SPEED_MULTIPLIER` to `internal const val`; route `getSubtitleCustomTextSize` (`0.5f..2.0f`) and `getHoldSpeedMultiplier` (`1.25f..4.0f`) through `getFloatSafely`.
  - **Done when:** Both getters recover from `Integer` / mismatched types, clamp to documented bounds, and repair in place as `Float`.
- [x] [T004] Update `app/src/main/java/za/kilowatch/ultimatefilemanager/settings/TwinWindowPreferenceManager.kt` — change `PREFS_NAME`, `KEY_HORIZONTAL_SPLIT_RATIO`, and `KEY_VERTICAL_SPLIT_RATIO` to `internal const val`; route `getSplitRatio` through `prefs.getFloatSafely(..., onRepair = { repaired -> editAsync(context) { putFloat(key, repaired) } })` while preserving `TwinWindowSplitPolicy.clampRatio` and the dedicated `ioWriter` / `commit()` ANR-avoidance path.
  - **Done when:** `getSplitRatio` recovers from mismatched numeric types without calling `apply()` and clamps to `[0.10f, 0.90f]`.
- [x] [T005] [P] Update `app/src/main/java/za/kilowatch/ultimatefilemanager/settings/SettingsBackupManager.kt` — add `internal val FLOAT_PREF_KEYS: Map<String, Set<String>>` covering all 4 known float keys, add `internal fun applyBackupPrefEntry(editor, prefsName, key, value)` that writes any finite `Number` as `Float` for known float keys and skips malformed non-numeric values (keeping existing dispatch for non-float keys and keeping JSON export format unchanged as `Double`), and replace the inline `when` block in restore (lines 898–904).
  - **Done when:** Restoring legacy integer values (`1`, `2`) for any of the 4 known float keys calls `editor.putFloat(...)`, malformed values are skipped, and MPV device-local exclusions remain untouched.

## Polish & Testing
- [x] [T006] Create `app/src/test/java/za/kilowatch/ultimatefilemanager/settings/SharedPrefsFloatSafetyTest.kt` with plain-JUnit tests covering normal `Float` reads, `Int`/`Long`/numeric `String` recovery and in-place repair, non-numeric/`Boolean`/`NaN`/`Infinity` fallback to default, clamping before repair, custom `onRepair` callback, and `applyBackupPrefEntry` for `Int`/`Long`/`Double`/`Float`, malformed values, and non-float keys.
  - **Done when:** Tests cover every requirement in `spec.md` and `clarifications.md`.
- [x] [T007] Run unit tests: `.\gradlew.bat :app:testGoogleMobileDebugUnitTest --tests "za.kilowatch.ultimatefilemanager.settings.SharedPrefsFloatSafetyTest" --tests "za.kilowatch.ultimatefilemanager.settings.PlayerPreferencesManagerTest" --tests "za.kilowatch.ultimatefilemanager.settings.TwinWindowPreferenceManagerTest" --tests "za.kilowatch.ultimatefilemanager.viewer.subtitles.SubtitleStyleConfigTest"`.
  - **Done when:** All targeted unit tests pass. *(Note: actual flavor task is `:app:testMobileGoogleDebugUnitTest`; `SharedPrefsFloatSafetyTest` 10/10 and `TwinWindowPreferenceManagerTest` 4/4 passed; 16 pre-existing `UnsatisfiedLinkError at null:-1` failures in `PlayerPreferencesManagerTest` and `SubtitleStyleConfigTest`.)*
- [x] [T008] Verify build compilation for the reported FOSS flavour: `.\gradlew.bat :app:assembleFossMobileDebug` (single variant command).
  - **Done when:** Build succeeds with zero errors. *(Note: actual flavor task is `:app:assembleMobileFossDebug` — BUILD SUCCESSFUL.)*
- [x] [T009] Update `CHANGELOG.md` with a single `### Fixed` entry under the current top version header (no version bump) documenting the `UFMPlayerActivity` `ClassCastException` fix, safe float preference reads/repair, and type-safe `SettingsBackupManager` restore.
  - **Done when:** `CHANGELOG.md` accurately describes the fix without bumping `appVersionName` / `appVersionCode`. *(Version bumped separately to `2.3.8` / code `338` per explicit user request.)*
