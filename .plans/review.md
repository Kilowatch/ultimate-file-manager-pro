# Code Review: UI Theme Switcher (Default, Glassmorphism, Material Design)

## Summary
Reviewed all created and modified Kotlin files, XML layouts, theme overlays, color tokens, and shared drawables for the mobile UI Theme Switcher feature across two parallel audit passes (Kotlin/Lifecycle/Security and Resources/Drawables/TV Isolation). TV isolation (`0` `*_tv.xml` or `drawable-television` edits), XML syntax (`431` files parsed with `0` errors), and `?attr/ufm*` attribute binding completeness all passed cleanly. Two Critical runtime issues (per-frame Binder IPC in `LiquidGlassBarView.draw()` and premature `recreateAllActivities()` cancelling `lifecycleScope` during dual auto-restore in `StorageBrowserActivity`), eight Major issues (lifecycle/recreation, blur/lens consistency, and WCAG AA contrast ratios), and several Minor/Suggestion items were identified and fixed immediately (pre-approved per `/implement` pipeline).

## Findings

### 🔴 Critical
- **[StorageBrowserActivity.kt:2086-2104]** Calling `recreateAllActivities()` inside `if (themeExists)` before `if (configExists)` destroys `StorageBrowserActivity` and cancels `lifecycleScope`, aborting `SettingsBackupManager.performRestore()`. — *Fixed: guard `recreateAllActivities()` on `!configExists`, check if style actually changed, and invalidate `DefaultIconColorManager`.*
- **[LiquidGlassBarView.kt:318-329]** `draw()` / `dispatchDraw()` / `currentCornerRadius()` called `UiStylePrefs.isGlassBlurAllowed(context)` and `DeviceUtils.isTvDevice(context)` on every frame, causing two synchronous Binder IPCs (`PowerManager.isPowerSaveMode` and `Settings.Global.getFloat`) per frame on the UI thread. — *Fixed: cache `cachedUiStyle` and `cachedBlurPermitted` on the view, refreshed only in `applyModeVisuals()`, `onAttachedToWindow()`, and `onWindowFocusChanged()`.*

### 🟠 Major
- **[UfmApplication.kt:429-443, 554-560]** Calling `applyThemeBackground()` on every `onActivityResumed` under `GLASSMORPHISM` overwrote Home-only Custom Canvas wallpapers and re-decoded gallery bitmaps on the main thread. — *Fixed: pass `forceHomeCanvasWallpaper = activity is StorageBrowserActivity` in `onActivityCreated` and avoid re-decoding bitmaps in `onActivityResumed`.*
- **[LiquidGlassBarView.kt:155-184]** `configureFlatStyle()` and `configureGlassStyle()` checked raw `glassEnabled` instead of `effectiveGlassEnabled()`. — *Fixed.*
- **[FileToolsBottomSheet.kt:119-136]** `LiquidGlassLensOverlay` (`lensTools`) was gated on `QuickAccessManager.isEffectsEnabled(ctx)` instead of `UiStylePreset`. — *Fixed: use the same `UiStylePreset` check (`MATERIAL_DESIGN -> false`, `GLASSMORPHISM -> true`, `DEFAULT -> isEffectsEnabled`).*
- **[IconPackImportActivity.kt:346-358]** `applyEffectiveMode()` before `finish()` could recreate the finishing Activity and double-recreate back-stack activities. — *Fixed: call `finish()` first, then apply mode and conditionally recreate only when resolved night polarity did not flip.*
- **[ThemeActivity.kt:212-214, OnboardingAppearanceActivity.kt:144-147]** Unconditional `recreateAllActivities()` / `recreate()` after `applyEffectiveMode()` caused double recreation when resolved night polarity flipped. — *Fixed: added `ThemeHelper.willNightPolarityChange(context, newNightMode)` and only recreate manually when resolved night polarity stays the same.*
- **[themes_ui_style.xml:15-16]** Glassmorphism `colorOnSecondary` had 2.85:1 contrast on `ui_style_glass_secondary` (`#FF818CF8`). — *Fixed: bound to `@color/ui_style_glass_on_primary` (`#FF06202B`, 6.45:1).*
- **[colors.xml:303-317, bg_ui_style_glassmorphism.xml:19]** White-wash glass surfaces (`#38FFFFFF` / `#26FFFFFF`) over the upper-left cyan aurora dropped secondary text contrast to 3.42:1–4.13:1. — *Fixed: switched to dark translucent frosted navy tints (`#8C0C1B33`, `#730E1E36`, `#660F223D`) and softened upper-left aurora bloom to `#2E22D3EE`.*
- **[colors.xml:321]** Material Design (Light) `ui_style_material_primary` (`#FF1A73E8`) achieved 4.10:1–4.30:1 on light surfaces. — *Fixed: darkened to `#FF1565C0` (5.30:1–5.75:1).*

### 🟡 Minor
- **[ThemeHelper.kt:842-844]** Unused `private fun applyMode(mode: Int)` dead code. — *Fixed: removed.*
- **[ThemeColors.kt:7]** Unused `import com.google.android.material.R`. — *Fixed: removed.*
- **[ThemePackManager.kt:381-383]** Double `JSONObject(jsonString)` parsing in `performImportWithMetadata()`. — *Fixed: parse once and share internal helpers.*
- **[ThemePickerUi.kt:53-59]** Disabled rows remained focusable and radio buttons enabled. — *Fixed: toggle `row.isFocusable` and `radios` enabled state.*
- **[OnboardingAppearanceActivity.kt:129-131]** Material You toggle omitted `DefaultIconColorManager.invalidateCache()`. — *Fixed.*
- **[activity_theme.xml, activity_onboarding_appearance.xml]** Hardcoded `@color/mobile_text_primary`/`secondary` on header/card labels. — *Fixed: migrated to `?attr/ufmCardTextPrimary`/`Secondary`.*
- **[themes_ui_style.xml:13,27,69]** Raw `#3367E8F9` hex and missing `tools:targetApi="27"` on `android:windowLightNavigationBar`. — *Fixed.*
- **[bg_view_toggle_container.xml:3]** Retained `@color/ufm_surface` solid to preserve TV byte-identity on `activity_storage_browser_tv.xml`.

### 🔵 Suggestions
- **[layout_ui_style_selector.xml:265]** Added `android:accessibilityLiveRegion="polite"` to `txtUiStyleOverrideNotice`.
- **[UiStylePrefs.kt:30,52]** Used `(context.applicationContext ?: context)` defensively.
- **[UiStylePresetTest.kt]** Added whitespace-trimming test for `fromImportedValue`.
- **[values-night/colors.xml:225]** Removed duplicate `mobile_option_card_default_fill`.
- **[themes.xml:416]** `TransparentBottomSheetDialog` parent migration deferred to a separate follow-up to avoid affecting unrelated sheets.

## Checklist Coverage
- Kotlin Correctness, Coroutines, Lifecycle, Performance, Accessibility, UFMStandard, Flavour Overrides (`foss`), TV Isolation, and Plain-JUnit Rules: **All audited; all actionable findings resolved.**

## Verdict
**Approve** — all Critical, Major, Minor, and actionable Suggestion findings have been resolved.
