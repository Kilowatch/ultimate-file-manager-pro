# Implementation Plan: Fix Media Player Crash from Integer/Float Preference Type Mismatch

## Goals
Eliminate the `ClassCastException: java.lang.Integer cannot be cast to java.lang.Float` crash reported in `error.txt` (`UFMPlayerActivity.onResume()` -> `SubtitleStyleApplier.apply()` -> `PlayerPreferencesManager.getSubtitleCustomTextSize()` on `2.3.4-FOSS`, code 330, Samsung SM-X133, SDK 36), and prevent future occurrences across all `SharedPreferences.getFloat(...)` call sites and `SettingsBackupManager` restore paths.

Satisfies all requirements and success criteria in `.plans/spec.md` across Mobile and Android TV on all store flavours (Google Play, Amazon, FOSS / F-Droid).

## Architecture Overview
A two-layer defense-in-depth approach:
1. **Defensive Read & In-Place Repair (`SharedPreferences.getFloatSafely`):**
   - A small internal helper extension reads the preference via `getFloat(key, defaultValue)`.
   - On `ClassCastException`, it inspects `all[key]`:
     - If `is Number`, converts via `.toFloat()`, rejecting non-finite values (`NaN`, `Infinity`) in favor of `defaultValue`.
     - If `is String`, parses via `.toFloatOrNull()` (finite only) or falls back to `defaultValue`.
     - Otherwise falls back to `defaultValue`.
   - Clamps the value when `min`/`max` bounds are provided.
   - Repairs the stored entry in place via an optional `onRepair: (Float) -> Unit` callback (defaulting to `edit().putFloat(key, repaired).apply()`, while allowing `TwinWindowPreferenceManager` to pass its dedicated `editAsync { ... }` `commit()` writer to preserve its `QueuedWork` ANR-avoidance guarantee).
   - Also guarantees finite + clamped return even on the normal `getFloat` fast path.
2. **Type-Safe Backup Restore (`SettingsBackupManager`):**
   - Define `internal val FLOAT_PREF_KEYS: Map<String, Set<String>>` mapping preference file names to their known `Float` keys (`ufm_player_prefs` -> `subtitle_custom_text_size`, `hold_speed_multiplier`; `twin_window_prefs` -> `horizontal_split_ratio`, `vertical_split_ratio`).
   - Extract a small `internal fun applyBackupPrefEntry(...)` helper (pure/easily unit-testable) used during restore:
     - When `k in floatKeys`, accepts any `Number` (`Int`, `Long`, `Double`, `Float`), converts via `.toFloat()`, checks `isFinite()`, and calls `editor.putFloat(k, f)`. Non-numeric values for known float keys are ignored rather than written as corrupt strings/booleans.
     - For all other keys, retains existing type-based `editor.put*` dispatch unchanged.
   - Export stays backward-compatible (`v.toDouble()` in JSON) so older app versions can still read newly exported backups without schema breakage.

```mermaid
flowchart TD
    A["Backup Restore (JSON)"] --> B{"k in FLOAT_PREF_KEYS?"}
    B -- Yes --> C{"v is Number & finite?"}
    C -- Yes --> D["editor.putFloat(k, v.toFloat())"]
    C -- No --> E["Skip corrupt entry (keep default)"]
    B -- No --> F["Existing putInt/Boolean/Long/Float/String"]

    G["App Reads Float Pref"] --> H["getFloat(key, default)"]
    H -- OK --> I["Finite check + clamp"]
    H -- ClassCastException --> J["Inspect all[key]"]
    J --> K["Convert Number/String -> Float or default"]
    K --> L["Clamp + repair in place as Float"]
    L --> I
```

## Files to Create

### `app/src/main/java/za/kilowatch/ultimatefilemanager/settings/SharedPrefsExtensions.kt` — Safe Float Preference Helper
- **What:** Provides `internal fun SharedPreferences.getFloatSafely(key: String, defaultValue: Float, min: Float? = null, max: Float? = null, onRepair: ((Float) -> Unit)? = null): Float`.
- **Key details:**
  - Pure Android `SharedPreferences` extension with no `android.util.Log` calls so plain-JUnit tests with fake `SharedPreferences` run without `isReturnDefaultValues`.
  - Default `onRepair` calls `edit().putFloat(key, repaired).apply()`.
  - Catches `ClassCastException`, converts `Number` / numeric `String` safely, falls back to `defaultValue` for `NaN`/`Infinity`/non-numeric values, clamps if bounds given, and triggers repair.

## Files to Modify

### `app/src/main/java/za/kilowatch/ultimatefilemanager/settings/PlayerPreferencesManager.kt`
- **What:**
  - Change visibility of `KEY_SUBTITLE_CUSTOM_TEXT_SIZE` (line 241) and `KEY_HOLD_SPEED_MULTIPLIER` (line 385) from `private const val` to `internal const val`.
  - Update `getSubtitleCustomTextSize` (lines 270–273) to use `getFloatSafely(KEY_SUBTITLE_CUSTOM_TEXT_SIZE, DEFAULT_SUBTITLE_TEXT_SIZE_SCALE, 0.5f, 2.0f)`.
  - Update `getHoldSpeedMultiplier` (lines 607–610) to use `getFloatSafely(KEY_HOLD_SPEED_MULTIPLIER, 2.0f, 1.25f, 4.0f)`.
- **Key details:** Matches the existing write clamps (`0.5f..2.0f` for subtitle text size, `1.25f..4.0f` for hold speed multiplier).

### `app/src/main/java/za/kilowatch/ultimatefilemanager/settings/TwinWindowPreferenceManager.kt`
- **What:**
  - Change visibility of `PREFS_NAME`, `KEY_HORIZONTAL_SPLIT_RATIO`, and `KEY_VERTICAL_SPLIT_RATIO` (lines 15, 57–58) to `internal const val`.
  - Update `getSplitRatio` (lines 71–84) to use `prefs.getFloatSafely(key, DEFAULT_RATIO, onRepair = { repaired -> editAsync(context) { putFloat(key, repaired) } })`, then clamp via `TwinWindowSplitPolicy.clampRatio(raw)`.
- **Key details:** Preserves `TwinWindowPreferenceManager`'s existing `ioWriter` / `commit()` ANR-prevention policy by never calling `apply()`.

### `app/src/main/java/za/kilowatch/ultimatefilemanager/settings/SettingsBackupManager.kt`
- **What:**
  - Add `internal val FLOAT_PREF_KEYS: Map<String, Set<String>>` referencing `PlayerPreferencesManager` and `TwinWindowPreferenceManager` key constants.
  - Add `internal fun applyBackupPrefEntry(editor: SharedPreferences.Editor, prefsName: String, key: String, value: Any?)`.
  - Replace the inline `when (val v = fileObj.get(k))` block (lines 898–904) with `applyBackupPrefEntry(editor, prefsName, k, fileObj.get(k))`.
- **Key details:** Preserves all existing MPV device-local flag exclusions (lines 893–897 and 906–912) untouched. No backup format version bump or schema change required.

### `CHANGELOG.md`
- **What:** Add a `### Fixed` entry under the current top version header (no version bump, per repo rules) summarizing the `UFMPlayerActivity` `ClassCastException` fix and type-safe backup restore.

### Unit Tests
- **`app/src/test/java/za/kilowatch/ultimatefilemanager/settings/SharedPrefsFloatSafetyTest.kt`** (NEW)
  - Plain-JUnit tests with a minimal in-memory `SharedPreferences` fake verifying:
    - Reading normal `Float` values (including whole-number and fractional).
    - Recovering `Int` (`1`, `2`) and `Long` values as `Float` and repairing in place.
    - Recovering numeric `String` (`"1.5"`) and falling back to default for non-numeric / `Boolean` / `NaN` / `Infinity`.
    - Clamping out-of-range integer values to `[min, max]`.
    - Custom `onRepair` callback invoked instead of `apply()` when supplied.
    - `applyBackupPrefEntry` writes `Int`, `Long`, `Double`, and `Float` as `Float` for known float keys, skips malformed values, and preserves existing `Int`/`String`/`Boolean` behavior for non-float keys.

## Data Model
No database schema changes, no new backup format version, and no new preference keys.

`FLOAT_PREF_KEYS`:
| Preference File | Keys | Valid Range |
| --- | --- | --- |
| `ufm_player_prefs` | `subtitle_custom_text_size` | `0.5f .. 2.0f` |
| `ufm_player_prefs` | `hold_speed_multiplier` | `1.25f .. 4.0f` |
| `twin_window_prefs` | `horizontal_split_ratio` | `0.10f .. 0.90f` |
| `twin_window_prefs` | `vertical_split_ratio` | `0.10f .. 0.90f` |

## Dependencies
- None. Uses existing Kotlin stdlib and Android `SharedPreferences`.

## Test Plan
- **Unit tests:** Run `./gradlew :app:testGoogleMobileDebugUnitTest --tests "za.kilowatch.ultimatefilemanager.settings.SharedPrefsFloatSafetyTest"` (plus existing `PlayerPreferencesManagerTest`, `TwinWindowPreferenceManagerTest`, `SubtitleStyleConfigTest`).
- **Build verification:** Run `./gradlew :app:assembleFossMobileDebug` (or `:app:assembleGoogleMobileDebug`) to verify compilation across the reported FOSS flavour.
- **Manual verification (optional):**
  - Open and resume a video in UFM Media Player after restoring a backup containing `"subtitle_custom_text_size": 1`.
  - Verify subtitle size, hold-to-speed multiplier, and Twin Window split ratio round-trip through Backup & Restore without crashing.

## Risks & Mitigations
- **Risk:** Calling `apply()` inside `TwinWindowPreferenceManager.getSplitRatio` could re-introduce a `QueuedWork.waitToFinish()` ANR.
  - **Mitigation:** `getFloatSafely` accepts an explicit `onRepair` callback, and `TwinWindowPreferenceManager` routes repair through its existing `editAsync` single-thread `commit()` writer.
- **Risk:** Future float preferences added without updating `FLOAT_PREF_KEYS` could hit the same backup bug.
  - **Mitigation:** `getFloatSafely` is documented as the standard helper for reading float preferences, and `FLOAT_PREF_KEYS` centralizes the mapping in `SettingsBackupManager` right next to the restore loop.
- **Risk:** Changing backup JSON format could break older app versions restoring new backups.
  - **Mitigation:** Export format remains unchanged (`v.toDouble()`); type enforcement happens purely during restore.
