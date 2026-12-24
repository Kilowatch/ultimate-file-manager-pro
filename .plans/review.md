# Code Review: Safe Float Preference Reads & Type-Safe Backup Restore (T002–T005)

## Summary
The implementation is clean, minimal, well-scoped, and free of `android.util.Log` dependencies in the pure helper so plain-JUnit tests can run cleanly. No Critical issues were found. One Major alignment gap against `clarifications.md` Q3 (missing clamp bounds before in-place repair in `TwinWindowPreferenceManager.getSplitRatio`), one Minor robustness item (single-sided `min`/`max` handling and `Float` branch in `applyBackupPrefEntry`), and two small maintainability suggestions were identified.

## Findings

### 🔴 Critical
- None.

### 🟠 Major
- **`app/src/main/java/za/kilowatch/ultimatefilemanager/settings/TwinWindowPreferenceManager.kt:77`** — `getSplitRatio` calls `prefs.getFloatSafely(...)` without passing `min = TwinWindowSplitPolicy.MIN_RATIO, max = TwinWindowSplitPolicy.MAX_RATIO`. If an out-of-range integer (e.g., `5`) is stored in `horizontal_split_ratio` or `vertical_split_ratio`, it would be repaired in place as `5.0f` instead of clamped to `0.90f` before saving, contradicting `clarifications.md` Q3. — *Suggested fix: Pass `min = TwinWindowSplitPolicy.MIN_RATIO, max = TwinWindowSplitPolicy.MAX_RATIO` to `getFloatSafely(...)`.*

### 🟡 Minor
- **`app/src/main/java/za/kilowatch/ultimatefilemanager/settings/SharedPrefsExtensions.kt:34`** — `if (min != null && max != null)` silently skips clamping if only one bound is supplied. — *Suggested fix: Extract a small clamping helper applying `min` via `coerceAtLeast` and `max` via `coerceAtMost` independently.*
- **`app/src/main/java/za/kilowatch/ultimatefilemanager/settings/SettingsBackupManager.kt:95`** — The fallback `when (value)` branch handles `Int`, `Boolean`, `Long`, `Double`, and `String`, but omits `is Float`. Even though `JSONObject.get()` produces `Double`, handling `is Float` avoids silently dropping values if any caller passes a `Float`. — *Suggested fix: Add `is Float -> editor.putFloat(key, value)`.*

### 🔵 Suggestions
- **`app/src/main/java/za/kilowatch/ultimatefilemanager/settings/PlayerPreferencesManager.kt:44` & `SettingsBackupManager.kt:74`** — `SettingsBackupManager.FLOAT_PREF_KEYS` uses the hardcoded literal `"ufm_player_prefs"` while already referencing `TwinWindowPreferenceManager.PREFS_NAME`. Making `PlayerPreferencesManager.PREFS_NAME` `internal const val` and referencing it removes the duplicate string literal.
- **`app/src/main/java/za/kilowatch/ultimatefilemanager/settings/SharedPrefsExtensions.kt:28`** — When `onRepair` is called in-place during `getFloatSafely` for `TwinWindowPreferenceManager`, also avoid duplicating `clampRatio(raw)` unnecessarily when `min`/`max` are already clamped by `getFloatSafely` (keep `TwinWindowSplitPolicy.clampRatio` as the single source of truth via its constants).

## Checklist Coverage
- **Kotlin Correctness:** Clean (after fixing Major/Minor above). No `!!`, no raw `Exception` catches, no main-thread blocking.
- **Coroutines & Flow:** N/A (no coroutines introduced).
- **XML Views, Layouts & UFMStandard:** N/A (no UI/layout changes).
- **Android Lifecycle & Architecture:** Clean. `TwinWindowPreferenceManager`'s `editAsync`/`commit()` ANR-prevention policy is preserved.
- **Performance:** Clean. No allocations on hot paths; normal `getFloat` fast path is unchanged.
- **UFM Conventions, Flavours & R8:** Clean. Zero resource/string changes, zero R8 rule changes.
- **Tests:** Pending T006/T007 (plain-JUnit safe, no `android.util.Log`).

## Verdict
Approve with minor fixes (all approved by user — applying immediately before T006).
