# Implementation Plan: Onboarding Wizard — UFM Media Player Engine Step

## Goals
Implement the requirements in [.plans/spec.md](file:///F:/Share/UFM/.plans/spec.md):
- Add a new **UFM Media Player** step to the Quick Setup (onboarding) wizard for both **Mobile** and **Android TV**, placed at **Step 11** (after Index Indicator and before App Lock / Diagnostics).
- Update total wizard step counts dynamically based on `isSecureLockSupported()`: **13** Mobile / **10** TV when App Lock is supported, and **12** Mobile / **9** TV when App Lock is unavailable (with Diagnostics mapped seamlessly with no gap).
- Provide two selectable glass option cards (**Standard Player** default, **MPV Player**) with no legacy `RadioButton` widgets (per `UFMStandard` §4).
- Always show guidance recommending **Standard Player** if unsure and explaining that the setting can be changed later in **Settings → Media & Player Settings**.
- Prominently show a warning callout when **MPV Player** is selected explaining that if unsupported on the device, videos will lag and have playback issues.
- Persist the selection via the existing `PlayerPreferencesManager.setVideoEngineType(...)` (no new SharedPreferences file needed; already backed up via `ufm_player_prefs` in `SettingsBackupManager.kt`).
- Ensure **progressive skip** and **Step 1 "Skip & Use Defaults"** explicitly persist `VideoEngineType.STANDARD` (critical because `PlayerPreferencesManager.getEffectiveVideoEngineType()` currently falls back to `MPV_PRO` when `KEY_VIDEO_ENGINE_TYPE` is `null` and libmpv is available).
- Fully comply with the Android TV Focused, Selected/Checked (unfocused), and Unfocused readability standards (respecting Colorblind Palette via `TvFocusHelper`).
- Localize all strings in `app/src/main/res/values/strings.xml` and run `python -u translate_strings.py verify` as the final implementation task.

## Architecture Overview
The onboarding wizard is coordinated by `BaseOnboardingStepActivity`, which already handles:
- `attachBaseContext(LocaleHelper.wrap(newBase))`
- `EdgeToEdge.enable(this)` and system bar window inset padding
- Single Activity / dual-layout switching via `isTv`
- Header step counter (`txtOnboardingStep`), Back/Next/Skip navigation, slide transitions, and reconfigure mode
- TV D-pad focus visuals via `setupTvCardFocus(...)`, `applyCardSelectionStroke(...)`, `requestInitialTvFocus(...)`, and `TvFocusHelper`

We add a single new Activity class (`OnboardingMediaPlayerActivity`) extending `BaseOnboardingStepActivity`, paired with two layouts (`activity_onboarding_media_player.xml` for Mobile and `activity_onboarding_media_player_tv.xml` for TV). It reuses the existing `PlayerPreferencesManager` and `VideoEngineType` (`za.kilowatch.ultimatefilemanager.viewer.engine.VideoEngineType`) plus existing drawables (`ic_play`, `ic_player_engine`, `ic_warning`, `ic_settings`, `bg_btn_icon_frosted`, `bg_tv_card_glass`, `bg_mobile_gradient`, `bg_tv_gradient`). No new icons, no new dependencies, and no new SharedPreferences files are introduced.

### Step Order After Insertion
| Raw `stepIndex` | Activity | Mobile Display | TV Display |
|---|---|---|---|
| 1 | `OnboardingAppearanceActivity` | 1 of 13 | *(skipped)* |
| 2 | `OnboardingViewDensityActivity` | 2 of 13 | 1 of 10 |
| 3 | `OnboardingFontSizeActivity` | 3 of 13 | 2 of 10 |
| 4 | `OnboardingScrollingTextActivity` | 4 of 13 | 3 of 10 |
| 5 | `OnboardingHoldDurationActivity` | 5 of 13 | 4 of 10 |
| 6 | `OnboardingLeftHandedFabActivity` | 6 of 13 | *(skipped)* |
| 7 | `OnboardingEdgeDrawerActivity` | 7 of 13 | *(skipped)* |
| 8 | `OnboardingRecycleBinActivity` | 8 of 13 | 5 of 10 |
| 9 | `OnboardingHiddenFilesActivity` | 9 of 13 | 6 of 10 |
| 10 | `OnboardingIndexIndicatorActivity` | 10 of 13 | 7 of 10 |
| **11** | **`OnboardingMediaPlayerActivity` (NEW)** | **11 of 13** | **8 of 10** |
| 12 | `OnboardingAppLockActivity` *(if secure lock)* | 12 of 13 | 9 of 10 |
| 13 | `OnboardingDiagnosticsActivity` | 13 of 13 | 10 of 10 |

## Files to Create

### `app/src/main/java/za/kilowatch/ultimatefilemanager/onboarding/OnboardingMediaPlayerActivity.kt` — New onboarding step Activity
- **What:** Implements step 11 (**UFM Media Player** selection) for both Mobile and Android TV, inheriting from `BaseOnboardingStepActivity` (which provides `attachBaseContext` locale wrapping, `EdgeToEdge.enable(this)`, system bar inset handling, header/footer wiring, and TV focus helpers).
- **Key details:**
  - `override val stepIndex: Int = 11`
  - `override val stepTitleRes: Int = R.string.onboarding_media_player_title`
  - Switches layout: `if (isTv) R.layout.activity_onboarding_media_player_tv else R.layout.activity_onboarding_media_player`.
  - State: `private var selectedEngine: VideoEngineType = VideoEngineType.STANDARD`
  - Initialization & rotation state:
    - If `savedInstanceState != null`: restore `selectedEngine` from `KEY_SELECTED_ENGINE` (via `onSaveInstanceState`).
    - Else if `isReconfigureMode`: `selectedEngine = PlayerPreferencesManager.getVideoEngineType(this)` (maps `MPV_PRO` → `MPV_PRO`, everything else → `STANDARD`).
    - Else (first-run): `selectedEngine = VideoEngineType.STANDARD`.
  - Option card interactions:
    - `cardOptionStandard` click → `selectEngine(VideoEngineType.STANDARD)`.
    - `cardOptionMpv` click → `selectEngine(VideoEngineType.MPV_PRO)`.
    - On TV, wire `setupTvCardFocus(cardOptionStandard) { selectedEngine == VideoEngineType.STANDARD }` and `setupTvCardFocus(cardOptionMpv) { selectedEngine == VideoEngineType.MPV_PRO }`.
    - Call `requestInitialTvFocus(if (selectedEngine == VideoEngineType.MPV_PRO) cardOptionMpv else cardOptionStandard)`.
  - `updateUI()`:
    - Applies 2dp accent stroke (via `applyCardSelectionStroke(...)` on TV so active focus ring is never overwritten) and toggles `badgeStandardSelected` / `badgeMpvSelected` visibility (`View.VISIBLE` for the active option, `View.GONE` for inactive).
    - Sets `cardOptionStandard.isSelected` / `cardOptionMpv.isSelected` appropriately for accessibility and state clarity.
    - Updates the info/warning card:
      - `cardMpvWarning.visibility = if (selectedEngine == VideoEngineType.MPV_PRO) View.VISIBLE else View.GONE` (with clean state announcement via `contentDescription` / live region).
      - Keeps `txtUnsureHint` ("If you are unsure, use Standard Player") and `txtSettingsLocationHint` ("Change later in Settings → Media & Player Settings") always visible.
  - `onSaveCurrentSelection()`:
    - Calls `PlayerPreferencesManager.setVideoEngineType(this, selectedEngine)`.

### `app/src/main/res/layout/activity_onboarding_media_player.xml` — Mobile layout
- **What:** Vertical single-column mobile layout matching `activity_onboarding_recycle_bin.xml` and `UFMStandard`.
- **Key details:**
  - Root `ConstraintLayout` (`@id/main`, `@drawable/bg_mobile_gradient`).
  - Includes `layout_onboarding_header` (`@id/includeHeader`) and `layout_onboarding_footer` (`@id/includeFooter`).
  - Middle `NestedScrollView` with `android:fillViewport="true"`, `android:scrollbars="vertical"`, `android:fadeScrollbars="true"` (per `UFMStandard` §5).
  - Content inside padded `LinearLayout` (`paddingHorizontal="24dp"`, `paddingBottom="24dp"`):
    1. Section label (`SELECT VIDEO PLAYER ENGINE`).
    2. **Standard Player** glass `MaterialCardView` (`@id/cardOptionStandard`, `mobile_glass_card`, 14dp radius, clickable/focusable) with:
       - 44dp frosted icon container (`@drawable/bg_btn_icon_frosted`) containing `ic_play`
       - Title (`@string/onboarding_media_player_standard_title`), concise subtitle (`@string/onboarding_media_player_standard_desc`), and `@id/badgeStandardSelected` (`@string/onboarding_selected_badge` pill, visible when selected)
    3. **MPV Player** glass `MaterialCardView` (`@id/cardOptionMpv`, `mobile_glass_card`, 14dp radius, clickable/focusable) with:
       - 44dp frosted icon container (`@drawable/bg_btn_icon_frosted`) containing `ic_player_engine`
       - Title (`@string/onboarding_media_player_mpv_title`), concise subtitle (`@string/onboarding_media_player_mpv_desc`), and `@id/badgeMpvSelected` (`@string/onboarding_selected_badge` pill, hidden by default)
    4. **MPV Warning Callout Card** (`@id/cardMpvWarning`, `visibility="gone"`, amber/warning stroke `#F59E0B`, subtle translucent amber fill, `ic_warning` icon, `@string/onboarding_media_player_mpv_warning_title`, `@string/onboarding_media_player_mpv_warning_desc`, `android:accessibilityLiveRegion="polite"`).
    5. **Guidance & Settings Location Card** (`mobile_glass_card`, 16dp radius):
       - Unsure guidance row (`@id/txtUnsureHint` — `@string/onboarding_media_player_unsure_hint`).
       - Settings location row with `ic_settings` icon (`@id/txtSettingsLocationHint` — `@string/onboarding_media_player_change_later`).

### `app/src/main/res/layout/activity_onboarding_media_player_tv.xml` — Android TV layout
- **What:** Two-column TV-optimized layout matching `activity_onboarding_recycle_bin_tv.xml` and `UFMStandard`.
- **Key details:**
  - Root `ConstraintLayout` (`@id/main`, `@drawable/bg_tv_gradient`).
  - Includes `layout_onboarding_header_tv` (`@id/includeHeader`) and `layout_onboarding_footer_tv` (`@id/includeFooter`).
  - Two-column horizontal `LinearLayout` (`paddingHorizontal="@dimen/tv_safe_horizontal"`, `clipChildren="false"`, `clipToPadding="false"`):
    - **Left Column** (`layout_weight="1"`, `ScrollView` with `android:scrollbars="vertical"`, `android:fadeScrollbars="true"`, `android:fillViewport="true"`, `clipChildren="false"`, `clipToPadding="false"`):
      - Section label (`@string/onboarding_media_player_section_label`).
      - **Standard Player** `MaterialCardView` (`@id/cardOptionStandard`, `tv_glass_white_10`, `tv_accent` 2dp default stroke, `focusable="true"`, `clickable="true"`, `ic_play` icon, crisp `@color/tv_text_primary` title, `@color/tv_text_secondary` description, `@id/badgeStandardSelected` pill).
      - **MPV Player** `MaterialCardView` (`@id/cardOptionMpv`, `tv_glass_white_10`, `tv_glass_border` 1dp default stroke, `focusable="true"`, `clickable="true"`, `ic_player_engine` icon, crisp `@color/tv_text_primary` title, `@color/tv_text_secondary` description, `@id/badgeMpvSelected` pill).
    - **Right Column** (`layout_weight="1"`, `ScrollView` with `android:scrollbars="vertical"`, `android:fadeScrollbars="true"`, `android:fillViewport="true"`):
      - Status & Guidance `MaterialCardView` (`tv_glass_white_10`, 20dp radius, 1dp `tv_glass_border` stroke) containing:
        - Preview header label (`@string/onboarding_media_player_info_header`).
        - **MPV Warning Callout** (`@id/cardMpvWarning`, `visibility="gone"`, `#F59E0B` border, `ic_warning` tinted `#F59E0B`, crisp white title & high-contrast secondary body text, `android:accessibilityLiveRegion="polite"`).
        - Unsure recommendation note (`@id/txtUnsureHint` — `@string/onboarding_media_player_unsure_hint`).
        - Settings location note with `ic_settings` icon (`@id/txtSettingsLocationHint` — `@string/onboarding_media_player_change_later`).
  - All unfocused TV text uses `@color/tv_text_primary` / `@color/tv_text_secondary` on visible frosted glass surfaces with crisp borders; focused state uses `TvFocusHelper` (yellow focus fill/stroke/leading-edge marker, Colorblind Palette aware).

## Files to Modify

### `app/src/main/java/za/kilowatch/ultimatefilemanager/onboarding/BaseOnboardingStepActivity.kt` — Wire Step 11 & update counts
- **What:** Integrate `OnboardingMediaPlayerActivity` into the wizard flow, step numbering, and progressive skip defaults.
- **Key details:**
  - Line 91: Compute `maxSteps` dynamically:
    ```kotlin
    val hasAppLock = isSecureLockSupported()
    val maxSteps = (if (isTv) 9 else 12) + (if (hasAppLock) 1 else 0)
    ```
  - Line 298 (in `skipRemainingAndFinish()`): Add:
    ```kotlin
    if (stepIndex < 11 && !isReconfigureMode) {
        PlayerPreferencesManager.setVideoEngineType(this, VideoEngineType.STANDARD)
    }
    ```
    and update CrashReportManager guard from `if (stepIndex < 12)` → `if (stepIndex < 13)`.
  - Lines 322–324 (`isLastStep()`): Change `return stepIndex == 12` → `return stepIndex == 13`.
  - Lines 326–341 (`calculateDisplayStepIndex()`): Handle both TV skipping (1, 6, 7) and unavailable App Lock (`rawIndex == 13` when `!isSecureLockSupported()`):
    - Mobile: `1..12` as-is; `13 -> if (isSecureLockSupported()) 13 else 12`
    - TV: `2 -> 1`, `3 -> 2`, `4 -> 3`, `5 -> 4`, `8 -> 5`, `9 -> 6`, `10 -> 7`, `11 -> 8`, `12 -> 9`, `13 -> if (isSecureLockSupported()) 10 else 9`
  - Lines 343–362 (`getNextStepIntent()`):
    - `10 -> OnboardingMediaPlayerActivity::class.java`
    - `11 -> if (isSecureLockSupported()) OnboardingAppLockActivity::class.java else OnboardingDiagnosticsActivity::class.java`
    - `12 -> OnboardingDiagnosticsActivity::class.java`
  - Lines 364–383 (`getPreviousStepIntent()`):
    - `11 -> OnboardingIndexIndicatorActivity::class.java`
    - `12 -> OnboardingMediaPlayerActivity::class.java`
    - `13 -> if (isSecureLockSupported()) OnboardingAppLockActivity::class.java else OnboardingMediaPlayerActivity::class.java`
  - Add imports for `PlayerPreferencesManager` and `VideoEngineType`.

### `app/src/main/java/za/kilowatch/ultimatefilemanager/onboarding/OnboardingAppLockActivity.kt` — Shift step index
- **What:** Update `override val stepIndex: Int = 11` → `override val stepIndex: Int = 12`.

### `app/src/main/java/za/kilowatch/ultimatefilemanager/onboarding/OnboardingDiagnosticsActivity.kt` — Shift step index
- **What:** Update `override val stepIndex: Int = 12` → `override val stepIndex: Int = 13`.

### `app/src/main/AndroidManifest.xml` — Register new Activity
- **What:** Add `<activity android:name=".onboarding.OnboardingMediaPlayerActivity" android:exported="false" />` between `OnboardingIndexIndicatorActivity` (line 260) and `OnboardingAppLockActivity` (line 261).

### `app/src/main/res/values/strings.xml` — Add localized string resources
- **What:** Add new string entries for the UFM Media Player onboarding step (no existing strings modified, so no non-English cleanup required):
  - `onboarding_media_player_title` — `"UFM Media Player"`
  - `onboarding_media_player_section_label` — `"SELECT VIDEO PLAYER ENGINE"`
  - `onboarding_media_player_standard_title` — `"Standard Player"`
  - `onboarding_media_player_standard_desc` — `"Recommended default with smooth, reliable hardware playback on most devices."`
  - `onboarding_media_player_mpv_title` — `"MPV Player"`
  - `onboarding_media_player_mpv_desc` — `"Advanced playback engine with broader format, codec, and styled subtitle support."`
  - `onboarding_media_player_info_header` — `"PLAYER GUIDANCE"`
  - `onboarding_media_player_mpv_warning_title` — `"Compatibility Warning"`
  - `onboarding_media_player_mpv_warning_desc` — `"If MPV is unsupported on your device, videos will lag and have playback issues. Switch back to Standard Player if you experience problems."`
  - `onboarding_media_player_unsure_hint` — `"Not sure which to choose? Keep Standard Player for the most reliable playback."`
  - `onboarding_media_player_change_later` — `"You can change this anytime in Settings → Media & Player Settings."`
- **Final verification task:** Run `python -u translate_strings.py verify` after adding these strings.

### `CHANGELOG.md` — Update during `/implement` (no version bump)
- **What:** Record the new onboarding step under the current top version header under `### Added`.

## Data Model
No new tables, schemas, or SharedPreferences files. Reuses the existing `ufm_player_prefs` store via `PlayerPreferencesManager`:
- Key: `KEY_VIDEO_ENGINE_TYPE`
- Enum: `za.kilowatch.ultimatefilemanager.viewer.engine.VideoEngineType` (`STANDARD` / `MPV_PRO`)
- Already registered in `SettingsBackupManager.kt` (lines 285, 681).
- `PlayerPreferencesManager.setVideoEngineType()` automatically clamps to `STANDARD` if `isMpvPermanentlyUnsupported(context)` is true.

## Dependencies
- None — all required components (`MaterialCardView`, `NestedScrollView`, `TvFocusHelper`, `PlayerPreferencesManager`, and existing `ic_*` vector drawables) are already in the project.

## Resource Flavour Sweep
- Verified no `onboarding` layouts or overrides exist in `app/src/foss/res/` or `app/src/tv/res/` — all onboarding resources live solely in `app/src/main/res/`.

## Test Plan
- **Unit / Compilation:**
  - Verify compilation of Mobile and TV flavours (`./gradlew compileMobileGoogleDebugKotlin` / `./gradlew assembleTvDebug` or equivalent debug tasks).
- **Manual / Functional (Mobile & Android TV):**
  - **FR-01 / FR-09:** Walk through first-run onboarding from Step 1 to final step; verify step counter reaches `11 of 13` (Mobile) and `8 of 10` (TV) and Back/Next navigation moves cleanly between Index Indicator, UFM Media Player, App Lock (or Diagnostics when no secure lock is set), and Diagnostics.
  - **FR-02 / FR-03:** Confirm **Standard Player** is pre-selected by default on first run with visible `✓ Selected` badge and accent border; confirm reconfigure mode pre-selects the currently saved engine (`STANDARD` or `MPV_PRO`).
  - **FR-04 / FR-06:** Confirm the "unsure → use Standard Player" guidance and "Settings → Media & Player Settings" location note are clearly visible on both Mobile and TV.
  - **FR-05:** Toggle to **MPV Player** and verify the warning callout appears stating that if unsupported, videos will lag and have playback issues; toggle back to **Standard Player** and verify it hides cleanly without flicker or focus loss.
  - **FR-07 / FR-08:** Test **Skip & Use Defaults** from Step 1 (confirm `STANDARD` is written to `ufm_player_prefs` and reflected in **Settings → Media & Player Settings**). Test **Skip Remaining** from the UFM Media Player step with MPV selected (confirm `MPV_PRO` is saved unless permanently unsupported on device).
  - **FR-10:** Confirm all visible text comes from `strings.xml` and run `python -u translate_strings.py verify`.
  - **FR-11 (TV Focus & Readability):** Verify Focused (yellow highlight / Colorblind Palette fill & leading-edge marker), Selected/Checked unfocused (2dp accent stroke + `✓ Selected` badge), and Unfocused (visible frosted glass + crisp white text) on all interactive controls.
  - **Edge Cases:** Test with large font scale and verify scrolling works without clipping behind header/footer.

## Risks & Mitigations
- **Implicit MPV default when `KEY_VIDEO_ENGINE_TYPE` is unset** → `PlayerPreferencesManager.getEffectiveVideoEngineType()` defaults to `MPV_PRO` when `KEY_VIDEO_ENGINE_TYPE == null` and libmpv is available. Mitigated by explicitly calling `setVideoEngineType(this, VideoEngineType.STANDARD)` in both `OnboardingMediaPlayerActivity.onSaveCurrentSelection()` (when Standard is chosen) and `BaseOnboardingStepActivity.skipRemainingAndFinish()` (when skipping from an earlier step during first-run setup).
- **Skipping in reconfigure mode overwriting user's saved MPV choice** → Mitigated by guarding the default write in `skipRemainingAndFinish()` with `&& !isReconfigureMode`, matching `HiddenFilesManager` and `IndexIndicatorPreferenceManager`.
- **Conditional App Lock step creating broken Back/Next transitions** → Mitigated by updating both `getNextStepIntent()` and `getPreviousStepIntent()` for raw steps 10, 11, 12, and 13 symmetrically, and shifting `OnboardingAppLockActivity` (11→12) and `OnboardingDiagnosticsActivity` (12→13).
- **TV focus ring clobbered when toggling selection** → Mitigated by using `applyCardSelectionStroke(...)` (which bails out when `isTv && card.isFocused`) and `setupTvCardFocus(...)` from `BaseOnboardingStepActivity`.
