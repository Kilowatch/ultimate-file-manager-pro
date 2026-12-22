# Task List: Eliminate Rectangular Corner Shadow Artifacts on Floating Pill Bars

## Foundation
- [x] [T001] [P] Update `LiquidGlassBarView.kt` (`app/src/main/java/za/kilowatch/ultimatefilemanager/ui/LiquidGlassBarView.kt`) to explicitly set `outline.alpha = 1f` in `outlineProvider`, extract `applyShadowColors()` (`0x33000000` spot / `0x1A000000` ambient for Light theme; `0x88000000` spot / `0x44000000` ambient for Dark/AMOLED on API 28+), invoke `applyShadowColors()` in both glass and flat branches of `applyModeVisuals()`, and refresh shadow colors in `configureGlassStyle()` even when `!glassEnabled` — done when both flat and glass modes apply consistent theme-aware pill shadows with explicit `outline.alpha = 1f`.

## Feature Implementation
- [x] [T002] [P] Update `FloatingQuickActionBar.kt` (`app/src/main/java/za/kilowatch/ultimatefilemanager/ui/FloatingQuickActionBar.kt`) to set `clipChildren = false` and `clipToPadding = false` in `init`, call `cardPill.configureGlassStyle(...)` before `pillMode` / `glassEnabled` in `applyGlassStyle()`, and align flat-mode `elevationDp` from `10f` to `8f` (matching glass mode) — done when `FloatingQuickActionBar` no longer clips `cardPill`'s rounded shadow across all 10 host screens and uses consistent `8dp` elevation in both modes.

## Polish & Testing
- [x] [T003] Run `.\gradlew.bat testGoogleDebugUnitTest --tests "za.kilowatch.ultimatefilemanager.ui.FloatingBarBehaviorTest"` — done when all tests in `FloatingBarBehaviorTest` pass.
- [x] [T004] Run `.\gradlew.bat compileGoogleDebugKotlin` — done when compilation succeeds with zero errors.
- [x] [T005] Update `CHANGELOG.md` with a single batched `### Fixed` entry under the current top version header (no version bump) documenting the eliminated rectangular corner shadow artifacts on floating pill bars — done when `CHANGELOG.md` reflects the fix accurately.
- [ ] [T006] Manual verification checklist (for device testing): verify zero rectangular corner shadow artifacts in Light/Dark/AMOLED themes on File Browser (`images/1.jpeg` scenario), Network Browser (Standalone, Tabbed, Twin Window), Search, Recent Files, Flat View, Media Gallery, and Main Menu floating bottom bar (`cardFloatingBar`, staying `0dp` in flat mode), with visual effects both ON and OFF and during enter/exit + scroll auto-hide animations.
