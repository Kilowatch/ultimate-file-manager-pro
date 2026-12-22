# Task List: Expanded Modern Theme Collection (15 Total Themes — Mobile Only)

> **Scope:** Per [clarifications.md](file:///F:/Share/UFM/.plans/clarifications.md), this feature is **Mobile only**. Android TV (`activity_theme_tv.xml`, `activity_onboarding_appearance_tv.xml`, TV focus/onboarding flows) remains completely untouched.

## Setup
- [x] [T001] [P] Audit resource flavour overrides (`app/src/foss/res/`, `app/src/amazon/res/`, `app/src/google/res/`, `app/src/mobile/res/`, `app/src/nonfoss/res/`, `app/src/tv/res/`) for any `theme_*`, `material_you_*`, `activity_theme*`, or `themes*.xml` overrides — verify all edits target `app/src/main/res/` cleanly.
- [x] [T002] Update `app/src/main/res/values/strings.xml` with:
  - Updated `theme_tile_subtitle` (reflecting 15 modern themes)
  - New section headers: `theme_section_system`, `theme_section_light`, `theme_section_dark`, `theme_section_oled`
  - New format string: `theme_summary_with_material_you` (`%1$s · Material You`)
  - 22 new name & description strings (`theme_<slug>` and `theme_<slug>_desc`) for all 11 new themes (`midnight_ocean`, `nordic_slate`, `emerald_pine`, `obsidian_gold`, `royal_indigo`, `crimson_ember`, `cyber_mint`, `mocha_dusk`, `soft_sand`, `arctic_frost`, `sage_botanical`).
- [x] [T003] Delete modified English string key `theme_tile_subtitle` from all 18 non-English `app/src/main/res/values-*/strings.xml` files (per repository string-update cleanup rule so no stale translation remains).

## Foundation
- [x] [T004] [P] Create `app/src/main/res/values/themes_palette.xml` defining the 11 pairs of `ThemeOverlay.UFM.<Name>` (surface/background/system bar overrides) and `ThemeOverlay.UFM.<Name>.Colors` (primary/secondary/container accent overrides) matching the palette table in `plan.md`.
- [x] [T005] Create 11 multi-tone circular vector swatch drawables in `app/src/main/res/drawable/bg_theme_<slug>_swatch.xml` (showing canvas, elevated surface band, and accent dot/arc for each new theme).
- [x] [T006] Create 9 subtle vertical gradient root background drawables in `app/src/main/res/drawable/bg_theme_root_<slug>.xml` for the 9 new non-OLED themes (`midnight_ocean`, `nordic_slate`, `emerald_pine`, `royal_indigo`, `crimson_ember`, `mocha_dusk`, `soft_sand`, `arctic_frost`, `sage_botanical`; the 3 OLED themes `AMOLED Black`, `Obsidian Gold`, and `Cyber Mint` use pure `#FF000000` solid black).
- [x] [T007] [P] Extend `app/src/main/java/za/kilowatch/ultimatefilemanager/settings/ThemeHelper.kt`:
  - Add constants `THEME_MIDNIGHT_OCEAN = 4` … `THEME_SAGE_BOTANICAL = 14`, `ThemeCategory` enum, `ThemeDefinition` data class, and `ALL_THEMES` (15 entries).
  - Add pure helpers (no `android.util.Log`): `normalizeTheme(mode)`, `getDefinition(mode)`, `getThemeName(context, mode)`, `getNightMode(mode)`, `isLightTheme(context, mode)`, `isOled(context, mode)`, `getRootBackgroundColor(context)`, `applyThemeBackground(context, rootView)`.
  - Update `isAmoled(context)` to delegate to `isOled(context)` and `applyAmoledBackground(context, rootView)` to delegate to `applyThemeBackground(context, rootView)`.
  - Update `applyTheme(context)` to guard the 11 new overlays to `!DeviceUtils.isTvDevice(context)`, apply surface overlay unconditionally, apply `.Colors` accent overlay only when Material You is inactive, and keep the **Colorblind overlay applied LAST with `force = true`**.
  - Update `saveAndApply(context, theme)` to normalize invalid IDs to `THEME_DARK`.
- [x] [T008] Update `app/src/main/java/za/kilowatch/ultimatefilemanager/UfmApplication.kt` (`onActivityCreated` and `onActivityResumed`) to call `ThemeHelper.applyThemeBackground(activity, root)` on non-TV Activities so OLED true-black and custom theme gradients apply across every screen, and recreate if switching back from OLED/custom-bg to default Light/Dark/System.

## Feature Implementation
- [x] [T009] Create reusable Mobile theme option row layout `app/src/main/res/layout/item_theme_option.xml` (`44dp` frosted squircle + `26dp` swatch, bold title, description, non-clickable/non-focusable `RadioButton`, ripple background, accessible content description).
- [x] [T010] Update Mobile `app/src/main/res/layout/activity_theme.xml` and `app/src/main/java/za/kilowatch/ultimatefilemanager/settings/ThemeActivity.kt`:
  - Mobile branch (`!isTv`): dynamically populate 4 grouped sections (**System Default**, **Light**, **Dark**, **OLED / AMOLED**) from `ThemeHelper.ALL_THEMES` using `item_theme_option.xml`.
  - Add `android:scrollbars="vertical"` and `android:fadeScrollbars="true"` on `NestedScrollView`.
  - Update `selectTheme(theme)` to call `UfmApplication.instance.recreateAllActivities()` whenever `oldTheme != theme` and `ThemeHelper.getNightMode(oldTheme) == ThemeHelper.getNightMode(theme)` (immediate same-polarity switching).
  - Leave TV branch (`isTv`) and `activity_theme_tv.xml` completely untouched.
- [x] [T011] Update `app/src/main/java/za/kilowatch/ultimatefilemanager/settings/SettingsActivity.kt` to refresh `txtAppearanceSubtitle` in `onCreate` and `onResume()` with the exact active localized theme name (`ThemeHelper.getThemeName(...)`), appending `· Material You` via `R.string.theme_summary_with_material_you` when Material You is active on Android 12+ Mobile (skip TV).
- [x] [T012] Update Mobile `app/src/main/res/layout/activity_onboarding_appearance.xml`, `app/src/main/java/za/kilowatch/ultimatefilemanager/onboarding/OnboardingAppearanceActivity.kt`, and `app/src/main/java/za/kilowatch/ultimatefilemanager/onboarding/BaseOnboardingStepActivity.kt`:
  - Mobile branch (`!isTv`): dynamically populate all 15 themes grouped into 4 sections using `item_theme_option.xml` inside a scrollable container with fading vertical scrollbars.
  - Update the live preview card at top of Mobile onboarding to reflect the selected theme's canvas, surface, and accent colors.
  - Update `BaseOnboardingStepActivity.kt:84` to call `ThemeHelper.applyThemeBackground(this, rootView)`.
  - Leave TV branch (`isTv`) and `activity_onboarding_appearance_tv.xml` completely untouched.
- [x] [T013] Update hardcoded `THEME_LIGHT` / `THEME_AMOLED` polarity and background checks to use `ThemeHelper.isLightTheme()` / `ThemeHelper.getRootBackgroundColor()` in:
  - `app/src/main/java/za/kilowatch/ultimatefilemanager/storage/FileToolsBottomSheet.kt` (L112)
  - `app/src/main/java/za/kilowatch/ultimatefilemanager/ui/FloatingQuickActionBar.kt` (L118–120)
  - `app/src/main/java/za/kilowatch/ultimatefilemanager/storage/EdgeMenuOverlayController.kt` (L422–429)
  - `app/src/main/java/za/kilowatch/ultimatefilemanager/storage/StorageBrowserActivity.kt` (L2574–2575, L2615–2628)

## Polish & Testing
- [x] [T014] Create unit tests `app/src/test/java/za/kilowatch/ultimatefilemanager/settings/ThemeHelperTest.kt` verifying:
  - Exactly 15 unique theme IDs (`0..14`)
  - Category counts: 1 `SYSTEM`, 4 `LIGHT`, 7 `DARK`, 3 `OLED` (10 Dark/OLED total)
  - `isOled` returns true strictly for `AMOLED`, `OBSIDIAN_GOLD`, and `CYBER_MINT`
  - `normalizeTheme` preserves `0..14` and falls back to `THEME_DARK` for invalid values (`-1`, `15`, `999`)
  - `getNightMode` maps all 4 Light themes to `MODE_NIGHT_NO`, `THEME_SYSTEM` to `MODE_NIGHT_FOLLOW_SYSTEM`, and all 10 Dark/OLED themes to `MODE_NIGHT_YES`.
  - Verify the test fails if an invalid ID or wrong OLED count is introduced (sanity check before trusting green).
- [x] [T015] Run `./gradlew testMobileGoogleDebugUnitTest --tests "za.kilowatch.ultimatefilemanager.settings.ThemeHelperTest"` and verify all assertions pass.
- [x] [T016] Compile Mobile Google debug build (`./gradlew assembleMobileGoogleDebug`) to verify all XML overlays, drawables, strings, and Kotlin code compile cleanly. (Run single variant only.)
- [x] [T017] Run `python -u translate_strings.py verify` to sync translations for all new English strings.
