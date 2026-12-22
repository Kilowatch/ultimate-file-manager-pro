# Implementation Plan: Expanded Modern Theme Collection (15 Total Themes)

## Goals
Expand Ultimate File Manager Pro from 4 themes to **15 free, professional, modern themes** (1 System Default, 4 Light, 10 Dark / OLED) on **Mobile only** (per [clarifications.md](file:///F:/Share/UFM/.plans/clarifications.md) — **Android TV is explicitly out of scope and remains completely untouched**), synchronized across:
1. **Theme engine & app-wide styling** (`ThemeHelper`, theme overlays, root canvas gradients/OLED black, system bars, `UfmApplication`)
2. **Theme picker** (`ThemeActivity` Mobile only; TV branch untouched)
3. **Settings → Appearance** (`SettingsActivity` active theme summary, appending `· Material You` when Material You is enabled on Android 12+ Mobile)
4. **Onboarding Wizard** (`OnboardingAppearanceActivity` Mobile only; TV layout/flow untouched)
5. **Backup / Transfer / Compatibility** (existing prefs & backups preserved, unknown values safely fall back)

Satisfies every requirement and success criterion in [spec.md](file:///F:/Share/UFM/.plans/spec.md) (FR-01 through FR-14, NFR-01 through NFR-05).

---

## Architecture Overview

```mermaid
flowchart TD
    A["ThemeHelper (Single Source of Truth)"] --> B["ThemeDefinition Registry (15 themes, IDs 0..14)"]
    A --> C["applyTheme(context)"]
    C --> D["1. AppCompatDelegate night mode (NO / YES / FOLLOW_SYSTEM)"]
    D --> E["2. TV base theme reset (if TV)"]
    E --> F["3. Theme surface overlay (ThemeOverlay.UFM.&lt;Name&gt;)"]
    F --> G["4. Theme accent overlay (.Colors) — skipped if Material You active on Android 12+ Mobile"]
    G --> H["5. DefaultIconColorManager DynamicColors (existing Light/Dark/AMOLED only, when no Material You & no Colorblind)"]
    H --> I["6. Colorblind overlay (force=true, ALWAYS LAST)"]

    A --> J["applyThemeBackground(context, rootView)"]
    J --> K["UfmApplication (onActivityCreated / onActivityResumed)"]

    B --> L["ThemeActivity (Mobile & TV)"]
    B --> M["OnboardingAppearanceActivity (Mobile & TV)"]
    B --> N["SettingsActivity (txtAppearanceSubtitle)"]
```

### Key Decisions
1. **Backward-compatible integer IDs (`0..14`)** stored under existing `ufm_prefs` / `theme_mode` key — zero schema migration, existing backups and `SettingsTransferManager` keep working automatically. Unknown/out-of-range IDs normalize to `THEME_DARK`.
2. **Two-layer ThemeOverlay pattern** matching the existing AMOLED design:
   - `ThemeOverlay.UFM.<Name>` — surface, window/canvas background, `colorSurfaceVariant`, `statusBarColor`, `navigationBarColor` (always applied).
   - `ThemeOverlay.UFM.<Name>.Colors` — `colorPrimary`, `colorOnPrimary`, `colorPrimaryContainer`, `colorOnPrimaryContainer`, `colorSecondary`, `colorOnSecondary` (suppressed when Material You is active on Android 12+ Mobile so wallpaper colors override accents while keeping the theme's canvas/mood).
   - **Colorblind overlay remains last (`force = true`)** so accessibility always wins.
3. **Reusable data-driven picker rows** (`item_theme_option.xml` / `item_theme_option_tv.xml`) rendered dynamically from `ThemeHelper.ALL_THEMES` into 4 sections (System Default, Light, Dark, OLED / AMOLED) inside `ThemeActivity` and `OnboardingAppearanceActivity` — eliminates duplicating 15 cards × 4 layouts.
4. **Same-polarity recreation fix**: Previously `ThemeActivity` only called `recreateAllActivities()` for `DARK ↔ AMOLED`. Now switching between *any* two themes with the same resolved night polarity (e.g., Dark ↔ Midnight Ocean, Soft Sand ↔ Arctic Frost) triggers `recreateAllActivities()` so the new overlay and canvas apply immediately across all open screens.
5. **Generalize `applyAmoledBackground` → `applyThemeBackground`**: OLED themes (`AMOLED Black`, `Obsidian Gold`, `Cyber Mint`) paint pure `#FF000000`. The other new themed modes paint their dedicated root background drawable/color (subtle gradient or solid tone) so the visual difference is unmistakable across every Activity.

### Complete 15-Theme Palette Specification

| ID | Constant | Category | Canvas / Bg | Elevated Surface | Accent (`colorPrimary`) | `onPrimary` | Secondary Accent |
|---:|---|---|---|---|---|---|---|
| 0 | `THEME_LIGHT` | Light | `#FFF5F5F5` | `#FFFFFFFF` | `#FF1C2B3A` | `#FFFFFFFF` | existing |
| 1 | `THEME_DARK` | Dark | existing | existing | `#FF80D0F5` | `#FF0B1729` | existing |
| 2 | `THEME_SYSTEM` | System | follows OS | follows OS | follows OS | follows OS | follows OS |
| 3 | `THEME_AMOLED` | OLED | `#FF000000` | `#FF0A0A0A` | `#FF80D0F5` | `#FF0B1729` | existing |
| 4 | `THEME_MIDNIGHT_OCEAN` | Dark | `#FF0B1628` | `#FF13243E` | `#FF38BDF8` | `#FF061A2B` | `#FF7DD3FC` |
| 5 | `THEME_NORDIC_SLATE` | Dark | `#FF1D2430` | `#FF283140` | `#FF88C0D0` | `#FF0F1B22` | `#FF81A1C1` |
| 6 | `THEME_EMERALD_PINE` | Dark | `#FF0E1B16` | `#FF162922` | `#FF34D399` | `#FF052218` | `#FF6EE7B7` |
| 7 | `THEME_OBSIDIAN_GOLD` | OLED | `#FF000000` | `#FF11100C` | `#FFE6C17A` | `#FF201806` | `#FFD4A857` |
| 8 | `THEME_ROYAL_INDIGO` | Dark | `#FF141326` | `#FF1E1C38` | `#FFA5B4FC` | `#FF15183B` | `#FFC4B5FD` |
| 9 | `THEME_CRIMSON_EMBER` | Dark | `#FF1B1214` | `#FF281B1E` | `#FFF08080` | `#FF2B0E0E` | `#FFF5A3A3` |
| 10 | `THEME_CYBER_MINT` | OLED | `#FF000000` | `#FF0A1413` | `#FF2DD4BF` | `#FF04201C` | `#FF5EEAD4` |
| 11 | `THEME_MOCHA_DUSK` | Dark | `#FF1C1613` | `#FF29201B` | `#FFD9A066` | `#FF261505` | `#FFE5BA8A` |
| 12 | `THEME_SOFT_SAND` | Light | `#FFF6F1E9` | `#FFFFFCF7` | `#FF8C6239` | `#FFFFFFFF` | `#FFA97C50` |
| 13 | `THEME_ARCTIC_FROST` | Light | `#FFF0F5FA` | `#FFFFFFFF` | `#FF2B6CB0` | `#FFFFFFFF` | `#FF4A90D9` |
| 14 | `THEME_SAGE_BOTANICAL` | Light | `#FFF1F5F2` | `#FFFFFFFF` | `#FF3B6E5C` | `#FFFFFFFF` | `#FF568D79` |

---

## Files to Create

### `app/src/main/res/layout/item_theme_option.xml` — Mobile theme picker row
- **What:** Reusable row layout used by both `ThemeActivity` and `OnboardingAppearanceActivity` on Mobile.
- **Key details:** `44dp` frosted squircle holding a `26dp` swatch preview (`ImageView`), title (`15sp` bold), concise description (`12sp` secondary), non-clickable/non-focusable `RadioButton` (`buttonTint="?attr/colorPrimary"`, `saveEnabled="false"`), ripple background `?attr/selectableItemBackground`, and content description combining name + description + selected state.

### `app/src/main/res/layout/item_theme_option_tv.xml` — Android TV theme picker card
- **What:** Reusable TV `MaterialCardView` card used by both `ThemeActivity` and `OnboardingAppearanceActivity` on TV.
- **Key details:** `76dp` height, `card_radius_lg`, `2dp` stroke, `foreground="@drawable/selector_tv_card"`, inner `@drawable/bg_glass_card`, `40dp` swatch preview, `20sp` bold title + `13sp` subtitle, non-clickable/non-focusable `RadioButton`. Follows Focused (yellow fill + dark text), Selected (accent-tinted fill + 2dp accent border + white text), and Unfocused (frosted glass + bright white text) standards, respecting Colorblind Palette.

### `app/src/main/res/drawable/bg_theme_*_swatch.xml` (11 new vector drawables) — Multi-tone theme preview swatches
- **What:** 11 crisp `26×26dp` circular vector swatch drawables (`midnight_ocean`, `nordic_slate`, `emerald_pine`, `obsidian_gold`, `royal_indigo`, `crimson_ember`, `cyber_mint`, `mocha_dusk`, `soft_sand`, `arctic_frost`, `sage_botanical`).
- **Key details:** Each swatch displays the theme's canvas background on the main disc, a subtle elevated-surface crescent/band, and an accent dot/arc so users can visually compare all 15 themes at a glance.

### `app/src/main/res/values/themes_palette.xml` — 11 pairs of `ThemeOverlay.UFM.*` styles
- **What:** Defines the 11 new surface overlays and 11 new `.Colors` accent overlays in one dedicated file (keeps `themes.xml` clean and mirrors `themes_colorblind.xml`).
- **Key details:** Each surface overlay overrides `android:colorBackground`, `android:windowBackground`, `colorSurface`, `colorSurfaceVariant`, `android:statusBarColor`, and `android:navigationBarColor`. Each `.Colors` overlay overrides `colorPrimary`, `colorOnPrimary`, `colorPrimaryContainer`, `colorOnPrimaryContainer`, `colorSecondary`, `colorOnSecondary`.

### `app/src/main/res/drawable/bg_theme_root_*.xml` (optional subtle gradients for the 8 non-OLED new themes)
- **What:** Subtle vertical gradient drawables matching each new theme's canvas/surface pair (e.g., Midnight Ocean `#0B1628 → #0E1D34`, Soft Sand `#F6F1E9 → #EDE6DA`), while OLED themes (`AMOLED Black`, `Obsidian Gold`, `Cyber Mint`) use pure `Color.BLACK`.

### `app/src/test/java/za/kilowatch/ultimatefilemanager/settings/ThemeHelperTest.kt` — Plain-JUnit unit tests
- **What:** Verifies all 15 unique theme IDs, category counts (1 System, 4 Light, 10 Dark/OLED), OLED flags (exactly 3), normalization/fallback of invalid IDs to `THEME_DARK`, and `isLightThemeId` logic (no `android.util.Log` calls in tested logic).

---

## Files to Modify

### `app/src/main/java/za/kilowatch/ultimatefilemanager/settings/ThemeHelper.kt`
- **What:** Add constants `THEME_MIDNIGHT_OCEAN = 4` … `THEME_SAGE_BOTANICAL = 14`, `ThemeCategory` enum (`SYSTEM`, `LIGHT`, `DARK`, `OLED`), `ThemeDefinition` data class, `ALL_THEMES: List<ThemeDefinition>` (15 entries), and helper methods:
  - `normalizeTheme(mode: Int): Int` — returns `mode` if in `ALL_THEMES`, else `THEME_DARK`.
  - `getDefinition(mode: Int): ThemeDefinition`
  - `getThemeName(context: Context, mode: Int): String`
  - `isLightTheme(context: Context, mode: Int = getSavedTheme(context)): Boolean` (resolves `THEME_SYSTEM` via `Configuration.UI_MODE_NIGHT_MASK`)
  - `isOled(context: Context, mode: Int = getSavedTheme(context)): Boolean` (true for `AMOLED`, `OBSIDIAN_GOLD`, `CYBER_MINT`)
  - `isAmoled(context: Context): Boolean` — delegates to `isOled(context)` so OLED true-black enforcement covers all 3 OLED themes!
  - `getRootBackgroundColor(context: Context): Int` — returns `Color.BLACK` for OLED themes, theme canvas color for the 8 new themes, or default gradient end color for Light/Dark/System.
  - `applyThemeBackground(context: Context, rootView: View)` — applies pure `Color.BLACK` for OLED themes or the theme's root gradient/color for the new themes; `applyAmoledBackground(context, rootView)` delegates to it.
  - `getNightMode(mode: Int): Int` — returns `MODE_NIGHT_NO` for Light themes (`LIGHT`, `SOFT_SAND`, `ARCTIC_FROST`, `SAGE_BOTANICAL`), `MODE_NIGHT_FOLLOW_SYSTEM` for `THEME_SYSTEM`, and `MODE_NIGHT_YES` for all Dark/OLED themes.
- **Key details:** In `applyTheme(context)`:
  1. Apply `getNightMode(mode)`.
  2. TV base theme reset (`Theme_UltimateFileManager_Tv`) if TV.
  3. Apply `def.surfaceOverlayRes` (if non-zero) with `force = true`.
  4. Apply `def.accentOverlayRes` (if non-zero) when `!isMaterialYouActive`.
  5. Existing `DefaultIconColorManager` DynamicColors path (only matches original Light/Dark/AMOLED because `getCustomColor()` returns `null` for IDs 4..14).
  6. Colorblind overlay applied **last** with `force = true`.
  - Keep `saveAndApply(context, theme)` normalizing invalid IDs before saving.
  - Keep `ThemeHelper` free of `android.util.Log` so `ThemeHelperTest` runs cleanly under plain JUnit.

### `app/src/main/java/za/kilowatch/ultimatefilemanager/UfmApplication.kt` (L390–415, L474–498)
- **What:** Call `ThemeHelper.applyThemeBackground(activity, root)` instead of only painting `Color.BLACK` on `isAmoled(activity)`. On `onActivityResumed`, if the saved theme changed from an OLED/custom-bg theme back to default Light/Dark/System, recreate the Activity so the XML gradient restores cleanly.
- **Key details:** Guarantees all Activities (even ones that don't explicitly call `applyAmoledBackground`) immediately reflect OLED true-black and custom theme canvases.

### `app/src/main/java/za/kilowatch/ultimatefilemanager/settings/ThemeActivity.kt` & Layouts
- **Files:**
  - `app/src/main/java/za/kilowatch/ultimatefilemanager/settings/ThemeActivity.kt`
  - `app/src/main/res/layout/activity_theme.xml`
  - `app/src/main/res/layout/activity_theme_tv.xml`
- **What:**
  - Replace the 4 hardcoded `cardLight/Dark/Amoled/System` fields with a dynamic `themeRows: Map<Int, View>` and `themeRadios: Map<Int, RadioButton>` populated from `ThemeHelper.ALL_THEMES` grouped into 4 sections: **System Default**, **Light**, **Dark**, **OLED / AMOLED**.
  - Add `android:scrollbars="vertical"` and `android:fadeScrollbars="true"` on the `NestedScrollView` (UFMStandard).
  - On TV, preserve `foreground="@drawable/selector_tv_card"` (never overwrite `foreground`!) and implement full 3-state styling:
    - **Focused:** `ColorblindPalette.focusFill(this)` background + `focusFillText(this)` text/radio.
    - **Selected (unfocused):** accent-tinted surface (`alpha ~22%` of `ColorblindPalette.focusAccent(this)`) + `2dp` `focusAccent` stroke + crisp `tv_text_primary` text + accent radio tint.
    - **Unfocused:** `tv_glass_white_10` background + `1dp` `tv_glass_border` stroke + crisp `tv_text_primary` / `tv_text_secondary` text.
  - On selection: call `recreateAllActivities()` whenever the resolved night polarity didn't change (e.g., Dark ↔ Midnight Ocean, Light ↔ Soft Sand, OLED ↔ Dark) OR when switching between any two named themes (`oldTheme != newTheme` and same `AppCompatDelegate` night mode).

### `app/src/main/java/za/kilowatch/ultimatefilemanager/settings/SettingsActivity.kt`
- **What:** Refresh `txtAppearanceSubtitle` (already present in `activity_settings.xml:630` and `activity_settings_tv.xml:612`!) in both `onCreate` and `onResume()` (around L1282, next to `txtDefaultIconColorsSubtitle`).
- **Key details:** Display the exact localized theme name via `ThemeHelper.getThemeName(this, ThemeHelper.getSavedTheme(this))`. If Material You is enabled on Android 12+ Mobile, append `· Material You` using a format string resource (`R.string.theme_summary_with_material_you`) so users immediately see both.

### `app/src/main/java/za/kilowatch/ultimatefilemanager/onboarding/OnboardingAppearanceActivity.kt` & Layouts
- **Files:**
  - `app/src/main/java/za/kilowatch/ultimatefilemanager/onboarding/OnboardingAppearanceActivity.kt`
  - `app/src/main/res/layout/activity_onboarding_appearance.xml`
  - `app/src/main/res/layout/activity_onboarding_appearance_tv.xml`
- **What:**
  - Replace the 4 hardcoded theme cards with grouped scrollable containers populated dynamically from `ThemeHelper.ALL_THEMES` using the same `item_theme_option.xml` / `item_theme_option_tv.xml` rows.
  - Add vertical fading scrollbars (`android:scrollbars="vertical"`, `android:fadeScrollbars="true"`).
  - Keep the live preview card at the top on Mobile, updating its background, surface, and accent tint dynamically to preview the selected theme.
  - On TV, wire `setupTvCardFocus` and `applyCardSelectionStroke` with compliant Focused / Selected / Unfocused states and `requestInitialTvFocus` on the active theme card.
  - `selectTheme(mode)` calls `ThemeHelper.saveAndApply(this, mode)`, updates selection, and recreates the activity.
  - `BaseOnboardingStepActivity.kt:84` calls `ThemeHelper.applyThemeBackground(this, rootView)` instead of `applyAmoledBackground`.

### Polarity / Background Call-Site Cleanup (4 files)
- `app/src/main/java/za/kilowatch/ultimatefilemanager/storage/FileToolsBottomSheet.kt` (L112): use `ThemeHelper.isLightTheme(ctx)`.
- `app/src/main/java/za/kilowatch/ultimatefilemanager/ui/FloatingQuickActionBar.kt` (L118–120): use `ThemeHelper.isLightTheme(context)` and `ThemeHelper.getRootBackgroundColor(context)`.
- `app/src/main/java/za/kilowatch/ultimatefilemanager/storage/EdgeMenuOverlayController.kt` (L422–429): use `ThemeHelper.getRootBackgroundColor(activity)`.
- `app/src/main/java/za/kilowatch/ultimatefilemanager/storage/StorageBrowserActivity.kt` (L2574–2575, L2615–2628): use `ThemeHelper.isLightTheme(this)` and `ThemeHelper.getRootBackgroundColor(this)`.

### `app/src/main/res/values/strings.xml` + Translation Cleanup
- **What:**
  - Update `theme_tile_subtitle` to reflect 15 modern themes (and per repo rule, **delete `theme_tile_subtitle` from all 18 non-English `app/src/main/res/values-*/strings.xml`** before running `translate_strings.py verify`).
  - Add section header strings: `theme_section_system`, `theme_section_light`, `theme_section_dark`, `theme_section_oled`.
  - Add `theme_summary_with_material_you` (`"%1$s · Material You"`).
  - Add 22 new strings: `theme_<slug>` and `theme_<slug>_desc` for each of the 11 new themes.
  - Final implementation task: run `python -u translate_strings.py verify`.

### Flavour Resource Audit
- Verified no `theme_*`, `material_you_*`, `activity_theme*`, or `themes*.xml` overrides exist in `app/src/foss/res/`, `app/src/tv/res/`, `app/src/amazon/res/`, `app/src/google/res/`, `app/src/mobile/res/`, or `app/src/nonfoss/res/`. All changes live in `app/src/main/res/`.

---

## Data Model
```kotlin
enum class ThemeCategory { SYSTEM, LIGHT, DARK, OLED }

data class ThemeDefinition(
    val id: Int,
    val category: ThemeCategory,
    val isLight: Boolean,
    val isOled: Boolean,
    @StringRes val nameRes: Int,
    @StringRes val descRes: Int,
    @DrawableRes val swatchRes: Int,
    @StyleRes val surfaceOverlayRes: Int,   // 0 for default Light/Dark/System
    @StyleRes val accentOverlayRes: Int,    // 0 for default Light/Dark/System
    @DrawableRes val rootBgDrawableRes: Int // 0 for default gradient / pure black OLED
)
```
Stored value remains a single `Int` in `ufm_prefs["theme_mode"]` (`0..14`). No new SharedPreferences file, so `SettingsBackupManager` and `SettingsTransferManager` already cover it automatically.

---

## Dependencies
None — uses only existing AndroidX, AppCompat, and Material 3 components (zero new dependencies, zero R8 rule changes).

---

## Test Plan
- **Unit tests (`ThemeHelperTest.kt`):**
  - `ALL_THEMES` contains exactly 15 unique IDs (`0..14`).
  - Category counts: 1 `SYSTEM`, 4 `LIGHT`, 7 `DARK`, 3 `OLED` (10 Dark/OLED total).
  - `normalizeTheme` preserves `0..14` and falls back to `THEME_DARK` for `-1`, `15`, `999`.
  - `getNightMode` returns `MODE_NIGHT_NO` for all 4 Light themes, `MODE_NIGHT_FOLLOW_SYSTEM` for `THEME_SYSTEM`, and `MODE_NIGHT_YES` for all 10 Dark/OLED themes.
  - `isOled` returns true strictly for `THEME_AMOLED`, `THEME_OBSIDIAN_GOLD`, and `THEME_CYBER_MINT`.
- **Manual / Device verification:**
  - Open **Theme Picker** on Mobile: verify 4 groups, 15 swatches, scrolling, immediate switching across same-polarity themes (e.g., Dark → Midnight Ocean → Obsidian Gold) and opposite-polarity themes (e.g., Soft Sand → Cyber Mint).
  - Open **Theme Picker** on Android TV: verify D-pad navigation reaches all 15 cards with compliant Focused (yellow + dark text), Selected (accent-tinted + 2dp border + white text), and Unfocused (frosted glass + white text) states.
  - Toggle **Material You** on Android 12+ Mobile while on Midnight Ocean / Obsidian Gold / Soft Sand: confirm accents follow wallpaper while canvas/OLED mood stays intact; toggle off to restore theme accents.
  - Enable **Colorblind Mode** on both Mobile and TV while on a new theme: confirm Colorblind palette overrides accents and focus highlights cleanly.
  - Check **Settings → Appearance**: confirm `txtAppearanceSubtitle` shows the exact active theme name for all 15 themes (and after returning from Theme Picker).
  - Walk through **Onboarding Wizard**: confirm all 15 themes appear, preview live, and carry into the main app + Settings → Appearance.
  - Verify **Settings Backup/Restore** with an old backup (`theme_mode = 3`) and a new backup (`theme_mode = 7`).

---

## Risks & Mitigations
- **Risk:** Switching between two themes with the same night polarity (e.g., Dark → Emerald Pine) doesn't recreate Activities automatically. → **Mitigation:** Explicitly call `UfmApplication.instance.recreateAllActivities()` in `ThemeActivity.selectTheme()` whenever `oldTheme != newTheme` and `getNightMode(oldTheme) == getNightMode(newTheme)`.
- **Risk:** Root background gradient (`@drawable/bg_mobile_gradient` / `@drawable/bg_tv_gradient`) masks the new theme's canvas color on screens that don't call `applyAmoledBackground`. → **Mitigation:** Update `UfmApplication.onActivityCreated` / `onActivityResumed` to call `ThemeHelper.applyThemeBackground(activity, root)` universally.
- **Risk:** TV `OnboardingAppearanceActivity` is currently skipped in the wizard flow (`BaseOnboardingStepActivity.kt:337, 377`, `WelcomeActivity.kt:150`). → **Mitigation:** Flagged below for decision during `/clarify`.
- **Risk:** Hardcoded `== THEME_LIGHT` / `== THEME_AMOLED` checks in glass bar/sheet controllers mis-style the 3 new Light themes and 2 new OLED themes. → **Mitigation:** Replace all 4 call sites with `ThemeHelper.isLightTheme()` / `ThemeHelper.getRootBackgroundColor()`.
- **Risk:** Modifying `theme_tile_subtitle` leaves stale translations in 18 non-English `strings.xml` files. → **Mitigation:** Delete `theme_tile_subtitle` from all 18 `values-*/strings.xml` files before running `python -u translate_strings.py verify`.
- **Risk:** `ThemeHelper` referenced in plain-JUnit test could hit `android.util.Log`. → **Mitigation:** Keep pure theme metadata and helper functions free of `android.util.Log`.

---

## Open Question (for `/clarify`)
Resolved in [clarifications.md](file:///F:/Share/UFM/.plans/clarifications.md):
- **Platform scope:** Mobile only — Android TV is completely untouched (no changes to `activity_theme_tv.xml`, `activity_onboarding_appearance_tv.xml`, or `item_theme_option_tv.xml`).
- **Settings → Appearance with Material You:** Show `"<Theme Name> · Material You"` when Material You is enabled on Android 12+ Mobile.
- **Root backgrounds:** Subtle vertical gradients for the 8 new non-OLED themes; pure `#000000` solid black for the 3 OLED themes.
