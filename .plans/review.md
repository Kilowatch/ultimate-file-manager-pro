# Code Review: Fix Android TV Playback Speed Picker Crash

## Summary
Reviewed `TvPlaybackSpeedDialog.kt`, `UFMPlayerActivity.kt` (`showSpeedSheet()`), and `TvPlaybackSpeedDialogTest.kt` against [plan.md](file:///F:/Share/UFM/.plans/plan.md) and the Android/UFM review checklist. The implementation cleanly resolves the `IllegalStateException` by extracting the anonymous `BasePlayerPanelDialog` into a public top-level `DialogFragment` with a public no-arg constructor, while preserving all 11 speed presets, TV 3-state focus/selection styling, and Mobile bottom-sheet behavior. No Critical or Major issues were found.

## Findings

### 🔴 Critical
None.

### 🟠 Major
None.

### 🟡 Minor
- **[app/src/test/java/za/kilowatch/ultimatefilemanager/viewer/dialogs/TvPlaybackSpeedDialogTest.kt:56](file:///F:/Share/UFM/app/src/test/java/za/kilowatch/ultimatefilemanager/viewer/dialogs/TvPlaybackSpeedDialogTest.kt#L56)** Uses `playerActivityFile!!.readText()` after `assertTrue(..., playerActivityFile != null)` — *Suggested fix: Replace with `requireNotNull(playerActivityFile) { ... }` to avoid `!!`.*

### 🔵 Suggestions
- **[app/src/main/java/za/kilowatch/ultimatefilemanager/viewer/UFMPlayerActivity.kt:2698](file:///F:/Share/UFM/app/src/main/java/za/kilowatch/ultimatefilemanager/viewer/UFMPlayerActivity.kt#L2698)** `za.kilowatch.ultimatefilemanager.viewer.dialogs.TvPlaybackSpeedDialog` is referenced by fully-qualified name twice — importing `TvPlaybackSpeedDialog` at the top of `UFMPlayerActivity.kt` (matching other `viewer.dialogs.*` imports) would improve readability.

## Checklist Coverage
- **Kotlin Correctness:** Clean in production code (`TvPlaybackSpeedDialog.kt`, `UFMPlayerActivity.kt`); 1 minor `!!` in test code.
- **Coroutines & Flow:** N/A (no coroutine/Flow changes).
- **XML Views, Layouts & UFMStandard:** Clean — reuses `BasePlayerPanelDialog` (`dialog_player_panel_tv.xml`, `selector_tv_button`, `tv_button_text_selector`, D-pad auto-focus).
- **Android Lifecycle & Architecture:** Clean — public top-level `DialogFragment` with public no-arg constructor; `BasePlayerPanelDialog` handles `savedInstanceState != null` cleanly.
- **Performance:** Clean.
- **UFM Conventions, Flavours & R8:** Clean — no new/modified strings, no flavour resource changes, no R8 wildcard rules.
- **Tests:** Clean — `TvPlaybackSpeedDialogTest.kt` covers public no-arg constructor, presets, and includes a red/green guard for anonymous `Fragment`/`DialogFragment` subclasses. (Note: Gradle unit test task `task-71` is currently completing in the background; `T004`–`T006` in `.plans/tasks.md` remain to be finalized.)

## Verdict
**Approve** (0 Critical, 0 Major, 1 Minor, 1 Suggestion). Ready to proceed to `/securitycheck` (and finish `T004`–`T006` including `CHANGELOG.md`).
