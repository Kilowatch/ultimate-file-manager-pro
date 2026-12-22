# Implementation Plan: Eliminate Rectangular Corner Shadow Artifacts on Floating Pill Bars

## Goals
Eliminate the rectangular shadow/shading corner artifacts visible behind the rounded ends of the Floating Quick Action Bar (`images/1.jpeg`) while retaining a soft drop shadow that strictly follows the pill silhouette across:
- All store flavours (Google Play, Amazon, FOSS / F-Droid)
- All browser modes (Standalone, Tabbed, Twin Window) and auxiliary screens (Search, Recent Files, Flat View, Media Gallery)
- All themes (Light, Dark, AMOLED)
- Visual effects enabled and disabled
- Enter/exit and scroll auto-hide animations
- Main Menu floating bottom bar (`cardFloatingBar`), which shares `LiquidGlassBarView`

## Root Cause Analysis
1. **`FloatingQuickActionBar` tightly clips its child's elevation shadow (`app/src/main/java/za/kilowatch/ultimatefilemanager/ui/FloatingQuickActionBar.kt:35-72`):**
   - `FloatingQuickActionBar` extends `FrameLayout` with default `clipChildren = true` and `clipToPadding = true`, `wrap_content` sizing, and `0dp` padding across all 10 host layouts (`activity_file_browser.xml`, `activity_network_browser.xml`, `activity_search.xml`, `activity_recent_files.xml`, `activity_flat_view.xml`, `activity_media_gallery.xml`, `fragment_file_browser.xml`, `fragment_file_browser_compact.xml`, `fragment_network_browser.xml`, `fragment_network_browser_compact.xml`).
   - Its sole child `cardQuickBarPill` (`LiquidGlassBarView`) casts an `elevation` shadow (`10dp` in flat mode, `8dp` in glass mode). Because Android's spot shadow shifts downward relative to the view, the shadow peeks beneath the rounded bottom-left and bottom-right corner arcs and gets sliced into sharp rectangular edges at `(0, 0, w, h)`.
2. **Inconsistent shadow color configuration in flat mode (`app/src/main/java/za/kilowatch/ultimatefilemanager/ui/LiquidGlassBarView.kt:176-209`):**
   - `applyModeVisuals()` sets subtle theme-aware `outlineSpotShadowColor` and `outlineAmbientShadowColor` (API 28+) only when `glassEnabled == true`.
   - In flat mode (`glassEnabled == false`), it leaves default full-strength dark system shadow colors (or stale colors from the previous mode), making the corner shadow much harsher on Light theme.
3. **No `BlurTarget` on `FloatingQuickActionBar` screens:**
   - Only `activity_storage_browser.xml:409` defines a `BlurTarget`. All 10 `FloatingQuickActionBar` host layouts have `isBlurTargetBound == false`, so `LiquidGlassBarView` always uses its fallback `drawRoundRect` path with `ViewOutlineProvider` casting the shadow.

## Architecture Overview
- Keep the fix minimal, centralized in the two shared UI classes (`FloatingQuickActionBar.kt` and `LiquidGlassBarView.kt`), with zero churn across the 10 XML host layouts or 3 store flavours.
- Disable child/padding clipping on `FloatingQuickActionBar` so the host `ConstraintLayout` (which already provides `16dp–24dp` bottom margin and horizontal centering space) lets the soft rounded pill shadow render naturally with zero rectangular cutoff.
- Apply theme-aware `outlineSpotShadowColor` / `outlineAmbientShadowColor` consistently in both glass and flat modes on API 28+, and keep `LiquidGlassBarView`'s `outline` alpha explicit at `1f` with clean `setRoundRect`.

## Files to Create
None.

## Files to Modify

### `app/src/main/java/za/kilowatch/ultimatefilemanager/ui/FloatingQuickActionBar.kt` — Allow unclipped rounded shadow rendering
- **What:** Disable child/padding clipping on the `FrameLayout` wrapper and soften flat-mode elevation to match glass mode.
- **Key details:**
  - In `init` (around line 64): add `clipChildren = false` and `clipToPadding = false`.
  - In `applyGlassStyle()` (around lines 119–132): call `cardPill.configureGlassStyle(...)` before setting `cardPill.pillMode` / `cardPill.glassEnabled` (ensuring `isLightTheme` is always current before `applyModeVisuals()` runs), and keep flat-mode `elevationDp = 8f` (consistent with glass mode's `8dp`) so toggling effects does not jump shadow depth.

### `app/src/main/java/za/kilowatch/ultimatefilemanager/ui/LiquidGlassBarView.kt` — Theme-aware rounded shadow in both modes
- **What:** Ensure the rounded outline shadow uses consistent, soft theme-aware shadow colors in both flat and glass modes on API 28+, and always maintains explicit `outline.alpha = 1f`.
- **Key details:**
  - In `outlineProvider` (`init`, lines 107–112): explicitly set `outline.alpha = 1f` alongside `outline.setRoundRect(0, 0, view.width, view.height, currentCornerRadius())`.
  - Extract a small helper `applyShadowColors()` called from **both** branches of `applyModeVisuals()` (lines 176–209):
    - On `Build.VERSION.SDK_INT >= Build.VERSION_CODES.P`:
      - Light theme: `outlineSpotShadowColor = 0x33000000`, `outlineAmbientShadowColor = 0x1A000000`
      - Dark / AMOLED theme: `outlineSpotShadowColor = 0x88000000.toInt()`, `outlineAmbientShadowColor = 0x44000000`
  - Keep `configureGlassStyle(...)` updating `isLightTheme` unconditionally (already done at line 158), and refresh shadow colors if `!glassEnabled` as well when `isLightTheme` changes so flat mode immediately picks up Light vs Dark shadow colors.

### `CHANGELOG.md` — Document the bug fix (during `/implement`)
- **What:** Add a single `### Fixed` entry under the current top version header (no version bump).

## Data Model
None.

## Dependencies
None. No new libraries or R8 keep rule changes.

## Flavour & Resource Audit
- Checked all `app/src/*/res/` directories: `layout_floating_quick_bar.xml` and `colors.xml` exist only in `app/src/main/res/` (no `foss` or `tv` overrides).
- No string resources modified, so no translation cleanup needed.

## Test Plan
- **Automated:**
  - `./gradlew testGoogleDebugUnitTest --tests "za.kilowatch.ultimatefilemanager.ui.FloatingBarBehaviorTest"` (verify no regressions in floating bar defaults/state machine).
  - `./gradlew compileGoogleDebugKotlin` (verify clean compilation).
- **Manual Verification:**
  - Reproduce `images/1.jpeg` (Light theme, File Browser, 1+ items selected): confirm bottom-left and bottom-right corners have zero rectangular shadow artifacts and show a soft rounded pill shadow.
  - Check Dark and AMOLED themes on File Browser (Standalone, Tabbed, Twin Window).
  - Check Network Browser (Standalone, Tabbed, Twin Window), Search, Recent Files, Flat View, and Media Gallery.
  - Check Main Menu floating bottom bar (`cardFloatingBar`) in Light, Dark, and AMOLED themes.
  - Toggle **Bar Effects & Animations** ON and OFF and confirm smooth pill-shaped shadows in both states.
  - Verify scroll auto-hide and selection enter/exit animations show no corner shadow flashing or clipping.

## Risks & Mitigations
- **Parent `ConstraintLayout` clipping during `showAnimated()` / `hideAnimated()`:** Android may apply an offscreen layer while animating `alpha < 1f`. Because the host `ConstraintLayout` has `16dp–24dp` bottom margin and horizontal padding around the centered `FloatingQuickActionBar`, unclipping `FloatingQuickActionBar` prevents corner slicing at rest and keeps the animation crisp.
- **No change to `cardFloatingBar` flat elevation (`0f`):** `StorageBrowserActivity.kt:2575` still passes `elevationDp = 0f` in flat mode, preserving its existing flat appearance while benefiting from consistent shadow colors when glass mode is enabled.
- **Scope creep:** Only `FloatingQuickActionBar.kt` and `LiquidGlassBarView.kt` are modified; no XML layout edits are required.
