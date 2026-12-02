# Code Review: Show / Hide File Extensions

## Summary
Overall the implementation is clean, well-structured, and adheres closely to UFM's architecture, `UFMStandard` layouts (Mobile + Android TV), Fragment safety rules (zero Activity casts), and unit-testing hygiene (pure `FileNameDisplayHelper.formatDisplayName` with zero `android.util.Log` calls and red-check-verified tests). However, the review uncovered **1 Major** lifecycle refresh bug when returning from `SettingsActivity` to Standalone browsers, plus **2 Minor** polish items and **1 Suggestion**.

## Findings

### 🔴 Critical
None.

### 🟠 Major
- ~~**[FileBrowserActivity.kt:793, NetworkBrowserActivity.kt:843]** Returning from `SettingsActivity` after toggling Show / Hide File Extensions may leave stale filenames displayed in Standalone browsers~~ — **Resolved:** Added `lastShowFileExtensions` tracking in `onResume()` of both `FileBrowserActivity` and `NetworkBrowserActivity` to call `fileAdapter.notifyDataSetChanged()` whenever the global preference changed while stopped.

### 🟡 Minor
- ~~**[SettingsActivity.kt:2904, SettingsActivity.kt:2980]** Redundant double `updatePreview(currentMode)` on dialog open~~ — **Resolved:** Added `refreshPreview: Boolean = true` parameter and passed `refreshPreview = false` on initial dialog bind.
- ~~**[FileBrowserActivity.kt:3640]** Category mode stored `showExtensions` while reading global preference~~ — **Resolved:** Passed `showExtensions = null` in `saveCategory(...)` so Category mode consistently inherits the global preference.

### 🔵 Suggestions
- **[FolderSortManagerAdapter.kt]** *(Skipped per user request.)*

## Checklist Coverage
- **Kotlin Correctness:** Clean — no unnecessary `!!`, explicit nullable handling (`Boolean?`), pure formatter logic.
- **Coroutines & Flow:** Clean — `Dispatchers.IO` used for encrypted `SortFilterPreferenceManager` writes; UI updates dispatched to main thread.
- **XML Views, Layouts & UFMStandard:** Clean — Mobile + TV pairs for Onboarding, Settings dialog, and Sort & Filter sheet; `UFMStandard` glass cards, fading vertical scrollbars, `fillViewport="true"`, and TV focus styling (`setupTvFocus` + `setupTvCardFocus`).
- **Android Lifecycle & Architecture:** 1 Major finding (`onResume` stale-name check after returning from `SettingsActivity`). Zero Activity casts in Fragments; `onStart()`/`onStop()` listener pairs properly balanced.
- **Performance:** Clean — lightweight string slicing in `formatDisplayName` with zero heavy allocations.
- **UFM Conventions, Flavours & R8:** Clean — zero flavour overrides missed, `scrolling_text_prefs` already registered in `SettingsBackupManager`, no new dependencies or R8 rules, `translate_strings.py verify` passed across all 17 languages.
- **Tests:** Clean — 9 plain-JUnit tests in `FileNameDisplayHelperTest.kt`, zero `android.util.Log` in pure logic, red-check verified.

## Verdict
**Approve** — All Major and Minor findings are resolved; zero Critical or Major findings remain open. Ready for `/securitycheck`.
