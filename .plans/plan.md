# Implementation Plan: Interactive Mobile Tab Gestures Guide & Horizontal Tab Swiping

## Goals
Deliver all requirements in `.plans/spec.md` and confirmed decisions in `.plans/clarifications.md`:
1. Reliable, synchronized horizontal swipe-to-switch between open tabs on the browser content area (`ViewPager2`), disabled automatically during multi-select mode (`Q1`, `Q2`, `FR-06`–`FR-09`).
2. A 6-step hybrid interactive Tab Gestures Guide on Mobile that auto-launches once on first Tabbed Mode entry (from Local, SD/USB, Network, or Cloud), persists seen state via Settings Backup & Restore, and can be replayed from the Tabbed Browser options menu (`Q3`, `FR-01`–`FR-05`).
3. Accurate spotlight cutouts with touch pass-through, directional frosted-glass pointer callouts (`com.github.skydoves:balloon:1.7.6`), looping animated gesture cues, live gesture detection with automatic advancement, Back-step navigation (`Q4`), single-tab safety (`Q5`, `FR-10`–`FR-17`), full localization, and >80% R8 optimization scores (`NFR-01`–`NFR-06`).

## Architecture Overview

### 1. Horizontal Tab Swiping (`ViewPager2` Hardening)
- `TabbedBrowserActivity` already hosts tabs inside `viewPagerTabs: ViewPager2`, which supports horizontal paging across the file browser content area (`FileBrowserFragment` / `NetworkBrowserFragment`) while `recyclerTabs` handles horizontal tab-strip scrolling (`Q1`).
- Add a centralized `updateViewPagerSwipeEnabled()` helper in `TabbedBrowserActivity` that sets:
  ```kotlin
  viewPagerTabs.isUserInputEnabled = !isCurrentTabInSelectionMode && tabs.size > 1
  ```
  Called from `updateSelectionHeader()`, `syncActiveTabSelectionState()`, `initSessionFromIntentOrSaved()`, `addNewTab()`, `duplicateTab()`, and `closeTab()` (`Q2`, `FR-08`).
- In `viewPagerTabs`'s `OnPageChangeCallback`:
  - Track `SCROLL_STATE_DRAGGING` so user-initiated horizontal swipes are distinguished from programmatic `setCurrentItem()` calls and reported to `TabGuideController` for Step 3 live completion.
  - When swiping to another tab while `layoutSearchRow` is open, close/clear the search bar cleanly so filters do not leak across tabs (`FR-07`).

### 2. Interactive Guide Architecture (Spotlight + Balloon Pointer + Pure State Machine)
```
TabbedBrowserActivity
 ├── TabGuideStateMachine (pure Kotlin, JUnit-testable)
 │    ├── 6 ordered TabGuideStep values
 │    ├── Live gesture matching, Back/Next/Skip transitions
 │    └── Safe close-target selection & last-tab protection
 ├── TabGuidePreferences ("ufm_prefs" -> "tab_guide_seen")
 │    └── Automatically covered by SettingsBackupManager ("ufm_prefs")
 ├── TabGuideSpotlightView (in-activity overlay in activity_tabbed_browser.xml)
 │    ├── Dimmed scrim with Path.Op.DIFFERENCE rounded-rect cutout
 │    ├── Pulsing target ring + looping animated gesture indicator
 │    └── Selective touch pass-through inside cutout corridor; absorbs outside taps
 └── TabGuideController (coordinates spotlight, Balloon 1.7.6 pointer card, animations & hooks)
      ├── Inflates layout_tab_guide_callout.xml inside skydoves:balloon:1.7.6
      ├── Anchors Balloon below tab strip (or above/below swipe zone) with arrow aimed at target
      ├── Uses isVisibleOverlay=false, isFocusable=false so live swipes & IME rename work seamlessly
      └── Re-anchors on layout/rotation/scroll; cleans up onDestroy
```

**Why `skydoves:balloon:1.7.6` + custom `TabGuideSpotlightView`:**
- UFM is a View/XML application (`skydoves:balloon:2.x` is Compose Multiplatform only; `1.7.6` is the latest View-based release on Maven Central, Apache 2.0).
- Standard modal showcase libraries (`TapTargetView`, `Balloon` modal overlay) block multi-touch gestures (swipe down, swipe up, double-tap, long-press drag, horizontal ViewPager2 swipe).
- Pairing `Balloon 1.7.6` (non-modal directional pointer card with custom `UFMStandard` frosted glass layout, automatic arrow alignment, RTL support, and lifecycle awareness) with a lightweight in-activity `TabGuideSpotlightView` gives exact touch pass-through for all 6 live gestures while keeping accidental backdrop taps blocked.

## Files to Create

### `app/src/main/java/za/kilowatch/ultimatefilemanager/tabs/TabGuideStep.kt`
- **What:** Enum defining the 6 ordered guide steps (`ADD_TAB`, `SWIPE_DOWN_DUPLICATE`, `SWIPE_HORIZONTAL_SWITCH`, `LONG_PRESS_REORDER`, `DOUBLE_TAP_RENAME`, `SWIPE_UP_CLOSE`) along with their string resource IDs (title, description, live-hint) and gesture animation type (`TAP`, `SWIPE_DOWN`, `SWIPE_HORIZONTAL`, `LONG_PRESS_DRAG`, `DOUBLE_TAP`, `SWIPE_UP`).
- **Key details:** Pure data/enum — no Android framework logging so it is directly usable in JVM unit tests.

### `app/src/main/java/za/kilowatch/ultimatefilemanager/tabs/TabGuideStateMachine.kt`
- **What:** Pure-Kotlin state machine governing guide progression, live gesture matching, Back navigation (`Q4`), replay state, and single-tab close protection (`Q5`, `FR-13`).
- **Key details:**
  - `start(originalTabId: String?, isReplay: Boolean)`
  - `currentStep(): TabGuideStep?`
  - `stepNumber(): Int` / `totalSteps(): Int`
  - `next(): TransitionResult` (`SHOW_STEP` or `COMPLETED`)
  - `previous(): TransitionResult`
  - `handleBackPress(): BackAction` (`PREVIOUS_STEP` when `index > 0`, `DISMISS` when `index == 0`)
  - `onLiveGesture(step: TabGuideStep): Boolean` — returns `true` if `step` matches `currentStep()` and has not already completed this step.
  - `selectCloseTargetIndex(tabIds: List<String>, activeTabId: String?): Int` — prefers a tab whose ID != `originalTabId` when `tabIds.size > 1`.
  - `shouldProtectLastTabOnClose(tabCount: Int): Boolean` — `true` iff active on `SWIPE_UP_CLOSE` and `tabCount <= 1`.

### `app/src/main/java/za/kilowatch/ultimatefilemanager/tabs/TabGuidePreferences.kt`
- **What:** Lightweight helper reading/writing `KEY_TAB_GUIDE_SEEN = "tab_guide_seen"` (default `false`) in `"ufm_prefs"` (already backed up by `SettingsBackupManager` and unaffected by `TabSessionManager.clearSession()`).
- **Key details:** `hasSeenGuide(context: Context): Boolean`, `markGuideSeen(context: Context)` (uses background commit or standard `edit().putBoolean(...).apply()` consistent with `ufm_prefs`).

### `app/src/main/java/za/kilowatch/ultimatefilemanager/tabs/TabGuideSpotlightView.kt`
- **What:** Custom `View` overlaid on `activity_tabbed_browser.xml` that draws the dimmed scrim, rounded-rectangle spotlight cutout, pulsing accent ring, and looping animated gesture indicator (`ic_touch_app` + motion trail).
- **Key details:**
  - `setTarget(cutoutRect: RectF, passThroughRect: RectF, cornerRadiusPx: Float, gestureType: TabGuideGestureType)`
  - `showSuccessFeedback()` — briefly flashes a green checkmark / accent pulse when a live gesture succeeds.
  - `clear()` — stops `ValueAnimator`s and hides the view (`View.GONE`).
  - `onTouchEvent(event)`: checks if `ACTION_DOWN` is inside `passThroughRect`; if so, tracks `passingThrough = true` and returns `false` for the entire gesture sequence (`DOWN`/`MOVE`/`UP`/`CANCEL`); otherwise returns `true` to absorb stray touches.
  - Respects `ValueAnimator.areAnimatorsEnabled()` for accessibility reduced motion (`NFR-03`).

### `app/src/main/java/za/kilowatch/ultimatefilemanager/tabs/TabGuideController.kt`
- **What:** Activity-scoped coordinator that binds `TabGuideStateMachine`, `TabGuideSpotlightView`, `skydoves:balloon:1.7.6`, and `TabbedBrowserActivity` callbacks.
- **Key details:**
  - `maybeStartFirstRun(originalTabId: String?)` — starts if `!TabGuidePreferences.hasSeenGuide(activity)` and no startup dialog is blocking (`FR-01`, `FR-02`).
  - `startReplay(originalTabId: String?)` — starts from Step 1 regardless of seen state (`FR-05`).
  - `onLiveGesture(step: TabGuideStep)` — triggers success feedback, then auto-advances after ~650ms (cancelled safely on manual Next/Back/Dismiss).
  - `onBackPressed(): Boolean` — delegates to `TabGuideStateMachine.handleBackPress()` (`Q4`).
  - `onLayoutChanged()` / `onTabsChanged()` — recalculates target View coordinates (scrolling `recyclerTabs` to the target position first if needed) and repositions spotlight + Balloon.
  - `dismiss(markSeen: Boolean)` — dismisses Balloon, clears SpotlightView, removes layout listeners, and marks seen if requested (`NFR-05`).

### `app/src/main/res/layout/layout_tab_guide_callout.xml`
- **What:** `UFMStandard` frosted-glass callout card layout inflated inside `Balloon 1.7.6`.
- **Key details:**
  - Uses `@drawable/bg_dialog_glass`, step badge (`Step X of 6`), bold title (`@color/mobile_text_primary`), concise body (`@color/mobile_text_secondary`), live-feedback row (hidden until live gesture succeeds), and bottom action row with `Skip`, `Back` (48dp touch targets), and primary `Next` / `Done` `MaterialButton` (`@style/Widget.Material3Expressive.Button`).

### `app/src/test/java/za/kilowatch/ultimatefilemanager/tabs/TabGuideStateMachineTest.kt`
- **What:** Plain-JUnit unit test suite covering step order, Next/Back/Skip transitions, Back-on-Step-1 dismiss, live gesture matching, non-original close target selection, and single-tab close protection.

## Files to Modify

### `gradle/libs.versions.toml` & `app/build.gradle.kts`
- **What:** Add `com.github.skydoves:balloon:1.7.6` (Apache 2.0) to version catalog and `app/build.gradle.kts` `dependencies`.
- **Key details:** Audit bundled consumer R8 rules inside the resolved AAR; add zero blanket wildcard rules; regenerate `app/src/main/res/raw/licenses.json` via `licensee`.

### `app/src/main/res/layout/activity_tabbed_browser.xml`
- **What:** Add `<za.kilowatch.ultimatefilemanager.tabs.TabGuideSpotlightView android:id="@+id/tabGuideSpotlight" ... />` as the top-most child of the root `ConstraintLayout` (`match_parent` × `match_parent`, `visibility="gone"`, `elevation="16dp"`).

### `app/src/main/res/layout/popup_header_options_menu.xml`
- **What:** Add `menuItemTabGuide` (`visibility="gone"` by default, made `VISIBLE` in `TabbedBrowserActivity.showOptionsMenu()`) reusing existing `@drawable/ic_help` and `@string/tab_guide_menu_item` (`Q3`, `FR-05`).

### `app/src/main/java/za/kilowatch/ultimatefilemanager/tabs/TabbedBrowserActivity.kt`
- **What:**
  1. Add `updateViewPagerSwipeEnabled()` and wire it into `updateSelectionHeader()`, `syncActiveTabSelectionState()`, `initSessionFromIntentOrSaved()`, `addNewTab()`, `duplicateTab()`, and `closeTab()` (`Q1`, `Q2`, `FR-06`–`FR-09`).
  2. In `setupViewPager()` `OnPageChangeCallback`, track user-initiated drag (`SCROLL_STATE_DRAGGING`), close/clear search row on tab switch if active, and notify `tabGuideController.onLiveGesture(TabGuideStep.SWIPE_HORIZONTAL_SWITCH)`.
  3. Initialize `tabGuideController` in `onCreate()`, launch `maybeStartFirstRun()` after `recyclerTabs` layout (or after startup `showNewTabDialog()` dismisses when `EXTRA_OPEN_NEW_TAB_DIALOG` is true) (`FR-01`, `FR-02`).
  4. Hook live gesture callbacks into:
     - `addNewTab()` -> `TabGuideStep.ADD_TAB`
     - `duplicateTab()` -> `TabGuideStep.SWIPE_DOWN_DUPLICATE`
     - `ItemTouchHelper.clearView()` (when a move actually occurred) -> `TabGuideStep.LONG_PRESS_REORDER`
     - `onTabRenamed` -> `TabGuideStep.DOUBLE_TAP_RENAME`
     - `closeTab()` -> check `tabGuideController.shouldProtectLastTabOnClose(tabs.size)`; if true, trigger `onLiveGesture(SWIPE_UP_CLOSE)` and return without closing the sole tab (`FR-13`, `Q5`); otherwise close tab and notify `onLiveGesture(SWIPE_UP_CLOSE)`.
  5. Wire `setupBackNavigation()` to check `tabGuideController.onBackPressed()` first (`Q4`).
  6. Wire `menuItemTabGuide` in `showOptionsMenu()` to call `tabGuideController.startReplay(activeTabId)` (`Q3`).
  7. Clean up `tabGuideController.dismiss(markSeen = false)` in `onDestroy()`.

### `app/src/main/java/za/kilowatch/ultimatefilemanager/tabs/TabAdapter.kt`
- **What:** Expose a small helper or callback if needed for detecting when inline rename starts/cancels and retrieving the `AddTabViewHolder` position (`tabs.size`) cleanly for spotlight targeting.

### `app/src/main/res/values/strings.xml`
- **What:** Add all translatable strings for the 6 guide steps (titles, descriptions, live hints), progress format (`Step %1$d of %2$d`), buttons (`Skip`, `Back`, `Next`, `Done`, `Nice!`), and menu item (`Tab Gestures Guide`).
- **Key details:** No existing English strings modified; run `python -u translate_strings.py verify` as the final implementation task.

### `app/src/main/res/values/strings_policy.xml`, `WEBSITE/UFMTerms.html`, `WEBSITE/UFMPrivacyPolicy.html`, `URL/UFMTerms.html`, `PolicyViewBuilder.kt` & `app/src/main/res/raw/licenses.json`
- **What:** Add `Balloon (com.github.skydoves:balloon) v1.7.6` (Apache-2.0) to `strings_policy.xml` (cleaning up any modified English keys from `values-*/strings_policy.xml`), `WEBSITE/UFMTerms.html`, `WEBSITE/UFMPrivacyPolicy.html`, `URL/UFMTerms.html`, and `PolicyViewBuilder.kt` (if programmatic), then regenerate `licenses.json` via Gradle `licensee` task (`new_dependency_checklist.md`).

## Data Model
- **Preference:** `"ufm_prefs"` → `"tab_guide_seen": Boolean` (default `false`). Already included in `SettingsBackupManager.kt` export/import.
- **No database or schema changes.**

## Dependencies
- `com.github.skydoves:balloon:1.7.6` (Maven Central, Apache-2.0) — latest View-based Android tooltip/pointer library for directional callouts anchored to tab strip and browser views without blocking live touch gestures.

## Test Plan
- **Unit Tests:** `./gradlew testMobileGoogleDebugUnitTest` — run `TabGuideStateMachineTest` covering all 6 steps, Next/Back/Skip, Back-on-Step-1 dismiss, live gesture matching, duplicate target selection, and single-tab close protection.
- **Build & License Verification:** `./gradlew assembleMobileGoogleDebug licenseeAndroidMobileGoogleDebug` — verify clean compilation and `balloon` presence in `app/src/main/res/raw/licenses.json`.
- **R8 Release Check:** `./gradlew assembleMobileGoogleRelease` + `r8-analyzer` audit to verify Optimization, Obfuscation, and Shrinking scores remain >80%.
- **Translations:** `python -u translate_strings.py verify`.
- **Manual Device Verification (Mobile):**
  - Fresh/reset `tab_guide_seen`: open Tabbed Mode from Local, Network, and Cloud; confirm auto-launch after tab bar layout (and after startup New Tab dialog if opened via "New Tab").
  - Test both live gestures and Next/Back/Skip on all 6 steps.
  - Verify horizontal swipe switches tabs when ≥2 tabs are open, syncs tab bar/breadcrumbs/badge, and is disabled during multi-select mode.
  - Verify Step 6 closes duplicate tab when ≥2 tabs exist, and protects the sole tab when only 1 tab exists.
  - Verify System Back steps backward and dismisses on Step 1.
  - Verify replay via Tabbed Browser options menu, keyboard appearance during Step 5 rename, screen rotation, and Light/Dark/AMOLED/Material You themes.

## Risks & Mitigations
- **Balloon PopupWindow stealing touches or IME focus during Step 5 Rename** → Configure Balloon with `setIsVisibleOverlay(false)`, `setFocusable(false)`, `setDismissWhenTouchOutside(false)`, and temporarily hide/reposition Balloon while `tab.isEditing == true` so the keyboard and `EditText` have unobstructed focus.
- **Swipe-down on tab pill colliding with callout card** → Anchor Balloon with an extra vertical offset (`~44dp` below the tab strip) so the swipe-down travel distance (`36dp` threshold in `TabAdapter`) is completely clear.
- **RecyclerView tab pill off-screen when many tabs are open** → Call `recyclerTabs.scrollToPosition(targetPos)` and `recyclerTabs.post { ... }` before measuring `getLocationInWindow()` for the spotlight cutout.
- **R8 score regression from new dependency** → `balloon:1.7.6` is small and ships clean consumer rules; inspect its AAR `proguard.txt` and verify release R8 scores >80% before completing.
