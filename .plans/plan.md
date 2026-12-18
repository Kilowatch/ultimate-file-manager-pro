# Implementation Plan: Fix Android TV Playback Speed Picker Crash

## Goals
Resolve the fatal `IllegalStateException` (`Fragment null must be a public static class to be properly recreated from instance state.`) thrown when opening the playback speed picker on Android TV (`UFMPlayerActivity.showSpeedSheet()` at `UFMPlayerActivity.kt:2699`), while preserving all speed presets, TV D-pad focus/selection styling (`BasePlayerPanelDialog`), Mobile bottom-sheet behavior, and ensuring zero remaining anonymous `Fragment`/`DialogFragment` subclasses exist in the codebase.

## Architecture Overview
AndroidX `FragmentTransaction.doAddOp()` requires every `Fragment` (including `DialogFragment`) added via `FragmentManager` to be a public top-level or `public static` class with a public no-argument constructor. In `UFMPlayerActivity.showSpeedSheet()`, the Android TV branch currently instantiates an anonymous `object : BasePlayerPanelDialog() { ... }`, which compiles to a non-static anonymous inner class with no public static status and fails `doAddOp()`.

Following the established pattern used by every other player panel in `za.kilowatch.ultimatefilemanager.viewer.dialogs` (e.g., `SleepTimerDialog.kt`), we will extract the anonymous TV speed picker into a dedicated public top-level `DialogFragment` class `TvPlaybackSpeedDialog` extending `BasePlayerPanelDialog`. `BasePlayerPanelDialog` already implements:
- `UFMStandard` Android TV glass panel layout (`dialog_player_panel_tv.xml`), 3-state button styling (`selector_tv_button` + `tv_button_text_selector`), initial D-pad focus placement, and clean dismissal on `savedInstanceState != null` (`dismissAllowingStateLoss()`).

## Files to Create
### `app/src/main/java/za/kilowatch/ultimatefilemanager/viewer/dialogs/TvPlaybackSpeedDialog.kt` — Dedicated TV playback speed picker dialog
- **What:** Public top-level `BasePlayerPanelDialog` subclass with a public no-arg constructor, replacing the anonymous `object : BasePlayerPanelDialog()` in `UFMPlayerActivity.showSpeedSheet()`.
- **Key details:**
  - Properties / companion factory:
    - `var currentSpeed: Float = 1.0f`
    - `var onSpeedSelected: ((Float) -> Unit)? = null`
    - `companion object { const val TAG = "TvSpeedPicker"; val PRESETS = listOf(0.25f, 0.5f, 0.75f, 1.0f, 1.25f, 1.5f, 1.75f, 2.0f, 2.5f, 3.0f, 4.0f) }`
  - `panelTitle()`: returns `getString(R.string.player_action_speed)`
  - `buildContent(container: LinearLayout, footer: LinearLayout)`: renders `addChipRow` with `PRESETS` formatted via `String.format(Locale.US, "%.2fx", it)` and `selected = abs(it - currentSpeed) < 0.01f`; on selection, invokes `onSpeedSelected?.invoke(PRESETS[idx])` and `dismiss()`.

## Files to Modify
### `app/src/main/java/za/kilowatch/ultimatefilemanager/viewer/UFMPlayerActivity.kt` — Replace anonymous dialog with `TvPlaybackSpeedDialog`
- **What:** Update `showSpeedSheet()` (lines 2695–2716) in the `if (isTv)` branch to instantiate `TvPlaybackSpeedDialog` instead of `object : BasePlayerPanelDialog()`.
- **Key details:**
  - Set `currentSpeed = current` and `onSpeedSelected = { chosen -> applyEffectiveSpeed(chosen); PlayerToastHelper.show(this, getString(R.string.player_speed_toast, "${chosen}x")) }`.
  - Call `.show(supportFragmentManager, TvPlaybackSpeedDialog.TAG)`.
  - Leave the Mobile `PlaybackSpeedBottomSheet.newInstance(...)` branch untouched.

### `CHANGELOG.md` — Document bug fix (during `/implement`, no version bump)
- **What:** Add a `### Fixed` entry under the current top version header noting the fix for the Android TV playback speed picker `IllegalStateException` crash.

## Data Model
No data model, preference, or schema changes.

## Dependencies
No new dependencies. Reuses `BasePlayerPanelDialog` and existing `R.string.player_action_speed` / `R.string.player_speed_toast` string resources.

## Test Plan
- **Automated Unit / Guard Tests:**
  - Run existing viewer & player unit tests (`./gradlew testGoogleDebugUnitTest`) and add a lightweight JVM unit test (e.g., `TvPlaybackSpeedDialogTest.kt` in `app/src/test/java/za/kilowatch/ultimatefilemanager/viewer/dialogs/`) verifying:
    1. `TvPlaybackSpeedDialog` is a `public` top-level class with a `public` no-argument constructor (preventing `FragmentTransaction.doAddOp` `IllegalStateException` regression).
    2. `TvPlaybackSpeedDialog.PRESETS` contains all 11 expected speed presets (`0.25f` to `4.0f`).
    3. Source-level guard or reflection check confirming no anonymous `DialogFragment` / `BasePlayerPanelDialog` subclasses remain in `UFMPlayerActivity`.
- **Build Verification:**
  - Compile debug build (`./gradlew compileGoogleDebugKotlin`) to ensure zero compilation issues across TV/Mobile shared code.
- **Manual Verification (Android TV / Emulator):**
  - Open a video or audio file in `UFMPlayerActivity` on Android TV, navigate via D-pad to the Playback Speed action, and press Select/OK. Verify the speed picker opens without crashing, focus highlights the chips in yellow, the active speed is highlighted, and selecting a speed updates playback speed, shows the toast, and dismisses the dialog.

## Risks & Mitigations
- **Risk:** Other anonymous `Fragment` / `DialogFragment` subclasses elsewhere in the codebase could trigger the same crash.
  - **Mitigation:** Already scanned all `.kt` files under `app/src/main/java` for `object : ... (DialogFragment|BasePlayerPanelDialog|BottomSheetDialogFragment|Fragment)` — `UFMPlayerActivity.kt:2699` was the sole occurrence.
- **Risk:** R8 shrinking/obfuscation in release builds removing the no-arg constructor of `TvPlaybackSpeedDialog`.
  - **Mitigation:** AndroidX Fragment's bundled consumer ProGuard rules keep public `Fragment` subclasses and their no-arg `<init>()`, matching sibling classes like `SleepTimerDialog`.
