# Code Review: Android TV Focus Highlight & Unfocused Button Readability Standard

## Summary
The implementation cleanly addresses the TV Settings automatic focus attachment (`SettingsActivity.attachTvSettingsRowFocus`), TV Search Bar yellow-border focus, canonical TV focus/text selectors (`selector_tv_button_yellow.xml`, `bg_tv_button_selector.xml`, `tv_button_text_selector.xml`), legacy blue button conversions, and 157 static-color button fixes across 95 TV layouts, backed by a plain-JUnit XML guard test (`TvFocusStandardAuditTest.kt`). One **Major** issue was identified during the audit: 21 `MaterialButton` widgets across 13 TV layouts use `selector_tv_button` / `selector_tv_button_yellow` without `app:backgroundTint="@null"`, which causes Material3's default `colorPrimary` tint to override the custom TV focus selector drawable at runtime.

## Findings

### 🔴 Critical
None.

### 🟠 Major
- ~~**[21 `MaterialButton` elements across 13 TV layouts]** Missing `app:backgroundTint="@null"`~~ — **Resolved:** Added `app:backgroundTint="@null"` across all 21 `MaterialButton` elements in all 13 TV layouts (`activity_create_shortcut_tv.xml`, `activity_flat_view_tv.xml`, `activity_folder_duplicate_finder_tv.xml`, `activity_presentation_viewer_tv.xml`, `activity_recent_files_tv.xml`, `activity_storage_indexer_tv.xml`, `dialog_add_storage_location_tv.xml`, `dialog_archive_progress_tv.xml`, `dialog_duplicate_completion_tv.xml`, `dialog_gif_creator_results_tv.xml`, `dialog_open_with_tv.xml`, `item_recent_category_page_tv.xml`, `sheet_duplicate_safety_tv.xml`).

### 🟡 Minor
- ~~**[app/src/main/res/layout/fragment_twin_player_tv.xml:198-238]** Missing `android:contentDescription` on `btnPlayPause` and `btnMute`~~ — **Resolved:** Added `@string/play_pause` and `@string/player_mute`.

### 🔵 Suggestions
- ~~**[app/src/test/java/za/kilowatch/ultimatefilemanager/settings/TvFocusStandardAuditTest.kt]** Add 5th guard test for `app:backgroundTint="@null"`~~ — **Resolved:** Added `allTvMaterialButtonsWithFocusSelectorDisableBackgroundTint()` and verified 5/5 tests pass (`BUILD SUCCESSFUL`).

## Checklist Coverage
- **Kotlin Correctness:** Clean — no `!!`, safe null handling, `TvFocusHelper.colors(this)` resolved once outside focus listeners in `SettingsActivity.kt`.
- **Coroutines & Flow:** N/A (no coroutine changes).
- **XML Views, Layouts & UFMStandard:** **1 Major finding** (`app:backgroundTint="@null"` missing on 21 `MaterialButton`s); all 57 TV Settings rows verified `focusable="true"` and `clickable="true"`; all 157 static button text colors remediated; all 5 Danger buttons verified crisp white text.
- **Android Lifecycle & Architecture:** Clean — no leaked contexts, no Activity casts in Fragments.
- **Performance:** Clean — zero per-focus attribute resolution or allocations inside focus listeners.
- **UFM Conventions, Flavours & R8:** Clean — `app/src/foss/res/layout/*tv*.xml` audited and verified; `UFMStandard` and `CLAUDE.md` updated; no R8 or string changes.
- **Tests:** Clean — `TvFocusStandardAuditTest` uses pure JDK XML parsing (no `android.util.Log`), was proven RED before remediation, and passes 4/4 GREEN.

## Verdict
**Approve** — All findings (1 Major, 1 Minor, 1 Suggestion) have been resolved and verified with 5/5 passing tests in `TvFocusStandardAuditTest`. Ready to proceed to `/securitycheck`.
