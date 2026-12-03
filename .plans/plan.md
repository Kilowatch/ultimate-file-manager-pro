# Implementation Plan: Android TV Elevated Access Redesign & Network Browser Crash Fix

## Goals
1. **Redesign Android TV Elevated Access (`FR-01`–`FR-09`, `NFR-01`–`NFR-05`):** Replace the oversized single-column TV Elevated Access layout with a balanced **40% Left / 60% Right** widescreen two-column dashboard that fits Hero Status, Service Info/Setup Guide, and all 3 manager cards (Porter → Shizuku → Shevery) at a glance on 1080p/720p TVs, with Recheck Status in the top header bar, independent per-column scroll fallback with fading vertical scrollbars, initial TV focus on Porter's first interactive control, and full compliance with the UFM Android TV 3-state focus & readability standard (including Colorblind Palette).
2. **Fix Android TV Network Browser Launch Crash (`FR-10`–`FR-11`, `NFR-05`–`NFR-06`):** Restore the missing `progressBar` and TV-styled local network permission recovery banner (`cardLocalNetBanner`) in both `activity_network_browser_tv.xml` and `fragment_network_browser_tv.xml` so opening SMB/SFTP/FTP/NFS/WebDAV/Cloud shares works crash-free across Standalone, Tabbed, and Twin Window modes.
3. **Add Automated Regression Guard:** Extend unit tests to assert that TV Network Browser layouts contain `progressBar` and `cardLocalNetBanner` and that no TV browser layout has broken ConstraintLayout `@id` references.

## Architecture Overview

### Part A — Elevated Access TV Dashboard
- **Single Activity, Two Layouts (Preserved):** `ElevatedAccessActivity.kt` and `ElevatedAccessRenderer.kt` continue to serve both Mobile and TV through the exact same 22 screen view IDs (`ElevatedAccessScreenRefs`) and 12 manager-card view IDs (`ElevatedAccessViewRefs`). Mobile layouts (`activity_elevated_access.xml`, `item_elevated_manager.xml`) are completely untouched.
- **Two-Column Widescreen Container (`activity_elevated_access_tv.xml`):**
  - **Top Header Bar (`72dp` height, `@color/tv_glass_white_10`, `@dimen/tv_safe_horizontal` padding):**
    - Leading: `btnBack` (`48dp` × `48dp`, `@drawable/selector_tv_icon_btn`, `app:tint="@color/tv_button_text_selector"`).
    - Title: `@string/shizuku_title` (`20sp` `sans-serif-black`, `@color/tv_text_primary`), `layout_weight="1"`.
    - Trailing: `btnRecheckStatus` (`MaterialButton`, `42dp` height, `@drawable/selector_tv_button`, `app:backgroundTint="@null"`, `@color/tv_button_text_selector`, `ic_refresh` with `app:iconTint="@color/tv_button_text_selector"`, `13sp` bold).
  - **Dashboard Body (`LinearLayout`, horizontal, `paddingHorizontal="@dimen/tv_safe_horizontal"`, `paddingVertical="14dp"`):**
    - **Left Column (`ScrollView`, `0dp`, `layout_weight="0.40"`, `layout_marginEnd="18dp"`, `scrollbars="vertical"`, `fadeScrollbars="true"`, `fillViewport="true"`):**
      - `cardStatusHero` (`@drawable/bg_glass_card`, compact `18dp` padding): horizontal top identity row (`40dp` bare `imgStatusIcon` inside `layoutStatusIconBg` + vertical stack of `txtHeroAppName` `16sp` bold, `txtShizukuStatus` `18sp` black, `txtStatusBadge` `11sp` bold pill), concise `txtShizukuDescription` (`13sp`), compact `btnShizukuEnable` (`42dp` height, `selector_tv_button_yellow`, `app:backgroundTint="@null"`, `tv_button_text_selector` text + icon tint), and compact capability checkmarks row (`20dp` `icProtectedCheck`, `icSpeedCheck`, `icSecurityCheck`).
      - `cardServiceInfo` (`@drawable/bg_glass_card`, `14dp` padding, `12dp` top margin, `visibility="gone"` when disconnected): `12sp` uppercase header + 2 compact `13sp` key-value rows (`txtServiceProviderVal`, `txtServicePermissionVal`).
      - `cardSetupGuide` (`@drawable/bg_glass_card`, `14dp` padding, `12dp` top margin, automatically hidden when connected): `12sp` uppercase header + 3 concise `13sp` step rows (`shizuku_step_1`..`3`).
    - **Right Column (`ScrollView`, `0dp`, `layout_weight="0.60"`, `scrollbars="vertical"`, `fadeScrollbars="true"`, `fillViewport="true"`):**
      - `progressDetection` (`LinearProgressIndicator`, compact top margin, shown only during initial probe).
      - `layoutManagersSection`: `12sp` uppercase section label (`shizuku_section_managers`, `8dp` bottom margin) + `layoutManagersContainer` (vertical stack of the 3 inflated manager cards).
- **Compact TV Manager Card (`item_elevated_manager_tv.xml`):**
  - Container `cardManager`: `@drawable/bg_glass_card`, `paddingHorizontal="16dp"`, `paddingVertical="12dp"`, `layout_marginBottom="10dp"`.
  - **Top Row (Horizontal, `center_vertical`):**
    - Bare `imgManagerIcon` (`36dp` × `36dp`, no background frame).
    - Identity stack (`0dp`, `weight="1"`, `marginStart="12dp"`): Title (`16sp` black) + optional `txtRecommendedBadge` (`11sp` bold pill) on first line; `txtManagerDesc` (`12sp` secondary, `maxLines="2"`, `ellipsize="end"`) below.
    - Trailing/inline state line `txtManagerState` (`13sp` bold, `marginStart="12dp"`, right-aligned or compactly placed so each card saves vertical height).
  - **Conditional Porter Waiting Notice:** `txtPorterWaiting` (`12sp` secondary, `6dp` top margin, `GONE` unless applicable).
  - **Bottom Controls Area (`8dp` top margin):**
    - Conditional `layoutAppAccess` row (`@drawable/selector_tv_list_item`, `paddingHorizontal="12dp"`, `paddingVertical="6dp"`, `focusable="true"`): `txtAppAccessLabel` (`13sp` bold, `android:textColor="@color/tv_button_text_selector"`, `android:duplicateParentState="true"` so text flips dark on yellow focus and crisp white unfocused) + `switchAppAccess` (`MaterialSwitch`, `focusable="false"`, `clickable="false"`).
    - Compact action buttons row (`8dp` top margin, horizontal):
      - `btnManagerAction` (`40dp` height, `@drawable/selector_tv_button_yellow`, `app:backgroundTint="@null"`, `textColor="@color/tv_button_text_selector"`, `iconTint="@color/tv_button_text_selector"`, `13sp` bold).
      - `btnManagerDownload` (`40dp` height, `@drawable/selector_tv_button`, `app:backgroundTint="@null"`, `textColor="@color/tv_button_text_selector"`, `icon="@drawable/ic_direction_download"`, `iconTint="@color/tv_button_text_selector"`, `iconSize="16dp"`, `13sp` bold).
      - `btnManagerOpen` (`40dp` height, `@drawable/selector_tv_button`, `app:backgroundTint="@null"`, `textColor="@color/tv_button_text_selector"`, `icon="@drawable/ic_arrow_forward"`, `iconTint="@color/tv_button_text_selector"`, `iconGravity="textEnd"`, `iconSize="16dp"`, `13sp` bold, `marginStart="10dp"`).
- **Initial TV Focus & Focus Preservation (`ElevatedAccessActivity.kt`):**
  - Track `private var hasRequestedInitialTvFocus = false`.
  - On the first resolved `render(state)` when `isTv && !hasRequestedInitialTvFocus`, set `hasRequestedInitialTvFocus = true` and `post` focus onto the first visible focusable control in `refs.managersContainer` (Porter's card), falling back to `refs.recheckButton` or `refs.backButton`.
  - Remove hardcoded `android:nextFocusDown="@id/btnShizukuEnable"` on `btnBack` in XML so D-pad Down never targets a `GONE` view.
  - Because `buildManagerCards()` runs once in `onCreate()` and `refresh()` only rebinds views, focus is naturally preserved across refreshes and `onResume()`.

### Part B — Android TV Network Browser Crash Fix
- Restore `<ProgressBar android:id="@+id/progressBar" ... />` (centered in content area below `@id/barrier_header`) in both `activity_network_browser_tv.xml` and `fragment_network_browser_tv.xml`.
- Restore the TV-styled local network permission banner using `<include android:id="@+id/cardLocalNetBanner" layout="@layout/item_banner_local_network_permission_tv" ... />` constrained to `app:layout_constraintTop_toBottomOf="@id/barrier_header"`, and update `recyclerFiles` to constrain `app:layout_constraintTop_toBottomOf="@id/cardLocalNetBanner"`.
  - This fixes BOTH the `NullPointerException` on `progressBar` AND the broken `bannerLocalNetworkPermission` constraint AND ensures `findViewById<View>(R.id.cardLocalNetBanner)` resolves properly on TV.

## Files to Create
None. All changes modify existing layouts, `ElevatedAccessActivity.kt`, and existing unit tests.

## Files to Modify

### `app/src/main/res/layout/activity_elevated_access_tv.xml` — Redesign TV Elevated Access screen
- **What:** Replace single-column `ScrollView` with 72dp TV header (including `btnRecheckStatus`) + 40%/60% two-column widescreen dashboard with independent `ScrollView`s (`scrollbars="vertical"`, `fadeScrollbars="true"`, `fillViewport="true"`).
- **Key details:** Preserves all 22 IDs required by `ElevatedAccessScreenRefs`; removes broken `nextFocusDown="@id/btnShizukuEnable"`; scales hero card, service info card, and setup guide card to compact TV dashboard proportions; applies UFM TV 3-state focus & readability standard to `btnBack`, `btnRecheckStatus`, and `btnShizukuEnable`.

### `app/src/main/res/layout/item_elevated_manager_tv.xml` — Compact TV Manager card
- **What:** Compact card geometry, typography, icon size (`36dp` bare icon), inline status alignment, and `40dp` action buttons so all 3 manager cards fit on one TV screen.
- **Key details:** Preserves all 12 IDs required by `ElevatedAccessViewRefs`; replaces `app:iconTint="@color/black"` with `app:iconTint="@color/tv_button_text_selector"` on `btnManagerDownload` and `btnManagerOpen`; adds `android:textColor="@color/tv_button_text_selector"` + `android:duplicateParentState="true"` on `txtAppAccessLabel` so focused Allow App Access rows have crisp dark text on yellow focus.

### `app/src/main/java/za/kilowatch/ultimatefilemanager/ui/elevated/ElevatedAccessActivity.kt` — Initial TV focus & focus safety
- **What:** Add one-shot initial TV focus helper (`requestInitialTvFocusIfNeeded()`) invoked after the first resolved `render(state)` completes on TV, targeting the first visible focusable control in `refs.managersContainer` (Porter), falling back to `refs.recheckButton` or `refs.backButton`.
- **Key details:** No changes to resolver, probe, or mobile behavior.

### `app/src/main/res/layout/activity_network_browser_tv.xml` — Fix Standalone TV Network Browser crash
- **What:** Restore `<ProgressBar android:id="@+id/progressBar" ... />` and `<include android:id="@+id/cardLocalNetBanner" layout="@layout/item_banner_local_network_permission_tv" ... />` constrained below `@id/barrier_header`; update `recyclerFiles` `app:layout_constraintTop_toBottomOf` from `@id/bannerLocalNetworkPermission` to `@id/cardLocalNetBanner`.
- **Key details:** Eliminates `NullPointerException` at `NetworkBrowserActivity.kt:1047` and restores Android 17 local network permission recovery banner on TV.

### `app/src/main/res/layout/fragment_network_browser_tv.xml` — Fix Tabbed & Twin Window TV Network Browser crash
- **What:** Same restoration of `progressBar` and `cardLocalNetBanner` (`@layout/item_banner_local_network_permission_tv`) below `@id/barrier_header`, and update `recyclerFiles` top constraint to `@id/cardLocalNetBanner`.
- **Key details:** Eliminates `NullPointerException` at `NetworkBrowserFragment.kt:613`.

### `app/src/test/java/za/kilowatch/ultimatefilemanager/settings/TvFocusStandardAuditTest.kt` — Add TV layout crash & focus regression tests
- **What:** Add unit tests verifying:
  1. No `*_tv.xml` layout has broken ConstraintLayout `@id` references (`layout_constraint*` / `constraint_referenced_ids`).
  2. Both `activity_network_browser_tv.xml` and `fragment_network_browser_tv.xml` declare `progressBar` and `cardLocalNetBanner`.
  3. TV MaterialButtons with `selector_tv_button` / `selector_tv_button_yellow` never use static `@color/black` for `app:iconTint`.

## Data Model
No database, SharedPreferences, or string resource changes required. (All existing strings in `strings.xml` are reused; no `foss` or `tv` source-set layout overrides exist.)

## Dependencies
None. Uses existing AndroidX ConstraintLayout, Material 3 components, and UFM TV focus drawables/color selectors.

## Test Plan
- **Unit Tests (`./gradlew :app:testMobileGoogleDebugUnitTest`):**
  - Run `TvFocusStandardAuditTest` (including the new broken-ID, `progressBar`/`cardLocalNetBanner`, and `iconTint` regression assertions).
  - Run `TvSelectionActionPartitionerTest` and any existing Elevated Access unit tests.
- **Build Verification:**
  - Compile debug APK (`./gradlew :app:assembleMobileGoogleDebug`) to verify XML merging, DataBinding generation (`ItemElevatedManagerTvBinding`), and Kotlin compilation.
- **On-Device TV Verification (connected Mi Box 4 via ADB):**
  - Install debug APK on `192.168.10.76:5555`.
  - Open **Elevated Access** on TV → verify 40%/60% two-column layout fits at a glance, initial focus lands on Porter, Recheck Status is in header, all buttons/icons/toggles satisfy yellow-focus dark text & frosted-glass white unfocused text, D-pad Left/Right/Up/Down works cleanly, and scroll fallback works cleanly.
  - Open an **SMB share** on TV (Standalone, Tabbed, and Twin Window) → verify zero crashes, loading spinner appears during connect/listing, and search/selection headers do not overlap the file list.

## Risks & Mitigations
- **Risk:** View ID mismatch breaking `ElevatedAccessScreenRefs` or `ItemElevatedManagerTvBinding` → **Mitigation:** Preserve every single one of the 22 screen IDs and 12 card IDs verbatim and verify with `./gradlew :app:assembleMobileGoogleDebug`.
- **Risk:** Long localized button labels overflowing the 60% right column on 720p TV → **Mitigation:** Use compact `13sp` button typography, `maxLines="1"` + `ellipsize="end"` or horizontal wrapping headroom, and verify button fit with realistic labels.
- **Risk:** `btnBack` or `btnRecheckStatus` losing D-pad path into the two columns when `btnShizukuEnable` is `GONE` → **Mitigation:** Remove stale `nextFocusDown="@id/btnShizukuEnable"` and let geometric focus traversal route smoothly into whichever column has visible focusable controls, plus explicit initial focus on Porter.
- **Risk:** `cardLocalNetBanner` ID overridden if `<include>` uses a different ID → **Mitigation:** Set `android:id="@+id/cardLocalNetBanner"` on the `<include>` itself and point `recyclerFiles` directly to `@id/cardLocalNetBanner`, verified by unit test.
