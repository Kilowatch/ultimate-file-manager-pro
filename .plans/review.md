# Code Review: Onboarding Wizard — UFM Media Player Engine Step

## Summary
The implementation cleanly follows `BaseOnboardingStepActivity` conventions, reuses existing `PlayerPreferencesManager` and `VideoEngineType` without introducing new dependencies or SharedPreferences files, handles `onSaveInstanceState`, dynamic `maxSteps` / `calculateDisplayStepIndex()`, TV focus compliance via `TvFocusHelper`, and explicit `STANDARD` persistence on progressive skip. One **Major** header layout issue was caught (`txtStepDescription` left blank in both Mobile/TV headers while Mobile duplicated the subtitle inside the scroll body), along with two **Minor** consistency items and one **Suggestion**.

## Findings

### 🔴 Critical
- None found.

### 🟠 Major
- **[OnboardingMediaPlayerActivity.kt:35 & activity_onboarding_media_player.xml:37]** `layout_onboarding_header.xml` and `layout_onboarding_header_tv.xml` both include a visible `txtStepDescription` view that was left blank on both Mobile and TV, while the Mobile layout added a duplicate subtitle `TextView` inside the `NestedScrollView` body. — *Why it matters:* Leaves empty header padding on TV with no subtitle, and creates inconsistent header typography/spacing on Mobile. — *Suggested fix:* Remove the duplicate subtitle `TextView` from `activity_onboarding_media_player.xml` and populate `findViewById<TextView>(R.id.txtStepDescription)?.setText(R.string.onboarding_media_player_subtitle)` in `OnboardingMediaPlayerActivity.onCreate()`.

### 🟡 Minor
- **[activity_onboarding_media_player_tv.xml:117,199]** `badgeStandardSelected` and `badgeMpvSelected` use `@drawable/bg_tv_card_glass` instead of the standard TV pill drawable `@drawable/bg_pill_selected` used in `layout_onboarding_header_tv.xml`. — *Suggested fix:* Switch both TV selected badges to `@drawable/bg_pill_selected`.
- **[BaseOnboardingStepActivity.kt:36]** KDoc comment still reads `"all 10 dedicated onboarding setup screens"`. — *Suggested fix:* Update KDoc to describe all onboarding setup screens (up to 13 on Mobile, up to 10 on TV).

### 🔵 Suggestions
- **[activity_onboarding_media_player.xml / activity_onboarding_media_player_tv.xml]** Keep `txtStepDescription` populated consistently and leave right-column TV info panel non-focusable so D-pad focus moves cleanly between the two option cards and the footer Skip / Next buttons.

## Checklist Coverage
- **Kotlin Correctness:** Clean — no `!!`, nullable views handled safely, exhaustive `when` logic.
- **Coroutines & Flow:** N/A (no async/coroutine code introduced).
- **XML Views, Layouts & UFMStandard:** Findings noted above (header `txtStepDescription` and TV badge drawable); glass option cards, fading vertical scrollbars, `fillViewport="true"`, and `accessibilityLiveRegion="polite"` are all properly applied.
- **Android Lifecycle & Architecture:** Clean — inherits `BaseOnboardingStepActivity` (`attachBaseContext`, `EdgeToEdge.enable`), preserves selection via `onSaveInstanceState`.
- **Performance:** Clean — zero blocking calls, zero heavy initialization.
- **UFM Conventions, Flavours & R8:** Clean — no flavour overrides exist in `foss`/`tv`, no new icons/deps/prefs, no R8 rules added.
- **Tests:** Build verification (`T008` / `T009`) and translation verification (`T011`) run immediately after fixes.

## Verdict
Approve with minor fixes (all approved by user — applying now before `T008`).
