# Task List: Onboarding Wizard — UFM Media Player Engine Step

## Setup
- [x] [T001] [P] Add localized string resources for the UFM Media Player onboarding step in `app/src/main/res/values/strings.xml` (title, section label, Standard/MPV titles & descriptions, info header, MPV compatibility warning title & description, unsure hint, and Settings → Media & Player Settings location note) — blocks layouts and Activity compilation

## Foundation
- [x] [T002] [P] Update `OnboardingAppLockActivity.kt` (`stepIndex` `11` → `12`) and `OnboardingDiagnosticsActivity.kt` (`stepIndex` `12` → `13`) — prevents step numbering collision with the new Step 11
- [x] [T003] [P] Update `BaseOnboardingStepActivity.kt` to wire `OnboardingMediaPlayerActivity` at raw Step 11: dynamically compute `maxSteps` (`13`/`10` when `isSecureLockSupported()`, `12`/`9` otherwise), update `calculateDisplayStepIndex()`, `isLastStep()` (`13`), `getNextStepIntent()`, `getPreviousStepIntent()`, and add `if (stepIndex < 11 && !isReconfigureMode) PlayerPreferencesManager.setVideoEngineType(this, VideoEngineType.STANDARD)` in `skipRemainingAndFinish()` (plus bump CrashReportManager guard from `< 12` to `< 13`) — ensures navigation, step counter, and skip defaults are accurate before the new Activity is launched

## Feature Implementation
- [x] [T004] Create Mobile layout `app/src/main/res/layout/activity_onboarding_media_player.xml` following `UFMStandard` (frosted glass option cards for Standard Player & MPV Player with `✓ Selected` badges and no legacy `RadioButton`, fading vertical `NestedScrollView` with `fillViewport="true"`, collapsible amber MPV compatibility warning card with `accessibilityLiveRegion="polite"`, always-visible unsure guidance and Settings location note, reusing `layout_onboarding_header` / `layout_onboarding_footer`)
- [x] [T005] Create Android TV layout `app/src/main/res/layout/activity_onboarding_media_player_tv.xml` following `UFMStandard` (two-column TV glass layout matching `activity_onboarding_recycle_bin_tv.xml`, fading vertical `ScrollView`s with `fillViewport="true"`, focusable/clickable Standard & MPV option cards with `✓ Selected` badges and crisp white unfocused text, right-column guidance & MPV warning callout card with `accessibilityLiveRegion="polite"`, reusing `layout_onboarding_header_tv` / `layout_onboarding_footer_tv`)
- [x] [T006] Create `app/src/main/java/za/kilowatch/ultimatefilemanager/onboarding/OnboardingMediaPlayerActivity.kt` extending `BaseOnboardingStepActivity` (switches mobile/TV layout via `isTv`, defaults to `VideoEngineType.STANDARD` on first run and reads `PlayerPreferencesManager.getVideoEngineType(this)` in reconfigure mode, preserves unsaved selection via `onSaveInstanceState`, toggles `✓ Selected` badges + `applyCardSelectionStroke()` + MPV warning card visibility, wires `setupTvCardFocus()` and `requestInitialTvFocus()`, saves via `PlayerPreferencesManager.setVideoEngineType(this, selectedEngine)`)
- [x] [T007] Register `.onboarding.OnboardingMediaPlayerActivity` (`android:exported="false"`) in `app/src/main/AndroidManifest.xml` between `OnboardingIndexIndicatorActivity` and `OnboardingAppLockActivity`

## Polish & Testing
- [x] [T008] Verify Mobile debug build compiles cleanly: `./gradlew assembleMobileGoogleDebug`
- [x] [T009] Verify TV debug build compiles cleanly: `./gradlew assembleTvGoogleDebug`
- [x] [T010] Update `CHANGELOG.md` with a single entry under the current top version header (`### Added`) — no version bump
- [x] [T011] Run `python -u translate_strings.py verify` to sync translations
