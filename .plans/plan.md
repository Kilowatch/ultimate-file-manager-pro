# Implementation Plan: UI Theme Switcher (Default, Glassmorphism, Material Design)

**Spec Reference:** [.plans/spec.md](spec.md) · **GitHub Issue:** [#99](https://github.com/Kilowatch/ultimate-file-manager-pro/issues/99)

## Goals
Implement a mobile-only, top-level UI theme switcher allowing users to switch seamlessly between **Default**, **Glassmorphism**, and **Material Design** across all mobile screens, browser containers (Standalone, Tabbed, Twin Window), and store flavours (Google Play, Amazon, FOSS), while:
- Leaving **Default** mode and **Android TV** 100% visually unchanged.
- Driving surface styling centrally through runtime-swappable `?attr/ufm*` theme overlays and shared drawables rather than duplicating layouts.
- Preserving the user's saved Default color palette, theme mode, and Material You preferences when Glassmorphism or Material Design overrides them, and restoring them automatically when switching back to Default.
- Integrating the selector into the mobile **Appearance** screen, mobile **Onboarding**, **Settings Backup & Restore**, and **Theme Pack** export/import with full backward compatibility.

---

## Architecture Overview

### 1. Central Theme-Attribute & Overlay Layering (Zero Layout Duplication)
UFM already uses runtime-swappable `?attr/ufm*` theme attributes (proven by Colorblind Mode in `attrs.xml` and `themes_colorblind.xml`) and routes all 168 Activities through `ThemeHelper.applyTheme(this)` before `super.onCreate()`. We extend this exact pattern for UI styles:

```mermaid
flowchart TD
    A["Activity.onCreate() -> ThemeHelper.applyTheme(this)"] --> B{"DeviceUtils.isTvDevice?"}
    B -- "Yes (TV)" --> C["Frozen Theme.UltimateFileManager.Tv\n+ AMOLED (if set) + Colorblind\n(UI Style ignored)"]
    B -- "No (Mobile)" --> D{"UiStylePrefs.getEffectiveStyle()"}
    D -- "DEFAULT" --> E["Existing behavior unchanged:\nSaved palette + Material You + Custom Canvas"]
    D -- "GLASSMORPHISM" --> F["Night mode = YES\nSkip palette & Material You\nApply ThemeOverlay.UFM.UiStyle.Glassmorphism\nLayered glass backdrop + API 31+ blur (graceful fallback)"]
    D -- "MATERIAL_DESIGN" --> G["Night mode = FOLLOW_SYSTEM\nSkip palette & Material You\nApply ThemeOverlay.UFM.UiStyle.MaterialDesign\nOpaque M3 tonal surfaces + blur/glass disabled"]
    E --> H["Apply Colorblind Overlay LAST (if enabled)"]
    F --> H
    G --> H
```

### 2. Surface Attribute Tokenization (`@color/` → `?attr/ufm*`)
Because Android `@color/...` references bind at inflation time while `?attr/...` resolves through the active `ThemeOverlay`, we introduce a compact set of appearance-neutral `?attr/ufm*` surface attributes:
- Every attribute defaults in **both** `Base.Theme.UltimateFileManager` and `Base.Theme.UltimateFileManager.Tv` to the exact `@color/...` it replaces → **Default mode and TV render byte-identical to today**.
- Updating ~20 shared mobile drawables (`bg_dialog_glass.xml`, `bg_btn_icon_frosted.xml`, `bg_reindex_option_card.xml`, `bg_dropdown_glass.xml`, etc.) automatically themes every dialog, sheet, dropdown, tab pill, and option card that references them.
- A targeted mechanical sweep converts hardcoded `@color/mobile_glass_*` / `@color/mobile_card_text_*` / `@color/mobile_file_divider` attributes to `?attr/ufm*` across the ~382 mobile layouts in `app/src/main/res/layout/` (excluding all `*_tv.xml`) plus the 5 mobile layout overrides in `app/src/foss/res/layout/`.

### 3. Glassmorphism Blur & Material Design Opaque Enforcement
UFM already ships real-time blur infrastructure (`LiquidGlassBarView` / Dimezis `BlurView`, `LiquidGlassLensOverlay`, and `FileToolsBottomSheet` `FLAG_BLUR_BEHIND` / `setBackgroundBlurRadius` on API 31+):
- **Glassmorphism:** Enables translucent frosted surfaces (`ThemeOverlay.UFM.UiStyle.Glassmorphism`), a layered dark aurora/midnight root backdrop (`bg_ui_style_glassmorphism.xml`), luminous 1dp glass borders, `LiquidGlassBarView` backdrop blur, and API 31+ dialog/sheet `setBackgroundBlurRadius` (guarded by `UiStylePrefs.isGlassBlurAllowed(context)` which checks API level, power-save mode, and accessibility reduced-transparency so older/low-end devices fall back cleanly to high-legibility frosted translucency).
- **Material Design:** Applies `ThemeOverlay.UFM.UiStyle.MaterialDesign` (DayNight light + dark tonal surfaces using Material 3 surface containers and subtle outline strokes), sets `ufmDialogHighlight` to `@android:color/transparent`, paints a flat opaque root surface (no gradient), and forces `LiquidGlassBarView` / `FileToolsBottomSheet` blur/refraction **off** so zero glass or blur artifacts remain.

### 4. Storage, Lifecycle Reconciliation & Backup
- **Storage:** Single string key `"ui_style_preset"` inside existing `"ufm_prefs"` `SharedPreferences`. Automatically pre-warmed in `UfmApplication.onCreate()` and automatically included in `SettingsBackupManager` export/restore under `"ufm_prefs"` (`backup_pref_theme_sort`) without bumping backup version.
- **Back-stack Recreation:** Switching style calls `UfmApplication.instance.recreateAllActivities()` (from `ThemeActivity`) or `recreate()` (from `OnboardingAppearanceActivity`), backed by `appliedUiStyleByActivity` tracking in `UfmApplication`'s `ActivityLifecycleCallbacks.onActivityResumed()` so no open tab, Twin Window pane, or back-stack Activity can drift out of sync.

---

## Files to Create

### `app/src/main/java/za/kilowatch/ultimatefilemanager/settings/UiStylePreset.kt` — Pure-Kotlin enum & parser
- **What:** Defines `enum class UiStylePreset(val prefValue: String)` with `DEFAULT("default")`, `GLASSMORPHISM("glassmorphism")`, `MATERIAL_DESIGN("material_design")`, plus `fromPrefValue(raw: String?): UiStylePreset` (unknown/null/corrupt → `DEFAULT`).
- **Key details:** Pure Kotlin with zero Android/Log imports so plain-JUnit unit tests run cleanly without `isReturnDefaultValues`.

### `app/src/main/java/za/kilowatch/ultimatefilemanager/settings/UiStylePrefs.kt` — Persistence, TV guard & blur capability helper
- **What:** Reads/writes `"ui_style_preset"` in `"ufm_prefs"` `SharedPreferences`.
- **Key details:**
  - `getSavedStyle(context: Context): UiStylePreset` — raw persisted value (defaults to `DEFAULT`).
  - `getEffectiveStyle(context: Context): UiStylePreset` — returns `DEFAULT` unconditionally when `DeviceUtils.isTvDevice(context)` is `true`.
  - `saveStyle(context: Context, style: UiStylePreset)` — writes synchronously/commits safely and updates in-memory cache.
  - `invalidateCache()` — called from `SettingsBackupManager.performRestore()` when `"ufm_prefs"` is restored.
  - `isPresetOverridingPalette(context: Context): Boolean` — `getEffectiveStyle(context) != UiStylePreset.DEFAULT`.
  - `isGlassBlurAllowed(context: Context): Boolean` — true only when `getEffectiveStyle == GLASSMORPHISM`, API >= 31, not TV, and not in power-save / reduced-transparency mode.

### `app/src/main/java/za/kilowatch/ultimatefilemanager/settings/UiStylePickerUi.kt` — Reusable mobile 3-style selector controller
- **What:** Shared UI binder (matching `ThemePickerUi.kt` pattern) used by both `ThemeActivity` and `OnboardingAppearanceActivity`.
- **Key details:**
  - Binds the 3 visual style cards (`Default`, `Glassmorphism`, `Material Design`) inside an included `layout_ui_style_selector.xml`.
  - Updates selected stroke/checkmark/content-description state (`cd_theme_selected`).
  - Controls visibility of the inline override banner (`txtUiStyleOverrideNotice`) explaining that Color Palette & Theme Mode are overridden while Glassmorphism or Material Design is active.

### `app/src/main/res/values/themes_ui_style.xml` & `app/src/main/res/values-night/themes_ui_style.xml` — Preset ThemeOverlays
- **What:** Defines `ThemeOverlay.UFM.UiStyle.Glassmorphism` and `ThemeOverlay.UFM.UiStyle.MaterialDesign` (light in `values/`, dark in `values-night/`).
- **Key details:**
  - `ThemeOverlay.UFM.UiStyle.Glassmorphism`: translucent frosted surfaces (`ufmHeaderSurface`, `ufmCardSurface`, `ufmCardSurfaceThick`, `ufmDialogSurface`), luminous borders (`ufmSurfaceStroke`), top glass sheen (`ufmDialogHighlight`), crisp high-contrast light text (`ufmCardTextPrimary`, `ufmCardTextSecondary`), cool cyan/ice accent (`colorPrimary`, `colorSecondary`).
  - `ThemeOverlay.UFM.UiStyle.MaterialDesign`: opaque Material 3 tonal surfaces (`colorSurface`, `colorSurfaceContainer*`, `ufmHeaderSurface`, `ufmCardSurface`, `ufmDialogSurface`, `ufmQuickBarSurface`, `ufmFloatingBarSurface`, `ufmBreadcrumbSurface`), subtle Material outline strokes, transparent `ufmDialogHighlight`, zero glass translucency.

### `app/src/main/res/drawable/bg_ui_style_glassmorphism.xml` — Layered Glassmorphism backdrop
- **What:** Rich multi-stop dark midnight/indigo/teal radial+linear gradient layer-list giving frosted translucent cards and dialogs visible depth and contrast even without wallpaper blur.

### `app/src/main/res/drawable/ic_ui_style_default.xml`, `ic_ui_style_glassmorphism.xml`, `ic_ui_style_material.xml` — Mini preview icons
- **What:** Clean vector thumbnails representing each of the 3 UI styles inside the selector cards. (Internal UI illustrations for the Appearance/Onboarding cards — not user-customizable toolbar/file icons, so no icon-pack registration required.)

### `app/src/main/res/layout/layout_ui_style_selector.xml` — Reusable mobile 3-card UI style picker layout
- **What:** Section header (`UI Style`), 3 `UFMStandard`-compliant option cards (Default, Glassmorphism, Material Design) with preview icon, title, subtitle, and active selection radio/indicator, plus the override info banner shown when a non-Default preset is active.

### `app/src/test/java/za/kilowatch/ultimatefilemanager/settings/UiStylePresetTest.kt` — Unit tests
- **What:** Plain-JUnit tests verifying `UiStylePreset.fromPrefValue` (all valid values, null, empty, unknown/future strings, case sensitivity) and ThemePack JSON backward compatibility parsing.

---

## Files to Modify

### `app/src/main/res/values/attrs.xml` — Declare runtime-swappable surface attributes
- **What:** Add 15 `format="color"` surface attributes (`ufmHeaderSurface`, `ufmCardSurface`, `ufmCardSurfaceThick`, `ufmSurfaceStroke`, `ufmSurfaceRipple`, `ufmFrostedFill`, `ufmDialogSurface`, `ufmDialogHighlight`, `ufmCardTextPrimary`, `ufmCardTextSecondary`, `ufmQuickBarSurface`, `ufmFloatingBarSurface`, `ufmBreadcrumbSurface`, `ufmFileDivider`, `ufmOptionCardDefaultFill`).
- **Key details:** Follows the exact Colorblind attribute convention already documented in `attrs.xml:11–96`.

### `app/src/main/res/values/colors.xml` & `app/src/main/res/values-night/colors.xml` — Preset color tokens
- **What:** Add `mobile_option_card_default_fill` (`#0D000000` light / `#14FFFFFF` dark) plus dedicated `ui_style_glass_*` and `ui_style_material_*` color tokens (light and dark variants for Material Design).

### `app/src/main/res/values/themes.xml` — Default attribute bindings
- **What:** Bind all 15 new `?attr/ufm*` attributes to their exact existing `@color/...` defaults in **both** `Base.Theme.UltimateFileManager` (lines 10–131) and `Base.Theme.UltimateFileManager.Tv` (lines 137–258).
- **Key details:** Guarantees Default mode and TV remain 100% visually unchanged and no missing-attr inflation crashes can occur.

### `app/src/main/java/za/kilowatch/ultimatefilemanager/settings/ThemeHelper.kt` — Top-level preset application
- **What:** Update `getNightMode()`, `applyTheme()` (lines 341–404), `applyThemeBackground()` (lines 448–480), and `isOled()`/`isLightTheme()` to check `UiStylePrefs.getEffectiveStyle(context)` on mobile (`!isTv`).
- **Key details:**
  - `DEFAULT`: untouched existing code path.
  - `GLASSMORPHISM`: forces `MODE_NIGHT_YES`, skips palette/Material You/custom-icon-seed overlays, applies `R.style.ThemeOverlay_UFM_UiStyle_Glassmorphism` (`force = true`), allows Custom Canvas wallpaper to show behind translucent glass in `applyThemeBackground()` (falling back to `R.drawable.bg_ui_style_glassmorphism` when no Custom Canvas wallpaper is active), then applies Colorblind overlay last if enabled.
  - `MATERIAL_DESIGN`: uses `MODE_NIGHT_FOLLOW_SYSTEM`, skips palette/Material You/custom-icon-seed overlays, applies `R.style.ThemeOverlay_UFM_UiStyle_MaterialDesign` (`force = true`), suppresses global Custom Canvas wallpaper and paints flat opaque `ThemeColors.surface(context)` in `applyThemeBackground()`, then applies Colorblind overlay last if enabled.
  - `getEffectiveNightMode(context)` helper cleanly encapsulates night mode resolution so `ThemeActivity` and `OnboardingAppearanceActivity` know when to call `recreateAllActivities()`/`recreate()`.

### `app/src/main/java/za/kilowatch/ultimatefilemanager/UfmApplication.kt` — Pre-warm, DynamicColors guard & lifecycle sync
- **What:**
  - Pre-warm `UiStylePrefs.getSavedStyle(this)` in `onCreate()` (lines 285–296).
  - Update `DynamicColors` precondition (lines 352–362) to also require `!UiStylePrefs.isPresetOverridingPalette(activity)`.
  - Add `appliedUiStyleByActivity = WeakHashMap<Activity, UiStylePreset>()` alongside `appliedThemeByActivity` (line 381); record in `onActivityCreated()`, reconcile in `onActivityResumed()` (triggering `activity.recreate()` on mismatch), and trigger root background enforcement in `onActivityCreated()` whenever `UiStylePrefs.getEffectiveStyle(activity) != UiStylePreset.DEFAULT`.

### `app/src/main/java/za/kilowatch/ultimatefilemanager/ui/LiquidGlassBarView.kt` & `app/src/main/java/za/kilowatch/ultimatefilemanager/storage/FileToolsBottomSheet.kt` — Style-aware blur/glass behavior
- **What:**
  - In `LiquidGlassBarView.kt`: when `UiStylePrefs.getEffectiveStyle(context) == MATERIAL_DESIGN`, force `glassEnabled = false` and paint solid opaque `?attr/ufmFloatingBarSurface` (no blur/lens). When `GLASSMORPHISM`, enable backdrop blur when `UiStylePrefs.isGlassBlurAllowed(context)` is true, else translucent frosted fallback.
  - In `FileToolsBottomSheet.kt` (lines 71–75): when `MATERIAL_DESIGN`, skip `FLAG_BLUR_BEHIND` / `setBackgroundBlurRadius`; when `GLASSMORPHISM`, enable window blur if `UiStylePrefs.isGlassBlurAllowed(ctx)` is true.

### Shared Mobile Drawables (`app/src/main/res/drawable/`) — ~20 files
- **What:** Replace hardcoded `@color/dialog_glass_bg`, `@color/tv_glass_highlight`, `@color/mobile_glass_white_10`, `@color/mobile_glass_stroke`, `@color/mobile_glass_ripple`, `@color/mobile_glass_card`, `@color/mobile_glass_card_thick`, `@color/mobile_glass_header`, `@color/breadcrumb_bar_bg`, `@color/quick_bar_bg`, and `#0D000000` with `?attr/ufm*` in:
  - `bg_dialog_glass.xml`, `bg_btn_icon_frosted.xml`, `bg_reindex_option_card.xml`, `bg_dropdown_glass.xml`, `bg_bottom_sheet_glass.xml`, `bg_sheet_glass.xml`, `bg_breadcrumb_bar.xml`, `bg_recents_status_glass.xml`, `bg_tab_pill_active.xml`, `bg_tab_pill_inactive.xml`, `bg_tab_add_button.xml`, `bg_chip_unselected.xml`, `bg_badge_bubble.xml`, `bg_squircle_nested_icon.xml`, `bg_edge_menu_handle.xml`, `bg_url_box.xml`, `bg_view_toggle_container.xml`, `bg_badge_step_pill.xml`, `bg_category_count_pill.xml`, `bg_popup_dropdown_glass.xml`.
- **Key details:** Leave `app/src/main/res/drawable-television/bg_dialog_glass.xml` completely untouched so TV dialogs stay frozen.

### Mobile Layout Surface Sweep (`app/src/main/res/layout/*.xml` + `app/src/foss/res/layout/*.xml`)
- **What:** Mechanical `@color/...` → `?attr/ufm*` conversion across mobile-only layouts (excluding all `*_tv.xml` files) for the 9 hardcoded mobile surface/card tokens (`mobile_glass_header`, `mobile_glass_card`, `mobile_glass_card_thick`, `mobile_glass_stroke`, `mobile_glass_ripple`, `mobile_glass_white_10`, `dialog_glass_bg`, `mobile_card_text_primary`, `mobile_card_text_secondary`, `mobile_file_divider`), including the 5 mobile overrides in `app/src/foss/res/layout/` (`activity_about.xml`, `activity_add_online_storage.xml`, `activity_online_storage_manager.xml`, `activity_rate_us.xml`, `activity_supporter_loyalty_foss.xml`).
- **Key details:** Because every `?attr/ufm*` defaults to the exact `@color/...` it replaces, this sweep is 100% appearance-neutral in `DEFAULT` mode and can be verified with a deterministic script + build check.

### `app/src/main/java/za/kilowatch/ultimatefilemanager/settings/ThemePickerUi.kt` — Resolve card & stroke via `?attr/`
- **What:** Replace `ContextCompat.getColor(context, R.color.mobile_glass_card)` and `R.color.mobile_glass_stroke` (lines 70–71) with `ThemeColors.resolveAttr(context, R.attr.ufmCardSurface)` and `R.attr.ufmSurfaceStroke` (and add `resolveAttr` helper to `ThemeColors.kt`), plus add `setEnabledState(enabled: Boolean)` to dim/disable palette cards when a non-Default UI style preset is active.

### `app/src/main/java/za/kilowatch/ultimatefilemanager/settings/ThemeActivity.kt` & `app/src/main/res/layout/activity_theme.xml` — Mobile Appearance UI
- **What:**
  - Include `layout_ui_style_selector.xml` at the top of `contentLayout` in `activity_theme.xml` (mobile only; `activity_theme_tv.xml` untouched).
  - In `ThemeActivity.kt` inside `if (!isTv)`: bind `UiStylePickerUi`; on selection, save via `UiStylePrefs.saveStyle(this, style)`, apply night mode via `ThemeHelper.applyMode(...)`, invalidate `DefaultIconColorManager`, and call `UfmApplication.instance.recreateAllActivities()`.
  - Dim/disable Material You card and `layoutThemeGroups` (with the override banner visible) whenever `style != UiStylePreset.DEFAULT`; re-enable immediately when switching back to `DEFAULT`.

### `app/src/main/java/za/kilowatch/ultimatefilemanager/onboarding/OnboardingAppearanceActivity.kt` & `app/src/main/res/layout/activity_onboarding_appearance.xml` — Mobile Onboarding UI
- **What:**
  - Include `layout_ui_style_selector.xml` in `activity_onboarding_appearance.xml` above Material You / `layoutThemeGroups` (mobile only; `activity_onboarding_appearance_tv.xml` untouched).
  - In `OnboardingAppearanceActivity.kt` inside `if (!isTv)`: bind `UiStylePickerUi`; on selection, save `UiStylePrefs.saveStyle(this, style)`, apply night mode, update `cardThemePreview` (showing the active preset name/desc/icon when Glassmorphism or Material Design is selected, or the saved palette when Default is selected), and call `recreate()`.
  - Ensure `onSaveCurrentSelection()` persists the selected `UiStylePreset` before Next/Skip.

### `app/src/main/java/za/kilowatch/ultimatefilemanager/settings/SettingsBackupManager.kt` — Cache invalidation on restore
- **What:** In `performRestore()` (around line 1173, inside `if ("ufm_prefs" in selectedPrefIds)`), call `UiStylePrefs.invalidateCache()` alongside `DefaultIconColorManager.invalidateCache()`. (Export and restore of `"ui_style_preset"` inside `"ufm_prefs"` work automatically with zero schema version bump.)

### `app/src/main/java/za/kilowatch/ultimatefilemanager/settings/ThemePackManager.kt`, `IconPackImportActivity.kt`, `StorageBrowserActivity.kt` — Theme Pack export/import
- **What:**
  - In `ThemePackManager.buildExportJson()` (lines 212–275): when `!DeviceUtils.isTvDevice(context)`, write optional top-level `"uiStyle": UiStylePrefs.getSavedStyle(context).prefValue` (keeping `"version": 1`).
  - Add `data class ThemePackImportResult(val success: Boolean, val overrides: Map<String, IconOverride>, val uiStyle: UiStylePreset?)` and `performImportWithMetadata(context, sourceFile, password)`. Keep existing `performImport(...)` delegating to it for full signature compatibility.
  - In `IconPackImportActivity.kt` and `StorageBrowserActivity.kt` auto-restore: when `!DeviceUtils.isTvDevice(context)` and `result.uiStyle != null`, show a note in the import summary indicating the included UI style (in `IconPackImportActivity`), apply `UiStylePrefs.saveStyle(context, result.uiStyle)` automatically alongside icons, and call `UfmApplication.instance.recreateAllActivities()` on manual import if changed. On TV, `result.uiStyle` is silently ignored.

### `app/src/main/res/values/strings.xml` — Translatable UI strings
- **What:** Add translatable strings for the UI Style section title, 3 style names & descriptions (`ui_style_default`, `ui_style_glassmorphism`, `ui_style_material_design` + `*_desc`), override notice (`ui_style_override_notice`), and accessibility descriptions. Run `python -u translate_strings.py verify` as the final implementation task.

---

## Data Model

### `UiStylePreset` (enum)
| Enum Value | `prefValue` (stored in `ufm_prefs["ui_style_preset"]`) | Night Mode | Palette / Material You | Blur / Glass Effects |
|---|---|---|---|---|
| `DEFAULT` | `"default"` | User's saved `theme_mode` | Active (unchanged) | Existing default behavior |
| `GLASSMORPHISM` | `"glassmorphism"` | `MODE_NIGHT_YES` | Overridden (saved values preserved) | Enabled (API 31+ blur w/ frosted fallback) |
| `MATERIAL_DESIGN` | `"material_design"` | `MODE_NIGHT_FOLLOW_SYSTEM` | Overridden (saved values preserved) | Disabled (opaque M3 tonal surfaces) |

### Theme Pack JSON Extension (`.UFMTheme`, `version: 1` — additive & backward-compatible)
```json
{
  "version": 1,
  "exportedAt": 1700000000000,
  "uiStyle": "glassmorphism",
  "iconOverrides": { ... }
}
```
- Older `.UFMTheme` files lacking `"uiStyle"` parse `uiStyle = null` (leave current UI style unchanged).
- Older app versions ignore the unknown top-level `"uiStyle"` field.

---

## Dependencies
- **No new third-party dependencies.** Reuses existing Material 3 Expressive (`Theme.Material3Expressive.DayNight.NoActionBar`), AndroidX AppCompat, and already-bundled Dimezis `BlurView` v4.0.0 + Android API 31+ `RenderEffect` / window blur APIs.

---

## Test Plan
1. **Unit Tests (`./gradlew testMobileGoogleDebugUnitTest`):**
   - `UiStylePresetTest`: verify parsing of `"default"`, `"glassmorphism"`, `"material_design"`, `null`, `""`, and unknown/future values → `DEFAULT`.
   - Verify Theme Pack JSON export/import round-trip with and without `"uiStyle"` (backward compatibility).
2. **Multi-Flavour Build Verification:**
   - `./gradlew assembleMobileGoogleDebug`
   - `./gradlew assembleMobileFossDebug` (verifies the 5 `app/src/foss/res/layout/` mobile overrides)
   - `./gradlew assembleTvGoogleDebug` (verifies zero regressions on TV resources/code)
3. **Device / Manual Verification (Mobile & Android TV):**
   - **FR-01 / FR-04:** Switch Default → Glassmorphism → Material Design → Default in `ThemeActivity`; verify immediate update across Storage Dashboard, Standalone browser, Tabbed browser, Twin Window, Settings, bottom sheets, dialogs, and dropdowns.
   - **FR-02:** Set a custom palette (e.g., Midnight Ocean) + Material You in Default → switch to Glassmorphism (verify override banner + dimmed palette controls) → switch back to Default (verify Midnight Ocean & Material You are restored intact).
   - **FR-03:** Force-stop and relaunch app in each style; verify persistence and fresh-install default = `Default`.
   - **FR-06:** Walk through mobile Onboarding Appearance step; verify live preview and immediate style change.
   - **FR-07 / FR-08:** Export Settings Backup & Theme Pack in Glassmorphism, switch to Default, restore/import both, and verify Glassmorphism restores cleanly. Import an older backup/pack without `uiStyle` and verify no errors.
   - **NFR-01 / NFR-02 / NFR-03:** Verify smooth scrolling in large directories and legible contrast in both Light and Dark system modes for Material Design, and clean frosted rendering in Glassmorphism (including power-save / blur-off fallback).
   - **NFR-05:** Verify Android TV Appearance, Onboarding, Settings, dialogs, and D-pad focus remain 100% unchanged and ignore any imported mobile `uiStyle`.

---

## Risks & Mitigations
- **Risk: Missing `?attr/ufm*` default causes inflation crash on TV or dialogs.**
  → *Mitigation:* Define every new `?attr/ufm*` default in **both** `Base.Theme.UltimateFileManager` and `Base.Theme.UltimateFileManager.Tv` in `values/themes.xml`, and verify all flavours build cleanly (`mobileGoogle`, `mobileFoss`, `tvGoogle`).
- **Risk: Glassmorphism blur causes scroll jank or visual artifacts on older/low-end devices.**
  → *Mitigation:* Gate real-time window/view blur behind `UiStylePrefs.isGlassBlurAllowed()` (API 31+, not power-save, not reduced-transparency); provide a high-contrast layered gradient + frosted translucent surface fallback that looks polished even with blur off.
- **Risk: Hardcoded `@color/mobile_glass_*` left behind in a few mobile layouts or `foss` overrides causes mixed-style screens.**
  → *Mitigation:* Run an automated verification grep across `app/src/main/res/layout/` (excluding `*_tv.xml`) and `app/src/foss/res/layout/` after the sweep to confirm zero unintended hardcoded mobile surface tokens remain.
- **Risk: Back-stack activities or Twin Window panes keep stale styling after switching presets.**
  → *Mitigation:* Call `UfmApplication.instance.recreateAllActivities()` on switch AND track `appliedUiStyleByActivity` in `UfmApplication`'s `onActivityResumed()` as a safety net.
- **Risk: Material You DynamicColors bleeds into Glassmorphism or Material Design presets.**
  → *Mitigation:* Guard both `UfmApplication`'s `DynamicColors.applyToActivitiesIfAvailable` precondition and `ThemeHelper.applyTheme()` with `!UiStylePrefs.isPresetOverridingPalette(context)`.
