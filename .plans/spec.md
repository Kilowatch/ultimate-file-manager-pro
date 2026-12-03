# Specification: Android TV Focus Highlight & Unfocused Button Readability Standard

## Overview
Standardize D-pad focus highlighting and unfocused readability across every Android TV screen, Settings screen, and dialog in Ultimate File Manager Pro. Currently, several Android TV Settings items lack the standard yellow focus highlight when navigated with a D-pad, and numerous buttons across Android TV layouts appear nearly transparent with unreadable dark or low-contrast greyish text when unfocused. This specification defines the universal Android TV focus and unfocused visual standard (anchored on the Cancel button styling in the Create New File / Folder TV dialogs), requires a complete audit and remediation of all Android TV layouts, enforces automatic focus styling for TV Settings items to prevent regressions, and updates project UI standards documentation.

## Platform & Flavour Scope
- **Platforms:** Android TV (Mobile layouts are unaffected)
- **Store Flavours:** All (Google Play, Amazon, FOSS / F-Droid)
- **Browser Modes (if applicable):** All Android TV screens, dialogs, Settings screens, and browser overlays

## User Stories
- As an Android TV user navigating Settings with a D-pad remote, I want every settings row, header button, and search bar to clearly highlight with the standard yellow focus background and high-contrast dark text/icons so I always know exactly which item is focused.
- As an Android TV user viewing any dialog or screen, I want every unfocused button and interactive control to display crisp, legible white text over a clearly outlined frosted glass surface (matching the Cancel button in the Create New File / Folder dialogs) so I can read all available actions from across the room before moving focus to them.
- As an Android TV user with Colorblind Mode enabled, I want the focus highlight background, contrasting text/icons, and optional leading-edge focus marker to respect my chosen Colorblind Palette everywhere on TV so accessibility remains consistent across the entire app.
- As a developer adding new Android TV Settings items in the future, I want TV Settings focus highlighting to be applied automatically and documented in the project's UI standards so new items cannot accidentally ship without focus feedback.

## Functional Requirements
- **FR-01 (Universal TV Focused State Standard):** Every focusable item across all Android TV layouts — including Settings rows, Settings sub-screens, dialog buttons, option cards, list items, header icon buttons, and interactive controls — must display the standard yellow focus background highlight when focused via D-pad, paired with high-contrast dark text and icons.
- **FR-02 (Universal TV Unfocused Button & Control Readability Standard):** Every unfocused button and interactive control across all Android TV layouts must follow the Cancel button visual standard used in the Create New File / Folder TV dialogs:
  - A subtle frosted glass background with a clearly visible outline border.
  - Crisp, high-contrast bright primary (white) text and icons when unfocused.
  - No button or control may use static dark/black text or dim, low-contrast greyish text on a dark or transparent unfocused background.
- **FR-03 (Complete TV Settings Hub Coverage):** Every focusable element in the main Android TV Settings screen must conform to the standard:
  - All Settings rows and cards across every category (including items currently missing focus highlighting).
  - Header icon buttons (Back, List View Size).
  - The pinned Settings search bar and its clear button (clearly showing focused state when D-pad focus enters the search bar or clear button, and remaining legible when unfocused).
- **FR-04 (Automatic TV Settings Focus Enforcement):** The TV Settings screen must automatically apply the standard yellow focus highlight and contrasting text/icon behavior to all focusable Settings rows rather than relying solely on a manually maintained per-item list, so future Settings items automatically inherit the standard.
- **FR-05 (App-Wide Android TV Layout Audit & Remediation):** Every Android TV screen, Settings sub-screen, dialog, and item layout in the app must be audited and updated so that:
  - No focusable TV item lacks clear yellow D-pad focus feedback.
  - No unfocused TV button or interactive control suffers from unreadable dark or low-contrast greyish text on a transparent/dark background.
  - Both primary and secondary/cancel buttons on TV dialogs transition cleanly between readable white text on frosted glass (unfocused) and high-contrast dark text on yellow highlight (focused).
- **FR-06 (Colorblind Palette & Focus Marker Compatibility):** All standardized TV focus highlights and focused text/icon colors must respect the active Colorblind Mode palette and leading-edge focus marker setting (never hardcoding raw colors that bypass Colorblind Mode).
- **FR-07 (Disabled State Clarity):** Where a TV button or Settings item can be disabled, its disabled state must remain visually distinguishable from both enabled-unfocused and focused states while still being legible on a TV display.
- **FR-08 (Project Standards & Documentation Update):** Update the project's UI/UX standard documentation (including `UFMStandard` and project guidelines) to record both the TV yellow focus highlight standard and the unfocused TV button readability standard, removing any legacy guidance that prescribed static dark text on unfocused TV buttons.

## Non-Functional Requirements
- **NFR-01 (10-Foot Readability & Contrast):** Unfocused and focused text/icon contrast on Android TV must be clearly legible from typical living-room viewing distances (10-foot UI).
- **NFR-02 (Zero Visual Flicker or Lag):** Moving D-pad focus rapidly across Settings rows, lists, and dialog buttons must transition focus and unfocused states smoothly without perceptible lag or stale highlight artifacts.
- **NFR-03 (No Mobile Regression):** Mobile layouts, mobile themes, and touch interactions must remain completely unchanged.
- **NFR-04 (Consistency Across Store Flavours):** Focus and unfocused styling must behave identically across Google Play, Amazon, and FOSS / F-Droid builds (including flavour-specific Settings items such as update checks or tip/support items).

## Edge Cases & Error States
- **Dynamic / Conditional Settings Rows:** Settings rows that are conditionally shown or hidden depending on device capabilities, permissions, or store flavour (e.g., FOSS update check, local network permission, TV background server) must still receive the standard focus highlight whenever visible.
- **Nested Views Inside Settings Rows:** Rows containing multiple text lines (title, subtitle, current value), leading icons, trailing chevrons, or switches/toggles must invert all relevant text and icon tints cleanly on focus and restore their proper primary/secondary colors when focus leaves.
- **Settings Search Filtering:** Filtering Settings via the TV search bar and then navigating the filtered results with the D-pad must preserve the yellow focus highlight on every visible matching row without leaving stale focus highlights on hidden rows.
- **Destructive / Accent Buttons on TV:** Where a TV dialog includes a destructive action (e.g., Delete / Reset), its unfocused state must still remain clearly readable (no unreadable dark/grey text on transparent dark glass) and its focused state must remain unmistakably highlighted for D-pad navigation.
- **Colorblind Mode Active:** Switching Colorblind Mode palettes must immediately apply the chosen palette's focus fill, contrasting text color, and leading-edge marker across all standardized TV Settings items and TV buttons.

## Out of Scope
- Redesigning Mobile UI layouts, buttons, or Mobile Settings screens.
- Changing the functional behavior, ordering, or grouping of Settings items or dialogs.
- Adding new Settings options or new TV features unrelated to focus highlight and unfocused button readability.
- Changing non-interactive decorative elements, static section headers, or media thumbnails that are not D-pad focusable buttons/rows.

## Success Criteria
- [ ] Every focusable row, header button, and search control in the main Android TV Settings screen displays the standard yellow focus background with high-contrast dark text/icons when focused via D-pad.
- [ ] Newly added focusable rows in the TV Settings screen automatically receive the standard focus highlight without requiring manual per-item registration.
- [ ] Every Android TV layout (activities, Settings sub-screens, dialogs, and list/card items) has been audited, and all buttons and interactive controls are clearly readable when unfocused (frosted glass with visible border and crisp bright white text/icons, matching the Create New File/Folder Cancel button standard) and clearly highlighted when focused.
- [ ] No TV button anywhere in the app displays unreadable dark/black or low-contrast greyish text on a near-transparent dark unfocused background.
- [ ] Colorblind Mode palettes and the leading-edge focus marker work consistently across all updated TV Settings items and TV buttons.
- [ ] Project UI standards documentation (`UFMStandard`, project guidelines, and `/specify` skill) reflect both the TV yellow focus highlight standard and the unfocused TV button readability standard.
- [ ] Mobile layouts and touch behavior remain unaffected.
