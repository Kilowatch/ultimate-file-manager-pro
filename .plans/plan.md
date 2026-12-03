# Implementation Plan: Android TV Focus Highlight & Unfocused Button Readability Standard

## Goals
Deliver every success criterion in [.plans/spec.md](file:///F:/Share/UFM/.plans/spec.md) and every confirmed decision in [.plans/clarifications.md](file:///F:/Share/UFM/.plans/clarifications.md):
1. **Complete TV Settings Hub Focus:** Every focusable row, header button, and search control in Android TV Settings highlights cleanly on D-pad focus (yellow fill + dark text/icons on rows and icon buttons; bright yellow border/glow with dark interior + white text on the search bar).
2. **Automatic TV Settings Enforcement:** Replace the manually maintained `setupTvCardFocus(...)` call list in `SettingsActivity.kt` with automatic recursive attachment over `layoutSettingsList` so future TV Settings items cannot miss focus highlighting.
3. **App-Wide TV Button & Layout Standard:** Audit and remediate all 393+ Android TV layouts across `main` and `foss` source sets so every Primary and Cancel/Secondary button follows the unified Cancel button standard (frosted glass + strong border + crisp white text unfocused → bright yellow fill + glow + dark text focused; Primary uses bold text), Danger buttons keep Red focus with crisp white text, legacy Blue buttons are converted to Yellow focus, and media/storage tiles preserve their glowing outline borders.
4. **Colorblind Mode & Disabled State Fidelity:** Preserve full `?attr/ufmFocusFill`, `?attr/ufmFocusFillText`, `?attr/ufmFocusGlow`, and `ufm_focus_marker_bar` support everywhere, and add a legible `state_enabled="false"` entry to TV button text selectors.
5. **Documentation & Automated Guard:** Update `UFMStandard` in `.claude/memory/ufm_standard.md` and `CLAUDE.md` (removing legacy guidance that prescribed static dark text on unfocused buttons), and add a plain-JUnit XML audit test (`TvFocusStandardAuditTest.kt`) to prevent regressions.

---

## Architecture Overview

### Why Two Systemic Root Causes Exist Today
1. **Manual Focus Registration in `SettingsActivity.kt`:** `SettingsActivity.kt` (lines 985–1040) manually calls `setupTvCardFocus(...)` for 49 individual card IDs. Eight newer Settings rows (`cardCrashReport`, `cardFolderDeleteRules`, `cardFossUpdateCheck`, `cardLocalNetworkPermission`, `cardNetworkMediaProcessCache`, `cardOnboardingWizard`, `cardPromptFolderOrContents`, `cardSideBySideVideoShowControlsOnRepeat`) were never added to that list, and three rows (`cardOnboardingWizard`, `cardNetworkTransferThreads`, `cardLocalNetworkPermission`) had mismatched XML backgrounds (`bg_tv_card_selector` / `selector_tv_card`).
2. **Static Dark Text on Transparent Unfocused Buttons:** `UFMStandard` previously documented TV Primary buttons as `background="@drawable/selector_tv_button_yellow"` paired with static dark `textColor="@color/tv_button_focused_yellow_text"` (or `?attr/ufmFocusFillText`). Because `selector_tv_button_yellow` is near-transparent glass (`tv_glass_white_10`) when unfocused, ~152 buttons across ~100+ TV layouts render dark/black text on a dark transparent background whenever unfocused. Meanwhile, `bg_tv_button_selector` (24 layouts) still focuses to blue (`bg_tv_glass_focused`), and `selector_tv_button_blue` / `selector_tv_item_blue` focus blue instead of yellow.

### Architectural Design
```
                        ┌──────────────────────────────────────────────┐
                        │   Canonical TV Button & Focus Drawables      │
                        │  - selector_tv_button (glass+border→yellow)  │
                        │  - selector_tv_button_yellow (aligned)       │
                        │  - bg_tv_button_selector (blue→yellow)       │
                        │  - selector_tv_button_danger (red focus)     │
                        │  - tv_button_text_selector (white→dark,      │
                        │    + legible disabled state)                 │
                        └──────────────────────┬───────────────────────┘
                                               │
           ┌───────────────────────────────────┼───────────────────────────────────┐
           ▼                                   ▼                                   ▼
┌─────────────────────┐          ┌───────────────────────────┐       ┌──────────────────────────┐
│  TV Settings Hub    │          │  All TV Layouts (main +   │       │  Regression Guard & Docs │
│  SettingsActivity   │          │  foss: 393+ XML files)    │       │  - TvFocusStandardAudit  │
│  - Auto recursive   │          │  - Fix static dark/grey   │       │    Test (plain JUnit)    │
│    row focus attach │          │    textColor on buttons   │       │  - UFMStandard /         │
│  - Yellow border    │          │  - Convert blue → yellow  │       │    CLAUDE.md updated     │
│    search bar focus │          │  - Audit Settings sub-    │       │                          │
│  - Clean XML rows   │          │    screens & dialogs      │       │                          │
└─────────────────────┘          └───────────────────────────┘       └──────────────────────────┘
```

---

## Files to Create

### `app/src/test/java/za/kilowatch/ultimatefilemanager/settings/TvFocusStandardAuditTest.kt` — Plain-JUnit XML Regression Guard
- **What:** A fast, zero-Android-dependency JUnit 4 test using JDK `DocumentBuilderFactory` that scans every `*tv*.xml` layout under `app/src/main/res/layout` and `app/src/foss/res/layout`.
- **Key details:**
  - Fails if any `Button` / `MaterialButton` using `selector_tv_button`, `selector_tv_button_yellow`, `selector_tv_policy_button`, or `bg_tv_button_selector` declares a static dark/grey/hint `android:textColor` (`?attr/ufmFocusFillText`, `@color/tv_button_focused_yellow_text`, `@color/black`, `@android:color/black`, `@color/tv_text_secondary`, `@color/tv_text_hint`, `@color/mobile_text_secondary`, `#000`, `#000000`).
  - Fails if any TV layout references legacy `selector_tv_button_blue` or `selector_tv_item_blue`.
  - Fails if any Settings row inside `activity_settings_tv.xml` uses `bg_tv_card_selector` or `selector_tv_card`.
  - Fails if any `selector_tv_button_danger` button uses dark/grey text instead of bright white/primary text.
  - Pure JDK code — no `android.util.Log` or Android framework calls.

---

## Files to Modify

### 1. Canonical TV Focus & Text Selectors
#### `app/src/main/res/color/tv_button_text_selector.xml` & `app/src/main/res/color/selector_tv_button_text_yellow.xml`
- **What:** Add an explicit `android:state_enabled="false"` state with a legible dimmed white color (e.g. `@color/tv_text_secondary` or `#80FFFFFF`) before the default `@color/tv_text_primary`, while keeping `android:state_focused="true"` → `?attr/ufmFocusFillText`.
- **Key details:** Satisfies FR-07 (disabled TV buttons are clearly distinguishable from enabled-unfocused and focused while remaining readable at 10 feet).

#### `app/src/main/res/drawable/selector_tv_button_yellow.xml`
- **What:** Align unfocused and focused visuals with `selector_tv_button.xml` (Cancel button standard):
  - Unfocused: `@color/tv_glass_white_10` fill + `1dp @color/tv_glass_border_strong` outline (upgraded from faint `tv_glass_border`).
  - Focused: outer `?attr/ufmFocusGlow` ring + `?attr/ufmFocusFill` solid body + `ufm_focus_marker_bar`.
- **Key details:** Preserves `20dp` corner radius (used by TV spinners and compact dialog buttons) while matching `selector_tv_button.xml`'s crisp glass-outline unfocused readability and yellow-glow focused pop.

#### `app/src/main/res/drawable/bg_tv_button_selector.xml`
- **What:** Replace the legacy blue `bg_tv_glass_focused` / `bg_tv_glass_normal` references with the standard yellow focus fill (`?attr/ufmFocusFill` + `?attr/ufmFocusGlow` + `ufm_focus_marker_bar`) and frosted glass + strong border (`@color/tv_glass_white_10` + `@color/tv_glass_border_strong`) unfocused state.
- **Key details:** Every layout referencing `bg_tv_button_selector` (24 files) will be updated in parallel to use `@color/tv_button_text_selector` so focused text switches to dark `?attr/ufmFocusFillText` on yellow.

---

### 2. TV Settings Hub (`activity_settings_tv.xml` & `SettingsActivity.kt`)
#### `app/src/main/res/layout/activity_settings_tv.xml`
- **What:** Normalize mismatched row backgrounds, fix the embedded button, and clean up the search container interior.
- **Key details:**
  - Line 110: Remove `android:background="@drawable/bg_glass_card"` from the inner `LinearLayout` inside `cardSearchContainer` so `cardSearchContainer`'s card background and dynamic yellow focus stroke render cleanly.
  - Lines 226 (`cardOnboardingWizard`), 3125 (`cardNetworkTransferThreads`), 3327 (`cardLocalNetworkPermission`): Change `android:background` from `@drawable/bg_tv_card_selector` / `@drawable/selector_tv_card` to `@android:color/transparent` matching all other 54 Settings rows.
  - Lines 3375–3377 (`btnLocalNetworkPermissionAction`): Change `android:background` to `@drawable/selector_tv_button` and `android:textColor` to `@color/tv_button_text_selector`.

#### `app/src/main/java/za/kilowatch/ultimatefilemanager/settings/SettingsActivity.kt`
- **What:** Replace manual per-card focus registration with automatic recursive row attachment and update the TV Search Bar focus behavior per Clarification Q4.
- **Key details:**
  - Lines 985–1040 (and line 1184): Replace the manual `setupTvCardFocus(...)` list with a call to `attachTvSettingsRowFocus(layoutSettingsList)`:
    - Traverses every section container inside `layoutSettingsList`, finds every focusable & clickable row (`LinearLayout` or `MaterialCardView`, excluding `cardGroup*` outer containers and excluding inner `Button`/`ImageView`/`EditText` controls that own their own selector drawables), and calls `setupTvCardFocus(row)`.
    - Automatically covers all 57 Settings rows including the 8 previously missed rows (`cardCrashReport`, `cardFolderDeleteRules`, `cardFossUpdateCheck`, `cardLocalNetworkPermission`, `cardNetworkMediaProcessCache`, `cardOnboardingWizard`, `cardPromptFolderOrContents`, `cardSideBySideVideoShowControlsOnRepeat`) and any future rows added to `activity_settings_tv.xml`.
  - Lines 3127–3175 (`setupTvCardFocus`, `setChildTextColors`, `setChildTextColorsTwo`, `setChildImageTints`):
    - Skip re-coloring child `MaterialButton` / `Button` views (such as `btnLocalNetworkPermissionAction`) so they retain their own `@color/tv_button_text_selector` state list.
    - Keep `TvFocusHelper.colors(this)` + `TvFocusHelper.applyMarker(card, hasFocus)` so Colorblind Mode palettes and the leading-edge marker work identically on every row.
  - Lines 1158–1185 (`updateSearchFocus` for TV Search Bar):
    - When `edtSettingsSearch` is focused: keep `cardSearchContainer` background dark glass (`@color/tv_glass_white_10`), keep `edtSettingsSearch` text `@color/tv_text_primary` and hint `@color/tv_text_secondary`, set `cardSearchContainer.strokeColor = colors.fill`, `cardSearchContainer.strokeWidth = maxOf(3dp, colors.strokeWidthPx.toInt())`, and call `TvFocusHelper.applyMarker(cardSearchContainer, true)`.
    - When `btnSearchClear` is focused: apply `colors.onFill` tint on `btnSearchClear` (against its `selector_tv_icon_btn` yellow circle); restore `@color/tv_text_primary` / `@color/tv_text_secondary` when unfocused.
    - When neither is focused: restore `cardSearchContainer.strokeColor = getColor(R.color.tv_glass_border)`, `strokeWidth = 2dp`, and `TvFocusHelper.applyMarker(cardSearchContainer, false)`.
  - `filterSettings(query)`: If a view being set to `View.GONE` currently has focus, call `clearFocus()` so no stale yellow highlight remains on a hidden row.

---

### 3. App-Wide Android TV Layout Audit & Remediation (`main` + `foss`)
#### Unreadable Unfocused Buttons Across All TV Layouts (~100+ files in `app/src/main/res/layout/*tv*.xml` and `app/src/foss/res/layout/*tv*.xml`)
- **What:** Fix all ~152 occurrences of TV buttons using static dark/grey/hint `textColor` (`?attr/ufmFocusFillText`, `@color/tv_button_focused_yellow_text`, `@color/black`, `@color/tv_text_secondary`, `@color/tv_text_hint`, `@color/mobile_text_secondary`) on `selector_tv_button_yellow`, `selector_tv_button`, `selector_tv_policy_button`, or `bg_tv_button_selector`.
- **Key details:**
  - Replace static dark/grey `android:textColor` with `android:textColor="@color/tv_button_text_selector"`.
  - Keep `android:fontFamily="sans-serif-bold"` on Primary action buttons to distinguish them from Cancel/Secondary buttons while both share the unified frosted-glass-unfocused → yellow-glow-focused standard.
  - Ensure `app:backgroundTint="@null"` is set on every `MaterialButton` using a custom TV selector drawable so Material3 theme tinting cannot wash out the selector.
  - Sweep all 5 `app/src/foss/res/layout/*tv*.xml` files (`activity_about_tv.xml`, `activity_add_online_storage_tv.xml`, `activity_online_storage_manager_tv.xml`, `activity_rate_us_tv.xml`, `activity_supporter_loyalty_foss_tv.xml`) alongside `app/src/main/res/layout/*tv*.xml`.

#### Legacy `bg_tv_button_selector` Callers (24 TV layouts)
- **What:** Audit all 24 layouts using `bg_tv_button_selector` (including `activity_default_apps_tv.xml`, `activity_folder_delete_rules_tv.xml`, `activity_folder_sort_manager_tv.xml`, `activity_manage_favorites_tv.xml`, `dialog_*_confirm_tv.xml`, `item_folder_delete_rule_tv.xml`, `item_paired_device_tv.xml`).
- **Key details:** Update their button `android:textColor` to `@color/tv_button_text_selector` so white text unfocused switches to dark `?attr/ufmFocusFillText` on yellow when focused.

#### Legacy Blue Buttons (`selector_tv_button_blue` & `selector_tv_item_blue`)
- **What:** Convert callers (`fragment_twin_player_tv.xml`, `item_recycle_bin_tv.xml`, and any remaining references) from blue focus to standard yellow focus (`selector_tv_button` / `selector_tv_list_item` + `@color/tv_button_text_selector`).

#### Danger Buttons (`selector_tv_button_danger`)
- **What:** Audit all 5 layouts (`dialog_advanced_sync_actions_tv.xml`, `dialog_sync_profile_actions_tv.xml`, `dialog_sync_profile_delete_confirm_tv.xml`, `dialog_unsaved_changes_tv.xml`, `dialog_volume_still_in_use_tv.xml`) to verify crisp `@color/tv_text_primary` / `@color/white` text in both unfocused and red-focused states.

#### TV Settings Sub-Screens & Option Cards (`settings/*Activity.kt` + `bg_tv_card_selector` usages)
- **What:** Audit all ~30 Settings sub-activities' TV layouts and focus listeners, plus `activity_smart_sort_tv.xml` and `item_paired_device_tv.xml` (`bg_tv_card_selector`):
  - Ensure Settings sub-screen option cards and rows focus to solid yellow fill with contrasting dark text/icons (respecting `TvFocusHelper` / `ColorblindPalette`).
  - Preserve `selector_tv_card` glowing outlines on media/storage tiles where thumbnails or custom card colors are shown (Clarification Q3).
  - Audit Kotlin code for any programmatic `setTextColor(getColor(R.color.tv_button_focused_yellow_text))` or `ColorblindPalette.focusFillText(...)` applied outside a focus-change listener that would overwrite unfocused button text with black.

---

### 4. Project UI Standards Documentation
#### `.claude/memory/ufm_standard.md`
- **What:** Update Section 2 ("TV Buttons") and add a dedicated TV Focus & Unfocused Readability subsection.
- **Key details:**
  - Replace the broken Primary TV button snippet (`textColor="@color/tv_button_focused_yellow_text"`) with the unified standard (`background="@drawable/selector_tv_button"`, `app:backgroundTint="@null"`, `textColor="@color/tv_button_text_selector"`, `fontFamily="sans-serif-bold"` for Primary).
  - Document: TV Settings automatic row focus, TV Search Bar yellow-border focus, Danger button red focus, and media/storage tile outline focus.

#### `CLAUDE.md`
- **What:** Update the `UFMStandard` Section 2 ("TV Buttons") summary (lines 139–141) to match `.claude/memory/ufm_standard.md` (both Primary and Secondary TV buttons use `@color/tv_button_text_selector`, never static dark text).

---

## Data Model
No database, SharedPreferences, or Settings Backup schema changes are required.

## Dependencies
No new third-party dependencies are required.

## Test Plan
1. **Automated Unit & Guard Tests:**
   - Run `./gradlew testMobileGoogleDebugUnitTest` to execute `TvFocusStandardAuditTest` alongside the full unit test suite.
   - Verify `TvFocusStandardAuditTest` catches any violation (verify red → green by testing against a known bad button before remediation, then passing with 0 violations after).
2. **Build Verification (All Affected Flavours — One Variant at a Time):**
   - Run each Gradle assemble command individually (never combined in one invocation):
     1. `./gradlew assembleTvGoogleDebug`
     2. `./gradlew assembleTvFossDebug`
     3. `./gradlew assembleMobileGoogleDebug` (to confirm zero mobile breakage)
3. **On-Device / Emulator Android TV Verification:**
   - **TV Settings Hub:** D-pad traverse every single section from top to bottom (including `cardOnboardingWizard`, `cardFolderDeleteRules`, `cardPromptFolderOrContents`, `cardLocalNetworkPermission`, `cardNetworkMediaProcessCache`, `cardSideBySideVideoShowControlsOnRepeat`, `cardCrashReport`, `cardFossUpdateCheck`), verifying yellow fill + dark text/icons on focus and clean restoration on blur.
   - **TV Settings Header & Search Bar:** Focus Back, List View Size, Search Bar (`edtSettingsSearch` → yellow border/glow, dark interior, white text), Clear button, and filtered search results.
   - **TV Dialogs & Sub-Screens:** Open Create New Folder / File, Delete Confirmations, Settings sub-screens (Font Size, Language, Theme, Colorblind, Folder Delete Rules, Backup & Restore, etc.), verifying every unfocused button has crisp white text over frosted glass with a visible border and every focused button turns yellow with dark text (or red with white text for Danger buttons).
   - **Colorblind Mode:** Toggle Colorblind Mode presets + leading-edge focus marker and verify Settings rows, Search Bar, and dialog buttons all reflect the chosen palette.
   - **Mobile Smoke Check:** Open Mobile Settings and a Mobile dialog to confirm zero visual regressions.

## Risks & Mitigations
- **Risk:** Updating `bg_tv_button_selector.xml` to focus yellow could leave white text on a yellow background if any caller uses static `android:textColor="@color/white"`.
  - **Mitigation:** Update all 24 callers of `bg_tv_button_selector` to `@color/tv_button_text_selector` in the same task, and enforce this in `TvFocusStandardAuditTest` (also flagging static white text on yellow-focus buttons).
- **Risk:** `attachTvSettingsRowFocus` in `SettingsActivity.kt` might accidentally attach row focus to a nested `Button`, `ImageView`, or `EditText` inside a Settings row.
  - **Mitigation:** Explicitly filter to direct clickable/focusable row containers inside `cardGroup*` wrappers (excluding `Button`, `EditText`, `ImageView`, `SwitchMaterial`), and skip re-tinting child `Button`s inside `setChildTextColors*`.
- **Risk:** FOSS flavour layouts in `app/src/foss/res/layout/` override `main/res/layout/` and could be missed if only `main` is audited.
  - **Mitigation:** Include both `app/src/main/res/layout` and `app/src/foss/res/layout` in both the remediation sweep and `TvFocusStandardAuditTest`.
- **Risk:** Changing `selector_tv_button_yellow.xml` affects TV Spinners (`UFMStandard` Section 3).
  - **Mitigation:** Keep `20dp` corner radius and verify TV Spinner closed and dropdown states (`item_tv_spinner_dropdown.xml` already uses `@color/selector_tv_button_text_yellow`) look crisp and aligned.
